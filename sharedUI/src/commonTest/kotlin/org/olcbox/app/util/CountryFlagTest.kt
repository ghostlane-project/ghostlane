package org.olcbox.app.util

import kotlin.test.Test
import kotlin.test.assertEquals

class CountryFlagTest {
    @Test
    fun aCountrysCodeIsItsFlagsTwoRegionalIndicators() {
        assertEquals("🇩🇪", flagOf("DE"))
        assertEquals("🇦🇿", flagOf("AZ"))
        assertEquals("🇿🇦", flagOf("ZA"))
    }

    @Test
    fun whatIsNotTwoCapitalsHasNoFlag() {
        for (code in listOf("", "D", "DEU", "de", "D1", "Дe", "D E")) {
            assertEquals("", flagOf(code), "\"$code\"")
        }
    }

    // Two capitals open many a name that is no country's, and two letters no font
    // joins into a flag are drawn as two letters in boxes beside a name that opens
    // with them already.
    @Test
    fun aCodeThatIsNoCountrysHasNoFlag() {
        for (code in listOf("VK", "WB", "XX", "ZZ", "AA", "OK")) {
            assertEquals("", flagOf(code), code)
        }
    }

    @Test
    fun theUnitedKingdomIsFoundUnderTheNamePeopleGiveIt() {
        assertEquals(flagOf("GB"), flagOf("UK"))
    }

    // Not countries, and every font has their flags.
    @Test
    fun theUnionsAndTheTerritoriesHaveTheirFlags() {
        for (code in listOf("EU", "UN", "XK", "HK", "TW", "PR")) {
            assertEquals(4, flagOf(code).length, code)
        }
    }

    // The flag a name is given is one the name's own parser reads back as its picture.
    @Test
    fun aFlagInFrontOfANameIsReadAsThatNamesPicture() {
        assertEquals(flagOf("GB") to "GB Direct", parseEmojiAndName("${flagOf("GB")} GB Direct"))
    }
}
