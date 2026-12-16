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

import com.yantaodi.taoplayer.shared.playback.VoiceRequest
import com.yantaodi.taoplayer.shared.playback.resolveVoiceRequest
import com.yantaodi.taoplayer.shared.playback.matchesSearch
import com.yantaodi.taoplayer.shared.library.BrowseIds
import com.yantaodi.taoplayer.shared.library.BrowseIndex
import com.yantaodi.taoplayer.shared.library.BrowseNode
import com.yantaodi.taoplayer.shared.library.BrowseSections
import com.yantaodi.taoplayer.shared.library.libraryBrowseChildren
import com.yantaodi.taoplayer.shared.library.pageOf
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Custom Media3 session commands shared between [TaoMediaLibraryService], AAOS OEM Media Center,
 * and the Car App Library Driving Mode module.
 */
object TaoMediaCommands {
    const val ACTION_GET_PLATFORM_TOKEN = "com.yantaodi.taoplayer.GET_PLATFORM_TOKEN"
    const val EXTRA_PLATFORM_TOKEN = "platform_token"
    const val ACTION_CYCLE_REPEAT = "com.yantaodi.taoplayer.CYCLE_REPEAT"
    const val ACTION_TOGGLE_SHUFFLE = "com.yantaodi.taoplayer.TOGGLE_SHUFFLE"

    val CMD_GET_PLATFORM_TOKEN = SessionCommand(ACTION_GET_PLATFORM_TOKEN, Bundle.EMPTY)
    val CMD_CYCLE_REPEAT = SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY)
    val CMD_TOGGLE_SHUFFLE = SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY)
}

/**
 * AAOS-compliant Media3 MediaLibraryService powering Driving Mode (Car App Library & OEM Media Center),
 * steering wheel controls, instrument cluster metadata, Google Assistant voice search (`VC-1`),
 * and playback resumption.
 */
@OptIn(UnstableApi::class)
class TaoMediaLibraryService : MediaLibraryService() {

    private lateinit var runtime: TaoPlaybackRuntime
    // Content of the installed plugin (the closed "Recommended" tab), or null
    private var extension: MediaBrowseExtension? = null
    private var mediaLibrarySession: MediaLibrarySession? = null

    // Folder / genre grouping of the library, rebuilt only when the library instance changes.
    // Hosts page through folders and genres one request at a time; regrouping and re-sorting a
    // 50k-track library on the main thread for every page made browsing visibly stall.
    private var browseIndex: BrowseIndex? = null
    private var notifiedIndex: BrowseIndex? = null

