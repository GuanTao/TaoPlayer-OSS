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

import com.yantaodi.taoplayer.shared.library.MountedUsbVolume
import com.yantaodi.taoplayer.shared.library.Mp4AudioCodecSniffer
import com.yantaodi.taoplayer.shared.library.UnsupportedFileSystemException
import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.util.Log
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.TrackPathOrder
import com.yantaodi.taoplayer.shared.foundation.StableIds
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.jahnen.libaums.core.UsbMassStorageDevice
import me.jahnen.libaums.core.fs.FileSystem
import me.jahnen.libaums.core.fs.UsbFile
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Clean file-system provider abstraction allowing FAT32 (libaums, Apache 2.0) today
 * and drop-in future exFAT extension without changing upper layers.
 */
interface UsbRandomAccessHandle : Closeable {
    val length: Long
    @Throws(IOException::class)
    fun readAt(fileOffset: Long, destination: ByteArray, destOffset: Int, length: Int): Int
}

/**
 * libaums' stall recovery (AndroidUsbCommunication.clearFeatureHalt / resetDevice) calls into
 * `libusb-lib.so` without checking that it loaded. Where it cannot load (e.g. its 4 KB-aligned ELF on
 * a 16 KB page-size device) that surfaces as UnsatisfiedLinkError: an Error, which `catch (Exception)`
 * misses and which Media3's loader thread rethrows, killing the process. Report it as an I/O error
 * so the normal USB error handling (pause on unplug / skip) applies instead.
 */
internal fun usbNativeFailure(e: LinkageError): IOException =
    IOException("USB recovery failed (native library unavailable): ${e.message ?: e.javaClass.simpleName}", e)

/**
 * Automotive-grade USB Mass Storage engine backed by `libaums` (FAT32).
 * All block I/O is strictly serialized on a single-thread executor to guarantee zero bulk-transfer
 * contention between ExoPlayer audio streaming and background library scanning.
 */
class UsbMassStorageEngine(context: Context) {

    companion object {
        const val USB_URI_SCHEME = "tao-usb"
        private const val TAG = "TaoUsbEngine"
        private const val MAX_SCAN_DEPTH = 8
        private const val PROGRESS_INTERVAL_NS = 250_000_000L

        // Hard bounds so a corrupted FAT (cyclic clusters / garbage directory entries) can never make
        // the scan run forever or exhaust memory.
        private const val MAX_SCANNED_ENTRIES = 200_000
        private const val MAX_AUDIO_TRACKS = 50_000

        private val AUDIO_EXTENSIONS = mapOf(
            "mp3" to "audio/mpeg",
            "flac" to "audio/flac",
            "wav" to "audio/wav",
            "m4a" to "audio/mp4",
            "aac" to "audio/aac",
            "ogg" to "audio/ogg",
            "opus" to "audio/opus",
            // No platform decoder: codec:ffmpeg-android (FFmpeg decoders + APE / ASF extractors). ALAC
            // comes in .m4a, already listed.
            "ape" to "audio/x-ape",
            "wma" to "audio/x-ms-wma"
        )

        private val IGNORED_DIRS = setOf(
            "system volume information",
            ".spotlight-v100",
            ".trashes",
            ".fseventsd",
            "lost.dir",
            "android"
        )

        @Volatile
        private var ioctlLibraryLoaded = false

        /**
         * Loads libtaousbioctl.so, whose JNI_OnLoad binds libaums' USB stall recovery natives
         * (AndroidUsbCommunication.resetUsbDeviceNative / clearHaltNative). Without it those calls
         * throw UnsatisfiedLinkError, which usbNativeFailure() turns into an I/O error.
         */
        @Synchronized
        private fun loadUsbIoctlLibrary() {
            if (ioctlLibraryLoaded) return
            try {
                System.loadLibrary("taousbioctl")
                ioctlLibraryLoaded = true
            } catch (e: Throwable) {
                Log.w(TAG, "USB ioctl recovery library unavailable; stall recovery disabled", e)
            }
        }

        fun isMassStorageDevice(device: UsbDevice): Boolean = runCatching {
            (0 until device.interfaceCount).any { i ->
                device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE
            }
        }.getOrDefault(false)
    }

