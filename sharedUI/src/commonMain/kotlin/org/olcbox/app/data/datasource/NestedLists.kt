package org.olcbox.app.data.datasource

import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.olcbox.app.crypt.PlatformCrypto
import org.olcbox.app.data.model.DeviceRefusal
import org.olcbox.app.data.model.ListGroupsLimits
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.repository.RefusedLines
import org.olcbox.app.data.repository.SubscriptionRefreshError
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.TransportGroup
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.captionAt
import org.olcbox.app.net.serverName
import org.olcbox.app.net.transportKind
import org.olcbox.app.net.withCertificateCheck
import kotlin.io.encoding.Base64

/**
 * Where a nested list is asked for, and what is sent there beside what every request has. Both are
 * the key to somebody's subscription: nothing writes this object out.
 */
internal data class NestedRequest(val url: String, val headers: List<Pair<String, String>>) {
    override fun toString(): String = "NestedRequest"
}

/** What asking for a nested list came to. */
internal sealed interface NestedAnswer {
    /** The servers of its text ([NestedLists.read]), or null for a text without one. */
    class Came(val read: ParsedImport?) : NestedAnswer

    /** Its provider closed it, whoever asks. */
    class Closed(val why: DeviceRefusal) : NestedAnswer

    class Silent(val error: SubscriptionRefreshError, val status: Int? = null) : NestedAnswer
}

/** A server of a nested list, as the groups of the config around it take it. */
internal class NestedServer(
    /** Its name in the nested list, which is what filters look at. */
    val there: String,
    /** Its name here ([LocationEntry.listName]), which no other server of the whole list has. */
    val name: String,
    /** The word a config has for its kind. */
    val type: String
)

/** What came of a nested list, for the groups that use it. */
internal class NestedServers(
    /** The name groups `use` it by. */
    val list: String,
    val servers: List<NestedServer>,
    /** It is asked at every refresh, and there is nothing of it yet. */
    val waits: Boolean = false,
    /** Its `health-check`. */
    val check: JsonObject? = null
)

/** A list together with the servers of the lists inside it. */
internal class WholeList(
    /** Null where no server came of any of them. */
    val parsed: ParsedImport?,
    val nested: List<NestedServers>,
    /** What the log is to be told. No address is in it. */
    val notes: List<String>,
    /** Why the last nested list that brought nothing did so. */
    val failure: NestedAnswer.Silent?
)

/**
 * The lists a Clash config names for its servers (`proxy-providers`): a list inside the list. Of each
 * the servers are taken and nothing else: not its groups, its rules, its words about itself, nor lists
 * inside it. They are servers of the list that names them, and come, stay and go with it.
 *
 * They are read as Mihomo reads them. What a list says of its servers comes first, its filters looking
 * at their names as they are there and its `override` changing them after; then the config's groups look
 * at the changed names.
 */
