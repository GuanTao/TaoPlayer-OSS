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

package com.yantaodi.taoplayer.feature.visualizer

import androidx.compose.ui.graphics.ImageBitmap
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AtmospherePreset
import com.yantaodi.taoplayer.core.model.ParticleMode
import com.yantaodi.taoplayer.core.model.PerformanceTier
import com.yantaodi.taoplayer.core.model.PlaybackSnapshot
import com.yantaodi.taoplayer.core.model.ReactivityLevel
import com.yantaodi.taoplayer.core.model.StorageStatus
import com.yantaodi.taoplayer.core.model.VisualPalette

/**
 * Single immutable UDF UI state for the Parked Visualizer Stage.
 * High-frequency 60fps OpenGL uniforms bypass Compose directly via AudioAnalysisEngine.
 *
 * Real-time [com.yantaodi.taoplayer.core.model.AudioFrameMetrics] are intentionally NOT part of this
 * state: they change ~15x per second and would recompose the whole stage. They are exposed separately
 * via [VisualizerViewModel.hudMetrics] and read lazily (derivedStateOf / draw phase) by the HUD.
 */
data class VisualizerUiState(
    val playback: PlaybackSnapshot = PlaybackSnapshot(),
    val storageStatus: StorageStatus = StorageStatus(),
    val atmosphereConfig: AtmosphereConfig = AtmosphereConfig(),
    val currentArtwork: ImageBitmap? = null,
    val extractedArtPalette: VisualPalette? = null,
    val isDrivingRestricted: Boolean = false,
    val hasLocalAudioPermission: Boolean = false,
    val requiredAudioPermission: String = ""
)

/**
 * All user intents emitted upward from the UI layer to VisualizerViewModel.
 */
sealed interface VisualizerAction {
    // Playback controls
    data object TogglePlayPause : VisualizerAction
    data object SkipNext : VisualizerAction
    data object SkipPrevious : VisualizerAction
    data class SeekTo(val positionMs: Long) : VisualizerAction
    data class PlayTrack(val trackId: String) : VisualizerAction
    data class PlayFolder(val folderPath: String) : VisualizerAction
    data object CycleRepeat : VisualizerAction
    data object ToggleShuffle : VisualizerAction

    // Atmosphere & visual customization
    data class SelectPreset(val preset: AtmospherePreset) : VisualizerAction
    data object CycleNextPreset : VisualizerAction
    data object CyclePreviousPreset : VisualizerAction
    /** [PaletteSource.id] */
    data class SetPaletteSource(val id: String) : VisualizerAction
    data class SetCabinColorIndex(val index: Int) : VisualizerAction
    data class SetParticleMode(val mode: ParticleMode) : VisualizerAction
    data class SetReactivity(val level: ReactivityLevel) : VisualizerAction
    data class SetPerformanceTier(val tier: PerformanceTier) : VisualizerAction

    // Storage & diagnostics
    data object RequestUsbConnect : VisualizerAction
    data object SwitchToLocalStorage : VisualizerAction
    data object SwitchToDemo : VisualizerAction
    data object RescanStorage : VisualizerAction
    data class OnLocalPermissionResult(val granted: Boolean) : VisualizerAction
}
