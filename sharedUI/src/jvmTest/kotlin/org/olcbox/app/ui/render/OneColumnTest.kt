package org.olcbox.app.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import org.olcbox.app.ui.features.locations.LocationSettingsScreen
import org.olcbox.app.ui.outsideapps.Load
import org.olcbox.app.ui.outsideapps.OutsideAppsActions
import org.olcbox.app.ui.outsideapps.OutsideAppsContent
import org.olcbox.app.ui.outsideapps.OutsideAppsState
import org.olcbox.app.ui.outsideapps.Program
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The app is one column at every size of window, on every platform.
 *
 * It fills the window up to [COLUMN] points, and in a wider one stays that wide in
 * the middle: a phone upright, a phone on its side, a tablet, and a desktop's
 * window from its own size to the whole of a large screen. In each of them nothing
 * is cut, nothing is out of reach, and no text is laid outside the column.
 */
@OptIn(ExperimentalTestApi::class)
class OneColumnTest {
    private val windows = listOf(
        Phone("phone", 360, 780),
        Phone("window", 430, 780),
        Phone("window", 640, 840),
        Phone("sideways", 844, 390),
        Phone("tablet", 1024, 1366),
        Phone("tablet", 1366, 1024),
        Phone("screen", 1920, 1080)
    )
    private val languages = listOf("en", "ru", "fa")

    private val everyWindow = windows.flatMap { window -> languages.map { window.copy(language = it) } }

    /** One of each kind, for the tests that press things: these take a composition a press. */
    private val wide = Phone("tablet", 1366, 1024)
    private val low = Phone("sideways", 844, 390)

    private val boards = mapOf(
        "in-room" to BoardFixture.Scene(connected = true),
        "idle" to BoardFixture.Scene(connected = false, selectedId = BoardFixture.FLAGGED, seats = false),
        "new" to BoardFixture.Scene(connected = false, empty = true),
        "failed" to BoardFixture.Scene(connected = false, seats = false, notice = BoardFixture.NOTICE)
    )

    private val outsideApps: @Composable () -> Unit = {
        OutsideAppsContent(
            OutsideAppsState(
                running = Load.Ready(emptyList()),
                installed = Load.Ready(List(40) { Program("C:\\Programs\\program-$it\\program.exe", "Program $it") })
            ),
            OutsideAppsActions({}, {}, {}, { _, _ -> }, {}, {}, {}),
            iconFor = { null }
        )
    }

    /** Every screen the app has that a test can draw, by name. */
    private val screens: Map<String, @Composable () -> Unit> =
        boards.map { (name, scene) -> "board-$name" to @Composable { BoardFixture.Home(scene) } }.toMap() +
            Screens.all + ("outside-apps" to outsideApps)

    private fun <T> laidOutOn(window: Phone, content: @Composable () -> Unit, read: DesktopComposeUiTest.() -> T): T =
        measuredOn(window, content, DENSITY, read)

    // ── what every screen is held to ───────────────────────────────────────

    /** What is wrong with the screen that is up, in [window]: cut, out of reach, or outside the column. */
    private fun DesktopComposeUiTest.wrongIn(window: Phone): List<String> {
        val texts = laidTexts()
        return texts.filter { it.cut && it.text.isNotBlank() }.map { "cut \"${it.text}\"" } +
            outOfReach(window, DENSITY).map { "out of reach $it" } +
            texts.mapNotNull { text -> outsideTheColumn(text.node, window)?.let { "\"${text.text}\" $it" } } +
            onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
                .filter { it.layoutInfo.isPlaced }
                // The ground behind a sheet closes it, and is the whole window.
                .filterNot { it.place().width >= window.widthDp * DENSITY && it.place().height >= window.heightDp * DENSITY }
                .mapNotNull { node -> outsideTheColumn(node, window)?.let { "the control \"${nameOf(node)}\" $it" } }
    }

    /** Where [node] leaves the column of [window], or null for one that is inside it. */
    private fun outsideTheColumn(node: SemanticsNode, window: Phone): String? {
        // A row that scrolls sideways lays its last chips past the edge and shows
        // them when it is scrolled: what counts of it is what shows.
        val sideways = generateSequence(node.parent) { it.parent }
            .any { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null }
        val at: Rect = if (sideways) node.boundsInRoot.takeIf { it.width > 0f } ?: return null else node.place()
        val column = columnOf(window)
        val from = at.left / DENSITY
        val to = at.right / DENSITY
        return if (from < column.start - 1f || to > column.endInclusive + 1f) "from $from to $to, the column is $column" else null
    }

