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

package com.yantaodi.taoplayer.mobile

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.VisualPalette
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime
import com.yantaodi.taoplayer.feature.visualizer.AlbumPaletteExtractor
import com.yantaodi.taoplayer.feature.visualizer.AtmospherePreferencesRepository
import com.yantaodi.taoplayer.feature.visualizer.PaletteSources
import com.yantaodi.taoplayer.feature.visualizer.StageExtension
import com.yantaodi.taoplayer.feature.visualizer.gl.Es3Support
import com.yantaodi.taoplayer.feature.visualizer.gl.TaoVisualizerGlView
import kotlinx.coroutines.CancellationException

/**
 * The aurora of the AAOS stage, on the phone screen: the same OpenGL ES 3 renderer, driven by the
 * runtime's audio analysis, with the atmosphere settings the AAOS stage stores. Android Auto's car
 * screen cannot show it (media apps get templates only), so the phone does.
 *
 * Compose one at a time: each instance is its own GL surface.
 */
@Composable
fun AuroraStage(runtime: TaoPlaybackRuntime, track: AudioTrack?, modifier: Modifier = Modifier) {
    if (!Es3Support.isAvailable) {
        Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF060B1E), Color(0xFF0B2545), Color(0xFF1B1040)))))
        return
    }
    val context = LocalContext.current
    val preferences = remember { AtmospherePreferencesRepository(context.applicationContext) }
    val config by preferences.configFlow.collectAsState(initial = AtmosphereConfig())
    val paletteSources = remember { PaletteSources(StageExtension.NONE) }
    val coverPalette by rememberCoverPalette(runtime, track)

    val analysisEngine = runtime.analysisEngine
    val lifecycleOwner = LocalLifecycleOwner.current
    var glView by remember { mutableStateOf<TaoVisualizerGlView?>(null) }
    DisposableEffect(lifecycleOwner, analysisEngine) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    analysisEngine.setVisualizerVisible(true)
                    glView?.onResume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    glView?.onPause()
                    analysisEngine.setVisualizerVisible(false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glView?.onPause()
            analysisEngine.setVisualizerVisible(false)
        }
    }

    AndroidView(
        factory = { ctx ->
            TaoVisualizerGlView(ctx, analysisEngine, paletteSources).also { view ->
                view.visualizerRenderer.updateConfig(config)
                view.visualizerRenderer.updateTrack(track)
                view.visualizerRenderer.updateExtractedPalette(coverPalette)
                glView = view
                // Created after ON_RESUME was replayed to the observer
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    analysisEngine.setVisualizerVisible(true)
                }
            }
        },
        update = { view ->
            view.visualizerRenderer.updateConfig(config)
            view.visualizerRenderer.updateTrack(track)
            view.visualizerRenderer.updateExtractedPalette(coverPalette)
        },
        modifier = modifier,
    )
}

/** The cover's palette, as the AAOS stage extracts it; null without a cover. */
@Composable
private fun rememberCoverPalette(runtime: TaoPlaybackRuntime, track: AudioTrack?) =
    produceState<VisualPalette?>(initialValue = null, track?.id) {
        value = null
        if (track == null) return@produceState
        value = try {
            runtime.storageCoordinator.artworkLoader.loadArtworkBitmap(track)
                ?.let { AlbumPaletteExtractor().extractPalette(track.id, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AuroraStage", "Cover palette failed for ${track.id}", e)
            null
        }
    }
