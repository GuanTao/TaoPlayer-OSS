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

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.StorageConnectionState
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.VolumeResumePoint
import com.yantaodi.taoplayer.shared.database.TaoMediaDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The source-switching rules of the former Android `TaoStorageCoordinator`, now in common code, run
 * against fake USB / local sources and a real SQLite file. Covers what used to be checked only by
 * hand on devices: MA-1 (no autoplay unless the user asked), the startup restore window, duplicate
 * attach and permission dialogs, detach handling and the cache-then-scan start.
 */
class LibraryRepositoryJvmTest {

    private class Drive(val id: Int, val name: String? = "SanDisk")

    private inner class FakeUsb : UsbDriveSource<Drive> {
        val drives = CopyOnWriteArrayList<Drive>()
        val permitted = mutableSetOf<Int>()
        val permissionRequests = CopyOnWriteArrayList<Int>()
        var mounted: MountedUsbVolume? = null
        var mounts = 0
        var scanTracks: List<AudioTrack> = emptyList()
        var scanGate: CompletableDeferred<Unit>? = null
        var mountFailure: Exception? = null
        override val canRequestPermission = true

        override fun connectedDrives() = drives.toList()
        override fun deviceId(drive: Drive) = drive.id
        override fun displayName(drive: Drive) = drive.name
        override fun hasPermission(drive: Drive) = drive.id in permitted
        override fun requestPermission(drive: Drive) {
            permissionRequests += drive.id
        }

        override suspend fun mount(drive: Drive): MountedUsbVolume {
            mountFailure?.let { throw it }
            mounts++
            return MountedUsbVolume("vol-${drive.id}", "MUSIC", "FAT32", "k${drive.id}", drive.id).also { mounted = it }
        }

        override suspend fun unmount() {
            mounted = null
        }

        override fun currentMountedVolume() = mounted

        override suspend fun scanAudioTracks(
            knownCodecs: Map<String, String>,
            onProgress: (Int, Int) -> Unit
        ): List<AudioTrack> {
            scanGate?.await()
            onProgress(scanTracks.size, scanTracks.size)
            return scanTracks
        }
    }

    private class FakeLocal : LocalLibrarySource {
        var permission = false
        var tracks: List<AudioTrack> = emptyList()
        override fun hasPermission() = permission
        override suspend fun scanLocalAudio() = tracks
    }

    private val dir: File = Files.createTempDirectory("tao-library").toFile()
    private val database = TaoMediaDatabase(BundledSQLiteDriver(), File(dir, "index.db").path)
    private val usb = FakeUsb()
    private val local = FakeLocal()
    private val repo = LibraryRepository(
        usb, local, database, StorageStrings.English,
        ioDispatcher = Dispatchers.IO,
        detachFallbackDelayMs = 50L,
        wakeProbeDelaysMs = longArrayOf(0L, 20L)
    )

    @AfterTest
    fun tearDown() {
        database.close()
        dir.deleteRecursively()
    }

    private fun track(id: String, source: StorageSourceType, volume: String) = AudioTrack(
        id = id, volumeId = volume, sourceType = source, relativePath = "Music/$id.mp3",
        uri = "test://$id", title = id, artist = "A", album = "B", genre = null, durationMs = 1000L
    )

    private val demo = listOf(track("d1", StorageSourceType.BUILT_IN_DEMO, LibraryRepository.DEMO_VOLUME_ID))
    private val usbTracks = listOf(
        track("u1", StorageSourceType.USB_HOST, "vol-7"),
        track("u2", StorageSourceType.USB_HOST, "vol-7")
    )

