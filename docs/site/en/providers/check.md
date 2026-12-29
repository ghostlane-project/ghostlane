# Try your list

How to see what the app made of your list.

1. Paste the address in the app.
2. Count the servers against what you send. A server the app cannot read at all is left out, and the app does not list what it left out.
3. Press **Connect** on each kind of server. A server the app shows but cannot run says why.

The command-line client helps to find a bad line: `ghostlane add -`, then `ghostlane list` shows a note beside each line it cannot connect. It runs fewer kinds than the app ([below](routers.md)).

The usual reasons a server is left out:

- the link lacks a host or a port, or an `ss://` link names a plugin;
- a `trojan://` link with Reality;
- a `vmess://` link with an HTTP disguise over TCP, mKCP or QUIC;
- in a whole config, a chain through another server or a transport no link can say ([what is taken from a whole config](list.md#what-is-taken-from-a-whole-config)).

If an answer is not a list (and is not a refusal), the app asks once more with a browser's `User-Agent` and no `x-hwid`.
