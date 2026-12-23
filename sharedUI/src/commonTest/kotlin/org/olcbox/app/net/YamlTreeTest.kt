package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The CLI holds its twin to the same (`cli/crates/gl-links/src/yaml.rs`). */
class YamlTreeTest {
    private fun assertEntry(json: String, text: String) =
        assertEquals(Json.parseToJsonElement(json), YamlTree.entry(text, "list"))

    @Test
    fun aScalarKeepsItsTextAndAnEmptyOneIsNull() = assertEntry(
        """[{"a":"0123","b":"60e12","c":"","d":null,"e":"null","f":"True"}]""",
        "list:\n- {a: 0123, b: 60e12, c: '', d: ~, e: \"null\", f: True}\n"
    )

    @Test
    fun aMergeNeverOverridesWhatIsWrittenNearer() = assertEntry(
        """[{"a":"3","b":"1","c":"2"}]""",
        "base: &b {a: 1, b: 1}\nmore: &m {b: 2, c: 2}\nlist:\n- <<: [*b, *m]\n  a: 3\n"
    )

    /** Ten aliases of ten aliases, eight times over, and a node inside itself. */
    @Test
    fun aFileThatGrowsThroughItsAliasesIsRefused() {
        val text = buildString {
            append("a0: &a0 [x, x, x, x, x, x, x, x, x, x]\n")
            for (i in 1..8) append("a$i: &a$i [${List(10) { "*a${i - 1}" }.joinToString(", ")}]\n")
        }
        assertNull(YamlTree.entry("${text}list: *a8\n", "list"))
        assertNull(YamlTree.entry("list: &l [*l]\n", "list"))
        assertNull(YamlTree.entry("list: &l {<<: *l}\n", "list"))
    }

    /** As many aliases as a list has servers are no reason to refuse it. */
    @Test
    fun aThousandServersMayShareOneTemplate() {
        val text = "base: &b {type: x}\nlist:\n" + (1..1000).joinToString("") { "- {<<: *b, name: $it}\n" }
        assertEquals(1000, (YamlTree.entry(text, "list") as JsonArray).size)
    }

    @Test
    fun deepNestingIsRefusedAndNotACrash() {
        assertNull(YamlTree.entry("list: ${"[".repeat(200)}${"]".repeat(200)}\n", "list"))
        assertNull(YamlTree.entry("list: ${"[".repeat(20_000)}\n", "list"))
    }

    @Test
    fun whatIsNoSuchMappingIsNothing() {
        for (text in listOf("", "list", "other: 1\n", "- list: 1\n", "list: [\n", "vless://a@b:1#list: x\n")) {
            assertNull(YamlTree.entry(text, "list"), text)
        }
    }
}
