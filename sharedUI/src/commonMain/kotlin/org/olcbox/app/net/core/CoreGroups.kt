package org.olcbox.app.net.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.crypt.PlatformCrypto
import org.olcbox.app.data.model.GroupCheck
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.data.model.start
import org.olcbox.app.net.CustomRules
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.Routing
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.ServerAddress
import org.olcbox.app.net.alwaysDirect
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.XrayConfig
import org.olcbox.app.net.XrayGeodata
import org.olcbox.app.net.cidrs
import org.olcbox.app.net.domains

/** What a platform can tell of the program a connection comes from. */
enum class ProgramSupport {
    /** The iPhone: no rule by program exists there. */
    NONE,
    /** Android: by the package's name. */
    BY_NAME,
    /** Computers: by name or by path. */
    BY_PATH
}

/** Everything a session with groups is written from, as plain values. */
data class GroupsInput(
    val groups: ListGroups,
    /** The list's servers, by the name each has in the list. */
    val servers: Map<String, OutboundSpec>,
    /** The names of direct names' resolvers, the first asked first ([CoreDns.directResolvers]). */
    val resolvers: List<String>,
    val programs: ProgramSupport,
    /** The most servers one configuration holds. */
    val memberLimit: Int,
    /** The person's choices for this list: group name to member name. */
    val choices: Map<String, String> = emptyMap(),
    val custom: CustomRules = CustomRules.NONE,
    /** Programs the person keeps outside the line. */
    val outsideApps: List<String> = emptyList(),
    /** The list's sets that are on the device, by name. */
    val sets: Map<String, SetEntry> = emptyMap(),
    /** The list's `geosite:` and `geoip:` entries that are on the device, each as `file:code`. */
    val geo: Map<String, String> = emptyMap(),
    /** The port [resolvers] are asked at. */
    val resolverPort: Int = 53,
    /** Who answers for the rules by address, asked through the rest. */
    val rulesResolver: String = XrayConfig.REMOTE_DNS_SERVER,
    /** The person's own sites of this list: before every rule of the list, after the local network. */
    val sites: List<OwnSite> = emptyList(),
    /**
     * The mode of the settings and what the list in use adds to it, written after [groups]' rules as in a
     * session by one server ([RulePlan.steps]), with a mode's region [lists]. What it sends through the
     * tunnel goes where the rest goes. Null for a list's own rules, which say everything themselves.
     */
    val mode: Routing.RuleBased? = null,
    val lists: XrayGeodata.Lists? = null,
    /** [groups] are of the person's services: the session says of each rule what it is of ([GroupsSession.said]). */
    val byServices: Boolean = false,
    val built: BuiltFrom = BuiltFrom.UNKNOWN,
    val missing: Set<String> = emptySet(),
)

/** A `core.json` with groups, and what whoever shows and runs it has to know. */
data class GroupsSession(
    val config: String,
    /** The list's name for each outbound and balancer tag; no tag holds a name. */
    val tags: Map<String, String>,
    /** What of the list this session does without, counted by kind. */
    val leftOut: Map<String, Int>,
    /** How many servers have an outbound. */
    val servers: Int,
    /** Whether a rule names programs: a SOCKS inbound then reads the program's side from the login. */
    val namesPrograms: Boolean = false,
    /** The groups that have a balancer, in the list's order. */
    val groups: List<SessionGroup> = emptyList(),
    /** For each rule of `routing.rules`, the list's rule it came from; null for the session's own. */
    val rules: List<Int?> = emptyList(),
    /**
     * In a session by the person's services, what each of those rules is of: [org.olcbox.app.data.model.Routed.key],
     * [RULES_OF_THE_PERSON] or [RULES_OF_THE_MODE]; null for the others. Empty by a list's rules.
     */
    val said: List<String?> = emptyList(),
    /**
     * The person's choices the config cannot hold, group tag to member tag: a group that chooses by
     * itself has no first member that stays, so the platform tells the core once it runs.
     */
    val choices: Map<String, String> = emptyMap(),
    /** What this session was written from, and what its rules named that was not on the device. */
    val built: BuiltFrom = BuiltFrom.UNKNOWN,
    val missing: Set<String> = emptySet(),
    /** What the log is to be told of how this session was written. */
    val notes: List<String> = emptyList(),
    /** The person's choices this session was written with, by the groups' names. */
    val start: Map<String, String> = emptyMap(),
    /**
     * Everything of [config] but its rules, as a hash: a session with the same one can go on by the rules
     * of the other. Empty for one that was not written for a host.
     */
    val frame: String = "",
    /** It goes by the person's services, and not by a list's rules. */
    val byServices: Boolean = false
) {
    companion object {
        /** In [said]: "Your rules" of the settings. */
        const val RULES_OF_THE_PERSON = "own"

        /** In [said]: the mode of the settings, and what the list in use adds to it. */
        const val RULES_OF_THE_MODE = "mode"

        /** [frame] of the document [config]. */
        fun frameOf(config: JsonObject): String {
            val routing = config["routing"] as? JsonObject ?: return ""
            val rest = JsonObject(config + ("routing" to JsonObject(routing - "rules")))
            return PlatformCrypto.sha256(rest.toString().encodeToByteArray()).toHexString()
        }

        /** The `routing` of [config] by itself, which is all the core takes while it runs. */
        fun rulesOf(config: String): String = buildJsonObject {
            put("routing", (Json.parseToJsonElement(config) as JsonObject).getValue("routing"))
        }.toString()
    }
}

