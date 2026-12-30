package org.olcbox.app.ui.render

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import java.net.UnknownHostException
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.ping_ms
import multiplatform_app.sharedui.generated.resources.update_check_failed
import org.jetbrains.compose.resources.getString
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.ui.components.kit.PkFilterChip
import org.olcbox.app.ui.features.locations.LocationSettingsScreen
import org.olcbox.app.ui.theme.AppTheme
import org.olcbox.app.update.UpdateRefused
import org.olcbox.app.update.updateDownloadProblem
import org.olcbox.app.vpn.VpnManager

@OptIn(ExperimentalTestApi::class)
class SmallThingsTest {
    private val original = Locale.getDefault()

    private fun <T> inLanguage(tag: String, read: () -> T): T {
        Locale.setDefault(Locale.forLanguageTag(tag))
        return try {
            read()
        } finally {
            Locale.setDefault(original)
        }
    }

    private fun roomSettingsOffersACheck(canCheck: Boolean): Boolean {
        val app = AppFixture()
        app.begin()
        try {
            val tunnel = object : VpnManager by Tunnel() {
                override fun canPing(locationConfig: LocationConfig) = canCheck
            }
            val models = app.models(Memory(AppFixture.stored()), tunnel)
            models.locations.startEditing(BoardFixture.ROOM_IN_USE)
            var offered = false
            inLanguage("en") {
                runDesktopComposeUiTest(400, 3000) {
                    setContent { AppTheme { LocationSettingsScreen(models.locations, models.home, onBack = {}) } }
                    waitForIdle()
                    offered = onAllNodes(hasText("Connection check")).fetchSemanticsNodes().isNotEmpty()
                }
            }
            return offered
        } finally {
            app.end()
        }
    }

    @Test fun aRoomThatCannotBeTimedIsNotOfferedACheck() {
        assertTrue(roomSettingsOffersACheck(canCheck = true))
        assertTrue(!roomSettingsOffersACheck(canCheck = false))
    }

    /** Whether the count stands to the right of the name on a right-to-left screen. */
    private fun countRightOfName(name: String): Boolean {
        var right = false
        runDesktopComposeUiTest(400, 200) {
            setContent {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    AppTheme { PkFilterChip(label = name, selected = false, onClick = {}, count = 7) }
                }
            }
            waitForIdle()
            val label = onNode(hasText(name.uppercase()), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val count = onNode(hasText("7"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            right = count.left > label.left
        }
        return right
    }

    @Test fun aChipsCountFollowsItsNameAsTheNameIsRead() {
        assertTrue(countRightOfName("Reality"))
        assertTrue(!countRightOfName("\u0647\u0645\u0647"))
    }

    @Test fun aPersianFigureAndItsUnitReadRightToLeftInsideAnyLine() {
        val said = inLanguage("fa") { runBlocking { getString(Res.string.ping_ms, 143) } }
        assertTrue(said.startsWith("\u2067143 ") && said.endsWith("\u2069"), said.map { it.code }.toString())
    }

    @Test fun anUpdateThatDidNotArriveIsSaidInASentence() {
        inLanguage("en") {
            runBlocking {
                val plain = "The update could not be downloaded and checked. Check the network and try again."
                assertEquals(plain, updateDownloadProblem(UnknownHostException("Unable to resolve host")))
                assertEquals(plain, updateDownloadProblem(UpdateRefused("The download failed with HTTP 404")))
                assertEquals(
                    "Download failed: Not this app.",
                    updateDownloadProblem(UpdateRefused("Not this app.", forPeople = true))
                )
            }
        }
    }

    /** The two windows that ask cannot be opened here: their sources say what they show. */
    @Test fun aCheckThatFailedIsSaidInASentenceAndNotInTheSystemsWords() {
        assertEquals(
            "Could not check for updates. Check the network and try again.",
            inLanguage("en") { runBlocking { getString(Res.string.update_check_failed) } }
        )
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "desktopApp").isDirectory }
        for (path in listOf(
            "desktopApp/src/main/kotlin/main.kt",
            "sharedUI/src/androidMain/kotlin/org/olcbox/app/ui/activities/AndroidMainScreen.kt"
        )) {
            val source = File(root, path).readText()
            assertTrue("Service.check(" in source || "service.check(" in source, path)
            assertFalse(Regex("(updateStatusText|updateMessage) = \\w+\\.message").containsMatchIn(source), path)
        }
    }
}
