### Rooms

- A room is two to three times as fast on a good network, and no longer nearly stops on one that loses packets. The whole gain comes once the server has been updated too.
- A large download or upload no longer keeps the next page waiting for seconds.
- A room whose connection drops is back in seconds.
- A room that ends the connection just as Ghostlane joins is joined again by itself.

### Servers

- Servers that were left out of a list without a word now appear: those with a slash after the port, and Hysteria 2 ones with no port or a list of ports, of which the first is used.
- Hysteria 2 servers that use the newer obfuscation, Gecko, connect.
- VMess servers from older lists connect, whatever alterId or cipher name they come with, as long as the server takes today's handshake too. A long VMess transfer no longer breaks off after about half a gigabyte.
- VLESS servers that use VLESS Encryption can be added from a link.
- On Android, a provider's "add" button made for v2rayNG, Hiddify, sing-box, Clash, Clash Meta or FlClashX can open Ghostlane. It asks before it adds the list.

### On computers

- On another Wi-Fi, or after a wake from sleep, programs go on at once over the new network. XHTTP and gRPC lines used to hang for up to a minute. What runs over a cable or another network stays.

### On Windows

- Ghostlane connects beside an antivirus or a proxy program that takes over other programs' connections. Until now this ended with "os error 10049".
- A server on the same computer can be connected to again, also beside another VPN that uses the same server.
- A line over mKCP no longer falls silent after its server restarts.

### On every system

- Less memory and processor time under load: an XHTTP download on a computer takes 21 MB instead of 27, one over Hysteria 2 takes 9 MB instead of 13.
- The largest public site lists, of 1.8 million names, now work, also from a provider's routing profile. Before, a profile with such a list was only half applied. In memory the list takes about 15 MB.
- On Android, a rare crash as the VPN stops is gone.
- Every release page now shows how fast Ghostlane's engine is, beside three other engines and beside the release before, with the script that measures it.
