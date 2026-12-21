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

package com.yantaodi.taoplayer.ios

import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.platform.ios.IosPlaybackRuntime
import com.yantaodi.taoplayer.shared.library.BrowseIds
import com.yantaodi.taoplayer.shared.library.BrowseIndex
import com.yantaodi.taoplayer.shared.library.BrowseNode
import com.yantaodi.taoplayer.shared.library.BrowseSections
import com.yantaodi.taoplayer.shared.library.libraryBrowseChildren
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import platform.CarPlay.CPInterfaceController
import platform.CarPlay.CPListItem
import platform.CarPlay.CPListItemAccessoryTypeDisclosureIndicator
import platform.CarPlay.CPListSection
import platform.CarPlay.CPListTemplate
import platform.CarPlay.CPNowPlayingTemplate
import platform.CarPlay.CPTabBarTemplate
import platform.UIKit.UIImage

/**
 * The CarPlay screens (docs/IOS.md, section 7), created by the Swift `CarPlaySceneDelegate` when
 * the car connects. Like Android Auto, CarPlay audio apps get system templates only: the open
 * browse tabs (folders, all tracks, genres) from the shared [BrowseIndex], and the system Now
 * Playing screen, which reads MPNowPlayingInfoCenter and needs no code here. Main thread only.
 */
class TaoCarPlay(private val interfaceController: CPInterfaceController) {

    private val runtime = IosPlaybackRuntime.shared
    private val scope = MainScope()
    private var index = BrowseIndex(emptyList())
    private var tabs: List<Pair<String, CPListTemplate>> = emptyList()

    /** The car connected: show the tabs and follow library changes. */
    fun connect() {
        // CarPlay can launch the app without its phone UI
        runtime.start()
        scope.launch {
            runtime.libraryTracks.collect { tracks ->
                index = BrowseIndex(tracks)
                showLibrary()
            }
        }
    }

    /** The car disconnected. */
    fun disconnect() {
        scope.cancel()
    }

    private fun showLibrary() {
        if (tabs.isEmpty()) {
            tabs = BrowseSections.OPEN.map { tabId ->
                val template = listTemplate(tabTitle(tabId), tabId)
                template.tabTitle = tabTitle(tabId)
                template.tabImage = UIImage.systemImageNamed(tabSymbol(tabId))
                tabId to template
            }
            interfaceController.setRootTemplate(
                CPTabBarTemplate(templates = tabs.map { it.second }),
                animated = false,
                completion = null
            )
        } else {
            // Update the lists in place, so a library change does not throw the driver out of a page
            tabs.forEach { (tabId, template) -> template.updateSections(listOf(section(tabId))) }
        }
    }

    private fun listTemplate(title: String, parentId: String): CPListTemplate =
        CPListTemplate(title = title, sections = listOf(section(parentId)))

    private fun section(parentId: String): CPListSection {
        val limit = CPListTemplate.maximumItemCount.toInt()
        val nodes = libraryBrowseChildren(index, parentId, page = 0, pageSize = limit).orEmpty()
        return CPListSection(items = nodes.map(::itemFor))
    }

    private fun itemFor(node: BrowseNode): CPListItem = when (node) {
        is BrowseNode.Folder -> pageItem(
            title = node.path.substringAfterLast('/').ifEmpty { ROOT_FOLDER_TITLE },
            detail = trackCount(index.tracksByFolder[node.path].orEmpty().size),
            nodeId = node.id
        )
        is BrowseNode.Genre -> pageItem(
            title = node.name,
            detail = trackCount(index.tracksByGenre[node.name].orEmpty().size),
            nodeId = node.id
        )
        is BrowseNode.Track -> trackItem(node.track)
    }

    /** A folder or genre: opens its tracks. */
    private fun pageItem(title: String, detail: String, nodeId: String): CPListItem {
        val item = CPListItem(text = title, detailText = detail)
        item.accessoryType = CPListItemAccessoryTypeDisclosureIndicator
        item.handler = { _, completion ->
            interfaceController.pushTemplate(listTemplate(title, nodeId), animated = true, completion = null)
            completion?.invoke()
        }
        return item
    }

    /** A track: plays it in the library and shows Now Playing. */
    private fun trackItem(track: AudioTrack): CPListItem {
        val item = CPListItem(text = track.displayTitle, detailText = track.displayArtist)
        item.handler = { _, completion ->
            runtime.playTrack(track.id)
            showNowPlaying()
            completion?.invoke()
        }
        return item
    }

    private fun showNowPlaying() {
        val nowPlaying = CPNowPlayingTemplate.sharedTemplate
        // Pushing a template that is already on the stack throws
        if (interfaceController.templates.none { it === nowPlaying }) {
            interfaceController.pushTemplate(nowPlaying, animated = true, completion = null)
        }
    }

    private companion object {
        const val ROOT_FOLDER_TITLE = "TaoPlayer"

        // English until the iOS strings are localized (milestone I2)
        fun tabTitle(tabId: String): String = when (tabId) {
            BrowseIds.TAB_FOLDERS -> "Folders"
            BrowseIds.TAB_ALL_TRACKS -> "All tracks"
            BrowseIds.TAB_GENRES -> "Genres"
            else -> tabId
        }

        fun tabSymbol(tabId: String): String = when (tabId) {
            BrowseIds.TAB_FOLDERS -> "folder"
            BrowseIds.TAB_GENRES -> "guitars"
            else -> "music.note.list"
        }

        fun trackCount(count: Int): String = if (count == 1) "1 track" else "$count tracks"
    }
}
