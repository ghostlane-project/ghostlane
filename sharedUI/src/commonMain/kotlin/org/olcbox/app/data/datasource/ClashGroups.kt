package org.olcbox.app.data.datasource

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.GroupCheck
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.ListGroupsLimits
import org.olcbox.app.data.model.RuleSet
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.data.model.SetBehavior
import org.olcbox.app.data.model.SetFormat
import org.olcbox.app.net.Punycode
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.ServerConfigs

/**
 * The groups, rules and sets of a list that is a Clash config, or null where
 * there is nothing to add to what the app does with such a list already: it is
 * no Clash config, it is `mode: direct`, it has no group, no rule (everything
 * goes one way, which the app's list of servers does), or its only group is the
 * choice among all its servers.
 *
 * [servers] are the names, as the config has them, of the servers of the list
 * the app took ([org.olcbox.app.data.model.LocationEntry.listName]): a group
 * holds no server the app cannot dial.
 *
 * Read as Mihomo reads it, in the config's order, the first rule that fits
 * deciding. What the app has no form for is counted ([ListGroups.leftOut]).
 */
internal fun clashGroups(text: String, servers: Set<String>): ListGroups? =
    clashConfigOf(text)?.let { clashGroups(it, servers) }

/** [clashGroups] of a config that is read ([clashConfigOf]), with what came of the lists it names ([nested]). */
internal fun clashGroups(config: JsonObject, servers: Set<String>, nested: List<NestedServers> = emptyList()): ListGroups? =
    readClashGroups(config, servers, nested)
        ?.takeUnless { it.rules.isEmpty() || it.leadsNowhere() || it.isPlainChoice(servers) }

/** [clashGroups] before it drops what adds nothing, for a look at what a config comes out as. */
internal fun readClashGroups(text: String, servers: Set<String>): ListGroups? =
    clashConfigOf(text)?.let { readClashGroups(it, servers) }

private fun readClashGroups(config: JsonObject, servers: Set<String>, nested: List<NestedServers> = emptyList()): ListGroups? {
    val mode = config.word("mode").lowercase()
    if (mode == "direct") return null
    return GroupsReading(config, servers, nested).read(global = mode == "global")
}

/** Of the Clash config [text] is, the parts its groups and its nested lists are read from; null for anything else. */
internal fun clashConfigOf(text: String): JsonObject? = ServerConfigs.clashConfig(text.normalizedImportText(), KEYS)

/** What was read of a classical set's lines, and how many of them no rule can be made of. */
internal class ClassicalRules(val rules: List<GroupRule>, val leftOut: Int)

/** [GroupsReading.setRules] of a set that stands alone: no set of a set is read, and no target. */
internal fun classicalRules(lines: List<String>): ClassicalRules =
    GroupsReading(JsonObject(emptyMap()), emptySet()).setRules(lines)

private val KEYS = listOf(
    "proxies", "proxy-groups", "proxy-providers", "rule-providers", "rules", "mode", "geox-url", "global-ua"
)

/** No group, no rule and not the rest can lead to a server of the list: by its rules it could not connect. */
private fun ListGroups.leadsNowhere(): Boolean =
    groups.none { group -> group.members.any { it is GroupTarget.Server } } &&
        rules.none { it.to is GroupTarget.Server } && rest !is GroupTarget.Server

private fun ListGroups.isPlainChoice(servers: Set<String>): Boolean {
    if (groups.isEmpty()) return true
    val only = groups.singleOrNull() ?: return false
    return only.kind == GroupKind.SELECT && only.members.all { it is GroupTarget.Server } &&
        only.members.mapTo(mutableSetOf()) { it.name } == servers
}

private enum class Field { NAMES, ADDRESSES, PORTS, SOURCE_PORTS, NETWORK, PROGRAMS, SETS }

/** One condition: any of [values] of [field]. */
private data class Atom(val field: Field, val values: List<String>, val resolve: Boolean = true)

/** Conditions that all have to hold. A rule line comes out as several of these: any of them. */
private typealias All = List<Atom>

/** A group of the config, as it is written. */
private class RawGroup(val name: String, val kind: GroupKind, val body: JsonObject)

/** A member as Clash would list it: by its [name] there, and with the [server] where a nested list brought it. */
private class Member(val name: String, val server: NestedServer? = null) {
    /** What the app knows it by: two lists' servers may have one name in Clash, and have two here. */
    val key: String get() = server?.name ?: name
}

/** What a group's name stands for once it is read. */
private sealed interface Read {
    /** One that [waits] starts on nothing: its servers are of a nested list that has not come. */
    class Built(val group: ServerGroup, val depth: Int, val waits: Boolean) : Read
    /** Its rules go on to the next rule, as `PASS` does. */
    data object Passes : Read
    /** Nothing of it can be dialled, or it is not a group the app builds. */
    data object Dropped : Read
}

