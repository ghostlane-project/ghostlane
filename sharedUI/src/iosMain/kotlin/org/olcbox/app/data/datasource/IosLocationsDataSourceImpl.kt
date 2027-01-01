package org.olcbox.app.data.datasource

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.olcbox.app.data.LEGACY_LOCATIONS_BUNDLE_FILE_NAME
import org.olcbox.app.data.LOCATIONS_BUNDLE_FILE_NAME
import org.olcbox.app.data.model.LocationBundleV4
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToFile

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosLocationsDataSourceImpl(
    appDirectoryName: String = "Olcbox"
) : LocationsDataSource {

    private val appDir: String = applicationSupportDirectory(appDirectoryName)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = true
    }

    private val bundlePath: String
        get() = appDir.childPath(LOCATIONS_BUNDLE_FILE_NAME)

    private val legacyBundlePath: String
        get() = appDir.childPath(LEGACY_LOCATIONS_BUNDLE_FILE_NAME)

    private val deviceIdentityPath: String
        get() = appDir.childPath("device_identity")

    /**
     * The stored bundle, by the three answers [readStoredFile] keeps apart.
     * They are decided there, in the shared code, where tests hold them; what
     * is said here is which file is there, how its text is read and how it is
     * decoded.
     *
     * None at once when there is no file: a fresh install waits for nothing.
     *
     * A file that is there and whose text cannot be read is not none, and is
     * read again for a while. iOS keeps the app's files closed from a restart
     * of the device until it is first unlocked, and may start the app in that
     * time, before anyone opens it. Taken for none, the store read as a fresh
     * install's: the intro was shown again and the list of servers was empty,
     * with the lists still in the file. Only when the text stays unreadable
     * to the end of that wait is the answer what it was before, none.
     *
     * Text that was read and does not decode is answered as before, with no
     * waiting: there is nothing in it to wait for.
     */
    override suspend fun loadLocationBundle(): LocationBundleV4? = withContext(Dispatchers.Default) {
        readStoredFile(
            path = bundlePath.takeIf { fileExists(it) } ?: legacyBundlePath.takeIf { fileExists(it) },
            read = { path -> readText(path) },
            decode = { text -> json.decodeFromString(LocationBundleV4.serializer(), text).normalized() }
        )
    }

    override suspend fun hasStoredBundle(): Boolean = withContext(Dispatchers.Default) {
        fileExists(bundlePath) || fileExists(legacyBundlePath)
    }

    override suspend fun saveLocationBundle(bundle: LocationBundleV4): Unit = withContext(Dispatchers.Default) {
        ensureDirectory(appDir)
        writeText(
            bundlePath,
            json.encodeToString(LocationBundleV4.serializer(), bundle.normalized())
        )
    }

    private val sessionRecordPath: String
        get() = appDir.childPath("groups-session.json")

    override suspend fun loadSessionRecord(): String? = withContext(Dispatchers.Default) { readText(sessionRecordPath) }

    override suspend fun saveSessionRecord(text: String?): Unit = withContext(Dispatchers.Default) {
        if (text == null) {
            NSFileManager.defaultManager.removeItemAtPath(sessionRecordPath, null)
        } else {
            ensureDirectory(appDir)
            writeText(sessionRecordPath, text)
        }
    }

    override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()

    override suspend fun loadLegacyActiveLocationId(): String? = null

    /**
     * None only when there is no file. A file that is there and cannot be read
     * is an exception, not none: none makes a new id, which a list's provider
     * would count as another device.
     */
    override suspend fun loadDeviceIdentity(): String? = withContext(Dispatchers.Default) {
        if (!fileExists(deviceIdentityPath)) return@withContext null
        val text = readText(deviceIdentityPath)
            ?: throw IllegalStateException("device_identity is there and could not be read")
        text.trim().ifBlank { null }
    }

    /** An exception when the id is not written: an id that is not kept is not handed out. */
    override suspend fun saveDeviceIdentity(value: String): Unit = withContext(Dispatchers.Default) {
        ensureDirectory(appDir)
        val written = NSString.create(string = value.trim()).writeToFile(
            path = deviceIdentityPath,
            atomically = true,
            encoding = NSUTF8StringEncoding,
            error = null
        )
        if (!written) throw IllegalStateException("device_identity could not be written")
        protect(deviceIdentityPath)
    }

    /**
     * The lists are here and iOS keeps them closed: the phone has not been
     * unlocked since its restart. See [loadLocationBundle].
     */
    fun isClosedUntilUnlock(): Boolean = fileExists(bundlePath) && readText(bundlePath) == null

    private fun readText(path: String): String? {
        if (!fileExists(path)) return null
        return NSString.create(
            contentsOfFile = path,
            encoding = NSUTF8StringEncoding,
            error = null
        )?.toString()
    }

    private fun writeText(path: String, value: String) {
        NSString.create(string = value).writeToFile(
            path = path,
            atomically = true,
            encoding = NSUTF8StringEncoding,
            error = null
        )
        protect(path)
    }

    /**
     * Closed from a restart of the device until its first unlock and open
     * after it, the system's usual class, said so that nothing widens it. It
     * belongs to the file, and an atomic write leaves a new one.
     */
    private fun protect(path: String) {
        NSFileManager.defaultManager.setAttributes(
            mapOf<Any?, Any?>(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication),
            ofItemAtPath = path,
            error = null
        )
    }

    private fun fileExists(path: String): Boolean {
        return NSFileManager.defaultManager.fileExistsAtPath(path)
    }

    private fun applicationSupportDirectory(appDirectoryName: String): String {
        val base = NSFileManager.defaultManager
            .URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask)
            .firstOrNull()
            ?.let { it as? NSURL }
            ?.path
            ?: error("Application Support directory is unavailable")
        val path = base.childPath(appDirectoryName)
        ensureDirectory(path)
        // The lists and their keys stay out of backups: the folder, and so
        // everything in it. A new phone is given the lists again.
        NSURL.fileURLWithPath(path, isDirectory = true)
            .setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
        return path
    }

    private fun ensureDirectory(path: String) {
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = path,
            withIntermediateDirectories = true,
            attributes = null,
            error = null
        )
    }

    private fun String.childPath(child: String): String {
        return trimEnd('/') + "/" + child
    }
}
