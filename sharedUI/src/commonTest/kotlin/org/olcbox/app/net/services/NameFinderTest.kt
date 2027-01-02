package org.olcbox.app.net.services

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NameFinderTest {
    private val finder = NameFinder(listOf("New Jersey" to 1, "Jersey" to 2, "New" to 3, "德国" to 4, "без VPN" to 5, "VPN" to 6, "2GIS" to 7))

    @Test fun aTextIsTakenApartIntoWords() {
        assertEquals(listOf("new", "york", "2"), NameFinder.words("🇺🇸 New-York #2"))
        assertEquals(listOf("без", "vpn"), NameFinder.words("♻️ БезVPN"))
        assertEquals(listOf("德", "国", "01"), NameFinder.words("德国01"))
        assertEquals(listOf("все", "еще"), NameFinder.words("ВСЁ ещё"))
        assertEquals(listOf("کره", "جنوبی"), NameFinder.words("كرهٔ جنوبي"))
        assertEquals(emptyList(), NameFinder.words("🇩🇪 — ⚡️"))
    }

    @Test fun theLongestNameStandsAndEachOnce() {
        assertEquals(listOf(1), finder.allIn("New Jersey"))
        assertEquals(listOf(3, 2), finder.allIn("New, or Jersey"))
        assertEquals(listOf(5, 6, 4), finder.allIn("БезVPN, vpn 德国节点"))
        assertEquals(listOf(7), finder.allIn("2 gis"))
        assertEquals(emptyList(), finder.allIn("Jerseys newest"))
    }

    @Test fun aWholeNameIsNothingMore() {
        assertEquals(1, finder.whole("🏝 new  jersey"))
        assertNull(finder.whole("New Jersey 2"))
        assertNull(finder.whole(""))
    }
}
