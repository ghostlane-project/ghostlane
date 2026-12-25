package org.olcbox.app.ui.render

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import org.olcbox.app.ui.components.kit.LocalTelevision
import org.olcbox.app.ui.components.kit.PkBrand
import org.olcbox.app.ui.components.kit.PkHeaderRow
import org.olcbox.app.ui.components.NotificationAskDialog
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TelevisionFocusTest {
    private fun brandTakesFocus(television: Boolean): Boolean = measuredOn(
        Phone("tv", 960, 540),
        {
            CompositionLocalProvider(LocalTelevision provides television) {
                Column { PkHeaderRow(tag = "tag", onBrandTap = {}, actions = emptyList()) }
            }
        }
    ) {
        val brand = onNodeWithText(PkBrand.name)
        brand.performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
        brand.fetchSemanticsNode().config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Focused) == true
    }

    @Test
    fun aRemoteDoesNotStopOnTheName() {
        assertEquals(true, brandTakesFocus(television = false))
        assertEquals(false, brandTakesFocus(television = true))
    }

    @Test
    fun drawTheQuestionAboutNotifications() {
        val dir = renderDir() ?: return
        for (phone in listOf(Phone("small", 320, 568), Phone("large-text", 360, 740, 1.6f, "ru"), Phone("fa", 360, 740, 1f, "fa"))) {
            File(dir, "notification-ask-${phone.label}.png")
                .writeBytes(renderPng(phone) { NotificationAskDialog(onContinue = {}, onLater = {}) })
        }
    }
}
