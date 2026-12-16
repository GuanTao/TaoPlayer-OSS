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

package com.yantaodi.taoplayer.core.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Pass-through Media3 AudioProcessor that hands decoded 16-bit PCM frames to its [PcmTap]
 * subscribers (the visualizer analysis, the passive analysis) without requiring RECORD_AUDIO
 * permission and without altering the audio output stream.
 *
 * It also tracks the media time of the newest processed sample ([processedPositionUs]) so the
 * runtime can measure how far this tap runs ahead of the audible output (A/V sync).
 */
@OptIn(UnstableApi::class)
class TapAudioProcessor : BaseAudioProcessor() {

    // Added / removed from any thread, iterated on the playback thread
    private val taps = CopyOnWriteArrayList<PcmTap>()
    // Format of the configured stream, replayed to taps added later (0: none yet)
    @Volatile
    private var configuredSampleRate = 0

    fun addTap(tap: PcmTap) {
        taps += tap
        configuredSampleRate.takeIf { it > 0 }?.let(tap::configure)
    }

    fun removeTap(tap: PcmTap) {
        taps -= tap
    }

    // Touched only on the playback thread
    private var anchorUs: Long = C.TIME_UNSET
    private var framesSinceFlush: Long = 0L

    private val processedPositionUsRef = AtomicLong(C.TIME_UNSET)

    /**
     * Media time (relative to the current item, like Player.currentPosition) of the newest sample
     * that passed through this processor, or [C.TIME_UNSET] if unknown. Thread-safe.
     */
    fun processedPositionUs(): Long = processedPositionUsRef.get()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        configuredSampleRate = inputAudioFormat.sampleRate
        taps.forEach { it.configure(inputAudioFormat.sampleRate) }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val format = inputAudioFormat
        taps.forEach { it.offerPcm16(inputBuffer, format.channelCount) }

        if (anchorUs != C.TIME_UNSET && format.bytesPerFrame > 0 && format.sampleRate > 0) {
            framesSinceFlush += remaining / format.bytesPerFrame
            processedPositionUsRef.set(anchorUs + framesSinceFlush * 1_000_000L / format.sampleRate)
        }

        val out = replaceOutputBuffer(remaining)
        out.put(inputBuffer)
        out.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        // DefaultAudioSink passes the media position of the first sample after the flush. The
        // argument-less flush() uses DEFAULT, whose offset is meaningless: treat it as unknown.
        anchorUs = if (streamMetadata === AudioProcessor.StreamMetadata.DEFAULT) {
            C.TIME_UNSET
        } else {
            streamMetadata.positionOffsetUs
        }
        framesSinceFlush = 0L
        processedPositionUsRef.set(anchorUs)
        taps.forEach { it.onFlush() }
    }

    override fun onReset() {
        anchorUs = C.TIME_UNSET
        framesSinceFlush = 0L
        processedPositionUsRef.set(C.TIME_UNSET)
    }
}
