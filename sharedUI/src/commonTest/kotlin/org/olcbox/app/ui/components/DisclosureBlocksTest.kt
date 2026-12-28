package org.olcbox.app.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DisclosureBlocksTest {

    /**
     * The one test that matters here. The disclosure is a legally required notice
     * and this parser exists only to re-format it; a bug that dropped a paragraph
     * would remove part of that notice and the screen would look perfectly fine.
     */
    @Test
    fun everyLineOfTheSourceSurvivesTheParse() {
        val parsed = disclosureBlocks(DISCLOSURE_BODY)
        val rebuilt = parsed.flatMap { block ->
            listOfNotNull(block.heading) + block.paragraphs
        }
        val original = DISCLOSURE_BODY.split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }
        assertEquals(original, rebuilt)
    }

    @Test
    fun theOpeningSentenceHasNoHeadingOverIt() {
        val first = disclosureBlocks(DISCLOSURE_BODY).first()
        assertNull(first.heading)
        assertTrue(first.paragraphs.single().startsWith("Ghostlane connects using"))
    }

    @Test
    fun theHeadingsAreTheThreeTheTextIsWrittenIn() {
        assertEquals(
            listOf("WHAT IT DOES", "WHAT THIS APP DOES WITH IT", "WHERE YOUR TRAFFIC GOES"),
            disclosureBlocks(DISCLOSURE_BODY).mapNotNull { it.heading }
        )
    }

    /**
     * The rule from the 4.3 work: this string is commonMain and iOS renders it, so
     * it must not name a platform, and the word "subscription" cost two 3.1.1
     * rejections.
     */
    @Test
    fun theDisclosureNamesNoPlatformAndSellsNothing() {
        val text = DISCLOSURE_BODY.lowercase()
        listOf("android", "ios", "iphone", "ipad", "subscription", "subscribe").forEach { word ->
            assertTrue(word !in text, "the disclosure must not say \"$word\"")
        }
    }

    /**
     * A refresh names the device to the list's provider, and the privacy
     * policy and both stores' privacy answers say so: this notice says the
     * same, and no longer that nothing identifying is sent.
     */
    @Test
    fun theDisclosureSaysWhatAListsProviderIsTold() {
        listOf("random identifier", "device model", "system version", "count the devices on one list", "olcRTC server").forEach { words ->
            assertTrue(words in DISCLOSURE_BODY, "the disclosure does not say \"$words\"")
        }
        listOf("Nothing is collected", "anything identifying you").forEach { claim ->
            assertTrue(claim !in DISCLOSURE_BODY, "the disclosure still says \"$claim\"")
        }
    }

    /**
     * A new install may start with its country's sites direct, so the notice
     * does not say that everything goes to the server.
     */
    @Test
    fun theDisclosureSaysWhatGoesDirect() {
        assertTrue("except what the routing setting sends direct" in DISCLOSURE_BODY)
        assertTrue("nowhere else" !in DISCLOSURE_BODY)
    }

    @Test
    fun aParagraphWithNoHeadingAboveItStillBecomesABlock() {
        val blocks = disclosureBlocks("One line.\n\nTWO\n\nThree.")
        assertEquals(2, blocks.size)
        assertNull(blocks[0].heading)
        assertEquals(listOf("One line."), blocks[0].paragraphs)
        assertEquals("TWO", blocks[1].heading)
        assertEquals(listOf("Three."), blocks[1].paragraphs)
    }

    @Test
    fun aLongShoutedSentenceIsProseRatherThanAHeading() {
        // Length is what separates "WHAT IT DOES" from a paragraph someone wrote in
        // capitals; without the bound the whole thing would render as an eyebrow.
        val blocks = disclosureBlocks(
            "THIS IS A VERY LONG LINE WRITTEN ENTIRELY IN CAPITAL LETTERS INDEED."
        )
        assertNull(blocks.single().heading)
        assertEquals(1, blocks.single().paragraphs.size)
    }

    @Test
    fun inAScriptWithoutCaseAShortSentenceIsStillProse() {
        // Chinese and Persian have no lower case, so "no lower-case letter" holds for
        // every line; a paragraph is told from a heading by ending like a sentence.
        val zh = disclosureBlocks("第一句。\n\n它的作用\n\n流量是加密的。")
        assertEquals(listOf(null, "它的作用"), zh.map { it.heading })
        assertEquals(listOf(listOf("第一句。"), listOf("流量是加密的。")), zh.map { it.paragraphs })
        val fa = disclosureBlocks("کار آن چیست\n\nترافیک رمزگذاری می‌شود.")
        assertEquals("کار آن چیست", fa.single().heading)
        assertEquals(listOf("ترافیک رمزگذاری می‌شود."), fa.single().paragraphs)
    }
}
