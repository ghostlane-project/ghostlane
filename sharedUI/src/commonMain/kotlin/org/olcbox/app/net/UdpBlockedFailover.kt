package org.olcbox.app.net

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry

/**
 * What to connect through when a tunnel over UDP comes up and carries
 * nothing.
 *
 * A carrier that throttles or drops QUIC leaves the tunnel looking perfect:
 * the system says connected, the extension is alive, and its UDP sessions sit
 * waiting for packets that never arrive (ghostlane#27). Nothing here detects
 * that — that is the probe's job — but once it is known, the answer is the
 * same exit over a transport that rides TCP, or else the same country.
 */
object UdpBlockedFailover {

    /** Transports that do not depend on UDP surviving the carrier. */
    private val OVER_TCP = setOf(
        TransportKind.Reality,
        TransportKind.Xhttp,
        TransportKind.WebTunnel,
        TransportKind.Grpc,
        TransportKind.Tls,
        TransportKind.AnyTls
    )

    /**
     * Whether [location]'s line goes over UDP, so that a network that drops it
     * leaves a tunnel that carries nothing ([OutboundSpec.overUdp]). A relay
     * line is not asked: it has its own way out.
     */
    fun needsUdp(location: LocationConfig): Boolean =
        location.transportKind() != TransportKind.Relay && spec(location)?.overUdp == true

    /** Whether a session is to be asked: one by a list's rules has no one line to give up on. */
    fun asks(location: LocationConfig, byRules: Boolean): Boolean = !byRules && needsUdp(location)

    private fun spec(location: LocationConfig): OutboundSpec? = location.rawLink?.let { LinkParser.parse(it) }

    /** A kind that is TCP by itself, or MASQUE over HTTP/2. */
    private fun overTcp(location: LocationConfig): Boolean = location.transportKind() in OVER_TCP ||
        location.transportKind() == TransportKind.Masque && spec(location)?.overUdp == false

    /**
     * The entry to move to, or null when there is nothing to move to.
     *
     * The candidates are [failed]'s own transport group, the same exit, and
     * then the other lines of its country in the same list: many lists name the
     * transport in the middle ("Riga · Hy2 → 🇩🇪"), and then no line is of
     * its group by name. Of those the ones on the server [failed] dials come
     * first. Never another country, which the user did not choose. Each part is
     * in the order the app prefers transports, minus anything that rides UDP and
     * anything incomplete.
     */
    fun tcpAlternative(failed: LocationEntry, all: List<LocationEntry>): LocationEntry? {
        val sameExit = TransportSelector.orderCandidates(TransportGroup.siblings(failed, all))
        val server = TransportGroup.dialledHost(failed)
        val (sameServer, others) = TransportSelector.orderCandidates(TransportGroup.sameCountryExits(failed, all))
            .partition { TransportGroup.dialledHost(it) == server }
        return (sameExit + sameServer + others).firstOrNull { candidate ->
            candidate.storageId != failed.storageId &&
                overTcp(candidate.location) &&
                candidate.location.isComplete()
        }
    }
}