/** One balancer of a session: the group it stands for. */
data class SessionGroup(
    val tag: String,
    val name: String,
    val kind: GroupKind,
    val hidden: Boolean,
    val icon: String?,
    /** The members by their names in the list, in its order, each with its outbound's or balancer's tag. */
    val members: Map<String, String>,
    /** The tag of the member a select group starts on with no choice of the person's; null for other kinds. */
    val author: String? = null,
    /** The same group for what must go through a server, where the session needs one. */
    val twin: Twin? = null
) {
    /**
     * A balancer of the group's kind over its members' versions that reach no DIRECT and no REJECT.
     * [members] are the names that have such a version, each with its tag; [author] as the group's.
     */
    data class Twin(val tag: String, val members: Map<String, String>, val author: String? = null)

    /** The member behind [tag]: of two names with one outbound the one chosen, else the first. */
    fun named(tag: String, preferred: String?): String? =
        members.entries.firstOrNull { it.value == tag && it.key == preferred }?.key
            ?: members.entries.firstOrNull { it.value == tag }?.key
}

/**
 * The part of `core.json` that groups change: the servers a rule can reach as
 * outbounds `s0`, `s1`…, the groups as balancers `g0`, `g1`…, the rules in
 * the list's order, and DNS in which every name gets an address of the core's
 * own and is looked up by whoever dials it.
 */
object CoreGroups {
    /** Why no session is written: nothing is left for a rule or the rest to choose among. */
    const val NOTHING_TO_CHOOSE =
        "none of this list's groups has a server the app can dial here: choose a server instead of the list's rules"

    const val REST_BY_THE_LINE =
        "Rules: a set or a country list of the list is not here yet, so what no rule takes goes through a server"

    internal const val DNS_RULES = "dns-rules"
    internal const val DNS_OUT = "dns-out"
    internal const val DIRECT = "direct"

    /** The core takes 4,096 rules; the session's own rules stand beside the list's. */
    internal const val MAX_LIST_RULES = 4_000

    /** The core takes 16,384 members in all. */
    internal const val MAX_ALL_MEMBERS = 16_000

    /** Whether a session with groups can hold the server [spec] is a link to. */
    fun dials(spec: OutboundSpec): Boolean = prepared(spec, CoreDns.directResolvers(DirectDns.Servers(emptyList()))) != null
}

/**
 * Where a hostname stands while its outbound is written, so that every place
 * the name is also the wire's (SNI, Host) is filled with the name. TEST-NET-1:
 * nothing else writes it.
 */
private const val SERVER_PLACEHOLDER = "192.0.2.201"
private const val DOWNLOAD_PLACEHOLDER = "192.0.2.202"

/** Where a rule or the rest sends: an outbound's tag, or a balancer's. */
internal data class Way(val tag: String, val balancer: Boolean) {
    fun put(into: JsonObjectBuilder) = into.put(if (balancer) "balancerTag" else "outboundTag", tag)
}

/**
 * A server's outbound under a tag, a hostname left as a hostname: the core looks
 * it up ([CoreGroups]). [key] is what is written but for the tag, so two links
 * that differ only in their name are one server.
 */
private class Dialled(val outbound: (tag: String) -> JsonObject) {
    val key: String = outbound("").toString()
}

/** [spec] as a groups session dials it, or null where the core would refuse the line. */
private fun dialled(spec: OutboundSpec, resolvers: List<String>): Dialled? =
    prepared(spec, resolvers)?.let { (written, names) ->
        Dialled { tag -> CoreConfig.outbound(written, tag).renamed(names) as JsonObject }
    }

/** [spec] with a placeholder for each hostname in it, and the names behind them; null where the core would refuse the line. */
private fun prepared(spec: OutboundSpec, resolvers: List<String>): Pair<OutboundSpec, Map<String, String>>? {
    if (spec.unsupported != null) return null
    var pinned = CoreLines.relayResolvers(spec, resolvers)
    val names = LinkedHashMap<String, String>()
    if (!XrayConfig.isIpLiteral(spec.host)) {
        pinned = CoreLines.pinHost(pinned, SERVER_PLACEHOLDER)
        names[SERVER_PLACEHOLDER] = spec.host
    }
    CoreLines.downloadName(pinned)?.let {
        pinned = CoreLines.pinDownload(pinned, DOWNLOAD_PLACEHOLDER)
        names[DOWNLOAD_PLACEHOLDER] = it
    }
    return if (CoreRefusal.of(pinned) == null) pinned to names else null
}

/** Every string that is a placeholder, or a placeholder with a port, given its name back. */
private fun JsonElement.renamed(names: Map<String, String>): JsonElement {
    if (names.isEmpty()) return this
    return when (this) {
        is JsonObject -> JsonObject(mapValues { it.value.renamed(names) })
        is JsonArray -> JsonArray(map { it.renamed(names) })
        is JsonPrimitive -> if (!isString) this else {
            val host = content.substringBeforeLast(':')
            names[content]?.let(::JsonPrimitive)
                ?: names[host]?.let { JsonPrimitive(it + content.removePrefix(host)) }
                ?: this
        }
    }
}

/**
 * What of a list's set the session has: its entry of names and of addresses, each as `file:code`,
 * and what of a classical set no entry can hold, as rules without a target.
 */
