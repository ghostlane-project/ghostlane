# Headers

The app reads these from the answer of your server list.

| Header | What the customer sees |
| --- | --- |
| `profile-title` | The list's name, plain or base64. |
| `subscription-userinfo` | Traffic used and allowed, and the day the list ends. |
| `support-url` | A support button. |
| `profile-web-page-url` | A button to your site. |
| `profile-update-interval` | How often the list is fetched again, in hours. |
| `announce` | A note of at most 200 characters under the list, on Android and the desktop; `0` takes it down. |
| `sub-info-text` | A block under the list with your words, at most 200 characters, on Android and the desktop; `0` takes it down. [More below](../../../providers.md#the-block-under-your-list). |
| `sub-info-color` | The block's colour: `red`, `blue` or `green`. |
| `sub-info-button-text`, `sub-info-button-link` | A button in the block: its words, at most 25 characters, and the `https://` address it opens in the browser. |
| `sub-expire` | `true` or `1`: in the list's last three days, and once it has ended, the block says so in the app's words. |
| `notification-subs-expire` | `true` or `1`: the Android app posts a notice in each of the list's last three days. [More below](../../../providers.md#the-block-under-your-list). |
| `sub-expire-button-link` | A Renew button beside those words, to an `https://` address. |
| `hide-settings` | `true` or `1`: the app does not show the list's address and offers no share, QR code or router export for it. [More below](../../../providers.md#a-list-whose-details-you-hide). |
| `routing`, `routing-enable` | A routing profile for the list, in Happ's spelling: which sites go direct and which through the tunnel. [More below](../../../providers.md#routing-you-can-send-with-a-list). |
| `fallback-url` | A spare address the app asks when the list's own does not answer. The app keeps the last one it was given; `0` takes it back. |
| `new-url`, `new-domain` | Where the list lives from now on. |

> [!NOTE]
> `fallback-url`, `new-url`, `new-domain`, the block, `hide-settings` and routing are read only from an HTTPS answer.
