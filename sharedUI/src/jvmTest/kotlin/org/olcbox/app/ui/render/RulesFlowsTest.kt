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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.net.core.FlowState
import org.olcbox.app.ui.OlcboxAppContent
import org.olcbox.app.ui.features.home.rules.OwnSiteRow
import org.olcbox.app.ui.features.home.rules.OwnSitesPage
import org.olcbox.app.ui.features.home.rules.Pending
import org.olcbox.app.ui.features.home.rules.RulesList
import org.olcbox.app.ui.features.home.rules.RulesView
import org.olcbox.app.ui.features.home.rules.SiteLog
import org.olcbox.app.ui.features.home.rules.SiteSheetActions
import org.olcbox.app.ui.features.home.rules.SiteSheetState
import org.olcbox.app.ui.features.home.rules.SiteSheetSurface
import org.olcbox.app.ui.features.home.rules.SitesPage
import org.olcbox.app.ui.features.home.rules.why
import org.olcbox.app.ui.navigation.AppScreen
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** "What goes where", the sheet of a site and "Your sites", as a person goes through them. */
@OptIn(ExperimentalTestApi::class)
class RulesFlowsTest {
    private val app = AppFixture()

    @BeforeTest fun begin() = app.begin()
    @AfterTest fun end() = app.end()

    private class Session(val fixture: RulesFixture, val tunnel: RulesTunnel, val models: AppFixture.Models)

