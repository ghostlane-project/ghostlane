package org.olcbox.app.update

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** What the phone's updater takes and installs; the parts that need no phone. */
class AndroidUpdateTrustTest {
    private val start = "https://github.com/ghostlane-project/ghostlane/releases/download/v1.2.3/Ghostlane-1.2.3.apk"

    private class Answer(url: URL, private val status: Int, private val location: String?) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderField(name: String?) = location.takeIf { name == "Location" }
        override fun getInputStream() = ByteArrayInputStream(ByteArray(3))
    }

    private fun server(vararg answers: Pair<String, Pair<Int, String?>>): Pair<(URL) -> HttpURLConnection, List<String>> {
        val asked = mutableListOf<String>()
        val table = answers.toMap()
        val connect: (URL) -> HttpURLConnection = { url ->
            asked.add(url.toString())
            val (status, location) = table.getValue(url.toString())
            Answer(url, status, location)
        }
        return connect to asked
    }

    @Test
    fun aReleaseFileIsFollowedToGithubsAssetHost() {
        val asset = "https://release-assets.githubusercontent.com/x"
        val (connect, asked) = server(start to (302 to asset), asset to (200 to null))
        openReleaseFile(start, connect)
        assertEquals(listOf(start, asset), asked)
    }

    @Test
    fun anotherStartIsNotEvenAsked() {
        val (connect, asked) = server()
        assertFailsWith<UpdateRefused> { openReleaseFile("https://example.com/Ghostlane.apk", connect) }
        assertEquals(emptyList(), asked)
    }

    @Test
    fun aRedirectElsewhereIsNotFollowed() {
        for (next in listOf("https://example.com/a.apk", "http://objects.githubusercontent.com/a.apk")) {
            val (connect, asked) = server(start to (302 to next))
            assertFailsWith<UpdateRefused> { openReleaseFile(start, connect) }
            assertEquals(listOf(start), asked)
        }
    }

    @Test
    fun redirectsEnd() {
        val (connect, _) = server(start to (302 to start))
        assertFailsWith<UpdateRefused> { openReleaseFile(start, connect) }
    }

    @Test
    fun aBodyPastTheCapIsRefused() {
        val whole = ByteArray(100) { it.toByte() }
        val out = ByteArrayOutputStream()
        copyCapped(ByteArrayInputStream(whole), out, max = 100) {}
        assertContentEquals(whole, out.toByteArray())
        assertFailsWith<UpdateRefused> { copyCapped(ByteArrayInputStream(whole), ByteArrayOutputStream(), max = 99) {} }
    }

    private val installed = ApkIdentity("org.proofkit.app", 10, setOf("aa"))

    @Test
    fun aNewerBuildOfThisAppIsInstalled() {
        assertNull(apkRefusal(installed, installed.copy(versionCode = 11)))
        assertNull(apkRefusal(installed, installed))
        assertNull(apkRefusal(installed, installed.copy(versionCode = 11, signers = setOf("aa", "bb"))))
    }

    @Test
    fun anythingElseIsNot() {
        assertEquals(ApkRefusal.Unreadable, apkRefusal(installed, null))
        assertEquals(ApkRefusal.Unreadable, apkRefusal(null, installed))
        assertEquals(ApkRefusal.OtherApp, apkRefusal(installed, installed.copy(packageName = "org.other")))
        assertEquals(ApkRefusal.OtherSigner, apkRefusal(installed, installed.copy(signers = setOf("bb"))))
        assertEquals(ApkRefusal.OtherSigner, apkRefusal(installed, installed.copy(signers = emptySet())))
        assertEquals(ApkRefusal.OtherSigner, apkRefusal(installed.copy(signers = emptySet()), installed))
        assertEquals(ApkRefusal.Older, apkRefusal(installed, installed.copy(versionCode = 9)))
    }
}
