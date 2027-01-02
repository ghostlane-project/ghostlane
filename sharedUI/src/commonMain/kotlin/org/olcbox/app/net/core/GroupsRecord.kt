package org.olcbox.app.net.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.crypt.PlatformCrypto
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.net.ListAddress

private fun hex(text: String): String = PlatformCrypto.sha256(text.encodeToByteArray())
    .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

/**
 * What of a session with groups its screens are steered by, kept while it runs: on the iPhone the
 * tunnel outlives the app, and the list it was written from may have been refreshed since, so the
 * names behind its tags cannot be worked out again. No server, no login and no address of a list is
 * in it: an address is the login to its list.
 */
class GroupsRecord(
    /** The SHA-256 of the list's address ([listOf]): the list is found again by it. */
    val list: String,
    /** The SHA-256 of the `core.json` the session was started from ([configOf]). */
    val config: String,
    val session: GroupsSession,
) {
    internal fun json(): JsonObject = buildJsonObject {
        put("list", list)
        put("config", config)
        put("builtList", session.built.list)
        put("builtSites", session.built.sites)
        putJsonArray("missing") { session.missing.forEach { add(it) } }
        putJsonObject("tags") { session.tags.forEach { (tag, name) -> put(tag, name) } }
        putJsonArray("groups") {
            session.groups.forEach { group ->
                addJsonObject {
                    put("tag", group.tag)
                    put("name", group.name)
                    put("kind", group.kind.name)
                    put("hidden", group.hidden)
                    group.icon?.let { put("icon", it) }
                    group.author?.let { put("author", it) }
                    putJsonObject("members") { group.members.forEach { (name, tag) -> put(name, tag) } }
                    group.twin?.let { twin ->
                        putJsonObject("twin") {
                            put("tag", twin.tag)
                            twin.author?.let { put("author", it) }
                            putJsonObject("members") { twin.members.forEach { (name, tag) -> put(name, tag) } }
                        }
                    }
                }
            }
        }
        putJsonArray("rules") { session.rules.forEach { add(it) } }
        if (session.byServices) put("services", true)
        if (session.said.isNotEmpty()) putJsonArray("said") { session.said.forEach { add(it) } }
        putJsonObject("start") { session.start.forEach { (group, member) -> put(group, member) } }
        put("frame", session.frame)
    }

    companion object {
        fun listOf(address: String): String = hex(ListAddress.of(address.trim()).address)

        fun configOf(config: String): String = hex(config)
    }
}

/** The text the iPhone keeps: the records of the last two sessions by rules, the newest first. */
object GroupsRecords {
    /** Two, for a tunnel the system was already bringing up from the files of the start before. */
    private const val KEPT = 2

    /** Empty for a text that is not one, as one of another build may be. */
    fun read(text: String?): List<GroupsRecord> = runCatching {
        (Json.parseToJsonElement(text!!) as JsonArray).map { record(it as JsonObject) }
    }.getOrDefault(emptyList())

    /** [text] with [record] as its newest. */
    fun with(text: String?, record: GroupsRecord): String =
        written(listOf(record) + read(text).filter { it.config != record.config }.take(KEPT - 1))!!

    /** [text] without the records of the list at [address]; null where none is left. */
    fun without(text: String?, address: String): String? =
        written(read(text).filter { it.list != GroupsRecord.listOf(address) })

    /**
     * The record of the core that says it runs the config [config]; with none said, as an
     * extension of an older build says none, the newest.
     */
    fun find(text: String?, config: String?): GroupsRecord? =
        read(text).let { records -> if (config == null) records.firstOrNull() else records.firstOrNull { it.config == config } }

    private fun written(records: List<GroupsRecord>): String? =
        records.takeIf { it.isNotEmpty() }?.let { all -> buildJsonArray { all.forEach { add(it.json()) } }.toString() }

    private fun record(root: JsonObject): GroupsRecord {
        val groups = (root.getValue("groups") as JsonArray).map { element ->
            val group = element as JsonObject
            SessionGroup(
                tag = group.getValue("tag").word()!!,
                name = group.getValue("name").word()!!,
                kind = GroupKind.valueOf(group.getValue("kind").word()!!),
                hidden = group.getValue("hidden").word() == "true",
                icon = group["icon"]?.word(),
                members = (group.getValue("members") as JsonObject).mapValues { it.value.word()!! },
                author = group["author"]?.word(),
                twin = (group["twin"] as? JsonObject)?.let { twin ->
                    SessionGroup.Twin(
                        tag = twin.getValue("tag").word()!!,
                        members = (twin.getValue("members") as JsonObject).mapValues { it.value.word()!! },
                        author = twin["author"]?.word(),
                    )
                },
            )
        }
        val session = GroupsSession(
            config = "",
            tags = (root.getValue("tags") as JsonObject).mapValues { it.value.word()!! },
            leftOut = emptyMap(),
            servers = 0,
            groups = groups,
            rules = (root.getValue("rules") as JsonArray).map { it.word()?.toInt() },
            said = (root["said"] as? JsonArray).orEmpty().map { it.word() },
            built = BuiltFrom(root["builtList"]?.word().orEmpty(), root["builtSites"]?.word().orEmpty()),
            missing = (root["missing"] as? JsonArray).orEmpty().mapNotNull { it.word() }.toSet(),
            start = (root["start"] as? JsonObject).orEmpty().mapValues { it.value.word().orEmpty() },
            frame = root["frame"]?.word().orEmpty(),
            byServices = root["services"]?.word() == "true",
        )
        return GroupsRecord(root.getValue("list").word()!!, root.getValue("config").word()!!, session)
    }

    private fun JsonElement.word(): String? = if (this is JsonPrimitive && this !is JsonNull) content else null
}
