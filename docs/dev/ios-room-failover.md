# iPhone: following a server that moves between olcRTC rooms

Some olcRTC servers change rooms. The server names the next room in the list, in a
`##rooms:` line under the location, and retires the old one. The list is often reachable
only through the tunnel, so the phone has to learn the next room while the current one
still works. iOS suspends the app soon after it leaves the screen, while the tunnel
extension runs for hours. So on iPhone the extension does this itself.

## The parts

| Where | What it does |
|---|---|
| shared Kotlin (`LocationConfig.failoverRoomIds`, `LocationsDatasource`) | reads `##rooms`, keeps the list with the location |
| `IosVpnManager`, `IosBridge`, `OlcboxIosApp.swift` | puts `failoverRooms` into `olcrtc.json`; while connected, sends a changed list to the extension as an `olcrtc-rooms` message naming the carrier |
| `OlcrtcEngine.swift` | hands the client the first room and the others, and relaunches it |
| `RoomKeeper.swift` | reads the list again after each new session and every five minutes; restarts a client whose rooms all ended |
| `RoomList.swift` | picks the line of the running carrier and key from the answer |
| `RoomHandover.swift` | sees that the phone moved to another network and reconnects there without waiting for the old path to time out |
| `RoomMemory` (App Group, `olcrtc-rooms.json`) | the last list learned, merged into the app's list at the next start |
| `DeviceHeaders.swift` | asks for the list with the same device headers as the app |

## Rules

- A location is carrier **and** key. A platform can list one key for several services, and
  a room of one cannot be joined by the client of another. A list for another carrier is
  dropped.
- At most one read in 15 seconds. A failed read is tried again after 30 seconds. A restart
  waits 2 to 20 seconds and never gives up.
- An answer that turns the device away (a device limit) is not a list: the rooms held stay,
  the reason goes to `olcrtc.log`, and the next try is the five-minute one.
- The request for the list goes through the tunnel, not pinned to the physical interface.
- Logs name a room by the first eight hex digits of its SHA-256, never by its id.

## Limit

If every room in the list is dead, nothing here can fetch a new list without a tunnel. The
person connects another server.

## Tests

`scripts/test-ios-room-list.sh` (on any swift.org toolchain) covers `RoomList`,
`RoomMemory`'s rules and `DeviceHeaders` against the Kotlin it copies. PR checks run it
when the extension or the shared Kotlin changes.
