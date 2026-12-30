# A list made for Happ

What works in Ghostlane as it is when your list and its headers are set up for Happ, and what to change.

Ghostlane reads the same headers under the same names. It needs no provider id, no registration and no plan, and nobody else gets a report about your customers. Give them the same address.

## Works as it is

| What you send | In Ghostlane |
| --- | --- |
| `profile-title`, `subscription-userinfo`, `profile-update-interval`, `support-url`, `profile-web-page-url` | [The same](headers.md) |
| `announce`, `sub-info-*`, `sub-expire`, `sub-expire-button-link`, `notification-subs-expire` | [The same](notices.md). On iPhone the app shows no notes and no block |
| `new-url`, `new-domain`, `fallback-url` | [The same](headers.md#when-your-address-changes), as headers |
| `hide-settings` | [The same](encrypted.md) |
| `routing` with a `happ://routing/…` link, `routing-enable` | [The same](routing.md), your own geo files included. DNS, the hosts table and FakeDNS of a profile are not read |
| The device headers `x-hwid`, `x-device-os`, `x-ver-os`, `x-device-model`, and the answers of a device limit | [The same](devices.md) |
| Links, base64 and Xray JSON in the body | [The same](list.md); of a JSON config only the servers are taken |

## Change this

| What you have | What to do for Ghostlane |
| --- | --- |
| A `happ://add/…` button | It opens Ghostlane when it is pasted or scanned. For a tap make [a button of its own](button.md) |
| A hidden link `happ://crypt…` | Make a [`ghostlane://crypt2` link](encrypted.md#a-link-that-hides-your-address) with the small program from the page |
| Lines such as `#profile-title:` or a `happ://routing/…` line in the body | They are not read. Send them as headers |
| `?serverDescription=…` behind a server's name | It is not read and stays in the name. Send Ghostlane the names without it |

If your server answers by `User-Agent`, look for [`Ghostlane`](devices.md).

## Not read

- `fragmentation-*`, `noises-*`, `mux-*` and the `fragment` of a link.
- The headers that set the app itself: `subscription-autoconnect`, `ping-type`, `per-app-proxy-*`, `color-profile`, `subscriptions-sort-type` and the like. In Ghostlane these are the customer's own settings.
- `providerid`: there is nothing to switch on with it.
- Links that carry a limit in themselves (`installid`). Count [devices](devices.md) in your panel.
