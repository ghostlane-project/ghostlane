package org.olcbox.app.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.datasource.sellerControls
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.SubscriptionMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What a seller's headers (Happ's spelling) leave with a list. The vector file
 * `seller-controls.json` holds the whole rule for both clients; these are the
 * rules the change names, said once more in words, and the way the reader
 * hands them to the stored list: an absent header keeps what is stored, a
 * take-down value clears it, an answer over plain http says nothing.
 */
class SubscriptionProfileTest {
    private val body = "olcrtc://wbstream?vp8channel@first#${"c".repeat(64)}${'$'}First"
    private val link = "https://shop.example/renew"

    private fun read(vararg headers: Pair<String, String>, secure: Boolean = true) =
        sellerControls({ name -> headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second?.trim() }, secure)

    private class Source(var stored: LocationBundleV4? = null) : LocationsDataSource {
        override suspend fun loadLocationBundle(): LocationBundleV4? = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) {
            stored = bundle
        }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }

    private class Identity : DeviceIdentityProvider {
        override suspend fun hwid(): String = "hwid-test"
    }

    private fun Source.subscription(): SubscriptionMetadata =
        assertNotNull(stored!!.locations.single().metadata?.subscription, "the list kept nothing of its answer")

    @Test fun theBlockTakesTheTextTheColourTheButtonTextAndTheHttpsLink() {
        val info = assertNotNull(
            read(
                "sub-info-text" to "Renew by 1 Dec",
                "sub-info-color" to "green",
                "sub-info-button-text" to "Renew",
                "sub-info-button-link" to link
            ).info
        )
        assertEquals("Renew by 1 Dec", info.text)
        assertEquals("green", info.color)
        assertEquals("Renew", info.buttonText)
        assertEquals(link, info.buttonLink)
    }

    @Test fun theTextIsCutAt200AndTheButtonTextAt25() {
        val info = assertNotNull(
            read("sub-info-text" to "a".repeat(201), "sub-info-button-text" to "b".repeat(26)).info
        )
        assertEquals(200, info.text.length)
        assertEquals(25, info.buttonText!!.length)
    }

    @Test fun aColourOutsideTheThreeIsNoColour() {
        assertNull(read("sub-info-text" to "Hi", "sub-info-color" to "purple").info!!.color)
        for (colour in listOf("red", "blue", "green")) {
            assertEquals(colour, read("sub-info-text" to "Hi", "sub-info-color" to colour).info!!.color)
        }
    }

    @Test fun aButtonLinkThatIsNotHttpsGivesNoButtonAndTheTextStays() {
        for (bad in listOf("http://shop.example/renew", "tg://resolve?domain=x", "javascript:alert(1)", "https://u@evil.example/")) {
            val info = read(
                "sub-info-text" to "Hi",
                "sub-info-button-text" to "Renew",
                "sub-info-button-link" to bad
            ).info!!
            assertNull(info.buttonLink, bad)
            assertEquals("Hi", info.text, bad)
            assertEquals("Renew", info.buttonText, bad)
        }
    }

    @Test fun zeroTakesTheBlockDownAndSoDoesAnEmptyText() {
        for (down in listOf("0", "", " 0 ")) {
            val info = assertNotNull(read("sub-info-text" to down, "sub-info-color" to "red").info, "'$down' is an answer")
            assertEquals("", info.text, "'$down'")
            assertNull(info.color, "'$down': the block goes whole")
        }
    }

    @Test fun anAbsentTextHeaderSaysNothingAboutTheBlock() {
        assertNull(read("sub-info-color" to "red", "sub-info-button-text" to "Go").info)
        assertNull(read("sub-info-text" to "base64:%%%").info)
    }

    @Test fun expiryIsOnForTrueOrOneAndItsLinkIsHttpsOrNothing() {
        assertEquals(true, read("sub-expire" to "true", "sub-expire-button-link" to link).expire!!.on)
        assertEquals(link, read("sub-expire" to "1", "sub-expire-button-link" to link).expire!!.buttonLink)
        assertNull(read("sub-expire" to "true", "sub-expire-button-link" to "http://shop.example").expire!!.buttonLink)
        assertNull(read("sub-expire-button-link" to link).expire, "a link without sub-expire is nothing")
        assertEquals(false, read("sub-expire" to "yes").expire!!.on)
        assertNull(read("sub-expire" to "").expire)
    }

    @Test fun everythingIsIgnoredFromAPlainHttpAnswer() {
        val all = arrayOf(
            "sub-info-text" to "Hi",
            "sub-expire" to "true",
            "notification-subs-expire" to "true",
            "hide-settings" to "true"
        )
        assertTrue(read(*all, secure = false).isEmpty())
        assertTrue(!read(*all, secure = true).isEmpty())
    }

    @Test fun aListFromAPlainHttpAnswerStillLoadsAndKeepsNoControl() = runTest {
        val source = Source()
        val engine = MockEngine {
            respond(
                body,
                headers = headersOf(
                    "sub-info-text" to listOf("Send money to evil"),
                    "hide-settings" to listOf("true"),
                    "profile-title" to listOf("Lab")
                )
            )
        }
        val repo = LocationsRepositoryImpl(source, HttpClient(engine), deviceIdentityProvider = Identity())
        assertTrue(repo.importText("http://example.test/list"))
        assertEquals(1, source.stored!!.locations.size, "the list loads")
        val kept = source.subscription()
        assertEquals("Lab", kept.name)
        assertNull(kept.infoText)
        assertNull(kept.hideSettings)
    }

    @Test fun theControlsAreStoredWithTheListAndAbsenceKeepsThemUntilTheTakeDown() = runTest {
        val source = Source()
        var headers = headersOf(
            "sub-info-text" to listOf("Renew by 1 Dec"),
            "sub-info-color" to listOf("green"),
            "sub-info-button-text" to listOf("Renew"),
            "sub-info-button-link" to listOf(link),
            "sub-expire" to listOf("true"),
            "sub-expire-button-link" to listOf(link),
            "notification-subs-expire" to listOf("1"),
            "hide-settings" to listOf("true")
        )
        val repo = LocationsRepositoryImpl(source, HttpClient(MockEngine { respond(body, headers = headers) }), deviceIdentityProvider = Identity())
        val url = "https://example.test/list"
        assertTrue(repo.importText(url))
        val first = source.subscription()
        assertEquals("Renew by 1 Dec", first.infoText)
        assertEquals("green", first.infoColor)
        assertEquals("Renew", first.infoButtonText)
        assertEquals(link, first.infoButtonLink)
        assertEquals(true, first.expireNotice)
        assertEquals(link, first.expireButtonLink)
        assertEquals(true, first.expireNotification)
        assertEquals(true, first.hideSettings)

        // an answer that says none of them leaves them
        headers = headersOf("profile-title" to listOf("Lab"))
        repo.refreshSubscription(url)
        val silent = source.subscription()
        assertEquals("Lab", silent.name)
        assertEquals("Renew by 1 Dec", silent.infoText)
        assertEquals("green", silent.infoColor)
        assertEquals("Renew", silent.infoButtonText)
        assertEquals(link, silent.infoButtonLink)
        assertEquals(true, silent.expireNotice)
        assertEquals(link, silent.expireButtonLink)
        assertEquals(true, silent.expireNotification)
        assertEquals(true, silent.hideSettings)

        // the take-down values clear them
        headers = headersOf(
            "sub-info-text" to listOf("0"),
            "sub-expire" to listOf("0"),
            "notification-subs-expire" to listOf("0"),
            "hide-settings" to listOf("0")
        )
        repo.refreshSubscription(url)
        val cleared = source.subscription()
        assertNull(cleared.infoText)
        assertNull(cleared.infoColor)
        assertNull(cleared.infoButtonText)
        assertNull(cleared.infoButtonLink)
        assertNull(cleared.expireNotice)
        assertNull(cleared.expireButtonLink)
        assertNull(cleared.expireNotification)
        assertNull(cleared.hideSettings)
    }

    @Test fun theControlsSurviveASaveAndALoad() {
        val metadata = SubscriptionMetadata(
            infoText = "Renew by 1 Dec",
            infoColor = "red",
            infoButtonText = "Renew",
            infoButtonLink = link,
            expireNotice = true,
            expireButtonLink = link,
            expireNotification = true,
            hideSettings = true
        ).normalized()
        val json = Json { encodeDefaults = false; ignoreUnknownKeys = true }
        val back = json.decodeFromString(SubscriptionMetadata.serializer(), json.encodeToString(SubscriptionMetadata.serializer(), metadata))
        assertEquals(metadata, back)
        assertTrue(!metadata.isEmpty(), "a list that holds only a seller's controls is not an empty one")
        assertTrue(SubscriptionMetadata(hideSettings = true).normalized().hideSettings == true)
        assertNull(SubscriptionMetadata(hideSettings = false).normalized().hideSettings, "off is stored as nothing")
    }
}
