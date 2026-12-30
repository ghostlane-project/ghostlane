# Kill switch and what stays outside

How to keep traffic from going round the VPN, and how to let an app go round it on purpose.

## Kill switch

A kill switch blocks traffic when the VPN is down, instead of letting it go out directly.

| System | Turn it on | To get the network back |
| --- | --- | --- |
| Android, TV | **Settings**, **More connection settings**, **Always-on VPN**, then in Android's settings switch on Always-on and **Block connections without VPN** | Connect, or switch these off |
| iPhone and iPad | **Settings**, **More connection settings**, **Kill switch** | Connect, or turn the VPN off in the iPhone's Settings |
| Mac (with the system-wide tunnel installed) | the same row | Connect again, or turn the switch off |
| Linux | the same row | Connect again, or turn the switch off; both ask for the administrator password |
| Windows (system-wide tunnel) | the same row | Connect again, turn the switch off, or quit Ghostlane |

On Mac and Linux the block does not survive a restart of the computer. On Windows it lasts until you connect again, switch it off or quit Ghostlane. On Linux it also holds what root runs and what containers and virtual machines send, and your home network stays reachable.

## What goes outside while connected

With the whole-device tunnel, this is what does not go through the VPN, and what to expect.

| System | What goes beside the tunnel |
| --- | --- |
| Mac, **System-wide tunnel** | Only your home network, by its private addresses, and the request for this Mac's network address. This also holds while the app restarts the session. |
| Windows | Only the app itself, your home network by its private addresses, and the programs you chose under **Apps outside the VPN**. |
| Linux | Your home network by its private addresses. What root runs and what containers send goes into the tunnel. A program that ties itself to the network adapter by name goes beside it; the names it asks for do not. |

- On a network with a sign-in page (a hotel, an airport), sign in first, then connect.
- Windows: reach other computers at home by address or as `name.local`. The older name lookups (LLMNR, NetBIOS) do not work while connected. A home network that uses public addresses cannot be reached.
- Windows: a connection that came in from a public address, such as a remote desktop session, ends when you connect.
- Windows: WSL, virtual machines and the computer's hotspot use the VPN, but the kill switch does not hold them.
- Linux: the tunnel needs nftables (the `nftables` package). Replies to a connection that came in from a public address go into the tunnel, so an SSH session from the internet ends when you connect.
- Android: if the app dies, Android starts it again. Until then only **Block connections without VPN** holds the traffic.

## Apps outside the VPN

On Android, **Settings**, **Split tunneling**: **All apps**, **Selected apps only** or **Bypass selected**, with **Show system apps** and **Bypass RU apps** in the list. It applies when settings close, in VPN mode. On Windows, press **Apps outside the VPN** (the shield button, or in Settings), then pick running or installed programs, or Choose a file... or Choose a folder.... It works with the system-wide tunnel. Those programs show your real address.

## What a proxy does not cover

**Proxy** mode (**Use proxy instead** on Windows) protects only programs that use the system proxy. Other programs connect as before, and so do calls in the browser (WebRTC), through which a site can see your real address. On Android, Proxy opens a proxy on the phone and takes no traffic by itself; keep **TUN** (**Connection mode**).

- On Android the proxy asks for a login, so another app cannot use it without it.
- On a computer the proxy has no password by default: other programs and other users of the computer can use it.
- On a computer, Firefox may ask your own network for the name of a site opened over `http://` before it turns to the proxy. The page itself goes through the VPN. The system-wide tunnel covers this question too.
- On a Mac, Proxy mode switches off the web proxies you had set yourself and gives them back when you disconnect. The password of a SOCKS proxy of your own is not given back.