private class GroupsReading(
    private val config: JsonObject,
    private val servers: Set<String>,
    nested: List<NestedServers> = emptyList()
) {
    private val leftOut = LinkedHashMap<String, Int>()
    private val patterns = NamePatterns()

    /** The config's own proxies by name, with their types; the first of a name counts. */
    private val proxies: Map<String, String> = LinkedHashMap<String, String>().also { all ->
        for (proxy in (config["proxies"] as? JsonArray).orEmpty()) {
            val body = proxy as? JsonObject ?: continue
            val name = body.word("name")
            if (name.isNotEmpty() && name !in all) all[name] = body.word("type").lowercase()
        }
    }

    /** What came of the nested lists, by the names groups `use`. */
    private val nested: Map<String, NestedServers> = nested.associateBy { it.list }

    /** Every nested list of the config, in the order `include-all` takes them. */
    private val lists: List<String> = (config["proxy-providers"] as? JsonObject)?.keys.orEmpty().sorted()

    private val raw = LinkedHashMap<String, RawGroup>()
    /** Names a group has that is not built: what goes there is left out, and is no server. */
    private val unbuilt = mutableSetOf<String>()
    private val read = HashMap<String, Read>()
    private val reading = mutableSetOf<String>()
    private var members = 0

    private fun leave(kind: String, times: Int = 1) {
        if (times > 0) leftOut[kind] = (leftOut[kind] ?: 0) + times
    }

    fun read(global: Boolean): ListGroups? {
        collectGroups()
        raw.keys.forEach { resolve(it) }
        val groups = raw.keys.mapNotNull { (read[it] as? Read.Built)?.group }
        if (groups.isEmpty()) return null
        // Clash's `global` asks no rule: everything goes through one group.
        val rest = if (global) {
            GroupTarget.Group(groups.firstOrNull { it.name == "GLOBAL" }?.name ?: groups.first().name)
        } else {
            readRules()
        }
        val used = rules.flatMapTo(mutableSetOf()) { it.sets }
        return ListGroups(
            groups = groups,
            rules = rules.map { it.build() },
            sets = remote.values.filter { it.name in used },
            rest = rest ?: GroupTarget.Group(groups.first().name),
            leftOut = leftOut,
            namesUrl = file("geosite"),
            addressesUrl = file("geoip")
        )
    }

    private fun file(kind: String): String? =
        (config["geox-url"] as? JsonObject)?.word(kind)?.let(ProviderSets::fileUrl)

    /** The lines of a classical set that no entry of a file can hold, as rules without a target. */
    fun setRules(lines: List<String>): ClassicalRules {
        for (all in inline(lines, SetBehavior.CLASSICAL, resolve = true, depth = 0)) write(GroupTarget.Direct(), all)
        return ClassicalRules(rules.map { it.build() }, leftOut.values.sum())
    }

    // Groups

    private fun collectGroups() {
        for (item in (config["proxy-groups"] as? JsonArray).orEmpty()) {
            val body = item as? JsonObject
            val name = body?.word("name").orEmpty()
            if (body == null || name.isEmpty()) {
                leave("group")
                continue
            }
            // A name said twice, or one a proxy or a built-in has: the first counts.
            if (name in raw || name in unbuilt || name in proxies || name in BUILT_INS) {
                leave("group")
                continue
            }
            val type = body.word("type").lowercase()
            val kind = when (type) {
                "select" -> GroupKind.SELECT
                "url-test" -> GroupKind.FASTEST
                "fallback" -> GroupKind.FIRST_ALIVE
                "load-balance" -> when (body.word("strategy").lowercase()) {
                    "", "consistent-hashing", "sticky-sessions" -> GroupKind.BY_SITE
                    "round-robin" -> GroupKind.IN_TURN
                    else -> null
                }
                else -> null
            }
            val over = name.length > ListGroupsLimits.NAME || raw.size >= ListGroupsLimits.GROUPS
            if (kind == null || over) {
                leave(if (over) "limit" else if (type == "relay") "relay" else "group")
                unbuilt += name
                continue
            }
            raw[name] = RawGroup(name, kind, body)
        }
    }

    private fun resolve(name: String): Read {
        read[name]?.let { return it }
        val group = raw[name] ?: return Read.Dropped
        reading += name
        val result = build(group)
        reading -= name
        read[name] = result
        return result
    }

    private fun build(group: RawGroup): Read {
        val written = writtenMembers(group) ?: return Read.Dropped
        val default = group.body.word("default-selected")
        // What an untouched `select` starts on; where that passes, its rules pass.
        val start = written.firstOrNull { it.name == default } ?: written.firstOrNull()
        var passes = false
        // A member that was to lead somewhere and is not taken.
        var lost = false
        val taken = LinkedHashMap<String, GroupTarget>()
        var depth = 1
        for (member in written) {
            val name = member.name
            if (member.key in taken) continue
            var target: GroupTarget? = null
            when {
                member.server != null -> target = GroupTarget.Server(member.key)
                name in raw -> if (name in reading) {
                    leave("cycle")
                } else {
                    when (val inner = resolve(name)) {
                        is Read.Built -> if (inner.depth >= ListGroupsLimits.GROUP_DEPTH) {
                            leave("limit")
                        } else {
                            target = GroupTarget.Group(name)
                            depth = maxOf(depth, inner.depth + 1)
                        }
                        Read.Passes -> passes = passes || member == start
                        Read.Dropped -> Unit
                    }
                }
                name in unbuilt -> Unit
                name in servers -> target = GroupTarget.Server(name)
                isPass(name) -> passes = passes || member == start
                else -> {
                    target = builtIn(name)
                    if (target == null) leave("member")
                }
            }
            if (target == null) {
                if (!isPass(name)) lost = true
                continue
            }
            if (members >= ListGroupsLimits.ALL_MEMBERS || taken.size >= ListGroupsLimits.MEMBERS) {
                lost = true
                leave("limit")
                continue
            }
            members++
            taken[member.key] = target
        }
        if (passes && group.kind == GroupKind.SELECT) return Read.Passes
        val leads = taken.values.any(::leads)
        // Its servers are of a nested list that has not come yet. Sent on to the next rule, its sites would
        // go past the tunnel or to another country's server: until they are here it lets nothing through.
        // DIRECT stays for who chose it, and as the start only where the list's author starts on it. So with
        // a group that chooses by itself over one that waits: it would go on to the DIRECT beside it.
        val waits = !leads && (lacksAList(group, written) || group.kind != GroupKind.SELECT && taken.values.any(::waits))
        val held = when {
            !waits -> taken
            group.kind == GroupKind.SELECT -> mapOf<String, GroupTarget>(NOWHERE.name to NOWHERE) + taken
            else -> mapOf(NOWHERE.name to NOWHERE)
        }
        // Nothing but DIRECT and REJECT left of a group that had more would send its sites past the
        // tunnel: dropped, as one with no member is.
        if (held.isEmpty() || lost && !leads && !waits) {
            leave("group")
            return Read.Dropped
        }
        val meant = (if (group.kind == GroupKind.SELECT) start else written.firstOrNull())?.key
        val first = meant?.takeIf { it in held && !(leads && waits(held.getValue(it))) }
            ?: held.entries.firstOrNull { leads(it.value) }?.key
            ?: held.keys.first()
        val icon = group.body.word("icon")
        return Read.Built(
            ServerGroup(
                name = group.name,
                kind = group.kind,
                members = held.values.toList(),
                first = first,
                check = checkOf(group.body),
                hidden = group.body.word("hidden").lowercase() == "true",
                icon = icon.takeIf(::isHttps)
            ),
            depth,
            waits = first !in taken || waits(held.getValue(first))
        )
    }

    /** Whether a server can be reached from [target]; a group asked about has been read. */
    private fun leads(target: GroupTarget): Boolean = when (target) {
        is GroupTarget.Server -> true
        is GroupTarget.Group -> (read[target.name] as? Read.Built)?.group?.members?.any(::leads) == true
        is GroupTarget.Direct, is GroupTarget.Block -> false
    }

    private fun waits(target: GroupTarget): Boolean =
        target is GroupTarget.Group && (read[target.name] as? Read.Built)?.waits == true

    /** Whether [group] is without the servers of a list that may bring them yet, and has no word of its own for that. */
    private fun lacksAList(group: RawGroup, written: List<Member>): Boolean {
        val fallback = group.body.word("empty-fallback")
        if (fallback.isNotEmpty() && written.singleOrNull()?.name == fallback) return false
        return listsOf(group.body).any { nested[it]?.waits == true }
    }

    /** A proxy of the config that sends straight out or nowhere, or one of Clash's own names for that. */
    private fun builtIn(name: String): GroupTarget? = when (proxies[name]) {
        "direct" -> GroupTarget.Direct(name)
        "reject" -> GroupTarget.Block(name)
        null -> when (name) {
            "DIRECT", "COMPATIBLE" -> GroupTarget.Direct(name)
            "REJECT", "REJECT-DROP" -> GroupTarget.Block(name)
            else -> null
        }
        else -> null
    }

    private fun isPass(name: String): Boolean =
        proxies[name] == "pass" || name !in proxies && (name == "PASS" || name == "PASS-RULE")

    /**
     * The members Clash would put into the group, in its order: those listed, those
     * `include-all` adds, those of the nested lists it uses, less what the group
     * excludes. Null for a filter that cannot be run here: the wrong servers are
     * worse than no group.
     */
    private fun writtenMembers(group: RawGroup): List<Member>? = try {
        filtered(group)
    } catch (_: FiltersSpent) {
        leave("filter")
        null
    }

    private fun filtered(group: RawGroup): List<Member>? {
        val body = group.body
        val filter = patterns.of(body.word("filter")) ?: return null.also { leave("filter") }
        val excluded = patterns.of(body.word("exclude-filter")) ?: return null.also { leave("filter") }
        val own = body.names("proxies").toMutableList()
        if (body.flag("include-all") || body.flag("include-all-proxies")) {
            val sorted = proxies.keys.sorted()
            own += if (filter.isEmpty()) sorted else sorted.filter { name -> filter.any { it.finds(name) } }
        }
        val used = listsOf(body)
        if (used.any { nested[it]?.servers.isNullOrEmpty() }) leave("proxy-providers")
        // What the group lists itself its filter leaves alone; each nested list is filtered by itself.
        var listed = own.map { Member(it) }
        for (list in used) {
            val brought = nested[list]?.servers.orEmpty().map { Member(it.there, it) }
            listed = listed + if (filter.isEmpty()) brought else byPattern(filter, brought).first
        }
        // Several patterns are an order too, and over more than one source it is made again for the whole.
        if (filter.size > 1 && used.size + (if (own.isEmpty()) 0 else 1) > 1) {
            listed = byPattern(filter, listed).let { (found, rest) -> found + rest }
        }
        val types = body.word("exclude-type").split('|').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val kept = listed.filter { member ->
            excluded.none { it.finds(member.name) } && (types.isEmpty() || typeOf(member) !in types)
        }
        if (kept.isNotEmpty()) return kept
        // Clash's `COMPATIBLE`, where none is named, would send the group's sites straight out: dropped instead.
        return listOf(body.word("empty-fallback")).filter { it.isNotEmpty() && it != "COMPATIBLE" }.map { Member(it) }
    }

    /** The nested lists a group takes servers from, in Clash's order: as it names them, or all by their names. */
    private fun listsOf(body: JsonObject): List<String> =
        if (body.flag("include-all") || body.flag("include-all-providers")) lists else body.names("use")

    /** Those of [members] a pattern of [filter] finds, in the order of the patterns, and the others. */
    private fun byPattern(filter: List<NamePattern>, members: List<Member>): Pair<List<Member>, List<Member>> {
        var left = members
        val found = filter.flatMap { pattern ->
            val (now, later) = left.partition { pattern.finds(it.name) }
            left = later
            now
        }
        return found to left
    }

    private fun NamePattern.finds(name: String): Boolean = patterns.finds(this, name)

    /** The type Clash's `exclude-type` would name. */
    private fun typeOf(member: Member): String {
        val name = member.name
        val type = member.server?.type ?: raw[name]?.body?.word("type")?.lowercase() ?: proxies[name]
        return if (type == null) builtInType(name) else adapterType(type)
    }

    private fun adapterType(type: String): String = when (type) {
        "ss" -> "shadowsocks"
        "ssr" -> "shadowsocksr"
        "socks" -> "socks5"
        "select" -> "selector"
        "url-test" -> "urltest"
        "load-balance" -> "loadbalance"
        else -> type
    }

    private fun builtInType(name: String): String = when (name) {
        "DIRECT" -> "direct"
        "REJECT", "REJECT-DROP" -> "reject"
        else -> name.lowercase()
    }

    private fun checkOf(body: JsonObject): GroupCheck {
        // What the group does not say of its check, the lists it uses say of theirs (`health-check`).
        val checks = listsOf(body).mapNotNull { nested[it]?.check }
        fun number(key: String, of: List<JsonObject>): Int? =
            (listOf(body) + of).firstNotNullOfOrNull { said -> said.word(key).toIntOrNull()?.takeIf { it > 0 } }
        val url = body.word("url").ifEmpty { checks.firstNotNullOfOrNull { it.word("url").ifEmpty { null } }.orEmpty() }
        val interval = number("interval", checks.filter { it.flag("enable") }) ?: GroupCheck().interval
        val timeout = number("timeout", checks) ?: GroupCheck().timeout
        val status = body.word("expected-status").replace(",", "/").replace(" ", "")
        return GroupCheck(
            url = url.takeIf { isHttps(it) || isHttp(it) } ?: GroupCheck.DEFAULT_URL,
            interval = interval.coerceIn(ListGroupsLimits.MIN_CHECK_INTERVAL, ListGroupsLimits.MAX_CHECK_INTERVAL),
            timeout = timeout.coerceIn(ListGroupsLimits.MIN_CHECK_TIMEOUT, ListGroupsLimits.MAX_CHECK_MILLIS),
            tolerance = (body.word("tolerance").toIntOrNull() ?: 0).coerceIn(0, ListGroupsLimits.MAX_CHECK_MILLIS),
            status = status.takeIf { STATUS.matches(it) && it.length <= ListGroupsLimits.VALUE }.orEmpty(),
            lazy = body.word("lazy").lowercase() != "false"
        )
    }

    // Rules

    /** Rules being written: consecutive lines of one kind and one target are one. */
    private class Writing(val to: GroupTarget, val atoms: List<Atom>) {
        private val lists = atoms.map { it.field to LinkedHashSet(it.values) }
        val allOf = atoms.size > 1
        val sets: Collection<String> get() = of(Field.SETS)

        fun takes(target: GroupTarget, atom: Atom): Boolean {
            val mine = atoms.singleOrNull() ?: return false
            return to == target && mine.field == atom.field && mine.resolve == atom.resolve &&
                (atom.field != Field.NETWORK || mine.values == atom.values)
        }

        fun add(atom: Atom) {
            lists.single().second.addAll(atom.values)
        }

        // An `AND` holds two of one field only for sets: one of names and one of addresses.
        private fun of(field: Field): List<String> = lists.filter { it.first == field }.flatMap { it.second }

        fun build() = GroupRule(
            to = to,
            names = of(Field.NAMES),
            addresses = of(Field.ADDRESSES),
            ports = of(Field.PORTS),
            sourcePorts = of(Field.SOURCE_PORTS),
            network = of(Field.NETWORK).firstOrNull(),
            programs = of(Field.PROGRAMS),
            sets = of(Field.SETS),
            resolve = atoms.all { it.resolve },
            allOf = allOf
        )
    }

    private val rules = mutableListOf<Writing>()
    private var linesLeft = ListGroupsLimits.RULE_LINES

    private fun write(to: GroupTarget, all: All) {
        val atom = all.singleOrNull()
        val last = rules.lastOrNull()
        if (atom != null && last != null && last.takes(to, atom)) last.add(atom) else rules += Writing(to, all)
    }

    /** Where a rule's target sends, or null where it cannot be followed. */
    private fun targetOf(name: String): GroupTarget? = when {
        name in raw -> GroupTarget.Group(name).takeIf { read[name] is Read.Built }
        name in unbuilt || isPass(name) -> null
        name in servers -> GroupTarget.Server(name)
        else -> when (builtIn(name)) {
            is GroupTarget.Direct -> GroupTarget.Direct()
            is GroupTarget.Block -> GroupTarget.Block()
            else -> null
        }
    }

    /** Reads `rules` and says where what none of them decides goes; null for the first group. */
    private fun readRules(): GroupTarget? {
        for (item in (config["rules"] as? JsonArray).orEmpty()) {
            val line = clashLine(scalar(item))
            // `MATCH` is read however long the list before it is.
            if (line != null && (line.type == "MATCH" || line.type == "FINAL")) {
                return targetOf(line.target).also { if (it == null) leave("MATCH") }
            }
            if (linesLeft <= 0) {
                leave("limit")
                continue
            }
            linesLeft--
            if (line == null) {
                leave("other")
                continue
            }
            val to = targetOf(line.target)
            if (to == null) {
                leave(counted(line.type))
                continue
            }
            for (all in conditions(line, depth = 0)) write(to, all)
        }
        // No `MATCH`: what the last rule does, unless that is to block everything else.
        return rules.lastOrNull()?.to?.takeUnless { it is GroupTarget.Block }
    }

    private fun counted(type: String): String = if (type in KNOWN_TYPES) type else "other"

    /** What [line] asks for: any of the answer's lists, all of one. Empty when it is left out, which is counted here. */
    private fun conditions(line: ClashLine, depth: Int): List<All> {
        val type = line.type
        val value = line.value
        fun no(kind: String = counted(type)): List<All> = emptyList<All>().also { leave(kind) }
        fun one(field: Field, item: String?, resolve: Boolean = true): List<All> =
            if (item == null) no() else listOf(listOf(Atom(field, listOf(item), resolve)))

        if ("src" in line.params) return no("SRC")
        val resolve = "no-resolve" !in line.params
        if (type == "AND" || type == "OR") return logic(type, value, depth)
        if (type.startsWith("PROCESS-")) return one(Field.PROGRAMS, program(type, value))
        if (type == "RULE-SET") return ruleSet(value, resolve, depth)
        if (value.length > ListGroupsLimits.PATTERN) return no()
        return when (type) {
            "DOMAIN" -> one(Field.NAMES, hostName(value)?.let { "full:$it" })
            "DOMAIN-SUFFIX" -> one(Field.NAMES, hostName(value.removePrefix("+.").removePrefix("."))?.let { "domain:$it" })
            "DOMAIN-KEYWORD" -> one(Field.NAMES, value.lowercase().takeIf { it.isPlain() }?.let { "keyword:$it" })
            "DOMAIN-REGEX" -> one(Field.NAMES, enginePattern(value)?.let { "regexp:$it" })
            "DOMAIN-WILDCARD" -> one(Field.NAMES, domainWildcard(value))
            "GEOSITE" -> one(Field.NAMES, value.lowercase().takeIf { SET_CODE.matches(it) }?.let { "geosite:$it" })
            "GEOIP" -> one(Field.ADDRESSES, geoip(value), resolve)
            "IP-CIDR", "IP-CIDR6" -> one(Field.ADDRESSES, prefix(value), resolve)
            "DST-PORT" -> ports(value)?.let { listOf(listOf(Atom(Field.PORTS, it))) } ?: no()
            "SRC-PORT" -> ports(value)?.let { listOf(listOf(Atom(Field.SOURCE_PORTS, it))) } ?: no()
            "NETWORK" -> one(Field.NETWORK, value.lowercase().takeIf { it == "tcp" || it == "udp" })
            else -> no()
        }
    }

    /** `AND` and `OR`, whose value is `((A,x),(B,y))`: any of `OR`'s, and every way of meeting all of `AND`'s. */
    private fun logic(type: String, value: String, depth: Int): List<All> {
        val inner = if (depth < ListGroupsLimits.LOGIC_DEPTH) bracketed(value) else null
        if (inner.isNullOrEmpty()) return emptyList<All>().also { leave(type) }
        val parts = inner.map { part ->
            val line = clashLine(part, targeted = false)
            when {
                line == null || line.type == "MATCH" || line.type == "SUB-RULE" -> emptyList<All>().also { leave(type) }
                else -> conditions(line, depth + 1)
            }
        }
        if (type == "OR") {
            val any = parts.flatten()
            leave("limit", any.size - ListGroupsLimits.ALTERNATIVES)
            return any.take(ListGroupsLimits.ALTERNATIVES)
        }
        var all: List<All> = listOf(emptyList())
        for (part in parts) {
            // What is left out of an `AND` takes the whole of it, and was counted.
            if (part.isEmpty()) return emptyList()
            if (all.size * part.size > ListGroupsLimits.ALTERNATIVES) return emptyList<All>().also { leave("limit") }
            var refused = false
            all = all.flatMap { have ->
                part.mapNotNull { more -> joined(have, more).also { if (it == null) refused = true } }
            }
            if (refused) leave("AND")
        }
        return all
    }

    /** Both lists of conditions as one, or null where one rule of the core cannot hold them. */
    private fun joined(have: All, more: All): All? {
        val all = have.toMutableList()
        for (atom in more) {
            if (atom in all) continue
            if (all.any { clash(it, atom) }) return null
            all += atom
        }
        return all
    }

    private fun clash(one: Atom, other: Atom): Boolean {
        val first = slot(one)
        return first != null && first == slot(other)
    }

    /** The field of the core's rule a condition takes: a set takes that of its names or its addresses. */
    private fun slot(atom: Atom): Field? = if (atom.field != Field.SETS) atom.field else {
        when (remote[atom.values.single()]?.behavior) {
            SetBehavior.DOMAIN -> Field.NAMES
            SetBehavior.IPCIDR -> Field.ADDRESSES
            // A classical set is rules of its own: joined with anything but another set.
            else -> Field.SETS
        }
    }

    // Sets

    private val providers = config["rule-providers"] as? JsonObject
    private val remote = LinkedHashMap<String, RuleSet>()

    private fun ruleSet(name: String, resolve: Boolean, depth: Int): List<All> {
        fun no(kind: String = "RULE-SET"): List<All> = emptyList<All>().also { leave(kind) }
        val body = providers?.get(name) as? JsonObject ?: return no()
        if (name.length > ListGroupsLimits.NAME) return no("limit")
        val behavior = when (body.word("behavior").lowercase()) {
            "domain" -> SetBehavior.DOMAIN
            "ipcidr" -> SetBehavior.IPCIDR
            "classical" -> SetBehavior.CLASSICAL
            else -> return no()
        }
        // `no-resolve` says nothing of names.
        val resolved = resolve || behavior == SetBehavior.DOMAIN
        if (body.word("type").lowercase() == "inline") {
            return if (linesLeft <= 0) no("limit") else inline(body.names("payload"), behavior, resolved, depth)
        }
        if (body.word("type").lowercase() != "http") return no()
        val format = when (body.word("format").lowercase()) {
            "", "yaml" -> SetFormat.YAML
            "text" -> SetFormat.TEXT
            "mrs" -> SetFormat.MRS
            else -> return no()
        }
        val url = body.word("url")
        if (!isHttps(url) || format == SetFormat.MRS && behavior == SetBehavior.CLASSICAL) return no()
        if (name !in remote) {
            if (remote.size >= ListGroupsLimits.SETS) return no("limit")
            val interval = body.word("interval").toIntOrNull()?.coerceAtLeast(0) ?: 0
            remote[name] = RuleSet(name, behavior, format, url, interval)
        }
        return listOf(listOf(Atom(Field.SETS, listOf(name), resolved)))
    }

    /** An inline set's lines in the place of the rule that names it. */
    private fun inline(payload: List<String>, behavior: SetBehavior, resolve: Boolean, depth: Int): List<All> {
        val lines = payload.take(linesLeft.coerceAtLeast(0))
        leave("limit", payload.size - lines.size)
        linesLeft -= lines.size
        if (behavior == SetBehavior.CLASSICAL) {
            return lines.flatMap { text ->
                val line = clashLine(text, targeted = false)
                // A set names no other set, and no rest.
                if (line == null || line.type in setOf("MATCH", "RULE-SET", "SUB-RULE")) {
                    emptyList<All>().also { leave(line?.type?.let(::counted) ?: "other") }
                } else {
                    val asked = conditions(line, depth)
                    if (resolve) asked else asked.map { all -> all.map { it.unresolved() } }
                }
            }
        }
        val names = behavior == SetBehavior.DOMAIN
        val values = lines.mapNotNull { if (names) domainPattern(it) else prefix(it) }
        leave("RULE-SET", lines.size - values.size)
        if (values.isEmpty()) return emptyList()
        return listOf(listOf(Atom(if (names) Field.NAMES else Field.ADDRESSES, values, resolve)))
    }

    private fun Atom.unresolved(): Atom = if (field == Field.ADDRESSES) copy(resolve = false) else this
}

