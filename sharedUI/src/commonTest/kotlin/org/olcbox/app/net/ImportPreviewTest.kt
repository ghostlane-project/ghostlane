package org.olcbox.app.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImportPreviewTest {
    @Test fun aListAddressShowsItsHostInFull() {
        val preview = ImportPreview.of("https://User:pw@Lists.Example.test:8443/sub?token=1#x")
        assertEquals(ImportPreview.Kind.List, preview.kind)
        assertEquals("lists.example.test:8443", preview.host)
    }

    @Test fun aLookAlikeNameIsShownAsWritten() {
        assertEquals("xn--exmple-cua.test", ImportPreview.of("https://xn--exmple-cua.test/a").host)
        assertEquals("examp1e.test", ImportPreview.of("http://examp1e.test").host)
    }

    @Test fun aServerLinkIsAServerWithItsHost() {
        val preview = ImportPreview.of("vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443?security=reality#DE")
        assertEquals(ImportPreview.Kind.Server, preview.kind)
        assertEquals("1.2.3.4:443", preview.host)
    }

    @Test fun aHiddenLinkHasNoHostToShow() {
        val preview = ImportPreview.of("olcrtc://crypt1/AAAA")
        assertEquals(ImportPreview.Kind.Hidden, preview.kind)
        assertNull(preview.host)
        assertEquals(ImportPreview.Kind.Hidden, ImportPreview.of("happ://crypt5/AAAA").kind)
    }
}
