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
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(UnstableApi::class)
class TapAudioProcessorTest {

    private class RecordingTap : PcmTap {
        var sampleRate = 0
        var flushes = 0
        val received = mutableListOf<ByteArray>()
        override fun configure(sampleRate: Int) {
            this.sampleRate = sampleRate
        }
        override fun offerPcm16(buffer: ByteBuffer, channelCount: Int) {
            // Read like the real taps: without moving the position
            val copy = ByteArray(buffer.remaining())
            buffer.duplicate().get(copy)
            received += copy
        }
        override fun onFlush() {
            flushes++
        }
    }

    @Test
    fun everyTapSeesThePcmAndTheOutputIsUnchanged() {
        val processor = TapAudioProcessor()
        val a = RecordingTap()
        val b = RecordingTap()
        processor.addTap(a)
        processor.addTap(b)
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        val pcm = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        processor.queueInput(ByteBuffer.allocateDirect(pcm.size).order(ByteOrder.nativeOrder()).put(pcm).flip() as ByteBuffer)
        val out = processor.getOutput()
        val outBytes = ByteArray(out.remaining()).also { out.get(it) }

        assertArrayEquals(pcm, outBytes)
        listOf(a, b).forEach { tap ->
            assertEquals(48_000, tap.sampleRate)
            assertEquals(1, tap.flushes)
            assertEquals(1, tap.received.size)
            assertArrayEquals(pcm, tap.received.single())
        }
    }

    @Test
    fun aTapAddedLaterGetsTheCurrentFormatAndARemovedTapNothing() {
        val processor = TapAudioProcessor()
        val first = RecordingTap()
        processor.addTap(first)
        processor.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        val late = RecordingTap()
        processor.addTap(late)
        assertEquals(44_100, late.sampleRate)

        processor.removeTap(first)
        processor.queueInput(ByteBuffer.allocateDirect(4).put(byteArrayOf(0, 1, 0, 1)).flip() as ByteBuffer)
        assertEquals(0, first.received.size)
        assertEquals(1, late.received.size)
    }
}
