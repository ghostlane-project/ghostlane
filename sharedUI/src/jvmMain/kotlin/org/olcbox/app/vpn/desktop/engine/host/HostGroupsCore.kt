package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import org.olcbox.app.net.core.GroupsCore

/** The engine's commands on stdin as [GroupsCore]: the documents are the replies' `result`. */
internal class HostGroupsCore(private val run: HostProcess) : GroupsCore {
    override suspend fun selection(): String? = run.command("groups")?.get("result")?.toString()

    override suspend fun connections(): String? = run.command("connections")?.get("result")?.toString()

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

    private companion object {
        const val CHECK_WAIT_MS = 10L * 60 * 1000
    }
}
