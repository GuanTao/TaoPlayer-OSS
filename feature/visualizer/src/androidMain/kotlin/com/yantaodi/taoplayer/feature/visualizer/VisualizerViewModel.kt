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

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AtmospherePreset
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.AudioFrameMetrics
import com.yantaodi.taoplayer.core.model.VisualPalette
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private data class TrackVisualArt(
    val trackId: String? = null,
    val bitmap: ImageBitmap? = null,
    val palette: VisualPalette? = null
)

/**
 * MVVM + UDF ViewModel for the Parked Visualizer Stage (ADR-05).
 * Coordinates low-frequency UI state ([VisualizerUiState]), async album artwork + Palette extraction,
 * Park-to-Drive UX restriction state, and [VisualizerAction] dispatching.
 */
class VisualizerViewModel(
    private val runtime: TaoPlaybackRuntime,
    private val preferencesRepository: AtmospherePreferencesRepository,
    /** What a closed edition adds to the stage ([StageExtension.NONE]: the open stage). */
    val extension: StageExtension = StageExtension.NONE
) : ViewModel() {

    val paletteSources = PaletteSources(extension)

    /**
     * Direct lock-free bridge for the 60fps OpenGL renderer (bypasses Compose recomposition).
     */
    val analysisEngine: AudioAnalysisEngine
        get() = runtime.analysisEngine

    /**
     * ~15Hz HUD metrics (beat pulse, BPM), kept OUT of [uiState] so they don't recompose the
     * whole stage. Consumers should read them via derivedStateOf or in the draw phase.
     */
    val hudMetrics: StateFlow<AudioFrameMetrics>
        get() = runtime.analysisEngine.metricsFlow

    private val paletteExtractor = AlbumPaletteExtractor()

    private val requiredPermission: String =
        runtime.storageCoordinator.localScanner.requiredAudioPermission()

    private val hasLocalPermission = MutableStateFlow(
        runtime.storageCoordinator.localScanner.hasPermission()
    )

    private val drivingRestricted = MutableStateFlow(false)

    // Last loaded art, replayed when the UI re-subscribes so the cover does not blink while the
    // (cached) bitmap is fetched again. Written only from the mapLatest below.
    @Volatile
    private var lastTrackArt = TrackVisualArt()

    /**
     * Downsampled cover art + Palette hues of the current track. Part of [uiState]'s upstream, so it
     * runs only while the stage UI is subscribed (WhileSubscribed): with the activity in the back
     * stack (user in navigation / Car App driving UI) track changes no longer read covers from USB,
     * which shares the single serialized USB channel with audio playback.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val trackVisualArt: Flow<TrackVisualArt> = runtime.playbackSnapshot
        .map { it.currentTrack }
        .distinctUntilChanged { old, new -> old?.id == new?.id }
        // mapLatest: rapid skipping cancels the previous (possibly slow USB) artwork load instead of
        // queueing every intermediate track's cover read.
        .mapLatest { track -> loadTrackArt(track).also { lastTrackArt = it } }
        .onStart { emit(lastTrackArt) }

    private suspend fun loadTrackArt(track: AudioTrack?): TrackVisualArt {
        if (track == null) return TrackVisualArt()
        lastTrackArt.takeIf { it.trackId == track.id }?.let { return it }
        // Artwork is decorative: any failure degrades to "no cover", never a crash
        val bitmap = try {
            runtime.storageCoordinator.artworkLoader.loadArtworkBitmap(track)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Artwork load failed for ${track.id}", e)
            null
        }
        val palette = if (bitmap != null) {
            try {
                paletteExtractor.extractPalette(track.id, bitmap)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Palette extraction failed for ${track.id}", e)
                null
            }
        } else {
            null
        }
        return TrackVisualArt(trackId = track.id, bitmap = bitmap?.asImageBitmap(), palette = palette)
    }

    private class AuxUi(
        val localPerm: Boolean,
        val restricted: Boolean,
        val art: TrackVisualArt
    )

    private val auxUiFlow = combine(
        hasLocalPermission,
        drivingRestricted,
        trackVisualArt
    ) { localPerm, restricted, art ->
        AuxUi(localPerm, restricted, art)
    }

    // What the visuals show: the user's settings, with the extension's preset while it has one
    // (the closed edition: the playing scene's preset)
    private val shownAtmosphere = combine(
        preferencesRepository.configFlow,
        extension.presetOverride(runtime.playbackSnapshot.map { it.context }.distinctUntilChanged())
    ) { config, preset ->
        if (preset == null) config else config.copy(preset = preset, particleMode = preset.defaultParticleMode)
    }

    val uiState: StateFlow<VisualizerUiState> = combine(
        runtime.playbackSnapshot,
        runtime.storageStatus,
        shownAtmosphere,
        auxUiFlow
    ) { playback, storage, atmosphere, aux ->
        val matchingArt = aux.art.takeIf { it.trackId == playback.currentTrack?.id }
        VisualizerUiState(
            playback = playback,
            storageStatus = storage,
            atmosphereConfig = atmosphere,
            currentArtwork = matchingArt?.bitmap,
            extractedArtPalette = matchingArt?.palette,
            isDrivingRestricted = aux.restricted,
            hasLocalAudioPermission = aux.localPerm,
            requiredAudioPermission = requiredPermission
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = VisualizerUiState(
            playback = runtime.playbackSnapshot.value,
            storageStatus = runtime.storageStatus.value,
            atmosphereConfig = AtmosphereConfig(),
            hasLocalAudioPermission = hasLocalPermission.value,
            requiredAudioPermission = requiredPermission
        )
    )

    fun refreshLocalPermissionState() {
        hasLocalPermission.value = runtime.storageCoordinator.localScanner.hasPermission()
    }

    fun setDrivingRestricted(restricted: Boolean) {
        drivingRestricted.value = restricted
    }

    fun handleVoiceSearch(query: String?) {
        runtime.playFromSearch(query)
    }

    fun onAction(action: VisualizerAction) {
        when (action) {
            // Playback intents
            VisualizerAction.TogglePlayPause -> runtime.togglePlayPause()
            VisualizerAction.SkipNext -> runtime.skipNext()
            VisualizerAction.SkipPrevious -> runtime.skipPrevious()
            is VisualizerAction.SeekTo -> runtime.seekTo(action.positionMs)
            is VisualizerAction.PlayTrack -> runtime.playTrackById(action.trackId, autoPlay = true)
            is VisualizerAction.PlayFolder -> runtime.playFolder(action.folderPath)
            VisualizerAction.CycleRepeat -> runtime.cycleRepeatMode()
            VisualizerAction.ToggleShuffle -> runtime.toggleShuffle()

            // Atmosphere intents
            is VisualizerAction.SelectPreset -> pickPreset(action.preset)

            VisualizerAction.CycleNextPreset -> cyclePreset(delta = 1)
            VisualizerAction.CyclePreviousPreset -> cyclePreset(delta = -1)

            is VisualizerAction.SetPaletteSource -> launchPrefsEdit {
                preferencesRepository.setPaletteSource(action.id)
            }

            is VisualizerAction.SetCabinColorIndex -> launchPrefsEdit {
                preferencesRepository.setCabinColorIndex(action.index)
            }

            is VisualizerAction.SetParticleMode -> launchPrefsEdit {
                preferencesRepository.setParticleMode(action.mode)
            }

            is VisualizerAction.SetReactivity -> launchPrefsEdit {
                preferencesRepository.setReactivity(action.level)
            }

            is VisualizerAction.SetPerformanceTier -> launchPrefsEdit {
                preferencesRepository.setPerformanceTier(action.tier)
            }

            // Storage & diagnostics intents
            VisualizerAction.RequestUsbConnect -> runtime.requestUsbReconnect()
            VisualizerAction.SwitchToLocalStorage -> {
                refreshLocalPermissionState()
                runtime.switchToLocalStorage()
            }

            VisualizerAction.SwitchToDemo -> runtime.switchToDemoTracks()
            VisualizerAction.RescanStorage -> runtime.rescanActiveSource()
            is VisualizerAction.OnLocalPermissionResult -> {
                hasLocalPermission.value = action.granted ||
                    runtime.storageCoordinator.localScanner.hasPermission()
                if (hasLocalPermission.value) {
                    runtime.switchToLocalStorage()
                }
            }
        }
    }

    /** DataStore edits can throw IOException (disk full / corrupted file); never crash the UI for it. */
    private fun launchPrefsEdit(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to persist atmosphere preference", e)
            }
        }
    }

    private fun cyclePreset(delta: Int) {
        val presets = AtmospherePreset.entries
        val currentIdx = presets.indexOf(uiState.value.atmosphereConfig.preset)
        val nextIdx = (currentIdx + delta + presets.size) % presets.size
        pickPreset(presets[nextIdx])
    }

    // The new preset first, then the extension (which may stop its override, e.g. scene following):
    // the other order would show the old preset for a moment
    private fun pickPreset(preset: AtmospherePreset) {
        val context = runtime.playbackSnapshot.value.context
        launchPrefsEdit {
            preferencesRepository.selectPreset(preset)
            extension.onPresetPicked(context)
        }
    }

    private companion object {
        const val TAG = "VisualizerViewModel"
    }

    class Factory(
        private val runtime: TaoPlaybackRuntime,
        private val preferencesRepository: AtmospherePreferencesRepository,
        private val extension: StageExtension = StageExtension.NONE
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(VisualizerViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return VisualizerViewModel(runtime, preferencesRepository, extension) as T
        }
    }
}