    private fun columnOf(window: Phone): ClosedFloatingPointRange<Float> {
        val side = ((window.widthDp - COLUMN) / 2f).coerceAtLeast(0f)
        return side..(window.widthDp - side)
    }

    private fun nameOf(node: SemanticsNode): String =
        node.config.getOrNull(SemanticsActions.OnClick)?.label
            ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: "a control"

    @Test fun theBoardIsOneColumnThatFits() = everyScreenFits(screens.filterKeys { it.startsWith("board-") })

    @Test fun everyOtherScreenIsTheSameColumn() = everyScreenFits(screens.filterKeys { !it.startsWith("board-") })

    private fun everyScreenFits(screens: Map<String, @Composable () -> Unit>) {
        val wrong = everyWindow.flatMap { window ->
            // One window for all of them: each has a picture of its whole size behind it.
            var shown by mutableStateOf(screens.keys.first())
            laidOutOn(window, { key(shown) { screens.getValue(shown)() } }) {
                screens.keys.flatMap { name ->
                    shown = name
                    waitForIdle()
                    assertTrue(laidTexts().isNotEmpty(), "$name on ${window.label} says nothing")
                    wrongIn(window).map { "$name on ${window.label}: $it" }
                }
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test fun theSettingsPagesBehindTheHubAreTheSameColumn() {
        val settings = Screens.all.getValue("settings")
        val wrong = listOf(wide, wide.copy(language = "fa"), low.copy(language = "ru")).flatMap { window ->
            val rows = laidOutOn(window, settings) { onAllNodes(hasClickAction()).fetchSemanticsNodes().size }
            val opened = mutableSetOf<String>()
            val found = (0 until rows).flatMap { row ->
                laidOutOn(window, settings) {
                    val control = onAllNodes(hasClickAction())[row]
                    // The back arrow is in nothing that scrolls.
                    runCatching { control.performScrollTo() }
                    control.performClick()
                    mainClock.advanceTimeBy(600)
                    waitForIdle()
                    laidTexts().firstOrNull()?.let { opened += it.text }
                    wrongIn(window).map { "page of row $row on ${window.label}: $it" }
                }
            }
            assertTrue(opened.size >= 7, "only these pages were opened on ${window.label}: $opened")
            found
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test fun aRoomsOwnSettingsAreTheSameColumn() {
        val app = AppFixture()
        app.begin()
        try {
            val models = app.models(Memory(AppFixture.stored()))
            val wrong = everyWindow.flatMap { window ->
                laidOutOn(window, { LocationSettingsScreen(models.locations, models.home, onBack = {}) }) {
                    wrongIn(window).map { "a room's settings on ${window.label}: $it" }
                }
            }
            assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
        } finally {
            app.end()
        }
    }

    /**
     * The bar's button: what is in nothing that scrolls, lowest down the window.
     * A card lying under the bar can end lower than the button does.
     */
    private fun barButton(nodes: List<SemanticsNode>): Rect = nodes.filterNot { node ->
        generateSequence(node.parent) { it.parent }
            .any { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
    }.map { it.place() }.maxBy { it.bottom }

    // ── the column's own edges ─────────────────────────────────────────────

    /** The bar's button, the strip over the list and the cards in it start and end on the same two lines. */
    @Test fun theButtonStandsUnderTheList() {
        for (window in windows) {
            laidOutOn(window, { BoardFixture.Home(boards.getValue("idle")) }) {
                val nodes = onAllNodes(hasClickAction()).fetchSemanticsNodes()
                val pressable = nodes.map { it.place() }
                val button = barButton(nodes)
                val column = columnOf(window)
                assertEquals((column.start + MARGIN) * DENSITY, button.left, 1f, "the button on ${window.label}")
                assertEquals((column.endInclusive - MARGIN) * DENSITY, button.right, 1f, "the button on ${window.label}")
                val card = pressable.filter { it.width >= button.width - 1f && it != button }
                assertTrue(
                    card.isNotEmpty() && card.all { abs(it.left - button.left) <= 1f && abs(it.right - button.right) <= 1f },
                    "the cards on ${window.label} are $card, the button is $button"
                )
            }
        }
    }

    /**
     * A phone on its side can have the system's buttons down one side of it. The
     * head, the list and the bar are in the middle of what is left, all three.
     */
    @OptIn(InternalComposeUiApi::class)
    @Test fun theHeadTheListAndTheBarShareAColumnBesideTheSystemsButtons() {
        val beside = 48
        val insets = object : PlatformWindowInsets {
            override val navigationBars = PlatformInsets(right = (beside * DENSITY).toInt())
            override val systemBars = navigationBars
        }
        for (window in listOf(low, wide)) {
            laidOutOn(window, {
                CompositionLocalProvider(LocalPlatformWindowInsets provides insets) { BoardFixture.Home(boards.getValue("idle")) }
            }) {
                val middle = (window.widthDp - beside) / 2f * DENSITY
                val nodes = onAllNodes(hasClickAction()).fetchSemanticsNodes()
                val pressable = nodes.map { it.place() }
                val button = barButton(nodes)
                assertEquals(middle, button.center.x, 1f, "the button on ${window.label}")
                val card = pressable.first { abs(it.width - button.width) <= 1f && it !== button }
                assertEquals(middle, card.center.x, 1f, "a card on ${window.label}")
                val head = pressable.filter { it.bottom <= HEADER * DENSITY }.maxOf { it.right }
                assertEquals(button.right, head, 1f, "the last button of the head on ${window.label}")
            }
        }
    }

    // ── the empty sides ────────────────────────────────────────────────────

    /** How far the longest list of the screen has been scrolled, in pixels. */
    private fun DesktopComposeUiTest.scrolled(): Float =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .maxOf { it.config[SemanticsProperties.VerticalScrollAxisRange].value() }

    /** How much of the longest page is out of sight, in pixels. */
    private fun DesktopComposeUiTest.scrollable(): Float =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .maxOf { it.config[SemanticsProperties.VerticalScrollAxisRange].maxValue() }

    @Test fun theEmptySidesScrollTheListToo() {
        val scrolling = listOf(
            Triple("board", wide, screens.getValue("board-in-room")),
            Triple("board", low, screens.getValue("board-in-room")),
            Triple("settings", low, screens.getValue("settings")),
            Triple("routing", low, screens.getValue("routing")),
            Triple("lists", low, screens.getValue("lists")),
            Triple("onboarding", low, screens.getValue("onboarding")),
            Triple("outside-apps", low, screens.getValue("outside-apps"))
        )
        for ((name, window, screen) in scrolling) {
            for (x in listOf(20f, window.widthDp - 20f)) {
                laidOutOn(window, screen) {
                    onRoot().performMouseInput {
                        moveTo(Offset(x * DENSITY, window.heightDp * DENSITY * 0.55f))
                        scroll(3f)
                    }
                    waitForIdle()
                    assertTrue(scrolled() > 0f, "$name on ${window.label}: the wheel at $x scrolls nothing")
                }
                laidOutOn(window, screen) {
                    onRoot().performTouchInput {
                        down(Offset(x * DENSITY, window.heightDp * DENSITY * 0.55f))
                        repeat(8) { moveBy(Offset(0f, -10f * DENSITY)) }
                        up()
                    }
                    waitForIdle()
                    assertTrue(scrolled() > 0f, "$name on ${window.label}: a finger at $x scrolls nothing")
                }
            }
        }
    }

    /**
     * The two pages of the settings that were made for a sheet of half the screen, and
     * scrolled in the height of one: over an empty lower half of a tall window.
     */
    @Test fun theSettingsPagesUseTheHeightOfTheWindow() {
        val tall = Phone("tablet", 1024, 1366)
        for (window in listOf(tall, wide)) {
            laidOutOn(window, { Screens.Settings(subscriptions = Screens.manyLists) }) {
                open("My server lists")
                onRoot().performMouseInput {
                    moveTo(Offset(20f * DENSITY, window.heightDp * DENSITY * 0.9f))
                    scroll(3f)
                }
                waitForIdle()
                assertTrue(scrolled() > 0f, "on ${window.label} the wheel under the lists scrolls nothing")
            }
        }
        // Read at twice the size, the page of the updates is longer than the sheet was
        // and shorter than the window: there is nothing of it left to scroll to.
        laidOutOn(Phone("phone", 360, 1200, fontScale = 2f, language = "ru"), { Screens.Settings() }) {
            open("Обновления приложения")
            onNode(hasText("Проверить сейчас", ignoreCase = true) and hasClickAction()).assertIsDisplayed()
            assertEquals(0f, scrollable(), "the page of the updates is cut short of the window")
        }
    }

    /** Presses the row of the settings called [name], and waits until its page has come. */
    private fun DesktopComposeUiTest.open(name: String) {
        onNode(hasText(name) and hasClickAction()).performScrollTo().performClick()
        mainClock.advanceTimeBy(600)
        waitForIdle()
    }

    // ── the search ─────────────────────────────────────────────────────────

    private val slash: DesktopComposeUiTest.() -> Unit = { onRoot().performKeyInput { pressKey(Key.Slash) } }
    private val ctrlF: DesktopComposeUiTest.() -> Unit = { onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.F) } } }
    private val cmdF: DesktopComposeUiTest.() -> Unit = { onRoot().performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.F) } } }

