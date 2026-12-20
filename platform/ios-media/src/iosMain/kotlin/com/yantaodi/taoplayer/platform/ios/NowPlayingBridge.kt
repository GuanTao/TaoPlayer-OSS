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

import com.yantaodi.taoplayer.core.model.PlaybackSnapshot
import com.yantaodi.taoplayer.shared.foundation.TaoClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import platform.MediaPlayer.MPChangePlaybackPositionCommandEvent
import platform.MediaPlayer.MPMediaItemPropertyAlbumTitle
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusCommandFailed
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import kotlin.math.abs

/**
 * Lock screen, Control Center, AirPods / car buttons and CarPlay's Now Playing screen (docs/IOS.md,
 * section 4.2): publishes the controller's [snapshot] to `MPNowPlayingInfoCenter` and maps
 * `MPRemoteCommandCenter` commands to [commands]. Main thread only.
 */
class NowPlayingBridge(
    private val scope: CoroutineScope,
    private val snapshot: StateFlow<PlaybackSnapshot>,
    private val commands: Commands
) {
    /** What the system controls can ask for. */
    interface Commands {
        fun play()
        fun pause()
        fun togglePlayPause()
        fun skipNext()
        fun skipPrevious()
        fun seekTo(positionMs: Long)
    }

    private var attached = false
    private var published: Published? = null

    // What was last handed to the system, which extrapolates the position from it while playing
    private data class Published(
        val trackId: String?,
        val isPlaying: Boolean,
        val durationMs: Long,
        val positionMs: Long,
        val atMs: Long
    )

    fun attach() {
        if (attached) return
        attached = true
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.playCommand.addTargetWithHandler { _ -> commands.play(); MPRemoteCommandHandlerStatusSuccess }
        center.pauseCommand.addTargetWithHandler { _ -> commands.pause(); MPRemoteCommandHandlerStatusSuccess }
        center.togglePlayPauseCommand.addTargetWithHandler { _ ->
            commands.togglePlayPause()
            MPRemoteCommandHandlerStatusSuccess
        }
        center.nextTrackCommand.addTargetWithHandler { _ -> commands.skipNext(); MPRemoteCommandHandlerStatusSuccess }
        center.previousTrackCommand.addTargetWithHandler { _ ->
            commands.skipPrevious()
            MPRemoteCommandHandlerStatusSuccess
        }
        center.changePlaybackPositionCommand.addTargetWithHandler { event ->
            val position = (event as? MPChangePlaybackPositionCommandEvent)?.positionTime
            if (position == null) {
                MPRemoteCommandHandlerStatusCommandFailed
            } else {
                commands.seekTo((position * 1000.0).toLong())
                MPRemoteCommandHandlerStatusSuccess
            }
        }
        scope.launch { snapshot.collect { publishIfChanged(it) } }
    }

    /**
     * The controller republishes the snapshot on every position tick; the system only needs the
     * track, the play state and position jumps (seeks), and moves the position on by itself.
     */
    private fun publishIfChanged(s: PlaybackSnapshot) {
        val now = TaoClock.monotonicNanos() / 1_000_000L
        val track = s.currentTrack
        val last = published
        if (last != null && last.trackId == track?.id && last.isPlaying == s.isPlaying && last.durationMs == s.durationMs) {
            val expected = if (last.isPlaying) last.positionMs + (now - last.atMs) else last.positionMs
            if (abs(expected - s.positionMs) < POSITION_JUMP_MS) return
        }
        published = Published(track?.id, s.isPlaying, s.durationMs, s.positionMs, now)
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = if (track == null) {
            null
        } else {
            mapOf<Any?, Any?>(
                MPMediaItemPropertyTitle to track.displayTitle,
                MPMediaItemPropertyArtist to track.displayArtist,
                MPMediaItemPropertyAlbumTitle to track.album,
                MPMediaItemPropertyPlaybackDuration to s.durationMs / 1000.0,
                MPNowPlayingInfoPropertyElapsedPlaybackTime to s.positionMs / 1000.0,
                MPNowPlayingInfoPropertyPlaybackRate to if (s.isPlaying) 1.0 else 0.0
            )
        }
    }

    private companion object {
        const val POSITION_JUMP_MS = 1500L
    }
}
