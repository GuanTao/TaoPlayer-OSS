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

package com.yantaodi.taoplayer.feature.cartemplates

import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.media.session.MediaSession as PlatformMediaSession
import android.os.Bundle
import android.provider.MediaStore
import android.support.v4.media.session.MediaSessionCompat
import android.util.Log
import androidx.annotation.OptIn
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.media.MediaPlaybackManager
import androidx.core.content.ContextCompat
import androidx.core.os.BundleCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.yantaodi.taoplayer.core.playback.TaoMediaCommands
import com.yantaodi.taoplayer.core.playback.TaoMediaLibraryService
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime

/**
 * Car App Library [Session] bridging AAOS Driving Mode templates to [TaoMediaLibraryService].
 * Registers the Media3 platform token via [MediaPlaybackManager] on hosts that render media
 * templates ([hostSupportsMediaTemplates]) and handles
 * system playback card & voice search deep links.
 */
@OptIn(UnstableApi::class, ExperimentalCarApi::class)
class TaoCarSession : Session() {

    internal companion object {
        private const val TAG = "TaoCarSession"
        const val ACTION_SHOW_MEDIA_PLAYBACK = "androidx.car.app.media.action.SHOW_MEDIA_PLAYBACK"
    }

    private var controllerFuture: ListenableFuture<MediaController>? = null

