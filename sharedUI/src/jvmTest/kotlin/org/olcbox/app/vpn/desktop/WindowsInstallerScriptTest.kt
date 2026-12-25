package org.olcbox.app.vpn.desktop

import org.olcbox.app.desktop.WindowsLinkRegistration
import org.olcbox.app.net.ImportLink
import org.olcbox.app.vpn.desktop.engine.host.HostProcess
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The installer removes by name what the app made: the scripts in scripts/windows-msi.ps1
 * and the code that makes the rules, the links, the proxy and the files name the same things.
 * A name changed on one side alone would leave its leftover on every machine.
 */
class WindowsInstallerScriptTest {
    private val source = File("../scripts/windows-msi.ps1").readText().replace("\r\n", "\n")
    private val begin = script("beginScript")
    private val sweep = script("sweepScript")
    private val leave = script("leaveScript")

    private fun script(name: String): String {
        val start = "\$$name = @'\n"
        assertEquals(2, source.split(start).size, "one script $name in windows-msi.ps1")
        return source.substringAfter(start).substringBefore("\n'@")
    }

    /** What stands between single quotes in [text], in order. */
    private fun quoted(text: String): List<String> = Regex("'([^']*)'").findAll(text).map { it.groupValues[1] }.toList()

    private fun matches(pattern: String, name: String): Boolean =
        Regex(pattern.split("*").joinToString(".*") { Regex.escape(it) }, RegexOption.IGNORE_CASE).matches(name)

    @Test
    fun neitherHoldsWhatItsCommandLineCannotCarry() {
        for (script in listOf(begin, sweep, leave)) {
            for (char in "[]\"#") assertFalse(char in script, "a script of the installer holds $char")
        }
    }

