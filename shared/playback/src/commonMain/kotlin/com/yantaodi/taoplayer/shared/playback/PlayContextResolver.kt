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
 * Turns the [PlayContext.Extension]s of one [type] into tracks (docs/ARCHITECTURE.md, extension point 1).
 * Extension modules register one per type through [PlaybackExtensions.contextResolvers]. Called on
 * the main thread.
 */
interface PlayContextResolver {
    /** The [PlayContext.Extension.type] this resolver handles. */
    val type: String

    /** Tracks of extension [id] for the current library, in play order; empty if unknown. */
    fun tracks(id: String): List<AudioTrack>
}
