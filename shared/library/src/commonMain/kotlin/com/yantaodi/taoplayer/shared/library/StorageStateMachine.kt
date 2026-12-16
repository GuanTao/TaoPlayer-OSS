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

package com.yantaodi.taoplayer.shared.library

import com.yantaodi.taoplayer.core.model.ModelText
import com.yantaodi.taoplayer.core.model.StorageConnectionState
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.StorageStatus
import kotlin.concurrent.Volatile

/**
 * Explicit events driving [StorageStateMachine] transitions.
 */
sealed interface StorageEvent {
    data class UsbAttached(val deviceName: String) : StorageEvent
    data class UsbPermissionRequested(val deviceName: String) : StorageEvent
    data class UsbPermissionDenied(val deviceName: String) : StorageEvent
    data class UsbMounting(val deviceName: String) : StorageEvent
    data class UsbMounted(
        val volumeId: String,
        val volumeLabel: String,
        val fileSystem: String,
        val cachedTrackCount: Int
    ) : StorageEvent

    data class UsbUnsupportedFs(
        val deviceName: String,
        val detectedReason: String
    ) : StorageEvent

    data class UsbIoError(val reason: String) : StorageEvent
    /** A user-requested USB probe found no drive: informational, the active source is unaffected. */
    data class UsbNotFound(val reason: String) : StorageEvent
    data class ScanProgress(val scannedCount: Int, val indexedTrackCount: Int) : StorageEvent
    /** Re-index of the already mounted USB volume (no remount). */
    data object UsbRescanStarted : StorageEvent
    data class ScanCompleted(val totalIndexedTracks: Int) : StorageEvent
    data object UsbDetached : StorageEvent
    data class LocalMediaLoaded(val trackCount: Int, val volumeLabel: String? = null) : StorageEvent
    data class DemoFallbackActivated(val demoTrackCount: Int, val reason: String? = null) : StorageEvent
    data object RecordBadFileSkipped : StorageEvent
}

/**
 * Pure deterministic Finite State Machine (FSM) for automotive storage lifecycle.
 * Prevents inconsistent boolean flag states across USB hot-plug, deep sleep wake, and scanning.
 */
object StorageStateMachine {

    private fun StorageStatus.isUsbScanInProgress(): Boolean =
        activeSource == StorageSourceType.USB_HOST && state == StorageConnectionState.READY_SCANNING

    /** Status texts; the Android storage coordinator replaces the English default with string resources. */
    @Volatile
    var strings: StorageStrings = StorageStrings.English

