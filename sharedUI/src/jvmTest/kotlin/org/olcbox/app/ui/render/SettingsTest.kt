package org.olcbox.app.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.share.SubscriptionShareItem
import org.olcbox.app.ui.components.ApplicationConnectionModeOption
import org.olcbox.app.ui.components.ApplicationSettingsSheet
import org.olcbox.app.ui.components.ApplicationSocksProxySettings
import org.olcbox.app.ui.components.ApplicationUpdateOfferSheet
import org.olcbox.app.ui.features.home.components.LogsSheet
import org.olcbox.app.ui.outsideapps.Load
import org.olcbox.app.ui.outsideapps.OutsideAppsActions
import org.olcbox.app.ui.outsideapps.OutsideAppsContent
import org.olcbox.app.ui.outsideapps.OutsideAppsState
import org.olcbox.app.ui.outsideapps.Program
import org.olcbox.app.ui.theme.AppLook
import org.olcbox.app.ui.theme.AppTheme
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import org.olcbox.app.update.AppUpdateAsset
import org.olcbox.app.update.AppUpdateInfo
import org.olcbox.app.update.AppUpdateSettings
import org.olcbox.app.update.ReleaseChannel
import org.olcbox.app.util.formatDateTime
import org.olcbox.app.vpn.LanHealth
import java.io.File
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The settings: what is on the first page, where a press leads, and how to get back. */
@OptIn(ExperimentalTestApi::class)
class SettingsTest {
    private val original = Locale.getDefault()

    private var input = DirectNavigationEventInput()

    @AfterTest fun restore() = Locale.setDefault(original)

    private class Heard {
        var dismissed = 0
        var replayed = 0
        var installed = 0
        val opened = mutableListOf<String>()
        var subscription by mutableStateOf(SubscriptionSettings())
    }

    private val refreshed = 1_790_000_000_000L

    private val macOptions = listOf(
        ApplicationConnectionModeOption(
            id = "tun", title = "System-wide tunnel", summary = "Every app on this Mac",
            enabled = false, disabledReason = "Install the system-wide tunnel first",
            installSummary = "Not installed. Click to install"
        ),
        ApplicationConnectionModeOption(id = "proxy", title = "Proxy", summary = "Only apps that follow the system proxy")
    )

    @Composable
    private fun Settings(
        heard: Heard,
        options: List<ApplicationConnectionModeOption> = macOptions,
        socks: ApplicationSocksProxySettings? = null
    ) {
        ApplicationSettingsSheet(
            updateSettings = AppUpdateSettings(intervalHours = 24),
            updateStatusText = null,
            updateDownloadProgress = null,
            updateOffer = null,
            subscriptions = listOf(
                SubscriptionShareItem(
                    url = "https://lists.example.org/sub/a", name = "Example list",
                    updateIntervalHours = 1, lastRefreshAtEpochMs = refreshed, locationCount = 3
                )
            ),
            logs = MutableStateFlow(List(30) { "12:00:$it line number $it of the log" }),
            connectionSummary = "Every app on this Mac",
            connectionDetails = emptyList(),
            socksProxySettings = socks,
            connectionModeSummary = "Only apps that follow the system proxy",
            connectionModeOptions = options,
            selectedConnectionModeId = "proxy",
            subscriptionSettings = heard.subscription,
            onSubscriptionSettingsChanged = { heard.subscription = it },
            onTunnelDaemonClick = { heard.installed++ },
            onDismiss = { heard.dismissed++ },
            onSaveLogsClick = {},
            onShareLogsClick = {},
            onUpdateIntervalSelected = {},
            onCheckUpdatesClick = {},
            onDownloadUpdateClick = {},
            onLaterUpdateClick = {},
            onSubscriptionShareClick = {},
            onSubscriptionRefreshClick = {},
            onReplayOnboarding = { heard.replayed++ },
            onOpenUrl = { heard.opened += it }
        )
    }

    private fun onScreen(
        language: String = "en",
        width: Int = 393,
        height: Int = 852,
        content: @Composable () -> Unit,
        test: DesktopComposeUiTest.() -> Unit
    ) {
        Locale.setDefault(Locale.forLanguageTag(language))
        input = DirectNavigationEventInput()
        runDesktopComposeUiTest(width, height) {
            setContent {
                val dispatcher = LocalNavigationEventDispatcherOwner.current!!.navigationEventDispatcher
                remember(dispatcher) { dispatcher.addInput(input) }
                AppTheme { content() }
            }
            waitForIdle()
            test()
        }
    }

