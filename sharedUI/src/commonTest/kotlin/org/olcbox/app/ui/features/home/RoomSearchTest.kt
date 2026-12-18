package org.olcbox.app.ui.features.home

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.SubscriptionSort
import org.olcbox.app.net.LocationKind
import org.olcbox.app.ui.features.home.components.buildBoardModel
import org.olcbox.app.ui.features.home.components.externalLineLabel
import org.olcbox.app.ui.features.home.components.matchesQuery
import org.olcbox.app.ui.features.home.components.searchWords
import org.olcbox.app.ui.features.home.components.searchableWords
import org.olcbox.app.ui.features.home.components.transportFilterOption
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.vpn.olc.ExternalModule
import org.olcbox.app.vpn.olc.ExternalModuleProbe

/**
 * The room search and the chip of the external module's lines.
 *
 * ai-generated: the whole file.
 */
class RoomSearchTest {
    private val list = "https://one.example/sub"

    @AfterTest
    fun uninstallProbe() {
        ExternalModule.install(null)
    }

    private fun vless(id: String, name: String, listTitle: String? = null) = LocationItem(
        storageId = id,
        fullName = name,
        config = LocationConfig(kind = LocationKind.Vless, name = name),
        subscriptionUrl = list,
        metadata = LocationMetadata(
            name = name,
            subscription = listTitle?.let { SubscriptionMetadata(name = it) }
        )
    )

    private fun room(id: String, name: String, provider: String) = LocationItem(
        storageId = id,
        fullName = name,
        config = LocationConfig(
            name = name,
            id = "meeting-$id",
            key = "k".repeat(64),
            bypassProvider = provider,
            transport = LocationConfig.TRANSPORT_VP8CHANNEL
        ).normalized(),
        subscriptionUrl = list,
        metadata = LocationMetadata(name = name)
    )

    private fun installModule(vararg providers: String) {
        ExternalModule.install(ExternalModuleProbe { it in providers })
    }

    private fun words(item: LocationItem, tag: String = "en") = item.searchableWords(tag)

    // ── the words and the rule ─────────────────────────────────────────────

    @Test
    fun wordsAreCutAtTheMarksOfAName() {
        assertEquals(listOf("us", "via", "ru", "0.13ton"), searchWords("US via RU | 0.13TON"))
        assertEquals(listOf("it", "spare"), searchWords("IT · Spare"))
        assertEquals(listOf("a", "b", "c"), searchWords("(a)-b/c"))
    }

    @Test
    fun yoReadsAsYe() {
        assertEquals(listOf("еж"), searchWords("Ёж"))
        assertTrue(matchesQuery("ёлка", searchWords("Елка")))
    }

    @Test
    fun everyTermMustBeginAWord() {
        val germany = words(vless("1", "DE Direct", listTitle = "Teams Net"))
        assertTrue(matchesQuery("de", germany))
        assertTrue(matchesQuery("DE TEAMS", germany))
        assertFalse(matchesQuery("de zzz", germany))
        // A term inside a word is not a term of it.
        assertFalse(matchesQuery("irect", germany))
        assertTrue(matchesQuery("   ", germany))
    }

    @Test
    fun aCodeFindsItsCountryAndNotAnotherWhichHasTheLetters() {
        val germany = words(vless("1", "DE Direct"))
        val sweden = words(vless("2", "SE Direct"))
        assertTrue(matchesQuery("de", germany))
        assertFalse(matchesQuery("de", sweden))
        assertTrue(matchesQuery("swe", sweden))
    }

    @Test
    fun theCountryNameIsFoundInTheAppsLanguageAndInEnglish() {
        val germany = vless("1", "DE Direct")
        assertTrue(matchesQuery("germ", words(germany, "ru")))
        assertTrue(matchesQuery("герм", words(germany, "ru")))
        assertFalse(matchesQuery("герм", words(germany, "en")))
        assertTrue(matchesQuery("德", words(germany, "zh")))
        assertTrue(matchesQuery("آلم", words(germany, "fa")))
        // The language tag may carry a region.
        assertTrue(matchesQuery("герм", words(germany, "ru-RU")))
    }

    @Test
    fun theProtocolAndTheCarrierAreWordsOfARow() {
        val reality = vless("1", "DE Direct")
        assertTrue(matchesQuery("vless", words(reality)) || matchesQuery("tls", words(reality)))
        val salute = room("2", "NL · olcRTC", LocationConfig.PROVIDER_SALUTEJAZZ)
        assertTrue(matchesQuery("olcrtc", words(salute)))
        assertTrue(matchesQuery("salute", words(salute)))
        assertTrue(matchesQuery("datach", words(salute)))
    }

    // ── the board with a search ────────────────────────────────────────────

    private fun board(
        locations: List<LocationItem>,
        query: String,
        filter: String? = null
    ) = buildBoardModel(locations, filter, SubscriptionSort.None, query = query) { null }

    @Test
    fun theChipCountsAreCountedOverTheSearchedRows() {
        val rows = listOf(
            vless("1", "DE Direct"),
            vless("2", "DE Two"),
            vless("3", "SE Direct"),
            room("4", "DE · olcRTC", LocationConfig.PROVIDER_SALUTEJAZZ)
        )
        val all = board(rows, "")
        assertEquals(4, all.totalCount)

        val de = board(rows, "de")
        assertEquals(3, de.totalCount)
        assertEquals(setOf("Olcrtc"), de.filterOptions.map { it.key }.filter { it == "Olcrtc" }.toSet())
        assertEquals(1, de.filterCounts["Olcrtc"])
        assertEquals(3, de.subscriptionGroups.single().locations.size)
        // The chips stay, for the kinds the whole list has.
        assertTrue(de.showChips)
    }

