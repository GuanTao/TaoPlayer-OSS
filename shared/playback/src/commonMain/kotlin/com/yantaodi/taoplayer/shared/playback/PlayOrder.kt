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
import kotlin.random.Random

/**
 * The play order of a queue of [size] items: shuffle, repeat, next / previous and the first / last
 * item, with Media3's rules. Platforms whose player has no queue of its own (iOS: one
 * `AVAudioPlayerNode`) use it in their [QueueEngine]; on Android ExoPlayer does the same.
 *
 * - Shuffle keeps the current item and plays the others in a random order after it.
 * - Next / previous treat repeat one as repeat off (Media3's `getRepeatModeForNavigation`); only
 *   the automatic end of an item repeats it ([afterEnd]).
 *
 * Indices are item indices (the playlist order), never positions in the shuffled order.
 * Not thread-safe; the engine uses it on the main thread.
 */
class PlayOrder(private val random: Random = Random.Default) {

    /** What follows the automatic end of an item. */
    sealed interface AfterEnd {
        /** Repeat one: play [index] (the same item) again. */
        data class Repeat(val index: Int) : AfterEnd
        /** Play [index] next. */
        data class Next(val index: Int) : AfterEnd
        /** Repeat off and the last item of the order ended. */
        data object Ended : AfterEnd
    }

    var size: Int = 0
        private set

    var shuffleEnabled: Boolean = false
        private set

    // order[position] = item index; positionOf[item index] = position
    private var order = IntArray(0)
    private var positionOf = IntArray(0)

    /** A new playlist of [size] items, starting at [startIndex]. */
    fun reset(size: Int, startIndex: Int, shuffle: Boolean) {
        require(size >= 0) { "size $size" }
        this.size = size
        shuffleEnabled = shuffle
        rebuild(startIndex)
    }

    /** Turns shuffle on (a new random order after [currentIndex]) or off (playlist order). */
    fun setShuffle(enabled: Boolean, currentIndex: Int) {
        if (enabled == shuffleEnabled) return
        shuffleEnabled = enabled
        rebuild(currentIndex)
    }

    /** First item of the play order, or null for an empty playlist. */
    fun first(): Int? = if (size == 0) null else order[0]

    /** Last item of the play order, or null for an empty playlist. */
    fun last(): Int? = if (size == 0) null else order[size - 1]

    /** The item a "next" from [index] goes to, or null at the end with repeat off / one. */
    fun next(index: Int, repeatMode: PlaybackRepeatMode): Int? {
        val pos = positionOrNull(index) ?: return null
        return when {
            pos + 1 < size -> order[pos + 1]
            navigationMode(repeatMode) == PlaybackRepeatMode.ALL -> order[0]
            else -> null
        }
    }

    /** The item a "previous" from [index] goes to, or null at the start with repeat off / one. */
    fun previous(index: Int, repeatMode: PlaybackRepeatMode): Int? {
        val pos = positionOrNull(index) ?: return null
        return when {
            pos > 0 -> order[pos - 1]
            navigationMode(repeatMode) == PlaybackRepeatMode.ALL -> order[size - 1]
            else -> null
        }
    }

    /** What plays after [index] ended on its own. */
    fun afterEnd(index: Int, repeatMode: PlaybackRepeatMode): AfterEnd {
        if (positionOrNull(index) == null) return AfterEnd.Ended
        if (repeatMode == PlaybackRepeatMode.ONE) return AfterEnd.Repeat(index)
        return next(index, repeatMode)?.let { AfterEnd.Next(it) } ?: AfterEnd.Ended
    }

    private fun positionOrNull(index: Int): Int? = if (index in 0 until size) positionOf[index] else null

    private fun rebuild(currentIndex: Int) {
        order = IntArray(size) { it }
        if (shuffleEnabled && size > 1) {
            val current = currentIndex.coerceIn(0, size - 1)
            // Current item first, then a Fisher-Yates shuffle of the rest
            order[current] = 0
            order[0] = current
            for (i in size - 1 downTo 2) {
                val j = 1 + random.nextInt(i)
                val tmp = order[i]
                order[i] = order[j]
                order[j] = tmp
            }
        }
        positionOf = IntArray(size)
        for (pos in 0 until size) positionOf[order[pos]] = pos
    }

    private fun navigationMode(mode: PlaybackRepeatMode): PlaybackRepeatMode =
        if (mode == PlaybackRepeatMode.ONE) PlaybackRepeatMode.OFF else mode
}
