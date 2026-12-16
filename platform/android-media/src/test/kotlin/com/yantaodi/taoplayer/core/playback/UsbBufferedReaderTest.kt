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

import com.yantaodi.taoplayer.core.storage.UsbRandomAccessHandle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class UsbBufferedReaderTest {

    private class FakeUsbHandle(
        private val data: ByteArray,
        private val failAfterReads: Int = Int.MAX_VALUE
    ) : UsbRandomAccessHandle {
        var readCallCount = 0
        var closed = false

        override val length: Long = data.size.toLong()

        override fun readAt(fileOffset: Long, destination: ByteArray, destOffset: Int, length: Int): Int {
            readCallCount++
            if (readCallCount > failAfterReads) {
                throw IOException("Simulated USB hot unplug")
            }
            if (fileOffset >= data.size) return -1
            val count = minOf(length, data.size - fileOffset.toInt())
            System.arraycopy(data, fileOffset.toInt(), destination, destOffset, count)
            return count
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun batchesSmallMetadataProbesIntoSingleUsbBlockTransfer() {
        val payload = ByteArray(200_000) { i -> (i * 31 and 0xFF).toByte() }
        val handle = FakeUsbHandle(payload)
        val reader = UsbBufferedReader(handle, startPosition = 0L, requestedLength = -1L)

        val probe = ByteArray(32)
        val collected = ByteArray(3200)
        for (i in 0 until 100) {
            val n = reader.read(probe, 0, 32)
            assertEquals(32, n)
            System.arraycopy(probe, 0, collected, i * 32, 32)
        }

        // 100 small 32-byte reads (3200 bytes total) must hit USB hardware only ONCE via 64KB read-ahead
        assertEquals(1, handle.readCallCount)
        assertArrayEquals(payload.copyOfRange(0, 3200), collected)
        reader.close()
        assertTrue(handle.closed)
    }

    @Test
    fun readsExactBytesAcrossMultiple64KbBoundaries() {
        val payload = ByteArray(150_000) { i -> ((i * 17 + 5) and 0xFF).toByte() }
        val handle = FakeUsbHandle(payload)
        val reader = UsbBufferedReader(handle, startPosition = 0L, requestedLength = -1L)

        val result = ByteArray(payload.size)
        var offset = 0
        while (offset < result.size) {
            val n = reader.read(result, offset, 4096)
            if (n == -1) break
            offset += n
        }

        assertEquals(payload.size, offset)
        assertEquals(-1, reader.read(ByteArray(16), 0, 16))
        assertArrayEquals(payload, result)
        // 150,000 / 65,536 -> 3 underlying USB reads
        assertEquals(3, handle.readCallCount)
        reader.close()
    }

    @Test
    fun respectsSeekOffsetAndBoundedLength() {
        val payload = ByteArray(100_000) { i -> (i and 0xFF).toByte() }
        val handle = FakeUsbHandle(payload)
        val reader = UsbBufferedReader(handle, startPosition = 50_000L, requestedLength = 10_000L)

        val out = ByteArray(12_000)
        var total = 0
        while (true) {
            val n = reader.read(out, total, 1500)
            if (n == -1) break
            total += n
        }

        assertEquals(10_000, total)
        assertArrayEquals(payload.copyOfRange(50_000, 60_000), out.copyOfRange(0, 10_000))
        reader.close()
    }

    @Test
    fun propagatesUsbHotUnplugCleanlyAndClosesHandle() {
        val payload = ByteArray(160_000) { 0x42 }
        val handle = FakeUsbHandle(payload, failAfterReads = 1)
        val reader = UsbBufferedReader(handle, startPosition = 0L, requestedLength = -1L)

        val chunk = ByteArray(65_536)
        assertEquals(65_536, reader.read(chunk, 0, chunk.size))

        try {
            reader.read(chunk, 0, 1024)
            fail("Expected IOException on simulated USB unplug")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("unplug"))
        } finally {
            reader.close()
        }
        assertTrue(handle.closed)
    }
}
