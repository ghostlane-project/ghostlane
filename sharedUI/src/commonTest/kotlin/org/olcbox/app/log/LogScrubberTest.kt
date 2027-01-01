package org.olcbox.app.log

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogScrubberTest {
    private val s = LogScrubber(salt = 12345L)

    @Test fun aPublicAddressBecomesATag() {
        val out = s.scrub("engine: dial tcp 198.51.100.1:443: i/o timeout")
        assertFalse(out.contains("198.51.100.1"), out)
        assertTrue(Regex("node#[0-9a-f]{12}").containsMatchIn(out), out)
        assertTrue(out.contains(":443: i/o timeout"), "the port and the error must survive: $out")
    }

    @Test fun aPublicIpv6BecomesATag() {
        val out = s.scrub("engine: dial tcp [2a01:4f8:c17:b8f::1]:443 failed")
        assertFalse(out.contains("2a01"), out)
        assertTrue(Regex("node#[0-9a-f]{12}").containsMatchIn(out), out)
    }

    @Test fun theSameHostReadsTheSameAndDifferentHostsDiffer() {
        val out = s.scrub("tried 198.51.100.1 then 198.51.100.2 then 198.51.100.1")
        val tags = Regex("node#[0-9a-f]{12}").findAll(out).map { it.value }.toList()
        assertEquals(3, tags.size, out)
        assertEquals(tags[0], tags[2], "one host must read the same throughout: $out")
        assertTrue(tags[0] != tags[1], "two hosts must not collapse into one: $out")
    }

    @Test fun localAddressesSurviveVerbatim() {
        // Most of what makes a log readable is local, and none of it is secret.
        for (line in listOf(
            "core ready on 127.0.0.1:1080",
            "socks5 server listening on 0.0.0.0:10808",
            "tun 172.19.0.1/30 up",
            "tun6 fdfe:dcba:9876::1/126 up",
            "gateway 192.168.1.1",
            "wg peer 10.66.66.2",
            "carrier nat 100.64.0.1",
            "self-assigned 169.254.1.1",
        )) {
            assertEquals(line, s.scrub(line), "a local address must not be tagged")
        }
    }

    @Test fun credentialsAndCapabilitiesGo() {
        assertEquals("start room=<id>", s.scrub("start room=a3f9c1e2-4b5d-6789-0abc-def012345678"))
        assertEquals("import <link>", s.scrub("import olcrtc://crypt1/AAAAbbbbCCCCdddd"))
        assertEquals("import <link>", s.scrub("import ghostlane://crypt2/AAAAbbbbCCCCdddd"))
        assertEquals("import <link>", s.scrub("import happ://crypt5/fzvdQQSl2kKPyNPhAeRV4WSh12xLFV8"))
        assertEquals("GET <host>/sub/x", s.scrub("GET sub.proofkit.org/sub/x"))
        assertEquals("GET <host>/api", s.scrub("GET proofkit.org/api"))
    }

    /** A relay line's room is its secret, as the password is: in a link and in a config. */
    @Test fun aRelaysRoomGoes() {
        for (line in listOf(
            "import hysteria2://pw@203.0.113.9:443?relay=dion:zzsecretzz#DE",
            "import hy2://pw@[2001:db8::1]:443?sni=s.example&relay=dion%3Azzsecretzz",
            "import hy2://pw@192.168.1.1:443?RELAY=dion:zzsecretzz&sni=s.example",
            "import hy2://pw@192.168.1.1:443?fm=%7B%22udp%22%3A%5B%7B%22type%22%3A%22relay%22%2C%22room%22%3A%22zzsecretzz%22%7D%5D%7D",
            "{\"type\":\"relay\",\"settings\":{\"service\":\"dion\",\"room\":\"zzsecretzz\"}}",
            "{\"room\": \"zz\\\"secretzz\"}",
        )) {
            val out = s.scrub(line)
            assertFalse(out.contains("secretzz"), out)
        }
        assertEquals("relay=<id>&sni=x", s.scrub("relay=dion:abc&sni=x"))
    }

    @Test fun anOrdinaryLineComesBackUntouched() {
        // The regressions that matter are the ones that eat text nobody was hiding.
        for (line in listOf(
            "2026-08-07 15:28:17 INFO tunnel established",
            "olcbox 1.0.270 (270) starting",
            "build 1.2.3.400 is not an address",
            "Packet tunnel up",
            "2026-12-23T11:01:43Z    104.2s  app footprint  130.2 MB  tick",
        )) {
            assertEquals(line, s.scrub(line), "nothing sensitive here — leave it alone")
        }
    }

    @Test fun destinationNamesBecomeStableSaltedTags() {
        val out = s.scrub("dial www.example.com:443 then www.example.com; fallback dns.google")
        assertFalse(out.contains("example.com"), out)
        assertFalse(out.contains("dns.google"), out)
        val tags = Regex("node#[0-9a-f]{12}").findAll(out).map { it.value }.toList()
        assertEquals(3, tags.size, out)
        assertEquals(tags[0], tags[1], "the same destination must remain correlatable: $out")
        assertTrue(tags[0] != tags[2], out)
    }

    @Test fun fileNamesPathsAndStackSymbolsSurvive() {
        for (line in listOf(
            "launchctl kickstart -k system/org.olcbox.app.desktopApp.tunneld",
            "java.io.FileNotFoundException: config.json",
            "github.com/sagernet/sing-box/route.(*Router).Start",
            "source App.kt and rules.srs then core.exe",
        )) {
            assertEquals(line, s.scrub(line), line)
        }
    }

    @Test fun punycodeAndUnicodeDestinationsAreScrubbedWhole() {
        for (host in listOf("xn--d1acpjx3f.xn--p1ai", "пример.рф", "例子.中国", "مثال.ايران")) {
            val out = s.scrub("dial $host:443")
            assertFalse(out.contains(host), out)
            assertTrue(Regex("node#[0-9a-f]{12}:443").containsMatchIn(out), out)
        }
    }

    @Test fun realitySniAndServerHostsAreScrubbedButRemainCorrelatable() {
        val out = s.scrub("server edge.example.net failed; reality sni www.example.com; retry edge.example.net")
        assertFalse(out.contains("edge.example.net"), out)
        assertFalse(out.contains("www.example.com"), out)
        val tags = Regex("node#[0-9a-f]{12}").findAll(out).map { it.value }.toList()
        assertEquals(3, tags.size, out)
        assertEquals(tags[0], tags[2], out)
    }

    @Test fun mixedCaseUrlAndMultilineDestinationsAreScrubbed() {
        val source = "failed GET https://WWW.Example.com/assets/x\n" +
            "next outbound to Api.Example.net:443\n(stack follows)"
        val out = s.scrub(source)
        assertFalse(out.contains("Example.com", ignoreCase = true), out)
        assertFalse(out.contains("Example.net", ignoreCase = true), out)
        assertFalse(out.contains("assets/x"), out)
        assertTrue(out.contains("https://node#"), out)
        assertTrue(out.contains("/<path>"), out)
        assertTrue(out.contains("\nnext outbound to node#"), out)
    }

    @Test fun uppercaseTopLevelDomainDoesNotBypassScrubbing() {
        val out = s.scrub("dial example.COM:443")
        assertFalse(out.contains("example.COM"), out)
        assertTrue(out.contains("node#"), out)
    }

    @Test fun knownServiceUrlStillLosesItsPath() {
        val out = s.scrub("GET https://api.proofkit.org/private/subscription-token")
        assertFalse(out.contains("subscription-token"), out)
        assertTrue(out.contains("/<path>"), out)
    }

    @Test fun localEndpointsInsideUrlsSurviveVerbatim() {
        // The URL rule has to agree with the bare-address rule: a loopback or LAN
        // endpoint names nothing about the user, and the port and path beside it
        // are what say which listener the line is about.
        for (line in listOf(
            "verify through socks5://127.0.0.1:10810",
            "PAC served at http://127.0.0.1:10809/proxy.pac",
            "router page http://192.168.1.1/status",
        )) {
            assertEquals(line, s.scrub(line), "a local URL must not be tagged")
        }
    }

    @Test fun aPublicAddressInsideAUrlReadsLikeTheBareOne() {
        val bare = s.scrub("dial 203.0.113.7").substringAfter("dial ")
        assertEquals("GET http://$bare:8080/<path>", s.scrub("GET http://203.0.113.7:8080/sub/token"))
    }

    @Test fun credentialsInAUrlNeverReachAnExport() {
        val out = s.scrub("upstream socks5://user:secret@relay.example.net:1080 refused")
        assertFalse(out.contains("secret"), out)
        assertFalse(out.contains("relay.example.net"), out)
        assertTrue(out.startsWith("upstream socks5://<credentials>@node#"), out)
        assertTrue(out.endsWith(":1080 refused"), out)
        // A local upstream keeps its address, and still loses the password.
        assertEquals(
            "upstream socks5://<credentials>@127.0.0.1:1080",
            s.scrub("upstream socks5://user:secret@127.0.0.1:1080")
        )
    }

    @Test fun ourOwnHostInsideAUrlStillReadsAsOurs() {
        assertEquals(
            "GET https://<host>/<path>",
            s.scrub("GET https://api.proofkit.org/private/subscription-token")
        )
    }

    @Test fun aDifferentSaltGivesADifferentTag() {
        // Otherwise a tag is a confirmation oracle: guess the address, compute the tag.
        val line = "dial 198.51.100.1"
        assertTrue(
            s.scrub(line) != LogScrubber(salt = 999L).scrub(line),
            "tags must not be comparable across installs"
        )
    }

    @Test fun theTransportStateMarkersSurvive() {
        // These exact strings decide reconnect — handleRtcLine (IosVpnManager),
        // OlcboxVpnService and DesktopVpnManager all match on them. The scrubber runs
        // after those parsers today, and this test is what keeps a future refactor
        // from quietly breaking reconnect by moving it earlier.
        for (marker in listOf(
            "socks5 server listening on 127.0.0.1:1080",
            "ice connection state changed: connected",
            "peer connection state changed: connected",
            "ice connection state changed: failed",
            "peer connection state changed: closed",
            "network is unreachable",
            "use of closed network connection",
            "read/write on closed pipe",
        )) {
            assertEquals(marker, s.scrub(marker), "a state marker must pass through intact")
        }
    }

    @Test fun aServersLinkLeavesWholeWithItsKeys() {
        // A base64 key holds `/`, and an IPv6 host leaves the query to the other rules.
        for (link in listOf(
            "wireguard://AAAA/BBBB+CCCC=@[2001:db8::1]:51820?publickey=DDDD%3D#home",
            "WG://AAAA%2FBBBB@server.example:51820?publickey=DDDD&presharedkey=EEEE",
            "awg://AAAA/BBBB@198.51.100.7:51820?publickey=DDDD",
            "amneziawg://secretkey@server.example:1?publickey=DDDD",
            "vpn://W0ludGVyZmFjZV0KUHJpdmF0ZUtleSA9",
            "tuic://00000000-0000-0000-0000-000000000000:hunter2@[2001:db8::1]:443",
            "anytls://hunter2@10.0.0.1:443?sni=server.example",
            "masque://me:hunter2@192.168.1.1:443",
        )) {
            val out = s.scrub("could not read $link, skipped")
            assertEquals("could not read <link> skipped", out, link)
        }
    }
}
