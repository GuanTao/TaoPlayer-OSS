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

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/**
 * Keeps [TaoMediaLibraryService] (and therefore the MediaSession) alive for as long as the
 * playback runtime exists.
 *
 * Why: the MediaSession lives in the service, and the service is otherwise only created when
 * something connects to it (visualizer activity, Car App session, AAOS Media Center). Playback can
 * start without any of them, e.g. USB autoplay triggered by `UsbAttachForwardActivity` while the app
 * UI is closed. Without a session, steering-wheel keys and cluster metadata do not work, and the
 * process has no foreground service and may be reclaimed while playing.
 *
 * Binding (unlike startService / startForegroundService) is allowed from the background on every
 * Android version. Once the service exists, Media3 promotes it to foreground when playback starts.
 * Reconnects with backoff if the connection is lost (service crash / session release).
 */
internal class SessionServiceKeeper(context: Context) {

    private companion object {
        const val TAG = "TaoSessionKeeper"
        const val MAX_RECONNECT_DELAY_MS = 30_000L
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var reconnectDelayMs = 1_000L

    /** Must be called on the main thread. */
    fun connect() {
        if (controllerFuture != null) return
        try {
            val token = SessionToken(appContext, ComponentName(appContext, TaoMediaLibraryService::class.java))
            // A failed connection can report both a failed future AND onDisconnected, and a released
            // controller's callbacks may still arrive after a reconnect started. Only the current
            // attempt may schedule a reconnect, or a stale callback would release the new, healthy
            // connection and double the backoff.
            var self: ListenableFuture<MediaController>? = null
            val future = MediaController.Builder(appContext, token)
                .setListener(object : MediaController.Listener {
                    override fun onDisconnected(controller: MediaController) {
                        if (self == null || controllerFuture !== self) return
                        Log.w(TAG, "Session service connection lost; scheduling reconnect")
                        scheduleReconnect()
                    }
                })
                .buildAsync()
            self = future
            controllerFuture = future
            future.addListener({
                if (controllerFuture !== future) return@addListener
                val ok = runCatching { future.get() }.isSuccess
                if (ok) {
                    reconnectDelayMs = 1_000L
                } else {
                    Log.w(TAG, "Session service connection failed; scheduling reconnect")
                    scheduleReconnect()
                }
            }, ContextCompat.getMainExecutor(appContext))
        } catch (e: Exception) {
            Log.e(TAG, "Unable to bind session service", e)
            controllerFuture = null
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        controllerFuture?.let { runCatching { MediaController.releaseFuture(it) } }
        controllerFuture = null
        mainHandler.removeCallbacks(reconnectRunnable)
        val delay = reconnectDelayMs
        reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(MAX_RECONNECT_DELAY_MS)
        mainHandler.postDelayed(reconnectRunnable, delay)
    }

    private val reconnectRunnable = Runnable { connect() }
}