    init {
        loadUsbIoctlLibrary()
    }

    private val appContext = context.applicationContext
    // Null on hosts without USB host support (feature is optional in the manifest)
    private val usbManager: UsbManager? = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager

    // Dedicated single-thread dispatcher serializing ALL libaums SCSI/FAT32 block operations
    private val ioLock = Any()
    private val usbIoExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "TaoUsbBlockIO").apply { priority = Thread.NORM_PRIORITY + 1 }
    }
    private val usbDispatcher = usbIoExecutor.asCoroutineDispatcher()

    @Volatile
    private var mountedDevice: UsbMassStorageDevice? = null

    @Volatile
    private var mountedFs: FileSystem? = null

    @Volatile
    private var activeVolume: MountedUsbVolume? = null

    fun findConnectedMassStorageDevices(): List<UsbDevice> {
        return runCatching {
            usbManager?.deviceList?.values?.filter { isMassStorageDevice(it) }.orEmpty()
        }.getOrDefault(emptyList())
    }

    /** Some OEM USB stacks throw (IllegalArgumentException / SecurityException) for a just-detached device. */
    fun hasPermission(device: UsbDevice): Boolean =
        runCatching { usbManager?.hasPermission(device) == true }.getOrDefault(false)

    /** True if the physical device backing the mounted volume is still enumerated on the bus. */
    fun isMountedDeviceConnected(): Boolean {
        val id = activeVolume?.usbDeviceId ?: return false
        return findConnectedMassStorageDevices().any { it.deviceId == id }
    }

    fun currentMountedVolume(): MountedUsbVolume? = activeVolume

    suspend fun mountDevice(usbDevice: UsbDevice): MountedUsbVolume = withContext(usbDispatcher) {
        synchronized(ioLock) {
            unmountLocked()

            val storageDevices = try {
                UsbMassStorageDevice.getMassStorageDevices(appContext).toList()
            } catch (e: Exception) {
                throw IOException("USB storage enumeration failed: ${e.message ?: "reconnect the drive"}", e)
            }
            // Never fall back to "some other" drive: the volume would be recorded under this
            // device's id, so detach / connectivity checks would watch the wrong device.
            val target = storageDevices.firstOrNull { it.usbDevice.deviceId == usbDevice.deviceId }
                ?: throw IOException("Could not initialize a storage device on the USB bus (removed?)")

            try {
                target.init()
            } catch (e: Exception) {
                // init() may have opened the device connection / claimed the interface before failing.
                // Release it, otherwise every later mount attempt fails until the drive is replugged.
                runCatching { target.close() }
                throw IOException("USB block device init failed: ${e.message ?: "reconnect the drive"}", e)
            } catch (e: LinkageError) {
                runCatching { target.close() }
                throw usbNativeFailure(e)
            }

            val partition = target.partitions.firstOrNull()
                ?: run {
                    runCatching { target.close() }
                    throw UnsupportedFileSystemException("No readable FAT32 partition (exFAT / NTFS or unpartitioned?)")
                }

            val fs = runCatching { partition.fileSystem }.getOrNull()
                ?: run {
                    runCatching { target.close() }
                    throw UnsupportedFileSystemException("File system not supported by the FAT32 driver (exFAT / NTFS?)")
                }

            val rawLabel = runCatching { fs.volumeLabel }.getOrNull().orEmpty().trim()
            // Blank when the drive has neither: the status then shows the localized "USB storage"
            val label = rawLabel.ifEmpty { usbDevice.productName?.trim().orEmpty() }
            // The id keeps the original fallback literal: resume points and the index cache are
            // keyed by it, so changing it would orphan them for unlabeled drives
            val idLabel = label.ifEmpty { "USB 音乐盘" }
            val volumeId = stableHash("usb_${usbDevice.vendorId}_${usbDevice.productId}_${idLabel}_${fs.capacity}")

            mountedDevice = target
            mountedFs = fs
            val info = MountedUsbVolume(
                volumeId = volumeId,
                volumeLabel = label,
                fileSystemName = "FAT32",
                deviceKey = "${usbDevice.vendorId}:${usbDevice.productId}:${usbDevice.deviceId}",
                usbDeviceId = usbDevice.deviceId
            )
            activeVolume = info
            Log.i(TAG, "Mounted USB volume: $label (id=$volumeId, capacity=${fs.capacity})")
            info
        }
    }

    suspend fun unmount() = withContext(usbDispatcher) {
        synchronized(ioLock) {
            unmountLocked()
        }
    }

    private fun unmountLocked() {
        activeVolume = null
        mountedFs = null
        mountedDevice?.let { dev ->
            runCatching { dev.close() }
        }
        mountedDevice = null
    }

    /**
     * Scans all supported audio files recursively on the currently mounted FAT32 volume.
     * Yields lock per directory so active audio playback reads are never starved.
     */
    suspend fun scanAudioTracks(
        knownCodecs: Map<String, String> = emptyMap(),
        onProgress: (scannedFiles: Int, audioTracksFound: Int) -> Unit
    ): List<AudioTrack> = withContext(usbDispatcher) {
        val vol = activeVolume ?: return@withContext emptyList()
        val root = synchronized(ioLock) { mountedFs?.rootDirectory } ?: return@withContext emptyList()

        val found = ArrayList<AudioTrack>(256)
        var scannedCount = 0
        // Time-throttled: every progress event updates storageStatus, which rebuilds the visualizer
        // UI state and recomposes the stage. Per-25-files events meant thousands of recompositions
        // while indexing a large drive.
        var lastProgressNs = 0L

        val stack = ArrayDeque<Pair<UsbFile, String>>()
        stack.addLast(root to "")

        while (stack.isNotEmpty() && scannedCount < MAX_SCANNED_ENTRIES && found.size < MAX_AUDIO_TRACKS) {
            // Abort immediately if the owning job was cancelled (unplug / source switch). This scan
            // occupies the single USB I/O thread, so unmount()/mountDevice() can only run after it exits.
            coroutineContext.ensureActive()
            // Abort immediately if USB was unplugged mid-scan
            if (activeVolume !== vol) break

            val (dir, dirPath) = stack.removeFirst()
            val depth = dirPath.count { it == '/' }
            if (depth > MAX_SCAN_DEPTH) continue

            val children = synchronized(ioLock) {
                runCatching { dir.listFiles() }.getOrNull()
            } ?: continue

            for (child in children) {
                if (activeVolume !== vol) break
                if (scannedCount >= MAX_SCANNED_ENTRIES || found.size >= MAX_AUDIO_TRACKS) break
                val name = runCatching { child.name }.getOrNull() ?: continue
                if (name.startsWith(".") || name.startsWith("._")) continue

                val isDir = runCatching { child.isDirectory }.getOrNull() ?: continue
                if (isDir) {
                    if (name.lowercase(Locale.US) !in IGNORED_DIRS) {
                        val nextPath = if (dirPath.isEmpty()) "/$name" else "$dirPath/$name"
                        stack.addLast(child to nextPath)
                    }
                } else {
                    scannedCount++
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                    val mime = AUDIO_EXTENSIONS[ext]
                    if (mime != null) {
                        val relPath = if (dirPath.isEmpty()) "/$name" else "$dirPath/$name"
                        val track = buildTrackFromUsbPath(vol.volumeId, relPath, name, mime)
                        // .m4a is AAC or ALAC: read the codec from the file, once per file (the
                        // previous scan's result comes from the track cache)
                        val codec = if (mime in Mp4AudioCodecSniffer.CONTAINER_MIME_TYPES) {
                            knownCodecs[track.id] ?: sniffMp4Codec(child)
                        } else null
                        found.add(if (codec != null) track.copy(mimeType = codec) else track)
                    }
                    if (scannedCount % 25 == 0) {
                        val now = System.nanoTime()
                        if (now - lastProgressNs >= PROGRESS_INTERVAL_NS) {
                            lastProgressNs = now
                            onProgress(scannedCount, found.size)
                        }
                    }
                }
            }
        }

        if (scannedCount >= MAX_SCANNED_ENTRIES || found.size >= MAX_AUDIO_TRACKS) {
            Log.w(TAG, "USB scan stopped at safety limit: entries=$scannedCount tracks=${found.size}")
        }
        found.sortWith(TrackPathOrder)
        onProgress(scannedCount, found.size)
        found
    }

    /**
     * Opens a seekable, thread-safe random-access handle for `tao-usb://<volumeId>/<encodedPath>`.
     */
    @Throws(IOException::class)
    fun openRandomAccessHandle(uri: Uri): UsbRandomAccessHandle {
        val requestedVolume = uri.host.orEmpty()
        val relPath = uri.path.orEmpty()

        var boundVolume: MountedUsbVolume? = null
        val file = synchronized(ioLock) {
            val vol = activeVolume
            val fs = mountedFs
            if (vol == null || fs == null || (requestedVolume.isNotEmpty() && vol.volumeId != requestedVolume)) {
                throw IOException("USB storage disconnected or volume id mismatch")
            }
            boundVolume = vol
            val found = try {
                fs.rootDirectory.search(relPath.trimStart('/'))
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                // libaums may throw unchecked exceptions on a corrupted FAT; callers expect IOException
                throw IOException("USB file lookup failed: $relPath", e)
            } catch (e: LinkageError) {
                throw usbNativeFailure(e)
            }
            found ?: throw IOException("Audio file not found on USB: $relPath")
        }

        // Bound to the exact mount instance it was opened on (identity, not volumeId): a quick
        // replug of the same drive yields the same volumeId but a new libaums FileSystem, and the
        // old UsbFile must not keep reading through the closed device.
        val mount = boundVolume
        return SerializedUsbFileHandle(file, ioLock) { activeVolume === mount }
    }

    /** [Mp4AudioCodecSniffer] over a USB file: a few small reads, null on any failure. */
    private fun sniffMp4Codec(file: UsbFile): String? = synchronized(ioLock) {
        try {
            val length = file.length
            Mp4AudioCodecSniffer.sniff(length) { position, buffer, offset, count ->
                val chunk = ByteBuffer.allocate(minOf(count.toLong(), length - position).toInt().coerceAtLeast(0))
                if (chunk.capacity() == 0) return@sniff -1
                file.read(position, chunk)
                chunk.flip()
                val n = chunk.remaining()
                chunk.get(buffer, offset, n)
                if (n > 0) n else -1
            }
        } catch (e: Exception) {
            null
        } catch (e: LinkageError) {
            null
        }
    }

    private fun buildTrackFromUsbPath(
        volumeId: String,
        relativePath: String,
        fileName: String,
        mimeType: String
    ): AudioTrack {
        val baseName = fileName.substringBeforeLast('.')
        // Clean common "01 - Artist - Title" or "Artist - Title" naming conventions
        val parts = baseName.split(" - ").map { it.trim() }.filter { it.isNotEmpty() }
        val artist: String
        val title: String
        when {
            parts.size >= 3 -> {
                artist = parts[1]
                title = parts.drop(2).joinToString(" - ")
            }
            parts.size == 2 -> {
                artist = parts[0]
                title = parts[1]
            }
            else -> {
                val parentFolder = relativePath.trimStart('/').substringBeforeLast('/', "")
                    .substringAfterLast('/', "")
                // Blank: shown as the localized "unknown artist" (AudioTrack.displayArtist)
                artist = parentFolder
                title = baseName
            }
        }
        val album = relativePath.trimStart('/').substringBeforeLast('/', "")
            .substringAfterLast('/', "")

        val encodedPath = relativePath.split('/').joinToString("/") { Uri.encode(it) }
        val uri = "$USB_URI_SCHEME://$volumeId$encodedPath"

        // Derive deterministic rich accent pair from path hash so every folder/track has distinct album mood
        val hash = stableHash("$volumeId:$relativePath")
        val paletteIdx = (hash.take(4).toInt(16)) % USB_TRACK_ACCENTS.size
        val (accent, secondary) = USB_TRACK_ACCENTS[paletteIdx]

        return AudioTrack(
            id = "usb_$hash",
            volumeId = volumeId,
            sourceType = StorageSourceType.USB_HOST,
            relativePath = relativePath,
            uri = uri,
            title = title,
            artist = artist,
            album = album,
            genre = guessGenreFromPath(relativePath),
            durationMs = 0L,
            mimeType = mimeType,
            accentColorHex = accent,
            secondaryColorHex = secondary
        )
    }

    private fun guessGenreFromPath(path: String): String? {
        val lower = path.lowercase(Locale.US)
        return when {
            lower.contains("jazz") || lower.contains("爵士") -> "Jazz"
            lower.contains("classic") || lower.contains("古典") || lower.contains("piano") -> "Classical"
            lower.contains("rock") || lower.contains("摇滚") -> "Rock"
            lower.contains("edm") || lower.contains("elec") || lower.contains("电音") || lower.contains("dj") -> "Electronic"
            lower.contains("pop") || lower.contains("流行") -> "Pop"
            else -> null
        }
    }

    // Volume and track ids are database keys (resume points, play history, analysis): the shared
    // hash is checked against the former MessageDigest code in StableIdsJvmTest.
    private fun stableHash(input: String): String = StableIds.hash16(input)

    private val USB_TRACK_ACCENTS = listOf(
        0xFF00D2FFL to 0xFF6D28D9L,
        0xFFFF2E93L to 0xFF2563EBL,
        0xFFFF9F1CL to 0xFF00BBF9L,
        0xFF00F5D4L to 0xFF8338ECL,
        0xFFE040FBL to 0xFFFF6D00L,
        0xFF38BDF8L to 0xFF0F766EL
    )
}

