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
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Checks the common replacements of JVM-only APIs against the originals. */
class PortedJvmApisTest {

    @Test
    fun reverseLowBitsMatchesIntegerReverse() {
        for (bits in 1..16) {
            for (i in 0 until (1 shl bits)) {
                assertEquals(Integer.reverse(i) ushr (32 - bits), reverseLowBits(i, bits), "i=$i bits=$bits")
            }
        }
    }

    @Test
    fun byteArrayAndByteBufferPathsPushTheSameSamples() {
        val pcm = ByteArray(4 * 600) { (it * 37 + 11).toByte() }
        for (channels in 1..2) {
            val fromArray = AudioAnalysisEngine().apply { setVisualizerVisible(true) }
            val fromBuffer = AudioAnalysisEngine().apply { setVisualizerVisible(true) }
            fromArray.offerPcm16(pcm, 0, pcm.size, channels)
            val direct = ByteBuffer.allocateDirect(pcm.size).order(ByteOrder.nativeOrder())
            direct.put(pcm).flip()
            fromBuffer.offerPcm16(direct, channels)
            assertEquals(0, direct.position(), "ByteBuffer path must not move the position")
            val a = FloatArray(256)
            val b = FloatArray(256)
            assertEquals(true, fromArray.readLatestForTest(a))
            assertEquals(true, fromBuffer.readLatestForTest(b))
            assertContentEquals(a, b)
            fromArray.setVisualizerVisible(false)
            fromBuffer.setVisualizerVisible(false)
        }
    }
}
