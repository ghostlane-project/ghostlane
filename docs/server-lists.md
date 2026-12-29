# Server lists

How a server list gets into Ghostlane, the one-tap link forms, and the HTTP headers a provider can send with a list. [Back to the README](../README.MD).

You bring the list; the app turns it into servers. Paste a link, scan a QR code,
or open a file. A provider's panel or bot can also hand over a one-tap link:

```text
ghostlane://add?url=<payload>
ghostlane://add/<server-list URL>
https://proofkit.org/add#<payload>
```

The path form is the one provider pages write for every client, the URL raw or
percent-encoded. `proofkit://`, the scheme the app registered under its former
name, still works the same way. It is kept because links already handed out by
providers, and copies already installed, use it; dropping it would break them
for no gain. The web spelling is
for the places that will not open a custom scheme: a phone with the app
installed opens it in the app, a phone without it lands on a page with the
downloads. There the payload rides the fragment on purpose: a fragment
never leaves the browser, so the list, which is a credential, is in nobody's
access log. For the same reason the app shows where a list came from and never
reads the link itself back out.

### A link made for another app

A button made for another app works too, pasted or scanned as a QR code. Such a
link is the list's address with that app's name in front of it, and Ghostlane
reads the address out of it:

```text
happ://add/<address>
clash://install-config?url=<address>
sing-box://import-remote-profile?url=<address>
```

The same goes for the links of v2RayTun, Streisand, Hiddify, INCY, V2Box,
v2rayNG, Stash, Shadowrocket and the forks of Clash. The address is read on the
device and asked of nobody but the list's own host. What comes back has to be a
list the app reads; many panels send one to an app they do not know.

On Android a press on a button made for v2rayNG, Hiddify, sing-box, Clash, Clash
Meta or FlClashX can open Ghostlane, and Android asks which app when there are
several. On an iPhone and on a computer such a link is copied and pasted.

A hidden link of another app (`happ://crypt5/…`) is another matter: only its
maker knows what is in it, so Ghostlane opens only those whose provider arranged
it.

Any provider can hide a list's address for Ghostlane itself: such a link starts
with `ghostlane://crypt2/`. Open it, paste it or scan it like any other. The app
shows "Encrypted link" in place of the address, shares the link and never what is
in it, and offers no router export. How to make one is in the
[provider's guide](providers.md#a-link-that-hides-your-address). The
command-line client does not open them.

## A list of whole configs

Some addresses answer not with links but with whole configs of another client:
one Xray config or an array of them (3x-ui's `/json/…`, Remnawave's Xray JSON),
a sing-box config, or a Clash config in YAML. Ghostlane takes the servers out of
them, under the names the configs give, and the rules of a Clash config. The DNS,
the inbounds and the routing of the others are the other client's own. The text
of such a config can be pasted too, for its servers.

- A config that holds several servers is a group of the other client's. Its
  servers are listed one by one, without those the list also names on their own.
- A server is left out when a share link could not say what it needs: a chain
  through another server, an HTTP disguise over TCP, mKCP, QUIC as a transport,
  a Shadowsocks plugin, ECH. VLESS encryption is read from an Xray config and
  from a Clash one, as it is from a [share link](protocols.md).
- Of a Clash config the servers under `proxies` are read, anchors and merges
  (`<<`) included. Those a `proxy-providers` entry points to are a list of their
  own: add its address.
- The `rules` of a Clash config fetched over HTTPS become the list's routing, as
  a [routing profile](providers.md#routing-you-can-send-with-a-list) in the
  headers does, which goes first where there are both. Names, words, patterns,
  `GEOSITE`, `GEOIP` and addresses are read; each goes where its group's first
  member sends it: straight out for `DIRECT`, nowhere for `REJECT`, through the
  tunnel for the rest. Rules by program, port or network, `RULE-SET` and rules
  made of others have no form in the app. Settings → Routing says how many were
  left out, and switches the list's rules off.

## What a provider can say in the headers

A provider can say more in the list's own HTTP headers, in the forms other
clients read:
- `profile-title`;
- `subscription-userinfo` (traffic and expiry);
- `support-url` and `profile-web-page-url`;
- `profile-update-interval`;
- `announce`, a short note shown under the list on Android and the desktop;
- `sub-info-text` with its colour and button, and `sub-expire`: a block under
  the list with the provider's words, or with the days the list has left, on
  Android and the desktop. Its button opens an `https://` address in the
  browser; the Android app from Google Play shows the block without the
  button;
- `notification-subs-expire`: the Android app posts a notice in each of the
  list's last three days, while the app is open or connected;
- `hide-settings`: the provider asks the app not to show the list's address.
  Such a list offers no share, QR code or router export.
- `routing` (a `happ://routing/onadd/<base64>` profile, or `happ://routing/off`)
  and `routing-enable`: which sites go direct and which through the tunnel, read
  into the app's own routing modes and rules on Android, iOS and desktop. The
  customer can switch a list's routing off. Read only from an https answer.

Everything a provider's page and panel need in one place, with a ready entry for
a Remnawave page: [For providers](providers.md).

## A list whose address is blocked

Two headers keep a list alive when its address is blocked:
- `fallback-url` names a spare address, which the app asks when the usual one
  does not answer;
- `new-url` or `new-domain` moves the list for good.

Both are honoured only from an HTTPS answer and only to an HTTPS address: over
plain HTTP anyone on the path could write them, and a moved list never comes
back by itself.
