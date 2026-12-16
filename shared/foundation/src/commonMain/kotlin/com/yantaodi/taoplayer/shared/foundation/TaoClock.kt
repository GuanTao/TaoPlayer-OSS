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

package com.yantaodi.taoplayer.shared.foundation

/** Wall-clock and monotonic time for shared code (replaces `System.currentTimeMillis`, `System.nanoTime`, `LocalDate.now`). */
object TaoClock {
    /** Milliseconds since the Unix epoch (`System.currentTimeMillis()` on the JVM). */
    fun nowMs(): Long = platformNowMs()

    /** Days since 1970-01-01 of today's date in the device's time zone (`LocalDate.now().toEpochDay()`). */
    fun todayEpochDay(): Long = platformTodayEpochDay()

    /**
     * Monotonic nanoseconds; only differences are meaningful. Well above 0 from the first call
     * (`System.nanoTime()` on the JVM / Android), so callers may use 0 as "never".
     */
    fun monotonicNanos(): Long = platformMonotonicNanos()
}

internal expect fun platformNowMs(): Long
internal expect fun platformTodayEpochDay(): Long
internal expect fun platformMonotonicNanos(): Long