    private fun session(language: String = "en", up: Boolean = true): Session {
        val fixture = RulesFixture(language)
        if (up) fixture.control.built = fixture.builtNow()
        val tunnel = RulesTunnel(up, fixture.control.takeIf { up })
        val models = app.models(fixture.source, tunnel, repository = fixture.repository)
        runBlocking {
            models.home.subscriptionSettingsLoaded.first { it }
            models.home.rules.lists.first { !it.isNullOrEmpty() }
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

    private val phone = Phone("iphone", 393, 852)

    private fun own(session: Session) = runBlocking {
        session.fixture.repository.getSubscriptionSettings().ownSitesOf(session.fixture.address)
    }

    @Test fun fromTheCardToASiteAndBackAChoiceWaitsForApply() {
        val session = session()
        measuredOn(phone, { App(session) }) {
            onNodeWithText("What goes where", useUnmergedTree = true).performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("www.youtube.com", useUnmergedTree = true).performClick()
            waitForIdle()
            onNodeWithText("Covers youtube.com and everything under it.", substring = true, useUnmergedTree = true)
                .fetchSemanticsNode()
            onNodeWithText("As in the list: YouTube", useUnmergedTree = true).fetchSemanticsNode()
            onNodeWithText("Directly, without the VPN", useUnmergedTree = true).performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf("youtube.com" to GroupTarget.Direct()), own(session).map { it.site to it.to })
            assertEquals(0, session.tunnel.starts)
            // The choice is made: its sheet is gone, and the page has the one press that is left.
            onNodeWithText("Covers youtube.com and everything under it.", substring = true, useUnmergedTree = true)
                .assertDoesNotExist()
            onAllNodesWithText("APPLY", useUnmergedTree = true).let { buttons ->
                buttons[buttons.fetchSemanticsNodes().size - 1].performClick()
            }
            waitForIdle()
        }
        assertEquals(1, session.tunnel.starts)
    }

    /** A narrower site than one already listed is a site of its own, as typed. */
    @Test fun aTypedSiteDoesNotEditTheBroaderEntry() {
        val session = session(up = false)
        session.models.home.setOwnSite(session.fixture.address, "youtube.com", GroupTarget.Server(session.fixture.germany))
        measuredOn(phone, { App(session, AppScreen.OwnSites(session.fixture.address)) }) {
            waitForIdle()
            onNode(hasSetTextAction()).performTextInput("music.youtube.com")
            onNodeWithContentDescription("Add").performClick()
            waitForIdle()
            onNodeWithText("Covers music.youtube.com and everything under it.", substring = true, useUnmergedTree = true)
                .fetchSemanticsNode()
            onNodeWithText("Directly, without the VPN", useUnmergedTree = true).performScrollTo().performClick()
            waitForIdle()
        }
        assertEquals(
            listOf("youtube.com" to GroupTarget.Server(session.fixture.germany), "music.youtube.com" to GroupTarget.Direct()),
            own(session).map { it.site to it.to }
        )
    }

    /** Waved away with no way chosen, a sheet takes nothing of what was typed; with one, the field is free again. */
    @Test fun aTypedSiteStaysInItsFieldUntilItHasAWay() {
        val session = session(up = false)
        measuredOn(phone, { App(session, AppScreen.OwnSites(session.fixture.address)) }) {
            waitForIdle()
            fun typed() = onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
            onNode(hasSetTextAction()).performTextInput("music.youtube.com")
            onNodeWithContentDescription("Add").performClick()
            waitForIdle()
            onNodeWithContentDescription("Close").performClick()
            waitForIdle()
            assertEquals("music.youtube.com", typed())
            assertEquals(emptyList(), own(session).map { it.site })
            onNodeWithContentDescription("Add").performClick()
            waitForIdle()
            onNodeWithText("Directly, without the VPN", useUnmergedTree = true).performScrollTo().performClick()
            waitForIdle()
            assertEquals("", typed())
            assertEquals(listOf("music.youtube.com"), own(session).map { it.site })
        }
    }

    /** A row offers the name a person would call it by, and an entry for part of it is left as it is. */
    @Test fun aRowsSheetDoesNotWriteOverANarrowerEntry() {
        val session = session()
        session.models.home.setOwnSite(session.fixture.address, "www.youtube.com", GroupTarget.Block())
        measuredOn(phone, { App(session, AppScreen.Sites(session.fixture.address)) }) {
            waitForIdle()
            onNodeWithText("www.youtube.com", useUnmergedTree = true).performClick()
            waitForIdle()
            onNodeWithText("Covers youtube.com and everything under it.", substring = true, useUnmergedTree = true)
                .fetchSemanticsNode()
            onNodeWithText("Directly, without the VPN", useUnmergedTree = true).performScrollTo().performClick()
            waitForIdle()
        }
        assertEquals(
            listOf("www.youtube.com" to GroupTarget.Block(), "youtube.com" to GroupTarget.Direct()),
            own(session).map { it.site to it.to }
        )
    }

    /** The only list with groups is removed while its page is open: the page goes, not blank. */
    @Test fun aPageWhoseListIsGoneClosesItself() {
        for (start in listOf<(String) -> AppScreen>({ AppScreen.Sites(it) }, { AppScreen.OwnSites(it) })) {
            val session = session(up = false)
            measuredOn(phone, { App(session, start(session.fixture.address)) }) {
                waitForIdle()
                onNodeWithText("Ghostlane").assertDoesNotExist()
                session.models.home.deleteSubscription(session.fixture.address)
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Ghostlane").fetchSemanticsNodes().isNotEmpty() }
            }
        }
    }

    @Test fun aChangedListIsSaidOnTheCardAndOnThePages() {
        val session = session()
        // The running session was written from another list than the one stored now.
        session.tunnel.groupsControl.value = FakeControl(session.fixture.running()).also {
            it.built = session.fixture.builtNow().copy(list = "before")
            it.flows.value = session.fixture.flowing()
        }
        val said = "The list has changed since you connected. Connections open anew."
        for (start in listOf(AppScreen.Home, AppScreen.Sites(session.fixture.address), AppScreen.OwnSites(session.fixture.address))) {
            measuredOn(phone, { App(session, start) }) {
                waitForIdle()
                waitUntil("said on $start", 10_000) {
                    onAllNodesWithText(said, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                if (start is AppScreen.Sites) {
                    // The session's rule numbers are of another list: no rule is named by them.
                    assertTrue(laidTexts().none { it.text.startsWith("The list names") })
                }
            }
        }
    }

    @Test fun theCardSaysWhenASiteHasLostItsServer() {
        val session = session(up = false)
        session.models.home.setOwnSite(session.fixture.address, "example.org", GroupTarget.Server("Oslo"))
        measuredOn(phone, { App(session) }) {
            waitForIdle()
            onNodeWithText("A site lost its server", useUnmergedTree = true).fetchSemanticsNode()
        }
    }

    @Test fun aSiteIsTypedInAndRemovedAgain() {
        val session = session(up = false)
        measuredOn(phone, { App(session, AppScreen.OwnSites(session.fixture.address)) }) {
            onNodeWithText("Your own sites will be here", substring = true, useUnmergedTree = true).fetchSemanticsNode()
            onNode(hasSetTextAction()).performTextInput("192.168.0.0/16")
            onNodeWithContentDescription("Add").performClick()
            waitForIdle()
            onNodeWithText("The local network always goes directly.", useUnmergedTree = true).fetchSemanticsNode()
        }
        measuredOn(phone, { App(session, AppScreen.OwnSites(session.fixture.address)) }) {
            onNode(hasSetTextAction()).performTextInput("https://Example.org/page")
            onNodeWithContentDescription("Add").performClick()
            waitForIdle()
            onNodeWithText("Do not let it through", useUnmergedTree = true).performScrollTo().performClick()
            waitForIdle()
        }
        assertEquals(listOf("example.org" to GroupTarget.Block()), own(session).map { it.site to it.to })
        measuredOn(phone, { App(session, AppScreen.OwnSites(session.fixture.address)) }) {
            onNodeWithContentDescription("Remove example.org").performClick()
            waitForIdle()
        }
        assertEquals(emptyList(), own(session))
    }

    @Test fun aSiteWhoseServerLeftTheListSaysSo() {
        val session = session(up = false)
        session.models.home.setOwnSite(session.fixture.address, "example.org", GroupTarget.Server("Oslo"))
        measuredOn(phone, { App(session, AppScreen.OwnSites(session.fixture.address)) }) {
            waitForIdle()
            onNodeWithText("Oslo is not in the list any more", substring = true, useUnmergedTree = true).fetchSemanticsNode()
        }
    }

    @Test fun thePageSaysWhatWillBeThereAndOutlivesTheSessionGoing() {
        val idle = session(up = false)
        measuredOn(phone, { App(idle, AppScreen.Sites(idle.fixture.address)) }) {
            onNodeWithText("Connect, and the sites", substring = true, useUnmergedTree = true).fetchSemanticsNode()
        }
        assertEquals(0, idle.fixture.control.askedForConnections)

        val session = session()
        measuredOn(phone, { App(session, AppScreen.Sites(session.fixture.address)) }) {
            waitForIdle()
            onNodeWithText("www.youtube.com", useUnmergedTree = true).fetchSemanticsNode()
            onNodeWithText("stopped", useUnmergedTree = true).fetchSemanticsNode()
            session.tunnel.groupsControl.value = null
            session.tunnel.status.value = org.olcbox.app.vpn.VpnStatus.Disconnected
            waitForIdle()
            assertEquals(0, onAllNodesWithText("www.youtube.com").fetchSemanticsNodes().size)
        }
    }

    /** Three hundred connections; one that comes in while the list is lower down waits behind a button. */
    @Test fun aRowStaysUnderTheFingerWhileNewSitesWait() {
        val session = session()
        val control = session.fixture.control
        fun flow(id: Long) = FlowState(id, "site$id.example", 443, "tcp", null, null, session.fixture.germany, null, 0, id, false)
        control.flows.value = (1L..300L).map(::flow)
        measuredOn(phone, { App(session, AppScreen.Sites(session.fixture.address)) }) {
            fun made() = laidTexts().count { it.text.startsWith("site") }
            // The connections are gathered on a thread of their own, which waitForIdle knows nothing of.
            waitUntil("the sites are there", 10_000) { made() > 0 }
            assertTrue(made() in 1..40, "made ${made()} rows of 300")
            onNode(hasScrollToIndexAction()).performScrollToIndex(100)
            waitForIdle()
            val before = laidTexts().map { it.text }.filter { it.startsWith("site") }
            control.flows.value = (1L..302L).map(::flow)
            waitUntil("two sites wait", 10_000) { onAllNodesWithText("2 new", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(before, laidTexts().map { it.text }.filter { it.startsWith("site") })
            onNodeWithText("2 new", useUnmergedTree = true).performClick()
            waitForIdle()
            onNodeWithText("site302.example", useUnmergedTree = true).fetchSemanticsNode()
            assertEquals(0, onAllNodesWithText("2 new").fetchSemanticsNodes().size)
        }
    }

    @Test fun aSessionThatCannotBeAskedShowsNoNumbersAndOffersNoPage() {
        val session = session()
        session.tunnel.groupsControl.value = null
        measuredOn(phone, { App(session) }) {
            waitForIdle()
            onNodeWithText("What goes where").assertIsNotEnabled()
            onNodeWithText("Your sites", useUnmergedTree = true).fetchSemanticsNode()
            assertEquals(0, laidTexts().count { "connections" in it.text })
            assertEquals(0, onAllNodesWithText("APPLY", useUnmergedTree = true).fetchSemanticsNodes().size)
            // The session answers at last: the row is where it was in the card, and can be pressed. Measured
            // from the card's title: the panel above grows by a line's height with the servers at work.
            fun below(text: String) = onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y -
                onNodeWithText("By the list's rules", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
            val before = below("Your sites")
            session.tunnel.groupsControl.value = session.fixture.control
            waitForIdle()
            onNodeWithText("What goes where").assertIsEnabled()
            assertEquals(before, below("Your sites"), 2f)
        }
    }

    @Test fun theCardSaysThatSetsAreOnTheirWayOnlyWhileTheyAre() {
        val session = session()
        val said = "Some of the list's rule sets are still on their way. Sites they name go through a server until then."
        measuredOn(phone, { App(session) }) {
            waitForIdle()
            assertEquals(0, onAllNodesWithText(said).fetchSemanticsNodes().size)
            session.tunnel.groupsControl.value = FakeControl(session.fixture.running()).also {
                it.missing = setOf("blocked")
            }
            waitForIdle()
            onNodeWithText(said, useUnmergedTree = true).fetchSemanticsNode()
            session.tunnel.groupsControl.value = session.fixture.control
            waitForIdle()
            assertEquals(0, onAllNodesWithText(said).fetchSemanticsNodes().size)
        }
    }

    /** The connections the pictures show are told by the rules of the list they are drawn over. */
    @Test fun theRowsSayWhyByTheListsOwnRules() {
        val session = session()
        measuredOn(Phone("tall", 393, 2000), { App(session, AppScreen.Sites(session.fixture.address)) }) {
            waitForIdle()
            val said = laidTexts().map { it.text }
            for (why in listOf(
                "The list names youtube.com", "The list names googlevideo.com", "The list names telegram.org",
                "The name has “banner” in it", "The list names direct.example.com"
            )) assertTrue(why in said, "$why in $said")
        }
    }

    /** In Persian the figures of a size stay in front of their unit. */
    @Test fun sizesAreSetLeftToRightAmongPersianWords() {
        val session = session("fa")
        measuredOn(Phone("tall", 393, 2000, language = "fa"), { App(session, AppScreen.Sites(session.fixture.address)) }) {
            waitForIdle()
            assertTrue(laidTexts().any { it.text == "\u20662.9 MB\u2069" })
        }
        measuredOn(Phone("iphone", 393, 852, language = "fa"), { App(session) }) {
            waitForIdle()
            waitUntil(timeoutMillis = 10_000) { laidTexts().any { "\u2066↓" in it.text } }
        }
    }

    // Pictures.

    private fun list(session: Session): RulesList = session.models.home.rules.lists.value!!.values.single()

    @Composable
    private fun Flows(session: Session, pending: Pending? = null) {
        val list = list(session)
        SitesPage(
            rows = SiteLog().take(session.fixture.flowing()),
            running = true,
            why = { why(it, list.groups, emptyList(), sameList = pending != Pending.LIST) },
            pending = pending,
            onBack = {},
            onOwnSites = {},
            onSite = {},
            onApply = {},
            ownSites = 2
        )
    }

    @Composable
    private fun Own(session: Session) {
        val fixture = session.fixture
        OwnSitesPage(
            sites = listOf(
                OwnSiteRow("youtube.com", GroupTarget.Server(fixture.states), false),
                OwnSiteRow("bank.example", GroupTarget.Direct(), false),
                OwnSiteRow("ads.example", GroupTarget.Block(), false),
                OwnSiteRow("203.0.113.0/24", GroupTarget.Server("Oslo"), true)
            ),
            pending = Pending.SITES,
            onBack = {},
            onAdd = { null },
            onSite = {},
            onRemove = {},
            onApply = {}
        )
    }

    @Composable
    private fun Site(session: Session) {
        val view = RulesView(list(session), emptyMap(), session.fixture.running())
        val (groups, servers) = view.targets(null)
        SiteSheetSurface(
            SiteSheetState("youtube.com", null, session.fixture.youtube, groups, servers),
            SiteSheetActions(onChoose = {}, running = true)
        )
    }

    @Test fun picturesOfTheFlows() {
        val dir = renderDir() ?: return
        fun save(name: String, phone: Phone, content: @Composable () -> Unit) =
            File(dir, "rules-$name-${phone.language}.png").writeBytes(renderPng(phone, content))
        for (language in listOf("ru", "en")) {
            val phone = Phone("iphone", 390, 844, language = language)
            val up = session(language)
            val down = session(language, up = false)
            val window = Phone("desktop", 1000, 760, language = language)
            val changed = session(language).also { session ->
                session.tunnel.groupsControl.value = FakeControl(session.fixture.running()).also {
                    it.built = session.fixture.builtNow().copy(list = "before")
                    it.flows.value = session.fixture.flowing()
                }
            }
            val coming = session(language).also { session ->
                session.tunnel.groupsControl.value = FakeControl(session.fixture.running()).also {
                    it.missing = setOf("blocked")
                }
            }
            val silent = session(language).also { it.tunnel.groupsControl.value = null }
            val lost = session(language).also {
                it.models.home.setOwnSite(it.fixture.address, "example.org", GroupTarget.Server("Oslo"))
            }
            for (look in listOf(Look.Dark, Look.Light)) inLook(look) {
                val tone = look.name.lowercase()
                save("flows-$tone", phone) { Flows(up) }
                save("flows-empty-$tone", phone) { App(down, AppScreen.Sites(down.fixture.address)) }
                save("own-$tone", phone) { Own(up) }
                save("pending-list-home-$tone", phone.copy(heightDp = 1100)) { App(changed) }
                save("pending-list-flows-$tone", phone) { Flows(changed, pending = Pending.LIST) }
                save("home-lost-$tone", phone) { App(lost) }
                save("home-sets-coming-$tone", phone.copy(heightDp = 1100)) { App(coming) }
                save("home-no-answer-yet-$tone", phone) { App(silent) }
                save("own-empty-$tone", phone) { App(down, AppScreen.OwnSites(down.fixture.address)) }
                save("site-$tone", phone) {
                    Flows(up)
                    Box(Modifier.fillMaxSize().background(Color(0xB8030409)), Alignment.BottomCenter) { Site(up) }
                }
            }
            save("flows-window", window) { Flows(up, pending = Pending.SITES) }
            save("own-window", window) { Own(up) }
        }
    }
}