internal class NestedLists private constructor(
    private val lists: List<NestedList>,
    /** How many are left out, by why. */
    private val leftOut: Map<String, Int>,
    /** The names the config's rules and groups go by. */
    private val names: Set<String>
) {
    /** What is to be asked; two lists made of one address are one request. */
    val requests: List<NestedRequest> = lists.mapNotNull { it.request }.distinct()

    /** How often the whole is asked when the list itself says [said]: as often as the one that wants it most. */
    fun intervalHours(said: Int?): Int? {
        val nested = lists.mapNotNull { it.hours }.minOrNull() ?: return said
        return minOf(nested, said ?: SubscriptionMetadata.DEFAULT_UPDATE_INTERVAL_HOURS)
    }

    /**
     * [own], the servers the config names itself, and behind them those of the nested lists, in the
     * config's order. A list that was asked and did not answer keeps its servers of [stored], the
     * entries the store has of the whole list; one that its provider closed keeps none.
     */
    fun whole(own: ParsedImport?, answers: Map<NestedRequest, NestedAnswer>, stored: List<LocationEntry>): WholeList {
        val notes = leftOut.map { (why, times) -> "Nested lists left out: $times ($why)" }.toMutableList()
        val before = underTheirKeys(stored)
        val kept = before.groupBy { it.nestedList }
        var failure: NestedAnswer.Silent? = null

        val brought = lists.map { list ->
            val said = "Nested list \"${list.label}\""
            val answer = if (list.request == null) NestedAnswer.Came(list.written) else answers[list.request]
            val came = (answer as? NestedAnswer.Came)?.let { list.servers(it.read) }.orEmpty()
            when {
                came.isNotEmpty() -> came
                answer is NestedAnswer.Closed -> {
                    failure = NestedAnswer.Silent(SubscriptionRefreshError.DeviceRefused("", answer.why))
                    notes += "$said is closed by its provider (${answer.why.wireName}): its servers are gone"
                    emptyList()
                }
                else -> {
                    val silent = answer as? NestedAnswer.Silent ?: NestedAnswer.Silent(SubscriptionRefreshError.Empty)
                    failure = silent
                    // The store may have the whole list twice, where its person wants it so.
                    val stay = if (list.request == null) emptyList() else {
                        kept[list.key].orEmpty().map { it.asThere() }.distinctBy { it.listName }
                    }
                    val instead = if (stay.isEmpty()) list.servers(list.written) else emptyList()
                    notes += "$said: ${reason(silent)}, " + when {
                        stay.isNotEmpty() -> "its servers stay as they were (${stay.size})"
                        instead.isNotEmpty() -> "those the config has for it stand in (${instead.size})"
                        else -> "nothing of it is here yet"
                    }
                    stay.ifEmpty { instead }
                }
            }
        }

        val mine = own?.bundle?.locations.orEmpty()
        val shares = shares(brought.map { it.size }, MAX_LIST_SERVERS - mine.size)
        val within = brought.zip(shares) { servers, share -> servers.take(share) }
        val over = brought.sumOf { it.size } - within.sumOf { it.size }
        if (over > 0) notes += "Nested lists: $over servers left out, a list brings in $MAX_LIST_SERVERS at most"

        val apart = apart(mine, within, before)
        val all = mine + apart.flatten()
        val texts = listOfNotNull(own) + answers.values.mapNotNull { (it as? NestedAnswer.Came)?.read } +
            lists.filter { it.request == null }.mapNotNull { it.written }
        return WholeList(
            parsed = if (all.isEmpty()) null else ParsedImport(
                bundle = LocationBundleV4(activeLocationId = all.first().storageId, locations = all),
                mode = ImportMode.Additive,
                leftOut = over > 0 || texts.any { it.leftOut },
                refusedLines = RefusedLines(
                    notSupported = texts.sumOf { it.refusedLines.notSupported } + leftOut.values.sum(),
                    damaged = texts.sumOf { it.refusedLines.damaged },
                    thisDevice = texts.sumOf { it.refusedLines.thisDevice }
                )
            ),
            nested = lists.mapIndexed { at, list ->
                NestedServers(
                    list = list.name,
                    servers = apart[at].mapNotNull { entry ->
                        val name = entry.listName?.takeIf { entry.canBeMember() } ?: return@mapNotNull null
                        NestedServer(entry.nestedName ?: name, name, entry.kind.clashWord())
                    },
                    waits = list.request != null && apart[at].isEmpty(),
                    check = list.check
                )
            },
            notes = notes,
            failure = failure
        )
    }

    /**
     * How many servers each list may bring, of those it has ([wanted]), where there is [room] for so many of
     * them all: an even part, and what one does not need is the others'. None is left without any for being the last.
     */
    private fun shares(wanted: List<Int>, room: Int): List<Int> {
        val shares = IntArray(wanted.size)
        var left = room.coerceAtLeast(0)
        wanted.indices.sortedBy { wanted[it] }.forEachIndexed { place, at ->
            shares[at] = minOf(wanted[at], left / (wanted.size - place))
            left -= shares[at]
        }
        return shares.toList()
    }

    /**
     * [stored] with every server under the key its list has now. A provider changes the address of a list,
     * and an author its name: the list whose other half is the same is that list, and not a new one.
     */
    private fun underTheirKeys(stored: List<LocationEntry>): List<LocationEntry> {
        val had = stored.mapNotNullTo(LinkedHashSet()) { it.nestedList }
        val now = HashMap<String, String>()
        for (half in listOf<(String) -> String>({ it.takeLast(HALF_KEY) }, { it.take(HALF_KEY) })) {
            for (list in lists) {
                if (list.key in had || list.key in now.values) continue
                val same = had.firstOrNull { old -> old !in now && lists.none { it.key == old } && half(old) == half(list.key) }
                if (same != null) now[same] = list.key
            }
        }
        return if (now.isEmpty()) stored else stored.map { it.copy(nestedList = now[it.nestedList] ?: it.nestedList) }
    }

    /**
     * [brought], the servers of each list, under names of which each is one server's alone. What the
     * config calls a server, a group or a rule stays that one's; of two lists' servers with one name
     * the later gets its list's name behind it. The lines of one exit ([TransportGroup]) are decided
     * together, so that they stay one and never fall in with those of another list's exit.
     *
     * A server that was here [before] keeps its name as long as it can: a choice in a group is kept by
     * the name, and would go over to another list's server with it.
     */
    private fun apart(
        own: List<LocationEntry>,
        brought: List<List<LocationEntry>>,
        before: List<LocationEntry>
    ): List<List<LocationEntry>> {
        val taken = names.toHashSet()
        own.mapNotNullTo(taken) { it.listName }
        // Whose each exit is: a place in the lists, or the config's own.
        val owners = HashMap<String, Int>()
        for (name in taken + own.map { it.name }) owners[exitOf(name)] = OWN
        val had = HashMap<Pair<String?, String>, String>()
        for (entry in before) entry.listName?.let { had[entry.nestedList to (entry.nestedName ?: it)] = it }
        // The exits of a list that go by its name too.
        val told = HashSet<Pair<Int, String>>()

        fun take(at: Int, name: String): Boolean {
            val exit = exitOf(name)
            if (owners.getOrElse(exit) { at } != at || !taken.add(name)) return false
            owners[exit] = at
            return true
        }

        val named = brought.mapIndexed { at, servers ->
            servers.map { server ->
                val there = server.calledThere()
                had[server.nestedList to there]?.takeIf { take(at, it) }
                    ?.also { if (it != there) told += at to exitOf(there) }
            }
        }
        return brought.mapIndexed { at, servers ->
            servers.mapIndexedNotNull { index, server ->
                val there = server.calledThere()
                var name = named[at][index]
                if (name == null && (at to exitOf(there)) !in told && take(at, there)) name = there
                // Every number makes another exit of it, so one more than there are is always free.
                var number = 1
                while (name == null && number <= owners.size + 1) {
                    val label = lists[at].label + if (number == 1) "" else " $number"
                    name = withLabel(there, label).takeIf { take(at, it) }
                    number++
                }
                if (name == null) return@mapIndexedNotNull null
                server.copy(
                    name = serverName(name).name.ifBlank { server.name },
                    listName = name.takeIf { it.length <= ListGroupsLimits.NAME },
                    nestedName = there.takeIf { it != name && it.length <= ListGroupsLimits.NAME }
                )
            }
        }
    }

    private fun exitOf(name: String): String = TransportGroup.baseName(serverName(name).name)

    /** `DE · Hysteria2` with the list's [label]: `DE (label) · Hysteria2`, the line's kind and the caption still last. */
    private fun withLabel(name: String, label: String): String {
        val caption = captionAt(name)
        val line = name.substring(0, caption).trim()
        val exit = TransportGroup.baseName(line)
        return "$exit ($label)" + line.substring(exit.length) + name.substring(caption)
    }

    companion object {
        /** More is a list of lists: nobody keeps that many by hand. */
        const val MAX = 16

        /** How many are asked at once: each may hold as much as a list does. */
        const val AT_ONCE = 8

        private const val OWN = -1

        /** What Mihomo calls itself where a config says nothing else, and hosts choose the form of their answer by. */
        private const val AGENT = "clash.meta/1.19.36"

        /** Those of [config], which came from [listUrl], or null when it names none. */
        fun of(config: JsonObject, listUrl: String): NestedLists? {
            val written = (config["proxy-providers"] as? JsonObject)?.takeIf { it.isNotEmpty() } ?: return null
            val patterns = NamePatterns()
            val agent = config.word("global-ua").takeIf(::canBeSent) ?: AGENT
            val leftOut = LinkedHashMap<String, Int>()
            val lists = mutableListOf<NestedList>()
            written.entries.forEachIndexed { at, (name, body) ->
                val read = if (lists.size >= MAX) LeftOut("more than $MAX") else {
                    readList(name, number = at + 1, body as? JsonObject ?: JsonObject(emptyMap()), patterns, agent, listUrl)
                }
                when (read) {
                    is NestedList -> lists += read
                    is LeftOut -> leftOut[read.why] = (leftOut[read.why] ?: 0) + 1
                }
            }
            return NestedLists(lists, leftOut, namesOf(config))
        }

        /**
         * The servers of [text], a nested list of the list at [listUrl], or null for a text without one. It
         * is a stranger's: whatever it does to the reader, the other lists still come in.
         */
        fun read(text: String, listUrl: String, fragment: String? = null): ParsedImport? =
            runCatching { ListReader.read(text.normalizedImportText(), listUrl, fragment = fragment) }.getOrNull()

        private fun reason(silent: NestedAnswer.Silent): String = when (silent.error) {
            SubscriptionRefreshError.Rejected, SubscriptionRefreshError.ServerError -> "its host answered ${silent.status}"
            SubscriptionRefreshError.Unreachable -> "no answer"
            SubscriptionRefreshError.TooLarge -> "too large"
            SubscriptionRefreshError.Undecryptable -> "it does not come encrypted as it should"
            SubscriptionRefreshError.Empty -> "no server in it that the app can use"
            is SubscriptionRefreshError.DeviceRefused -> "its provider gives it only to a device that names itself"
        }
    }
}

