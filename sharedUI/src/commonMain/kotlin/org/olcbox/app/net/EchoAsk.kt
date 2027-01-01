package org.olcbox.app.net

import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * How a server is asked for an echo where one echo is one packet, which is the iPhone.
 *
 * One packet said too much. When a list is measured several leave at the same moment, over a network that
 * is only waking up, and the first of them was lost on both networks it was tried on: a working server at
 * the top of the list read as silent. Those beside it were answered, with the waking up in their figures,
 * two or three times the real way. "Lowest latency" ranks by these figures, so the first servers of a list
 * went to its end.
 *
 * So silence is asked about once more, and a figure from the first moment after a pause is taken again.
 * [echo] sends one packet and waits no longer than it is told: milliseconds, or a negative number for what
 * went wrong, [SILENT] when nothing came back.
 */
internal class EchoAsk(
    private val clock: TimeSource = TimeSource.Monotonic,
    private val echo: suspend (host: String, timeoutMs: Long) -> Long,
) {
    /** When a server last answered. Several rows are measured at once, and the answer of any of them will do. */
    @Volatile
    private var answered: TimeMark? = null

    suspend fun measure(host: String): Long {
        val awake = answered?.let { it.elapsedNow() < AWAKE } ?: false
        val first = echo(host, FIRST_MS)
        val figure = when {
            first == SILENT -> echo(host, SECOND_MS)
            first >= 0 && !awake -> echo(host, FIRST_MS).let { if (it in 0..first) it else first }
            else -> first
        }
        if (figure >= 0) answered = clock.markNow()
        return figure
    }

    companion object {
        const val SILENT = -1L

        /** What a server has for its answer in all. Anything slower is not a usable exit. */
        const val LIMIT_MS = 3_000L
        private const val FIRST_MS = 1_000L
        private const val SECOND_MS = LIMIT_MS - FIRST_MS

        /** How long a radio stays up after it was used. */
        private val AWAKE = 10.seconds
    }
}
