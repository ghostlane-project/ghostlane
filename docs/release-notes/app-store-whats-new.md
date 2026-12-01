# App Store: What's New

Paste the section below the line into App Store Connect, in the version's
*What's New in This Version*. English only: the listing has one language.

How it is written, because two rejections were about this text:

- It is what changed for an iPhone since the version that is **live on the
  store**, not since the last TestFlight build. The live one is in
  `curl -s "https://itunes.apple.com/lookup?bundleId=org.proofkit.app&country=us"`
  (`version`, `releaseNotes`). When this was written (2026-12-01) it was
  1.0.509, and the text below is for 1.0.511 and the release after it.
  Once a later version is live, the lines for what that version already
  carried come out.
- Only what someone with an iPhone can see. Nothing about other platforms,
  and none of what the iOS build does not show.
- Not the release body and not `pending.md`: those are for every platform.

---

Server lists
• A provider can keep the details of its server list off the screen. Such a list shows no server details, sharing or QR code.
• A server list added from a plain file shows when it was updated as soon as you add it.
