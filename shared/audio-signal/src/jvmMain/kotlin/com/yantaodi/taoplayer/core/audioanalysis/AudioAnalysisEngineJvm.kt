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

import java.nio.ByteBuffer

/**
 * Zero-allocation hot path called on ExoPlayer's audio thread.
 * Downmixes interleaved little-endian 16-bit PCM between the buffer's position and limit to mono
 * floats in [-1f, 1f]. Reads in place (absolute gets), so the buffer's position is not moved and
 * direct buffers need no copy.
 */
fun AudioAnalysisEngine.offerPcm16(buffer: ByteBuffer, channelCount: Int) {
    if (!acceptsPcm) return
    val channels = channelCount.coerceAtLeast(1)
    val bytesPerFrame = channels * 2
    val startPos = buffer.position()
    val limit = buffer.limit()
    var pos = startPos
    val invChannels = 1f / (channels * 32768f)

    while (pos + bytesPerFrame <= limit) {
        var sum = 0f
        for (ch in 0 until channels) {
            val lo = buffer.get(pos).toInt() and 0xFF
            val hi = buffer.get(pos + 1).toInt()
            val sample16 = (hi shl 8) or lo
            sum += sample16
            pos += 2
        }
        pushMono(sum * invChannels)
    }
}
