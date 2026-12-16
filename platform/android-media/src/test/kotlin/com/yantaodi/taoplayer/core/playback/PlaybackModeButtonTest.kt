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
import androidx.media3.session.CommandButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PlaybackModeButtonTest {

    @Test
    fun shuffleButtonFollowsMode() {
        val on = PlaybackModeButtons.shuffle(true)
        val off = PlaybackModeButtons.shuffle(false)
        assertEquals(CommandButton.ICON_SHUFFLE_ON, on.icon)
        assertEquals(CommandButton.ICON_SHUFFLE_OFF, off.icon)
        assertNotEquals(on.label, off.label)
        assertEquals(TaoMediaCommands.ACTION_TOGGLE_SHUFFLE, on.action)
        assertEquals(TaoMediaCommands.ACTION_TOGGLE_SHUFFLE, off.action)
    }

    @Test
    fun repeatButtonFollowsMode() {
        val all = PlaybackModeButtons.repeat(Player.REPEAT_MODE_ALL)
        val one = PlaybackModeButtons.repeat(Player.REPEAT_MODE_ONE)
        val off = PlaybackModeButtons.repeat(Player.REPEAT_MODE_OFF)
        assertEquals(CommandButton.ICON_REPEAT_ALL, all.icon)
        assertEquals(CommandButton.ICON_REPEAT_ONE, one.icon)
        assertEquals(CommandButton.ICON_REPEAT_OFF, off.icon)
        assertEquals(3, setOf(all.label, one.label, off.label).size)
        listOf(all, one, off).forEach { assertEquals(TaoMediaCommands.ACTION_CYCLE_REPEAT, it.action) }
    }
}
