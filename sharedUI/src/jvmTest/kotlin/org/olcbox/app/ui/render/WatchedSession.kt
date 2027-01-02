package org.olcbox.app.ui.render

import kotlinx.coroutines.runBlocking
import org.olcbox.app.util.nowMillis
import org.olcbox.app.vpn.TrafficCounters

/** A clock that stands until a test moves it. */
internal class HandClock(var now: Long = nowMillis()) : () -> Long {
    override fun invoke(): Long = now
}

/**
 * What a second of a session carried, down and up: it ends in the middle of a video, so the newest bars
 * are the tall ones, beside the figures.
 */
internal fun carriedIn(second: Int): Pair<Long, Long> = when {
    second < 6 -> 500L to 350L
    second < 10 -> 4_200_000L + second * 300_000L to 96_000L
    second < 17 -> 22_400L to 11_100L
    second < 23 -> 600_000L to 2_780_000L + (second % 3) * 410_000L
    second < 27 -> 11_800L to 9_900L
    else -> 11_650_000L + (second % 5) * 1_240_000L to 252_000L + (second % 3) * 28_000L
}

/** Puts three quarters of a minute of the session on record at once, as if somebody had watched it. */
internal fun AppFixture.Models.watched(tunnel: RulesTunnel, clock: HandClock) = runBlocking {
    var received = 2_350_000_000L
    var sent = 492_000_000L
    tunnel.traffic = { TrafficCounters(received, sent) }
    home.trafficSessionIs(tunnel.connectedSince.value)
    home.sampleTraffic()
    repeat(45) { second ->
        val (down, up) = carriedIn(second)
        received += down
        sent += up
        clock.now += 1_000
        home.sampleTraffic()
    }
}
