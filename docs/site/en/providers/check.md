# Try your list

How to see what the app made of your list.

1. Paste the address in the app.
2. Count the servers against what you send. After you add the list, the app says how many servers it added and how many lines it left out, with the reason: `not supported`, `damaged`, or `names this device`. It does not say which lines, and servers left out of a whole config are not counted.
3. Press **Connect** on each kind of server. A server the app shows but cannot run says why.

The command-line client helps to find a bad line: `ghostlane add -`, then `ghostlane list` shows a note beside a line it cannot read or does not run. It runs [fewer kinds](routers.md) than the app. Some faults show only at `ghostlane connect`, such as Reality without `sni`.

The usual reasons a server is left out:

- the link lacks a host or a port, or an `ss://` link names a plugin;
- a `trojan://` link over Reality or XHTTP;
- a `vmess://` link over XHTTP, mKCP or QUIC, with an HTTP disguise over TCP, or with a `#name` at the end;
- a parameter a server insists on and the app does not read: such a server is listed and does not answer ([What is not read](links.md#what-is-not-read));
- in a whole config, a chain through another server or a transport no link can say ([what is taken from a whole config](list.md#what-is-taken-from-a-whole-config)).

If the first request brings no list and no refusal (an error, no answer in time, or a page without servers), the app asks once more with a browser's `User-Agent` and no `x-hwid`.
