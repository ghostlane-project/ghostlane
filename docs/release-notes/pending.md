### Every system

- While a meeting room reconnects, the names of the sites you open wait for it. Before, a name could now and then be asked of your network.

### Windows

- In a meeting room with the system-wide tunnel, the names of the sites you open are asked for through the tunnel only, as they already were with other servers.
- In proxy mode the browser hands the name of a site to the app, and no longer looks it up in your network first.
- In proxy mode with a login set for the local proxy, browsers go through the app. Before, they went past it.

### iPhone

- A switch for Control Centre: connect and disconnect without opening the app (iOS 18 and newer).

### Windows and Linux desktop

- When a link opens a question in a window that is already open, the keyboard answers it: Tab goes to its buttons.

### Command line

- On systems that look names up with systemd-resolved, Ubuntu and Fedora among them, `connect --tun` has the names of sites asked for through the tunnel. Before, they were still asked of your network. A small unit that comes with the package, `ghostlane-names.service`, does it while the service runs.
