package org.olcbox.app.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SharedTextTest {
    @Test
    fun linksAndAddressesAreTaken() {
        for (text in listOf(
            "vless://uuid@example.com:443?type=tcp#name",
            "hysteria2://pass@example.com:443",
            "ss://YWVzOnB3@example.com:8388",
            "olcrtc://crypt1/abcdef",
            "https://example.com/sub/token",
            "happ://add/https://example.com/sub"
        )) {
            assertEquals(text, SharedText.importPayload("  $text\n"), text)
        }
    }

    @Test
    fun anImportLinkGivesItsPayload() {
        assertEquals(
            "https://example.com/list",
            SharedText.importPayload(ImportLink.schemeLink("https://example.com/list"))
        )
    }

    @Test
    fun linesOfServerLinksAreTakenWhole() {
        val two = "vless://a@example.com:443\ntrojan://b@example.org:443"
        assertEquals(two, SharedText.importPayload(two))
    }

    @Test
    fun anythingElseIsNotAServerList() {
        for (text in listOf(
            "",
            "Hello, how are you?",
            "Look at this https://example.com/article",
            "https://",
            "vless://",
            "ftp://example.com/x",
            "vless://a@example.com:443\nsee you tomorrow",
            "https://example.com/a\nhttps://example.com/b",
            "x".repeat(100_000)
        )) {
            assertNull(SharedText.importPayload(text), text.take(60))
        }
    }
}
