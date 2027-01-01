package org.olcbox.app.data.sets

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import org.olcbox.app.net.core.CoreBlockedOnly
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy
import platform.posix.rename

/** Where this iPhone keeps the sets of its lists' routing profiles. */
object IosProviderSets {
    private val keeper by lazy { ProviderSetsKeeper(IosProviderSetsStore(), SetsRoom.IPHONE) }

    /** The one keeper of the process: two of them would download the same files beside each other. */
    fun keeper(): ProviderSetsKeeper = keeper

    /**
     * What the rules of the lists that go by them name, converted by [converter]
     * here in the app and handed to the core's folder; the extension only reads it.
     */
    fun listSets(converter: SetsConverter): ListSetsKeeper =
        ListSetsKeeper(IosProviderSetsStore(), converter, SetsRoom.IPHONE)

    /** The groups of the lists, in the same folder. */
    fun listGroups(): ListGroupsKeeper = ListGroupsKeeper(IosProviderSetsStore())

    /**
     * Puts Re:filter's list where the tunnel's core reads it, for the
     * blocked-only mode; false when it could not be put there. The one that is
     * there stays when it is this build's.
     */
    suspend fun handRefilter(): Boolean = withContext(Dispatchers.Default) {
        val store = IosProviderSetsStore()
        val name = CoreBlockedOnly.FILE.name
        store.readForCore(name)?.let(CoreBlockedOnly::isTheList) == true || store.writeForCore(name, CoreBlockedOnly.bytes())
    }
}

/**
 * The sets kept with what the app can download again, and handed to the core in
 * the folder the app shares with its tunnel: `geodata` there is what
 * `CoreEngine.swift` tells the core to read.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class IosProviderSetsStore : ProviderSetsStore {
    private val files get() = NSFileManager.defaultManager

    private val dir: String? =
        (NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).firstOrNull() as? String)
            ?.let { "$it/provider-sets" }

    private val coreDir: String? get() =
        files.containerURLForSecurityApplicationGroupIdentifier(APP_GROUP)?.path?.let { "$it/$CORE_DIR" }

    override fun names(): List<String> =
        dir?.let { files.contentsOfDirectoryAtPath(it, null) }.orEmpty().filterIsInstance<String>()

    override fun size(name: String): Long? {
        val path = dir?.let { "$it/$name" } ?: return null
        return (files.attributesOfItemAtPath(path, null)?.get(NSFileSize) as? NSNumber)?.longLongValue
    }

    override fun read(name: String): ByteArray? = dir?.let { readFile("$it/$name") }

    fun readForCore(name: String): ByteArray? = coreDir?.let { readFile("$it/$name") }

    /** Whole or not at all: the core may be reading the folder. */
    fun writeForCore(name: String, bytes: ByteArray): Boolean {
        val folder = coreDir?.takeIf(::made) ?: return false
        return writeFile("$folder/$name", bytes)
    }

    private fun readFile(path: String): ByteArray? {
        val data = NSData.dataWithContentsOfFile(path) ?: return null
        val bytes = ByteArray(data.length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        return bytes
    }

    override fun write(name: String, bytes: ByteArray): Boolean {
        val folder = dir?.takeIf(::made) ?: return false
        return writeFile("$folder/$name", bytes)
    }

    private fun writeFile(path: String, bytes: ByteArray): Boolean {
        val data = if (bytes.isEmpty()) NSData() else bytes.usePinned {
            NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong())
        }
        return data.writeToFile(path, atomically = true)
    }

    override fun delete(name: String) {
        dir?.let { files.removeItemAtPath("$it/$name", null) }
    }

    override fun sink(name: String, append: Boolean): RawSink? =
        dir?.takeIf(::made)?.let { fileSink("$it/$name", append) }

    override fun source(name: String): RawSource? = dir?.let { fileSource("$it/$name") }

    override fun move(from: String, to: String): Boolean =
        dir?.let { rename("$it/$from", "$it/$to") == 0 } == true

    override fun path(name: String): String? = dir?.takeIf(::made)?.let { "$it/$name" }

    override fun handToCore(name: String, target: String): String? {
        val source = dir?.let { "$it/$name" }?.takeIf { files.fileExistsAtPath(it) } ?: return null
        val folder = coreDir?.takeIf(::made) ?: return null
        val partial = "$folder/$target.partial"
        files.removeItemAtPath(partial, null)
        if (!files.copyItemAtPath(source, partial, null)) return null
        return folder.takeIf { rename(partial, "$folder/$target") == 0 }
    }

    private fun made(folder: String): Boolean =
        files.fileExistsAtPath(folder) || files.createDirectoryAtPath(folder, true, null, null)

    private companion object {
        const val APP_GROUP = "group.org.proofkit.app"
        const val CORE_DIR = "geodata"
    }
}