// Values

private val BUILT_INS = setOf("DIRECT", "REJECT", "REJECT-DROP", "PASS", "PASS-RULE", "COMPATIBLE")

/** What a group that waits for its servers sends to. */
private val NOWHERE = GroupTarget.Block()

/** The names the rules and groups of [config] go by, which no server of a nested list may take. */
internal fun namesOf(config: JsonObject): Set<String> = BUILT_INS + "GLOBAL" +
    listOf("proxies", "proxy-groups").flatMap { key ->
        (config[key] as? JsonArray).orEmpty().mapNotNull { item -> (item as? JsonObject)?.word("name")?.takeIf { it.isNotEmpty() } }
    }

private val KNOWN_TYPES = setOf(
    "DOMAIN", "DOMAIN-SUFFIX", "DOMAIN-KEYWORD", "DOMAIN-REGEX", "DOMAIN-WILDCARD", "GEOSITE", "GEOIP", "SRC-GEOIP",
    "IP-CIDR", "IP-CIDR6", "IP-SUFFIX", "IP-ASN", "SRC-IP-CIDR", "SRC-IP-SUFFIX", "SRC-IP-ASN", "SRC-PORT", "DST-PORT",
    "IN-PORT", "IN-TYPE", "IN-USER", "IN-NAME", "DSCP", "UID", "NETWORK", "PROCESS-NAME", "PROCESS-PATH",
    "PROCESS-NAME-REGEX", "PROCESS-PATH-REGEX", "PROCESS-NAME-WILDCARD", "PROCESS-PATH-WILDCARD", "RULE-SET",
    "SUB-RULE", "AND", "OR", "NOT", "MATCH"
)

