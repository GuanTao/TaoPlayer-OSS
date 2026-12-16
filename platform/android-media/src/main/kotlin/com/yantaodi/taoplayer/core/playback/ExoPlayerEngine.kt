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

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.yantaodi.taoplayer.core.model.PlaybackRepeatMode
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.shared.playback.PlaybackEngine
import com.yantaodi.taoplayer.shared.playback.QueueEngine

/**
 * [PlaybackEngine] on Media3. [player] itself stays reachable for the media session, which needs a
 * real [Player]. Main thread only, like the player.
 */
@OptIn(UnstableApi::class)
class ExoPlayerEngine(val player: ExoPlayer) : QueueEngine<MediaItem> {

    override val isPlaying: Boolean get() = player.isPlaying
    override val playWhenReady: Boolean get() = player.playWhenReady
    override val state: PlaybackEngine.State get() = stateOf(player.playbackState)
    override val positionMs: Long get() = player.currentPosition
    override val durationMs: Long? get() = player.duration.takeIf { it != C.TIME_UNSET }
    override val bufferedPositionMs: Long get() = player.bufferedPosition
    override val currentMediaId: String? get() = player.currentMediaItem?.mediaId
    override val currentIndex: Int get() = player.currentMediaItemIndex
    override val itemCount: Int get() = player.mediaItemCount
    override fun mediaIdAt(index: Int): String = player.getMediaItemAt(index).mediaId
    override val hasNext: Boolean get() = player.hasNextMediaItem()
    override val hasPrevious: Boolean get() = player.hasPreviousMediaItem()
    override val hasError: Boolean get() = player.playerError != null

    override var shuffleEnabled: Boolean
        get() = player.shuffleModeEnabled
        set(value) { player.shuffleModeEnabled = value }

    override var repeatMode: PlaybackRepeatMode
        get() = repeatModeOf(player.repeatMode)
        set(value) { player.repeatMode = value.toPlayerRepeatMode() }

    override fun play() = player.play()
    override fun pause() = player.pause()
    override fun prepare() = player.prepare()
    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)
    override fun seekTo(index: Int, positionMs: Long) = player.seekTo(index, positionMs)
    override fun seekToNext() = player.seekToNextMediaItem()
    override fun seekToPrevious() = player.seekToPreviousMediaItem()

    override fun playOrderEdgeIndex(first: Boolean): Int? {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return null
        val shuffle = player.shuffleModeEnabled
        val idx = if (first) timeline.getFirstWindowIndex(shuffle) else timeline.getLastWindowIndex(shuffle)
        return idx.takeIf { it != C.INDEX_UNSET }
    }

    override fun itemFor(track: AudioTrack): MediaItem = track.toMediaItem()

    override fun setItems(items: List<MediaItem>, startIndex: Int, startPositionMs: Long) =
        player.setMediaItems(items, startIndex, startPositionMs)

    override fun addListener(listener: PlaybackEngine.Listener) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = listener.onIsPlayingChanged(isPlaying)

            override fun onPlaybackStateChanged(playbackState: Int) = listener.onStateChanged(stateOf(playbackState))

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) listener.onPlaylistChanged()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) =
                listener.onPlayWhenReadyChanged(playWhenReady)

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) =
                listener.onItemTransition(mediaItem?.mediaId, transitionOf(reason))

            override fun onRepeatModeChanged(repeatMode: Int) = listener.onRepeatModeChanged(repeatModeOf(repeatMode))

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) =
                listener.onShuffleChanged(shuffleModeEnabled)

            override fun onPlayerError(error: PlaybackException) =
                listener.onError(PlaybackEngine.Error(error.errorCode, error.errorCodeName))
        })
    }

    companion object {
        fun stateOf(@Player.State state: Int): PlaybackEngine.State = when (state) {
            Player.STATE_BUFFERING -> PlaybackEngine.State.BUFFERING
            Player.STATE_READY -> PlaybackEngine.State.READY
            Player.STATE_ENDED -> PlaybackEngine.State.ENDED
            else -> PlaybackEngine.State.IDLE
        }

        fun transitionOf(@Player.MediaItemTransitionReason reason: Int): PlaybackEngine.Transition = when (reason) {
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> PlaybackEngine.Transition.AUTO
            Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> PlaybackEngine.Transition.REPEAT
            Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> PlaybackEngine.Transition.SEEK
            else -> PlaybackEngine.Transition.PLAYLIST_CHANGED
        }

        /** Same mapping the snapshot always used: anything but ONE / OFF reads as ALL. */
        fun repeatModeOf(@Player.RepeatMode mode: Int): PlaybackRepeatMode = when (mode) {
            Player.REPEAT_MODE_ONE -> PlaybackRepeatMode.ONE
            Player.REPEAT_MODE_OFF -> PlaybackRepeatMode.OFF
            else -> PlaybackRepeatMode.ALL
        }

        @Player.RepeatMode
        fun PlaybackRepeatMode.toPlayerRepeatMode(): Int = when (this) {
            PlaybackRepeatMode.ALL -> Player.REPEAT_MODE_ALL
            PlaybackRepeatMode.ONE -> Player.REPEAT_MODE_ONE
            PlaybackRepeatMode.OFF -> Player.REPEAT_MODE_OFF
        }
    }
}
