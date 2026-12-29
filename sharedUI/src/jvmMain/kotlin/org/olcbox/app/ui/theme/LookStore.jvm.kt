package org.olcbox.app.ui.theme

import org.olcbox.app.desktop.DesktopPaths
import java.nio.file.Files
import java.nio.file.Path

/** The look as a word in a small file of the app's own directory. [file] is asked at each use. */
internal class FileLookStore(private val file: () -> Path) : LookStore {
    override fun read(): String = Files.readString(file()).trim()

    override fun write(value: String) {
        val path = file()
        Files.createDirectories(path.parent)
        Files.writeString(path, value)
    }
}

internal actual fun systemLookStore(): LookStore = FileLookStore { DesktopPaths.appDataDir().resolve("look") }
