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

package com.yantaodi.taoplayer.shared.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackModeSettingsJvmTest {

    private val dir: File = Files.createTempDirectory("tao-settings").toFile()
    private val scopes = mutableListOf<CoroutineScope>()

    // One DataStore per file and scope; a new scope after closing the old one = a new process
    private fun open(): PlaybackModeSettings = PlaybackModeSettings(store())

    private fun store() = CoroutineScope(Dispatchers.IO + SupervisorJob()).let { scope ->
        closeStores()
        scopes += scope
        PreferenceDataStoreFactory.createWithPath(scope = scope) {
            File(dir, "${PlaybackModeSettings.STORE_NAME}.preferences_pb").toOkioPath()
        }
    }

    /**
     * Cancels the open stores and waits until they are closed. DataStore releases its file only
     * when the store's scope has completed; cancel() alone returns before that, and opening the
     * same file again in that window throws "multiple DataStores active for the same file".
     */
    private fun closeStores() = runBlocking {
        scopes.forEach { it.coroutineContext[Job]?.cancelAndJoin() }
        scopes.clear()
    }

    @AfterTest
    fun tearDown() {
        closeStores()
        dir.deleteRecursively()
    }

    @Test
    fun emptyStoreReadsShuffleOffRepeatAll() = runBlocking {
        assertEquals(PlaybackModeSettings.Modes(false, PlaybackModeSettings.REPEAT_MODE_ALL), open().read())
    }

    @Test
    fun writtenModesSurviveAReopen() = runBlocking {
        val modes = PlaybackModeSettings.Modes(true, PlaybackModeSettings.REPEAT_MODE_ONE)
        open().write(modes)
        assertEquals(modes, open().read())
    }

    @Test
    fun lastWriteWins() = runBlocking {
        val settings = open()
        settings.write(PlaybackModeSettings.Modes(true, PlaybackModeSettings.REPEAT_MODE_OFF))
        settings.write(PlaybackModeSettings.Modes(false, PlaybackModeSettings.REPEAT_MODE_ONE))
        assertEquals(PlaybackModeSettings.Modes(false, PlaybackModeSettings.REPEAT_MODE_ONE), open().read())
    }

    @Test
    fun unknownRepeatValueFallsBackToRepeatAll() = runBlocking {
        val raw = store()
        raw.edit { it[intPreferencesKey("repeat_mode")] = 7 }
        assertEquals(PlaybackModeSettings.REPEAT_MODE_ALL, PlaybackModeSettings(raw).read().repeatMode)
        assertEquals(PlaybackModeSettings.REPEAT_MODE_OFF, PlaybackModeSettings.sanitizeRepeatMode(0))
        assertEquals(PlaybackModeSettings.REPEAT_MODE_ALL, PlaybackModeSettings.sanitizeRepeatMode(-1))
    }

    /**
     * The Android store launches each write on a single-thread dispatcher. That keeps call order
     * only if DataStore queues the edit before the first suspension; check it does.
     */
    @Test
    fun writesLaunchedOnASerialDispatcherLandInCallOrder() = runBlocking {
        val settings = open()
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        val serial = Dispatchers.IO.limitedParallelism(1)
        val writer = CoroutineScope(SupervisorJob() + serial)
        val jobs = (0 until 200).map { i ->
            writer.launch { settings.write(PlaybackModeSettings.Modes(i % 2 == 0, i % 3)) }
        }
        jobs.forEach { it.join() }
        assertEquals(PlaybackModeSettings.Modes(false, 199 % 3), settings.read())
        writer.cancel()
    }
}
