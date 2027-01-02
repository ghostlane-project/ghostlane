package org.olcbox.app.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a Clash config says for a whole list of whether certificates are checked, put into each kind of link. */
class CertificateCheckTest {
    private val uuid = "55555555-5555-5555-5555-555555555555"

    private fun waived(link: String): Boolean = when (val spec = LinkParser.parse(link)) {
        is OutboundSpec.Vless -> spec.insecure
        is OutboundSpec.Trojan -> spec.tls.insecure
        is OutboundSpec.Hysteria2 -> spec.insecure
        is OutboundSpec.Tuic -> spec.tls.insecure
        is OutboundSpec.AnyTls -> spec.tls.insecure
        is OutboundSpec.Masque -> spec.tls.insecure
        is OutboundSpec.Vmess -> spec.tls!!.insecure
        else -> error("no certificate in $spec")
    }

    private fun vmess(more: String = "") =
        "vmess://" + kotlin.io.encoding.Base64.Default.encode(
            """{"v":"2","ps":"DE","add":"a.example.com","port":443,"id":"$uuid","net":"ws","tls":"tls","path":"/x"$more}""".encodeToByteArray()
        )

    private val links = listOf(
        "vless://$uuid@a.example.com:443?security=tls&type=ws&path=%2Fx" to "vless://$uuid@a.example.com:443?security=tls&allowInsecure=1&type=ws&path=%2Fx",
        "trojan://p@a.example.com:443" to "trojan://p@a.example.com:443?insecure=1",
        "hysteria2://p@a.example.com:443/?sni=b.example.com" to "hysteria2://p@a.example.com:443/?insecure=1&sni=b.example.com",
        "hy2://p@a.example.com:443" to "hy2://p@a.example.com:443?allow_insecure=1",
        "tuic://$uuid:p@a.example.com:443?sni=b.example.com" to "tuic://$uuid:p@a.example.com:443?sni=b.example.com&skip-cert-verify=1",
        "anytls://p@a.example.com:443" to "anytls://p@a.example.com:443?insecure=1",
        "masque://a.example.com:443" to "masque://a.example.com:443?allowInsecure=true",
        vmess() to vmess(""","allowInsecure":"1"""")
    )

    @Test fun everyKindOfLinkIsSaidBothWays() {
        for ((strict, lax) in links) {
            for (name in listOf("", "#DE%20%C2%B7%20a%3Fb%26insecure%3D1")) {
                val named = if (strict.startsWith("vmess")) "" else name
                assertFalse(waived(strict + named), strict)
                assertTrue(waived(lax + named), lax)
                assertTrue(waived(withCertificateCheck(strict + named, waived = true)), strict)
                assertFalse(waived(withCertificateCheck(lax + named, waived = false)), lax)
                // Said twice it is said once, and nothing else of the line changes.
                assertEquals(LinkParser.parse(lax + named), LinkParser.parse(withCertificateCheck(lax + named, waived = true)))
                assertEquals(LinkParser.parse(strict + named), LinkParser.parse(withCertificateCheck(lax + named, waived = false)))
            }
        }
    }

    @Test fun whereThereIsNoCertificateNothingIsWaived() {
        // The core refuses a line under Reality that asks for it.
        for (link in listOf(
            "anytls://p@a.example.com:443?security=reality&pbk=key&sni=b.example.com#DE",
            "vless://$uuid@a.example.com:443?pbk=key&sni=b.example.com#DE",
            "ss://YWVzLTEyOC1nY206cA@a.example.com:1#DE",
            "socks5://a.example.com:1#DE",
            "wireguard://key@a.example.com:1?publickey=k#DE",
            "vmess://broken",
        )) assertEquals(link, withCertificateCheck(link, waived = true), link)
    }
}
