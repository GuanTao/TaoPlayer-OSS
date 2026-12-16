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

package com.yantaodi.taoplayer.shared.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PagingTest {

    @Test
    fun pageOf_slicesWithinPageSize() {
        val items = (0 until 125).toList()
        assertEquals((0 until 50).toList(), pageOf(items, 0, 50))
        assertEquals((50 until 100).toList(), pageOf(items, 1, 50))
        assertEquals((100 until 125).toList(), pageOf(items, 2, 50))
        assertTrue(pageOf(items, 3, 50).isEmpty())
    }

    @Test
    fun pageOf_neverExceedsPageSize_forLargeLibrary() {
        val items = (0 until 5_000).toList()
        var total = 0
        var page = 0
        while (true) {
            val slice = pageOf(items, page++, 37)
            if (slice.isEmpty()) break
            assertTrue(slice.size <= 37)
            total += slice.size
        }
        assertEquals(5_000, total)
    }

    @Test
    fun pageOf_handlesLegacyUnpagedAndInvalidArgs() {
        val items = listOf(1, 2, 3)
        // Legacy MediaBrowserCompat clients request page 0 with Int.MAX_VALUE
        assertEquals(items, pageOf(items, 0, Int.MAX_VALUE))
        // No Int overflow on page * pageSize
        assertTrue(pageOf(items, Int.MAX_VALUE, Int.MAX_VALUE).isEmpty())
        assertTrue(pageOf(items, -1, 10).isEmpty())
        assertTrue(pageOf(items, 0, 0).isEmpty())
    }
}
