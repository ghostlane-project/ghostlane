package org.olcbox.app.net.core

import org.olcbox.app.data.model.GroupKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GroupsRecordTest {
    private val session = GroupsSession(
        config = "{\"password\":\"made-up\"}",
        tags = mapOf("s0" to "Berlin", "g0" to "Main \"one\""),
        leftOut = mapOf("GEOSITE" to 1),
        servers = 1,
        groups = listOf(
            SessionGroup("g0", "Main \"one\"", GroupKind.SELECT, true, "icon", linkedMapOf("Berlin" to "s0"), "s0", SessionGroup.Twin("g0-line", linkedMapOf("Berlin" to "s0"), "s0")),
        ),
        rules = listOf(null, 4),
        built = BuiltFrom("l", "s"),
        missing = setOf("geosite:video"),
    )

    private val address = "https://list.example.com/sub/secret-token"

    private fun record(config: String, list: String = address) =
        GroupsRecord(GroupsRecord.listOf(list), GroupsRecord.configOf(config), session)

    @Test fun whatSteersASessionComesBackAndNothingElseIsKept() {
        val text = GroupsRecords.with(null, record("one"))
        assertEquals(false, "made-up" in text)
        assertEquals(false, "secret-token" in text || "list.example.com" in text)
        val read = GroupsRecords.read(text).single()
        assertEquals(GroupsRecord.listOf(address), read.list)
        assertEquals(session.tags, read.session.tags)
        assertEquals(session.groups, read.session.groups)
        assertEquals(session.rules, read.session.rules)
        assertEquals(session.built, read.session.built)
        assertEquals(session.missing, read.session.missing)
    }

    @Test fun theLastTwoSessionsAreKeptAndFoundByTheirConfig() {
        var text = GroupsRecords.with(null, record("one"))
        for (config in listOf("two", "three", "three")) text = GroupsRecords.with(text, record(config))
        assertEquals(listOf("three", "two").map(GroupsRecord::configOf), GroupsRecords.read(text).map { it.config })
        assertEquals(GroupsRecord.configOf("two"), GroupsRecords.find(text, GroupsRecord.configOf("two"))!!.config)
        assertEquals(GroupsRecord.configOf("three"), GroupsRecords.find(text, null)!!.config)
        assertNull(GroupsRecords.find(text, GroupsRecord.configOf("one")))
    }

    @Test fun aRemovedListsRecordsGo() {
        val other = "https://other.example.com/sub"
        val text = GroupsRecords.with(GroupsRecords.with(null, record("one")), record("two", other))
        assertEquals(listOf(GroupsRecord.listOf(other)), GroupsRecords.read(GroupsRecords.without(text, address)).map { it.list })
        assertNull(GroupsRecords.without(GroupsRecords.without(text, address), other))
    }

    @Test fun anotherBuildsTextIsNoRecord() {
        assertEquals(emptyList(), GroupsRecords.read("{}"))
        assertEquals(emptyList(), GroupsRecords.read("nonsense"))
        assertEquals(emptyList(), GroupsRecords.read(null))
    }
}
