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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin

/**
 * Endurance & concurrency stress tests ensuring automotive-grade DSP stability over long drives:
 * - Zero NaN/Infinity across clipping, silence, DC offset, and high-energy bursts
 * - Strict [0, 1] bounding across all 32 spectrum bands and beat metrics
 * - Lock-free SPSC PcmRingBuffer thread safety under sustained concurrent producer/consumer load
 */
class DspEnduranceStressTest {

    @Test
    fun sustainedLongRunAnalysisNeverProducesNaNOrOutOfRangeValues() {
        val analyzer = AudioFeatureAnalyzer()
        val sampleRate = 44100
        val frame = FloatArray(1024)

        // Simulate 1,500 consecutive FFT windows cycling through extreme automotive audio conditions
        for (step in 0 until 1500) {
            when (step % 5) {
                0 -> frame.fill(0f) // Pure silence
                1 -> frame.fill(1.0f) // Hard positive DC clipping
                2 -> frame.fill(-1.0f) // Hard negative DC clipping
                3 -> { // Heavy bass kick burst
                    for (i in frame.indices) {
                        val t = (step * 1024 + i).toDouble() / sampleRate
                        frame[i] = (sin(2.0 * PI * 58.0 * t) * 0.98).toFloat()
                    }
                }
                4 -> { // Broadband harmonic sweep
                    for (i in frame.indices) {
                        val t = (step * 1024 + i).toDouble() / sampleRate
                        val s = sin(2.0 * PI * 220.0 * t) * 0.4 +
                            sin(2.0 * PI * 1800.0 * t) * 0.35 +
                            sin(2.0 * PI * 7400.0 * t) * 0.25
                        frame[i] = s.toFloat()
                    }
                }
            }

            val m = analyzer.analyze(
                pcmSamples = frame,
                sampleRateHz = sampleRate,
                timestampNs = step * 16_000_000L
            )

            assertFalse(m.subBass.isNaN() || m.subBass.isInfinite())
            assertFalse(m.bass.isNaN() || m.bass.isInfinite())
            assertFalse(m.mid.isNaN() || m.mid.isInfinite())
            assertFalse(m.treble.isNaN() || m.treble.isInfinite())
            assertFalse(m.rmsEnergy.isNaN() || m.rmsEnergy.isInfinite())
            assertFalse(m.beatPulse.isNaN() || m.beatPulse.isInfinite())
            assertFalse(m.estimatedBpm.isNaN() || m.estimatedBpm.isInfinite())

            assertTrue(m.subBass in 0f..1f)
            assertTrue(m.bass in 0f..1f)
            assertTrue(m.mid in 0f..1f)
            assertTrue(m.treble in 0f..1f)
            assertTrue(m.rmsEnergy in 0f..1f)
            assertTrue(m.beatPulse in 0f..1f)
            assertEquals(32, m.spectrumBands.size)
            for (band in m.spectrumBands) {
                assertFalse(band.isNaN() || band.isInfinite())
                assertTrue(band in 0f..1f)
            }
        }
    }

    @Test
    fun spscPcmRingBufferRemainsConsistentUnderConcurrentProducerConsumerLoad() {
        val ring = PcmRingBuffer(capacityPowerOfTwo = 8192)
        val totalSamples = 200_000
        val failed = AtomicBoolean(false)
        val doneLatch = CountDownLatch(2)

        val producer = Thread {
            try {
                for (i in 0 until totalSamples) {
                    val sample = ((i % 1024) / 512f) - 1f
                    ring.push(sample)
                }
            } catch (_: Throwable) {
                failed.set(true)
            } finally {
                doneLatch.countDown()
            }
        }

        val consumer = Thread {
            try {
                val out = FloatArray(1024)
                var reads = 0
                while (reads < 300) {
                    if (ring.readLatest(out)) {
                        for (v in out) {
                            if (v.isNaN() || v < -1.01f || v > 1.01f) {
                                failed.set(true)
                            }
                        }
                        reads++
                    } else {
                        Thread.yield()
                    }
                }
            } catch (_: Throwable) {
                failed.set(true)
            } finally {
                doneLatch.countDown()
            }
        }

        producer.start()
        consumer.start()
        assertTrue(doneLatch.await(10, TimeUnit.SECONDS))
        assertFalse(failed.get())
    }
}
