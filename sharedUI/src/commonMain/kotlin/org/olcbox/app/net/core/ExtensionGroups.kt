package org.olcbox.app.net.core

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * [GroupsCore] over the messages the app and its packet tunnel's extension speak
 * (`GroupsMessages.swift` reads them): `{"type":"groups","ask":…}`, answered with
 * the core's document or `ok`, and with nothing where no session can be steered,
 * which is what an extension of an older build says of every one of them.
 */
class ExtensionGroupsCore(private val messages: ExtensionGroupsMessages) : GroupsCore {
    /** The connections are the newest 300 at most, the extension's bound. */
    override suspend fun connections(): String? = ask("connections")

    override suspend fun selection(): String? = ask("selection")

    override suspend fun select(group: String, member: String?) {
        ask("select") {
            put("group", group)
            member?.let { put("member", it) }
        }
    }

    override suspend fun check(group: String) {
        ask("check") { put("group", group) }
    }

    override suspend fun close(connection: Long) {
        ask("close") { put("connection", connection) }
    }

    private suspend fun ask(what: String, fields: JsonObjectBuilder.() -> Unit = {}): String? = messages.ask(
        buildJsonObject {
            put("type", "groups")
            put("ask", what)
            fields()
        }.toString()
    )
}
