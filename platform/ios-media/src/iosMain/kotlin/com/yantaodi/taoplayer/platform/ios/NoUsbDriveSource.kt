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

package com.yantaodi.taoplayer.platform.ios

import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.shared.library.MountedUsbVolume
import com.yantaodi.taoplayer.shared.library.UsbDriveSource

/**
 * iOS gives apps no USB host access: a drive on the iPhone's port is reached through the Files app
 * instead (a picked folder, milestone I2). This source reports no drives and that it cannot ask for
 * access, so the USB branch of the shared storage state machine never starts.
 */
object NoUsbDriveSource : UsbDriveSource<NoUsbDriveSource.NoDrive> {

    /** Never instantiated: there are no drives. */
    class NoDrive private constructor()

    override fun connectedDrives(): List<NoDrive> = emptyList()
    override fun deviceId(drive: NoDrive): Int = -1
    override fun displayName(drive: NoDrive): String? = null
    override fun hasPermission(drive: NoDrive): Boolean = false
    override val canRequestPermission: Boolean = false

    override fun requestPermission(drive: NoDrive) {
        throw UnsupportedOperationException("No USB host access on iOS")
    }

    override suspend fun mount(drive: NoDrive): MountedUsbVolume {
        throw UnsupportedOperationException("No USB host access on iOS")
    }

    override suspend fun unmount() = Unit
    override fun currentMountedVolume(): MountedUsbVolume? = null

    override suspend fun scanAudioTracks(
        knownCodecs: Map<String, String>,
        onProgress: (scannedFiles: Int, audioTracksFound: Int) -> Unit
    ): List<AudioTrack> = emptyList()
}