private val STATUS = Regex("[0-9/-]*")
private val SET_CODE = Regex("[a-z0-9!@._-]{1,100}")
private val COUNTRY = Regex("[a-z0-9_!-]{1,60}")

private fun isHttps(url: String) = url.startsWith("https://") && url.isAddress()

private fun isHttp(url: String) = url.startsWith("http://") && url.isAddress()

private fun String.isAddress() = length <= ListGroupsLimits.URL && none { it.isWhitespace() || it.isISOControl() }

private fun String.isPlain() = isNotEmpty() && length <= ListGroupsLimits.VALUE && none { it.isWhitespace() || it.isISOControl() }

private fun JsonObject.flag(key: String): Boolean = word(key).lowercase() == "true"

/** The scalar items of a list of names; anything else in it is no name. */
private fun JsonObject.names(key: String): List<String> =
    (this[key] as? JsonArray).orEmpty().map(::scalar).filter { it.isNotEmpty() }

/** A name as it is met on the wire: lower case, each label in its `xn--` form; null for none. */
private fun hostName(value: String): String? {
    val name = value.lowercase().removeSuffix(".")
    if (!name.isPlain() || '/' in name) return null
    if (name.all { it.code < 128 }) return name
    return name.split('.').map { Punycode.toAscii(it) ?: return null }.joinToString(".")
}

