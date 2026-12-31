package org.olcbox.app.vpn

/**
 * What an Android VPN interface was established with. A session keeps one
 * interface for as long as this stays the same; another [TunSpec] needs another
 * interface, and gets it by a handover rather than by closing the first.
 */
data class TunSpec(
    val splitMode: String,
    val proxyApps: Set<String>,
    val bypassApps: Set<String>,
    /** The largest packet of it: [CoreTunnel.MTU] where the core serves it. */
    val mtu: Int = CoreTunnel.HEV_MTU
) {
    /** Whether the two leave the same apps out, whatever their packet size. */
    fun sameLists(other: TunSpec): Boolean = copy(mtu = other.mtu) == other
}

/**
 * The rules of a tun session, kept apart from the service so they can be read
 * and tested without a phone.
 *
 * A session begins at the first verified connection and ends when the user
 * disconnects. In between nothing closes the interface: while it is up, every
 * app routed into it has no other way out (Android blocks the family the
 * interface has no address for, and the Builder never allows a bypass), so a
 * transport that is restarting is a pause, not a moment of direct traffic.
 * Closing the interface to restart what is behind it was that moment.
 */
object TunnelSession {
    /**
     * Whether the interface that is up is a session's, to be held. From the
     * first verified connection on; from its first second when Android itself
     * asked for the VPN. Until then it belongs to a first connect, and a first
     * connect that fails, or is replaced by another choice before it has
     * carried anything, closes it: a hold there would be a phone without
     * network behind a server that never worked.
     */
    fun holdsInterface(interfaceUp: Boolean, verified: Boolean, startedBySystem: Boolean): Boolean =
        interfaceUp && (verified || startedBySystem)

    /**
     * Whether a start that calls itself a migration has anything to migrate. A
     * tun session that was never verified has not: the network arriving under a
     * first connect that began without one is still that first connect, and
     * ends as one, in an error with the interface closed, when the server does
     * not answer. Taken for a migration it was retried in place for ever,
     * behind an interface nothing had been verified through. Proxy mode holds
     * nothing and keeps its retries, and so does a VPN Android asked for.
     */
    fun migrates(isMigration: Boolean, tunMode: Boolean, verified: Boolean, startedBySystem: Boolean): Boolean =
        isMigration && (!tunMode || verified || startedBySystem)

    /**
     * Whether this start runs behind the interface that is already up: any
     * restart of a tun session, whoever asked for it. A first start has no
     * interface yet, or none that is held ([holdsInterface]), and proxy mode
     * never has one.
     */
    fun runsBehindTunnel(
        tunMode: Boolean,
        interfaceHeld: Boolean,
        isMigration: Boolean,
        isRestart: Boolean
    ): Boolean = tunMode && interfaceHeld && (isMigration || isRestart)

    /**
     * Whether Android itself is behind this start: always-on asked for the VPN,
     * or the process died under a session and Android gave it the start again
     * (a redelivered start). Either way nobody is at the screen to read a
     * failure, and the session is held from its first second.
     */
    fun startedBySystem(alwaysOnAction: Boolean, redelivered: Boolean): Boolean = alwaysOnAction || redelivered

    /**
     * Whether the interface goes up before the line, with nothing behind it.
     * For a start Android made: what the phone sends waits from the first
     * moment, and goes on waiting if the line does not come. A start a person
     * made keeps the other order, so that a server that never worked leaves no
     * phone without network.
     */
    fun raisesInterfaceFirst(tunMode: Boolean, startedBySystem: Boolean, interfaceUp: Boolean): Boolean =
        tunMode && startedBySystem && !interfaceUp

    /**
     * Whether the interface itself has to be replaced. Only when what it was
     * built with changed: split tunnelling edited while connected, or a move
     * between a line the core serves and one behind tun2socks, whose packet
     * sizes differ. A new transport of the same kind and a dead tun2socks fit
     * behind the interface that exists.
     */
    fun needsHandover(held: TunSpec?, wanted: TunSpec): Boolean = held != null && held != wanted

    /**
     * Whether a start that failed may end as a first connect does: an error on
     * screen, the interface closed, traffic as it was before the tap. Holding
     * there would leave a phone without network behind a server that never
     * worked. Not inside a session, and not when Android itself asked for the
     * VPN (always-on): the system expects it to exist, and under lockdown blocks
     * everything anyway.
     */
    fun mayFailOpen(behindTunnel: Boolean, isMigration: Boolean, startedBySystem: Boolean): Boolean =
        !behindTunnel && !isMigration && !startedBySystem

    /**
     * Whether a connect that ended takes the service down with it. Not while an
     * interface is up (the hold that keeps traffic from leaving outside the
     * VPN) and not for a VPN Android runs itself, which expects the service.
     */
    fun endsFailedSession(failed: Boolean, interfaceUp: Boolean, alwaysOn: Boolean): Boolean =
        failed && !interfaceUp && !alwaysOn
}
