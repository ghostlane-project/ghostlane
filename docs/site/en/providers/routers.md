# Routers and command-line customers

Customers on a router or a Linux server use the command-line client, which takes less of your list than the app.

The [command-line client](../../../cli.md) runs on Linux servers and on [routers](../../../routers.md).

## What it takes

| From your list | What it does |
| --- | --- |
| olcRTC rooms, Hysteria2, VLESS over TCP or XHTTP with Reality or TLS | Connects them |
| VLESS over WebSocket, HTTPUpgrade (so WebTunnel), gRPC or HTTP/2, Trojan, Shadowsocks, VMess, SOCKS | Lists them with a note |
| A whole Xray, sing-box or Clash config | Finds no servers in it: give this client a list of links |
| `profile-title`, `subscription-userinfo`, every refusal | Shows them |
| Notes, the block, reminders, buttons, routing, spare rooms, `fallback-url`, `new-url`, `new-domain` | Does not use them |
| `ghostlane://crypt2` links, and lists over `http://` | Does not open them |

If your server chooses the format by `User-Agent`, give links to `Ghostlane-cli/`.

## Names matter more here

A customer connects a country, `ghostlane connect DE`, and the client tries the lines of that country in the order of your list until one works; relays come after the others. So begin each name with the country's two letters or put its flag in it, and put your best line first. The endings such as ` · XHTTP` do not join lines here.

A customer can also pick one line by its name. Rename it, and the router no longer finds it: keep the names as they are.

## Refreshing the list

The client fetches your list when it is added and when the customer runs `ghostlane refresh`. It does not refresh by itself, whatever `profile-update-interval` says. If your servers or rooms change, ask these customers to run it once a day, for example from cron:

```text
0 5 * * * ghostlane refresh
```

- An answer with status `200` always becomes the new list, so an error page or an empty answer with `200` takes the servers away. Send errors with another status, such as `503`: then the client keeps the list it has.
- While it is connected, the client fetches the list only through the tunnel. Let your list's server answer your exit servers' addresses.
- A refusal does not stop a line that is already up. To cut a router off, close its key on your servers.

## The check of a line

The client asks `http://cp.cloudflare.com/generate_204` through a line when it connects and then every 30 seconds. After three failures in a row it moves to another line. Let your servers reach that address on port 80, or a good line looks dead.

## One server at a time

A customer who has no use for the client can take one server at a time from the app to the router: [the app's router export](../../../routers.md#copy-one-server-from-the-app).
