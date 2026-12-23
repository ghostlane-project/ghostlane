package org.olcbox.app.net

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import org.olcbox.app.data.datasource.createProxyHttpClient
import org.olcbox.app.data.datasource.withProxyAuthentication
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource

/** What the far end of the tunnel looks like from the internet. */
data class TunnelExit(
    val ip: String,
    /** ISO country of the exit, when the probe reports one. */
    val country: String?
) {
    /**
     * Short form for the status line. Long IPv6 exits are shortened from the middle:
     * the tail is what distinguishes two addresses from the same block, so cutting it
     * off would make the exit unrecognisable.
     */
    fun label(): String {
        val shortIp = if (ip.length > MAX_IP_CHARS) {
            ip.take(HEAD_CHARS) + "…" + ip.takeLast(TAIL_CHARS)
        } else {
            ip
        }
        return listOfNotNull(country, shortIp).joinToString(" · ")
    }

    private companion object {
        const val MAX_IP_CHARS = 30
        const val HEAD_CHARS = 12
        const val TAIL_CHARS = 8
    }
}

/**
 * A probe that brought no exit back: which one, what it said, and how long it
 * took to say it. A refusal is said at once, and silence takes the whole wait.
 */
data class ProbeFailure(val url: String, val reason: String, val tookMs: Long)

/**
 * Confirms that traffic actually reaches the internet through the tunnel, instead
 * of trusting that the steps we ran succeeded.
 *
 * Every connect failure seen in the field reported "connected": a core whose port
 * collided with the PAC server, a hysteria2 outbound rejected at TLS, a browser that
 * never used the proxy at all. In each case the app had run its steps and said so,
 * while nothing reached the internet. The only honest signal is a request that comes
 * back.
 *
 * The probe goes THROUGH the tunnel by construction, so censorship where the user
 * sits cannot produce a false negative — only a genuinely broken tunnel can.
 */
object TunnelVerifier {

    /**
     * Cloudflare's trace endpoint: a few hundred bytes, no API key, reachable from
     * anywhere the tunnel exits, and it reports the exit country as well as the
     * address — which is what makes the exit visible in the UI at all.
     */
    const val PROBE_URL = "https://1.1.1.1/cdn-cgi/trace"

    /**
     * Same endpoint reached by name instead of by address. Some networks and some
     * exits blackhole 1.1.1.1 specifically; a tunnel that works must not be called
     * dead because one address is unreachable from the far end.
     */
    const val FALLBACK_PROBE_URL = "https://cloudflare.com/cdn-cgi/trace"

    val DEFAULT_PROBE_URLS = listOf(PROBE_URL, FALLBACK_PROBE_URL)

    const val DEFAULT_TIMEOUT_MS = 8_000L

    /** What a probe says that was answered, by something that is not the trace. */
    const val NO_ADDRESS_IN_ANSWER = "the answer names no address"

    /**
     * Parses the `key=value` lines Cloudflare returns. Kept pure and separate from
     * the request so the format is covered by tests without a network.
     */
    fun parseTrace(body: String): TunnelExit? {
        var ip: String? = null
        var loc: String? = null
        body.lineSequence().forEach { line ->
            val key = line.substringBefore('=', missingDelimiterValue = "")
            val value = line.substringAfter('=', missingDelimiterValue = "").trim()
            when (key.trim()) {
                "ip" -> if (value.isNotBlank()) ip = value
                "loc" -> if (value.isNotBlank() && value != "XX") loc = value
            }
        }
        return ip?.let { TunnelExit(ip = it, country = loc) }
    }

    /**
     * Runs the probe through the given local SOCKS proxy. Returns null when the
     * tunnel did not carry the request — the caller decides how loudly to say so.
     *
     * The URLs are tried in order and the first answer wins, so one unreachable
     * endpoint cannot condemn a working tunnel. [probeUrls] is also how tests point
     * the probe at a local server; production callers leave it alone.
     *
     * [onFailure] is told of every probe that brought no exit back, as it
     * fails. Null alone could not be read: a listener that refuses at once
     * because it is not there yet, and a far end that says nothing for the
     * whole wait, are different news for whoever has to act on them.
     */
    suspend fun verify(
        socksHost: String,
        socksPort: Int,
        username: String = "",
        password: String = "",
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        probeUrls: List<String> = DEFAULT_PROBE_URLS,
        onFailure: (ProbeFailure) -> Unit = {}
    ): TunnelExit? {
        val proxy = SubscriptionFetchProxy(
            host = socksHost,
            port = socksPort,
            username = username,
            password = password
        )
        val client = createProxyHttpClient(
            subscriptionProxy = proxy,
            connectTimeoutMs = timeoutMs,
            requestTimeoutMs = timeoutMs,
            socketTimeoutMs = timeoutMs
        )
        return try {
            // SOCKS credentials reach the client through the platform authenticator,
            // the same route subscription downloads use — passing them to the proxy
            // description alone does nothing. olcRTC's local proxy is the one that
            // demands a login, so without this a working olcRTC tunnel would fail
            // its own verification and be reported as dead.
            withProxyAuthentication(proxy) { firstAnswer(client, probeUrls, onFailure) }
        } catch (e: CancellationException) {
            // A superseded connect must stay cancelled, not be reported as a dead
            // tunnel — CancellationException is an Exception and would be swallowed
            // by the catch below.
            throw e
        } catch (_: Exception) {
            null
        } finally {
            client.close()
        }
    }