data class SetEntry(
    val names: String? = null,
    val addresses: String? = null,
    val rest: List<GroupRule> = emptyList(),
    /** False where the set's own address lines say not to look a name up. */
    val resolve: Boolean = true,
    /** Lines of a classical set that are in no entry and no rule. */
    val leftOut: Int = 0,
)

/** A group that has something to choose: the targets that are left, by the name the list gave. */
private class Usable(val group: ServerGroup, val members: List<GroupTarget>)

/**
 * One rule of the core: every field has to fit. [domain] and [ip] are empty
 * where the rule sets no such condition.
 */
private class CoreRule(
    val to: GroupTarget,
    val domain: List<String> = emptyList(),
    val ip: List<String> = emptyList(),
    val port: List<String> = emptyList(),
    val sourcePort: List<String> = emptyList(),
    val network: String? = null,
    val process: List<String> = emptyList(),
    val resolve: Boolean = true,
    /** The place of the list's rule this came from; null for one of the session's own. */
    val from: Int? = null,
    /** A site of the person's whose server left the list: it goes where what must go through a server goes. */
    val byLine: Boolean = false,
    /** What [GroupsSession.said] says of it. */
    val said: String? = null
) {
    fun byLine() = CoreRule(to, domain, ip, port, sourcePort, network, process, resolve, from, byLine = true, said)

    fun from(at: Int, said: String?) = CoreRule(to, domain, ip, port, sourcePort, network, process, resolve, at, said = said)
}

/** What of a list a session can use, decided before anything is written. */
private class Plan(private val input: GroupsInput) {
    val leftOut = LinkedHashMap<String, Int>()

    fun leave(kind: String, times: Int = 1) {
        if (times > 0) leftOut[kind] = (leftOut[kind] ?: 0) + times
    }

    private val dialled: Map<String, Dialled> = LinkedHashMap<String, Dialled>().also { all ->
        for ((name, spec) in input.servers) {
            val made = dialled(spec, input.resolvers)
            if (made != null) all[name] = made
        }
        leave("server", input.servers.size - all.size)
    }

    /** The list's rules as the core's, with what this platform and these sets cannot do left out. */
    val rules: List<CoreRule> = input.groups.rules.flatMapIndexed { at, rule ->
        (translated(rule) + ofSets(rule)).map { it.from(at, rule.of) }
    }

    /**
     * The person's own sites as rules, the narrower first: what they said of `mail.example.com`
     * is not to be taken by what they said of `example.com`.
     */
    val own: List<CoreRule> = input.sites
        .mapNotNull { own -> RoutingRule.parse(own.site)?.let { own.to to it } }
        .sortedByDescending { (_, site) ->
            when (site) {
                is RoutingRule.Domain -> site.name.count { it == '.' }
                is RoutingRule.Cidr -> site.prefixLength
            }
        }
        .map { (to, site) ->
            val said = Routed.Site(site.text).key
            when (site) {
                is RoutingRule.Domain -> CoreRule(to, domain = listOf("domain:${site.name}"), said = said)
                // Only an address the connection has: a name is not looked up to meet it.
                is RoutingRule.Cidr -> CoreRule(to, ip = listOf(site.prefix), resolve = false, said = said)
            }
        }

    /** What the classical sets of [rule] say beyond their entries, in the rule's place and with its target. */
    private fun ofSets(rule: GroupRule): List<CoreRule> = rule.sets.flatMap { name ->
        input.sets[name]?.rest.orEmpty().flatMap { line ->
            val other = if (rule.allOf) rule.copy(sets = rule.sets - name) else GroupRule(rule.to)
            val both = both(other, line)
            if (both == null) leave("RULE-SET")
            if (both == null) emptyList() else translated(both)
        }
    }

    /** [rule] and [line] as one rule that both have to fit, or null where one rule of the core cannot hold them. */
    private fun both(rule: GroupRule, line: GroupRule): GroupRule? {
        val clash = rule.names.isNotEmpty() && line.names.isNotEmpty() ||
            rule.addresses.isNotEmpty() && line.addresses.isNotEmpty() ||
            rule.ports.isNotEmpty() && line.ports.isNotEmpty() ||
            rule.sourcePorts.isNotEmpty() && line.sourcePorts.isNotEmpty() ||
            rule.network != null && line.network != null ||
            rule.programs.isNotEmpty() && line.programs.isNotEmpty()
        if (clash) return null
        val joined = GroupRule(
            to = rule.to,
            names = rule.names + line.names,
            addresses = rule.addresses + line.addresses,
            ports = rule.ports + line.ports,
            sourcePorts = rule.sourcePorts + line.sourcePorts,
            network = rule.network ?: line.network,
            programs = rule.programs + line.programs,
            sets = rule.sets,
            resolve = rule.resolve && line.resolve,
        )
        val conditions = listOf(
            joined.names, joined.addresses, joined.ports, joined.sourcePorts, joined.programs, joined.sets
        ).count { it.isNotEmpty() } + if (joined.network != null) 1 else 0
        return joined.copy(allOf = rule.allOf || conditions > 1)
    }

