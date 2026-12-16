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

import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.PlaybackRepeatMode
import com.yantaodi.taoplayer.core.model.PlaybackSnapshot
import com.yantaodi.taoplayer.core.model.StorageConnectionState
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.VolumeResumePoint
import com.yantaodi.taoplayer.shared.foundation.AppDispatchers
import com.yantaodi.taoplayer.shared.library.PlaybackLibrary
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A [PlaybackEngine] whose playlist holds platform items [I] (Media3 MediaItem on Android). */
interface QueueEngine<I> : PlaybackEngine {
    /** The platform item of [track]. Called off the main thread for large libraries. */
    fun itemFor(track: AudioTrack): I

    /** Replaces the playlist. */
    fun setItems(items: List<I>, startIndex: Int, startPositionMs: Long)
}

/** User-visible playback notices, from the platform's resources. */
interface PlaybackStrings {
    /** A play is held until the restored source is ready. */
    val startupPlayHeld: String
    /** A held play was cancelled by a second tap. */
    val autoplayCancelled: String
    /** The playing USB drive was unplugged. */
    val usbRemoved: String
    /** A read failed because the USB drive is gone. */
    val usbLost: String
    /** A file could not be played and was skipped. */
    fun decodeSkipped(errorCodeName: String): String
}

/**
 * Hooks for what is not part of the open playback rules: smart lists and scenes, voice words for
 * them, listening statistics, live mood, the visualizer clock (docs/ARCHITECTURE.md, extension points). Every
 * method has a no-op default. All are called on the main thread.
 */
interface PlaybackExtensions {
    /**
     * Resolvers of [PlayContext.Extension]s (smart lists, scenes), by type. An extension with no
     * resolver, or one its resolver does not know, has no tracks.
     */
    val contextResolvers: List<PlayContextResolver> get() = emptyList()

    /** Voice words for smart lists / scenes ("play something calm"), asked in order. */
    val voiceResolvers: List<VoiceQueryResolver> get() = emptyList()

    /** A library from the storage side is about to be applied or refreshed. */
    suspend fun onLibraryArriving(tracks: List<AudioTrack>) {}

    /** Before the controller's own handling of the change. */
    fun onIsPlayingChanged(isPlaying: Boolean) {}

    /** The play order ended. */
    fun onEnded() {}

    /** Before the controller's own handling; [fromErrorSkip]: a bad file was skipped. */
    fun onItemTransition(mediaId: String?, transition: PlaybackEngine.Transition, fromErrorSkip: Boolean) {}

    /** The track now loaded or playing (null: none). */
    fun onCurrentTrackChanged(track: AudioTrack?) {}

    /** Every [PlaybackController.TICK_MS] while playing, before the snapshot is republished. */
    fun onTick() {}
}

/**
 * The playback rules shared by every platform (docs/ARCHITECTURE.md): library and queue
 * bookkeeping, play contexts, the play held during the startup restore, bad-file and USB-loss
 * handling, resume points, the published [PlaybackSnapshot].
 *
 * Main thread only, except the snapshot getters marked otherwise. [scope] must run on the main
 * thread; [computeDispatcher] builds platform items for large libraries.
 */
