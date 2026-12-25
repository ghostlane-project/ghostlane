package org.olcbox.app.update

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopUpdateTrustTest {
    private val base = "https://github.com/ghostlane-project/ghostlane/releases/download/v1.0.536/"
    private val keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val otherKeys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val platform = UpdatePlatform("linux", "amd64")
    private val body = ByteArray(5000) { (it % 251).toByte() }

    private fun hex(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sign(data: ByteArray, key: java.security.PrivateKey = keys.private): ByteArray =
        Signature.getInstance("Ed25519").run { initSign(key); update(data); sign() }

    private fun asset(name: String, url: String = base + name) = AppUpdateAsset(name, url, null)

    private fun info(
        name: String = "Ghostlane-1.0.536-linux-amd64.AppImage",
        url: String = base + name,
        version: String = "1.0.536",
        withSums: Boolean = true
    ) = AppUpdateInfo(
        channel = ReleaseChannel.Stable,
        version = version,
        htmlUrl = "https://github.com/ghostlane-project/ghostlane/releases/tag/v$version",
        publishedAt = null,
        asset = asset(name, url),
        isUpdateAvailable = true,
        sums = if (withSums) asset(UpdateTrust.SUMS_NAME) else null,
        sumsSignature = if (withSums) asset(UpdateTrust.SIGNATURE_NAME) else null
    )

    private class Fake(val files: Map<String, ByteArray>) : UpdateTransport {
        val asked = mutableListOf<String>()
        override fun open(url: String): UpdateStream {
            asked += url
            return UpdateStream.of(files[url] ?: throw UpdateRefused("not found $url"))
        }
    }

    private fun installer(
        directory: Path,
        files: Map<String, ByteArray>,
        running: String = "1.0.535",
        transport: UpdateTransport = Fake(files),
        cap: Long = UpdateTrust.MAX_ASSET_BYTES,
        appImage: Path? = null,
        shown: MutableList<Path> = mutableListOf()
    ) = JvmUpdateInstaller(
        directory = directory,
        transport = transport,
        verifier = UpdateVerifier(keys.public.encoded),
        platform = platform,
        currentVersion = running,
        maxAssetBytes = cap,
        appImage = appImage,
        showFolder = { shown.add(it) }
    )

    private fun release(
        assetName: String = "Ghostlane-1.0.536-linux-amd64.AppImage",
        content: ByteArray = body,
        listedHash: String = hex(content),
        signer: java.security.PrivateKey = keys.private
    ): Map<String, ByteArray> {
        val sums = "$listedHash  $assetName\n".toByteArray()
        return mapOf(
            base + assetName to content,
            base + UpdateTrust.SUMS_NAME to sums,
            base + UpdateTrust.SIGNATURE_NAME to sign(sums, signer)
        )
    }

    private fun tmp(): Path = Files.createTempDirectory("update-test")

    @Test
    fun aGoodReleaseIsWrittenInsideTheUpdatesFolder() = runTest {
        val dir = tmp()
        val file = installer(dir, release()).download(info()) {}
        assertEquals(dir.toRealPath().resolve("Ghostlane-1.0.536-linux-amd64.AppImage"), file.toRealPath())
        assertTrue(body.contentEquals(Files.readAllBytes(file)))
        assertEquals(1, Files.list(dir).use { it.count() }.toInt(), "no partial file is left")
    }

    @Test
    fun aDownloadFromAnotherHostIsRefused() = runTest {
        val url = "https://evil.example/ghostlane-project/ghostlane/releases/download/v1/Ghostlane-1.0.536-linux-amd64.AppImage"
        val fake = Fake(release())
        assertFailsWith<UpdateRefused> { installer(tmp(), emptyMap(), transport = fake).download(info(url = url)) {} }
        assertTrue(fake.asked.isEmpty())
    }

    @Test
    fun anotherRepositoryOrAPathWithDotsIsRefused() {
        assertTrue(UpdateTrust.isReleaseUrl(base + "a.dmg"))
        assertFalse(UpdateTrust.isReleaseUrl("https://github.com/other/ghostlane/releases/download/v1/a.dmg"))
        assertFalse(UpdateTrust.isReleaseUrl("http://github.com/ghostlane-project/ghostlane/releases/download/v1/a.dmg"))
        assertFalse(UpdateTrust.isReleaseUrl("https://github.com/ghostlane-project/ghostlane/releases/download/../../../evil/a.dmg"))
        assertFalse(UpdateTrust.isReleaseUrl("https://github.com@evil.example/ghostlane-project/ghostlane/releases/download/v1/a.dmg"))
        assertFalse(UpdateTrust.isReleaseUrl("https://github.com.evil.example/ghostlane-project/ghostlane/releases/download/v1/a.dmg"))
        assertFalse(UpdateTrust.isReleaseUrl("https://github.com:8443/ghostlane-project/ghostlane/releases/download/v1/a.dmg"))
    }

    @Test
    fun onlyGitHubsAssetHostsAreFollowedTo() {
        assertTrue(UpdateTrust.isRedirectTarget("https://release-assets.githubusercontent.com/github-production-release-asset/1?x=y"))
        assertTrue(UpdateTrust.isRedirectTarget("https://objects.githubusercontent.com/a"))
        assertFalse(UpdateTrust.isRedirectTarget("https://evil.example/a"))
        assertFalse(UpdateTrust.isRedirectTarget("http://objects.githubusercontent.com/a"))
        assertFalse(UpdateTrust.isRedirectTarget("https://githubusercontent.com.evil.example/a"))
        assertFalse(UpdateTrust.isRedirectTarget("https://raw.githubusercontent.com/a"))
    }

    @Test
    fun aRedirectToAnotherHostIsNotFollowed() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ok/start") { ex ->
            ex.responseHeaders.add("Location", "/evil/payload"); ex.sendResponseHeaders(302, -1); ex.close()
        }
        server.createContext("/ok/fine") { ex -> ex.sendResponseHeaders(200, 2); ex.responseBody.write("hi".toByteArray()); ex.close() }
        server.start()
        try {
            val root = "http://127.0.0.1:${server.address.port}"
            val transport = HttpUpdateTransport(
                allowStart = { it.startsWith("$root/ok/") },
                allowTarget = { it.startsWith("$root/ok/") }
            )
            assertFailsWith<UpdateRefused> { transport.open("$root/ok/start") }
            assertEquals("hi", transport.open("$root/ok/fine").use { String(it.input.readBytes()) })
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun anOlderOrSameVersionIsNeitherOfferedNorInstalled() = runTest {
        assertFalse(UpdateTrust.isNewer("1.0.535", "1.0.535"))
        assertFalse(UpdateTrust.isNewer("1.0.534", "1.0.535"))
        assertFalse(UpdateTrust.isNewer("1.0.9", "1.0.10"), "numbers, not text")
        assertTrue(UpdateTrust.isNewer("1.0.10", "1.0.9"))
        assertFalse(UpdateTrust.isNewer("nightly", "1.0.1"))
        assertFailsWith<UpdateRefused> { installer(tmp(), release()).download(info(version = "1.0.535")) {} }
        assertFailsWith<UpdateRefused> { installer(tmp(), release()).download(info(version = "1.0.2")) {} }
        assertFailsWith<UpdateRefused> { installer(tmp(), release(), running = "1.0.536").download(info()) {} }
        assertFalse(AppUpdateService.isUpdateAvailable(ReleaseChannel.Stable, "v1.0.534", "1.0.535"))
        assertFalse(AppUpdateService.isUpdateAvailable(ReleaseChannel.Nightly, "nightly", "1.0.535"))
    }

    @Test
    fun signedFilesOfAnOlderReleaseUnderAHigherTagAreRefused() = runTest {
        val oldName = "Ghostlane-1.0.530-linux-amd64.AppImage"
        val oldBase = "https://github.com/ghostlane-project/ghostlane/releases/download/v1.0.530/"
        val oldFiles = release(oldName).mapKeys { it.key.replace(base, oldBase) }
        val dir = tmp()
        val offered = info(name = oldName, url = oldBase + oldName, version = "9.9.9")
        assertFailsWith<UpdateRefused> { installer(dir, oldFiles).download(offered) {} }
        assertEquals(0, Files.list(dir).use { it.count() }.toInt())
        assertFailsWith<UpdateRefused> {
            installer(tmp(), release("Ghostlane-linux-amd64.AppImage")).download(info(name = "Ghostlane-linux-amd64.AppImage")) {}
        }
    }

    @Test
    fun aFileNameIsReducedToASafeBaseName() {
        val ext = listOf(".msi", ".exe", ".zip")
        assertEquals("evil.msi", UpdateTrust.safeFileName("..\\..\\Windows\\evil.msi", ext))
        assertEquals("evil.msi", UpdateTrust.safeFileName("../../evil.msi", ext))
        assertNull(UpdateTrust.safeFileName("a..b.msi", ext))
        assertNull(UpdateTrust.safeFileName("evil.sh", ext))
        assertNull(UpdateTrust.safeFileName("my update.msi", ext))
        assertNull(UpdateTrust.safeFileName(".hidden.msi", ext))
        assertNull(UpdateTrust.safeFileName("..\\", ext))
        assertNull(UpdateTrust.safeFileName("", ext))
        assertEquals("Ghostlane-1.0.536-windows-amd64.MSI", UpdateTrust.safeFileName("Ghostlane-1.0.536-windows-amd64.MSI", ext))
    }

    @Test
    fun aNameThatLeavesTheFolderWritesNothingOutsideIt() = runTest {
        val dir = tmp()
        val outer = Files.createDirectories(dir.resolve("updates"))
        val name = "..\\..\\Ghostlane-1.0.536-x.AppImage"
        val bad = info(name = "../../Ghostlane-1.0.536-x.AppImage", url = base + "Ghostlane-1.0.536-x.AppImage")
        // The base name is Ghostlane-1.0.536-x.AppImage, which the signed list must name: it does not.
        assertFailsWith<UpdateRefused> { installer(outer, release("Ghostlane-1.0.536-linux-amd64.AppImage")).download(bad) {} }
        assertEquals(0, Files.list(dir).use { it.filter { p -> p.fileName.toString().endsWith("AppImage") }.count() }.toInt())
        // Where it is named in the signed list it lands inside the folder, under the base name alone.
        val files = release("Ghostlane-1.0.536-x.AppImage")
        val file = installer(outer, files).download(info(name = name, url = base + "Ghostlane-1.0.536-x.AppImage")) {}
        assertEquals(outer.toRealPath(), file.toRealPath().parent)
    }

    @Test
    fun missingSumsOrSignatureFailClosed() = runTest {
        val dir = tmp()
        assertFailsWith<UpdateRefused> { installer(dir, release()).download(info(withSums = false)) {} }
        val noSig = release() - (base + UpdateTrust.SIGNATURE_NAME)
        assertFailsWith<UpdateRefused> { installer(dir, noSig).download(info()) {} }
        val noSums = release() - (base + UpdateTrust.SUMS_NAME)
        assertFailsWith<UpdateRefused> { installer(dir, noSums).download(info()) {} }
        assertEquals(0, Files.list(dir).use { it.count() }.toInt())
    }

    @Test
    fun aSignatureMadeWithAnotherKeyIsRefused() = runTest {
        val dir = tmp()
        assertFailsWith<UpdateRefused> { installer(dir, release(signer = otherKeys.private)).download(info()) {} }
        assertEquals(0, Files.list(dir).use { it.count() }.toInt())
    }

    @Test
    fun sumsChangedAfterSigningAreRefused() = runTest {
        val files = release().toMutableMap()
        files[base + UpdateTrust.SUMS_NAME] = "${"0".repeat(64)}  Ghostlane-1.0.536-linux-amd64.AppImage\n".toByteArray()
        assertFailsWith<UpdateRefused> { installer(tmp(), files).download(info()) {} }
    }

    @Test
    fun aFileWhoseHashIsNotTheListedOneIsRefusedAndRemoved() = runTest {
        val dir = tmp()
        val files = release(listedHash = hex("something else".toByteArray()))
        assertFailsWith<UpdateRefused> { installer(dir, files).download(info()) {} }
        assertEquals(0, Files.list(dir).use { it.count() }.toInt(), "neither the file nor a partial one stays")
    }

    @Test
    fun anAssetTheSignedListDoesNotNameIsRefused() = runTest {
        val files = release("Ghostlane-1.0.536-linux-amd64.AppImage") +
            (base + "Ghostlane-1.0.536-other.AppImage" to body)
        assertFailsWith<UpdateRefused> { installer(tmp(), files).download(info(name = "Ghostlane-1.0.536-other.AppImage")) {} }
    }

    @Test
    fun aDownloadPastTheSizeCapIsStopped() = runTest {
        val dir = tmp()
        val big = object : UpdateTransport {
            override fun open(url: String): UpdateStream =
                if (url.endsWith(".AppImage")) UpdateStream(
                    object : java.io.InputStream() { override fun read(): Int = 0 },
                    -1L
                ) else Fake(release()).open(url)
        }
        assertFailsWith<UpdateRefused> { installer(dir, emptyMap(), transport = big, cap = 100_000L).download(info()) {} }
        assertEquals(0, Files.list(dir).use { it.count() }.toInt())
        val declared = object : UpdateTransport {
            override fun open(url: String): UpdateStream =
                if (url.endsWith(".AppImage")) UpdateStream(java.io.ByteArrayInputStream(ByteArray(1)), 100_001L)
                else Fake(release()).open(url)
        }
        assertFailsWith<UpdateRefused> { installer(dir, emptyMap(), transport = declared, cap = 100_000L).download(info()) {} }
    }

    @Test
    fun anExtensionOfAnotherSystemIsRefused() = runTest {
        val files = release("Ghostlane-1.0.536-windows-amd64.msi")
        assertFailsWith<UpdateRefused> { installer(tmp(), files).download(info(name = "Ghostlane-1.0.536-windows-amd64.msi")) {} }
    }

    private fun oldAppImage(): Path {
        val folder = tmp()
        val old = Files.write(folder.resolve("Ghostlane-1.0.535-linux-amd64.AppImage"), "old".toByteArray())
        Files.setPosixFilePermissions(old, PosixFilePermissions.fromString("rwxr-x---"))
        return old
    }

    @Test
    fun theRunningAppImageIsReplacedUnderItsOwnName() = runTest {
        assumePosix()
        val updates = tmp()
        val old = oldAppImage()
        val shown = mutableListOf<Path>()
        val installer = installer(updates, release(), appImage = old, shown = shown)

        val outcome = installer.settleOnLinux(installer.download(info()) {})

        assertEquals(UpdateOutcome.Replaced, outcome)
        assertTrue(body.contentEquals(Files.readAllBytes(old)))
        assertEquals("rwxr-x---", PosixFilePermissions.toString(Files.getPosixFilePermissions(old)))
        assertEquals(listOf(old.fileName), Files.list(old.parent).use { it.map { p -> p.fileName }.toList() }, "nothing is left beside it")
        assertEquals(0, Files.list(updates).use { it.count() }.toInt(), "the download is not kept twice")
        assertTrue(shown.isEmpty())
    }

    @Test
    fun withoutAnAppImageTheDownloadCanBeStartedAndItsFolderIsShown() = runTest {
        assumePosix()
        for (appImage in listOf(null, tmp().resolve("gone.AppImage"))) {
            val updates = tmp()
            val shown = mutableListOf<Path>()
            val installer = installer(updates, release(), appImage = appImage, shown = shown)
            val file = installer.download(info()) {}

            val outcome = installer.settleOnLinux(file)

            assertEquals(UpdateOutcome.Saved(file), outcome)
            assertTrue(Files.isExecutable(file))
            assertEquals(listOf(file.parent), shown)
        }
    }

    @Test
    fun anAppImageNamedByAnotherProgramIsNotOurs() {
        val env = mapOf("APPIMAGE" to "/opt/apps/Other.AppImage", "APPDIR" to "/tmp/.mount_OtherX")
        assertNull(runningAppImage(env::get, "/tmp/.mount_GhostX/lib/runtime"))
        assertNull(runningAppImage(env::get, "/usr/lib/jvm/java-21"))
        assertNull(runningAppImage({ null }, "/tmp/.mount_OtherX/lib/runtime"))
        assertEquals(Path.of("/opt/apps/Other.AppImage"), runningAppImage(env::get, "/tmp/.mount_OtherX/lib/runtime"))
    }

    private fun assumePosix() =
        org.junit.Assume.assumeTrue("posix" in java.nio.file.FileSystems.getDefault().supportedFileAttributeViews())

    @Test
    fun theReleaseFilesAreFoundByName() = runTest {
        val json = """{"tag_name":"v1.0.536","html_url":"https://x","assets":[
          {"name":"Ghostlane-1.0.536-linux-amd64.AppImage","browser_download_url":"${base}Ghostlane-1.0.536-linux-amd64.AppImage","size":5},
          {"name":"SHA256SUMS.txt","browser_download_url":"${base}SHA256SUMS.txt","size":5},
          {"name":"SHA256SUMS.txt.sig","browser_download_url":"${base}SHA256SUMS.txt.sig","size":5}]}"""
        val engine = MockEngine { respond(json) }
        val service = AppUpdateService(HttpClient(engine), currentVersion = "1.0.535", platform = platform)
        val found = service.check(ReleaseChannel.Stable).getOrThrow()
        assertEquals(base + "SHA256SUMS.txt", found.sums?.downloadUrl)
        assertEquals(base + "SHA256SUMS.txt.sig", found.sumsSignature?.downloadUrl)
        assertTrue(found.isUpdateAvailable)
    }
}
