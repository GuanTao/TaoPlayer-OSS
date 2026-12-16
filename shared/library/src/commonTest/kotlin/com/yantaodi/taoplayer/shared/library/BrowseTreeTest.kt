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

package com.yantaodi.taoplayer.shared.library

import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.LibraryNameOrder
import com.yantaodi.taoplayer.core.model.ModelText
import com.yantaodi.taoplayer.core.model.StorageSourceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrowseTreeTest {

    private fun track(id: String, path: String, genre: String? = null) = AudioTrack(
        id = id, volumeId = "v", sourceType = StorageSourceType.USB_HOST, relativePath = path,
        uri = "usb://$id", title = id, artist = "", album = "", genre = genre, durationMs = 1000
    )

    private val library = listOf(
        track("a", "/beta/a.flac", "Rock"),
        track("b", "/Alpha/b.flac", "jazz"),
        track("c", "/beta/c.flac", " "),
        track("d", "root.flac", null),
        track("e", "/alpha/e.flac", "Rock")
    )

    @Test
    fun mediaIdStringsNeverChange() {
        // Car hosts cache these ids; changing one breaks their saved browse state
        assertEquals("tao_root", BrowseIds.ROOT)
        assertEquals("tao_tab_recommend", BrowseIds.TAB_RECOMMEND)
        assertEquals("tao_tab_continue", BrowseIds.TAB_CONTINUE)
        assertEquals("tao_continue", BrowseIds.CONTINUE)
        assertEquals("tao_tab_folders", BrowseIds.TAB_FOLDERS)
        assertEquals("tao_tab_all_tracks", BrowseIds.TAB_ALL_TRACKS)
        assertEquals("tao_tab_genres", BrowseIds.TAB_GENRES)
        assertEquals("tao_folder:/beta", BrowseIds.folder("/beta"))
        assertEquals("tao_genre:Rock", BrowseIds.genre("Rock"))
    }

    @Test
    fun foldersAndGenresUseLibraryNameOrder() {
        val index = BrowseIndex(library)
        assertEquals(listOf("/", "/Alpha", "/alpha", "/beta"), index.folders)
        assertEquals(listOf("jazz", "Rock", ModelText.uncategorizedGenre).sortedWith(LibraryNameOrder), index.genres)
        assertEquals(listOf("a", "c"), index.tracksByFolder.getValue("/beta").map { it.id })
        assertEquals(listOf("c", "d"), index.tracksByGenre.getValue(ModelText.uncategorizedGenre).map { it.id })
    }

    @Test
    fun childrenOfLibraryNodes() {
        val index = BrowseIndex(library)
        assertEquals(
            listOf("tao_folder:/", "tao_folder:/Alpha", "tao_folder:/alpha", "tao_folder:/beta"),
            libraryBrowseChildren(index, BrowseIds.TAB_FOLDERS, 0, 10)!!.map { it.id }
        )
        assertEquals(listOf("a", "c"), libraryBrowseChildren(index, "tao_folder:/beta", 0, 10)!!.map { it.id })
        assertEquals(listOf("a", "e"), libraryBrowseChildren(index, "tao_genre:Rock", 0, 10)!!.map { it.id })
        assertEquals(listOf("a", "b", "c", "d", "e"), libraryBrowseChildren(index, BrowseIds.TAB_ALL_TRACKS, 0, 10)!!.map { it.id })
        assertTrue(libraryBrowseChildren(index, "tao_folder:/gone", 0, 10)!!.isEmpty())
    }

    @Test
    fun childrenArePagedWithinPageSize() {
        val index = BrowseIndex(library)
        assertEquals(listOf("c", "d"), libraryBrowseChildren(index, BrowseIds.TAB_ALL_TRACKS, 1, 2)!!.map { it.id })
        assertEquals(listOf(BrowseNode.Folder("/beta")), libraryBrowseChildren(index, BrowseIds.TAB_FOLDERS, 1, 3))
        assertTrue(libraryBrowseChildren(index, BrowseIds.TAB_GENRES, 5, 2)!!.isEmpty())
    }

    @Test
    fun nodesOutsideTheLibraryTreeAreLeftToTheCaller() {
        val index = BrowseIndex(library)
        assertNull(libraryBrowseChildren(index, BrowseIds.ROOT, 0, 10))
        assertNull(libraryBrowseChildren(index, BrowseIds.TAB_RECOMMEND, 0, 10))
        assertNull(libraryBrowseChildren(index, "tao_scene:calm", 0, 10))
    }

    @Test
    fun childCountChangesCoverVanishedPages() {
        val before = BrowseIndex(library)
        val after = BrowseIndex(library.filter { it.id != "b" && it.id != "d" })
        val changes = after.childCountChanges(before).toMap()
        assertEquals(2, changes.getValue(BrowseIds.TAB_FOLDERS))
        assertEquals(2, changes.getValue("tao_folder:/beta"))
        assertEquals(0, changes.getValue("tao_folder:/Alpha"))
        assertEquals(0, changes.getValue("tao_folder:/"))
        assertEquals(0, changes.getValue("tao_genre:jazz"))
        assertEquals(1, changes.getValue(BrowseIds.genre(ModelText.uncategorizedGenre)))
        // Without a previous index, nothing is reported as vanished
        assertTrue(after.childCountChanges(null).none { it.second == 0 })
    }

    @Test
    fun openRootHasThreeTabsAndProvidersGoFirst() {
        assertEquals(listOf("tao_tab_folders", "tao_tab_all_tracks", "tao_tab_genres"), BrowseSections.root(emptyList()))
        val recommend = BrowseSectionProvider { listOf(BrowseIds.TAB_RECOMMEND) }
        assertEquals(
            listOf("tao_tab_recommend", "tao_tab_folders", "tao_tab_all_tracks", "tao_tab_genres"),
            BrowseSections.root(listOf(recommend))
        )
        // Never more than four tabs, no duplicates
        val many = BrowseSectionProvider { listOf("a", "b", BrowseIds.TAB_FOLDERS) }
        assertEquals(listOf("a", "b", "tao_tab_folders", "tao_tab_all_tracks"), BrowseSections.root(listOf(many)))
    }
}
