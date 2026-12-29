# Headers

Every header the app reads from the answer of your list, with an example of each.

Send these with the list, as HTTP response headers. "Console" means the command-line client, which is also what runs on [routers](../../../routers.md).

| Header | Example | What the customer sees | App | Console |
| --- | --- | --- | --- | --- |
| `profile-title` | `Example VPN` or `base64:…` | The list's name. | yes | yes |
| `subscription-userinfo` | `upload=0; download=5368709120; total=107374182400; expire=1798675200` | Traffic used and allowed, and the end date. Bytes and Unix seconds, whole numbers. `total=0` is unlimited, `expire=0` is no end date. | yes | traffic only, when there is a limit |
| `profile-update-interval` | `12` | Nothing. How often the list is fetched again, in hours. [More below](limits.md). | yes | yes |
| `support-url` | `https://example.com/help` | A support button. `http://` or `https://`. | yes | no |
| `profile-web-page-url` | `https://example.com` | A button to your site. | yes | no |
| `announce` | `Maintenance on Sunday` | A [note](notices.md#notices-the-block-and-reminders) under the list. | yes, not on iPhone | only in a refusal |
| `sub-info-text` | `Renew for a month` | A [block](notices.md#notices-the-block-and-reminders) under the list. | yes, not on iPhone | no |
| `sub-info-color` | `red`, `blue` or `green` | The block's colour. | yes, not on iPhone | no |
| `sub-info-button-text` | `Open` | The words on the block's button. | yes, see [platforms](limits.md#where-the-platforms-differ) | no |
| `sub-info-button-link` | `https://example.com/renew` | Where that button leads. | the same | no |
| `sub-expire` | `true` | The block says the list is ending. | yes, not on iPhone | no |
| `sub-expire-button-link` | `https://example.com/renew` | A **Renew** button beside it. | yes, see [platforms](limits.md#where-the-platforms-differ) | no |
| `notification-subs-expire` | `true` | A notice on Android before the list ends. | Android phones and tablets | no |
| `hide-settings` | `true` | The list's address is [not shown](encrypted.md#hiding-the-address-and-the-settings). | yes | no |
| `routing` | `happ://routing/onadd/<base64>` | Which sites go [direct or through the tunnel](routing.md). | yes | no |
| `routing-enable` | `0` | Takes the routing back. | yes | no |
| `fallback-url` | `https://spare.example.com/abc123` | Nothing. A spare address for the list. `0` takes it back. | yes | no |
| `new-url` | `https://new.example.com/abc123` | Nothing. The list has moved. | yes | no |
| `new-domain` | `new.example.com` | Nothing. The same, a new host name only. | yes | no |
| `sub-closed` | `ended` | Why there are [no servers](notices.md#a-list-that-is-closed). | yes | yes |
| `sub-closed-until` | `1798675200` | Until when a paused list is closed. | yes | no |
| `x-hwid-max-devices-reached`, `x-hwid-not-supported`, `x-hwid-blocked`, `x-hwid-active` | `true` | A [device limit](devices.md). | yes | yes |
| `Retry-After` (with status `503`) | `5` | Nothing. The list is [not ready yet](notices.md#a-list-that-is-not-ready-yet). | yes | no |

Read from an `https://` answer only: `sub-info-*`, `sub-expire*`, `notification-subs-expire`, `hide-settings`, `routing*`, `fallback-url`, `new-url`, `new-domain`. Over plain HTTP the list loads without them. `fallback-url`, `new-url` and `new-domain` must point to an `https://` address.

The app asks the spare address when your own does not answer during a refresh. It does not ask it when the list is first added.
