### For providers: a block under your list, and a list whose details stay off the screen

The app now reads what a provider sets for its customers in the headers Happ reads. `sub-info-text`, with `sub-info-color`, `sub-info-button-text` and `sub-info-button-link`, puts a block with the provider's words and a button under its list. `sub-expire` makes the block say, in the list's last three days and after its end, how long is left, with a Renew button when `sub-expire-button-link` is set. A button opens only an `https://` address, in the browser. The block is shown on Android and the desktop, not on iPhone; the Android app from Google Play shows it without the button. `notification-subs-expire` makes the Android app post a notice in each of the list's last three days, while the app is open or connected. `hide-settings` keeps the list's address off the screen, with no share, QR code or router export. All of it is read only from an HTTPS answer. `docs/providers.md` has the rules.

### Installers under names that do not change

Each installer is now published a second time under a name without the version: `Ghostlane-win-x64.exe`, `Ghostlane-win-x64.msi`, `Ghostlane-mac-arm64.dmg`, `Ghostlane-mac-x64.dmg`, `Ghostlane-linux-x64.AppImage` and `Ghostlane-universal.apk`. They are the same files as the versioned ones, with their own lines in `SHA256SUMS`. A page can link to `https://github.com/ghostlane-project/ghostlane/releases/latest/download/<name>`, which gives the file of the newest stable release once that release carries these names. The app's own updater takes the versioned files, as before.

### A list's site and support buttons open the browser on Android and the desktop

The two buttons a provider puts on its list with `profile-web-page-url` and `support-url` did nothing on Android and in the desktop apps: only the iPhone app opened them. They now open the address in the system browser, when it is an `http://` or `https://` address.