/**
 * A line of a `domain` set, as Mihomo's sets read one: an exact name, `*` for
 * one whole label, `.x` for the names under x and `+.x` for x and those.
 */
internal fun domainPattern(entry: String): String? {
    var rest = entry.trim()
    val apex = rest.startsWith("+.")
    val under = !apex && rest.startsWith(".")
    rest = if (apex) rest.substring(2) else if (under) rest.substring(1) else rest
    if (rest.endsWith(".") || '+' in rest) return null
    val labels = rest.split('.')
    if (labels.any { it.isEmpty() || '*' in it && it != "*" }) return null
    if (labels.none { it == "*" }) {
        val name = hostName(rest) ?: return null
        return when {
            apex -> "domain:$name"
            under -> "regexp:^.+\\.${escaped(name)}$"
            else -> "full:$name"
        }
    }
    val pattern = labels.map { label ->
        if (label == "*") "[^.]+" else escaped(hostName(label) ?: return null)
    }.joinToString("\\.")
    val before = if (apex) "(.*\\.)?" else if (under) ".+\\." else ""
    return "regexp:^$before$pattern$"
}

/** `DOMAIN-WILDCARD`: `*` is any characters, `?` one. */
private fun domainWildcard(value: String): String? {
    val name = value.lowercase()
    if (!name.isPlain()) return null
    if ('*' !in name && '?' !in name) return hostName(name)?.let { "full:$it" }
    val word = name.removePrefix("*").removeSuffix("*")
    if (name.length > 2 && name.startsWith('*') && name.endsWith('*') && '*' !in word && '?' !in word) return "keyword:$word"
    return "regexp:${wildcard(name)}"
}

