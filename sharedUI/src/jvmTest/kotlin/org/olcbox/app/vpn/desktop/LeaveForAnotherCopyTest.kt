package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertTrue

class LeaveForAnotherCopyTest {

    /** `exit` runs the shutdown hook and waits for it; the hook takes the lock the start holds. */
    @Test fun theStartLetsItsLockGoSoThatTheExitCanFinish() {
        val lock = Mutex()
        val left = CountDownLatch(1)
        val exit = {
            runBlocking { lock.withLock { } }
            left.countDown()
        }
        runBlocking {
            launch(Dispatchers.IO) {
                try {
                    lock.withLock { leaveForAnotherCopy(exit) }
                } catch (_: CancellationException) {
                    // What the manager does with a cancelled start.
                }
            }
        }
        assertTrue(left.await(5, TimeUnit.SECONDS), "the exit is still waiting for the start")
    }
}
