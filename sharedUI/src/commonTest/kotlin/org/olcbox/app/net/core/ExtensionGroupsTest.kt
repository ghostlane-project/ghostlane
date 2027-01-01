package org.olcbox.app.net.core

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    @Test fun anAnswerForAnotherSessionIsNotTaken() = runTest {
        val said = Said("""{"session":"two","schemaVersion":1}""")
        val others = mutableListOf<String>()
        val core = ExtensionGroupsCore(said, "one") { others += it }
        assertNull(core.selection())
        assertFailsWith<OtherSession> { core.select("g0", "s1") }
        core.check("g0")
        assertEquals(listOf("two", "two", "two"), others)
        assertEquals("""{"type":"groups","ask":"select","session":"one","group":"g0","member":"s1"}""", said.messages[1])
        // The same session, and an extension that says nothing of one, are taken.
        for (answer in listOf("""{"session":"one"}""", "ok")) {
            said.answer = answer
            assertEquals(answer, core.selection())
        }
        val control = SessionGroupsControl(
            GroupsSession("", emptyMap(), emptyMap(), 0, groups = listOf(
                SessionGroup("g0", "Main", org.olcbox.app.data.model.GroupKind.SELECT, false, null, mapOf("Berlin" to "s0"))
            )),
            core, keep = { _, _ -> kotlin.test.fail("nothing is kept") }
        )
        said.answer = """{"session":"two"}"""
        assertEquals(false, control.choose("Main", "Berlin"))
    }

    @Test fun anExtensionThatSaysNothingHasNoGroups() = runTest {
        assertNull(ExtensionGroupsCore(Said(null)).selection())
    }
}
