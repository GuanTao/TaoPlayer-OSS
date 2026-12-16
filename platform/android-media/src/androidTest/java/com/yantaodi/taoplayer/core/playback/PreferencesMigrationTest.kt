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

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yantaodi.taoplayer.shared.settings.PlaybackModeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Values a user set in the former SharedPreferences files come back from the DataStore
 * after an update, and the old files are gone afterwards. Uses its own file names, so the app's
 * real settings on the device are left alone.
 */
@RunWith(AndroidJUnit4::class)
class PreferencesMigrationTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scopes = mutableListOf<CoroutineScope>()

    @Before
    fun setUp() = cleanUp()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        cleanUp()
    }

    private fun cleanUp() {
        listOf(MODES).forEach {
            context.deleteSharedPreferences(it)
            context.preferencesDataStoreFile(it).delete()
        }
    }

    private fun open(name: String) = CoroutineScope(Dispatchers.IO + SupervisorJob()).let { scope ->
        scopes.forEach { it.cancel() }
        scopes.clear()
        scopes += scope
        TaoPreferenceStores.create(context, storeName = name, legacyPrefsName = name, scope = scope)
    }

    private fun prefsFile(name: String) = File(context.dataDir, "shared_prefs/$name.xml")

    @Test
    fun playbackModesSetBeforeTheUpdateAreKept() = runBlocking {
        // Written exactly as the former PlaybackModeStore did
        context.getSharedPreferences(MODES, Context.MODE_PRIVATE).edit()
            .putBoolean("shuffle_enabled", true)
            .putInt("repeat_mode", PlaybackModeSettings.REPEAT_MODE_ONE)
            .commit()
        assertTrue(prefsFile(MODES).exists())

        val modes = PlaybackModeSettings(open(MODES)).read()
        assertEquals(PlaybackModeSettings.Modes(true, PlaybackModeSettings.REPEAT_MODE_ONE), modes)
        assertFalse("old SharedPreferences file removed", prefsFile(MODES).exists())

        // Next process: read from the DataStore file alone
        assertEquals(modes, PlaybackModeSettings(open(MODES)).read())
    }

    @Test
    fun freshInstallReadsTheDefaults() = runBlocking {
        assertEquals(
            PlaybackModeSettings.Modes(false, PlaybackModeSettings.REPEAT_MODE_ALL),
            PlaybackModeSettings(open(MODES)).read()
        )
    }

    @Test
    fun corruptFileFallsBackToTheDefaults() = runBlocking {
        context.preferencesDataStoreFile(MODES).apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(0x7f, 0x00, 0x13, 0x37))
        }
        assertEquals(
            PlaybackModeSettings.Modes(false, PlaybackModeSettings.REPEAT_MODE_ALL),
            PlaybackModeSettings(open(MODES)).read()
        )
    }

    private companion object {
        const val MODES = "test_tao_playback_modes"
    }
}
