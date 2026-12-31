package org.olcbox.app.net.core.lines

import org.olcbox.app.net.core.CoreCase
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreLineFixture

/** A WireGuard peer with every value a link says, and an AmneziaWG one. The keys are bytes of 1, 2 and 3. */
object WireGuardFixture : CoreLineFixture {
    private const val SERVER = "wireguard://AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE%3D@127.0.0.1:51820" +
        "?publickey=AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI%3D&address=10.0.0.2%2F32"

    override val line: CoreLine = WireGuard

    override val cases: List<CoreCase> = listOf(
        CoreCase(
            "wireguard",
            "$SERVER%2Cfd00%3A%3A2%2F128&presharedkey=AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM%3D&dns=1.1.1.1" +
                "&mtu=1380&keepalive=25&reserved=1%2C2%2C3&allowedips=0.0.0.0%2F0%2C%3A%3A%2F0#wireguard",
        ),
        CoreCase(
            "amneziawg",
            "$SERVER&jc=4&jmin=40&jmax=70&s1=15&s2=20&h1=100000-200000&h2=300000&h3=400000&h4=500000" +
                "&i1=%3Cb%200xc700000001%3E%3Cr%2016%3E#amneziawg",
        ),
    )
}
