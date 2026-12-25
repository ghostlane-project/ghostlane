package org.olcbox.app.ui.render

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.ui.components.ApplicationUpdateDoneDialog
import org.olcbox.app.ui.components.ApplicationUpdateOfferBody
import org.olcbox.app.ui.components.RoutingSettingsScreen
import org.olcbox.app.ui.components.kit.PkDialog
import org.olcbox.app.ui.components.kit.PkDialogText
import org.olcbox.app.update.AppUpdateAsset
import org.olcbox.app.update.AppUpdateInfo
import org.olcbox.app.update.ReleaseChannel
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DialogsTest {
    private val small = Phone("small", 320, 568, 2f, "ru")

    @Test fun aLongQuestionKeepsItsAnswersOnTheScreen() {
        var yes = 0
        measuredOn(small, {
            PkDialog(title = "Удалить список серверов?", onDismiss = {}, confirmLabel = "Да", onConfirm = { yes++ }, dismissLabel = "Нет") {
                PkDialogText("Очень длинное объяснение. ".repeat(30))
            }
        }) {
            onNodeWithText("ДА").assertIsDisplayed().performClick()
            waitForIdle()
        }
        assertEquals(1, yes)
    }

    /** Closing the window only hides it where there is a tray: the new version needs a way to quit. */
    @Test fun anInstalledUpdateOffersToQuit() {
        var quit = 0
        var closed = 0
        measuredOn(Phone("desktop", 430, 780), {
            ApplicationUpdateDoneDialog(savedFile = null, onQuit = { quit++ }, onClose = { closed++ })
        }) {
            onNodeWithText("QUIT").assertIsDisplayed().performClick()
            waitForIdle()
            assertEquals(1 to 0, quit to closed)
            onNodeWithText("CLOSE").assertIsDisplayed().performClick()
            waitForIdle()
        }
        assertEquals(1 to 1, quit to closed)
    }

    @Test fun theOfferSaysHowFarItIsAndCanBeHiddenMeanwhile() {
        var hidden = 0
        val update = AppUpdateInfo(
            channel = ReleaseChannel.Stable,
            version = "1.0.553",
            htmlUrl = "https://example.org/releases/v1.0.553",
            publishedAt = null,
            asset = AppUpdateAsset("Ghostlane-1.0.553.dmg", "https://example.org/g.dmg", 80L * 1024 * 1024),
            isUpdateAvailable = true
        )
        measuredOn(Phone("iphone", 393, 852), {
            Column { ApplicationUpdateOfferBody(update, downloadProgress = 0.41f, onLater = { hidden++ }, onDownload = {}) }
        }) {
            onNodeWithText("Version 1.0.553 · 80 MB").assertExists()
            onNodeWithText("Downloading 41%").assertExists()
            assertEquals(0, onAllNodesWithText("dmg", substring = true).fetchSemanticsNodes().size)
            onNodeWithText("HIDE").performClick()
            waitForIdle()
        }
        assertEquals(1, hidden)
    }

    @Test fun theRuleSidesBreakNoWordWithVeryLargeText() {
        measuredOn(Phone("zoomed", 320, 1400, 2f, "ru"), {
            RoutingSettingsScreen(settings = RoutingSettings(), enabled = true, onChanged = {}, onBack = {})
        }) {
            for (name in listOf("Напрямую", "Через туннель")) {
                val node = onNodeWithText(name, useUnmergedTree = true)
                val layouts = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val text = layouts.single()
                // A line may end between two words, never inside one.
                for (line in 0 until text.lineCount - 1) {
                    val end = text.getLineEnd(line)
                    assertEquals(true, name[end - 1] == ' ' || name.getOrNull(end) == ' ', "$name is broken in a word")
                }
            }
        }
    }
}
