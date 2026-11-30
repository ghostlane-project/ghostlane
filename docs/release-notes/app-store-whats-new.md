# App Store: What's New

Paste the section below the line into App Store Connect, in the version's
*What's New in This Version*. English only: the listing has one language.

How it is written, because two rejections were about this text:

- It is what changed for an iPhone since the version that is **live on the
  store**, not since the last TestFlight build. The live one is in
  `curl -s "https://itunes.apple.com/lookup?bundleId=org.proofkit.app&country=us"`
  (`version`, `releaseNotes`). When this was written (2026-11-30, late) it
  was still 1.0.481, with 1.0.509 in review, and the text below is for
  1.0.510 and the release after it. Once a later version is live, the
  lines for what that version already carried come out.
- Only what someone with an iPhone can see. Nothing about other platforms,
  and none of what the iOS build does not show.
- Not the release body and not `pending.md`: those are for every platform.

---

Rooms (olcRTC)
• Rooms on one more meeting service now connect. In the last version they failed with "unsupported provider".
• Rooms on another meeting service downloaded at a fraction of the speed the connection allowed. They are several times faster now.
• A room on a service the app no longer carries is refused with a short message before the tunnel starts, not after a failed connection.

Servers
• Every kind of server now runs on the network engine introduced in the last version. Some kinds still used the old one; they now use far less memory too.
• When a provider's device limit turns this device away, or the provider has blocked it, the app says so, with the provider's reason. Some providers' refusals used to show as an error.
• A provider can keep the details of its server list off the screen. Such a list shows no server details, sharing or QR code.
