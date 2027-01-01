package org.olcbox.app.vpn.desktop

import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the Windows tunnel tells hev and PowerShell, read as text; runs on every OS. */
class WindowsTunPlanTest {
    private val plan = WindowsTunPlan(socksPort = 4321, spared = listOf("203.0.113.77"))
    private val physical = PhysicalRoute(alias = "Ethernet 2", index = 12, gateway = "10.1.0.1")

    @Test fun hevIsToldItsAdapterItsAddressAndTheEnginesPort() {
        val text = WindowsTunController.hevConfig(plan)
        assertTrue("  name: Ghostlane-Tun" in text)
        assertTrue("  ipv4: 198.18.0.1" in text)
        assertTrue("  port: 4321" in text)
        assertTrue("  udp: 'tcp'" in text, "in front of ghostlane-engine datagrams ride the FWD UDP lane")
        assertTrue("  address: 1.1.1.1" in text, "the resolver the tunnel names")
        assertFalse("username" in text)
        val login = WindowsTunController.hevConfig(plan.copy(username = "u'x", password = "p"))
        assertTrue("  username: 'u''x'" in login && "  password: 'p'" in login)
    }

    // hev names each flow's program in its login only when it is asked to, and only with a login.
    @Test fun hevNamesTheProgramInItsLoginOnlyWhenAsked() {
        val withLogin = plan.copy(username = "u", password = "p")
        assertFalse("source-in-username" in WindowsTunController.hevConfig(withLogin))
        assertFalse("source-in-username" in WindowsTunController.hevConfig(plan.copy(sourceInUsername = true)), "no login, nothing to carry it in")
        val text = WindowsTunController.hevConfig(withLogin.copy(sourceInUsername = true))
        assertTrue("  password: 'p'\n  source-in-username: true\n" in text, text)
        assertEquals(WindowsTunController.hevConfig(withLogin), WindowsTunController.hevConfig(withLogin.copy(sourceInUsername = false)))
    }

    @Test fun theDefaultRouteIsSplitAndEachSparedAddressKeepsThePhysicalWay() {
        val spared = listOf(WindowsRouteRecord("203.0.113.77/32", physical.index))
        val script = WindowsTunController.routesUpScript(plan, physical, spared)
        assertTrue("-DestinationPrefix '0.0.0.0/1' -InterfaceAlias 'Ghostlane-Tun'" in script)
        assertTrue("-DestinationPrefix '128.0.0.0/1' -InterfaceAlias 'Ghostlane-Tun'" in script)
        assertTrue("-DestinationPrefix '203.0.113.77/32' -InterfaceIndex 12 -NextHop '10.1.0.1'" in script)
        assertFalse("§" in script, "every placeholder is replaced")
        assertTrue("\$half" in script)
    }

    // A network can push a route of any length. The tunnel's own resolver and name range are held by longer ones.
    @Test fun theTunnelsOwnTargetsAreRoutedToItByName() {
        val script = WindowsTunController.routesUpScript(plan, physical, emptyList())
        for (prefix in listOf("1.1.1.1/32", "100.64.0.0/11", "100.96.0.0/11")) assertTrue("'$prefix'" in script, prefix)
    }

    @Test fun ipv6GetsAnAddressOnTheAdapterAndAStartWithoutItFailsUnlessTheHoldRefusesIt() {
        val bare = WindowsTunController.routesUpScript(plan, physical, emptyList())
        val address = bare.indexOf("New-NetIPAddress -InterfaceAlias 'Ghostlane-Tun' -IPAddress '${WindowsTunController.ADDRESS6}'")
        val route = bare.indexOf("foreach (\$half in '::/1', '8000::/1')")
        assertTrue(address in 0 until route, bare)
        assertFalse("SilentlyContinue | Out-Null }" in bare.substring(route), "a route that is not taken is an error")
        assertTrue("throw 'the adapter has no IPv6, and IPv6 would go around the tunnel'" in bare)
        val held = WindowsTunController.routesUpScript(plan, physical, emptyList(), heldByFilters = true)
        assertFalse("throw 'the adapter" in held)
        assertTrue("try { New-NetIPAddress" in held)
    }

