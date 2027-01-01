package org.olcbox.app.vpn.desktop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.SocksLogin

/**
 * What the app and the root daemon say to each other: one JSON object per line,
 * one reply per request, connection closed after it.
 *
 * Line-delimited rather than length-prefixed because every message here is small
 * and because a person debugging this can type one into `nc -U` and read the
 * answer. That has already been worth more than the framing it gives up.
 */
internal sealed interface DaemonReply {
    /** Whether the helper's hold stands (`MacKillSwitch`), which either reply says. */
    val holds: Boolean

    data class Ok(
        val state: String,
        val pid: Int?,
        val logTail: String,
        /** What the daemon speaks; the first daemons said nothing and are 1. */
        val protocol: Int = TunnelDaemonProtocol.PROTOCOL_FIRST,
        /** A daemon from before the block has none. */
        override val holds: Boolean = false,
        /** The hold that stands is a session's without the kill switch: it goes with its tunnel. */
        val passing: Boolean = false,
        /** The process of the line's program the daemon runs for the app; 0 for none. */
        val line: Long = 0,
        /** Where the daemon's copy of that program lies, in the reply to the request that started it. */
        val program: String? = null
    ) : DaemonReply

    data class Failure(
        val message: String,
        val logTail: String,
        /** The daemon found a newer binary on disk and is stepping aside for it. */
        val restarting: Boolean = false,
        /** A start that failed behind a block it had loaded leaves the block. */
        override val holds: Boolean = false
    ) : DaemonReply

    companion object {
        const val STATE_RUNNING = "running"
        const val STATE_IDLE = "idle"
    }
}

/**
 * The kill switch's block as a start asks the daemon for it (`TrafficHold` in
 * the daemon): the tun's interface, named in the tunnel's request so that a
 * rule can name it before it exists, and the addresses let out beside the
 * tunnel, which are the ones the tun keeps out of itself.
 */
internal data class DaemonHold(
    val interfaceName: String,
    /** The kill switch's: it stays when the tunnel dies or the app is gone. */
    val keep: Boolean = true,
    val passes: List<String> = emptyList()
)

/**
 * A tunnel as the daemon is asked for it (`tun`): fields, never a config. With
 * a [socksPort] it is hev in front of that port; without one it is the daemon's
 * own utun, which the engine takes and serves itself (protocol 7). hev's
 * own config can name programs it runs as its tun goes up and down, and the
 * daemon runs hev as root, so the daemon writes that config itself from these
 * and refuses a request with a field it does not know, a script's above all.
 */
internal data class DaemonTun(
    /** The utun: the name the kill switch's block is written for. */
    val interfaceName: String,
    /** The SOCKS5 port on the loopback hev hands what it takes to; null for no hev. */
    val socksPort: Int? = null,
    /** The login that port asks for; null for one that asks for none. */
    val login: SocksLogin? = null,
    val socksAddress: String = LOOPBACK,
    val mtu: Int = MTU,
    val ipv4: String = IPV4,
    /** Claimed so that no IPv6 leaves beside the tunnel (docs/dev/macos-tunnel-daemon.md, IPv6). */
    val ipv6: String? = IPV6,
    /**
     * hev answers the names asked of it with addresses of its own and asks the
     * SOCKS port by name. Not said without hev: the core answers names itself.
     */
    val mapDns: DaemonMapDns? = DaemonMapDns(),
    /**
     * Addresses and networks the tun keeps out of itself, each an address or
     * `address/length`: the daemon lays the tun's routes around them, and
     * they leave the way the machine sends them (a server the engine dials).
     */
    val exclude: List<String> = emptyList(),
    /** The address the system is to ask for names while the tunnel runs; null leaves it asking whom it asks. */
    val names: String? = null,
    val hold: DaemonHold? = null
) {
    companion object {
        const val LOOPBACK = "127.0.0.1"
        const val MTU = 1500
        /**
         * Without hev the engine reads the utun itself, a call for each packet: the largest there are cost it the
         * fewest. On a Mac with an M1 an upload took 1.3 s of the processor for a GB, and 4.6 s with 9000.
         */
        const val OWN_MTU = 65535
        const val IPV4 = "172.19.0.1"
        const val IPV6 = "fdfe:dcba:9876::1"
    }
}

/** hev's own resolver: where it answers, and the network whose addresses it hands out, one a name. */
internal data class DaemonMapDns(
    val address: String = ADDRESS,
    val port: Int = 53,
    val network: String = "198.18.0.0",
    val netmask: String = "255.254.0.0",
    val cacheSize: Int = 10_000
) {
    companion object {
        const val ADDRESS = "172.19.0.2"
    }
}

internal object TunnelDaemonProtocol {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Mirror of the daemon's `protocolVersion` history: 1 said nothing, 2 took
     * rule files (the verb that took them is gone), 3 points the system's resolver at the tun and holds the kill
     * switch's block, 4 runs a line's own program for the app, 5 runs hev, 6 holds
     * the traffic with every tunnel ([DaemonHold.keep]), 7 makes a utun of
     * its own and hands it to the engine, 8 writes a line to the running line's stdin.
     */
    const val PROTOCOL_FIRST = 1
    const val PROTOCOL_HOLD = 3

    /**
     * `line` and `line-stop`: the daemon runs a line's own program for the
     * app, as the app's user and in the group the kill switch's block lets
     * out. A room's engine binds its sockets to the address of the interface
     * that carries the internet, and what is bound that way leaves beside any
     * tunnel, in the engine's own name, where the block refuses it.
     */
    const val PROTOCOL_LINE = 4

    /**
     * `tun`: hev, its config written by the daemon from the request's fields
     * ([tunRequest]), and its routes laid by the daemon around what it keeps out.
     */
    const val PROTOCOL_HEV = 5

