package org.olcbox.app.rustcore

import org.ghostlane.olcrtc.setGuestStore
import org.olcbox.app.App
import org.olcbox.app.vpn.RoomGuests
import java.io.File

/**
 * Tells the core where this phone keeps a room's guest ([RoomGuests]), once in the
 * process and before the first runtime that joins a room: the session's start and
 * the room check and ping both ask. The app runs in one process.
 *
 * The directory is the one Android never backs up and never moves to another
 * phone.
 */
internal object RustRoomGuests {
    private val told: Unit by lazy {
        setGuestStore(File(App.appContext.noBackupFilesDir, RoomGuests.FILE_NAME).absolutePath)
    }

    fun keep() = told
}
