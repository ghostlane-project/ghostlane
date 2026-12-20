package org.olcbox.app.update

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AppUpdateServiceTest {
    @Test
    fun stableVersionComparisonUsesSemverParts() {
        assertTrue(AppUpdateService.isUpdateAvailable(ReleaseChannel.Stable, "v1.2.0", "1.1.9"))
        assertFalse(AppUpdateService.isUpdateAvailable(ReleaseChannel.Stable, "v1.0.0", "1.0.0"))
        assertFalse(AppUpdateService.isUpdateAvailable(ReleaseChannel.Nightly, "nightly", "9.9.9"))
        assertFalse(AppUpdateService.isUpdateAvailable(ReleaseChannel.Stable, "v1.0.0", "1.0.1"))
        assertTrue(AppUpdateService.isUpdateAvailable(ReleaseChannel.Nightly, "1.0.2", "1.0.1"))
        assertFalse(AppUpdateService.isUpdateAvailable(ReleaseChannel.Nightly, "1.0.2", "1.0.2"))
    }

    @Test
    fun updateSettingsNormalizeToNightlyChannel() {
        val settings = AppUpdateSettings(channel = ReleaseChannel.Stable)

        assertEquals(ReleaseChannel.Nightly, settings.normalized().channel)
    }

    @Test
    fun nightlyUsesVersionFromAssetNameWhenAvailable() = runTest {
        val engine = MockEngine {
            respond(
                """
                {
                  "tag_name": "nightly",
                  "html_url": "https://example/release",
                  "published_at": "2026-05-13T12:00:00Z",
                  "assets": [
                    {
                      "name": "Ghostlane-1.0.42-android-release.apk",
                      "browser_download_url": "https://example/app.apk",
                      "size": 100,
                      "updated_at": "2026-05-13T12:00:00Z"
                    }
                  ]
                }
                """.trimIndent()
            )
        }
        val service = AppUpdateService(
            httpClient = HttpClient(engine),
            currentVersion = "1.0.42",
            platform = UpdatePlatform("android", "arm64")
        )

        val info = service.check(ReleaseChannel.Nightly).getOrThrow()

        assertEquals("1.0.42", info.version)
        assertFalse(info.isUpdateAvailable)
    }

    @Test
    fun selectsPreferredAssetForPlatform() {
        val assets = listOf(
            GithubReleaseAsset("Ghostlane-1.0.0-windows-amd64-portable.zip", "https://example/zip"),
            GithubReleaseAsset("Ghostlane-1.0.0-windows-amd64.msi", "https://example/msi")
        )

        val selected = AppUpdateService.selectAsset(
            assets = assets,
            platform = UpdatePlatform("windows", "amd64")
        )

        assertEquals("Ghostlane-1.0.0-windows-amd64.msi", selected?.name)
    }

    @Test
    fun selectsNightlyAndroidApk() {
        val selected = AppUpdateService.selectAsset(
            assets = listOf(
                GithubReleaseAsset("olcbox-nightly-android-arm64.apk", "https://example/app.apk")
            ),
            platform = UpdatePlatform("android", "arm64")
        )

        assertEquals("https://example/app.apk", selected?.downloadUrl)
    }

    @Test
    fun aStableNamedTwinOfAnInstallerIsNeverTheUpdate() {
        // The release also carries each installer under a name without the
        // version (scripts/release-stable-names.sh), listed FIRST here so that
        // only the name can keep it from being picked.
        val twins = listOf(
            GithubReleaseAsset("Ghostlane-mac-arm64.dmg", "https://example/twin-mac-arm64"),
            GithubReleaseAsset("Ghostlane-mac-x64.dmg", "https://example/twin-mac-x64"),
            GithubReleaseAsset("Ghostlane-win-x64.msi", "https://example/twin-msi"),
            GithubReleaseAsset("Ghostlane-win-x64.exe", "https://example/twin-exe"),
            GithubReleaseAsset("Ghostlane-linux-x64.AppImage", "https://example/twin-appimage"),
            GithubReleaseAsset("Ghostlane-universal.apk", "https://example/twin-apk")
        )
        val originals = listOf(
            GithubReleaseAsset("Ghostlane-1.0.509-macos-arm64.dmg", "https://example/mac-arm64"),
            GithubReleaseAsset("Ghostlane-1.0.509-macos-amd64.dmg", "https://example/mac-amd64"),
            GithubReleaseAsset("Ghostlane-1.0.509-windows-amd64.msi", "https://example/msi"),
            GithubReleaseAsset("Ghostlane-1.0.509-windows-amd64.exe", "https://example/exe"),
            GithubReleaseAsset("Ghostlane-1.0.509-linux-amd64.AppImage", "https://example/appimage"),
            GithubReleaseAsset("Ghostlane-1.0.509-android-release.apk", "https://example/apk")
        )
        val expected = listOf(
            UpdatePlatform("macos", "arm64") to "https://example/mac-arm64",
            UpdatePlatform("macos", "amd64") to "https://example/mac-amd64",
            UpdatePlatform("windows", "amd64") to "https://example/msi",
            UpdatePlatform("linux", "amd64") to "https://example/appimage",
            UpdatePlatform("android", "arm64") to "https://example/apk"
        )
        for ((platform, url) in expected) {
            assertEquals(url, AppUpdateService.selectAsset(twins + originals, platform)?.downloadUrl, "$platform")
            assertEquals(null, AppUpdateService.selectAsset(twins, platform), "a twin alone was taken by $platform")
        }
    }

    @Test
    fun prefersAndroidAbiSpecificApk() {
        val selected = AppUpdateService.selectAsset(
            assets = listOf(
                GithubReleaseAsset("Ghostlane-1.0.70-android-release.apk", "https://example/universal.apk"),
                GithubReleaseAsset("Ghostlane-1.0.70-android-armeabi-v7a-release.apk", "https://example/armeabi.apk")
            ),
            platform = UpdatePlatform("android", "armeabi-v7a")
        )

        assertEquals("https://example/armeabi.apk", selected?.downloadUrl)
    }

    @Test
    fun fallsBackToUniversalAndroidApk() {
        val selected = AppUpdateService.selectAsset(
            assets = listOf(
                GithubReleaseAsset("Ghostlane-1.0.70-android-armeabi-v7a-release.apk", "https://example/armeabi.apk"),
                GithubReleaseAsset("Ghostlane-1.0.70-android-release.apk", "https://example/universal.apk")
            ),
            platform = UpdatePlatform("android", "arm64")
        )

        assertEquals("https://example/universal.apk", selected?.downloadUrl)
    }

    @Test
    fun updateSettingsPersistAndDueCheckUsesInterval() {
        val settings = AppUpdateSettings(
            channel = ReleaseChannel.Nightly,
            intervalHours = 6,
            lastCheckAtEpochMs = 1_000L,
            lastSeenUpdateVersion = "Nightly:nightly:apk"
        )
        val store = InMemoryAppUpdateSettingsStore()

        runTest {
            store.save(settings)

            assertEquals(settings, store.load())
            assertFalse(store.load().isUpdateCheckDue(1_000L + 5L * 60L * 60L * 1_000L))
            assertTrue(store.load().isUpdateCheckDue(1_000L + 6L * 60L * 60L * 1_000L))
        }
    }

    @Test
    fun laterSuppressesSameUpdateUntilNextIntervalOrNewVersion() {
        val asset = AppUpdateAsset("olcbox-android.apk", "https://example/app.apk", 100)
        val info = AppUpdateInfo(
            channel = ReleaseChannel.Nightly,
            version = "nightly",
            htmlUrl = "https://example/release",
            publishedAt = null,
            asset = asset,
            isUpdateAvailable = true
        )
        val settings = AppUpdateSettings(
            channel = ReleaseChannel.Nightly,
            intervalHours = 6,
            lastCheckAtEpochMs = 10_000L,
            lastSeenUpdateVersion = info.identity()
        )

        assertFalse(info.shouldShowOffer(settings, 10_000L + 2L * 60L * 60L * 1_000L))
        assertTrue(info.shouldShowOffer(settings, 10_000L + 6L * 60L * 60L * 1_000L))
        assertTrue(info.copy(asset = asset.copy(name = "olcbox-android-new.apk")).shouldShowOffer(settings, 10_001L))
    }

    @Test
    fun downloadedUpdateDoesNotShowOfferAgain() {
        val asset = AppUpdateAsset(
            name = "olcbox-nightly-android.apk",
            downloadUrl = "https://example/app.apk",
            sizeBytes = 100,
            updatedAt = "2026-05-13T10:00:00Z"
        )
        val info = AppUpdateInfo(
            channel = ReleaseChannel.Nightly,
            version = "nightly",
            htmlUrl = "https://example/release",
            publishedAt = "2026-05-13T10:01:00Z",
            asset = asset,
            isUpdateAvailable = true
        )
        val settings = AppUpdateSettings(
            channel = ReleaseChannel.Nightly,
            intervalHours = 1,
            lastCheckAtEpochMs = 10_000L,
            lastSeenUpdateVersion = info.identity(),
            lastDownloadedUpdateVersion = info.identity()
        )

        assertFalse(info.shouldShowOffer(settings))
        assertFalse(info.shouldShowOffer(settings, 10_000L + 2L * 60L * 60L * 1_000L))
        assertTrue(
            info.copy(
                asset = asset.copy(updatedAt = "2026-05-13T11:00:00Z")
            ).shouldShowOffer(settings, 10_001L)
        )
    }

    // The update check asks GitHub for the release list. It names the app and
    // nothing about the device: the device id goes to a server list's
    // provider alone (docs/privacy.md).
    @Test
    fun theUpdateCheckSendsNoDeviceId() = runTest {
        var sent: io.ktor.http.Headers? = null
        val engine = MockEngine { request ->
            sent = request.headers
            respond(
                """
                {
                  "tag_name": "nightly",
                  "html_url": "https://example/release",
                  "published_at": "2026-05-13T12:00:00Z",
                  "assets": [
                    {
                      "name": "Ghostlane-1.0.42-android-release.apk",
                      "browser_download_url": "https://example/app.apk",
                      "size": 100,
                      "updated_at": "2026-05-13T12:00:00Z"
                    }
                  ]
                }
                """.trimIndent()
            )
        }

        AppUpdateService(
            httpClient = HttpClient(engine),
            currentVersion = "1.0.42",
            platform = UpdatePlatform("android", "arm64")
        ).check(ReleaseChannel.Nightly).getOrThrow()

        val headers = assertNotNull(sent)
        assertEquals(null, headers["x-hwid"], "the update check sent a device id: ${headers.names()}")
        for (name in listOf("x-device-os", "x-ver-os", "x-device-model")) {
            assertEquals(null, headers[name], "the update check sent $name")
        }
        assertEquals(org.olcbox.app.CurrentAppInfo.userAgent, headers[io.ktor.http.HttpHeaders.UserAgent])
    }
}