    /**
     * A hold that goes with its tunnel (`keep` false), the `release` of a kill
     * switch that leaves a running tunnel held, and `passing` in every reply.
     * A helper from before it would keep a session's hold for good.
     */
    const val PROTOCOL_PASSING = 6

    /**
     * A `tun` with no `socks` and no `mapdns` is the daemon's own utun, and
     * `take` over the same socket hands its descriptor to the engine.
     */
    const val PROTOCOL_OWN = 7

    /** `line-say`: one line to the stdin of the line the daemon runs. */
    const val PROTOCOL_SAY = 8

    /** The longest line `line-say` takes, in UTF-8 bytes (the daemon's `longestLine`). */
    const val LONGEST_SAID_LINE = 4096

    /** A tunnel, of either kind. One line, as every request; the daemon reads only the fields named here. */
    fun tunRequest(tun: DaemonTun): String =
        line(
            buildJsonObject {
                put("verb", "tun")
                putJsonObject("tun") {
                    put("name", tun.interfaceName)
                    put("mtu", tun.mtu)
                    put("ipv4", tun.ipv4)
                    if (tun.ipv6 != null) put("ipv6", tun.ipv6)
                }
                if (tun.socksPort != null) {
                    putJsonObject("socks") {
                        put("address", tun.socksAddress)
                        put("port", tun.socksPort)
                        if (tun.login != null) {
                            put("username", tun.login.username)
                            put("password", tun.login.password)
                        }
                    }
                }
                if (tun.socksPort != null && tun.mapDns != null) {
                    putJsonObject("mapdns") {
                        put("address", tun.mapDns.address)
                        put("port", tun.mapDns.port)
                        put("network", tun.mapDns.network)
                        put("netmask", tun.mapDns.netmask)
                        put("cacheSize", tun.mapDns.cacheSize)
                    }
                }
                if (tun.exclude.isNotEmpty()) {
                    putJsonArray("exclude") { tun.exclude.forEach { add(it) } }
                }
                if (tun.names != null) put("names", tun.names)
                if (tun.hold != null) {
                    putJsonObject("hold") {
                        put("interface", tun.hold.interfaceName)
                        put("keep", tun.hold.keep)
                        putJsonArray("pass") { tun.hold.passes.forEach { add(it) } }
                    }
                }
            }
        )

    /** Where the daemon keeps its copy of a line's program: the path a tun names it by. */
    const val LINES_DIR = "/Library/Application Support/org.olcbox.app.lines"

    /** [program] run with [arguments], what it prints appended to [output], a file of the app's that is there. */
    fun lineRequest(program: String, arguments: List<String>, output: String): String =
        line(
            buildJsonObject {
                put("verb", "line")
                put("program", program)
                putJsonArray("arguments") { arguments.forEach { add(it) } }
                put("output", output)
            }
        )

    fun lineSayRequest(pid: Long, text: String): String =
        line(
            buildJsonObject {
                put("verb", "line-say")
                put("pid", pid)
                put("line", text)
            }
        )

    fun lineStopRequest(): String = line(buildJsonObject { put("verb", "line-stop") })

    /** Mirror of the plist's `Label`; what `launchctl` calls the daemon. */
    const val LABEL = "org.olcbox.app.desktopApp.tunneld"

    /**
     * A stop ends the session, the block included, unless it says to keep the
     * block: the stop of a session that was not ended by a Disconnect.
     */
    fun stopRequest(keepHold: Boolean = false): String =
        line(
            buildJsonObject {
                put("verb", "stop")
                if (keepHold) put("hold", "keep")
            }
        )

    /**
     * The kill switch turned off: its hold goes, or under a tunnel that runs
     * stays until that tunnel is stopped. A tunnel that runs goes on running.
     */
    fun releaseRequest(): String = line(
        buildJsonObject {
            put("verb", "release")
            put("hold", "passing")
        }
    )

    fun statusRequest(): String = line(buildJsonObject { put("verb", "status") })

    private fun line(obj: JsonObject): String = obj.toString() + "\n"

    fun parseReply(raw: String): DaemonReply {
        val obj = runCatching { json.parseToJsonElement(raw.trim()) as? JsonObject }
            .getOrNull()
            ?: return DaemonReply.Failure(
                "the tunnel daemon replied with something that is not JSON",
                raw.take(TAIL_LIMIT)
            )
        val tail = obj.str("logTail").orEmpty()
        val ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull
            ?: return DaemonReply.Failure("the tunnel daemon's reply carried no verdict", tail)
        val holds = (obj["hold"] as? JsonPrimitive)?.booleanOrNull ?: false
        if (!ok) {
            return DaemonReply.Failure(
                obj.str("error") ?: "the tunnel daemon reported a failure",
                tail,
                restarting = (obj["restarting"] as? JsonPrimitive)?.booleanOrNull ?: false,
                holds = holds
            )
        }
        val state = obj.str("state")
            ?: return DaemonReply.Failure("the tunnel daemon reported success without a state", tail)
        return DaemonReply.Ok(
            state,
            (obj["pid"] as? JsonPrimitive)?.intOrNull,
            tail,
            protocol = (obj["protocol"] as? JsonPrimitive)?.intOrNull ?: PROTOCOL_FIRST,
            holds = holds,
            passing = (obj["passing"] as? JsonPrimitive)?.booleanOrNull ?: false,
            line = (obj["line"] as? JsonPrimitive)?.longOrNull ?: 0,
            program = obj.str("program")
        )
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    /** Enough of an unparseable reply to recognise it in a log, and no more. */
    private const val TAIL_LIMIT = 400
}
