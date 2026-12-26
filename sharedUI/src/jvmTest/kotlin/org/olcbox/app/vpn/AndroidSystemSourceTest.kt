package org.olcbox.app.vpn

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What Android itself reads of the app, checked in the source: these need a
 * phone to run, and what must not drift is what is written down. Files are read
 * relative to `sharedUI/`, where the tests run.
 */
class AndroidSystemSourceTest {
    private val main = "../androidApp/src/main"
    private val manifest = File("$main/AndroidManifest.xml").readText()
        .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
    private val service = File("src/androidMain/kotlin/org/olcbox/app/vpn/service/OlcboxVpnService.kt").readText()
    private val activity = File("$main/kotlin/org/olcbox/app/AppActivity.kt").readText()
    private val tile = File("$main/kotlin/org/olcbox/app/QuickSettingsTileService.kt").readText()

    private fun keys(language: String): Set<String> {
        val folder = if (language.isEmpty()) "values" else "values-$language"
        return Regex("<string name=\"([^\"]+)\"").findAll(File("$main/res/$folder/strings.xml").readText())
            .map { it.groupValues[1] }.toSet()
    }

    @Test
    fun theTileHasItsWordsInEveryLanguageOfTheApp() {
        val english = keys("")
        assertTrue(english.isNotEmpty())
        for (language in listOf("ru", "fa", "zh")) assertEquals(english, keys(language), language)
    }

    @Test
    fun thePhoneIsToldTheLanguagesTheAppSpeaks() {
        val declared = Regex("<locale android:name=\"([^\"]+)\"")
            .findAll(File("$main/res/xml/locales_config.xml").readText()).map { it.groupValues[1] }.toSet()
        val spoken = File("src/commonMain/composeResources").listFiles()!!
            .map { it.name }.filter { it.startsWith("values") }
            .map { it.removePrefix("values").removePrefix("-").ifEmpty { "en" } }.toSet()
        assertEquals(spoken, declared)
        assertTrue("android:localeConfig=\"@xml/locales_config\"" in manifest)
    }

    @Test
    fun theMainActivityIsOneCardThatAChangeOfThePhoneDoesNotRebuild() {
        assertTrue("android:launchMode=\"singleTask\"" in manifest)
        val handled = Regex("android:configChanges=\"([^\"]+)\"").find(manifest)!!.groupValues[1].split('|')
        for (change in listOf("uiMode", "smallestScreenSize", "density", "fontScale", "keyboard", "navigation", "layoutDirection")) {
            assertTrue(change in handled, change)
        }
        // A change of language starts the screen again, so that every text changes.
        assertFalse("locale" in handled)
    }

    @Test
    fun theStartWindowIsOursAndTheBarsAreAlwaysDark() {
        assertTrue("android:theme=\"@style/Theme.Ghostlane\"" in manifest)
        for (folder in listOf("values", "values-v31")) {
            assertTrue("Theme.Ghostlane" in File("$main/res/$folder/themes.xml").readText(), folder)
        }
        assertTrue("windowSplashScreenAnimatedIcon" in File("$main/res/values-v31/themes.xml").readText())
        assertTrue("SystemBarStyle.dark(" in activity)
        val scanner = File("src/androidMain/kotlin/org/olcbox/app/ui/activities/QrScannerActivity.kt").readText()
        assertTrue("SystemBarStyle.dark(" in scanner)
    }

    @Test
    fun aSharedTextReachesTheApp() {
        assertTrue("android.intent.action.SEND" in manifest)
        assertTrue("android:mimeType=\"text/plain\"" in manifest)
    }

    @Test
    fun nothingIsAskedOfAPersonWhoHasNotSeenTheApp() {
        assertFalse("POST_NOTIFICATIONS" in activity)
    }

    @Test
    fun theTileStopsWhatIsOnItsWayUp() {
        assertTrue("AutomationControl.tunnelUpOrComingUp()" in tile)
        assertFalse("isConnected" in tile)
    }

    @Test
    fun theSystemSeesOurVpnAsGhostlaneAndUnmetered() {
        assertTrue(".setSession(\"Ghostlane\")" in service)
        assertTrue(".setConfigureIntent(" in service)
        assertTrue("setMetered(false)" in service)
        // One place builds the interface; another would need the same three.
        assertEquals(1, Regex("\\bBuilder\\(\\)\\s*\\n\\s*(//[^\\n]*\\n\\s*)?\\.setSession").findAll(service).count())
        assertEquals(1, Regex("builder\\.establish\\(").findAll(service).count())
    }

    @Test
    fun theNotificationSaysOnlyTranslatedSentencesAndUsesOurMark() {
        // The type of updateNotification is NotificationText, so a bare sentence
        // does not compile; this holds the parts a compiler cannot see.
        assertFalse("ic_dialog_info" in service)
        assertFalse("ic_dialog_info" in File("src/androidMain/kotlin/org/olcbox/app/vpn/ExpiryNotifier.kt").readText())
        assertFalse("Protecting your connection" in service)
    }

    /** Names go to a DNS provider the phone's owner chose, over TLS: the public resolvers are not asked past it, in the clear. */
    @Test
    fun aServersNameIsNotTakenPastTheOwnersPrivateDns() {
        val probe = File("src/androidMain/kotlin/org/olcbox/app/vpn/service/engine/RustProbe.kt").readText()
        val asked = probe.substringAfter("internal suspend fun addressOn(").substringBefore("\n}\n")
        assertTrue("if (hasPrivateDnsProvider(context, network)) emptyList() else RoutingDefaults.PUBLIC_DNS" in asked)
        assertTrue("privateDnsServerName != null" in probe.substringAfter("internal fun hasPrivateDnsProvider("))
        val session = File("src/androidMain/kotlin/org/olcbox/app/vpn/service/engine/RustEngineSession.kt").readText()
        assertTrue("addressOn(context, upstream, spec.host)" in session, "a session asks by itself")
        val manager = File("src/androidMain/kotlin/org/olcbox/app/vpn/AndroidVpnManager.kt").readText()
        assertTrue("addressOn(appContext, null, host)?.let { PathLatency.measure(it, port) }" in manager, "the latency shown is of the address a connection takes")
    }
}
