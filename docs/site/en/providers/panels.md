# Panels

A ready config that puts Ghostlane on your Remnawave subscription page, and where to set the rest in 3x-ui and Remnawave.

## A Remnawave page

[`remnawave-subpage-config.json`](../../../providers/remnawave-subpage-config.json) is a subscription page config with one app, Ghostlane, on `ios`, `android`, `androidTV`, `macos`, `windows` and `linux`, in English, Russian, Chinese, Persian and French. Its "add" button is of the type `subscriptionLink` and its link is `ghostlane://add/{{SUBSCRIPTION_LINK}}`: the [link your page writes](button.md), and the page puts the address the customer has open where the template stands, as it is.

Since Remnawave 2.4.0 (December 2025) the subscription page takes its apps from a config kept in the panel, under Subscription Page: per platform a list of apps, and for each app its blocks, with their texts in the page's languages and their buttons. An older page read a file of its own, `app-config.json`, in another format.

Outside the app, the file is Remnawave's default config as it stood on 2026-12-01: the page's own words, its settings and the icons of the platforms and blocks. Tried on 2026-12-01: a panel 3.4.11 took the file, and its page 8.0.1 showed the app with its three blocks on each of the six platforms.

- **To show Ghostlane alone:** in the config's editor press "Import config", choose the file and take "Import platforms". That replaces the page's apps, languages and words and adds the file's icons to yours; your branding stays. "Full import" replaces the branding too.
- **To show Ghostlane beside the apps you already have:** press "Download config" in the editor. Copy Ghostlane's object from each platform's `apps` in this file into the same platform's `apps` in yours, and the `Ghostlane` icon from `svgLibrary` into yours. Bring your file back with "Import config" and "Full import", and set `featured` as you like. The panel wants every text in each of the page's languages: if your page has a language this file lacks, add that language to the copied texts.

Save, and restart the subscription page's container as the panel then asks.

The install buttons open the stores. Where there is no store build, and for the Android APK, a button downloads the installer itself from this repository's latest stable release, under a name that does not change from release to release: `Ghostlane-universal.apk`, `Ghostlane-mac-arm64.dmg`, `Ghostlane-mac-x64.dmg`, `Ghostlane-win-x64.exe` and `Ghostlane-linux-x64.AppImage`.

## 3x-ui and routing

3x-ui sends `subscription-userinfo` already; for the list's name, fill in the title in its subscription settings. Where to set a routing profile in either panel: [routing profiles](routing-profiles.md#from-a-panel).

A question, or something missing? [Open an issue](https://github.com/ghostlane-project/ghostlane/issues). Do not paste real list links there: they let anyone connect.
