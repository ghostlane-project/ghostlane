package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MacOsProxyControllerTest {
    /** A networksetup in memory: what each service's proxies are now. */
    private class FakeMac {
        class Entry(var enabled: Boolean = false, var server: String = "", var port: Int = 0)
        class Service {
            val web = Entry()
            val secure = Entry()
            val socks = Entry()
            var pac = false
            var pacUrl: String? = null
            var discovery = false
        }

        val services = linkedMapOf("Wi-Fi" to Service())
        val commands = mutableListOf<List<String>>()
        var refuse: String? = null

        fun run(command: List<String>): String {
            commands += command
            val verb = command[1]
            if (verb == refuse) error("** Error: ${command.drop(2).joinToString(" ")}")
            if (verb == "-listallnetworkservices") {
                return "An asterisk (*) denotes that a network service is disabled.\n" + services.keys.joinToString("\n")
            }
            val service = services.getValue(command[2])
            fun entry() = when {
                "secureweb" in verb -> service.secure
                "webproxy" in verb -> service.web
                else -> service.socks
            }
            val rest = command.drop(3)
            return when {
                verb == "-getautoproxyurl" ->
                    "URL: ${service.pacUrl ?: "(null)"}\nEnabled: ${if (service.pac) "Yes" else "No"}"
                verb == "-getproxyautodiscovery" -> "Auto Proxy Discovery: ${if (service.discovery) "On" else "Off"}"
                verb.startsWith("-get") -> entry().let {
                    "Enabled: ${if (it.enabled) "Yes" else "No"}\nServer: ${it.server}\nPort: ${it.port}\nAuthenticated Proxy Enabled: 0"
                }
                verb == "-setautoproxyurl" -> "".also { service.pacUrl = rest[0]; service.pac = true }
                verb == "-setautoproxystate" -> "".also { service.pac = rest[0] == "on" }
                verb == "-setproxyautodiscovery" -> "".also { service.discovery = rest[0] == "on" }
                verb.endsWith("state") -> "".also { entry().enabled = rest[0] == "on" }
                else -> "".also { entry().server = rest[0]; entry().port = rest[1].toInt(); entry().enabled = true }
            }
        }

        fun describe(): String = services.entries.joinToString("\n") { (name, s) ->
            fun e(x: Entry) = "${x.enabled}:${x.server}:${x.port}"
            "$name web=${e(s.web)} secure=${e(s.secure)} socks=${e(s.socks)} pac=${s.pac}:${s.pacUrl} discovery=${s.discovery}"
        }
    }

    private val target = DesktopProxyTarget("http://127.0.0.1:10809/proxy.pac", "127.0.0.1", 10810, "ghost", "s3cr'et")

    private fun persons(mac: FakeMac) = mac.services.getValue("Wi-Fi").apply {
        web.enabled = true; web.server = "proxy.corp.example"; web.port = 3128
        secure.enabled = true; secure.server = "proxy.corp.example"; secure.port = 3129
        socks.enabled = true; socks.server = "10.0.0.5"; socks.port = 1080
        discovery = true
    }

    private fun controller(mac: FakeMac, journal: Path, watched: MutableList<String> = mutableListOf()) =
        MacOsProxyController(
            run = { mac.run(it) },
            journal = journal,
            watch = { script -> watched += script; AutoCloseable { } },
            appPid = 4321,
            lookAgainEveryMs = null,
        )

    private fun journal(): Path = Files.createTempDirectory("macproxy").resolve("macos-proxy.json")

    @Test fun aWebProxyThePersonHadIsOffForTheSessionAndBackAfterIt() = runBlocking {
        val mac = FakeMac()
        persons(mac)
        val before = mac.describe()
        val journal = journal()
        val proxy = controller(mac, journal)
        proxy.enable(target)
        val wifi = mac.services.getValue("Wi-Fi")
        assertFalse(wifi.web.enabled)
        assertFalse(wifi.secure.enabled)
        assertFalse(wifi.discovery)
        assertEquals("127.0.0.1:10810", "${wifi.socks.server}:${wifi.socks.port}")
        val written = Files.readString(journal)
        assertTrue("proxy.corp.example" in written, written)
        assertFalse("s3cr" in written, "the journal holds no login")
        proxy.restore()
        assertEquals(before, mac.describe())
        assertFalse(Files.exists(journal))
    }

    @Test fun whatAKilledRunChangedIsPutBackAtTheNextStart() = runBlocking {
        val mac = FakeMac()
        persons(mac)
        val before = mac.describe()
        val journal = journal()
        controller(mac, journal).enable(target)
        controller(mac, journal).recover()
        assertEquals(before, mac.describe())
        assertFalse(Files.exists(journal))
    }

    @Test fun aServiceThatAppearsLaterIsTakenOverAndPutBack() = runBlocking {
        val mac = FakeMac()
        val proxy = controller(mac, journal())
        proxy.enable(target)
        mac.services["USB LAN"] = FakeMac.Service().apply { web.enabled = true; web.server = "p.example"; web.port = 8 }
        proxy.lookAgain()
        val usb = mac.services.getValue("USB LAN")
        assertFalse(usb.web.enabled)
        assertTrue(usb.socks.enabled)
        proxy.restore()
        assertTrue(usb.web.enabled)
        assertFalse(usb.socks.enabled)
    }

    @Test fun aLoginGoesIntoNoErrorText() = runBlocking {
        val mac = FakeMac()
        persons(mac)
        val before = mac.describe()
        mac.refuse = "-setsocksfirewallproxy"
        val proxy = controller(mac, journal())
        val failure = assertFailsWith<IllegalStateException> { proxy.enable(target) }
        assertFalse("s3cr" in failure.message.orEmpty(), failure.message)
        assertFalse("ghost" in failure.message.orEmpty(), failure.message)
        mac.refuse = null
        proxy.restore()
        assertEquals(before.substringBefore(" socks="), mac.describe().substringBefore(" socks="))
    }

    @Test fun theJournalStaysWhileSomethingCouldNotBePutBack() = runBlocking {
        val mac = FakeMac()
        persons(mac)
        val journal = journal()
        val proxy = controller(mac, journal)
        proxy.enable(target)
        mac.refuse = "-setwebproxystate"
        proxy.restore()
        assertTrue(Files.exists(journal))
        mac.refuse = null
        controller(mac, journal).recover()
        assertTrue(mac.services.getValue("Wi-Fi").web.enabled)
        assertFalse(Files.exists(journal))
    }

    /** The watch is run for real: a shell, a process that ends, a networksetup of its own on PATH. */
    @Test fun theWatchPutsThingsBackWhenTheAppIsGone() {
        if (System.getProperty("os.name").startsWith("Windows")) return
        val dir = Files.createTempDirectory("macproxy-watch")
        val said = dir.resolve("said")
        val tool = dir.resolve("networksetup")
        Files.writeString(tool, "#!/bin/sh\nprintf '%s|' \"\$@\" >> '$said'\necho >> '$said'\n")
        tool.toFile().setExecutable(true)
        val app = ProcessBuilder("sleep", "30").start()
        val journal = dir.resolve("it's a journal.json")
        Files.writeString(journal, """{"app":${app.pid()},"services":[]}""")
        val script = MacOsProxyController.watchScript(
            app.pid(), journal,
            listOf(listOf("networksetup", "-setwebproxystate", "Tom's LAN; rm -rf /nonexistent", "on"))
        )
        val shell = ProcessBuilder("/bin/sh", "-c", script).apply {
            environment()["PATH"] = "$dir:${System.getenv("PATH")}"
        }.start()
        Thread.sleep(1500)
        assertFalse(Files.exists(said), "not while the app runs")
        app.destroyForcibly().waitFor()
        assertEquals(0, shell.waitFor())
        assertEquals("-setwebproxystate|Tom's LAN; rm -rf /nonexistent|on|\n", Files.readString(said))
        assertFalse(Files.exists(journal))
    }
}
