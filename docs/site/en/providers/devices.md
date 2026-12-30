# Devices

What the app sends about a device, and the answers a device limit can give.

Every fetch of an `https://` list carries:

| Header | Value |
| --- | --- |
| `User-Agent` | `Ghostlane/<version> (olcbox)`. The command-line client sends `Ghostlane-cli/<version> (linux)`. |
| `x-hwid` | An identifier of this installation, the same on every fetch: `install-` and 32 hex characters in the app, a UUID in the command-line client. It is not a hardware identifier ([Privacy](../../../privacy.md)). |
| `x-device-os` | `Android`, `iOS`, `macOS`, `Windows` or `Linux`. |
| `x-ver-os`, `x-device-model` | The system's version and the device's model; the model is `PC` on Windows and Linux. |
| `Accept` | Never names `text/html`, so one address can give a browser a page and the app the list. |

In a rule of your own look for `Ghostlane`, without a slash: that covers the command-line client too. `olcbox` is the app's former name, sent so that older rules keep working.

A customer who clears the app's data, or installs the app anew on a phone, comes with a new identifier. Free the old place then. A router is one device, however many phones and televisions stand behind it.

Over plain `http://` the app sends the `User-Agent` only, so such a list cannot count devices.

To refuse a device, answer with one header, on any status:

| Header | What the customer reads |
| --- | --- |
| `x-hwid-max-devices-reached: true` | This list has no place for this device. Ask your provider. |
| `x-hwid-not-supported: true` | The provider could not read this device's id. Refresh the list; if it stays so, ask your provider. |
| `x-hwid-blocked: true` | Your provider has blocked this device. Ask your provider. |

On Android and computers your `announce` replaces these words. Then the list shows no servers until a later answer gives them back. When several flags come, `x-hwid-blocked` is read first, then the limit.

A second form is read as well: a successful answer with `x-hwid-active: true` whose body is one link only, to `0.0.0.0` or an address of `192.0.2.0/24`. The reason is `announce`, or the link's name. `Device limit reached`, `Device blocked` and `HWID required` are recognised; any other reason reads as the limit. `x-hwid-active` with a real server in the body refuses nothing. `x-hwid-limit` may come too and is not needed.

These are the names Remnawave's device limit uses, so its stock settings need no extra rule for Ghostlane.

A `403` in words is a refusal too, when it speaks of the device: plain text, or JSON with the sentence in `detail`, 4 KB at most. So RosPanel's and PasarGuard's device limits work as they are.

Do not refuse with a bare `403` or an empty page. When an answer holds no list and none of these headers, the app asks once more with a browser's `User-Agent` and without `x-hwid`, and gets the list if that request is let through.

A refusal takes the servers out of the app and does not end a connection that is already running.
