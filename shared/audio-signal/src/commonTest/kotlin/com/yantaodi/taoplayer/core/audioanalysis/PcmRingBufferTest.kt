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
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PcmRingBufferTest {

    @Test
    fun readLatest_returnsMostRecentWindowInOrder() {
        val ring = PcmRingBuffer(16)
        for (i in 1..20) ring.push(i.toFloat())
        val out = FloatArray(4)
        assertTrue(ring.readLatest(out))
        assertContentEquals(floatArrayOf(17f, 18f, 19f, 20f), out)
    }

    /** Regression: after pause/track change the analyzer kept re-analyzing the stale window. */
    @Test
    fun clear_marksOldSamplesStaleUntilAFullFreshWindowArrives() {
        val ring = PcmRingBuffer(16)
        for (i in 1..8) ring.push(i.toFloat())
        ring.clear()

        val out = FloatArray(4)
        assertFalse(ring.readLatest(out))

        for (i in 100..102) ring.push(i.toFloat())
        assertFalse(ring.readLatest(out), "3 fresh samples are not a full window")

        ring.push(103f)
        assertTrue(ring.readLatest(out))
        assertContentEquals(floatArrayOf(100f, 101f, 102f, 103f), out)
    }
}

class PcmRingBufferDelayTest {

    @Test
    fun readLatest_withDelayReturnsOlderWindow() {
        val ring = PcmRingBuffer(64)
        for (i in 1..40) ring.push(i.toFloat())
        val out = FloatArray(4)
        // newest is 40; a 10-sample output lead means the audible window ends at 30
        assertTrue(ring.readLatest(out, delaySamples = 10))
        assertContentEquals(floatArrayOf(27f, 28f, 29f, 30f), out)
    }

    @Test
    fun readLatest_withDelayWaitsUntilAudibleWindowExists() {
        val ring = PcmRingBuffer(64)
        for (i in 1..12) ring.push(i.toFloat())
        val out = FloatArray(4)
        // delay 10 + window 4 = 14 samples needed; the audible window has not been produced yet
        assertFalse(ring.readLatest(out, delaySamples = 10))
        ring.push(13f); ring.push(14f)
        assertTrue(ring.readLatest(out, delaySamples = 10))
        assertContentEquals(floatArrayOf(1f, 2f, 3f, 4f), out)
    }

    @Test
    fun readLatest_delayIsClampedSoProducerCannotOverwriteWindow() {
        val ring = PcmRingBuffer(64)
        for (i in 1..500) ring.push(i.toFloat())
        val out = FloatArray(4)
        assertTrue(ring.readLatest(out, delaySamples = 10_000))
        val maxDelay = ring.maxDelaySamples(4) // 64 - 4 - 8 = 52
        assertEquals(52, maxDelay)
        val expectedEnd = 500 - maxDelay
        assertContentEquals(floatArrayOf(expectedEnd - 3f, expectedEnd - 2f, expectedEnd - 1f, expectedEnd.toFloat()), out)
    }
}