    fun reduce(current: StorageStatus, event: StorageEvent): StorageStatus = when (event) {
        is StorageEvent.UsbAttached -> current.copy(
            state = StorageConnectionState.MOUNTING,
            activeSource = StorageSourceType.USB_HOST,
            volumeLabel = event.deviceName.ifBlank { strings.usbDevice() },
            statusMessage = strings.usbHandshaking(),
            formatGuidance = null
        )

        is StorageEvent.UsbPermissionRequested -> current.copy(
            state = StorageConnectionState.PERMISSION_PENDING,
            activeSource = StorageSourceType.USB_HOST,
            volumeLabel = event.deviceName.ifBlank { strings.usbDevice() },
            statusMessage = strings.usbAllowPrompt(),
            formatGuidance = null
        )

        is StorageEvent.UsbPermissionDenied -> current.copy(
            state = StorageConnectionState.PERMISSION_PENDING,
            activeSource = StorageSourceType.USB_HOST,
            volumeLabel = event.deviceName.ifBlank { strings.usbDevice() },
            statusMessage = strings.usbPermissionDenied(),
            formatGuidance = null
        )

        is StorageEvent.UsbMounting -> current.copy(
            state = StorageConnectionState.MOUNTING,
            activeSource = StorageSourceType.USB_HOST,
            volumeLabel = event.deviceName.ifBlank { strings.usbDevice() },
            statusMessage = strings.usbMounting(),
            formatGuidance = null
        )

        is StorageEvent.UsbMounted -> StorageStatus(
            state = StorageConnectionState.READY_SCANNING,
            activeSource = StorageSourceType.USB_HOST,
            volumeId = event.volumeId,
            volumeLabel = event.volumeLabel.ifBlank { strings.usbDevice() },
            fileSystem = event.fileSystem,
            indexedTrackCount = event.cachedTrackCount,
            scannedFilesCount = 0,
            skippedBadFileCount = 0,
            statusMessage = if (event.cachedTrackCount > 0) {
                strings.usbLoadedFromCache(event.cachedTrackCount)
            } else {
                strings.usbMountedScanning(event.fileSystem)
            },
            formatGuidance = null
        )

        is StorageEvent.UsbUnsupportedFs -> current.copy(
            state = StorageConnectionState.ERROR_UNSUPPORTED_FS,
            activeSource = StorageSourceType.USB_HOST,
            volumeLabel = event.deviceName.ifBlank { strings.usbDevice() },
            fileSystem = "UNSUPPORTED",
            statusMessage = event.detectedReason,
            formatGuidance = strings.exfatGuidance()
        )

        is StorageEvent.UsbIoError -> current.copy(
            state = StorageConnectionState.ERROR_IO,
            statusMessage = event.reason,
            formatGuidance = null
        )

        // Not an I/O failure: keep the state of whatever source is active (e.g. demo / local keep
        // playing and must not be shown as a read error), only surface the message.
        is StorageEvent.UsbNotFound -> current.copy(
            statusMessage = event.reason,
            formatGuidance = null
        )

        // Only meaningful while USB is the active, mounted source; otherwise ignored
        StorageEvent.UsbRescanStarted -> if (
            current.activeSource == StorageSourceType.USB_HOST &&
            (current.state == StorageConnectionState.READY || current.state == StorageConnectionState.READY_SCANNING)
        ) {
            current.copy(
                state = StorageConnectionState.READY_SCANNING,
                statusMessage = strings.rescanning(),
                formatGuidance = null
            )
        } else {
            current
        }

        // Scan events are only meaningful while a USB scan is in progress. A late progress callback
        // from a scan that is being torn down must not resurrect READY_SCANNING over DETACHED /
        // local / demo: the detach fallback checks for DETACHED and would never run.
        is StorageEvent.ScanProgress -> if (current.isUsbScanInProgress()) {
            current.copy(
                state = StorageConnectionState.READY_SCANNING,
                scannedFilesCount = event.scannedCount,
                indexedTrackCount = event.indexedTrackCount,
                statusMessage = strings.indexing(event.indexedTrackCount)
            )
        } else {
            current
        }

        is StorageEvent.ScanCompleted -> if (current.isUsbScanInProgress()) {
            current.copy(
                state = StorageConnectionState.READY,
                indexedTrackCount = event.totalIndexedTracks,
                statusMessage = strings.usbReady(event.totalIndexedTracks)
            )
        } else {
            current
        }

        StorageEvent.UsbDetached -> StorageStatus(
            state = StorageConnectionState.DETACHED,
            activeSource = StorageSourceType.USB_HOST,
            volumeId = "",
            volumeLabel = strings.usbNotInserted(),
            fileSystem = "NONE",
            indexedTrackCount = 0,
            statusMessage = strings.usbDetached()
        )

        is StorageEvent.LocalMediaLoaded -> StorageStatus(
            state = StorageConnectionState.READY,
            activeSource = StorageSourceType.LOCAL_MEDIA_STORE,
            volumeId = "local_media_store",
            volumeLabel = event.volumeLabel ?: strings.localLibrary(),
            fileSystem = "MediaStore",
            indexedTrackCount = event.trackCount,
            statusMessage = strings.localReady(event.trackCount)
        )

        is StorageEvent.DemoFallbackActivated -> StorageStatus(
            state = StorageConnectionState.READY,
            activeSource = StorageSourceType.BUILT_IN_DEMO,
            volumeId = "built_in_demo",
            volumeLabel = ModelText.builtInLibrary,
            fileSystem = "DEMO",
            indexedTrackCount = event.demoTrackCount,
            statusMessage = event.reason ?: strings.demoDefault()
        )

        StorageEvent.RecordBadFileSkipped -> current.copy(
            skippedBadFileCount = current.skippedBadFileCount + 1
        )
    }
}
