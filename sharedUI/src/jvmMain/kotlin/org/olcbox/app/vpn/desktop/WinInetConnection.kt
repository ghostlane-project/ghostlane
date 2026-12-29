package org.olcbox.app.vpn.desktop

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.nio.file.Path

/** How the connection finds its proxy: the PROXY_TYPE flags and the script's address. */
internal data class ConnectionOptions(val flags: Int, val script: String?)

/** The settings of the machine's own connection (not of a dial-up one), as `InternetSetOption` holds them. */
internal interface WinInetConnection {
    fun read(): ConnectionOptions?

    /** Throws when the system refuses. */
    fun write(options: ConnectionOptions)
}

/** INTERNET_OPTION_PER_CONNECTION_OPTION through WinINET. 64-bit layouts, x64 and arm64 alike. */
internal class SystemWinInet private constructor() : WinInetConnection {
    private interface Wininet : StdCallLibrary {
        fun InternetSetOptionW(handle: Pointer?, option: Int, buffer: Pointer?, length: Int): Boolean
        fun InternetQueryOptionW(handle: Pointer?, option: Int, buffer: Pointer, length: IntByReference): Boolean
    }

    private interface Kernel32 : StdCallLibrary {
        fun GlobalFree(memory: Pointer): Pointer?
    }

    private val wininet = Native.load("${WindowsSystem.system32}\\wininet.dll", Wininet::class.java)
    private val kernel = Native.load("kernel32", Kernel32::class.java)

    /**
     * INTERNET_PER_CONN_OPTION_LIST over two INTERNET_PER_CONN_OPTION: each
     * option is its number, padding, and an eight byte value.
     */
    private fun list(options: Memory): Memory = Memory(32).also {
        it.clear()
        it.setInt(0, 32)
        it.setInt(16, 2)
        it.setPointer(24, options)
    }

    private fun options(first: Int): Memory = Memory(32).also {
        it.clear()
        it.setInt(0, first)
        it.setInt(16, AUTOCONFIG_URL)
    }

    override fun read(): ConnectionOptions? {
        // FLAGS_UI answers as the dialog shows them; FLAGS where the system does not know it.
        for (flags in listOf(FLAGS_UI, FLAGS)) {
            val options = options(flags)
            val list = list(options)
            if (!wininet.InternetQueryOptionW(null, PER_CONNECTION, list, IntByReference(32))) continue
            val script = options.getPointer(24)
            val text = script?.getWideString(0)
            if (script != null) kernel.GlobalFree(script)
            return ConnectionOptions(options.getInt(8), text?.takeIf { it.isNotEmpty() })
        }
        return null
    }

    override fun write(options: ConnectionOptions) {
        val values = options(FLAGS)
        values.setInt(8, options.flags)
        val script = options.script.orEmpty()
        val text = Memory((script.length + 1L) * 2)
        text.setWideString(0, script)
        values.setPointer(24, text)
        check(wininet.InternetSetOptionW(null, PER_CONNECTION, list(values), 32)) {
            "Windows did not take the connection's proxy settings (error ${Native.getLastError()})"
        }
        wininet.InternetSetOptionW(null, SETTINGS_CHANGED, null, 0)
        wininet.InternetSetOptionW(null, REFRESH, null, 0)
    }

    companion object {
        private const val PER_CONNECTION = 75
        private const val SETTINGS_CHANGED = 39
        private const val REFRESH = 37
        private const val FLAGS = 1
        private const val AUTOCONFIG_URL = 4
        private const val FLAGS_UI = 10

        fun here(): WinInetConnection? =
            if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) null
            else runCatching { SystemWinInet() }.getOrNull()
    }
}

/**
 * A program of the system's own that waits for this app to end and then runs
 * the commands that put the person's proxy settings back, if the app has not
 * done it itself (its journal is still there). Nothing of it is left once the
 * app restores by itself.
 */
internal object ProxyWatcher {
    fun script(pid: Long, restore: List<List<String>>, journal: Path, system: String = WindowsSystem.system32): String =
        buildString {
            appendLine("Wait-Process -Id $pid -ErrorAction SilentlyContinue")
            appendLine("if (Test-Path -LiteralPath ${journal.toAbsolutePath().toString().powershellString()}) {")
            for (command in restore) {
                val program = WindowsSystem.program(command.first(), system).powershellString()
                appendLine("  & $program " + command.drop(1).joinToString(" ") { it.powershellString() })
            }
            appendLine(DesktopRefresh.script())
            appendLine("  Remove-Item -LiteralPath ${journal.toAbsolutePath().toString().powershellString()} -Force")
            appendLine("}")
        }

    fun start(restore: List<List<String>>, journal: Path, pid: Long = ProcessHandle.current().pid()): AutoCloseable? {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return null
        return runCatching {
            val text = script(pid, restore, journal)
            // Encoded, so that no quoting of the command line changes it.
            val encoded = java.util.Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_16LE))
            val process = WindowsSystem.process(
                listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", encoded)
            )
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            AutoCloseable { process.destroyForcibly() }
        }.getOrNull()
    }
}
