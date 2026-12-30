# Share the VPN with your home network

The Mac, Windows and Linux app can let another device on your home network use its VPN: a phone without the app, a TV, a work laptop that must not have a VPN installed. It is off by default.

## Turn it on

1. Connect the computer to your home network.
2. Open **Settings**, **More connection settings**, **SOCKS5 and LAN sharing**.
3. Under **Local network sharing**, choose the interface the other devices can reach (**Use this interface**), then switch on **Share VPN over SOCKS5**.
4. On the other device set up a SOCKS5 proxy with the **Endpoint**, **Username** and **Password** shown there (**Show password**).

It is a SOCKS5 proxy with a login, on one private address of the computer (`10/8`, `172.16/12` or `192.168/16`), port 10818. It uses the same routing as the app. A public address, `0.0.0.0` and the VPN's own interfaces are refused. It closes when the VPN stops, when the app quits, when its check fails and when you switch it off.

## What it costs

SOCKS5 authentication is not encrypted. The username, the password and the address of every request a client makes cross the local network in the clear; anyone able to listen on that segment, or to answer ARP for the gateway, can read them and then use the login themselves, going out through your server on your plan. The password is long and random, so guessing it is not the risk; the wire is.

So: a home or office network you control. Not a cafe, a hotel, a conference or a coworking space.

## What the app does about it

- The network is pinned, not only remembered. Switching sharing on records your router's address and hardware address. On another network, or where the router cannot be identified, sharing stays off until you switch it on again.
- The port is proved to be ours. Before it reports **Working**, the app checks that no other program holds the port.
- The path is checked, and re-checked. The app reaches the exit through the shared proxy at start and every fifteen seconds after; if that fails, the proxy stops.
- On Windows the app adds an inbound firewall rule for itself, limited to private networks, the local subnet and that one address and port, and removes it on stop (or at the next start after a crash).

## Turning it off

In the same place switch off **Share VPN over SOCKS5**; it closes at once. **Regenerate LAN credentials** makes what you gave to other devices stop working.

## Give your list to another device

Where the other device can run the app, give it your list instead: it then connects by itself. Open **Settings**, **My server lists**, and press **QR/share** under the list. Scan the code on the other device, or send it the link. Whoever has the link can connect on your plan, and your provider may limit the number of devices.
