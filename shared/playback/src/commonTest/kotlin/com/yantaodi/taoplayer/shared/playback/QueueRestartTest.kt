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
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.StorageSourceType

class QueueRestartTest {

    private fun track(id: String) = AudioTrack(
        id = id,
        volumeId = "vol",
        sourceType = StorageSourceType.USB_HOST,
        relativePath = "/$id.mp3",
        uri = "tao-usb://vol/$id.mp3",
        title = id,
        artist = "a",
        album = "b",
        genre = null,
        durationMs = 0L
    )

    @Test
    fun currentTrackStillPresent_keepsTrackAndPosition() {
        val incoming = listOf(track("x"), track("a"), track("b"))
        val r = resolveSameVolumeRestart("b", 42_000L, incoming)
        assertEquals(QueueRestartPoint(index = 2, positionMs = 42_000L), r)
    }

    /** Regression: the old track's offset used to be applied to track 0. */
    @Test
    fun currentTrackRemoved_restartsFromZeroAtIndexZero() {
        val incoming = listOf(track("x"), track("y"))
        val r = resolveSameVolumeRestart("deleted", 185_000L, incoming)
        assertEquals(QueueRestartPoint(index = 0, positionMs = 0L), r)
    }

    @Test
    fun noCurrentTrack_restartsFromZero() {
        val r = resolveSameVolumeRestart(null, 9_000L, listOf(track("x")))
        assertEquals(QueueRestartPoint(0, 0L), r)
    }

    @Test
    fun negativePlayerPosition_isClamped() {
        val r = resolveSameVolumeRestart("x", -1L, listOf(track("x")))
        assertEquals(QueueRestartPoint(0, 0L), r)
    }

    private fun richTrack(id: String, title: String, artist: String, genre: String?) =
        track(id).copy(title = title, artist = artist, genre = genre)

    private val searchQueue = listOf(
        richTrack("1", "Neon Highway", "Tao Synth Lab", "Electronic"),
        richTrack("2", "Aurora Nocturne", "Nordic Horizon", "Ambient"),
        richTrack("3", "Velvet Midnight", "Blue Room", "Jazz")
    )

    @Test
    fun search_matchesTitleArtistGenreCaseInsensitive() {
        assertEquals(1, resolveSearchIndex(searchQueue, "aurora", currentIndex = 0))
        assertEquals(2, resolveSearchIndex(searchQueue, "BLUE ROOM", currentIndex = 0))
        assertEquals(2, resolveSearchIndex(searchQueue, "  jazz ", currentIndex = 0))
    }

    /** Regression: an unmatched (misheard) voice query used to jump to the first track. */
    @Test
    fun search_noMatchKeepsCurrentTrack() {
        assertEquals(2, resolveSearchIndex(searchQueue, "does not exist", currentIndex = 2))
    }

    @Test
    fun search_blankQueryKeepsCurrentTrack() {
        assertEquals(1, resolveSearchIndex(searchQueue, null, currentIndex = 1))
        assertEquals(1, resolveSearchIndex(searchQueue, "   ", currentIndex = 1))
    }

    @Test
    fun search_invalidCurrentIndexIsClamped() {
        assertEquals(0, resolveSearchIndex(searchQueue, "nope", currentIndex = -1))
        assertEquals(2, resolveSearchIndex(searchQueue, "nope", currentIndex = 99))
        assertEquals(0, resolveSearchIndex(emptyList(), "x", currentIndex = 5))
    }
    /** "Play <song>" held during the startup restore starts the matching USB track, not the resume point. */
    @Test
    fun libraryStart_heldQueryMatchWinsOverResumePoint() {
        assertEquals(QueueRestartPoint(2, 0L), resolveLibraryStart(searchQueue, "jazz", resumeIndex = 1, resumePositionMs = 42_000L))
    }

    @Test
    fun libraryStart_unmatchedOrBlankQueryFallsBackToResumePoint() {
        assertEquals(QueueRestartPoint(1, 42_000L), resolveLibraryStart(searchQueue, "does not exist", 1, 42_000L))
        assertEquals(QueueRestartPoint(1, 42_000L), resolveLibraryStart(searchQueue, "  ", 1, 42_000L))
        assertEquals(QueueRestartPoint(1, 42_000L), resolveLibraryStart(searchQueue, null, 1, 42_000L))
    }
}
