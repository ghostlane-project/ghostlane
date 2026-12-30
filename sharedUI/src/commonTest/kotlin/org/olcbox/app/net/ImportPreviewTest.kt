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

    @Test fun aNameCloseToAnotherIsShownAsWritten() {
        assertEquals("xn--exmple-cua.test", ImportPreview.of("https://xn--exmple-cua.test/a").host)
        assertEquals("examp1e.test", ImportPreview.of("http://examp1e.test").host)
    }

    @Test fun aServerLinkIsAServerWithItsHost() {
        val preview = ImportPreview.of("vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443?security=reality#DE")
        assertEquals(ImportPreview.Kind.Server, preview.kind)
        assertEquals("1.2.3.4:443", preview.host)
    }

    // The question before an import has to name where the list comes from, not
    // the app the button was made for.
    @Test fun aLinkMadeForAnotherAppShowsTheListsHost() {
        val clash = ImportPreview.of("clash://install-config?url=https%3A%2F%2Flists.example.test%2Fs%2Fabc&name=x")
        assertEquals(ImportPreview.Kind.List, clash.kind)
        assertEquals("lists.example.test", clash.host)
        assertEquals("lists.example.test", ImportPreview.of("happ://add/https://lists.example.test/s/abc").host)
    }

    @Test fun aHiddenLinkHasNoHostToShow() {
        val preview = ImportPreview.of("olcrtc://crypt1/AAAA")
        assertEquals(ImportPreview.Kind.Hidden, preview.kind)
        assertNull(preview.host)
        assertEquals(ImportPreview.Kind.Hidden, ImportPreview.of("happ://crypt5/AAAA").kind)
    }

    @Test fun aListOfSeveralServersNamesHowManyAndEveryHost() {
        val text = listOf(
            "vless://11111111-1111-1111-1111-111111111111@a.example.test:443?security=reality#A",
            "vless://11111111-1111-1111-1111-111111111111@b.example.test:443?security=reality#B",
            "vless://11111111-1111-1111-1111-111111111111@a.example.test:8443?security=reality#C",
        ).joinToString("\n")
        val preview = ImportPreview.of(text)
        assertEquals(3, preview.count)
        assertEquals(listOf("a.example.test:443", "b.example.test:443", "a.example.test:8443"), preview.hosts)
        assertEquals(1, ImportPreview.of("vless://11111111-1111-1111-1111-111111111111@a.example.test:443#A").count)
    }

    /** A list's address may name a spare one behind `#`: the question names both hosts. */
    @Test
    fun aSpareAddressIsNamedBesideTheMainOne() {
        val preview = ImportPreview.of(
            "https://sub.example.test/abc#Name?fallback-url=https%3A%2F%2Fspare.example.test%2Fabc"
        )
        assertEquals("sub.example.test", preview.host)
        assertEquals("spare.example.test", preview.spareHost)
        assertNull(ImportPreview.of("https://sub.example.test/abc#Name").spareHost)
    }
}
