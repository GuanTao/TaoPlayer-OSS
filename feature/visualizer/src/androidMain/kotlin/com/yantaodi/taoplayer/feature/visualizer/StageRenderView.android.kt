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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.VisualPalette
import com.yantaodi.taoplayer.feature.visualizer.gl.Es3Support
import com.yantaodi.taoplayer.feature.visualizer.gl.TaoVisualizerGlView

// Android: the OpenGL ES 3 stage (GLSurfaceView), paused with the activity

@Composable
internal actual fun StageRenderView(
    analysisEngine: AudioAnalysisEngine,
    paletteSources: PaletteSources,
    atmosphereConfig: AtmosphereConfig,
    currentTrack: AudioTrack?,
    extractedArtPalette: VisualPalette?,
    modifier: Modifier
) {
    // Previews, and head units without an OpenGL ES 3 config: a static backdrop instead of a GL
    // view whose config chooser would crash the process on the GL thread
    if (LocalInspectionMode.current || !Es3Support.isAvailable) {
        Box(
            modifier = modifier.background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF060B1E),
                        Color(0xFF0B2545),
                        Color(0xFF1B1040),
                        Color(0xFF04060D)
                    )
                )
            )
        )
        return
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var glViewRef by remember { mutableStateOf<TaoVisualizerGlView?>(null) }

    DisposableEffect(lifecycleOwner, analysisEngine) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    analysisEngine.setVisualizerVisible(true)
                    glViewRef?.onResume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    glViewRef?.onPause()
                    analysisEngine.setVisualizerVisible(false)
                }
                else -> Unit
            }
        }
        // addObserver replays ON_RESUME if the owner is already resumed, so visibility follows the
        // real lifecycle; forcing it on here would run 60Hz DSP while the activity is paused (e.g.
        // when driving restrictions lift while another window has focus).
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glViewRef?.onPause()
            analysisEngine.setVisualizerVisible(false)
        }
    }

    AndroidView(
        factory = { ctx ->
            TaoVisualizerGlView(ctx, analysisEngine, paletteSources).also { view ->
                view.visualizerRenderer.updateConfig(atmosphereConfig)
                view.visualizerRenderer.updateTrack(currentTrack)
                view.visualizerRenderer.updateExtractedPalette(extractedArtPalette)
                glViewRef = view
            }
        },
        update = { view ->
            view.visualizerRenderer.updateConfig(atmosphereConfig)
            view.visualizerRenderer.updateTrack(currentTrack)
            view.visualizerRenderer.updateExtractedPalette(extractedArtPalette)
        },
        modifier = modifier
    )
}

@Composable
internal actual fun rememberAppVersionName(): String {
    val context = LocalContext.current
    return remember { appVersionName(context) }
}
