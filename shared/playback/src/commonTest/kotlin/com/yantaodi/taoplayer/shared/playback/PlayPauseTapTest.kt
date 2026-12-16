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

package com.yantaodi.taoplayer.shared.playback

import kotlin.test.Test
import kotlin.test.assertEquals

class PlayPauseTapTest {

    private fun tap(shownAsPlay: Boolean, isPlaying: Boolean, playWhenReady: Boolean = isPlaying, held: Boolean = false) =
        playPauseTapAction(shownAsPlay, isPlaying, playWhenReady, held)

    @Test
    fun `fresh labels do what they say`() {
        assertEquals(PlayPauseTap.PLAY, tap(shownAsPlay = true, isPlaying = false))
        assertEquals(PlayPauseTap.PAUSE, tap(shownAsPlay = false, isPlaying = true))
    }

    @Test
    fun `stale Play label while playing does not pause`() {
        assertEquals(PlayPauseTap.NONE, tap(shownAsPlay = true, isPlaying = true))
    }

    @Test
    fun `stale Pause label while paused does not start playback`() {
        assertEquals(PlayPauseTap.NONE, tap(shownAsPlay = false, isPlaying = false))
    }

    @Test
    fun `Pause still pauses while buffering`() {
        assertEquals(PlayPauseTap.PAUSE, tap(shownAsPlay = false, isPlaying = false, playWhenReady = true))
    }

    @Test
    fun `tap during a held startup request still cancels it`() {
        assertEquals(PlayPauseTap.TOGGLE, tap(shownAsPlay = true, isPlaying = false, held = true))
    }
}
