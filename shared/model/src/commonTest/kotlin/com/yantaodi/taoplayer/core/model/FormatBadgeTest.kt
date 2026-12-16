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

package com.yantaodi.taoplayer.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class FormatBadgeTest {

    private fun badge(mime: String) = AudioTrack(
        id = "t", volumeId = "v", sourceType = StorageSourceType.USB_HOST, relativePath = "/t",
        uri = "u", title = "t", artist = "", album = "", genre = null, durationMs = 0L, mimeType = mime
    ).formatBadge

    @Test
    fun codecsAndContainers() {
        mapOf(
            "audio/mpeg" to "MP3",
            "audio/mp4" to "AAC",
            "audio/mp4a-latm" to "AAC",
            "audio/aac" to "AAC",
            "audio/alac" to "ALAC",
            "audio/flac" to "FLAC",
            "audio/wav" to "PCM",
            "audio/ogg" to "OGG",
            "audio/opus" to "OPUS",
            "audio/x-ape" to "APE",
            "audio/x-ms-wma" to "WMA",
            "audio/x-unknown" to "AUDIO",
        ).forEach { (mime, expected) -> assertEquals(expected, badge(mime), mime) }
    }
}
