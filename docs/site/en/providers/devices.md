# Devices

What the app sends about a device, and the answers a device limit can give.

Every fetch of an `https://` list carries:

| Header | Value |
| --- | --- |
| `User-Agent` | `Ghostlane/<version> (olcbox)`. The command-line client sends `Ghostlane-cli/<version> (linux)`. |
| `x-hwid` | An identifier of this installation, the same on every fetch. It is not a hardware identifier ([Privacy](../../../privacy.md)). |
| `x-device-os`, `x-ver-os`, `x-device-model` | The system, its version and the device's model. |

Over plain `http://` the app sends the `User-Agent` only, so such a list cannot count devices.

A panel that limits devices refuses with one header, on any status:

| Header | What the customer reads |
| --- | --- |
| `x-hwid-max-devices-reached: true` | This list has no place for this device. Ask your provider. |
| `x-hwid-not-supported: true` | The provider could not read this device's id. Refresh the list; if it stays so, ask your provider. |
| `x-hwid-blocked: true` | Your provider has blocked this device. Ask your provider. |

On Android and computers your `announce` replaces these words. Then the list shows no servers until a later answer gives them back. When several flags come, `x-hwid-blocked` is read first, then the limit.

A second form is read as well: a successful answer with `x-hwid-active: true` whose body is one link only, to `0.0.0.0` or an address of `192.0.2.0/24`. The reason is `announce`, or the link's name. `Device limit reached`, `Device blocked` and `HWID required` are recognised; any other reason reads as the limit. `x-hwid-active` with a real server in the body refuses nothing. `x-hwid-limit` may come too and is not needed.

These are the names Remnawave's device limit uses, so its stock settings need no extra rule for Ghostlane.
