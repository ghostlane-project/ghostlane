package org.olcbox.app.crypt

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.GeneratedAppInfo
import org.olcbox.app.net.ImportLink
import org.olcbox.app.net.ImportPreview
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The links providers hide by themselves, against `vectors/crypt2.json`: made with Node's crypto, and RFC 7748's own two. */
@OptIn(ExperimentalStdlibApi::class)
class HiddenLinksTest {
    private val vector = Json.parseToJsonElement(File("src/commonTest/resources/vectors/crypt2.json").readText()).jsonObject

    private fun JsonObject.text(key: String): String? = get(key)?.jsonPrimitive?.contentOrNull

    private fun cases(key: String) = vector.getValue(key).jsonArray.map { it.jsonObject }

    @Test fun theCurveIsTheStandards() {
        for (case in cases("curve")) {
            val product = X25519.multiply(case.text("scalar")!!.hexToByteArray(), case.text("point")!!.hexToByteArray())
            assertEquals(case.text("product"), product.toHexString(), case.text("name"))
        }
        assertContentEquals(CryptCodec.decodeMaster(vector.text("public")!!), X25519.publicKey(CryptCodec.decodeMaster(vector.text("key")!!)!!))
    }

    @Test fun everyLinkOpensOrIsRefusedAsTheVectorSays() {
        for (case in cases("cases")) {
            val links = HiddenLinks(CryptCodec.decodeMaster(case.text("key") ?: vector.text("key")!!)!!)
            assertEquals(case.text("plain"), links.open(case.text("link")!!), case.text("name"))
        }
    }

    @Test fun itIsAnEncryptedLinkAndItsOwnPayload() {
        val link = cases("cases").first().text("link")!!
        assertTrue(CryptCodec.isCryptLink(link))
        assertEquals(link, ImportLink.payloadOf(link))
        assertEquals(link, ImportLink.unwrap("ghostlane://add/$link"))
        val preview = ImportPreview.of(link)
        assertEquals(ImportPreview.Kind.Hidden, preview.kind)
        assertNull(preview.host)
    }

    /** Android opens the app for the hosts the manifest names, and for no other. */
    @Test fun aTapOpensTheAppOnAndroid() {
        assertTrue("""<data android:host="crypt2" />""" in File("../androidApp/src/main/AndroidManifest.xml").readText())
    }

    /** Without the key, or with another, the build opens none; the key of a build that has one is the guide's. */
    @Test fun theKeyIsTheOneTheGuidePrints() {
        assertNull(HiddenLinks.default(baked = ""))
        assertNull(HiddenLinks.default(baked = vector.text("key")!!))
        if (GeneratedAppInfo.CRYPT_KEY_V2.isNotBlank()) assertNotNull(HiddenLinks.default(), "OLCBOX_CRYPT_KEY_V2 is not the private half of HiddenLinks.PUBLIC_KEY")
    }
}
