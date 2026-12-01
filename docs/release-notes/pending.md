### For providers: routing you send with a list

The app now reads the routing profile a provider sends with its list, in the headers Happ reads: `routing` with a `happ://routing/onadd/<base64>` profile (`add` reads the same, `happ://routing/off` takes it back) and `routing-enable`. The profile's geo files are never downloaded; the app reads what the profile means. A region's sets in the direct lists (`geosite:category-ru` or `geoip:ru`, `geosite:category-ir` or `geoip:ir`, `geosite:cn`, `geosite:geolocation-cn` or `geoip:cn`) take the app's own bypass mode for that region. Re:filter's sets alone through the tunnel, with `GlobalProxy` false, take the "only blocked sites" mode. Plain domains and address ranges become the list's own rules, at most 100 direct and 100 through the tunnel. Block lists and other set names are not followed, and the routing screen says how many rules were left out; DNS settings are not read. The customer's own rules win. The routing screen shows what the list asks under "From your provider", with a switch for that list; a running tunnel starts again when it is switched. On Android and in the desktop apps; the iPhone app keeps the profile and does not apply it. Read only from an HTTPS answer. `docs/providers.md` has the table.

### Android: connect and disconnect from automation apps

Automation apps such as Tasker can now connect, disconnect and toggle the tunnel with three intents (`org.proofkit.app.action.CONNECT`, `DISCONNECT`, `TOGGLE`, sent to the package). It is a setting, "Control from other apps", off by default; with it off the app ignores them. Connect once by hand first, so that Android has asked whether the app may set up a VPN: until then an intent can only try to open the app. `docs/automation.md` has the details.

### A list from a plain file is asked for once

A server list whose host sends no headers about it (a plain file, a paste service) was fetched twice within a second when it was added: the first fetch left no time on the list, so the next scheduled check took it for never refreshed. It is fetched once now, and shows when it was updated from the start. Lists from a panel, which send their headers, were not affected.

### For providers: a ready config for a Remnawave panel

`docs/providers/remnawave-subpage-config.json` is a subscription page config for a Remnawave panel, 2.4.0 and later, with Ghostlane on iPhone, Android, Android TV, macOS, Windows and Linux in the page's five languages. `docs/providers.md` says how to bring it into the panel's editor, alone or beside the apps a page already shows. It replaces the entry in the older format (`app-config.json`), which the page stopped reading with Remnawave 2.4.0.
