package org.olcbox.app.net.core.lines

import org.olcbox.app.net.core.CoreCase
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreLineFixture

/** TUIC version 5 by a link as providers hand it out. */
object TuicFixture : CoreLineFixture {
    private const val USER = "00010203-0405-0607-0809-0a0b0c0d0e0f:tuic-fixture-password"

    override val line: CoreLine = Tuic

    override val cases: List<CoreCase> = listOf(
        CoreCase("tuic", "tuic://$USER@127.0.0.1:443?congestion_control=bbr&sni=tuic.example.com&alpn=h3#tuic"),
    )
}
