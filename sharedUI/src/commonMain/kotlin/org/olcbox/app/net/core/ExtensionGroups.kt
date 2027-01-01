package org.olcbox.app.net.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * [GroupsCore] over the messages the app and its packet tunnel's extension speak
 * (`GroupsMessages.swift` reads them): `{"type":"groups","ask":…}`, answered with
 * the core's document or `ok`, and with nothing where no session can be steered,
 * which is what an extension of an older build says of every one of them.
 */
class ExtensionGroupsCore(
    private val messages: ExtensionGroupsMessages,
    /**
     * [GroupsRecord.configOf] the config the tags of this session are of; null where whatever runs
     * is asked. An extension of an older build says nothing of what it runs, and is taken at its word.
     */
    private val session: String? = null,
    /** The core runs another config: nothing is to be steered by these tags. */
    private val other: (String) -> Unit = {}
) : GroupsCore {
    /** The connections are the newest 300 at most, the extension's bound. */
    override suspend fun connections(): String? = document("connections")

    override suspend fun selection(): String? = document("selection")

    private suspend fun document(what: String): String? = try {
        ask(what)
    } catch (_: OtherSession) {
        null
    }

    override suspend fun select(group: String, member: String?) {
        ask("select") {
            put("group", group)
            member?.let { put("member", it) }
        }
    }

    override suspend fun check(group: String) {
        runCatching { ask("check") { put("group", group) } }.onFailure { if (it !is OtherSession) throw it }
    }

    override suspend fun close(connection: Long) {
        runCatching { ask("close") { put("connection", connection) } }.onFailure { if (it !is OtherSession) throw it }
    }

    private suspend fun ask(what: String, fields: JsonObjectBuilder.() -> Unit = {}): String? {
        val answer = messages.ask(
            buildJsonObject {
                put("type", "groups")
                put("ask", what)
                // An order for another session's tags is refused by the extension itself.
                session?.let { put("session", it) }
                fields()
            }.toString()
        )
        val running = answer?.let(::sessionOf)
        if (session != null && running != null && running != session) {
            other(running)
            throw OtherSession()
        }
        return answer
    }

    companion object {
        /** What an answer says the core runs. */
        fun sessionOf(answer: String): String? = runCatching {
            ((Json.parseToJsonElement(answer) as JsonObject)["session"] as JsonPrimitive).content
        }.getOrNull()
    }
}

/** The core answers for another session than the one it was asked about. */
class OtherSession : RuntimeException("another session runs")
