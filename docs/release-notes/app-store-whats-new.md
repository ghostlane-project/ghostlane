# App Store: What's New

Paste the section below the line into App Store Connect, in the version's
*What's New in This Version*. English only: the listing has one language.

How it is written, because two rejections were about this text:

- It is what changed for an iPhone since the version that is **live on the
  store**, not since the last TestFlight build. The live one is in
  `curl -s "https://itunes.apple.com/lookup?bundleId=org.proofkit.app&country=us"`
  (`version`, `releaseNotes`). When this was written (2026-12-30) it was
  1.0.544, and the text below counts what came after that one.
- Only what someone with an iPhone can see. Nothing about other platforms,
  and none of what the iOS build does not show.
- Not the release body and not `pending.md`: those are for every platform.

---

Groups of servers
• A list can bring groups of servers: one for video, one for a messenger, one for everything else. Each site goes through the server of its group, all in one connection.
• Choose a group's server with a press, or leave the choice to the app.
• What goes where: the sites your apps open, the server each went through, and why. Press a site to send it another way.

Rooms
• A room opens sooner.
• When the Wi-Fi is lost, a room moves to mobile data sooner.
• A room is two to three times as fast on a good network, and no longer nearly stops on a poor one.
• A large download no longer keeps the next page waiting.
• A room whose connection drops is back in seconds.
• Rooms work over more meeting services.
• A room no longer fills up with old guests of the same phone.
• While a room reconnects, the names of the sites you open wait for it.
• Each connection to a room has keys of its own when the room's server is new enough, so a key that leaks later opens nothing recorded before.
• A room's link can name the key of its server. The app then takes no other.

Servers
• Five more protocols, among them WireGuard, TUIC and AnyTLS: by a link, or by the text of a .conf file.
• A list made for another app works as it is: the captions under its servers, its settings, its rules and its spare address.
• Servers that went missing from a list without a word now appear, and adding a list says how many were left out and why.
• Every parameter of a server's link is read.
• More servers connect: VLESS with encryption, older VMess, Hysteria2 with the newer obfuscation.
• Long VMess downloads no longer break off.
• Hysteria2 servers with port hopping work, and pages start to open sooner over Hysteria2.
• A link that asks for something the app does not have says so when you connect it, instead of never answering.
• When a server does not pass a check, the log says which request failed and how.

Private by default
• While you change servers, nothing goes past the VPN.
• Lists and keys are not part of a backup. On a new phone, add your lists again.
• On a locked phone the VPN is switched off only after you unlock it.
• A link or key the app copies leaves the clipboard after ten minutes.
• Screens that show keys are covered in the app switcher.

A clearer app
• A light theme: Settings, Theme. It stays dark until you choose.
• One calm column and one button: Connect, Connected, Disconnect.
• With no server yet, the screen says what to add and opens the guide on how. Adding a list says whether it worked, and if not, why.
• A connection that fails says in your language what happened, and What to do opens the guide at that very message.
• A list near its end can say so under its name and, with your permission, remind you in its last three days.
• A list that has ended, or has no place for one more device, says so.
• When a connection fails, Contact provider opens the support of your list's provider.
• Settings are in four plain groups: General, Connection, Server lists, Help. Help opens the guide.
• The camera screen speaks your language.
• VoiceOver reads the buttons of every question by name.
• A new icon you can see at small sizes.

Connecting
• What your apps send goes straight into the app's own engine, with no second program in between.
• When the server you tap does not answer, the app connects through another one from the same list, of the same country first, and says so.
• When a Hysteria2 server connects and nothing comes through, the app goes on over TCP in the same country.
• A server's country is also read from the flag in its name.
• The app finds a DNS server that works by itself: for your server's address, for sites that go past the VPN, and inside a room whichever country its server is in.
• A switch for Control Centre connects and disconnects without opening the app (iOS 18 and newer).

Fixes
• The app no longer freezes when you dismiss the explanation before your first connection.
• A VPN profile that still had the app's first name in Settings is renamed at the next connection.
• A list with no end date no longer says that its traffic resets in thousands of days.
• The tunnel takes less memory, which iOS allows it little of.
• The first connection after the phone wakes from sleep no longer fails on servers with VLESS encryption.
