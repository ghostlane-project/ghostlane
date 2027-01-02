package org.olcbox.app.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.olcbox.app.ui.OlcboxAppContent
import org.olcbox.app.ui.features.home.rules.GroupSheetActions
import org.olcbox.app.ui.features.home.rules.GroupSheetState
import org.olcbox.app.ui.features.home.rules.GroupSheetSurface
import org.olcbox.app.ui.features.home.rules.RulesCard
import org.olcbox.app.ui.features.home.rules.RulesCardState
import org.olcbox.app.ui.features.home.rules.RulesList
import org.olcbox.app.ui.features.home.rules.RulesView
import org.olcbox.app.ui.navigation.AppScreen
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import org.olcbox.app.ui.components.kit.pkPageMargins
import org.olcbox.app.ui.components.kit.pkScreenBackground
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The card of a list's rules on the first screen and the sheet of a group. */
@OptIn(ExperimentalTestApi::class)
class RulesScreensTest {
    private val app = AppFixture()

    @BeforeTest fun begin() = app.begin()
    @AfterTest fun end() = app.end()

    private class Session(val fixture: RulesFixture, val tunnel: RulesTunnel, val models: AppFixture.Models)

    private fun session(language: String = "en", up: Boolean = true, moreServers: Int = 0, moreGroups: Int = 0): Session {
        val fixture = RulesFixture(language, moreServers, moreGroups)
        val tunnel = RulesTunnel(up, fixture.control.takeIf { up })
        val models = app.models(fixture.source, tunnel, repository = fixture.repository)
        runBlocking {
            models.home.subscriptionSettingsLoaded.first { it }
            models.home.rules.lists.first { !it.isNullOrEmpty() }
        }
        return Session(fixture, tunnel, models)
    }

    @Composable
    private fun App(session: Session) {
        CompositionLocalProvider(LocalLifecycleOwner provides Seen()) {
            OlcboxAppContent(
                homeViewModel = session.models.home,
                locationViewModel = session.models.locations,
                currentScreen = AppScreen.Home,
                onNavigate = {},
                onToggleClick = {},
                onImportFileRequested = {},
                onImportFromClipboardRequested = { _, _ -> },
                onSaveLogsRequested = { _, _ -> },
                showAppSettingsButton = true,
                onAppSettingsClick = {}
            )
        }
    }

    /** The list and what the views are made of, for the sheet drawn by itself. */
    private fun view(session: Session, live: Boolean): Pair<RulesList, RulesView> {
        val list = session.models.home.rules.lists.value!!.values.single()
        return list to RulesView(list, emptyMap(), session.fixture.running().takeIf { live })
    }

    @Composable
    private fun Sheet(state: GroupSheetState, live: Boolean = true) {
        GroupSheetSurface(
            state,
            GroupSheetActions(onMeasure = if (live) ({}) else null, onChoose = {})
        )
    }

