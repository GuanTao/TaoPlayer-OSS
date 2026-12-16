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

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ExclusiveJobLauncherTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val launcher = ExclusiveJobLauncher(scope)

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun launchingNewJobCancelsPreviousJob() = runBlocking {
        val firstStarted = CompletableDeferred<Unit>()
        val first = launcher.launch {
            firstStarted.complete(Unit)
            CompletableDeferred<Unit>().await() // suspend forever
        }
        withTimeout(2_000) { firstStarted.await() }

        val second = launcher.launch { }
        withTimeout(2_000) { first.join() }

        assertTrue(first.isCancelled, "previous source job must be cancelled")
        second.join()
        assertTrue(second.isCompleted && !second.isCancelled)
    }

    /**
     * Regression for: a slow local scan started before a USB mount finished later and
     * overwrote the USB library. The stale job must never publish after a newer job started.
     */
    @Test
    fun staleSlowScanDoesNotOverwriteNewerSourceLibrary() = runBlocking {
        val library = MutableStateFlow("initial")
        val slowScanRunning = CountDownLatch(1)
        val releaseSlowScan = CountDownLatch(1)

        val slowLocalScan = launcher.launch {
            slowScanRunning.countDown()
            // Simulates a blocking (non-suspending) MediaStore/USB query that ignores cancellation
            releaseSlowScan.await(5, TimeUnit.SECONDS)
            ensureActive() // same guard the coordinator uses before publishing
            library.value = "local"
        }
        assertTrue(slowScanRunning.await(2, TimeUnit.SECONDS))

        val usbMount = launcher.launch { library.value = "usb" }
        usbMount.join()
        assertEquals("usb", library.value)

        releaseSlowScan.countDown()
        slowLocalScan.join()

        assertTrue(slowLocalScan.isCancelled)
        assertEquals("usb", library.value, "newer USB library must survive")
    }

    @Test
    fun jobLaunchingSuccessorFromInsideItselfKeepsSuccessorActive() = runBlocking {
        // Mirrors initialize()/probeUsbWithWakeBackoff() calling mountAndScanUsb() from within a source job
        val successorDone = CompletableDeferred<Unit>()
        var successor: Job? = null
        val parent = launcher.launch {
            successor = launcher.launch { successorDone.complete(Unit) }
        }
        parent.join()
        withTimeout(2_000) { successorDone.await() }
        assertSame(successor, launcher.currentJob)
    }

    @Test
    fun concurrentLaunchesLeaveExactlyOneSurvivor() = runBlocking {
        val jobs = (0 until 64).map {
            scope.async {
                launcher.launch {
                    CompletableDeferred<Unit>().await()
                }
            }
        }.map { it.await() }

        val active = jobs.count { it.isActive }
        assertEquals(1, active)
        assertSame(jobs.single { it.isActive }, launcher.currentJob)
    }

    /** The lock-free swap under real contention: many rounds of launches racing on 8 threads. */
    @Test
    fun concurrentLaunchesStressExactlyOneSurvivorEveryRound() = runBlocking {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        try {
            repeat(200) { round ->
                val roundScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val roundLauncher = ExclusiveJobLauncher(roundScope)
                val start = CountDownLatch(1)
                val futures = (0 until 32).map {
                    pool.submit<Job> {
                        start.await()
                        roundLauncher.launch { CompletableDeferred<Unit>().await() }
                    }
                }
                start.countDown()
                val jobs = futures.map { it.get(5, TimeUnit.SECONDS) }
                assertEquals(1, jobs.count { it.isActive }, "round $round")
                assertSame(jobs.single { it.isActive }, roundLauncher.currentJob, "round $round")
                roundScope.cancel()
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