    @Test
    fun aChipWithNoRowsIsHiddenUnlessItIsTheActiveOne() {
        val rows = listOf(vless("1", "DE Direct"), room("2", "SE · olcRTC", LocationConfig.PROVIDER_SALUTEJAZZ))
        val hidden = board(rows, "de")
        assertEquals(listOf(false), hidden.filterOptions.map { it.key == "Olcrtc" })

        val active = board(rows, "de", filter = "Olcrtc")
        assertTrue(active.filterOptions.any { it.key == "Olcrtc" })
        assertEquals(null, active.filterCounts["Olcrtc"])
        assertTrue(active.noMatches)
    }

    @Test
    fun nothingFoundIsSaidAndTheListsAreEmpty() {
        val rows = listOf(vless("1", "DE Direct"))
        val none = board(rows, "zzz")
        assertTrue(none.noMatches)
        assertTrue(none.subscriptionGroups.isEmpty())
        assertEquals(0, none.totalCount)
        assertFalse(none.isEmpty)
        assertFalse(board(rows, "de").noMatches)
        assertFalse(board(rows, "").noMatches)
    }

    // ── the chip of the external module's lines ────────────────────────────

    @Test
    fun theLabelIsTheNameAfterItsCountry() {
        assertEquals("Spare", externalLineLabel("IT · Spare"))
        assertEquals("Spare Two", externalLineLabel("IT Spare Two"))
        assertEquals("Spare", externalLineLabel("IT - Spare"))
        assertEquals("Spare line", externalLineLabel("Spare line"))
        assertEquals("", externalLineLabel("IT"))
        assertEquals("", externalLineLabel("  "))
    }

    @Test
    fun aLineOfTheModuleHasAChipOfItsOwnAfterOlcrtc() {
        installModule("spareline")
        val external = room("1", "IT · Spare", "spareline")
        val carried = room("2", "NL · olcRTC", LocationConfig.PROVIDER_SALUTEJAZZ)
        val reality = vless("3", "DE Direct")

        val option = external.transportFilterOption(splitOlcrtcCarriers = false)!!
        assertEquals("External:Spare", option.key)
        assertEquals("Spare", option.label)

        val model = board(listOf(external, carried, reality), "")
        assertEquals(listOf("Tls", "Olcrtc", "External:Spare"), model.filterOptions.map { it.key })
        assertEquals(1, model.filterCounts["External:Spare"])
        assertEquals(1, model.filterCounts["Olcrtc"])

        val only = board(listOf(external, carried, reality), "", filter = "External:Spare")
        assertEquals(listOf("1"), only.subscriptionGroups.single().locations.map { it.storageId })
    }

    @Test
    fun theSplitOlcrtcChipsNeverTakeALineOfTheModule() {
        installModule("spareline")
        val external = room("1", "IT · Spare", "spareline")
        val one = room("2", "NL · One", LocationConfig.PROVIDER_SALUTEJAZZ)
        val two = LocationItem(
            storageId = "3",
            fullName = "NL · Two",
            config = LocationConfig(
                name = "NL · Two",
                id = "meeting-3",
                key = "k".repeat(64),
                bypassProvider = LocationConfig.PROVIDER_VKCALLS,
                transport = LocationConfig.TRANSPORT_DATACHANNEL
            ).normalized(),
            subscriptionUrl = list
        )

        // Splitting needs two carried transports; the module's line is not one.
        val split = board(listOf(external, one, two), "")
        assertTrue(split.filterOptions.any { it.label.startsWith("olcRTC · ") })
        val externalOption = split.filterOptions.single { it.key.startsWith("External:") }
        assertEquals("Spare", externalOption.label)

        // And one carried transport plus the module's line does not split.
        val noSplit = board(listOf(external, one), "")
        assertEquals(listOf("Olcrtc", "External:Spare"), noSplit.filterOptions.map { it.key })
    }

    @Test
    fun aNameWithNoCountryIsTheWholeLabelAndAnEmptyOneIsOther() {
        installModule("spareline")
        val named = room("1", "Spare line", "spareline")
        assertEquals("Spare line", named.transportFilterOption(false)!!.label)

        val bare = room("2", "IT", "spareline")
        val option = bare.transportFilterOption(false, otherLabel = "Other")!!
        assertEquals("Other", option.label)
        assertEquals("External:", option.key)
    }

    @Test
    fun withNoModuleAnUnknownCarrierStaysUnderOlcrtc() {
        val external = room("1", "IT · Spare", "spareline")
        val option = external.transportFilterOption(false)!!
        assertEquals("Olcrtc", option.key)
        assertEquals("olcRTC", option.label)
    }

    @Test
    fun aCarrierTheAppCarriesIsNeverTheModulesWhateverItAccepts() {
        installModule("spareline", LocationConfig.PROVIDER_SALUTEJAZZ)
        val carried = room("1", "NL · olcRTC", LocationConfig.PROVIDER_SALUTEJAZZ)
        assertEquals("Olcrtc", carried.transportFilterOption(false)!!.key)
    }

    @Test
    fun aLineOfTheModuleIsFoundByItsName() {
        installModule("spareline")
        val external = room("1", "IT · Spare", "spareline")
        assertTrue(matchesQuery("spare", words(external)))
        assertTrue(matchesQuery("it", words(external)))
        assertTrue(matchesQuery("ital", words(external)))
    }
}
