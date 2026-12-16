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

/**
 * A mounted USB volume (FAT32 read directly, bypassing the head unit's own mounting).
 * [usbDeviceId]: the platform id of the physical device backing it (changes on replug).
 */
data class MountedUsbVolume(
    val volumeId: String,
    val volumeLabel: String,
    val fileSystemName: String,
    val deviceKey: String,
    val usbDeviceId: Int = -1
)

/** The drive holds a file system the USB engine cannot read (exFAT, NTFS, ...). */
class UnsupportedFileSystemException(message: String) : Exception(message)

/**
 * USB drives read directly by the app (Android: libaums over the USB host API). [D] is the
 * platform's device handle. Implementations must not throw from the non-suspending queries.
 */
interface UsbDriveSource<D : Any> {
    /** Mass-storage drives currently on the bus. */
    fun connectedDrives(): List<D>

    fun deviceId(drive: D): Int

    /** The drive's product name, or null / blank when it has none. */
    fun displayName(drive: D): String?

    fun hasPermission(drive: D): Boolean

    /** False where the platform cannot ask for access at all (no USB host support). */
    val canRequestPermission: Boolean

    /**
     * Opens the platform's access dialog; the answer arrives later through
     * [LibraryRepository.onUsbPermissionResult]. Throws when the request cannot be made.
     */
    fun requestPermission(drive: D)

    /** Mounts [drive]; throws [UnsupportedFileSystemException] or another exception on failure. */
    suspend fun mount(drive: D): MountedUsbVolume

    suspend fun unmount()

    fun currentMountedVolume(): MountedUsbVolume?

    /**
     * Lists the audio tracks of the mounted volume. [knownCodecs]: track id → codec MIME type
     * already sniffed from MP4 files in an earlier scan.
     */
    suspend fun scanAudioTracks(
        knownCodecs: Map<String, String>,
        onProgress: (scannedFiles: Int, audioTracksFound: Int) -> Unit
    ): List<AudioTrack>
}

/** The music the head unit itself indexed (Android: MediaStore). */
interface LocalLibrarySource {
    fun hasPermission(): Boolean
    suspend fun scanLocalAudio(): List<AudioTrack>
}
