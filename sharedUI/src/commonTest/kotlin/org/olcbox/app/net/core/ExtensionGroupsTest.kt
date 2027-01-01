package org.olcbox.app.net.core

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The messages to the iPhone's extension; `GroupsMessages.swift` reads exactly these. */
class ExtensionGroupsTest {
    private class Said(var answer: String? = "ok") : ExtensionGroupsMessages {
        val messages = mutableListOf<String>()
        override suspend fun ask(message: String): String? {
            messages += message
            return answer
        }
    }

    @Test fun everyCallIsOneMessage() = runTest {
        val said = Said("{}")
        val core = ExtensionGroupsCore(said)
        assertEquals("{}", core.selection())
        assertEquals("{}", core.connections())
        core.select("g0", "s1")
        core.select("g0", null)
        core.check("g0")
        core.close(12345678901)
        assertEquals(
            listOf(
                """{"type":"groups","ask":"selection"}""",
                """{"type":"groups","ask":"connections"}""",
                """{"type":"groups","ask":"select","group":"g0","member":"s1"}""",
                """{"type":"groups","ask":"select","group":"g0"}""",
                """{"type":"groups","ask":"check","group":"g0"}""",
                """{"type":"groups","ask":"close","connection":12345678901}""",
            ),
            said.messages
        )
    }

    @Test fun anExtensionThatSaysNothingHasNoGroups() = runTest {
        assertNull(ExtensionGroupsCore(Said(null)).selection())
    }
}
