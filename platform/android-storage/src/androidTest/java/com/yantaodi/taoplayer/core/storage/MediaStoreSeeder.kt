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

package com.yantaodi.taoplayer.core.storage

import android.content.ContentValues
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Test tool, not a test: puts generated tracks into the current user's MediaStore (Music/TaoSeed/)
 * for the local-storage library. Needed on images where `adb shell content write` is refused
 * (API 30: "Package com.android.providers.media.module does not belong to 2000", user builds have
 * no root). Skipped unless asked for:
 *
 * ```
 * adb shell am instrument -w --user 10 -e seed 1-10 \
 *   -e class com.yantaodi.taoplayer.core.storage.MediaStoreSeeder \
 *   com.yantaodi.taoplayer.core.storage.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 * `-e seed 11-16` adds more later; `-e seed clear` deletes them all. Tracks are 7 s WAVs (the local
 * scan needs >= 5 s; `-e seconds 40` for longer ones) named seed_NN.wav, owned by this test package.
 */
@RunWith(AndroidJUnit4::class)
class MediaStoreSeeder {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val resolver = instrumentation.targetContext.contentResolver
    private val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    @Test
    fun seed() {
        val arg = InstrumentationRegistry.getArguments().getString("seed")
        assumeTrue("Pass -e seed <first>-<last> or -e seed clear", arg != null)
        if (arg == "clear") {
            resolver.delete(collection, "${MediaStore.Audio.Media.RELATIVE_PATH} = ?", arrayOf(RELATIVE_PATH))
            return
        }
        val (first, last) = arg!!.split("-").map { it.trim().toInt() }
        val seconds = InstrumentationRegistry.getArguments().getString("seconds")?.toIntOrNull() ?: 7
        for (n in first..last) insert(n, seconds)
    }

    private fun insert(n: Int, seconds: Int) {
        val name = "seed_%02d.wav".format(n)
        resolver.delete(
            collection,
            "${MediaStore.Audio.Media.RELATIVE_PATH} = ? AND ${MediaStore.Audio.Media.DISPLAY_NAME} = ?",
            arrayOf(RELATIVE_PATH, name)
        )
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/x-wav")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("insert $name failed")
        resolver.openOutputStream(uri)!!.use { it.write(wav(200.0 + n * 30.0, seconds)) }
        // Clearing IS_PENDING makes MediaProvider scan the file (duration, is_music)
        resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
    }

    /** [seconds] of 22.05 kHz mono 16-bit sine. */
    private fun wav(freq: Double, seconds: Int): ByteArray {
        val rate = 22_050
        val samples = rate * seconds
        val pcm = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until samples) pcm.putShort((sin(2 * PI * freq * i / rate) * 8000).toInt().toShort())
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples * 2); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2)
            putShort(2); putShort(16)
            put("data".toByteArray()); putInt(samples * 2)
        }
        return ByteArrayOutputStream().apply { write(header.array()); write(pcm.array()) }.toByteArray()
    }

    private companion object {
        const val RELATIVE_PATH = "Music/TaoSeed/"
    }
}
