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

package com.yantaodi.taoplayer.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class AudioTrackDisplayTest {

    private fun track(title: String, artist: String = "A", path: String = "/Music/song.flac") = AudioTrack(
        id = "t",
        volumeId = "v",
        sourceType = StorageSourceType.LOCAL_MEDIA_STORE,
        relativePath = path,
        uri = "content://media/1",
        title = title,
        artist = artist,
        album = "B",
        genre = null,
        durationMs = 0L
    )

    @Test
    fun normalTitleIsTrimmed() {
        assertEquals("Hello", track("  Hello ").displayTitle)
    }

    /** Regression: a file named ".flac" produced an empty title, which crashes Car App Row.build(). */
    @Test
    fun blankTitleFallsBackToFileName() {
        assertEquals(".flac", track("", path = "/Music/.flac").displayTitle)
        assertEquals("song.flac", track("   ").displayTitle)
    }

    @Test
    fun blankTitleAndPathFallBackToPlaceholder() {
        assertEquals(ModelText.untitledTrack, track("", path = "/Music/").displayTitle)
        assertEquals(ModelText.untitledTrack, track("", path = "").displayTitle)
    }

    @Test
    fun blankArtistFallsBackToPlaceholder() {
        assertEquals(ModelText.unknownArtist, track("x", artist = " ").displayArtist)
        assertEquals("Tao", track("x", artist = "Tao").displayArtist)
    }

    @Test
    fun folderPathIsDerivedFromRelativePath() {
        assertEquals("/Music", track("x", path = "/Music/song.flac").folderPath)
        assertEquals("/a/b", track("x", path = "/a/b/c.mp3").folderPath)
        assertEquals("/", track("x", path = "/root.mp3").folderPath)
        assertEquals("/", track("x", path = "").folderPath)
    }

    /** folderPath is computed once at construction: copy() must recompute it for the new path. */
    @Test
    fun copyRecomputesFolderPath() {
        val moved = track("x", path = "/Old/song.mp3").copy(relativePath = "/New/Sub/song.mp3")
        assertEquals("/New/Sub", moved.folderPath)
    }

    @Test
    fun browseGenreTrimsAndMapsBlankToUncategorized() {
        assertEquals("Rock", track("x").copy(genre = "  Rock ").browseGenre)
        assertEquals(ModelText.uncategorizedGenre, track("x").copy(genre = "   ").browseGenre)
        assertEquals(ModelText.uncategorizedGenre, track("x").copy(genre = null).browseGenre)
    }

    @Test
    fun libraryNameOrderIsCaseInsensitive() {
        val sorted = listOf("/coldplay", "/Beyond", "/adele", "/ABBA").sortedWith(LibraryNameOrder)
        assertEquals(listOf("/ABBA", "/adele", "/Beyond", "/coldplay"), sorted)
        // Names differing only in case still get a stable, deterministic order
        assertEquals(listOf("/MUSIC", "/Music", "/music"), listOf("/music", "/MUSIC", "/Music").sortedWith(LibraryNameOrder))
    }
}
