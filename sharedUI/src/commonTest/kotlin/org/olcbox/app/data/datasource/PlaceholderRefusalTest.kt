package org.olcbox.app.data.datasource

import org.olcbox.app.data.model.DeviceRefusal
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The one placeholder line some panels write in place of a list when they turn
 * a device away: a URI at an address no server has, its reason in `announce`
 * or, without one, in its fragment. The kind is read from the reason.
 */
@OptIn(ExperimentalEncodingApi::class)
class PlaceholderRefusalTest {

    private fun encoded(text: String) = Base64.Default.encode(text.encodeToByteArray())

    private val realServer = "vless://5b7b5726-4b18-43fa-9af1-875fa647ae05@lab.example:24443?encryption=none" +
        "&flow=xtls-rprx-vision&fp=chrome&pbk=iRUMZf2EgCxTU3ohmlwDmOlMrbBDs9QHdtiysnI1Shk&security=reality" +
        "&sid=ab12cd34&sni=example.com&type=tcp#lab-vless-labclient"

    @Test
    fun theReasonIsTheAnnounceAndTheKindIsReadFromIt() {
        val line = encoded("socks://192.0.2.1:1#x\n")
        assertEquals(PlaceholderRefusal(DeviceRefusal.LimitReached, "Device limit reached"), placeholderRefusal(line, "Device limit reached"))
        assertEquals(PlaceholderRefusal(DeviceRefusal.Blocked, "Device blocked"), placeholderRefusal(line, "Device blocked"))
        assertEquals(PlaceholderRefusal(DeviceRefusal.NotSupported, "HWID required"), placeholderRefusal(line, "HWID required"))
        // Trimmed and compared without case; the reason is shown as it came, trimmed.
        assertEquals(PlaceholderRefusal(DeviceRefusal.Blocked, "device BLOCKED"), placeholderRefusal(line, "  device BLOCKED "))
        // A reason the app does not know reads as the limit, and is still the reason.
        assertEquals(PlaceholderRefusal(DeviceRefusal.LimitReached, "Lab: no place"), placeholderRefusal(line, "Lab: no place"))
    }

    @Test
    fun withoutAnAnnounceTheReasonIsTheFragmentPercentDecoded() {
        val line = encoded("socks://192.0.2.1:1#Device%20blocked\n")
        assertEquals(PlaceholderRefusal(DeviceRefusal.Blocked, "Device blocked"), placeholderRefusal(line, null))
        assertEquals(PlaceholderRefusal(DeviceRefusal.Blocked, "Device blocked"), placeholderRefusal(line, ""))
    }

    @Test
    fun theBodyIsDecodedAsAnImportDecodesIt() {
        val plain = "socks://192.0.2.1:1#Device%20limit%20reached\n"
        assertEquals(DeviceRefusal.LimitReached, placeholderRefusal(plain, null)?.kind)
        assertEquals(DeviceRefusal.LimitReached, placeholderRefusal(encoded(plain), null)?.kind)
        assertEquals(DeviceRefusal.LimitReached, placeholderRefusal(encoded(plain).trimEnd('='), null)?.kind)
        assertEquals(DeviceRefusal.LimitReached, placeholderRefusal("\n$plain\r\n", null)?.kind)
    }

    @Test
    fun anyUriAtAPlaceholderAddressCounts() {
        for (line in listOf(
            "vless://00000000-0000-0000-0000-000000000000@0.0.0.0:1?type=tcp#Limit%20of%20devices%20reached",
            "socks://192.0.2.1:1#a",
            "socks://192.0.2.255:1#a",
            "socks://192.0.2.0#a",
            "trojan://pw@192.0.2.77:443/path#a"
        )) {
            assertEquals(true, placeholderRefusal(line, null) != null, line)
        }
    }

    @Test
    fun aRealServerOrAnotherAddressOrMoreThanOneLineIsNoRefusal() {
        for (body in listOf(
            realServer,
            "socks://198.51.100.1:1#Device%20blocked",
            "socks://192.0.3.1:1#a",
            "socks://192.0.2.256:1#a",
            "socks://192.0.2.1.5:1#a",
            "socks://10.0.0.1:1#a",
            "socks://127.0.0.1:1#a",
            "socks://example.com:1#a",
            "socks://192.0.2.1:1#a\nsocks://192.0.2.1:1#a",
            "socks://192.0.2.1:1#a\n$realServer",
            "not a uri at all",
            "",
            "   "
        )) {
            assertNull(placeholderRefusal(body, null), body)
            assertNull(placeholderRefusal(encoded(body), null), body)
        }
    }
}
