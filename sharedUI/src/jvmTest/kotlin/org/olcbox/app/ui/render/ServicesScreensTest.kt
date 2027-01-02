package org.olcbox.app.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalPlatformWindowInsets
import androidx.compose.ui.platform.PlatformInsets
import androidx.compose.ui.platform.PlatformWindowInsets
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.services.ServicesPlan
import org.olcbox.app.ui.OlcboxAppContent
import org.olcbox.app.ui.features.home.services.ServicesSheet
import org.olcbox.app.ui.features.home.services.ServicesSheetSurface
import org.olcbox.app.ui.features.home.services.ServicesSheetsHost
import org.olcbox.app.ui.navigation.AppScreen
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The card of the person's services on the first screen, its sheets and "What goes where" of them. */
@OptIn(ExperimentalTestApi::class)
class ServicesScreensTest {
    private val app = AppFixture()

    @BeforeTest fun begin() = app.begin()
    @AfterTest fun end() = app.end()

    private class Session(val fixture: ServicesFixture, val tunnel: RulesTunnel, val models: AppFixture.Models) {
        val control get() = tunnel.groupsControl.value as FakeControl
        val kept: ServiceRoutes get() = runBlocking { fixture.repository.getSubscriptionSettings() }.services
    }

    private fun session(fixture: ServicesFixture = ServicesFixture(), up: Boolean = true): Session {
        val tunnel = RulesTunnel(up, if (up) fixture.control() else null)
        val models = app.models(fixture.source, tunnel, repository = fixture.repository)
        runBlocking {
            models.home.subscriptionSettingsLoaded.first { it }
            models.home.serviceLines.first { it != null }
        }
        return Session(fixture, tunnel, models)
    }

    @Composable
    private fun App(session: Session, start: AppScreen = AppScreen.Home) {
        var screen by remember { mutableStateOf(start) }
        CompositionLocalProvider(LocalLifecycleOwner provides Seen()) {
            OlcboxAppContent(
                homeViewModel = session.models.home,
                locationViewModel = session.models.locations,
                currentScreen = screen,
                onNavigate = { screen = it },
                onToggleClick = {},
                onImportFileRequested = {},
                onImportFromClipboardRequested = { _, _ -> },
                onSaveLogsRequested = { _, _ -> },
                showAppSettingsButton = true,
                onAppSettingsClick = {}
            )
        }
    }

    private val shapes = listOf(
        Phone("margin", 300, 650, 1.6f, "ru"),
        Phone("margin", 300, 650, 2f, "en"),
        Phone("zoomed", 320, 693, 1f, "ru"),
        Phone("zoomed", 320, 693, 2f, "ru"),
        Phone("android", 360, 780, 1.3f, "fa"),
        Phone("android", 360, 780, 1.6f, "zh"),
        Phone("iphone", 393, 852, 1f, "en"),
        Phone("iphone", 393, 852, 1f, "ru"),
        Phone("iphone", 393, 852, 1.6f, "ru"),
        Phone("desktop", 900, 700, 1f, "en")
    )