private sealed interface ListRead

private class LeftOut(val why: String) : ListRead

/** One of a config's `proxy-providers`, as the app takes it. */
private class NestedList(
    /** The name groups `use` it by. */
    val name: String,
    /** What the log calls it and what tells its servers from another list's: never an address. */
    val label: String,
    /** What its servers are kept by ([LocationEntry.nestedList]). */
    val key: String,
    /** Null for one that is written in the config (`inline`). */
    val request: NestedRequest?,
    written: () -> ParsedImport?,
    /** How often it wants to be asked; null where it does not say. */
    val hours: Int?,
    val check: JsonObject?,
    private val choice: Choice
) : ListRead {
    /** The servers the config itself has for it (`payload`). For one that is asked they stand in until it answers. */
    val written: ParsedImport? by lazy(written)

    /** Those of [read], what the list's text came out as, that it takes, by the names it gives them. */
    fun servers(read: ParsedImport?): List<LocationEntry> = try {
        choice.of(read?.bundle?.locations.orEmpty()).map { it.copy(nestedList = key) }
    } catch (_: FiltersSpent) {
        emptyList()
    }
}

/** What a nested list says of its servers: which of them it takes (`filter` and the like) and how it changes them (`override`). */
private class Choice(
    private val patterns: NamePatterns,
    private val filter: List<NamePattern>,
    private val excluded: List<NamePattern>,
    private val excludedTypes: Set<String>,
    private val renames: List<Pair<NamePattern, String>>,
    private val prefix: String,
    private val suffix: String,
    /** Whether the servers' certificates go unchecked, where the list says it for all of them. */
    private val unchecked: Boolean?
) {
    fun of(found: List<LocationEntry>): List<LocationEntry> {
        val names = numbered(found.map { it.calledThere() })
        var left = found.indices.filter { at ->
            found[at].kind.clashWord() !in excludedTypes && excluded.none { patterns.finds(it, names[at]) }
        }
        // Several patterns are an order too.
        val taken = if (filter.isEmpty()) left else filter.flatMap { pattern ->
            val (now, later) = left.partition { patterns.finds(pattern, names[it]) }
            left = later
            now
        }
        val called = numbered(taken.map { renamed(names[it]) })
        return taken.mapIndexed { place, at ->
            val entry = found[at]
            entry.copy(
                listName = called[place],
                nestedName = null,
                rawLink = if (unchecked == null) entry.rawLink else entry.rawLink?.let { withCertificateCheck(it, unchecked) }
            )
        }
    }

    private fun renamed(name: String): String {
        val changed = renames.fold(name) { now, (pattern, target) -> patterns.replaced(pattern, now, target) }
        return "$prefix$changed$suffix".trim().ifEmpty { name }
    }

    /**
     * One name said several times is numbered, as Mihomo numbers the links of a list: `DE`, `DE-01`, `DE-02`.
     * A number another of them is called by already is passed over.
     */
    private fun numbered(names: List<String>): List<String> {
        val taken = names.toHashSet()
        val numbers = HashMap<String, Int>()
        return names.map { name ->
            var number = numbers[name] ?: 0
            var called = name
            while (number > 0) {
                called = "$name-${number.toString().padStart(2, '0')}"
                if (taken.add(called)) break
                number++
            }
            numbers[name] = number + 1
            called
        }
    }
}

