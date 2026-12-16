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

package com.yantaodi.taoplayer.reference

import android.content.ComponentName
import android.content.Context
import android.graphics.BitmapFactory
import android.media.session.MediaSession as PlatformMediaSession
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.os.BundleCompat
import androidx.media3.common.Player
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantaodi.taoplayer.core.playback.TaoMediaCommands
import com.yantaodi.taoplayer.core.playback.TaoMediaLibraryService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Dual-client Media Controller Test (MCT) QA suite validating [TaoMediaLibraryService] against both:
 * 1. A modern Media3 [MediaBrowser] / [androidx.media3.session.MediaController] client
 * 2. A legacy [MediaBrowserCompat] / [MediaControllerCompat] client (used by AAOS OEM Media Centers)
 *
 * Covers Google's official automotive media testing criteria: MA-1 (no autoplay on connect),
 * 3-tab browse tree (no recommend tab without the closed plugin), cover art URI readability, transport controls, custom shuffle/repeat commands,
 * expired mediaId rejection (P-03), voice search (VC-1 / V-01), and CAL platform token bridge.
 */
@RunWith(AndroidJUnit4::class)
class MediaControllerQaTest {

    private lateinit var context: Context
    private lateinit var serviceComponent: ComponentName
    private val mainHandler = Handler(Looper.getMainLooper())

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        serviceComponent = ComponentName(context, TaoMediaLibraryService::class.java)
    }

    @Test
    fun media3Client_browseTree_ma1_controls_and_customCommands() {
        val token = SessionToken(context, serviceComponent)
        val browser = MediaBrowser.Builder(context, token).buildAsync().get(10, TimeUnit.SECONDS)
        try {
            // 1. MA-1: connecting to MediaBrowserService must NOT start playback automatically
            val initialPlaying = onMain { browser.isPlaying }
            assertFalse("MA-1 violated: Media3 client saw playback auto-started", initialPlaying)

            // 2. Browse root -> 3 open tabs (the recommend tab needs the closed plugin)
            val rootResult = onMain { browser.getLibraryRoot(null) }.get(10, TimeUnit.SECONDS)
            assertEquals(LibraryResult.RESULT_SUCCESS, rootResult.resultCode)
            val rootId = rootResult.value?.mediaId
            assertEquals(TaoMediaLibraryService.ROOT_ID, rootId)

            val rootTabs = onMain { browser.getChildren(rootId!!, 0, 20, null) }.get(10, TimeUnit.SECONDS)
            assertEquals(LibraryResult.RESULT_SUCCESS, rootTabs.resultCode)
            val tabIds = rootTabs.value!!.map { it.mediaId }
            assertEquals(3, tabIds.size)
            assertFalse(tabIds.contains(TaoMediaLibraryService.TAB_RECOMMEND))
            assertTrue(tabIds.contains(TaoMediaLibraryService.TAB_FOLDERS))
            assertTrue(tabIds.contains(TaoMediaLibraryService.TAB_ALL_TRACKS))
            assertTrue(tabIds.contains(TaoMediaLibraryService.TAB_GENRES))

            // 3. All tracks children + CoverArtProvider artwork readability
            val tracksResult = onMain { browser.getChildren(TaoMediaLibraryService.TAB_ALL_TRACKS, 0, 50, null) }
                .get(10, TimeUnit.SECONDS)
            assertEquals(LibraryResult.RESULT_SUCCESS, tracksResult.resultCode)
            val tracks = tracksResult.value!!
            assertTrue("Expected non-empty track list", tracks.isNotEmpty())
            val firstTrack = tracks.first()
            assertFalse(firstTrack.mediaMetadata.title.isNullOrBlank())
            val artworkUri = firstTrack.mediaMetadata.artworkUri
            assertNotNull("Expected CoverArtProvider artwork URI", artworkUri)
            val bitmap = context.contentResolver.openInputStream(artworkUri!!)?.use {
                BitmapFactory.decodeStream(it)
            }
            assertNotNull("Artwork URI $artworkUri must decode as valid bitmap", bitmap)
            assertTrue("Decoded artwork must have positive dimensions", bitmap!!.width > 0 && bitmap.height > 0)
            bitmap.recycle()

            // 4. Transport controls: play -> seek -> next -> previous -> pause
            onMain { browser.play() }
            waitUntil("Media3 client becomes playing") { onMain { browser.isPlaying } }

            val trackBeforeNext = onMain { browser.currentMediaItem?.mediaId }
            onMain { browser.seekTo(5_000L) }
            waitUntil("Seek advances position >= 3000ms") { onMain { browser.currentPosition >= 3_000L } }

            onMain { browser.seekToNextMediaItem() }
            waitUntil("Next track changes currentMediaItem") {
                onMain { browser.currentMediaItem?.mediaId != trackBeforeNext }
            }

            onMain { browser.seekToPreviousMediaItem() }
            waitUntil("Previous returns to earlier track") {
                onMain { browser.currentMediaItem?.mediaId == trackBeforeNext }
            }

            // 5. Custom commands: shuffle, repeat, and CAL platform token bridge
            val shuffleBefore = onMain { browser.shuffleModeEnabled }
            val shuffleRes = onMain { browser.sendCustomCommand(TaoMediaCommands.CMD_TOGGLE_SHUFFLE, Bundle.EMPTY) }
                .get(5, TimeUnit.SECONDS)
            assertEquals(SessionResult.RESULT_SUCCESS, shuffleRes.resultCode)
            waitUntil("Shuffle toggled") { onMain { browser.shuffleModeEnabled != shuffleBefore } }
            // Restore shuffle off
            onMain { browser.sendCustomCommand(TaoMediaCommands.CMD_TOGGLE_SHUFFLE, Bundle.EMPTY) }.get(5, TimeUnit.SECONDS)

            val repeatBefore = onMain { browser.repeatMode }
            val repeatRes = onMain { browser.sendCustomCommand(TaoMediaCommands.CMD_CYCLE_REPEAT, Bundle.EMPTY) }
                .get(5, TimeUnit.SECONDS)
            assertEquals(SessionResult.RESULT_SUCCESS, repeatRes.resultCode)
            waitUntil("Repeat cycled") { onMain { browser.repeatMode != repeatBefore } }
            // Restore repeat mode
            repeat(2) {
                if (onMain { browser.repeatMode } != repeatBefore) {
                    onMain { browser.sendCustomCommand(TaoMediaCommands.CMD_CYCLE_REPEAT, Bundle.EMPTY) }.get(5, TimeUnit.SECONDS)
                }
            }

            val tokenRes = onMain { browser.sendCustomCommand(TaoMediaCommands.CMD_GET_PLATFORM_TOKEN, Bundle.EMPTY) }
                .get(5, TimeUnit.SECONDS)
            assertEquals(SessionResult.RESULT_SUCCESS, tokenRes.resultCode)
            val platformToken = BundleCompat.getParcelable(
                tokenRes.extras,
                TaoMediaCommands.EXTRA_PLATFORM_TOKEN,
                PlatformMediaSession.Token::class.java
            )
            assertNotNull("CMD_GET_PLATFORM_TOKEN must return a live PlatformMediaSession.Token", platformToken)

            onMain { browser.pause() }
            waitUntil("Media3 client pauses") { onMain { !browser.isPlaying && browser.playbackState != Player.STATE_IDLE } }
        } finally {
            onMain { browser.release() }
        }
    }

    @Test
    fun legacyMediaControllerCompat_browse_actions_expiredId_and_voiceSearch() {
        val connected = CountDownLatch(1)
        val connectError = AtomicReference<String?>(null)
        lateinit var browser: MediaBrowserCompat

        onMain {
            browser = MediaBrowserCompat(
                context,
                serviceComponent,
                object : MediaBrowserCompat.ConnectionCallback() {
                    override fun onConnected() {
                        connected.countDown()
                    }

                    override fun onConnectionFailed() {
                        connectError.set("onConnectionFailed")
                        connected.countDown()
                    }
                },
                null
            )
            browser.connect()
        }

        assertTrue("Legacy MediaBrowserCompat failed to connect in 10s", connected.await(10, TimeUnit.SECONDS))
        assertEquals(null, connectError.get())

        val controller = onMain { MediaControllerCompat(context, browser.sessionToken) }
        try {
            // 1. Verify root browse tree via legacy MediaBrowserCompat
            val rootChildren = subscribeChildren(browser, browser.root)
            assertEquals("Legacy client must see 3 root tabs", 3, rootChildren.size)

            val trackChildren = subscribeChildren(browser, TaoMediaLibraryService.TAB_ALL_TRACKS)
            assertTrue("Legacy client must see playable tracks", trackChildren.size >= 2)
            assertTrue(trackChildren.first().isPlayable)

            // 2. Verify advertised PlaybackStateCompat actions + custom actions (shuffle & repeat)
            val state = controller.playbackState
            assertNotNull("Legacy PlaybackStateCompat must be non-null", state)
            assertNotEquals(
                "MA-1 violated: legacy controller saw STATE_PLAYING on connect",
                PlaybackStateCompat.STATE_PLAYING,
                state.state
            )
            val actions = state.actions
            assertTrue("Missing ACTION_PLAY", (actions and PlaybackStateCompat.ACTION_PLAY) != 0L)
            assertTrue("Missing ACTION_SKIP_TO_NEXT", (actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT) != 0L)
            assertTrue("Missing ACTION_SKIP_TO_PREVIOUS", (actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS) != 0L)
            assertTrue("Missing ACTION_SEEK_TO", (actions and PlaybackStateCompat.ACTION_SEEK_TO) != 0L)
            assertTrue("Missing ACTION_PLAY_FROM_MEDIA_ID", (actions and PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID) != 0L)
            assertTrue("Missing ACTION_PLAY_FROM_SEARCH", (actions and PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH) != 0L)
            assertTrue("Expected custom shuffle/repeat actions", state.customActions.size >= 2)

            // 3. playFromMediaId (valid) + expired unknown mediaId rejection (P-03)
            val secondId = trackChildren[1].mediaId!!
            onMain { controller.transportControls.playFromMediaId(secondId, null) }
            waitUntil("Legacy playFromMediaId starts target track") {
                controller.playbackState?.state == PlaybackStateCompat.STATE_PLAYING &&
                    controller.metadata?.description?.mediaId == secondId
            }

            onMain { controller.transportControls.playFromMediaId("expired_unknown_track_id_999", null) }
            Thread.sleep(600)
            assertEquals(
                "P-03: unknown mediaId must not replace current playing track",
                secondId,
                controller.metadata?.description?.mediaId
            )

            // 4. Voice search (VC-1 / V-01): title match, second title, unknown query, empty query
            onMain { controller.transportControls.playFromSearch("Neon", null) }
            waitUntil("Voice search matches title 'Neon'") {
                controller.playbackState?.state == PlaybackStateCompat.STATE_PLAYING &&
                    controller.metadata?.description?.title?.toString()?.contains("Neon", ignoreCase = true) == true
            }
            val matchedId = controller.metadata?.description?.mediaId

            // A second title ("Aurora") switches playback to that song (scene words are closed only)
            onMain { controller.transportControls.playFromSearch("Aurora", null) }
            waitUntil("Voice search title 'Aurora' switches track") {
                controller.playbackState?.state == PlaybackStateCompat.STATE_PLAYING &&
                    controller.metadata?.description?.mediaId != null &&
                    controller.metadata?.description?.mediaId != matchedId
            }
            val afterSceneId = controller.metadata?.description?.mediaId

            onMain { controller.transportControls.playFromSearch("nonexistent_xyz_song_9876", null) }
            Thread.sleep(600)
            assertEquals(
                "Unmatched search must keep current track playing",
                afterSceneId,
                controller.metadata?.description?.mediaId
            )
            assertNotNull(matchedId)

            onMain { controller.transportControls.pause() }
            waitUntil("Legacy controller pauses") {
                controller.playbackState?.state == PlaybackStateCompat.STATE_PAUSED
            }

            onMain { controller.transportControls.playFromSearch("", null) }
            waitUntil("Empty search resumes playback") {
                controller.playbackState?.state == PlaybackStateCompat.STATE_PLAYING
            }

            onMain { controller.transportControls.pause() }
            waitUntil("Final pause succeeds") {
                controller.playbackState?.state == PlaybackStateCompat.STATE_PAUSED
            }
        } finally {
            onMain { browser.disconnect() }
        }
    }

    private fun subscribeChildren(
        browser: MediaBrowserCompat,
        parentId: String
    ): List<MediaBrowserCompat.MediaItem> {
        val latch = CountDownLatch(1)
        val result = AtomicReference<List<MediaBrowserCompat.MediaItem>>(emptyList())
        val callback = object : MediaBrowserCompat.SubscriptionCallback() {
            override fun onChildrenLoaded(
                parentId: String,
                children: MutableList<MediaBrowserCompat.MediaItem>
            ) {
                result.set(children.toList())
                latch.countDown()
            }
        }
        onMain { browser.subscribe(parentId, callback) }
        try {
            assertTrue("Timed out subscribing to $parentId", latch.await(10, TimeUnit.SECONDS))
            return result.get()
        } finally {
            onMain { browser.unsubscribe(parentId, callback) }
        }
    }

    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        val value = AtomicReference<T>()
        val error = AtomicReference<Throwable>()
        mainHandler.post {
            try {
                value.set(block())
            } catch (t: Throwable) {
                error.set(t)
            } finally {
                latch.countDown()
            }
        }
        assertTrue("Main thread block timed out", latch.await(10, TimeUnit.SECONDS))
        error.get()?.let { throw it }
        return value.get()
    }

    private fun waitUntil(description: String, timeoutMs: Long = 10_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(100)
        }
        assertTrue("Timed out waiting for: $description", condition())
    }
}
