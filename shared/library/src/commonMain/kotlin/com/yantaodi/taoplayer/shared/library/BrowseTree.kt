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

/**
 * Media ids of the library browse tree. Car hosts cache these ids (and the regression tests check
 * them), so the strings must never change.
 */
object BrowseIds {
    const val ROOT = "tao_root"
    const val TAB_RECOMMEND = "tao_tab_recommend"
    /** Replaced by [TAB_RECOMMEND]; still answered for hosts that cached the old root. */
    const val TAB_CONTINUE = "tao_tab_continue"
    const val CONTINUE = "tao_continue"
    const val TAB_FOLDERS = "tao_tab_folders"
    const val TAB_ALL_TRACKS = "tao_tab_all_tracks"
    const val TAB_GENRES = "tao_tab_genres"
    const val FOLDER_PREFIX = "tao_folder:"
    const val GENRE_PREFIX = "tao_genre:"

    fun folder(path: String): String = "$FOLDER_PREFIX$path"
    fun genre(name: String): String = "$GENRE_PREFIX$name"
}

/**
 * Folder / genre grouping of one library list. Build it once per library instance: hosts page
 * through folders and genres one request at a time, and regrouping a 50k-track library per page
 * made browsing stall. The media service and the Car App screens share this grouping and order.
 */
class BrowseIndex(val source: List<AudioTrack>) {
    val tracksByFolder: Map<String, List<AudioTrack>> = source.groupBy { it.folderPath }
    val tracksByGenre: Map<String, List<AudioTrack>> = source.groupBy { it.browseGenre }
    val folders: List<String> = tracksByFolder.keys.sortedWith(LibraryNameOrder)
    val genres: List<String> = tracksByGenre.keys.sortedWith(LibraryNameOrder)

    /**
     * Child counts to announce after the library changed to this index: the folder and genre tabs,
     * every folder / genre page, and 0 for pages of [previous] that no longer exist (a host still
     * showing one must re-query it, or it keeps listing tracks that are gone).
     */
    fun childCountChanges(previous: BrowseIndex?): List<Pair<String, Int>> = buildList {
        add(BrowseIds.TAB_FOLDERS to folders.size)
        add(BrowseIds.TAB_GENRES to genres.size)
        tracksByFolder.forEach { (folder, tracks) -> add(BrowseIds.folder(folder) to tracks.size) }
        tracksByGenre.forEach { (genre, tracks) -> add(BrowseIds.genre(genre) to tracks.size) }
        if (previous != null && previous !== this@BrowseIndex) {
            previous.tracksByFolder.keys.forEach { if (it !in tracksByFolder) add(BrowseIds.folder(it) to 0) }
            previous.tracksByGenre.keys.forEach { if (it !in tracksByGenre) add(BrowseIds.genre(it) to 0) }
        }
    }
}

/** One child of a library browse node; the platform maps it to its own item type and titles. */
sealed interface BrowseNode {
    val id: String

    data class Folder(val path: String) : BrowseNode {
        override val id: String get() = BrowseIds.folder(path)
    }

    data class Genre(val name: String) : BrowseNode {
        override val id: String get() = BrowseIds.genre(name)
    }

    data class Track(val track: AudioTrack) : BrowseNode {
        override val id: String get() = track.id
    }
}

/**
 * Children of the library nodes (all tracks, folders, genres and their pages), sliced to one page.
 * Returns null for ids the library tree does not own (root, recommendations, playlists), which the
 * caller answers itself. Unknown folders / genres give an empty page.
 */
fun libraryBrowseChildren(index: BrowseIndex, parentId: String, page: Int, pageSize: Int): List<BrowseNode>? =
    when {
        parentId == BrowseIds.TAB_ALL_TRACKS -> pageOf(index.source, page, pageSize).map { BrowseNode.Track(it) }
        parentId == BrowseIds.TAB_FOLDERS -> pageOf(index.folders, page, pageSize).map { BrowseNode.Folder(it) }
        parentId == BrowseIds.TAB_GENRES -> pageOf(index.genres, page, pageSize).map { BrowseNode.Genre(it) }
        parentId.startsWith(BrowseIds.FOLDER_PREFIX) ->
            pageOf(index.tracksByFolder[parentId.removePrefix(BrowseIds.FOLDER_PREFIX)].orEmpty(), page, pageSize)
                .map { BrowseNode.Track(it) }
        parentId.startsWith(BrowseIds.GENRE_PREFIX) ->
            pageOf(index.tracksByGenre[parentId.removePrefix(BrowseIds.GENRE_PREFIX)].orEmpty(), page, pageSize)
                .map { BrowseNode.Track(it) }
        else -> null
    }

/**
 * Adds root tabs in front of the open ones (docs/ARCHITECTURE.md, extension point 3): the closed version
 * puts its "Recommended" tab first. Returns media ids; the platform gives them titles.
 */
fun interface BrowseSectionProvider {
    fun leadingSections(): List<String>
}

/** The root tabs of the browse tree. */
object BrowseSections {
    /** Car hosts show about four tabs (AAOS, Android Auto, CarPlay). */
    const val MAX_ROOT_SECTIONS = 4

    /** The open tabs: folders, all tracks, genres (no "recently played": play stats are closed). */
    val OPEN: List<String> = listOf(BrowseIds.TAB_FOLDERS, BrowseIds.TAB_ALL_TRACKS, BrowseIds.TAB_GENRES)

    /** The providers' tabs, then the open ones; no duplicates, at most [MAX_ROOT_SECTIONS]. */
    fun root(providers: List<BrowseSectionProvider>): List<String> =
        (providers.flatMap { it.leadingSections() } + OPEN).distinct().take(MAX_ROOT_SECTIONS)
}
