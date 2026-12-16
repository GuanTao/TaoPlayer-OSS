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

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Driving-safe folder detail screen displaying audio tracks inside a selected USB/Local folder.
 */
class DrivingFolderScreen(
    carContext: CarContext,
    private val runtime: TaoPlaybackRuntime,
    private val folderPath: String,
    private val folderTitle: String
) : Screen(carContext) {

    private val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null

    init {
        // Re-render when the library is swapped (USB unplug -> local/demo fallback, rescan) or the
        // playing track changes; otherwise the list keeps showing tracks that no longer exist and
        // tapping them silently does nothing.
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                observeJob?.cancel()
                observeJob = screenScope.launch {
                    runtime.playbackSnapshot
                        .map { snap -> snap.library to snap.currentTrack?.id }
                        .distinctUntilChanged { old, new -> old.first === new.first && old.second == new.second }
                        .drop(1)
                        .collect { invalidate() }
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

    override fun onGetTemplate(): Template {
        val snapshot = runtime.playbackSnapshot.value
        val currentId = snapshot.currentTrack?.id
        val folderTracks = snapshot.library.filter { it.folderPath == folderPath }

        val listBuilder = ItemList.Builder()
            .setNoItemsMessage(carContext.getString(R.string.car_folder_empty))

        folderTracks.take(20).forEach { track ->
            val prefix = if (track.id == currentId) "▶ " else ""
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("$prefix${track.displayTitle}")
                    .addText("${track.displayArtist} · ${track.formatBadge}")
                    .setOnClickListener {
                        runtime.playTrackById(track.id, autoPlay = true)
                        screenManager.showNowPlaying(carContext, runtime)
                    }
                    .build()
            )
        }

        val header = Header.Builder()
            .setStartHeaderAction(Action.BACK)
            .setTitle(folderTitle.ifBlank { carContext.getString(R.string.car_tab_folders) })
            .addEndHeaderAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.car_play_all))
                    .setIcon(
                        CarIcon.Builder(
                            IconCompat.createWithResource(carContext, R.drawable.ic_car_continue)
                        ).build()
                    )
                    .setOnClickListener {
                        runtime.playFolder(folderPath)
                        screenManager.showNowPlaying(carContext, runtime)
                    }
                    .build()
            )
            .build()

        return ListTemplate.Builder()
            .setHeader(header)
            .setSingleList(listBuilder.build())
            .build()
    }
}
