/*
 * Copyright 2026 The TaoPlayer Authors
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

package com.yantaodi.taoplayer.feature.cartemplates

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime
import com.yantaodi.taoplayer.shared.library.BrowseIds
import com.yantaodi.taoplayer.shared.library.BrowseIndex
import com.yantaodi.taoplayer.shared.library.BrowseSectionProvider
import com.yantaodi.taoplayer.shared.library.BrowseSections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * AAOS Driving Mode browse screen built with Car App Library [TabTemplate] (CAL API 6+)
 * and graceful [ListTemplate] fallback.
 *
 * Root tabs (TabTemplate allows 4 at most): the installed [CarBrowseExtension]'s (the closed 推荐:
 * continue row, scenes, smart lists), then 文件夹 (Folders — USB directory tree), 全部曲目 (All
 * Tracks), 曲风 (Genres).
 */
class DrivingBrowseScreen(
    carContext: CarContext,
    private val runtime: TaoPlaybackRuntime,
    private val extension: CarBrowseExtension? = CarBrowseExtension.of(runtime),
    private val sections: List<BrowseSectionProvider> = runtime.browseSectionProviders
) : Screen(carContext) {

    private companion object {
        const val TAB_FOLDERS = "tab_folders"
        const val TAB_ALL = "tab_all"
        const val TAB_GENRES = "tab_genres"
        const val MAX_DRIVING_LIST_ITEMS = 12
    }

    private var activeTabId: String = TAB_FOLDERS
    private val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                observeJob?.cancel()
                observeJob = screenScope.launch {
                    combine(
                        runtime.playbackSnapshot,
                        runtime.storageStatus,
                        extension?.changes ?: flowOf(null)
                    ) { snap, storage, extensionRows ->
                        BrowseKey(snap.currentTrack?.id, snap.library, storage.volumeLabel, extensionRows)
                    }
                        // Library by identity (a new list is published per library change), not size:
                        // a rescan with renamed / replaced files keeps the count but not the rows
                        .distinctUntilChanged { old, new ->
                            old.currentId == new.currentId && old.library === new.library &&
                                old.label == new.label && old.extensionRows == new.extensionRows
                        }
                        .drop(1)
                        .collect {
                            invalidate()
                        }
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                observeJob?.cancel()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                screenScope.cancel()
            }
        })
    }

    override fun onGetTemplate(): Template {
        val snapshot = runtime.playbackSnapshot.value
        val storage = runtime.storageStatus.value
        val tracks = snapshot.library

        val listTemplate = buildListTemplateForTab(
            tabId = activeTabId,
            tracks = tracks,
            currentTrackId = snapshot.currentTrack?.id,
            sourceLabel = storage.volumeLabel
        )

        if (carContext.carAppApiLevel < 6) {
            return listTemplate
        }

        val tabCallback = object : TabTemplate.TabCallback {
            override fun onTabSelected(tabContentId: String) {
                if (activeTabId != tabContentId) {
                    activeTabId = tabContentId
                    invalidate()
                }
            }
        }

        val tabs = TabTemplate.Builder(tabCallback)
            .setHeaderAction(Action.APP_ICON)
        // Same tabs and order as the media center root: registered sections, then the open ones
        BrowseSections.root(sections).mapNotNull(::tabFor).forEach { tabs.addTab(it) }
        return tabs
            .setActiveTabContentId(activeTabId)
            .setTabContents(TabContents.Builder(listTemplate).build())
            .build()
    }

    /** The car tab for a browse root section, or null for a section this screen cannot show. */
    private fun tabFor(sectionId: String): Tab? {
        extension?.tab(carContext, sectionId)?.let { return it }
        val (contentId, title, icon) = when (sectionId) {
            BrowseIds.TAB_FOLDERS -> Triple(TAB_FOLDERS, R.string.car_tab_folders, R.drawable.ic_car_folder)
            BrowseIds.TAB_ALL_TRACKS -> Triple(TAB_ALL, R.string.car_tab_all_tracks, R.drawable.ic_car_music)
            BrowseIds.TAB_GENRES -> Triple(TAB_GENRES, R.string.car_tab_genres, R.drawable.ic_car_genre)
            else -> return null
        }
        return Tab.Builder()
            .setContentId(contentId)
            .setTitle(carContext.getString(title))
            .setIcon(carIcon(icon))
            .build()
    }

    private fun buildListTemplateForTab(
        tabId: String,
        tracks: List<AudioTrack>,
        currentTrackId: String?,
        sourceLabel: String
    ): ListTemplate {
        val listBuilder = ItemList.Builder()
            .setNoItemsMessage(carContext.getString(R.string.car_library_empty))

        when {
            extension?.fillTab(this, tabId, listBuilder, MAX_DRIVING_LIST_ITEMS) == true -> Unit

            tabId == TAB_FOLDERS -> {
                // Same grouping and order as the media service's browse tree
                val index = BrowseIndex(tracks)
                index.folders.take(MAX_DRIVING_LIST_ITEMS).forEach { folder ->
                    val folderTracks = index.tracksByFolder.getValue(folder)
                    val folderName = folder.trimStart('/').trim().ifEmpty { carContext.getString(R.string.car_root_folder) }
                    listBuilder.addItem(
                        Row.Builder()
                            .setTitle(folderName)
                            .addText(carContext.resources.getQuantityString(R.plurals.car_track_count_source, folderTracks.size, folderTracks.size, sourceLabel))
                            .setBrowsable(true)
                            .setOnClickListener {
                                screenManager.push(
                                    DrivingFolderScreen(
                                        carContext = carContext,
                                        runtime = runtime,
                                        folderPath = folder,
                                        folderTitle = folderName
                                    )
                                )
                            }
                            .build()
                    )
                }
            }

            tabId == TAB_GENRES -> {
                // browseGenre is never blank (Row.Builder.build() rejects an empty title)
                val index = BrowseIndex(tracks)
                index.genres.take(MAX_DRIVING_LIST_ITEMS).forEach { genre ->
                    val genreTracks = index.tracksByGenre.getValue(genre)
                    listBuilder.addItem(
                        Row.Builder()
                            .setTitle(genre)
                            .addText(carContext.resources.getQuantityString(R.plurals.car_track_count, genreTracks.size, genreTracks.size))
                            .setOnClickListener {
                                genreTracks.firstOrNull()?.let { first ->
                                    runtime.playTrackById(first.id, autoPlay = true)
                                    screenManager.showNowPlaying(carContext, runtime)
                                }
                            }
                            .build()
                    )
                }
            }

            else -> {
                tracks.take(MAX_DRIVING_LIST_ITEMS).forEach { track ->
                    listBuilder.addItem(trackRow(track, currentTrackId))
                }
            }
        }

        // MFT-1 compliance: always provide one-tap navigation to Now Playing from browsing screens
        val header = Header.Builder()
            .setTitle("TaoPlayer · $sourceLabel")
            .addEndHeaderAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.car_now_playing))
                    .setIcon(carIcon(R.drawable.ic_car_continue))
                    .setOnClickListener {
                        screenManager.showNowPlaying(carContext, runtime)
                    }
                    .build()
            )
            .build()

        return ListTemplate.Builder()
            .setHeader(header)
            .setSingleList(listBuilder.build())
            .build()
    }

    private fun trackRow(track: AudioTrack, currentTrackId: String?): Row {
        val prefix = if (track.id == currentTrackId) "▶ " else ""
        return Row.Builder()
            .setTitle("$prefix${track.displayTitle}")
            .addText("${track.displayArtist} · ${track.formatBadge}")
            .setOnClickListener {
                runtime.playTrackById(track.id, autoPlay = true)
                screenManager.showNowPlaying(carContext, runtime)
            }
            .build()
    }

    private data class BrowseKey(
        val currentId: String?,
        val library: List<AudioTrack>,
        val label: String,
        val extensionRows: Any?
    )

    private fun carIcon(resId: Int): CarIcon {
        return CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()
    }
}
