# A list made for Happ

What works in Ghostlane as it is when your list and its headers are set up for Happ, and what to change.

Ghostlane reads the same headers under the same names. It needs no provider id, no registration and no plan, and nobody else gets a report about your customers. Give them the same address.

## Works as it is

| What you send | In Ghostlane |
| --- | --- |
| `profile-title`, `subscription-userinfo`, `profile-update-interval`, `support-url`, `profile-web-page-url` | [The same](headers.md) |
| `announce`, `sub-info-*`, `sub-expire`, `sub-expire-button-link`, `notification-subs-expire` | [The same](notices.md). On iPhone the app shows no notes, and of the block only the line about the end, without its button |
| `new-url`, `new-domain`, `fallback-url` | [The same](headers.md#when-your-address-changes) |
| `hide-settings` | [The same](encrypted.md) |
| `routing` with a `happ://routing/…` link, `routing-enable` | [The same](routing.md), your own geo files included. DNS, the hosts table and FakeDNS of a profile are not read |
| The device headers `x-hwid`, `x-device-os`, `x-ver-os`, `x-device-model`, and the answers of a device limit | [The same](devices.md) |
| Links, base64 and Xray JSON in the body | [The same](list.md); of a JSON config only the servers are taken |
| `?serverDescription=…` behind a server's name, `meta.serverDescription` in a JSON config | [The same](list.md#a-caption-under-a-name), up to 60 characters |
| Lines such as `#profile-title:` and a `happ://routing/…` line in the body | [The same](list.md#what-a-list-says-of-itself) |
| `fragment` in a link, `fragmentation-*` for the whole list, `noises` in a Hysteria2 link | [The same](links.md#the-first-packet-in-pieces) |
| A spare address inside the list's own, `#Name?fallback-url=…` | [The same](headers.md#when-your-address-changes) |

## Change this

| What you have | What to do for Ghostlane |
| --- | --- |
| A `happ://add/…` button | It opens Ghostlane when it is pasted or scanned. For a tap make [a button of its own](button.md) |
| A hidden link `happ://crypt…` | Make a [`ghostlane://crypt2` link](encrypted.md#a-link-that-hides-your-address) with the small program from the page |

If your server answers by `User-Agent`, look for [`Ghostlane`](devices.md).

## Not read

- `noises-*` and `mux-*` for the whole list.
- The headers that set the app itself: `subscription-autoconnect`, `ping-type`, `per-app-proxy-*`, `color-profile`, `subscriptions-sort-type` and the like. In Ghostlane these are the customer's own settings.
- `providerid`: there is nothing to switch on with it.
- Links that carry a limit in themselves (`installid`). Count [devices](devices.md) in your panel.
