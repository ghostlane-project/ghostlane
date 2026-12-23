package org.olcbox.app.net

import org.olcbox.app.data.model.RouteStep

/**
 * A routing in the form the olcRTC engine takes it on Android and the iPhone: one
 * rule per line, `domain:`/`full:` for names and CIDR prefixes for addresses — the
 * syntax of Xray's inline lists, which is why the same files serve both engines.
 *
 * Rules stand in groups, `[direct]`, `[proxy]` and `[block]`, and the first group
 * that matches decides; rules ahead of any header are direct. The engine dials a
 * direct destination itself, over the physical interface, and resolves a direct
 * name on the network's own resolver; it refuses a blocked one; everything else
 * goes through the room (`olc/docs/routing.md` of the core).
 *
 * The order is the core's ([org.olcbox.app.net.core.putRouting]), so a room and a
 * server treat a site alike: the local network, the user's own direct rules,
 * their tunnel rules, then the steps of the list in use. On the desktop a room
 * has a core in front of it, and nothing here is used.
 *
 * What a room does not take: the sets of a list's profile, which are a file for
 * the core, and with them "only what is named goes through the tunnel", for "only
 * blocked sites" too. There a room carries what no rule claims.
 */
object OlcrtcDirectRules {
    /** What the engine is handed when nothing leaves the room: no rules, everything tunnelled. */
    const val NONE = ""

    private enum class Action(val header: String) { Direct("[direct]"), Proxy("[proxy]"), Block("[block]") }

    private class Group(val action: Action, val rules: List<String>)

    /** The rules of the Russian bypass alone. */
    suspend fun text(): String = text("ru")

    /** The rules of one bypass region (`ru`, `ir`, `cn`); another region is an error. */
    suspend fun text(region: String): String = text(CustomRules.NONE, null, XrayGeodata.lists(region))

    /** What the engine is handed for [routing]. */
    suspend fun forRouting(routing: Routing): String = when (routing) {
        Routing.Global -> NONE
        is Routing.RuleBased -> text(
            routing.custom,
            routing.listed,
            (routing.policy as? Routing.Policy.Bypass)?.let { XrayGeodata.lists(it.region) }
        )
    }

    /** [custom] with what the list in use adds ([listed]) and a region's lists ([region]), each where it has any. */
    fun text(custom: CustomRules, listed: ListedSets?, region: XrayGeodata.Lists?): String {
        fun own(rule: RoutingRule) = listed == null || rule.text in listed.ownRules
        val groups = buildList {
            add(Group(Action.Direct, engineLines(custom.direct.filter(::own))))
            add(Group(Action.Proxy, engineLines(custom.tunnel.filter(::own))))
            for (step in listed?.order ?: RouteStep.DEFAULT_ORDER) {
                when (step) {
                    RouteStep.Block -> add(Group(Action.Block, engineLines(RoutingRule.parseAll(listed?.block.orEmpty()))))
                    RouteStep.Tunnel -> add(Group(Action.Proxy, engineLines(custom.tunnel.filterNot(::own))))
                    RouteStep.Direct -> {
                        add(Group(Action.Direct, engineLines(custom.direct.filterNot(::own))))
                        if (region != null) add(Group(Action.Direct, region.domains.filter(::engineTakes) + region.cidrs))
                    }
                }
            }
        }.filter { it.rules.isNotEmpty() }.dropLastWhile { it.action == Action.Proxy }
        if (groups.isEmpty()) return NONE
        return buildString {
            var action = Action.Direct
            for (group in listOf(Group(Action.Direct, XrayConfig.PRIVATE_RANGES)) + groups) {
                if (group.action != action) append(group.action.header).append('\n')
                action = group.action
                group.rules.forEach { append(it).append('\n') }
            }
        }
    }

    /**
     * Whether [rules] send anything but the local network past the room. With
     * blocked sites alone they do not, and a relay for datagrams on a room that
     * has no lane for them would have nothing to carry (`OlcRtcUdpRelay`).
     */
    fun leaveTheRoom(rules: String): Boolean {
        var action = Action.Direct.header
        for (line in rules.lineSequence()) {
            if (line.startsWith("[")) action = line
            else if (line.isNotEmpty() && action == Action.Direct.header && line !in XrayConfig.PRIVATE_RANGES) return true
        }
        return false
    }

    /** Rules in the engine's syntax: `domain:` for a name, the prefix for an address. */
    private fun engineLines(rules: List<RoutingRule>): List<String> =
        rules.domains.map { "domain:$it" } + rules.cidrs

    /**
     * Only the shapes the engine parses: names by `domain:` or `full:`,
     * addresses and prefixes. Xray's lists may also carry `keyword:` and
     * `regexp:`, which the engine refuses, and with them the whole start; the
     * names they describe ride the tunnel. Today that is three lines of
     * v2fly's `cn` and none of `ru` or `ir`.
     */
    private fun engineTakes(rule: String): Boolean =
        rule.startsWith("domain:") || rule.startsWith("full:")
}
