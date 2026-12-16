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

import kotlin.time.TimeSource
import platform.Foundation.NSDate
import platform.Foundation.NSTimeZone
import platform.Foundation.localTimeZone
import platform.Foundation.timeIntervalSince1970

private val monotonicOrigin = TimeSource.Monotonic.markNow()

internal actual fun platformNowMs(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

internal actual fun platformTodayEpochDay(): Long {
    val now = NSDate()
    val localSeconds = now.timeIntervalSince1970.toLong() + NSTimeZone.localTimeZone.secondsFromGMTForDate(now)
    return floorDiv(localSeconds, 86_400L)
}

// Offset by one hour so values are far from 0 from the first call (see TaoClock.monotonicNanos).
internal actual fun platformMonotonicNanos(): Long =
    3_600_000_000_000L + monotonicOrigin.elapsedNow().inWholeNanoseconds

private fun floorDiv(a: Long, b: Long): Long {
    val q = a / b
    return if ((a % b != 0L) && ((a < 0L) != (b < 0L))) q - 1 else q
}
