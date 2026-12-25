# App Store: What's New

Paste the section below the line into App Store Connect, in the version's
*What's New in This Version*. English only: the listing has one language.

How it is written, because two rejections were about this text:

- It is what changed for an iPhone since the version that is **live on the
  store**, not since the last TestFlight build. The live one is in
  `curl -s "https://itunes.apple.com/lookup?bundleId=org.proofkit.app&country=us"`
  (`version`, `releaseNotes`). When this was written (2026-12-25) it was
  1.0.533, with 1.0.544 in review, and the text below is for the release
  after 1.0.544: it counts only what came after that one.
  Once a later version is live, the lines for what that version already
  carried come out.
- Only what someone with an iPhone can see. Nothing about other platforms,
  and none of what the iOS build does not show.
- Not the release body and not `pending.md`: those are for every platform.

---

Rooms
• Rooms work over one more meeting service.

Connecting
• When the server you tap does not answer, the app connects through another one from the same list, of the same country first, and says so.
• A server's country is also read from the flag in its name.

Server lists
• A list with no end date no longer says that its traffic resets in thousands of days.

Settings
• A VPN profile that still had the app's first name in Settings is renamed at the next connection.
