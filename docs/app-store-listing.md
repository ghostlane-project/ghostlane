# App Store listing — copy, answers, and the things review will ask for

Everything below is ready to paste. English only, which is deliberate: the app
has no translations, and a localised listing over an untranslated app reads as
a bait.

Field lengths are Apple's and are enforced; the counts in brackets are what the
text below actually uses.

---

## Name and identity

**App Name** (30 max) — [9]

```
Ghostlane
```

> Renamed from ProofKit on 2026-09-16 (see `app-review-3.1.1-round3-reply.md`):
> the store app is the open-source client, not the marketplace. Checked in the
> US and RU storefronts: no app carries the name. The bundle's display name
> (`Info.plist`), the Android label and the desktop package name all say
> `Ghostlane` so the home screen and the listing agree.

**Subtitle** (30 max) — [28]

```
A tunnel inside a video call
```

> It used to read `Reality, Hysteria2 and XHTTP`, which is the protocol list every
> client in this category prints, and it is part of what cost a **4.3(a) spam**
> rejection on 2026-08-12. The subtitle is indexed for search and is the second
> thing a reviewer reads; spend it on what only this app does. See
> `docs/app-review-4.3-reply.md`.

**Category** — Primary: *Utilities*. Secondary: *Productivity*.

> Not "Social Networking" and not "Travel", both of which VPN clients sometimes
> pick and both of which invite a category-mismatch rejection.

---

## Promotional text (170 max) — [164]

Editable without a new build, so this is the line to change when something
ships.

```
olcRTC carries your traffic inside a WebRTC video call, so a network that blocks
every VPN protocol sees a call it already allows. Reality, Hysteria2 and XHTTP too.
```

---

## Description (4000 max)

```
Ghostlane carries your traffic inside a video call.

Most tunnels are recognisable. On a network that inspects what passes through it
and drops anything shaped like a VPN, they stop working — not because the
encryption failed, but because the shape of the connection gave it away.

olcRTC is a different answer. It opens a WebRTC media session to a public
meeting service — the same kind of call the network already carries all day —
and moves your traffic inside it. What stays on the wire is a video call.

ROOMS, AND HOW FULL THEY ARE

An olcRTC relay holds a fixed number of slots, and a full room cannot take you.
So the app asks each room how full it is and shows that in the list, before you
pick one. It is the sort of thing you only need when the thing you are
connecting to has rooms.

IT ALSO SPEAKS THE ORDINARY PROTOCOLS

A call-shaped tunnel costs bandwidth, and it is not needed until it is. The same
app connects over the standard transports too, and you move between them as the
network around you changes:

• VLESS with Reality
• VLESS over TLS, including through a CDN
• Hysteria2, with Salamander obfuscation
• XHTTP

One app, because the moment you need the fallback is the worst possible moment
to be installing another one.

BRINGING YOUR OWN SERVERS

Add a server list by pasting its link, scanning its QR code, or importing a
file. The app groups servers by where they came from, filters them by protocol,
remembers which exit you last used, and refreshes the list on a schedule you
choose.

Connecting routes the whole device through the exit you picked, using Apple's
own packet tunnel. The status screen shows how long the session has been up and
how much has gone through it.

MEASURING

Latency is measured where it can honestly be measured: through the tunnel for
the connection you are on, and by ICMP echo for a server you are not connected
to. Where neither is possible the app says so instead of showing a number it
guessed.

PRIVACY

No account, no analytics, no advertising identifier, no crash reporting service.
Your server lists and the app's own log stay on the device and are never sent
anywhere.

When the app refreshes a server list, it tells the list's provider which device
it is: a random identifier the app makes the first time it needs one, the device
model, and the system's name and version, so the provider can count the devices
that use one server list. Nothing else about the device or its owner is sent.

Besides the server lists you add and the servers in them, the app makes a few
small checks that carry nothing about you: whether the tunnel works and how fast
it answers, and how full each olcRTC room is. The privacy policy names every
address.

REQUIREMENTS

A server configuration from a VPN provider: a server-list URL, a QR code, or a
pasted link. The app does not sell one and does not include one. Any provider
that speaks the protocols above will work.

OPEN SOURCE

github.com/ghostlane-project/ghostlane
```

