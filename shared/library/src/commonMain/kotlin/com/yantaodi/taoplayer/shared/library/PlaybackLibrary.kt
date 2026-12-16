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
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.StorageStatus
import com.yantaodi.taoplayer.core.model.VolumeResumePoint
import kotlinx.coroutines.flow.StateFlow

/**
 * What playback needs from the library side (the [LibraryRepository] flows plus the platform's
 * "is the drive still on the bus" check). Implemented by each platform's storage facade.
 */
interface PlaybackLibrary {
    val storageStatus: StateFlow<StorageStatus>
    val libraryTracks: StateFlow<List<AudioTrack>>
    val activeResumePoint: StateFlow<VolumeResumePoint?>
    val libraryAutoplayAllowed: StateFlow<Boolean>
    val startupRestorePending: StateFlow<StorageSourceType?>

    fun saveVolumeResumePoint(
        volumeId: String,
        trackId: String,
        positionMs: Long,
        context: PlayContext = PlayContext.Library
    )

    fun recordBadFileSkipped()

    /** True only while the physical device behind the mounted USB volume is still connected. */
    fun isMountedUsbDeviceConnected(): Boolean
}
