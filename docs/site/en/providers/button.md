# The button and the link

The link that puts your list into the app, and where it opens.

```text
ghostlane://add/<server-list URL>
```

The address goes in as it is, or percent-encoded. A tap opens the app on iPhone, Android, Android TV, macOS, Windows and Linux. Do not add a `#name`: the list takes its name from [`profile-title`](headers.md).

The app then asks **Add server list?** and shows the host of your address. Nothing is fetched until the customer presses **Add**. Say so in your instructions. A second press on the button does not add the list twice: the same address is fetched again. So give each customer one address that does not change.

| Where | What to know |
| --- | --- |
| Windows | The app registers the link the first time it starts. |
| Linux | The app registers the link when it runs from its AppImage, so the link works after the app has been started once from that file. |
| A Telegram button | It takes web addresses only. Use the page of this site made for it: `https://ghostlane-project.github.io/add/#<server-list URL>`. It opens the app, and offers the download to those who have none ([below](#a-button-in-a-messenger)). |
| A QR code | Put the same link into it. The customer scans it with the phone's camera or with the app. A code with the bare `https://` address is for the app's own scanner: a camera opens it in the browser. Computers have no scanner; on a television the customer presses **From your phone**. |
| Any platform | The customer can copy the list's address and paste it in the app instead. Send the address in a message of its own: with words around it the app does not find it. On Android the address can also be shared to Ghostlane from another app. |

## A button in a messenger

Telegram and many other messengers and mail programs take only web addresses for a button. Give them this one, with your list's address behind `#`, percent-encoded:

```text
https://ghostlane-project.github.io/add/#https%3A%2F%2Fsub.example.com%2Fabc123
```

The page shows the host the list comes from, a button that opens Ghostlane, and where to get the app. For customers who read Russian the address is `https://ghostlane-project.github.io/ru/add/#…`, for Persian `/fa/add/#…`. A browser keeps what stands after `#` to itself, so neither this site nor GitHub, which serves it, learns the address.

## One server

One server goes in the same way: `ghostlane://add/` and then its [link](links.md) or the line of a [room](rooms.md). The app asks **Add server?** and shows its address. Such a server does not refresh.

The other forms of the link are on the [Add your servers](../guide/add-servers.md) page. A [button made for another app](../guide/add-servers.md#a-link-made-for-another-app) works too.