> **"The app does not sell one", not "ProofKit does not sell one".** ProofKit the
> company does sell VPN bandwidth, per gigabyte, on the website the Marketing URL points
> at, and a reviewer who has just read that page reads the old sentence as false. The
> 2.1(b) business-model questionnaire of 2026-09-15 came from exactly that page — see
> `docs/app-review-2.1b-business-model-reply.md`.

> **Do not put a purchase pointer back into this text.** The sentence that used to
> close REQUIREMENTS — "the app can open proofkit.org, where you can get a
> subscription" — is what kept Guideline 3.1.1 alive after the control itself was
> removed from the app on 2026-08-04. We told review the pointer was gone while the
> listing still advertised it, so from their side nothing had changed. Metadata is
> reviewed alongside the binary; a call to action for a purchase counts wherever it
> appears.

---

## Keywords (100 max, comma-separated, no spaces after commas) — [96]

```
olcrtc,webrtc,videocall,meeting,censorship,dpi,firewall,obfuscation,tunnel,relay,traffic,stealth
```

> **`telemost` and `jitsi` left this field on 2026-12-18.** Both are other companies'
> product names (Guideline 2.3.7 keeps trademarks out of keywords), and the app has not
> carried Telemost rooms since 1.0.503: a keyword for a service the app refuses is
> inaccurate metadata. No meeting service is named anywhere in the listing.

> Do not repeat the app name or subtitle — Apple already indexes those, and the
> characters are scarce.

> **`sing-box` and `xray` were in this field**, and they are the names of the two
> engines this app shares with the clients it was mistaken for. We wrote the
> similarity into the metadata ourselves, next to `vless`, `proxy`, `socks` and
> `subscription` — the rest of the cluster's signature. All of them are gone.
>
> This costs real discoverability: Apple indexes the name, subtitle and this field
> for search, and **not** the description, so dropping `reality` and `hysteria2`
> means the app will not surface for them. That is the trade, and it is worth it
> while a 4.3(a) rejection is open. Revisit after approval — carefully, one term at
> a time, and never `sing-box` or `xray` again.

---

## What's New (1.0.533)

```
• A new kind of olcRTC room: lists can now carry rooms on one more public meeting service, and they connect.
• A server list's own routing profile is now applied, together with your own rules. Settings → Routing turns it off for each list.
• When a room loses its first name lookups, the app log now says so.
• Smaller fixes.
```

> No service is named here: the listing names none (see Keywords). The release
> notes on GitHub may name carriers; the store's text does not.

---

## URLs

| Field | Value |
|---|---|
| Support URL | `https://github.com/ghostlane-project/ghostlane/blob/main/docs/support.md` — **must resolve and must answer questions**; a 404 here is a rejection |
| Marketing URL | `https://github.com/ghostlane-project/ghostlane` |
| Privacy Policy URL | `https://github.com/ghostlane-project/ghostlane/blob/main/docs/privacy.md` — required, and required to match the App Privacy answers below |

> Changed 2026-09-16 from the three proofkit.org pages. Every one of them opened on
> "Pay-per-GB … Marketplace", "set per-GB pricing" or "bill pay-per-GB usage", and the
> 2.1(b) and 3.1.1 rounds of September were built from those pages, not from the
> binary. The client's own pages describe the client: what it does, how to import,
> what it collects (nothing). The marketplace site may link to the app; the app's
> listing never links to the marketplace.
>
> 2026-10-20: what it collects is no longer nothing. When it refreshes a server
> list, the app tells the list's provider which device it is, and the privacy
> policy and the App Privacy answers below say so.

---

## App Privacy answers

This section is the one Apple checks against behaviour, so it must stay true
whenever what the app sends changes. The answers to give in App Store Connect,
under App Privacy:

