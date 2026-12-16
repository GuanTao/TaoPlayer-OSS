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

package com.yantaodi.taoplayer.shared.foundation

import java.security.MessageDigest
import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Track and volume ids are stored as keys of resume points, play history and analysis results:
 * the shared hash must give exactly what `UsbMassStorageEngine.stableHash` gave with MessageDigest.
 */
class StableIdsJvmTest {

    /** The former implementation, verbatim. */
    private fun legacyStableHash(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.take(8).joinToString("") { "%02x".format(it) }
    }

    @Test
    fun matchesMessageDigestForRealisticIds() {
        val volumeId = legacyStableHash("usb_2385_5734_SANDISK_62058921984")
        val samples = listOf(
            "usb_2385_5734_SANDISK_62058921984",
            "usb_0_0__0",
            "$volumeId:/Music/Adele/25/01 Hello.flac",
            "$volumeId:/音乐/周杰伦/七里香.mp3",
            "$volumeId:/Música/Ñandú – canción.ogg",
            "$volumeId:/😀 emoji/𝄞 clef.wav",
            // Unpaired surrogate (corrupt FAT long name): must encode the same way as before
            "$volumeId:/bad\uD800name.mp3",
            "$volumeId:/bad\uDC00\uD800.mp3",
            "$volumeId:/" + "x".repeat(55),
            "$volumeId:/" + "y".repeat(56),
            "$volumeId:/" + "z".repeat(64),
            ""
        )
        samples.forEach { assertEquals(legacyStableHash(it), StableIds.hash16(it), it) }
    }

    @Test
    fun matchesMessageDigestForRandomInputs() {
        val rnd = Random(20261211)
        repeat(5_000) {
            val len = rnd.nextInt(0, 300)
            val s = buildString { repeat(len) { append(rnd.nextInt(0x20, 0xD7FF).toChar()) } }
            assertEquals(legacyStableHash(s), StableIds.hash16(s))
            val bytes = rnd.nextBytes(rnd.nextInt(0, 200))
            assertTrue(MessageDigest.getInstance("SHA-256").digest(bytes).contentEquals(Sha256.digest(bytes)))
        }
    }

    @Test
    fun clockMatchesJavaTime() {
        val before = LocalDate.now().toEpochDay()
        val day = TaoClock.todayEpochDay()
        val after = LocalDate.now().toEpochDay()
        assertTrue(day == before || day == after)
        assertTrue(TaoClock.monotonicNanos() != 0L)
    }
}
