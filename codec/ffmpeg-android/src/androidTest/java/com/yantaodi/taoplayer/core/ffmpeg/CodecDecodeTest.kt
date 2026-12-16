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

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.math.abs
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.Adler32

/**
 * Decodes FFmpeg FATE samples through TaoExtractorsFactory + FfmpegAudioDecoder (the same path
 * the player uses) and compares with FFmpeg's own reference results (tests/ref/fate,
 * tests/fate/monkeysaudio.mak): bit-exact output means our APE extractor feeds the decoder exactly
 * like FFmpeg's demuxer. WMA has no reproducible reference, so it is checked for clean decoding,
 * duration and non-silence. Samples: codec/ffmpeg-android/fetch_test_samples.sh.
 */
@RunWith(AndroidJUnit4::class)
class CodecDecodeTest {

    private class Decoded(val format: Format, val pcm: ByteArray, val channels: Int, val sampleRate: Int, val durationUs: Long) {
        val frames get() = pcm.size / (2 * channels)
    }

    @Test fun alacIsBitExact() = assertMd5("inside.m4a", "d0beb768d860b4776358077dd9fcb1e9")

    @Test fun ape399IsBitExact() = assertMd5("luckynight-partial.ape", "a28d4e5f2192057f7d4bece870f40bd0")

    // FATE: crc of the first 73728 samples, all legacy versions decode to the same audio
    @Test fun ape380IsBitExact() = assertAdler("luckynight-mac380-c2000.ape", 73728, 0x5d08c17eL)

    @Test fun ape394ExtraHighIsBitExact() = assertAdler("luckynight-mac394b1-c4000.ape", 73728, 0x5d08c17eL)

    @Test fun ape24BitDecodes() = assertPlausible("sine-24bit-mac1326-c5000.ape")

    // Cut inside its first (450 KB) frame: three 4608-sample sub-frames decode, then the data ends
    @Test fun apeNoLegacyDecodes() = assertPlausible("NoLegacy-cut.ape", minFrames = 3 * 4608)

    @Test fun wmaV2Decodes() = assertPlausible("large_superframe.wma")

    // APE frames decode independently: after a seek through the SeekMap to frame 2 (73728
    // samples per frame), the output must equal the full decode from that frame on
    @Test fun apeSeekIsBitExact() {
        val name = "luckynight-partial.ape"
        val full = decode(name)
        val seeked = decode(name, seekUs = 2L * 73728 * 1_000_000 / 44100 + 1000)
        val offset = 2 * 73728 * 2 * full.channels
        assertTrue("seeked output empty", seeked.pcm.isNotEmpty())
        assertEquals(full.pcm.size - offset, seeked.pcm.size)
        assertTrue("seeked output differs", full.pcm.copyOfRange(offset, full.pcm.size).contentEquals(seeked.pcm))
    }

    // A seek lands on a packet boundary mid-object at worst: decoding resumes cleanly
    @Test fun wmaSeekDecodes() {
        val d = decode("luckynight-partial.wma", seekUs = 4_000_000)
        assertTrue("only ${d.frames} frames after seek", d.frames > d.sampleRate)
    }

    @Test fun wmaProDecodes() = assertPlausible("Beethovens_9th-1_small.wma")

    @Test fun wmaLosslessDecodes() = assertPlausible("luckynight-partial.wma")

    private fun assertMd5(name: String, expected: String) {
        val d = decode(name)
        val md5 = MessageDigest.getInstance("MD5").digest(d.pcm).joinToString("") { "%02x".format(it) }
        assertEquals("$name s16le md5", expected, md5)
    }

    private fun assertAdler(name: String, frames: Int, expected: Long) {
        val d = decode(name)
        val bytes = frames * 2 * d.channels
        assertTrue("$name decoded ${d.frames} frames", d.frames >= frames)
        val adler = Adler32().apply { update(d.pcm, 0, bytes) }.value
        assertEquals("$name adler32", expected, adler)
    }

    // Both FATE files are cut short of what their headers declare (WMA: 78 of 491 packets, 63 s;
    // APE: 37 frames listed, fewer present). The player ends a track when the position reaches the
    // duration, so the duration must cover only the audio present, not the header's
    @Test fun truncatedWmaDurationCoversOnlyTheDataPresent() = assertDurationMatchesAudio("luckynight-partial.wma")

    @Test fun truncatedApeDurationCoversOnlyTheDataPresent() = assertDurationMatchesAudio("luckynight-partial.ape")

    private fun assertDurationMatchesAudio(name: String) {
        val d = decode(name)
        val audioUs = d.frames * 1_000_000L / d.sampleRate
        // One packet / frame of slack: the last one present may be partial (APE frame: 6.7 s)
        val slackUs = if (name.endsWith(".ape")) 7_000_000L else 1_000_000L
        assertTrue("$name: duration ${d.durationUs} us, audio $audioUs us", abs(d.durationUs - audioUs) <= slackUs)
    }

