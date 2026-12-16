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
import com.yantaodi.taoplayer.core.model.StorageSourceType

enum class PlaybackErrorAction { PAUSE_FOR_USB_LOSS, RECHECK_LATER, SKIP }

// PlaybackException.ERROR_CODE_IO_* (2000..2999)
private val IO_ERROR_CODES = 2000..2999

/**
 * What to do with a playback error.
 * - USB track, drive gone: the detach broadcast can arrive AFTER the read error. The file is not
 *   bad, so pause at the saved position (skipping would burn through and blacklist the whole USB
 *   queue in a fraction of a second).
 * - USB track, I/O error, drive still enumerated: usually an unplug whose broadcast / device-list
 *   update has not landed yet. Re-check after a short grace period.
 * - Anything else (decoder / parser errors, local files): the file is bad, skip it.
 */
fun decidePlaybackErrorAction(isUsbTrack: Boolean, usbGone: Boolean, errorCode: Int): PlaybackErrorAction =
    when {
        isUsbTrack && usbGone -> PlaybackErrorAction.PAUSE_FOR_USB_LOSS
        isUsbTrack && errorCode in IO_ERROR_CODES -> PlaybackErrorAction.RECHECK_LATER
        else -> PlaybackErrorAction.SKIP
    }

/**
 * The source a play / voice search at startup waits for: the one the storage coordinator is still
 * restoring, else the library it already published while the runtime still shows the cold-start
 * demo seed. Null when nothing is pending.
 */
fun resolveStartupRestoreTarget(
    pending: StorageSourceType?,
    publishedSource: StorageSourceType?,
    seedAwaitingLibrary: Boolean
): StorageSourceType? = pending ?: publishedSource?.takeIf { seedAwaitingLibrary }

/**
 * Whether switching to a new volume's library starts playback: keep playing if the user was already
 * listening, and start a USB drive only when the user chose it in the app ("Retry" / reconnect).
 * Never at startup or because a drive was plugged in: Car app quality MA-1 ("must not autoplay on
 * startup or without user initiated action to select the app or app media").
 */
fun shouldAutoPlayNewLibrary(wasPlaying: Boolean, isUsb: Boolean, autoplayAllowed: Boolean): Boolean =
    wasPlaying || (isUsb && autoplayAllowed)

/** True if [incoming] is the same ordered track list of the same volume as the loaded [current]. */
fun isSameTrackList(incoming: List<AudioTrack>, current: List<AudioTrack>, loadedVolumeId: String?): Boolean =
    incoming.size == current.size &&
        incoming.firstOrNull()?.volumeId == loadedVolumeId &&
        incoming.indices.all { i -> incoming[i].id == current[i].id }

/**
 * Player item index holding [trackId], or -1. [guess] (the track's index in the runtime queue) is
 * tried first: O(1) while the player's playlist mirrors the queue. A full scan covers playlists that
 * a session controller edited (items added / removed / moved).
 */
inline fun resolvePlayerIndex(trackId: String, guess: Int, count: Int, mediaIdAt: (Int) -> String): Int {
    if (guess in 0 until count && mediaIdAt(guess) == trackId) return guess
    for (i in 0 until count) {
        if (mediaIdAt(i) == trackId) return i
    }
    return -1
}

/** Case-insensitive match on title / artist / album / folder / genre; blank query matches all. */
fun AudioTrack.matchesSearch(query: String): Boolean {
    val q = query.trim()
    return q.isEmpty() ||
        title.contains(q, ignoreCase = true) ||
        artist.contains(q, ignoreCase = true) ||
        album.contains(q, ignoreCase = true) ||
        folderPath.contains(q, ignoreCase = true) ||
        (genre?.contains(q, ignoreCase = true) == true)
}

/**
 * Track to play for a voice / Assistant search (`VC-1`) against the library: the first match, or
 * null to keep playing what plays now (blank query, no match, or the match is the current track).
 */
fun resolveSearchTrack(library: List<AudioTrack>, query: String?, currentTrackId: String?): AudioTrack? {
    val q = query?.trim().orEmpty()
    if (q.isEmpty()) return null
    val match = library.firstOrNull { it.matchesSearch(q) } ?: return null
    return match.takeIf { it.id != currentTrackId }
}

/**
 * Index to play for a voice / Assistant search (`VC-1`). Blank query or no match keeps the current
 * track instead of jumping to the first track of the queue (which interrupted what the user was
 * listening to when the Assistant misheard a title).
 */
fun resolveSearchIndex(queue: List<AudioTrack>, query: String?, currentIndex: Int): Int {
    if (queue.isEmpty()) return 0
    val safeCurrent = currentIndex.coerceIn(0, queue.lastIndex)
    val q = query?.trim().orEmpty()
    if (q.isEmpty()) return safeCurrent
    return queue.indexOfFirst { it.matchesSearch(q) }.takeIf { it >= 0 } ?: safeCurrent
}

data class QueueRestartPoint(val index: Int, val positionMs: Long)

/**
 * Where a newly loaded volume's library starts: the first match of a voice query that was held
 * during the startup restore, otherwise the volume's resume point.
 */
fun resolveLibraryStart(
    tracks: List<AudioTrack>,
    heldSearchQuery: String?,
    resumeIndex: Int,
    resumePositionMs: Long
): QueueRestartPoint {
    val q = heldSearchQuery?.trim().orEmpty()
    if (q.isNotEmpty()) {
        val match = tracks.indexOfFirst { it.matchesSearch(q) }
        if (match >= 0) return QueueRestartPoint(index = match, positionMs = 0L)
    }
    return QueueRestartPoint(index = resumeIndex, positionMs = resumePositionMs)
}

/**
 * Decides where to continue after a same-volume incremental library update.
 * The position is only carried over when the currently playing track still exists in the new list;
 * otherwise playback restarts at index 0 from the beginning, instead of applying the old track's
 * offset to an unrelated track.
 */
fun resolveSameVolumeRestart(
    currentTrackId: String?,
    currentPositionMs: Long,
    incomingTracks: List<AudioTrack>
): QueueRestartPoint {
    val matchedIdx = currentTrackId?.let { id ->
        incomingTracks.indexOfFirst { it.id == id }.takeIf { it >= 0 }
    } ?: return QueueRestartPoint(index = 0, positionMs = 0L)
    return QueueRestartPoint(index = matchedIdx, positionMs = currentPositionMs.coerceAtLeast(0L))
}

enum class PlayPauseTap { TOGGLE, PLAY, PAUSE, NONE }

/**
 * What a tap on a play/pause button labelled [shownAsPlay] should do. A label that already matches
 * the player is stale: do nothing rather than the opposite of what it says. "Pause" acts on
 * [playWhenReady] so that it still pauses while buffering (isPlaying is false then). A held startup
 * request shows "Play" and the tap cancels it, as with a plain toggle.
 */
fun playPauseTapAction(
    shownAsPlay: Boolean,
    isPlaying: Boolean,
    playWhenReady: Boolean,
    startupPlayHeld: Boolean
): PlayPauseTap = when {
    startupPlayHeld -> PlayPauseTap.TOGGLE
    shownAsPlay -> if (isPlaying) PlayPauseTap.NONE else PlayPauseTap.PLAY
    else -> if (playWhenReady) PlayPauseTap.PAUSE else PlayPauseTap.NONE
}
