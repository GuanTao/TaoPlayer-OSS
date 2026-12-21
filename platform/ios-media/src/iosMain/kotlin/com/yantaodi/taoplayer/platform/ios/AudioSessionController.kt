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

import com.yantaodi.taoplayer.shared.foundation.TaoLog
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionMediaServicesWereResetNotification
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.setActive
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue

/**
 * The app's `AVAudioSession` (docs/IOS.md, section 4.2): playback category, so audio continues
 * locked and in CarPlay; interruptions (calls, Siri, alarms) pause and resume when iOS says so; a
 * lost output (headphones unplugged, CarPlay disconnected) pauses. Main thread only.
 */
class AudioSessionController(
    private val isPlaying: () -> Boolean,
    private val pause: () -> Unit,
    private val play: () -> Unit
) {
    private val session = AVAudioSession.sharedInstance()
    private var resumeAfterInterruption = false
    private var started = false

    fun start() {
        if (started) return
        started = true
        activate()
        val center = NSNotificationCenter.defaultCenter
        val main = NSOperationQueue.mainQueue
        center.addObserverForName(AVAudioSessionInterruptionNotification, session, main) { note -> onInterruption(note) }
        center.addObserverForName(AVAudioSessionRouteChangeNotification, session, main) { note -> onRouteChange(note) }
        // The media server restarted (rare): the session must be set up again
        center.addObserverForName(AVAudioSessionMediaServicesWereResetNotification, session, main) { _ -> activate() }
    }

    private fun activate() {
        val categorySet = session.setCategory(AVAudioSessionCategoryPlayback, error = null)
        val activated = session.setActive(true, error = null)
        if (!categorySet || !activated) {
            TaoLog.w(TAG, "Audio session setup: category=$categorySet active=$activated")
        }
    }

    private fun onInterruption(note: NSNotification?) {
        val info = note?.userInfo ?: return
        when ((info[AVAudioSessionInterruptionTypeKey] as? NSNumber)?.unsignedIntegerValue) {
            AVAudioSessionInterruptionTypeBegan -> {
                resumeAfterInterruption = isPlaying()
                pause()
            }
            AVAudioSessionInterruptionTypeEnded -> {
                val options = (info[AVAudioSessionInterruptionOptionKey] as? NSNumber)?.unsignedIntegerValue ?: 0uL
                val shouldResume = (options and AVAudioSessionInterruptionOptionShouldResume) != 0uL
                if (resumeAfterInterruption && shouldResume) {
                    activate()
                    play()
                }
                resumeAfterInterruption = false
            }
        }
    }

    private fun onRouteChange(note: NSNotification?) {
        val reason = (note?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber)?.unsignedIntegerValue
        // iOS convention: pulling the headphones (or leaving the car) pauses instead of playing
        // out loud from the speaker
        if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable && isPlaying()) pause()
    }

    private companion object {
        const val TAG = "TaoAudioSession"
    }
}
