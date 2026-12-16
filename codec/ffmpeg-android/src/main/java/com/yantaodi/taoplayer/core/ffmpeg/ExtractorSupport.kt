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

@file:OptIn(UnstableApi::class)

package com.yantaodi.taoplayer.core.ffmpeg

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.ExtractorInput

/**
 * Little-endian reads through [ExtractorInput]'s peek API. Headers are parsed by peeking only, so
 * an I/O error halfway leaves nothing consumed: the loader retries from the same position and the
 * extractor parses the header again from its start.
 */
internal class PeekReader(private val input: ExtractorInput) {
    private val scratch = ByteArray(8)

    fun bytes(count: Int): ByteArray = ByteArray(count).also { input.peekFully(it, 0, count) }

    fun skip(count: Long) {
        var left = count
        while (left > 0) {
            val step = minOf(left, Int.MAX_VALUE.toLong()).toInt()
            input.advancePeekPosition(step)
            left -= step
        }
    }

    fun u8(): Int {
        input.peekFully(scratch, 0, 1)
        return scratch[0].toInt() and 0xFF
    }

    fun u16(): Int {
        input.peekFully(scratch, 0, 2)
        return scratch.u16At(0)
    }

    fun u32(): Long {
        input.peekFully(scratch, 0, 4)
        return scratch.u32At(0)
    }

    fun u64(): Long {
        input.peekFully(scratch, 0, 8)
        return scratch.u32At(0) or (scratch.u32At(4) shl 32)
    }

    val position: Long get() = input.peekPosition
}

internal fun ByteArray.u16At(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)

internal fun ByteArray.u32At(offset: Int): Long =
    (u16At(offset).toLong()) or (u16At(offset + 2).toLong() shl 16)

/** Codec parameters for [FfmpegAudioDecoder] (initializationData[1]): three little-endian ints. */
internal fun codecParams(blockAlign: Int, bitsPerCodedSample: Int, bitRate: Int): ByteArray {
    val out = ByteArray(12)
    intArrayOf(blockAlign, bitsPerCodedSample, bitRate).forEachIndexed { i, v ->
        for (b in 0 until 4) out[i * 4 + b] = (v ushr (8 * b)).toByte()
    }
    return out
}

/** Size of an ID3v2 tag at the peek position (0 if none); leaves the peek position unchanged. */
internal fun peekId3v2Size(input: ExtractorInput): Int {
    val header = ByteArray(10)
    if (!input.peekFully(header, 0, 10, true)) return 0
    input.resetPeekPosition()
    if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) return 0
    var size = 0
    for (i in 6..9) size = (size shl 7) or (header[i].toInt() and 0x7F)
    val footer = if (header[5].toInt() and 0x10 != 0) 10 else 0
    return 10 + size + footer
}
