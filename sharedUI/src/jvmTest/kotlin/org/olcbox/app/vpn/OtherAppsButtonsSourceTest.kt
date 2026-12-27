package org.olcbox.app.vpn

import org.olcbox.app.net.ImportLink
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Which links Android offers Ghostlane for, read from the manifest. A panel's
 * "add to another app" button is that app's scheme around a list's address.
 * The file is read relative to `sharedUI/`, where the tests run.
 */
class OtherAppsButtonsSourceTest {
    private val manifestFile = File("../androidApp/src/main/AndroidManifest.xml")

    /** A scheme here is a decision: a phone with that app now asks which one to open. */
    private val otherSchemes = setOf(
        "v2rayng", "hiddify", "clash", "clashmeta", "flclashx", "sing-box",
    )

    /** What such a button asks for. Nothing else: a hidden link or a routing profile is not ours to open. */
    private val otherHosts = setOf("add", "import", "install-config", "install-sub", "import-remote-profile")

    private class Filter(val tag: String, body: String) {
        val actions = values(body, "action", "name")
        val categories = values(body, "category", "name")
        val schemes = values(body, "data", "scheme")
        val hosts = values(body, "data", "host")
        /** Every attribute of the `<data>` elements, so that a path or a type cannot slip in. */
        val dataAttributes = Regex("<data\\s([^>]*)>").findAll(body)
            .flatMap { data -> Regex("android:(\\w+)=").findAll(data.groupValues[1]).map { it.groupValues[1] } }
            .toSet()

        private fun values(body: String, element: String, attribute: String): List<String> =
            Regex("<$element\\s[^>]*?android:$attribute=\"([^\"]+)\"").findAll(body).map { it.groupValues[1] }.toList()
    }

    /** The filters that open a link of a scheme of its own, in the manifest's order. */
    private fun schemeFilters(): List<Filter> {
        val text = manifestFile.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        return Regex("(<intent-filter\\b[^>]*>)(.*?)</intent-filter>", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .map { Filter(it.groupValues[1], it.groupValues[2]) }
            .filter { it.schemes.isNotEmpty() && "https" !in it.schemes }
            .toList()
    }

    private fun assertOpensFromAPage(filter: Filter) {
        assertEquals(listOf("android.intent.action.VIEW"), filter.actions)
        assertEquals(
            setOf("android.intent.category.DEFAULT", "android.intent.category.BROWSABLE"),
            filter.categories.toSet()
        )
        assertFalse("autoVerify" in filter.tag, "a scheme of its own has nothing to verify")
        assertEquals(setOf("scheme", "host"), filter.dataAttributes)
    }

    /** Android combines every scheme of one filter with every host of it, so ours stay apart from the others'. */
    @Test
    fun ourOwnFilterIsAsItWas() {
        val own = schemeFilters().first()
        assertOpensFromAPage(own)
        assertEquals(listOf("ghostlane", "proofkit"), own.schemes)
        assertEquals(listOf("add", "import", "crypt2"), own.hosts)
    }

    @Test
    fun theSecondFilterNamesExactlyTheOtherAppsButtons() {
        val filters = schemeFilters()
        assertEquals(2, filters.size, "one filter for our schemes and one for the others'")
        val others = filters[1]
        assertOpensFromAPage(others)
        assertEquals(otherSchemes, others.schemes.toSet())
        assertEquals(otherHosts, others.hosts.toSet())
    }

    /** A host that Android hands over and the app cannot read would answer "not a link" to a press. */
    @Test
    fun everyHostTheFilterNamesIsOneTheAppReads() {
        val others = schemeFilters()[1]
        for (scheme in others.schemes) for (host in others.hosts) {
            val link = "$scheme://$host?url=https%3A%2F%2Flists.example.test%2Fsub"
            assertEquals("https://lists.example.test/sub", ImportLink.listAddressOf(link), link)
        }
    }
}
