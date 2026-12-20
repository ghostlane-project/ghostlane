package org.olcbox.app.ui.render

import org.olcbox.app.net.CustomRules
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.IosCoreFixtures
import org.olcbox.app.net.IosCoreLine
import org.olcbox.app.net.Routing
import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.CoreFixtures
import org.olcbox.app.vpn.desktop.WindowsTunController
import org.olcbox.app.vpn.desktop.WindowsTunPlan
import java.io.File
import kotlin.test.Test

class GoldenDumpRenderTest {
    @Test fun dump() {
        val dir = File(System.getenv("OLCBOX_RENDER_DIR") ?: return)
        val reality = IosCoreFixtures.spec(IosCoreLine.RealityVision)
        val dns = DirectDns.Servers(listOf("10.20.30.40"))
        dir.resolve("golden-global.txt").writeText(CoreConfig.build(reality, CoreFixtures.login, Routing.Global))
        dir.resolve("golden-tunnel-rules.txt").writeText(
            CoreConfig.build(reality, CoreFixtures.login, Routing.Rules("/unused", dns, Routing.Policy.Tunnel, CustomRules.of(listOf("direct.example"), listOf("tunnel.example"))))
        )
        dir.resolve("golden-hev.txt").writeText(WindowsTunController.hevConfig(WindowsTunPlan(socksPort = 4321, username = "gl", password = "pw")))
        dir.resolve("golden-hev-bare.txt").writeText(WindowsTunController.hevConfig(WindowsTunPlan(socksPort = 4321)))
    }
}
