package org.olcbox.app.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import org.olcbox.app.ui.render.Phone
import org.olcbox.app.ui.render.measuredOn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DesktopOverlaysTest {
    private val link = "https://lists.example.com/sub/" + "a1b2c3d4e5f6".repeat(30)

    /** The smallest window the app allows, less its title bar. */
    private val smallest = Phone("window", 350, 570)

    @Test fun theQrCardKeepsItsButtonsInTheSmallestWindow() {
        measuredOn(smallest, {
            DesktopShareCard(title = "Server list QR", payload = link, code = { Box(Modifier.fillMaxSize()) }, onCopy = {}, onDismiss = {})
        }) {
            onNodeWithText("Close").assertIsDisplayed()
            val copy = onNodeWithText("Copy").fetchSemanticsNode()
            // Whole, and not squeezed to a sliver.
            assertTrue(copy.boundsInRoot.height >= 30 * 2, "Copy is ${copy.boundsInRoot.height} px high")
            assertTrue(copy.boundsInRoot.bottom <= 570 * 2, "Copy ends below the window")
        }
    }

    @Test fun aMessageStaysLongEnoughToRead() {
        assertEquals(4_000L, noticeMillis(DesktopMessage("Copied")))
        assertEquals(10_000L, noticeMillis(DesktopMessage("No answer", isError = true)))
        assertEquals(12_000L, noticeMillis(DesktopMessage("x".repeat(200))))
        assertEquals(12_000L, noticeMillis(DesktopMessage("x".repeat(200), isError = true)))
    }
}
