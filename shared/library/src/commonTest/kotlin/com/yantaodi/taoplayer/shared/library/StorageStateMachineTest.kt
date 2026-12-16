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

class StorageStateMachineTest {

    @Test
    fun `happy path transitions from detached through permission mount scan to ready`() {
        var state = StorageStatus(state = StorageConnectionState.DETACHED)

        state = StorageStateMachine.reduce(state, StorageEvent.UsbAttached("SanDisk 64G"))
        assertEquals(StorageConnectionState.MOUNTING, state.state)

        state = StorageStateMachine.reduce(state, StorageEvent.UsbPermissionRequested("SanDisk 64G"))
        assertEquals(StorageConnectionState.PERMISSION_PENDING, state.state)

        state = StorageStateMachine.reduce(
            state,
            StorageEvent.UsbMounted(
                volumeId = "usb_1234",
                volumeLabel = "CAR_MUSIC",
                fileSystem = "FAT32",
                cachedTrackCount = 120
            )
        )
        assertEquals(StorageConnectionState.READY_SCANNING, state.state)
        assertEquals(120, state.indexedTrackCount)
        assertEquals(StorageSourceType.USB_HOST, state.activeSource)

        state = StorageStateMachine.reduce(state, StorageEvent.ScanProgress(200, 145))
        assertEquals(145, state.indexedTrackCount)

        state = StorageStateMachine.reduce(state, StorageEvent.ScanCompleted(150))
        assertEquals(StorageConnectionState.READY, state.state)
        assertEquals(150, state.indexedTrackCount)
    }

    @Test
    fun `unsupported exFAT partition provides clear guidance and clears on valid FAT32`() {
        var state = StorageStatus(state = StorageConnectionState.DETACHED)
        state = StorageStateMachine.reduce(
            state,
            StorageEvent.UsbUnsupportedFs("Samsung 128G", "未找到可读 FAT32 分区")
        )
        assertEquals(StorageConnectionState.ERROR_UNSUPPORTED_FS, state.state)
        assertNotNull(state.formatGuidance)

        state = StorageStateMachine.reduce(
            state,
            StorageEvent.UsbMounted("usb_5678", "MUSIC_FAT32", "FAT32", 0)
        )
        assertEquals(StorageConnectionState.READY_SCANNING, state.state)
        assertNull(state.formatGuidance)
    }

    @Test
    fun `sudden detach during scanning safely resets to detached`() {
        var state = StorageStateMachine.reduce(
            StorageStatus(),
            StorageEvent.UsbMounted("usb_99", "ROADTRIP", "FAT32", 10)
        )
        assertEquals(StorageConnectionState.READY_SCANNING, state.state)

        state = StorageStateMachine.reduce(state, StorageEvent.UsbDetached)
        assertEquals(StorageConnectionState.DETACHED, state.state)
        assertEquals(0, state.indexedTrackCount)
    }
}

class StorageStateMachineScanGuardTest {

    private fun scanning() = StorageStateMachine.reduce(
        StorageStatus(),
        StorageEvent.UsbMounted(volumeId = "usb_1", volumeLabel = "CAR", fileSystem = "FAT32", cachedTrackCount = 0)
    )

    @Test
    fun scanProgressAppliesWhileUsbScanIsRunning() {
        val s = StorageStateMachine.reduce(scanning(), StorageEvent.ScanProgress(50, 10))
        assertEquals(StorageConnectionState.READY_SCANNING, s.state)
        assertEquals(10, s.indexedTrackCount)
    }

    /** Regression: a late progress callback resurrected READY_SCANNING and blocked the detach fallback. */
    @Test
    fun lateScanProgressAfterDetachIsIgnored() {
        val detached = StorageStateMachine.reduce(scanning(), StorageEvent.UsbDetached)
        val s = StorageStateMachine.reduce(detached, StorageEvent.ScanProgress(75, 20))
        assertEquals(StorageConnectionState.DETACHED, s.state)
        assertEquals(detached, s)
    }

    @Test
    fun lateScanCompletedAfterSwitchingToDemoIsIgnored() {
        val demo = StorageStateMachine.reduce(scanning(), StorageEvent.DemoFallbackActivated(4))
        val s = StorageStateMachine.reduce(demo, StorageEvent.ScanCompleted(999))
        assertEquals(StorageSourceType.BUILT_IN_DEMO, s.activeSource)
        assertEquals(4, s.indexedTrackCount)
    }

    @Test
    fun scanCompletedMovesToReady() {
        val s = StorageStateMachine.reduce(scanning(), StorageEvent.ScanCompleted(42))
        assertEquals(StorageConnectionState.READY, s.state)
        assertEquals(42, s.indexedTrackCount)
    }

    @Test
    fun `rescan of a ready usb volume re-enters scanning and keeps counters then completes`() {
        val ready = StorageStatus(
            state = StorageConnectionState.READY,
            activeSource = StorageSourceType.USB_HOST,
            volumeId = "usb_1",
            indexedTrackCount = 150,
            skippedBadFileCount = 2
        )
        val rescanning = StorageStateMachine.reduce(ready, StorageEvent.UsbRescanStarted)
        assertEquals(StorageConnectionState.READY_SCANNING, rescanning.state)
        assertEquals(150, rescanning.indexedTrackCount)
        assertEquals(2, rescanning.skippedBadFileCount)
        assertEquals("usb_1", rescanning.volumeId)

        // Progress / completion are accepted again (they are ignored outside a USB scan)
        val progressed = StorageStateMachine.reduce(rescanning, StorageEvent.ScanProgress(50, 20))
        assertEquals(20, progressed.indexedTrackCount)
        val done = StorageStateMachine.reduce(progressed, StorageEvent.ScanCompleted(151))
        assertEquals(StorageConnectionState.READY, done.state)
        assertEquals(151, done.indexedTrackCount)
    }

    @Test
    fun `rescan is ignored when usb is not the active ready source`() {
        val local = StorageStatus(state = StorageConnectionState.READY, activeSource = StorageSourceType.LOCAL_MEDIA_STORE)
        assertEquals(local, StorageStateMachine.reduce(local, StorageEvent.UsbRescanStarted))

        val detached = StorageStatus(state = StorageConnectionState.DETACHED, activeSource = StorageSourceType.USB_HOST)
        assertEquals(detached, StorageStateMachine.reduce(detached, StorageEvent.UsbRescanStarted))

        val ioError = StorageStatus(state = StorageConnectionState.ERROR_IO, activeSource = StorageSourceType.USB_HOST)
        assertEquals(ioError, StorageStateMachine.reduce(ioError, StorageEvent.UsbRescanStarted))
    }

    @Test
    fun `usb not found keeps the active source state and only updates the message`() {
        val demo = StorageStatus(state = StorageConnectionState.READY, activeSource = StorageSourceType.BUILT_IN_DEMO)
        val after = StorageStateMachine.reduce(demo, StorageEvent.UsbNotFound("未检测到已连接的 USB 存储设备"))
        assertEquals(StorageConnectionState.READY, after.state)
        assertEquals(StorageSourceType.BUILT_IN_DEMO, after.activeSource)
        assertEquals("未检测到已连接的 USB 存储设备", after.statusMessage)
    }
}
