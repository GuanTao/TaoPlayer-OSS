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

import com.yantaodi.taoplayer.shared.playback.PlaybackEngine
import com.yantaodi.taoplayer.core.playback.ExoPlayerEngine.Companion.toPlayerRepeatMode
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.yantaodi.taoplayer.core.ffmpeg.FfmpegAudioRenderer
import com.yantaodi.taoplayer.core.ffmpeg.TaoExtractorsFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.PlaybackRepeatMode
import com.yantaodi.taoplayer.core.model.PlaybackSnapshot
import com.yantaodi.taoplayer.core.model.StorageStatus
import com.yantaodi.taoplayer.core.storage.TaoStorageCoordinator
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import com.yantaodi.taoplayer.shared.playback.PlaybackController
import com.yantaodi.taoplayer.shared.library.BrowseSectionProvider
import com.yantaodi.taoplayer.shared.playback.PlaybackExtensions
import com.yantaodi.taoplayer.shared.playback.PlaybackStrings
import com.yantaodi.taoplayer.shared.playback.VoiceQueryResolver
import android.content.res.Resources

/**
 * Service-First singleton playback engine owning:
 * - The single Media3 [ExoPlayer] instance + [TapAudioProcessor]
 * - The real-time [AudioAnalysisEngine] (lock-free 60fps bypass to OpenGL)
 * - Integration with [TaoStorageCoordinator] for USB Host, Local MediaStore, and multi-USB resume
 *
 * Shared seamlessly between [TaoMediaLibraryService] (driving/system AAOS) and the Parked Visualizer
 * so Park-to-Drive transitions never interrupt audio playback.
 */
@OptIn(UnstableApi::class)
class TaoPlaybackRuntime private constructor(appContext: Context) {

    private val res = appContext.resources

    init {
        CoverArtProvider.authority = "${appContext.packageName}.coverart"
    }

    /** The app context, for plugins. */
    val appContext: Context = appContext

    val analysisEngine = AudioAnalysisEngine()
    val storageCoordinator: TaoStorageCoordinator = TaoStorageCoordinator.getInstance(appContext)

