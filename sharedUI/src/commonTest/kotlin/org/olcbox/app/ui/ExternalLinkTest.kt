package org.olcbox.app.ui

import org.olcbox.app.ui.features.home.browsableLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What Android and the desktop hand to the system browser from a list's buttons: web addresses only. */
class ExternalLinkTest {
    @Test fun aWebAddressIsHandedOnAsItWas() {
        assertEquals("https://seller.example/renew?a=1", browsableLink("https://seller.example/renew?a=1"))
        assertEquals("http://seller.example/", browsableLink("http://seller.example/"))
        assertEquals("HTTPS://seller.example/", browsableLink("  HTTPS://seller.example/ "))
    }

    @Test fun anythingElseIsNotOpened() {
        assertNull(browsableLink("javascript:alert(1)"))
        assertNull(browsableLink("file:///etc/passwd"))
        assertNull(browsableLink("intent://x#Intent;scheme=a;end"))
        assertNull(browsableLink("tg://resolve?domain=x"))
        assertNull(browsableLink("seller.example"))
        assertNull(browsableLink("https://"))
        assertNull(browsableLink(""))
    }

    @Test fun anAddressWithASpaceOrAControlCharacterIsNotOpened() {
        assertNull(browsableLink("https://seller.example/a b"))
        assertNull(browsableLink("https://seller.example/a\nb"))
        assertNull(browsableLink("https://seller.example/a\u007fb"))
    }

    @Test fun anAddressWithCredentialsIsNotOpened() {
        assertNull(browsableLink("https://user:pw@seller.example/"))
    }
}
