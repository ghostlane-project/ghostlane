package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import org.olcbox.app.net.core.GroupsCore
import org.olcbox.app.net.core.GroupsSession

/** The engine's commands on stdin as [GroupsCore]: the documents are the replies' `result`. */
internal class HostGroupsCore(private val run: HostProcess) : GroupsCore {
    override suspend fun selection(): String? = run.command("groups")?.result?.toString()

    override suspend fun connections(): String? = run.command("connections")?.result?.toString()

    override suspend fun select(group: String, member: String?) {
        run.command("select", { put("group", group); member?.let { put("member", it) } })
    }

    /** The engine replies when every member has answered or had its time. */
    override suspend fun check(group: String) {
        run.command("test", { put("group", group) }, CHECK_WAIT_MS)
    }

    override suspend fun close(connection: Long) {
        run.command("close", { put("connection", connection) })
    }

    /** Read off the engine's loop: a mode's list is a file of a megabyte. An older engine refuses the command. */
    override suspend fun rules(config: String): Boolean =
        run.commandWithFile("rules", GroupsSession.rulesOf(config), RULES_WAIT_MS) != null

    private companion object {
        const val CHECK_WAIT_MS = 10L * 60 * 1000
        const val RULES_WAIT_MS = 20_000L
    }
}