    @Test fun theGuardBlocksTheDnsClientFromEveryResolverButTheTunnels() {
        assertEquals(listOf("0.0.0.0-1.1.1.0", "1.1.1.2-255.255.255.255"), WindowsDnsGuard.otherThan("1.1.1.1"))
        assertEquals(listOf("0.0.0.2-255.255.255.255"), WindowsDnsGuard.otherThan("0.0.0.1").drop(1))
        val script = WindowsDnsGuard.applyScript("Ghostlane-Tun", "1.1.1.1")
        for (proto in listOf("UDP", "TCP")) for (family in listOf("4", "6")) {
            assertTrue("-Name 'Ghostlane-DNS-Cache-$proto-$family'" in script, "$proto $family")
        }
        assertEquals(4, Regex("New-NetFirewallRule").findAll(script).count())
        assertTrue("-Direction Outbound -Action Block" in script && "-Service Dnscache" in script)
        assertTrue("-RemotePort 53,853" in script)
        assertTrue("Add-DnsClientNrptRule -Namespace '.' -NameServers '1.1.1.1' -DisplayName 'Ghostlane-DNS'" in script)
        assertFalse("§" in script)
        // The DNS Client service is waited for before it is given the tunnel's resolver.
        val waits = script.indexOf("if (Get-DnsClient -InterfaceAlias 'Ghostlane-Tun' -ErrorAction SilentlyContinue) { break }")
        val sets = script.indexOf("Set-DnsClientServerAddress -InterfaceAlias 'Ghostlane-Tun'")
        assertTrue(waits in 0 until sets, "the wait comes before the resolver is set")
        val remove = WindowsDnsGuard.removeScript()
        assertTrue("Remove-NetFirewallRule" in remove && "Remove-DnsClientNrptRule" in remove)
    }

    @Test fun theSweepNamesWhatItTakesAndTheJournalSurvivesARoundTrip() {
        val journal = WindowsTunJournal(Files.createTempDirectory("w2").resolve("j.json")) { "C:\\x" }
        assertNull(journal.read())
        val record = WindowsTunRecord("Ghostlane-Tun", "C:\\x\\hev.exe", 99, listOf(WindowsRouteRecord("203.0.113.77/32", 12, "10.1.0.1")), true)
        journal.write(record)
        assertEquals(record, journal.read())
        journal.update { it.copy(guard = false) }
        assertEquals(false, journal.read()!!.guard)
        val script = WindowsSweeper.removeScript(record.routes)
        assertTrue("Remove-NetRoute -DestinationPrefix \$p -InterfaceIndex \$i -NextHop '10.1.0.1' " in script, "another program's route by another hop is not ours")
        assertTrue("if (\$?) { 'route ' + \$p }" in script, "said to be removed only when it was")
        assertTrue("{ 'left route 203.0.113.77/32' }" in script, "and looked for a second time")
        assertTrue("'left firewall '" in script && "'left name rule '" in script)
        assertTrue("'203.0.113.77/32'" in script)
        journal.clear()
        assertNull(journal.read())
    }

    private val moved = PhysicalRoute(alias = "Wi-Fi", index = 7, gateway = "192.168.1.1")

    @Test fun aMoveOfTheWayOutTakesTheOldSparedRoutesAndLaysThemOnTheNewOne() {
        val old = listOf(WindowsRouteRecord("203.0.113.77/32", 12, "10.1.0.1"), WindowsRouteRecord("198.51.100.5/32", 12, "10.1.0.1"))
        val move = WindowsTunController.planSparedMove(old, moved, addresses = null)
        assertEquals(old, move.remove, "no route stays on the old interface")
        assertEquals(
            listOf(WindowsRouteRecord("203.0.113.77/32", 7, "192.168.1.1"), WindowsRouteRecord("198.51.100.5/32", 7, "192.168.1.1")),
            move.add,
        )
        assertTrue(move.keep.isEmpty())
        val script = WindowsTunController.moveSparedScript(move, moved)
        assertTrue("Remove-NetRoute -DestinationPrefix '203.0.113.77/32' -InterfaceIndex 12 -NextHop '10.1.0.1' -Confirm" in script, "another program's route by another hop is not ours: $script")
        assertTrue("New-NetRoute -DestinationPrefix '203.0.113.77/32' -InterfaceIndex 7 -NextHop '192.168.1.1'" in script)
        assertTrue(script.indexOf("Remove-NetRoute") < script.indexOf("New-NetRoute"), "the old go first")
        assertFalse("§" in script)
    }

    /** A later line's server that has its route already costs the system no question. */
    @Test fun aServerIsLeftOutsideOnceWhileItIsTheOnlyOne() = with(WindowsTunController) {
        val one = WindowsTunRecord("Ghostlane-Tun", routes = listOf(WindowsRouteRecord("203.0.113.77/32", 12, "10.1.0.1")))
        assertTrue(one.sparesOnly(listOf("203.0.113.77")))
        assertFalse(one.sparesOnly(listOf("192.0.2.9")), "another server's")
        assertFalse(one.copy(routes = emptyList()).sparesOnly(listOf("203.0.113.77")), "a session that began in a room has none")
        val two = one.copy(routes = one.routes + WindowsRouteRecord("192.0.2.9/32", 12, "10.1.0.1"))
        assertFalse(two.sparesOnly(listOf("203.0.113.77")), "the line before is not left out beside it")
        assertTrue(two.sparesOnly(listOf("192.0.2.9", "203.0.113.77")), "a line of two servers")
    }

