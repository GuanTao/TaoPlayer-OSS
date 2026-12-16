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

import com.yantaodi.taoplayer.core.model.PlaybackRepeatMode

/**
 * The audio player as the playback logic sees it (docs/ARCHITECTURE.md): Media3 ExoPlayer on
 * Android, AVPlayer on iOS later. Items are addressed by media id (= track id) and by their index in
 * the engine's playlist; setting the playlist is platform-specific (prebuilt platform items), so it
 * is not part of this interface. Main thread only.
 */
interface PlaybackEngine {

    enum class State { IDLE, BUFFERING, READY, ENDED }

    /** Why the current item changed. */
    enum class Transition {
        /** The previous item ended and the next one started. */
        AUTO,
        /** Repeat one started the same item again. */
        REPEAT,
        /** A seek to another item (skip, pick a track). */
        SEEK,
        /** The playlist was replaced. */
        PLAYLIST_CHANGED
    }

    /** A playback failure: [code] is the platform error code, [codeName] its readable name. */
    data class Error(val code: Int, val codeName: String)

    val isPlaying: Boolean
    val playWhenReady: Boolean
    val state: State
    val positionMs: Long
    /** Duration of the current item, null while unknown. */
    val durationMs: Long?
    val bufferedPositionMs: Long
    val currentMediaId: String?
    val currentIndex: Int
    val itemCount: Int
    fun mediaIdAt(index: Int): String
    val hasNext: Boolean
    val hasPrevious: Boolean
    /** True while the engine is stopped by an error (until prepared again or the playlist changes). */
    val hasError: Boolean
    var shuffleEnabled: Boolean
    var repeatMode: PlaybackRepeatMode

    fun play()
    fun pause()
    fun prepare()
    fun seekTo(positionMs: Long)
    fun seekTo(index: Int, positionMs: Long)
    fun seekToNext()
    fun seekToPrevious()

    /** First / last item index of the play order (shuffle-aware), or null for an empty playlist. */
    fun playOrderEdgeIndex(first: Boolean): Int?

    fun addListener(listener: Listener)

    /** Engine events, delivered on the main thread. Every method has an empty default. */
    interface Listener {
        fun onIsPlayingChanged(isPlaying: Boolean) {}
        fun onStateChanged(state: State) {}
        /** The playlist changed (items added, removed, replaced), with or without an item change. */
        fun onPlaylistChanged() {}
        fun onPlayWhenReadyChanged(playWhenReady: Boolean) {}
        fun onItemTransition(mediaId: String?, transition: Transition) {}
        fun onRepeatModeChanged(mode: PlaybackRepeatMode) {}
        fun onShuffleChanged(enabled: Boolean) {}
        fun onError(error: Error) {}
    }
}
