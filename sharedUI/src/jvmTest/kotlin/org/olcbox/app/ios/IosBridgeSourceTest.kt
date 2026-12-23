package org.olcbox.app.ios

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Swift implements the interfaces of IosBridge.kt by name. Where two of them ask for a function with
 * the same name and the same parameter names but other types, the compiler gives one of the two another
 * name in the framework (`onResult(result_:)`), and the app does not build. Only a Mac makes the
 * framework, so the source is read here.
 */
class IosBridgeSourceTest {
    private val function = Regex("""^ {4}(?:suspend )?fun (\w+)\(([^)]*)\)(?:: ([\w<>?.]+))?""", RegexOption.MULTILINE)
    private val declared = Regex("""^interface (\w+)[^{]*\{(.*?)^}""", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))

    /** Every name Swift would see twice, with the interfaces and types behind it. */
    private fun clashes(source: String): Map<String, List<String>> = declared.findAll(source).flatMap { owner ->
        function.findAll(owner.groupValues[2]).map { found ->
            val parameters = found.groupValues[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val name = found.groupValues[1] + parameters.joinToString("", "(", ")") { it.substringBefore(':') + ":" }
            Triple(name, parameters.map { it.substringAfter(": ") } + found.groupValues[3], owner.groupValues[1])
        }
    }.groupBy { it.first }.filterValues { same -> same.map { it.second }.distinct().size > 1 }
        .mapValues { (_, same) -> same.map { "${it.third} ${it.second}" } }

    @Test fun swiftSeesEveryFunctionUnderItsOwnName() {
        val source = File("src/iosMain/kotlin/org/olcbox/app/ios/IosBridge.kt").readText()
        assertTrue(declared.findAll(source).count() >= 5, "the interfaces are not read")
        assertEquals(emptyMap(), clashes(source))
    }

    @Test fun aNameTakenTwiceIsFound() {
        val source = "interface A {\n    fun onResult(result: X)\n}\n\ninterface B {\n    fun onResult(result: Y)\n    fun cancel()\n}\n"
        assertEquals(mapOf("onResult(result:)" to listOf("A [X, ]", "B [Y, ]")), clashes(source))
    }
}