    private fun translated(rule: GroupRule): List<CoreRule> {
        val programs = rule.programs.filter(::told)
        if (programs.size < rule.programs.size) {
            leave("PROCESS", rule.programs.size - programs.size)
            if (programs.isEmpty()) return emptyList()
        }
        val names = rule.names.mapNotNull { entry -> if (entry.startsWith("geosite:")) geo(entry, "GEOSITE") else entry }
        val addresses = rule.addresses.flatMap { entry ->
            when {
                // The one list the app has in the config itself.
                entry == "geoip:private" -> XrayConfig.PRIVATE_RANGES
                entry.startsWith("geoip:") -> listOfNotNull(geo(entry, "GEOIP"))
                else -> listOf(entry)
            }
        }
        // A set is a condition on names, on addresses, or for a classical one on either.
        val setNames = mutableListOf<String>()
        val setAddresses = mutableListOf<String>()
        // Addresses of a set that says itself not to look a name up.
        val unasked = mutableListOf<String>()
        var resolve = rule.resolve
        var missing = 0
        var empty = 0
        var either: SetEntry? = null
        for (name in rule.sets) {
            val entry = input.sets[name]
            if (entry == null) {
                missing++
                continue
            }
            leave("RULE-SET", entry.leftOut)
            // Of an `AND` the whole rule then asks nothing; an alternative is a rule of its own.
            if (!entry.resolve && rule.allOf) resolve = false
            if (rule.allOf && entry.names != null && entry.addresses != null && either == null) {
                either = entry
                continue
            }
            entry.names?.let { setNames += "ext:$it" }
            entry.addresses?.let { (if (entry.resolve || rule.allOf) setAddresses else unasked) += "ext:$it" }
            if (entry.names == null && entry.addresses == null) empty++
        }
        leave("RULE-SET", missing)
        val domain = names + setNames
        val ip = addresses + setAddresses
        if (rule.allOf) {
            // A condition that is gone takes the whole rule: without it the rule would take more.
            val emptied = rule.names.isNotEmpty() && names.isEmpty() || rule.addresses.isNotEmpty() && addresses.isEmpty() ||
                missing > 0 || empty > 0
            if (emptied) return emptyList()
            fun one(domain: List<String>, ip: List<String>) =
                CoreRule(rule.to, domain, ip, rule.ports, rule.sourcePorts, rule.network, programs, resolve)
            // Names or addresses of one set: a rule for each, both with everything else of the `AND`.
            val entries = either ?: return listOf(one(domain, ip))
            return listOfNotNull(
                one(listOf("ext:${entries.names}"), ip).takeIf { domain.isEmpty() },
                one(domain, listOf("ext:${entries.addresses}")).takeIf { ip.isEmpty() },
            )
        }
        // Alternatives: names and addresses are rules of their own, as the core wants all of one rule to fit.
        return listOfNotNull(
            domain.takeIf { it.isNotEmpty() }?.let { CoreRule(rule.to, domain = it) },
            ip.takeIf { it.isNotEmpty() }?.let { CoreRule(rule.to, ip = it, resolve = resolve) },
            unasked.takeIf { it.isNotEmpty() }?.let { CoreRule(rule.to, ip = it, resolve = false) },
            CoreRule(rule.to, port = rule.ports, sourcePort = rule.sourcePorts, network = rule.network, process = programs)
                .takeIf { it.port.isNotEmpty() || it.sourcePort.isNotEmpty() || it.network != null || it.process.isNotEmpty() }
        )
    }

    private fun geo(entry: String, kind: String): String? {
        val code = input.geo[entry]
        if (code == null) leave(kind)
        return code?.let { "ext:$it" }
    }

    private fun told(program: String): Boolean = when (input.programs) {
        ProgramSupport.NONE -> false
        ProgramSupport.BY_NAME -> !program.startsWith("path-regexp:")
        ProgramSupport.BY_PATH -> true
    }

    /** The groups that still have a member, with the servers in [allowed]. */
    private fun usable(allowed: Set<String>): Map<String, Usable> {
        val found = HashMap<String, Usable?>()
        val reading = mutableSetOf<String>()
        fun read(name: String): Usable? {
            if (name in found) return found[name]
            val group = input.groups.group(name) ?: return null
            if (!reading.add(name)) return null
            val members = group.members.filter { member ->
                when (member) {
                    is GroupTarget.Server -> member.name in allowed
                    is GroupTarget.Group -> read(member.name) != null
                    is GroupTarget.Direct, is GroupTarget.Block -> true
                }
            }
            reading -= name
            return members.takeIf { it.isNotEmpty() }?.let { Usable(group, it) }.also { found[name] = it }
        }
        return input.groups.groups.mapNotNull { read(it.name) }.associateBy { it.group.name }
    }

    class Reached(
        /** In the list's order. */
        val groups: List<Usable>,
        /** In the order they get their tags. */
        val servers: List<Dialled>,
        val rules: List<CoreRule>,
        val own: List<CoreRule>,
        val rest: GroupTarget,
        /**
         * Where what has to go through a server goes: the line login, the
         * person's "through the tunnel", the rules' resolver and the names' other
         * questions. The rest, where that leads to a server. By the twin where it
         * is a group that has one.
         */
        val line: GroupTarget,
        val names: Map<Dialled, String>,
        val notes: List<String>,
        /** What no rule takes goes by the line, whatever [rest] says. */
        val held: Boolean,
        /** Whether a server can be reached from a target. */
        val leads: (GroupTarget) -> Boolean,
        /** Whether no DIRECT and no REJECT can be. */
        val pure: (GroupTarget) -> Boolean,
        /** The groups that have a twin. */
        val twinned: Set<String>
    )

