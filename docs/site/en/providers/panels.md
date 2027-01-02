# Panels

What S-UI, Remnawave, 3x-ui, LucX-UI, RosPanel, Marzban and ProofKit do for Ghostlane by themselves, and what is left for you to set.

| Panel | How the customer adds the list | What the panel sends by itself |
| --- | --- | --- |
| S-UI 1.6.10 and later | [Its own QR code for Ghostlane](#s-ui) | Name, traffic, end date, refresh interval |
| Remnawave | [A button on its subscription page](#a-remnawave-page) | Name, traffic, end date |
| 3x-ui | [Your button](button.md), or the address pasted into the app | Traffic, end date, and the name once you have set it |
| LucX-UI, releases after 3.13.5-lucx.435 | [A button on its subscription page](#lucx-ui) | Traffic, end date, refresh interval, and the name once you have set it |
| RosPanel 5.21.0 and later | [A button on its subscription page](#rospanel) | Name, traffic, end date, refresh interval, and the customer's page as your site |
| Marzban | [A button on the page of a ready template](#marzban) | Name, traffic, end date, refresh interval, support, and the customer's page as your site |
| ProofKit | [A button on the customer's page](#proofkit), or a QR code | Name, traffic, end date, refresh interval, support, your site, the device limit, and why a list is closed |

Every other panel works too when it serves a list of links: put [the button](button.md) on your page.

To send groups of servers, video through one and a messenger through another, see [Groups of servers](groups.md#in-your-panel): the steps for each of these panels, and for PasarGuard and Hiddify Manager.

Before every release Ghostlane is tried with S-UI, Remnawave, 3x-ui and RosPanel in their newest versions, with Marzban and with ProofKit: the app has to read the list as the panel was told, and a page has to open through every kind of server it connects to.

## S-UI

S-UI has a QR code for Ghostlane of its own. In the list of clients press the QR code button in the client's row. The last code on the subscription tab is **GHOSTLANE (scan only)**. The customer scans it with the phone's camera or with the app, and the app asks before it adds the list. The code holds the same [link](button.md) as a button: `ghostlane://add/` and the client's subscription address.

![S-UI's window with a client's QR codes: the one for Ghostlane](../../pictures/s-ui-dark.webp) ![S-UI's window with a client's QR codes: the one for Ghostlane](../../pictures/s-ui-light.webp)

The list's name is the client's remark, or the client's name where there is no remark. Everything else you want to say goes into the panel's settings, on the subscription tab, in the field "Custom HTTP Headers", one header to a line:

```text
support-url: https://example.com/help
profile-web-page-url: https://example.com
announce: Maintenance on Sunday
```

These headers are the same for every client, and the panel sends them after it restarts. All the names are on the [headers page](headers.md). Servers of a kind the app does not connect to are left out, and the app says so. Tried on 2026-12-30 with S-UI 1.7.2.

## A Remnawave page

[`remnawave-subpage-config.json`](../../../providers/remnawave-subpage-config.json) is a subscription page config with one app, Ghostlane, on `ios`, `android`, `androidTV`, `macos`, `windows` and `linux`, in English, Russian, Chinese, Persian and French. Its "add" button is of the type `subscriptionLink` and its link is `ghostlane://add/{{SUBSCRIPTION_LINK}}`: the [link your page writes](button.md), and the page puts the address the customer has open where the template stands, as it is.

Since Remnawave 2.4.0 (December 2025) the subscription page takes its apps from a config kept in the panel, under Subscription Page: per platform a list of apps, and for each app its blocks, with their texts in the page's languages and their buttons. An older page read a file of its own, `app-config.json`, in another format.

Outside the app, the file is Remnawave's default config as it stood on 2026-12-01: the page's own words, its settings and the icons of the platforms and blocks. Tried on 2026-12-01: a panel 3.4.11 took the file, and its page 8.0.1 showed the app with its three blocks on each of the six platforms.

- To show Ghostlane alone: in the config's editor press "Import config", choose the file and take "Import platforms". That replaces the page's apps, languages and words and adds the file's icons to yours; your branding stays. "Full import" replaces the branding too.
- To show Ghostlane beside the apps you already have: press "Download config" in the editor. Copy Ghostlane's object from each platform's `apps` in this file into the same platform's `apps` in yours, and the `Ghostlane` icon from `svgLibrary` into yours. Bring your file back with "Import config" and "Full import", and set `featured` as you like. The panel wants every text in each of the page's languages: if your page has a language this file lacks, add that language to the copied texts.

Save, and restart the subscription page's container as the panel then asks.

The install buttons open the stores. Where there is no store build, and for the Android APK, a button downloads the installer itself from this repository's latest stable release, under a name that does not change from release to release: `Ghostlane-universal.apk`, `Ghostlane-mac-arm64.dmg`, `Ghostlane-mac-x64.dmg`, `Ghostlane-win-x64.exe` and `Ghostlane-linux-x64.AppImage`.

## 3x-ui and routing

3x-ui sends `subscription-userinfo` already; for the list's name, fill in the title in its subscription settings. Where to set a routing profile in each of the three panels: [routing profiles](routing-profiles.md#from-a-panel).

## LucX-UI

[LucX-UI](https://github.com/AlexeyLCP/lucx-ui), a panel made from 3x-ui, has Ghostlane among the apps of its subscription page for Android and iOS, in every release after 3.13.5-lucx.435. The customer opens their page and presses **Ghostlane**. Before that release, put [your button](button.md) on a page of your own, or let the customer paste the address into the app.

The panel sends the traffic, the end date and the refresh interval by itself. The name, the support link, your site and the announcement go with the list once you have filled them in, in the subscription settings. An olcRTC room it runs comes in the same list. Its licence allows personal and other non-commercial use; selling access needs its author's permission. Read in the panel's sources on 2026-12-31.

## RosPanel

RosPanel has Ghostlane among the apps of its subscription page, in every release after 5.20.0. The customer opens their page and presses **Ghostlane**. In 5.20.0 and earlier add it yourself in Settings › Subscriptions: "Apps on the subscription page", "Add client", with the import link `ghostlane://add/{url}`.

The panel sends the name, the traffic, the end date and the refresh interval, and the button to your site opens the customer's page. When the panel's Telegram bot for clients is on, the support button opens the bot. Two more are yours to set, in the same settings. "In-client announcement" is the [note](notices.md#notices-the-block-and-reminders) under the list. "Routing", with the address of the rules for Happ, gives the app your [routing profile](routing.md). Read in the panel's sources on 2026-12-30.

## Marzban

Opened in a browser, a customer's subscription address in Marzban is a page, and the page is made from a template. [marzban-templates](https://github.com/MuhammadAshouri/marzban-templates/tree/master/template-01) has Ghostlane among the apps of its `template-01`, for iPhone, Android and Windows, since 2026-12-30: the customer finds the app in the list, installs it, and presses "Auto Import" beside it. How to put the template in is written on its own page. If you took it before that day, download `index.html` again and restart Marzban; your own changes to the file, such as a logo, have to be made once more. On any other template put [the button](button.md) yourself, with `ghostlane://add/{{ user.subscription_url }}` as its link.

The panel sends the name, the traffic, the end date, the refresh interval, a support link, and the customer's page as your site. Three things are yours to set in the panel's `.env`. `XRAY_SUBSCRIPTION_URL_PREFIX` is the address your lists are served from, such as `https://sub.example.com`: without it the buttons on the page have no full address to give an app. `SUB_PROFILE_TITLE` is the list's name. `SUB_SUPPORT_URL` is where the support button leads, which goes nowhere useful until you set it. Read in the sources of the panel and of the template on 2026-12-30.

If your servers use XHTTP, update the panel's core with `marzban core-update`. The one in the panel's image is Xray 24.12.31, and over XHTTP it refuses every app that speaks it as Xray does since 25.1.30, Ghostlane among them. The other kinds of server work with either core. If you use REALITY, first put `publicKey` beside `privateKey` in the `realitySettings` of every such inbound: Marzban 0.8.4 works the public key out with its core, cannot read what a core from 25.8.29 on prints, and does not start without the key.

## ProofKit

ProofKit is not a panel you install. It is a service that runs the servers itself and gives you a dashboard and an API. Each of your customers has a link of their own there. Opened in a browser, it is a page with the button **Add to Ghostlane**. In your list of subscribers, **Ghostlane** copies the address the app reads, and **QR** shows the customer's link as a code: the phone's camera opens the same page from it.

The list's name, the support link, your site and the refresh interval are set on the Partner page, tab **Subscription**. The traffic, the end date, the device limit and the reason why a list is closed are sent without any setting. When olcRTC rooms are on for you, the list the app reads holds them too.

A question, or something missing? [Open an issue](https://github.com/ghostlane-project/ghostlane/issues). Do not paste real list links there: they let anyone connect.
