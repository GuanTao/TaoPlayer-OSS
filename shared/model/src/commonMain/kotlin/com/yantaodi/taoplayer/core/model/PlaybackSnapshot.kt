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

package com.yantaodi.taoplayer.core.model

enum class PlaybackRepeatMode {
    ALL,
    ONE,
    OFF
}

enum class StorageConnectionState {
    DETACHED,
    PERMISSION_PENDING,
    MOUNTING,
    READY_SCANNING,
    READY,
    ERROR_UNSUPPORTED_FS,
    ERROR_IO
}

data class VolumeResumePoint(
    val volumeId: String,
    val trackId: String,
    val positionMs: Long,
    val updatedAtMs: Long = 0L,
    /** What was playing: restored if it can be rebuilt, otherwise the library at the same track. */
    val context: PlayContext = PlayContext.Library
)

data class StorageStatus(
    val state: StorageConnectionState = StorageConnectionState.READY,
    val activeSource: StorageSourceType = StorageSourceType.BUILT_IN_DEMO,
    val volumeId: String = "built_in_demo",
    val volumeLabel: String = ModelText.builtInLibrary,
    val fileSystem: String = "DEMO",
    val indexedTrackCount: Int = 0,
    val scannedFilesCount: Int = 0,
    val skippedBadFileCount: Int = 0,
    val statusMessage: String? = null,
    val formatGuidance: String? = null
)

data class PlaybackSnapshot(
    val currentTrack: AudioTrack? = null,
    /** The play queue (what next / previous walk through). Browse and search use [library]. */
    val queue: List<AudioTrack> = emptyList(),
    /** Index of [currentTrack] in [queue], or -1. */
    val currentIndex: Int = -1,
    /** Every track of the active source, in library order. */
    val library: List<AudioTrack> = emptyList(),
    val context: PlayContext = PlayContext.Library,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: PlaybackRepeatMode = PlaybackRepeatMode.ALL,
    val shuffleEnabled: Boolean = false,
    val errorMessage: String? = null
)
