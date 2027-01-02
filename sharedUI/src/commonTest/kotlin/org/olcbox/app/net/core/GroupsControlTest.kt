package org.olcbox.app.net.core

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.net.services.ServiceLines
import org.olcbox.app.util.nowMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the core says of a running session, told in the list's names ([SessionGroupsControl]). */
class GroupsControlTest {
    private val session = GroupsSession(
        config = "{}",
        tags = mapOf("s0" to "Berlin", "s1" to "Oslo", "g0" to "Main", "g1" to "Fast", "direct" to "No VPN"),
        leftOut = emptyMap(),
        servers = 2,
        groups = listOf(
            // "Twin" has Berlin's link, and so its outbound.
            SessionGroup(
                "g0", "Main", GroupKind.SELECT, false, null,
                linkedMapOf("Fast" to "g1", "Berlin" to "s0", "Twin" to "s0", "No VPN" to "direct")
            ),
            SessionGroup("g1", "Fast", GroupKind.FASTEST, true, "icon", linkedMapOf("Berlin" to "s0", "Oslo" to "s1")),
        ),
        rules = listOf(null, null, 4, null)
    )

    private class Core(var selection: String? = null, var connections: String? = null, var takes: Boolean = true) : GroupsCore {
        override suspend fun rules(config: String) = takes.also { said += "rules $config" }
        val said = mutableListOf<String>()
        override suspend fun selection() = selection
        override suspend fun connections() = connections
        override suspend fun select(group: String, member: String?) { said += "select $group $member" }
        override suspend fun check(group: String) { said += "check $group" }
        override suspend fun close(connection: Long) { said += "close $connection" }
    }

    private val kept = mutableListOf<Pair<String, String?>>()
    private val core = Core()
    private val control = SessionGroupsControl(session, core, keep = { group, member -> kept += group to member })

    @Test fun theStateOfTheGroupsIsToldByTheListsNames() = runTest {
        core.selection = """{"schemaVersion":1,"revision":3,"groups":[
            {"tag":"g0","strategy":"select","overrideTag":null,"current":"g1","outbound":"s1",
             "members":[{"tag":"g1","outbound":"s1","delayMs":null,"silent":false}]},
            {"tag":"g1","strategy":"fastest","overrideTag":null,"current":"s1","outbound":"s1",
             "members":[{"tag":"s0","outbound":"s0","delayMs":null,"roundTripMs":null,"silent":true},
                        {"tag":"s1","outbound":"s1","delayMs":184,"roundTripMs":41,"silent":false}]}]}"""
        val (main, fast) = control.groups().first()
        assertEquals("Fast", main.member)
        assertEquals("Oslo", main.server)
        assertEquals(listOf("Fast", "Berlin", "Twin", "No VPN"), main.members.map { it.name })
        assertEquals(MemberState("Berlin", null, true), fast.members[0])
        assertEquals(MemberState("Oslo", 41, false), fast.members[1])
        assertEquals(true, fast.hidden)
    }

    @Test fun aChoiceOfOneOfTwoNamesWithOneOutboundKeepsItsName() = runTest {
        core.selection = """{"schemaVersion":1,"groups":[{"tag":"g0","current":"s0","overrideTag":"s0","outbound":"s0"}]}"""
        assertEquals("Berlin", control.groups().first().first().member)
        val spread = control.groups().first()[1]
        assertNull(spread.member)
        assertNull(spread.server)
    }

    @Test fun aChoiceGoesToTheCoreByItsTagsAndIsKept() = runTest {
        control.choose("Main", "No VPN")
        control.choose("Main", null)
        control.choose("Main", "Nobody")
        control.choose("Nothing", "Berlin")
        control.test("Fast")
        control.close(7)
        assertEquals(listOf("select g0 direct", "select g0 null", "check g1", "close 7"), core.said)
        assertEquals(listOf("Main" to "No VPN", "Main" to null), kept)
    }

    // Cleared, the core would go back to the config's first member, which is the choice it was started with.
    @Test fun aChoiceTakenBackInASelectGroupIsTheAuthorsMemberAgain() = runTest {
        val started = session.copy(groups = session.groups.map { if (it.name == "Main") it.copy(author = "g1") else it })
        val control = SessionGroupsControl(started, core, keep = { group, member -> kept += group to member })
        control.choose("Main", null)
        control.choose("Fast", null)
        assertEquals(listOf("select g0 g1", "select g1 null"), core.said)
        assertEquals(listOf<Pair<String, String?>>("Main" to null, "Fast" to null), kept)
    }

    @Test fun theChoicesTheConfigCannotHoldAreToldToTheCore() = runTest {
        session.copy(choices = mapOf("g1" to "s1")).tell(core)
        assertEquals(listOf("select g1 s1"), core.said)
    }

    @Test fun theFileOfChoicesHoldsTagsAlone() {
        assertNull(session.choicesDocument())
        assertEquals("""{"g1":"s1","g2":"s0"}""", session.copy(choices = mapOf("g1" to "s1", "g2" to "s0")).choicesDocument())
    }

    @Test fun aGroupOrMemberTheRunningSessionHasNotIsSaidSo() = runTest {
        assertEquals(true, control.choose("Main", "No VPN"))
        assertEquals(false, control.choose("Main", "Nobody"))
        assertEquals(false, control.choose("Nothing", "Berlin"))
        assertEquals(BuiltFrom("l", "s"), SessionGroupsControl(session.copy(built = BuiltFrom("l", "s")), core, { _, _ -> }).built)
    }

