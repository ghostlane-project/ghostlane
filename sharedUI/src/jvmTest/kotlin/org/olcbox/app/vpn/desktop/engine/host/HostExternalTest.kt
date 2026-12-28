package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.OlcrtcDtls
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.vpn.desktop.engine.RoomFront
import org.olcbox.app.vpn.desktop.engine.RoomRequest
import org.olcbox.app.vpn.olc.ExternalModule
import org.olcbox.app.vpn.olc.RustCarriers
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The external module on the desktop (HostExternal, HostRoom): the program's
 * name, its command line, the session it is given, the probe that puts it in
 * the slot and the refusals, against stand-ins. Nothing here runs the
 * module's program.
 *
 * ai-generated: the whole file.
 */
class HostExternalTest {
    private val scratch: Path = Files.createTempDirectory("host-external-test")
    private val program: Path = scratch.resolve("ghostlane-ext")

    @AfterTest
    fun clean() {
        ExternalModule.install(null)
        scratch.toFile().deleteRecursively()
    }

    private val example = LocationConfig(
        name = "Example",
        id = "room-1",
        key = "ab".repeat(32),
        bypassProvider = "example",
        transport = LocationConfig.TRANSPORT_DATACHANNEL,
    ).normalized()

    private fun request(location: LocationConfig = example, front: RoomFront? = null, bind: String? = null) = RoomRequest(
        location = location,
        socksHost = "127.0.0.1",
        socksPort = 10808,
        socksUser = "room-user",
        socksPass = "room-pass",
        dnsServer = "192.0.2.53:53",
        dtlsProfile = OlcrtcDtls.OFF,
        deviceId = "device-1",
        front = front,
        bindInterface = bind,
    )

    private fun room(module: () -> Path? = { program }) = HostRoom(
        binary = { scratch.resolve("ghostlane-engine") },
        module = module,
        stateDir = { scratch.resolve("ext-module") },
        guestStore = { "/data/olcbox/room-guests.json" },
    )

    @Test
    fun theProgramSitsBesideTheRoomProgramUnderItsOwnName() {
        assertEquals("ghostlane-ext", HostExternal.fileName(DesktopOs.Linux))
        assertEquals("ghostlane-ext", HostExternal.fileName(DesktopOs.MacOS))
        assertEquals("ghostlane-ext.exe", HostExternal.fileName(DesktopOs.Windows))
        assertEquals("native/ghostlane-ext.exe", HostExternal.resourceName(DesktopOs.Windows))
        assertEquals("native/ghostlane-engine.exe", HostAssets.resourceName(DesktopOs.Windows))
        assertEquals("ext-module", HostExternal.stateDir(scratch).fileName.toString())
    }

    @Test
    fun aRunTakesTheRoomProgramsWordsAndAStateDirectory() {
        val session = scratch.resolve("session.json")
        val state = scratch.resolve("state")
        assertEquals(
            listOf(program.toString(), "run", "--session", session.toString(), "--state-dir", state.toString()),
            HostExternal.runArgs(program, session, state)
        )
        assertEquals(listOf("check-config", "--session", session.toString()), HostExternal.checkArgs(session))
    }

    @Test
    fun theProbeSessionIsARoomHalfAloneForTheProvider() {
        val json = Json.parseToJsonElement(HostExternal.probeSession("example")).jsonObject
        assertEquals(setOf("version", "room"), json.keys)
        val half = json.getValue("room").jsonObject
        assertEquals("example", half.getValue("provider").jsonPrimitive.content)
        assertEquals(1, half.getValue("rooms").jsonArray.size)
        // the program serves no port without a login
        val socks = half.getValue("socks").jsonObject
        assertEquals("probe", socks.getValue("user").jsonPrimitive.content)
        assertEquals("probe", socks.getValue("password").jsonPrimitive.content)
    }

    @Test
    fun aLineOfTheModuleIsRefusedInSystemProxyModeInTheSentenceAndroidGives() {
        assertEquals(org.olcbox.app.vpn.OlcrtcFailure.VPN_MODE_ONLY, ExternalModule.PROXY_REFUSAL)
        assertEquals(ExternalModule.PROXY_REFUSAL, HostExternal.proxyRefusal(isModuleLine = true, systemProxy = true))
        assertEquals(null, HostExternal.proxyRefusal(isModuleLine = true, systemProxy = false))
        assertEquals(null, HostExternal.proxyRefusal(isModuleLine = false, systemProxy = true))
    }

    @Test
    fun theRulesAreSetAsideForALineOfTheModuleAndSaidSoOnce() {
        assertFalse(HostExternal.rulesApply(isModuleLine = true))
        assertTrue(HostExternal.rulesApply(isModuleLine = false))
        assertEquals("Routing rules do not apply to this line", ExternalModule.RULES_NOT_APPLIED)
        val source = java.io.File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()
        assertTrue(source.contains("HostExternal.proxyRefusal(OlcSession.external(location), desktopMode == DesktopMode.SystemProxy)"))
        assertEquals(2, Regex("HostExternal\\.rulesApply\\(OlcSession\\.external\\(location\\)\\)").findAll(source).count())
        // the made login stays out of the stored settings
        assertFalse(source.contains("_socksProxySettings.value = "+"socksSettings"))
    }

