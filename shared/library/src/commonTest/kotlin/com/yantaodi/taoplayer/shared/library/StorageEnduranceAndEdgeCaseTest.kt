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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import com.yantaodi.taoplayer.core.model.StorageConnectionState
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.StorageStatus

/**
 * Stress tests verifying the automotive storage FSM never wedges across rapid USB plug/unplug,
 * exFAT errors, permission denials, and corrupted track skips.
 */
class StorageEnduranceAndEdgeCaseTest {

    @Test
    fun rapidHotPlugUnplugCyclesAlwaysRecoverDeterministically() {
        var status = StorageStatus()

        repeat(250) { cycle ->
            status = StorageStateMachine.reduce(status, StorageEvent.UsbAttached("Drive #$cycle"))
            status = StorageStateMachine.reduce(status, StorageEvent.UsbMounting("Drive #$cycle"))
            status = StorageStateMachine.reduce(
                status,
                StorageEvent.UsbMounted("vol_$cycle", "Drive #$cycle", "FAT32", cachedTrackCount = 12)
            )
            assertEquals(StorageConnectionState.READY_SCANNING, status.state)
            assertEquals(StorageSourceType.USB_HOST, status.activeSource)

            // Sudden physical pull mid-scan
            status = StorageStateMachine.reduce(status, StorageEvent.UsbDetached)
            assertEquals(StorageConnectionState.DETACHED, status.state)
            assertEquals(0, status.indexedTrackCount)

            // Graceful fallback to Demo or Local
            status = StorageStateMachine.reduce(status, StorageEvent.DemoFallbackActivated(4, "USB 已移除"))
            assertEquals(StorageConnectionState.READY, status.state)
            assertEquals(StorageSourceType.BUILT_IN_DEMO, status.activeSource)
        }
    }

    @Test
    fun exFatGuidanceAppearsOnUnsupportedFsAndClearsAfterRecovery() {
        var status = StorageStatus()
        status = StorageStateMachine.reduce(
            status,
            StorageEvent.UsbUnsupportedFs("SanDisk 256G", "检测到 exFAT 分区")
        )

        assertEquals(StorageConnectionState.ERROR_UNSUPPORTED_FS, status.state)
        assertNotNull(status.formatGuidance)

        // Switching to Local MediaStore clears exFAT warning cleanly
        status = StorageStateMachine.reduce(status, StorageEvent.LocalMediaLoaded(trackCount = 42))
        assertEquals(StorageConnectionState.READY, status.state)
        assertEquals(StorageSourceType.LOCAL_MEDIA_STORE, status.activeSource)
        assertEquals(42, status.indexedTrackCount)
        assertNull(status.formatGuidance)
    }

    @Test
    fun skippedBadFilesCountResetsOnNewVolumeMount() {
        var status = StorageStatus()
        status = StorageStateMachine.reduce(
            status,
            StorageEvent.UsbMounted("vol_a", "USB A", "FAT32", 10)
        )
        repeat(3) {
            status = StorageStateMachine.reduce(status, StorageEvent.RecordBadFileSkipped)
        }
        assertEquals(3, status.skippedBadFileCount)

        // Mounting a new drive resets bad-file counter
        status = StorageStateMachine.reduce(
            status,
            StorageEvent.UsbMounted("vol_b", "USB B", "FAT32", 25)
        )
        assertEquals(0, status.skippedBadFileCount)
    }
}