    private val mainHandler = Handler(Looper.getMainLooper())
    // An exception in a collector must not reach the main thread's default handler (process death
    // = audio stops). Log it; the failing collector ends, playback keeps running.
    /** Main-thread scope of the runtime, also for plugins; lives as long as the process. */
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, t ->
            Log.e(TAG, "Unhandled playback runtime coroutine failure", t)
        }
    )

    val storageStatus: StateFlow<StorageStatus> = storageCoordinator.storageStatus

    /**
     * The installed extension (closed smart library), or [PlaybackPlugin.NONE]. Created here, before
     * the player and controller exist: see [PlaybackPlugin].
     */
    val plugin: PlaybackPlugin = pluginFactory?.invoke(this) ?: PlaybackPlugin.NONE

    private val tapProcessor = TapAudioProcessor().apply {
        // The plugin's subscribers (passive analysis), then the visualizer, as before the split
        plugin.pcmTaps.forEach(::addTap)
        addTap(AnalysisEnginePcmTap(analysisEngine))
    }
    private val playbackModeStore = PlaybackModeStore(appContext)
    private val engine = ExoPlayerEngine(buildExoPlayer(appContext).also { playbackModeStore.restoreInto(it) })
    /** For the media session, which needs a real Media3 player; playback logic goes through [engine]. */
    val player: ExoPlayer get() = engine.player
    /** Player state for plugins (read-only use; commands go through the runtime). */
    val engineState: PlaybackEngine get() = engine
    private val sessionServiceKeeper = SessionServiceKeeper(appContext)

    /** Root tabs in front of the open ones (folders, all tracks, genres): the plugin's. */
    val browseSectionProviders: List<BrowseSectionProvider> get() = plugin.browseSections

    /** Voice words of the plugin (moods, scenes, lists), asked after exact song matches. */
    val voiceResolvers: List<VoiceQueryResolver> get() = plugin.extensions.voiceResolvers

    /** The plugin's controller hooks plus the open visualizer's (play state, A/V sync). */
    private val extensions: PlaybackExtensions = object : PlaybackExtensions {
        private val inner = plugin.extensions

        override val contextResolvers get() = inner.contextResolvers
        override val voiceResolvers get() = inner.voiceResolvers

        override suspend fun onLibraryArriving(tracks: List<AudioTrack>) = inner.onLibraryArriving(tracks)

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            inner.onIsPlayingChanged(isPlaying)
            analysisEngine.setPlaybackActive(isPlaying)
        }

        override fun onEnded() = inner.onEnded()

        override fun onItemTransition(mediaId: String?, transition: PlaybackEngine.Transition, fromErrorSkip: Boolean) =
            inner.onItemTransition(mediaId, transition, fromErrorSkip)

        override fun onCurrentTrackChanged(track: AudioTrack?) = inner.onCurrentTrackChanged(track)

        override fun onTick() {
            inner.onTick()
            sampleVisualizerLatency()
        }
    }

    private val controller: PlaybackController<MediaItem> = PlaybackController(
        engine = engine,
        library = storageCoordinator,
        strings = AndroidPlaybackStrings(res),
        extensions = extensions,
        scope = scope,
        elapsedRealtimeMs = SystemClock::elapsedRealtime
    )
    val playbackSnapshot: StateFlow<PlaybackSnapshot> = controller.snapshot

    init {
        // Shuffle / repeat survive restarts
        engine.addListener(object : PlaybackEngine.Listener {
            override fun onRepeatModeChanged(mode: PlaybackRepeatMode) =
                playbackModeStore.save(engine.shuffleEnabled, mode.toPlayerRepeatMode())

            override fun onShuffleChanged(enabled: Boolean) =
                playbackModeStore.save(enabled, engine.repeatMode.toPlayerRepeatMode())
        })

        // Seed the built-in demo queue while the storage side probes USB / local storage, then
        // follow its libraries (per-volume resume)
        runOnMain {
            controller.start(DemoTrackCatalog.tracks) { storageCoordinator.initialize { DemoTrackCatalog.tracks } }
        }

        plugin.onRuntimeReady()

        // Keep the MediaSession service alive even when playback starts with no UI / controller
        // attached (USB autoplay). Posted so the service's own onCreate -> getInstance() path
        // finishes constructing this runtime first.
        mainHandler.post { sessionServiceKeeper.connect() }
    }

    private fun buildExoPlayer(context: Context): ExoPlayer {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(false) // Ensure 16-bit PCM reaches TapAudioProcessor consistently
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(tapProcessor))
                    .build()
            }

            // FFmpeg after the platform decoders: the car's own decoders play everything they can
            // (MP3 / AAC / FLAC / Vorbis / Opus); FFmpeg takes ALAC / APE / WMA, which the system
            // lacks, and MP3 / FLAC / Vorbis / Opus only if the platform cannot. Same sink,
            // so the visualizer tap and audio focus work the same for every format.
            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>
            ) {
                super.buildAudioRenderers(
                    context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                    audioSink, eventHandler, eventListener, out
                )
                out.add(FfmpegAudioRenderer(eventHandler, eventListener, audioSink))
            }
        }

        // Constant-bitrate seeking: without it Media3 treats raw ADTS .aac files (which the USB scan
        // accepts) and MP3s whose Xing/Info header has no TOC as UNSEEKABLE with unknown duration,
        // so the seek bar is dead and the per-volume resume point silently restarts them at 0:00.
        // Files that carry a real seek table are unaffected.
        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
        val mediaSourceFactory = DefaultMediaSourceFactory(
            TaoDataSourceFactory(context, storageCoordinator),
            // + APE and ASF (WMA) containers, which Media3 cannot read
            TaoExtractorsFactory(extractorsFactory)
        )
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            // All sources are local (USB / MediaStore / synthesized), so a CPU wake lock is enough
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        // Shuffle / repeat come from PlaybackModeStore (repeat all on first run)
    }

    fun loadTracks(
        tracks: List<AudioTrack>,
        startIndex: Int = 0,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = false
    ) = runOnMain { controller.loadTracks(tracks, startIndex, startPositionMs, autoPlay) }

    /** Plays [trackId] within the whole library (browse lists, folders, genres, search). */
    fun playTrackById(trackId: String, autoPlay: Boolean = true) = playInContext(PlayContext.Library, trackId, autoPlay)

    /** See [PlaybackController.playInContext]. */
    fun playInContext(context: PlayContext, trackId: String?, autoPlay: Boolean = true) =
        runOnMain { controller.playInContext(context, trackId, autoPlay) }

    /**
     * For [TaoMediaLibraryService.onSetMediaItems]: Media3 puts the returned items on the player
     * itself, so the controller switches its queue bookkeeping to [context] first and both agree.
     * Null if that queue is empty or does not hold [startTrackId]. Main thread only.
     */
    internal fun adoptControllerQueue(context: PlayContext, startTrackId: String?): ControllerQueue? =
        controller.adoptExternalQueue(context, startTrackId)?.let { ControllerQueue(it.items, it.startIndex) }

    internal class ControllerQueue(val mediaItems: List<MediaItem>, val startIndex: Int)

    /** Tracks of [context] for the current library, in play order. */
    fun contextTracks(context: PlayContext): List<AudioTrack> = controller.contextTracks(context)

    /** The active source's library as applied to the player (a new list per change). */
    val libraryFlow: StateFlow<List<AudioTrack>> get() = controller.libraryFlow

    /** Volume of the applied library, or null. Main thread. */
    val loadedVolumeId: String? get() = controller.loadedVolumeId

    /** The track loaded in the player, or null. Main thread. */
    fun currentTrack(): AudioTrack? = controller.currentTrack()

    fun togglePlayPause() = runOnMain { controller.togglePlayPause() }

    /**
     * For a play/pause button whose label can be stale: the car templates host rate-limits refreshes
     * of a template, so its button can still read "Play" ~10 s after playback started, and a plain
     * toggle then pauses the music the driver just asked for. [shownAsPlay]: the label tapped.
     */
    fun playPauseAsShown(shownAsPlay: Boolean) = runOnMain { controller.playPauseAsShown(shownAsPlay) }

    fun play() = runOnMain { controller.play() }

    fun pause() = runOnMain { controller.pause() }

    fun skipNext() = runOnMain { controller.skipNext() }

    fun skipPrevious() = runOnMain { controller.skipPrevious() }

    /** See [PlaybackController.seekToNextWrapping]. */
    fun seekToNextWrapping() = runOnMain { controller.seekToNextWrapping() }

    fun seekToPreviousWrapping() = runOnMain { controller.seekToPreviousWrapping() }

    fun seekTo(positionMs: Long) = runOnMain { controller.seekTo(positionMs) }

    fun cycleRepeatMode() = runOnMain { controller.cycleRepeatMode() }

    fun toggleShuffle() = runOnMain { controller.toggleShuffle() }

    fun requestUsbReconnect() {
        storageCoordinator.requestUsbPermissionForConnectedDevice()
    }

    fun switchToLocalStorage() {
        storageCoordinator.switchToLocalStorage()
    }

    fun switchToDemoTracks() {
        storageCoordinator.switchToDemoTracks()
    }

    fun rescanActiveSource() {
        storageCoordinator.rescanActiveSource()
    }

    /**
     * Handles AAOS / Google Assistant `MEDIA_PLAY_FROM_SEARCH` voice commands (`VC-1`).
     * Matches tracks by title, artist, album, genre, or folder; falls back to playing active queue.
     */
    fun playFromSearch(query: String?) = runOnMain { controller.playFromSearch(query) }

    /** Plays the folder's first track, within the library (folder screens, drawer). */
    fun playFolder(folderPath: String) = runOnMain { controller.playFolder(folderPath) }

    /** The play queue (all of the library or a smart list). */
    fun currentQueueSnapshot(): List<AudioTrack> = controller.currentQueueSnapshot()

    /** Every track of the active source, in library order: browse and search. */
    fun librarySnapshot(): List<AudioTrack> = controller.librarySnapshot()

    /** Library track by id, or null. */
    fun libraryTrack(trackId: String): AudioTrack? = controller.libraryTrack(trackId)

    fun currentContext(): PlayContext = controller.currentContext()

    /** MediaItems for [queue], reusing the prebuilt list when [queue] is the current queue. */
    fun mediaItemsFor(queue: List<AudioTrack>): List<MediaItem> = controller.itemsFor(queue)

    /** See [PlaybackController.rememberSearchForStartupHold]. */
    fun rememberSearchForStartupHold(query: String?) = runOnMain { controller.rememberSearchForStartupHold(query) }

    /**
     * One A/V sync measurement: how far the PCM tap (in front of the AudioTrack buffer) runs ahead
     * of the audible playout position. Lets the visualizer react to what is heard, not decoded.
     */
    private fun sampleVisualizerLatency() {
        val processedUs = tapProcessor.processedPositionUs()
        if (processedUs == C.TIME_UNSET) return
        analysisEngine.onOutputPositionSample(
            processedMediaUs = processedUs,
            playbackPositionUs = engine.positionMs * 1000L
        )
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        private const val TAG = "TaoPlaybackRuntime"

        @Volatile
        private var instance: TaoPlaybackRuntime? = null

        @Volatile
        private var pluginFactory: ((TaoPlaybackRuntime) -> PlaybackPlugin)? = null

        /**
         * Installs the extension module (the closed smart library). Once per process, before the
         * runtime is first created: the app's Application.onCreate.
         */
        fun installPlugin(factory: (TaoPlaybackRuntime) -> PlaybackPlugin) {
            synchronized(this) {
                check(instance == null) { "Install the playback plugin before the runtime is created" }
                check(pluginFactory == null) { "A playback plugin is installed already" }
                pluginFactory = factory
            }
        }

        fun getInstance(context: Context): TaoPlaybackRuntime {
            return instance ?: synchronized(this) {
                instance ?: TaoPlaybackRuntime(context.applicationContext).also { instance = it }
            }
        }
    }
}

private class AndroidPlaybackStrings(private val res: Resources) : PlaybackStrings {
    override val startupPlayHeld: String = res.getString(R.string.playback_startup_play_held)
    override val autoplayCancelled: String get() = res.getString(R.string.playback_autoplay_cancelled)
    override val usbRemoved: String get() = res.getString(R.string.playback_usb_removed)
    override val usbLost: String get() = res.getString(R.string.playback_usb_lost)
    override fun decodeSkipped(errorCodeName: String): String =
        res.getString(R.string.playback_decode_skipped, errorCodeName)
}

fun AudioTrack.toMediaItem(): MediaItem {
    val metadata = MediaMetadata.Builder()
        .setTitle(displayTitle)
        .setArtist(displayArtist)
        .setAlbumTitle(album)
        .setGenre(genre)
        // The AAOS media center shows artwork only from URIs (see CoverArtProvider)
        .setArtworkUri(CoverArtProvider.coverUri(this))
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        .build()
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(Uri.parse(uri))
        .setMediaMetadata(metadata)
        .build()
}
