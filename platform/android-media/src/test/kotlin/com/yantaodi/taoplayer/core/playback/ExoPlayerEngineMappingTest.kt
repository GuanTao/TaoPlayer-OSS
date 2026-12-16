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
import com.yantaodi.taoplayer.core.model.PlaybackRepeatMode
import com.yantaodi.taoplayer.core.playback.ExoPlayerEngine.Companion.toPlayerRepeatMode
import com.yantaodi.taoplayer.shared.playback.PlaybackEngine
import org.junit.Assert.assertEquals
import org.junit.Test

class ExoPlayerEngineMappingTest {

    @Test
    fun repeatModeRoundTripsAndKeepsStoredValues() {
        PlaybackRepeatMode.entries.forEach { mode ->
            assertEquals(mode, ExoPlayerEngine.repeatModeOf(mode.toPlayerRepeatMode()))
        }
        // PlaybackModeStore persists Player's ints: they must stay 0 / 1 / 2
        assertEquals(Player.REPEAT_MODE_OFF, PlaybackRepeatMode.OFF.toPlayerRepeatMode())
        assertEquals(Player.REPEAT_MODE_ONE, PlaybackRepeatMode.ONE.toPlayerRepeatMode())
        assertEquals(Player.REPEAT_MODE_ALL, PlaybackRepeatMode.ALL.toPlayerRepeatMode())
        // Unknown values read as ALL, as the snapshot always did
        assertEquals(PlaybackRepeatMode.ALL, ExoPlayerEngine.repeatModeOf(42))
    }

    @Test
    fun stateMapping() {
        assertEquals(PlaybackEngine.State.IDLE, ExoPlayerEngine.stateOf(Player.STATE_IDLE))
        assertEquals(PlaybackEngine.State.BUFFERING, ExoPlayerEngine.stateOf(Player.STATE_BUFFERING))
        assertEquals(PlaybackEngine.State.READY, ExoPlayerEngine.stateOf(Player.STATE_READY))
        assertEquals(PlaybackEngine.State.ENDED, ExoPlayerEngine.stateOf(Player.STATE_ENDED))
    }

    @Test
    fun transitionMapping() {
        assertEquals(PlaybackEngine.Transition.AUTO, ExoPlayerEngine.transitionOf(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO))
        assertEquals(PlaybackEngine.Transition.REPEAT, ExoPlayerEngine.transitionOf(Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT))
        assertEquals(PlaybackEngine.Transition.SEEK, ExoPlayerEngine.transitionOf(Player.MEDIA_ITEM_TRANSITION_REASON_SEEK))
        assertEquals(
            PlaybackEngine.Transition.PLAYLIST_CHANGED,
            ExoPlayerEngine.transitionOf(Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        )
    }
}
