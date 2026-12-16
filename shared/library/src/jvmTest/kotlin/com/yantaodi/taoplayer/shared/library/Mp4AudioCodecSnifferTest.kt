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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.io.ByteArrayOutputStream

class Mp4AudioCodecSnifferTest {

    private fun box(type: String, vararg children: ByteArray): ByteArray {
        val body = children.fold(ByteArray(0)) { acc, c -> acc + c }
        return u32(8 + body.size) + type.toByteArray(Charsets.US_ASCII) + body
    }

    private fun u32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun raw(n: Int) = ByteArray(n)

    private fun trak(handler: String, codec: String) = box(
        "trak",
        box("tkhd", raw(84)),
        box(
            "mdia",
            box("mdhd", raw(24)),
            box("hdlr", raw(8), handler.toByteArray(Charsets.US_ASCII), raw(13)),
            box(
                "minf",
                box("smhd", raw(8)),
                box("dinf", box("dref", raw(8))),
                box(
                    "stbl",
                    box("stsd", raw(4), u32(1), u32(36), codec.toByteArray(Charsets.US_ASCII), raw(28)),
                    box("stts", raw(8))
                )
            )
        )
    )

    private val ftyp = box("ftyp", "M4A ".toByteArray(), raw(8))

    private class Counting(private val data: ByteArray) : Mp4AudioCodecSniffer.RandomRead {
        var reads = 0
        override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            reads++
            if (position >= data.size) return -1
            val n = minOf(length.toLong(), data.size - position).toInt()
            System.arraycopy(data, position.toInt(), buffer, offset, n)
            return n
        }
    }

    private fun sniff(file: ByteArray): Pair<String?, Int> {
        val source = Counting(file)
        return Mp4AudioCodecSniffer.sniff(file.size.toLong(), source) to source.reads
    }

    @Test
    fun alacWithMoovFirstIsOneRead() {
        val file = ftyp + box("moov", box("mvhd", raw(100)), trak("soun", "alac")) + box("mdat", raw(500_000))
        val (codec, reads) = sniff(file)
        assertEquals(Mp4AudioCodecSniffer.MIME_ALAC, codec)
        assertEquals(1, reads)
    }

    @Test
    fun aacWithMoovAfterMdatSkipsTheAudioData() {
        val file = ftyp + box("mdat", raw(2_000_000)) + box("moov", box("mvhd", raw(100)), trak("soun", "mp4a"))
        val (codec, reads) = sniff(file)
        assertEquals(Mp4AudioCodecSniffer.MIME_AAC, codec)
        assertTrue(reads <= 3, "$reads reads")
    }

    @Test
    fun largeCoverBeforeTheTrackIsSkipped() {
        val udta = box("udta", box("meta", raw(4), box("ilst", box("covr", raw(600_000)))))
        val file = ftyp + box("moov", box("mvhd", raw(100)), udta, trak("soun", "alac")) + box("mdat", raw(1000))
        val (codec, reads) = sniff(file)
        assertEquals(Mp4AudioCodecSniffer.MIME_ALAC, codec)
        assertTrue(reads <= 3, "$reads reads")
    }

    @Test
    fun nonSoundTracksAreIgnored() {
        val file = ftyp + box("moov", box("mvhd", raw(100)), trak("vide", "avc1"), trak("soun", "alac"))
        assertEquals(Mp4AudioCodecSniffer.MIME_ALAC, sniff(file).first)
    }

    @Test
    fun largeSizeMdatIsSkipped() {
        val mdat = u32(1) + "mdat".toByteArray() + raw(4) + u32(16 + 3000) + raw(3000)
        val file = ftyp + mdat + box("moov", trak("soun", "fLaC"))
        assertEquals("audio/flac", sniff(file).first)
    }

    @Test
    fun unknownCodecTruncatedAndGarbageGiveNull() {
        assertNull(sniff(ftyp + box("moov", trak("soun", "ac-3"))).first)
        val full = ftyp + box("moov", box("mvhd", raw(100)), trak("soun", "alac"))
        assertNull(sniff(full.copyOf(full.size - 60)).first)
        assertNull(sniff(ByteArray(0)).first)
        assertNull(sniff(ByteArrayOutputStream().apply { repeat(1000) { write(0xFF) } }.toByteArray()).first)
        // A box claiming a size smaller than its header
        assertNull(sniff(ftyp + u32(4) + "moov".toByteArray()).first)
    }
}