    fun reached(): Reached {
        val first = walk(dialled.keys)
        val kept = if (first.servers.size <= input.memberLimit) first else {
            val allowed = first.servers.take(input.memberLimit).map { it.key }.toSet()
            leave("limit", first.servers.size - allowed.size)
            walk(dialled.filterValues { it.key in allowed }.keys)
        }
        leave("group", input.groups.groups.size - kept.usableGroups)
        leave("rule", rules.size - kept.reached.rules.size)
        leave("site", input.sites.size - kept.reached.own.count { !it.byLine })
        return kept.reached
    }

    /** Whether [rule] names a set or a country list that is not on the device. */
    private fun lacks(rule: GroupRule): Boolean =
        rule.sets.any { it !in input.sets } ||
            rule.names.any { it.startsWith("geosite:") && it !in input.geo } ||
            rule.addresses.any { it.startsWith("geoip:") && it != "geoip:private" && it !in input.geo } ||
            rule.sets.any { name -> input.sets[name]?.rest.orEmpty().any(::lacks) }

    private class Walked(val reached: Reached, val usableGroups: Int) {
        val servers get() = reached.servers
    }

    private fun walk(allowed: Set<String>): Walked {
        val usable = usable(allowed)
        fun there(target: GroupTarget): Boolean = when (target) {
            is GroupTarget.Server -> target.name in allowed
            is GroupTarget.Group -> target.name in usable
            is GroupTarget.Direct, is GroupTarget.Block -> true
        }
        val kept = rules.filter { there(it.to) }
        // One whose server or group left the list goes through another server until the person
        // chooses again, never directly; the screen of the sites says so.
        val keptOwn = own.map { if (there(it.to)) it else it.byLine() }
        // A rest that cannot be followed goes where a `MATCH` that cannot does: the first group.
        val rest = input.groups.rest.takeIf(::there)
            ?: input.groups.groups.firstOrNull { it.name in usable }?.let { GroupTarget.Group(it.name) }
            ?: GroupTarget.Direct()
        // A rest that is DIRECT or REJECT, by itself or as a group of nothing else, would leave a check
        // of the line proving nothing and "through the tunnel" going past it.
        val serving = HashMap<String, Boolean>()
        fun serves(target: GroupTarget): Boolean = when (target) {
            is GroupTarget.Server -> true
            is GroupTarget.Group -> serving[target.name]
                ?: usable.getValue(target.name).members.any(::serves).also { serving[target.name] = it }
            is GroupTarget.Direct, is GroupTarget.Block -> false
        }
        // Whether no DIRECT and no REJECT can be reached from a target, at any depth.
        val clean = HashMap<String, Boolean>()
        fun pure(target: GroupTarget): Boolean = when (target) {
            is GroupTarget.Server -> true
            is GroupTarget.Group -> clean[target.name]
                ?: usable.getValue(target.name).members.all(::pure).also { clean[target.name] = it }
            is GroupTarget.Direct, is GroupTarget.Block -> false
        }
        val line = rest.takeIf(::serves)
            ?: input.groups.groups.sortedBy { it.hidden }.map { GroupTarget.Group(it.name) }.firstOrNull { there(it) && serves(it) }
            // No group has one: a rule that names a server itself, if there is any.
            ?: (kept + keptOwn.filterNot { it.byLine }).firstNotNullOfOrNull { it.to as? GroupTarget.Server }
            ?: rest
        // The groups the line needs a twin of: each that can stand on DIRECT or REJECT on the way.
        val twinned = LinkedHashSet<String>()
        fun twin(target: GroupTarget) {
            if (target !is GroupTarget.Group || pure(target) || !serves(target) || !twinned.add(target.name)) return
            usable.getValue(target.name).members.forEach(::twin)
        }
        twin(line)
        // What a rule cannot be written for may have been meant for a server: then what no rule
        // takes does not go past the tunnel for want of it.
        fun direct(target: GroupTarget): Boolean = when (target) {
            is GroupTarget.Direct -> true
            is GroupTarget.Group -> usable.getValue(target.name).members.any(::direct)
            is GroupTarget.Server, is GroupTarget.Block -> false
        }
        val held = direct(rest) && serves(line) && input.groups.rules.any { lacks(it) && there(it.to) && serves(it.to) }
        val notes = listOfNotNull(CoreGroups.REST_BY_THE_LINE.takeIf { held })
        val reachedGroups = LinkedHashSet<String>()
        val wanted = mutableListOf<GroupTarget.Server>()
        fun visit(target: GroupTarget) {
            when (target) {
                is GroupTarget.Server -> wanted += target
                is GroupTarget.Group -> if (reachedGroups.add(target.name)) usable.getValue(target.name).members.forEach(::visit)
                is GroupTarget.Direct, is GroupTarget.Block -> Unit
            }
        }
        visit(rest)
        visit(line)
        // Before the list's, so that a limit on servers cuts none the person named.
        keptOwn.forEach { if (!it.byLine) visit(it.to) }
        kept.forEach { visit(it.to) }
        val groups = input.groups.groups.mapNotNull { usable[it.name] }.filter { it.group.name in reachedGroups }.distinctBy { it.group.name }
        // What is in use first, so that a limit does not cut it.
        val chosen = groups.mapNotNull {
            it.group.start(it.members, input.choices[it.group.name], ::serves) as? GroupTarget.Server
        }
        val names = LinkedHashMap<Dialled, String>()
        val byKey = HashMap<String, Dialled>()
        for (server in chosen.filter { it.name in allowed } + wanted) {
            val made = dialled.getValue(server.name)
            names.getOrPut(byKey.getOrPut(made.key) { made }) { server.name }
        }
        return Walked(
            Reached(groups, names.keys.toList(), kept, keptOwn, rest, line, names, notes, held, ::serves, ::pure, twinned),
            usable.size
        )
    }