private fun readList(
    name: String,
    number: Int,
    body: JsonObject,
    patterns: NamePatterns,
    agent: String,
    listUrl: String
): ListRead {
    val override = body["override"] as? JsonObject ?: JsonObject(emptyMap())
    val url = body.word("url")
    val payload = (body["payload"] as? JsonArray)?.takeIf { it.isNotEmpty() }
    val request = when (body.word("type").lowercase()) {
        "http" -> requestOf(url, body, agent) ?: return LeftOut("no https address")
        "inline" -> if (payload == null) return LeftOut("nothing in it") else null
        "file" -> return LeftOut("a file, which is not on this device")
        else -> return LeftOut("a kind the app does not read")
    }
    // Every server of it goes through another one: the app dials no chain.
    if (override.word("dialer-proxy").ifEmpty { body.word("dialer-proxy") } !in setOf("", "DIRECT")) return LeftOut("dialer-proxy")
    // What such an expression makes of the servers cannot be told here, their names included.
    if (!(override["override-expr"] as? JsonArray).isNullOrEmpty()) return LeftOut("override-expr")
    val filter = patterns.of(body.word("filter")) ?: return LeftOut("a filter the app does not run")
    val excluded = patterns.of(body.word("exclude-filter")) ?: return LeftOut("a filter the app does not run")
    val changes = (override["proxy-name"] as? JsonArray).orEmpty().map { it as? JsonObject ?: JsonObject(emptyMap()) }
    val renames = changes.take(MAX_CHANGES).map { change ->
        (patterns.one(change.word("pattern")) ?: return LeftOut("a filter the app does not run")) to change.text("target")
    }
    val prefix = override.text("additional-prefix")
    val suffix = override.text("additional-suffix")
    if (changes.size > MAX_CHANGES || (renames.map { it.second } + prefix + suffix).any { it.length > ListGroupsLimits.NAME }) {
        return LeftOut("names too long")
    }
    return NestedList(
        name = name,
        label = labelOf(name, url, number),
        key = keyOf(name, url),
        request = request,
        written = { payload?.let { NestedLists.read(JsonObject(mapOf("proxies" to it)).toString(), listUrl) } },
        hours = body.word("interval").toIntOrNull()?.takeIf { it > 0 && request != null }?.let { seconds ->
            ((seconds - 1) / 3_600 + 1).coerceAtMost(SubscriptionMetadata.MAX_UPDATE_INTERVAL_HOURS)
        },
        check = body["health-check"] as? JsonObject,
        choice = Choice(
            patterns = patterns,
            filter = filter,
            excluded = excluded,
            excludedTypes = body.word("exclude-type").split('|').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
            renames = renames,
            prefix = prefix,
            suffix = suffix,
            unchecked = when (override.word("skip-cert-verify").lowercase()) {
                "true" -> true
                "false" -> false
                else -> null
            }
        )
    )
}

