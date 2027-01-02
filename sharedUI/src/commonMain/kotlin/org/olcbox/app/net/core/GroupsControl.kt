package org.olcbox.app.net.core

import kotlin.concurrent.Volatile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.util.nowMillis

/** One member of a group as it stands, by the name the list gives it. */
data class MemberState(
    val name: String,
    /**
     * The round trip of its last answer, which is what a person knows as the delay. The groups themselves
     * choose by the whole time, with the opening of the connection in it. Null when nobody has asked it, or when [silent].
     */
    val delayMs: Int?,
    /** It was asked and did not answer. */
    val silent: Boolean
)

data class GroupState(
    val name: String,
    val kind: GroupKind,
    val hidden: Boolean,
    val icon: String?,
    /** The member new connections go by; null where they are spread over several. */
    val member: String?,
    /** The server at the end of that choice, by its name in the list; null where there is no one. */
    val server: String?,
    val members: List<MemberState>
)

data class FlowState(
    val id: Long,
    /** The name the rules were asked for, else the address. */
    val site: String,
    val port: Int,
    val network: String,
    /** The list's rule that took it, by its place in [org.olcbox.app.data.model.ListGroups.rules]; null for none of them. */
    val rule: Int?,
    val group: String?,
    /** The server it went by, or DIRECT and REJECT as the list calls them. */
    val server: String?,
    val program: String?,
    val sent: Long,
    val received: Long,
    val ended: Boolean,
    /** Through a server, past the VPN, or stopped: [server] of the latter two is the list's own word. */
    val kind: FlowKind = FlowKind.SERVER,
    /** In a session by the person's services, whose rule took it ([GroupsSession.said]); null for none of them. */
    val said: String? = null
)

enum class FlowKind { SERVER, DIRECT, BLOCKED }

/**
 * A running session with groups, as the screens see and steer it. Everything is named as the list
 * names it. The two flows ask the core once a second while somebody collects them, and never else.
 */
interface GroupsControl {
    /** What the running session was written from. */
    val built: BuiltFrom

    /** What its rules named that was not on the device when it was written. */
    val missing: Set<String>

    /** Whether it goes by the person's services, and not by a list's rules. */
    val byServices: Boolean get() = false

    /** Whether the device has a network at all, as [groups] last heard of it: an iPhone's tunnel says when it has none. */
    val hasNetwork: Boolean get() = true

    fun groups(): Flow<List<GroupState>>
    fun connections(): Flow<List<FlowState>>

    /** New connections of [group] go by [member], or as the author wrote with none; those it had are closed. Kept.
     * False when the running session has no such group or member: it was written before the list
     * changed, and nothing is done or kept.
     */
    suspend fun choose(group: String, member: String?): Boolean

    /** Every member of [group] is asked whether it answers; [groups] shows the answers as they come. */
    suspend fun test(group: String)

    suspend fun close(connection: Long)

    /**
     * Goes on by the rules of [launch], where they are all that differs from what runs: the connections
     * they send another way are closed, and nothing else ends. False where a server or a group differs
     * too, or the core does not take them: then nothing is changed, and it takes a new start.
     */
    suspend fun take(launch: GroupsLaunch): Boolean = false
}

/**
 * The running core's own calls, by its tags: the library's on Android, lines to the engine's stdin on
 * computers. The two documents are the C ABI's (`docs/ffi.md` of the engine); null where the core
 * did not answer.
 */
interface GroupsCore {
    suspend fun selection(): String?
    suspend fun connections(): String?

    /** The override of the group (cleared with no [member]), and its connections closed. */
    suspend fun select(group: String, member: String?)
    suspend fun check(group: String)
    suspend fun close(connection: Long)

    /**
     * The `routing` of [config] in place of the running one, whose balancers it must have, and the
     * connections it sends another way closed. False where the core does not take it, and then the one it
     * had stands.
     */
    suspend fun rules(config: String): Boolean = false
}

/**
 * One message to the running packet tunnel's extension and its answer; null with no tunnel to ask
 * and from an extension that has none ([ExtensionGroupsCore]).
 */
interface ExtensionGroupsMessages {
    suspend fun ask(message: String): String?

    /** Puts [config] and the [rules] of it beside the files of the running session, for the extension to take; false where it could not. */
    suspend fun hand(config: String, rules: String): Boolean = false
}

