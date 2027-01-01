package org.olcbox.app.ui

import kotlinx.coroutines.runBlocking
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.blocked_no_location
import multiplatform_app.sharedui.generated.resources.flows_title
import multiplatform_app.sharedui.generated.resources.rules_what_goes_where
import multiplatform_app.sharedui.generated.resources.blocked_no_server_picked
import multiplatform_app.sharedui.generated.resources.kill_switch_note
import multiplatform_app.sharedui.generated.resources.kill_switch_note_ios
import multiplatform_app.sharedui.generated.resources.kill_switch_note_mac
import multiplatform_app.sharedui.generated.resources.locations_count
import multiplatform_app.sharedui.generated.resources.routing_bypass_russia_note
import multiplatform_app.sharedui.generated.resources.settings_title
import multiplatform_app.sharedui.generated.resources.vpn_disclosure_body
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import multiplatform_app.sharedui.generated.resources.allStringResources
import org.olcbox.app.data.model.DeviceRefusal
import org.olcbox.app.data.repository.DEVICE_LIMIT_REACHED_MESSAGE
import org.olcbox.app.data.repository.DEVICE_BLOCKED_MESSAGE
import org.olcbox.app.data.repository.DEVICE_NOT_SUPPORTED_MESSAGE
import org.olcbox.app.data.repository.SubscriptionRefreshError
import org.olcbox.app.data.repository.SubscriptionRefreshFailure
import org.olcbox.app.data.repository.SubscriptionRefreshReport
import org.olcbox.app.desktop.DESKTOP_MODE_TEXTS
import org.olcbox.app.ui.components.DISCLOSURE_BODY
import org.olcbox.app.vpn.TunnelHold
import org.olcbox.app.ui.components.kit.BoardWords
import org.olcbox.app.ui.features.home.NOTICES
import org.olcbox.app.ui.features.home.StatusWords
import org.olcbox.app.ui.features.home.TransportMismatch
import org.olcbox.app.ui.features.home.localizedBulkMessage
import org.olcbox.app.ui.features.home.localizedSingleMessage
import org.olcbox.app.ui.features.home.localizedText
import org.olcbox.app.ui.features.home.components.ListWords
import org.olcbox.app.ui.components.disclosureBlocks
import java.io.File
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The strings the UI reads from resources: that they come out as written (an
 * escaped apostrophe is an apostrophe), in Russian on a Russian system with
 * Russian plural forms, and that no English string lacks its Russian one.
 */
class LocalizationTest {
    private val original = Locale.getDefault()

    @AfterTest fun restore() = Locale.setDefault(original)

    private fun <T> inLocale(tag: String, block: suspend () -> T): T {
        Locale.setDefault(Locale.forLanguageTag(tag))
        return runBlocking { block() }
    }

    @Test fun englishComesOutAsWritten() {
        assertEquals("Settings", inLocale("en") { getString(Res.string.settings_title) })
        val note = inLocale("en") { getString(Res.string.routing_bypass_russia_note) }
        assertTrue(note.contains("v2fly's category-ru"), note)
        assertFalse(note.contains("\\"), note)
    }

    @Test fun theCardsRowAndThePageItOpensHaveOneName() {
        for (tag in listOf("en", "ru", "fa", "zh")) {
            assertEquals(
                inLocale(tag) { getString(Res.string.rules_what_goes_where) },
                inLocale(tag) { getString(Res.string.flows_title) },
                tag
            )
        }
    }

    @Test fun russianOnARussianSystem() {
        assertEquals("Настройки", inLocale("ru") { getString(Res.string.settings_title) })
    }

    @Test fun russianPluralFormsAreRussian() {
        val forms = inLocale("ru") {
            listOf(1, 2, 5, 11, 21, 22).map { getPluralString(Res.plurals.locations_count, it, it) }
        }
        assertEquals(listOf("1 сервер", "2 сервера", "5 серверов", "11 серверов", "21 сервер", "22 сервера"), forms)
    }

    // The notice Play requires is tested as DISCLOSURE_BODY and the sheet shows the
    // resource, so the English resource is that text, character for character.
    @Test fun theDisclosureShownIsTheOneTested() {
        assertEquals(DISCLOSURE_BODY, inLocale("en") { getString(Res.string.vpn_disclosure_body) })
    }

