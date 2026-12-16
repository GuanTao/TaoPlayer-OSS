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

import com.yantaodi.taoplayer.core.model.AudioTrack
import com.yantaodi.taoplayer.core.model.PlayContext
import com.yantaodi.taoplayer.core.model.PlaybackRepeatMode
import com.yantaodi.taoplayer.core.model.StorageConnectionState
import com.yantaodi.taoplayer.core.model.StorageSourceType
import com.yantaodi.taoplayer.core.model.StorageStatus
import com.yantaodi.taoplayer.core.model.VolumeResumePoint
import com.yantaodi.taoplayer.shared.library.PlaybackLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Engine whose items are the track ids; events fire synchronously, like Media3 on its thread. */
private class FakeEngine : QueueEngine<String> {
    private val listeners = mutableListOf<PlaybackEngine.Listener>()
    var items: List<String> = emptyList()
    override var isPlaying = false
    override var playWhenReady = false
    override var state = PlaybackEngine.State.IDLE
    override var positionMs = 0L
    override val durationMs: Long? = null
    override val bufferedPositionMs = 0L
    override var currentIndex = 0
    override val currentMediaId: String? get() = items.getOrNull(currentIndex)
    override val itemCount: Int get() = items.size
    override fun mediaIdAt(index: Int) = items[index]
    override val hasNext: Boolean get() = currentIndex < items.size - 1
    override val hasPrevious: Boolean get() = currentIndex > 0
    override var hasError = false
    override var shuffleEnabled = false
    override var repeatMode = PlaybackRepeatMode.ALL

    override fun itemFor(track: AudioTrack) = track.id

    override fun setItems(items: List<String>, startIndex: Int, startPositionMs: Long) {
        val before = currentMediaId
        this.items = items
        currentIndex = startIndex
        positionMs = startPositionMs
        hasError = false
        listeners.forEach { it.onPlaylistChanged() }
        if (currentMediaId != before) {
            listeners.forEach { it.onItemTransition(currentMediaId, PlaybackEngine.Transition.PLAYLIST_CHANGED) }
        }
    }

    override fun play() {
        if (!playWhenReady) {
            playWhenReady = true
            listeners.toList().forEach { it.onPlayWhenReadyChanged(true) }
        }
        updatePlaying()
    }

    override fun pause() {
        if (playWhenReady) {
            playWhenReady = false
            listeners.toList().forEach { it.onPlayWhenReadyChanged(false) }
        }
        updatePlaying()
    }

    override fun prepare() {
        if (items.isNotEmpty()) {
            hasError = false
            state = PlaybackEngine.State.READY
        }
        updatePlaying()
    }

    override fun seekTo(positionMs: Long) {
        this.positionMs = positionMs
    }

    override fun seekTo(index: Int, positionMs: Long) {
        val moved = index != currentIndex
        currentIndex = index
        this.positionMs = positionMs
        if (moved) listeners.forEach { it.onItemTransition(currentMediaId, PlaybackEngine.Transition.SEEK) }
    }

    override fun seekToNext() = seekTo(currentIndex + 1, 0L)
    override fun seekToPrevious() = seekTo(currentIndex - 1, 0L)

    override fun playOrderEdgeIndex(first: Boolean): Int? =
        if (items.isEmpty()) null else if (first) 0 else items.size - 1

    override fun addListener(listener: PlaybackEngine.Listener) {
        listeners += listener
    }

    fun fail(code: Int) {
        hasError = true
        state = PlaybackEngine.State.IDLE
        updatePlaying()
        listeners.forEach { it.onError(PlaybackEngine.Error(code, "ERROR_$code")) }
    }

    private fun updatePlaying() {
        val playing = playWhenReady && state == PlaybackEngine.State.READY
        if (playing != isPlaying) {
            isPlaying = playing
            listeners.forEach { it.onIsPlayingChanged(playing) }
        }
    }
}

private class FakeLibrary : PlaybackLibrary {
    override val storageStatus = MutableStateFlow(StorageStatus())
    override val libraryTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    override val activeResumePoint = MutableStateFlow<VolumeResumePoint?>(null)
    override val libraryAutoplayAllowed = MutableStateFlow(false)
    override val startupRestorePending = MutableStateFlow<StorageSourceType?>(null)
    val saved = mutableListOf<VolumeResumePoint>()
    var badFiles = 0
    var usbConnected = true