private fun wildcard(value: String): String = value.split('*').joinToString(".*", "^", "$") { part ->
    part.split('?').joinToString(".") { escaped(it) }
}

private fun escaped(text: String): String = buildString {
    for (c in text) {
        if (c in "\\.+*?()|[]{}^$") append('\\')
        append(c)
    }
}

private fun geoip(value: String): String? {
    val code = value.lowercase()
    return when {
        code == "lan" -> "geoip:private"
        COUNTRY.matches(code) -> "geoip:$code"
        else -> null
    }
}

/** A prefix in the one spelling the app has for one, or null for what is no address. */
private fun prefix(value: String): String? = (RoutingRule.parse(value.trim()) as? RoutingRule.Cidr)?.prefix

/** `80`, `1000-2000` and several of them with `/` or `,` between. */
private fun ports(value: String): List<String>? {
    val parts = value.split('/', ',').map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.isEmpty() || parts.size > ListGroupsLimits.PORT_RANGES) return null
    return parts.map { part ->
        val ends = part.split('-').map { it.trim().toIntOrNull()?.takeIf { port -> port in 0..65535 } ?: return null }
        when (ends.size) {
            1 -> "${ends[0]}"
            2 -> "${minOf(ends[0], ends[1])}-${maxOf(ends[0], ends[1])}"
            else -> return null
        }
    }
}

