# Headers

Every header the app reads from the answer of your list, with an example of each.

Send these with the list, as HTTP response headers. Where you cannot, write most of them [into the list itself](list.md#what-a-list-says-of-itself). "Console" means the command-line client, which is also what runs on [routers](../../../routers.md).

| Header | Example | What the customer sees | App | Console |
| --- | --- | --- | --- | --- |
| `profile-title` | `Example VPN` or `base64:…` | The list's name. | yes | yes |
| `subscription-userinfo` | `upload=0; download=5368709120; total=107374182400; expire=1798675200` | Traffic used and allowed, and a [date](#traffic-and-the-date). Bytes and Unix seconds, whole numbers. `total=0` is unlimited, `expire=0` is no date. | yes | traffic only, when there is a limit |
| `profile-update-interval` | `12` | Nothing. How often the list is fetched again, in hours. [More below](limits.md). | yes | yes |
| `support-url` | `https://example.com/help` | A support button. `http://` or `https://`. | yes | no |
| `profile-web-page-url` | `https://example.com` | A button to your site. | yes | no |
| `announce` | `Maintenance on Sunday` | A [note](notices.md#notices-the-block-and-reminders) under the list. | yes, not on iPhone | only in a refusal |
| `sub-info-text` | `Renew for a month` | A [block](notices.md#notices-the-block-and-reminders) under the list. | yes, not on iPhone | no |
| `sub-info-color` | `red`, `blue` or `green`, in lower case | The block's colour. Blue for any other word. | yes, not on iPhone | no |
| `sub-info-button-text` | `Open` | The words on the block's button. | yes, see [platforms](limits.md#where-the-platforms-differ) | no |
| `sub-info-button-link` | `https://example.com/renew` | Where that button leads. | the same | no |
| `sub-expire` | `true` | A line under the list says that it is [ending](notices.md#notices-the-block-and-reminders). | yes | no |
| `sub-expire-button-link` | `https://example.com/renew` | A **Renew** button beside it. | yes, see [platforms](limits.md#where-the-platforms-differ) | no |
| `notification-subs-expire` | `true` | A [reminder](notices.md#notices-the-block-and-reminders) in the last three days of the list. | iPhone, Android phones and tablets | no |
| `hide-settings` | `true` | The list's address is [not shown](encrypted.md#hiding-the-address-and-the-settings). | yes | no |
| `routing` | `happ://routing/onadd/<base64>` | Which sites go [direct or through the tunnel](routing.md). | yes | no |
| `routing-enable` | `0` | Takes the routing back. | yes | no |
| `fallback-url` | `https://spare.example.com/abc123` | Nothing. A spare address for the list. `0` takes it back. | yes | no |
| `fragmentation-enable`, `fragmentation-packets`, `fragmentation-length`, `fragmentation-interval`, `fragmentation-maxsplit` | `1`, `tlshello`, `100`, `10`, `6` | Nothing. The [first packet in pieces](#the-first-packet-in-pieces) for the links of the list. | yes | no |
| `new-url` | `https://new.example.com/abc123` | Nothing. The list has moved. | yes | no |
| `new-domain` | `new.example.com` | Nothing. The same, a new host name only. | yes | no |
| `sub-closed` | `ended` | Why there are [no servers](notices.md#a-list-that-is-closed). | yes | yes |
| `sub-closed-until` | `1798675200` | Until when a paused list is closed. | yes | no |
| `x-hwid-max-devices-reached`, `x-hwid-not-supported`, `x-hwid-blocked`, `x-hwid-active` | `true` | A [device limit](devices.md). | yes | yes |
| `Retry-After` (with status `503`) | `5` | Nothing. The list is [not ready yet](notices.md#a-list-that-is-not-ready-yet). | yes | no |

Read from an `https://` answer only: `sub-info-*`, `sub-expire*`, `notification-subs-expire`, `hide-settings`, `routing*`, `fallback-url`, `new-url`, `new-domain`. Over plain HTTP the list loads without them.

Text that is not plain English goes as `base64:` and the UTF-8 text in ordinary base64: `profile-title`, `announce`, `sub-info-text` and `sub-info-button-text`. The limits count the characters of the text itself.

## What to send every time

`profile-title`, `subscription-userinfo`, `support-url` and `profile-web-page-url` are taken from the latest answer. Leave one out, and the name, the traffic or the button goes away.

The others stay until you change them: `announce`, `sub-info-*`, `sub-expire`, `notification-subs-expire`, `hide-settings`, `routing`, `fallback-url` and `profile-update-interval`. `0` takes one down, and `false` does the same for those that are `true`.

Send them with a successful answer that holds a list. When the answer is an error or has no servers, the app reads only a refusal ([a closed list](notices.md#a-list-that-is-closed) or [a device limit](devices.md)) and `Retry-After`, and otherwise keeps the servers it had.

## Traffic and the date

With a limit (`total` above 0) the list shows a traffic bar and, from `expire`, when the list ends: **Ends in 12 days**. Without a limit it shows the date itself. To offer the customer a button at that moment, send `sub-expire: true`.

The app counts a gigabyte as 1,073,741,824 bytes: `total=107374182400` is 100 GB. The command-line client counts 1,000,000,000 and shows 107.4 GB.

## The first packet in pieces

```text
fragmentation-enable: 1
fragmentation-packets: tlshello
fragmentation-length: 100
fragmentation-interval: 10
```

The same as [`fragment`](links.md#the-first-packet-in-pieces) in a link, for every VLESS and Trojan link of the list that says nothing of its own. All four are needed; `fragmentation-maxsplit` may be added. Send them every time: an answer without them ends it.

## When your address changes

| What you want | What to send |
| --- | --- |
| A spare address, in case the main one is blocked | `fallback-url`. The app asks it when a refresh of the main address brings no list: no answer, an error, or no servers in it. Not after a refusal, and not when the list is first added. |
| A spare address that works from the first day | Give it with the address itself, after `#`: `https://example.com/abc123#Example?fallback-url=https%3A%2F%2Fspare.example.com%2Fabc123`. The app and the command-line client ask it when the main address does not answer, the first time too. |
| The list has moved for good | `new-url` with the whole new address, or `new-domain` with the new host name alone. Send it from the old address together with the list. The app moves the list at once and does not come back, so try the new address first. |

All of them lead to `https://`. A redirect (`301`, `302`) is followed each time and never remembered, so it moves nothing.
