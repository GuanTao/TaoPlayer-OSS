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

package com.yantaodi.taoplayer.shared.library

/**
 * Tells which codec an MP4 audio file (.m4a) holds. The extension and MediaStore only say
 * "audio/mp4", which is AAC or ALAC (Apple Lossless) alike, so the format badge showed AAC for both.
 *
 * Walks the box tree moov → trak → mdia (sound handler) → minf → stbl → stsd and reads the first
 * sample entry's four-character code. Box headers are read through a 4 KB block cache: with moov
 * at the front this is one read, with moov after mdat (FFmpeg's default) two or three. Other boxes,
 * such as mdat or a large cover in udta, are skipped by their size, never read.
 */
object Mp4AudioCodecSniffer {

    /** Media3's MIME types for the codecs, so a refined track still reads as audio. */
    const val MIME_ALAC = "audio/alac"
    const val MIME_AAC = "audio/mp4a-latm"

    /** MIME types MP4 audio arrives with, before sniffing. */
    val CONTAINER_MIME_TYPES = setOf("audio/mp4", "audio/x-m4a", "audio/m4a")

    private val CODECS = mapOf(
        "alac" to MIME_ALAC,
        "mp4a" to MIME_AAC,
        "fLaC" to "audio/flac",
        "Opus" to "audio/opus",
    )

    fun interface RandomRead {
        /** Reads up to [length] bytes at [position] into [buffer] at [offset]; returns the count, or -1 at the end. */
        fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int
    }

    /** The codec's MIME type, or null when it is not one of the above or the file cannot be parsed. */
    fun sniff(fileLength: Long, source: RandomRead): String? = runCatching {
        val r = BlockReader(fileLength, source)
        val moov = r.child(0, fileLength, "moov") ?: return null
        var pos = moov.payload
        var steps = 0
        while (pos + 8 <= moov.end && steps++ < MAX_CHILDREN) {
            val box = r.box(pos, moov.end) ?: break
            if (box.type == "trak") codecOf(r, box)?.let { return it }
            pos = box.end
        }
        null
    }.getOrNull()

    private fun codecOf(r: BlockReader, trak: Box): String? {
        val mdia = r.child(trak.payload, trak.end, "mdia") ?: return null
        val hdlr = r.child(mdia.payload, mdia.end, "hdlr") ?: return null
        // version/flags (4), pre_defined (4), handler_type
        if (r.fourcc(hdlr.payload + 8) != "soun") return null
        val minf = r.child(mdia.payload, mdia.end, "minf") ?: return null
        val stbl = r.child(minf.payload, minf.end, "stbl") ?: return null
        val stsd = r.child(stbl.payload, stbl.end, "stsd") ?: return null
        // version/flags (4), entry_count (4), then the first entry: size (4), format (4)
        if (r.u32(stsd.payload + 4) < 1) return null
        return CODECS[r.fourcc(stsd.payload + 12)]
    }

    private class Box(val type: String, val payload: Long, val end: Long)

    private class BlockReader(private val length: Long, private val source: RandomRead) {
        private val block = ByteArray(BLOCK_SIZE)
        private var blockStart = -1L
        private var blockLength = 0
        private var reads = 0

        fun child(start: Long, end: Long, type: String): Box? {
            var pos = start
            var steps = 0
            while (pos + 8 <= end && steps++ < MAX_CHILDREN) {
                val box = box(pos, end) ?: return null
                if (box.type == type) return box
                pos = box.end
            }
            return null
        }

        /** The box at [pos], clamped to its parent's [parentEnd]; null if malformed. */
        fun box(pos: Long, parentEnd: Long): Box? {
            val size32 = u32(pos)
            val type = fourcc(pos + 4)
            val (size, header) = when (size32) {
                0L -> (parentEnd - pos) to 8L // to the end of the parent (or file)
                1L -> u64(pos + 8) to 16L
                else -> size32 to 8L
            }
            if (size < header) return null
            return Box(type, pos + header, minOf(pos + size, parentEnd))
        }

        fun fourcc(pos: Long): String = CharArray(4) { byte(pos + it).toChar() }.concatToString()

        fun u32(pos: Long): Long = (0 until 4).fold(0L) { v, i -> (v shl 8) or byte(pos + i).toLong() }

        private fun u64(pos: Long): Long = (u32(pos) shl 32) or u32(pos + 4)

        private fun byte(pos: Long): Int {
            if (pos < 0 || pos >= length) throw IndexOutOfBoundsException("Past the end at $pos")
            if (pos < blockStart || pos >= blockStart + blockLength) load(pos - pos % BLOCK_SIZE)
            val index = (pos - blockStart).toInt()
            if (index >= blockLength) throw IndexOutOfBoundsException("Short read at $pos")
            return block[index].toInt() and 0xFF
        }

        private fun load(start: Long) {
            if (++reads > MAX_READS) throw IllegalStateException("Too many reads")
            val want = minOf(BLOCK_SIZE.toLong(), length - start).toInt()
            var got = 0
            while (got < want) {
                val n = source.read(start + got, block, got, want - got)
                if (n <= 0) break
                got += n
            }
            blockStart = start
            blockLength = got
        }
    }

    private const val BLOCK_SIZE = 4096
    private const val MAX_CHILDREN = 64
    private const val MAX_READS = 16
}
