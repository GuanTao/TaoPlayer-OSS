/*
 * Copyright 2026 Yantao Digital Intelligence Inc
 *
 * This file is a port of libavformat/asfdec_f.c from FFmpeg (https://ffmpeg.org) and is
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
 * ASF extractor for Windows Media Audio files (.wma), following FFmpeg's libavformat/asfdec_f.c
 * (LGPL 2.1+): the first audio stream with a WMA format tag (0x160..0x163) is extracted and its
 * media objects are reassembled from the data packets (single / multiple payloads, fragments,
 * compressed payloads, audio-spread descrambling). Other streams are skipped. DRM (encrypted
 * streams) is not supported.
 *
 * Data packets have a fixed size, so each is peeked whole, parsed, then consumed: the loader can
 * resume after an I/O error at any packet start. Seeking jumps to the packet at the same fraction
 * of the play duration; samples carry the payload timestamps, so the player trims to the exact
 * position.
 */
class AsfExtractor : Extractor {

    private lateinit var output: ExtractorOutput
    private lateinit var track: TrackOutput

    private var headerRead = false
    private var streamNumber = -1
    private var packetSize = 0
    private var prerollMs = 0L
    private var dataStart = 0L
    private var dataEnd = Long.MAX_VALUE
    private var packetCount = 0L
    private var totalDurationUs = C.TIME_UNSET

    // Audio spread descrambling (FFmpeg ds_span / ds_packet_size / ds_chunk_size)
    private var dsSpan = 0
    private var dsPacketSize = 0
    private var dsChunkSize = 0

    // Media object being reassembled
    private var objectData: ByteArray? = null
    private var objectFilled = 0
    private var objectTimeMs = 0L

    private var packet = ByteArray(0)

    override fun sniff(input: ExtractorInput): Boolean {
        val guid = ByteArray(16)
        return input.peekFully(guid, 0, 16, true) && guid.contentEquals(GUID_HEADER)
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (!headerRead) {
            readHeader(input)
            headerRead = true
        }
        if (input.position < dataStart) {
            seekPosition.position = dataStart
            return Extractor.RESULT_SEEK
        }
        if (input.position + packetSize > dataEnd) return Extractor.RESULT_END_OF_INPUT
        if (packet.size < packetSize) packet = ByteArray(packetSize)
        // A truncated file ends in a partial packet: drop it and end cleanly (no I/O error)
        var got = 0
        while (got < packetSize) {
            val n = input.peek(packet, got, packetSize - got)
            if (n == C.RESULT_END_OF_INPUT) break
            got += n
        }
        if (got < packetSize) return Extractor.RESULT_END_OF_INPUT
        input.skipFully(packetSize)
        // A damaged packet costs its own audio only (FFmpeg also skips to the next packet)
        runCatching { parsePacket(ParsableByteArray(packet, packetSize)) }
        return Extractor.RESULT_CONTINUE
    }

    override fun seek(position: Long, timeUs: Long) {
        objectData = null
        objectFilled = 0
    }

    override fun release() = Unit

    // --- Header -------------------------------------------------------------------------------

