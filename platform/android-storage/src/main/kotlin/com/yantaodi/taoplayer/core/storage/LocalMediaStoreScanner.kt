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

import com.yantaodi.taoplayer.shared.library.LocalLibrarySource
import com.yantaodi.taoplayer.shared.library.Mp4AudioCodecSniffer
import com.yantaodi.taoplayer.core.model.TrackPathOrder
import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.StorageSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * Secondary storage channel reading compliant Android MediaStore audio items.
 * Discovers both internal head-unit storage and any OEM kernel-mounted USB drives (including kernel exFAT).
 */
class LocalMediaStoreScanner(context: Context) : LocalLibrarySource {

    private val appContext = context.applicationContext

    fun requiredAudioPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    override fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            requiredAudioPermission()
        ) == PackageManager.PERMISSION_GRANTED
    }

    override suspend fun scanLocalAudio(): List<AudioTrack> = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext emptyList()

        val tracks = ArrayList<AudioTrack>(128)
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.RELATIVE_PATH
        )

        // Short clips (ringtones, UI sounds) are skipped by duration. The system cannot parse WMA,
        // so those rows have no duration: keep them (TaoPlayer decodes WMA itself, codec:ffmpeg-android).
        // APE files are not indexed by MediaStore at all and only play from USB.
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND (${MediaStore.Audio.Media.DURATION} >= 5000" +
            " OR (${MediaStore.Audio.Media.DURATION} IS NULL AND ${MediaStore.Audio.Media.MIME_TYPE} IN ('audio/x-ms-wma', 'audio/x-ape')))"
        val sortOrder = "${MediaStore.Audio.Media.RELATIVE_PATH} ASC, ${MediaStore.Audio.Media.DISPLAY_NAME} ASC"

        runCatching {
            appContext.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder
            )?.use { cursor ->
                val idxId = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val idxTitle = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val idxArtist = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val idxAlbum = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val idxDur = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val idxMime = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val idxName = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val idxRelPath = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)

                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(idxId)
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        mediaId
                    ).toString()
                    val displayName = cursor.getString(idxName).orEmpty()
                    val relDir = cursor.getString(idxRelPath).orEmpty().trim('/')
                    val relativePath = if (relDir.isEmpty()) "/$displayName" else "/$relDir/$displayName"

                    val title = cursor.getString(idxTitle)?.takeIf { it.isNotBlank() }
                        ?: displayName.substringBeforeLast('.')
                    val rawArtist = cursor.getString(idxArtist).orEmpty()
                    // Blank: shown as the localized "unknown artist" (AudioTrack.displayArtist)
                    val artist = if (rawArtist.isBlank() || rawArtist == "<unknown>") "" else rawArtist
                    val album = cursor.getString(idxAlbum)?.takeIf { it.isNotBlank() }.orEmpty()
                    val duration = cursor.getLong(idxDur).coerceAtLeast(0L)
                    val rawMime = cursor.getString(idxMime)?.takeIf { it.isNotBlank() } ?: "audio/mpeg"
                    // MediaStore says audio/mp4 for AAC and ALAC alike: read the codec from the file
                    val mime = if (rawMime in Mp4AudioCodecSniffer.CONTAINER_MIME_TYPES) {
                        sniffMp4Codec(Uri.parse(contentUri)) ?: rawMime
                    } else rawMime

                    val paletteIdx = (mediaId.toInt() and Int.MAX_VALUE) % ACCENT_PAIRS.size
                    val (accent, secondary) = ACCENT_PAIRS[paletteIdx]

                    tracks.add(
                        AudioTrack(
                            id = "local_$mediaId",
                            volumeId = "local_media_store",
                            sourceType = StorageSourceType.LOCAL_MEDIA_STORE,
                            relativePath = relativePath,
                            uri = contentUri,
                            title = title,
                            artist = artist,
                            album = album,
                            genre = null,
                            durationMs = duration,
                            mimeType = mime,
                            accentColorHex = accent,
                            secondaryColorHex = secondary
                        )
                    )
                }
            }
        }
        // MediaStore's ORDER BY is case-sensitive binary: use the library order shared with the USB
        // scan and the browse trees, so "/Music/abc" does not sort after every upper-case folder
        tracks.sortWith(TrackPathOrder)
        tracks
    }

    private fun sniffMp4Codec(uri: Uri): String? = try {
        appContext.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use { channel ->
                Mp4AudioCodecSniffer.sniff(channel.size()) { position, buffer, offset, count ->
                    channel.read(ByteBuffer.wrap(buffer, offset, count), position)
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    private companion object {
        val ACCENT_PAIRS = listOf(
            0xFF00D2FFL to 0xFF7B2CBFL,
            0xFFFF9F1CL to 0xFF00BBF9L,
            0xFFFF007FL to 0xFF2563EBL,
            0xFF00F5D4L to 0xFF8338ECL
        )
    }
}
