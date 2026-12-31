package org.olcbox.app.net.core.lines

import org.olcbox.app.net.core.CoreCase
import org.olcbox.app.net.core.CoreFixtures
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreLineFixture

/** AnyTLS over TLS and over Reality, each by a link as providers hand them out. */
object AnyTlsFixture : CoreLineFixture {
    private const val SERVER = "anytls://anytls-fixture-password@127.0.0.1:443/?sni=anytls.example.com&fp=chrome"

    override val line: CoreLine = AnyTls

    override val cases: List<CoreCase> = listOf(
        CoreCase("anytls", "$SERVER#anytls"),
        CoreCase("anytls-reality", "$SERVER&security=reality&pbk=${CoreFixtures.PUBLIC_KEY}&sid=0123abcd#anytls-reality"),
    )
}
