package org.olcbox.app.data.sets

import kotlinx.io.RawSink
import kotlinx.io.RawSource
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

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

    override fun path(name: String): String? {
        dir.mkdirs()
        return File(dir, name).absolutePath
    }

    override fun size(name: String): Long? = File(dir, name).takeIf { it.isFile }?.length()

    override fun read(name: String): ByteArray? =
        runCatching { File(dir, name).takeIf { it.isFile }?.readBytes() }.getOrNull()

    override fun write(name: String, bytes: ByteArray): Boolean = place(dir, name) { it.write(bytes) }

    override fun delete(name: String) {
        File(dir, name).delete()
    }

    override fun sink(name: String, append: Boolean): RawSink? {
        dir.mkdirs()
        return fileSink(File(dir, name).absolutePath, append)
    }

    override fun source(name: String): RawSource? = fileSource(File(dir, name).absolutePath)

    override fun move(from: String, to: String): Boolean =
        runCatching { replace(File(dir, from), File(dir, to)) }.getOrDefault(false)

    override fun handToCore(name: String, target: String): String? {
        val source = File(dir, name)
        if (!source.isFile) return null
        // The core keeps the list it compiled while the file is the same one, and compiling takes it seconds.
        if (same(source, File(coreDir, target))) return coreDir.absolutePath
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

    private fun same(one: File, other: File): Boolean = runCatching {
        other.isFile && one.length() == other.length() &&
            one.inputStream().use { left -> other.inputStream().use { right -> sameBytes(left, right) } }
    }.getOrDefault(false)

    private fun sameBytes(left: InputStream, right: InputStream): Boolean {
        val here = ByteArray(COMPARED)
        val there = ByteArray(COMPARED)
        while (true) {
            val got = left.fill(here)
            if (got != right.fill(there)) return false
            for (at in 0 until got) if (here[at] != there[at]) return false
            if (got < here.size) return true
        }
    }

    /** Reads until [into] is full or the stream ends; how many bytes it holds. */
    private fun InputStream.fill(into: ByteArray): Int {
        var filled = 0
        while (filled < into.size) {
            val got = read(into, filled, into.size - filled)
            if (got < 0) break
            filled += got
        }
        return filled
    }

    private companion object {
        const val PARTIAL = ".partial"
        const val COMPARED = 64 * 1024
    }
}
