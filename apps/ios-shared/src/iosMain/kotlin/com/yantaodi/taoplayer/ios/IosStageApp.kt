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

package com.yantaodi.taoplayer.ios

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AtmospherePreset
import com.yantaodi.taoplayer.feature.visualizer.VisualizerAction
import com.yantaodi.taoplayer.feature.visualizer.VisualizerStageScreen
import com.yantaodi.taoplayer.feature.visualizer.VisualizerUiState
import com.yantaodi.taoplayer.platform.ios.IosPlaybackRuntime

/**
 * The shared stage (library drawer, playback HUD, presets) on the iOS runtime: the counterpart of
 * Android's VisualizerViewModel. The atmosphere settings live in memory until they are persisted
 * with DataStore (milestone I2). The backdrop is static until the Metal renderer (I3).
 */
@Composable
internal fun IosStageApp(runtime: IosPlaybackRuntime) {
    val playback by runtime.playbackSnapshot.collectAsState()
    val storage by runtime.storageStatus.collectAsState()
    val metrics by runtime.analysisEngine.metricsFlow.collectAsState()
    var atmosphere by remember { mutableStateOf(AtmosphereConfig()) }

    // The HUD's BPM and beat come from the analysis, which only runs while the stage is shown
    DisposableEffect(runtime) {
        runtime.analysisEngine.setVisualizerVisible(true)
        onDispose { runtime.analysisEngine.setVisualizerVisible(false) }
    }
    LaunchedEffect(playback.isPlaying) {
        runtime.analysisEngine.setPlaybackActive(playback.isPlaying)
    }

    fun pickPreset(preset: AtmospherePreset) {
        atmosphere = atmosphere.copy(preset = preset, particleMode = preset.defaultParticleMode)
    }

    fun cyclePreset(delta: Int) {
        val presets = AtmospherePreset.entries
        val current = presets.indexOf(atmosphere.preset)
        pickPreset(presets[(current + delta + presets.size) % presets.size])
    }

    fun handle(action: VisualizerAction) {
        when (action) {
            VisualizerAction.TogglePlayPause -> runtime.togglePlayPause()
            VisualizerAction.SkipNext -> runtime.skipNext()
            VisualizerAction.SkipPrevious -> runtime.skipPrevious()
            is VisualizerAction.SeekTo -> runtime.seekTo(action.positionMs)
            is VisualizerAction.PlayTrack -> runtime.playTrack(action.trackId)
            is VisualizerAction.PlayFolder -> runtime.playFolder(action.folderPath)
            VisualizerAction.CycleRepeat -> runtime.cycleRepeatMode()
            VisualizerAction.ToggleShuffle -> runtime.toggleShuffle()
            is VisualizerAction.SelectPreset -> pickPreset(action.preset)
            VisualizerAction.CycleNextPreset -> cyclePreset(1)
            VisualizerAction.CyclePreviousPreset -> cyclePreset(-1)
            is VisualizerAction.SetPaletteSource -> atmosphere = atmosphere.copy(paletteSource = action.id)
            is VisualizerAction.SetCabinColorIndex ->
                atmosphere = atmosphere.copy(selectedCabinColorIndex = action.index)
            is VisualizerAction.SetParticleMode -> atmosphere = atmosphere.copy(particleMode = action.mode)
            is VisualizerAction.SetReactivity -> atmosphere = atmosphere.copy(reactivity = action.level)
            is VisualizerAction.SetPerformanceTier -> atmosphere = atmosphere.copy(performanceTier = action.tier)
            // No USB host and no demo tracks on iOS: every storage action rescans Documents
            VisualizerAction.RequestUsbConnect,
            VisualizerAction.SwitchToLocalStorage,
            VisualizerAction.SwitchToDemo,
            VisualizerAction.RescanStorage,
            is VisualizerAction.OnLocalPermissionResult -> runtime.rescan()
        }
    }

    VisualizerStageScreen(
        uiState = VisualizerUiState(
            playback = playback,
            storageStatus = storage,
            atmosphereConfig = atmosphere,
            // The Documents folder needs no permission
            hasLocalAudioPermission = true
        ),
        metrics = { metrics },
        analysisEngine = runtime.analysisEngine,
        onAction = { handle(it) },
        onRequestLocalAudioPermission = { runtime.rescan() },
        modifier = Modifier.fillMaxSize()
    )
}
