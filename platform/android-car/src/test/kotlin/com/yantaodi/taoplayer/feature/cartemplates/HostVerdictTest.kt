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

package com.yantaodi.taoplayer.feature.cartemplates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostVerdictTest {

    private val honda11 = "Honda/emu_pub_h_30a_g_car:11/AB0D0.230614.1|12496"

    @Test
    fun `never tried on any host is unknown`() {
        assertNull(HostVerdict.forHost(storedKey = null, storedUsable = false, currentKey = honda11))
    }

    @Test
    fun `verdict for the same host is reused`() {
        assertEquals(false, HostVerdict.forHost(honda11, storedUsable = false, currentKey = honda11))
        assertEquals(true, HostVerdict.forHost(honda11, storedUsable = true, currentKey = honda11))
    }

    @Test
    fun `host update from Play or an OTA retries`() {
        val hostUpdated = "Honda/emu_pub_h_30a_g_car:11/AB0D0.230614.1|15836"
        val ota = "Honda/emu_pub_h_30a_g_car:11/AB0D0.240101.1|12496"
        assertNull(HostVerdict.forHost(honda11, storedUsable = false, currentKey = hostUpdated))
        assertNull(HostVerdict.forHost(honda11, storedUsable = false, currentKey = ota))
    }

    @Test
    fun `only a page still in front at the timeout condemns the host`() {
        assertTrue(HostVerdict.timedOutInFront(carAppResumed = true))
        assertFalse(HostVerdict.timedOutInFront(carAppResumed = false))
    }
}