    // Driving handoff (DrivingHandoff): opened by the visualizer because the car started moving,
    // so go back to it once parked. Watched only while that is pending.
    private var returnToVisualizerWhenParked = false
    private var uxObserver: CarUxRestrictionsObserver? = null
    private var uxJob: Job? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                CarMediaTokenState.reset()
                connectMediaSessionAndRegisterToken()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                stopWatchingForPark()
                CarMediaTokenState.reset()
                controllerFuture?.let { MediaController.releaseFuture(it) }
                controllerFuture = null
            }
        })
    }

    override fun onCreateScreen(intent: Intent): Screen {
        DrivingHandoff.onCarScreenCreated(carContext)
        noteDrivingHandoff(intent)
        val runtime = TaoPlaybackRuntime.getInstance(carContext)
        val screenManager = carContext.getCarService(ScreenManager::class.java)
        return when (intent.action) {
            // Deep links: keep Browse underneath so Back / "Library" can reach the library
            ACTION_SHOW_MEDIA_PLAYBACK -> screenManager.nowPlayingOverBrowse(carContext, runtime)

            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> {
                runtime.playFromSearch(intent.getStringExtra(SearchManager.QUERY))
                screenManager.nowPlayingOverBrowse(carContext, runtime)
            }

            else -> DrivingBrowseScreen(carContext, runtime)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        noteDrivingHandoff(intent)
        val screenManager = carContext.getCarService(ScreenManager::class.java)
        val runtime = TaoPlaybackRuntime.getInstance(carContext)
        when (intent.action) {
            ACTION_SHOW_MEDIA_PLAYBACK -> screenManager.showNowPlaying(carContext, runtime)

            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> {
                runtime.playFromSearch(intent.getStringExtra(SearchManager.QUERY))
                screenManager.showNowPlaying(carContext, runtime)
            }
        }
    }

    /**
     * Any launch decides afresh: a handoff launch arms the return, any other (media center card,
     * voice, launcher) means the user chose this page, so it stays after parking.
     */
    private fun noteDrivingHandoff(intent: Intent) {
        returnToVisualizerWhenParked = intent.getBooleanExtra(DrivingHandoff.EXTRA_FROM_DRIVING, false)
        if (returnToVisualizerWhenParked) watchForPark() else stopWatchingForPark()
    }

    private fun watchForPark() {
        if (uxJob != null) return
        val observer = CarUxRestrictionsObserver(carContext).also { uxObserver = it }
        uxJob = lifecycleScope.launch {
            ParkReturn.awaitParkedOnceStarted(
                started = lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) },
                bound = observer.isBound,
                restricted = observer.isDrivingRestricted
            )
            if (returnToVisualizerWhenParked) {
                returnToVisualizerWhenParked = false
                // Only if this page is still what the driver sees
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    DrivingHandoff.returnToVisualizer(carContext)
                }
            }
            stopWatchingForPark()
        }
    }

    private fun stopWatchingForPark() {
        uxJob?.cancel()
        uxJob = null
        uxObserver?.close()
        uxObserver = null
    }

    private fun connectMediaSessionAndRegisterToken() {
        // Fast path when TaoMediaLibraryService is already alive in-process (e.g. driving handoff
        // from VisualizerActivity): register synchronously before onCreateScreen()/onGetTemplate()
        // so DrivingPlaybackScreen renders MediaPlaybackTemplate on frame 1 instead of flipping
        // PaneTemplate -> MediaPlaybackTemplate and hitting the host's ~10 s refresh throttle.
        val registeredSync = hostSupportsMediaTemplates(carContext) &&
            TaoMediaLibraryService.currentPlatformToken?.let(::registerPlatformToken) == true

        val sessionToken = SessionToken(
            carContext,
            ComponentName(carContext, TaoMediaLibraryService::class.java)
        )
        val future = MediaController.Builder(carContext, sessionToken).buildAsync()
        controllerFuture = future

        if (registeredSync) return

        val mainExecutor = ContextCompat.getMainExecutor(carContext)
        future.addListener({
            // Session destroyed (future released) or reconnected meanwhile: do not touch it
            if (controllerFuture !== future) return@addListener
            val controller = runCatching { future.get() }.getOrNull() ?: return@addListener
            if (CarMediaTokenState.registered.value || !hostSupportsMediaTemplates(carContext)) return@addListener

            // Controller may already be disconnected (service killed, session released)
            val tokenFuture = runCatching {
                controller.sendCustomCommand(TaoMediaCommands.CMD_GET_PLATFORM_TOKEN, Bundle.EMPTY)
            }.onFailure { Log.w(TAG, "Platform token request failed: ${it.message}") }
                .getOrNull() ?: return@addListener
            tokenFuture.addListener({
                // A late reply must not mark a destroyed session's token as registered (the state
                // is global and the next session would trust it)
                if (controllerFuture !== future) return@addListener
                val platformToken = runCatching {
                    extractPlatformToken(tokenFuture.get().extras)
                }.onFailure { err ->
                    Log.w(TAG, "Failed to read CAL MediaPlaybackToken: ${err.message}")
                }.getOrNull() ?: return@addListener
                registerPlatformToken(platformToken)
            }, mainExecutor)
        }, mainExecutor)
    }

    private fun registerPlatformToken(platformToken: PlatformMediaSession.Token): Boolean =
        runCatching {
            val compatToken = MediaSessionCompat.Token.fromToken(platformToken)
            val playbackManager = carContext.getCarService(
                CarContext.MEDIA_PLAYBACK_SERVICE
            ) as? MediaPlaybackManager
            if (playbackManager == null) {
                Log.w(TAG, "Host has no MediaPlaybackManager; keeping Pane-based Now Playing")
                return false
            }
            playbackManager.registerMediaPlaybackToken(compatToken)
            CarMediaTokenState.markRegistered()
            Log.i(TAG, "Registered Media3 platform token with Car App MediaPlaybackManager")
            true
        }.onFailure { err ->
            Log.w(TAG, "Failed to register CAL MediaPlaybackToken: ${err.message}")
        }.getOrDefault(false)

    // BundleCompat avoids the Android 13 typed getParcelable() framework bug (NPE on some builds)
    private fun extractPlatformToken(extras: Bundle): PlatformMediaSession.Token? =
        BundleCompat.getParcelable(extras, TaoMediaCommands.EXTRA_PLATFORM_TOKEN, PlatformMediaSession.Token::class.java)
}

/** When a driving-handoff Car App page may go back to the visualizer; unit tested. */
internal object ParkReturn {

    /**
     * Returns once the page has started and the car is seen parked.
     *
     * The page was opened because the car was driving, so the first real "not restricted" means it
     * has parked since, even when the observer only binds after the stop (seen 9 s late after a car
     * service restart; 1-2 s is usual). Before binding the observer holds a default false, which is
     * ignored.
     *
     * The page must have started first: on the first, cold Car App start the session can
     * create its screen and bind the observer just as the car parks, before the host has started
     * the page. Acting then would find the page not started and drop the return.
     */
    suspend fun awaitParkedOnceStarted(started: Flow<Boolean>, bound: Flow<Boolean>, restricted: Flow<Boolean>) {
        started.first { it }
        combine(bound, restricted) { isBound, isRestricted -> isBound && !isRestricted }.first { it }
    }
}