- **Do you or your third-party partners collect data from this app?** → **Yes**
- **Data types** → Identifiers: **Device ID**, and no other
- **How is the Device ID used?** → **App Functionality**
- **Is it linked to the user's identity?** → **No**
- **Is it used for tracking?** → **No**

The Device ID is a random identifier the app makes the first time it needs one:
at the first refresh of a server list, or at the first olcRTC session. When the
app refreshes a server list, and when its packet tunnel refreshes an olcRTC room
list, it tells the list's provider which device it is: that identifier, the
device model, and the system's name and version, so the provider can count the
devices that use one server list. The identifier is not the device's advertising
or hardware identifier, and it is not linked to a name or an account inside the
app (the app has none). It is kept with the app's data and goes with it when the
app is removed, though a backup of the device can bring it back. Nothing else
about the device or its owner is sent.

This is consistent with `PrivacyInfo.xcprivacy`, which declares that one
collected data type, no tracking domains, and one required-reason API
(`NSUserDefaults`, `CA92.1`), and with the privacy policy. The model and the
system's version are declared under Device ID alone, as the manifest declares
them: the owner's call.

> Until 2026-10-20 the answer here was **No**, the privacy manifest declared
> nothing collected, and no build carried the manifest. App Store Connect must
> give the answers above before a build with the manifest's Device ID is
> submitted.

> If a crash reporter or analytics SDK is ever added, both this answer and the
> privacy manifest have to change in the same commit as the SDK. A mismatch
> between them is a rejection that arrives after the build is processed.

---

## Export compliance

Answered in `Info.plist` as `ITSAppUsesNonExemptEncryption = false`, so App
Store Connect stops asking per upload.

**Why false, and why not for the reason people usually give.** It is not exempt
because the algorithms are standard. Almost every app uses standard algorithms
and is caught by ECCN 5D992 regardless; "we have no proprietary crypto" answers
a *different* question in the questionnaire, and the answer there is indeed
**No**, but it settles nothing here.

It is exempt because the source is public. Under **EAR §742.15(b)**, publicly
available encryption object code whose corresponding source is publicly
available **and has been notified to BIS and the NSA** is *not subject to the
EAR*. No registration number, no annual self-classification report, nothing
filed each January. Everything this app encrypts with is in a public
repository — olcbox itself, the olcrtc fork, sing-box, Xray.

**The notification is a condition, not a formality.** Until the email below has
been sent, the `false` in `Info.plist` is a false declaration on a customs
question. Send it once, before the first upload, and keep the sent copy.

### The email — send once

To: `crypt@bis.doc.gov`, `enc@nsa.gov`
Subject: `Notification of publicly available encryption source code`

```
This is a notification under Section 742.15(b) of the Export Administration
Regulations of publicly available encryption source code.

Product:            Ghostlane (olcbox) — VPN client for iOS, Android, macOS,
                    Windows and Linux
Source code URL:    https://github.com/ghostlane-project/ghostlane

The complete corresponding source code is available at the URL above without
charge and without restriction on access. Cryptographic functionality is
provided by publicly available components:

  https://github.com/ghostlane-project/olcrtc
  https://github.com/SagerNet/sing-box
  https://github.com/XTLS/Xray-core

The algorithms used are published standards: AES, ChaCha20-Poly1305 and TLS.
No cryptographic algorithm developed by us is included.

Submitter:          Globvent inc
Contact:            <name, email, telephone>
```

> Reply-to and contact details have to be a real person who can answer a
> follow-up. There is no acknowledgement to wait for — the notification is
> effective on sending — but keep the sent message, because the only proof that
> it went is your own copy of it.

### If this ever stops being true

A private fork of a core, a vendored binary nobody can read, or crypto written
here and not published: any of those and the app is no longer publicly
available encryption. The answer goes back to `true`, and the route becomes a
one-time **BIS Encryption Registration Number** plus an **annual
self-classification report for ECCN 5D992.c**, emailed each January.

### Questionnaire answers, if App Store Connect still asks

