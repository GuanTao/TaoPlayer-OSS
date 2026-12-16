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

import kotlin.concurrent.Volatile

/**
 * Estimates how far the PCM tap runs AHEAD of what the listener actually hears.
 *
 * The tap sits in front of the AudioTrack buffer (+ HAL / DSP latency), so without compensation the
 * visualizer reacts a few hundred milliseconds before the sound. Each measurement compares:
 * - [processedMediaUs]: media time of the newest sample that went through the tap, and
 * - [playbackPositionUs]: the player's current (AudioTrack-timestamp interpolated) playout position,
 * both relative to the current media item.
 *
 * Measurements outside `0..maxLeadUs` are discarded instead of corrupting the estimate. They happen
 * around gapless transitions (the tap is already in the next item while the position is still in the
 * previous one) and right after seeks. The last good estimate is kept, since output latency is a
 * property of the device audio path and does not change per track.
 */
class OutputLatencyEstimator(
    private val maxLeadUs: Long = DEFAULT_MAX_LEAD_US,
    private val smoothing: Float = 0.25f
) {
    companion object {
        const val DEFAULT_MAX_LEAD_US = 1_500_000L
    }

    @Volatile
    var leadUs: Long = 0L
        private set

    private var hasEstimate = false

    /** Returns true if the measurement was accepted. Call from a single thread. */
    fun onMeasurement(processedMediaUs: Long, playbackPositionUs: Long): Boolean {
        val lead = processedMediaUs - playbackPositionUs
        if (lead < 0L || lead > maxLeadUs) return false
        leadUs = if (!hasEstimate) lead else leadUs + ((lead - leadUs) * smoothing).toLong()
        hasEstimate = true
        return true
    }
}
