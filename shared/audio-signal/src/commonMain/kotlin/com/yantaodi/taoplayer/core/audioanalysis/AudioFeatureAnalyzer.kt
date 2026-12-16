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

import com.yantaodi.taoplayer.core.model.AudioFrameMetrics
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pure Kotlin real-time audio feature analyzer.
 * Extracts 32 logarithmic FFT spectrum bands, macro frequency energies, transient beat pulse,
 * BPM estimate and spectral brightness. Mood inference is not part of the open analyzer
 * (docs/ARCHITECTURE.md, extension points); it is derived from these outputs elsewhere.
 */
class AudioFeatureAnalyzer(
    private val fftSize: Int = 1024
) {
    private companion object {
        const val BAND_COUNT = AudioFrameMetrics.SPECTRUM_BAND_COUNT
        const val MIN_BAND_HZ = 35.0
        const val MAX_BAND_HZ = 14000.0
    }

    private val fft = Radix2Fft(fftSize)

    // Log-spaced band edges (35 Hz -> 14 kHz) depend only on the band index: computed once instead of
    // 64 pow() calls per analysis frame.
    private val bandLowHz = FloatArray(BAND_COUNT) { band -> bandEdgeHz(band) }
    private val bandHighHz = FloatArray(BAND_COUNT) { band -> bandEdgeHz(band + 1) }
    private val magnitudes = FloatArray(fftSize / 2)
    private val prevLowBins = FloatArray(32)

    // Pre-allocated smoothed 32-band spectrum + double buffer for lock-free GL handoff
    private val smoothSpectrum = FloatArray(BAND_COUNT)
    private val exportBufA = FloatArray(BAND_COUNT)
    private val exportBufB = FloatArray(BAND_COUNT)
    private var useBufA = true

    private var smoothSubBass = 0f
    private var smoothBass = 0f
    private var smoothMid = 0f
    private var smoothTreble = 0f
    private var smoothRms = 0f
    private var smoothCentroid = 0.35f

    private var agcPeak = 0.12f
    private var fluxAverage = 0.01f
    private var beatPulse = 0f
    private var lastBeatNs = 0L
    private var estimatedBpm = 104f

    fun reset() {
        smoothSubBass = 0f
        smoothBass = 0f
        smoothMid = 0f
        smoothTreble = 0f
        smoothRms = 0f
        smoothCentroid = 0.35f
        agcPeak = 0.12f
        fluxAverage = 0.01f
        beatPulse = 0f
        lastBeatNs = 0L
        estimatedBpm = 104f
        prevLowBins.fill(0f)
        smoothSpectrum.fill(0f)
        exportBufA.fill(0f)
        exportBufB.fill(0f)
    }

    /**
     * Smoothly decays active visual parameters toward rest when playback is paused.
     */
    fun decayTowardsSilence(timestampNs: Long): AudioFrameMetrics {
        smoothSubBass *= 0.88f
        smoothBass *= 0.88f
        smoothMid *= 0.88f
        smoothTreble *= 0.88f
        smoothRms *= 0.88f
        beatPulse *= 0.85f
        for (i in 0 until BAND_COUNT) {
            smoothSpectrum[i] *= 0.86f
        }
        val outSpectrum = copyToNextExportBuffer()
        return AudioFrameMetrics(
            timestampNs = timestampNs,
            subBass = smoothSubBass,
            bass = smoothBass,
            mid = smoothMid,
            treble = smoothTreble,
            rmsEnergy = smoothRms,
            beatPulse = beatPulse,
            estimatedBpm = estimatedBpm,
            spectralCentroid = smoothCentroid,
            isActive = smoothRms > 0.005f,
            spectrumBands = outSpectrum
        )
    }

    /**
     * Analyzes [pcmSamples] (length >= [fftSize]) at [sampleRateHz] and returns smoothed visual metrics.
     */
    fun analyze(
        pcmSamples: FloatArray,
        sampleRateHz: Int,
        timestampNs: Long
    ): AudioFrameMetrics {
        val sr = sampleRateHz.coerceIn(8000, 192000)

        var sumSq = 0f
        for (i in 0 until fftSize) {
            val s = pcmSamples[i]
            sumSq += s * s
        }
        val rawRms = sqrt(sumSq / fftSize)

        fft.computeMagnitudes(pcmSamples, magnitudes)

        val binHz = sr.toFloat() / fftSize.toFloat()
        val rawSubBass = bandEnergy(20f, 65f, binHz)
        val rawBass = bandEnergy(65f, 250f, binHz)
        val rawMid = bandEnergy(250f, 2000f, binHz)
        val rawTreble = bandEnergy(2000f, 14000f, binHz)

        val frameMax = max(max(rawSubBass, rawBass), max(rawMid, rawTreble))
        agcPeak = if (frameMax > agcPeak) {
            agcPeak * 0.85f + frameMax * 0.15f
        } else {
            max(0.055f, agcPeak * 0.996f)
        }
        val invGain = 1f / agcPeak

        val normSub = compressLog(rawSubBass * invGain * 1.20f)
        val normBass = compressLog(rawBass * invGain * 1.15f)
        val normMid = compressLog(rawMid * invGain * 1.25f)
        val normTreble = compressLog(rawTreble * invGain * 1.65f)
        val normRms = (rawRms * 2.8f).coerceIn(0f, 1f)

        smoothSubBass = smoothFollow(smoothSubBass, normSub, attack = 0.58f, release = 0.15f)
        smoothBass = smoothFollow(smoothBass, normBass, attack = 0.55f, release = 0.16f)
        smoothMid = smoothFollow(smoothMid, normMid, attack = 0.45f, release = 0.18f)
        smoothTreble = smoothFollow(smoothTreble, normTreble, attack = 0.62f, release = 0.24f)
        smoothRms = smoothFollow(smoothRms, normRms, attack = 0.35f, release = 0.12f)

        // 32 logarithmically spaced spectrum bands (35 Hz -> 14,000 Hz) with gentle perceptual treble tilt
        for (band in 0 until BAND_COUNT) {
            val f0 = bandLowHz[band]
            val f1 = bandHighHz[band]
            val tiltBoost = 1.0f + (band.toFloat() / BAND_COUNT) * 1.15f
            val e = bandEnergy(f0, max(f1, f0 + binHz), binHz)
            val normBand = compressLog(e * invGain * tiltBoost * 1.35f)
            smoothSpectrum[band] = smoothFollow(smoothSpectrum[band], normBand, attack = 0.60f, release = 0.19f)
        }
        val outSpectrum = copyToNextExportBuffer()

        // Low-frequency spectral flux beat detector
        var flux = 0f
        val maxFluxBin = ((260f / binHz).toInt()).coerceIn(2, prevLowBins.size - 1)
        for (i in 1..maxFluxBin) {
            val diff = magnitudes[i] - prevLowBins[i]
            if (diff > 0f) flux += diff
            prevLowBins[i] = magnitudes[i]
        }
        fluxAverage = fluxAverage * 0.94f + flux * 0.06f

        val refractoryNs = 230_000_000L
        val isBeat = flux > max(0.018f, fluxAverage * 1.60f) &&
            rawRms > 0.02f &&
            (timestampNs - lastBeatNs) > refractoryNs

        if (isBeat) {
            if (lastBeatNs > 0L) {
                val intervalMs = (timestampNs - lastBeatNs) / 1_000_000f
                if (intervalMs in 330f..1100f) {
                    val instantBpm = 60_000f / intervalMs
                    estimatedBpm = (estimatedBpm * 0.85f + instantBpm * 0.15f).coerceIn(60f, 180f)
                }
            }
            lastBeatNs = timestampNs
            beatPulse = 1.0f
        } else {
            beatPulse *= 0.86f
        }

        // Spectral centroid for tone warmth vs brightness
        var weightedFreq = 0f
        var magSum = 0f
        val half = magnitudes.size
        for (i in 1 until half) {
            val m = magnitudes[i]
            weightedFreq += i * binHz * m
            magSum += m
        }
        val centroidHz = if (magSum > 1e-5f) weightedFreq / magSum else 1000f
        val normCentroid = ((centroidHz - 250f) / 3600f).coerceIn(0f, 1f)
        smoothCentroid = smoothCentroid * 0.92f + normCentroid * 0.08f

        return AudioFrameMetrics(
            timestampNs = timestampNs,
            subBass = smoothSubBass,
            bass = smoothBass,
            mid = smoothMid,
            treble = smoothTreble,
            rmsEnergy = smoothRms,
            beatPulse = beatPulse,
            estimatedBpm = estimatedBpm,
            spectralCentroid = smoothCentroid,
            isActive = rawRms > 0.002f,
            spectrumBands = outSpectrum
        )
    }

    private fun bandEdgeHz(edge: Int): Float =
        (MIN_BAND_HZ * (MAX_BAND_HZ / MIN_BAND_HZ).pow(edge.toDouble() / BAND_COUNT)).toFloat()

    private fun copyToNextExportBuffer(): FloatArray {
        val target = if (useBufA) exportBufA else exportBufB
        useBufA = !useBufA
        smoothSpectrum.copyInto(target, destinationOffset = 0, startIndex = 0, endIndex = BAND_COUNT)
        return target
    }

    private fun bandEnergy(minHz: Float, maxHz: Float, binHz: Float): Float {
        val startBin = (minHz / binHz).toInt().coerceIn(1, magnitudes.size - 1)
        val endBin = (maxHz / binHz).toInt().coerceIn(startBin, magnitudes.size - 1)
        var sumSq = 0f
        val count = (endBin - startBin + 1).coerceAtLeast(1)
        for (i in startBin..endBin) {
            val m = magnitudes[i]
            sumSq += m * m
        }
        return sqrt(sumSq / count)
    }

    private fun compressLog(x: Float): Float {
        val clamped = x.coerceAtLeast(0f)
        return (ln(1f + clamped * 2.6f) / ln(3.6f)).coerceIn(0f, 1f)
    }

    private fun smoothFollow(current: Float, target: Float, attack: Float, release: Float): Float {
        val alpha = if (target > current) attack else release
        return current + (target - current) * alpha
    }
}