    // Every translation of the notice keeps every section and paragraph of a required
    // notice, and none of the words the English one may not use (see DisclosureBlocksTest):
    // a platform, or "subscription" in that language.
    @Test fun everyDisclosureKeepsEverySectionAndSellsNothing() {
        fun shape(body: String) = disclosureBlocks(body).map { (it.heading != null) to it.paragraphs.size }
        for ((tag, subscription) in listOf("ru" to "подписк", "zh" to "订阅", "fa" to "اشتراک")) {
            val body = inLocale(tag) { getString(Res.string.vpn_disclosure_body) }
            assertEquals(shape(DISCLOSURE_BODY), shape(body), tag)
            listOf("android", "ios", "iphone", "ipad", subscription).forEach { word ->
                assertFalse(word in body.lowercase(), "the $tag disclosure must not say \"$word\"")
            }
        }
    }

    // Every language says what a list's provider is told, as the privacy policy
    // does, and none still says that nothing identifying is sent.
    @Test fun everyDisclosureSaysWhatAListsProviderIsTold() {
        val oldClaims = mapOf(
            "en" to "anything identifying you",
            "ru" to "Ничего не собирается",
            "fa" to "هیچ چیزی جمع‌آوری نمی‌شود",
            "zh" to "不收集任何信息"
        )
        for ((tag, old) in oldClaims) {
            val body = inLocale(tag) { getString(Res.string.vpn_disclosure_body) }
            assertFalse(old in body, "the $tag disclosure still says nothing identifying is sent")
            assertTrue("olcRTC" in body, "the $tag disclosure does not say who else is told the identifier")
        }
    }

    // The Android service's notification says why it holds a tunnel by the
    // reason's English text, which is the key of its translation there: each
    // text is its resource's English, and the pick is said in every language.
    @Test fun aHoldsNotificationTextIsItsResource() {
        assertEquals("Add a server first", inLocale("en") { getString(Res.string.blocked_no_location) })
        assertEquals("Pick a server", inLocale("en") { getString(Res.string.blocked_no_server_picked) })
        assertEquals("Выберите сервер", inLocale("ru") { getString(Res.string.blocked_no_server_picked) })
    }

    @Test fun chineseAndPersianOnTheirSystems() {
        assertEquals("设置", inLocale("zh-CN") { getString(Res.string.settings_title) })
        assertEquals("设置", inLocale("zh-TW") { getString(Res.string.settings_title) })
        assertEquals("تنظیمات", inLocale("fa") { getString(Res.string.settings_title) })
        assertEquals("5 台服务器", inLocale("zh") { getPluralString(Res.plurals.locations_count, 5, 5) })
        assertEquals("1 سرور", inLocale("fa") { getPluralString(Res.plurals.locations_count, 1, 1) })
    }

    // The pure helpers are tested with their English defaults and the screens show
    // the resources: each default is its English resource, word for word.
    @Test fun theHelpersEnglishDefaultsAreTheEnglishResources() {
        val board = BoardWords()
        val list = ListWords()
        val status = StatusWords()
        val defaults = mapOf(
            "wire_unknown" to board.wireUnknown,
            "wire_olcrtc" to board.wireOlcrtc,
            "wire_hysteria2" to board.wireHysteria2,
            "wire_xhttp" to board.wireXhttp,
            "wire_grpc" to board.wireGrpc,
            "wire_reality" to board.wireReality,
            "wire_https" to board.wireHttps,
            "wire_stream" to board.wireStream,
            "wire_stream_no_handshake" to board.wireStreamNoHandshake,
            "wire_open" to board.wireOpen,
            "ping_ms" to board.pingMs,
            "no_ping" to board.noPing,
            "seats_full" to board.seatsFull,
            "seats_free" to board.seatsFree,
            "onboarding_add_list_caps" to board.addServerList,
            "action_pick_server_caps" to board.pickServer,
            "action_cancel_caps" to board.cancel,
            "action_disconnect_caps" to board.disconnect,
            "action_room_full_caps" to board.roomFull,
            "action_connect_via_caps" to board.connectVia,
            "action_connect_caps" to board.connect,
            "action_connect_lowest_caps" to board.connectLowest,
            "board_rooms" to board.rooms,
            "board_servers" to board.servers,
            "sort_as_served_caps" to board.sortAsServed,
            "sort_ping_caps" to board.sortPing,
            "sort_az_caps" to board.sortAlphabetical,
            "sub_server_list" to list.serverList,
            "list_encrypted" to list.encryptedList,
            "quota_used" to list.used,
            "quota_available" to list.available,
            "list_expires" to list.expires,
            "list_updated" to list.updated,
            "age_now" to list.now,
            "age_minutes" to list.minutes,
            "age_hours" to list.hours,
            "age_days" to list.days,
            "status_connected" to status.connected,
            "status_connecting" to status.connecting,
            "status_no_server_list" to status.noServerList,
            "status_not_connected" to status.notConnected,
            "status_add_list_to_start" to status.addServerListToStart,
            "status_pick_server" to status.pickServer,
            "status_room_full" to status.roomFull,
            "mismatch_caption_caps" to TransportMismatch.CAPTION,
            "mismatch_explanation" to TransportMismatch.EXPLANATION
        )
        val english = inLocale("en") { defaults.keys.associateWith { getString(Res.allStringResources.getValue(it)) } }
        assertEquals(defaults, english)
    }

