package org.olcbox.app.net

import org.olcbox.app.data.datasource.ListReader
import org.olcbox.app.data.datasource.MAX_LIST_SERVERS
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TUIC, AnyTLS, WireGuard with AmneziaWG and MASQUE in other clients' configs:
 * Xray's JSON, sing-box's with its endpoints, Clash's YAML, a `.conf` and
 * `vpn://`. Each server is read back from its link, which is what the app
 * keeps. `vectors/configs.json` holds the links themselves.
 */
class NativeConfigsTest {
    private val uuid = "00010203-0405-0607-0809-0a0b0c0d0e0f"
    private val private = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="
    private val public = "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI="
    private val preShared = "AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM="

    private fun servers(config: String): List<OutboundSpec> {
        val links = assertNotNull(ServerConfigs.linksOf(config), config)
        return links.map { assertNotNull(LinkParser.parse(it), it) }
    }

    private inline fun <reified T : OutboundSpec> only(config: String): T {
        val spec = servers(config).single()
        assertTrue(spec is T, "$spec")
        return spec
    }

    private fun clash(proxy: String): String = "proxies:\n- $proxy\n"

    private fun singBox(outbound: String): String = """{"outbounds":[$outbound]}"""

    @Test fun aWgQuickFileIsAServerForEachPeer() {
        val conf = """
            # made by a panel
            [Interface]
            PrivateKey = $private
            Address = 10.8.0.2/32, fd00::2/128
            DNS = 1.1.1.1, home.lan
            MTU = 1280
            PostUp = iptables -A FORWARD
            Jc = 4
            Jmin = 40
            Jmax = 70
            H1 = 100-200
            I1 = <b 0xc7><r 16>

            # Name = Berlin
            [Peer]
            PublicKey = $public
            PresharedKey = $preShared
            AllowedIPs = 0.0.0.0/0
            AllowedIPs = ::/0
            Endpoint = [2001:db8::1]:51820
            PersistentKeepalive = 25   # seconds

            [Peer]
            PublicKey = $preShared
            Endpoint = vpn.example:443

            [Peer]
            PublicKey = $public
            AllowedIPs = 10.0.0.0/8
        """.trimIndent()
        val (first, second) = servers(conf).map { it as OutboundSpec.WireGuard }
        assertEquals("Berlin", first.tag)
        assertEquals("2001:db8::1" to 51820, first.host to first.port)
        assertEquals(private, first.secretKey)
        assertEquals(public, first.publicKey)
        assertEquals(preShared, first.preSharedKey)
        assertEquals(listOf("10.8.0.2/32", "fd00::2/128"), first.address)
        assertEquals(listOf("1.1.1.1"), first.dns)
        assertEquals(1280, first.mtu)
        assertEquals(25..25, first.keepAlive)
        assertEquals(listOf("0.0.0.0/0", "::/0"), first.allowedIps)
        assertEquals("<b 0xc7><r 16>", first.amnezia?.i1)
        assertEquals("100-200", first.amnezia?.h1)
        assertTrue(first.obfuscated)
        assertNull(first.unsupported)
        // A peer the file names nowhere goes by its host; one with no endpoint is no server.
        assertEquals("vpn.example", second.tag)
        assertEquals(emptyList(), second.allowedIps)
    }

    @Test fun aCommentBesideAPeerNamesIt() {
        fun peer(before: String = "", after: String = "", at: Int = 1) =
            "${before}[Peer]\n${after}PublicKey = $public\nEndpoint = $at.example:1\n\n"
        val conf = "[Interface]\n# Key for a phone\n# Bouncing = 3\nPrivateKey = $private\n\n" +
            peer(before = "# DE Berlin #2\n") + peer(after = "# CH#10\n") + peer(before = "# about the next one\n\n", at = 3) +
            peer(after = "# PresharedKey = none\n", at = 4) + peer(before = "# above\n", after = "# below\n# Name = said\n", at = 5) +
            peer(before = "#\n", after = "\n# not beside it\n", at = 6)
        assertEquals(
            listOf("DE Berlin #2", "CH#10", "3.example", "4.example", "said", "6.example"),
            servers(conf).map { it.tag },
        )
    }

