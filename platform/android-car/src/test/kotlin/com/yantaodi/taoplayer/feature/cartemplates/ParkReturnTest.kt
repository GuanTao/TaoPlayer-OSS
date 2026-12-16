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

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkReturnTest {

    private val started = MutableStateFlow(false)
    private val bound = MutableStateFlow(false)
    private val restricted = MutableStateFlow(false)

    @Test
    fun `park before the page started returns once it starts`() = runTest {
        val done = async { ParkReturn.awaitParkedOnceStarted(started, bound, restricted) }
        // Cold start: the observer binds while the car has already parked, page not started yet
        bound.value = true
        runCurrent()
        assertFalse(done.isCompleted)
        started.value = true
        runCurrent()
        assertTrue(done.isCompleted)
    }

    @Test
    fun `unbound default false is not taken as parked`() = runTest {
        started.value = true
        val done = async { ParkReturn.awaitParkedOnceStarted(started, bound, restricted) }
        runCurrent()
        assertFalse(done.isCompleted)
        done.cancel()
    }

    @Test
    fun `waits while driving and returns on park`() = runTest {
        started.value = true
        restricted.value = true
        bound.value = true
        val done = async { ParkReturn.awaitParkedOnceStarted(started, bound, restricted) }
        runCurrent()
        assertFalse(done.isCompleted)
        restricted.value = false
        runCurrent()
        assertTrue(done.isCompleted)
    }
}