    private fun readHeader(input: ExtractorInput) {
        input.resetPeekPosition()
        val r = PeekReader(input)
        if (!r.bytes(16).contentEquals(GUID_HEADER)) throw ParserException.createForMalformedContainer("No ASF header", null)
        val headerSize = r.u64()
        if (headerSize < 30 || headerSize > MAX_HEADER_SIZE) {
            throw ParserException.createForMalformedContainer("Bad ASF header size $headerSize", null)
        }
        val header = ParsableByteArray(r.bytes((headerSize - 24).toInt()))
        header.skipBytes(6) // object count, reserved

        var broadcast = false
        var playDuration100ns = 0L
        var format: Format? = null
        while (header.bytesLeft() >= 24) {
            val start = header.position
            val guid = ByteArray(16).also { header.readBytes(it, 0, 16) }
            val size = header.readLittleEndianLong()
            if (size < 24 || size > header.limit() - start) break
            when {
                guid.contentEquals(GUID_FILE_PROPERTIES) -> {
                    header.skipBytes(16 + 8 + 8) // file id, file size, creation date
                    packetCount = header.readLittleEndianLong()
                    playDuration100ns = header.readLittleEndianLong()
                    header.skipBytes(8) // send duration
                    prerollMs = header.readLittleEndianLong()
                    broadcast = header.readLittleEndianInt() and 1 != 0
                    packetSize = header.readLittleEndianInt()
                    val maxPacketSize = header.readLittleEndianInt()
                    if (packetSize != maxPacketSize) packetSize = 0 // variable size: unsupported
                }
                guid.contentEquals(GUID_STREAM_PROPERTIES) && format == null ->
                    format = parseStreamProperties(header, start + size.toInt())
            }
            header.position = start + size.toInt()
        }
        val audio = format ?: throw ParserException.createForUnsupportedContainerFeature("No WMA audio stream")
        if (packetSize <= 0 || packetSize > MAX_PACKET_SIZE) {
            throw ParserException.createForUnsupportedContainerFeature("ASF packet size $packetSize")
        }

        // Data object header: GUID, size, file id, total packets, reserved
        val dataGuid = r.bytes(16)
        if (!dataGuid.contentEquals(GUID_DATA)) throw ParserException.createForMalformedContainer("No ASF data object", null)
        val dataSize = r.u64()
        r.skip(16)
        val dataPackets = r.u64()
        r.skip(2)
        dataStart = r.position
        input.resetPeekPosition()
        if (dataSize >= 50) dataEnd = dataStart - 50 + dataSize
        if (packetCount <= 0 && dataPackets > 0) packetCount = dataPackets
        if (!broadcast && playDuration100ns > 0) {
            totalDurationUs = (playDuration100ns / 10 - prerollMs * 1000).coerceAtLeast(0)
        }
        // Truncated file (an interrupted copy or download): the player only ends a track once the
        // position reaches its duration, so the header's duration would play the missing part as
        // silence (a file with no packets at all: the whole length). Scale to the packets present.
        val length = input.length
        if (length != C.LENGTH_UNSET.toLong() && packetCount > 0 && totalDurationUs != C.TIME_UNSET) {
            val present = ((minOf(length, dataEnd) - dataStart) / packetSize).coerceAtLeast(0)
            if (present < packetCount) {
                totalDurationUs = (totalDurationUs.toDouble() * present / packetCount).toLong()
                packetCount = present
            }
        }

        track = output.track(0, C.TRACK_TYPE_AUDIO)
        track.format(audio)
        output.endTracks()
        val seekable = !broadcast && packetCount > 0 && totalDurationUs > 0
        output.seekMap(
            if (!seekable) SeekMap.Unseekable(totalDurationUs, dataStart)
            else object : SeekMap {
                override fun isSeekable(): Boolean = true
                override fun getDurationUs(): Long = totalDurationUs
                override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
                    val index = (timeUs.toDouble() / totalDurationUs * packetCount).toLong().coerceIn(0, packetCount - 1)
                    val pointTime = (index.toDouble() / packetCount * totalDurationUs).toLong()
                    return SeekMap.SeekPoints(SeekPoint(pointTime, dataStart + index * packetSize))
                }
            }
        )
    }

    private fun parseStreamProperties(h: ParsableByteArray, end: Int): Format? {
        val type = ByteArray(16).also { h.readBytes(it, 0, 16) }
        val errorCorrection = ByteArray(16).also { h.readBytes(it, 0, 16) }
        if (!type.contentEquals(GUID_AUDIO_MEDIA)) return null
        h.skipBytes(8) // time offset
        val typeSpecificLength = h.readLittleEndianInt()
        val errorCorrectionLength = h.readLittleEndianInt()
        val flags = h.readLittleEndianUnsignedShort()
        h.skipBytes(4)
        if (flags and 0x8000 != 0) return null // encrypted (DRM)
        if (typeSpecificLength < 16 || h.position + typeSpecificLength > end) return null

        val waveStart = h.position
        val tag = h.readLittleEndianUnsignedShort()
        val channels = h.readLittleEndianUnsignedShort()
        val sampleRate = h.readLittleEndianInt()
        val avgBytesPerSec = h.readLittleEndianInt()
        val blockAlign = h.readLittleEndianUnsignedShort()
        val bitsPerSample = h.readLittleEndianUnsignedShort()
        var extra = ByteArray(0)
        if (typeSpecificLength >= 18) {
            val cbSize = minOf(h.readLittleEndianUnsignedShort(), typeSpecificLength - 18)
            extra = ByteArray(cbSize).also { h.readBytes(it, 0, cbSize) }
        }
        h.position = waveStart + typeSpecificLength

        if (errorCorrection.contentEquals(GUID_AUDIO_SPREAD) && errorCorrectionLength >= 5 && h.position + 5 <= end) {
            dsSpan = h.readUnsignedByte()
            dsPacketSize = h.readLittleEndianUnsignedShort()
            dsChunkSize = h.readLittleEndianUnsignedShort()
            if (dsSpan > 1 && (dsChunkSize == 0 || dsPacketSize / dsChunkSize <= 1 || dsPacketSize % dsChunkSize != 0)) {
                dsSpan = 0
            }
        }

        val mime = when (tag) {
            0x160 -> FfmpegLibrary.MIME_WMA_V1
            0x161 -> FfmpegLibrary.MIME_WMA_V2
            0x162 -> FfmpegLibrary.MIME_WMA_PRO
            0x163 -> FfmpegLibrary.MIME_WMA_LOSSLESS
            else -> return null
        }
        streamNumber = flags and 0x7F
        val bitRate = avgBytesPerSec * 8
        return Format.Builder()
            .setContainerMimeType(CONTAINER_MIME)
            .setSampleMimeType(mime)
            .setChannelCount(channels)
            .setSampleRate(sampleRate)
            .setAverageBitrate(bitRate)
            .setMaxInputSize(maxOf(MAX_OBJECT_SIZE_HINT, dsPacketSize * maxOf(dsSpan, 1)))
            .setInitializationData(listOf(extra, codecParams(blockAlign, bitsPerSample, bitRate)))
            .build()
    }

    // --- Packets (FFmpeg asf_get_packet / asf_read_frame_header / asf_parse_packet) -------------

    private fun parsePacket(p: ParsableByteArray) {
        var flags = p.readUnsignedByte()
        if (flags and 0x80 != 0) { // error correction data
            if (flags and 0x60 == 0) p.skipBytes(flags and 0x0F)
            flags = p.readUnsignedByte()
        }
        val property = p.readUnsignedByte()
        val packetLength = readVar(p, flags shr 5, packetSize)
        readVar(p, flags shr 1, 0) // sequence
        var padding = readVar(p, flags shr 3, 0)
        val sendTimeMs = p.readLittleEndianUnsignedInt()
        p.skipBytes(2) // duration
        val multiple = flags and 0x01 != 0
        var payloads = 1
        var lengthType = 0x80
        if (multiple) {
            lengthType = p.readUnsignedByte()
            payloads = lengthType and 0x3F
        }
        if (packetLength in 1 until packetSize) padding += packetSize - packetLength
        val payloadEnd = packetSize - padding
        if (payloadEnd <= p.position) return

        repeat(payloads) {
            if (p.position >= payloadEnd) return
            val streamByte = p.readUnsignedByte()
            readVar(p, property shr 4, 0) // media object number
            val offsetInObject = readVar(p, property shr 2, 0)
            val replicated = readVar(p, property, 0)
            var objectSize = 0
            var objectTime = sendTimeMs
            var compressedDelta = -1
            when {
                replicated >= 8 -> {
                    objectSize = p.readLittleEndianInt()
                    objectTime = p.readLittleEndianUnsignedInt()
                    p.skipBytes(replicated - 8)
                }
                replicated == 1 -> compressedDelta = p.readUnsignedByte()
                replicated != 0 -> return
            }
            val payloadLength = if (multiple) readVar(p, lengthType shr 6, 0) else payloadEnd - p.position
            if (payloadLength <= 0 || p.position + payloadLength > payloadEnd + padding) return
            val payloadStart = p.position
            if (streamByte and 0x7F == streamNumber) {
                if (compressedDelta >= 0) {
                    // Compressed payload: whole objects, each prefixed by its length; the
                    // "offset" field is the first object's presentation time
                    var time = offsetInObject.toLong()
                    while (p.position < payloadStart + payloadLength) {
                        val size = p.readUnsignedByte()
                        if (size == 0 || p.position + size > payloadStart + payloadLength) break
                        val bytes = ByteArray(size).also { p.readBytes(it, 0, size) }
                        emit(bytes, time)
                        time += compressedDelta
                    }
                } else {
                    addFragment(p, payloadLength, objectSize, offsetInObject, objectTime)
                }
            }
            p.position = payloadStart + payloadLength
        }
    }

    private fun addFragment(p: ParsableByteArray, length: Int, objectSize: Int, offset: Int, timeMs: Long) {
        if (objectSize <= 0 || objectSize > MAX_OBJECT_SIZE) return
        var data = objectData
        if (offset == 0 || data == null || data.size != objectSize || offset + length > data.size) {
            if (offset != 0) {
                // Middle of an object we did not see start (e.g. right after a seek): drop it
                objectData = null
                return
            }
            data = ByteArray(objectSize)
            objectData = data
            objectFilled = 0
            objectTimeMs = timeMs
        }
        if (offset != objectFilled || offset + length > data.size) {
            objectData = null
            return
        }
        p.readBytes(data, offset, length)
        objectFilled += length
        if (objectFilled == data.size) {
            objectData = null
            emit(descramble(data), objectTimeMs)
        }
    }

    private fun descramble(data: ByteArray): ByteArray {
        if (dsSpan <= 1 || data.size != dsPacketSize * dsSpan) return data
        val out = ByteArray(data.size)
        var offset = 0
        while (offset < data.size) {
            val off = offset / dsChunkSize
            val row = off / dsSpan
            val col = off % dsSpan
            val idx = row + col * dsPacketSize / dsChunkSize
            System.arraycopy(data, idx * dsChunkSize, out, offset, dsChunkSize)
            offset += dsChunkSize
        }
        return out
    }

    private fun emit(bytes: ByteArray, timeMs: Long) {
        val timeUs = ((timeMs - prerollMs) * 1000).coerceAtLeast(0)
        track.sampleData(ParsableByteArray(bytes), bytes.size)
        track.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, bytes.size, 0, null)
    }

    private companion object {
        const val CONTAINER_MIME = "video/x-ms-asf"
        const val MAX_HEADER_SIZE = 32L shl 20 // header may embed cover art
        const val MAX_PACKET_SIZE = 1 shl 20
        const val MAX_OBJECT_SIZE = 1 shl 24
        const val MAX_OBJECT_SIZE_HINT = 64 * 1024

        /** FFmpeg DO_2BITS: a 0/1/2/4-byte little-endian field selected by the low two bits. */
        fun readVar(p: ParsableByteArray, bits: Int, default: Int): Int = when (bits and 3) {
            3 -> p.readLittleEndianInt()
            2 -> p.readLittleEndianUnsignedShort()
            1 -> p.readUnsignedByte()
            else -> default
        }

        /** ASF GUID bytes: first three fields little-endian, the rest as written. */
        fun guid(text: String): ByteArray {
            val hex = text.replace("-", "")
            val raw = ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            return byteArrayOf(
                raw[3], raw[2], raw[1], raw[0], raw[5], raw[4], raw[7], raw[6],
                raw[8], raw[9], raw[10], raw[11], raw[12], raw[13], raw[14], raw[15]
            )
        }

        val GUID_HEADER = guid("75B22630-668E-11CF-A6D9-00AA0062CE6C")
        val GUID_DATA = guid("75B22636-668E-11CF-A6D9-00AA0062CE6C")
        val GUID_FILE_PROPERTIES = guid("8CABDCA1-A947-11CF-8EE4-00C00C205365")
        val GUID_STREAM_PROPERTIES = guid("B7DC0791-A9B7-11CF-8EE6-00C00C205365")
        val GUID_AUDIO_MEDIA = guid("F8699E40-5B4D-11CF-A8FD-00805F5C442B")
        val GUID_AUDIO_SPREAD = guid("BFC3CD50-618F-11CF-8BB2-00AA00B4E220")
    }
}
