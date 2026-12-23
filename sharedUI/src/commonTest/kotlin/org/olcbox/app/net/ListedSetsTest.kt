package org.olcbox.app.net

import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.model.RouteStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Handing a list's sets to the core before its config names them. */
class ListedSetsTest {
    private val ready = ReadySets("key", names = setOf(RouteStep.Tunnel), addresses = emptySet())

    private fun rules(listed: ListedSets?) = Routing.Rules("/unused", DirectDns.System, Routing.Policy.Tunnel, listed = listed)

    @Test fun aRoutingThatNamesNoFileIsLeftAsItIs() = runTest {
        val none = listOf(
            Routing.Global, rules(null), rules(ListedSets(block = listOf("bad.example"))),
            rules(ListedSets(ready = ReadySets("key", emptySet(), emptySet())))
        )
        for (routing in none) {
            val handed = routing.withSetsHanded { error("nothing to hand") }
            assertSame(routing, handed.routing)
            assertNull(handed.geodataDir)
            assertFalse(handed.setsLeftOut)
        }
    }

    @Test fun theFolderIsTheOneTheFileWasPutIn() = runTest {
        val routing = rules(ListedSets(ready = ready, onlyListed = true))
        val asked = mutableListOf<String>()
        val handed = routing.withSetsHanded { asked += it; "/core" }
        assertEquals(listOf("key"), asked)
        assertSame(routing, handed.routing)
        assertEquals("/core", handed.geodataDir)
    }

    /** "Only what the list names" would send straight out what the sets were to tunnel. */
    @Test fun setsThatCannotBeHandedAreLeftOutWithWhatRestsOnThem() = runTest {
        val blocking = rules(ListedSets(block = listOf("bad.example"), ready = ready, onlyListed = true)).withSetsHanded { null }
        assertTrue(blocking.setsLeftOut)
        assertNull(blocking.geodataDir)
        assertEquals(rules(ListedSets(block = listOf("bad.example"))), blocking.routing)
        assertEquals(rules(null), rules(ListedSets(ready = ready, onlyListed = true)).withSetsHanded { null }.routing)
    }

    @Test fun theNamesInTheFileSayAStepAndNothingOfTheSets() {
        assertEquals(listOf("block", "tunnel", "direct"), RouteStep.entries.map(ListedSets::nameCode))
        assertEquals(listOf("block-ip", "tunnel-ip", "direct-ip"), RouteStep.entries.map(ListedSets::addressCode))
    }
}
