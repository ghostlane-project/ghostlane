package org.olcbox.app.net.core

import kotlin.concurrent.Volatile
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
    session: String? = null,
    /** The core runs another config: nothing is to be steered by these tags. */
    private val other: (String) -> Unit = {}
) : GroupsCore {
    /** What the extension is asked about, and what it is about to be: new rules make the session another one. */
    @Volatile private var session: String? = session
    @Volatile private var next: String? = null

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

    override suspend fun rules(config: String): Boolean {
        val to = GroupsRecord.configOf(config)
        if (session == null || !messages.hand(config, GroupsSession.rulesOf(config))) return false
        next = to
        return try {
            // The extension puts the files it was handed in place of its own only once its core has the rules.
            (ask("rules") { put("as", to) } == DONE).also { if (it) session = to }
        } finally {
            next = null
        }
    }

    private suspend fun ask(what: String, of: String? = session, fields: JsonObjectBuilder.() -> Unit = {}): String? {
        val answer = messages.ask(
            buildJsonObject {
                put("type", "groups")
                put("ask", what)
                // An order for another session's tags is refused by the extension itself.
                of?.let { put("session", it) }
                fields()
            }.toString()
        )
        val running = answer?.let(::sessionOf)
        if (of != null && running != null && running != of) {
            // Its rules were changed while this was on its way: the tags are the same.
            if (running == session || running == next) return ask(what, running, fields)
            other(running)
            throw OtherSession()
        }
        return answer
    }

    companion object {
        /** The extension's word for an order that was carried out (`GroupsAsk.done`). */
        private const val DONE = "ok"

        /** What an answer says the core runs. */
        fun sessionOf(answer: String): String? = runCatching {
            ((Json.parseToJsonElement(answer) as JsonObject)["session"] as JsonPrimitive).content
        }.getOrNull()
    }
}

/** The core answers for another session than the one it was asked about. */
class OtherSession : RuntimeException("another session runs")