    /** Main thread only (Media3 callbacks and the queue collector both run there). */
    private fun browseIndexFor(tracks: List<AudioTrack>): BrowseIndex =
        browseIndex?.takeIf { it.source === tracks } ?: BrowseIndex(tracks).also { browseIndex = it }
    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, t ->
            Log.e(TAG, "Unhandled media service coroutine failure", t)
        }
    )

    override fun onCreate() {
        super.onCreate()
        runtime = TaoPlaybackRuntime.getInstance(this)
        extension = runtime.plugin.mediaBrowse
        val session = MediaLibrarySession.Builder(this, WrappingSessionPlayer(runtime), LibraryCallback())
            .setId("TaoPlayerMediaSession")
            .setMediaButtonPreferences(playbackModeButtons())
            .build()
        mediaLibrarySession = session
        currentPlatformToken = session.platformToken
        // The runtime (and its player) outlives this service: removed again in onDestroy
        runtime.player.addListener(playbackModeListener)

        // Notify AAOS OEM Media Center whenever the browsable library changes. This must follow the
        // RUNTIME library (what onGetChildren serves), not storage libraryTracks: both are collected
        // independently, so notifying on libraryTracks could make the host re-query before the
        // runtime swapped its library and cache the stale list.
        serviceScope.launch {
            runtime.playbackSnapshot
                .map { it.library }
                .distinctUntilChanged { old, new -> old === new }
                .collect { tracks -> notifyLibraryChanged(tracks) }
        }
        extension?.attach(session, serviceScope)
    }

    /** Root tab ids: the registered sections (closed "Recommended"), then folders / all tracks / genres. */
    private fun rootSections(): List<String> = BrowseSections.root(runtime.browseSectionProviders)

    private fun notifyLibraryChanged(tracks: List<AudioTrack>) {
        val session = mediaLibrarySession ?: return
        // Last NOTIFIED index, not browseIndex: an onGetChildren for the new queue may already have
        // rebuilt browseIndex before this collector ran
        val previous = notifiedIndex
        val index = browseIndexFor(tracks)
        notifiedIndex = index
        session.notifyChildrenChanged(ROOT_ID, rootSections().size, null)
        session.notifyChildrenChanged(TAB_ALL_TRACKS, tracks.size, null)
        // Hosts subscribe to opened folder / genre pages too; only subscribers receive these
        index.childCountChanges(previous).forEach { (id, count) -> session.notifyChildrenChanged(id, count, null) }
    }

    /**
     * Shuffle / repeat buttons for controllers that have no controls of their own for them: the
     * AAOS media center and the Car App driving template show them as the session's custom actions
     * (platform PlaybackState custom actions). Icon and label follow the current mode, so they are
     * republished whenever it changes, whoever changed it (HUD, media center, voice).
     */
    private fun playbackModeButtons(): List<CommandButton> {
        val player = runtime.player
        return listOf(
            PlaybackModeButtons.shuffle(player.shuffleModeEnabled),
            PlaybackModeButtons.repeat(player.repeatMode)
        ).map { spec ->
            CommandButton.Builder(spec.icon)
                .setDisplayName(getString(spec.label))
                .setSessionCommand(SessionCommand(spec.action, Bundle.EMPTY))
                .build()
        }
    }

    private val playbackModeListener = object : Player.Listener {
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = publishPlaybackModeButtons()
        override fun onRepeatModeChanged(repeatMode: Int) = publishPlaybackModeButtons()
    }

    private fun publishPlaybackModeButtons() {
        mediaLibrarySession?.setMediaButtonPreferences(playbackModeButtons())
    }

    /**
     * A media id of the plugin (scene / smart list, a track in one: see
     * [MediaBrowseExtension.parse]), otherwise a plain track id (library).
     */
    private fun parseBrowseMediaId(mediaId: String?): BrowseMediaRequest {
        if (mediaId == null) return BrowseMediaRequest(null, null)
        return extension?.parse(mediaId) ?: BrowseMediaRequest(null, mediaId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onDestroy() {
        runtime.player.removeListener(playbackModeListener)
        serviceScope.cancel()
        currentPlatformToken = null
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        super.onDestroy()
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ConnectionResult {
            val sessionCommands = ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(TaoMediaCommands.CMD_GET_PLATFORM_TOKEN)
                .add(TaoMediaCommands.CMD_CYCLE_REPEAT)
                .add(TaoMediaCommands.CMD_TOGGLE_SHUFFLE)
                .build()
            return ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            return when (customCommand.customAction) {
                TaoMediaCommands.ACTION_GET_PLATFORM_TOKEN -> {
                    val extras = Bundle().apply {
                        putParcelable(TaoMediaCommands.EXTRA_PLATFORM_TOKEN, session.platformToken)
                    }
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, extras))
                }

                TaoMediaCommands.ACTION_CYCLE_REPEAT -> {
                    runtime.cycleRepeatMode()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                TaoMediaCommands.ACTION_TOGGLE_SHUFFLE -> {
                    runtime.toggleShuffle()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                else -> super.onCustomCommand(session, controller, customCommand, args)
            }
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootExtras = Bundle().apply {
                putBoolean(CONTENT_STYLE_SUPPORTED, true)
                putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
                putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
            }
            val root = browsableItem(
                id = ROOT_ID,
                title = "TaoPlayer",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
            )
            val responseParams = LibraryParams.Builder()
                .setExtras(rootExtras)
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, responseParams))
        }

        private fun getChildrenImpl(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            // Media3 rejects (IllegalStateException "Invalid size=…, pageSize=…") any result larger
            // than the requested pageSize, so large USB libraries MUST be sliced per page via pageOf().
            val tracks = runtime.librarySnapshot()
            val items: List<MediaItem> = when {
                parentId == ROOT_ID -> rootSections().mapNotNull(::rootItem)

                // The plugin's tabs and playlists (closed "Recommended"), then the open browse tree
                else -> extension?.children(parentId, page, pageSize) ?: run {
                    // Slice before converting so each page costs O(pageSize), not O(library size)
                    val nodes = libraryBrowseChildren(browseIndexFor(tracks), parentId, page, pageSize).orEmpty()
                    nodes.map { node ->
                        when (node) {
                            is BrowseNode.Track -> node.track.toMediaItem()
                            is BrowseNode.Folder -> browsableItem(
                                id = node.id,
                                title = node.path.trimStart('/').ifEmpty { getString(R.string.browse_root_folder) },
                                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
                            )
                            is BrowseNode.Genre -> browsableItem(
                                id = node.id,
                                title = node.name,
                                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_GENRES
                            )
                        }
                    }
                }
            }

            // Every branch except ROOT is already sliced; slicing ROOT here keeps it within pageSize
            val pageItems = if (parentId == ROOT_ID) pageOf(items, page, pageSize) else items
            return Futures.immediateFuture(
                LibraryResult.ofItemList(ImmutableList.copyOf(pageItems), params)
            )
        }

        private fun getItemImpl(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            extension?.takeIf { it.ownsItem(mediaId) }?.let { ext ->
                val item = ext.item(mediaId) ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
                return Futures.immediateFuture(LibraryResult.ofItem(item, null))
            }
            val request = parseBrowseMediaId(mediaId)
            val match = request.trackId?.let { runtime.libraryTrack(it) }
                ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            val item = match.toMediaItem().let { if (mediaId != match.id) it.buildUpon().setMediaId(mediaId).build() else it }
            return Futures.immediateFuture(LibraryResult.ofItem(item, null))
        }

        private fun addMediaItemsImpl(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val query = mediaItems.firstOrNull()?.requestMetadata?.searchQuery
            if (query != null) {
                val matches = if (query.isBlank()) {
                    runtime.currentQueueSnapshot()
                } else {
                    searchTracks(query).ifEmpty { runtime.currentQueueSnapshot() }
                }
                return Futures.immediateFuture(matches.map { it.toMediaItem() }.toMutableList())
            }
            val resolved = mediaItems.mapNotNull { requested ->
                parseBrowseMediaId(requested.mediaId).trackId?.let { runtime.libraryTrack(it) }?.toMediaItem()
                    ?: requested.takeIf { it.localConfiguration != null }
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }

        private fun setMediaItemsImpl(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val snapshot = runtime.playbackSnapshot.value
            val current = snapshot.currentTrack
            // Support Google Assistant voice play requests (`VC-1`).
            // Note: legacy `playFromSearch("", extras)` ("Play music") arrives with non-null blank
            // `searchQuery == ""` and blank `mediaId == ""`; treat any non-null `searchQuery` as a
            // voice search so blank queries resume the current queue instead of failing unknownMediaId.
            val searchQuery = mediaItems.firstOrNull()?.requestMetadata?.searchQuery
            if (searchQuery != null) {
                if (searchQuery.isBlank()) {
                    return keepCurrent(snapshot.positionMs)
                }
                // Assistant "play <song>" (legacy playFromSearch arrives here too, then play):
                // right after ignition the library is only the demo seed, see rememberSearchForStartupHold
                runtime.rememberSearchForStartupHold(searchQuery)
                return when (val request = resolveVoiceRequest(runtime.librarySnapshot(), searchQuery, current?.id, runtime.voiceResolvers, runtime::contextTracks)) {
                    // No match / same track: keep the queue and position instead of restarting it
                    null -> keepCurrent(snapshot.positionMs)
                    is VoiceRequest.Track -> adopted(PlayContext.Library, request.track.id, 0L, request.track.id)
                    // "play something calm": the scene from its start, or on if it already plays
                    is VoiceRequest.InContext ->
                        if (runtime.currentContext() == request.context) keepCurrent(snapshot.positionMs)
                        else adopted(request.context, null, 0L, searchQuery)
                }
            }

            val requestedFirstId = mediaItems.getOrNull(startIndex)?.mediaId ?: mediaItems.firstOrNull()?.mediaId
            val request = parseBrowseMediaId(requestedFirstId)
            return when {
                requestedFirstId == CONTINUE_ID -> keepCurrent(snapshot.positionMs)
                // A scene / smart list itself (playable folder): plays from its start, or on if already playing
                request.context != null && request.trackId == null ->
                    if (runtime.currentContext() == request.context) keepCurrent(snapshot.positionMs)
                    else adopted(request.context, null, 0L, requestedFirstId)
                request.trackId == null -> unknownMediaId(requestedFirstId)
                else -> adopted(
                    request.context ?: PlayContext.Library,
                    request.trackId,
                    startPositionMs.coerceAtLeast(0L),
                    requestedFirstId
                )
            }
        }

        /** The queue that is playing, at the current track ("Continue", unmatched voice search). */
        private fun keepCurrent(positionMs: Long): ListenableFuture<MediaItemsWithStartPosition> {
            val currentId = runtime.playbackSnapshot.value.currentTrack?.id
            val queue = runtime.adoptControllerQueue(runtime.currentContext(), currentId)
                ?: runtime.adoptControllerQueue(runtime.currentContext(), null)
                ?: return unknownMediaId(CONTINUE_ID)
            val position = if (currentId != null) positionMs else 0L
            return Futures.immediateFuture(MediaItemsWithStartPosition(queue.mediaItems, queue.startIndex, position))
        }

        private fun adopted(
            context: PlayContext,
            trackId: String?,
            positionMs: Long,
            requestedId: String?
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val queue = runtime.adoptControllerQueue(context, trackId) ?: return unknownMediaId(requestedId)
            return Futures.immediateFuture(MediaItemsWithStartPosition(queue.mediaItems, queue.startIndex, positionMs))
        }

        /**
         * A stale id (host page / "recently played" cache from a drive that is gone or was rescanned,
         * a smart list that changed). Falling back to index 0 replaced the playlist and restarted the
         * library from its first track, interrupting what was playing. A failed future makes Media3
         * reject the command and leave the player untouched.
         */
        private fun unknownMediaId(id: String?): ListenableFuture<MediaItemsWithStartPosition> {
            Log.w(TAG, "setMediaItems for unknown media id '$id'; ignored")
            return Futures.immediateFailedFuture(IllegalArgumentException("Unknown media id: $id"))
        }

        private fun searchImpl(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            val count = searchTracks(query).size
            session.notifySearchResultChanged(browser, query, count, params)
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        private fun getSearchResultImpl(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val matches = pageOf(searchTracks(query), page, pageSize).map { it.toMediaItem() }
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(matches), params))
        }

        private fun playbackResumptionImpl(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val snapshot = runtime.playbackSnapshot.value
            val items = runtime.mediaItemsFor(snapshot.queue)
            val index = snapshot.currentIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
            return Futures.immediateFuture(MediaItemsWithStartPosition(items, index, snapshot.positionMs))
        }

        // ---- Crash guards: Media3 invokes these on the main thread; an exception here kills the
        // process (and playback). Failures are logged and reported to the controller instead.

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = guardLibrary("getChildren($parentId)") {
            getChildrenImpl(session, browser, parentId, page, pageSize, params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> = guardLibrary("getItem($mediaId)") {
            getItemImpl(session, browser, mediaId)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> = guardLibrary<Void>("search") {
            searchImpl(session, browser, query, params)
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = guardLibrary("getSearchResult") {
            getSearchResultImpl(session, browser, query, page, pageSize, params)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> = guardFuture("addMediaItems") {
            addMediaItemsImpl(mediaSession, controller, mediaItems)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaItemsWithStartPosition> = guardFuture("setMediaItems") {
            setMediaItemsImpl(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaItemsWithStartPosition> = guardFuture("playbackResumption") {
            playbackResumptionImpl(mediaSession, controller)
        }

        private inline fun <T : Any> guardLibrary(
            operation: String,
            block: () -> ListenableFuture<LibraryResult<T>>
        ): ListenableFuture<LibraryResult<T>> = try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "Library callback $operation failed", e)
            Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_UNKNOWN))
        }

        private inline fun <T> guardFuture(operation: String, block: () -> ListenableFuture<T>): ListenableFuture<T> = try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "Session callback $operation failed", e)
            Futures.immediateFailedFuture(e)
        }

        private fun searchTracks(query: String) =
            runtime.librarySnapshot().filter { it.matchesSearch(query) }

        /** A root tab as a browsable item; null for a tab this service has no title for. */
        private fun rootItem(id: String): MediaItem? = when (id) {
            TAB_FOLDERS -> browsableItem(id, getString(R.string.browse_tab_folders), MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            TAB_ALL_TRACKS -> browsableItem(id, getString(R.string.browse_tab_all_tracks), MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS)
            TAB_GENRES -> browsableItem(id, getString(R.string.browse_tab_genres), MediaMetadata.MEDIA_TYPE_FOLDER_GENRES)
            else -> extension?.rootItem(id)
        }

        private fun browsableItem(id: String, title: String, mediaType: Int): MediaItem {
            val metadata = MediaMetadata.Builder()
                .setTitle(title)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(mediaType)
                .setExtras(Bundle())
                .build()
            return MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(metadata)
                .build()
        }
    }

    companion object {
        // The library ids live in shared:library (BrowseIds); these names stay for existing callers
        const val ROOT_ID = BrowseIds.ROOT
        const val TAB_RECOMMEND = BrowseIds.TAB_RECOMMEND
        const val TAB_CONTINUE = BrowseIds.TAB_CONTINUE
        const val CONTINUE_ID = BrowseIds.CONTINUE
        const val TAB_FOLDERS = BrowseIds.TAB_FOLDERS
        const val TAB_ALL_TRACKS = BrowseIds.TAB_ALL_TRACKS
        const val TAB_GENRES = BrowseIds.TAB_GENRES
        private const val TAG = "TaoMediaLibService"

        // Standard Android Automotive Media Center content style hints
        private const val CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
        private const val CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        private const val CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val CONTENT_STYLE_LIST_ITEM_HINT_VALUE = 1

        /**
         * Live platform MediaSession token while the service is running in-process, so
         * `TaoCarSession` can register it synchronously before the first `onGetTemplate()` call
         * instead of waiting on an async controller round-trip (which triggers a ~10 s host
         * refresh throttle between the temporary `PaneTemplate` and `MediaPlaybackTemplate`).
         */
        @Volatile
        var currentPlatformToken: android.media.session.MediaSession.Token? = null
            private set
    }
}