    private fun DesktopComposeUiTest.press(text: String) {
        val node = onNode(hasText(text, substring = true) and hasClickAction())
        runCatching { node.performScrollTo() }
        node.performClick()
        mainClock.advanceTimeBy(600)
        waitForIdle()
    }

    private fun DesktopComposeUiTest.says(text: String): Boolean =
        onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /**
     * What Escape, or an iPhone's swipe from the edge, sends the page. The window
     * of the app turns the key into this; the scene of a test has no window.
     */
    private fun DesktopComposeUiTest.back() {
        runOnIdle { input.backCompleted() }
        mainClock.advanceTimeBy(600)
        waitForIdle()
    }

    private fun DesktopComposeUiTest.picture(name: String) {
        val dir = renderDir() ?: return
        val bitmap = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File(dir, "settings-$name.png").writeBytes(bitmap.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test fun theFirstPageIsGroupedByWhatAPersonLooksFor() {
        val heard = Heard()
        onScreen(height = 1500, content = { Settings(heard) }) {
            listOf(
                "GENERAL", "Connect on launch", "Check servers on launch", "Smart connect", "Application updates", "Every day",
                "CONNECTION", "Connection mode", "Routing", "More connection settings",
                "SERVER LISTS", "My server lists", "List updates",
                "HELP", "Guide", "Log", "Help and feedback", "Privacy policy", "Source code", "Show the welcome screen"
            ).forEach { assertTrue(says(it) || says(it.lowercase().replaceFirstChar(Char::uppercase)), "no $it") }
            picture("hub")
            press("Connect on launch")
            assertTrue(heard.subscription.connectOnLaunch)
        }
    }

    @Test fun theThemeRowOffersThreeLooksAndTakesOneAtOnce() {
        val heard = Heard()
        inLook(Look.Dark) {
            onScreen(height = 1500, content = { Settings(heard) }) {
                press("Theme")
                listOf("Dark", "Light", "Like the system").forEach { assertTrue(says(it), "no $it") }
                press("Light")
                assertEquals(Look.Light, AppLook.choice)
                assertTrue(says("Light") && !says("Like the system"), "the list closed and the row says what is chosen")
            }
        }
    }

    @Test fun backGoesUpOnePageAndThenCloses() {
        val heard = Heard()
        onScreen(content = { Settings(heard) }) {
            press("More connection settings")
            assertTrue(!says("Connect on launch"))
            picture("more")
            back()
            assertTrue(says("Connect on launch"), "one step back comes back to the first page")
            assertEquals(0, heard.dismissed)
            back()
            assertEquals(1, heard.dismissed)
        }
    }

    @Test fun theMacsTunnelCardInstallsTheHelper() {
        val heard = Heard()
        onScreen(content = { Settings(heard) }) {
            press("Connection mode")
            picture("mode-mac")
            press("Not installed. Click to install")
            assertEquals(1, heard.installed)
        }
    }

    @Test fun oneWayToCarryTrafficIsNoPageToOpen() {
        onScreen(content = { Settings(Heard(), options = emptyList()) }) {
            assertTrue(says("Connection mode"))
            onNode(hasText("Connection mode") and hasClickAction()).assertDoesNotExist()
        }
    }

    @Test fun helpOpensThePagesInTheAppsLanguage() {
        val site = "https://ghostlane-project.github.io"
        val english = Heard()
        onScreen(content = { Settings(english) }) {
            press("Guide")
            press("Help and feedback")
            press("Privacy policy")
            press("Source code")
            press("Show the welcome screen")
        }
        val repository = "https://github.com/ghostlane-project/ghostlane"
        assertEquals(listOf("$site/", "$repository/blob/main/docs/support.md", "$repository/blob/main/docs/privacy.md", repository), english.opened)
        assertEquals(1, english.replayed)
        val russian = Heard()
        onScreen(language = "ru", content = { Settings(russian) }) {
            press("Руководство")
            press("Помощь и обратная связь")
        }
        assertEquals(listOf("$site/ru/", "$repository/blob/main/docs/support.ru.md"), russian.opened)
        val persian = Heard()
        onScreen(language = "fa", content = { Settings(persian) }) { press("راهنمای کامل") }
        assertEquals(listOf("$site/fa/"), persian.opened)
    }

    @Test fun aListSaysWhenItWasRefreshedInTheDevicesOwnTime() {
        onScreen(content = { Settings(Heard()) }) {
            press("My server lists")
            assertTrue(says(formatDateTime(refreshed)))
            assertTrue(says("Every hour"))
            picture("my-lists")
        }
    }

    @Test fun theUpdateIntervalIsChosenFromAList() {
        val heard = Heard()
        onScreen(content = { Settings(heard) }) {
            press("List updates")
            picture("list-updates")
            press("Update interval")
            picture("list-updates-menu")
            press("Every week")
            assertEquals(168, heard.subscription.updateIntervalHours)
        }
    }

    @Test fun theLogPageIsTheLogSheetsContent() {
        onScreen(content = { Settings(Heard()) }) {
            press("Save it or send it")
            listOf("Detailed debug logs", "SAVE", "SHARE").forEach { assertTrue(says(it), "no $it") }
            picture("log")
        }
    }

    @Test fun theLogPageFitsALowWindow() {
        onScreen(language = "ru", width = 844, height = 390, content = { Settings(Heard()) }) {
            press("Сохраните или отправьте")
            assertTrue(says("СОХРАНИТЬ"))
            picture("log-low")
        }
    }

    @Test fun lanSharingIsASwitchAndItsHealthIsSaidInTheAppsLanguage() {
        val socks = ApplicationSocksProxySettings(
            lanSharingSupported = true, shareOnLan = true, lanAddresses = listOf("192.0.2.7"),
            lanAddress = "192.0.2.7", lanHealth = LanHealth.Healthy("DE")
        )
        onScreen(language = "ru", content = { Settings(Heard(), socks = socks) }) {
            press("Другие настройки подключения")
            press("SOCKS5")
            assertTrue(says("Работает · DE"))
            picture("lan")
        }
    }

    @Test fun whatTheLogsSheetsButtonsSaidIsSaidInTheSheet() {
        onScreen(content = {
            LogsSheet(
                logs = listOf("one line"), verboseDebugLogs = false, onVerboseDebugLogsChanged = {},
                chromeDtls = false, onChromeDtlsChanged = {},
                onSaveClick = {}, onShareClick = {}, onDismiss = {}, result = "Logs saved"
            )
        }) {
            assertTrue(says("Logs saved"))
            picture("log-sheet")
        }
    }

    @Test fun theOfferNamesTheVersionAndSaysWhyADownloadDidNotHappen() {
        val info = AppUpdateInfo(
            channel = ReleaseChannel.Nightly, version = "1.0.600", htmlUrl = "https://example.org/r",
            publishedAt = "2026-10-12T10:00:00Z",
            asset = AppUpdateAsset(name = "Ghostlane-1.0.600.dmg", downloadUrl = "https://example.org/g.dmg", sizeBytes = 84_000_000L),
            isUpdateAvailable = true
        )
        onScreen(content = {
            ApplicationUpdateOfferSheet(info = info, downloadProgress = null, onLater = {}, onDownload = {}, problem = "Download failed: no network")
        }) {
            assertTrue(says("Version 1.0.600"))
            assertTrue(says("Download failed: no network"))
            assertTrue(!says("Nightly"))
            picture("update-offer")
        }
    }

    @Test fun whileSearchingTheCountIsOfWhatIsShown() {
        onScreen(content = {
            OutsideAppsContent(
                OutsideAppsState(
                    running = Load.Ready(List(3) { Program("C:\\Programs\\p$it.exe", "Program $it") }),
                    installed = Load.Ready(emptyList()),
                    query = "nothing of the kind"
                ),
                OutsideAppsActions({}, {}, {}, { _, _ -> }, {}, {}, {}),
                iconFor = { null }
            )
        }) {
            assertTrue(says("No program matches"))
            assertTrue(!says("3"), "the heading still counts the programs the search hid")
        }
    }

    @Test fun aSmallPhoneWithLargeTextReachesTheLastRow() {
        val heard = Heard()
        onScreen(language = "ru", width = 360, height = 640, content = {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) { Settings(heard) }
        }) {
            picture("hub-small")
            press("Показать экран приветствия")
            assertEquals(1, heard.replayed)
            picture("hub-small-end")
        }
    }
}