    fun key(name: String): String = dialled.getValue(name).key
}

/** The session [input] asks for: the parts of the config groups change, and what [CoreConfig.groups] puts around them. */
internal class GroupsWriting(private val input: GroupsInput) {
    private val plan = Plan(input)
    private val reached = plan.reached()
    private val serverTags: Map<String, String> =
        reached.servers.withIndex().associate { (at, server) -> server.key to "s$at" }
    private val groupTags: Map<String, String> =
        reached.groups.withIndex().associate { (at, usable) -> usable.group.name to "g$at" }
    private val tags = LinkedHashMap<String, String>()
    private var membersLeft = CoreGroups.MAX_ALL_MEMBERS

    init {
        require(reached.servers.isNotEmpty()) { CoreGroups.NOTHING_TO_CHOOSE }
        require(input.resolvers.isNotEmpty()) { "a session with groups needs a resolver for direct names" }
        for (server in reached.servers) tags[serverTags.getValue(server.key)] = reached.names.getValue(server)
        for (usable in reached.groups) tags[groupTags.getValue(usable.group.name)] = usable.group.name
        // What goes by a twin is shown under the group's own name.
        for (name in reached.twinned) tags[groupTags.getValue(name) + "-line"] = name
    }

    private val mode = input.mode?.let { RulePlan(it, input.lists) }

    /** The list's rules that the core has room for. */
    private val rules = reached.rules.take(CoreGroups.MAX_LIST_RULES).also { plan.leave("limit", reached.rules.size - it.size) }

    val namesPrograms: Boolean = input.outsideApps.isNotEmpty() || rules.any { it.process.isNotEmpty() }

    private val line = (reached.line as? GroupTarget.Group)?.takeIf { it.name in reached.twinned }
        ?.let { Way(twinTag(it.name), balancer = true) } ?: way(reached.line)
    private val rest = if (reached.held) line else way(reached.rest)

    private fun twinTag(group: String) = groupTags.getValue(group) + "-line"

    /** The tag of a member's version that reaches no DIRECT and no REJECT, or null where it has none. */
    private fun clean(member: GroupTarget): String? = when {
        reached.pure(member) -> way(member).tag
        member is GroupTarget.Group && member.name in reached.twinned -> twinTag(member.name)
        else -> null
    }

    private fun way(target: GroupTarget): Way = when (target) {
        is GroupTarget.Server -> Way(serverTags.getValue(plan.key(target.name)), balancer = false)
        is GroupTarget.Group -> Way(groupTags.getValue(target.name), balancer = true)
        is GroupTarget.Direct -> Way(CoreGroups.DIRECT, balancer = false).also { tags.getOrPut(it.tag) { target.name } }
        is GroupTarget.Block -> Way(CoreRouting.BLOCK, balancer = false).also { tags.getOrPut(it.tag) { target.name } }
    }

    /** What the balancers and the rules were written as, for whoever reads the core's answers. */
    private val writtenGroups = mutableListOf<SessionGroup>()
    private val writtenChoices = LinkedHashMap<String, String>()
    private val writtenRules = mutableListOf<Int?>()
    private val writtenSaid = mutableListOf<String?>()

    fun session(config: String) =
        GroupsSession(
            config, tags, plan.leftOut, reached.servers.size, namesPrograms, writtenGroups, writtenRules,
            writtenSaid.takeIf { input.byServices }.orEmpty(), writtenChoices, input.built, input.missing, reached.notes, input.choices,
            byServices = input.byServices
        )

    fun JsonObjectBuilder.putNames() {
        putJsonObject("dns") {
            put("queryStrategy", "UseIPv4")
            putJsonObject("fakeIp") {
                put("enabled", true)
                put("ipv4Pool", CoreDns.FAKE_IP_POOL)
            }
            putJsonArray("servers") {
                addJsonObject {
                    put("tag", CoreGroups.DNS_RULES)
                    put("address", input.rulesResolver); put("port", 53)
                }
            }
            // The servers, and what goes directly, are asked of the network's own resolvers.
            put("dialTag", CoreGroups.DNS_OUT)
        }
    }

    fun outbounds() = buildJsonArray {
        for (server in reached.servers) add(server.outbound(serverTags.getValue(server.key)))
        addJsonObject { put("tag", CoreGroups.DIRECT); put("protocol", "freedom") }
        addJsonObject { put("tag", CoreRouting.BLOCK); put("protocol", "blackhole") }
        addDnsOut()
    }

    private fun JsonArrayBuilder.addDnsOut() {
        addJsonObject {
            put("tag", CoreGroups.DNS_OUT); put("protocol", "dns")
            putJsonObject("settings") {
                put("rewriteAddress", input.resolvers.first()); put("rewritePort", input.resolverPort)
                putJsonArray("rewriteFallbacks") { input.resolvers.drop(1).forEach { add(it) } }
                // An address of the core's own for every name (what no rule here takes); HTTPS
                // refused; every other type asked through a server.
                putJsonArray("rules") {
                    addJsonObject {
                        put("action", "return")
                        put("qType", CoreDns.QTYPE_HTTPS)
                        put("rCode", CoreDns.RCODE_REFUSED)
                    }
                    addJsonObject {
                        put("action", "forward")
                        put("qType", CoreDns.QTYPES_FORWARDED)
                        put("address", XrayConfig.REMOTE_DNS_SERVER); put("port", 53)
                        line.put(this)
                    }
                }
            }
        }
    }