    @Test fun aReResolvedSetReplacesTheOldOneAndOneAlreadyThereStays() {
        val old = listOf(WindowsRouteRecord("203.0.113.77/32", 7, "192.168.1.1"), WindowsRouteRecord("198.51.100.5/32", 7, "192.168.1.1"))
        val move = WindowsTunController.planSparedMove(old, moved, addresses = listOf("203.0.113.77", "192.0.2.9", "100.64.3.4", "not-an-address"))
        assertEquals(listOf(WindowsRouteRecord("203.0.113.77/32", 7, "192.168.1.1")), move.keep)
        assertEquals(listOf(WindowsRouteRecord("198.51.100.5/32", 7, "192.168.1.1")), move.remove)
        assertEquals(listOf(WindowsRouteRecord("192.0.2.9/32", 7, "192.168.1.1")), move.add, "the tunnel's own answer is no server's address")
    }

    @Test fun aServerOnThisMachineGetsNoRoute() {
        assertFalse(WindowsTunController.wantsRoute("127.0.0.1"), "Windows lays such a route once and never removes it")
        assertFalse(WindowsTunController.wantsRoute("127.0.0.9"))
        val own = java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>().map { it.hostAddress }
        assertTrue(own.isNotEmpty() && own.none(WindowsTunController::wantsRoute), "$own: by the gateway none of them is reached")
        assertTrue(WindowsTunController.wantsRoute("203.0.113.77"))
        val move = WindowsTunController.planSparedMove(emptyList(), moved, addresses = listOf("127.0.0.1", "203.0.113.77"))
        assertEquals(listOf(WindowsRouteRecord("203.0.113.77/32", 7, "192.168.1.1")), move.add)
    }

    @Test fun aRouteThatIsThereAlreadyIsSaidAndNotAnError() {
        val route = WindowsRouteRecord("203.0.113.77/32", 12, "10.1.0.1")
        val script = WindowsTunController.routesUpScript(WindowsTunPlan(socksPort = 1), physical, listOf(route))
        val key = "-DestinationPrefix '203.0.113.77/32' -InterfaceIndex 12 -NextHop '10.1.0.1'"
        assertTrue("try { New-NetRoute $key " in script && "catch { if (-not (Get-NetRoute $key " in script, script)
        assertEquals(setOf("203.0.113.77/32"), WindowsTunController.routesFound("found the route 203.0.113.77/32\r\nsomething else\r\n"))
        assertTrue(WindowsTunController.routesFound("").isEmpty())
        assertTrue("'found the route 203.0.113.77/32'" in script)
    }

    @Test fun nothingUsableToResolveKeepsTheAddressesAndAnUnmovedRouteIsLeftAlone() {
        val old = listOf(WindowsRouteRecord("203.0.113.77/32", 12, "10.1.0.1"))
        val fake = WindowsTunController.planSparedMove(old, moved, addresses = listOf("100.64.0.9", "100.127.255.1"))
        assertEquals(listOf(WindowsRouteRecord("203.0.113.77/32", 7, "192.168.1.1")), fake.add)
        val same = WindowsTunController.planSparedMove(old, physical, addresses = null)
        assertTrue(same.remove.isEmpty() && same.add.isEmpty() && same.keep == old)
        val gatewayOnly = WindowsTunController.planSparedMove(old, physical.copy(gateway = "10.1.0.254"), null)
        assertEquals(old, gatewayOnly.remove, "the same interface with another next hop is moved too")
        assertTrue(WindowsTunController.isTunnelAnswer("100.64.0.1") && !WindowsTunController.isTunnelAnswer("100.128.0.1"))
    }

    @Test fun whereTheCoreServesTheAdapterItsNamesRangeIsRoutedInAndNoAddressIsAdded() {
        val served = WindowsTunPlan(socksPort = 1, engine = EngineTunnel(WindowsTunController.ADAPTER))
        val script = WindowsTunController.routesUpScript(served, physical, emptyList())
        assertTrue("'198.18.0.0/16'" in script && "'198.19.0.0/16'" in script, script)
        assertFalse("'100.64.0.0/11'" in script, "hev's range is not the core's")
        assertFalse("New-NetIPAddress" in script, "the adapter comes with its addresses")
        assertTrue("'::/1', '8000::/1'" in script, "IPv6 is claimed all the same")
        assertTrue(WindowsTunController.isTunnelAnswer("198.19.255.254"))
        assertFalse(WindowsTunController.isTunnelAnswer("198.20.0.1") || WindowsTunController.isTunnelAnswer("198.17.0.1"))
    }

    @Test fun aJournalNamesTheProgramAsEarlierRunsDidAndTakesTheEngineForTheTunnels() {
        val folder = "C:\\Program Files\\Ghostlane Runtime"
        val file = java.nio.file.Files.createTempFile("windows-tun", ".json")
        try {
            java.nio.file.Files.writeString(
                file,
                """{"adapter":"Ghostlane-Tun","hev":"C:\\Program Files\\Ghostlane Runtime\\hev.exe","hevPid":42}""",
            )
            assertEquals(42, WindowsTunJournal(file) { folder }.read()?.programPid)
        } finally {
            java.nio.file.Files.deleteIfExists(file)
        }
        assertTrue(isInProgramDirectory("$folder\\ghostlane-engine.exe", folder))
        assertFalse(isInProgramDirectory("$folder\\other.exe", folder))
    }
}
