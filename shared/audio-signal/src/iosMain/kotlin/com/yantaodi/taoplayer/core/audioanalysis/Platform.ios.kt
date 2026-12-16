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

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** Spin lock: the guarded section only launches or cancels a coroutine and is never contended long. */
internal actual fun WorkerLock(): WorkerLock = SpinWorkerLock()

@OptIn(ExperimentalAtomicApi::class)
private class SpinWorkerLock : WorkerLock {
    private val locked = AtomicBoolean(false)

    override fun <T> withLock(block: () -> T): T {
        while (!locked.compareAndSet(expectedValue = false, newValue = true)) {
            // busy-wait
        }
        try {
            return block()
        } finally {
            locked.store(false)
        }
    }
}
