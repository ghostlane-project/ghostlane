package org.olcbox.app.net.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.data.model.GroupKind

/**
 * What of a session with groups its screens are steered by, kept while it runs: on the iPhone the
 * tunnel outlives the app, and the list it was written from may have been refreshed since, so the
 * names behind its tags cannot be worked out again. No server and no login is in it.
 */
class GroupsRecord(
    /** The list's address, under which a choice is kept. */
    val url: String,
    val session: GroupsSession,
) {
    fun text(): String = buildJsonObject {
        put("url", url)
        put("list", session.built.list)
        put("sites", session.built.sites)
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
    }.toString()

    companion object {
        /** Null for a text that is not one, as one of another build may be. */
        fun of(text: String): GroupsRecord? = runCatching {
            val root = Json.parseToJsonElement(text) as JsonObject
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
                built = BuiltFrom(root["list"]?.word().orEmpty(), root["sites"]?.word().orEmpty()),
                missing = (root["missing"] as? JsonArray).orEmpty().mapNotNull { it.word() }.toSet(),
            )
            GroupsRecord(root.getValue("url").word()!!, session)
        }.getOrNull()

        private fun JsonElement.word(): String? = if (this is JsonPrimitive && this !is JsonNull) content else null
    }
}
