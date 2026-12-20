package org.olcbox.app.ui.render

import androidx.compose.ui.test.ExperimentalTestApi
import org.olcbox.app.ui.outsideapps.Load
import org.olcbox.app.ui.outsideapps.OutsideAppsActions
import org.olcbox.app.ui.outsideapps.OutsideAppsContent
import org.olcbox.app.ui.outsideapps.OutsideAppsState
import org.olcbox.app.ui.outsideapps.OutsideNotice
import org.olcbox.app.ui.outsideapps.Program
import org.olcbox.app.vpn.OutsideApp
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "Apps outside the VPN" on a desktop window and on a narrow one, in each of its states: nothing
 * of it may be cut, out of reach, or too faint to read. Pictures are written when
 * `OLCBOX_RENDER_DIR` names a directory.
 */
@OptIn(ExperimentalTestApi::class)
class OutsideAppsRenderTest {
    private val shapes = listOf(
        Phone("window", 900, 700, 1f, "en"),
        Phone("window", 560, 640, 1f, "ru"),
        Phone("narrow", 360, 640, 1.3f, "en"),
        Phone("window", 900, 700, 1f, "fa"),
        Phone("window", 900, 700, 1f, "zh"),
    )

    private val noActions = OutsideAppsActions({}, {}, {}, { _, _ -> }, {}, {}, {})
    private val noIcons: suspend (String) -> androidx.compose.ui.graphics.ImageBitmap? = { null }

    private val running = listOf(
        Program("C:\\Program Files\\Mozilla Firefox\\firefox.exe", "Firefox"),
        Program("C:\\Users\\someone\\AppData\\Local\\Programs\\Some Long Company Name\\Some Long Product Name\\bin\\x64\\product.exe", "Some Long Product Name Studio Edition"),
        Program("C:\\Tools\\qbittorrent.exe", "qBittorrent")
    )
    private val installed = listOf(
        Program("D:\\Games\\Steam\\steam.exe", "Steam"),
        Program("C:\\Program Files\\Telegram Desktop\\Telegram.exe", "Telegram")
    )
    private val chosen = listOf(
        OutsideApp("C:\\Tools\\qbittorrent.exe", label = "qBittorrent"),
        OutsideApp("D:\\Games\\", folder = true, label = "Games"),
        OutsideApp("C:\\Old\\gone.exe", enabled = false)
    )

    private val states: Map<String, OutsideAppsState> = mapOf(
        "empty-loading" to OutsideAppsState(),
        "empty-ready" to OutsideAppsState(running = Load.Ready(running), installed = Load.Ready(installed)),
        "chosen" to OutsideAppsState(
            chosen = chosen, running = Load.Ready(running), installed = Load.Ready(installed),
            missing = setOf("c:\\old\\gone.exe"), connected = true, changed = true
        ),
        "searching" to OutsideAppsState(chosen = chosen, running = Load.Ready(running), installed = Load.Ready(installed), query = "tele"),
        "nothing-found" to OutsideAppsState(running = Load.Ready(running), installed = Load.Ready(installed), query = "zzzz"),
        "failed" to OutsideAppsState(running = Load.Failed, installed = Load.Failed),
        "proxy" to OutsideAppsState(chosen = chosen, running = Load.Ready(running), installed = Load.Ready(installed), tunnelMode = false),
        "module" to OutsideAppsState(chosen = chosen, running = Load.Ready(running), installed = Load.Ready(installed), moduleLine = true),
        "notice" to OutsideAppsState(running = Load.Ready(running), installed = Load.Ready(installed), notice = OutsideNotice.NotAProgram),
    )

    @Test fun everyStateFitsEveryShape() {
        for ((name, state) in states) for (phone in shapes) {
            val problems = measuredOn(phone, { OutsideAppsContent(state, noActions, noIcons) }) {
                val cut = laidTexts().filter { it.cut && it.text.isNotBlank() }.map { "cut: ${it.text}" }
                cut + outOfReach(phone).map { "out of reach: $it" } + faintTexts().map { "faint: $it" }
            }
            assertEquals(emptyList(), problems, "$name on ${phone.label}")
        }
    }

    @Test fun theTitleAndTheWayBackAreThere() {
        val texts = measuredOn(shapes.first(), { OutsideAppsContent(states.getValue("chosen"), noActions, noIcons) }) {
            laidTexts().map { it.text }
        }
        assertTrue(texts.any { it.contains("outside the VPN", ignoreCase = true) }, texts.toString())
        assertTrue(texts.any { it == "qBittorrent" }, texts.toString())
    }

    @Test fun theSubtitleAgreesWithTheChosenListBelowIt() {
        fun texts(state: OutsideAppsState) =
            // The header sets its subtitle in capitals with tied spaces.
            measuredOn(shapes.first(), { OutsideAppsContent(state, noActions, noIcons) }) {
                laidTexts().map { it.text.replace(Regex("[\\s\u00A0\u202F\u2007]+"), " ").lowercase() }
            }
        // Two of three on: the title line says so, and the list's own title says 3.
        val mixed = texts(states.getValue("chosen"))
        assertTrue(mixed.any { it == "2 of 3 on" }, mixed.toString())
        assertTrue(mixed.none { it == "2 programs" }, mixed.toString())
        // All on: just the count.
        val allOn = texts(OutsideAppsState(chosen = chosen.map { it.copy(enabled = true) }))
        assertTrue(allOn.any { it == "3 programs" }, allOn.toString())
    }

    @Test fun picturesWhenAsked() {
        val dir = renderDir() ?: return
        for ((name, state) in states) for (phone in shapes) {
            File(dir, "outside-apps-$name-${phone.label}.png").writeBytes(
                renderPng(phone) { OutsideAppsContent(state, noActions, noIcons) }
            )
        }
    }
}
