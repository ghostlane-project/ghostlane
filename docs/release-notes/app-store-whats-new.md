# App Store: What's New

Paste the section below the line into App Store Connect, in the version's
*What's New in This Version*. English only: the listing has one language.

How it is written, because two rejections were about this text:

- It is what changed for an iPhone since the version that is **live on the
  store**, not since the last TestFlight build. The live one is in
  `curl -s "https://itunes.apple.com/lookup?bundleId=org.proofkit.app&country=us"`
  (`version`, `releaseNotes`). When this was written (2026-12-04) it was
  1.0.511 (Apple did not take 1.0.514), and the text below is for the
  release after 1.0.514: it counts what 1.0.514 carried too.
  Once a later version is live, the lines for what that version already
  carried come out.
- Only what someone with an iPhone can see. Nothing about other platforms,
  and none of what the iOS build does not show.
- Not the release body and not `pending.md`: those are for every platform.

---

Rooms
• Rooms work over two more meeting services.
• A room on a service this version does not know is refused with a line that says to update the app. It is no longer read as a room on another service.
• A room on a service the app no longer carries is refused with a line that names no other service.

Server lists
• A server list stops asking its spare address once the provider takes it back.

Log
• The log page redraws less while new lines arrive, and the main screen no longer reads the log.