    private suspend fun until(what: String, condition: suspend () -> Boolean) {
        try {
            withTimeout(5_000) {
                while (!condition()) delay(5)
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("timed out waiting for: $what", e)
        }
    }

    @Test
    fun scanListenersSeeEveryScanBeforeItsLibraryIsPublished() = runBlocking {
        // (volume, track ids, library published when the listener ran)
        val seen = java.util.Collections.synchronizedList(ArrayList<Triple<String, Set<String>, List<AudioTrack>>>())
        lateinit var withListeners: LibraryRepository<Drive>
        withListeners = LibraryRepository(
            usb, local, database, StorageStrings.English,
            scanListeners = listOf(
                VolumeScanListener { _, _, _ -> error("a failing listener must not stop the library") },
                VolumeScanListener { volumeId, ids, nowMs ->
                    assertTrue(nowMs > 0L)
                    seen += Triple(volumeId, ids, withListeners.libraryTracks.value)
                }
            ),
            ioDispatcher = Dispatchers.IO,
            detachFallbackDelayMs = 50L,
            wakeProbeDelaysMs = longArrayOf(0L, 20L)
        )
        usb.drives += Drive(7)
        usb.permitted += 7
        usb.scanTracks = usbTracks
        withListeners.initialize { demo }
        until("usb library published") { withListeners.libraryTracks.value == usbTracks }
        assertEquals(listOf(Triple("vol-7", setOf("u1", "u2"), emptyList<AudioTrack>())), seen.toList())

        // Pulled: the demo fallback is a scan too
        withListeners.onUsbDeviceDetached(Drive(7))
        until("demo published") { withListeners.libraryTracks.value == demo }
        assertEquals(Triple(LibraryRepository.DEMO_VOLUME_ID, setOf("d1"), usbTracks), seen.last())
    }

    @Test
    fun noUsbNoLocalPermissionFallsBackToDemo() = runBlocking {
        repo.initialize { demo }
        until("demo published") { repo.libraryTracks.value == demo }
        // The status event follows the published library, on the IO dispatcher
        until("demo is the active source") {
            repo.storageStatus.value.activeSource == StorageSourceType.BUILT_IN_DEMO
        }
        assertFalse(repo.libraryAutoplayAllowed.value)
        assertNull(repo.startupRestorePending.value)
    }

    @Test
    fun permittedDriveAtStartupIsRestoredWithoutAutoplay() = runBlocking {
        usb.drives += Drive(7)
        usb.permitted += 7
        usb.scanTracks = usbTracks
        val gate = CompletableDeferred<Unit>().also { usb.scanGate = it }
        repo.initialize { demo }
        // Set synchronously: an OEM boot play arriving now must wait for this library
        assertEquals(StorageSourceType.USB_HOST, repo.startupRestorePending.value)
        gate.complete(Unit)
        until("usb library published") { repo.libraryTracks.value == usbTracks }
        until("restore window closed") { repo.startupRestorePending.value == null }
        assertFalse(repo.libraryAutoplayAllowed.value, "MA-1: startup never autoplays")
        until("ready") { repo.storageStatus.value.state == StorageConnectionState.READY }
        assertEquals(2, repo.storageStatus.value.indexedTrackCount)
    }

    @Test
    fun secondStartPublishesTheCacheBeforeTheScanAndRestoresTheResumePoint() = runBlocking {
        database.replaceTracksForVolume("vol-7", usbTracks)
        database.saveResumePoint(VolumeResumePoint("vol-7", "u2", 4200L, 1L, PlayContext.Library))
        usb.drives += Drive(7)
        usb.permitted += 7
        usb.scanTracks = usbTracks + track("u3", StorageSourceType.USB_HOST, "vol-7")
        val gate = CompletableDeferred<Unit>().also { usb.scanGate = it }
        repo.initialize { demo }
        until("cached library published while the scan is still running") { repo.libraryTracks.value == usbTracks }
        assertEquals("u2", repo.activeResumePoint.value?.trackId)
        assertEquals(4200L, repo.activeResumePoint.value?.positionMs)
        gate.complete(Unit)
        until("fresh scan published") { repo.libraryTracks.value.size == 3 }
    }

    @Test
    fun pluggedInDriveAsksOnceAndGrantingDoesNotAutoplay() = runBlocking {
        repo.initialize { demo }
        until("demo") { repo.libraryTracks.value == demo }
        val drive = Drive(7)
        usb.drives += drive
        usb.scanTracks = usbTracks
        // Android reports one plug event twice (attach activity + broadcast receiver)
        repo.onUsbDeviceAttached(drive)
        repo.onUsbDeviceAttached(drive)
        assertEquals(listOf(7), usb.permissionRequests, "one permission dialog per plug")
        assertEquals(StorageConnectionState.PERMISSION_PENDING, repo.storageStatus.value.state)

        usb.permitted += 7
        repo.onUsbPermissionResult(drive, granted = true)
        until("usb library") { repo.libraryTracks.value == usbTracks }
        assertFalse(repo.libraryAutoplayAllowed.value, "MA-1: granting the plug-in dialog is not a choice to play")
    }

    @Test
    fun retryTapMayAutoplayAfterTheUserGrantsAccess() = runBlocking {
        repo.initialize { demo }
        until("demo") { repo.libraryTracks.value == demo }
        val drive = Drive(7)
        usb.drives += drive
        usb.scanTracks = usbTracks
        repo.requestUsbPermissionForConnectedDevice()
        assertEquals(listOf(7), usb.permissionRequests)
        usb.permitted += 7
        repo.onUsbPermissionResult(drive, granted = true)
        until("usb library") { repo.libraryTracks.value == usbTracks }
        assertTrue(repo.libraryAutoplayAllowed.value, "the user asked for this drive")
    }

    @Test
    fun deniedAccessShowsPermissionDenied() = runBlocking {
        val drive = Drive(7)
        usb.drives += drive
        repo.onUsbDeviceAttached(drive)
        repo.onUsbPermissionResult(drive, granted = false)
        assertEquals(StorageEvent.UsbPermissionDenied("SanDisk").let {
            StorageStateMachine.reduce(repo.storageStatus.value, it).statusMessage
        }, repo.storageStatus.value.statusMessage)
        assertEquals(StorageConnectionState.PERMISSION_PENDING, repo.storageStatus.value.state)
    }

    @Test
    fun permissionResultForAPulledDriveIsIgnored() = runBlocking {
        val drive = Drive(7)
        usb.drives += drive
        repo.onUsbDeviceAttached(drive)
        val before = repo.storageStatus.value
        usb.drives.clear()
        repo.onUsbPermissionResult(drive, granted = false)
        assertEquals(before, repo.storageStatus.value)
    }

    @Test
    fun pullingTheActiveDriveFallsBackToLocalMusic() = runBlocking {
        local.permission = true
        local.tracks = listOf(track("l1", StorageSourceType.LOCAL_MEDIA_STORE, LibraryRepository.LOCAL_VOLUME_ID))
        usb.drives += Drive(7)
        usb.permitted += 7
        usb.scanTracks = usbTracks
        repo.initialize { demo }
        until("usb library") { repo.libraryTracks.value == usbTracks }

        usb.drives.clear()
        repo.onUsbDeviceDetached(Drive(7))
        until("local fallback") { repo.libraryTracks.value == local.tracks }
        // The status event follows the published library, on the IO dispatcher
        until("local music is the active source") {
            repo.storageStatus.value.activeSource == StorageSourceType.LOCAL_MEDIA_STORE
        }
        assertNull(usb.mounted)
    }

    @Test
    fun pullingAnIdleSecondDriveChangesNothing() = runBlocking {
        usb.drives += Drive(7)
        usb.permitted += 7
        usb.scanTracks = usbTracks
        repo.initialize { demo }
        until("usb library") { repo.libraryTracks.value == usbTracks }
        until("ready") { repo.storageStatus.value.state == StorageConnectionState.READY }
        val before = repo.storageStatus.value

        repo.onUsbDeviceDetached(Drive(8))
        delay(150)
        assertEquals(before, repo.storageStatus.value)
        assertEquals(usbTracks, repo.libraryTracks.value)
        assertEquals(7, usb.mounted?.usbDeviceId)
    }

    @Test
    fun retryOnAHealthyMountedDriveRescansWithoutRemounting() = runBlocking {
        usb.drives += Drive(7)
        usb.permitted += 7
        usb.scanTracks = usbTracks
        repo.initialize { demo }
        until("usb library") { repo.libraryTracks.value == usbTracks }
        until("ready") { repo.storageStatus.value.state == StorageConnectionState.READY }
        assertEquals(1, usb.mounts)

        usb.scanTracks = usbTracks.take(1)
        repo.requestUsbPermissionForConnectedDevice()
        until("rescan published") { repo.libraryTracks.value.size == 1 }
        assertEquals(1, usb.mounts, "remounting would close the drive under the playing stream")
    }

    @Test
    fun unsupportedFileSystemIsReportedAsSuch() = runBlocking {
        usb.drives += Drive(7)
        usb.permitted += 7
        usb.mountFailure = UnsupportedFileSystemException("exFAT")
        repo.initialize { demo }
        until("unsupported") { repo.storageStatus.value.state == StorageConnectionState.ERROR_UNSUPPORTED_FS }
        until("restore window closed on failure") { repo.startupRestorePending.value == null }
    }

    @Test
    fun wakeProbeWithoutADriveReportsNotFoundAndKeepsTheSource() = runBlocking {
        repo.initialize { demo }
        until("demo") { repo.libraryTracks.value == demo }
        repo.probeUsbWithWakeBackoff()
        until("not found") { repo.storageStatus.value.statusMessage == StorageStrings.English.usbNotFound() }
        assertEquals(StorageSourceType.BUILT_IN_DEMO, repo.storageStatus.value.activeSource)
        assertEquals(StorageConnectionState.READY, repo.storageStatus.value.state)
    }

    @Test
    fun duplicateTrackIdsArePublishedOnce() = runBlocking {
        usb.drives += Drive(7)
        usb.permitted += 7
        usb.scanTracks = usbTracks + usbTracks.first()
        repo.initialize { demo }
        until("usb library") { repo.libraryTracks.value.isNotEmpty() && repo.libraryTracks.value.first().id == "u1" }
        until("deduplicated") { repo.libraryTracks.value.map { it.id } == listOf("u1", "u2") }
    }

    /** Found by this test: the former single-thread dispatcher let a later write overtake an earlier one. */
    @Test
    fun resumePointsAreWrittenInCallOrder() = runBlocking {
        repeat(50) { i -> repo.saveVolumeResumePoint("vol-7", "u1", i * 100L) }
        until("last position stored") { database.getResumePoint("vol-7")?.positionMs == 4900L }
        delay(100)
        assertEquals(4900L, database.getResumePoint("vol-7")?.positionMs)
    }
}
