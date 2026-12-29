# Routing

Which traffic goes through the tunnel and which goes straight out, mode by mode and platform by platform. [Back to the README](../README.MD).

Settings → Routing, stored beside the server lists:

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

Only an install with nothing stored is new: an update, a restored backup and a
settings file that cannot be read keep what they have. Your choice in Settings,
and a list's routing profile while it is on, work as before.

In any mode you can add rules of your own: a domain, which covers its
subdomains, or an address or prefix that always goes direct or always through
the tunnel. They win over the mode's lists.

On Android, iOS and desktop, an HTTPS server list can supply a
[routing profile](providers.md#routing-you-can-send-with-a-list).
Settings → Routing shows the selected list's profile and lets you
switch it off for that list. When enabled, the profile adds rules, can block
sites, can bring site lists of its own and can select a supported mode for the
connection. Your own rules come before everything the profile says. Changing
the switch restarts an active tunnel.

A profile's site lists are downloaded from the addresses the provider gives,
after the server list. A connection does not wait for them: they apply from
the next one after the download.

The lists of the modes ship inside the app and are pinned by hash, so no mode needs anything
from the network to start working; on the networks they are for, the lists are
as likely to be unreachable as anything else. The bypass modes use v2fly's
`category-ru`, `tld-ru` and `geoip-ru`; `category-ir` and `geoip-ir`; `cn`,
`tld-cn` and `geoip-cn`. Blocked-only uses
[Re:filter](https://github.com/1andrevich/Re-filter-lists) (MIT), which lists
whole address ranges of some large services, so other sites hosted there ride
the tunnel too.

## Apps left out of the VPN (Android)

On Android 10 and newer, when you choose which apps use the VPN, an app left
out cannot send its connections through it: the app asks Android whose each new
connection is, and refuses one that Android does not name. With only selected
apps, the system downloader is let in as well, so a listed app's downloads
work. A connection that an app ties to the VPN interface by its name, as some
torrent clients can be told to, is not named either and is refused while any app
is left out. A hotspot sent into the VPN (some system builds and root tools can)
needs all apps in the VPN.

## Where it applies

| Platform | What applies |
| --- | --- |
| Android, TUN and proxy | Every mode and your rules. An olcRTC room applies your rules, the provider's and a bypass itself, in the same order as a server: direct, through the tunnel, blocked. What a room does not take is the lists that are files: a provider's site lists, and the list of blocked-only, so in a room that mode carries everything |
| iOS | Every mode and your rules. An olcRTC room applies them as on Android, and blocked-only in a room carries everything there too |
| macOS, proxy and tunnel | Every mode and your rules |
| Windows | Every mode and your rules in proxy mode. The Windows tunnel carries everything, and the routing screen says to use proxy mode for it |
| Linux | olcRTC rooms: a bypass and your rules. The engine runs as root there, and root keeps its own route out of the tunnel. Other servers carry everything: their cores run as the user and reach the server bound to the physical interface, and the rules have not been moved there. The routing screen says so and does not offer blocked-only |
