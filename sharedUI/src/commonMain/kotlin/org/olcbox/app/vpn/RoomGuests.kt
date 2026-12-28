package org.olcbox.app.vpn

/**
 * The file the core keeps a meeting room's guest in. A room takes only so many
 * guests in its whole life, so every start, check and ping of this device has
 * to name the same file; a copy of it must never reach a second device, which
 * would be the same guest and put this one out of the room.
 */
object RoomGuests {
    const val FILE_NAME = "room-guests.json"
}
