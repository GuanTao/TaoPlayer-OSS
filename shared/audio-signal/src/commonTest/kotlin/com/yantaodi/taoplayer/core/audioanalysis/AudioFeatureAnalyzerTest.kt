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

package com.yantaodi.taoplayer.core.audioanalysis

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.math.PI
import kotlin.math.sin

class AudioFeatureAnalyzerTest {

    private fun sineWave(freqHz: Float, sampleRate: Int = 44100, size: Int = 1024, amp: Float = 0.8f): FloatArray {
        return FloatArray(size) { i ->
            (sin(2.0 * PI * freqHz * i / sampleRate) * amp).toFloat()
        }
    }

    @Test
    fun `pure 110Hz sine wave dominates bass band`() {
        val analyzer = AudioFeatureAnalyzer(fftSize = 1024)
        val pcm = sineWave(freqHz = 110f)
        var metrics = analyzer.analyze(pcm, 44100, 1_000_000_000L)
        repeat(8) { idx ->
            metrics = analyzer.analyze(pcm, 44100, 1_000_000_000L + idx * 16_000_000L)
        }

        assertTrue(metrics.bass > metrics.mid, "Expected bass (${metrics.bass}) > mid (${metrics.mid})")
        assertTrue(metrics.bass > metrics.treble, "Expected bass (${metrics.bass}) > treble (${metrics.treble})")
    }

    @Test
    fun `pure 5000Hz sine wave dominates treble band`() {
        val analyzer = AudioFeatureAnalyzer(fftSize = 1024)
        val pcm = sineWave(freqHz = 5000f)
        var metrics = analyzer.analyze(pcm, 44100, 1_000_000_000L)
        repeat(8) { idx ->
            metrics = analyzer.analyze(pcm, 44100, 1_000_000_000L + idx * 16_000_000L)
        }

        assertTrue(metrics.treble > metrics.bass, "Expected treble (${metrics.treble}) > bass (${metrics.bass})")
    }

    @Test
    fun `sudden bass transient triggers beat pulse`() {
        val analyzer = AudioFeatureAnalyzer(fftSize = 1024)
        val quiet = FloatArray(1024) { 0f }
        val kick = sineWave(freqHz = 90f, amp = 0.95f)

        var ts = 1_000_000_000L
        repeat(10) {
            analyzer.analyze(quiet, 44100, ts)
            ts += 20_000_000L
        }
        val beatFrame = analyzer.analyze(kick, 44100, ts + 300_000_000L)
        assertTrue(beatFrame.beatPulse > 0.8f, "Expected beatPulse > 0.8 on sudden kick, got ${beatFrame.beatPulse}")
    }

    @Test
    fun `silence decay smoothly reduces energy`() {
        val analyzer = AudioFeatureAnalyzer(fftSize = 1024)
        val kick = sineWave(freqHz = 90f, amp = 0.9f)
        val active = analyzer.analyze(kick, 44100, 1_000_000_000L)
        var decayed = active
        repeat(30) { idx ->
            decayed = analyzer.decayTowardsSilence(1_100_000_000L + idx * 16_000_000L)
        }
        assertTrue(decayed.bass < active.bass * 0.1f, "Expected decayed bass (${decayed.bass}) < active bass (${active.bass})")
    }
}
