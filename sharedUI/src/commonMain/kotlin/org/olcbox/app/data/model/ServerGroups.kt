package org.olcbox.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.olcbox.app.net.ListAddress

/**
 * What a list that is a Clash config says of its groups: the groups, its rules
 * in its own order (the first that fits decides), the ready sets they name, and
 * where what no rule decides goes. Read by `ClashGroups`, kept by
 * `ListGroupsKeeper`.
 *
 * Every group named by a rule, a member or [rest] is in [groups], and every
 * server is one of the list's by the name it has there.
 */
@Serializable
data class ListGroups(
    val groups: List<ServerGroup> = emptyList(),
    val rules: List<GroupRule> = emptyList(),
    val sets: List<RuleSet> = emptyList(),
    val rest: GroupTarget = GroupTarget.Direct(),
    /** What was not taken, counted by its kind: a rule's type, or a word such as `relay`. */
    @SerialName("left_out")
    val leftOut: Map<String, Int> = emptyMap(),
    /** The files the list names for its `geosite:` and `geoip:` entries (`geox-url`); null for the app's. */
    @SerialName("names_url")
    val namesUrl: String? = null,
    @SerialName("addresses_url")
    val addressesUrl: String? = null
) {
    fun group(name: String): ServerGroup? = groups.firstOrNull { it.name == name }
}

@Serializable
enum class GroupKind {
    /** The person chooses (`select`). */
    SELECT,
    /** The fastest of its members (`url-test`). */
    FASTEST,
    /** The first that answers (`fallback`). */
    FIRST_ALIVE,
    /** One site stays on one member (`load-balance`, consistent hashing or sticky sessions). */
    BY_SITE,
    /** Each connection takes the next member (`load-balance`, round robin). */
    IN_TURN
}

@Serializable
data class ServerGroup(
    val name: String,
    val kind: GroupKind,
    val members: List<GroupTarget>,
    /** The name of the member the group starts on. */
    val first: String,
    val check: GroupCheck = GroupCheck(),
    val hidden: Boolean = false,
    /** An https address of a picture. */
    val icon: String? = null
) {
    /**
     * The member in use for the person's [choice]: theirs where it is still
     * here, else the one the list's author starts on. The choice itself is kept
     * elsewhere and stays: the member may come back.
     */
    fun chosen(choice: String?): GroupTarget? =
        start(members, choice) { it is GroupTarget.Server || it is GroupTarget.Group }
}

/**
 * The member a group starts on, of those that are [left]. A group does not start on DIRECT or
 * REJECT because what should have been first is gone: then one that [leads] to a server is taken,
 * where there is one. DIRECT and REJECT never go, so what is gone always was a server or a group.
 */
fun ServerGroup.start(
    left: List<GroupTarget>,
    choice: String?,
    leads: (GroupTarget) -> Boolean
): GroupTarget? {
    left.firstOrNull { it.name == choice }?.let { return it }
    val author = left.firstOrNull { it.name == first }
    if (author != null && choice == null) return author
    return author?.takeIf(leads) ?: left.firstOrNull(leads) ?: left.firstOrNull()
}

/** How a group that chooses by itself asks its members; the defaults are Clash's. */
@Serializable
data class GroupCheck(
    val url: String = DEFAULT_URL,
    /** Seconds between rounds. */
    val interval: Int = 300,
    /** Milliseconds a member has to answer. */
    val timeout: Int = 5000,
    /** Milliseconds the member in use may be slower than the best and stay. */
    val tolerance: Int = 0,
    /** The statuses that count, as `200/204/401-429`; empty for any. */
    val status: String = "",
    /** No rounds while the group carries nothing. */
    val lazy: Boolean = true
) {
    companion object {
        const val DEFAULT_URL = "https://www.gstatic.com/generate_204"
    }
}

/**
 * Where a rule or a group sends. [name] is what the list calls it, which is what
 * a person reads and what their choice is kept by: a list may call DIRECT
 * "No VPN".
 */
@Serializable
sealed interface GroupTarget {
    val name: String

    /** A server of this list, by its name there ([LocationEntry.listName]). */
    @Serializable
    @SerialName("server")
    data class Server(override val name: String) : GroupTarget

    @Serializable
    @SerialName("group")
    data class Group(override val name: String) : GroupTarget

    @Serializable
    @SerialName("direct")
    data class Direct(override val name: String = "DIRECT") : GroupTarget

    /** REJECT and REJECT-DROP. */
    @Serializable
    @SerialName("block")
    data class Block(override val name: String = "REJECT") : GroupTarget
}

/**
 * Where to send what fits. Within one field any value fits; every field that is
 * not empty has to fit. A rule has more than one such field only where the
 * list said `AND` ([allOf]); the others are consecutive lines of one kind and
 * one target, written as one.
 */
@Serializable
data class GroupRule(
    val to: GroupTarget,
    /** In the core's forms: `domain:`, `full:`, `keyword:`, `regexp:`, `geosite:`. */
    val names: List<String> = emptyList(),
    /** Prefixes and `geoip:`. */
    val addresses: List<String> = emptyList(),
    /** `443` or `1000-2000`, of the destination. */
    val ports: List<String> = emptyList(),
    @SerialName("source_ports")
    val sourcePorts: List<String> = emptyList(),
    /** `tcp` or `udp`; null for both. */
    val network: String? = null,
    /** `name:`, `regexp:` and `path-regexp:`. */
    val programs: List<String> = emptyList(),
    /**
     * Names of [ListGroups.sets]. Two in an `AND` are one of names and one of
     * addresses, which are different fields of the core's rule: both have to fit.
     */
    val sets: List<String> = emptyList(),
    /** False for `no-resolve`: a name is not looked up to meet an address rule. */
    val resolve: Boolean = true,
    /** Made of an `AND`: never joined with another. */
    @SerialName("all_of")
    val allOf: Boolean = false,
    /** What of the person's this is a rule of ([Routed.key]); null for a rule of a list. */
    @Transient
    val of: String? = null
)