    private fun SemanticsNode.spoken(): List<String> = listOfNotNull(
        config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
        config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text },
        config.getOrNull(SemanticsProperties.EditableText)?.text
    ).filter { it.isNotBlank() } + children
        .filter { it.config.getOrNull(SemanticsActions.OnClick) == null }
        .flatMap { it.spoken() }

    private fun DesktopComposeUiTest.nameless() =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced && it.spoken().isEmpty() }
            .map { "a control with no name at ${it.boundsInRoot}" }

    private fun held(name: String, phone: Phone, content: @Composable () -> Unit): List<String> =
        measuredOn(phone, content) {
            (laidTexts().filter { it.cut }.map { "cut: \"${it.text}\"" } +
                outOfReach(phone).map { "out of reach: $it" } + nameless())
                .map { "$name on ${phone.label}: $it" }
        }

    private val sheets = mapOf(
        "youtube" to ServicesSheet.Ways(ServicesFixture.youtube, site = "googlevideo.com"),
        "netflix" to ServicesSheet.Ways(ServicesFixture.netflix),
        "rest" to ServicesSheet.Ways(null),
        "site" to ServicesSheet.Ways(Routed.Site("example.com"), fromAdd = true),
        "add" to ServicesSheet.Add
    )

    @Composable
    private fun Up(sheet: ServicesSheet, host: ServicesSheetsHost) =
        Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { ServicesSheetSurface(sheet, host) }

    @Test fun theCardAndThePageFitEveryPhoneAndEveryControlHasAName() {
        val wrong = shapes.flatMap { phone ->
            listOf(true, false).flatMap { up -> session(up = up).let { held(if (up) "connected" else "idle", phone) { App(it) } } } +
                held("off", phone) { App(session(ServicesFixture(ServiceRoutes()), up = false)) } +
                held("what goes where", phone) { App(session(), AppScreen.Sites(ServicesPlan.ADDRESS)) }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test fun theSheetsFitEveryPhoneAndEveryControlHasAName() {
        val host = ServicesFixture().host()
        val roads = ServicesFixture(servers = ServicesFixture.TWO_ROADS).host()
        val wrong = shapes.flatMap { phone ->
            sheets.flatMap { (name, sheet) -> held(name, phone) { Up(sheet, host) } } +
                held("two roads", phone) { Up(sheets.getValue("youtube"), roads) }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    /** A phone whose keyboard takes [height] pixels of the bottom. */
    @OptIn(InternalComposeUiApi::class)
    private class Keyboard(height: Int) : PlatformWindowInsets {
        override val ime = object : PlatformInsets {
            override val left = 0
            override val top = 0
            override val right = 0
            override val bottom = height
        }
    }

    /** What is looked for stands where the eyes are: the sheet stays as tall as it was, and ends above the keyboard. */
    @OptIn(InternalComposeUiApi::class)
    @Test fun aSheetThatIsSearchedStaysWhereItIsAndAboveTheKeyboard() {
        // As many countries as a search is offered for.
        val codes = "FI NL DE SE FR GB PL US ES CA IT CH AT BE DK NO CZ EE LV LT JP".split(' ')
        val host = ServicesFixture(servers = codes.map { ServicesFixture.Server(it, null, 50) }, named = { it }).host()
        val keyboard = (330 * RENDER_DENSITY).toInt()
        val phone = Phone("iphone", 393, 852)
        for ((sheet, field, typed, found) in listOf(
            listOf(ServicesSheet.Add, "A service or a site", "insta", "Instagram"),
            listOf(ServicesSheet.Ways(ServicesFixture.youtube), "Find a country", "swe", "Sweden")
        )) measuredOn(phone, {
            CompositionLocalProvider(LocalPlatformWindowInsets provides Keyboard(keyboard)) { Up(sheet as ServicesSheet, host) }
        }) {
            fun top() = onNodeWithContentDescription("Close", useUnmergedTree = true).fetchSemanticsNode().place().top
            onNodeWithContentDescription(field as String).performClick()
            waitForIdle()
            val before = top()
            onNodeWithContentDescription(field).performTextInput(typed as String)
            waitForIdle()
            assertEquals(before, top(), "the sheet with \"$field\" moved")
            val end = onNodeWithText(found as String, useUnmergedTree = true).fetchSemanticsNode().place().bottom
            assertTrue(end <= phone.heightDp * RENDER_DENSITY - keyboard, "\"$found\" ends at $end, behind the keyboard")
        }
    }

    private fun DesktopComposeUiTest.press(text: String, last: Boolean = false) {
        val all = onAllNodesWithText(text, useUnmergedTree = true)
        // What stands over the page, such as "Undo", is in nothing that scrolls.
        all[if (last) all.fetchSemanticsNodes().size - 1 else 0].apply { runCatching { performScrollTo() } }.performClick()
        waitForIdle()
    }

    private fun DesktopComposeUiTest.stands(text: String) = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun DesktopComposeUiTest.until(what: String, holds: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!holds()) {
            check(System.currentTimeMillis() < end) { "never: $what, of ${laidTexts().map { it.text }}" }
            waitForIdle()
            Thread.sleep(10)
        }
    }

    /** From the card to another country and back, as a person goes: nothing starts again. */
    @Test fun anotherCountryIsOnePressAndIsTakenBackByOne() {
        val session = session()
        measuredOn(Phone("iphone", 393, 852), { App(session) }) {
            press("Claude")
            until("the sheet") { stands(WAYS) }
            // It has no TUIC, by which Claude goes now: it is chosen with what it has.
            press("Sweden")
            until("Sweden") { session.kept.wayOf(ServicesFixture.claude) == ServiceWay.Country("SE", null) }
            until("the sheet gone") { !stands(WAYS) }
            until("the session has it") { session.control.taken.isNotEmpty() }
            press("Undo")
            until("back") { session.kept.wayOf(ServicesFixture.claude) == ServiceWay.Country("NL", TransportKind.Tuic) }
        }
        assertEquals(0, session.tunnel.starts)
    }

    /** The same country by another road, where the lists have two: the sheet stays, and the card says by which it goes. */
    @Test fun aServiceGoesToItsCountryByTheRoadAPersonChooses() {
        val session = session(ServicesFixture(servers = ServicesFixture.TWO_ROADS))
        measuredOn(Phone("iphone", 393, 852), { App(session) }) {
            press("YouTube")
            until("the sheet") { stands(WAYS) && stands("ROUTE") }
            press("VIA RUSSIA")
            until("through Russia") {
                session.kept.wayOf(ServicesFixture.youtube) == ServiceWay.Country("FI", TransportKind.Hysteria2, Road.Via("RU"))
            }
            assertTrue(stands(WAYS))
            assertTrue(stands("First to a server in another country (Russia), and from it to the chosen one."))
            // Sweden is reached at once and no other way: it is chosen with what it has.
            press("Sweden")
            until("Sweden") { session.kept.wayOf(ServicesFixture.youtube) == ServiceWay.Country("SE") }
            press("Claude")
            until("the sheet of another") { stands(WAYS) }
            press("DIRECT")
            until("at once") { session.kept.wayOf(ServicesFixture.claude) == ServiceWay.Country("NL", TransportKind.Tuic, Road.Straight) }
            // Trojan leads there at once and not through Russia: the road that was pressed is taken by any kind.
            press("TROJAN", last = true)
            until("by Trojan") { session.kept.wayOf(ServicesFixture.claude) == ServiceWay.Country("NL", TransportKind.Trojan, Road.Straight) }
            press("VIA RUSSIA")
            until("through Russia by any") { session.kept.wayOf(ServicesFixture.claude) == ServiceWay.Country("NL", road = Road.Via("RU")) }
        }
        assertEquals(0, session.tunnel.starts)
    }

    @Test fun aNewServiceAndATypedSiteAreAddedFromOneSheet() {
        val session = session()
        measuredOn(Phone("iphone", 393, 852), { App(session) }) {
            press("Add a service or a site")
            until("the sheet") { stands(ADD) }
            press("WhatsApp")
            until("its ways") { stands(WAYS) }
            press("Directly, without the VPN", last = true)
            until("directly") { session.kept.wayOf(Routed.Service("whatsapp")) == ServiceWay.Direct }

            press("Add a service or a site")
            onNodeWithContentDescription("A service or a site").performTextInput("https://shop.example.org/cart")
            onNodeWithContentDescription("A service or a site").performImeAction()
            until("the site's ways") { stands("shop.example.org") }
            press("Poland")
            until("by Poland") { session.kept.wayOf(Routed.Site("shop.example.org")) == ServiceWay.Country("PL", null) }
        }
    }

    @Test fun whatIsTypedFindsAServiceByAnyNameAndForgivesASlip() {
        val session = session(ServicesFixture(ServiceRoutes(on = true)))
        measuredOn(Phone("iphone", 393, 852), { App(session) }) {
            press("Add a service or a site")
            val field = onNodeWithContentDescription("A service or a site")
            field.performTextInput("инста")
            waitForIdle()
            assertTrue(stands("Instagram"))
            assertFalse(stands("YouTube"))
            onNodeWithContentDescription("Clear").performClick()
            field.performTextInput("yuotube.com")
            waitForIdle()
            press("Did you mean youtube.com?")
            until("YouTube's ways") { stands(WAYS) && stands("YouTube") }
        }
    }

    @Test fun withTheServicesOffTheCardIsOneLineAndASwitchOpensIt() {
        val session = session(ServicesFixture(ServiceRoutes()), up = false)
        measuredOn(Phone("iphone", 393, 852), { App(session) }) {
            assertFalse(stands("Add a service or a site"))
            press("Services by country")
            until("on") { session.kept.on }
            until("the sheet of what to add") { stands(ADD) }
        }
    }

    @Test fun aServerPickedOverTheServicesIsSaidAndTakenBack() {
        val session = session()
        measuredOn(Phone("iphone", 393, 852), { App(session) }) {
            assertTrue(stands("BY SERVICES"))
            press("PL Warsaw")
            until("off") { !session.kept.on }
            press("Undo")
            until("on again") { session.kept.on }
        }
    }

    private companion object {
        /** What the sheets say under their titles, as they set it. */
        const val WAYS = "THROUGH WHICH COUNTRY"
        const val ADD = "A SERVICE OR A SITE"
    }

    @Test fun picturesOfTheServices() {
        val dir = renderDir() ?: return
        fun save(name: String, phone: Phone, content: @Composable () -> Unit) =
            File(dir, "services-$name-${phone.language}.png").writeBytes(renderPng(phone, content))
        for (language in listOf("ru", "en")) {
            val phone = Phone("iphone", 390, 844, language = language)
            val up = session()
            val off = session(ServicesFixture(ServiceRoutes()), up = false)
            val host = up.fixture.host()
            for (look in listOf(Look.Dark, Look.Light)) inLook(look) {
                val tone = look.name.lowercase()
                save("home-$tone", phone) { App(up) }
                save("off-$tone", phone) { App(off) }
                save("where-$tone", phone) { App(up, AppScreen.Sites(ServicesPlan.ADDRESS)) }
                for ((name, sheet) in sheets) save("$name-$tone", phone) {
                    App(up)
                    Box(Modifier.fillMaxSize().background(Color(0xB8030409)))
                    Up(sheet, host)
                }
            }
            save("window", Phone("desktop", 1000, 760, language = language)) { App(up) }
            val roads = session(
                ServicesFixture(
                    ServicesFixture.routes.with(ServicesFixture.youtube, ServiceWay.Country("FI", road = Road.Via("RU")))
                        .with(ServicesFixture.claude, ServiceWay.Country("NL", road = Road.Straight)),
                    servers = ServicesFixture.TWO_ROADS
                )
            )
            save("roads-home", phone) { App(roads) }
            save("roads", phone) {
                App(roads)
                Box(Modifier.fillMaxSize().background(Color(0xB8030409)))
                Up(sheets.getValue("youtube"), roads.fixture.host())
            }
        }
        for (phone in listOf(Phone("small", 320, 640, language = "ru"), Phone("large", 360, 780, 1.6f, "ru"), Phone("android", 360, 780, language = "fa"), Phone("android", 360, 780, language = "zh"))) {
            val up = session()
            val host = up.fixture.host()
            save("home-${phone.name}", phone) { App(up) }
            save("youtube-${phone.name}", phone) { Up(sheets.getValue("youtube"), host) }
            save("add-${phone.name}", phone) { Up(ServicesSheet.Add, host) }
        }
    }
}
