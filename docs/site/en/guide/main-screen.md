# The main screen

What you see, how to choose a server, and what happens when one stops working.

![The main screen: connected, with the list of servers below](../../pictures/main-en-dark.webp) ![The main screen: connected, with the list of servers below](../../pictures/main-en-light.webp)

Pick a server and press **Connect**. The strip at the top shows the time, the traffic and the delay. When a connection fails, the reason stands there too: **What to do** under it opens [the page on messages](troubleshooting.md) where that one is explained, **Contact provider** opens your provider's support where the list names one, and a press on the message puts it away.

## Find and choose

- Find a server. Use **Search servers**, the protocol chips, or **Change sorting** (provider's order, latency, name). Press a list's title to fold it. **Pin to the top** keeps a server in sight even when its list is folded. On a computer Ctrl+F (Cmd+F on a Mac) or / opens the search and Esc closes it; on a Mac, Cmd and a comma open Settings.
- Refresh. The circling arrows on a list's title row fetch it again. On a phone or tablet you can also pull the screen down, which refreshes all your lists.
- Latency. **Measure latency** on a list's title row measures its servers, **MEASURE** on a card one server. A room has no address, so it is measured only while you are connected to it.
- **Lowest latency** is a row at the top of a list. Press it and connect: the app measures for up to six seconds and takes the fastest. If that one fails, it tries the next, three at most. It does not join rooms to measure them.
- **Smart connect** (on at first) uses the first protocol of your server that works. If none does, it takes another server from the list, of the same country first, with an olcRTC room last. If your server stops answering during a session, it moves to another of the same country. It says when it moves. In Proxy mode it does not notice a server that has only gone quiet. See [protocols](protocols.md#smart-connect).

- **Services by country** is a card above your lists. It sends [YouTube through one country and your bank through another](services.md), all in one connection.
- **By the list's rules** is a card above the servers of a list made for Clash. It sends [each site through its own server](routing.md#by-the-lists-rules).

If one protocol does not work, try another. **WebTunnel** looks like a visit to an ordinary website and can work where Reality or Hysteria2 is cut.

## Your plan and your provider

When your provider sends them, a list shows the traffic used and the end date, and buttons on its title row open the provider's site and its support. There can also be a note from the provider, and a list near its end can say so and offer **Renew**. The note is not shown on an iPhone. There, and in the app from Google Play, the line about the end has no button.

On a phone, a notification can warn you in the last three days before a list ends, if your provider asks for it. iPhone asks for your permission first, and shows the notification even when the app is closed.

## Rooms

An olcRTC room is a video call on a public meeting service, used as a tunnel. Each room has a limited number of seats. The card shows how many are free; **ROOM IS FULL** means you cannot join, so choose another. A room is joined only when you connect to it.
