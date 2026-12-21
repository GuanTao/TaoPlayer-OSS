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

package com.yantaodi.taoplayer.platform.ios

import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.TrackPathOrder
import com.yantaodi.taoplayer.shared.foundation.AppDispatchers
import com.yantaodi.taoplayer.shared.foundation.Sha256
import com.yantaodi.taoplayer.shared.library.LibraryRepository
import com.yantaodi.taoplayer.shared.library.LocalLibrarySource
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVAudioFile
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL

/**
 * The music in the app's Documents folder (docs/IOS.md, section 5), which the Files app and Finder
 * show because of `UIFileSharingEnabled` / `LSSupportsOpeningDocumentsInPlace`. Needs no permission.
 *
 * Ids hash the path relative to Documents and URIs keep that relative path, so the track cache and
 * resume points survive the container moving on an update. Titles come from file names until tags
 * are read (milestone I2).
 */
class DocumentsLibrarySource(
    private val documentsPath: () -> String = IosPaths::documents
) : LocalLibrarySource {

    override fun hasPermission(): Boolean = true

    override suspend fun scanLocalAudio(): List<AudioTrack> = withContext(AppDispatchers.io) { scan() }

    private fun scan(): List<AudioTrack> {
        val root = documentsPath()
        val enumerator = NSFileManager.defaultManager.enumeratorAtPath(root) ?: return emptyList()
        val tracks = ArrayList<AudioTrack>()
        while (true) {
            val relative = enumerator.nextObject() as? String ?: break
            // Hidden files and folders (.Trash, ._AppleDouble files)
            if (relative.split('/').any { it.startsWith('.') }) continue
            val extension = relative.substringAfterLast('.', "").lowercase()
            val mimeType = MIME_TYPES[extension] ?: continue
            tracks += trackFor(root, "/$relative", mimeType)
        }
        return tracks.sortedWith(TrackPathOrder)
    }

    private fun trackFor(root: String, relativePath: String, mimeType: String): AudioTrack {
        val fileName = relativePath.substringAfterLast('/')
        val folder = relativePath.substringBeforeLast('/').substringAfterLast('/')
        // Duration and sample rate from the file's header; 0 / null for formats iOS cannot open
        // (APE, WMA), which are still listed and then skipped with the usual notice when played
        val file = runCatching {
            AVAudioFile(forReading = NSURL.fileURLWithPath(root + relativePath), error = null)
        }.getOrNull()
        val sampleRate = file?.fileFormat?.sampleRate
        val durationMs = if (file != null && sampleRate != null && sampleRate > 0.0) {
            (file.length * 1000.0 / sampleRate).toLong()
        } else {
            0L
        }
        return AudioTrack(
            id = trackId(relativePath),
            volumeId = LibraryRepository.LOCAL_VOLUME_ID,
            sourceType = StorageSourceType.LOCAL_MEDIA_STORE,
            relativePath = relativePath,
            uri = IosPaths.docsUri(relativePath),
            title = fileName.substringBeforeLast('.'),
            artist = "",
            album = folder,
            genre = null,
            durationMs = durationMs,
            sampleRateHz = sampleRate?.toInt()?.takeIf { it > 0 },
            mimeType = mimeType
        )
    }

    companion object {
        /** Audio files by extension; iOS decodes all but APE and WMA (docs/IOS.md, section 6). */
        val MIME_TYPES: Map<String, String> = mapOf(
            "mp3" to "audio/mpeg",
            "m4a" to "audio/mp4",
            "mp4" to "audio/mp4",
            "aac" to "audio/aac",
            "flac" to "audio/flac",
            "wav" to "audio/wav",
            "aif" to "audio/aiff",
            "aiff" to "audio/aiff",
            "caf" to "audio/x-caf",
            "opus" to "audio/opus",
            "ape" to "audio/ape",
            "wma" to "audio/x-ms-wma"
        )

        /** Stable id of a file in Documents: a hash of its relative path. */
        fun trackId(relativePath: String): String {
            val digest = Sha256.digest(relativePath.encodeToByteArray())
            return "ios_doc_" + digest.take(8).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        }
    }
}
