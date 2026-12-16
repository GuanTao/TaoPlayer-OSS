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

import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Lock-free Single-Producer Single-Consumer (SPSC) ring buffer for mono float PCM samples.
 * Producer (ExoPlayer AudioProcessor thread) never blocks and performs zero heap allocations.
 */
@OptIn(ExperimentalAtomicApi::class)
class PcmRingBuffer(capacityPowerOfTwo: Int = 8192) {
    init {
        require(capacityPowerOfTwo > 0 && (capacityPowerOfTwo and (capacityPowerOfTwo - 1)) == 0) {
            "Capacity must be a power of two"
        }
    }

    private val capacity = capacityPowerOfTwo
    private val mask = capacity - 1
    private val buffer = FloatArray(capacity)

    private val writeIndex = AtomicLong(0L)
    private val readIndex = AtomicLong(0L)

    // Write index at the last clear(); samples written before it are considered stale
    private val clearMark = AtomicLong(0L)

    /**
     * Pushes a single mono sample in [-1f, 1f]. Overwrites oldest unread data gracefully if full.
     */
    fun push(sample: Float) {
        val w = writeIndex.load()
        buffer[(w and mask.toLong()).toInt()] = sample
        writeIndex.store(w + 1L)
    }

    /**
     * Copies [dest.size] samples ending [delaySamples] before the newest sample into [dest], in
     * chronological order. `delaySamples = 0` returns the most recent window.
     *
     * Returns false unless at least `delaySamples + dest.size` fresh samples have been written since
     * creation / last [clear], i.e. the requested window has not been produced yet.
     */
    fun readLatest(dest: FloatArray, delaySamples: Int = 0): Boolean {
        val w = writeIndex.load()
        val delay = delaySamples.coerceIn(0, maxDelaySamples(dest.size))
        if (w - clearMark.load() < delay.toLong() + dest.size) return false
        val start = w - delay - dest.size
        for (i in dest.indices) {
            dest[i] = buffer[((start + i) and mask.toLong()).toInt()]
        }
        readIndex.store(w)
        return true
    }

    /** Largest delay that still leaves a safety margin against the producer overwriting the window. */
    fun maxDelaySamples(windowSize: Int): Int = (capacity - windowSize - capacity / 8).coerceAtLeast(0)

    fun availableNewSamples(): Long {
        return (writeIndex.load() - readIndex.load()).coerceAtLeast(0L)
    }

    /**
     * Marks all previously written samples as stale (e.g. on pause / track change), so the
     * analyzer does not keep re-analyzing an old window after playback resumes.
     */
    fun clear() {
        val w = writeIndex.load()
        clearMark.store(w)
        readIndex.store(w)
    }
}