/** A rule by program in the core's forms; every one ignores case, as Mihomo does. */
private fun program(type: String, value: String): String? {
    if (value.isEmpty() || value.length > ListGroupsLimits.PATTERN || value.any { it.isISOControl() }) return null
    return when (type) {
        "PROCESS-NAME" -> "name:$value"
        "PROCESS-PATH" -> "path-regexp:^${escaped(value)}$"
        "PROCESS-NAME-REGEX" -> enginePattern(value)?.let { "regexp:$it" }
        "PROCESS-PATH-REGEX" -> enginePattern(value)?.let { "path-regexp:$it" }
        "PROCESS-NAME-WILDCARD" -> "regexp:${wildcard(value)}"
        "PROCESS-PATH-WILDCARD" -> "path-regexp:${wildcard(value)}"
        else -> null
    }
}

/**
 * [pattern] where the core can compile it, or null. The core refuses a whole
 * configuration for one pattern, and its expressions (Rust's) are not Clash's:
 * no looking around, no references back, no possessive or atomic parts, fewer
 * escapes, and a bound on what repetitions may unfold to. So only what both
 * read is let through. A capital letter asks for `(?i)`: Clash ignores case,
 * and names come in lower case.
 */
private fun enginePattern(pattern: String): String? {
    if (pattern.isEmpty() || pattern.length > ListGroupsLimits.PATTERN) return null
    if (!CorePattern(pattern).fits() || runCatching { Regex(pattern) }.isFailure) return null
    return if (pattern.startsWith("(?i)") || pattern.none { it.isUpperCase() }) pattern else "(?i)$pattern"
}

