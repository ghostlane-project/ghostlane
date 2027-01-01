package org.olcbox.app.net.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.XrayConfig
import org.olcbox.app.net.XrayGeodata

/**
 * `core.json`: the config the Rust core (xray-rust) is started from, written
 * by the app for every platform that runs it.
 *
 * The core reads the Xray JSON its parser knows and refuses the whole
 * document over one field it does not (`reject_unknown_fields` against its
 * `surface.rs`). So what is written here is only what that parser accepts,
 * and a link it would refuse is not written at all: [CoreRefusal] names why.
 *
 * The shape, with the files of `net/core` that write each part:
 *  - one inbound, SOCKS5 on loopback demanding a login, UDP on, and beside it
 *    the system's tunnel where the core serves that itself (CoreInbound);
 *  - the line's outbound, written by its kind (CoreLine, `net/core/lines`,
 *    with what kinds share in CoreStream and CoreSupport);
 *  - DNS answered by the core: a fake address for a name bound for the
 *    tunnel, the network's own resolver for a name bound direct (CoreDns);
 *  - the user's own direct and tunnel rules ahead of a region's lists, or,
 *    for "only blocked sites", ahead of Re:filter's list read from a file
 *    beside the core (CoreRouting, CoreBlockedOnly); between them what the
 *    list in use asks for, its sets in a file beside the core too
 *    ([org.olcbox.app.net.ListedSets]).
 */
object CoreConfig {
    /** The line's outbound: first, so what no rule claims rides it. */
    internal const val LINE = "out"

    /**
     * Why a core is not written for the blocked-only mode: its host does not
     * hand it Re:filter's list ([CoreBlockedOnly.FILE] in the core's geodata
     * directory, which [build] is told by `refilterDat`). A config that names
     * the list is refused whole by a core that cannot find the file.
     */
    const val BLOCKED_ONLY_REFUSAL =
        "\"Only blocked sites\" needs Re:filter's list beside the core, and it could not be put there: choose another mode"

    /**
     * The config for [spec]: one SOCKS5 inbound on 127.0.0.1:[socksPort]
     * demanding [login], and the line.
     *
     * [spec] must be a link the core takes: [CoreRefusal.of] says why one is
     * not, and this throws IllegalArgumentException for it. [routing] is
     * Global, a bypass or the blocked-only mode, each with the user's rules
     * ([CoreRouting.effective]); under a bypass [geodata] carries the region's
     * lists inline. The blocked-only mode names Re:filter's list in a file the
     * core reads ([CoreBlockedOnly]), and is written only when [refilterDat]
     * says the host put [CoreBlockedOnly.FILE] in the core's geodata directory
     * ([BLOCKED_ONLY_REFUSAL] otherwise); it changes no other mode's config.
     * A routing with sets of the list in use names [org.olcbox.app.net.ListedSets.FILE],
     * which the host put there too: it hands the routing over with none otherwise.
     * `log` is at warning (debug with [verboseLogs]) with no access log.
     *
     * [lineLogin] is a second login of the tunnel's port, for asking whether
     * the line carries: what comes in with it goes by the line under any
     * routing, where the tunnel's own question to the same site may go straight
     * out and be answered over a server that is gone.
     *
     * With [servesTunnel] the core serves the system's tunnel itself, which
     * whoever runs it has to hand it ([CoreInbound.System]).
     */
    fun build(
        spec: OutboundSpec,
        login: SocksLogin,
        routing: Routing = Routing.Global,
        geodata: XrayGeodata.Lists? = null,
        verboseLogs: Boolean = false,
        socksPort: Int = XrayConfig.XRAY_SOCKS_PORT,
        refilterDat: Boolean = false,
        lineLogin: SocksLogin? = null,
        servesTunnel: Boolean = false,
    ): String {
        CoreInbound.requireLogin(login)
        CoreRefusal.of(spec)?.let { throw IllegalArgumentException("the Rust core cannot run this line: $it") }
        val rules = CoreRouting.effective(routing) as? Routing.RuleBased
        val blockedOnly = rules?.policy == Routing.Policy.BlockedOnly
        require(!blockedOnly || refilterDat) { BLOCKED_ONLY_REFUSAL }
        require(rules == null || rules.policy !is Routing.Policy.Bypass || geodata != null) {
            "Bypass Russia on the Rust core carries its lists inline: pass XrayGeodata.lists()"
        }
        val plan = rules?.let { RulePlan(it, geodata.takeIf { _ -> it.policy is Routing.Policy.Bypass }) }
        val directResolvers = rules?.let { CoreDns.directResolvers(it.directDns) }.orEmpty()

        return buildJsonObject {
            putLog(verboseLogs)
            putDns(directResolvers.firstOrNull())
            putJsonArray("inbounds") {
                val sourceInLogin = !servesTunnel && plan?.outsideApps?.isNotEmpty() == true
                addSocksInbound(socksPort, login, sourceInLogin, lineLogin)
                if (servesTunnel) addTunnel()
            }
            putJsonArray("outbounds") {
                add(outbound(spec))
                addRuleOutbounds(plan)
                if (blockedOnly) {
                    addBlockedOnlyDnsOutbound(directResolvers, requireNotNull(plan))
                } else {
                    addDnsOutbound(directResolvers, plan)
                }
            }
            putRouting(plan, lineLogin, servesTunnel)
        }.toString()
    }

    /**
     * The config of a session with groups ([CoreGroups]): the inbound, the
     * login, the line login and the log are [build]'s; servers, groups, rules
     * and names are the list's. Throws IllegalArgumentException with
     * [CoreGroups.NOTHING_TO_CHOOSE] when no server is left, and for a login
     * [build] refuses.
     */
    fun groups(
        input: GroupsInput,
        login: SocksLogin,
        verboseLogs: Boolean = false,
        socksPort: Int = XrayConfig.XRAY_SOCKS_PORT,
        lineLogin: SocksLogin? = null,
        servesTunnel: Boolean = false,
    ): GroupsSession {
        CoreInbound.requireLogin(login)
        val writing = GroupsWriting(input)
        val config = buildJsonObject {
            putLog(verboseLogs)
            with(writing) { putNames() }
            putJsonArray("inbounds") {
                addSocksInbound(socksPort, login, !servesTunnel && writing.namesPrograms, lineLogin)
                if (servesTunnel) addTunnel()
            }
            put("outbounds", writing.outbounds())
            with(writing) { putRouting(lineLogin, servesTunnel) }
        }
        return writing.session(config.toString())
    }

    // xray-rust reads no `log`: the embedding decides where its lines go.
    // Written for whoever reads the file, as Xray reads it: no access log,
    // which would name every connection the user makes.
    private fun JsonObjectBuilder.putLog(verboseLogs: Boolean) {
        putJsonObject("log") {
            put("loglevel", if (verboseLogs) "debug" else "warning")
            put("access", "none")
        }
    }

    /**
     * The outbound [spec]'s line goes by, the one part of a document that is
     * the line's: everything else [build] writes is the same for every line.
     * A core that refuses the line ([CoreRefusal]) is not asked here.
     */
    internal fun outbound(spec: OutboundSpec, tag: String = LINE): JsonObject = buildJsonObject {
        put("tag", tag)
        with(requireNotNull(CoreLines.of(spec))) { putOutbound(spec) }
    }
}
