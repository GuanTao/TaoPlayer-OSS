/*
 * Copyright 2026 Yantao Digital Intelligence Inc
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.yantaodi.taoplayer.shared.library

import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.StorageConnectionState
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.StorageStatus
import com.yantaodi.taoplayer.core.model.VolumeResumePoint
import com.yantaodi.taoplayer.shared.database.TaoMediaDatabase
import com.yantaodi.taoplayer.shared.foundation.AppDispatchers
import com.yantaodi.taoplayer.shared.foundation.TaoClock
import com.yantaodi.taoplayer.shared.foundation.TaoLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/**
 * The music library behind playback (docs/ARCHITECTURE.md), shared by every platform:
 * - explicit [StorageStateMachine] transitions
 * - sources: USB drive read directly ([UsbDriveSource]), the head unit's own index
 *   ([LocalLibrarySource]), built-in demo tracks as the fallback
 * - instant start from the track cache, then a background re-index
 * - one resume point per volume, startup restore, USB permission flow and detach fallback
 *
 * Platform glue (Android: USB broadcasts, the permission dialog, string resources) lives in the
 * platform module and calls in here.
 *
 * Robustness contract: no public entry point and no background job may throw into the caller or
 * crash the process. Every failure is logged and surfaced through [storageStatus].
 */