    private fun assertPlausible(name: String, minFrames: Int = -1) {
        val d = decode(name)
        val min = if (minFrames > 0) minFrames else d.sampleRate / 2
        assertTrue("$name: only ${d.frames} frames", d.frames >= min)
        var energy = 0.0
        for (i in 0 until d.pcm.size / 2) {
            val s = (d.pcm[2 * i].toInt() and 0xFF) or (d.pcm[2 * i + 1].toInt() shl 8)
            energy += s.toDouble() * s
        }
        assertTrue("$name: silent", energy / (d.pcm.size / 2) > 10.0)
        assertEquals("$name sample rate", d.format.sampleRate, d.sampleRate)
    }

    private fun decode(name: String, seekUs: Long = -1): Decoded {
        val file = sample(name)
        val (format, samples, durationUs) = extract(file, seekUs)
        val decoder = FfmpegAudioDecoder(format, 4, 4, maxOf(format.maxInputSize, 64 * 1024), false)
        val out = ByteArrayOutputStream()
        try {
            var next = 0
            var inputEnded = false
            while (true) {
                if (!inputEnded) {
                    val input = decoder.dequeueInputBuffer()
                    if (input != null) {
                        if (next == samples.size) {
                            input.setFlags(C.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            val (timeUs, bytes) = samples[next++]
                            input.ensureSpaceForWrite(bytes.size)
                            input.data!!.put(bytes)
                            input.timeUs = timeUs
                            input.flip()
                        }
                        decoder.queueInputBuffer(input)
                    }
                }
                val output = decoder.dequeueOutputBuffer()
                if (output == null) {
                    Thread.sleep(1)
                    continue
                }
                if (output.isEndOfStream) {
                    output.release()
                    break
                }
                output.data?.let { buf ->
                    val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                    out.write(bytes)
                }
                output.release()
            }
            return Decoded(format, out.toByteArray(), decoder.channelCount, decoder.sampleRate, durationUs)
        } finally {
            decoder.release()
        }
    }

    /** Runs the extractors like ProgressiveMediaPeriod does (sniff, read, follow RESULT_SEEK). */
    private fun extract(file: File, seekUs: Long = -1): Triple<Format, List<Pair<Long, ByteArray>>, Long> {
        val capture = Capture()
        val extractor = TaoExtractorsFactory(DefaultExtractorsFactory()).createExtractors().first { e ->
            withInput(file, 0) { input -> runCatching { e.sniff(input) }.getOrDefault(false) }
        }
        extractor.init(capture)
        val holder = PositionHolder()
        var position = 0L
        var pendingSeek = seekUs >= 0
        while (true) {
            var result = Extractor.RESULT_CONTINUE
            withInput(file, position) { input ->
                while (result == Extractor.RESULT_CONTINUE) {
                    result = extractor.read(input, holder)
                    // Like the player: once the SeekMap is known, seek the extractor and restart
                    // the input at the seek point's position
                    val map = capture.seekMap
                    if (pendingSeek && map != null && result == Extractor.RESULT_CONTINUE) {
                        pendingSeek = false
                        val point = map.getSeekPoints(seekUs).first
                        extractor.seek(point.position, point.timeUs)
                        capture.samples.clear()
                        holder.position = point.position
                        result = Extractor.RESULT_SEEK
                    }
                }
                position = input.position
            }
            if (result == Extractor.RESULT_END_OF_INPUT) break
            position = holder.position
        }
        return Triple(capture.format!!, capture.samples, capture.seekMap?.durationUs ?: C.TIME_UNSET)
    }

    private fun <T> withInput(file: File, position: Long, block: (DefaultExtractorInput) -> T): T {
        val source = FileDataSource()
        val length = source.open(DataSpec.Builder().setUri(Uri.fromFile(file)).setPosition(position).build())
        try {
            return block(DefaultExtractorInput(source, position, if (length == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else position + length))
        } finally {
            source.close()
        }
    }

    private fun sample(name: String): File {
        val context = InstrumentationRegistry.getInstrumentation().context
        val present = context.assets.list("")?.contains(name) == true
        assumeTrue("$name missing: run codec/ffmpeg-android/fetch_test_samples.sh", present)
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, name)
        context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        return file
    }

    private class Capture : ExtractorOutput, TrackOutput {
        var format: Format? = null
        var seekMap: SeekMap? = null
        val samples = ArrayList<Pair<Long, ByteArray>>()
        private val pending = ByteArrayOutputStream()
        private var trackCount = 0

        override fun track(id: Int, type: Int): TrackOutput {
            if (type != C.TRACK_TYPE_AUDIO) return androidx.media3.extractor.DiscardingTrackOutput()
            trackCount++
            return this
        }
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) { this.seekMap = seekMap }
        override fun format(format: Format) { this.format = format }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val buf = ByteArray(length)
            val n = input.read(buf, 0, length)
            if (n == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) return C.RESULT_END_OF_INPUT
                throw java.io.EOFException()
            }
            pending.write(buf, 0, n)
            return n
        }
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            val buf = ByteArray(length)
            data.readBytes(buf, 0, length)
            pending.write(buf)
        }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            val all = pending.toByteArray()
            val end = all.size - offset
            samples.add(timeUs to all.copyOfRange(end - size, end))
            pending.reset()
            pending.write(all, end, offset)
        }
    }
}
