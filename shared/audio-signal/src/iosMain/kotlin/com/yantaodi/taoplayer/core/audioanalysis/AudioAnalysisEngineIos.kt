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

package com.yantaodi.taoplayer.core.audioanalysis

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.get

/**
 * Zero-allocation hot path for an `AVAudioEngine` tap (iOS): downmixes [frameCount] frames of
 * non-interleaved float PCM (`AVAudioPCMBuffer.floatChannelData`, one pointer per channel, samples
 * in [-1f, 1f]) to mono. Called on the tap's thread; the iOS counterpart of the `ByteBuffer`
 * overload in jvmMain.
 */
@OptIn(ExperimentalForeignApi::class)
fun AudioAnalysisEngine.offerPcmFloat(
    channelData: CPointer<CPointerVar<FloatVar>>,
    frameCount: Int,
    channelCount: Int
) {
    if (!acceptsPcm) return
    val channels = channelCount.coerceAtLeast(1)
    val invChannels = 1f / channels
    for (frame in 0 until frameCount) {
        var sum = 0f
        for (ch in 0 until channels) {
            val samples = channelData[ch] ?: continue
            sum += samples[frame]
        }
        pushMono(sum * invChannels)
    }
}
