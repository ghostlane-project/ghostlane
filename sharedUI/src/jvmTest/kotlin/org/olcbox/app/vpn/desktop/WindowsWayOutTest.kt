package org.olcbox.app.vpn.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which adapter a Windows machine leaves by, chosen from the default routes it lists. */
class WindowsWayOutTest {
    private val cable = "Ethernet|14|192.168.10.1|25|Connected|True"

    /** Off its network. Its route is still in the table, and comes first by its metric. */
    private val offline = "Wireless network|19|192.168.1.1|5|Disconnected|False"
    private val wifi = "Wi-Fi|7|192.168.1.1|50|Connected|False"

    private val machine = WindowsWayOut()

    /** [line] as it reads with the tunnel up: Windows then names the tunnel, which is none of these. */
    private fun hidden(line: String) = line.replace("|True", "|False")

    private fun ways(vararg lines: String) = WindowsWayOut.parse(lines.joinToString("\r\n"))

    private fun choose(vararg lines: String, inUse: String? = null): String? = machine.choose(ways(*lines), inUse)?.alias

    @Test fun aLineIsOneDefaultRoute() {
        assertEquals(
            listOf(
                DefaultWay(PhysicalRoute("Ethernet", 14, "192.168.10.1"), metric = 25, connected = true, system = true),
                DefaultWay(PhysicalRoute("Wireless network", 19, "192.168.1.1"), metric = 5, connected = false),
            ),
            ways("a warning of the system's", cable, offline, "")
        )
        assertEquals(emptyList(), ways("", "Ethernet|x|192.168.10.1|25|Connected|True", "Ethernet 2|12|10.1.0.1"))
    }

    @Test fun anAdapterThatIsNotConnectedIsNoWayOut() {
        assertEquals("Ethernet", choose(offline, cable))
        assertEquals("Ethernet", choose(offline, hidden(cable), inUse = "Ethernet"), "nor with the tunnel up")
        assertEquals("Ethernet", choose(offline, hidden(cable), inUse = "Wireless network"), "a line whose adapter lost its network moves")
        assertNull(choose(offline), "with no other there is none")
        assertNull(choose())
    }

    /** What Windows itself leaves by is a way out, whatever it says of the adapter's connection. */
    @Test fun theAdapterWindowsTakesIsTheWayOutWhateverItsConnection() {
        assertEquals("Mobile", choose("Mobile|21|0.0.0.0|45|Disconnected|True", hidden(cable)))
    }

    /** Its gateway does not answer: Windows takes the next one, and the table still shows it first. */
    @Test fun aWayWindowsPassedOverIsNotTakenOnceTheTunnelHidesWhatWindowsTakes() {
        val silent = "Wi-Fi|7|192.168.1.1|5|Connected|False"
        assertEquals("Ethernet", choose(silent, cable))
        repeat(3) { assertEquals("Ethernet", choose(silent, hidden(cable), inUse = "Ethernet"), "nothing has moved") }
        assertEquals("Wi-Fi", choose(silent, inUse = "Ethernet"), "with the cable out it is all there is")
        assertEquals("Ethernet", choose(silent.replace("|Connected", "|Disconnected"), hidden(cable), inUse = "Ethernet"))
        assertEquals("Wi-Fi", choose(silent, hidden(cable), inUse = "Ethernet"), "it went away and came back: another network")
    }

    @Test fun whatWasPassedOverInOneSessionSaysNothingOfTheNext() {
        val silent = "Wi-Fi|7|192.168.1.1|5|Connected|False"
        assertEquals("Ethernet", choose(silent, cable))
        assertEquals("Wi-Fi", choose(silent, hidden(cable)), "another program's tunnel hides what Windows takes")
        assertEquals("Wi-Fi", choose(silent.replace("False", "True"), hidden(cable)))
        assertEquals("Wi-Fi", choose(silent, hidden(cable), inUse = "Wi-Fi"))
    }

    /** One metric for two adapters is ordinary: a cable at 1 Gbit/s and a wireless link above 2. */
    @Test fun ofTwoAlikeTheOneWindowsTakesIsTheWayOutAndStaysIt() {
        val alike = "Wi-Fi|7|192.168.1.1|25|Connected|True"
        assertEquals("Wi-Fi", choose(hidden(cable), alike))
        repeat(3) { assertEquals("Wi-Fi", choose(hidden(cable), hidden(alike), inUse = "Wi-Fi")) }
        assertEquals("Ethernet", choose(cable, hidden(alike)))
        repeat(3) { assertEquals("Ethernet", choose(hidden(cable), hidden(alike), inUse = "Ethernet")) }
    }

    @Test fun withTheTunnelUpALowerMetricIsAMove() {
        assertEquals("Wi-Fi", choose(wifi.replace("False", "True")))
        assertEquals("Wi-Fi", choose(wifi, inUse = "Wi-Fi"))
        assertEquals("Ethernet", choose(wifi, hidden(cable), inUse = "Wi-Fi"), "a cable was plugged in")
        assertEquals("Ethernet", choose(wifi, hidden(cable), inUse = "Ethernet"))
        assertEquals("Wi-Fi", choose(wifi, inUse = "Ethernet"), "and pulled out")
    }

    @Test fun theLogSaysTheWayOutAndWhatWasPassedOver() {
        fun said(vararg lines: String) = ways(*lines).let { WindowsWayOut.said(it, machine.choose(it)) }
        assertEquals(
            "Windows leaves by Ethernet (192.168.10.1); passed over: Wireless network (192.168.1.1, not connected), Wi-Fi (192.168.1.1)",
            said(offline, cable, wifi)
        )
        assertEquals("Windows leaves by Ethernet (192.168.10.1)", said(cable))
        assertEquals("Windows has no way out; passed over: Wireless network (192.168.1.1, not connected)", said(offline))
        assertEquals("Windows has no way out", said())
    }

    @Test fun theScriptAsksForAllTheChoiceStandsOn() {
        val script = WindowsTunController.PHYSICAL_ROUTE_SCRIPT
        val asked = listOf("0.0.0.0/0", "Find-NetRoute", "ConnectionState", "RouteMetric", "InterfaceMetric", "'Olcbox'", "-notlike 'Ghostlane-*'")
        assertEquals(emptyList(), asked.filterNot { it in script })
    }
}
