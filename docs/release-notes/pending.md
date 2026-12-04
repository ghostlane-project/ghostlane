### Providers: a spare address can be taken back

A list's answer can name a spare address in `fallback-url`, asked when the list's own address does not answer. The app kept the last spare it was given until another replaced it. Now `fallback-url: 0` takes it back, as `0` already does for `announce` and `sub-info-text` ([providers](../providers.md)).

### Rooms: the refusal of a retired service names no other service

A room on a service the app no longer carries is refused before anything starts, with a line that says so. That line also named three services to use instead, and a service named there can stop taking guests while the line stays in installed copies. It now reads "Use a room on another service." and names none.

### Rooms on Kontur Talk

Rooms on Kontur Talk (olcRTC over its meetings' Jitsi bridge, the lane `datachannel`). A room is written as the room's link, with or without the `https://`.
