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

import androidx.annotation.OptIn
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.media.model.MediaPlaybackTemplate
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.yantaodi.taoplayer.core.playback.CoverArtProvider
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AAOS Driving Mode Now-Playing screen.
 * - Uses official [MediaPlaybackTemplate] only on hosts that can render it
 *   ([hostSupportsMediaTemplates]: Car App API 8+ and the platform declares
 *   `android.software.car.templates_host.media`), and only once the Media3 token was registered
 *   ([CarMediaTokenState]).
 * - Otherwise (older hosts, hosts without the media feature such as Honda IVI, registration
 *   pending or failed) shows a [PaneTemplate] with controls,
 *   so the driver is never left with an empty Now Playing screen.
 */
@OptIn(ExperimentalCarApi::class)
class DrivingPlaybackScreen(
    carContext: CarContext,
    private val runtime: TaoPlaybackRuntime
) : Screen(carContext) {

    companion object {
        /** Lets [showNowPlaying] find an existing Now Playing screen instead of stacking duplicates. */
        const val MARKER = "tao_now_playing"
        private const val COVER_PX = 240
        private const val VISIBLE_FRACTION = 0.70f
    }

    private val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null

    // Cover of the fallback pane. A bitmap: this host refuses content:// icons ("invalid icon").
    private var coverTrackId: String? = null
    private var coverBitmap: Bitmap? = null
    private var coverJob: Job? = null

    init {
        marker = MARKER
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                observeJob?.cancel()
                observeJob = screenScope.launch {
                    combine(runtime.playbackSnapshot, CarMediaTokenState.registered) { snap, registered ->
                        if (useMediaTemplate(registered)) {
                            // MediaPlaybackTemplate is live-updated by the session; only re-render
                            // when switching template type
                            Triple(null, true, -1)
                        } else {
                            Triple(snap.currentTrack?.id, snap.isPlaying, snap.queue.size)
                        }
                    }
                        .distinctUntilChanged()
                        .drop(1)
                        .collect {
                            invalidate()
                        }
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                observeJob?.cancel()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                screenScope.cancel()
            }
        })
    }

    /** Same cover the media center shows (CoverArtProvider), read off the main thread. */
    private fun loadCover(track: com.yantaodi.taoplayer.core.model.AudioTrack) {
        coverJob?.cancel()
        coverTrackId = track.id
        coverBitmap = null
        val uri = CoverArtProvider.coverUri(track) ?: return
        coverJob = screenScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    carContext.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                        ?.let(::paneCover)
                }.onFailure { Log.w("DrivingPlaybackScreen", "Cover for ${track.id} failed", it) }.getOrNull()
            } ?: return@launch
            if (coverTrackId != track.id) return@launch
            coverBitmap = bitmap
            // The host rate-limits refreshes of the same template: this one can take ~10 s to show
            invalidate()
        }
    }

    /**
     * The host (1920x720) draws the pane image in a square view, centre-cropped, inside a box only
     * ~70% as tall that clips the bottom: a square cover lost its bottom third. The cover is drawn
     * at 70% at the top centre of a black square (the template background is black), so it shows
     * whole there and only black is clipped. Kept small: the bitmap crosses to the host in a binder
     * transaction.
     */
    private fun paneCover(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(COVER_PX, COVER_PX, Bitmap.Config.ARGB_8888)
        val side = (COVER_PX * VISIBLE_FRACTION).toInt()
        val left = (COVER_PX - side) / 2
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.BLACK)
        canvas.drawBitmap(
            source, null, android.graphics.Rect(left, 0, left + side, side),
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        )
        return out
    }

    private fun useMediaTemplate(tokenRegistered: Boolean): Boolean =
        tokenRegistered && hostSupportsMediaTemplates(carContext)

    override fun onGetTemplate(): Template {
        val header = Header.Builder()
            .setStartHeaderAction(Action.BACK)
            .setTitle(carContext.getString(R.string.car_now_playing))
            .addEndHeaderAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.car_library))
                    .setIcon(
                        CarIcon.Builder(
                            IconCompat.createWithResource(carContext, R.drawable.ic_car_queue)
                        ).build()
                    )
                    .setOnClickListener {
                        screenManager.popToRoot()
                    }
                    .build()
            )
            .build()

        if (useMediaTemplate(CarMediaTokenState.registered.value)) {
            return MediaPlaybackTemplate.Builder()
                .setHeader(header)
                .build()
        }

        // Fallback for older CAL API 6/7 hosts
        val snapshot = runtime.playbackSnapshot.value
        val track = snapshot.currentTrack
        val storage = runtime.storageStatus.value

        val paneBuilder = Pane.Builder()
        if (track != null) {
            if (track.id != coverTrackId) loadCover(track)
            coverBitmap?.let { paneBuilder.setImage(CarIcon.Builder(IconCompat.createWithBitmap(it)).build()) }
        }
        val pane = paneBuilder
            .addRow(
                Row.Builder()
                    .setTitle(track?.displayTitle ?: carContext.getString(R.string.car_no_track))
                    .addText(track?.displayArtist ?: "TaoPlayer")
                    .addText("${track?.formatBadge ?: "AUDIO"} · ${storage.volumeLabel}")
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(if (snapshot.isPlaying) R.string.car_pause else R.string.car_play))
                    .setOnClickListener {
                        // The label can be stale (the host delays refreshes ~10 s): act on what it
                        // said, then refresh, since a tap during the delay drops the host's pending
                        // update and a tap that changes nothing would leave the stale label for good
                        runtime.playPauseAsShown(shownAsPlay = !snapshot.isPlaying)
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.car_next))
                    .setOnClickListener { runtime.skipNext() }
                    .build()
            )
            .build()

        return PaneTemplate.Builder(pane)
            .setHeader(header)
            .build()
    }
}
