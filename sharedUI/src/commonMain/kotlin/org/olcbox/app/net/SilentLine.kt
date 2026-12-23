package org.olcbox.app.net

import org.olcbox.app.data.datasource.createProxyHttpClient
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.vpn.TrafficCounters

/**
 * Notices a server that falls silent in the middle of a session, on Android and
 * the desktop. The iPhone's tunnel has the same rule in Swift (`SilenceWatch`
 * in iosApp/PacketTunnel/SpareLines.swift): the numbers change together.
 *
 * Neither a running core nor the packets that come back say it. The tun's
 * bridge takes every connection itself and the core answers names itself, so
 * the machine sees replies whatever the server does. What it does not see is
 * content. A stretch in which it sent and next to nothing came back is a reason
 * to ask the server something, and only two questions in a row without an
 * answer, with no content between them, are a verdict. An idle machine asks
 * nothing.
 */
class SilentLine(private val answers: suspend () -> Boolean) {
    private var last: TrafficCounters? = null
    private var since: Long? = null
    private var sent = 0L
    private var received = 0L
    private var restUntil = 0L
    private var firstUnanswered: Long? = null

    /**
     * Takes a reading of the tun's counters, every [INTERVAL_MS] or so. Null
     * while there is nothing to hold against the server; otherwise its outage,
     * which began with the first question it left unanswered. The two questions
     * count as the first failed reconnect ([SessionFailover.due]).
     */
    suspend fun read(traffic: TrafficCounters?, now: () -> Long): SessionFailover.Outage? {
        val at = now()
        // The time a question takes is no silence of the machine's, so the second one
        // does not wait for a stretch; after a machine's sleep it is a first one again.
        val first = firstUnanswered?.takeIf { at - it in 0..DOUBT_MS }
        firstUnanswered = null
        if (traffic == null) return null
        when (see(traffic, at)) {
            Seen.Content -> return null
            Seen.Little -> if (first == null) return null
            Seen.Silence -> Unit
        }
        if (answers()) {
            clear()
            restUntil = now() + REST_AFTER_ANSWER_MS
            return null
        }
        if (first == null) {
            firstUnanswered = at
            return null
        }
        clear()
        return SessionFailover.Outage(startedAtMs = first, failedAttempts = 1)
    }

    private enum class Seen { Content, Little, Silence }

    private fun see(now: TrafficCounters, at: Long): Seen {
        val before = last
        last = now
        if (before == null) return Seen.Little
        val out = now.bytesOut - before.bytesOut
        val back = now.bytesIn - before.bytesIn
        // Less than nothing: another tun, which counts from nothing.
        if (out < 0 || back < 0 || back >= CONTENT_BYTES && back > out) {
            clear()
            return Seen.Content
        }
        val began = since?.takeIf { at - it in 0..STRETCH_MS }
        if (began == null) {
            since = at
            sent = out
            received = back
            return Seen.Little
        }
        sent += out
        received += back
        val silence = sent >= SENT_BYTES && received <= maxOf(sent, CONTENT_BYTES) &&
            at - began >= INTERVAL_MS && at >= restUntil
        return if (silence) Seen.Silence else Seen.Little
    }

    private fun clear() {
        since = null
        sent = 0
        received = 0
    }

    companion object {
        const val INTERVAL_MS = 10_000L

        /** Less than this in a stretch is what an idle machine keeps its connections open with. */
        const val SENT_BYTES = 1_024L

        /** What comes back from the bridge and the core with no server behind them is smaller. */
        const val CONTENT_BYTES = 4_096L

        /** How long one stretch is added up. */
        const val STRETCH_MS = 30_000L

        /** How long after a question without an answer the next is the second of the two. */
        const val DOUBT_MS = 60_000L

        /** A server that has just answered is not asked again for this long. */
        const val REST_AFTER_ANSWER_MS = 60_000L

        /**
         * The question: one small request through the session's own listener,
         * and where that brings nothing the check a connect ends with. The two
         * go to parties with nothing in common, so one that is down or blocked
         * at the exit is not taken for the server.
         */
        suspend fun answersThrough(proxy: SubscriptionFetchProxy): Boolean {
            val timeout = ChannelLatency.TIMEOUT_MS
            return ChannelLatency.measure(
                createProxyHttpClient(proxy, timeout, timeout, timeout, followRedirects = false), proxy
            ) != null ||
                TunnelVerifier.verify(proxy.host, proxy.port, proxy.username, proxy.password) != null
        }
    }
}
