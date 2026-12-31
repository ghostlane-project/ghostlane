package org.olcbox.app.vpn

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Nothing on the JVM drives the Android service, and the order in which it
// hands the tun to the core is what keeps two readers off it and leaves no
// moment without an interface. So the service is read as text, as
// OlcboxVpnServiceNativeRunTest reads it (jvmTest names both files as inputs).
class OlcboxVpnServiceCoreTunnelTest {
    private fun source(path: String) = File(path).readText()
        .replace(Regex("""/\*[\s\S]*?\*/"""), "")
        .replace(Regex("""(?m)(^|[ \t])//.*$"""), "")

    private val service = source("src/androidMain/kotlin/org/olcbox/app/vpn/service/OlcboxVpnService.kt")
    private val session = source("src/androidMain/kotlin/org/olcbox/app/vpn/service/engine/RustEngineSession.kt")

    private fun member(name: String): String {
        val headers = Regex("""\n    (?:\w+ )*fun $name\(""").findAll(service).toList()
        assertEquals(1, headers.size, "functions of the service named $name")
        val start = headers.single().range.first
        val end = service.indexOf("\n    }\n", start)
        assertTrue(end > start, "$name does not end where a function of the service ends")
        return service.substring(start, end)
    }

    private fun String.inOrder(vararg parts: String) {
        var from = 0
        for (part in parts) {
            val at = indexOf(part, from)
            assertTrue(at >= 0, "\"$part\" is missing or out of order")
            from = at + part.length
        }
    }

    @Test
    fun aFirstConnectStartsTheCoreThenTheInterfaceThenHandsItOver() {
        member("startFullTunnel").inOrder(
            "startTransport(",
            "currentTunSpec(engine.servesTunnel)",
            "establishSystemVpnTunnel(spec)",
            "adoptInterface(",
            "if (byCore) {",
            "handTunnelToCore(pfd",
            "} else {",
            "startTun2socks(pfd"
        )
    }

    @Test
    fun aCoreThatStartsAnewIsHandedTheInterfaceAgain() {
        member("startTransport").inOrder("coreHandover.coreChanged()", "engine.start(")
        member("stopMobile").inOrder("coreHandover.coreChanged()", "engine.stop()")
    }

    @Test
    fun tun2socksIsGoneBeforeTheCoreReadsTheInterface() {
        member("ensureBridge").inOrder("if (byCore) return stopBridge() && handTunnelToCore(pfd", "startTun2socks(")
    }

    @Test
    fun theCoreHasTheNewInterfaceBeforeTheOldOneIsClosed() {
        member("handOverInterface").inOrder(
            "establishSystemVpnTunnel(spec)",
            "adoptInterface(fresh",
            "if (kept && engine.servesTunnel) handTunnelToCore(fresh",
            "old.close()"
        )
        member("ensureBridge").inOrder("held.mtu != mtu", "stopBridge()", "handOverInterface(held.copy(mtu = mtu)")
    }

    // The core holds a duplicate of the descriptor: the interface is not gone, and
    // the screen may not say Disconnected, while that one is open.
    @Test
    fun aStopEndsTheCoreThatServesTheInterface() {
        member("stopVisibleVpnProcesses").inOrder("if (engine.servesTunnel) stopMobile()", "cleanupVpnInterface()")
    }

    @Test
    fun theCoreIsAskedWhoToRefuseWhenAnAppIsLeftOut() {
        member("coreFlowAdmission").inOrder("if (!leavesAppsOut(spec)) return null", "FlowOwner.admits(question, CoreTunnel.RESOLVER)")
    }

    @Test
    fun aLineInVpnModeIsBuiltToServeTheTunAndInProxyModeIsNot() {
        session.inOrder(
            "if (tun) {",
            "servesTunnel = true",
            "RustProxyMode.config(",
            "val tunnel = if (tun) RustTunnel(flowAdmission()) else null"
        )
    }
}
