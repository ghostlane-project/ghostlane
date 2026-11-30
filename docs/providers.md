# For providers

How to put Ghostlane in front of your customers: the link your page writes, what the app reads from your list's answer, how it names a device, and a ready entry for a Remnawave page. [Back to the README](../README.MD).

Ghostlane is a client. It runs the list you serve and reports nothing about your customers to anyone: there is no provider id to register and no statistics server. What you learn about a device is what the app sends to your own list address, below.

## The link your page writes

```text
ghostlane://add/<server-list URL>
```

The URL goes in as it is, or percent-encoded. A tap on it opens the app and adds the list on iPhone, Android, Android TV, macOS, Windows and Linux. On Windows the app registers the link for the current user the first time it starts (and again if its program moves). On Linux it does so when it runs from its AppImage, so the link works after the app has been started once from that file. A link clicked while the app is already running is handed to that window, which comes forward. A customer can always copy the list's URL and paste it in the app instead. The other forms of the link are on the [Server lists](server-lists.md) page.

## What the app reads from your list

The body is a list of links, plain or base64: `vless://`, `hysteria2://` or `hy2://`, `trojan://`, `ss://`, `vmess://` and `olcrtc://`. Which transports each one may ask for is on the [Protocols](protocols.md) page; a link that asks for something the app cannot carry is left out at import, not shown as a server that never connects.

With the body, these response headers:

| Header | What the customer sees |
| --- | --- |
| `profile-title` | The list's name, plain or base64. |
| `subscription-userinfo` | Traffic used and allowed, and the day the list ends. |
| `support-url` | A support button. |
| `profile-web-page-url` | A button to your site. |
| `profile-update-interval` | How often the list is fetched again, in hours. |
| `announce` | A note of at most 200 characters under the list, on Android and the desktop; `0` takes it down. |
| `fallback-url` | A spare address the app asks when the list's own does not answer. |
| `new-url`, `new-domain` | Where the list lives from now on. |

`fallback-url`, `new-url` and `new-domain` are honoured only from an HTTPS answer and only to an HTTPS address.

Not read: a `routing` header, the `sub-info-*` and `sub-expire` headers, `hide-settings`, and a body of full Xray configs in JSON. A panel that serves such a body to some apps by their `User-Agent` should serve Ghostlane the list of links.

## Devices

Every fetch of the list carries:

| Header | Value |
| --- | --- |
| `User-Agent` | `Ghostlane/<version> (olcbox)`. Up to 1.0.507 it was `olcbox/<version>`, the name the app had before; the word stays in the comment for a rule that looks for it. The command-line client sends `Ghostlane-cli/<version> (linux)`. |
| `x-hwid` | An identifier of this installation, the same on every fetch. It is not a hardware identifier: [Privacy](privacy.md) says what it is. |
| `x-device-os`, `x-ver-os`, `x-device-model` | The system, its version and the device's model. |

A panel that holds a list to a number of devices answers with `x-hwid-max-devices-reached` when the list is in use on as many devices as it may be, or with `x-hwid-not-supported` when it lets in only an app that names its device. The app then says so to the customer, with your reason if `announce` carries one, and shows no servers until a later answer gives them back. `x-hwid-active` and `x-hwid-limit` may come with them; the app needs neither.

The app takes a refusal in either of two forms, the ones Remnawave 3.4.11 and 3x-ui v3.12.0 were seen to write:

- The flags above, or `x-hwid-blocked` when the owner has blocked the device, on any status. 3x-ui writes them on a 404 with an empty body. When several come, `x-hwid-blocked` is read first, then `x-hwid-max-devices-reached`, then `x-hwid-not-supported`.
- A 2xx answer with `x-hwid-active: true` whose body is one line only, a link whose host is `0.0.0.0` or an address of 192.0.2.0/24. That line is the refusal, with its reason in `announce`, or in the line's fragment when there is no `announce`. The app reads the kind from the reason, ignoring case: `Device limit reached`, `Device blocked` and `HWID required` are the three 3x-ui writes, and any other reason reads as the limit. A body with a real server in it, or with more than one line, is a list.

In either form no second request is made, and the answer that follows a refusal and carries servers gives them back. `x-hwid-active` and `x-hwid-limit` also come with a served list, and refuse nothing.

These are the names Remnawave's device limit uses. Its default response rules answer a `User-Agent` they do not know with the base64 list of links, which is the body Ghostlane reads, so a stock panel needs no rule for it.

## A Remnawave page

Remnawave's subscription page takes its apps from `app-config.json` (`frontend/public/assets/app-config.json` in `remnawave/subscription-page`): per platform a list of apps, each with its texts in English, Russian, Chinese, Persian and French.

[`providers/remnawave-app-config.json`](providers/remnawave-app-config.json) holds Ghostlane's entry for `ios`, `android`, `androidTV` and `macos`. Copy each platform's object into the same platform's list in your file, and set `isFeatured` as you like. The entry's link scheme is the one above, and its buttons open the stores and this repository's releases.
