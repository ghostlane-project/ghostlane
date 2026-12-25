package org.olcbox.app.ui.render

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import org.olcbox.app.ui.features.onboarding.OnboardingScreen
import kotlin.test.Test
import kotlin.test.assertEquals

/** The welcome screen promises a QR code only where one can be read. */
@OptIn(ExperimentalTestApi::class)
class OnboardingScanTest {
    private fun promisesQr(canScanQr: Boolean): Boolean = measuredOn(
        Phone("desktop", 430, 780),
        { OnboardingScreen(onFinished = {}, onAddServerList = {}, canScanQr = canScanQr) }
    ) {
        onAllNodesWithText("QR", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun aComputerIsPromisedNoQrCode() {
        assertEquals(true, promisesQr(true))
        assertEquals(false, promisesQr(false))
    }
}
