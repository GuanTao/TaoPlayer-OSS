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
import com.yantaodi.taoplayer.core.model.AtmospherePreset
import com.yantaodi.taoplayer.core.model.AudioFrameMetrics
import com.yantaodi.taoplayer.core.model.LuxuryAmbientColors
import com.yantaodi.taoplayer.core.model.VisualPalette
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.Test

class VisualPaletteResolverTest {

    @Test
    fun albumArtSourcePrefersExtractedPaletteOverFallback() {
        val extracted = VisualPalette.fromHex(
            bgHex = 0xFF03050D,
            primaryHex = 0xFFFF3366,
            secondaryHex = 0xFF1122EE,
            accentHex = 0xFF00FFAA
        )
        val config = AtmosphereConfig(preset = AtmospherePreset.AURORA_FLOW)

        val resolved = VisualPaletteResolver.resolve(OpenPaletteSources.AlbumArt, config, track = null, extractedArtPalette = extracted)

        assertEquals(extracted.primaryR, resolved.primaryR, 0.001f)
        assertEquals(extracted.primaryG, resolved.primaryG, 0.001f)
        assertEquals(extracted.accentB, resolved.accentB, 0.001f)
    }

    @Test
    fun cabinAmbientUsesThePickedColor() {
        val config = AtmosphereConfig(selectedCabinColorIndex = 2)
        val resolved = VisualPaletteResolver.resolve(OpenPaletteSources.CabinAmbient, config, track = null)
        val cabin = LuxuryAmbientColors.options[2]
        assertEquals(((cabin.primaryHex shr 16) and 0xFF) / 255f, resolved.primaryR, 0.001f)
    }

    @Test
    fun midnightOledEnforcesTrueDarkBackground() {
        val config = AtmosphereConfig(preset = AtmospherePreset.MIDNIGHT_OLED)
        for (source in OpenPaletteSources.all) {
            val resolved = VisualPaletteResolver.resolve(source, config, track = null, frameKey = WarmthTracker.STEPS)
            assertTrue(resolved.bgR < 0.02f && resolved.bgG < 0.02f && resolved.bgB < 0.02f, source.id)
        }
    }

    @Test
    fun openStageDefaultsToSpectralWarmthAndFallsBackToItForUnknownIds() {
        val sources = PaletteSources(StageExtension.NONE)
        assertSame(OpenPaletteSources.SpectralWarmth, sources.resolve(null))
        // Written by an extension this build does not have
        assertSame(OpenPaletteSources.SpectralWarmth, sources.resolve("MUSIC_MOOD"))
        assertSame(OpenPaletteSources.AlbumArt, sources.resolve("ALBUM_ART"))
        assertSame(OpenPaletteSources.CabinAmbient, sources.resolve("CABIN_AMBIENT"))
        assertEquals(listOf("ALBUM_ART", "CABIN_AMBIENT", "SPECTRAL_WARMTH"), sources.all.map { it.id })
    }

    @Test
    fun anExtensionAddsSourcesAndItsDefault() {
        val mine = object : PaletteSource {
            override val id = "MINE"
            @androidx.compose.runtime.Composable
            override fun label() = "mine"
            override fun palette(config: AtmosphereConfig, track: com.yantaodi.taoplayer.core.model.AudioTrack?, extractedArtPalette: VisualPalette?, frameKey: Any?) =
                VisualPalette.fromHex(0, 0, 0, 0)
        }
        val sources = PaletteSources(object : StageExtension {
            override val paletteSources = listOf(mine)
            override val defaultPaletteSource = "MINE"
        })
        assertSame(mine, sources.resolve(null))
        assertSame(mine, sources.resolve("SOMETHING_ELSE"))
        assertSame(OpenPaletteSources.SpectralWarmth, sources.resolve("SPECTRAL_WARMTH"))
        assertEquals(4, sources.all.size)
    }
}

class WarmthTrackerTest {

    private fun frame(tsMs: Long, centroid: Float, rms: Float) = AudioFrameMetrics(
        timestampNs = tsMs * 1_000_000L,
        spectralCentroid = centroid,
        rmsEnergy = rms,
        isActive = true
    )

    /** [seconds] of frames at 15 Hz. Returns the step after them. */
    private fun WarmthTracker.feed(fromMs: Long, seconds: Int, centroid: Float, rms: Float): Int {
        var step = 0
        for (i in 0 until seconds * 15) step = update(frame(fromMs + i * 66L, centroid, rms))
        return step
    }

    @Test
    fun darkSoftMusicTurnsWarmAndBrightStrongMusicCool() {
        val tracker = WarmthTracker()
        assertEquals(0, tracker.feed(1_000, seconds = 40, centroid = 0.15f, rms = 0.1f))
        assertEquals(WarmthTracker.STEPS, tracker.feed(50_000, seconds = 40, centroid = 0.7f, rms = 0.8f))
    }

    @Test
    fun aShortBurstDoesNotChangeTheColors() {
        val tracker = WarmthTracker()
        val start = tracker.feed(1_000, seconds = 20, centroid = 0.42f, rms = 0.4f)
        // One second of drums and cymbals, then back
        tracker.feed(21_000, seconds = 1, centroid = 0.8f, rms = 0.9f)
        assertEquals(start, tracker.feed(22_000, seconds = 1, centroid = 0.42f, rms = 0.4f))
    }

    @Test
    fun valuesNearAStepEdgeDoNotFlicker() {
        val tracker = WarmthTracker()
        // Hover around the edge between two steps: the step settles once and stays
        val settled = tracker.feed(1_000, seconds = 30, centroid = 0.45f, rms = 0.38f)
        val seen = mutableSetOf<Int>()
        var t = 31_000L
        repeat(20) { i ->
            val c = if (i % 2 == 0) 0.47f else 0.43f
            seen += tracker.feed(t, seconds = 2, centroid = c, rms = 0.38f)
            t += 2_000
        }
        assertEquals(setOf(settled), seen)
    }

    @Test
    fun silenceAndRepeatedFramesKeepTheStep() {
        val tracker = WarmthTracker()
        val step = tracker.feed(1_000, seconds = 30, centroid = 0.15f, rms = 0.1f)
        assertEquals(step, tracker.update(AudioFrameMetrics.SILENT))
        val same = frame(31_000, 0.9f, 0.9f)
        tracker.update(same)
        repeat(100) { assertEquals(step, tracker.update(same)) }
    }

    @Test
    fun palettesGoFromWarmToCool() {
        val warm = WarmthTracker.paletteFor(0)
        val cool = WarmthTracker.paletteFor(WarmthTracker.STEPS)
        assertTrue(warm.primaryR > warm.primaryB)
        assertTrue(cool.primaryB > cool.primaryR)
    }
}
