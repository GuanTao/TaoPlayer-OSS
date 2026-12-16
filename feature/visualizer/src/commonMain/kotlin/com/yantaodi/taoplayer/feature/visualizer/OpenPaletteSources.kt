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

import com.yantaodi.taoplayer.feature.visualizer.resources.*
import org.jetbrains.compose.resources.StringResource

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import com.yantaodi.taoplayer.core.model.AtmosphereConfig
import com.yantaodi.taoplayer.core.model.AudioFrameMetrics
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.VisualPalette
import kotlin.math.exp
import kotlin.math.roundToInt

/** The palette sources of the open stage. */
object OpenPaletteSources {

    const val ALBUM_ART = "ALBUM_ART"
    const val CABIN_AMBIENT = "CABIN_AMBIENT"
    const val SPECTRAL_WARMTH = "SPECTRAL_WARMTH"

    /** The cover's colors (Palette of the artwork, else the track's accent colors). */
    val AlbumArt: PaletteSource = object : PaletteSource {
        override val id = ALBUM_ART

        @Composable
        override fun label() = stringResource(Res.string.color_source_album_art)

        override fun palette(
            config: AtmosphereConfig,
            track: AudioTrack?,
            extractedArtPalette: VisualPalette?,
            frameKey: Any?
        ): VisualPalette = extractedArtPalette ?: run {
            val primary = track?.accentColorHex ?: 0xFF00E5FF
            val secondary = track?.secondaryColorHex ?: 0xFF9B5DE5
            VisualPalette.fromHex(
                bgHex = 0xFF03050D,
                primaryHex = primary,
                secondaryHex = secondary,
                accentHex = complementaryBrightHex(primary, secondary)
            )
        }
    }

    /** The cabin ambient color the user picked. */
    val CabinAmbient: PaletteSource = object : PaletteSource {
        override val id = CABIN_AMBIENT

        @Composable
        override fun label() = stringResource(Res.string.color_source_cabin_ambient)

        override fun palette(
            config: AtmosphereConfig,
            track: AudioTrack?,
            extractedArtPalette: VisualPalette?,
            frameKey: Any?
        ): VisualPalette {
            val cabin = config.selectedCabinColor
            return VisualPalette.fromHex(
                bgHex = 0xFF03050C,
                primaryHex = cabin.primaryHex,
                secondaryHex = cabin.secondaryHex,
                accentHex = cabin.accentHex
            )
        }
    }

    /**
     * Follows the timbre without judging the music (docs/ARCHITECTURE.md): dark, soft sound gives warm
     * colors, bright, strong sound cool ones. Only the open signals (spectral centroid, RMS).
     */
    val SpectralWarmth: PaletteSource = object : PaletteSource {
        // One stage renders at a time; its GL thread is the only caller
        private val tracker = WarmthTracker()

        override val id = SPECTRAL_WARMTH

        @Composable
        override fun label() = stringResource(Res.string.color_source_spectral_warmth)

        override fun frameKey(metrics: AudioFrameMetrics): Any = tracker.update(metrics)

        override fun palette(
            config: AtmosphereConfig,
            track: AudioTrack?,
            extractedArtPalette: VisualPalette?,
            frameKey: Any?
        ): VisualPalette = WarmthTracker.paletteFor((frameKey as? Int) ?: WarmthTracker.START_STEP)
    }

    val all: List<PaletteSource> = listOf(AlbumArt, CabinAmbient, SpectralWarmth)

    private fun complementaryBrightHex(primaryHex: Long, secondaryHex: Long): Long {
        val pr = (primaryHex shr 16) and 0xFF
        val pg = (primaryHex shr 8) and 0xFF
        val pb = primaryHex and 0xFF
        val sr = (secondaryHex shr 16) and 0xFF
        val sg = (secondaryHex shr 8) and 0xFF
        val sb = secondaryHex and 0xFF
        val r = (((255 - pr) * 0.35 + sr * 0.55 + 90).toInt()).coerceIn(60, 255)
        val g = (((255 - pg) * 0.35 + sg * 0.55 + 90).toInt()).coerceIn(60, 255)
        val b = (((255 - pb) * 0.35 + sb * 0.55 + 90).toInt()).coerceIn(60, 255)
        return (0xFFL shl 24) or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
    }
}

/**
 * The "coolness" of the music as one of [STEPS] + 1 steps (0 = warmest), for [OpenPaletteSources.SpectralWarmth].
 *
 * The raw value mixes the spectral centroid (60 %) and the RMS energy (40 %). It is smoothed with a
 * time constant of [TIME_CONSTANT_S] seconds and the step moves only once the smoothed value is
 * [HYSTERESIS] past the step's edge, so drums or a voice coming in do not flip the colors; the
 * renderer's 1.5 s palette fade does the rest. Frames the analyzer did not produce (timestamp 0,
 * silence) leave it where it is.
 */
internal class WarmthTracker {
    private var smoothed = START_STEP.toFloat() / STEPS
    private var step = START_STEP
    private var lastTimestampNs = 0L

    fun update(metrics: AudioFrameMetrics): Int {
        val ts = metrics.timestampNs
        if (ts == 0L || ts == lastTimestampNs || !metrics.isActive) return step
        val dt = if (lastTimestampNs == 0L) 0f else ((ts - lastTimestampNs) / 1e9f).coerceIn(0f, MAX_STEP_S)
        lastTimestampNs = ts
        val alpha = 1f - exp(-dt / TIME_CONSTANT_S)
        smoothed += (coolness(metrics.spectralCentroid, metrics.rmsEnergy) - smoothed) * alpha
        val scaled = smoothed * STEPS
        if (scaled > step + 0.5f + HYSTERESIS * STEPS || scaled < step - 0.5f - HYSTERESIS * STEPS) {
            step = scaled.roundToInt().coerceIn(0, STEPS)
        }
        return step
    }

    companion object {
        const val STEPS = 8
        const val START_STEP = 4
        const val TIME_CONSTANT_S = 6f
        const val HYSTERESIS = 0.05f
        private const val MAX_STEP_S = 0.5f

        fun coolness(centroid: Float, energy: Float): Float {
            val bright = ((centroid - 0.25f) / 0.35f).coerceIn(0f, 1f)
            val strong = ((energy - 0.15f) / 0.50f).coerceIn(0f, 1f)
            return bright * 0.6f + strong * 0.4f
        }

        // Warm: amber, rose, gold. Cool: cyan, cobalt, violet.
        private val WARM = longArrayOf(0xFF0A0505, 0xFFFF8A3D, 0xFFE0457B, 0xFFFFD27A)
        private val COOL = longArrayOf(0xFF03060F, 0xFF22D3EE, 0xFF3B5BDB, 0xFFB388FF)

        fun paletteFor(step: Int): VisualPalette {
            val t = step.coerceIn(0, STEPS).toFloat() / STEPS
            return VisualPalette.fromHex(
                bgHex = mix(WARM[0], COOL[0], t),
                primaryHex = mix(WARM[1], COOL[1], t),
                secondaryHex = mix(WARM[2], COOL[2], t),
                accentHex = mix(WARM[3], COOL[3], t)
            )
        }

        private fun mix(a: Long, b: Long, t: Float): Long {
            fun ch(shift: Int): Long {
                val x = (a shr shift) and 0xFF
                val y = (b shr shift) and 0xFF
                return ((x + (y - x) * t).roundToInt().toLong() and 0xFF) shl shift
            }
            return (0xFFL shl 24) or ch(16) or ch(8) or ch(0)
        }
    }
}
