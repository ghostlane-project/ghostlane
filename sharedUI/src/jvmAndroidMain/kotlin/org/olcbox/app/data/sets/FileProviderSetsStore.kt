package org.olcbox.app.data.sets

import java.io.File
import java.io.FileOutputStream

/**
 * The sets kept in [dir], handed to the core in [coreDir].
 *
 * [replace] puts its first file in the place of its second in one step:
 * [File.renameTo] on Android; the desktop has its own, because on Windows this
 * one refuses to replace.
 */
class FileProviderSetsStore(
    private val dir: File,
    private val coreDir: File,
    private val replace: (File, File) -> Boolean = File::renameTo
) : ProviderSetsStore {
    override fun names(): List<String> = dir.list()?.toList().orEmpty()

    override fun size(name: String): Long? = File(dir, name).takeIf { it.isFile }?.length()

    override fun read(name: String): ByteArray? =
        runCatching { File(dir, name).takeIf { it.isFile }?.readBytes() }.getOrNull()

    override fun write(name: String, bytes: ByteArray): Boolean = place(dir, name) { it.write(bytes) }

    override fun delete(name: String) {
        File(dir, name).delete()
    }

    override fun handToCore(name: String, target: String): String? {
        val source = File(dir, name)
        if (!source.isFile) return null
        val placed = place(coreDir, target) { out -> source.inputStream().use { it.copyTo(out) } }
        return coreDir.absolutePath.takeIf { placed }
    }

    private fun place(folder: File, name: String, fill: (FileOutputStream) -> Unit): Boolean {
        val partial = File(folder, "$name$PARTIAL")
        return runCatching {
            folder.mkdirs()
            FileOutputStream(partial).use(fill)
            replace(partial, File(folder, name))
        }.getOrDefault(false).also { if (!it) partial.delete() }
    }

    private companion object {
        const val PARTIAL = ".partial"
    }
}
