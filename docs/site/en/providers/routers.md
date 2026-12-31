# Routers and command-line customers

Customers on a router or a Linux server use the command-line client, which takes less of your list than the app.

The [command-line client](../../../cli.md) runs on Linux servers and on [routers](../../../routers.md).

## What it takes

| From your list | What it does |
| --- | --- |
| olcRTC rooms, Hysteria2, VLESS over TCP or XHTTP with Reality or TLS, TUIC, AnyTLS, WireGuard, AmneziaWG ([up to 2.0](../../../cli.md#what-a-list-may-hold)), MASQUE | Connects them |
| VLESS over WebSocket, HTTPUpgrade (so WebTunnel), gRPC or HTTP/2, Trojan, Shadowsocks, VMess, SOCKS | Lists them with a note |
| A whole Xray, sing-box or Clash config, or a `.conf`, as plain text | Takes the servers out of it |
| `profile-title`, `subscription-userinfo`, every refusal, a [caption](list.md#a-caption-under-a-name) under a name | Shows them |
| A spare address [inside the list's own](headers.md#when-your-address-changes) | Asks it when the main one fails |
| Notes, the block, reminders, buttons, routing, `fragmentation-*`, spare rooms, the `fallback-url` header, `new-url`, `new-domain` | Does not use them |
| `ghostlane://crypt2` links, and lists over `http://` | Does not open them |

If your server chooses the format by `User-Agent`, give links to `Ghostlane-cli/`.

## Names matter more here

A customer connects a country, `ghostlane connect DE`, and the client tries the lines of that country in the order of your list until one works; relays come after the others. So begin each name with the country's two letters or put its flag in it, and put your best line first. The endings such as ` · XHTTP` do not join lines here.

A customer can also pick one line by its name. Rename it, and the router no longer finds it: keep the names as they are.

## Refreshing the list

The client fetches your list when it is added and then by itself: as often as `profile-update-interval` says, or every hour without it. `ghostlane refresh` asks at once.

- When a refresh fails, the client keeps the list it has and asks again after 5 minutes, then less and less often. An answer with status `200` and no servers in it takes nothing away either.
- When the key or the address of the running line changes, the client connects again by itself.
- While it is connected, the client fetches the list only through the tunnel. Let your list's server answer your exit servers' addresses.
- A refusal does not stop a line that is already up. To cut a router off, close its key on your servers.

## The check of a line

The client asks `http://cp.cloudflare.com/generate_204` through a line when it connects and then every 30 seconds. After three failures in a row it moves to another line. Let your servers reach that address on port 80, or a good line looks dead.

## One server at a time

A customer who has no use for the client can take one server at a time from the app to the router: [the app's router export](../../../routers.md#copy-one-server-from-the-app). A TUIC, AnyTLS, WireGuard, AmneziaWG or MASQUE server is offered there as its link only, with no sing-box or Xray form.
