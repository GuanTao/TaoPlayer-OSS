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

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.StorageSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Collections

/**
 * Bounded automotive-safe embedded album artwork loader.
 *
 * - Reads embedded cover art from both `tao-usb://` (via [UsbMediaDataSource]) and `content://` tracks.
 * - Strictly downsamples decoded bitmaps to `<= 256px` to prevent OOM from oversized 4000x4000 covers.
 * - Uses bounded memory LRU caches + a negative cache to avoid redundant USB/disk I/O probes.
 */
class TrackArtworkLoader(
    context: Context,
    private val storageCoordinator: TaoStorageCoordinator
) {
    private val appContext = context.applicationContext

    // Bounded to ~2 MB of compressed JPEG/PNG cover bytes (used by Media3 metadata + bitmap decoding)
    private val rawBytesCache = object : LruCache<String, ByteArray>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size.coerceAtLeast(1)
    }

    // Bounded to ~4 MB of downsampled RGBA thumbnails
    private val bitmapCache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }

    private val missingArtworkIds = Collections.synchronizedSet(HashSet<String>())

    suspend fun loadArtworkBytes(track: AudioTrack): ByteArray? = withContext(Dispatchers.IO) {
        if (track.sourceType == StorageSourceType.BUILT_IN_DEMO) return@withContext null
        rawBytesCache.get(track.id)?.let { return@withContext it }
        if (track.id in missingArtworkIds) return@withContext null

        val job = coroutineContext[Job]
        when (val result = extractEmbeddedPicture(track) { job?.isActive == false }) {
            is ArtworkProbe.Found -> {
                val bytes = result.bytes
                if (bytes.isNotEmpty() && bytes.size <= 1_500_000) {
                    rawBytesCache.put(track.id, bytes)
                    bytes
                } else {
                    missingArtworkIds.add(track.id)
                    null
                }
            }
            ArtworkProbe.Absent -> {
                missingArtworkIds.add(track.id)
                null
            }
            // Transient failure (USB busy / remounting / I/O error): do NOT negative-cache,
            // otherwise the cover stays missing for the rest of the process lifetime.
            ArtworkProbe.Failed -> null
        }
    }

    private sealed interface ArtworkProbe {
        class Found(val bytes: ByteArray) : ArtworkProbe
        data object Absent : ArtworkProbe
        data object Failed : ArtworkProbe
    }

    suspend fun loadArtworkBitmap(track: AudioTrack, maxDimPx: Int = 256): Bitmap? = withContext(Dispatchers.IO) {
        if (track.sourceType == StorageSourceType.BUILT_IN_DEMO) return@withContext null
        bitmapCache.get(track.id)?.let { return@withContext it }

        val bytes = loadArtworkBytes(track) ?: return@withContext null
        val decoded = decodeDownsampledBitmap(bytes, maxDimPx) ?: return@withContext null
        bitmapCache.put(track.id, decoded)
        decoded
    }

    fun clearCache() {
        rawBytesCache.evictAll()
        bitmapCache.evictAll()
        missingArtworkIds.clear()
    }

    /**
     * [isCancelled] aborts USB reads once the caller's coroutine is cancelled (rapid skipping):
     * MediaMetadataRetriever is a blocking native call that coroutine cancellation cannot interrupt,
     * so without it every abandoned cover probe kept reading the drive and competing with the
     * playing stream for the single USB I/O lock.
     */
    private fun extractEmbeddedPicture(track: AudioTrack, isCancelled: () -> Boolean): ArtworkProbe {
        val retriever = MediaMetadataRetriever()
        var usbDataSource: UsbMediaDataSource? = null
        return try {
            val uri = Uri.parse(track.uri)
            when (uri.scheme) {
                UsbMassStorageEngine.USB_URI_SCHEME -> {
                    val handle = storageCoordinator.openUsbReadHandle(uri)
                    usbDataSource = UsbMediaDataSource(handle, isCancelled)
                    retriever.setDataSource(usbDataSource)
                }

                else -> {
                    retriever.setDataSource(appContext, uri)
                }
            }
            retriever.embeddedPicture?.let { ArtworkProbe.Found(it) } ?: ArtworkProbe.Absent
        } catch (_: Exception) {
            ArtworkProbe.Failed
        } finally {
            runCatching { retriever.release() }
            runCatching { usbDataSource?.close() }
        }
    }

    private fun decodeDownsampledBitmap(bytes: ByteArray, maxDimPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while ((bounds.outWidth / sampleSize) > maxDimPx * 2 ||
            (bounds.outHeight / sampleSize) > maxDimPx * 2
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }.getOrNull()
    }
}

/**
 * Android [MediaDataSource] adapter allowing [MediaMetadataRetriever] to read embedded ID3/FLAC/MP4
 * artwork directly from a FAT32 USB handle without copying the audio file to internal storage.
 */
private class UsbMediaDataSource(
    private val handle: UsbRandomAccessHandle,
    private val isCancelled: () -> Boolean
) : MediaDataSource() {

    override fun getSize(): Long = handle.length

    @Throws(IOException::class)
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= handle.length) return -1
        if (isCancelled()) throw IOException("Artwork probe cancelled")
        // Called back from native code: anything other than IOException must not escape
        return try {
            handle.readAt(position, buffer, offset, size)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e)
        }
    }

    override fun close() {
        runCatching { handle.close() }
    }
}
