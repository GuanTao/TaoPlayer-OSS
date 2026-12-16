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

import androidx.annotation.StringRes
import androidx.media3.common.Player
import androidx.media3.session.CommandButton

/**
 * What the session's shuffle / repeat buttons show for the player's current mode (icon, label, and
 * the custom command they send). Kept free of Android framework calls so it can be unit tested.
 * The visualizer HUD uses the same wording for its own buttons.
 */
object PlaybackModeButtons {

    data class Spec(val action: String, val icon: @CommandButton.Icon Int, @StringRes val label: Int)

    fun shuffle(enabled: Boolean) = if (enabled) {
        Spec(TaoMediaCommands.ACTION_TOGGLE_SHUFFLE, CommandButton.ICON_SHUFFLE_ON, R.string.mode_shuffle_on)
    } else {
        Spec(TaoMediaCommands.ACTION_TOGGLE_SHUFFLE, CommandButton.ICON_SHUFFLE_OFF, R.string.mode_shuffle_off)
    }

    fun repeat(@Player.RepeatMode repeatMode: Int) = when (repeatMode) {
        Player.REPEAT_MODE_ONE -> Spec(TaoMediaCommands.ACTION_CYCLE_REPEAT, CommandButton.ICON_REPEAT_ONE, R.string.mode_repeat_one)
        Player.REPEAT_MODE_OFF -> Spec(TaoMediaCommands.ACTION_CYCLE_REPEAT, CommandButton.ICON_REPEAT_OFF, R.string.mode_repeat_off)
        else -> Spec(TaoMediaCommands.ACTION_CYCLE_REPEAT, CommandButton.ICON_REPEAT_ALL, R.string.mode_repeat_all)
    }
}