    // The olcRTC failures are compared as English sentences and shown translated: each
    // one's English resource is the sentence itself, so English reads as it did.
    @Test fun eachClassifiedFailureIsItsOwnEnglishResource() {
        val english = inLocale("en") { NOTICES.mapValues { getString(it.value) } }
        assertEquals(NOTICES.keys.associateWith { it }, english)
    }

    // The note under the kill switch says what the switch costs, and the cost
    // is each platform's own. Both leave the local network reachable. A Mac's
    // block needs no password to take away and Linux's does, so a Mac that
    // showed the Linux note would be telling its user what is not so.
    @Test fun aMacsKillSwitchSaysWhatAMacsDoes() {
        val note = org.olcbox.app.ui.components.killSwitchNote("macos")
        assertEquals(Res.string.kill_switch_note_mac, note)
        assertEquals(Res.string.kill_switch_note_ios, org.olcbox.app.ui.components.killSwitchNote("ios"))
        assertEquals(Res.string.kill_switch_note, org.olcbox.app.ui.components.killSwitchNote("linux"))
        val english = inLocale("en") { getString(note) }
        assertFalse("password" in english, english)
        assertTrue("the local network stays reachable" in english, english)
        assertTrue("at once" in english, english)
        val russian = inLocale("ru") { getString(note) }
        assertFalse("парол" in russian, russian)
        assertTrue("локальная сеть остаётся доступной" in russian, russian)
    }

    // Linux's block holds what root runs and passes the local network, as its own rules do.
    @Test fun theLinuxKillSwitchSaysWhatLinuxDoes() {
        for ((language, words) in mapOf(
            "en" to Triple("the local network stays reachable", "administrator password", "root"),
            "ru" to Triple("локальная сеть остаётся доступной", "пароль администратора", "root"),
        )) {
            val note = inLocale(language) { getString(Res.string.kill_switch_note) }
            assertTrue(words.first in note, note)
            assertTrue(words.second in note, note)
            assertFalse(words.third in note, note)
        }
    }

    // The desktop's mode texts are English in the preference and translated on screen:
    // each one's English resource is the text itself.
    // The line under "System-wide tunnel" on a Mac says what state the tunnel's
    // helper is in. It was English in every language: "Installed", in a
    // settings page otherwise in Russian.
    @Test fun everyStateOfTheMacsTunnelHelperIsSaidInTheUsersLanguage() {
        val states = org.olcbox.app.vpn.desktop.MacOsTunnelDaemon.Registration.entries
        val lines = states.mapNotNull { org.olcbox.app.vpn.desktop.MacOsTunnelDaemon.summaryOf(it) }
        assertEquals(4, lines.size, "a state of the helper with nothing to say: $lines")
        assertEquals(emptyList(), lines.filter { it !in DESKTOP_MODE_TEXTS }, "said in English only")
        val russian = inLocale("ru") { lines.map { getString(DESKTOP_MODE_TEXTS.getValue(it)) } }
        assertEquals(emptyList(), russian.filter { it in lines }, "not translated into Russian")
        assertTrue("Установлен" in russian, russian.toString())
    }

