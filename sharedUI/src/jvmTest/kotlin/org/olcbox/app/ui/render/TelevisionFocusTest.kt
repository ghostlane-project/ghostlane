package org.olcbox.app.ui.render

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import org.olcbox.app.ui.components.kit.LocalTelevision
import org.olcbox.app.ui.components.kit.PkBottomSheet
import org.olcbox.app.ui.components.kit.PkBrand
import org.olcbox.app.ui.components.kit.PkHeaderRow
import org.olcbox.app.ui.components.kit.ThroughputWindow
import org.olcbox.app.ui.components.ExpiryNoticeAskDialog
import org.olcbox.app.ui.components.NotificationAskDialog
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class, ExperimentalFoundationApi::class)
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
        brand.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
    }

    @Test
    fun aRemoteDoesNotStopOnTheName() {
        assertEquals(true, brandTakesFocus(television = false))
        assertEquals(false, brandTakesFocus(television = true))
    }

    /** A television keeps what the remote stands on a third of the way down its screen. */
    private val aThirdDown = object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - 0.3f * containerSize
    }

    /** How far the circle of pull-to-refresh is out after the remote went to the first card of the board and back up. */
    private fun pulledBy(television: Boolean): Float = measuredOn(
        Phone("tv", 960, 540),
        {
            CompositionLocalProvider(LocalTelevision provides television, LocalBringIntoViewSpec provides aThirdDown) {
                BoardFixture.Home(BoardFixture.Scene(connected = false), shop = board)
            }
        }
    ) {
        val stops = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus), useUnmergedTree = true)
        for (index in stops.fetchSemanticsNodes().indices.toList().let { it + it.reversed() }) {
            stops[index].performSemanticsAction(SemanticsActions.RequestFocus)
            waitForIdle()
        }
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .maxOfOrNull { it.config[SemanticsProperties.ProgressBarRangeInfo].current } ?: 0f
    }

    private val board = BoardFixture.Shop(
        rows = { now -> BoardFixture.locations(now).take(6) },
        seats = emptyMap(),
        traffic = { ThroughputWindow() }
    )

    @Test
    fun aRemoteDoesNotPullTheListsCircleOut() {
        assertEquals(true, pulledBy(television = false) > 0f, "the walk pulls where there is something to pull")
        assertEquals(0f, pulledBy(television = true))
    }

    /** How far a sheet has gone down after the remote went a few rows down in it and back up. */
    private fun sheetPulledBy(television: Boolean): Float = measuredOn(
        Phone("tv", 960, 540),
        {
            CompositionLocalProvider(LocalTelevision provides television, LocalBringIntoViewSpec provides aThirdDown) {
                PkBottomSheet(title = SHEET, subtitle = null, onDismiss = {}) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        repeat(40) { Text("row $it", Modifier.fillMaxWidth().clickable {}.padding(12.dp)) }
                    }
                }
            }
        }
    ) {
        val before = onNodeWithText(SHEET).fetchSemanticsNode().positionInRoot.y
        for (row in listOf(0, 1, 2, 3, 2, 1, 0)) {
            onNodeWithText("row $row").performSemanticsAction(SemanticsActions.RequestFocus)
            waitForIdle()
        }
        onNodeWithText(SHEET).fetchSemanticsNode().positionInRoot.y - before
    }

    @Test
    fun aRemoteDoesNotPullASheetDown() {
        assertEquals(true, sheetPulledBy(television = false) > 0f, "the walk pulls where there is something to pull")
        assertEquals(0f, sheetPulledBy(television = true))
    }

    @Test
    fun drawTheQuestionAboutNotifications() {
        val dir = renderDir() ?: return
        for (phone in listOf(Phone("small", 320, 568), Phone("large-text", 360, 740, 1.6f, "ru"), Phone("fa", 360, 740, 1f, "fa"))) {
            File(dir, "notification-ask-${phone.label}.png")
                .writeBytes(renderPng(phone) { NotificationAskDialog(onContinue = {}, onLater = {}) })
            File(dir, "expiry-notice-ask-${phone.label}.png")
                .writeBytes(renderPng(phone) { ExpiryNoticeAskDialog(onContinue = {}) })
        }
    }

    private companion object {
        const val SHEET = "A sheet"
    }
}
