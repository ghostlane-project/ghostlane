package org.olcbox.app.data.datasource

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.tunnelRouting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoutingSettingsTest {
    @Test fun aNewInstallStartsWithItsCountrysSitesDirect() = runTest {
        for ((region, mode) in listOf(
            "RU" to RoutingMode.BypassRussia,
            "IR" to RoutingMode.BypassIran,
            "CN" to RoutingMode.BypassChina,
            "ru" to RoutingMode.BypassRussia,
            "US" to RoutingMode.Global,
            "" to RoutingMode.Global,
            null to RoutingMode.Global
        )) {
            val repository = LocationsRepositoryImpl(MemoryLocationsDataSource(), routingRegion = { region })
            assertEquals(mode, repository.getRoutingSettings().mode, "region $region")
        }
    }

    @Test fun theStartingModeIsKeptByTheFirstSaveAndTheRegionNoLongerAsked() = runTest {
        val source = MemoryLocationsDataSource()
        LocationsRepositoryImpl(source, routingRegion = { "IR" }).setOnboardingSeen(1L)
        val later = LocationsRepositoryImpl(source, routingRegion = { "CN" })
        assertEquals(RoutingMode.BypassIran, later.getRoutingSettings().mode)
    }

    @Test fun thePersonsOwnChoiceStaysOverTheStartingMode() = runTest {
        val repository = LocationsRepositoryImpl(MemoryLocationsDataSource(), routingRegion = { "RU" })
        repository.saveRoutingSettings(repository.getRoutingSettings().copy(mode = RoutingMode.Global))
        assertEquals(RoutingMode.Global, repository.getRoutingSettings().mode)
    }

    @Test fun anImportOnANewInstallKeepsTheStartingMode() = runTest {
        val repository = LocationsRepositoryImpl(MemoryLocationsDataSource(), routingRegion = { "RU" })
        assertTrue(repository.importText("""{"version":5,"locations":[{"storage_id":"a","name":"A","server":"room-a","password":"key-a","turn":{"type":"wbstream"}}]}"""))
        assertEquals(RoutingMode.BypassRussia, repository.getRoutingSettings().mode)
    }

    @Test fun anInstallWithABundleKeepsItsModeWhateverTheRegion() = runTest {
        // Written before routing existed: it reads as Global and stays so.
        val old = Json { ignoreUnknownKeys = true }
            .decodeFromString<LocationBundleV4>("""{"version":5,"locations":[]}""")
        val repository = LocationsRepositoryImpl(MemoryLocationsDataSource(stored = old), routingRegion = { "RU" })
        assertEquals(RoutingMode.Global, repository.getRoutingSettings().mode)
    }

    @Test fun aBundleThatCannotBeReadIsNotANewInstall() = runTest {
        val source = MemoryLocationsDataSource(unreadable = true)
        val repository = LocationsRepositoryImpl(source, routingRegion = { "RU" })
        assertEquals(RoutingMode.Global, repository.getRoutingSettings().mode)
    }

    @Test fun anInstallFromBeforeTheBundleIsNotANewOne() = runTest {
        for (legacy in listOf(
            """{"name":"B","server":"room-b","password":"key-b","turn":{"type":"wbstream"}}""",
            // Its file is there and names no server that can be read.
            "{}"
        )) {
            val source = MemoryLocationsDataSource(legacy = listOf("legacy_b" to legacy))
            val repository = LocationsRepositoryImpl(source, routingRegion = { "RU" })
            assertEquals(RoutingMode.Global, repository.getRoutingSettings().mode, legacy)
        }
    }

    @Test fun aListsPlanLiesOverTheStartingModeAsOverAChosenOne() = runTest {
        val bundle = LocationsRepositoryImpl(MemoryLocationsDataSource(), routingRegion = { "RU" }).getBundle()
        val entry = LocationEntry.from(
            storageId = "a",
            location = LocationConfig("A", "room-a", "key-a", LocationConfig.PROVIDER_SALUTEJAZZ),
            subscriptionUrl = "https://example.com/list",
            metadata = LocationMetadata(
                subscription = SubscriptionMetadata(routing = ProviderRoutingPlan(mode = RoutingMode.BypassIran))
            )
        )
        assertEquals(RoutingMode.BypassIran, bundle.tunnelRouting(entry).mode)
        assertEquals(RoutingMode.BypassRussia, bundle.tunnelRouting(null).mode)
    }

    @Test fun defaultIsEverythingThroughTheTunnel() = runTest {
        val settings = LocationsRepositoryImpl(MemoryLocationsDataSource()).getRoutingSettings()
        assertEquals(RoutingMode.Global, settings.mode)
    }

    @Test fun savedModeComesBack() = runTest {
        val source = MemoryLocationsDataSource()
        val repository = LocationsRepositoryImpl(source)
        repository.saveRoutingSettings(RoutingSettings(RoutingMode.BypassRussia))
        assertEquals(RoutingMode.BypassRussia, repository.getRoutingSettings().mode)
        assertEquals(RoutingMode.BypassRussia, source.stored?.routing?.mode)
    }

    @Test fun theChoiceSurvivesAnEmptyLocationList() = runTest {
        // A fresh install has settings before it has a server list, and a device
        // that deletes its last list keeps its settings. The repository used to
        // rebuild an empty bundle from legacy storage and drop both.
        val source = MemoryLocationsDataSource()
        val repository = LocationsRepositoryImpl(source)
        repository.saveRoutingSettings(RoutingSettings(RoutingMode.BypassRussia))
        repository.saveSubscriptionSettings(SubscriptionSettings(autoUpdate = false))
        repository.acceptVpnDisclosure(atMillis = 1_000L)

        assertEquals(RoutingMode.BypassRussia, repository.getRoutingSettings().mode)
        assertEquals(false, repository.getSubscriptionSettings().autoUpdate)
        assertTrue(repository.isVpnDisclosureAccepted())
        assertTrue(source.stored?.locations.orEmpty().isEmpty())
    }

    @Test fun legacyLocationsAreAdoptedWithoutDroppingTheSettings() = runTest {
        val source = MemoryLocationsDataSource(
            stored = LocationBundleV4(routing = RoutingSettings(RoutingMode.BypassRussia)),
            legacy = listOf(
                "legacy_b" to """{"name":"B","server":"room-b","password":"key-b","turn":{"type":"wbstream"}}"""
            )
        )
        val repository = LocationsRepositoryImpl(source)
        val bundle = repository.getBundle()
        assertEquals(RoutingMode.BypassRussia, bundle.routing.mode)
        assertTrue(bundle.locations.isNotEmpty(), "the legacy location was adopted")
    }

    @Test fun aBundleWrittenBeforeRoutingExistedReadsAsGlobal() {
        val bundle = Json { ignoreUnknownKeys = true }
            .decodeFromString<LocationBundleV4>("""{"version":5,"locations":[]}""")
        assertEquals(RoutingMode.Global, bundle.routing.mode)
    }

    @Test fun removedRoutingOptionsDoNotBreakSavedBundles() {
        val bundle = Json { ignoreUnknownKeys = true }.decodeFromString<LocationBundleV4>(
            """{"version":5,"routing":{"mode":"bypass_russia","block_ads":true,"disable_ipv6":false},"locations":[]}"""
        )
        assertEquals(RoutingMode.BypassRussia, bundle.routing.mode)
    }

    @Test fun serialNamesAreStable() {
        // Persisted on every platform; renaming a constant must not silently
        // reset everyone to Global.
        val json = Json.encodeToString(
            LocationBundleV4.serializer(),
            LocationBundleV4(routing = RoutingSettings(RoutingMode.BypassRussia))
        )
        assertTrue("\"routing\":{\"mode\":\"bypass_russia\"}" in json, json)
        for ((mode, serial) in listOf(
            RoutingMode.BypassIran to "bypass_iran",
            RoutingMode.BypassChina to "bypass_china"
        )) {
            val encoded = Json.encodeToString(
                LocationBundleV4.serializer(),
                LocationBundleV4(routing = RoutingSettings(mode))
            )
            assertTrue("\"routing\":{\"mode\":\"$serial\"}" in encoded, encoded)
        }
    }

    @Test fun theNewModeAndTheUsersRulesComeBackAndOldBundlesStillRead() = runTest {
        val source = MemoryLocationsDataSource()
        val repository = LocationsRepositoryImpl(source)
        val settings = RoutingSettings(
            RoutingMode.BlockedOnly,
            directRules = listOf("bank.example"),
            tunnelRules = listOf("203.0.113.0/24")
        )
        repository.saveRoutingSettings(settings)
        assertEquals(settings, repository.getRoutingSettings())
        assertEquals(
            "blocked_only",
            Json.encodeToJsonElement(RoutingSettings.serializer(), settings).jsonObject["mode"]!!.jsonPrimitive.content
        )
        // Written before the rules existed: reads as none.
        assertEquals(
            RoutingSettings(RoutingMode.BypassRussia),
            Json.decodeFromString(RoutingSettings.serializer(), """{"mode":"bypass_russia"}""")
        )
    }

    @Test fun theChromeHandshakeIsOffUntilSwitchedOnAndComesBackUnderItsName() = runTest {
        // Off on every bundle written before the switch existed.
        assertEquals(false, Json.decodeFromString(RoutingSettings.serializer(), """{"mode":"global"}""").olcrtcChromeDtls)
        assertEquals(false, LocationsRepositoryImpl(MemoryLocationsDataSource()).getRoutingSettings().olcrtcChromeDtls)

        val source = MemoryLocationsDataSource()
        val repository = LocationsRepositoryImpl(source)
        repository.saveRoutingSettings(RoutingSettings(olcrtcChromeDtls = true))
        assertEquals(true, repository.getRoutingSettings().olcrtcChromeDtls)
        assertEquals(
            "true",
            Json.encodeToJsonElement(RoutingSettings.serializer(), RoutingSettings(olcrtcChromeDtls = true))
                .jsonObject["olcrtc_chrome_dtls"]!!.jsonPrimitive.content
        )
    }

    @Test fun theKillSwitchIsOffUntilSwitchedOnAndComesBackUnderItsName() = runTest {
        // Off on every bundle written before the switch existed: nobody is left
        // without network by an update they did not ask anything of.
        assertEquals(false, Json.decodeFromString(RoutingSettings.serializer(), """{"mode":"global"}""").killSwitch)
        assertEquals(false, LocationsRepositoryImpl(MemoryLocationsDataSource()).getRoutingSettings().killSwitch)

        val repository = LocationsRepositoryImpl(MemoryLocationsDataSource())
        repository.saveRoutingSettings(RoutingSettings(killSwitch = true))
        assertEquals(true, repository.getRoutingSettings().killSwitch)
        assertEquals(
            "true",
            Json.encodeToJsonElement(RoutingSettings.serializer(), RoutingSettings(killSwitch = true))
                .jsonObject["kill_switch"]!!.jsonPrimitive.content
        )
        // It asks for no rules: a kill switch alone leaves routing Global.
        assertEquals(false, RoutingSettings(killSwitch = true).needsRules)
    }
}

/** The bundle in memory and nothing else; the repository's other collaborators keep their defaults. */
private class MemoryLocationsDataSource(
    var stored: LocationBundleV4? = null,
    private val legacy: List<Pair<String, String>> = emptyList(),
    private val unreadable: Boolean = false
) : LocationsDataSource {
    override suspend fun hasStoredBundle(): Boolean = unreadable || stored != null
    override suspend fun loadLocationBundle(): LocationBundleV4? = stored
    override suspend fun saveLocationBundle(bundle: LocationBundleV4) { stored = bundle }
    override suspend fun loadLegacyLocations(): List<Pair<String, String>> = legacy
    override suspend fun loadLegacyActiveLocationId(): String? = null

}
