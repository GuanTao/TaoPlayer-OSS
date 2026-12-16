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

/**
 * What the play queue is made of. The library (everything on the
 * active source) is what browsing and search show; the queue is what next / previous / repeat /
 * shuffle walk through.
 */
sealed interface PlayContext {
    /** The whole library of the active source, in library order. */
    data object Library : PlayContext

    /**
     * A queue an extension module defines and resolves (docs/ARCHITECTURE.md, extension point 1): the
     * closed smart lists and scenes are `Extension("SMART", "frequent")`, `Extension("SCENE", "calm")`.
     * An extension nobody resolves has no tracks, so playback falls back to the library.
     */
    data class Extension(val type: String, val id: String) : PlayContext

    /** Stored with the resume point (volume_resume.context_type / context_id). */
    val storageType: String
        get() = when (this) {
            Library -> TYPE_LIBRARY
            is Extension -> type
        }

    val storageId: String?
        get() = when (this) {
            Library -> null
            is Extension -> id
        }

    companion object {
        const val TYPE_LIBRARY = "LIBRARY"

        /**
         * Missing values (rows from before v2) mean the library. Any other type is kept as an
         * [Extension], also one this build does not know (a newer app's): it resolves to no tracks.
         */
        fun fromStorage(type: String?, id: String?): PlayContext =
            if (type == null || type == TYPE_LIBRARY || id == null) Library else Extension(type, id)
    }
}
