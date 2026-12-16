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

enum class StorageSourceType {
    USB_HOST,
    LOCAL_MEDIA_STORE,
    BUILT_IN_DEMO
}

/**
 * Unified immutable representation of an audio track across USB, local storage, and built-in demo sources.
 */
data class AudioTrack(
    val id: String,
    val volumeId: String,
    val sourceType: StorageSourceType,
    val relativePath: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String?,
    val durationMs: Long,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val mimeType: String = "audio/wav",
    val accentColorHex: Long? = null,
    val secondaryColorHex: Long? = null,
    val artworkKey: String? = null
) {
    /**
     * Never-blank title for UI surfaces. Car App Library `Row.Builder.build()` throws
     * "The title cannot be null or empty", so a file such as `.flac` (blank derived title) would
     * otherwise crash the driving browse screen.
     */
    val displayTitle: String
        get() = title.trim().ifEmpty {
            relativePath.substringAfterLast('/').trim().ifEmpty { ModelText.untitledTrack }
        }

    /**
     * Genre used to group browse trees (Car App tabs, Media Center): trimmed, and blank / missing
     * mapped to [ModelText.uncategorizedGenre] so every group has a non-empty title and id.
     */
    val browseGenre: String
        get() = genre?.trim()?.ifEmpty { null } ?: ModelText.uncategorizedGenre

    /** Never-blank artist for UI surfaces. */
    val displayArtist: String
        get() = artist.trim().ifEmpty { ModelText.unknownArtist }

    /**
     * Computed once per instance (not a getter): browse trees, folder tabs and Media Center paging
     * group 50k-track libraries by folder repeatedly. Body property, so not part of equals/copy args.
     */
    val folderPath: String = run {
        val normalized = relativePath.trimStart('/')
        val lastSlash = normalized.lastIndexOf('/')
        if (lastSlash <= 0) "/" else "/${normalized.substring(0, lastSlash)}"
    }

    val formatBadge: String
        get() {
            val codec = when {
                // Codec MIME types first: "audio/alac" / "audio/opus" must not fall through to
                // the container checks below (.m4a refined by the storage scan)
                mimeType.contains("alac", ignoreCase = true) -> "ALAC"
                mimeType.contains("opus", ignoreCase = true) -> "OPUS"
                mimeType.contains("flac", ignoreCase = true) -> "FLAC"
                mimeType.contains("wav", ignoreCase = true) -> "PCM"
                mimeType.contains("mpeg", ignoreCase = true) -> "MP3"
                mimeType.contains("mp4", ignoreCase = true) || mimeType.contains("aac", ignoreCase = true) -> "AAC"
                mimeType.contains("ogg", ignoreCase = true) -> "OGG"
                mimeType.contains("ape", ignoreCase = true) -> "APE"
                mimeType.contains("wma", ignoreCase = true) -> "WMA"
                else -> "AUDIO"
            }
            val sr = sampleRateHz?.let {
                val khz = it / 1000.0
                if (khz == khz.toInt().toDouble()) "${khz.toInt()}kHz" else "${formatOneDecimal(it)}kHz"
            }
            val bd = bitDepth?.let { "${it}bit" }
            return listOfNotNull(codec, bd, sr).joinToString(" · ")
        }
}


/**
 * Library display order for names and paths: case-insensitive, exact string as a deterministic
 * tie-break. Plain String ordering (and SQLite ORDER BY) puts every upper-case name first, so
 * "/Beyond" would sort before "/adele". Tracks, folders and genres must all use this order.
 */
val LibraryNameOrder: Comparator<String> =
    compareBy<String> { it.lowercase() }.thenBy { it }

/**
 * Canonical library order: case-insensitive path, then exact path as a deterministic tie-break.
 * The scan and the track cache must agree on it, otherwise a cold start (cache) and the following
 * scan publish differently ordered lists of the same tracks and the player queue is rebuilt,
 * interrupting playback.
 */
val TrackPathOrder: Comparator<AudioTrack> = compareBy(LibraryNameOrder) { it.relativePath }

/**
 * [hz] / 1000 with one decimal, rounded half up: the same text as
 * `String.format(Locale.US, "%.1f", hz / 1000.0)` (checked against it in a JVM test).
 * Integer arithmetic, so the result is identical on every platform.
 */
internal fun formatOneDecimal(hz: Int): String {
    val abs = if (hz < 0) -hz.toLong() else hz.toLong()
    val tenths = (abs + 50L) / 100L
    val sign = if (hz < 0) "-" else ""
    return "$sign${tenths / 10L}.${tenths % 10L}"
}

data class FolderNode(
    val path: String,
    val name: String,
    val trackCount: Int
)