    private fun DesktopComposeUiTest.fields(): Int = onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size

    /** Holds the board to having its search open, and the keyboard in it, after [what]. */
    private fun DesktopComposeUiTest.assertSearching(what: String) {
        assertEquals(1, fields(), "$what opens no search")
        assertEquals(1, onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().size, "the field after $what has no focus")
    }

    @Test fun theDesktopsKeysOpenTheSearch() {
        val keys = listOf(
            Triple("Ctrl+F", "windows", ctrlF),
            Triple("Ctrl+F", "linux", ctrlF),
            Triple("Cmd+F", "macos", cmdF),
            Triple("/", "linux", slash)
        )
        for (window in windows) for ((name, system, press) in keys) {
            laidOutOn(window, { BoardFixture.Home(boards.getValue("idle"), system = system) }) {
                assertEquals(0, fields(), "a field before $name on ${window.label}")
                press()
                waitForIdle()
                assertSearching("$name on ${window.label}")
            }
        }
    }

    /**
     * A page drawn over the board takes the focus with a click and is gone with it.
     * The board hears the keys again, and hears none that are typed over that page.
     */
    @Test fun theKeysAreTheBoardsAgainOnceTheSettingsClose() {
        var settings by mutableStateOf(false)
        laidOutOn(windows[1], {
            BoardFixture.Home(boards.getValue("idle"), onSettings = { settings = true }, covered = settings, system = "linux")
            if (settings) Screens.Settings(onDismiss = { settings = false })
        }) {
            onNodeWithContentDescription("Application settings").performClick()
            waitForIdle()
            slash()
            waitForIdle()
            assertEquals(0, fields(), "a key pressed over the settings opened the search under them")
            open("Log")
            repeat(2) {
                onNode(hasContentDescription("Back") and hasClickAction()).performClick()
                mainClock.advanceTimeBy(600)
                waitForIdle()
            }
            assertTrue(!settings, "the settings are still up")
            ctrlF()
            waitForIdle()
            assertSearching("Ctrl+F after the settings")
        }
    }

