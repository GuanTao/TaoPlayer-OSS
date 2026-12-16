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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the Media3 platform token has been registered with the Car App host's
 * `MediaPlaybackManager` for the current car session.
 *
 * `MediaPlaybackTemplate` renders nothing useful until that registration succeeded. Registration is
 * asynchronous and can fail on some hosts, so Now Playing only switches to the media template once
 * this is true and otherwise shows its own Pane with playback controls.
 */
internal object CarMediaTokenState {
    private val _registered = MutableStateFlow(false)
    val registered: StateFlow<Boolean> = _registered.asStateFlow()

    fun markRegistered() {
        _registered.value = true
    }

    fun reset() {
        _registered.value = false
    }
}

/** Platform feature that AAOS builds declare when their templates host can render CAL media apps. */
internal const val FEATURE_TEMPLATES_HOST_MEDIA = "android.software.car.templates_host.media"

/**
 * Whether the host can render `MediaPlaybackTemplate`.
 *
 * Car App API level 8 alone is not enough: the Honda IVI (Android 13) templates host negotiates
 * API 8 but does not declare [FEATURE_TEMPLATES_HOST_MEDIA], logs "No presenter available for
 * template type: MediaPlaybackTemplate" and shows a black screen. Its `MediaPlaybackManager` also
 * fails without throwing (CAL only logs the host error), so a "registered" token proves nothing.
 */
internal fun hostSupportsMediaTemplates(carContext: CarContext): Boolean =
    carContext.carAppApiLevel >= 8 &&
        carContext.packageManager.hasSystemFeature(FEATURE_TEMPLATES_HOST_MEDIA)
