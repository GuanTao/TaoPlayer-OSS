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

import androidx.lifecycle.ViewModelProvider
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime
import com.yantaodi.taoplayer.feature.visualizer.AtmospherePreferencesRepository
import com.yantaodi.taoplayer.feature.visualizer.VisualizerHostActivity
import com.yantaodi.taoplayer.feature.visualizer.VisualizerViewModel

/**
 * The reference app's parked screen: the same stage as the full app, with no extension
 * ([com.yantaodi.taoplayer.feature.visualizer.StageExtension.NONE]): album art, cabin light and
 * timbre palettes and the library drawer, without mood, recommendations or scenes.
 */
class VisualizerActivity : VisualizerHostActivity() {
    override fun visualizerViewModelFactory(): ViewModelProvider.Factory = factory(this)

    private companion object {
        // One per process, like the full app's container
        @Volatile
        private var instance: VisualizerViewModel.Factory? = null

        fun factory(activity: VisualizerActivity): VisualizerViewModel.Factory =
            instance ?: synchronized(this) {
                instance ?: VisualizerViewModel.Factory(
                    TaoPlaybackRuntime.getInstance(activity.application),
                    AtmospherePreferencesRepository(activity.application)
                ).also { instance = it }
            }
    }
}
