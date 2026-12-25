package org.olcbox.app.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import org.olcbox.app.ui.components.CameraRationaleSheet
import org.olcbox.app.ui.components.VpnDisclosureScreen
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A press beside a sheet, a drag down and Back, on the two sheets a first run
 * meets. A sheet that slid away without telling anybody left an invisible layer
 * over the app, and the app was frozen from the very first press of Connect.
 */
@OptIn(ExperimentalTestApi::class)
class SheetDismissalTest {
    private val phone = Phone("iphone", 393, 852)

    /** Back, as the system says it: a phone's button or gesture, a desktop's Escape. */
    private val back = DirectNavigationEventInput()

    @Composable
    private fun BackWired(content: @Composable () -> Unit) {
        val dispatcher = LocalNavigationEventDispatcherOwner.current!!.navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(back)
            onDispose { dispatcher.removeInput(back) }
        }
        content()
    }

    private fun ways(title: String): List<Pair<String, DesktopComposeUiTest.() -> Unit>> = listOf(
        "a press beside it" to {
            val roots = onAllNodes(isRoot())
            roots[roots.fetchSemanticsNodes().lastIndex]
                .performTouchInput { click(Offset(width / 2f, 4f)) }
            Unit
        },
        "a drag down" to {
            onNodeWithText(title).performTouchInput { swipeDown(startY = centerY, endY = centerY + 1200f) }
            Unit
        },
        "Back" to {
            runOnUiThread { back.backCompleted() }
            Unit
        },
    )

    @Test fun wavingTheDisclosureAwayIsNotNow() {
        for ((name, way) in ways("How the VPN connection works")) {
            var declined = 0
            var accepted = 0
            measuredOn(phone, {
                BackWired {
                    val shown = remember { mutableStateOf(true) }
                    if (shown.value) {
                        VpnDisclosureScreen(onAccept = { accepted++ }, onDecline = { declined++; shown.value = false })
                    }
                }
            }) {
                way()
                waitForIdle()
                assertEquals(1, declined, "$name was not taken for Not now")
                assertEquals(0, accepted, "$name was taken for consent")
            }
        }
    }

    @Test fun theCameraNoticeStaysAndItsButtonStillWorks() {
        for ((name, way) in ways("Camera access")) {
            var continued = 0
            measuredOn(phone, { BackWired { CameraRationaleSheet(onContinue = { continued++ }) } }) {
                way()
                waitForIdle()
                onNodeWithText("CONTINUE").performClick()
                waitForIdle()
                assertEquals(1, continued, "after $name the button could not be pressed")
            }
        }
    }
}