class PlaybackController<I>(
    private val engine: QueueEngine<I>,
    private val library: PlaybackLibrary,
    private val strings: PlaybackStrings,
    private val extensions: PlaybackExtensions,
    private val scope: CoroutineScope,
    private val elapsedRealtimeMs: () -> Long,
    private val computeDispatcher: CoroutineDispatcher = AppDispatchers.default
) {
    // Shown while a held startup play waits for the restored library; compared by content below,
    // so resolved once
    private val startupPlayHeldMessage = strings.startupPlayHeld

    private val _snapshot = MutableStateFlow(PlaybackSnapshot())
    val snapshot: StateFlow<PlaybackSnapshot> = _snapshot.asStateFlow()

    // Drives the position ticker (main thread writes)
    private val isPlayingFlow = MutableStateFlow(false)

    // Written on main thread, read by session binder callbacks / car screens.
    // Library = every track of the active source (browse, search); queue = what is playing, the
    // whole library or a subset of it (a smart list), see currentContext.
    @Volatile
    private var currentLibrary: List<AudioTrack> = emptyList()
    @Volatile
    private var libraryPrepared: PreparedQueue<I> = PreparedQueue.empty()
    private val _libraryFlow = MutableStateFlow<List<AudioTrack>>(emptyList())
    /** The active source's library, as applied to the player. */
    val libraryFlow: StateFlow<List<AudioTrack>> = _libraryFlow.asStateFlow()
    @Volatile
    private var currentContext: PlayContext = PlayContext.Library
    @Volatile
    private var currentQueue: List<AudioTrack> = emptyList()
    // trackId -> index in currentQueue. Tracks are resolved by the engine's media id, never by the
    // engine's item index: a session controller (AAOS Media Center, Assistant) may add / remove /
    // move items, after which engine indices no longer line up with currentQueue.
    @Volatile
    private var queueIndexById: Map<String, Int> = emptyMap()
    // Platform items of currentQueue (same order), reused by session callbacks instead of rebuilding
    @Volatile
    private var currentItems: List<I> = emptyList()

    /** Volume id of the applied library, or null. */
    var loadedVolumeId: String? = null
        private set
    private val badTrackIds = LinkedHashSet<String>()

    // Deferred decision for a USB read error, see onError()
    private var pendingUsbErrorCheck: Job? = null

    // A play request (OEM boot autoplay, steering wheel, UI, voice) that arrived while the source
    // restored at startup (the drive left plugged in, or car local storage) was still loading.
    private var deferredStartupPlay = false

    // The source whose startup restore [deferredStartupPlay] waits for
    private var deferredStartupSource: StorageSourceType? = null

    // Voice query of a play held during the startup restore ("play <song>" right after ignition):
    // matched again against the restored library when it arrives
    private var deferredSearchQuery: String? = null

    // True from the cold-start seed until the storage side publishes its first library. When that
    // library is the same list, the seed is kept as is (isSameTrackList), so its stored resume point
    // has to be applied onto the seed.
    private var seedAwaitingLibrary = false

    // Last error banner text and until when it stays visible. Without this the position ticker
    // republished with errorMessage = null, so a "skipped bad file" notice lasted one tick.
    private var stickyErrorMessage: String? = null
    private var stickyErrorUntilMs = 0L

    // The next item transition is skipBadTrack moving on, not the user skipping
    private var errorSkipPending = false

    init {
        engine.addListener(object : PlaybackEngine.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                extensions.onIsPlayingChanged(isPlaying)
                isPlayingFlow.value = isPlaying
                if (!isPlaying) {
                    persistCurrentResumePoint()
                }
                publishSnapshot()
            }

            override fun onStateChanged(state: PlaybackEngine.State) {
                if (state == PlaybackEngine.State.ENDED) extensions.onEnded()
                publishSnapshot()
            }

            // A controller queue swap that keeps the current item fires no item transition
            override fun onPlaylistChanged() = publishSnapshot()

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean) {
                // OEMs with boot autoplay (e.g. Ford) send play right after ignition, usually before
                // the drive left plugged in is mounted. Playing now would play the seed queue first
                // and switch to the USB resume point seconds later (a full scan on a first run).
                // Hold the request instead and start the USB library when it arrives.
                if (playWhenReady && startupPlayHoldApplies()) {
                    deferredStartupPlay = true
                    deferredStartupSource = startupRestoreTarget()
                    engine.pause()
                    // Otherwise a UI / steering-wheel play looks ignored and gets pressed repeatedly
                    publishSnapshot(errorMessage = startupPlayHeldMessage)
                }
            }

            override fun onItemTransition(mediaId: String?, transition: PlaybackEngine.Transition) {
                val fromErrorSkip = errorSkipPending
                errorSkipPending = false
                extensions.onItemTransition(mediaId, transition, fromErrorSkip)
                extensions.onCurrentTrackChanged(currentTrack())
                // A playlist swap (applyQueue / controller setMediaItems) lands exactly on the
                // position that was just loaded, so there is nothing new to save. Persisting here
                // would also clobber the stored resume point with the cold-start seed (track 1 @ 0)
                // before the storage side reads it back.
                if (transition != PlaybackEngine.Transition.PLAYLIST_CHANGED) {
                    persistCurrentResumePoint()
                }
                publishSnapshot()
            }

            override fun onRepeatModeChanged(mode: PlaybackRepeatMode) = publishSnapshot()

            override fun onShuffleChanged(enabled: Boolean) = publishSnapshot()

            override fun onError(error: PlaybackEngine.Error) {
                cancelPendingUsbErrorCheck()
                val failedTrack = currentTrack()

                val isUsbTrack = failedTrack?.sourceType == StorageSourceType.USB_HOST
                when (decidePlaybackErrorAction(isUsbTrack, isUsbTrack && isUsbGone(), error.code)) {
                    PlaybackErrorAction.PAUSE_FOR_USB_LOSS -> pauseForUsbLoss()
                    PlaybackErrorAction.RECHECK_LATER -> {
                        persistCurrentResumePoint()
                        val failedId = failedTrack?.id
                        pendingUsbErrorCheck = scope.launch {
                            delay(USB_ERROR_RECHECK_MS)
                            pendingUsbErrorCheck = null
                            // Superseded: re-prepared, queue swapped or another item selected meanwhile
                            if (!engine.hasError || currentTrack()?.id != failedId) return@launch
                            if (isUsbGone()) pauseForUsbLoss() else skipBadTrack(failedTrack, error)
                        }
                    }
                    PlaybackErrorAction.SKIP -> skipBadTrack(failedTrack, error)
                }
            }
        })

        // Startup restore ended without that source's library (mount failed, local storage empty,
        // user switched source): honour a held play request on whatever is loaded now instead of
        // dropping it
        scope.launch {
            library.startupRestorePending.collect { pending ->
                if (pending != null || !deferredStartupPlay) return@collect
                // A published restored library is applied (and the request consumed) by its collector
                if (library.libraryTracks.value.firstOrNull()?.sourceType == deferredStartupSource) {
                    return@collect
                }
                deferredStartupPlay = false
                deferredStartupSource = null
                deferredSearchQuery = null
                clearStartupPlayHeldBanner()
                prepareToPlay()
                engine.play()
            }
        }
    }

    /**
     * Seeds [seed] (paused at its start) so there is something to play at once, runs
     * [initializeLibrary] (the storage side starts probing its sources), then follows the published
     * libraries, USB unplugs and the position ticker.
     */
    fun start(seed: List<AudioTrack>, initializeLibrary: () -> Unit) {
        loadTracks(seed, startIndex = 0, startPositionMs = 0L, autoPlay = false)
        seedAwaitingLibrary = true
        initializeLibrary()

        // Library updates from the storage side, with per-volume resume
        scope.launch {
            library.libraryTracks.collect { incomingTracks ->
                if (incomingTracks.isEmpty()) return@collect
                val firstLibrary = seedAwaitingLibrary
                seedAwaitingLibrary = false
                if (isSameLibrary(incomingTracks)) {
                    if (firstLibrary) applyResumeOntoSeed(library.activeResumePoint.value)
                    // A rescan may have added first-seen dates; nothing else changed
                    extensions.onLibraryArriving(incomingTracks)
                    // Same tracks, newer details (e.g. a rescan read the .m4a codec the cached
                    // library did not have): swap the track objects, never the engine's playlist,
                    // so playback is not interrupted
                    val current = currentLibrary
                    val refreshed = withContext(computeDispatcher) {
                        if (incomingTracks != current) PreparedQueue.of(incomingTracks, engine::itemFor) else null
                    }
                    if (refreshed != null && isSameLibrary(refreshed.tracks)) refreshLibraryDetails(refreshed)
                    return@collect
                }
                // Published together with the tracks; capture it before suspending so a newer
                // publish cannot swap it for another volume's point meanwhile.
                val resume = library.activeResumePoint.value
                val autoplayAllowed = library.libraryAutoplayAllowed.value
                // Building items for a 50k-track USB library takes long enough on a head-unit SoC
                // to jank (or ANR) the main thread: do it off-main, then apply on main.
                val prepared = withContext(computeDispatcher) { PreparedQueue.of(incomingTracks, engine::itemFor) }
                // Before applying: a smart-list / scene resume point is rebuilt from these
                extensions.onLibraryArriving(incomingTracks)
                handleIncomingLibraryTracks(prepared, resume, autoplayAllowed, firstLibrary)
            }
        }

        // Sudden USB unplug: snapshot the resume point and pause the USB stream. Keyed on the state
        // only: other field updates while DETACHED must not re-pause / re-notify.
        scope.launch {
            library.storageStatus
                .distinctUntilChangedBy { it.state }
                .collect { status ->
                    if (status.state == StorageConnectionState.DETACHED) {
                        val active = currentTrack()
                        if (active?.sourceType == StorageSourceType.USB_HOST) {
                            persistCurrentResumePoint()
                            if (engine.isPlaying) {
                                engine.pause()
                            }
                            publishSnapshot(errorMessage = strings.usbRemoved)
                        }
                    }
                }
        }

        // Position ticker + resume checkpoint (every RESUME_SAVE_TICKS ticks). Runs only while
        // playing: a paused head unit is not woken several times a second for nothing.
        scope.launch {
            isPlayingFlow.collectLatest { playing ->
                if (!playing) return@collectLatest
                var tickCount = 0
                while (isActive) {
                    delay(TICK_MS)
                    extensions.onTick()
                    publishSnapshot()
                    tickCount++
                    if (tickCount % RESUME_SAVE_TICKS == 0) {
                        persistCurrentResumePoint()
                    }
                }
            }
        }
    }

    /**
     * The seed library came back as the very list that was seeded at track 1 @ 0: move to its
     * stored resume point, still paused (MA-1). Skipped if something already moved the engine
     * meanwhile (a play, a seek, another track), so a user action is never undone.
     */
    private fun applyResumeOntoSeed(resume: VolumeResumePoint?) {
        val point = resume?.takeIf { it.volumeId == loadedVolumeId } ?: return
        if (engine.isPlaying || engine.currentIndex != 0 || engine.positionMs > 0L) return
        val idx = playerIndexOf(point.trackId).takeIf { it >= 0 } ?: return
        engine.seekTo(idx, point.positionMs.coerceAtLeast(0L))
        publishSnapshot()
    }

    private fun isSameLibrary(incomingTracks: List<AudioTrack>): Boolean =
        isSameTrackList(incomingTracks, currentLibrary, loadedVolumeId)

    private fun handleIncomingLibraryTracks(
        prepared: PreparedQueue<I>,
        resumePoint: VolumeResumePoint?,
        autoplayAllowed: Boolean,
        replacesSeed: Boolean = false
    ) {
        val incomingTracks = prepared.tracks
        // The library may have been swapped while the items were being built
        if (isSameLibrary(incomingTracks)) return
        val incomingVolumeId = incomingTracks.first().volumeId
        val wasPlaying = engine.isPlaying
        val currentTrack = currentTrack()

        // Same volume incremental scan update: avoid interrupting active playback
        if (loadedVolumeId == incomingVolumeId) {
            setLibrary(prepared)
            // Playing a smart list or scene: keep it, minus the tracks that are gone from the drive
            val context = currentContext
            if (context != PlayContext.Library && currentTrack != null) {
                val kept = currentQueue.mapNotNull { prepared.trackById(it.id) }
                val idx = kept.indexOfFirst { it.id == currentTrack.id }
                if (idx >= 0) {
                    applyQueue(prepare(kept), idx, engine.positionMs, wasPlaying, context)
                    return
                }
            }
            val restart = resolveSameVolumeRestart(
                currentTrackId = currentTrack?.id,
                currentPositionMs = engine.positionMs,
                incomingTracks = incomingTracks
            )
            applyQueue(
                prepared = prepared,
                startIndex = restart.index,
                startPositionMs = restart.positionMs,
                autoPlay = wasPlaying,
                context = PlayContext.Library
            )
            return
        }

        // Volume changed: save previous volume's resume point before switching. Not for the
        // cold-start seed nobody touched: it sits at track 1 @ 0, not where that library was left,
        // and saving it would overwrite its real resume point.
        val seedUntouched = replacesSeed && !wasPlaying && engine.currentIndex == 0 && engine.positionMs == 0L
        if (!seedUntouched) persistCurrentResumePoint()
        setLibrary(prepared)

        val resume = resumePoint?.takeIf { it.volumeId == incomingVolumeId }
        val resumeIdx = resume?.let { rp ->
            incomingTracks.indexOfFirst { it.id == rp.trackId }.takeIf { it >= 0 }
        } ?: 0
        val resumePosMs = if (resume != null && incomingTracks.getOrNull(resumeIdx)?.id == resume.trackId) {
            resume.positionMs.coerceAtLeast(0L)
        } else {
            0L
        }

        val incomingSource = incomingTracks.first().sourceType
        val isUsb = incomingSource == StorageSourceType.USB_HOST
        // A play held during the startup restore is a real play request (system / user): honour it
        val heldPlay = deferredStartupPlay && incomingSource == deferredStartupSource
        val heldVoice = deferredSearchQuery.takeIf { heldPlay }?.let {
            resolveVoice(incomingTracks, it, currentTrackId = null)
        }
        val start = resolveLibraryStart(
            tracks = incomingTracks,
            heldSearchQuery = deferredSearchQuery.takeIf { heldPlay },
            resumeIndex = resumeIdx,
            resumePositionMs = resumePosMs
        )
        if (isUsb || heldPlay) {
            deferredStartupPlay = false
            deferredStartupSource = null
            deferredSearchQuery = null
        }
        if (heldPlay) clearStartupPlayHeldBanner()
        val autoPlay = shouldAutoPlayNewLibrary(
            wasPlaying = wasPlaying || heldPlay,
            isUsb = isUsb,
            autoplayAllowed = autoplayAllowed
        )
        // A held "play something calm": the scene of this library
        if (heldVoice is VoiceRequest.InContext) {
            applyQueue(prepare(contextTracks(heldVoice.context)), 0, 0L, autoPlay, heldVoice.context)
            return
        }
        // The volume was left playing a smart list or scene: rebuild it (same rules, this volume's
        // data, today's seed) and continue there if the track is still in it; otherwise the
        // library at the same track. A held voice query wins: it searched the library.
        val resumeContext = resume?.context
        if (resumeContext != null && resumeContext != PlayContext.Library &&
            start.index == resumeIdx && resume.trackId == incomingTracks.getOrNull(resumeIdx)?.id
        ) {
            val subset = contextTracks(resumeContext)
            val idx = subset.indexOfFirst { it.id == resume.trackId }
            if (idx >= 0) {
                applyQueue(prepare(subset), idx, start.positionMs, autoPlay, resumeContext)
                return
            }
        }
        applyQueue(
            prepared = prepared,
            startIndex = start.index,
            startPositionMs = start.positionMs,
            autoPlay = autoPlay,
            context = PlayContext.Library
        )
    }

    /** Applies [tracks] as library and queue. */
    fun loadTracks(
        tracks: List<AudioTrack>,
        startIndex: Int = 0,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = false
    ) {
        val prepared = prepare(tracks)
        setLibrary(prepared)
        applyQueue(prepared, startIndex, startPositionMs, autoPlay, PlayContext.Library)
    }

    private fun prepare(tracks: List<AudioTrack>): PreparedQueue<I> = PreparedQueue.of(tracks, engine::itemFor)

    /** The active source's library; the queue is set separately (applyQueue). */
    private fun setLibrary(prepared: PreparedQueue<I>) {
        currentLibrary = prepared.tracks
        libraryPrepared = prepared
        loadedVolumeId = prepared.tracks.firstOrNull()?.volumeId
        _libraryFlow.value = prepared.tracks
    }

    /**
     * [prepared] has the current library's ids in the same order: the engine keeps its items and
     * position; lists, badges and the browse tree pick up the new track details.
     */
    private fun refreshLibraryDetails(prepared: PreparedQueue<I>) {
        setLibrary(prepared)
        val queue = if (currentContext == PlayContext.Library) {
            prepared
        } else {
            prepare(currentQueue.map { prepared.trackById(it.id) ?: it })
        }
        currentQueue = queue.tracks
        queueIndexById = queue.indexById
        currentItems = queue.items
        publishSnapshot()
    }

    /** [prepared] must come from the current library (all of it or a subset). */
    private fun applyQueue(
        prepared: PreparedQueue<I>,
        startIndex: Int,
        startPositionMs: Long,
        autoPlay: Boolean,
        context: PlayContext
    ) {
        cancelPendingUsbErrorCheck()
        val tracks = prepared.tracks
        currentQueue = tracks
        queueIndexById = prepared.indexById
        currentItems = prepared.items
        currentContext = context
        badTrackIds.clear()
        val safeIndex = startIndex.coerceIn(0, (tracks.size - 1).coerceAtLeast(0))
        engine.setItems(prepared.items, safeIndex, startPositionMs.coerceAtLeast(0L))
        engine.prepare()
        extensions.onCurrentTrackChanged(tracks.getOrNull(safeIndex))
        if (autoPlay) {
            engine.play()
        }
        publishSnapshot()
    }

    /**
     * Plays [trackId] (null: the start) with [context] as the queue. Within the current context
     * this is a plain seek; another context replaces the queue
     * (picking a library track while an extension queue plays switches back to the library).
     */
    fun playInContext(context: PlayContext, trackId: String?, autoPlay: Boolean = true) {
        if (context == currentContext) {
            if (trackId == null) {
                if (autoPlay) {
                    prepareToPlay()
                    engine.play()
                }
                publishSnapshot()
                return
            }
            val idx = playerIndexOf(trackId)
            if (idx >= 0) {
                engine.seekTo(idx, 0L)
                if (autoPlay) {
                    prepareIfIdle()
                    engine.play()
                }
                persistCurrentResumePoint()
                publishSnapshot()
                return
            }
        }
        val prepared = preparedQueueFor(context)
        val start = if (trackId == null) 0 else prepared.indexById[trackId] ?: return
        if (prepared.tracks.isEmpty()) return
        applyQueue(prepared, start, 0L, autoPlay, context)
        persistCurrentResumePoint()
    }

    /** A queue a session controller is about to put on the engine itself. */
    class ExternalQueue<I>(val items: List<I>, val startIndex: Int)

    /**
     * A session controller (Media3 onSetMediaItems) puts the returned items on the engine itself:
     * switch the queue bookkeeping to [context] first so both agree. Null if that queue is empty
     * or does not hold [startTrackId].
     */
    fun adoptExternalQueue(context: PlayContext, startTrackId: String?): ExternalQueue<I>? {
        val prepared = if (context == currentContext) {
            PreparedQueue(currentQueue, currentItems, queueIndexById)
        } else {
            preparedQueueFor(context)
        }
        if (prepared.tracks.isEmpty()) return null
        val start = if (startTrackId == null) 0 else prepared.indexById[startTrackId] ?: return null
        cancelPendingUsbErrorCheck()
        currentQueue = prepared.tracks
        queueIndexById = prepared.indexById
        currentItems = prepared.items
        currentContext = context
        badTrackIds.clear()
        return ExternalQueue(prepared.items, start)
    }

    private fun preparedQueueFor(context: PlayContext): PreparedQueue<I> = when (context) {
        PlayContext.Library -> libraryPrepared
        else -> prepare(contextTracks(context))
    }

    /** Tracks of [context] for the current library, in play order. */
    fun contextTracks(context: PlayContext): List<AudioTrack> = when (context) {
        PlayContext.Library -> currentLibrary
        is PlayContext.Extension ->
            extensions.contextResolvers.firstOrNull { it.type == context.type }?.tracks(context.id).orEmpty()
    }

    private fun resolveVoice(tracks: List<AudioTrack>, query: String?, currentTrackId: String?): VoiceRequest? =
        resolveVoiceRequest(tracks, query, currentTrackId, extensions.voiceResolvers, ::contextTracks)

    fun togglePlayPause() {
        if (deferredStartupPlay) {
            // The button shows "play" while a request is held: a second tap cancels it
            deferredStartupPlay = false
            deferredSearchQuery = null
            publishSnapshot(errorMessage = strings.autoplayCancelled)
            return
        }
        if (engine.isPlaying) {
            engine.pause()
        } else {
            prepareToPlay()
            engine.play()
        }
        publishSnapshot()
    }

    /**
     * For a play/pause button whose label can be stale (a rate-limited car template host can still
     * read "Play" ~10 s after playback started). [shownAsPlay]: the label tapped.
     */
    fun playPauseAsShown(shownAsPlay: Boolean) {
        when (playPauseTapAction(shownAsPlay, engine.isPlaying, engine.playWhenReady, deferredStartupPlay)) {
            PlayPauseTap.TOGGLE -> togglePlayPause()
            PlayPauseTap.PLAY -> play()
            PlayPauseTap.PAUSE -> pause()
            PlayPauseTap.NONE -> publishSnapshot()
        }
    }

    fun play() {
        prepareToPlay()
        engine.play()
        publishSnapshot()
    }

    fun pause() {
        engine.pause()
        publishSnapshot()
    }

    fun skipNext() {
        prepareIfIdle()
        seekNextInPlayOrder()
        engine.play()
        publishSnapshot()
    }

    fun skipPrevious() {
        prepareIfIdle()
        seekPreviousInPlayOrder()
        engine.play()
        publishSnapshot()
    }

    /**
     * Next / previous for session controllers (media center, steering wheel, car templates): the
     * same wrap-around at the ends of the play order as [skipNext] / [skipPrevious], but play /
     * pause stays as it is.
     */
    fun seekToNextWrapping() {
        seekNextInPlayOrder()
        publishSnapshot()
    }

    fun seekToPreviousWrapping() {
        seekPreviousInPlayOrder()
        publishSnapshot()
    }

    private fun seekNextInPlayOrder() {
        if (engine.hasNext) {
            engine.seekToNext()
        } else {
            // End of the play order (repeat off / one): wrap to its first item, which is not
            // index 0 while shuffle is on
            engine.playOrderEdgeIndex(first = true)?.let { engine.seekTo(it, 0L) }
        }
    }

    private fun seekPreviousInPlayOrder() {
        if (engine.positionMs > RESTART_TRACK_THRESHOLD_MS) {
            engine.seekTo(0L)
        } else if (engine.hasPrevious) {
            engine.seekToPrevious()
        } else {
            engine.playOrderEdgeIndex(first = false)?.let { engine.seekTo(it, 0L) }
        }
    }

    fun seekTo(positionMs: Long) {
        engine.seekTo(positionMs.coerceAtLeast(0L))
        persistCurrentResumePoint()
        publishSnapshot()
    }

    fun cycleRepeatMode() {
        engine.repeatMode = when (engine.repeatMode) {
            PlaybackRepeatMode.ALL -> PlaybackRepeatMode.ONE
            PlaybackRepeatMode.ONE -> PlaybackRepeatMode.OFF
            PlaybackRepeatMode.OFF -> PlaybackRepeatMode.ALL
        }
        publishSnapshot()
    }

    fun toggleShuffle() {
        engine.shuffleEnabled = !engine.shuffleEnabled
        publishSnapshot()
    }

    /**
     * Voice search (`MEDIA_PLAY_FROM_SEARCH`, `VC-1`): a song by title, artist, album, genre or
     * folder, or a smart list / scene; otherwise plays on.
     */
    fun playFromSearch(query: String?) {
        if (currentLibrary.isEmpty()) return
        rememberSearchForStartupHold(query)
        // Keep the current position when the search resolves to the track already playing
        // (empty query / no match): "play" should resume, not restart or jump elsewhere.
        when (val request = resolveVoice(currentLibrary, query, currentTrack()?.id)) {
            null -> {
                prepareToPlay()
                engine.play()
                persistCurrentResumePoint()
                publishSnapshot()
            }
            // A song plays within the library, like a track picked from the browse lists
            is VoiceRequest.Track -> playInContext(PlayContext.Library, request.track.id)
            is VoiceRequest.InContext -> playInContext(request.context, trackId = null)
        }
    }

    /** Plays the folder's first track, within the library (folder screens, drawer). */
    fun playFolder(folderPath: String) {
        val first = currentLibrary.firstOrNull { it.folderPath == folderPath } ?: return
        playInContext(PlayContext.Library, first.id)
    }

    /** The play queue (all of the library or a smart list). Any thread. */
    fun currentQueueSnapshot(): List<AudioTrack> = currentQueue

    /** Every track of the active source, in library order: browse and search. Any thread. */
    fun librarySnapshot(): List<AudioTrack> = currentLibrary

    /** Library track by id, or null. Any thread. */
    fun libraryTrack(trackId: String): AudioTrack? = libraryPrepared.trackById(trackId)

    /** Any thread. */
    fun currentContext(): PlayContext = currentContext

    /**
     * Platform items for [queue], reusing the prebuilt list when [queue] is the current queue
     * (building 50k items on the main thread per Media Center tap is noticeable). Any thread.
     */
    fun itemsFor(queue: List<AudioTrack>): List<I> {
        val items = currentItems
        return if (queue === currentQueue && items.size == queue.size) items else queue.map(engine::itemFor)
    }

    /**
     * Makes a following play() actually start playback:
     * - IDLE (after an error): re-prepare.
     * - ENDED (repeat off, play order finished): the engine ignores prepare() and play() there, so
     *   the play button did nothing. Start over from the first item of the play order.
     * Session controllers get this from the platform session itself; the app UI and car screens
     * call the controller directly.
     */
    private fun prepareToPlay() {
        when (engine.state) {
            PlaybackEngine.State.IDLE -> prepareIfIdle()
            PlaybackEngine.State.ENDED -> engine.playOrderEdgeIndex(first = true)?.let { engine.seekTo(it, 0L) }
            else -> Unit
        }
    }

    /** After a playback error the engine sits in IDLE and ignores play() until re-prepared. */
    private fun prepareIfIdle() {
        if (engine.state == PlaybackEngine.State.IDLE && engine.itemCount > 0) {
            engine.prepare()
        }
    }

    private fun persistCurrentResumePoint() {
        val track = currentTrack() ?: return
        val pos = engine.positionMs.coerceAtLeast(0L)
        library.saveVolumeResumePoint(track.volumeId, track.id, pos, currentContext)
    }

    private fun isUsbGone(): Boolean =
        library.storageStatus.value.state == StorageConnectionState.DETACHED ||
            !library.isMountedUsbDeviceConnected()

    private fun pauseForUsbLoss() {
        persistCurrentResumePoint()
        publishSnapshot(errorMessage = strings.usbLost)
    }

    private fun skipBadTrack(failedTrack: AudioTrack?, error: PlaybackEngine.Error) {
        if (failedTrack != null) {
            badTrackIds.add(failedTrack.id)
        }
        library.recordBadFileSkipped()
        publishSnapshot(errorMessage = strings.decodeSkipped(error.codeName))

        if (engine.hasNext && badTrackIds.size < engine.itemCount) {
            errorSkipPending = true
            engine.seekToNext()
            engine.prepare()
            engine.play()
        }
    }

    /**
     * A play now would be held: the source restored at startup (the drive left plugged in, or car
     * local storage) is still loading and what is loaded is not its library yet (the seed).
     */
    private fun startupPlayHoldApplies(): Boolean {
        val restoring = startupRestoreTarget() ?: return false
        return currentTrack()?.sourceType != restoring
    }

    /**
     * The source restored at startup: the one still loading, or the first library already published
     * but not applied yet (its collector runs on the main thread, seconds later while the first
     * frames are drawn). Null when nothing is restored (that includes the demo fallback, which is
     * what is loaded).
     */
    private fun startupRestoreTarget(): StorageSourceType? = resolveStartupRestoreTarget(
        pending = library.startupRestorePending.value,
        publishedSource = library.libraryTracks.value.firstOrNull()?.sourceType,
        seedAwaitingLibrary = seedAwaitingLibrary
    )

    /**
     * Call before the play of a voice search. If that play will be held for the startup restore,
     * the query was only matched against the seed queue: keep it to match it again against the
     * restored library when it arrives (used only if the play is actually held).
     */
    fun rememberSearchForStartupHold(query: String?) {
        if (startupPlayHoldApplies()) deferredSearchQuery = query?.trim()?.ifEmpty { null }
    }

    /** The "plays when ready" notice is obsolete once the held play starts (it would linger). */
    private fun clearStartupPlayHeldBanner() {
        if (stickyErrorMessage == startupPlayHeldMessage) stickyErrorMessage = null
    }

    private fun cancelPendingUsbErrorCheck() {
        pendingUsbErrorCheck?.cancel()
        pendingUsbErrorCheck = null
    }

    /** Index of the playing track in [currentQueue], or -1. */
    private fun currentQueueIndex(): Int =
        engine.currentMediaId?.let { queueIndexById[it] } ?: -1

    /** The track the engine is on, or null. */
    fun currentTrack(): AudioTrack? = currentQueue.getOrNull(currentQueueIndex())

    /**
     * Engine item index of [trackId], or -1. O(1) while the engine's playlist mirrors
     * [currentQueue] (the normal case); falls back to a scan after a controller edited the playlist.
     */
    private fun playerIndexOf(trackId: String): Int = resolvePlayerIndex(
        trackId = trackId,
        guess = queueIndexById[trackId] ?: -1,
        count = engine.itemCount,
        mediaIdAt = { i -> engine.mediaIdAt(i) }
    )

    /** Republishes [snapshot] from the engine state; [errorMessage] starts a sticky banner. */
    fun publishSnapshot(errorMessage: String? = null) {
        val nowMs = elapsedRealtimeMs()
        if (errorMessage != null) {
            stickyErrorMessage = errorMessage
            stickyErrorUntilMs = nowMs + ERROR_BANNER_MS
        } else if (stickyErrorMessage != null && nowMs >= stickyErrorUntilMs &&
            // The held-play notice explains why "play" did nothing: keep it for the whole hold,
            // which lasts a full scan (tens of seconds) when the drive has no cached index yet
            !(deferredStartupPlay && stickyErrorMessage == startupPlayHeldMessage)
        ) {
            stickyErrorMessage = null
        }
        // Queue-relative, like `queue` / `currentTrack`: consumers index currentQueue with it
        val index = currentQueueIndex()
        val track = currentQueue.getOrNull(index)
        val rawDuration = engine.durationMs?.takeIf { it > 0L } ?: (track?.durationMs ?: 0L)
        _snapshot.value = PlaybackSnapshot(
            currentTrack = track,
            queue = currentQueue,
            currentIndex = index,
            library = currentLibrary,
            context = currentContext,
            isPlaying = engine.isPlaying,
            isBuffering = engine.state == PlaybackEngine.State.BUFFERING,
            positionMs = engine.positionMs.coerceAtLeast(0L),
            durationMs = rawDuration,
            repeatMode = engine.repeatMode,
            shuffleEnabled = engine.shuffleEnabled,
            errorMessage = stickyErrorMessage
        )
    }

    /** Tracks plus their platform items / id index, built off the main thread for large libraries. */
    private class PreparedQueue<I>(
        val tracks: List<AudioTrack>,
        val items: List<I>,
        val indexById: Map<String, Int>
    ) {
        fun trackById(id: String): AudioTrack? = indexById[id]?.let { tracks.getOrNull(it) }

        companion object {
            fun <I> empty() = PreparedQueue<I>(emptyList(), emptyList(), emptyMap())

            fun <I> of(tracks: List<AudioTrack>, itemFor: (AudioTrack) -> I): PreparedQueue<I> {
                val index = HashMap<String, Int>(tracks.size * 2)
                tracks.forEachIndexed { i, t -> if (t.id !in index) index[t.id] = i }
                return PreparedQueue(tracks, tracks.map(itemFor), index)
            }
        }
    }

    companion object {
        const val TICK_MS = 250L
        private const val RESUME_SAVE_TICKS = 12
        private const val USB_ERROR_RECHECK_MS = 1_200L
        private const val ERROR_BANNER_MS = 6_000L
        private const val RESTART_TRACK_THRESHOLD_MS = 3_500L
    }
}
