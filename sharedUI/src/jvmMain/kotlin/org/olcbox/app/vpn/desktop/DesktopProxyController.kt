package org.olcbox.app.vpn.desktop

import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths

/** Where system traffic should be sent, in both forms the platforms need. */
internal data class DesktopProxyTarget(
    val pacUrl: String,
    val socksHost: String,
    val socksPort: Int,
    val username: String = "",
    val password: String = ""
)

internal interface DesktopProxyController {
    suspend fun enable(target: DesktopProxyTarget)
    suspend fun restore()

    /**
     * Puts back what an earlier run that was killed left changed. Called when
     * the app starts; a controller with no journal has nothing to do.
     */
    suspend fun recover() {}

    /**
     * Turns off a PAC URL of our own that an older build left enabled in the
     * system (ghostlane-project/ghostlane#139). No-op where there is none to
     * find; never touches a PAC that is the user's, nor while this controller's
     * own session is on.
     */
    suspend fun clearOwnLeftovers() {}

    companion object {
        fun current(): DesktopProxyController {
            return when (DesktopPaths.os) {
                DesktopOs.MacOS -> MacOsProxyController()
                DesktopOs.Windows -> WindowsProxyController()
                DesktopOs.Linux -> UnsupportedProxyController()
                DesktopOs.Other -> UnsupportedProxyController()
            }
        }
    }
}

/**
 * The PAC URL an older build's own server gave the system: the loopback host
 * at a port that server listens on ([PacServer.PAC_PORT], or
 * [PacServer.PAC_PORT_SPARE] while another program holds the first),
 * path `/proxy.pac`, nothing else. Scheme and host are matched without regard
 * to case (URLs treat them so); the path is exact. Another port is another
 * program's (`/proxy.pac` on loopback is a convention other proxy tools keep
 * too), as is another host (a LAN address, `127.0.0.2`), https, another path,
 * a query or fragment, no port, anything with blanks inside: the user's, and
 * left alone.
 */
internal object OwnPacUrl {
    private val shape = Regex("^(?i:http://(?:127\\.0\\.0\\.1|localhost)):([0-9]{1,5})/proxy\\.pac$")

    fun isOurs(url: String?): Boolean {
        val port = shape.matchEntire(url?.trim().orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: return false
        return port == PacServer.PAC_PORT || port == PacServer.PAC_PORT_SPARE
    }
}

internal class UnsupportedProxyController : DesktopProxyController {
    override suspend fun enable(target: DesktopProxyTarget) {
        error("System proxy mode supports macOS and Windows")
    }

    override suspend fun restore() = Unit
}

internal data class WindowsProxyState(
    val proxyEnable: String?,
    val proxyServer: String?,
    val proxyOverride: String?,
    val autoConfigUrl: String?
)

/**
 * The system proxy on Windows is [WindowsSystemProxy], which keeps a journal of
 * the values it changed in the app's data directory: a run that is killed
 * leaves them to [recover] at the next start. The commands of the companion
 * are the ones its tests have always read.
 */
internal class WindowsProxyController(
    private val proxy: WindowsSystemProxy =
        WindowsSystemProxy(connection = SystemWinInet.here(), watcher = { restore, journal -> ProxyWatcher.start(restore, journal) }).also { it.journal = defaultJournal() },
) : DesktopProxyController {
    // Windows keeps the PAC path: WinINET parses the result list properly and falls
    // through unknown tokens, so it was never affected by the macOS problem.
    override suspend fun enable(target: DesktopProxyTarget) = proxy.enable(target.pacUrl)

    override suspend fun restore() = proxy.restore()

    override suspend fun recover() {
        proxy.recover()
    }

    companion object {
        internal fun defaultJournal(): java.nio.file.Path =
            org.olcbox.app.desktop.DesktopPaths.appDataDir().resolve("windows-proxy.json")

        private const val REGISTRY_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"

        fun enableCommands(pacUrl: String): List<List<String>> {
            return listOf(
                setDwordCommand("ProxyEnable", "0"),
                setStringCommand("AutoConfigURL", pacUrl)
            )
        }

        fun restoreCommands(state: WindowsProxyState): List<List<String>> {
            return listOf(
                valueCommand("ProxyEnable", state.proxyEnable, isDword = true),
                valueCommand("ProxyServer", state.proxyServer, isDword = false),
                valueCommand("ProxyOverride", state.proxyOverride, isDword = false),
                // A PAC URL of ours is never put back: the value goes as if it was never there.
                valueCommand("AutoConfigURL", state.autoConfigUrl?.takeUnless { OwnPacUrl.isOurs(it) }, isDword = false)
            )
        }

        private fun valueCommand(name: String, value: String?, isDword: Boolean): List<String> {
            return if (value == null) {
                listOf("reg", "delete", REGISTRY_KEY, "/v", name, "/f")
            } else if (isDword) {
                setDwordCommand(name, value.removePrefix("0x").toIntOrNull(16)?.toString() ?: value)
            } else {
                setStringCommand(name, value)
            }
        }

        private fun setStringCommand(name: String, value: String): List<String> {
            return listOf("reg", "add", REGISTRY_KEY, "/v", name, "/t", "REG_SZ", "/d", value, "/f")
        }

        private fun setDwordCommand(name: String, value: String): List<String> {
            return listOf("reg", "add", REGISTRY_KEY, "/v", name, "/t", "REG_DWORD", "/d", value, "/f")
        }

        fun refreshCommand(): List<String> {
            val script = """
                ${'$'}signature = '[System.Runtime.InteropServices.DllImport("wininet.dll", SetLastError = true)] public static extern bool InternetSetOption(System.IntPtr hInternet, int dwOption, System.IntPtr lpBuffer, int dwBufferLength);';
                Add-Type -MemberDefinition ${'$'}signature -Name WinInet -Namespace Native;
                [Native.WinInet]::InternetSetOption([System.IntPtr]::Zero, 39, [System.IntPtr]::Zero, 0) | Out-Null;
                [Native.WinInet]::InternetSetOption([System.IntPtr]::Zero, 37, [System.IntPtr]::Zero, 0) | Out-Null;
            """.trimIndent()
            return listOf("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", script)
        }
    }
}
