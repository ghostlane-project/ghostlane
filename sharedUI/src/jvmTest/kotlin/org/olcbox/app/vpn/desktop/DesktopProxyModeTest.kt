package org.olcbox.app.vpn.desktop

import org.olcbox.app.vpn.preferredVerifyPort
import java.nio.file.Path
import org.olcbox.app.vpn.ADMIN_RIGHTS_REFUSED
import org.olcbox.app.vpn.AdminRightsRefused
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopProxyModeTest {

    @Test
    fun pacRoutesLocalTrafficDirectAndEverythingElseThroughSocks() {
        val pac = PacServer.generatePac("127.0.0.1", 10808)

        assertContains(pac, "isPlainHostName(host)")
        assertContains(pac, "host == \"localhost\"")
        // Order matters: to Chrome and Edge "SOCKS" is version 4, and for that they ask the
        // network's own resolver for every name themselves (ghostlane-project/ghostlane#413).
        assertContains(pac, "return \"SOCKS5 127.0.0.1:10808; PROXY 127.0.0.1:10808; SOCKS 127.0.0.1:10808\";")
    }

    @Test
    fun pacServerUpdatesSocksTargetWhileAlreadyRunning() {
        val server = PacServer(port = 0)

        server.start("127.0.0.1", 10808)
        server.start("127.0.0.1", 10810)

        val pac = server.currentPacContent()
        assertContains(pac, "SOCKS5 127.0.0.1:10810; PROXY 127.0.0.1:10810; SOCKS 127.0.0.1:10810")
        assertTrue("10808" !in pac)

        server.stop()
    }

    @Test
    fun linuxTunConfigCanRunRouteScriptsInsidePrivilegedTunnelProcess() {
        val config = LinuxTunController.configContent(
            socksPort = 10810,
            postUpScript = "/tmp/olcbox-up.sh",
            preDownScript = "/tmp/olcbox-down.sh"
        )

        assertContains(config, "port: 10810")
        assertContains(config, "post-up-script: /tmp/olcbox-up.sh")
        assertContains(config, "pre-down-script: /tmp/olcbox-down.sh")
    }

    // The engine started with a SOCKS login turns away a client that offers
    // none, and hev's config offered none: a room in the Linux tunnel said
    // Connected and carried nothing.
    @Test
    fun linuxTunConfigCarriesTheLoginTheEngineDemands() {
        val config = LinuxTunController.configContent(socksPort = 10808, username = "ghost", password = "it's")

        assertContains(config, "  port: 10808\n  username: 'ghost'\n  password: 'it''s'\n")
    }

    // The app is not root and the tunnel's process is: the app cannot signal
    // it. What the app runs as root ends it, by the tun it holds.
    @Test
    fun theLinuxCleanupEndsTheTunnelsProcessBeforeItRemovesAnything() {
        val plain = LinuxTunController.downScriptContent("/tmp/state")
        val script = LinuxTunController.withTunnelEnded(plain)
        val lines = script.lines()

        assertEquals("#!/bin/sh", lines.first())
        // Only when the app runs it: hev hands its scripts the tun's name.
        assertEquals("if [ \"\$#\" -eq 0 ]; then", lines[1])
        assertContains(script, "grep -rlsE '^iff:[[:space:]]*(ghostlane-app0|olcbox0)\$' /proc/[0-9]*/fdinfo")
        // Asked once, left alone for two seconds, then killed: hev wedges on
        // a second SIGINT, and the pre-down it runs holds the tun as well.
        assertContains(script, "0) sig=INT ;;")
        assertContains(script, "1|2) sig= ;;")
        assertContains(script, "*) sig=KILL ;;")
        // Everything the script did before is still there, after it and unchanged.
        val ended = LinuxTunController.tunnelEndLines().lines()
        assertEquals(plain.lines().drop(1), lines.drop(1 + ended.size))
        assertTrue(script.indexOf("kill -") < script.indexOf("ip rule del"))
    }

    // The room's engine is root's too in the Linux tunnel. The cleanup ends
    // it, found by the config it was started with.
    @Test
    fun theLinuxCleanupEndsTheEnginesTheAppCouldNot() {
        val plain = LinuxTunController.downScriptContent("/tmp/state")
        val naming = "/home/a/.olcbox/runtime/olcrtc-client-"
        val script = LinuxTunController.withTunnelEnded(LinuxTunController.withEnginesEnded(plain, naming))
        val lines = script.lines()

        assertEquals("#!/bin/sh", lines.first())
        // The words are a variable of the script's and go to grep on its
        // standard input: on its command line grep would find itself.
        assertContains(script, "naming='/home/a/.olcbox/runtime/olcrtc-client-'")
        assertContains(script, "printf '%s\\n' \"\$naming\" | grep -lasF -f - /proc/[0-9]*/cmdline")
        assertFalse(script.contains("grep -lasF -- "))
        assertContains(script, "sig=TERM")
        // The tunnel's process, then the engines, then the removal.
        assertTrue(script.indexOf("iff:") < script.indexOf("naming="))
        assertTrue(script.indexOf("naming=") < script.indexOf("ip rule del"))
        // Each only when the app runs the script: hev hands its own the tun's name.
        assertEquals(2, lines.count { it == "if [ \"\$#\" -eq 0 ]; then" })
        // What the script did before is still there, after both and unchanged.
        val added = LinuxTunController.tunnelEndLines().lines().size + LinuxTunController.engineEndLines(naming).lines().size
        assertEquals(plain.lines().drop(1), lines.drop(1 + added))
    }

    // Whether an engine is left is asked of /proc by the app itself, before it
    // asks for a password on that account alone.
    @Test
    fun anEnginesCommandLineNamesItsConfig() {
        val naming = "/home/a/.olcbox/runtime/olcrtc-client-".toByteArray()
        fun commandLine(vararg arguments: String) = arguments.joinToString("") { it + "\u0000" }.toByteArray()

        assertTrue(
            LinuxTunController.namedIn(
                commandLine("/opt/ghostlane/olcrtc", "-config", "/home/a/.olcbox/runtime/olcrtc-client-123.yaml"),
                naming
            )
        )
        assertTrue(
            LinuxTunController.namedIn(
                commandLine("sudo", "-n", "/opt/ghostlane/olcrtc", "/home/a/.olcbox/runtime/olcrtc-client-9.yaml"),
                naming
            )
        )
        assertFalse(LinuxTunController.namedIn(commandLine("/opt/ghostlane/sing-box", "run", "-c", "/tmp/c.json"), naming))
        assertFalse(LinuxTunController.namedIn(commandLine("/home/a/.olcbox/runtime/olcrtc-clien"), naming))
        assertFalse(LinuxTunController.namedIn(ByteArray(0), naming))
        assertFalse(LinuxTunController.namedIn(commandLine("anything"), ByteArray(0)))
    }

    @Test
    fun aNameWithAQuoteIsOneWordToTheShell() {
        val script = LinuxTunController.engineEndLines("/home/o'neil/.olcbox/runtime/olcrtc-client-")
        assertContains(script, "naming='/home/o'\"'\"'neil/.olcbox/runtime/olcrtc-client-'")
    }

    // Root's program is handed the script as an argument, the words in it: it
    // must not end itself, or the script that is doing the ending.
    @Test
    fun theEndingOfEnginesLeavesItsOwnShellsAlone() {
        org.junit.Assume.assumeTrue(System.getProperty("os.name").lowercase().contains("linux"))
        val naming = "/tmp/ghostlane-test-${System.nanoTime()}/olcrtc-client-"
        val script = "#!/bin/sh\n" + LinuxTunController.engineEndLines(naming) + "\necho survived"
        val process = ProcessBuilder("/bin/sh", "-c", "/bin/sh -c \"\$1\"; echo parent survived", "outer", script)
            .redirectErrorStream(true)
            .start()
        val said = process.inputStream.bufferedReader().readText()
        assertEquals(listOf("survived", "parent survived"), said.trim().lines(), said)
        assertEquals(0, process.waitFor())
    }

    @Test
    fun endingATunnelLeftFromBeforeRemovesNothing() {
        val script = LinuxTunController.endTunnelScriptContent()

        assertTrue(script.startsWith("#!/bin/sh\n"))
        assertContains(script, "kill -")
        assertFalse(script.contains("ip rule"))
        assertFalse(script.contains("ip route"))
        assertFalse(script.contains("ip link"))
    }

    @Test
    fun linuxTunConfigWithNoLoginIsWhatItWas() {
        assertEquals(
            LinuxTunController.configContent(socksPort = 10810),
            LinuxTunController.configContent(socksPort = 10810, username = "", password = "ignored")
        )
        assertFalse(LinuxTunController.configContent(socksPort = 10810).contains("username"))
    }

    /**
     * macOS sets the SOCKS proxy natively. A PAC was installed correctly and the
     * tunnel carried traffic when dialled directly, yet the browser still went out
     * untunnelled — CFNetwork stops at the first proxy token it does not recognise.
     * Setting SOCKS directly takes that parsing step out of the path, and the PAC is
     * explicitly turned off so it is never ambiguous which one macOS is honouring.
     */
    @Test
    fun macOsProxyCommandsSetSocksNativelyAndDisablePac() {
        val enable = MacOsProxyController.enableCommands(
            listOf("Wi-Fi"),
            DesktopProxyTarget(
                pacUrl = "http://127.0.0.1:10809/proxy.pac",
                socksHost = "127.0.0.1",
                socksPort = 10810
            )
        )
        assertEquals(
            listOf(
                listOf("networksetup", "-setsocksfirewallproxy", "Wi-Fi", "127.0.0.1", "10810", "off"),
                listOf("networksetup", "-setsocksfirewallproxystate", "Wi-Fi", "on"),
                listOf("networksetup", "-setwebproxystate", "Wi-Fi", "off"),
                listOf("networksetup", "-setsecurewebproxystate", "Wi-Fi", "off"),
                listOf("networksetup", "-setautoproxystate", "Wi-Fi", "off"),
                listOf("networksetup", "-setproxyautodiscovery", "Wi-Fi", "off")
            ),
            enable
        )
    }

    @Test
    fun macOsProxyPassesCredentialsWhenTheSocksNeedsThem() {
        val enable = MacOsProxyController.enableCommands(
            listOf("Wi-Fi"),
            DesktopProxyTarget(
                pacUrl = "http://127.0.0.1:10809/proxy.pac",
                socksHost = "127.0.0.1",
                socksPort = 10808,
                username = "olcbox",
                password = "pw"
            )
        )
        assertEquals(
            listOf("networksetup", "-setsocksfirewallproxy", "Wi-Fi", "127.0.0.1", "10808", "on", "olcbox", "pw"),
            enable.first()
        )
    }

    @Test
    fun macOsRestoreClearsOurSocksAndPutsBackAnyPreviousPac() {
        val restore = MacOsProxyController.restoreCommands(
            listOf(
                MacOsServiceProxies("Wi-Fi", pacEnabled = true, pacUrl = "http://old/proxy.pac"),
                MacOsServiceProxies("USB")
            )
        )
        assertEquals(
            listOf(
                listOf("networksetup", "-setsocksfirewallproxystate", "Wi-Fi", "off"),
                listOf("networksetup", "-setautoproxyurl", "Wi-Fi", "http://old/proxy.pac"),
                listOf("networksetup", "-setautoproxystate", "Wi-Fi", "on"),
                listOf("networksetup", "-setsocksfirewallproxystate", "USB", "off"),
                listOf("networksetup", "-setautoproxystate", "USB", "off")
            ),
            restore
        )
    }

    @Test
    fun aPacUrlOfOursIsTheLoopbackPacServerAtItsOwnPort() {
        assertEquals(10809, PacServer.PAC_PORT)
        for (url in listOf(
            "http://127.0.0.1:10809/proxy.pac", "http://localhost:10809/proxy.pac",
            "  http://127.0.0.1:10809/proxy.pac\n",
            "HTTP://LOCALHOST:10809/proxy.pac", "Http://127.0.0.1:10809/proxy.pac",
            // Where the server goes while another program holds 10809.
            "http://127.0.0.1:${PacServer.PAC_PORT_SPARE}/proxy.pac"
        )) assertTrue(OwnPacUrl.isOurs(url), url)
    }

    /** `/proxy.pac` on loopback is other proxy tools' convention too: only our server's port is ours. */
    @Test
    fun aLoopbackPacAtAnotherPortIsAnotherProgramsAndLeftAlone() {
        for (url in listOf(
            "http://127.0.0.1:1089/proxy.pac", "http://localhost:1089/proxy.pac",
            "http://127.0.0.1:10808/proxy.pac", "http://127.0.0.1:10810/proxy.pac",
            "http://127.0.0.1:1/proxy.pac", "http://127.0.0.1:65535/proxy.pac",
            "http://127.0.0.1:54321/proxy.pac", "http://127.0.0.1:010809/proxy.pac"
        )) assertFalse(OwnPacUrl.isOurs(url), url)
        assertEquals(
            emptyList<List<String>>(),
            MacOsProxyController.staleOwnPacCommands(
                listOf(MacOsAutoProxyState("Wi-Fi", enabled = true, url = "http://127.0.0.1:1089/proxy.pac"))
            )
        )
    }

    @Test
    fun anyOtherPacUrlIsTheUsersAndLeftAlone() {
        for (url in listOf(
            "http://old/proxy.pac", "http://192.168.1.5:10809/proxy.pac", "http://127.0.0.2:10809/proxy.pac",
            "http://127.0.0.1.evil.example:10809/proxy.pac", "http://localhost.example:10809/proxy.pac",
            "https://127.0.0.1:10809/proxy.pac", "http://127.0.0.1:10809/wpad.pac",
            "http://127.0.0.1:10809/PROXY.PAC", "http://127.0.0.1:10809/proxy.pac?x=1",
            "http://127.0.0.1:10809/proxy.pac#a", "http://127.0.0.1:10809/proxy.pac/",
            "http://127.0.0.1/proxy.pac", "http://127.0.0.1:/proxy.pac", "http://127.0.0.1:0/proxy.pac",
            "http://127.0.0.1:65536/proxy.pac", "http://127.0.0.1:99999999/proxy.pac",
            "http://user@127.0.0.1:10809/proxy.pac", "http://127.0.0.1:10809/x/proxy.pac",
            "http://127.0.0.1:10 809/proxy.pac", "", "   "
        )) assertFalse(OwnPacUrl.isOurs(url), url)
        assertFalse(OwnPacUrl.isOurs(null))
    }

    @Test
    fun macOsRestoreNeverPutsBackAPacUrlOfOurs() {
        val restore = MacOsProxyController.restoreCommands(
            listOf(
                MacOsServiceProxies("Wi-Fi", pacEnabled = true, pacUrl = "http://127.0.0.1:10809/proxy.pac"),
                MacOsServiceProxies("USB", pacEnabled = true, pacUrl = "http://old/proxy.pac")
            )
        )
        assertEquals(
            listOf(
                listOf("networksetup", "-setsocksfirewallproxystate", "Wi-Fi", "off"),
                listOf("networksetup", "-setautoproxystate", "Wi-Fi", "off"),
                listOf("networksetup", "-setsocksfirewallproxystate", "USB", "off"),
                listOf("networksetup", "-setautoproxyurl", "USB", "http://old/proxy.pac"),
                listOf("networksetup", "-setautoproxystate", "USB", "on")
            ),
            restore
        )
        assertFalse(restore.flatten().any { it.contains("10809") })
    }

    @Test
    fun theStalePacCommandsTouchOnlyAnEnabledServiceWithAUrlOfOurs() {
        val commands = MacOsProxyController.staleOwnPacCommands(
            listOf(
                MacOsAutoProxyState("Wi-Fi", enabled = true, url = "http://old/proxy.pac"),
                MacOsAutoProxyState("USB", enabled = false, url = "http://127.0.0.1:10809/proxy.pac"),
                MacOsAutoProxyState("Ethernet", enabled = true, url = "http://127.0.0.1:10809/proxy.pac"),
                MacOsAutoProxyState("Thunderbolt", enabled = true, url = null)
            )
        )
        assertEquals(listOf(listOf("networksetup", "-setautoproxystate", "Ethernet", "off")), commands)
    }

    @Test
    fun windowsRestoreDeletesAPacUrlOfOursAndWritesBackTheUsers() {
        fun restore(url: String?) = WindowsProxyController.restoreCommands(
            WindowsProxyState(proxyEnable = "0x1", proxyServer = null, proxyOverride = null, autoConfigUrl = url)
        ).first { it.contains("AutoConfigURL") }

        assertEquals("delete", restore("http://127.0.0.1:10809/proxy.pac")[1])
        assertEquals("add", restore("http://corp.example/wpad.pac")[1])
        assertContains(restore("http://corp.example/wpad.pac"), "http://corp.example/wpad.pac")
    }

    @Test
    fun windowsSystemProxyRestoreDeletesABackedUpPacUrlOfOursOnly() {
        fun commands(url: String) = WindowsSystemProxy.restoreCommands(
            mapOf("AutoConfigURL" to RegistryValue("REG_SZ", url), "ProxyEnable" to RegistryValue("REG_DWORD", "0x1"))
        )
        val ours = commands("http://localhost:10809/proxy.pac")
        assertEquals(listOf("reg", "delete", WindowsSystemProxy.KEY, "/v", "AutoConfigURL", "/f"), ours[0])
        assertEquals("add", ours[1][1])
        val users = commands("http://corp.example/wpad.pac")
        assertEquals("add", users[0][1])
        assertContains(users[0], "http://corp.example/wpad.pac")
    }

    /**
     * In an olcRTC session the core is on 10808, and the verify listener used to take
     * 10809: the PAC server's old port, which a PAC URL an older build left enabled in
     * the system still asks for, with HTTP, and every ask was an "invalid argument" line
     * in the tunnel's log (ghostlane-project/ghostlane#139). The listener keeps clear of
     * that port; next to any other core it is the port after the core's, as before.
     */
    @Test
    fun theVerifyListenerKeepsClearOfThePacServersOldPort() {
        assertEquals(10810, preferredVerifyPort(10808))
        assertEquals(10811, preferredVerifyPort(10810))
        assertEquals(PacServer.PAC_PORT + 1, preferredVerifyPort(PacServer.PAC_PORT - 1))
        assertEquals(20001, preferredVerifyPort(20000))
    }

    @Test
    fun windowsProxyCommandsBackupShapeIsRestorable() {
        val enable = WindowsProxyController.enableCommands("http://127.0.0.1:10809/proxy.pac")
        assertEquals("reg", enable.first().first())
        assertContains(enable.flatten(), "AutoConfigURL")
        assertContains(enable.flatten(), "http://127.0.0.1:10809/proxy.pac")

        val restore = WindowsProxyController.restoreCommands(
            WindowsProxyState(
                proxyEnable = "0x1",
                proxyServer = "127.0.0.1:8888",
                proxyOverride = "<local>",
                autoConfigUrl = null
            )
        )

        assertContains(restore.flatten(), "ProxyEnable")
        assertContains(restore.flatten(), "ProxyServer")
        assertContains(restore.flatten(), "ProxyOverride")
        assertContains(restore.flatten(), "AutoConfigURL")
        assertContains(restore.flatten(), "delete")
    }

    @Test
    fun windowsProxyRefreshCommandUsesFullyQualifiedWinInetSignature() {
        val refresh = WindowsProxyController.refreshCommand()
        val script = refresh.last()

        assertEquals("powershell.exe", refresh.first())
        assertContains(script, "System.Runtime.InteropServices.DllImport")
        assertContains(script, "System.IntPtr")
        assertContains(script, "InternetSetOption")
        // Windows takes a double quote out of a command line, and the library's name would stand without one.
        assertFalse('"' in script, script)
        assertContains(script, "DllImport({0}wininet.dll{0}, SetLastError = true)")
        assertContains(script, "' -f [char]34;")
    }

    @Test
    fun linuxTunConfigUsesLocalSocksAndIpv4MapDns() {
        val config = LinuxTunController.configContent()

        assertContains(config, "name: ghostlane-app0")
        assertContains(config, "ipv4: 10.0.88.88")
        assertContains(config, "address: 127.0.0.1")
        assertContains(config, "port: 10808")
        // UDP ASSOCIATE, what every server on the local SOCKS port speaks; hev's
        // UDP-in-TCP ('tcp') is refused by all of them.
        assertContains(config, "udp: 'udp'")
        assertFalse(config.contains("udp: 'tcp'"))
        assertContains(config, "mapdns:")
        assertContains(config, "network: 100.64.0.0")
    }

    // A block found at the app's start with a tun in front of it: whether that
    // tun leads anywhere is asked of the port its config names, and the port
    // is the proxy's, not the one names are mapped on.
    @Test
    fun theLinuxTunnelsPortIsReadBackFromItsConfig() {
        assertEquals(4321, LinuxTunController.socksPortOf(LinuxTunController.configContent(socksPort = 4321)))
        assertEquals(
            10808,
            LinuxTunController.socksPortOf(
                LinuxTunController.configContent(socksPort = 10808, postUpScript = "/a/up.sh", preDownScript = "/a/down.sh")
            )
        )
        assertNull(LinuxTunController.socksPortOf("tunnel:\n  name: ghostlane-app0\n\nmapdns:\n  port: 53\n"))
        assertNull(LinuxTunController.socksPortOf(""))
    }

    @Test
    fun windowsTunAdministratorRestartUsesRunAsAndPreservesArguments() {
        val script = WindowsTunController.restartAsAdministratorScript(
            command = "C:/Olc's/Olcbox.exe",
            arguments = listOf("--flag", "C:/Path With Space/data"),
            workingDirectory = "C:/Olcbox Data"
        )

        assertContains(script, "\$start.FileName = 'C:/Olc''s/Olcbox.exe'")
        assertContains(script, "\$start.Verb = 'runas'")
        assertContains(script, "\$start.Arguments = '--flag \"C:/Path With Space/data\"'")
        assertContains(script, "\$start.WorkingDirectory = 'C:/Olcbox Data'")
        // The system's number for a No, whatever language its words are in.
        assertContains(script, "\$e.NativeErrorCode -eq 1223) { exit 1223 }")
    }

    @Test
    fun aNoToTheWindowsQuestionIsARefusalAndItsWordsAreForTheLog() {
        val refused = WindowsTunController.elevationFailure(1223, "The operation was canceled by the user.\n")
        assertTrue(refused is AdminRightsRefused)
        assertEquals(ADMIN_RIGHTS_REFUSED, refused.message)
        assertEquals("The operation was canceled by the user.", refused.said)

        assertNull(WindowsTunController.elevationFailure(0, ""))
        val broken = WindowsTunController.elevationFailure(1, "no such file")
        assertTrue(broken !is AdminRightsRefused)
        assertContains(broken?.message.orEmpty(), "no such file")
    }

    // sing-box does not start a tun whose filters the system refused, and
    // names the call that failed. Everything else it prints is left alone.
    @Test
    fun aRefusalOfTheWindowsFiltersIsToldFromTheTunCoresOtherOutput() {
        assertTrue(
            WindowsTunController.filterEngineRefused(
                "FATAL[0000] start service: start inbound/tun[tun-in]: configure tun interface: " +
                    "FwpmEngineOpen0: The service has not been started."
            )
        )
        assertTrue(WindowsTunController.filterEngineRefused("configure tun interface: FwpmFilterAdd0: Access is denied."))
        assertFalse(WindowsTunController.filterEngineRefused("INFO inbound/tun[tun-in]: started at Ghostlane-a1b2c3d4-1-0"))
        assertFalse(
            WindowsTunController.filterEngineRefused(
                "FATAL[0000] start service: start inbound/tun[tun-in]: configure tun interface: Access is denied."
            )
        )
    }

    // The app is elevated when it runs this: by its full path, not by a name
    // the working directory could answer to.
    @Test
    fun theWindowsResolverCacheIsFlushedByTheSystemsOwnTool() {
        assertEquals(
            listOf("C:\\Windows\\System32\\ipconfig.exe", "/flushdns"),
            WindowsTunController.flushResolverCacheCommand("C:\\Windows")
        )
        assertEquals(
            listOf("D:\\WinNT\\System32\\ipconfig.exe", "/flushdns"),
            WindowsTunController.flushResolverCacheCommand("D:\\WinNT\\")
        )
        assertEquals(
            listOf("C:\\Windows\\System32\\ipconfig.exe", "/flushdns"),
            WindowsTunController.flushResolverCacheCommand(null)
        )
        assertEquals(
            listOf("C:\\Windows\\System32\\ipconfig.exe", "/flushdns"),
            WindowsTunController.flushResolverCacheCommand(" ")
        )
    }

    // Nothing goes beside the tunnel for being root's, or for being forwarded for a container:
    // the tun's table is looked up by everything but the local network, named range by range.
    @Test
    fun linuxTunScriptsSendEverythingButTheLocalNetworkThroughTheTun() {
        val up = LinuxTunController.upScriptContent(appPid = 4242)
        val down = LinuxTunController.downScriptContent()
        val lines = up.lines()

        assertContains(lines, "ip route add default dev ghostlane-app0 table 51820")
        assertContains(lines, "ip rule add lookup 51820 pref 20")
        // no rule lets a user past, root least of all; the only mention takes an old one away
        assertTrue(lines.none { "uidrange" in it && " add " in it }, up)
        assertContains(lines, "ip rule del uidrange 0-0 lookup main pref 10 2>/dev/null || true")
        for (network in listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "224.0.0.0/4")) {
            val rule = "rule add to $network lookup main suppress_prefixlength 0 pref 10 2>/dev/null || true"
            assertContains(lines, "ip $rule")
            assertContains(down.lines(), "ip " + rule.replace(" add ", " del "))
        }
        for (network in listOf("fc00::/7", "fe80::/10", "ff00::/8")) {
            assertContains(lines, "ip -6 rule add to $network lookup main suppress_prefixlength 0 pref 10 2>/dev/null || true")
        }
        // the fake names' range is not a local network: it lives in the tun
        assertTrue(lines.none { it.startsWith("ip") && "100.64" in it }, up)
        assertContains(lines, "for setting in /proc/sys/net/ipv4/conf/*/rp_filter; do")
        assertContains(down, "ip route flush table 51820")
        assertContains(down, "resolvectl revert ghostlane-app0")
        assertContains(down, "done < \"${'$'}rp_filter_state\"")
    }

    // Ports 53 and 853 leave by loopback and the tun alone, whoever asks and whatever it is bound
    // to. The one mark that lets a program out is the app's own control group, never a user.
    @Test
    fun linuxTunScriptsHoldNamesInTheTunnelByATableOfOurOwn() {
        for (killSwitch in listOf(false, true)) {
            val up = LinuxTunController.upScriptContent(killSwitch = killSwitch, appPid = 4242)
            val lines = up.lines().map { it.trim() }

            assertContains(lines, "table inet ghostlane_app {")
            assertContains(lines, "meta l4proto { tcp, udp } th dport { 53, 853 } drop")
            assertContains(lines, "oifname \"lo\" accept")
            assertContains(lines, "oifname \"ghostlane-app0\" accept")
            assertContains(up, "socket cgroupv2 level")
            assertContains(up, "/proc/4242/cgroup")
            assertContains(up, "dnat ip to 1.1.1.1")
            assertTrue("skuid" !in up, up)
            // a refusal of resolved is said, not swallowed
            assertContains(up, "fail \"systemd-resolved refused")
            assertTrue(lines.none { it.startsWith("resolvectl") && "|| true" in it }, up)
            assertEquals("echo \"ghostlane: up\"", lines.last { it.startsWith("echo \"ghostlane: up") })
        }
        for (script in listOf(LinuxTunController.downScriptContent(), LinuxTunController.cleanupScriptContent())) {
            assertContains(script.lines(), "nft delete table inet ghostlane_app 2>/dev/null || true")
        }
        // held by the kill switch, nothing runs: the table stays with the block
        val held = LinuxTunController.downScriptContent(stopAskedPath = "/x").lines()
        assertTrue(held.indexOf("[ -e \"${'$'}stop_asked\" ] || exit 0") < held.indexOf("nft delete table inet ghostlane_app 2>/dev/null || true"))
    }

    @Test
    fun whatTheUpScriptCouldNotDoIsReadFromItsOutput() {
        assertEquals("nft said no", LinuxTunController.upFailure("noise\nghostlane: up failed: nft said no\n"))
        assertEquals(null, LinuxTunController.upFailure("ghostlane: up\n"))
        // a line still being written is not read half
        assertEquals(null, LinuxTunController.upFailure("ghostlane: up failed: nft sa"))
    }

    @Test
    fun linuxTunScriptsBlackholeIpv6SoItCannotGoRoundTheTunnel() {
        // A blackhole rather than a relay: whether the far end has working IPv6 is a property of
        // the server, and an unreachable answer arrives at once where a forwarded one would hang.
        val up = LinuxTunController.upScriptContent()
        val down = LinuxTunController.downScriptContent()

        assertContains(up, "ip -6 route add blackhole default table 51820")
        assertContains(up, "ip -6 rule add lookup 51820 pref 20")
        assertContains(down, "ip -6 rule del lookup 51820 pref 20")
        assertContains(down, "ip -6 route flush table 51820")
    }

    // The kill switch is opt-in: off, no script makes its device or its route.
    @Test
    fun linuxTunScriptsHaveNoBlockWithoutTheKillSwitch() {
        val up = LinuxTunController.upScriptContent()

        assertTrue("ghostlane-ks0" !in up && "ghostlane-ks0" !in LinuxTunController.downScriptContent(), up)
        // Off is what leaving the argument out means.
        assertEquals(up, LinuxTunController.upScriptContent(killSwitch = false))
        assertEquals(LinuxTunController.downScriptContent(), LinuxTunController.downScriptContent(stopAskedPath = null))
    }

    // The block: a dummy device and a second default route in the tun's table,
    // with the last metric. While the tun is up its own route wins; once hev is
    // gone a lookup lands on the dummy and is dropped, and a socket bound to the
    // physical interface (the cores) passes over both.
    @Test
    fun linuxKillSwitchUpScriptAddsTheDeviceAndItsRouteAndComesUpWithoutThem() {
        val up = LinuxTunController.upScriptContent(killSwitch = true)
        val lines = up.lines()

        assertEquals(listOf("#!/bin/sh", "set -eu"), lines.take(2))
        // `set -eu` ends the script at the first command that fails, so each
        // of the three forgives its own failure: a kernel with no dummy module
        // gets no block, and still gets its tunnel.
        val device = lines.indexOf("ip link add ghostlane-ks0 type dummy 2>/dev/null || true")
        val deviceUp = lines.indexOf("ip link set ghostlane-ks0 up 2>/dev/null || true")
        val block = lines.indexOf(
            "ip route replace default dev ghostlane-ks0 metric 4294967295 table 51820 2>/dev/null || true"
        )
        assertTrue(device >= 0, up)
        assertTrue(deviceUp > device, up)
        assertTrue(block > deviceUp, up)
        // The block is in the table before the tun's route, and before the rule
        // that sends anyone there.
        val tunRoute = lines.indexOf("ip route replace default dev ghostlane-app0 table 51820")
        val rule = lines.indexOf("ip rule add lookup 51820 pref 20 2>/dev/null || true")
        assertTrue(tunRoute > block, up)
        assertTrue(rule > tunRoute, up)
        // Nothing is taken away. Run for a reconnect over a block that stands,
        // a rule deleted or the table flushed is that block opened until the
        // lines after put it back.
        // only a rule of an earlier version is taken out, after the block and the tunnel are in
        assertTrue(lines.none { (" del " in it && "uidrange" !in it && "delete table" !in it) || "flush" in it }, up)
        // Never an unreachable or blackhole route for IPv4: with one, a socket
        // bound to the physical interface is sent out without its gateway.
        assertTrue(lines.none { it.startsWith("ip route") && ("unreachable" in it || "blackhole" in it) }, up)
        assertContains(lines, "ip -6 route replace blackhole default table 51820 2>/dev/null || true")
        assertContains(lines, "ip -6 rule add lookup 51820 pref 20 2>/dev/null || true")
        // rp_filter as the machine had it is saved once: over a block that
        // stands, what /proc holds is the zeroes the session before wrote.
        assertContains(lines, "[ -e \"${'$'}rp_filter_state\" ] || : > \"${'$'}rp_filter_state\"")
        assertContains(up, "if ! grep -qF -- \"${'$'}setting=\" \"${'$'}rp_filter_state\"; then")
        assertTrue(lines.none { it == ": > \"${'$'}rp_filter_state\"" }, up)
        // The rest is the tunnel's own, as without the switch.
        assertContains(lines, "ip link set ghostlane-app0 up")
        assertContains(lines, "ip rule add to 192.168.0.0/16 lookup main suppress_prefixlength 0 pref 10 2>/dev/null || true")
        assertContains(up, "resolvectl dns ghostlane-app0 1.1.1.1")
    }

    // hev runs its pre-down whenever it stops in an orderly way, also when
    // nobody asked it to. With the switch on that must leave the block alone.
    @Test
    fun linuxKillSwitchPreDownKeepsTheBlockUnlessTheStopWasAskedFor() {
        val down = LinuxTunController.downScriptContent(stopAskedPath = "/home/u/.olcbox/linux-tun-stop.asked")
        val lines = down.lines()

        // Nothing runs before the question, and without the file nothing runs after it.
        assertEquals(
            listOf(
                "#!/bin/sh",
                "rp_filter_state='/tmp/olcbox-rp-filter.state'",
                "stop_asked='/home/u/.olcbox/linux-tun-stop.asked'",
                "[ -e \"${'$'}stop_asked\" ] || exit 0"
            ),
            lines.take(4)
        )
        // Asked for, it is the app's own cleanup, line for line.
        assertEquals(LinuxTunController.cleanupScriptContent().lines().drop(2), lines.drop(4))
        // The script is root and the path is the user's: it asks whether the
        // file exists and does nothing else with it.
        assertEquals(2, lines.count { "stop_asked" in it })
        assertContains(
            LinuxTunController.downScriptContent(stopAskedPath = "/home/o'brien/.olcbox/linux-tun-stop.asked"),
            "stop_asked='/home/o'\"'\"'brien/.olcbox/linux-tun-stop.asked'"
        )
    }

    // When hev is killed outright its pre-down never runs, and with the switch
    // on an orderly stop nobody asked for keeps the block. What is left is the
    // app's to remove, when the user disconnects.
    @Test
    fun linuxCleanupTakesEverythingOutTheKillSwitchDeviceIncluded() {
        val cleanup = LinuxTunController.cleanupScriptContent()
        val lines = cleanup.lines()

        for (line in listOf(
            "ip rule del uidrange 0-0 lookup main pref 10 2>/dev/null || true",
            "ip rule del lookup 51820 pref 20 2>/dev/null || true",
            "ip route flush table 51820 2>/dev/null || true",
            "ip -6 rule del uidrange 0-0 lookup main pref 10 2>/dev/null || true",
            "ip -6 rule del lookup 51820 pref 20 2>/dev/null || true",
            "ip -6 route flush table 51820 2>/dev/null || true",
            "ip link del ghostlane-ks0 2>/dev/null || true",
            // what an earlier version's block was on
            "ip link del olcboxks0 2>/dev/null || true"
        )) {
            assertContains(lines, line)
        }
        // Whatever the switch says now, and with no condition: a block
        // outlives the setting that asked for it.
        assertTrue(lines.none { "exit" in it || "stop_asked" in it }, cleanup)
        // It is the plain down script and those two lines more.
        assertEquals(
            LinuxTunController.downScriptContent().lines(),
            lines - "ip link del ghostlane-ks0 2>/dev/null || true" - "ip link del olcboxks0 2>/dev/null || true"
        )
    }

    @Test
    fun linuxDnsResolverUsesActiveUpstreamInsteadOfSystemdStub() {
        val dns = DesktopDnsResolver.selectLinuxDnsServer(
            resolvectlOutput = "Link 3 (wlan0): 192.168.43.1 2a00:1234::53",
            nmcliOutput = "192.168.43.1",
            resolvConf = "nameserver 127.0.0.53"
        )

        assertEquals("192.168.43.1:53", dns)
    }

    // The public operators stand behind the machine's server here too: the
    // engine adds them only to a list that names one of them, so with that
    // server alone they were never asked.
    @Test
    fun linuxEngineAsksThePublicOperatorsBehindTheMachinesServer() {
        assertEquals(
            "192.168.43.1:53,77.88.8.8:53,9.9.9.9:53",
            DesktopDnsResolver.linuxEngineServers("192.168.43.1:53")
        )
        assertEquals("77.88.8.8:53,9.9.9.9:53", DesktopDnsResolver.linuxEngineServers(null))
    }

    // A core beside the Linux tun is given the machine's own resolvers: the
    // stub is the one that answers with the tun's fake addresses.
    @Test
    fun linuxDirectResolversAreEveryUpstreamButTheStub() {
        assertEquals(
            listOf("192.168.43.1", "2a00:1234::53"),
            DesktopDnsResolver.linuxDnsServers(
                resolvectlOutput = "Link 3 (wlan0): 192.168.43.1 2a00:1234::53",
                nmcliOutput = "192.168.43.1",
                resolvConf = "nameserver 127.0.0.53"
            )
        )
        assertEquals(
            emptyList(),
            DesktopDnsResolver.linuxDnsServers(resolvectlOutput = "", nmcliOutput = "", resolvConf = "nameserver 127.0.0.53")
        )
    }

    @Test
    fun linuxDnsResolverFallsBackToLocalSystemResolver() {
        val dns = DesktopDnsResolver.selectLinuxDnsServer(
            resolvectlOutput = "",
            nmcliOutput = "",
            resolvConf = "nameserver 127.0.0.53"
        )

        assertEquals("127.0.0.53:53", dns)
    }

    @Test
    fun linuxDnsResolverFindsPhysicalDefaultRoute() {
        val interfaceName = DesktopDnsResolver.defaultRouteInterface(
            """
            default dev ghostlane-app0 metric 5
            default via 192.168.43.1 dev wlan0 proto dhcp metric 600
            """.trimIndent()
        )

        assertEquals("wlan0", interfaceName)
    }
}
