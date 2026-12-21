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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayOrderTest {

    private fun walk(order: PlayOrder, start: Int, mode: PlaybackRepeatMode = PlaybackRepeatMode.OFF): List<Int> {
        val seen = mutableListOf(start)
        var i = start
        while (true) {
            i = order.next(i, mode) ?: break
            if (i == start) break
            seen += i
        }
        return seen
    }

    @Test
    fun emptyPlaylistHasNoEdgesAndNoNeighbours() {
        val order = PlayOrder().apply { reset(size = 0, startIndex = 0, shuffle = true) }
        assertNull(order.first())
        assertNull(order.last())
        assertNull(order.next(0, PlaybackRepeatMode.ALL))
        assertNull(order.previous(0, PlaybackRepeatMode.ALL))
        assertEquals(PlayOrder.AfterEnd.Ended, order.afterEnd(0, PlaybackRepeatMode.ALL))
    }

    @Test
    fun playlistOrderWithoutShuffle() {
        val order = PlayOrder().apply { reset(size = 4, startIndex = 2, shuffle = false) }
        assertEquals(0, order.first())
        assertEquals(3, order.last())
        assertEquals(3, order.next(2, PlaybackRepeatMode.OFF))
        assertEquals(1, order.previous(2, PlaybackRepeatMode.OFF))
    }

    @Test
    fun repeatAllWrapsBothWays() {
        val order = PlayOrder().apply { reset(size = 3, startIndex = 0, shuffle = false) }
        assertEquals(0, order.next(2, PlaybackRepeatMode.ALL))
        assertEquals(2, order.previous(0, PlaybackRepeatMode.ALL))
    }

    @Test
    fun repeatOffStopsAtTheEdges() {
        val order = PlayOrder().apply { reset(size = 3, startIndex = 0, shuffle = false) }
        assertNull(order.next(2, PlaybackRepeatMode.OFF))
        assertNull(order.previous(0, PlaybackRepeatMode.OFF))
        assertEquals(PlayOrder.AfterEnd.Ended, order.afterEnd(2, PlaybackRepeatMode.OFF))
        assertEquals(PlayOrder.AfterEnd.Next(1), order.afterEnd(0, PlaybackRepeatMode.OFF))
    }

    @Test
    fun repeatOneRepeatsOnlyAtTheEndOfAnItem() {
        val order = PlayOrder().apply { reset(size = 3, startIndex = 0, shuffle = false) }
        assertEquals(PlayOrder.AfterEnd.Repeat(2), order.afterEnd(2, PlaybackRepeatMode.ONE))
        // Navigation treats repeat one as off, like Media3
        assertEquals(1, order.next(0, PlaybackRepeatMode.ONE))
        assertNull(order.next(2, PlaybackRepeatMode.ONE))
        assertNull(order.previous(0, PlaybackRepeatMode.ONE))
    }

    @Test
    fun repeatAllAfterTheLastItemStartsTheOrderAgain() {
        val order = PlayOrder().apply { reset(size = 3, startIndex = 0, shuffle = false) }
        assertEquals(PlayOrder.AfterEnd.Next(0), order.afterEnd(2, PlaybackRepeatMode.ALL))
    }

    @Test
    fun shuffleStartsWithTheCurrentItemAndVisitsEveryItemOnce() {
        repeat(20) { seed ->
            val order = PlayOrder(Random(seed)).apply { reset(size = 10, startIndex = 7, shuffle = true) }
            assertEquals(7, order.first())
            val visited = walk(order, 7)
            assertEquals(10, visited.size)
            assertEquals((0 until 10).toSet(), visited.toSet())
            assertEquals(visited.last(), order.last())
        }
    }

    @Test
    fun turningShuffleOnKeepsTheCurrentItemFirstAndOffRestoresPlaylistOrder() {
        val order = PlayOrder(Random(1)).apply { reset(size = 6, startIndex = 0, shuffle = false) }
        order.setShuffle(true, currentIndex = 4)
        assertEquals(4, order.first())
        assertEquals(6, walk(order, 4).toSet().size)
        order.setShuffle(false, currentIndex = 4)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), walk(order, 0))
    }

    @Test
    fun outOfRangeIndexHasNoNeighbours() {
        val order = PlayOrder().apply { reset(size = 3, startIndex = 0, shuffle = false) }
        assertNull(order.next(5, PlaybackRepeatMode.ALL))
        assertNull(order.previous(-1, PlaybackRepeatMode.ALL))
    }
}
