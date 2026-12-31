package org.olcbox.app.net

import org.olcbox.app.data.datasource.ListReader
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A `vpn://` key as AmneziaVPN shares a server: what its app keeps of it, packed by zlib. */
class AmneziaKeyTest {
    /**
     * A server with three ways to it: OpenVPN, Xray and the one in use,
     * AmneziaWG as the app sets it up today. The keys are bytes of 1 to 4.
     */
    private val shared = "vpn://AAAIJnjajRVrb-I48K9Eo_2YUOfFI1pWYttK5ap2ubIf7lSjyiQD9TXYkWNeV-W_n8YBWqRWV1Dkeb88nnmFXCsrpEJTQ_" +
        "b4-oZCBmKl8F8pAl2h2lQKfDhC2SuUorZPuVYLuYQMXjm0MIeMQ15KVJZzZXClLXoRizusE4ZxZ8ChgabxP3a0M2IPPrjjIxdSzf" +
        "VaFTWnUDmUsraonMcw6nUY-eDgc6i0sRyykPVZn1Cjrc516SRrnb_UTqpGa6VakrVXDuui4pBZs8ammfkcSr1sGaVelrjBVhuN0Y" +
        "ZD43PQa3sWzZmXTYn1R142Cnf2oCCKwjipjMNZhd4ySJLY57Cu0Ry9oMrNvrJSt3krrdApLEq9dZSdLevAVGYXbGTtxHwOsnA8xl" +
        "jIIhYHLGFpwLqsF7A-GwRMsDnLWcGQLTg0s2ZGCdbWoFhNz-JXaLfavDhrNq-ccYOilHZ_LriQaommMlLZtiWejV61oVbreSnzW9" +
        "w7xmg5vvzid6in2aC5F2Qs47Ddbju4E6uqxE6uV63IszZ2fEhZhPOWWMkCzV-O2F5gjfnaSNuGcUiCQ9PMGvDdBUAGSRKDD9YIVR" +
        "PlyV0yZJT7520stssIfBDb5f89lMexsmgWIscZ52rUNoQ39ELW6XfCTnQRR5yrq_upN_S-TR7Gd6OHv5-u7qe-9216ffnr_uqAc6" +
        "4mRm6ExVvce0Nv9Of1zy9-Q87VH7k39FICVlI59w4WOyITPA29oTfoExR5Q68bEhR7Qy-h-KaJN_SiHufqhuTCKE7Sbi-gc9B3ZF" +
        "KKWjKhpBm_oYkzdETHZOO78aIf3-ce2_XTPnN9237tr9sddONu3l300m7C4m7cXXQLdpLLGcvf64QsFYyxJCnSftyLez_IDcVEZ3" +
        "w4k8OZtucNigLNxGiLOT23trA_v15ZKuylVhaVnYiikGo5KgpJploHD_iC-9HCovktV-iqzoIwYkcWUfXaUqmCniP-g7k9U0hZEP" +
        "ZJ4RaxEqXc4JtSGoR0o3didyNUUT-LFxxZi6vKugZLg9aTUIVe_TZClmiIoRU1nKzFvMRLrV8knqicq8cJoqFWnRzfMDXb11_w0D" +
        "Uq1s_CYHHQ3t5dffEj7VFZ6i0W4wmFxdzMZxfM97LsgvK5VkWlpaICvBupWTxIQ-rUCZraLQ17qpjrzCAmZTcnnnVtT9Plk7HszP" +
        "nHPfckq3YHHR4trbjTAHGihB62w9OGQtCKWJ3ww9myLmi2zHwocCHWpb38fMQUWOdGunUAGdztvXY6EkfVIWQQdty_JUSO4NYk-L" +
        "DQZiXsWzyRf8odsveZQ_Mfc5uMGQ"

    /** A key of Amnezia's own service: nothing in it another app could reach. */
    private val service = "vpn://AAAAy3icbc0xDsIwDIXhq6A3h4UxGztC3CCKUlMsSBw5CVCq3h2FSp0Y7f9J3wyf2QVJVx5hZxTSJwdyWaVKkAcs_GuE2U" +
        "KdMvVnTPRhv89KkVuEQSukLkhLVScXZOir8wmLgW_15gZffQc6d6cJFu_eVtk9SQtLgj0YDFSCcq6_G8cV2l02KPlIf8LyBf5mR8" +
        "8="

    private fun servers(key: String): List<OutboundSpec> =
        WgQuick.linksOfKey(key).orEmpty().map { link -> assertNotNull(LinkParser.parse(link), link) }

    @Test fun aServerIsReadTheWayInUseFirst() {
        val (inUse, other) = servers(shared).also { assertEquals(2, it.size) }
        inUse as OutboundSpec.WireGuard
        assertNull(inUse.unsupported)
        assertEquals("My server", inUse.tag)
        assertEquals("203.0.113.9" to 39512, inUse.host to inUse.port)
        assertEquals(listOf("10.8.1.2/32"), inUse.address)
        assertEquals(listOf("1.1.1.1", "1.0.0.1"), inUse.dns)
        assertEquals(22..30, inUse.keepAlive)
        assertEquals(
            Amnezia(
                jc = 5, jmin = 10, jmax = 50, s1 = 98, s2 = 61, s3 = 42, s4 = 27,
                h1 = "1234567-1234987", h2 = "2234567", h3 = "3234567", h4 = "4234567",
                i1 = "<r 2><b 0x858000010001000000000669636c6f756403636f6d0000010001c00c000100010000105a00044d583737>",
                headerProtectionKey = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ=",
                rekeyAfterTime = "100-120", rekeyTimeout = "3-7", rejectAfterTime = "150-180",
                keepaliveTimeout = "5-15", maxHandshakeAttempts = "15-20", randomTrailers = true, disableCookies = true,
            ),
            inUse.amnezia,
        )
        other as OutboundSpec.Vless
        assertEquals("My server", other.tag)
        assertEquals("203.0.113.9" to 443, other.host to other.port)
        assertEquals("www.example.com", other.sni)
    }

    @Test fun oneLinkIsTheWayInUseAndAListShowsThemAll() {
        assertTrue(LinkParser.parse(shared) is OutboundSpec.WireGuard)
        val read = assertNotNull(ListReader.read("$shared\n"))
        assertEquals(listOf(39512, 443), read.bundle.locations.map { LinkParser.parse(it.rawLink.orEmpty())?.port })
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test fun aKeyThatIsNotPackedIsReadTheSame() {
        val bytes = Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(shared.removePrefix("vpn://"))
        val text = assertNotNull(Inflate.zlib(bytes, 4, 1 shl 20))
        val plain = "vpn://" + Base64.UrlSafe.encode(text)
        assertEquals(WgQuick.linksOfKey(shared), WgQuick.linksOfKey(plain))
    }

    @Test fun aKeyWithNoServerInItIsNone() {
        assertNull(WgQuick.linksOfKey(service))
        assertNull(LinkParser.parse(service))
        // Cut short, it is no key either.
        for (cut in listOf(1, 5, 40, 400)) assertNull(WgQuick.linksOfKey(shared.dropLast(cut)), "$cut")
        assertNull(WgQuick.linksOfKey("vpn://" + "A".repeat(400)))
    }
}