@Serializable
enum class SetBehavior { DOMAIN, IPCIDR, CLASSICAL }

@Serializable
enum class SetFormat { YAML, TEXT, MRS }

/** A ready set of rules that a rule names, to be downloaded. An inline one is not here: its lines are in the rules. */
@Serializable
data class RuleSet(
    val name: String,
    val behavior: SetBehavior,
    val format: SetFormat,
    /** https only. */
    val url: String,
    /** Seconds between downloads; 0 where the list names none. */
    val interval: Int = 0
)

/**
 * A site of the person's own in one list: a name, which covers everything under it, or an address
 * range, in the spelling of [org.olcbox.app.net.RoutingRule]; and where they want it to go. Kept by
 * the list's address beside their choices in its groups.
 */
@Serializable
data class OwnSite(
    @SerialName("subscription_url")
    val subscriptionUrl: String,
    val site: String,
    val to: GroupTarget
) {
    companion object {
        /** The most a list holds: each is a rule of the core, beside the list's own. */
        const val PER_LIST = 500
    }
}

/** What is taken of one list. A list is a stranger's text: what is over is left out and counted, never a failure. */
object ListGroupsLimits {
    /** Far above the largest public template (29); every group is a balancer of the core and a row of the screen. */
    const val GROUPS = 200

    /** As many servers as a list brings in (`MAX_LIST_SERVERS`). */
    const val MEMBERS = 2_000

    /** The most servers of a session on the iPhone: each costs the core about 16 KB of the tunnel's 50 MB. */
    const val IPHONE_MEMBERS = 200

    /** All groups' members together: 200 groups of 2000 each would be a file of tens of megabytes. */
    const val ALL_MEMBERS = 50_000

    /** Rule lines, the inline sets' among them: about twice the largest public inline list (ACL4SSR, 10,800). */
    const val RULE_LINES = 20_000

    /** Public templates name under 30; each is a download kept up to date. */
    const val SETS = 100

    /** A name of a group, a set or a server: longer is not a name anybody reads. */
    const val NAME = 200

    /** A domain name is at most this; so is any plain value of a rule. */
    const val VALUE = 253

    /** A pattern the core compiles. The longest in the public templates is under 100. */
    const val PATTERN = 1_000

    /** Conditions one line of `OR` and `AND` may come out as. */
    const val ALTERNATIVES = 64

    /** How deep `AND` and `OR` may stand in one another. */
    const val LOGIC_DEPTH = 8

    /** Groups in groups: the core refuses a deeper configuration. */
    const val GROUP_DEPTH = 8

    /** A set's address, a check's and a picture's. */
    const val URL = 2_048

    /** Ranges one rule of ports may name, as Clash's own limit. */
    const val PORT_RANGES = 28

    /** Seconds between rounds of checks: no phone is to ask oftener than this, nor later than once a day. */
    const val MIN_CHECK_INTERVAL = 10
    const val MAX_CHECK_INTERVAL = 86_400

    /** Milliseconds a check may wait, and a tolerance may be. */
    const val MIN_CHECK_TIMEOUT = 100
    const val MAX_CHECK_MILLIS = 60_000

    /** A filter of names. The longest in the public configs is a little over 1,000. */
    const val FILTER = 4_000

    /** All the different filters of one list together, each kept while the list is read. Public configs have up to 2,800. */
    const val FILTERS = 100_000

    /**
     * Steps one look of a filter may take at a name of [LONG_NAME] characters. The dearest public one takes
     * 1.3 million, three `.*` between words 2.1 million, and four of them 29 million.
     */
    const val LOOK_STEPS = 4_000_000.0
    const val LONG_NAME = 40

    /** Steps the look itself counts as: on Android each goes into native code and back. */
    const val LOOK_ITSELF = 250.0

    /**
     * Calls a look at a name of [NAME] characters may have open at once, on the 512 KB a thread of the
     * iPhone has for them; "all but these" (`((?!HK|JP).)*`) takes half of that.
     */
    const val LOOK_DEPTH = 2_000.0

    /**
     * Steps the filters of one list may take in all: a second or two of a computer for a crafted one. The
     * public config with the dearest filters takes 430 million of them for 2,000 servers, and the one in
     * the middle 75 million; what they really take is a small part of it.
     */
    const val FILTER_STEPS = 600_000_000.0
}

/**
 * Whether a session of [bundle] goes by its list's rules: the list of the active entry was put to
 * go by them, and [groups], which are that list's, are kept. Everything that asks which way a
 * session goes asks here and [goesByServices].
 */
fun goesByRules(bundle: LocationBundleV4, groups: ListGroups?): Boolean {
    if (groups == null || goesByServices(bundle)) return false
    val url = bundle.activeListUrl() ?: return false
    return ListAddress.of(url).address in bundle.settings.listsByRules
}

/**
 * Whether a session of [bundle] goes by the person's services ([ServiceRoutes]), which stand over every
 * list's rules. A pick of a server, of a room or of a list's rules puts them out of use.
 */
fun goesByServices(bundle: LocationBundleV4): Boolean = bundle.settings.services.on

/** The address of the list the active entry is of, or null for none and for one added by hand. */
fun LocationBundleV4.activeListUrl(): String? =
    locations.firstOrNull { it.storageId == activeLocationId }?.subscriptionUrl?.trim()?.takeIf(String::isNotEmpty)
