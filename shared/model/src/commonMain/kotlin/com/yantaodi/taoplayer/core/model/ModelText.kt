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

import kotlin.concurrent.Volatile

/**
 * The few user-visible words the model itself produces (fallbacks when a file has no title or
 * artist, the group for tracks without a genre, the built-in library's name). This module is plain
 * JVM, so it cannot read Android string resources: the app sets these from them at startup
 * (TaoPlaybackRuntime). The defaults are the English fallback texts, also what JVM tests see.
 *
 * Read at display time, never stored: a value written into an index or database would keep the
 * language that was active when it was written.
 */
object ModelText {
    @Volatile var untitledTrack: String = "Untitled track"
    @Volatile var unknownArtist: String = "Unknown artist"
    @Volatile var uncategorizedGenre: String = "Uncategorized"
    @Volatile var builtInLibrary: String = "Built-in demo library"
}
