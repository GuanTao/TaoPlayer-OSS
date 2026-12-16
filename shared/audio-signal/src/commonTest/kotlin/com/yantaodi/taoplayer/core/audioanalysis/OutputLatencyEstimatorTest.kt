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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OutputLatencyEstimatorTest {

    @Test
    fun firstValidMeasurementIsAdoptedDirectly() {
        val est = OutputLatencyEstimator()
        assertTrue(est.onMeasurement(processedMediaUs = 10_300_000L, playbackPositionUs = 10_000_000L))
        assertEquals(300_000L, est.leadUs)
    }

    @Test
    fun laterMeasurementsAreSmoothed() {
        val est = OutputLatencyEstimator(smoothing = 0.25f)
        est.onMeasurement(1_300_000L, 1_000_000L) // 300 ms
        est.onMeasurement(2_400_000L, 2_000_000L) // 400 ms -> 300 + 0.25 * 100
        assertEquals(325_000L, est.leadUs)
    }

    /** Gapless transition: tap already in the next item (small time) while playout is near the end. */
    @Test
    fun negativeLeadIsRejectedAndEstimateKept() {
        val est = OutputLatencyEstimator()
        est.onMeasurement(5_250_000L, 5_000_000L)
        assertFalse(est.onMeasurement(processedMediaUs = 120_000L, playbackPositionUs = 241_800_000L))
        assertEquals(250_000L, est.leadUs)
    }

    @Test
    fun implausiblyLargeLeadIsRejected() {
        val est = OutputLatencyEstimator(maxLeadUs = 1_500_000L)
        assertFalse(est.onMeasurement(processedMediaUs = 9_000_000L, playbackPositionUs = 1_000_000L))
        assertEquals(0L, est.leadUs)
    }
}
