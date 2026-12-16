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
import androidx.car.app.ScreenManager
import com.yantaodi.taoplayer.core.playback.TaoPlaybackRuntime

/**
 * Single entry point for showing Now Playing from any driving screen.
 *
 * - If Now Playing is already on top, nothing is pushed (it live-updates from the session/runtime).
 * - If Now Playing is somewhere lower in the stack (e.g. Browse → Now Playing → Folder), pop back
 *   to it instead of stacking a second copy. Each push costs one Car App "template step", so
 *   unbounded duplicates would eventually hit the host's step limit.
 * - Otherwise push a new one.
 */
internal fun ScreenManager.showNowPlaying(carContext: CarContext, runtime: TaoPlaybackRuntime) {
    when {
        top is DrivingPlaybackScreen -> top.invalidate()
        screenStack.any { it.marker == DrivingPlaybackScreen.MARKER } -> popTo(DrivingPlaybackScreen.MARKER)
        else -> push(DrivingPlaybackScreen(carContext, runtime))
    }
}

/**
 * Builds a deep-link back stack so Now Playing is never the root: the browse screen is pushed first
 * and Now Playing returned as the top screen. Without this, "Library" (popToRoot) and Back on a
 * Now Playing root had nowhere to go and the library was unreachable.
 */
internal fun ScreenManager.nowPlayingOverBrowse(carContext: CarContext, runtime: TaoPlaybackRuntime): Screen {
    push(DrivingBrowseScreen(carContext, runtime))
    return DrivingPlaybackScreen(carContext, runtime)
}
