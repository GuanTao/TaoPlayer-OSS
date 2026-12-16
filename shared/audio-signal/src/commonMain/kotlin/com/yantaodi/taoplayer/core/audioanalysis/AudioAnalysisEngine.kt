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
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.yantaodi.taoplayer.shared.foundation.TaoClock
import com.yantaodi.taoplayer.shared.foundation.TaoLog
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Bridges ExoPlayer's audio rendering thread and the GPU visualizer thread.
 * - Audio thread calls [offerPcm16] lock-free with zero allocations.
 * - Dedicated background coroutine computes ~60Hz [AudioFrameMetrics].
 * - OpenGL thread polls [latestMetrics] lock-free via [AtomicReference].
 */
@OptIn(ExperimentalAtomicApi::class)
class AudioAnalysisEngine(
    private val fftSize: Int = 1024
) {
    // Must hold output latency + one FFT window: 262144 samples ≈ 5.9s @44.1kHz, 1.36s @192kHz (1 MB)
    private val ringBuffer = PcmRingBuffer(capacityPowerOfTwo = 262_144)
    private val latencyEstimator = OutputLatencyEstimator()
    private val analyzer = AudioFeatureAnalyzer(fftSize = fftSize)
    private val sampleWindow = FloatArray(fftSize)

    private val sampleRateHz = AtomicInt(44100)
    private val playbackActive = AtomicBoolean(false)
    private val visualizerVisible = AtomicBoolean(false)

    private val latestRef = AtomicReference(AudioFrameMetrics.SILENT)
    private val _metricsFlow = MutableStateFlow(AudioFrameMetrics.SILENT)
    val metricsFlow: StateFlow<AudioFrameMetrics> = _metricsFlow.asStateFlow()

    // Serialized dispatcher: AudioFeatureAnalyzer is NOT thread-safe. When the worker is cancelled and
    // immediately relaunched (fast pause/resume of the visualizer), the old loop may still be inside
    // analyze(); a single-parallelism dispatcher guarantees the two never run concurrently.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val analysisDispatcher = Dispatchers.Default.limitedParallelism(1)
    // A DSP bug must never take the process (and audio) down; the worker restarts on next visibility
    private val scope = CoroutineScope(
        SupervisorJob() + analysisDispatcher + CoroutineExceptionHandler { _, t ->
            TaoLog.e("TaoAudioAnalysis", "analysis worker failed: $t")
            publish(AudioFrameMetrics.SILENT)
        }
    )
    private val workerLock = WorkerLock()
    private var analysisJob: Job? = null

    val latestMetrics: AudioFrameMetrics
        get() = latestRef.load()

    fun configureAudioFormat(sampleRate: Int) {
        if (sampleRate > 0) {
            sampleRateHz.store(sampleRate)
        }
    }

    /**
     * Feeds one A/V sync measurement (see [OutputLatencyEstimator]). Call from a single thread,
     * e.g. the main-thread playback ticker.
     */
    fun onOutputPositionSample(processedMediaUs: Long, playbackPositionUs: Long): Boolean =
        latencyEstimator.onMeasurement(processedMediaUs, playbackPositionUs)

    /** Current estimate of how far the PCM tap leads the audible output. */
    val outputLeadUs: Long
        get() = latencyEstimator.leadUs

    /** The audio pipeline was flushed (seek / new stream): buffered samples no longer match playout. */
    fun onAudioStreamFlushed() {
        ringBuffer.clear()
    }

    fun setPlaybackActive(active: Boolean) {
        // Do NOT clear the ring on pause: with output-latency compensation, the buffered samples are
        // exactly what becomes audible right after resume (the AudioTrack keeps its buffer while
        // paused). Seeks / stream changes clear it via onAudioStreamFlushed().
        playbackActive.store(active)
        updateWorkerState()
    }

    /**
     * Freezes DSP computation when the visualizer UI is backgrounded or in Driving Mode.
     */
    fun setVisualizerVisible(visible: Boolean) {
        val wasVisible = visualizerVisible.exchange(visible)
        // While hidden, offerPcm16() drops input, so the ring still holds the window from when the
        // visualizer was last shown (possibly minutes ago, another track). Without this, the first
        // frames after re-showing would analyze that stale audio.
        if (visible && !wasVisible) ringBuffer.clear()
        updateWorkerState()
    }

    /**
     * Zero-allocation hot path called on the audio thread.
     * Downmixes interleaved little-endian 16-bit PCM in `pcm[offset until offset + length]` to
     * mono floats in [-1f, 1f]. On the JVM / Android, the `ByteBuffer` overload in jvmMain reads
     * the decoder's buffer in place with the same arithmetic.
     */
    fun offerPcm16(pcm: ByteArray, offset: Int, length: Int, channelCount: Int) {
        if (!acceptsPcm) return
        val channels = channelCount.coerceAtLeast(1)
        val bytesPerFrame = channels * 2
        val limit = offset + length
        var pos = offset
        val invChannels = 1f / (channels * 32768f)

        while (pos + bytesPerFrame <= limit) {
            var sum = 0f
            for (ch in 0 until channels) {
                val lo = pcm[pos].toInt() and 0xFF
                val hi = pcm[pos + 1].toInt()
                val sample16 = (hi shl 8) or lo
                sum += sample16
                pos += 2
            }
            pushMono(sum * invChannels)
        }
    }

    /** PCM is dropped while the visualizer is hidden (see [setVisualizerVisible]). */
    internal val acceptsPcm: Boolean
        get() = visualizerVisible.load()

    internal fun pushMono(sample: Float) = ringBuffer.push(sample)

    internal fun readLatestForTest(dest: FloatArray): Boolean = ringBuffer.readLatest(dest)

    fun reset() {
        ringBuffer.clear()
        // Run on the analysis dispatcher so it never races with an in-flight analyze() call
        scope.launch {
            analyzer.reset()
            publish(AudioFrameMetrics.SILENT)
        }
    }

    private fun updateWorkerState() = workerLock.withLock {
        val shouldRun = visualizerVisible.load()
        if (shouldRun) {
            if (analysisJob?.isActive != true) {
                analysisJob = scope.launch {
                    var hudCounter = 0
                    var idleFrames = 0
                    while (isActive && visualizerVisible.load()) {
                        val nowNs = TaoClock.monotonicNanos()
                        // Analyze the window the listener is hearing NOW, not the newest decoded one
                        val delaySamples = (outputLeadUs * sampleRateHz.load() / 1_000_000L).toInt()
                        val analyzed = playbackActive.load() &&
                            ringBuffer.readLatest(sampleWindow, delaySamples)
                        val metrics = if (analyzed) {
                            analyzer.analyze(
                                pcmSamples = sampleWindow,
                                sampleRateHz = sampleRateHz.load(),
                                timestampNs = nowNs
                            )
                        } else {
                            analyzer.decayTowardsSilence(nowNs)
                        }

                        latestRef.store(metrics)
                        // Throttle Compose HUD updates to ~15Hz while OpenGL polls lock-free at 60Hz.
                        hudCounter = (hudCounter + 1) % 4
                        if (hudCounter == 0) {
                            _metricsFlow.value = metrics
                        }
                        // Once paused and fully decayed (~2s), drop to ~10Hz: the GL shader keeps
                        // animating on its own clock, so 60Hz DSP while silent is wasted CPU.
                        idleFrames = if (analyzed || playbackActive.load()) 0 else idleFrames + 1
                        delay(if (idleFrames > IDLE_FRAMES_BEFORE_THROTTLE) 100L else 16L)
                    }
                }
            }
        } else {
            analysisJob?.cancel()
            analysisJob = null
        }
    }

    private companion object {
        const val IDLE_FRAMES_BEFORE_THROTTLE = 120
    }

    private fun publish(metrics: AudioFrameMetrics) {
        latestRef.store(metrics)
        _metricsFlow.value = metrics
    }
}
