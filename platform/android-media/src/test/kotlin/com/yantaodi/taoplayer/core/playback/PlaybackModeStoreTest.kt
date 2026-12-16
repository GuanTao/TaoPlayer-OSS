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

import androidx.media3.common.Player
import com.yantaodi.taoplayer.shared.settings.PlaybackModeSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackModeStoreTest {

    /** The common settings store media3's repeat values as they are. */
    @Test
    fun commonRepeatValuesAreMedia3Values() {
        assertEquals(Player.REPEAT_MODE_OFF, PlaybackModeSettings.REPEAT_MODE_OFF)
        assertEquals(Player.REPEAT_MODE_ONE, PlaybackModeSettings.REPEAT_MODE_ONE)
        assertEquals(Player.REPEAT_MODE_ALL, PlaybackModeSettings.REPEAT_MODE_ALL)
    }

    @Test
    fun validRepeatModesAreKept() {
        listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL).forEach {
            assertEquals(it, PlaybackModeSettings.sanitizeRepeatMode(it))
        }
    }

    @Test
    fun unknownStoredValueFallsBackToRepeatAll() {
        listOf(-1, 3, 42, Int.MIN_VALUE).forEach {
            assertEquals(Player.REPEAT_MODE_ALL, PlaybackModeSettings.sanitizeRepeatMode(it))
        }
    }
}
