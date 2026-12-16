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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Keeps at most ONE job alive: launching a new job cancels the previous one first.
 *
 * Used for storage source switches (USB mount/scan, local scan, demo fallback, detach fallback) so
 * a slow, older source job can never finish later and overwrite the library of a newer source.
 * Thread-safe: callers include IO coroutines and the main-thread USB broadcast receiver.
 *
 * Lock-free (common code has no `synchronized`): each launch swaps itself in and cancels the job it
 * replaced. Of concurrent launches the one swapped in last is never cancelled; every earlier one is
 * cancelled by its successor, before or right after its start (a cancelled LAZY job never runs).
 */
@OptIn(ExperimentalAtomicApi::class)
class ExclusiveJobLauncher(private val scope: CoroutineScope) {
    private val activeJob = AtomicReference<Job?>(null)

    fun launch(block: suspend CoroutineScope.() -> Unit): Job {
        // LAZY so the job is the active one before its block can run (and possibly launch a successor)
        val job = scope.launch(start = CoroutineStart.LAZY, block = block)
        activeJob.exchange(job)?.cancel()
        job.start()
        return job
    }

    val currentJob: Job?
        get() = activeJob.load()
}
