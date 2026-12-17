package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.vpn.olc.ExternalLine
import org.olcbox.app.vpn.olc.ExternalModule
import org.olcbox.app.vpn.olc.ExternalModuleProbe
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * The external module on the desktop: a program, `ghostlane-ext` (`.exe` on
 * Windows), that a build may carry beside the room program and that speaks the
 * room program's contract. It is run as the room program is, over the same
 * session file, with a state directory of its own:
 *
 *     ghostlane-ext run --session <file> --state-dir <dir>
 *     ghostlane-ext check-config --session <file>
 *
 * It prints the same event lines on stdout (`ready`, `ended`, ...), its logs go
 * to stderr, and it ends when its stdin closes. Its sockets leave by the
 * session's `bind`, as the room program's do.
 *
 * The app knows the program only through [ExternalModule]'s slot: the probe
 * [install] puts there says a provider is accepted when the program is in this
 * build and its `check-config` accepts a session for that provider. A build
 * without the program installs none, and a provider the app does not carry is
 * refused as it always was.
 *
 * [resolve] finds the program; [HostProcess.ask] runs its one-shot.
 *
 * ai-generated: the whole file.
 */
internal object HostExternal {
    /** A path to the program to run instead of the bundled one. */
    const val ENV = "GHOSTLANE_EXT_BINARY"

    /** How long `check-config` may take before the answer is no. */
    const val CHECK_TIMEOUT_MS = 10_000L

    /** The program's file name on [os]. */
    fun fileName(os: DesktopOs = DesktopPaths.os): String =
        if (os == DesktopOs.Windows) "ghostlane-ext.exe" else "ghostlane-ext"

    /** The resource the build bundles the program as, beside the room program's. */
    fun resourceName(os: DesktopOs = DesktopPaths.os): String = "native/${fileName(os)}"

    /**
     * The program, or null when this build carries none: [ENV]'s file when it
     * is set, else the bundled one copied out beside the room program. A named
     * file that is not there is a program that is not there.
     */
    fun resolve(): Path? {
        val named = System.getenv(ENV)?.takeIf { it.isNotBlank() }
        if (named == null && javaClass.classLoader.getResource(resourceName()) == null) return null
        return runCatching { HostAssets.staged(ENV, fileName(), resourceName(), "external module") }.getOrNull()
    }

    /** The module's own directory, inside the app's own files. */
    fun stateDir(appData: Path = DesktopPaths.appDataDir()): Path = appData.resolve(ExternalLine.STATE_DIRECTORY)

    /** The command line of a run: the program, then the room program's own words and the state directory. */
    fun runArgs(binary: Path, session: Path, stateDir: Path): List<String> =
        listOf(binary.toString(), "run", "--session", session.toString(), "--state-dir", stateDir.toString())

    /**
     * The refusal of a line of the module in a mode that is only a system
     * proxy: its port asks for a login, which neither the system proxy nor the
     * PAC can give. Null where the line may start.
     */
    fun proxyRefusal(isModuleLine: Boolean, systemProxy: Boolean): String? =
        if (isModuleLine && systemProxy) ExternalModule.PROXY_REFUSAL else null

    /** Whether the user's routing rules apply to a line: not to one of the module, whose program carries no core. */
    fun rulesApply(isModuleLine: Boolean): Boolean = !isModuleLine

    /** What `check-config` is asked, after the program. */
    fun checkArgs(session: Path): List<String> = listOf("check-config", "--session", session.toString())

    /**
     * The session `check-config` is asked about: a room half for [provider]
     * with made-up fields, and nothing the module could dial.
     */
    fun probeSession(provider: String): String {
        val room = HostProbe.Room(
            provider = provider,
            rooms = listOf("probe"),
            keyHex = "0".repeat(64),
            deviceId = "",
        ).half()
        // The module serves no port without a login, so the session names a port and one.
        val withPort = buildJsonObject {
            room.forEach { (name, value) -> put(name, value) }
            putJsonObject("socks") {
                put("port", 1080)
                put("user", "probe")
                put("password", "probe")
            }
        }
        return HostSession.text(core = null, room = withPort.toString())
    }

    /** Whether [events] hold an answer of `check-config` that says yes. */
    fun accepted(events: List<HostEvent>): Boolean =
        events.filterIsInstance<HostEvent.CheckConfig>().firstOrNull()?.ok == true

    /**
     * The probe of this build: a provider is accepted when [binary] gives a
     * program and [asks] says its `check-config` takes a session for it. Each
     * answer is kept for the life of the process.
     */
    class Probe(
        private val binary: () -> Path? = HostExternal::resolve,
        private val asks: (Path, String) -> Boolean = HostExternal::checkConfig,
    ) : ExternalModuleProbe {
        private val answers = ConcurrentHashMap<String, Boolean>()

        override fun accepts(provider: String): Boolean {
            val program = runCatching { binary() }.getOrNull() ?: return false
            return answers.getOrPut("$program\n$provider") { runCatching { asks(program, provider) }.getOrDefault(false) }
        }
    }

    /** Runs `check-config` of [program] over a session for [provider], in a directory of its own. */
    fun checkConfig(program: Path, provider: String): Boolean {
        val dir = HostProcess.privateDirectory(null)
        return try {
            val file = HostProcess.writeSession(dir, probeSession(provider))
            accepted(HostProcess.ask(program, checkArgs(file), CHECK_TIMEOUT_MS))
        } finally {
            runCatching {
                Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
            }
        }
    }

    /**
     * Installs the probe when this build carries the program; otherwise the
     * slot is left as it is (empty, in every build without the program). Safe
     * to repeat, never throws.
     */
    fun install(binary: () -> Path? = HostExternal::resolve) {
        runCatching {
            if (binary() != null) ExternalModule.install(Probe(binary))
        }
    }
}
