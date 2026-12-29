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
| Windows | none | |

On Mac and Linux the block does not survive a restart of the computer. On Linux it blocks your home network too, and does not cover programs running as root.

## Apps outside the VPN

On Android, **Settings**, **Split tunneling**: **All apps**, **Selected apps only** or **Bypass selected**, with **Show system apps** and **Bypass RU apps** in the list. It applies when settings close, in VPN mode. On Windows, press **Apps outside the VPN** (the shield button, or in Settings), then pick running or installed programs, or **Choose a file...** or **Choose a folder...**. It works with the system-wide tunnel. Those programs show your real address.

## What a proxy does not cover

**Proxy** mode (**Use proxy instead** on Windows) protects only programs that use the system proxy. Other programs connect as before, and so do calls in the browser (WebRTC), through which a site can see your real address. On Android, Proxy opens a proxy on the phone and takes no traffic by itself; keep **TUN** (**Connection mode**).
