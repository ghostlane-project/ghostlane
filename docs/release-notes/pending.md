### Removing the app on Windows

Removing Ghostlane now also takes away what it had set up outside its own folder: the network driver and rules, the links it opens, and a system proxy that still pointed at it. Your lists and settings stay, so an app installed again finds them. An installer that runs without a window can no longer restart the computer on its own.

### The command line on Linux servers and routers

`ghostlane` on its own now opens a simple menu: paste your provider's link, pick a country or a server by its number, and it connects while telling you what it tries. Servers named only with a flag, like "🇩🇪 Germany", can be connected by country. Messages say what is wrong and what to type next, for example when a command needs `sudo`. A link is not shown while you paste it, and `ghostlane add -` asks for one, so that it stays out of the shell's history. The packages for servers also bring completions for bash, zsh and fish and a man page.

For scripts, `--json`, the exit codes and the commands keep their meaning. The text for people has changed, so a script that reads it should use `--json`. On a terminal, and that includes `ssh -t` and `docker exec -t`, `ghostlane connect DE` now stays until a server is connected and fails when none is; anywhere else it returns at once, as before.
