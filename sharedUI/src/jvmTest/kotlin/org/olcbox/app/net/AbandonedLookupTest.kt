package org.olcbox.app.net

import kotlinx.coroutines.runBlocking
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.vpn.desktop.engine.host.HostServerNames
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * A name lookup blocks its thread and no cancelling shortens it. A server that
 * was found must not wait for one to end.
 */
class AbandonedLookupTest {
    private fun line(id: String) = LocationEntry.from(id, LocationConfig(name = id, id = id), subscriptionUrl = null)

    @Test fun aLookupThatHangsDoesNotHoldTheWinnerUp() = runBlocking {
        val release = CountDownLatch(1)
        val names = HostServerNames(
            beside = { _, _, _ -> emptyList() },
            ask = { _, _ -> emptyList() },
            system = { release.await(30, TimeUnit.SECONDS); emptyList() },
        )
        try {
            val own = line("own")
            val far = line("far")
            val started = TimeSource.Monotonic.markNow()
            val asked = SmartConnect.firstThroughBeyond(listOf(own), listOf(far), { true }, { _, _ -> }) {
                if (it == own) {
                    // As a probe has it: a name that is not found, or given up on, is a line that does not pass.
                    runCatching { names.address("hangs.example", null, null) }.isSuccess
                } else {
                    true
                }
            }
            assertEquals(SmartConnect.Asked.Through(far), asked)
            assertTrue(started.elapsedNow() < 15.seconds, "waited for the lookup: ${started.elapsedNow()}")
        } finally {
            release.countDown()
        }
    }
}
