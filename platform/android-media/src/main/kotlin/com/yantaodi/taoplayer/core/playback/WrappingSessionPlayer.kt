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

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * The player as session controllers (AAOS media center, steering wheel keys, Car App template) see
 * it.
 *
 * With repeat off or repeat one, ExoPlayer reports no next item at the end of the play order (and no
 * previous at its start), so Media3 drops COMMAND_SEEK_TO_NEXT: the media center hides its next
 * button and a steering wheel "next" is ignored. TaoPlayer's own rule (HUD, voice) is to wrap to the
 * other end of the play order instead. This keeps next / previous available whenever there is a
 * queue and routes them through the runtime's wrap-around seeks.
 */
@OptIn(UnstableApi::class)
internal class WrappingSessionPlayer(
    private val runtime: TaoPlaybackRuntime
) : ForwardingPlayer(runtime.player) {

    override fun getAvailableCommands(): Player.Commands {
        val commands = super.getAvailableCommands()
        if (mediaItemCount == 0) return commands
        return commands.buildUpon().addAll(*SKIP_COMMANDS).build()
    }

    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    override fun hasNextMediaItem(): Boolean = mediaItemCount > 0

    override fun hasPreviousMediaItem(): Boolean = mediaItemCount > 0

    override fun seekToNext() = runtime.seekToNextWrapping()

    override fun seekToNextMediaItem() = runtime.seekToNextWrapping()

    override fun seekToPrevious() = runtime.seekToPreviousWrapping()

    override fun seekToPreviousMediaItem() = runtime.seekToPreviousWrapping()

    private companion object {
        val SKIP_COMMANDS = intArrayOf(
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
        )
    }
}