    fun JsonObjectBuilder.putRouting(lineLogin: SocksLogin?, servesTunnel: Boolean) {
        putJsonObject("routing") {
            put("domainStrategy", "IPOnDemand")
            putJsonArray("balancers") {
                reached.groups.forEach { addBalancer(it) }
                reached.groups.filter { it.group.name in reached.twinned }.forEach { addTwin(it) }
            }
            putJsonArray("rules") {
                if (lineLogin != null) rule(line) { putJsonArray("user") { add(lineLogin.username) } }
                rule(Way(CoreGroups.DNS_OUT, balancer = false)) {
                    putJsonArray("inboundTag") {
                        add(CoreInbound.TAG)
                        if (servesTunnel) add(CoreInbound.TUN_TAG)
                    }
                    put("network", "tcp,udp"); put("port", 53)
                }
                // Where the mode asks the addresses of names nobody named, they are names that go
                // directly: the network's own resolvers are asked, as by a session with one server.
                val asker = if (mode?.onlyNamed == true) Way(CoreGroups.DNS_OUT, balancer = false) else line
                rule(asker) { putJsonArray("inboundTag") { add(CoreGroups.DNS_RULES) } }
                val direct = Way(CoreGroups.DIRECT, balancer = false)
                if (input.outsideApps.isNotEmpty()) {
                    rule(direct) { putJsonArray("process") { input.outsideApps.forEach { add(it) } } }
                }
                // Only an address the connection has: no name is looked up to learn it is local.
                list(CoreRule(GroupTarget.Direct(), ip = XrayConfig.PRIVATE_RANGES, resolve = false), direct)
                // Said of this list and of one site: before "Your rules" of the settings too.
                for (site in reached.own) list(site, if (site.byLine) line else way(site.to))
                val custom = input.custom
                val own = GroupsSession.RULES_OF_THE_PERSON
                list(CoreRule(GroupTarget.Direct(), domain = custom.direct.domains.map { "domain:$it" }, said = own), direct)
                list(CoreRule(GroupTarget.Direct(), ip = custom.direct.cidrs, resolve = false, said = own), direct)
                list(CoreRule(GroupTarget.Direct(), domain = custom.tunnel.domains.map { "domain:$it" }, said = own), line)
                list(CoreRule(GroupTarget.Direct(), ip = custom.tunnel.cidrs, resolve = false, said = own), line)
                for (listed in rules) list(listed, way(listed.to))
                for (step in mode?.steps().orEmpty()) {
                    val names = step.values.takeIf { step.field == PlanRule.DOMAIN }.orEmpty()
                    val addresses = step.values.takeIf { step.field == PlanRule.IP }.orEmpty()
                    val to = when (step.to) {
                        PlanWay.Line -> rest
                        PlanWay.Direct -> direct
                        PlanWay.Block -> Way(CoreRouting.BLOCK, balancer = false)
                    }
                    val said = GroupsSession.RULES_OF_THE_MODE
                    list(CoreRule(GroupTarget.Direct(), names, addresses, resolve = mode?.onlyNamed == true, said = said), to)
                }
                rule(rest) { put("network", "tcp,udp") }
            }
        }
    }

    private fun JsonArrayBuilder.rule(to: Way, from: Int? = null, said: String? = null, conditions: JsonObjectBuilder.() -> Unit) {
        writtenRules += from
        writtenSaid += said
        addJsonObject {
            put("type", "field")
            conditions()
            to.put(this)
        }
    }

    /** [listed] to [to]; nothing where it has no condition, which the core refuses. */
    private fun JsonArrayBuilder.list(listed: CoreRule, to: Way) {
        with(listed) {
            if (domain.isEmpty() && ip.isEmpty() && port.isEmpty() && sourcePort.isEmpty() && network == null && process.isEmpty()) return
            rule(to, from, said) {
                if (domain.isNotEmpty()) putJsonArray("domain") { domain.forEach { add(it) } }
                if (ip.isNotEmpty()) putJsonArray("ip") { ip.forEach { add(it) } }
                if (port.isNotEmpty()) put("port", port.joinToString(","))
                if (sourcePort.isNotEmpty()) put("sourcePort", sourcePort.joinToString(","))
                if (network != null) put("network", network)
                if (process.isNotEmpty()) putJsonArray("process") { process.forEach { add(it) } }
                if (!resolve && ip.isNotEmpty()) put("resolve", false)
            }
        }
    }

    /** The first [membersLeft] of [tags]; one balancer holds at least one. */
    private fun within(tags: List<String>): List<String> {
        var members = tags.distinct()
        if (members.size > membersLeft) {
            plan.leave("limit", members.size - maxOf(membersLeft, 1))
            members = members.take(maxOf(membersLeft, 1))
        }
        membersLeft -= members.size
        return members
    }

    /** Where [usable] starts with [choice], and what its author starts it on with none. */
    private fun startOf(usable: Usable, choice: String?) = usable.group.start(usable.members, choice, reached.leads)