private class SerializedUsbFileHandle(
    private val usbFile: UsbFile,
    private val ioLock: Any,
    private val isStillMounted: () -> Boolean
) : UsbRandomAccessHandle {

    override val length: Long = synchronized(ioLock) {
        try {
            usbFile.length
        } catch (e: Exception) {
            throw IOException("Could not read USB file length", e)
        }
    }

    @Volatile
    private var closed = false
    private val chunkBuffer = ByteBuffer.allocate(64 * 1024)

    override fun readAt(fileOffset: Long, destination: ByteArray, destOffset: Int, length: Int): Int {
        if (closed || !isStillMounted()) throw IOException("USB stream closed or device removed")
        if (fileOffset >= this.length) return -1

        val toRead = minOf(length.toLong(), this.length - fileOffset, chunkBuffer.capacity().toLong()).toInt()
        if (toRead <= 0) return -1

        synchronized(ioLock) {
            if (closed || !isStillMounted()) throw IOException("USB device disconnected")
            chunkBuffer.clear()
            chunkBuffer.limit(toRead)
            try {
                usbFile.read(fileOffset, chunkBuffer)
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                // Normalize libaums unchecked failures (unplug mid-transfer, corrupt cluster chain) so
                // ExoPlayer / MediaMetadataRetriever treat them as I/O errors instead of crashing.
                throw IOException("USB read failed: ${e.message ?: e.javaClass.simpleName}", e)
            } catch (e: LinkageError) {
                throw usbNativeFailure(e)
            }
            val bytesRead = chunkBuffer.position()
            if (bytesRead <= 0) return -1
            System.arraycopy(chunkBuffer.array(), 0, destination, destOffset, bytesRead)
            return bytesRead
        }
    }

    override fun close() {
        closed = true
    }
}