/** [GroupsSession.choices], told to the core that has just started from the session's config. */
suspend fun GroupsSession.tell(core: GroupsCore) {
    choices.forEach { (group, member) -> core.select(group, member) }
}

/** [GroupsSession.choices] as the file the iPhone's extension keeps them in; null where there are none. */
fun GroupsSession.choicesDocument(): String? = choices.takeIf { it.isNotEmpty() }
    ?.let { kept -> JsonObject(kept.mapValues { JsonPrimitive(it.value) }).toString() }

/** [GroupsControl] over one run of a core that was written as [started]. */
class SessionGroupsControl(
    started: GroupsSession,
    private val core: GroupsCore,
    /** Keeps the person's choice for the next start of this list. */
    private val keep: suspend (group: String, member: String?) -> Unit,
    private val everyMillis: Long = 1_000,
    /** Writes what [GroupsLaunch] asks for with everything else as [started] was written; null where a session takes no new rules. */
    private val write: (suspend (GroupsLaunch) -> GroupsSession)? = null,
    /** Told the session that is about to go on in place of the one before. */
    private val before: suspend (GroupsSession) -> Unit = {},
    /** The core has just been started as [started] has it; else it runs already, and the person may have chosen since. */
    justStarted: Boolean = true
) : GroupsControl {
    /** What runs, by its rules of now. Its groups are [started]'s whatever the rules are. */
    @Volatile private var session: GroupsSession = started

    /** What ran before, each with when it ended. */
    @Volatile private var ended: List<Pair<Long, GroupsSession>> = emptyList()
    private val startedWith = started.start

    /** What was chosen here, by the groups' names; null where a choice was taken back. */
    private val chosen = MutableStateFlow<Map<String, String?>>(if (justStarted) startedWith else emptyMap())
    private val taking = Mutex()
    private val byTag = started.groups.flatMap { group ->
        listOfNotNull(group.tag to group, group.twin?.let { it.tag to group })
    }.toMap()
    override val built: BuiltFrom get() = session.built
    override val missing: Set<String> get() = session.missing
    override val byServices: Boolean get() = session.byServices

    @Volatile override var hasNetwork: Boolean = true
        private set

    override fun groups(): Flow<List<GroupState>> = flow {
        while (true) {
            core.selection()?.let { states(it) }?.let { emit(it) }
            delay(everyMillis)
        }
    }.asked()

    override fun connections(): Flow<List<FlowState>> = flow {
        while (true) {
            core.connections()?.let { flows(it) }?.let { emit(it) }
            delay(everyMillis)
        }
    }.asked()

    /** The documents tell of every server of the session: they are read where nothing is drawn, and only the last one counts. */
    private fun <T> Flow<T>.asked(): Flow<T> = conflate().flowOn(Dispatchers.Default)

    override suspend fun choose(group: String, member: String?): Boolean {
        val of = session.groups.firstOrNull { it.name == group } ?: return false
        // Taken back in a select group, the author's member is chosen: a core that is only cleared
        // goes back to the config's first, which is the choice the session may have started with.
        val tag = if (member == null) of.author else of.members[member] ?: return false
        try {
            core.select(of.tag, tag)
        } catch (_: OtherSession) {
            return false
        }
        // The twin follows wherever the member has a version that reaches a server; else it stays
        // where it is. Taken back, it is the author's again.
        of.twin?.let { twin ->
            if (member == null && of.author == null) core.select(twin.tag, null)
            else (if (member == null) twin.author else twin.members[member])?.let { core.select(twin.tag, it) }
        }
        chosen.update { it + (group to member) }
        keep(group, member)
        return true
    }

    override suspend fun take(launch: GroupsLaunch): Boolean = taking.withLock {
        val write = write ?: return false
        val from = session
        // By the choices of the start, which are in the config: those made since the core has been told.
        val next = try {
            withContext(Dispatchers.Default) { write(launch.choosing(from.start)) }
        } catch (_: IllegalArgumentException) {
            return false
        }
        if (from.frame.isEmpty() || next.frame != from.frame) return false
        if (next.config != from.config) {
            before(next)
            val taken = try {
                core.rules(next.config)
            } catch (_: OtherSession) {
                false
            }
            if (!taken) return false
            ended = (ended + (nowMillis() to from.copy(config = ""))).takeLast(KEPT_RULES)
        } else if (next != from) {
            // The same under other names, by which whoever takes the session back is to know it too.
            before(next)
        }
        session = next
        // Where what no service takes goes is a choice in a group of the session's own.
        if (launch.services != null) launch.choices.forEach { (group, member) -> if (chosenIn(group) != member) choose(group, member) }
        return true
    }

    /** The member [group] is on: as it was told here, or as the core says where another run of the app told it. */
    private suspend fun chosenIn(group: String): String? =
        chosen.value[group] ?: core.selection()?.let(::states)?.firstOrNull { it.name == group }?.member

    override suspend fun test(group: String) {
        session.groups.firstOrNull { it.name == group }?.let { core.check(it.tag) }
    }

    override suspend fun close(connection: Long) = core.close(connection)

    private fun states(document: String): List<GroupState>? {
        val root = document(document) ?: return null
        hasNetwork = root.text("network") != "false"
        val found = root.list("groups").associateBy { it.text("tag") }
        val chosen = chosen.value
        return session.groups.map { group ->
            val state = found[group.tag]
            // By the balancer's own tags: one outbound may stand for several names of the list, and which
            // of them the person chose the core does not know.
            val said = state?.list("members").orEmpty().associateBy { it.text("tag") }
            val wanted = if (group.name in chosen) chosen[group.name] else startedWith[group.name]
            GroupState(
                name = group.name,
                kind = group.kind,
                hidden = group.hidden,
                icon = group.icon,
                member = state?.text("current")?.let { tag -> group.named(tag, wanted) },
                server = state?.text("outbound")?.let { session.tags[it] },
                members = group.members.map { (name, tag) ->
                    val member = said[tag]
                    val delay = member?.number("roundTripMs") ?: member?.number("delayMs")
                    MemberState(name, delay?.toInt(), member?.text("silent") == "true")
                }
            )
        }
    }

    private fun flows(document: String): List<FlowState>? {
        val root = document(document) ?: return null
        val open = root.list("connections").mapNotNull { state(it, ended = false) }
        return open + root.list("ended").mapNotNull { state(it, ended = true) }
    }

    private fun state(connection: JsonObject, ended: Boolean): FlowState? {
        val outbound = connection.text("outboundTag")
        // The core's own questions for names are nobody's connection.
        if (outbound == CoreGroups.DNS_OUT || connection.text("inboundTag") == CoreGroups.DNS_RULES) return null
        val groups = (connection["groups"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
        // At every change of its rules the core finds the one that leads each open connection now.
        val of = if (ended) sessionOf(connection.number("startedUnixMs"), connection.number("endedUnixMs")) else session
        val rule = connection.number("rule")?.toInt()
        return FlowState(
            id = connection.number("id") ?: return null,
            site = connection.text("site") ?: connection.text("address").orEmpty(),
            port = connection.number("port")?.toInt() ?: 0,
            network = connection.text("network").orEmpty(),
            rule = rule?.let(of.rules::getOrNull),
            group = groups.firstOrNull()?.let { byTag[it]?.name },
            server = outbound?.let { session.tags[it] ?: it },
            program = connection.text("program"),
            sent = connection.number("uplinkBytes") ?: 0,
            received = connection.number("downlinkBytes") ?: 0,
            ended = ended,
            kind = when (outbound) {
                CoreGroups.DIRECT -> FlowKind.DIRECT
                CoreRouting.BLOCK -> FlowKind.BLOCKED
                else -> FlowKind.SERVER
            },
            said = rule?.let(of.said::getOrNull)
        )
    }

    /** Whose rules the place of one that has ended is of. Those a change closed have theirs from before it, and end a moment later. */
    private fun sessionOf(started: Long?, over: Long?): GroupsSession = ended.firstOrNull { (until, _) ->
        started != null && started <= until && over != null && over <= until + CLOSING_MILLIS
    }?.second ?: session

    private fun document(text: String): JsonObject? = runCatching { Json.parseToJsonElement(text) as? JsonObject }
        .getOrNull()?.takeIf { it.number("schemaVersion") == 1L }

    private fun JsonObject.list(name: String): List<JsonObject> =
        (this[name] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun JsonObject.text(name: String): String? =
        this[name].let { if (it is JsonPrimitive && it !is JsonNull) it.content else null }

    private fun JsonObject.number(name: String): Long? = text(name)?.toLongOrNull()

    private companion object {
        /** Connections of a session may be older than several changes of its rules. */
        const val KEPT_RULES = 32

        /** How long what a change of the rules closes may take to end. */
        const val CLOSING_MILLIS = 1_000L
    }
}
