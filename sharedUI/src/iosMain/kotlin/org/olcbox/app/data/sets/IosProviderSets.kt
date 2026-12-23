package org.olcbox.app.data.sets

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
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
    private val keeper by lazy { ProviderSetsKeeper(IosProviderSetsStore(), IPHONE_NAMES, IPHONE_ADDRESSES) }

    /** The one keeper of the process: two of them would download the same files beside each other. */
    fun keeper(): ProviderSetsKeeper = keeper

    /**
     * What an iPhone's tunnel has room for: it has 50 MB for everything, and
     * the two largest lists people use together, 275,000 names and 89,000
     * ranges, take 12 MB of them.
     */
    private const val IPHONE_NAMES = 300_000
    private const val IPHONE_ADDRESSES = 120_000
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

    override fun read(name: String): ByteArray? {
        val data = dir?.let { NSData.dataWithContentsOfFile("$it/$name") } ?: return null
        val bytes = ByteArray(data.length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        return bytes
    }

    override fun write(name: String, bytes: ByteArray): Boolean {
        val folder = dir?.takeIf(::made) ?: return false
        val data = if (bytes.isEmpty()) NSData() else bytes.usePinned {
            NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong())
        }
        return data.writeToFile("$folder/$name", atomically = true)
    }

    override fun delete(name: String) {
        dir?.let { files.removeItemAtPath("$it/$name", null) }
    }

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
