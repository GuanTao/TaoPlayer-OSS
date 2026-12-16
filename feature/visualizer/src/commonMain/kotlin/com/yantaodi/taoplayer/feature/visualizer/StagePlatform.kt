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

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.VisualPalette

/*
 * What the shared stage needs from each platform. Android: the OpenGL ES 3 view, the package's
 * version name and the bundled license texts. iOS (planned): Metal, the bundle version and the same
 * texts; until then a static backdrop.
 */

/** The full-screen visuals behind the HUD: driven by [analysisEngine] at the display's frame rate. */
@Composable
internal expect fun StageRenderView(
    analysisEngine: AudioAnalysisEngine,
    paletteSources: PaletteSources,
    atmosphereConfig: AtmosphereConfig,
    currentTrack: AudioTrack?,
    extractedArtPalette: VisualPalette?,
    modifier: Modifier
)

/** The app's version name for the studio's About section. */
@Composable
internal expect fun rememberAppVersionName(): String

/** Open source licenses, above everything (parked only). */
@Composable
internal expect fun OpenSourceLicensesOverlay(onClose: () -> Unit)