- Uses encryption → **Yes**
- Qualifies for an exemption → **Yes**, publicly available under §742.15(b)
- *"Proprietary encryption algorithms?"* → **No**. The question is about
  algorithms, not protocols. Ours are AES, ChaCha20-Poly1305 and TLS; the
  protocols around them are bespoke, which is a different thing and not what is
  being asked.
- CCATS → none, and none is needed on this route. Do not invent a number.

> **What other clients answer is not knowable and would not help.** Export
> answers are not published, and a closed-source client cannot use this route at
> all — it has to register. Copying its answer would be copying the wrong one.

---

## App Review notes — the part that actually decides this

Paste into "Notes" in App Store Connect (rewritten 2026-12-18 for 1.0.533):

```
Ghostlane is a free, open-source client (github.com/ghostlane-project/ghostlane).
It has no account, no sign-in, no purchase path and no In-App Purchase. The
server list below is a free test configuration issued for this review; nothing
was bought to create it.

Its distinguishing feature is olcRTC: a transport that carries the device's
traffic inside a WebRTC media session, an ordinary video call to a public
meeting service, so that on networks which drop every VPN protocol by
signature, what remains on the wire is a call the network already permits.
The engine is open source too (github.com/ghostlane-project/xray-rust).

TO TEST (two minutes)

1. Tap + in the top right, choose "Paste link or URI", and paste this link:

<PASTE THE REVIEW LIST LINK HERE>

   A list appears: olcRTC rooms, each with a live bar showing how many places
   the room has left, and standard servers (Reality, Hysteria2).

2. Select an olcRTC room and tap TAKE A SEAT IN <country>. The app first shows
   its own disclosure ("How the VPN connection works"), then iOS asks to add
   the VPN configuration. Open any web page.

3. If a room does not connect from your network, choose any other row of the
   same list: the standard servers connect the same way.

Traffic is routed through Apple's NEPacketTunnelProvider. When it refreshes a
server list, the app sends the list's provider a random identifier the app
makes the first time it needs one, with the device model and the system's name
and version, so the provider can count the devices on one server list; nothing
else is collected. The camera is used only to scan a server-list QR code, and
only when the user taps that button.
```

> **The link is a whole list, not one room** (since 2026-12-05): an extra link
> made for App Review on the ProofKit dashboard (Account links), its Ghostlane
> link (`olcrtc://crypt1/…`). A static room link went stale when its carrier
> closed and cost 1.0.514 a 2.1(a). The extra link carries every room and server
> its holder's routes have, so one dead room no longer fails the review. It is
> made without Drop, tried on an iPhone with the VPN off before it is pasted,
> and deleted after approval. Submit 1.0.533 or later: 1.0.531 refuses the rooms
> marked Teams with "unsupported provider".

> **This is the single most likely cause of a rejection.** A reviewer who
> cannot connect cannot review, and "we could not test the app's core
> functionality" is 2.1. The link must be live on the day of review and for
> some days after — a server list that expires mid-review fails it.

> **The room link comes first, as its own step**, because the marketplace list
> carries no olcRTC entry at all (checked 2026-09-17: 88 entries, 58 VLESS, 29
> Hysteria2, 1 SOCKS). A reviewer told "the first entry is an olcRTC location" and
> handed that list lands on a Reality server, the generic half of the app, which is
> the half that got it rejected. Check the room has free slots on the day.

---

## Age rating

All questions "None". The result is 4+.

> There is an argument for 17+ on "Unrestricted Web Access", and some VPN apps
> carry it. This app has no browser and no content of its own — it routes the
> system's traffic — so 4+ is defensible. If review disagrees, changing the
> rating does not need a new build.

---

## Screenshots

**One set, iPhone only.** The app now targets `TARGETED_DEVICE_FAMILY = 1`; it
used to claim iPad as well, which would have meant a second set of screenshots
and a review on a 13" screen of an interface built around a 200pt dial and a
phone-width list. Claiming a device the layout was not designed for is how an
app gets rejected for something nobody intended to ship.

