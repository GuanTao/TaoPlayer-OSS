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

import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.VisualPalette

/** The palette the shaders get: the source's colors, darkened for presets with a dark base. */
object VisualPaletteResolver {

    fun resolve(
        source: PaletteSource,
        config: AtmosphereConfig,
        track: AudioTrack?,
        extractedArtPalette: VisualPalette? = null,
        frameKey: Any? = null
    ): VisualPalette {
        val base = source.palette(config, track, extractedArtPalette, frameKey)
        return if (config.preset.darkBase) {
            base.copy(
                bgR = 0.004f,
                bgG = 0.005f,
                bgB = 0.010f,
                primaryR = base.primaryR * 0.82f,
                primaryG = base.primaryG * 0.82f,
                primaryB = base.primaryB * 0.82f,
                secondaryR = base.secondaryR * 0.65f,
                secondaryG = base.secondaryG * 0.65f,
                secondaryB = base.secondaryB * 0.65f
            )
        } else {
            base
        }
    }
}
