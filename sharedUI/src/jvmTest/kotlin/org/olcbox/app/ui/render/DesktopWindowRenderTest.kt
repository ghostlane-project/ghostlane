package org.olcbox.app.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import org.olcbox.app.desktop.CloseQuestion
import org.olcbox.app.desktop.DesktopMessage
import org.olcbox.app.desktop.DesktopNotice
import org.olcbox.app.ui.components.ApplicationSettingsSheet
import org.olcbox.app.ui.components.kit.pkTied
import org.olcbox.app.update.AppUpdateSettings
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the desktop's window has of its own: its smallest size, the close question and the notice. */
@OptIn(ExperimentalTestApi::class)
class DesktopWindowRenderTest {
    private val app = AppFixture()

    @BeforeTest fun begin() = app.begin()

    @AfterTest fun end() = app.end()

    /** The least height of the window, less the title bar, at its opening and least widths. */
    private val smallest = listOf(
        Phone("window-least", 430, 448, 1f, "en"),
        Phone("window-least", 350, 448, 1f, "ru"),
        Phone("window-least", 350, 448, 1f, "fa")
    )

    private val words = "Could not reach the server list. Check the address and your connection, then try again."

    @Test fun atTheLeastSizeConnectStaysOnTheScreenWhileTheListScrolls() {
        val connect = mapOf("en" to "CONNECT", "ru" to "ПОДКЛЮЧИТЬСЯ", "fa" to "اتصال")
        for (phone in smallest) {
            app.onTheScreen(phone, app.models(Memory(AppFixture.stored()))) {
                // The button at the foot is the lowest control that carries the word; the header's "add" carries it too.
                fun bottom(): Float = onAllNodes(hasContentDescription(connect.getValue(phone.language), substring = true))
                    .fetchSemanticsNodes().maxOf { it.place().bottom }
                val before = bottom()
                assertTrue(before <= phone.heightDp * RENDER_DENSITY + 1f, "Connect ends at $before on ${phone.label}")
                onNodeWithText(pkTied("US · olcRTC · WB")).performScrollTo()
                waitForIdle()
                assertTrue(bottom() <= phone.heightDp * RENDER_DENSITY + 1f, "Connect left ${phone.label}")
            }
        }
    }

    @Test fun picturesOfTheLeastWindowTheQuestionAndTheNotice() {
        val folder = File("build/desktop-window").apply { mkdirs() }
        for (phone in smallest) {
            val models = app.models(Memory(AppFixture.stored()))
            app.onTheScreen(phone, models) {
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(folder, "home-${phone.label}.png"))
            }
        }
        for (language in listOf("en", "ru", "fa", "zh")) {
            val phone = Phone("window", 350, 480, 1f, language)
            shot(phone, File(folder, "question-${phone.label}.png")) { CloseQuestion({}, {}, {}) }
            shot(phone, File(folder, "notice-${phone.label}.png")) {
                Box(Modifier.fillMaxSize()) {
                    DesktopNotice(DesktopMessage(words), {}, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }

    /** With no tray, the last row of the settings is the way out. */
    @Test fun theSettingsOfASessionWithNoTrayEndWithQuit() {
        val folder = File("build/desktop-window").apply { mkdirs() }
        var quit = 0
        val settings: @Composable () -> Unit = {
            ApplicationSettingsSheet(
                updateSettings = AppUpdateSettings(),
                updateStatusText = null,
                updateDownloadProgress = null,
                updateOffer = null,
                subscriptions = emptyList(),
                logs = MutableStateFlow(emptyList()),
                connectionSummary = "Proxy",
                connectionDetails = emptyList(),
                onDismiss = {},
                onSaveLogsClick = {},
                onShareLogsClick = {},
                onUpdateIntervalSelected = {},
                onCheckUpdatesClick = {},
                onDownloadUpdateClick = {},
                onLaterUpdateClick = {},
                onSubscriptionShareClick = {},
                onSubscriptionRefreshClick = {},
                onQuit = { quit++ }
            )
        }
        for (language in listOf("en", "ru")) {
            val phone = Phone("no-tray", 350, 780, 1f, language)
            shot(phone, File(folder, "settings-${phone.label}.png"), settings)
        }
        measuredOn(Phone("no-tray", 350, 480), settings) {
            onNodeWithText("Quit").performScrollTo().performClick()
            waitForIdle()
        }
        assertEquals(1, quit)
    }

    private fun shot(phone: Phone, file: File, content: @Composable () -> Unit) =
        file.writeBytes(renderPng(phone, content))
}
