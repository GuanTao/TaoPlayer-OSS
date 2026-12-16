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

import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.StorageSourceType

/**
 * Built-in procedural demo tracks allowing Phase 1 visual & DSP verification immediately on any AAOS emulator
 * or head unit without requiring preloaded USB media.
 */
object DemoTrackCatalog {
    const val SCHEME = "tao-demo"

    val tracks: List<AudioTrack> = listOf(
        AudioTrack(
            id = "demo_neon_highway",
            volumeId = "built_in_demo",
            sourceType = StorageSourceType.BUILT_IN_DEMO,
            relativePath = "/Electronic/Neon Highway 2099.wav",
            uri = "$SCHEME://neon_highway",
            title = "赛博公路 · Neon Highway 2099",
            artist = "Tao Synth Lab",
            album = "Night Drive Telemetry",
            genre = "Electronic Synthwave",
            durationMs = 96_000L,
            sampleRateHz = 44100,
            bitDepth = 16,
            mimeType = "audio/wav",
            accentColorHex = 0xFFFF2E93,
            secondaryColorHex = 0xFF00F5D4
        ),
        AudioTrack(
            id = "demo_aurora_nocturne",
            volumeId = "built_in_demo",
            sourceType = StorageSourceType.BUILT_IN_DEMO,
            relativePath = "/Ambient/Aurora Nocturne.wav",
            uri = "$SCHEME://aurora_nocturne",
            title = "极光夜曲 · Aurora Nocturne",
            artist = "Nordic Horizon",
            album = "Arctic Reflections",
            genre = "Ambient Classical",
            durationMs = 96_000L,
            sampleRateHz = 44100,
            bitDepth = 16,
            mimeType = "audio/wav",
            accentColorHex = 0xFFFFB703,
            secondaryColorHex = 0xFF3A86FF
        ),
        AudioTrack(
            id = "demo_velvet_midnight",
            volumeId = "built_in_demo",
            sourceType = StorageSourceType.BUILT_IN_DEMO,
            relativePath = "/Jazz/Velvet Midnight.wav",
            uri = "$SCHEME://velvet_midnight",
            title = "午夜天鹅绒 · Velvet Midnight",
            artist = "Late Night Lounge",
            album = "Rain On Windshield",
            genre = "Lo-Fi Jazz Groove",
            durationMs = 96_000L,
            sampleRateHz = 44100,
            bitDepth = 16,
            mimeType = "audio/wav",
            accentColorHex = 0xFF9D4EDD,
            secondaryColorHex = 0xFFFF7A18
        ),
        AudioTrack(
            id = "demo_starlight_resonance",
            volumeId = "built_in_demo",
            sourceType = StorageSourceType.BUILT_IN_DEMO,
            relativePath = "/Vocal/Starlight Resonance.wav",
            uri = "$SCHEME://starlight_resonance",
            title = "星河回响 · Starlight Resonance",
            artist = "Aether Waves",
            album = "Cabin Atmosphere",
            genre = "Vocal Ambient Pop",
            durationMs = 96_000L,
            sampleRateHz = 44100,
            bitDepth = 16,
            mimeType = "audio/wav",
            accentColorHex = 0xFF00D2FF,
            secondaryColorHex = 0xFF7209B7
        )
    )
}