    @Test
    fun aLineOfTheModuleGetsALoginWhereTheSettingsHoldNoneAndKeepsOneTheUserTyped() {
        val blank = org.olcbox.app.vpn.DesktopSocksProxySettings()
        val made = blank.withModuleLogin()
        assertTrue(made.username.isNotBlank() && made.password.isNotBlank())
        assertEquals(blank.port, made.port)
        val typed = org.olcbox.app.vpn.DesktopSocksProxySettings(username = "me", password = "secret")
        assertEquals(typed, typed.withModuleLogin())
    }

    @Test
    fun aVerdictIsAYesOnlyFromAnAnswerThatSaysYes() {
        assertTrue(HostExternal.accepted(listOf(HostEvent.CheckConfig(true, emptyList()))))
        assertFalse(HostExternal.accepted(listOf(HostEvent.CheckConfig(false, emptyList()))))
        assertFalse(HostExternal.accepted(emptyList()))
    }

    @Test
    fun theProbeAcceptsWhatTheProgramAcceptsAndAsksOncePerProvider() {
        val asked = mutableListOf<String>()
        val probe = HostExternal.Probe({ program }, { _, provider -> asked += provider; provider == "example" })
        assertTrue(probe.accepts("example"))
        assertTrue(probe.accepts("example"))
        assertFalse(probe.accepts("other"))
        assertEquals(listOf("example", "other"), asked)
    }

    @Test
    fun withNoProgramOrAFailingCheckTheProbeSaysNo() {
        assertFalse(HostExternal.Probe({ null }, { _, _ -> true }).accepts("example"))
        assertFalse(HostExternal.Probe({ program }, { _, _ -> error("no") }).accepts("example"))
    }

    @Test
    fun theProbeIsInstalledOnlyWhenTheBuildCarriesTheProgram() {
        HostExternal.install { null }
        assertFalse(ExternalModule.accepts("example"), "a build without the program leaves the slot empty")
        ExternalModule.install { it == "kept" }
        HostExternal.install { null }
        assertTrue(ExternalModule.accepts("kept"), "and does not take another probe away")
        HostExternal.install { program }
        assertFalse(ExternalModule.accepts("kept"), "a build with the program puts its own probe in")
    }

    @Test
    fun aLineOfTheModuleRunsTheModulesProgramOverTheRoomSessionAndItsOwnStateDirectory() {
        ExternalModule.install { it == "example" }
        val room = room()
        assertEquals(listOf(program), room.binariesFor(example))
        assertEquals(listOf(program), room.moduleBinaries())
        val launch = room.launch(program, request(bind = "eth0"))
        val config = scratch.resolve("session.json")
        assertEquals(HostExternal.runArgs(program, config, scratch.resolve("ext-module")), launch.args(config))
        assertTrue(Files.isDirectory(scratch.resolve("ext-module")))
        val session = Json.parseToJsonElement(launch.config()).jsonObject
        assertEquals("example", session.getValue("room").jsonObject.getValue("provider").jsonPrimitive.content)
        assertEquals("eth0", session.getValue("bind").jsonObject.getValue("interface").jsonPrimitive.content)
        assertTrue("core" !in session, "the module is given the room half alone")
        // The module is another program with a contract of its own: a field it does not know would be refused.
        assertFalse("guest_store" in session.toString())
        assertTrue(launch.saysReady("""{"event":"ready","inbounds":[{"tag":"room","address":"127.0.0.1:10808"}]}"""))
        assertTrue(launch.said("""{"event":"log","source":"core","level":"info","line":"hello"}""").startsWith("the external module: "))
    }

    @Test
    fun aLineOfTheModuleHasNoFrontInItsProcessEvenUnderRules() {
        ExternalModule.install { it == "example" }
        val room = room()
        assertFalse(room.frontInRoomFor(example))
        assertTrue(room.frontInRoomFor(LocationConfig(id = "r", key = "k", bypassProvider = LocationConfig.PROVIDER_DION).normalized()))
        val front = RoomFront(10809, SocksLogin("u", "p"), Routing.Rules("unused", DirectDns.Servers(listOf("192.0.2.53")), Routing.Policy.BlockedOnly), false)
        val session = Json.parseToJsonElement(room.launch(program, request(front = front)).config()).jsonObject
        assertTrue("core" !in session)
    }

    @Test
    fun aRoomTheAppCarriesKeepsTheRoomProgramAndTheModuleChangesNothingForIt() {
        ExternalModule.install { it == "example" }
        val dion = LocationConfig(id = "r", key = "ab".repeat(32), bypassProvider = LocationConfig.PROVIDER_DION).normalized()
        assertEquals(listOf(scratch.resolve("ghostlane-engine")), room().binariesFor(dion))
    }

    @Test
    fun withNoModuleALineOfAProviderTheAppDoesNotCarryIsRefusedWordForWord() {
        ExternalModule.install(null)
        val sentence = RustCarriers.unknownRefusal("example")
        assertEquals("This version of the app does not carry \"example\" rooms. Update the app.", sentence)
        val failure = assertFailsWith<IllegalStateException> { room { null }.launch(program, request()) }
        assertTrue(failure.message!!.endsWith(sentence!!), failure.message)
        assertTrue(room { null }.moduleBinaries().isEmpty())
    }

    @Test
    fun aProbeThatAcceptsWithNoProgramLeftIsRefusedBeforeAnythingIsStarted() {
        ExternalModule.install { it == "example" }
        assertFailsWith<IllegalStateException> { room { null }.binariesFor(example) }
        assertNull(runCatching { room { null }.moduleBinaries().firstOrNull() }.getOrNull())
    }
}
