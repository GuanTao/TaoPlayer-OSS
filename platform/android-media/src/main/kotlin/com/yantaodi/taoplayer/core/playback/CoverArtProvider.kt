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

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.yantaodi.taoplayer.core.model.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest

/**
 * Serves cover art as `content://<applicationId>.coverart/cover/<trackId>` for the media items'
 * artworkUri, and covers a plugin generates (the closed scene covers, `.../scene/<sceneId>`, see
 * [GeneratedCovers]). The AAOS media center (browse lists, Now Playing, home media card) only loads artwork
 * from URIs: a bitmap in the session metadata reached the platform session but was never shown, so
 * every item had the host's placeholder note.
 *
 * The embedded cover when the file has one, otherwise the same accent → secondary gradient with a
 * music note that the in-app HUD draws. Covers are JPEGs cached under cacheDir/covers; generated
 * ones are keyed by their colours, so a large library without embedded art shares a few files.
 *
 * Read-only and exported: the media center reads it with its own identity. It only hands out cover
 * images of tracks in the current queue (or a generic one).
 */
class CoverArtProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read-only")
        val context = context ?: throw FileNotFoundException("No context")
        val segments = uri.pathSegments
        if (segments.size == 2) generatedCovers[segments[0]]?.let { return openGeneratedCover(context, it, segments[1]) }
        if (segments.size != 2 || segments[0] != PATH_COVER) throw FileNotFoundException(uri.toString())
        val trackId = segments[1]

        val runtime = TaoPlaybackRuntime.getInstance(context)
        val track = runtime.libraryTrack(trackId)
        val dir = File(context.cacheDir, CACHE_DIR).apply { mkdirs() }

        val embedded = track?.let { t ->
            val file = File(dir, "e_${sha1(t.id)}.jpg")
            if (file.length() > 0) return@let file
            val bitmap = runCatching {
                runBlocking(Dispatchers.IO) {
                    withTimeoutOrNull(LOAD_TIMEOUT_MS) {
                        runtime.storageCoordinator.artworkLoader.loadArtworkBitmap(t, COVER_PX)
                    }
                }
            }.onFailure { Log.w(TAG, "Embedded cover for ${t.id} failed", it) }.getOrNull()
            bitmap?.let { writeJpeg(it, file, dir) }
        }
        val file = embedded ?: run {
            val accent = track?.accentColorHex ?: DEFAULT_ACCENT
            val secondary = track?.secondaryColorHex ?: DEFAULT_SECONDARY
            val generated = File(dir, "g_%08x_%08x.jpg".format(accent.toInt(), secondary.toInt()))
            if (generated.length() > 0) generated
            else writeJpeg(generatedCover(accent.toInt(), secondary.toInt()), generated, dir)
                ?: throw FileNotFoundException("Cover for $trackId")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun openGeneratedCover(context: android.content.Context, covers: GeneratedCovers, id: String): ParcelFileDescriptor {
        val name = covers.fileName(id) ?: throw FileNotFoundException("${covers.path} $id")
        val dir = File(context.cacheDir, CACHE_DIR).apply { mkdirs() }
        val file = File(dir, name)
        val cover = if (file.length() > 0) file else writeJpeg(covers.draw(id), file, dir)
            ?: throw FileNotFoundException("${covers.path} cover $id")
        return ParcelFileDescriptor.open(cover, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun writeJpeg(bitmap: Bitmap, target: File, dir: File): File? = runCatching {
        pruneIfLarge(dir)
        // Written aside and renamed: a concurrent reader never sees a half-written file
        val tmp = File.createTempFile("cover", ".tmp", dir)
        tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        if (!tmp.renameTo(target)) tmp.delete()
        target.takeIf { it.length() > 0 }
    }.onFailure { Log.w(TAG, "Writing ${target.name} failed", it) }.getOrNull()

    private fun pruneIfLarge(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size < MAX_CACHED_FILES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_CACHED_FILES / 2).forEach { it.delete() }
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private const val TAG = "CoverArtProvider"
        private const val PATH_COVER = "cover"
        private const val CACHE_DIR = "covers"
        /** Edge of the served covers, px. */
        const val COVER_PX = 320
        private const val JPEG_QUALITY = 90
        private const val MAX_CACHED_FILES = 400
        private const val LOAD_TIMEOUT_MS = 5_000L

        // Same defaults as the HUD thumbnail (VisualizerStageScreen)
        private const val DEFAULT_ACCENT = 0xFF00D2FF
        private const val DEFAULT_SECONDARY = 0xFF7B2CBF

        /** `<applicationId>.coverart`, set by [TaoPlaybackRuntime]; null in plain JVM tests. */
        @Volatile
        internal var authority: String? = null

        fun coverUri(track: AudioTrack): Uri? = authority?.let {
            Uri.Builder().scheme("content").authority(it).appendPath(PATH_COVER).appendPath(track.id).build()
        }

        private val generatedCovers = java.util.concurrent.ConcurrentHashMap<String, GeneratedCovers>()

        /** Serves [covers] under `.../<path>/<id>`. Before the media center can ask: Application.onCreate. */
        fun registerGeneratedCovers(covers: GeneratedCovers) {
            generatedCovers[covers.path] = covers
        }

        /** `content://<authority>/<path>/<id>` of a generated cover; null in plain JVM tests. */
        fun generatedCoverUri(path: String, id: String): Uri? = authority?.let {
            Uri.Builder().scheme("content").authority(it).appendPath(path).appendPath(id).build()
        }

        private fun sha1(text: String): String =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

        /** The gradient with a music note that tracks without embedded art get. */
        fun generatedCover(accent: Int, secondary: Int): Bitmap {
            val size = COVER_PX.toFloat()
            val bitmap = Bitmap.createBitmap(COVER_PX, COVER_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawRect(
                0f, 0f, size, size,
                Paint().apply { shader = LinearGradient(0f, 0f, size, size, accent, secondary, Shader.TileMode.CLAMP) }
            )
            // Material "MusicNote" (24-unit grid): head circle at (10,17) r4, stem x 12..14 from
            // y 3, flag 12..18 x 3..7. Drawn at half the cover size, centred.
            val unit = size / 2f / 24f
            val left = size / 4f
            val top = size / 4f
            val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
            canvas.drawCircle(left + 10f * unit, top + 17f * unit, 4f * unit, white)
            canvas.drawRect(RectF(left + 12f * unit, top + 3f * unit, left + 14f * unit, top + 17f * unit), white)
            canvas.drawRect(RectF(left + 12f * unit, top + 3f * unit, left + 18f * unit, top + 7f * unit), white)
            return bitmap
        }
    }
}

/**
 * Covers an extension module draws itself (the closed scene covers), served by [CoverArtProvider]
 * under `content://<authority>/<path>/<id>` and cached as JPEG files. Called on binder threads.
 */
interface GeneratedCovers {
    /** First path segment, other than "cover". */
    val path: String

    /** Cache file name of [id]'s cover (versioned when the drawing changes), or null if unknown. */
    fun fileName(id: String): String?

    /** [CoverArtProvider.COVER_PX] square. */
    fun draw(id: String): Bitmap
}
