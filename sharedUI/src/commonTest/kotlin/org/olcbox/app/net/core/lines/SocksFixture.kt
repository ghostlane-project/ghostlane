package org.olcbox.app.net.core.lines

import org.olcbox.app.net.core.CoreCase
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreLineFixture

/** A SOCKS5 proxy with a login, made up. The one with none is [SocksTest]'s. */
object SocksFixture : CoreLineFixture {
    override val line: CoreLine = Socks

    override val cases: List<CoreCase> = listOf(
        CoreCase("socks", "socks5://socks-user:socks-pass@192.0.2.1:1080#socks"),
    )
}
