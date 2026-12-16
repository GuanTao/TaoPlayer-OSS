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

import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.audioanalysis.offerPcm16
import java.nio.ByteBuffer

/**
 * A subscriber of the decoded PCM (docs/ARCHITECTURE.md, extension point 5): the open visualizer analysis
 * and the closed passive analysis each subscribe separately. Called on the playback thread.
 */
interface PcmTap {
    /** A new 16-bit PCM stream format. */
    fun configure(sampleRate: Int)

    /** 16-bit little-endian PCM; read it without moving the buffer's position. */
    fun offerPcm16(buffer: ByteBuffer, channelCount: Int)

    /** The stream was flushed (seek, track change). */
    fun onFlush() {}
}

/** Feeds the visualizer's [AudioAnalysisEngine]. */
class AnalysisEnginePcmTap(private val engine: AudioAnalysisEngine) : PcmTap {
    override fun configure(sampleRate: Int) = engine.configureAudioFormat(sampleRate)
    override fun offerPcm16(buffer: ByteBuffer, channelCount: Int) = engine.offerPcm16(buffer, channelCount)
    override fun onFlush() = engine.onAudioStreamFlushed()
}