    @Test fun aChoiceGoesToTheTwinWhereItHasAServerAndStaysElsewhere() = runTest {
        val twin = SessionGroup.Twin("g0-line", mapOf("Fast" to "g1", "Berlin" to "s0"), author = "g1")
        val started = session.copy(groups = session.groups.map { if (it.name == "Main") it.copy(twin = twin, author = "direct") else it })
        val control = SessionGroupsControl(started, core, keep = { _, _ -> })
        control.choose("Main", "Berlin")
        control.choose("Main", "No VPN")
        control.choose("Main", null)
        assertEquals(
            listOf("select g0 s0", "select g0-line s0", "select g0 direct", "select g0 direct", "select g0-line g1"),
            core.said
        )
    }

    @Test fun connectionsNameTheirRuleGroupAndServer() = runTest {
        core.connections = """{"schemaVersion":1,"connections":[
            {"id":1,"inboundTag":"tun","outboundTag":"s1","network":"tcp","address":"198.18.0.5","port":443,"rule":2,
             "groups":["g0","g1"],"site":"example.com","program":"org.example","uplinkBytes":5,"downlinkBytes":9},
            {"id":2,"inboundTag":"in","outboundTag":"dns-out","network":"udp","address":"10.0.0.1","port":53},
            {"id":3,"inboundTag":"dns-rules","outboundTag":"s1","network":"udp","address":"1.1.1.1","port":53}],
            "ended":[{"id":4,"inboundTag":"tun","outboundTag":"direct","network":"udp","address":"192.0.2.1","port":5000,
             "rule":3,"groups":[],"site":null,"program":null,"uplinkBytes":1,"downlinkBytes":2}]}"""
        val (open, ended) = control.connections().first()
        assertEquals(FlowState(1, "example.com", 443, "tcp", 4, "Main", "Oslo", "org.example", 5, 9, false), open)
        assertEquals(FlowState(4, "192.0.2.1", 5000, "udp", null, null, "No VPN", null, 1, 2, true, FlowKind.DIRECT), ended)
    }

    private val list = ListGroups(groups = emptyList())
    private fun launch(choices: Map<String, String> = emptyMap(), services: GroupsLaunch.ServicesLines? = null) =
        GroupsLaunch("https://lists.example.org/abc", "L", list, emptyMap(), choices, services = services)

    @Test fun newRulesAloneAreTakenByTheRunningSession() = runTest {
        val started = session.copy(config = "one", frame = "f", start = mapOf("Main" to "Berlin"), built = BuiltFrom("l", "1"))
        val asked = mutableListOf<Map<String, String>>()
        val about = mutableListOf<String>()
        var written = started.copy(config = "two", rules = listOf(null, 5), built = BuiltFrom("l", "2"))
        val control = SessionGroupsControl(
            started, core, keep = { _, _ -> }, write = { asked += it.choices; written }, before = { about += it.config }
        )
        // By the choices it was started with: those made since are the core's already.
        assertTrue(control.take(launch(choices = mapOf("Main" to "No VPN"))))
        assertEquals(listOf(mapOf("Main" to "Berlin")), asked)
        assertEquals(listOf("rules two"), core.said)
        assertEquals(listOf("two"), about)
        assertEquals("2", control.built.sites)
        // The same again asks the core for nothing.
        assertTrue(control.take(launch()))
        assertEquals(1, core.said.size)
        // Other servers or groups take a new start, and so does a core that refuses.
        written = written.copy(config = "three", frame = "other")
        assertFalse(control.take(launch()))
        written = written.copy(config = "four", frame = "f", built = BuiltFrom("l", "3"))
        core.takes = false
        assertFalse(control.take(launch()))
        assertEquals("2", control.built.sites)
        // And a session written by a build that kept no such thing.
        assertFalse(SessionGroupsControl(session, core, keep = { _, _ -> }, write = { session }).take(launch()))
        assertFalse(SessionGroupsControl(started, core, keep = { _, _ -> }).take(launch()))
    }

    @Test fun aConnectionNamesItsRuleByTheRulesItCameWith() = runTest {
        val started = session.copy(config = "one", frame = "f")
        val control = SessionGroupsControl(started, core, keep = { _, _ -> }, write = { started.copy(config = "two", rules = listOf(null, null, 9, null)) })
        fun said(at: Long) = """{"schemaVersion":1,"ended":[],"connections":[{"id":1,"outboundTag":"s1","rule":2,"startedUnixMs":$at,"groups":[]}]}"""
        control.take(launch())
        core.connections = said(1_000)
        assertEquals(4, control.connections().first().single().rule)
        core.connections = said(nowMillis() + 60_000)
        assertEquals(9, control.connections().first().single().rule)
    }

    @Test fun whereTheRestOfTheServicesGoesIsChosenInTheRunningSession() = runTest {
        val started = session.copy(config = "one", frame = "f", start = mapOf("Main" to "Berlin"))
        val control = SessionGroupsControl(started, core, keep = { _, _ -> }, write = { started })
        val lines = GroupsLaunch.ServicesLines(ServiceLines(emptyList(), null), 10)
        assertTrue(control.take(launch(mapOf("Main" to "Fast"), lines)))
        assertTrue(control.take(launch(mapOf("Main" to "Fast"), lines)))
        assertEquals(listOf("select g0 g1"), core.said)
    }
}
