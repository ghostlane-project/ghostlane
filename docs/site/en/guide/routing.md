# Which sites go through the VPN

Choose what goes through the VPN and what goes straight out, in **Settings**, **Routing**.

![The Routing screen](../../pictures/routing-en-dark.webp) ![The Routing screen](../../pictures/routing-en-light.webp)

## Mode

| Mode | What goes where |
| --- | --- |
| All traffic through the tunnel | Everything. The exit is the server's, for every connection. |
| Bypass Russia | Russian sites, Russian top-level domains and the local network go straight out; everything else goes through the tunnel, name resolution included. |
| Bypass Iran | The same, for Iranian destinations. |
| Bypass China | The same, for Chinese destinations. |
| Only blocked sites through the tunnel | The inverse: sites blocked in Russia, and services that shut Russian users out, go through the tunnel; everything else goes straight out. A name that no list has is asked of your network's own servers, to tell by its address where it goes: your provider sees that name, whichever way the site then opens. |

A change reconnects.

A site that goes directly sees your own address. So does the operator of your server, when that operator runs the site.

The names of sites that go directly are asked of your network's own DNS servers, and of public ones when those do not answer. There is nothing to set.

## Your own rules and your provider's

Your rules: choose **Direct** or **Through tunnel**, type a site or paste a list, press <kbd>+</kbd>. A site covers its subdomains and is matched by its name. An address or a prefix is accepted too, for what an app opens by its address. What you add always goes direct or always through the tunnel. Yours come before all others, in any mode.

From your provider: rules that came with the list. They can add rules, block sites, carry their own site lists and choose a mode. You can switch them off for that list. Your own rules come first. Site lists are downloaded after the server list and apply from the next connection after the download. Such rules come only with a list: a routing profile cannot be pasted or opened as a file. When a list's rules send some traffic directly, the first screen says **Part of the traffic goes directly, by this list's rules**, or **Everything except listed sites goes directly, by this list's rules**.

## A country for each service

**Services by country** on the first screen sends YouTube through one country and your bank through another. It works with the servers of any list and needs nothing from the provider. How to set it up is on [its page](services.md). The mode above acts there too, for all that is not one of your services.

## By the list's rules

A list made for Clash can bring groups of servers: one for video, one for a messenger, one for everything else. Such a list has a card above its servers, **By the list's rules**. While it is chosen, each site goes through the server of its group. A new list with groups starts this way. Press a server to send everything through that one, and the card to go back.

![The first screen, connected: the card By the list's rules with a server for each group](../../pictures/rules-en-dark.webp) ![The first screen, connected: the card By the list's rules with a server for each group](../../pictures/rules-en-light.webp)

- **Choose a group's server.** Press the group, then a server. It changes at once, and only that group's connections open anew. A group marked **Auto** chooses by itself: the fastest server, or the first that answers. **As the list decides** takes your choice back.
- **What goes where.** A page with the sites your apps open: the server each went through, how much was received, and why, such as "the list names youtube.com". You can show only what goes through the VPN, directly, or nowhere.
- **Your sites.** Press a site on that page, or type one under **Your sites**, and choose its way: a group, a server, directly, or not at all. It covers the site's subdomains and acts at once, with no reconnect. These sites belong to this list. If a server you chose leaves the list, its sites go through another server until you choose again, never directly.

![What goes where: each site with its group, the server it went through, how much and why](../../pictures/flows-en-dark.webp) ![What goes where: each site with its group, the server it went through, how much and why](../../pictures/flows-en-light.webp)

What decides, in this order: your local network goes directly, then **Your sites**, then **Your rules** from the settings, then the rules of the list. The mode above does not act while a list goes by its rules. When a refresh changes the list's groups while you are connected, the card offers **Apply**: connections open anew. Everything is in one connection: you can use Germany for one site and Finland for another at the same time.

Meeting rooms and Hysteria2 through a relay stand outside the groups. Choose one of them and everything goes through it.

## The mode a new install starts with

A new install whose system region is Russia, Iran or China starts with that country's bypass mode, because banks and state sites there often refuse a foreign address. Every other install starts with all traffic through the tunnel. The region is the system's region setting, not the SIM; on Android it is the region of the language chosen in the system settings. Nothing is asked of the network. An update keeps your choice.

The lists of the modes ship inside the app, so no mode needs the network to start working. The bypass modes use v2fly's `category-ru`, `tld-ru` and `geoip-ru`; `category-ir` and `geoip-ir`; `cn`, `tld-cn` and `geoip-cn`. Blocked-only uses [Re:filter](https://github.com/1andrevich/Re-filter-lists) (MIT), which lists whole address ranges of some large services, so other sites hosted there go through the tunnel too.

## Where it applies

| Platform | What applies |
| --- | --- |
| Android | Every mode and your rules, in VPN and proxy mode. In an olcRTC room your rules, the provider's and a bypass work, but the lists that are files do not: a provider's site lists and the list of blocked sites. So blocked-only carries everything in a room |
| iPhone and iPad | Every mode and your rules. Rooms as on Android |
| Mac and Windows | Every mode and your rules, in VPN and proxy mode, olcRTC rooms among them |
| Linux | Every mode and your rules, olcRTC rooms among them |

A list's groups work on all of them, in VPN and in proxy mode. Its rules by program work on computers and on Android 10 and newer. An iPhone keeps up to 200 of a list's servers in its groups, those in use first.

Leaving whole apps out of the VPN is on [Kill switch and what stays outside](kill-switch.md). On Android 10 and newer an app left out cannot send its connections through the VPN; with only selected apps, the system downloader is let in too. A connection an app ties to the VPN interface by name, as some torrent clients can, is refused while any app is left out. A hotspot sent into the VPN needs all apps in the VPN.