/**
 * What Clash would send for the list at [url], or null where that is no https address. Of the headers the
 * config writes for it only those that say who asks, with which key and for what are sent. They are the
 * author's words for this one address and hold nothing of this device; the client drops the key itself when
 * it is sent on to another host. A header that is a part of how the request is carried is not the config's to say.
 */
private fun requestOf(url: String, body: JsonObject, agent: String): NestedRequest? {
    val plain = url.length <= MAX_NESTED_URL && url.none { it.isWhitespace() || it.isISOControl() }
    val address = url.takeIf { plain && it.startsWith("https://", ignoreCase = true) }
        ?.let { runCatching { Url(it) }.getOrNull() }?.takeIf { it.host.isNotEmpty() } ?: return null
    val sent = LinkedHashMap<String, List<String>>()
    for ((name, said) in (body["header"] as? JsonObject).orEmpty()) {
        val lower = name.trim().lowercase()
        if (lower !in SENT && !lower.startsWith("x-") || lower.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' }) continue
        val values = ((said as? JsonArray)?.map(::scalar) ?: listOf(scalar(said))).filter(::canBeSent)
        if (values.isNotEmpty() && sent.size < MAX_HEADERS) sent[lower] = values.take(MAX_HEADERS)
    }
    sent[USER_AGENT] = listOf(sent[USER_AGENT]?.first() ?: agent)
    val user = address.user
    if (user != null) {
        val login = "$user:${address.password.orEmpty()}"
        sent[AUTHORIZATION] = listOf("Basic " + Base64.Default.encode(login.encodeToByteArray()))
    }
    return NestedRequest(
        url = if (user == null) url else URLBuilder(address).apply { this.user = null; password = null }.buildString(),
        headers = sent.flatMap { (name, values) -> values.map { asClashWrites(name) to it } }
    )
}

/** `x-plan` as `X-Plan`: some hosts know their header by these letters alone. */
private fun asClashWrites(header: String): String =
    header.split('-').joinToString("-") { part -> part.replaceFirstChar { it.uppercaseChar() } }

private val USER_AGENT = HttpHeaders.UserAgent.lowercase()
private val AUTHORIZATION = HttpHeaders.Authorization.lowercase()
private val SENT = setOf(USER_AGENT, AUTHORIZATION, HttpHeaders.Accept.lowercase())

private fun canBeSent(value: String): Boolean = value.isNotEmpty() && value.length <= MAX_HEADER && value.all { it in ' '..'~' }

/** Longer than any other address of a list: a converter's holds the lists it is made of. */
private const val MAX_NESTED_URL = 8_192
private const val MAX_HEADER = 2_048
private const val MAX_HEADERS = 16

/** How often an `override` may change a name: public ones do it under ten times. */
private const val MAX_CHANGES = 50

/** What a label is cut to: it stands behind a server's name. */
private const val MAX_LABEL = 40

/** From this length on a piece of an address may be its key. */
private const val MIN_SECRET = 6

/** [name] for a person to read, or the list's [number] in the config where the name would tell its address. */
private fun labelOf(name: String, url: String, number: Int): String {
    val pieces = url.substringAfter("://").split('/', '?', '&', '=', '#', '@', ':').filter { it.length >= MIN_SECRET }
    val tells = "://" in name || pieces.any { name.contains(it, ignoreCase = true) }
    // A caption in it would be the caption of every server it stands behind.
    val said = sellerText(name, MAX_LABEL)?.let { it.substring(0, captionAt(it)).trim() }
    return said?.takeUnless { tells || it.isEmpty() } ?: "$number"
}

/** One half says the list's name and the other its address, and neither can be read out of it. */
private fun keyOf(name: String, url: String): String = listOf(name, url).joinToString("") { text ->
    PlatformCrypto.sha256(text.encodeToByteArray()).copyOf(HALF_KEY / 2).toHexString()
}

private const val HALF_KEY = 12

/**
 * Whether a group may send by it. A room and a line through a relay may not: each time one is dialled,
 * for a check too, it takes a place in somebody's call.
 */
internal fun LocationEntry.canBeMember(): Boolean = when (kind) {
    LocationKind.Olcrtc -> false
    LocationKind.Hysteria2 -> location.transportKind() != TransportKind.Relay
    else -> true
}

/** The word a Clash config has for this kind of line. */
private fun LocationKind.clashWord(): String = when (this) {
    LocationKind.Shadowsocks -> "ss"
    LocationKind.Socks -> "socks5"
    else -> name.lowercase()
}

/** What the list a server came in calls it. A link's caption is no part of it: a provider changes that, and a choice is kept by the name. */
private fun LocationEntry.calledThere(): String =
    nestedName ?: listName ?: rawLink?.let(LinkParser::parse)?.tag?.let { serverName(it).name } ?: name

/** A stored server as it was when its nested list brought it. */
private fun LocationEntry.asThere(): LocationEntry = copy(listName = calledThere(), nestedName = null)

/** A value with its blanks, which [word] takes off: those a prefix ends with are a part of it. */
private fun JsonObject.text(key: String): String =
    (this[key] as? JsonPrimitive)?.takeUnless { it === JsonNull }?.content.orEmpty()
