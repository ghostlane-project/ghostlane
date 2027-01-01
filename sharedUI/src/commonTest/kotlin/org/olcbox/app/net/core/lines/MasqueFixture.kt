package org.olcbox.app.net.core.lines

import org.olcbox.app.net.core.CoreCase
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreLineFixture

/** MASQUE with a login, over HTTP/3 at a path of its own and over HTTP/2 with an authority and a header of its own. */
object MasqueFixture : CoreLineFixture {
    private const val SERVER = "127.0.0.1:443?security=tls&sni=masque.example.com"

    override val line: CoreLine = Masque

    override val cases: List<CoreCase> = listOf(
        CoreCase("masque", "masque://user:masque-fixture-password@$SERVER&path=%2Fmasque#masque"),
        CoreCase(
            "masque-h2",
            "masque://user:masque-fixture-password@$SERVER&alpn=h2&host=cdn.example.com" +
                "&headers=%7B%22X-Key%22%3A%22value%22%7D#masque-h2",
        ),
    )
}
