package org.olcbox.app.desktop

import org.olcbox.app.vpn.VpnStatus
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * What the desktop app does about being on the screen or not: the close button,
 * the tray's menu, and what it says while nobody is looking. Rules only, so that
 * each can be tested without a desktop.
 */

/** Which desktop this is, for the module that has the program's `main`. */
val desktopIsLinux: Boolean get() = DesktopPaths.os == DesktopOs.Linux
val desktopIsMac: Boolean get() = DesktopPaths.os == DesktopOs.MacOS
val desktopIsWindows: Boolean get() = DesktopPaths.os == DesktopOs.Windows

/** What the window's close button does. */
enum class CloseChoice {
    /** Into the tray, where the app goes on. */
    Hide,

    /** No tray to go into and a VPN that would drop: ask first. */
    Ask,
    Quit
}

fun closeChoice(trayPresent: Boolean, vpnUpOrComing: Boolean): CloseChoice = when {
    trayPresent -> CloseChoice.Hide
    vpnUpOrComing -> CloseChoice.Ask
    else -> CloseChoice.Quit
}

/**
 * Notices a VPN that ended against the person's will: one that was up and then
 * failed. A stop of their own ends in Disconnected, and a reconnect is said
 * nothing of unless it ends in a failure.
 */
class DropWatch {
    private var wasUp = false

    /** The failure to tell of, when [status] is the end of a session that was up. */
    fun seen(status: VpnStatus): String? = when (status) {
        VpnStatus.Connected -> {
            wasUp = true
            null
        }
        VpnStatus.Disconnected -> {
            wasUp = false
            null
        }
        is VpnStatus.Error -> status.message.takeIf { wasUp }.also { wasUp = false }
        VpnStatus.Connecting, VpnStatus.Reconnecting, VpnStatus.Stopping -> null
    }
}

/** Something said once in the life of an install: true the first time, and never again. */
class SaidOnce(private val file: Path) {
    fun firstTime(): Boolean = try {
        Files.createDirectories(file.parent)
        Files.createFile(file)
        true
    } catch (_: FileAlreadyExistsException) {
        false
    } catch (_: Exception) {
        // Nowhere to remember it: better never than at every close.
        false
    }

    companion object {
        fun keepsRunning(): SaidOnce = SaidOnce(DesktopPaths.appDataDir().resolve("tray_hint_said"))
    }
}

/** The ids of the tray menu's rows that can be pressed, and of the line that only says. */
object TrayRow {
    const val STATE = 1
    const val OPEN = 3
    const val TOGGLE = 4
    const val SETTINGS = 5
    const val QUIT = 7
    private const val FIRST_LINE = 2
    private const val SECOND_LINE = 6

    /**
     * The tray's menu on every desktop: what is going on, then Open, Connect or
     * Disconnect, Settings and Quit. [toggle] is the word for what a press
     * would do now.
     */
    fun menu(
        state: String,
        open: String,
        toggle: String,
        toggleEnabled: Boolean,
        settings: String,
        quit: String
    ): List<TrayMenuRow> = listOf(
        TrayMenuRow(STATE, state, enabled = false),
        TrayMenuRow(FIRST_LINE, separator = true),
        TrayMenuRow(OPEN, open),
        TrayMenuRow(TOGGLE, toggle, enabled = toggleEnabled),
        TrayMenuRow(SETTINGS, settings),
        TrayMenuRow(SECOND_LINE, separator = true),
        TrayMenuRow(QUIT, quit)
    )

    private const val NAME_LIMIT = 40

    /**
     * A server's name as a menu line takes it: one line, not too long, and on
     * Windows without flags, which its menus show as two letters.
     */
    fun serverName(name: String?, os: String = System.getProperty("os.name")): String? {
        var text = name ?: return null
        if (os.lowercase(Locale.ROOT).startsWith("windows")) text = withoutFlags(text)
        text = text.replace(Regex("\\s+"), " ").trim()
        if (text.length > NAME_LIMIT) {
            // Not between the two halves of one character.
            val cut = if (text[NAME_LIMIT - 2].isHighSurrogate()) NAME_LIMIT - 2 else NAME_LIMIT - 1
            text = text.substring(0, cut).trimEnd() + "\u2026"
        }
        return text.ifBlank { null }
    }

    /** Without the regional indicator letters a flag is made of. */
    private fun withoutFlags(text: String): String = buildString {
        text.codePoints().filter { it !in 0x1F1E6..0x1F1FF }.forEach { appendCodePoint(it) }
    }
}

/** How long a passing notice stays: long enough to read, and a failure long enough to act on. */
fun noticeMillis(text: String, isError: Boolean): Long =
    if (isError) 10_000L else maxOf(4_000L, text.length * 60L)
