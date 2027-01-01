package org.olcbox.app.net.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.olcbox.app.data.model.GroupKind

/** One member of a group as it stands, by the name the list gives it. */
data class MemberState(
    val name: String,
    /** What it answered in the last time it was asked; null when nobody has asked it, or when [silent]. */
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
    val kind: FlowKind = FlowKind.SERVER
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
}

/**
 * One message to the running packet tunnel's extension and its answer; null with no tunnel to ask
 * and from an extension that has none ([ExtensionGroupsCore]).
 */
interface ExtensionGroupsMessages {
    suspend fun ask(message: String): String?
}

/** [GroupsSession.choices], told to the core that has just started from the session's config. */
suspend fun GroupsSession.tell(core: GroupsCore) {
    choices.forEach { (group, member) -> core.select(group, member) }
}

/** [GroupsSession.choices] as the file the iPhone's extension keeps them in; null where there are none. */
fun GroupsSession.choicesDocument(): String? = choices.takeIf { it.isNotEmpty() }
    ?.let { kept -> JsonObject(kept.mapValues { JsonPrimitive(it.value) }).toString() }

/** [GroupsControl] over one run of a core that was written as [session]. */
class SessionGroupsControl(
    private val session: GroupsSession,
    private val core: GroupsCore,
    /** Keeps the person's choice for the next start of this list. */
    private val keep: suspend (group: String, member: String?) -> Unit,
    private val everyMillis: Long = 1_000
) : GroupsControl {
    private val byTag = session.groups.flatMap { group ->
        listOfNotNull(group.tag to group, group.twin?.let { it.tag to group })
    }.toMap()
    override val built: BuiltFrom get() = session.built
    override val missing: Set<String> get() = session.missing

    override fun groups(): Flow<List<GroupState>> = flow {
        while (true) {
            core.selection()?.let { states(it) }?.let { emit(it) }
            delay(everyMillis)
        }
    }

    override fun connections(): Flow<List<FlowState>> = flow {
        while (true) {
            core.connections()?.let { flows(it) }?.let { emit(it) }
            delay(everyMillis)
        }
    }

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
        keep(group, member)
        return true
    }

    override suspend fun test(group: String) {
        session.groups.firstOrNull { it.name == group }?.let { core.check(it.tag) }
    }

    override suspend fun close(connection: Long) = core.close(connection)

    private fun states(document: String): List<GroupState>? {
        val found = document(document)?.list("groups")?.associateBy { it.text("tag") } ?: return null
        return session.groups.map { group ->
            val state = found[group.tag]
            // By the balancer's own tags: one outbound may stand for several names of the list.
            val said = state?.list("members").orEmpty().associateBy { it.text("tag") }
            val current = state?.text("overrideTag") ?: state?.text("current")
            GroupState(
                name = group.name,
                kind = group.kind,
                hidden = group.hidden,
                icon = group.icon,
                member = state?.text("current")?.let { tag -> group.named(tag, current) },
                server = state?.text("outbound")?.let { session.tags[it] },
                members = group.members.map { (name, tag) ->
                    val member = said[tag]
                    MemberState(name, member?.number("delayMs")?.toInt(), member?.text("silent") == "true")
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
        return FlowState(
            id = connection.number("id") ?: return null,
            site = connection.text("site") ?: connection.text("address").orEmpty(),
            port = connection.number("port")?.toInt() ?: 0,
            network = connection.text("network").orEmpty(),
            rule = connection.number("rule")?.toInt()?.let { session.rules.getOrNull(it) },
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
            }
        )
    }

    private fun document(text: String): JsonObject? = runCatching { Json.parseToJsonElement(text) as? JsonObject }
        .getOrNull()?.takeIf { it.number("schemaVersion") == 1L }

    private fun JsonObject.list(name: String): List<JsonObject> =
        (this[name] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun JsonObject.text(name: String): String? =
        (this[name] as JsonElement?).let { if (it is JsonPrimitive && it !is JsonNull) it.content else null }

    private fun JsonObject.number(name: String): Long? = text(name)?.toLongOrNull()
}
