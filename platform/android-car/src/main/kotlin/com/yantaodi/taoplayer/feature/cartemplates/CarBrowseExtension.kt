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
import androidx.car.app.model.ItemList
import androidx.car.app.model.Tab
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime
import kotlinx.coroutines.flow.Flow

/**
 * Car App browse tabs an extension module adds in front of the open ones (docs/ARCHITECTURE.md,
 * extension point 3: the closed "Recommended" tab). Main thread.
 */
interface CarBrowseExtension {
    /** The tab of browse root section [sectionId], or null if the section is not this extension's. */
    fun tab(carContext: CarContext, sectionId: String): Tab?

    /**
     * Fills [list] for the tab with [tabContentId] (at most [maxItems] rows); false if the tab is
     * not this extension's. Rows that play should open Now Playing with [showNowPlaying].
     */
    fun fillTab(screen: Screen, tabContentId: String, list: ItemList.Builder, maxItems: Int): Boolean

    /** Emits whenever this extension's rows change (compared with equals). */
    val changes: Flow<Any?>

    companion object {
        @Volatile
        private var factory: ((TaoPlaybackRuntime) -> CarBrowseExtension)? = null
        @Volatile
        private var created: CarBrowseExtension? = null

        /** Installs the extension module's tabs. Once per process, in Application.onCreate. */
        fun install(factory: (TaoPlaybackRuntime) -> CarBrowseExtension) {
            check(this.factory == null) { "A car browse extension is installed already" }
            this.factory = factory
        }

        /** The installed extension (one per process), or null in the open build. */
        fun of(runtime: TaoPlaybackRuntime): CarBrowseExtension? {
            created?.let { return it }
            val f = factory ?: return null
            return synchronized(this) { created ?: f(runtime).also { created = it } }
        }
    }
}

/** Opens Now Playing from an extension's row (see the internal [showNowPlaying]). */
fun Screen.showNowPlaying(runtime: TaoPlaybackRuntime) = screenManager.showNowPlaying(carContext, runtime)
