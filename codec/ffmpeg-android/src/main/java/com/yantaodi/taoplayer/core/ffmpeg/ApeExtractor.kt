/*
 * Copyright 2026 Yantao Digital Intelligence Inc
 *
 * This file is a port of libavformat/ape.c from FFmpeg (https://ffmpeg.org) and is
 * licensed, like FFmpeg, under the GNU Lesser General Public License.
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library (codec/ffmpeg-android/LICENSE); if not,
 * write to the Free Software Foundation, Inc., 51 Franklin Street,
 * Fifth Floor, Boston, MA 02110-1301 USA
 */

@file:OptIn(UnstableApi::class)

package com.yantaodi.taoplayer.core.ffmpeg

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput

/**
 * Monkey's Audio (.ape) extractor, a port of FFmpeg's libavformat/ape.c (LGPL 2.1+): reads the
 * descriptor, header and seek table, then hands each frame to FFmpeg's "ape" decoder in the same
 * packet layout the FFmpeg demuxer produces (nblocks, skip, frame bytes) with the same 6-byte
 * extradata (file version, compression level, format flags).
 *
 * Frames are padded to 4 bytes and may overlap the next frame by up to 3 bytes, so each frame is
 * peeked whole and only the bytes up to the next frame's start are consumed.
 */
class ApeExtractor : Extractor {

    private class Frame(var pos: Long, var size: Long, var skip: Int, val nblocks: Int, val pts: Long)

    private lateinit var output: ExtractorOutput
    private lateinit var track: TrackOutput
    private var frames: Array<Frame> = emptyArray()
    private var sampleRate = 0
    private var current = 0
    private var buffer = ByteArray(0)

    override fun sniff(input: ExtractorInput): Boolean {
        val junk = peekId3v2Size(input)
        if (junk > 0 && !input.advancePeekPosition(junk, true)) return false
        val header = ByteArray(6)
        if (!input.peekFully(header, 0, 6, true)) return false
        return header[0] == 'M'.code.toByte() && header[1] == 'A'.code.toByte() &&
            header[2] == 'C'.code.toByte() && header[3] == ' '.code.toByte() &&
            header.u16At(4) in MIN_VERSION..MAX_VERSION
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (frames.isEmpty()) {
            readHeader(input)
            current = 0
        }
        if (current >= frames.size) return Extractor.RESULT_END_OF_INPUT
        val frame = frames[current]
        // Truncated file (the seek table lists frames past its end): stop cleanly, like FFmpeg.
        // Seeking there would fail to open the source.
        val length = input.length
        if (length != C.LENGTH_UNSET.toLong() && frame.pos >= length) return Extractor.RESULT_END_OF_INPUT
        if (input.position != frame.pos) {
            seekPosition.position = frame.pos
            return Extractor.RESULT_SEEK
        }

        // Peek the frame (the last one may end early: FFmpeg also sends a short final packet)
        val size = frame.size.toInt()
        if (buffer.size < size + EXTRA_SIZE) buffer = ByteArray(size + EXTRA_SIZE)
        var got = 0
        while (got < size) {
            val n = input.peek(buffer, EXTRA_SIZE + got, size - got)
            if (n == C.RESULT_END_OF_INPUT) break
            got += n
        }
        if (got == 0) return Extractor.RESULT_END_OF_INPUT
        writeLe32(buffer, 0, frame.nblocks)
        writeLe32(buffer, 4, frame.skip)

        // Consume only up to the next frame (frames overlap by their 4-byte padding)
        val next = frames.getOrNull(current + 1)
        val consume = if (next != null) minOf((next.pos - frame.pos).toInt(), got) else got
        input.skipFully(consume)

        val sampleSize = got + EXTRA_SIZE
        track.sampleData(ParsableByteArray(buffer, sampleSize), sampleSize)
        track.sampleMetadata(frame.pts * C.MICROS_PER_SECOND / sampleRate, C.BUFFER_FLAG_KEY_FRAME, sampleSize, 0, null)
        current++
        return Extractor.RESULT_CONTINUE
    }

    override fun seek(position: Long, timeUs: Long) {
        if (frames.isEmpty()) return
        // A position from our SeekMap is a frame start; anything else (0 = restart) means frame 0
        val index = frames.indexOfFirst { it.pos == position }
        current = if (index >= 0) index else 0
    }

