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

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.flow.first

/**
 * Shuffle / repeat survive a process restart (ignition cycle, app update): without this the player
 * came back as shuffle off / repeat all every time, whatever the driver had chosen.
 *
 * Same keys and values as the former SharedPreferences file "tao_playback_modes" ([PREFS_NAME]),
 * which Android migrates on the first read. Repeat values are the media3 `Player.REPEAT_MODE_*`
 * ints, so the platform player needs no mapping.
 */
class PlaybackModeSettings(private val store: DataStore<Preferences>) {

    data class Modes(val shuffleEnabled: Boolean, val repeatMode: Int)

    suspend fun read(): Modes {
        val prefs = store.data.first()
        return Modes(
            shuffleEnabled = prefs[KEY_SHUFFLE] ?: false,
            repeatMode = sanitizeRepeatMode(prefs[KEY_REPEAT] ?: REPEAT_MODE_ALL)
        )
    }

    suspend fun write(modes: Modes) {
        store.edit {
            it[KEY_SHUFFLE] = modes.shuffleEnabled
            it[KEY_REPEAT] = modes.repeatMode
        }
    }

    companion object {
        /** Former SharedPreferences file, migrated on Android. */
        const val PREFS_NAME = "tao_playback_modes"
        /** DataStore file name (without the `.preferences_pb` suffix). */
        const val STORE_NAME = "tao_playback_modes"

        const val REPEAT_MODE_OFF = 0
        const val REPEAT_MODE_ONE = 1
        const val REPEAT_MODE_ALL = 2

        private val KEY_SHUFFLE = booleanPreferencesKey("shuffle_enabled")
        private val KEY_REPEAT = intPreferencesKey("repeat_mode")

        /** A stored value that is not a repeat mode (corrupt file, future value) falls back to repeat all. */
        fun sanitizeRepeatMode(stored: Int): Int = when (stored) {
            REPEAT_MODE_OFF, REPEAT_MODE_ONE, REPEAT_MODE_ALL -> stored
            else -> REPEAT_MODE_ALL
        }
    }
}