Required size: **6.9" iPhone — 1320 × 2868**. Apple derives every smaller size
itself. The 6.3" slot, if it is filled, takes 1206 × 2622; the set is drawn at
both.

### The set is drawn, not shot

Since 2026-11-11 the pictures in `docs/screenshots/` are made by the app's own
code, the way the header and the search picture are: each screen is drawn by
its own composables at the pixels it has on the picture, and set as a card on
the app's ground under a short caption.

```bash
OLCBOX_RENDER_DIR=/tmp/shots OLCBOX_RENDER_FONTS=/path/to/a/directory/with/an/emoji/font \
  ./gradlew :sharedUI:jvmTest --rerun --no-configuration-cache --tests '*StoreScreenshotsRenderTest*'
```

(`sharedUI/src/jvmTest/kotlin/org/olcbox/app/ui/render/StoreScreenshotsRenderTest.kt`;
`--no-configuration-cache` for the reason given under the creative assets.)

Why not captures. The six they replaced were shot on a phone in September:
every one carried the `◀ TestFlight` link iOS puts in the status bar of an app
opened from TestFlight, one a version line three months old, and two the name
of a meeting service. A drawn set has none of the three, and is drawn again
when the board changes instead of waiting for somebody with the right phone.

What a drawn picture is not, said here so that nobody takes it for a capture:

- **No status bar and no home indicator.** The clock and the battery are the
  phone's, and nothing is on these pictures that the app does not draw.
- **The flags and the bolt are another font's.** An iPhone draws them with
  Apple's emoji; the test draws them with the font in `OLCBOX_RENDER_FONTS`
  (the set in the repository: Noto Color Emoji, OFL). Without that variable
  they are empty boxes, and such a set is not one to upload.
- **The state is made up**, within what the app can show: a session of
  6:51:24, a list of twelve rooms, their seats.

If a capture is wanted after all, it needs a 6.9" phone (Network Extension
does not exist in the Simulator, so a live tunnel cannot be shot there), the
app opened from the Home Screen and not from TestFlight, and
`bash scripts/check-screenshots.sh <dir>` before the upload (macOS; on Linux
the same three checks read out of the PNG header: magic bytes, the `IHDR`
width and height, and colour type 2 for truecolour without alpha).

### The set, in order

**Order matters more than it looks.** The set uploaded on 2026-08-08 opened on
an empty screen reading "Import a server list to start". That is the first
thing review saw of the app, and it is indistinguishable from every other
empty client in the category; it is part of what earned 4.3(a). Slot 1 and
slot 2 are the only two most people ever look at, so they carry the thing no
other app has.