    @Test fun eachDesktopModeTextIsItsOwnEnglishResource() {
        val english = inLocale("en") { DESKTOP_MODE_TEXTS.mapValues { getString(it.value) } }
        assertEquals(DESKTOP_MODE_TEXTS.keys.associateWith { it }, english)
    }

    // The refresh outcomes the screens show say, in English, what the report says.
    @Test fun theLocalizedRefreshMessagesAreTheReportsOwnEnglish() {
        fun failure(error: SubscriptionRefreshError, code: Int? = null) = SubscriptionRefreshFailure("https://x", error, code)
        val reports = listOf(
            SubscriptionRefreshReport(),
            SubscriptionRefreshReport(updatedCount = 2),
            SubscriptionRefreshReport(failures = listOf(failure(SubscriptionRefreshError.Rejected, 403))),
            SubscriptionRefreshReport(failures = listOf(failure(SubscriptionRefreshError.ServerError), failure(SubscriptionRefreshError.Unreachable))),
            SubscriptionRefreshReport(updatedCount = 1, failures = listOf(failure(SubscriptionRefreshError.Empty))),
            // A refusal in the provider's words, and with none of them: ours.
            SubscriptionRefreshReport(failures = listOf(failure(SubscriptionRefreshError.DeviceRefused("Your provider: this link is already in use on its 1 device. Ask your provider to free one.")))),
            SubscriptionRefreshReport(updatedCount = 1, failures = listOf(failure(SubscriptionRefreshError.DeviceRefused("")))),
            SubscriptionRefreshReport(failures = listOf(failure(SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.NotSupported)))),
            SubscriptionRefreshReport(failures = listOf(failure(SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.Blocked)))),
            SubscriptionRefreshReport(failures = listOf(failure(SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.Ended)))),
            SubscriptionRefreshReport(failures = listOf(failure(SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.TrafficUsed)))),
            SubscriptionRefreshReport(failures = listOf(failure(SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.Paused)))),
            SubscriptionRefreshReport(failures = listOf(failure(SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.Paused, 4_102_444_800_000)))),
            SubscriptionRefreshReport(failures = listOf(failure(SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.Suspended))))
        )
        inLocale("en") {
            reports.forEach { report ->
                assertEquals(report.singleMessage(), report.localizedSingleMessage())
                assertEquals(report.bulkMessage(), report.localizedBulkMessage())
            }
        }
    }

    // A refusal the provider gave no words to is said in ours for its kind, in
    // the user's language; the provider's own words are shown as they came.
    @Test fun aRefusalWithoutTheProvidersWordsIsSaidInTheUsersLanguage() {
        val limit = SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.LimitReached)
        val unread = SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.NotSupported)
        val blocked = SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.Blocked)
        assertEquals(DEVICE_LIMIT_REACHED_MESSAGE, inLocale("en") { limit.localizedText() })
        assertEquals(DEVICE_NOT_SUPPORTED_MESSAGE, inLocale("en") { unread.localizedText() })
        assertEquals(DEVICE_BLOCKED_MESSAGE, inLocale("en") { blocked.localizedText() })
        assertEquals("Провайдер заблокировал это устройство. Обратитесь к провайдеру.", inLocale("ru") { blocked.localizedText() })
        assertEquals("В этом списке нет места для этого устройства. Обратитесь к провайдеру.", inLocale("ru") { limit.localizedText() })
        assertEquals(
            "Провайдер не смог прочитать идентификатор этого устройства. Обновите список; если не поможет, обратитесь к провайдеру.",
            inLocale("ru") { unread.localizedText() }
        )
        assertEquals("Ваш провайдер: лимит устройств", inLocale("ru") { SubscriptionRefreshError.DeviceRefused("Ваш провайдер: лимит устройств").localizedText() })
    }

    // A string added in English only would show English inside a translated screen.
    @Test fun everyEnglishStringHasEveryTranslation() {
        fun keys(path: String): Set<String> =
            Regex("""<(?:string|plurals) name="([^"]+)"""").findAll(File(path).readText()).map { it.groupValues[1] }.toSet()
        val english = keys("src/commonMain/composeResources/values/strings.xml")
        for (tag in listOf("ru", "zh", "fa")) {
            val translated = keys("src/commonMain/composeResources/values-$tag/strings.xml")
            assertEquals(emptySet(), english - translated, "missing in values-$tag")
            assertEquals(emptySet(), translated - english, "only in values-$tag")
        }
    }
}
