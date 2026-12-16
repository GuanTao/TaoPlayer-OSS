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

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.shared.library.MountedUsbVolume
import com.yantaodi.taoplayer.shared.library.UsbDriveSource

/**
 * USB drives for the shared [com.yantaodi.taoplayer.shared.library.LibraryRepository]: libaums
 * ([UsbMassStorageEngine]) for reading, the system USB service for access. The permission answer
 * arrives as the [TaoStorageCoordinator.ACTION_USB_PERMISSION] broadcast.
 */
internal class AndroidUsbDriveSource(
    private val appContext: Context,
    private val engine: UsbMassStorageEngine,
    // Null on hosts without USB host support (the feature is declared optional in the manifest)
    private val usbManager: UsbManager?
) : UsbDriveSource<UsbDevice> {

    override fun connectedDrives(): List<UsbDevice> = engine.findConnectedMassStorageDevices()

    override fun deviceId(drive: UsbDevice): Int = drive.deviceId

    override fun displayName(drive: UsbDevice): String? = runCatching { drive.productName }.getOrNull()

    override fun hasPermission(drive: UsbDevice): Boolean = engine.hasPermission(drive)

    override val canRequestPermission: Boolean
        get() = usbManager != null

    override fun requestPermission(drive: UsbDevice) {
        val manager = checkNotNull(usbManager) { "No USB host support" }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val intent = Intent(TaoStorageCoordinator.ACTION_USB_PERMISSION).setPackage(appContext.packageName)
        val pendingIntent = PendingIntent.getBroadcast(appContext, 0, intent, flags)
        manager.requestPermission(drive, pendingIntent)
    }

    override suspend fun mount(drive: UsbDevice): MountedUsbVolume = engine.mountDevice(drive)

    override suspend fun unmount() {
        engine.unmount()
    }

    override fun currentMountedVolume(): MountedUsbVolume? = engine.currentMountedVolume()

    override suspend fun scanAudioTracks(
        knownCodecs: Map<String, String>,
        onProgress: (scannedFiles: Int, audioTracksFound: Int) -> Unit
    ): List<AudioTrack> = engine.scanAudioTracks(knownCodecs, onProgress)
}