    @Test fun aConfFileIsKnownByItsFirstSectionAndNeverReadAsLinks() {
        assertNull(ServerConfigs.linksOf("PrivateKey = $private\n[Interface]"))
        assertNull(ServerConfigs.linksOf("[Peer]\nPublicKey = $public\nEndpoint = a.example:1"))
        assertEquals(emptyList(), ServerConfigs.linksOf("[interface]\nPrivateKey = $private"))
        // A key that is none is kept and said, not dropped.
        val broken = only<OutboundSpec.WireGuard>("\uFEFF[Interface]\r\nPrivateKey = x\r\n[Peer]\r\nPublicKey = $public\r\nEndpoint = a.example:1\r\n")
        assertEquals(BROKEN_PRIVATE_KEY, broken.unsupported)
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test fun aListShowsEveryPeerOfAVpnKeyAndOneLineThatHoldsNone() {
        val conf = "[Interface]\nPrivateKey = $private\n[Peer]\nPublicKey = $public\nEndpoint = a.example:1\n" +
            "[Peer]\nPublicKey = $public\nEndpoint = b.example:2\n"
        val key = "vpn://" + Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(conf.encodeToByteArray())
        val read = assertNotNull(ListReader.read("$key\nvpn://AAAAv3jaq1ZK\n"))
        assertEquals(listOf("a.example", "b.example"), read.bundle.locations.map { LinkParser.parse(it.rawLink.orEmpty())?.host })
        assertEquals(1, read.refusedLines.damaged)
    }

    @Test fun aConfPastTheListsBoundIsCutAtIt() {
        val peer = "[Peer]\nPublicKey = $public\nEndpoint = a.example:1\n"
        val conf = "[Interface]\nPrivateKey = $private\n" + peer.repeat(MAX_LIST_SERVERS + 5)
        assertEquals(MAX_LIST_SERVERS, ServerConfigs.linksOf(conf)?.size)
        // Each link carries the interface's values: together they stay within a list's size.
        val long = "[Interface]\nPrivateKey = $private\nI1 = ${"a".repeat(16_000)}\n" + peer.repeat(MAX_LIST_SERVERS)
        val links = assertNotNull(ServerConfigs.linksOf(long))
        assertTrue(links.sumOf { it.length } <= 4 shl 20, "${links.size}")
        assertTrue(links.isNotEmpty())
    }

    @Test fun clashNamesEveryKind() {
        val tuic = only<OutboundSpec.Tuic>(
            clash(
                "{name: t, type: tuic, server: a.example, port: 443, uuid: $uuid, password: p, alpn: [h3], sni: s.example, " +
                    "skip-cert-verify: true, reduce-rtt: true, congestion-controller: cubic, udp-relay-mode: quic, fingerprint: ab}",
            ),
        )
        assertEquals(TlsSpec("s.example", true, null, listOf("h3"), "ab"), tuic.tls)
        assertEquals(Triple("cubic", "quic", true), Triple(tuic.congestion, tuic.udpRelayMode, tuic.zeroRtt))
        assertEquals("t", tuic.tag)
        // A token is version 4's: kept, and refused with words.
        val old = only<OutboundSpec.Tuic>(clash("{name: t4, type: tuic, server: a.example, port: 443, token: abc}"))
        assertEquals(ProxyLinks.TUIC_VERSION_4, old.unsupported)

        val anytls = only<OutboundSpec.AnyTls>(
            clash("{name: a, type: anytls, server: a.example, port: 8443, password: p, sni: s.example, client-fingerprint: firefox, alpn: [h2], idle-session-timeout: 40}"),
        )
        assertEquals("firefox", anytls.tls.fingerprint)
        assertEquals(listOf("h2"), anytls.tls.alpn)
        val reality = only<OutboundSpec.AnyTls>(
            clash("{name: r, type: anytls, server: a.example, port: 1, password: p, sni: s.example, reality-opts: {public-key: k, short-id: ab}}"),
        )
        assertEquals("k" to "ab", reality.reality?.publicKey to reality.reality?.shortId)

        val wireguard = only<OutboundSpec.WireGuard>(
            clash(
                "{name: w, type: wireguard, server: a.example, port: 51820, ip: 10.0.0.2, ipv6: 'fd00::2', private-key: $private, " +
                    "public-key: $public, pre-shared-key: $preShared, allowed-ips: ['0.0.0.0/0'], reserved: [1, 2, 3], mtu: 1400, " +
                    "persistent-keepalive: 15, dns: [1.1.1.1], amnezia-wg-option: {jc: 3, h1: 5, i1: '<r 4>'}}",
            ),
        )
        assertEquals(listOf("10.0.0.2", "fd00::2"), wireguard.address)
        assertEquals(listOf(1, 2, 3), wireguard.reserved)
        assertEquals(preShared, wireguard.preSharedKey)
        assertEquals(listOf("1.1.1.1"), wireguard.dns)
        assertEquals(1400 to 15..15, wireguard.mtu to wireguard.keepAlive)
        assertEquals(Triple(3, "5", "<r 4>"), Triple(wireguard.amnezia?.jc, wireguard.amnezia?.h1, wireguard.amnezia?.i1))
        val third = only<OutboundSpec.WireGuard>(
            clash(
                "{name: w, type: wireguard, server: a.example, port: 51820, ip: 10.0.0.2, private-key: $private, public-key: $public, " +
                    "amnezia-wg-option: {version: 3, s1: 12, s2: 13, s3: 14, s4: 15, header-protection-key: $preShared, " +
                    "content-padding-addition: 10-100, rekey-timeout: 5, random-trailers: true, disable-cookies: false}}",
            ),
        )
        assertEquals(
            Amnezia(
                s1 = 12, s2 = 13, s3 = 14, s4 = 15, headerProtectionKey = preShared, contentPaddingAddition = "10-100",
                rekeyTimeout = "5", randomTrailers = true,
            ),
            third.amnezia,
        )
        assertNull(third.unsupported)

        val peers = servers(
            clash(
                "{name: w, type: wireguard, ip: 10.0.0.2, private-key: $private, reserved: AQID, peers: [" +
                    "{server: a.example, port: 1, public-key: $public}, {server: b.example, port: 2, public-key: $public}]}",
            ),
        )
        assertEquals(listOf("a.example", "b.example"), peers.map { it.host })
        assertEquals(listOf(1, 2, 3), (peers[0] as OutboundSpec.WireGuard).reserved)

        val masque = only<OutboundSpec.Masque>(
            clash("{name: m, type: masque, server: a.example, port: 443, username: u, password: p, network: h2, sni: s.example, path: /m}"),
        )
        assertEquals("u" to "p", masque.user to masque.pass)
        assertTrue(masque.overTcp)
        val warp = only<OutboundSpec.Masque>(clash("{name: warp, type: masque, server: a.example, port: 443, private-key: k, public-key: k}"))
        assertEquals(ProxyLinks.MASQUE_WARP, warp.unsupported)
    }

    @Test fun whatNoLinkSaysIsLeftOutOfClashForTheseKindsToo() {
        for (extra in listOf("dialer-proxy: other", "certificate: ./c.pem", "ech-opts: {enable: true}")) {
            assertEquals(emptyList(), ServerConfigs.linksOf(clash("{name: t, type: tuic, server: a.example, port: 1, uuid: $uuid, password: p, $extra}")))
        }
        assertEquals(emptyList(), ServerConfigs.linksOf(clash("{name: t, type: tuic, server: a.example, port: 1}")))
        assertEquals(emptyList(), ServerConfigs.linksOf(clash("{name: w, type: wireguard, server: a.example, port: 1}")))
    }

    @Test fun singBoxNamesEveryKindAndItsEndpoints() {
        val tls = """"tls":{"enabled":true,"server_name":"s.example","alpn":["h3"],"insecure":true}"""
        val tuic = only<OutboundSpec.Tuic>(
            singBox("""{"type":"tuic","tag":"t","server":"a.example","server_port":443,"uuid":"$uuid","password":"p","congestion_control":"new_reno","udp_relay_mode":"native","zero_rtt_handshake":true,"heartbeat":"10s",$tls}"""),
        )
        assertEquals(Triple("newreno", "native", true), Triple(tuic.congestion, tuic.udpRelayMode, tuic.zeroRtt))
        assertEquals(TlsSpec("s.example", true, null, listOf("h3")), tuic.tls)

        val anytls = only<OutboundSpec.AnyTls>(
            singBox("""{"type":"anytls","tag":"a","server":"a.example","server_port":443,"password":"p","tls":{"enabled":true,"server_name":"s.example","utls":{"enabled":true,"fingerprint":"safari"},"reality":{"enabled":true,"public_key":"k","short_id":"ab"}}}"""),
        )
        assertEquals("safari", anytls.tls.fingerprint)
        assertEquals("k", anytls.reality?.publicKey)
        assertEquals(emptyList(), ServerConfigs.linksOf(singBox("""{"type":"anytls","server":"a.example","server_port":443,"password":"p"}""")))

        val older = only<OutboundSpec.WireGuard>(
            singBox("""{"type":"wireguard","tag":"w","server":"a.example","server_port":51820,"local_address":["10.0.0.2/32"],"private_key":"$private","peer_public_key":"$public","pre_shared_key":"$preShared","reserved":[1,2,3],"mtu":1300}"""),
        )
        assertEquals("a.example", older.host)
        assertEquals(preShared, older.preSharedKey)
        assertEquals(listOf("10.0.0.2/32"), older.address)

        val endpoints = """{"endpoints":[{"type":"wireguard","tag":"ep","address":["10.0.0.3/32"],"private_key":"$private","peers":[{"address":"b.example","port":2,"public_key":"$public","allowed_ips":["0.0.0.0/0"],"persistent_keepalive_interval":20,"reserved":[4,5,6]}]}]}"""
        val endpoint = only<OutboundSpec.WireGuard>(endpoints)
        assertEquals("b.example" to 2, endpoint.host to endpoint.port)
        assertEquals("ep", endpoint.tag)
        assertEquals(20..20, endpoint.keepAlive)
        assertEquals(listOf(4, 5, 6), endpoint.reserved)
        assertNull(ServerConfigs.linksOf("""{"endpoints":[{"type":"tailscale"}]}"""))
    }

    @Test fun xrayNamesEveryKindInTheCoresOwnShapes() {
        val tuic = only<OutboundSpec.Tuic>(
            singBox("""{"protocol":"tuic","tag":"proxy","settings":{"address":"a.example","port":443,"uuid":"$uuid","password":"p","congestion":"cubic","zeroRtt":true},"streamSettings":{"network":"tuic","security":"tls","tlsSettings":{"serverName":"s.example","allowInsecure":true}}}"""),
        )
        assertEquals("cubic" to true, tuic.congestion to tuic.zeroRtt)
        assertTrue(tuic.tls.insecure)
        val anytls = only<OutboundSpec.AnyTls>(
            singBox("""{"protocol":"anytls","settings":{"address":"a.example","port":443,"password":"p"},"streamSettings":{"network":"raw","security":"reality","realitySettings":{"serverName":"s.example","password":"k","shortId":"ab"}}}"""),
        )
        assertEquals("k", anytls.reality?.publicKey)
        val wireguard = only<OutboundSpec.WireGuard>(
            singBox("""{"protocol":"wireguard","settings":{"secretKey":"$private","address":["10.0.0.2"],"mtu":1400,"reserved":[1,2,3],"remoteDNS":["9.9.9.9"],"peers":[{"publicKey":"$public","endpoint":"a.example:51820","keepAlive":5,"allowedIPs":["0.0.0.0/0"]},{"publicKey":"$public"}],"amnezia":{"jc":4,"h1":"5-9"}}}"""),
        )
        assertEquals("a.example" to 51820, wireguard.host to wireguard.port)
        assertEquals(listOf("9.9.9.9"), wireguard.dns)
        assertEquals("5-9", wireguard.amnezia?.h1)
        val masque = only<OutboundSpec.Masque>(
            singBox("""{"protocol":"masque","settings":{"address":"a.example","port":443},"streamSettings":{"network":"masque","security":"tls","tlsSettings":{"serverName":"s.example","alpn":["h2"]},"masqueSettings":{"path":"/m","host":"h.example","user":"u","pass":"p","headers":{"B":"2","A":"1"}}}}"""),
        )
        assertEquals(mapOf("A" to "1", "B" to "2"), masque.headers)
        assertEquals("h.example", masque.authority)
        // A mask the server would have to share is one no link says.
        assertEquals(
            emptyList(),
            ServerConfigs.linksOf(singBox("""{"protocol":"tuic","settings":{"address":"a.example","port":1,"uuid":"$uuid","password":"p"},"streamSettings":{"finalmask":{"udp":[{"type":"salamander","settings":{"password":"x"}}]}}}""")),
        )
    }

    @Test fun aConfigOfTheWrongShapesIsReadWithoutAThrow() {
        val pieces = listOf(
            "{", "}", "[", "]", ":", ",", "\"", "outbounds", "endpoints", "protocol", "type", "wireguard", "tuic", "masque",
            "settings", "peers", "endpoint", "tls", "headers", "a.example:1", "1", "null", "true", "proxies:", "\n- ",
            "[Interface]", "[Peer]", "=", "#", " ", "Endpoint", "PrivateKey", "😀",
        )
        val random = Random(2)
        repeat(3000) {
            val text = List(random.nextInt(30)) { pieces.random(random) }.joinToString("")
            ServerConfigs.linksOf(text)?.forEach { LinkParser.parse(it) }
        }
        val deep = """{"outbounds":[{"protocol":"masque","settings":{"address":"a.example","port":1},"streamSettings":{"masqueSettings":{"headers":""" +
            "{\"a\":".repeat(50) + "1" + "}".repeat(50) + "}}}]}"
        ServerConfigs.linksOf(deep)
    }
}
