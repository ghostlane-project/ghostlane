# Services by country

Send each service through a country of its own: YouTube through Finland, Claude through the Netherlands, your bank directly. It is all one connection, and the servers of any of your lists will do.

![The first screen: the card Services by country, each service with its country and its kind of line](../../pictures/services-en-dark.webp) ![The first screen: the card Services by country, each service with its country and its kind of line](../../pictures/services-en-light.webp)

## Turn it on

1. On the first screen press **Services by country**, above your lists. The card is there when your lists have servers in two countries or more.
2. Press a service, or type a site, and choose its country.
3. For the next one press **Add a service or a site**.

A change acts at once, with no reconnect: only the connections of that service open anew. **Undo** at the bottom takes it back.

![Adding a service: the field for a site and the services](../../pictures/services-add-en-dark.webp) ![Adding a service: the field for a site and the services](../../pictures/services-add-en-light.webp)

Most services people use are there, the main ones of Russia, Iran and China among them. Each brings all its own sites: YouTube is also the addresses its videos come from. Any other site is added by its name, and covers everything under it.

## Choose a country

Press a service in the card.

![The countries for YouTube with the time each answers in](../../pictures/services-country-en-dark.webp) ![The countries for YouTube with the time each answers in](../../pictures/services-country-en-light.webp)

- **A country** takes whichever of its servers answers fastest.
- **A kind of line**, such as Hysteria2 or TUIC, is chosen above the countries. The service then keeps to that kind, and takes another of the same country only when that kind does not answer.
- **The fastest** takes the fastest server of all, so its country may change.
- **Directly, without the VPN**: the site sees your own address.
- **Do not let it through**: the service does not open.
- **Remove from the list**: it goes where everything else goes.

**Measure** asks the servers again how fast they answer.

## Choose the route

Some providers lead to one country by two routes. Where your lists have both, the same sheet has a row **Route** above the countries.

![YouTube sent to Finland through a server in Russia: the row Route, and the countries under it](../../pictures/services-road-en-dark.webp) ![YouTube sent to Finland through a server in Russia: the row Route, and the countries under it](../../pictures/services-road-en-light.webp)

- **Any**: the fastest server of the country, whichever route leads to it.
- **Direct**: your device connects to the server in that country itself. It is still the VPN, and the shortest way there.
- **Via Russia**, or another country: your device connects to a server there first, and that one to the country you chose. Choose it where the direct route is slow or does not get through. The site sees the country you chose, and not the one on the way.

A pale country has no server on that route, and is taken with what it has. The card says the route of each service beside its kind of line.

The service keeps to its route, and takes another to the same country only when nothing on that route answers.

## Everything else

The last row is for all that the card does not name. It goes through the server you picked in a list. Press the row to send it through the fastest server, through one country, or directly.

**Sites of Russia**, **Sites of Iran** and **Sites of China** can be added too. Sent directly, they are the same as the bypass [mode](routing.md#mode) in the settings: change it in either place.

## When a server stops answering

Another server of the same country takes over. When none of them answers, the card says **no answer, waiting**, and the service waits. The app never changes the country without you, and never sends the service past the VPN.

If a country is gone from your lists, its services do not open until you choose again. Everything else is not stopped: with its country gone it goes through the server you picked, and its row says so.

## What goes where

The page shows the sites your apps open now: the country each went through, how much was received and which service it belongs to. Press a site to send it another way. Where it is part of a service you choose: the whole service, or only this site.

![What goes where: each site with its icon, its country and the service it belongs to](../../pictures/services-flows-en-dark.webp) ![What goes where: each site with its icon, its country and the service it belongs to](../../pictures/services-flows-en-light.webp)

What decides, in this order: your local network goes directly, then the sites you typed, then **Your rules** from the settings, then the services, then the rules your provider sent with the list and the mode of the settings, and last everything else.

## One server for everything

Press a server in a list: everything goes through it, and the card keeps your choices for the next time. Press the switch of the card to go back to them.

A list made for Clash can bring groups of its own, [By the list's rules](routing.md#by-the-lists-rules). One of the three acts at a time, the one you pressed last: services by country, the list's rules, or one server.

## Good to know

- The country of a server is read from its name: a flag, the country's name or its two letters. Of a route, such as `🇷🇺 Moscow → 🇩🇪` or `My VPN DE via RU`, it is the country the route comes out in. A server whose name says none of these can be the picked one or the fastest, and stands under no country.
- The route is read from the name too: what stands before the arrow, or after `via`, is the country on the way. A server whose name tells of no route counts as direct. Of a route that begins with no country, such as `LTE → 🇩🇪`, nobody can tell: only **Any** takes it.
- Meeting rooms, Hysteria2 through a relay, SOCKS5 proxies and servers without encryption do not carry services. With a room picked, everything else goes through a server of the same country, or the fastest one.
- An iPhone keeps up to 200 servers at hand, other devices 400, those of the countries you use first.
- The names of the services' sites are inside the app, made from v2fly's open [list](https://github.com/v2fly/domain-list-community). Nothing is asked of the network to know them, and your choices stay on your device.
- A service is known by the names of its sites. A voice call or a game that connects by a bare address, as some in WhatsApp, Discord and Roblox do, goes where everything else goes. Telegram's own addresses are known to the app.
- It works on Android, iPhone, iPad, Mac, Windows and Linux, with the whole device in the VPN and in proxy mode.
