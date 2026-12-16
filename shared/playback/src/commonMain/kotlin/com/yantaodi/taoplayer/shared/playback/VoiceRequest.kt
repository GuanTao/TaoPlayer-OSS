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
import com.yantaodi.taoplayer.core.model.PlayContext

/**
 * One link of the voice query chain (docs/ARCHITECTURE.md, extension point 4): the play context a query
 * names ("play something calm" -> the calm scene), or null. The open version matches songs only; the closed
 * version adds mood / scene / list words.
 */
fun interface VoiceQueryResolver {
    fun contextFor(query: String): PlayContext?
}

/** What a voice search asks for: a song (played within the library) or a scene / smart list. */
sealed interface VoiceRequest {
    data class Track(val track: AudioTrack) : VoiceRequest
    data class InContext(val context: PlayContext) : VoiceRequest
}

/**
 * Voice search (`VC-1`), in this order:
 * 1. a song title or artist exactly ("play Calm Down" is the song, not the calm scene);
 * 2. mood / list words ("play something calm", "recently added songs"): the first context of [resolvers] whose
 *    [contextTracks] is not empty (the open version has no resolvers);
 * 3. the plain substring search ([resolveSearchTrack]).
 * Null keeps what plays now (blank query, no match, or the match is the current track).
 */
fun resolveVoiceRequest(
    library: List<AudioTrack>,
    query: String?,
    currentTrackId: String?,
    resolvers: List<VoiceQueryResolver>,
    contextTracks: (PlayContext) -> List<AudioTrack>
): VoiceRequest? {
    val q = query?.trim().orEmpty()
    if (q.isEmpty()) return null
    val exact = library.firstOrNull { it.title.trim().equals(q, ignoreCase = true) }
        ?: library.firstOrNull { it.artist.trim().equals(q, ignoreCase = true) }
    if (exact != null) return exact.takeIf { it.id != currentTrackId }?.let { VoiceRequest.Track(it) }
    for (resolver in resolvers) {
        val context = resolver.contextFor(q) ?: continue
        if (contextTracks(context).isNotEmpty()) return VoiceRequest.InContext(context)
    }
    return resolveSearchTrack(library, q, currentTrackId)?.let { VoiceRequest.Track(it) }
}
