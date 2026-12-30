package org.olcbox.app.ui.render

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.plan_ends_in_days
import org.jetbrains.compose.resources.getPluralString
import org.olcbox.app.ui.components.kit.pkTied
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The row of a server with a caption, the band after a failed connection with
 * the provider's support, and the words of a list's end.
 */
@OptIn(ExperimentalTestApi::class)
class CaptionAndContactTest {
    private val phone = Phone("iphone", 393, 852)
    private val caption = "For video and calls, up to 1 Gbit, a spare for the evenings"
    private val support = "https://t.me/example"

    private val captioned = BoardFixture.Scene(
        connected = false, seats = false, selectedId = BoardFixture.CAPTIONED, caption = caption,
        folded = setOf(BoardFixture.OUR_LIST)
    )
    private val failed = BoardFixture.Scene(
        connected = false, seats = false, selectedId = BoardFixture.CAPTIONED, notice = BoardFixture.NOTICE,
        contactUrl = support, folded = setOf(BoardFixture.OUR_LIST)
    )

    @Test fun theCaptionStandsInPlaceOfTheProtocolsNameOnOneLine() {
        fun texts(scene: BoardFixture.Scene) = measuredOn(phone, { BoardFixture.Home(scene) }) { laidTexts() }
        val without = texts(captioned.copy(caption = null)).map { it.text }
        val long = "$caption and for the nights"
        val with = texts(captioned.copy(caption = long))
        val line = with.single { it.text == long }
        assertEquals(1, line.layout.lineCount, "a long caption takes more than a line")
        assertTrue(line.layout.isLineEllipsized(0), "a long caption is not cut with an ellipsis")
        // One card fewer names its protocol: the captioned one.
        val tags = { all: List<String> -> all.count { "XHTTP" in it.uppercase() } }
        assertEquals(tags(without) - 1, tags(with.map { it.text }), "the captioned card still names its protocol")
        assertTrue(pkTied("Netherlands-Amsterdam-03") in with.map { it.text }, "the name changed")
    }

    @Test fun aFailedConnectionOffersTheProviderBesideWhatToDo() {
        val opened = mutableListOf<String>()
        measuredOn(phone, { BoardFixture.Home(failed, onOpenUrl = { opened += it }) }) {
            onNode(hasText("Contact provider") and hasClickAction()).performClick()
            waitForIdle()
        }
        assertEquals(listOf(support), opened)
    }

    @Test fun theEndOfAListIsSaidAsAnEnd() {
        fun said(language: String, days: Int): String {
            val before = Locale.getDefault()
            Locale.setDefault(Locale.forLanguageTag(language))
            return try {
                runBlocking { getPluralString(Res.plurals.plan_ends_in_days, days, days) }
            } finally {
                Locale.setDefault(before)
            }
        }
        assertEquals("Ends in 12 days", said("en", 12))
        assertEquals("Закончится через 12 дней", said("ru", 12))
        assertEquals("Закончится через 2 дня", said("ru", 2))
        val texts = measuredOn(phone, { BoardFixture.Home(captioned) }) { laidTexts().map { it.text } }
        assertTrue(texts.any { it.startsWith("Ends in ", ignoreCase = true) }, "the bar does not say when the list ends: $texts")
        assertTrue(texts.none { "resets" in it.lowercase() }, "nothing said this list resets: $texts")
    }

    @Test fun picturesInBothLooks() {
        val dir = renderDir() ?: return
        for (look in listOf(Look.Dark, Look.Light)) inLook(look) {
            for (language in listOf("en", "ru")) {
                val shaped = phone.copy(language = language)
                for ((name, scene) in listOf("caption" to captioned, "contact" to failed)) {
                    File(dir, "$name-${look.stored}-${shaped.label}.png").writeBytes(renderPng(shaped) { BoardFixture.Home(scene) })
                }
            }
        }
    }
}
