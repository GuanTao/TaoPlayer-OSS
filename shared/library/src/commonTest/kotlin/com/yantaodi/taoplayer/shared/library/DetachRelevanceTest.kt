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

package com.yantaodi.taoplayer.shared.library

import kotlin.test.Test
import kotlin.test.assertEquals

class DetachRelevanceTest {

    private fun decide(detached: Int, mounted: Int?, active: Int?, usbActive: Boolean) =
        decideDetachAction(detached, mountedDeviceId = mounted, activeDeviceId = active, usbIsActiveSource = usbActive)

    @Test
    fun detachOfMountedDevice_fallsBack() {
        assertEquals(DetachAction.FALLBACK, decide(7, mounted = 7, active = 7, usbActive = true))
    }

    /** Regression: with two drives plugged in, pulling the idle one unmounted the playing one. */
    @Test
    fun detachOfOtherDeviceWhileOneIsMounted_isIgnored() {
        assertEquals(DetachAction.IGNORE, decide(9, mounted = 7, active = 7, usbActive = true))
    }

    @Test
    fun detachDuringMountOfThatDevice_fallsBack() {
        assertEquals(DetachAction.FALLBACK, decide(7, mounted = null, active = 7, usbActive = true))
    }

    @Test
    fun detachOfOtherDeviceDuringMount_isIgnored() {
        assertEquals(DetachAction.IGNORE, decide(9, mounted = null, active = 7, usbActive = true))
    }

    @Test
    fun nothingInFlight_dependsOnActiveSource() {
        assertEquals(DetachAction.FALLBACK, decide(3, mounted = null, active = null, usbActive = true))
        assertEquals(DetachAction.IGNORE, decide(3, mounted = null, active = null, usbActive = false))
    }

    /**
     * Regression: after switching from USB to local / demo the drive stays mounted. Pulling it
     * showed "USB disconnected" over the playing music and swapped a demo session for the local library.
     */
    @Test
    fun detachOfLingeringMountAfterSwitchingAway_isReleasedQuietly() {
        assertEquals(DetachAction.RELEASE_QUIETLY, decide(7, mounted = 7, active = 7, usbActive = false))
        assertEquals(DetachAction.RELEASE_QUIETLY, decide(7, mounted = 7, active = null, usbActive = false))
    }

    @Test
    fun otherDeviceAfterSwitchingAway_isIgnored() {
        assertEquals(DetachAction.IGNORE, decide(9, mounted = 7, active = 7, usbActive = false))
    }
}
