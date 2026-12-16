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

package com.yantaodi.taoplayer.shared.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.StorageSourceType

class PlaybackPolicyTest {

    // Values of PlaybackException constants (kept literal: the policy must not depend on Media3 classes)
    private val ioUnspecified = 2000
    private val ioFileNotFound = 2005
    private val parsingMalformed = 3001
    private val decodingFailed = 4003

    private fun track(id: String, volume: String = "vol") = AudioTrack(
        id = id,
        volumeId = volume,
        sourceType = StorageSourceType.USB_HOST,
        relativePath = "/$id.mp3",
        uri = "tao-usb://$volume/$id.mp3",
        title = id,
        artist = "a",
        album = "b",
        genre = null,
        durationMs = 0L
    )

    // ---- decidePlaybackErrorAction

    /** Regression guard: a read error after unplug must never blacklist / skip the file. */
    @Test
    fun usbTrackWithDriveGone_pausesForAnyErrorCode() {
        listOf(ioUnspecified, ioFileNotFound, parsingMalformed, decodingFailed).forEach { code ->
            assertEquals(
                PlaybackErrorAction.PAUSE_FOR_USB_LOSS,
                decidePlaybackErrorAction(isUsbTrack = true, usbGone = true, errorCode = code)
            )
        }
    }

    /** Detach broadcast not landed yet: decide after the grace period instead of skipping now. */
    @Test
    fun usbTrackIoErrorWhileStillEnumerated_rechecksLater() {
        assertEquals(
            PlaybackErrorAction.RECHECK_LATER,
            decidePlaybackErrorAction(isUsbTrack = true, usbGone = false, errorCode = ioUnspecified)
        )
        assertEquals(
            PlaybackErrorAction.RECHECK_LATER,
            decidePlaybackErrorAction(isUsbTrack = true, usbGone = false, errorCode = ioFileNotFound)
        )
    }

    @Test
    fun usbTrackDecoderOrParserError_skipsImmediately() {
        assertEquals(
            PlaybackErrorAction.SKIP,
            decidePlaybackErrorAction(isUsbTrack = true, usbGone = false, errorCode = decodingFailed)
        )
        assertEquals(
            PlaybackErrorAction.SKIP,
            decidePlaybackErrorAction(isUsbTrack = true, usbGone = false, errorCode = parsingMalformed)
        )
    }

    @Test
    fun nonUsbTrack_alwaysSkips() {
        assertEquals(
            PlaybackErrorAction.SKIP,
            decidePlaybackErrorAction(isUsbTrack = false, usbGone = false, errorCode = ioFileNotFound)
        )
        // usbGone is irrelevant for local / demo tracks
        assertEquals(
            PlaybackErrorAction.SKIP,
            decidePlaybackErrorAction(isUsbTrack = false, usbGone = true, errorCode = ioUnspecified)
        )
    }

    // ---- isSameTrackList

    @Test
    fun sameIdsSameOrderSameVolume_isSame() {
        val current = listOf(track("a"), track("b"))
        // Different instances with equal ids still count as the same queue
        assertTrue(isSameTrackList(listOf(track("a"), track("b")), current, loadedVolumeId = "vol"))
    }

    @Test
    fun reorderedOrResizedOrOtherVolume_isNotSame() {
        val current = listOf(track("a"), track("b"))
        assertFalse(isSameTrackList(listOf(track("b"), track("a")), current, "vol"))
        assertFalse(isSameTrackList(listOf(track("a")), current, "vol"))
        assertFalse(isSameTrackList(listOf(track("a"), track("b"), track("c")), current, "vol"))
        assertFalse(isSameTrackList(listOf(track("a", "other"), track("b", "other")), current, "vol"))
    }

    @Test
    fun emptyIncomingAgainstEmptyQueue_requiresNullVolume() {
        assertTrue(isSameTrackList(emptyList(), emptyList(), loadedVolumeId = null))
        assertFalse(isSameTrackList(emptyList(), emptyList(), loadedVolumeId = "vol"))
    }

    // ---- resolvePlayerIndex

    @Test
    fun guessMatches_returnsGuessWithoutScanning() {
        val ids = listOf("a", "b", "c")
        var lookups = 0
        val idx = resolvePlayerIndex("b", guess = 1, count = ids.size) { i -> lookups++; ids[i] }
        assertEquals(1, idx)
        assertEquals(1, lookups)
    }

    /** A controller inserted an item in front: the queue index is stale, the scan finds the item. */
    @Test
    fun staleGuessAfterPlaylistEdit_fallsBackToScan() {
        val playerIds = listOf("inserted", "a", "b", "c")
        assertEquals(2, resolvePlayerIndex("b", guess = 1, count = playerIds.size) { playerIds[it] })
    }

    @Test
    fun guessOutOfRangeOrMissingTrack_isHandled() {
        val playerIds = listOf("a", "b")
        assertEquals(1, resolvePlayerIndex("b", guess = 7, count = playerIds.size) { playerIds[it] })
        assertEquals(0, resolvePlayerIndex("a", guess = -1, count = playerIds.size) { playerIds[it] })
        assertEquals(-1, resolvePlayerIndex("gone", guess = 0, count = playerIds.size) { playerIds[it] })
        assertEquals(-1, resolvePlayerIndex("a", guess = 0, count = 0) { error("no items") })
    }

    /** MA-1: a drive already plugged in at startup is indexed but must not start playing. */
    @Test
    fun usbLibraryAtStartup_doesNotAutoplay() {
        assertFalse(shouldAutoPlayNewLibrary(wasPlaying = false, isUsb = true, autoplayAllowed = false))
    }

    @Test
    fun usbLibraryFromUserAction_autoplays() {
        assertTrue(shouldAutoPlayNewLibrary(wasPlaying = false, isUsb = true, autoplayAllowed = true))
    }

    @Test
    fun keepsPlayingAcrossSourceSwitch_andNeverStartsLocalOrDemoOnItsOwn() {
        assertTrue(shouldAutoPlayNewLibrary(wasPlaying = true, isUsb = false, autoplayAllowed = false))
        assertFalse(shouldAutoPlayNewLibrary(wasPlaying = false, isUsb = false, autoplayAllowed = true))
    }

    @Test
    fun startupHoldWaitsForTheRestoredSource_untilItsLibraryIsApplied() {
        val local = StorageSourceType.LOCAL_MEDIA_STORE
        val usb = StorageSourceType.USB_HOST
        // Still restoring (scan / mount in progress)
        assertEquals(usb, resolveStartupRestoreTarget(pending = usb, publishedSource = null, seedAwaitingLibrary = true))
        assertEquals(local, resolveStartupRestoreTarget(pending = local, publishedSource = null, seedAwaitingLibrary = true))
        // Local scan done and published, but the runtime still shows the demo seed: a cold-start
        // voice search must still wait for it (found on Android 10: applied ~3 s after publish)
        assertEquals(local, resolveStartupRestoreTarget(pending = null, publishedSource = local, seedAwaitingLibrary = true))
        // Applied: nothing to wait for
        assertEquals(null, resolveStartupRestoreTarget(pending = null, publishedSource = local, seedAwaitingLibrary = false))
        // Nothing published yet and nothing restoring (no permission): play the demo seed now
        assertEquals(null, resolveStartupRestoreTarget(pending = null, publishedSource = null, seedAwaitingLibrary = true))
    }
}
