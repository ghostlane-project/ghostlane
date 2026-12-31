package org.olcbox.app.net.core.lines

import org.olcbox.app.net.core.CoreCase
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreLineFixture

/** A WireGuard peer with every value a link says, and AmneziaWG ones of its first versions and the third. The keys are bytes of 1 to 4. */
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
        CoreCase(
            "amneziawg-3",
            "$SERVER&keepalive=22-30&jc=5&jmin=10&jmax=50&s1=98&s2=61&s3=42&s4=27&h1=1234567&h2=2234567&h3=3234567&h4=4234567" +
                "&headerprotectionkey=BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ%3D&contentpaddingaddition=10-100" +
                "&rekeyaftertime=100-120&rekeytimeout=3-7&rejectaftertime=150-180&keepalivetimeout=5-15" +
                "&maxhandshakeattempts=15-20&randomtrailers=on&disablecookies=on#amneziawg-3",
        ),
    )
}
