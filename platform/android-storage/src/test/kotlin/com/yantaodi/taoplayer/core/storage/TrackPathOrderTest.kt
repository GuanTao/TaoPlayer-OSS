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

package com.yantaodi.taoplayer.core.storage

import com.yantaodi.taoplayer.core.model.TrackPathOrder
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.StorageSourceType
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackPathOrderTest {

    private fun track(path: String) = AudioTrack(
        id = "usb_$path",
        volumeId = "vol",
        sourceType = StorageSourceType.USB_HOST,
        relativePath = path,
        uri = "tao-usb://vol$path",
        title = path,
        artist = "a",
        album = "b",
        genre = null,
        durationMs = 1_000L
    )

    @Test
    fun ordersCaseInsensitively_notByBinaryCodePoint() {
        // SQLite's default ORDER BY (and String.compareTo) would put every upper-case name first
        val sorted = listOf("/adele/1.mp3", "/Beyond/2.mp3", "/coldplay/3.mp3", "/ABBA/4.mp3")
            .map(::track)
            .sortedWith(TrackPathOrder)
            .map { it.relativePath }
        assertEquals(listOf("/ABBA/4.mp3", "/adele/1.mp3", "/Beyond/2.mp3", "/coldplay/3.mp3"), sorted)
    }

    @Test
    fun orderIsIndependentOfInputOrder() {
        // Cache rows and scan results arrive in different orders; both must yield the same queue
        val paths = listOf("/Music/b.flac", "/music/A.flac", "/MUSIC/a.flac", "/x/Z.mp3", "/x/y.mp3")
        val a = paths.map(::track).sortedWith(TrackPathOrder).map { it.id }
        val b = paths.reversed().map(::track).sortedWith(TrackPathOrder).map { it.id }
        assertEquals(a, b)
    }
}
