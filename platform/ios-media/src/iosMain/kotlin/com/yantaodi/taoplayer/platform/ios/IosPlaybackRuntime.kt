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

package com.yantaodi.taoplayer.platform.ios

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.yantaodi.taoplayer.core.audioanalysis.AudioAnalysisEngine
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.PlaybackSnapshot
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.StorageStatus
import com.yantaodi.taoplayer.core.model.VolumeResumePoint
import com.yantaodi.taoplayer.shared.database.TaoMediaDatabase
import com.yantaodi.taoplayer.shared.foundation.TaoClock
import com.yantaodi.taoplayer.shared.library.LibraryRepository
import com.yantaodi.taoplayer.shared.library.PlaybackLibrary
import com.yantaodi.taoplayer.shared.playback.PlaybackController
import com.yantaodi.taoplayer.shared.playback.PlaybackExtensions
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.StateFlow

/**
 * The iOS player, one per process (docs/IOS.md): the shared [PlaybackController] and
 * [LibraryRepository] on the AVAudioEngine queue, the Documents folder and the bundled SQLite
 * database, plus the audio session and the system's Now Playing controls. The stage and CarPlay
 * are clients of the same instance, like the Media3 session on Android. Main thread only.
 */
class IosPlaybackRuntime private constructor() {

    companion object {
        /** Created on first use, on the main thread. */
        val shared: IosPlaybackRuntime by lazy { IosPlaybackRuntime() }
    }

    private val scope = MainScope()

    /** Spectrum, beat and BPM of what plays, for the stage. */
    val analysisEngine = AudioAnalysisEngine()

    private val engine = AvAudioEngineQueue(analysisEngine)

    private val database = TaoMediaDatabase(BundledSQLiteDriver(), IosPaths.databasePath())

    private val repository = LibraryRepository(
        usb = NoUsbDriveSource,
        local = DocumentsLibrarySource(),
        database = database,
        strings = IosStorageStrings
    )

    // What playback needs from the library side; there is never a USB drive on iOS
    private val playbackLibrary = object : PlaybackLibrary {
        override val storageStatus: StateFlow<StorageStatus> get() = repository.storageStatus
        override val libraryTracks: StateFlow<List<AudioTrack>> get() = repository.libraryTracks
        override val activeResumePoint: StateFlow<VolumeResumePoint?> get() = repository.activeResumePoint
        override val libraryAutoplayAllowed: StateFlow<Boolean> get() = repository.libraryAutoplayAllowed
        override val startupRestorePending: StateFlow<StorageSourceType?> get() = repository.startupRestorePending

        override fun saveVolumeResumePoint(volumeId: String, trackId: String, positionMs: Long, context: PlayContext) =
            repository.saveVolumeResumePoint(volumeId, trackId, positionMs, context)

        override fun recordBadFileSkipped() = repository.recordBadFileSkipped()

        override fun isMountedUsbDeviceConnected(): Boolean = false
    }

    private val controller = PlaybackController(
        engine = engine,
        library = playbackLibrary,
        strings = IosPlaybackStrings,
        extensions = object : PlaybackExtensions {},
        scope = scope,
        elapsedRealtimeMs = { TaoClock.monotonicNanos() / 1_000_000L }
    )

    private val audioSession = AudioSessionController(
        isPlaying = { controller.snapshot.value.isPlaying },
        pause = { controller.pause() },
        play = { controller.play() }
    )

    private val nowPlaying = NowPlayingBridge(
        scope = scope,
        snapshot = controller.snapshot,
        commands = object : NowPlayingBridge.Commands {
            override fun play() = controller.play()
            override fun pause() = controller.pause()
            override fun togglePlayPause() = controller.togglePlayPause()
            override fun skipNext() = controller.skipNext()
            override fun skipPrevious() = controller.skipPrevious()
            override fun seekTo(positionMs: Long) = controller.seekTo(positionMs)
        }
    )

    private var started = false

    val playbackSnapshot: StateFlow<PlaybackSnapshot> = controller.snapshot
    val storageStatus: StateFlow<StorageStatus> = repository.storageStatus

    /** The active source's library as applied to the player: browse lists and CarPlay. */
    val libraryTracks: StateFlow<List<AudioTrack>> = controller.libraryFlow

    /**
     * Sets up the audio session and the system controls, and restores the library (Documents) and
     * the last position without starting playback. Called once at app launch; later calls do nothing.
     */
    fun start() {
        if (started) return
        started = true
        audioSession.start()
        nowPlaying.attach()
        // No built-in demo tracks on iOS yet (milestone I2): the seed and the fallback are empty
        controller.start(emptyList()) { repository.initialize { emptyList() } }
    }

    fun togglePlayPause() = controller.togglePlayPause()
    fun play() = controller.play()
    fun pause() = controller.pause()
    fun skipNext() = controller.skipNext()
    fun skipPrevious() = controller.skipPrevious()
    fun seekTo(positionMs: Long) = controller.seekTo(positionMs)
    fun cycleRepeatMode() = controller.cycleRepeatMode()
    fun toggleShuffle() = controller.toggleShuffle()

    /** Plays [trackId] in the whole library. */
    fun playTrack(trackId: String) = controller.playInContext(PlayContext.Library, trackId, autoPlay = true)

    fun playFolder(folderPath: String) = controller.playFolder(folderPath)

    /**
     * Scans the Documents folder again (after the user added files in the Files app). Always the
     * local scan: the shared "rescan the active source" would switch to the (empty) demo source
     * while the library is empty.
     */
    fun rescan() = repository.switchToLocalStorage()
}
