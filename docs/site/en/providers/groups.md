# Groups of servers

Video through one country, a messenger through another, a bank directly, in one connection. Your customers can set this up by themselves over any list, and a list in the Clash format brings groups and rules of yours.

## With any list

[Services by country](../guide/services.md) works over the list you serve now, a list of links too, and there is nothing to set. The customer chooses a service and its country, and the app takes a server of yours there.

![The card Services by country over a provider's list](../../pictures/services-en-dark.webp) ![The card Services by country over a provider's list](../../pictures/services-en-light.webp)

Names make it work well:

- **Say the country in every name**: a flag, the country's name, or its two letters in front (`🇫🇮 Finland`, `FI Helsinki`). In the name of a route write an arrow between its two ends, `🇷🇺 Moscow → 🇩🇪`: the country after it counts. A server whose name says none stands under no country.
- **Say the route where you have two.** When some of your servers are reached directly and some through another country, the customer can [choose the route](../guide/services.md#choose-the-route): **Direct** or **Via Russia**. The app reads it from the name, `🇷🇺 Moscow → 🇫🇮` or `FI via RU` for a route and `🇫🇮 Finland` or `FI Direct` for a server reached at once. Name the country the route begins in: of `LTE → 🇫🇮` nobody can tell.
- **One server over several protocols has one name**, with the protocol after a dot: `🇫🇮 Finland`, `🇫🇮 Finland · Hysteria2`, `🇫🇮 Finland · TUIC`. The app then knows that they lead to one place, and takes another of them when one does not get through. The endings it knows are `Hysteria2`, `XHTTP`, `WebTunnel`, `TUIC`, `AnyTLS`, `WireGuard`, `AmneziaWG` and `MASQUE`.
- **Two countries or more.** With one there is nothing to choose, and the card is not shown.

## Groups of your own

A list in the Clash (Mihomo) format brings your groups and your rules. The app shows them on a card above your servers, [By the list's rules](../guide/routing.md#by-the-lists-rules), and a new customer starts with them.

![The card By the list's rules: each group with its icon and its server](../../pictures/rules-en-dark.webp) ![The card By the list's rules: each group with its icon and its server](../../pictures/rules-en-light.webp)

The card is there when

- the list comes from an `https://` address in the Clash format;
- the config says `mode: rule`, or no mode at all;
- at least one rule stands above `MATCH`;
- there is more in `proxy-groups` than one `select` with all servers.

The smallest config that shows groups:

```yaml
mode: rule
proxies:
  # your servers
proxy-groups:
  - {name: VPN, type: select, proxies: [Fastest], include-all: true}
  - {name: Fastest, type: url-test, include-all: true}
  - {name: Video, type: select, proxies: [VPN, Fastest], include-all: true}
rules:
  - GEOIP,private,DIRECT
  - GEOSITE,youtube,Video
  - MATCH,VPN
```

The servers may also be in lists of their own, named by their addresses in `proxy-providers`: [lists inside a Clash config](list.md#lists-inside-a-clash-config).

Everything that is read of a config is on the page about [routing](routing.md#rules-of-a-clash-config). After a change the customer refreshes the list in the app.

### Icons

The app draws an icon beside each group by its name: a known service (`YouTube`, `Telegram`), a kind of sites (`Video`, `Games`, `Ads`, `Banks`, in English, Russian, Persian and Chinese), a country, or the emoji the name begins with. There is nothing to send.

## In your panel

Most panels make a Clash config by themselves, and answer with a list of links until they are told that Ghostlane takes it. The app names itself `Ghostlane/<version> (olcbox)` in `User-Agent`.

| Panel | Groups in the app |
| --- | --- |
| [S-UI](#s-ui) | By another address, nothing to set |
| [RosPanel](#rospanel) | One response rule |
| [Remnawave](#remnawave) | One response rule and a change of the template |
| [3x-ui and LucX-UI](#3x-ui-and-lucx-ui) | Two switches and a rule |
| [PasarGuard](#pasarguard) | One subscription rule and a change of the template |
| [Marzban](#marzban) | A template of your own and another address |
| [Hiddify Manager](#hiddify-manager) | A change of the template and another address |
| Marzneshin, Blitz | None: the first sends a Clash config without rules, the second sends none. Services by country works |
| ProofKit | None, and nothing to set. Services by country works |

Before every release Ghostlane is tried with the groups of S-UI, Remnawave and RosPanel. The steps for the other panels were read in their sources on 2027-01-02.

### S-UI

1. In the list of clients open the QR codes of a client.
2. Give the customer the address **Clash Subscription**, which ends in `?format=clash`. A [button](button.md) is `ghostlane://add/` and that address.
3. Groups and rules are changed in Settings, on the tab **Clash Subscription**.

The code **GHOSTLANE (scan only)** holds the address of the links, and brings no groups.

### RosPanel

1. Open Settings › Subscriptions › **Response rules** and press **Add rule**.
2. Set **User-Agent**, **contains**, `Ghostlane`, and the format **Clash**. Save.
3. Leave **Routing** on. Your own config goes into **Profile templates** › **Mihomo / Clash (YAML)**; keep its lines `# LEAVE THIS LINE!`.

### Remnawave

1. Open Subscription › **Templates** › **Mihomo** and set `mode: rule`.
2. Add a second group and name it in the first:

   ```yaml
   proxy-groups:
     - name: '→ Remnawave'
       type: 'select'
       proxies:
         - 'Fastest'
     - name: 'Fastest'
       type: 'url-test'
       url: 'https://www.gstatic.com/generate_204'
       interval: 300
       proxies: # LEAVE THIS LINE!
   ```

3. Put `- GEOIP,private,DIRECT` above `- MATCH,→ Remnawave`, with any other rules of yours.
4. Open Subscription › **Response Rules** and put this rule above **Fallback Base64**:

   ```json
   {
     "name": "Ghostlane",
     "enabled": true,
     "operator": "AND",
     "conditions": [
       { "headerName": "user-agent", "operator": "STARTS_WITH", "value": "Ghostlane", "caseSensitive": false }
     ],
     "responseType": "MIHOMO"
   }
   ```

### 3x-ui and LucX-UI

1. Open Panel Settings › Subscription and turn on **Clash / Mihomo subscription**.
2. On the tab **Clash / Mihomo** turn on **Enable routing**, and in **Global routing rules** write `rules:` with your rules, `- GEOIP,private,DIRECT` at least. If you write `proxy-groups` too, give them `include-all: true` and end the rules with `MATCH`.
3. Give customers the address `/clash/<id>`. Or open **Sub Formats**, turn on **Auto-detect Clash/Mihomo clients**, add `ghostlane` to the names in **Clash/Mihomo User-Agent regex**, such as `(?i)(clash|mihomo|rabbit-hole|ghostlane)`, and restart the panel: the ordinary address then works for both.

An olcRTC room that LucX-UI runs is not in its Clash config. Customers who use one need the ordinary address.

### PasarGuard

1. Open Settings › Subscriptions › **Subscription Rules** and press **Add Rule**. The pattern is `^Ghostlane`, the target format **Clash Meta**. Drag the rule above `^.*` and save.
2. Open Templates › **Client Templates** and edit the **Clash Subscription** template in use, or make one and press **Set as default**.
3. Put `- GEOIP,private,DIRECT` above `MATCH,PROXY`.

### Marzban

1. Copy `clash/default.yml` into a folder of templates of your own, such as `/var/lib/marzban/templates/clash/groups.yml`.
2. In the copy set `mode: rule`, add `"rules"` to the names in `except(...)`, and at the end write:

   ```yaml
   rules:
     - GEOIP,private,DIRECT
     - MATCH,♻️ Automatic
   ```

3. In `.env` set `CUSTOM_TEMPLATES_DIRECTORY="/var/lib/marzban/templates/"` and `CLASH_SUBSCRIPTION_TEMPLATE="clash/groups.yml"`, and restart Marzban.
4. Give customers the subscription's address with `/clash-meta` at the end.

### Hiddify Manager

1. Open **Proxy Editor** › **Base Configs** and the entry with the side **Client** and the core **Clash**.
2. Turn on **Custom content** and put `"GEOIP,private,DIRECT",` above `"MATCH,PROXY"` in `rules`. Save and apply.
3. Give customers their address with `clashmeta/` at the end.
