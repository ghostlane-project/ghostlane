# Routing

Which sites go through the VPN and which go straight out. [Back to the README](../README.MD).

Choose in **Settings**, **Routing**:

| Mode | What goes where |
| --- | --- |
| All traffic through the tunnel | Everything. The exit is the server's, for every connection. |
| Bypass Russia | Russian sites, Russian top-level domains and the local network go straight out; everything else rides the tunnel, name resolution included. |
| Bypass Iran | The same, for Iranian destinations. |
| Bypass China | The same, for Chinese destinations. |
| Only blocked sites through the tunnel | The inverse: sites blocked in Russia, and services that shut Russian users out, ride the tunnel; everything else goes straight out. A name that no list has is asked of your network's own servers, to tell by its address where it goes: your provider sees that name, whichever way the site then opens. |

## The mode a new install starts with

On Android, iOS and macOS a new install whose system region is Russia, Iran or
China starts with that country's bypass mode, because banks and state sites
there often refuse a foreign address. Every other install starts with all
traffic through the tunnel. The region is the system's region setting, not the
SIM; on Android it is the region of the language chosen in the system settings.
Nothing is asked of the network. Windows and Linux
always start with everything through the tunnel: a bypass does not act in every
connection there (see [where it applies](#where-it-applies)).

An update keeps your choice.

In any mode you can add rules of your own: a domain, which covers its
subdomains, or an address or prefix that always goes direct or always through
the tunnel. They win over the mode's lists.

A server list can bring its provider's own rules
([routing profile](providers.md#routing-you-can-send-with-a-list)): they can add
rules, block sites, carry their own site lists and choose a mode. **Settings**,
**Routing**, **From your provider** shows them and lets you switch them off for
that list. Your own rules come first. Site lists are downloaded after the server
list, and apply from the next connection after the download.

The lists of the modes ship inside the app, so no mode needs the network to
start working. The bypass modes use v2fly's
`category-ru`, `tld-ru` and `geoip-ru`; `category-ir` and `geoip-ir`; `cn`,
`tld-cn` and `geoip-cn`. Blocked-only uses
[Re:filter](https://github.com/1andrevich/Re-filter-lists) (MIT), which lists
whole address ranges of some large services, so other sites hosted there ride
the tunnel too.

## Apps left out of the VPN

On Windows, programs and folders chosen in **Apps outside the VPN** skip the
system-wide tunnel and show your real address.

On Android 10 and newer, when you choose which apps use the VPN
(**Split tunneling**), an app left out cannot send its connections through it.
With only selected apps, the system downloader is let in too, so a listed app's
downloads work. A connection an app ties to the VPN interface by name, as some
torrent clients can, is refused while any app is left out. A hotspot sent into
the VPN (some system builds and root tools can) needs all apps in the VPN.

## Where it applies

| Platform | What applies |
| --- | --- |
| Android | Every mode and your rules, in VPN and proxy mode. In an olcRTC room your rules, the provider's and a bypass work, but the lists that are files do not: a provider's site lists and the list of blocked sites. So blocked-only carries everything in a room |
| iPhone and iPad | Every mode and your rules. Rooms as on Android |
| Mac | Every mode and your rules |
| Windows | Every mode and your rules in proxy mode. The system-wide tunnel carries everything (except the programs you left out), and the routing screen says to use proxy mode |
| Linux | olcRTC rooms: a bypass and your rules. Other servers carry everything, and blocked-only is not offered |