    override fun saveVolumeResumePoint(volumeId: String, trackId: String, positionMs: Long, context: PlayContext) {
        saved += VolumeResumePoint(volumeId, trackId, positionMs, context = context)
    }

    override fun recordBadFileSkipped() {
        badFiles++
    }

    override fun isMountedUsbDeviceConnected() = usbConnected
}

private object Strings : PlaybackStrings {
    override val startupPlayHeld = "held"
    override val autoplayCancelled = "cancelled"
    override val usbRemoved = "usb removed"
    override val usbLost = "usb lost"
    override fun decodeSkipped(errorCodeName: String) = "skipped $errorCodeName"
}

private fun track(id: String, source: StorageSourceType, title: String = "Song $id") = AudioTrack(
    id = id, volumeId = source.name, sourceType = source, relativePath = "/music/$id.flac",
    uri = "x://$id", title = title, artist = "Artist", album = "", genre = null, durationMs = 200_000
)

private val demo = listOf("d1", "d2").map { track(it, StorageSourceType.BUILT_IN_DEMO) }
private val usb = listOf("u1", "u2", "u3").map { track(it, StorageSourceType.USB_HOST) }
private val local = listOf("l1", "l2", "l3").map { track(it, StorageSourceType.LOCAL_MEDIA_STORE, title = "Local $it") }

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackControllerTest {

    private val engine = FakeEngine()
    private val library = FakeLibrary()
    private var nowMs = 0L

    private fun TestScope.controller(
        scope: CoroutineScope = backgroundScope,
        extensions: PlaybackExtensions = object : PlaybackExtensions {}
    ): PlaybackController<String> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return PlaybackController(
            engine, library, Strings, extensions, scope, { nowMs }, dispatcher
        ).also {
            it.start(demo) {}
            runCurrent()
        }
    }

    private fun TestScope.publish(tracks: List<AudioTrack>, resume: VolumeResumePoint? = null, autoplay: Boolean = false) {
        library.activeResumePoint.value = resume
        library.libraryAutoplayAllowed.value = autoplay
        library.libraryTracks.value = tracks
        runCurrent()
    }

    @Test
    fun seedIsLoadedPausedAtItsStart() = runTest {
        val c = controller()
        assertEquals(demo, c.librarySnapshot())
        assertEquals("d1", c.snapshot.value.currentTrack?.id)
        assertFalse(engine.isPlaying)
    }

    @Test
    fun usbLibraryRestoresItsResumePointWithoutAutoplay() = runTest {
        val c = controller()
        publish(usb, VolumeResumePoint("USB_HOST", "u2", 42_000))
        assertEquals(usb, c.librarySnapshot())
        assertEquals("u2", c.snapshot.value.currentTrack?.id)
        assertEquals(42_000, engine.positionMs)
        assertFalse(engine.isPlaying, "MA-1: a drive coming online must not start playback")
    }

    @Test
    fun playDuringTheStartupRestoreIsHeldThenHonoured() = runTest {
        library.startupRestorePending.value = StorageSourceType.USB_HOST
        val c = controller()
        c.play()
        assertFalse(engine.isPlaying, "the seed must not play while the drive restores")
        assertEquals("held", c.snapshot.value.errorMessage)

        library.startupRestorePending.value = null
        publish(usb, VolumeResumePoint("USB_HOST", "u3", 1_000))
        assertTrue(engine.isPlaying)
        assertEquals("u3", c.snapshot.value.currentTrack?.id)
        assertNull(c.snapshot.value.errorMessage, "the held notice goes once the held play starts")
    }

    @Test
    fun aSecondTapCancelsTheHeldPlay() = runTest {
        library.startupRestorePending.value = StorageSourceType.USB_HOST
        val c = controller()
        c.play()
        c.togglePlayPause()
        assertEquals("cancelled", c.snapshot.value.errorMessage)
        library.startupRestorePending.value = null
        publish(usb)
        assertFalse(engine.isPlaying)
    }

    @Test
    fun heldVoiceSearchIsMatchedAgainAgainstTheRestoredLibrary() = runTest {
        library.startupRestorePending.value = StorageSourceType.USB_HOST
        val c = controller()
        c.playFromSearch("Song u2")
        assertFalse(engine.isPlaying)
        library.startupRestorePending.value = null
        publish(usb)
        assertTrue(engine.isPlaying)
        assertEquals("u2", c.snapshot.value.currentTrack?.id)
    }

    @Test
    fun startupRestoreEndingWithoutItsLibraryPlaysWhatIsLoaded() = runTest {
        library.startupRestorePending.value = StorageSourceType.USB_HOST
        val c = controller()
        c.play()
        assertFalse(engine.isPlaying)
        library.startupRestorePending.value = null
        runCurrent()
        assertTrue(engine.isPlaying)
        assertEquals("d1", c.snapshot.value.currentTrack?.id)
    }

    @Test
    fun badLocalFileIsSkippedAndCounted() = runTest {
        val c = controller()
        publish(local)
        c.play()
        engine.fail(code = 3001)
        assertEquals(1, library.badFiles)
        assertEquals("skipped ERROR_3001", c.snapshot.value.errorMessage)
        assertEquals("l2", c.snapshot.value.currentTrack?.id)
        assertTrue(engine.isPlaying)
    }

    @Test
    fun usbUnplugPausesAndSavesTheResumePoint() = runTest {
        val c = controller()
        publish(usb)
        c.play()
        engine.positionMs = 9_000
        library.saved.clear()
        library.storageStatus.value = StorageStatus(state = StorageConnectionState.DETACHED)
        runCurrent()
        assertFalse(engine.isPlaying)
        assertEquals("usb removed", c.snapshot.value.errorMessage)
        assertEquals(VolumeResumePoint("USB_HOST", "u1", 9_000), library.saved.first())
    }

    @Test
    fun usbReadErrorIsRecheckedBeforeSkipping() = runTest {
        val c = controller()
        publish(usb)
        c.play()
        engine.fail(code = 2000) // a source read error: the drive may be going away
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(0, library.badFiles, "no decision before the recheck")
        library.usbConnected = false
        // Gone at the recheck: no skip, the track stays for the resume point
        advanceTimeBy(300)
        runCurrent()
        assertEquals(0, library.badFiles)
        assertEquals("u1", c.snapshot.value.currentTrack?.id)
        assertEquals("usb lost", c.snapshot.value.errorMessage)
    }

    @Test
    fun usbReadErrorWithTheDriveStillThereSkipsAfterTheRecheck() = runTest {
        val c = controller()
        publish(usb)
        c.play()
        engine.fail(code = 2000)
        advanceTimeBy(1_300)
        runCurrent()
        assertEquals(1, library.badFiles)
        assertEquals("u2", c.snapshot.value.currentTrack?.id)
    }

    @Test
    fun voiceSearchPlaysTheSongWithinTheLibrary() = runTest {
        val c = controller()
        publish(local)
        c.playFromSearch("local l3")
        assertTrue(engine.isPlaying)
        assertEquals("l3", c.snapshot.value.currentTrack?.id)
        assertEquals(PlayContext.Library, c.currentContext())
    }

    @Test
    fun playingATrackOfTheCurrentQueueSeeksWithoutReplacingIt() = runTest {
        val c = controller()
        publish(local)
        val itemsBefore = engine.items
        c.playInContext(PlayContext.Library, "l2")
        assertTrue(engine.items === itemsBefore, "same context: a seek, not a new playlist")
        assertEquals("l2", c.snapshot.value.currentTrack?.id)
        assertEquals("l2", library.saved.last().trackId)
    }

    @Test
    fun externalQueueAdoptsTheLibraryAndRejectsUnknownTracks() = runTest {
        val c = controller()
        publish(local)
        val adopted = c.adoptExternalQueue(PlayContext.Library, "l3")
        assertEquals(listOf("l1", "l2", "l3"), adopted?.items)
        assertEquals(2, adopted?.startIndex)
        assertNull(c.adoptExternalQueue(PlayContext.Library, "nope"))
        assertTrue(c.itemsFor(c.currentQueueSnapshot()) === adopted?.items, "prebuilt items are reused")
    }

    @Test
    fun repeatCyclesAllOneOffAndSkipWrapsAtTheEnd() = runTest {
        val c = controller()
        publish(local)
        c.cycleRepeatMode()
        assertEquals(PlaybackRepeatMode.ONE, c.snapshot.value.repeatMode)
        c.cycleRepeatMode()
        assertEquals(PlaybackRepeatMode.OFF, c.snapshot.value.repeatMode)
        c.cycleRepeatMode()
        assertEquals(PlaybackRepeatMode.ALL, c.snapshot.value.repeatMode)
        c.playInContext(PlayContext.Library, "l3")
        c.skipNext()
        assertEquals("l1", c.snapshot.value.currentTrack?.id)
    }

    @Test
    fun errorBannerExpiresButTheHeldNoticeStaysForTheWholeHold() = runTest {
        library.startupRestorePending.value = StorageSourceType.USB_HOST
        val c = controller()
        c.play()
        nowMs += 60_000
        c.publishSnapshot()
        assertEquals("held", c.snapshot.value.errorMessage)
        c.togglePlayPause() // cancel: the hold is over
        nowMs += 7_000
        c.publishSnapshot()
        assertNull(c.snapshot.value.errorMessage)
    }

    @Test
    fun voiceResolverChainTakesTheFirstContextThatHasTracks() {
        val scene = PlayContext.Extension("SCENE", "calm")
        val empty = PlayContext.Extension("SMART", "frequent")
        val tracksOf = { c: PlayContext -> if (c == scene) local.take(2) else emptyList() }
        val emptyFirst = listOf(VoiceQueryResolver { empty }, VoiceQueryResolver { scene })
        assertEquals(VoiceRequest.InContext(scene), resolveVoiceRequest(local, "quiet", null, emptyFirst, tracksOf))
        // No resolvers (the open version): substring search only
        assertNull(resolveVoiceRequest(local, "quiet", null, emptyList(), tracksOf))
        // A song title wins over every resolver
        assertEquals(VoiceRequest.Track(local[2]), resolveVoiceRequest(local, "Local l3", null, emptyFirst, tracksOf))
    }

    /** Resolves type "MIX": "odd" = the 1st, 3rd, ... track of the library. */
    private fun mixExtensions(libraryOf: () -> List<AudioTrack>) = object : PlaybackExtensions {
        override val contextResolvers = listOf(object : PlayContextResolver {
            override val type = "MIX"
            override fun tracks(id: String) =
                if (id == "odd") libraryOf().filterIndexed { i, _ -> i % 2 == 0 } else emptyList()
        })
    }

    @Test
    fun extensionContextsAreResolvedByTheirType() = runTest {
        lateinit var c: PlaybackController<String>
        c = controller(extensions = mixExtensions { c.librarySnapshot() })
        publish(usb)
        val odd = PlayContext.Extension("MIX", "odd")
        assertEquals(listOf("u1", "u3"), c.contextTracks(odd).map { it.id })
        c.playInContext(odd, "u3")
        assertEquals(odd, c.currentContext())
        assertEquals(listOf("u1", "u3"), engine.items)
        assertEquals("u3", engine.currentMediaId)
        // No resolver for the type, or an id the resolver does not know: no tracks, nothing changes
        for (unknown in listOf(PlayContext.Extension("PODCAST", "odd"), PlayContext.Extension("MIX", "even"))) {
            assertTrue(c.contextTracks(unknown).isEmpty())
            c.playInContext(unknown, null)
            assertEquals(odd, c.currentContext())
            assertNull(c.adoptExternalQueue(unknown, null))
        }
    }

    @Test
    fun resumePointInAnExtensionContextContinuesThereOrInTheLibrary() = runTest {
        lateinit var c: PlaybackController<String>
        c = controller(extensions = mixExtensions { c.librarySnapshot() })
        publish(usb, VolumeResumePoint("USB_HOST", "u3", 7_000, context = PlayContext.Extension("MIX", "odd")))
        assertEquals(PlayContext.Extension("MIX", "odd"), c.currentContext())
        assertEquals(listOf("u1", "u3"), engine.items)
        assertEquals("u3", engine.currentMediaId)
        assertEquals(7_000, engine.positionMs)

        // A context this build cannot resolve (a newer app's type): the library, same track
        publish(local)
        publish(usb, VolumeResumePoint("USB_HOST", "u3", 7_000, context = PlayContext.Extension("PODCAST", "x")))
        assertEquals(PlayContext.Library, c.currentContext())
        assertEquals(listOf("u1", "u2", "u3"), engine.items)
        assertEquals("u3", engine.currentMediaId)
    }
}
