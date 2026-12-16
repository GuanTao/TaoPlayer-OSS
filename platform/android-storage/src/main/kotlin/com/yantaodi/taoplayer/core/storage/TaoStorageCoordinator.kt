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

package com.yantaodi.taoplayer.core.storage

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.ModelText
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.StorageStatus
import com.yantaodi.taoplayer.core.model.VolumeResumePoint
import com.yantaodi.taoplayer.shared.foundation.TaoLog
import com.yantaodi.taoplayer.shared.library.PlaybackLibrary
import com.yantaodi.taoplayer.shared.library.LibraryRepository
import com.yantaodi.taoplayer.shared.library.StorageStateMachine
import com.yantaodi.taoplayer.shared.library.StorageStrings
import com.yantaodi.taoplayer.shared.library.VolumeScanListener
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException

/**
 * Android side of the music library: creates the shared [LibraryRepository] with the Android
 * sources (USB direct read via libaums, MediaStore), string resources and logcat, and feeds it the
 * USB broadcasts (attach, detach, permission result). Source switching, resume points, startup
 * restore and the USB permission / detach rules live in the repository (docs/ARCHITECTURE.md).
 *
 * Robustness contract: no public entry point and no background job may throw into the caller or
 * crash the process. Every failure is logged and surfaced through [storageStatus].
 */
class TaoStorageCoordinator private constructor(context: Context) : PlaybackLibrary {

    companion object {
        private const val TAG = "TaoStorageCoord"
        const val ACTION_USB_PERMISSION = "com.yantaodi.taoplayer.ACTION_USB_PERMISSION"

        @Volatile
        private var instance: TaoStorageCoordinator? = null

        // Registered before the coordinator exists (Application.onCreate), read once by its constructor
        private val scanListenerFactories = ArrayList<(Context) -> VolumeScanListener>()

        fun getInstance(context: Context): TaoStorageCoordinator {
            return instance ?: synchronized(this) {
                instance ?: TaoStorageCoordinator(context.applicationContext).also { instance = it }
            }
        }

        /**
         * Adds a [VolumeScanListener] (an extension module's per-track history, docs/ARCHITECTURE.md,
         * extension point 9). Must be called before the first [getInstance], so that no scan is missed.
         */
        fun addScanListener(factory: (Context) -> VolumeScanListener) = synchronized(this) {
            check(instance == null) { "addScanListener must be called before the storage coordinator is created" }
            scanListenerFactories += factory
        }
    }

    private val appContext = context.applicationContext

    // System-language status texts, also for the state machine (its default is English)
    private val strings: StorageStrings = ResourceStorageStrings(appContext).also { StorageStateMachine.strings = it }

    init {
        // Shared code logs through TaoLog; on Android that is logcat. Here: storage is created
        // first on every path.
        TaoLog.sink = LogcatSink
        // The model's fallback words in the system language (see ModelText). Here, not in the
        // playback runtime: storage is created first on every path, and its initial status
        // already reads ModelText.builtInLibrary.
        val res = appContext.resources
        ModelText.untitledTrack = res.getString(R.string.model_untitled_track)
        ModelText.unknownArtist = res.getString(R.string.model_unknown_artist)
        ModelText.uncategorizedGenre = res.getString(R.string.model_uncategorized_genre)
        ModelText.builtInLibrary = res.getString(R.string.model_built_in_library)
    }

    val usbEngine = UsbMassStorageEngine(appContext)
    val localScanner = LocalMediaStoreScanner(appContext)
    val database = openTaoMediaDatabase(appContext)
    val artworkLoader = TrackArtworkLoader(appContext, this)

    private val repository = LibraryRepository(
        usb = AndroidUsbDriveSource(
            appContext,
            usbEngine,
            appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
        ),
        local = localScanner,
        database = database,
        strings = strings,
        scanListeners = scanListenerFactories.map { it(appContext) }
    )

    override val storageStatus: StateFlow<StorageStatus> = repository.storageStatus
    override val libraryTracks: StateFlow<List<AudioTrack>> = repository.libraryTracks
    override val activeResumePoint: StateFlow<VolumeResumePoint?> = repository.activeResumePoint

    /** See [LibraryRepository.libraryAutoplayAllowed] (Car app quality MA-1). */
    override val libraryAutoplayAllowed: StateFlow<Boolean> = repository.libraryAutoplayAllowed

    /** See [LibraryRepository.startupRestorePending]. */
    override val startupRestorePending: StateFlow<StorageSourceType?> = repository.startupRestorePending

    private var receiverRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // A receiver crash takes the whole process (and playback) down: never let it throw
            try {
                handleUsbBroadcast(intent)
            } catch (e: Exception) {
                Log.e(TAG, "USB broadcast handling failed: ${intent.action}", e)
            }
        }
    }

    private fun handleUsbBroadcast(intent: Intent) {
        val device: UsbDevice? = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        when (intent.action) {
            UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                if (device != null) onUsbDeviceAttached(device)
            }

            UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                if (device != null && UsbMassStorageEngine.isMassStorageDevice(device)) {
                    repository.onUsbDeviceDetached(device)
                }
            }

            ACTION_USB_PERMISSION -> {
                if (device != null) {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    repository.onUsbPermissionResult(device, granted)
                }
            }
        }
    }

    fun initialize(demoTracks: () -> List<AudioTrack>) {
        registerUsbReceiverIfNeeded()
        repository.initialize(demoTracks)
    }

    /**
     * Called by AAOS `UsbAttachForwardActivity` and by the dynamic `BroadcastReceiver` when a USB
     * drive is plugged in (the repository ignores the second report of the same plug event).
     */
    fun onUsbDeviceAttached(device: UsbDevice) {
        if (!UsbMassStorageEngine.isMassStorageDevice(device)) return
        repository.onUsbDeviceAttached(device)
    }

    /** See [LibraryRepository.probeUsbWithWakeBackoff]. */
    fun probeUsbWithWakeBackoff() = repository.probeUsbWithWakeBackoff()

    /** See [LibraryRepository.requestUsbPermissionForConnectedDevice]. */
    fun requestUsbPermissionForConnectedDevice() = repository.requestUsbPermissionForConnectedDevice()

    fun switchToLocalStorage() = repository.switchToLocalStorage()

    fun switchToDemoTracks() = repository.switchToDemoTracks()

    fun rescanActiveSource() = repository.rescanActiveSource()

    override fun recordBadFileSkipped() = repository.recordBadFileSkipped()

    /**
     * True only while the physical device behind the mounted USB volume is still on the bus.
     * Used by playback to tell "this file is bad" apart from "the drive is gone".
     */
    override fun isMountedUsbDeviceConnected(): Boolean = usbEngine.isMountedDeviceConnected()

    override fun saveVolumeResumePoint(
        volumeId: String,
        trackId: String,
        positionMs: Long,
        context: PlayContext
    ) = repository.saveVolumeResumePoint(volumeId, trackId, positionMs, context)

    @Throws(IOException::class)
    fun openUsbReadHandle(uri: Uri): UsbRandomAccessHandle {
        return usbEngine.openRandomAccessHandle(uri)
    }

    private fun registerUsbReceiverIfNeeded() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        try {
            ContextCompat.registerReceiver(
                appContext,
                usbReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register USB receiver; hot-plug will rely on UsbAttachForwardActivity", e)
        }
    }
}
