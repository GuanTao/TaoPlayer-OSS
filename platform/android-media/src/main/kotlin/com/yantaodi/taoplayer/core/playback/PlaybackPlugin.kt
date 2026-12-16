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

import androidx.media3.common.MediaItem
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import com.yantaodi.taoplayer.shared.library.BrowseSectionProvider
import com.yantaodi.taoplayer.shared.playback.PlaybackExtensions
import kotlinx.coroutines.CoroutineScope

/**
 * What an extension module adds to the playback runtime (docs/ARCHITECTURE.md, extension points): the closed
 * smart library registers one; the open build runs without any. Installed once, before the runtime
 * is created, with [TaoPlaybackRuntime.installPlugin].
 *
 * The plugin is created while the runtime is being built: its constructor may keep the runtime but
 * must not call it. Everything else is called once the runtime is complete, on the main thread
 * unless noted.
 */
interface PlaybackPlugin {
    /** Hooks of the shared controller: play contexts, voice words, listening, ... */
    val extensions: PlaybackExtensions get() = NoPlaybackExtensions

    /** PCM subscribers, in front of the open visualizer's. */
    val pcmTaps: List<PcmTap> get() = emptyList()

    /** Root browse tabs in front of the open ones (media center and Car App). */
    val browseSections: List<BrowseSectionProvider> get() = emptyList()

    /** Media center content for the media ids this plugin owns; null: none. */
    val mediaBrowse: MediaBrowseExtension? get() = null

    /** The runtime is complete: start collecting its flows here. */
    fun onRuntimeReady() {}

    companion object {
        /** No plugin: the open build. */
        val NONE: PlaybackPlugin = object : PlaybackPlugin {}
    }
}

private object NoPlaybackExtensions : PlaybackExtensions

/**
 * Media center content an extension module serves for its own media ids, next to the open browse
 * tree (root tabs, playlists, items inside them). Main thread.
 */
interface MediaBrowseExtension {
    /** The browsable item of root tab [sectionId], or null if the tab is not this extension's. */
    fun rootItem(sectionId: String): MediaItem?

    /** One page of the children of [parentId], or null if the id is not this extension's. */
    fun children(parentId: String, page: Int, pageSize: Int): List<MediaItem>?

    /** True if [mediaId] is an item of this extension ([item] answers it, null: unknown). */
    fun ownsItem(mediaId: String): Boolean

    fun item(mediaId: String): MediaItem?

    /**
     * What one of this extension's media ids asks to play, or null for an id it does not own. An
     * owned id it cannot resolve (a list a newer version had) gives `BrowseMediaRequest(null, null)`.
     */
    fun parse(mediaId: String): BrowseMediaRequest?

    /** The service's session is up: notify hosts of this extension's changes until [scope] ends. */
    fun attach(session: MediaLibrarySession, scope: CoroutineScope) {}
}

/** What a browse media id asks to play: a track (any id), within a play context or the library. */
data class BrowseMediaRequest(
    val context: com.yantaodi.taoplayer.core.model.PlayContext?,
    val trackId: String?
)