    /** Windows Installer has no limit of its own: a question Windows never answers would hold the removal for ever. */
    @Test
    fun bothBeginWithTheLimitAndNothingTheyStartHoldsTheRemoval() {
        for (name in listOf("sweepScript", "leaveScript")) {
            assertTrue("\$$name = Join-Lines \"\$beginScript`n\$$name\"\n" in source, "$name begins without the limit")
        }
        assertTrue(".WaitForExit(300000)) { " in begin && "\$p.Kill();" in begin)
        for (script in listOf(begin, sweep, leave)) {
            assertFalse("-NoNewWindow" in script, "a program started this way keeps the removal waiting for as long as it lives")
        }
        // What `sweep` waits for without a limit of its own ends with it.
        val waited = Regex("& \\(\\\$s \\+ '([^']+)\\.exe'\\)").findAll(sweep).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("pnputil", "sc"), waited)
        assertTrue("Get-Process -Name ${waited.joinToString(", ")} |" in begin)
    }

    @Test
    fun theyRunWhenTheProgramIsRemovedAndNotAtAnUpdate() {
        assertTrue("\$removal = 'Installed AND REMOVE~=\"ALL\" AND NOT UPGRADINGPRODUCTCODE'\n" in source)
    }

    @Test
    fun theSystemsScriptNamesTheRulesAndTheFolderOfTheApp() {
        assertTrue("Get-NetFirewallRule -Name '${WindowsDnsGuard.RULE_PREFIX}-*'" in sweep)
        assertTrue("Get-NetFirewallRule -Name '${WindowsLanFirewall.PREFIX}*'" in sweep)
        assertTrue("\$_.DisplayName -eq '${WindowsDnsGuard.NRPT_NAME}'" in sweep)
        assertTrue("\$r='[ProgramFiles64Folder]${WindowsSecureDir.NAME}'" in source)
    }

    @Test
    fun thePacItTakesAwayIsTheOneTheAppWrites() {
        val line = leave.lines().single { it.startsWith("\$ours = ") }
        val hosts = quoted(line.substringBefore(")"))
        val ports = line.substringAfter("(\$p in ").substringBefore(")").split(", ").map { it.toInt() }
        assertEquals(listOf(PacServer.PAC_PORT, PacServer.PAC_PORT_SPARE), ports)
        assertTrue(PacServer.PAC_HOST in hosts)
        for (host in hosts) for (port in ports) {
            assertTrue(OwnPacUrl.isOurs("http://$host:$port/proxy.pac"), "$host:$port")
        }
        assertTrue("'http://' + \$h + ':' + \$p + '/proxy.pac'" in line)
    }

    @Test
    fun theProxyIsPutBackWhereAndFromWhatTheAppKeeps() {
        assertTrue("'${WindowsSystemProxy.KEY.replace("HKCU\\", "HKCU:\\")}'" in leave)
        assertTrue("foreach (\$n in ${WindowsSystemProxy.CHANGED.joinToString { "'$it'" }})" in leave)
        val controller = File("src/jvmMain/kotlin/org/olcbox/app/vpn/desktop/DesktopProxyController.kt").readText()
        val journal = Regex("appDataDir\\(\\)\\.resolve\\(\"([^\"]+)\"\\)").find(controller)!!.groupValues[1]
        assertTrue("\$j = \$d + '\\$journal';" in leave)
    }

    @Test
    fun theLinksAreTheOnesTheAppRegisters() {
        val schemes = listOf(ImportLink.GHOSTLANE_SCHEME, ImportLink.SCHEME)
        assertTrue("foreach (\$n in ${schemes.joinToString { "'$it'" }})" in leave)
        val plan = WindowsLinkRegistration.plan("C:\\Program Files\\Ghostlane\\Ghostlane.exe")
        assertEquals(schemes.map { "Software\\Classes\\$it" }.toSet(), plan.map { it.subKey }.filterNot { it.endsWith("command") }.toSet())
        assertEquals("URL:Ghostlane", plan.first { it.name.isEmpty() }.data)
        assertTrue(".'(default)' -eq 'URL:Ghostlane')" in leave)
        // The program is what stands between the first two double quotes.
        val command = plan.first { it.subKey.endsWith("\\shell\\open\\command") }.data
        assertEquals("C:\\Program Files\\Ghostlane\\Ghostlane.exe", command.split("\"")[1])
    }

    @Test
    fun theSessionOfAnEngineIsFoundWhereTheAppLeavesIt() {
        val process = File("src/jvmMain/kotlin/org/olcbox/app/vpn/desktop/engine/host/HostProcess.kt").readText()
        val prefix = Regex("val prefix = \"([^\"]+)\"").find(process)!!.groupValues[1]
        val line = leave.lines().map { it.trim() }.single { it.startsWith("foreach (\$x in ") }
        assertTrue("-LiteralPath (\$env:LOCALAPPDATA + '\\Temp') -Filter '$prefix*' -Directory " in line)
        assertTrue("& \$clear \$x.FullName '${HostProcess.SESSION_FILE}' }" in line)
        // The temporary folder of the system is one everybody can write.
        assertFalse(Regex("\\\$env:(TEMP|TMP)\\b", RegexOption.IGNORE_CASE).containsMatchIn(leave))
    }

    @Test
    fun theFilesAreTheOnesTheAppPutsThere() {
        val bin = quoted(leave.lines().map { it.trim() }.single { it.startsWith("& \$clear \$b ") })
        val now = listOf("hev.exe", "wintun.dll", "ghostlane-engine.exe", "ghostlane-ext.exe", "native-123.tmp", "engine-123.tmp")
        val sweeper = File("src/jvmMain/kotlin/org/olcbox/app/vpn/desktop/StaleBinarySweep.kt").readText()
        fun names(after: String) = Regex("\"([^\"]+)\"").findAll(sweeper.substringAfter(after).substringBefore("\n\n"))
            .map { it.groupValues[1] }.toList()
        val before = names("exactNames = setOf(") + names("prefixes = listOf(").map { it + "amd64.exe" }
        assertTrue(before.size > 10 && before.all(StaleBinarySweep::isStale), "read from StaleBinarySweep: $before")
        for (name in now + before) assertTrue(bin.any { matches(it, name) }, "$name stays in the person's folder")
        // Nothing beyond those: the folder is the person's.
        for (pattern in bin) assertTrue((now + before).any { matches(pattern, it) }, "$pattern is no file of the app")

        val updates = quoted(leave.lines().map { it.trim() }.single { it.startsWith("& \$clear (\$d + '\\updates') ") }).drop(1)
        for (name in listOf("Ghostlane-1.0.1-windows-amd64.msi", "Ghostlane-1.0.1-windows-amd64.exe", "Ghostlane-1.0.1-windows-amd64.msi.part")) {
            assertTrue(updates.any { matches(it, name) }, "$name stays in the person's folder")
        }
        assertFalse(updates.any { matches(it, "notes.msi") })
        for (kept in listOf("locations_v4.json", "settings.json")) assertFalse(kept in leave)
    }
}
