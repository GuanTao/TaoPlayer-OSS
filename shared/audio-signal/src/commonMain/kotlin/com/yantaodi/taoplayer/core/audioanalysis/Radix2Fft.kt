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

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Zero-allocation in-place Cooley-Tukey Radix-2 FFT with precomputed Hann window and twiddle tables.
 */
class Radix2Fft(val size: Int = 1024) {
    init {
        require(size >= 64 && (size and (size - 1)) == 0) {
            "FFT size must be a power of two >= 64"
        }
    }

    private val hannWindow = FloatArray(size) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (size - 1)))).toFloat()
    }
    private val bitReverse = IntArray(size)
    private val cosTable = FloatArray(size / 2)
    private val sinTable = FloatArray(size / 2)

    private val real = FloatArray(size)
    private val imag = FloatArray(size)

    init {
        val bits = size.countTrailingZeroBits()
        for (i in 0 until size) {
            bitReverse[i] = reverseLowBits(i, bits)
        }
        for (i in 0 until size / 2) {
            val angle = -2.0 * PI * i / size
            cosTable[i] = cos(angle).toFloat()
            sinTable[i] = sin(angle).toFloat()
        }
    }

    /**
     * Computes single-sided magnitude spectrum (size / 2 bins) from [pcmSamples] into [outMagnitudes].
     */
    fun computeMagnitudes(pcmSamples: FloatArray, outMagnitudes: FloatArray) {
        require(pcmSamples.size >= size)
        require(outMagnitudes.size >= size / 2)

        for (i in 0 until size) {
            val rev = bitReverse[i]
            real[rev] = pcmSamples[i] * hannWindow[i]
            imag[rev] = 0f
        }

        var halfStep = 1
        while (halfStep < size) {
            val step = halfStep shl 1
            val tableStride = size / step
            var groupStart = 0
            while (groupStart < size) {
                var k = 0
                for (pair in 0 until halfStep) {
                    val idx1 = groupStart + pair
                    val idx2 = idx1 + halfStep
                    val c = cosTable[k]
                    val s = sinTable[k]
                    val tr = real[idx2] * c - imag[idx2] * s
                    val ti = real[idx2] * s + imag[idx2] * c
                    real[idx2] = real[idx1] - tr
                    imag[idx2] = imag[idx1] - ti
                    real[idx1] += tr
                    imag[idx1] += ti
                    k += tableStride
                }
                groupStart += step
            }
            halfStep = step
        }

        val scale = 2.0f / size
        val half = size / 2
        for (i in 0 until half) {
            // sqrt instead of hypot: hypot is a slow double-precision overflow-safe routine, and
            // windowed PCM in [-1, 1] cannot overflow a float square
            val re = real[i]
            val im = imag[i]
            outMagnitudes[i] = sqrt(re * re + im * im) * scale
        }
    }
}

/** The lowest [bits] bits of [value] in reverse order (= `Integer.reverse(value) ushr (32 - bits)` for value < 2^bits). */
internal fun reverseLowBits(value: Int, bits: Int): Int {
    var v = value
    var r = 0
    repeat(bits) {
        r = (r shl 1) or (v and 1)
        v = v ushr 1
    }
    return r
}