    private fun JsonArrayBuilder.addBalancer(usable: Usable) {
        val group = usable.group
        // Two members with one link are one outbound; the engine counts a tag once.
        val members = within(usable.members.map { way(it).tag })
        val tagged = usable.members.associate { it.name to way(it).tag }.filterValues { it in members }
        val select = group.kind == GroupKind.SELECT
        val opening = tagged[startOf(usable, null)?.name]
        // A group that chooses by itself has no place in the config for the person's choice: the
        // core is told it once it runs ([GroupsSession.tell]).
        if (!select) tagged[input.choices[group.name]]?.let { writtenChoices[groupTags.getValue(group.name)] = it }
        writtenGroups += SessionGroup(
            groupTags.getValue(group.name), group.name, group.kind, group.hidden, group.icon, tagged,
            (opening ?: members.firstOrNull()).takeIf { select }
        )
        // The core starts on the first member; a group that chooses by itself says so only where that is not it.
        val first = if (select) tagged[startOf(usable, input.choices[group.name])?.name]
        else opening?.takeIf { it != members.firstOrNull() }
        addBalancer(groupTags.getValue(group.name), group, members, first)
    }

    /** The twin of [usable]: what the line goes by in its place. */
    private fun JsonArrayBuilder.addTwin(usable: Usable) {
        val group = usable.group
        val tag = twinTag(group.name)
        val members = within(usable.members.mapNotNull(::clean))
        val tagged = usable.members.mapNotNull { member -> clean(member)?.let { member.name to it } }
            .toMap().filterValues { it in members }
        val select = group.kind == GroupKind.SELECT
        // On the pure version of what the group starts on; with none of that, of what its author put first.
        fun opening(choice: String?) = tagged[startOf(usable, choice)?.name] ?: tagged[group.first] ?: members.firstOrNull()
        if (!select) tagged[input.choices[group.name]]?.let { writtenChoices[tag] = it }
        val at = writtenGroups.indexOfFirst { it.name == group.name }
        writtenGroups[at] = writtenGroups[at].copy(twin = SessionGroup.Twin(tag, tagged, opening(null).takeIf { select }))
        val first = if (select) opening(input.choices[group.name])
        else opening(null)?.takeIf { it != members.firstOrNull() }
        addBalancer(tag, group, members, first)
    }

    private fun JsonArrayBuilder.addBalancer(tag: String, group: ServerGroup, members: List<String>, first: String?) {
        addJsonObject {
            put("tag", tag)
            putJsonArray("members") { members.forEach { add(it) } }
            putJsonObject("strategy") {
                put(
                    "type",
                    when (group.kind) {
                        GroupKind.SELECT -> "select"
                        GroupKind.FASTEST -> "fastest"
                        GroupKind.FIRST_ALIVE -> "firstAlive"
                        GroupKind.BY_SITE -> "bySite"
                        GroupKind.IN_TURN -> "inTurn"
                    }
                )
                putJsonObject("settings") {
                    first?.takeIf { it in members }?.let { put("first", it) }
                    if (group.kind != GroupKind.SELECT) {
                        val check = group.check
                        put("url", check.url.takeIf(::isCheckAddress) ?: GroupCheck.DEFAULT_URL)
                        put("interval", "${check.interval}s")
                        put("timeout", "${check.timeout}ms")
                        statuses(check.status)?.let { put("status", it) }
                        put("lazy", check.lazy)
                        if (group.kind == GroupKind.FASTEST) put("tolerance", "${check.tolerance}ms")
                    }
                }
            }
        }
    }
}

/** What the core takes as the address a group asks: a host, no login, no fragment. */
private fun isCheckAddress(url: String): Boolean {
    val rest = when {
        url.startsWith("https://") -> url.removePrefix("https://")
        url.startsWith("http://") -> url.removePrefix("http://")
        else -> return false
    }
    val authority = rest.substringBefore('/').substringBefore('?')
    return authority.isNotEmpty() && !authority.startsWith(':') && '@' !in authority && '#' !in url &&
        url.none { it.isWhitespace() || it.isISOControl() } && !isOwnNetwork(authority)
}

/**
 * Whether [authority] names this device or its own network. A check dials past every rule, so a
 * list could have a router at home asked again and again.
 */
private fun isOwnNetwork(authority: String): Boolean {
    val host = when {
        // An IPv4 address written inside an IPv6 one is that address.
        authority.startsWith('[') -> authority.substringAfter('[').substringBefore(']').lowercase().removePrefix("::ffff:")
        authority.count { it == ':' } == 1 -> authority.substringBefore(':')
        else -> authority
    }
    return ServerAddress.isThisDevice(host) || ServerAddress.isLocalNetwork(host) ||
        (RoutingRule.parse(host) as? RoutingRule.Cidr)?.alwaysDirect() == true
}

/** Clash's `200/204/401-429` as the core's list, or null for any status: what is no HTTP status is not written. */
private fun statuses(written: String): String? {
    val ranges = written.split('/').filter { it.isNotEmpty() }.mapNotNull { part ->
        val ends = part.split('-').map { it.toIntOrNull()?.takeIf { code -> code in 100..599 } ?: return@mapNotNull null }
        when {
            ends.size == 1 -> "${ends[0]}"
            ends.size == 2 && ends[0] <= ends[1] -> "${ends[0]}-${ends[1]}"
            else -> null
        }
    }
    return ranges.take(28).joinToString(",").ifEmpty { null }
}
