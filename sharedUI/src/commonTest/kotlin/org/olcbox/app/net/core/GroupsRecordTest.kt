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
    )

    @Test fun whatSteersASessionComesBackAndNothingElseIsKept() {
        val text = GroupsRecord("https://list.example.com/sub", session).text()
        assertEquals(false, "made-up" in text)
        val read = GroupsRecord.of(text)!!
        assertEquals("https://list.example.com/sub", read.url)
        assertEquals(session.tags, read.session.tags)
        assertEquals(session.groups, read.session.groups)
        assertEquals(session.rules, read.session.rules)
    }

    @Test fun anotherBuildsTextIsNoRecord() {
        assertNull(GroupsRecord.of("{}"))
        assertNull(GroupsRecord.of("nonsense"))
    }
}