    override fun release() = Unit

    // FFmpeg ape_read_header, peek-only (see PeekReader)
    private fun readHeader(input: ExtractorInput) {
        input.resetPeekPosition()
        val junk = peekId3v2Size(input).toLong()
        val r = PeekReader(input)
        r.skip(junk)
        if (r.u32() != TAG_MAC) throw ParserException.createForMalformedContainer("No APE header", null)
        val fileVersion = r.u16()
        if (fileVersion !in MIN_VERSION..MAX_VERSION) {
            throw ParserException.createForUnsupportedContainerFeature("APE version $fileVersion")
        }

        val descriptorLength: Long
        var headerLength: Long
        var seekTableLength: Long
        val wavHeaderLength: Long
        val wavTailLength: Long
        val compressionType: Int
        val formatFlags: Int
        val blocksPerFrame: Long
        val finalFrameBlocks: Long
        val totalFrames: Long
        val bps: Int
        val channels: Int
        if (fileVersion >= 3980) {
            r.u16() // padding
            descriptorLength = r.u32()
            headerLength = r.u32()
            seekTableLength = r.u32()
            wavHeaderLength = r.u32()
            r.u32(); r.u32() // audio data length (low, high)
            wavTailLength = r.u32()
            r.skip(16) // MD5
            if (descriptorLength > 52) r.skip(descriptorLength - 52)
            compressionType = r.u16()
            formatFlags = r.u16()
            blocksPerFrame = r.u32()
            finalFrameBlocks = r.u32()
            totalFrames = r.u32()
            bps = r.u16()
            channels = r.u16()
            sampleRate = r.u32().toInt()
        } else {
            descriptorLength = 0
            headerLength = 32
            compressionType = r.u16()
            formatFlags = r.u16()
            channels = r.u16()
            sampleRate = r.u32().toInt()
            wavHeaderLength = r.u32()
            wavTailLength = r.u32()
            totalFrames = r.u32()
            finalFrameBlocks = r.u32()
            if (formatFlags and FLAG_HAS_PEAK_LEVEL != 0) {
                r.skip(4)
                headerLength += 4
            }
            if (formatFlags and FLAG_HAS_SEEK_ELEMENTS != 0) {
                seekTableLength = r.u32() * 4
                headerLength += 4
            } else {
                seekTableLength = totalFrames * 4
            }
            bps = when {
                formatFlags and FLAG_8_BIT != 0 -> 8
                formatFlags and FLAG_24_BIT != 0 -> 24
                else -> 16
            }
            blocksPerFrame = when {
                fileVersion >= 3950 -> 73728L * 4
                fileVersion >= 3900 || (fileVersion >= 3800 && compressionType >= 4000) -> 73728L
                else -> 9216L
            }
            if (formatFlags and FLAG_CREATE_WAV_HEADER == 0) r.skip(wavHeaderLength)
        }
        if (totalFrames <= 0 || totalFrames > MAX_FRAMES || sampleRate <= 0 || channels <= 0) {
            throw ParserException.createForMalformedContainer("Bad APE header", null)
        }
        if (seekTableLength / 4 < totalFrames) {
            throw ParserException.createForMalformedContainer("APE seek table too short", null)
        }

        val count = totalFrames.toInt()
        var firstFrame = junk + descriptorLength + headerLength + seekTableLength + wavHeaderLength
        if (fileVersion < 3810) firstFrame += totalFrames

        val list = ArrayList<Frame>(count)
        list.add(Frame(firstFrame, 0, 0, blocksPerFrame.toInt(), 0))
        r.u32() // seek table entry 0
        for (i in 1 until count) {
            val pos = r.u32() + junk
            list.add(Frame(pos, 0, ((pos - list[0].pos) and 3).toInt(), blocksPerFrame.toInt(), i * blocksPerFrame))
            list[i - 1].size = pos - list[i - 1].pos
        }
        // Same as FFmpeg (it skips the surplus entry count in bytes): the old-format bit table
        // below is read from where FFmpeg reads it
        r.skip(seekTableLength / 4 - totalFrames)

        val last = list[count - 1]
        list[count - 1] = Frame(last.pos, last.size, last.skip, finalFrameBlocks.toInt(), last.pts)
        val fileSize = input.length
        var finalSize = if (fileSize != C.LENGTH_UNSET.toLong() && fileSize > 0) {
            (fileSize - list[count - 1].pos - wavTailLength).let { it - (it and 3) }
        } else 0L
        if (finalSize <= 0) finalSize = finalFrameBlocks * 8
        list[count - 1].size = finalSize

        for (f in list) {
            if (f.skip != 0) {
                f.pos -= f.skip
                f.size += f.skip
            }
            if (f.size <= 0 || f.size > MAX_FRAME_SIZE) {
                throw ParserException.createForMalformedContainer("Bad APE frame size ${f.size}", null)
            }
            f.size = (f.size + 3) and 3L.inv()
        }
        if (fileVersion < 3810) {
            for (i in 0 until count) {
                val bits = r.u8()
                if (i > 0 && bits != 0) list[i - 1].size += 4
                list[i].skip = (list[i].skip shl 3) + bits
            }
        }
        input.resetPeekPosition()
        frames = list.toTypedArray()

        // Truncated file: count only the frames that start inside it (see read()). The player ends
        // a track when the position reaches its duration, so the missing frames would otherwise
        // play as silence.
        val presentFrames = if (fileSize != C.LENGTH_UNSET.toLong() && fileSize > 0) {
            frames.count { it.pos < fileSize }
        } else count
        val totalSamples = if (presentFrames < count) {
            presentFrames * blocksPerFrame
        } else {
            finalFrameBlocks + if (count > 1) blocksPerFrame * (count - 1) else 0
        }
        val durationUs = totalSamples * C.MICROS_PER_SECOND / sampleRate
        val extraData = ByteArray(6).also {
            writeLe16(it, 0, fileVersion)
            writeLe16(it, 2, compressionType)
            writeLe16(it, 4, formatFlags)
        }
        track = output.track(0, C.TRACK_TYPE_AUDIO)
        track.format(
            Format.Builder()
                .setContainerMimeType(CONTAINER_MIME)
                .setSampleMimeType(FfmpegLibrary.MIME_APE)
                .setChannelCount(channels)
                .setSampleRate(sampleRate)
                .setMaxInputSize(frames.maxOf { it.size }.toInt() + EXTRA_SIZE)
                .setInitializationData(listOf(extraData, codecParams(0, bps, 0)))
                .build()
        )
        output.endTracks()
        output.seekMap(object : SeekMap {
            override fun isSeekable(): Boolean = true
            override fun getDurationUs(): Long = durationUs
            override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
                val sample = timeUs * sampleRate / C.MICROS_PER_SECOND
                val i = (sample / blocksPerFrame).toInt().coerceIn(0, frames.lastIndex)
                val point = SeekPoint(frames[i].pts * C.MICROS_PER_SECOND / sampleRate, frames[i].pos)
                val next = frames.getOrNull(i + 1)
                return if (next == null || point.timeUs >= timeUs) SeekMap.SeekPoints(point)
                else SeekMap.SeekPoints(point, SeekPoint(next.pts * C.MICROS_PER_SECOND / sampleRate, next.pos))
            }
        })
    }

    private companion object {
        const val CONTAINER_MIME = "audio/x-ape"
        const val TAG_MAC = 0x2043414DL // "MAC " little-endian
        const val MIN_VERSION = 3800
        const val MAX_VERSION = 3990
        const val EXTRA_SIZE = 8
        const val MAX_FRAMES = 1L shl 24
        const val MAX_FRAME_SIZE = 64L shl 20
        const val FLAG_8_BIT = 1
        const val FLAG_HAS_PEAK_LEVEL = 4
        const val FLAG_24_BIT = 8
        const val FLAG_HAS_SEEK_ELEMENTS = 16
        const val FLAG_CREATE_WAV_HEADER = 32

        fun writeLe32(b: ByteArray, off: Int, v: Int) {
            for (i in 0 until 4) b[off + i] = (v ushr (8 * i)).toByte()
        }

        fun writeLe16(b: ByteArray, off: Int, v: Int) {
            b[off] = v.toByte()
            b[off + 1] = (v ushr 8).toByte()
        }
    }
}