1. `01-in-a-room` — *A tunnel inside a video call* (the listing's subtitle):
   the board in a session, `IN A ROOM · OLCRTC`, the timer, the traffic, the
   rooms under it.
2. `02-rooms-and-seats` — *Rooms, and how full they are*: the rooms with their
   seats, and `TAKE A SEAT IN …`. No other client has this, because no other
   client connects to something with rooms.
3. `03-what-it-is` — *Carried over WebRTC*: the first page of the introduction,
   under its own title.
4. `04-how-it-works` — *How the VPN connection works*: the sheet asked once
   before the first connection, under its own title.
5. `05-add-a-list` — *Bring your own server list*: scan, paste or import. Last
   on purpose: the sheet's own line is "From a provider's list", the words the
   third 3.1.1 round quoted.

Deliberately not in the set:

- **The empty board.** An empty state is not a feature and was the worst
  possible first frame.
- **Server lists.** Drawn off an iPhone it shows the Smart connect switch, which
  the iPhone build does not have.
- **The introduction's third page.** It says "nothing collected", and the App
  Privacy answer has been "Yes, Device ID" since 2026-10-20.

### What the set is held to

- **Nothing may show a purchase, a price, or a way to get one** — that is the
  reading that cost two rejections under 3.1.1. See
  `docs/app-review-3.1.1-reply.md`. No allowance bar, no "plan", no
  "subscription".
- **The demo list only**: one list, named "Demo list", a room a country. No
  list of somebody else's, no real provider's server names or quota, no
  "Encrypted list" for a heading (the heading in review's own 3.1.1 capture)
  and no host name for one.
- **No admin tools.** A picture showing the per-location configurator or
  "create custom location" invites questions about what else is hidden.
- **No meeting service is named** (owner, 2026-11-11). The rooms are named by
  country alone. The app itself names the service in two places, and both are
  kept out of the frame rather than painted over: the card of the room in use
  ("a … media session"), so that room is the eleventh of the list, under the
  fold; and the second line of the status strip while idle, so the two idle
  pictures show the screen from under its head, drawn larger.
- **Latency as an iPhone has it**: only the room in use is timed, and only
  while connected. A figure on every room is a picture of another platform.
- **Captions are drawn by the test, in the listing's words or the app's own.**
  Never a price or the word "free" (of anything: the second caption was
  "their free seats" for an hour), "subscription", "plan", "provider", a claim
  nobody can check, another platform, a meeting service. No device frame and
  no painted status bar. This replaces the earlier rule against any words
  over a screenshot: its reason was that words date badly and do not survive
  a redesign, and a caption that the test draws is redrawn with the app.

The same five files are on the repository's front page (`README.MD`) and, cut
to Play's shape by `scripts/play-assets.py`, in `docs/play/screenshots/`.

---

## Creative assets: the header and the search result

App Store Connect has had two more pictures to give since 2026-10-05, under
*Product Page Information*:

- **Header** — the picture at the top of the product page.
- **Search results** — the picture a search result shows instead of the row of
  screenshots.

Both are optional: with none, the store shows the screenshots as it always
has. They are drawn only on iOS 27 and iPadOS 27 and later. Each is reviewed,
and can be sent for review by itself, without a new version of the app (*Asset
Library* shows the state of each).

| Where | Shape | Size | File |
|---|---|---|---|
| Header | 21:9 | 3840 × 1646 | `docs/store-art/ghostlane-header-3840x1646.png` |
| Search results | 3:2 | 3840 × 2560 (1920 × 1280 at the least) | `docs/store-art/ghostlane-search-3840x2560.png` |
| Either, or both with *Use header asset in search results* | 16:9 | 5244 × 2950, PNG only | `docs/store-art/ghostlane-universal-5244x2950.png` |

No alpha channel in any of them, opaque or not: the store refuses the file.

### What is on them

The app's name, the listing's own subtitle, and the board: a session in a
room, and the rooms beside it with their seats. Drawn by the app's own
components, so they are made again from the code when the board changes:

```bash
OLCBOX_RENDER_DIR=/tmp/store ./gradlew :sharedUI:jvmTest --rerun --no-configuration-cache --tests '*StoreArtRenderTest*'
```

(`--no-configuration-cache`, or a second run writes to the directory the first
one named: the test task's environment is kept with the configuration.)

Apple's rules for these pictures, as of October 2026: no prices or discounts,
no web addresses, no copyright signs, no claim that cannot be checked, no logo
of or reference to another platform or store, no Apple award; fit for a 4+
rating whatever the app's own is; a short phrase rather than a description.
Ours, on top of those, are the ones the screenshots are held to: no allowance
bar, no list of somebody else's, and nothing the app does not draw.

**No meeting service is named on them.** The card of the room a session is in
says what the session looks like from outside — "a Jitsi media session" — and
that is a third party's name in a picture a reviewer reads with nothing beside
it. The rooms shown are the others in the list. The test also draws the set
with that card (`ghostlane-seat-*.png`): it is the better picture, and it is
not the one to upload without deciding that first.

### Before sending them

Apple gives the sizes and not the part of each picture that survives every
device; that is in its Figma and Photoshop templates. So everything on ours is
kept to the middle, and **Preview** in App Store Connect is where to look
before sending: each device, both orientations, Dark Mode. If the store's own
title or button lies over the words, the picture is redrawn with the words
moved, not uploaded as it is.

A picture is per localisation. The listing is English only, so there is one.