/** A walk over a pattern that knows what the core takes, and roughly how large it unfolds. */
private class CorePattern(private val text: String) {
    private var at = 0

    fun fits(): Boolean = sequence(depth = 0)?.let { it <= PATTERN_SIZE && at == text.length } == true

    /** The size of what stands here up to the closing bracket or the end; null for what is not taken. */
    private fun sequence(depth: Int): Int? {
        var total = 0
        // The last part, while a repetition may follow it.
        var last: Int? = null
        var repeated = false
        while (at < text.length) {
            val c = text[at]
            if (c == ')') break
            at++
            when (c) {
                '*', '+', '?', '{' -> {
                    val part = last ?: return null
                    if (repeated) {
                        // Only the mark of a lazy one.
                        if (c != '?') return null
                        last = null
                        continue
                    }
                    if (c == '{') {
                        val times = times() ?: return null
                        val grown = part.toLong() * times
                        if (grown > PATTERN_SIZE) return null
                        total += grown.toInt() - part
                        last = grown.toInt()
                    }
                    repeated = true
                    continue
                }
                '|', '^', '$' -> last = null
                '(' -> {
                    if (depth >= ListGroupsLimits.LOGIC_DEPTH) return null
                    if (at < text.length && text[at] == '?') {
                        val group = GROUP_HEAD.matchAt(text, at) ?: return null
                        at += group.value.length
                        // Flags alone: a group of their own with nothing in it.
                        if (group.value.endsWith(")")) {
                            last = null
                            repeated = false
                            continue
                        }
                    }
                    val inner = sequence(depth + 1) ?: return null
                    if (at >= text.length) return null
                    at++
                    last = maxOf(inner, 1)
                    total += last
                }
                '[' -> {
                    last = charClass() ?: return null
                    total += last
                }
                '.' -> {
                    last = 2
                    total += 2
                }
                '\\' -> {
                    val e = text.getOrNull(at++) ?: return null
                    last = when {
                        e == 'b' || e == 'B' || e == 'A' || e == 'z' -> null
                        e in "wWDS" -> 5
                        e in "dsnrtf" -> 2
                        e.isPlainPunctuation() -> 1
                        else -> return null
                    }
                    total += last ?: 0
                }
                else -> {
                    last = 1
                    total += 1
                }
            }
            repeated = false
            if (total > PATTERN_SIZE) return null
        }
        return total
    }

    /** The upper bound of `{n}`, `{n,}` or `{n,m}`, the opening brace read. */
    private fun times(): Int? {
        val count = COUNT.matchAt(text, at) ?: return null
        at += count.value.length
        val (low, comma, high) = count.destructured
        return if (comma.isEmpty()) low.toInt() else high.toIntOrNull() ?: (low.toInt() + 1)
    }

    /** A class, its opening bracket read: its size, or null. */
    private fun charClass(): Int? {
        var size = 1
        if (text.getOrNull(at) == '^') {
            at++
            size = 4
        }
        val from = at
        // Whether what was just read stands for many characters: no end of a range there.
        var many = false
        while (at < text.length) {
            val c = text[at++]
            when {
                c == ']' && at - 1 > from -> return size
                c == '[' || c == ']' -> return null
                (c == '&' || c == '-' || c == '~') && text.getOrNull(at) == c -> return null
                c == '\\' -> {
                    val e = text.getOrNull(at++) ?: return null
                    if (e !in "dDsSwWnrtf" && !e.isPlainPunctuation()) return null
                    many = e in "dDsSwW"
                    if (many && text[at - 3] == '-' && at - 3 > from) return null
                    if (e in "wWDS") size = 5
                    if (many && text.getOrNull(at) == '-' && text.getOrNull(at + 1) != ']') return null
                }
            }
        }
        return null
    }

    private fun Char.isPlainPunctuation() = code in 32..126 && !isLetterOrDigit() && this != '<' && this != '>'

    private companion object {
        val GROUP_HEAD = Regex("\\?(?::|<[A-Za-z][A-Za-z0-9_]*>|[ims-]+[:)])")
        val COUNT = Regex("([0-9]{1,4})(?:(,)([0-9]{0,4}))?\\}")
    }
}

/** What a pattern may unfold to: `\\w{100}` or so. Far more than a name asks for, far less than the core's bound. */
private const val PATTERN_SIZE = 500

/** The parts of `((a),(b))`, brackets inside them kept; null when it is not so written. */
private fun bracketed(value: String): List<String>? {
    val all = value.trim()
    if (all.length < 2 || all.first() != '(' || all.last() != ')') return null
    val parts = mutableListOf<String>()
    var depth = 0
    var from = 0
    for (at in 1 until all.length - 1) {
        when (all[at]) {
            '(' -> if (depth++ == 0) from = at + 1
            ')' -> {
                if (--depth < 0) return null
                if (depth == 0) parts += all.substring(from, at)
            }
            ',', ' ' -> Unit
            else -> if (depth == 0) return null
        }
    }
    return parts.takeIf { depth == 0 }
}