    /**
     * The same probe with no proxy in front of it, for a platform where the
     * tunnel belongs to the system: our own request already rides it, and
     * there is no local listener to point at.
     *
     * This is how a tunnel that the system calls up but that carries nothing
     * is caught — an iOS Hysteria2 session on a carrier that kills UDP keeps
     * its NEVPN status and moves no bytes (ghostlane#27).
     */
    suspend fun verifySystemTunnel(
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        probeUrls: List<String> = DEFAULT_PROBE_URLS
    ): TunnelExit? {
        val client = createProxyHttpClient(
            subscriptionProxy = null,
            connectTimeoutMs = timeoutMs,
            requestTimeoutMs = timeoutMs,
            socketTimeoutMs = timeoutMs
        )
        return try {
            firstAnswer(client, probeUrls, onFailure = {})
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            client.close()
        }
    }

    /** How long one address is waited for before the next is asked beside it. */
    internal const val NEXT_URL_AFTER_MS = 2_000L

    /**
     * The first URL that answers with a trace wins, so one unreachable
     * endpoint cannot condemn a working tunnel, nor hold it up: the next is
     * asked when one failed, or beside it after [NEXT_URL_AFTER_MS] of
     * silence. Each one that does not answer is reported as it fails.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun firstAnswer(
        client: HttpClient,
        probeUrls: List<String>,
        onFailure: (ProbeFailure) -> Unit
    ): TunnelExit? = coroutineScope {
        val answers = Channel<Any>(Channel.UNLIMITED)
        val waiting = ArrayDeque(probeUrls)
        val asked = mutableListOf<Job>()
        var running = 0

        fun askNext() {
            val url = waiting.removeFirstOrNull() ?: return
            running++
            asked += launch { answers.send(ask(client, url)) }
        }

        askNext()
        var exit: TunnelExit? = null
        while (exit == null && running > 0) {
            val answer = select<Any?> {
                answers.onReceive { it }
                if (waiting.isNotEmpty()) onTimeout(NEXT_URL_AFTER_MS) { null }
            }
            when (answer) {
                null -> askNext()
                is TunnelExit -> exit = answer
                is ProbeFailure -> {
                    running--
                    onFailure(answer)
                    askNext()
                }
            }
        }
        asked.forEach { it.cancel() }
        exit
    }

    /** One URL's answer: a [TunnelExit], or the [ProbeFailure] that says why there is none. */
    private suspend fun ask(client: HttpClient, url: String): Any {
        val asked = TimeSource.Monotonic.markNow()
        val reason = try {
            parseTrace(client.get(url).bodyAsText())?.let { return it }
            NO_ADDRESS_IN_ANSWER
        } catch (e: CancellationException) {
            // A timeout of the client's own is one too, and is an answer: only
            // this probe's own end is passed on.
            currentCoroutineContext().ensureActive()
            reasonOf(e)
        } catch (e: Exception) {
            reasonOf(e)
        }
        return ProbeFailure(url, reason, asked.elapsedNow().inWholeMilliseconds)
    }

    /** What an exception says, and what stands behind it when that says more. */
    private fun reasonOf(e: Throwable): String {
        fun said(t: Throwable) = listOfNotNull(t::class.simpleName, t.message?.takeIf { it.isNotBlank() }).joinToString(": ")
        val own = said(e)
        val behind = e.cause?.takeIf { it !== e }?.let(::said)?.takeIf { it.isNotBlank() && it !in own }
        return (if (behind != null) "$own (behind it: $behind)" else own).ifBlank { "no reason given" }.take(MAX_REASON_CHARS)
    }

    private const val MAX_REASON_CHARS = 220

}
