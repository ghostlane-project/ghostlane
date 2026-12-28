package org.olcbox.app.net

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.statement.readRawBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Whether traffic really crosses a transport, asked through the local SOCKS port
 * of that transport's core before any tunnel exists (smart connect).
 *
 * One small request is not enough. Russian DPI lets a TCP connection to a foreign
 * address carry its first 16-20 KB and then freezes it, silently, so a HEAD passes
 * exactly where browsing then stalls. The check asks for a 204 and then for 64 KB
 * whole, through the same client.
 *
 * A site that answers the second question with a refusal (403, 429) has turned the
 * exit's address away: the line carried its answer. So another site is asked.
 */
object TransportCheck {
    const val LATENCY_URL = ChannelLatency.URL
    const val BULK_URL = "https://speed.cloudflare.com/__down?bytes=65536"
    const val BULK_BYTES = 65_536

    /** Asked for the same when [BULK_URL] refuses: a file of 87 KB, never changed. */
    const val SPARE_BULK_URL = "https://ajax.googleapis.com/ajax/libs/jquery/3.7.1/jquery.min.js"
    const val TIMEOUT_MS = 10_000L
    private const val PASSED = ""

    /** What a miss calls the two questions: the log hides the names of hosts. */
    private const val SMALL = "the small request"
    private const val BULK = "the 64 KB request"
    private const val SPARE_BULK = "the 64 KB request to the spare site"
    private const val MAX_WHY = 160

    /** [client] is proxied through the candidate's core; its owner closes it. */
    suspend fun passes(client: HttpClient): Boolean = miss(client) == null

    /**
     * Why the transport does not pass, for the log, or null when it does. A line that
     * carries nothing and a test site that turned this address away look alike to who
     * waits for the verdict, and only one of them is the line's fault.
     */
    suspend fun miss(client: HttpClient): String? {
        var asked = SMALL
        return try {
            val said = withTimeoutOrNull(TIMEOUT_MS) {
                val head = client.head(LATENCY_URL) { header("Cache-Control", "no-cache, no-store") }
                if (head.status.value != 204) return@withTimeoutOrNull "$asked was answered ${head.status.value}"
                var refused = PASSED
                for ((name, url) in listOf(BULK to BULK_URL, SPARE_BULK to SPARE_BULK_URL)) {
                    asked = name
                    val bulk = client.get(url) { header("Cache-Control", "no-cache, no-store") }
                    if (bulk.status.value !in 200..299) {
                        refused = "$asked was answered ${bulk.status.value}"
                        continue
                    }
                    val got = bulk.readRawBytes().size
                    return@withTimeoutOrNull if (got < BULK_BYTES) "$asked brought $got of $BULK_BYTES bytes" else PASSED
                }
                refused
            } ?: "$asked did not finish in $TIMEOUT_MS ms"
            said.takeIf { it != PASSED }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "$asked: ${e::class.simpleName}: ${e.message.orEmpty().take(MAX_WHY)}"
        }
    }
}

/**
 * Whether the network is in "whitelist" mode, as Russian mobile networks are during
 * a shutdown: only whitelisted domestic services answer. Asked directly, outside
 * any tunnel, of one foreign and one domestic address at once. Foreign silent and
 * domestic answering is the pattern; anything else (both answer, both silent, an
 * offline phone) is not, so a wrong answer only reorders smart connect's steps.
 */
object WhitelistCheck {
    const val FOREIGN_URL = ChannelLatency.URL
    const val DOMESTIC_URL = "https://ya.ru/"
    const val TIMEOUT_MS = 4_000L

    /** [client] goes out directly; its owner closes it. */
    suspend fun detect(client: HttpClient): Boolean = coroutineScope {
        val foreign = async { answers(client, FOREIGN_URL) }
        val domestic = async { answers(client, DOMESTIC_URL) }
        // A foreign answer settles it: the domestic one is not waited for.
        if (foreign.await()) {
            domestic.cancel()
            false
        } else {
            domestic.await()
        }
    }

    private suspend fun answers(client: HttpClient, url: String): Boolean = try {
        withTimeoutOrNull(TIMEOUT_MS) { client.head(url).status.value in 200..399 } ?: false
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}
