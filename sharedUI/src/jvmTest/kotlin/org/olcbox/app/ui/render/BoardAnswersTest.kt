package org.olcbox.app.ui.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import org.olcbox.app.ui.theme.PkPalette
import org.olcbox.app.vpn.OlcrtcFailure
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the board answers to a press, a key and a resting mouse. */
@OptIn(ExperimentalTestApi::class)
class BoardAnswersTest {
    private val phone = Phone("iphone", 393, 852)

    @Test fun aFullRoomSaysSoAndIsNotChosen() {
        var told = 0
        val chosen = mutableListOf<String>()
        measuredOn(phone, {
            BoardFixture.Home(BoardFixture.Scene(connected = true), onSelect = { chosen += it }, onFullRoom = { told++ })
        }) {
            onAllNodesWithText("full").onFirst().performClick()
            waitForIdle()
        }
        assertEquals(1, told)
        assertEquals(emptyList(), chosen)
    }

    @Test fun holdingOnYourOwnServerOpensNothingWithoutTheAdminPage() {
        for (admin in listOf(false, true)) {
            val opened = mutableListOf<String>()
            val scene = BoardFixture.Scene(connected = false, admin = admin, scrolledBy = 9000)
            measuredOn(phone, { BoardFixture.Home(scene, onOpenSettings = { opened += it }) }) {
                onNodeWithText("My own room").performTouchInput { longClick() }
                waitForIdle()
            }
            assertEquals(admin, opened.isNotEmpty(), "admin $admin")
        }
    }

    @Test fun theSortButtonOpensTheThreeOrdersByName() {
        measuredOn(phone, { BoardFixture.Home(BoardFixture.Scene(connected = false)) }) {
            onNodeWithText("PROVIDER'S ORDER").performClick()
            waitForIdle()
            for (name in listOf("In the provider's order", "By latency", "By name")) {
                onNodeWithText(name).assertExists()
            }
        }
    }

    @Test fun anEmptyBoardSaysWhatToAddAndOffersACodeOnlyWithACamera() {
        for ((camera, text) in listOf(
            true to "Add the link, QR code or file your provider gave you.",
            false to "Add the link or file your provider gave you."
        )) {
            val scene = BoardFixture.Scene(connected = false, empty = true, canScanQr = camera)
            measuredOn(phone, { BoardFixture.Home(scene) }) {
                onNodeWithText("Your servers will appear here").assertExists()
                onNodeWithText(text).assertExists()
            }
        }
    }

    /** Who has no server yet is one press from the page that says how to add one. */
    @Test fun anEmptyBoardOpensThePageOnAddingAList() {
        val scene = BoardFixture.Scene(connected = false, empty = true)
        for ((language, name, page) in listOf(
            Triple("en", "How to add a list", "guide/add-servers/"),
            Triple("ru", "Как добавить список", "ru/guide/add-servers/"),
            Triple("fa", "روش افزودن فهرست", "fa/guide/add-servers/"),
            Triple("zh", "如何添加列表", "guide/add-servers/")
        )) {
            val opened = mutableListOf<String>()
            measuredOn(Phone("iphone", 393, 852, language = language), { BoardFixture.Home(scene, onOpenUrl = { opened += it }) }) {
                onNodeWithText(name).performClick()
                waitForIdle()
            }
            assertEquals(listOf("https://ghostlane-project.github.io/$page"), opened, language)
        }
        measuredOn(phone, { BoardFixture.Home(BoardFixture.Scene(connected = false)) }) {
            onNodeWithText("How to add a list").assertDoesNotExist()
        }
    }

    /** A failure leads to the place in the guide that explains it, and the message stays for who comes back. */
    @Test fun aMessageOpensTheGuideWhereItIsExplained() {
        val scene = BoardFixture.Scene(connected = false, notice = OlcrtcFailure.TOO_SLOW)
        for ((language, name, site) in listOf(
            Triple("en", "What to do", ""),
            Triple("ru", "Что делать", "ru/"),
            Triple("fa", "چه باید کرد", "fa/"),
            Triple("zh", "怎么办", "")
        )) {
            val opened = mutableListOf<String>()
            var dismissed = 0
            measuredOn(Phone("iphone", 393, 852, language = language), {
                BoardFixture.Home(scene, onOpenUrl = { opened += it }, onDismissNotice = { dismissed++ })
            }) {
                onNodeWithText(name).performClick()
                waitForIdle()
            }
            assertEquals(listOf("https://ghostlane-project.github.io/${site}guide/troubleshooting/#failure-too-slow"), opened, language)
            assertEquals(0, dismissed, language)
        }
    }

    /** No page comes over a network that is down, and the guide knows nothing of a system's own words. */
    @Test fun aMessageTheGuideCannotHelpWithHasNoLink() {
        for (text in listOf(OlcrtcFailure.NO_NETWORK, "The driver said 0x1F.")) {
            var dismissed = 0
            measuredOn(phone, {
                BoardFixture.Home(BoardFixture.Scene(connected = false, notice = text), onDismissNotice = { dismissed++ })
            }) {
                onNodeWithText("What to do").assertDoesNotExist()
                onNodeWithText(text).performClick()
                waitForIdle()
            }
            assertEquals(1, dismissed, text)
        }
    }

    @Test fun restingTheMouseOnAPictureSaysItsName() {
        measuredOn(Phone("desktop", 800, 640), { BoardFixture.Home(BoardFixture.Scene(connected = false)) }) {
            onNodeWithContentDescription("Add connection").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(1_500)
            waitForIdle()
            onNodeWithText("Add connection").assertExists()
        }
    }

    /** The keyboard's place is ringed, on a chip, a card and the lime button alike. */
    @Test fun whereTheKeyboardIsCanBeSeen() {
        measuredOn(phone, { BoardFixture.Home(BoardFixture.Scene(connected = false)) }) {
            val accent = PkPalette().accent
            val dark = Color(0xFF07080D)
            val chip = onNodeWithText("ALL")
            assertTrue(!ringed(chip, accent, 4..5), "ringed before it had the focus")
            chip.focus()
            waitForIdle()
            assertTrue(ringed(chip, accent, 4..5), "no ring on the chip")
            // On lime the ring shows by the dark line inside it.
            val button = onNodeWithContentDescription("CONNECT", substring = true)
            assertTrue(!ringed(button, dark, 8..9), "dark before it had the focus")
            button.focus()
            waitForIdle()
            assertTrue(ringed(button, dark, 8..9), "no ring on the button")
        }
    }

    private fun SemanticsNodeInteraction.focus() = performSemanticsAction(SemanticsActions.RequestFocus)

    /**
     * Whether [color] stands [above] the middle of the part's lower edge, in
     * pixels: past a chip's own border, and inside the ring's width.
     */
    private fun DesktopComposeUiTest.ringed(part: SemanticsNodeInteraction, color: Color, above: IntRange): Boolean {
        val picture = part.captureToImage().toPixelMap()
        val x = picture.width / 2
        return above.any { up ->
            val pixel = picture[x, picture.height - up]
            abs(pixel.red - color.red) < 0.03f && abs(pixel.green - color.green) < 0.03f &&
                abs(pixel.blue - color.blue) < 0.03f
        }
    }
}