    private val shapes = listOf(
        Phone("margin", 300, 650, 1.6f, "ru"),
        Phone("margin", 300, 650, 2f, "en"),
        Phone("zoomed", 320, 693, 1f, "ru"),
        Phone("zoomed", 320, 693, 2f, "ru"),
        Phone("zoomed", 320, 693, 2f, "en"),
        Phone("android", 360, 780, 1.3f, "fa"),
        Phone("android", 360, 780, 1.6f, "zh"),
        Phone("iphone", 393, 852, 1f, "en"),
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

    @Test fun theCardFitsEveryPhoneAndEveryControlHasAName() {
        val wrong = shapes.flatMap { phone ->
            listOf(true, false).flatMap { up ->
                val session = session(phone.language, up, moreGroups = 5)
                held(if (up) "card, connected" else "card, idle", phone) { App(session) }
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test fun theSheetFitsEveryPhoneAndEveryControlHasAName() {
        val wrong = shapes.flatMap { phone ->
            val session = session(phone.language)
            val view = view(session, live = true).second
            listOf(session.fixture.youtube, session.fixture.games, session.fixture.ads).flatMap { group ->
                held("sheet of $group", phone) { Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { Sheet(view.sheet(group)!!) } }
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    /** The first screen through a press on a group and a member, and there again, as a person goes. */
    @Test fun aChoiceInAGroupsSheetIsTakenAndTheSheetGoes() {
        val session = session()
        val fixture = session.fixture
        measuredOn(Phone("iphone", 393, 852), { App(session) }) {
            onNodeWithText("By the list's rules", useUnmergedTree = true).assertExistsHere()
            onNodeWithText("Or one server for everything", useUnmergedTree = true).assertExistsHere()
            onNodeWithText(fixture.telegram, useUnmergedTree = true).performClick()
            waitForIdle()
            onNodeWithText("It changes at once. No need to reconnect.", useUnmergedTree = true).assertExistsHere()
            // A group the person chooses in has no row that gives the choice back.
            assertEquals(0, onAllNodesWithText("As the list decides").fetchSemanticsNodes().size)
            val germany = onAllNodesWithText(fixture.germany, useUnmergedTree = true)
            // The card's row behind the sheet stands on Germany too; the sheet's is the last.
            germany[germany.fetchSemanticsNodes().size - 1].performClick()
            waitForIdle()
            onNodeWithText("It changes at once. No need to reconnect.", useUnmergedTree = true).assertDoesNotExist()
            // A measurement is no choice: its figures are read in the sheet.
            onNodeWithText(fixture.telegram, useUnmergedTree = true).performClick()
            waitForIdle()
            onNodeWithContentDescription("Measure").performClick()
            waitForIdle()
            onNodeWithText("It changes at once. No need to reconnect.", useUnmergedTree = true).assertExistsHere()
        }
        assertEquals(listOf<Pair<String, String?>>(fixture.telegram to fixture.germany), fixture.control.chosen)
        assertEquals(0, session.tunnel.starts)
    }

    @Test fun theBadgeSaysOnOnlyWhileASessionRuns() {
        for ((up, word) in listOf(true to "ON", false to "CHOSEN")) {
            val session = session(up = up)
            measuredOn(Phone("iphone", 393, 852), { App(session) }) {
                onNodeWithText(word, useUnmergedTree = true).assertExistsHere()
            }
        }
    }

    @Test fun moreThanEightGroupsShowEightAndTheRestOnAPress() {
        val session = session(moreGroups = 5)
        measuredOn(Phone("iphone", 393, 852), { App(session) }) {
            // Six that show and five more; the hidden one is not counted.
            assertEquals(0, onAllNodesWithText("Group 3", useUnmergedTree = true).fetchSemanticsNodes().size)
            onNodeWithText("3 more", useUnmergedTree = true).performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("Group 5", useUnmergedTree = true).assertExistsHere()
        }
    }

    @Test fun twoHundredMembersAreNotAllMadeAndAreSearched() {
        val session = session(moreServers = 200)
        val view = view(session, live = true).second
        val state = view.sheet(session.fixture.youtube)!!
        assertTrue(state.members.size > 200)
        measuredOn(Phone("iphone", 393, 852), { Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { Sheet(state) } }) {
            fun made() = laidTexts().count { it.text.startsWith("Server") }
            assertTrue(made() in 1..40, "made ${made()} rows of 200")
            // The last is reached by scrolling.
            onNode(hasScrollToIndexAction()).performScrollToIndex(state.members.size - 1)
            waitForIdle()
            onNodeWithText("Server 200", useUnmergedTree = true).assertExistsHere()
            onNodeWithContentDescription("Search servers").performTextInput("Server 17")
            waitForIdle()
            val found = laidTexts().map { it.text }.filter { it.startsWith("Server ") }
            assertTrue(found.isNotEmpty() && found.all { it.startsWith("Server 17") }, "found $found")
        }
    }

    @Test fun picturesOfTheRules() {
        val dir = renderDir() ?: return
        fun save(name: String, phone: Phone, content: @Composable () -> Unit) =
            File(dir, "rules-$name-${phone.language}.png").writeBytes(renderPng(phone, content))
        for (language in listOf("ru", "en")) {
            val phone = Phone("iphone", 390, 844, language = language)
            val up = session(language)
            val down = session(language, up = false)
            for (look in listOf(Look.Dark, Look.Light)) inLook(look) {
                val tone = look.name.lowercase()
                save("home-$tone", phone) { App(up) }
                save("home-idle-$tone", phone) { App(down) }
                // The card as it will stand with "What goes where" behind its last row, which the
                // app offers once there is that page.
                val view = view(up, live = true).second
                save("card-$tone", phone.copy(heightDp = 560)) {
                    Column(
                        Modifier.fillMaxSize().then(pkScreenBackground()).verticalScroll(rememberScrollState())
                            .pkPageMargins(16.dp).padding(vertical = 16.dp)
                    ) {
                        RulesCard(RulesCardState(true, view.rows(), connections = mutableStateOf(24), running = true), {}, {}, onWhere = {})
                    }
                }
                for ((name, group) in listOf("youtube" to up.fixture.youtube, "games" to up.fixture.games)) {
                    save("sheet-$name-$tone", phone) {
                        App(up)
                        Box(Modifier.fillMaxSize().background(Color(0xB8030409)), Alignment.BottomCenter) {
                            Sheet(view.sheet(group)!!)
                        }
                    }
                }
            }
            save("window", Phone("desktop", 1000, 760, language = language)) { App(up) }
        }
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsHere() {
    fetchSemanticsNode()
}
