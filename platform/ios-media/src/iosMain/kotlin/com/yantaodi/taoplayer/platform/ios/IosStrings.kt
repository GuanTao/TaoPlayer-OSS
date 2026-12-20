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

package com.yantaodi.taoplayer.platform.ios

import com.yantaodi.taoplayer.shared.library.StorageStrings
import com.yantaodi.taoplayer.shared.playback.PlaybackStrings

// English texts for iOS. The storage texts differ where Android talks about the car's storage or
// the demo tracks (iOS has none until milestone I2). Chinese strings come with I2.

/** Storage status texts on iOS: "local" is the app's Documents folder. */
object IosStorageStrings : StorageStrings by StorageStrings.English {
    private fun tracks(count: Int) = if (count == 1) "1 track" else "$count tracks"
    override fun localLibrary() = "On this iPhone"
    override fun localReady(count: Int) = "Ready · ${tracks(count)}"
    override fun demoDefault() = "No music yet. Add files to TaoPlayer in the Files app, then rescan"
    override fun localEmpty() = "No audio files in TaoPlayer's folder yet. Add some in the Files app"
    override fun needAudioPermission() = "TaoPlayer cannot read its folder"
    override fun switchedToDemo() = "No built-in tracks on iOS yet"
}

/** Playback notices on iOS (same wording as Android's English resources). */
object IosPlaybackStrings : PlaybackStrings {
    override val startupPlayHeld = "Restoring your library. Playback starts once it is ready"
    override val autoplayCancelled = "Autoplay cancelled"
    override val usbRemoved = "USB drive removed. Your place is saved"
    override val usbLost = "USB connection lost. Paused, and your place is saved"
    override fun decodeSkipped(errorCodeName: String) = "Skipped a track that could not be decoded: $errorCodeName"
}