class LibraryRepository<D : Any>(
    private val usb: UsbDriveSource<D>,
    private val local: LocalLibrarySource,
    private val database: TaoMediaDatabase,
    private val strings: StorageStrings,
    /** Told about every complete volume scan, before its library is published. */
    private val scanListeners: List<VolumeScanListener> = emptyList(),
    ioDispatcher: CoroutineDispatcher = AppDispatchers.io,
    private val nowMs: () -> Long = TaoClock::nowMs,
    /** Pause between "USB drive removed" and the local / demo fallback. */
    private val detachFallbackDelayMs: Long = 1500L,
    /** Waits of the wake reconnect probe (first try immediately). */
    private val wakeProbeDelaysMs: LongArray = longArrayOf(0L, 1000L, 2000L, 4000L)
) {

    companion object {
        private const val TAG = "TaoStorageCoord"

        const val LOCAL_VOLUME_ID = "local_media_store"
        const val DEMO_VOLUME_ID = "built_in_demo"
    }

    // Last line of defence: an unexpected exception in any storage job (corrupt SQLite, OEM USB stack
    // quirk, USB library bug) is logged instead of reaching the thread's default handler and killing
    // the process, which would also stop audio playback.
    private val crashGuard = CoroutineExceptionHandler { _, throwable ->
        TaoLog.e(TAG, "Unhandled storage job failure", throwable)
        dispatchEvent(StorageEvent.UsbIoError(strings.storageTaskError(throwable.message ?: throwable.typeName())))
    }
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher + crashGuard)

    // Resume-point writes must be applied in call order, otherwise an older position can overwrite
    // a newer one. One consumer drains a queue: a single-thread dispatcher (the former approach)
    // keeps the order only until the first suspension, and the database write suspends (it hops to
    // its own IO context), so a later write could overtake an earlier one.
    private val resumeWrites = Channel<VolumeResumePoint>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (point in resumeWrites) {
                dbOrNull("save resume point") { database.saveResumePoint(point) }
            }
        }
    }

    private val _storageStatus = MutableStateFlow(StorageStatus())
    val storageStatus: StateFlow<StorageStatus> = _storageStatus.asStateFlow()

    private val _libraryTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val libraryTracks: StateFlow<List<AudioTrack>> = _libraryTracks.asStateFlow()

    private val _activeResumePoint = MutableStateFlow<VolumeResumePoint?>(null)
    val activeResumePoint: StateFlow<VolumeResumePoint?> = _activeResumePoint.asStateFlow()

    /**
     * Whether the published library comes from the user choosing to play it ("Retry" / reconnect
     * tapped in the app, including the permission dialog that tap opened) and may therefore start
     * playback. False at startup, for a drive being plugged in (and the permission dialog that
     * opened) and for rescans: Car app quality MA-1 forbids autoplay "on startup or without user
     * initiated action to select the app or app media". Published together with the tracks.
     */
    private val _libraryAutoplayAllowed = MutableStateFlow(false)
    val libraryAutoplayAllowed: StateFlow<Boolean> = _libraryAutoplayAllowed.asStateFlow()

    /**
     * The source being restored at startup (the drive left plugged in, or car local storage), until
     * its first library is published or the restore ends (failure, empty, cancelled by another
     * source switch); null otherwise. OEMs with boot autoplay (e.g. Ford) send play right after
     * boot, and a cold-start voice search arrives before the library is loaded; during this window
     * the playback runtime holds that play (and query) for this source's library instead of
     * playing (or searching) the demo seed queue.
     */
    private val _startupRestorePending = MutableStateFlow<StorageSourceType?>(null)
    val startupRestorePending: StateFlow<StorageSourceType?> = _startupRestorePending.asStateFlow()

    @Volatile
    private var demoTracksProvider: () -> List<AudioTrack> = { emptyList() }
    private val sourceJobs = ExclusiveJobLauncher(scope)

    // deviceId of the USB device currently being mounted / mounted by us (null = none)
    @Volatile
    private var activeUsbDeviceId: Int? = null

    // deviceId for which a system permission dialog is currently pending
    @Volatile
    private var pendingPermissionDeviceId: Int? = null

    // Whether that dialog was opened by the user's "Retry" tap (true) or by a drive being plugged in
    @Volatile
    private var pendingPermissionUserInitiated = false

    /**
     * Every source switch (USB mount/scan, local scan, demo fallback, detach fallback) goes through
     * here so that only ONE source job is alive at a time. Without this, a slow local scan started
     * before a USB mount could finish later and overwrite the USB library with local tracks.
     */
    private fun launchSourceJob(block: suspend CoroutineScope.() -> Unit): Job = sourceJobs.launch(block)

    /** The answer of the access dialog opened by [UsbDriveSource.requestPermission]. */
    fun onUsbPermissionResult(drive: D, granted: Boolean) {
        val id = usb.deviceId(drive)
        val requestedByUser = pendingPermissionDeviceId == id && pendingPermissionUserInitiated
        if (pendingPermissionDeviceId == id) {
            pendingPermissionDeviceId = null
        }
        // A result can arrive for a drive that was pulled while the dialog was open: reporting
        // "permission denied" then would leave a stale banner over the fallback
        val stillConnected = usb.connectedDrives().any { usb.deviceId(it) == id }
        when {
            !stillConnected -> TaoLog.d(TAG, "Ignoring permission result for detached device $id")
            // Granting the dialog that a plug-in opened is part of inserting the drive, not a
            // choice to play (MA-1); after a "Retry" tap it is
            granted -> mountAndScanUsb(drive, force = true, userInitiated = requestedByUser)
            else -> dispatchEvent(StorageEvent.UsbPermissionDenied(displayName(drive)))
        }
    }

    fun initialize(demoTracks: () -> List<AudioTrack>) {
        demoTracksProvider = demoTracks

        // Startup priority: Already-permitted USB -> Local MediaStore -> Built-in Demo.
        // The permitted-drive check is synchronous so startupRestorePending is already set when
        // an OEM boot-autoplay play command arrives (the session does not exist yet at this point).
        val startupUsb = runCatching { usb.connectedDrives().firstOrNull() }.getOrNull()
        if (startupUsb != null && usb.hasPermission(startupUsb)) {
            // Startup (ignition / process start): index and restore the resume point, but never start
            // playing on our own (MA-1); a system play is held until the library is ready
            mountAndScanUsb(startupUsb, force = true, userInitiated = false, startupRestore = true)
            return
        }

        // Same for car local storage: set before the scan job, so a play / voice search that
        // arrives during the scan waits for the local library
        val localRestore = local.hasPermission()
        if (localRestore) _startupRestorePending.value = StorageSourceType.LOCAL_MEDIA_STORE
        val job = launchSourceJob {
            val connectedUsb = usb.connectedDrives().firstOrNull()
            if (connectedUsb != null) {
                // Do not aggressively spam permission popup on cold boot; surface status & let user/car-usb-handler trigger
                dispatchEvent(StorageEvent.UsbPermissionRequested(displayName(connectedUsb)))
                activateDemoFallback(strings.usbWaitingPermissionDemo())
                return@launchSourceJob
            }

            if (local.hasPermission()) {
                val localTracks = local.scanLocalAudio()
                ensureActive()
                if (localTracks.isNotEmpty()) {
                    loadLocalTracks(localTracks)
                    return@launchSourceJob
                }
            }

            activateDemoFallback(null)
        }
        if (localRestore) job.invokeOnCompletion { endStartupRestore(StorageSourceType.LOCAL_MEDIA_STORE) }
    }

    /** Ends the startup restore of [source] (not one that a later restore replaced). */
    private fun endStartupRestore(source: StorageSourceType) {
        _startupRestorePending.compareAndSet(source, null)
    }

    /**
     * A mass-storage drive was plugged in. Platforms may report the same plug event twice (Android:
     * the attach activity and the broadcast receiver), so a repeat for a device that is already
     * being mounted / is mounted is ignored instead of restarting the mount and showing the
     * permission dialog twice.
     */
    fun onUsbDeviceAttached(drive: D) {
        if (isDeviceAlreadyActive(drive)) {
            TaoLog.d(TAG, "Ignoring duplicate attach for device ${usb.deviceId(drive)}")
            return
        }
        dispatchEvent(StorageEvent.UsbAttached(displayName(drive)))
        if (usb.hasPermission(drive)) {
            // Plugging a drive in is not "user initiated action to select the app or app media"
            // (MA-1): mount, index and restore the resume point, then wait for play
            mountAndScanUsb(drive, force = false, userInitiated = false)
        } else {
            requestUsbPermission(drive, userInitiated = false)
        }
    }

    /**
     * Deep-sleep wake reconnect watchdog with exponential backoff (1s -> 2s -> 4s)
     * to handle delayed USB power restoration after vehicle ignition.
     */
    fun probeUsbWithWakeBackoff() {
        launchSourceJob {
            for (wait in wakeProbeDelaysMs) {
                if (wait > 0L) delay(wait)
                val drive = usb.connectedDrives().firstOrNull()
                if (drive != null) {
                    if (usb.hasPermission(drive)) {
                        mountAndScanUsb(drive, force = true, userInitiated = true)
                    } else {
                        requestUsbPermission(drive, userInitiated = true)
                    }
                    return@launchSourceJob
                }
            }
            dispatchEvent(StorageEvent.UsbNotFound(strings.usbNotFound()))
        }
    }

    /**
     * User-initiated ("Re-authorize / Retry"): re-asks for permission or re-mounts, never deduplicated.
     * Exception: the device that is already mounted and healthy is only re-scanned. Remounting it
     * would close the device under the playing stream; the resulting read error (with the drive
     * still connected) gets the playing file blacklisted and skipped.
     */
    fun requestUsbPermissionForConnectedDevice() {
        val connected = usb.connectedDrives()
        if (connected.isEmpty()) {
            probeUsbWithWakeBackoff()
            return
        }
        val mounted = usb.currentMountedVolume()
        val mountedDrive = mounted?.let { vol -> connected.firstOrNull { usb.deviceId(it) == vol.usbDeviceId } }
        if (mounted != null && mountedDrive != null &&
            _storageStatus.value.state != StorageConnectionState.ERROR_IO
        ) {
            rescanMountedUsb(mounted)
            return
        }
        val drive = mountedDrive ?: connected.first()
        if (usb.hasPermission(drive)) {
            mountAndScanUsb(drive, force = true, userInitiated = true)
        } else {
            requestUsbPermission(drive, userInitiated = true)
        }
    }

    /** Re-indexes the mounted volume without unmounting it, so playback continues untouched. */
    private fun rescanMountedUsb(volume: MountedUsbVolume) {
        launchSourceJob {
            dispatchEvent(StorageEvent.UsbRescanStarted)
            val resumePoint = dbOrNull("read resume point") { database.getResumePoint(volume.volumeId) }
            scanAndPublishUsb(volume, resumePoint, userInitiated = false)
        }
    }

    fun switchToLocalStorage() {
        launchSourceJob {
            if (!local.hasPermission()) {
                dispatchEvent(StorageEvent.UsbIoError(strings.needAudioPermission()))
                return@launchSourceJob
            }
            val tracks = local.scanLocalAudio()
            ensureActive()
            if (tracks.isEmpty()) {
                activateDemoFallback(strings.localEmpty())
            } else {
                loadLocalTracks(tracks)
            }
        }
    }

    fun switchToDemoTracks() {
        launchSourceJob {
            activateDemoFallback(strings.switchedToDemo())
        }
    }

    fun rescanActiveSource() {
        when (_storageStatus.value.activeSource) {
            StorageSourceType.USB_HOST -> requestUsbPermissionForConnectedDevice()
            StorageSourceType.LOCAL_MEDIA_STORE -> switchToLocalStorage()
            StorageSourceType.BUILT_IN_DEMO -> switchToDemoTracks()
        }
    }

    fun recordBadFileSkipped() {
        dispatchEvent(StorageEvent.RecordBadFileSkipped)
    }

    fun saveVolumeResumePoint(
        volumeId: String,
        trackId: String,
        positionMs: Long,
        context: PlayContext = PlayContext.Library
    ) {
        if (volumeId.isBlank() || trackId.isBlank()) return
        val point = VolumeResumePoint(
            volumeId = volumeId,
            trackId = trackId,
            positionMs = positionMs.coerceAtLeast(0L),
            updatedAtMs = nowMs(),
            context = context
        )
        resumeWrites.trySend(point)
    }

    private fun isDeviceAlreadyActive(drive: D): Boolean {
        val id = usb.deviceId(drive)
        if (activeUsbDeviceId != id) return false
        val mountInFlight = sourceJobs.currentJob?.isActive == true
        val mountedSameDevice = usb.currentMountedVolume()?.usbDeviceId == id
        return mountInFlight || mountedSameDevice
    }

    private fun mountAndScanUsb(
        drive: D,
        force: Boolean,
        userInitiated: Boolean,
        startupRestore: Boolean = false
    ) {
        if (!force && isDeviceAlreadyActive(drive)) return
        activeUsbDeviceId = usb.deviceId(drive)
        val devName = displayName(drive)
        if (startupRestore) _startupRestorePending.value = StorageSourceType.USB_HOST
        val job = launchSourceJob {
            dispatchEvent(StorageEvent.UsbMounting(devName))
            val volume = try {
                usb.mount(drive)
            } catch (e: UnsupportedFileSystemException) {
                TaoLog.w(TAG, "Unsupported USB filesystem", e)
                dispatchEvent(StorageEvent.UsbUnsupportedFs(devName, strings.unsupportedFileSystem()))
                return@launchSourceJob
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                TaoLog.e(TAG, "USB mount error", e)
                dispatchEvent(StorageEvent.UsbIoError(strings.usbMountFailed()))
                return@launchSourceJob
            }
            ensureActive()

            // Stage 1: Instant cache hydration for zero-wait resume. A broken cache must never block
            // playback: fall back to an empty cache and let the fresh scan rebuild it.
            val cachedTracks = dbOrNull("read track cache") { database.getTracksForVolume(volume.volumeId) }.orEmpty()
            val resumePoint = dbOrNull("read resume point") { database.getResumePoint(volume.volumeId) }
            ensureActive()
            dispatchEvent(
                StorageEvent.UsbMounted(
                    volumeId = volume.volumeId,
                    volumeLabel = volume.volumeLabel,
                    fileSystem = volume.fileSystemName,
                    cachedTrackCount = cachedTracks.size
                )
            )
            if (cachedTracks.isNotEmpty()) {
                publishLibrary(cachedTracks, resumePoint, autoplayAllowed = userInitiated)
            }

            // Stage 2: Background incremental scan
            scanAndPublishUsb(volume, resumePoint, userInitiated)
        }
        // Runs immediately if the job already finished; covers failure and cancellation too
        if (startupRestore) job.invokeOnCompletion { endStartupRestore(StorageSourceType.USB_HOST) }
    }

    private suspend fun CoroutineScope.scanAndPublishUsb(
        volume: MountedUsbVolume,
        resumePoint: VolumeResumePoint?,
        userInitiated: Boolean
    ) {
        // Codecs already read from .m4a files in an earlier scan (AAC or ALAC), so a rescan does
        // not read every file again
        val knownCodecs = dbOrNull("read codec cache") { database.getTracksForVolume(volume.volumeId) }.orEmpty()
            .filter { it.mimeType !in Mp4AudioCodecSniffer.CONTAINER_MIME_TYPES && it.relativePath.endsWith(".m4a", ignoreCase = true) }
            .associate { it.id to it.mimeType }
        ensureActive()
        val freshTracks = try {
            usb.scanAudioTracks(knownCodecs) { scanned, audioCount ->
                dispatchEvent(StorageEvent.ScanProgress(scanned, audioCount))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TaoLog.e(TAG, "USB scan error", e)
            dispatchEvent(StorageEvent.UsbIoError(strings.scanInterrupted(e.message ?: e.typeName())))
            return
        }
        // Scan may have been aborted by unplug / a newer source switch: never publish a partial library
        ensureActive()
        if (usb.currentMountedVolume() !== volume) return

        // Cache write failure (disk full, I/O) only costs the next instant start, not this session
        dbOrNull("write track cache") { database.replaceTracksForVolume(volume.volumeId, freshTracks) }
        notifyScanned(volume.volumeId, freshTracks)
        ensureActive()
        publishLibrary(freshTracks, resumePoint, autoplayAllowed = userInitiated)
        dispatchEvent(StorageEvent.ScanCompleted(freshTracks.size))
    }

    /**
     * A mass-storage drive was pulled. Only reacts when it is the one we are using. With two drives
     * plugged in, removing the idle one must not unmount the drive that is playing.
     */
    fun onUsbDeviceDetached(drive: D) {
        val id = usb.deviceId(drive)
        if (pendingPermissionDeviceId == id) pendingPermissionDeviceId = null

        val action = decideDetachAction(
            detachedDeviceId = id,
            mountedDeviceId = usb.currentMountedVolume()?.usbDeviceId,
            activeDeviceId = activeUsbDeviceId,
            usbIsActiveSource = _storageStatus.value.activeSource == StorageSourceType.USB_HOST
        )
        when (action) {
            DetachAction.IGNORE -> {
                TaoLog.d(TAG, "Ignoring detach of unrelated USB device $id")
                return
            }
            DetachAction.RELEASE_QUIETLY -> {
                // The user switched to local / demo while the drive stayed mounted. Release it, but do
                // not touch the status or the library: that would show "USB disconnected" over the music
                // being played and, 1.5 s later, swap a demo session for the local library.
                activeUsbDeviceId = null
                scope.launch {
                    try {
                        usb.unmount()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        TaoLog.w(TAG, "Unmount of idle USB volume failed", e)
                    }
                }
                return
            }
            DetachAction.FALLBACK -> Unit
        }
        activeUsbDeviceId = null

        // Cancelling the previous source job lets an in-flight USB scan release the I/O thread before unmount
        launchSourceJob {
            usb.unmount()
            dispatchEvent(StorageEvent.UsbDetached)
            // Keep UI gracefully alive with local or demo fallback after brief detach notice
            delay(detachFallbackDelayMs)
            if (_storageStatus.value.state == StorageConnectionState.DETACHED) {
                val localTracks = if (local.hasPermission()) local.scanLocalAudio() else emptyList()
                ensureActive()
                if (localTracks.isNotEmpty()) {
                    loadLocalTracks(localTracks)
                } else {
                    activateDemoFallback(strings.usbRemovedDemo())
                }
            }
        }
    }

    private suspend fun loadLocalTracks(tracks: List<AudioTrack>) {
        notifyScanned(LOCAL_VOLUME_ID, tracks)
        val resume = dbOrNull("read local resume point") { database.getResumePoint(LOCAL_VOLUME_ID) }
        publishLibrary(tracks, resume)
        dispatchEvent(StorageEvent.LocalMediaLoaded(tracks.size))
    }

    private suspend fun activateDemoFallback(reason: String?) {
        val demo = demoTracksProvider()
        notifyScanned(DEMO_VOLUME_ID, demo)
        val resume = dbOrNull("read demo resume point") { database.getResumePoint(DEMO_VOLUME_ID) }
        publishLibrary(demo, resume)
        dispatchEvent(StorageEvent.DemoFallbackActivated(demo.size, reason))
    }

    /**
     * Single publish point. Track ids must be unique: duplicates (e.g. a corrupted FAT listing the
     * same entry twice) crash Compose LazyColumn keys and confuse Media3 media-id lookups.
     */
    private fun publishLibrary(tracks: List<AudioTrack>, resume: VolumeResumePoint?, autoplayAllowed: Boolean = false) {
        _activeResumePoint.value = resume
        _libraryAutoplayAllowed.value = autoplayAllowed
        _libraryTracks.value = tracks.distinctBy { it.id }
        // After the tracks: a runtime observing the flag drop must already see the restored library
        tracks.firstOrNull()?.sourceType?.let(::endStartupRestore)
    }

    private fun requestUsbPermission(drive: D, userInitiated: Boolean) {
        if (!usb.canRequestPermission) return
        val id = usb.deviceId(drive)
        dispatchEvent(StorageEvent.UsbPermissionRequested(displayName(drive)))
        // Attach may be delivered twice; one dialog per device is enough. A user tap on
        // "Re-authorize" always re-asks, in case an OEM never delivered the previous result.
        if (!userInitiated && pendingPermissionDeviceId == id) return
        try {
            pendingPermissionDeviceId = id
            pendingPermissionUserInitiated = userInitiated
            usb.requestPermission(drive)
        } catch (e: Exception) {
            // Device detached between enumeration and request, or an OEM USB service quirk
            pendingPermissionDeviceId = null
            TaoLog.e(TAG, "USB permission request failed", e)
            dispatchEvent(StorageEvent.UsbIoError(strings.cannotRequestUsbPermission()))
        }
    }

    /**
     * After a complete scan, before the library is published (an extension reading its per-track
     * data when the library arrives must see this scan): tells the [scanListeners].
     */
    private suspend fun notifyScanned(volumeId: String, tracks: List<AudioTrack>) {
        if (scanListeners.isEmpty()) return
        val ids = tracks.mapTo(HashSet(tracks.size * 2)) { it.id }
        val now = nowMs()
        for (listener in scanListeners) {
            dbOrNull("volume scan listener") { listener.onVolumeScanned(volumeId, ids, now) }
        }
    }

    private suspend fun <T> dbOrNull(operation: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        TaoLog.w(TAG, "Database failure during '$operation'", e)
        null
    }

    private fun displayName(drive: D): String =
        runCatching { usb.displayName(drive) }.getOrNull()?.takeIf { it.isNotBlank() } ?: strings.usbDevice()

    private fun dispatchEvent(event: StorageEvent) {
        // Atomic read-modify-write: events arrive from IO coroutines and the platform's USB callbacks
        _storageStatus.update { current -> StorageStateMachine.reduce(current, event) }
    }

    private fun Throwable.typeName(): String = this::class.simpleName ?: "Exception"
}
