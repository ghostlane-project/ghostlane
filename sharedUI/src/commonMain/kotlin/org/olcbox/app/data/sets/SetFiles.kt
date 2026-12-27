package org.olcbox.app.data.sets

import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** The file at [path] to be written piece by piece, or null when it cannot be. */
internal fun fileSink(path: String, append: Boolean): RawSink? =
    runCatching { SystemFileSystem.sink(Path(path), append) }.getOrNull()

/** The file at [path] to be read piece by piece, or null when there is none. */
internal fun fileSource(path: String): RawSource? =
    runCatching { SystemFileSystem.source(Path(path)) }.getOrNull()