    /** Enter ends the typing and leaves the field; the keys go back to it. */
    @Test fun theKeysReturnToTheSearchAfterEnter() {
        for ((name, press) in listOf("Ctrl+F" to ctrlF, "/" to slash)) {
            laidOutOn(windows[1], { BoardFixture.Home(boards.getValue("idle"), system = "linux") }) {
                press()
                waitForIdle()
                onRoot().performKeyInput { pressKey(Key.Enter) }
                waitForIdle()
                assertEquals(0, onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().size, "Enter leaves the field")
                press()
                waitForIdle()
                assertSearching("$name after Enter")
            }
        }
    }

    /** Escape closes the search and gives the focus to the magnifier, not to the board behind it. */
    @Test fun theMagnifierTakesTheFocusOfTheFieldThatCloses() {
        laidOutOn(windows[1], { BoardFixture.Home(boards.getValue("idle"), system = "linux") }) {
            ctrlF()
            waitForIdle()
            onRoot().performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertEquals(0, fields(), "Escape leaves the field open")
            onNode(isFocused()).assert(hasContentDescription("Search servers"))
        }
    }

    /** Tab goes from one control to the next, all the way round, and stands on nothing in between. */
    @Test fun everyStopOfTabIsAControl() {
        laidOutOn(windows[1], { BoardFixture.Home(boards.getValue("new"), system = "linux") }) {
            for (back in listOf(false, true)) repeat(12) { press ->
                onRoot().performKeyInput {
                    if (back) withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } else pressKey(Key.Tab)
                }
                waitForIdle()
                assertEquals(1, onAllNodes(isFocused()).fetchSemanticsNodes().size, "press ${press + 1} of Tab${if (back) " backwards" else ""} is on nothing")
            }
        }
    }

    /** On a low window the head scrolls away with the list; the key brings the field back into sight. */
    @Test fun theKeyFindsTheSearchThatWasScrolledAway() {
        laidOutOn(low, { BoardFixture.Home(BoardFixture.Scene(connected = true, scrolledBy = 900), system = "linux") }) {
            ctrlF()
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            val field = onAllNodes(hasSetTextAction()).onFirst().fetchSemanticsNode()
            assertTrue(field.boundsInRoot.height >= 38f * DENSITY, "the field is at ${field.place()}, and shows ${field.boundsInRoot}")
        }
    }

    // ── a remote control ───────────────────────────────────────────────────

    /**
     * On a television the button is not a press of Down away: thirty rooms are
     * before it. It is towards the end of the line, from any of them, past what the
     * card itself holds: the pin here (RemoteReachTest has them all).
     *
     * With the four arrows and nothing else, since a remote has no Tab. Where nothing
     * has the focus yet, Down is also how the system gives it to a window just opened.
     */
    @Test fun aRemoteReachesTheButtonFromAnyRoom() {
        for ((language, towardsTheEnd) in listOf("en" to FocusDirection.Right, "fa" to FocusDirection.Left)) {
            var focus: FocusManager? = null
            val television = Phone("television", 960, 540, language = language)
            laidOutOn(television, {
                focus = LocalFocusManager.current
                BoardFixture.Home(boards.getValue("idle"), system = "android")
            }) {
                fun press(arrow: FocusDirection) = runOnIdle { focus!!.moveFocus(arrow) }
                fun focused(): Rect = onNode(isFocused() and hasClickAction()).fetchSemanticsNode().place()
                val button = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.place() }
                    .filter { it.bottom <= television.heightDp * DENSITY }.maxBy { it.bottom }
                press(FocusDirection.Down)
                onNode(isFocused() and hasClickAction()).assertIsDisplayed()
                repeat(6) { press(FocusDirection.Down) }
                val room = focused()
                assertEquals(button.width, room.width, 1f, "six presses down is not a room in $language")
                assertTrue(room.bottom < button.top, "six presses down is past the rooms in $language")
                press(towardsTheEnd)
                assertTrue(focused().width < room.width && focused().top < room.bottom, "one press is not the card's pin in $language")
                press(towardsTheEnd)
                assertEquals(button, focused(), "two presses towards the end of the line in $language")
                press(FocusDirection.Up)
                assertTrue(focused().bottom < button.top, "there is no way back to the rooms in $language")
            }
        }
    }

    /**
     * Android asks what holds the focus to give it up before it takes a press of Back
     * for a press of Back. Nothing around the board's controls takes it from them, or
     * the search would close a press late and a remote would be left on nothing.
     */
    @Test fun backIsNotSpentOnTheFocus() {
        for (system in listOf("android", "ios")) {
            var focus: FocusManager? = null
            laidOutOn(windows[0], {
                focus = LocalFocusManager.current
                BoardFixture.Home(boards.getValue("idle"), system = system)
            }) {
                onNodeWithContentDescription("Application settings").requestFocus()
                assertTrue(!runOnIdle { focus!!.moveFocus(FocusDirection.Exit) }, "a control of the board gives its focus up on $system")
                onNodeWithContentDescription("Search servers").performClick()
                waitForIdle()
                assertSearching("the magnifier on $system")
                assertTrue(!runOnIdle { focus!!.moveFocus(FocusDirection.Exit) }, "the search field gives its focus up on $system")
                assertSearching("Back on $system")
            }
        }
    }

    // ── pictures ───────────────────────────────────────────────────────────

    /** Written only when `OLCBOX_RENDER_DIR` names a directory. */
    @Test fun pictures() {
        val dir = renderDir() ?: return
        for (window in windows + listOf(windows[1], windows[4]).map { it.copy(language = "fa") }) for ((name, screen) in screens) {
            File(dir, "one-$name-${window.label}.png").writeBytes(renderPng(window, screen))
        }
    }

    private companion object {
        /**
         * Pixels to a point. One, where the tests that look at pictures take two:
         * nothing is looked at here, and the largest of these windows has four
         * times the pixels at two.
         */
        const val DENSITY = 1f

        /** The widest the column is, in points. */
        const val COLUMN = 640

        /** The board's own margin inside it. */
        const val MARGIN = 16f

        /** Under this is the row of the brand and its buttons, at the default text size. */
        const val HEADER = 62
    }
}
