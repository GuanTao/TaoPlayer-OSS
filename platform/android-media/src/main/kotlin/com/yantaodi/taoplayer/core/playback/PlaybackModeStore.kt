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
import android.util.Log
import androidx.media3.common.Player
import com.yantaodi.taoplayer.shared.settings.PlaybackModeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Player side of [PlaybackModeSettings] (DataStore; formerly SharedPreferences "tao_playback_modes").
 *
 * Read once, blocking, when the runtime builds its player (a tiny file, like the SharedPreferences
 * first load it replaces); every mode change is written in order on one serial IO thread.
 */
internal class PlaybackModeStore(context: Context) {

    private val settings = PlaybackModeSettings(
        TaoPreferenceStores.get(context, PlaybackModeSettings.STORE_NAME, PlaybackModeSettings.PREFS_NAME)
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    fun restoreInto(player: Player) {
        val modes = try {
            runBlocking { settings.read() }
        } catch (e: Exception) {
            Log.w(TAG, "Reading playback modes failed", e)
            return
        }
        player.shuffleModeEnabled = modes.shuffleEnabled
        player.repeatMode = modes.repeatMode
    }

    fun save(shuffleEnabled: Boolean, @Player.RepeatMode repeatMode: Int) {
        writeScope.launch {
            try {
                settings.write(PlaybackModeSettings.Modes(shuffleEnabled, repeatMode))
            } catch (e: Exception) {
                Log.w(TAG, "Saving playback modes failed", e)
            }
        }
    }

    private companion object {
        const val TAG = "PlaybackModeStore"
    }
}
