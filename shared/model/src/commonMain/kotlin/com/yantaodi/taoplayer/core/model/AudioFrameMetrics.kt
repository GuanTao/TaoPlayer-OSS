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

/**
 * Real-time normalized audio analysis snapshot produced by the DSP engine and consumed lock-free by the GPU renderer.
 * Includes both macro bands and a 32-band logarithmic FFT spectrum for intricate multi-line/ribbon reactivity.
 */
class AudioFrameMetrics(
    val timestampNs: Long = 0L,
    val subBass: Float = 0f,
    val bass: Float = 0f,
    val mid: Float = 0f,
    val treble: Float = 0f,
    val rmsEnergy: Float = 0f,
    val beatPulse: Float = 0f,
    val estimatedBpm: Float = 100f,
    val spectralCentroid: Float = 0.35f,
    val isActive: Boolean = false,
    val spectrumBands: FloatArray = EMPTY_SPECTRUM
) {
    companion object {
        const val SPECTRUM_BAND_COUNT = 32
        private val EMPTY_SPECTRUM = FloatArray(SPECTRUM_BAND_COUNT)
        val SILENT = AudioFrameMetrics()
    }
}
