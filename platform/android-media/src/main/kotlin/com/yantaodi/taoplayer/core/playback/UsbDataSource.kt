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

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.yantaodi.taoplayer.core.storage.TaoStorageCoordinator
import com.yantaodi.taoplayer.core.storage.UsbRandomAccessHandle
import java.io.Closeable
import java.io.IOException
import kotlin.math.min

/**
 * Pure-JVM 64 KB read-ahead block buffer over [UsbRandomAccessHandle].
 * Shields USB Mass Storage bulk transfers from Media3's frequent small metadata/container probes
 * while remaining fully unit-testable without Android framework mocks.
 */
internal class UsbBufferedReader(
    private val handle: UsbRandomAccessHandle,
    startPosition: Long,
    requestedLength: Long,
    readAheadBytes: Int = DEFAULT_READ_AHEAD_BYTES
) : Closeable {

    companion object {
        const val DEFAULT_READ_AHEAD_BYTES = 64 * 1024
    }

    val totalLength: Long = handle.length
    var filePosition: Long = startPosition
        private set
    var bytesRemaining: Long = run {
        require(startPosition in 0L..totalLength) {
            "Start position $startPosition out of range 0..$totalLength"
        }
        val available = totalLength - startPosition
        if (requestedLength >= 0L) min(requestedLength, available) else available
    }
        private set

    private val readAheadBuffer = ByteArray(readAheadBytes)
    private var bufStartOffset: Long = -1L
    private var bufValidBytes: Int = 0
    private var closed = false

    @Throws(IOException::class)
    fun read(destination: ByteArray, destOffset: Int, length: Int): Int {
        if (closed) throw IOException("USB buffered reader closed")
        if (length == 0) return 0
        if (bytesRemaining <= 0L) return -1

        val maxRead = min(length.toLong(), bytesRemaining).toInt()
        if (maxRead <= 0) return -1

        // Refill read-ahead buffer on cache miss
        if (bufStartOffset < 0L ||
            filePosition < bufStartOffset ||
            filePosition >= bufStartOffset + bufValidBytes
        ) {
            val readCount = handle.readAt(filePosition, readAheadBuffer, 0, readAheadBuffer.size)
            if (readCount <= 0) {
                bytesRemaining = 0L
                return -1
            }
            bufStartOffset = filePosition
            bufValidBytes = readCount
        }

        val inBufOffset = (filePosition - bufStartOffset).toInt()
        val availableInBuf = bufValidBytes - inBufOffset
        val toCopy = min(maxRead, availableInBuf)

        System.arraycopy(readAheadBuffer, inBufOffset, destination, destOffset, toCopy)
        filePosition += toCopy
        bytesRemaining -= toCopy
        return toCopy
    }

    override fun close() {
        if (!closed) {
            closed = true
            bufStartOffset = -1L
            bufValidBytes = 0
            bytesRemaining = 0L
            handle.close()
        }
    }
}

/**
 * Media3 [BaseDataSource] reading `tao-usb://` audio streams via [TaoStorageCoordinator] (`libaums` FAT32).
 */
@OptIn(UnstableApi::class)
class UsbDataSource(
    private val storageCoordinator: TaoStorageCoordinator
) : BaseDataSource(/* isNetwork = */ false) {

    private var currentUri: Uri? = null
    private var reader: UsbBufferedReader? = null
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        currentUri = dataSpec.uri
        val usbHandle = storageCoordinator.openUsbReadHandle(dataSpec.uri)
        if (dataSpec.position > usbHandle.length) {
            runCatching { usbHandle.close() }
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }

        val requested = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else -1L
        val buffered = UsbBufferedReader(usbHandle, dataSpec.position, requested)
        reader = buffered
        opened = true
        transferStarted(dataSpec)
        return buffered.bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val activeReader = reader ?: throw IOException("USB data source not open")
        val bytesRead = activeReader.read(buffer, offset, length)
        if (bytesRead == -1) return C.RESULT_END_OF_INPUT
        bytesTransferred(bytesRead)
        return bytesRead
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        try {
            reader?.close()
        } finally {
            reader = null
            currentUri = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
