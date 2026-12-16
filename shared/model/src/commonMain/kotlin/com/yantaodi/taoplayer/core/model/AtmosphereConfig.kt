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

// Display names live in the UI modules' string resources (keyed by enum constant)
enum class AtmospherePreset(
    val defaultParticleMode: ParticleMode,
    val liquidIntensity: Float,
    val darkBase: Boolean = false
) {
    AURORA_FLOW(
        defaultParticleMode = ParticleMode.QUANTUM_SEA,
        liquidIntensity = 1.0f
    ),
    PULSE_RING(
        defaultParticleMode = ParticleMode.ORBIT_RING,
        liquidIntensity = 0.65f
    ),
    FLUID_NEBULA(
        defaultParticleMode = ParticleMode.WAVE_HORIZON,
        liquidIntensity = 0.95f
    ),
    MIDNIGHT_OLED(
        defaultParticleMode = ParticleMode.ORBIT_RING,
        liquidIntensity = 0.28f,
        darkBase = true
    )
}

enum class ParticleMode {
    ORBIT_RING,
    QUANTUM_SEA,
    WAVE_HORIZON,
    NONE
}

enum class ReactivityLevel(val gainMultiplier: Float) {
    GENTLE(0.68f),
    STANDARD(1.0f),
    DYNAMIC(1.42f)
}

enum class PerformanceTier {
    AUTO,
    HIGH_60FPS,
    ECO_30FPS
}

/** [id] is a stable key; the UI shows a localized name for it. */
data class CabinAmbientColorOption(
    val id: String,
    val primaryHex: Long,
    val secondaryHex: Long,
    val accentHex: Long
)

object LuxuryAmbientColors {
    val options: List<CabinAmbientColorOption> = listOf(
        CabinAmbientColorOption("glacier", 0xFF00D2FF, 0xFF3A7BD5, 0xFF80F8FF),
        CabinAmbientColorOption("sunset_amber", 0xFFFF7A18, 0xFFB83254, 0xFFFFD166),
        CabinAmbientColorOption("cyber_neon", 0xFFFF2E93, 0xFF5B2EFF, 0xFF00F5D4),
        CabinAmbientColorOption("emerald", 0xFF00C9A7, 0xFF0F4C5C, 0xFF9EF01A),
        CabinAmbientColorOption("nebula_violet", 0xFF9D4EDD, 0xFF240046, 0xFFFF6AD5),
        CabinAmbientColorOption("lava_gold", 0xFFE63946, 0xFF6A040F, 0xFFFFB703),
        CabinAmbientColorOption("deep_sapphire", 0xFF1D4ED8, 0xFF0B132B, 0xFF38BDF8),
        CabinAmbientColorOption("moonlight_silver", 0xFFCBD5E1, 0xFF334155, 0xFFF8FAFC)
    )
}

data class AtmosphereConfig(
    val preset: AtmospherePreset = AtmospherePreset.AURORA_FLOW,
    /**
     * Id of the palette source the user picked (the stage's registered sources: album art, cabin
     * ambient, spectral warmth, plus what an extension adds). Null when never picked; the stage
     * uses its default then, and for an id it does not know (e.g. written by another edition).
     */
    val paletteSource: String? = null,
    val selectedCabinColorIndex: Int = 0,
    val particleMode: ParticleMode = AtmospherePreset.AURORA_FLOW.defaultParticleMode,
    val reactivity: ReactivityLevel = ReactivityLevel.STANDARD,
    val performanceTier: PerformanceTier = PerformanceTier.AUTO
) {
    val selectedCabinColor: CabinAmbientColorOption
        get() = LuxuryAmbientColors.options[selectedCabinColorIndex.coerceIn(0, LuxuryAmbientColors.options.lastIndex)]
}

/**
 * Resolved RGB palette passed to the OpenGL ES 3.0 shaders (each value in [0f, 1f]).
 */
data class VisualPalette(
    val bgR: Float, val bgG: Float, val bgB: Float,
    val primaryR: Float, val primaryG: Float, val primaryB: Float,
    val secondaryR: Float, val secondaryG: Float, val secondaryB: Float,
    val accentR: Float, val accentG: Float, val accentB: Float
) {
    companion object {
        fun fromHex(bgHex: Long, primaryHex: Long, secondaryHex: Long, accentHex: Long): VisualPalette {
            return VisualPalette(
                bgR = ((bgHex shr 16) and 0xFF) / 255f,
                bgG = ((bgHex shr 8) and 0xFF) / 255f,
                bgB = (bgHex and 0xFF) / 255f,
                primaryR = ((primaryHex shr 16) and 0xFF) / 255f,
                primaryG = ((primaryHex shr 8) and 0xFF) / 255f,
                primaryB = (primaryHex and 0xFF) / 255f,
                secondaryR = ((secondaryHex shr 16) and 0xFF) / 255f,
                secondaryG = ((secondaryHex shr 8) and 0xFF) / 255f,
                secondaryB = (secondaryHex and 0xFF) / 255f,
                accentR = ((accentHex shr 16) and 0xFF) / 255f,
                accentG = ((accentHex shr 8) and 0xFF) / 255f,
                accentB = (accentHex and 0xFF) / 255f
            )
        }
    }
}
