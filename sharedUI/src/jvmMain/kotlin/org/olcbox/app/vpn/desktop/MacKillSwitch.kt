package org.olcbox.app.vpn.desktop

import org.olcbox.app.vpn.DesktopMode
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC_MAC
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.shownUnderKillSwitch

/**
 * The Mac tunnel's hold and its kill switch: what keeps the Mac's traffic from
 * going beside the tunnel. Every tunnel has the hold behind it. The kill switch
 * is that the hold stays when the tunnel's own process dies, when the app is
 * gone, and on the way from one tunnel to the next.
 *
 * The leak. On a Mac the tun and every route through it belong to the tunnel's
 * process and go with it, however it ends: killed outright, the interface is
 * gone and the default route underneath carries everything again, at once
 * (measured on macOS 26; the comment that said such a Mac has no network until
 * it is restarted was wrong). A core or an engine that dies does not do this
 * ([LineSupervision]): the tun stays and points at a port nobody listens on.
 *
 * The hold is the packet filter's, loaded by the tunnel helper, which is the
 * one part of the app that is root (`TrafficHold` in the helper has the rules
 * and why each is there). It lets out what is routed into the tunnel's
 * interface; what runs in the tunnel's group, which is every line's way out;
 * the lease; and the local network by its private ranges, ports 53 and 853
 * aside. Everything else is refused, to the program that sent it, at once.
 *
 * What it holds, then: every program's traffic that would have gone to the
 * internet beside the tunnel, root's included, and another VPN's with it. What
 * it does not: the local network, which the Mac tunnel has never carried
 * either. And it is rules in the kernel, so it holds for as long as they
 * stand: not across a restart of the Mac.
 *
 * Without the switch it goes with the tunnel: at a Disconnect, when the app is
 * gone, and a moment after the tunnel died. A session the app starts again, for
 * another setting or line, keeps it until the next tunnel is up or has failed.
 * The kill switch's is taken away by three things: a Disconnect, the switch
 * turned off, and the helper being stopped by the system (switched off in Login
 * Items, the app deleted). Unlike on Linux none of them asks for a password, so the switch
 * turned off takes effect at once, under a running tunnel too. A tunnel that
 * died, a Cancel, a quit from a held state, a reconnect that fails: none of
 * those removes it. Nor does a session that is restarted in full into another
 * tunnel, for another routing: the block is kept across the restart, and the
 * new tunnel comes up behind it. Restarted as a proxy's, it goes with the
 * tunnel ([keptForWhatComesNext]).
 *
 * Behind the hold, nothing of a line gets out except in the tunnel's group. A
 * line binds its sockets to the interface that carries the internet, which
 * this system routes beside any tunnel, so what the app starts itself would
 * leave in its own name and be refused. So on a Mac in tunnel mode the helper
 * runs every line's program, a room's engine and a core alike, in the group
 * the hold lets out, and a helper that cannot is not connected with.
 */
internal object MacKillSwitch {
    /**
     * What the user is shown for [status] while the block stands with no tunnel
     * in front of it ([holdsTraffic]): [shownUnderKillSwitch], in a Mac's
     * words, which name no password.
     */
    fun shown(status: VpnStatus, holdsTraffic: Boolean): VpnStatus =
        shownUnderKillSwitch(status, holdsTraffic, KILL_SWITCH_HOLDS_TRAFFIC_MAC)

    /**
     * Whether the block under a verified session's tunnel is kept when that
     * tunnel is taken down by anything but a Disconnect: only with the switch
     * still on, and only when what comes next is a tunnel again, by the mode
     * the user has chosen now ([nextMode]).
     *
     * A proxy has no tunnel for a block to stand behind. Kept across a change
     * to proxy mode, the block would refuse the proxy's own line, and the
     * Mac would have no network for a setting having been changed.
     */
    fun keptForWhatComesNext(switchOn: Boolean, nextMode: DesktopMode): Boolean =
        switchOn && nextMode == DesktopMode.MacTun
}
