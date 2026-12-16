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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.VisualPalette
import platform.Foundation.NSBundle

// iOS until the Metal port (Metal renderer, license screen): the static backdrop the Android stage shows
// without OpenGL ES 3, the bundle's version, and no license overlay.

@Composable
internal actual fun StageRenderView(
    analysisEngine: AudioAnalysisEngine,
    paletteSources: PaletteSources,
    atmosphereConfig: AtmosphereConfig,
    currentTrack: AudioTrack?,
    extractedArtPalette: VisualPalette?,
    modifier: Modifier
) {
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                colors = listOf(Color(0xFF060B1E), Color(0xFF0B2545), Color(0xFF1B1040), Color(0xFF04060D))
            )
        )
    )
}

@Composable
internal actual fun rememberAppVersionName(): String =
    NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: ""

@Composable
internal actual fun OpenSourceLicensesOverlay(onClose: () -> Unit) {
    // A tap anywhere closes it, so it never traps the stage
    Box(Modifier.fillMaxSize().background(Color(0xFF04060D)).clickable(onClick = onClose))
}
