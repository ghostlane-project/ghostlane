# Группы серверов

Видео через одну страну, мессенджер через другую, банк напрямую, и всё в одном соединении. Ваши клиенты могут настроить это сами поверх любого списка, а список в формате Clash приносит ваши группы и ваши правила.

## С любым списком

[Сервисы по странам](../guide/services.md) работают поверх того списка, который вы раздаёте сейчас, хоть это просто ссылки, и настраивать ничего не нужно. Клиент выбирает сервис и его страну, а приложение берёт там ваш сервер.

![Карточка «Сервисы по странам» над списком провайдера](../../pictures/services-ru-dark.webp) ![Карточка «Сервисы по странам» над списком провайдера](../../pictures/services-ru-light.webp)

Чтобы это работало хорошо, важны имена:

- **Страна в имени каждого сервера**: флаг, название страны или две её буквы впереди (`🇫🇮 Финляндия`, `FI Helsinki`). В имени маршрута ставьте между концами стрелку, `🇷🇺 Москва → 🇩🇪`: считается страна после неё. Сервер, в имени которого этого нет, не стоит ни под какой страной.
- **У одного сервера по нескольким протоколам одно имя**, а протокол пишется после точки: `🇫🇮 Финляндия`, `🇫🇮 Финляндия · Hysteria2`, `🇫🇮 Финляндия · TUIC`. Тогда приложение знает, что все они ведут в одно место, и берёт другой, когда один не проходит. Понимает оно такие окончания: `Hysteria2`, `XHTTP`, `WebTunnel`, `TUIC`, `AnyTLS`, `WireGuard`, `AmneziaWG` и `MASQUE`.
- **Две страны или больше.** С одной выбирать не из чего, и карточки нет.

## Ваши группы

Список в формате Clash (Mihomo) приносит ваши группы и правила. Приложение показывает их карточкой над серверами, [По правилам списка](../guide/routing.md#по-правилам-списка), и новый клиент начинает с неё.

![Карточка «По правилам списка»: у каждой группы значок и её сервер](../../pictures/rules-ru-dark.webp) ![Карточка «По правилам списка»: у каждой группы значок и её сервер](../../pictures/rules-ru-light.webp)

Карточка есть, когда

- список приходит с адреса `https://` в формате Clash;
- в конфиге стоит `mode: rule` или режима нет совсем;
- выше `MATCH` есть хотя бы одно правило;
- в `proxy-groups` есть что-то кроме одного `select` со всеми серверами.

Самый короткий конфиг, в котором видны группы:

```yaml
mode: rule
proxies:
  # ваши серверы
proxy-groups:
  - {name: VPN, type: select, proxies: [Самый быстрый], include-all: true}
  - {name: Самый быстрый, type: url-test, include-all: true}
  - {name: Видео, type: select, proxies: [VPN, Самый быстрый], include-all: true}
rules:
  - GEOIP,private,DIRECT
  - GEOSITE,youtube,Видео
  - MATCH,VPN
```

Серверы могут лежать и в отдельных списках, названных по адресам в `proxy-providers`: [списки внутри конфига Clash](list.md#списки-внутри-конфига-clash).

Всё, что читается из конфига, описано на странице о [маршрутизации](routing.md#правила-конфига-clash). После изменения клиенту нужно обновить список в приложении.

### Значки

Значок рядом с группой приложение рисует само, по её имени: известный сервис (`YouTube`, `Telegram`), вид сайтов (`Видео`, `Игры`, `Реклама`, `Банки`, по-русски, по-английски, по-персидски и по-китайски), страна или эмодзи, с которого имя начинается. Присылать ничего не нужно.

## В вашей панели

Большинство панелей делают конфиг Clash сами, но отвечают списком ссылок, пока им не сказать, что Ghostlane его понимает. В `User-Agent` приложение называет себя `Ghostlane/<версия> (olcbox)`.

| Панель | Группы в приложении |
| --- | --- |
| [S-UI](#s-ui) | По другому адресу, настраивать нечего |
| [RosPanel](#rospanel) | Одно правило ответа |
| [Remnawave](#remnawave) | Одно правило ответа и правка шаблона |
| [3x-ui и LucX-UI](#3x-ui-и-lucx-ui) | Два переключателя и правило |
| [PasarGuard](#pasarguard) | Одно правило подписки и правка шаблона |
| [Marzban](#marzban) | Свой шаблон и другой адрес |
| [Hiddify Manager](#hiddify-manager) | Правка шаблона и другой адрес |
| Marzneshin, Blitz | Нет: первая отдаёт конфиг Clash без правил, вторая не отдаёт его совсем. Сервисы по странам работают |
| ProofKit | Нет, и настраивать нечего. Сервисы по странам работают |

Перед каждым выпуском Ghostlane проверяется с группами S-UI, Remnawave и RosPanel. Шаги для остальных панелей прочитаны в их исходниках 2027-01-02.

### S-UI

1. В списке клиентов откройте QR-коды клиента.
2. Дайте клиенту адрес **Clash Subscription**, он заканчивается на `?format=clash`. [Кнопка](button.md) это `ghostlane://add/` и этот адрес.
3. Группы и правила меняются в настройках, на вкладке **Clash Subscription**.

В коде **GHOSTLANE (scan only)** лежит адрес списка ссылок, групп он не принесёт.

### RosPanel

1. Откройте «Настройки» › «Подписки» › **Response rules** и нажмите **Add rule**.
2. Поставьте **User-Agent**, **contains**, `Ghostlane` и формат **Clash**. Сохраните.
3. Оставьте включённой **Routing**. Свой конфиг кладётся в **Profile templates** › **Mihomo / Clash (YAML)**; строки `# LEAVE THIS LINE!` не трогайте.

### Remnawave

1. Откройте Subscription › **Templates** › **Mihomo** и поставьте `mode: rule`.
2. Добавьте вторую группу и назовите её в первой:

   ```yaml
   proxy-groups:
     - name: '→ Remnawave'
       type: 'select'
       proxies:
         - 'Самый быстрый'
     - name: 'Самый быстрый'
       type: 'url-test'
       url: 'https://www.gstatic.com/generate_204'
       interval: 300
       proxies: # LEAVE THIS LINE!
   ```

3. Поставьте `- GEOIP,private,DIRECT` выше `- MATCH,→ Remnawave`, вместе с другими вашими правилами.
4. Откройте Subscription › **Response Rules** и поставьте это правило выше **Fallback Base64**:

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

### 3x-ui и LucX-UI

1. Откройте Panel Settings › Subscription и включите **Clash / Mihomo subscription**.
2. На вкладке **Clash / Mihomo** включите **Enable routing**, а в **Global routing rules** напишите `rules:` и свои правила, хотя бы `- GEOIP,private,DIRECT`. Если пишете и `proxy-groups`, дайте им `include-all: true` и закончите правила строкой `MATCH`.
3. Дайте клиентам адрес `/clash/<id>`. Или откройте **Sub Formats**, включите **Auto-detect Clash/Mihomo clients**, в **Clash/Mihomo User-Agent regex** добавьте к именам `ghostlane`, например `(?i)(clash|mihomo|rabbit-hole|ghostlane)`, и перезапустите панель: тогда подойдёт и обычный адрес.

Комнаты olcRTC, которые ведёт LucX-UI, в конфиг Clash не попадают. Клиентам, которые ими пользуются, нужен обычный адрес.

### PasarGuard

1. Откройте Settings › Subscriptions › **Subscription Rules** и нажмите **Add Rule**. Шаблон `^Ghostlane`, формат **Clash Meta**. Перетащите правило выше `^.*` и сохраните.
2. Откройте Templates › **Client Templates** и правьте тот шаблон **Clash Subscription**, который действует, или сделайте свой и нажмите **Set as default**.
3. Поставьте `- GEOIP,private,DIRECT` выше `MATCH,PROXY`.

### Marzban

1. Скопируйте `clash/default.yml` в свою папку шаблонов, например `/var/lib/marzban/templates/clash/groups.yml`.
2. В копии поставьте `mode: rule`, добавьте `"rules"` к именам в `except(...)`, а в конце напишите:

   ```yaml
   rules:
     - GEOIP,private,DIRECT
     - MATCH,♻️ Automatic
   ```

3. В `.env` поставьте `CUSTOM_TEMPLATES_DIRECTORY="/var/lib/marzban/templates/"` и `CLASH_SUBSCRIPTION_TEMPLATE="clash/groups.yml"` и перезапустите Marzban.
4. Дайте клиентам адрес подписки с `/clash-meta` на конце.

### Hiddify Manager

1. Откройте **Proxy Editor** › **Base Configs** и запись со стороной **Client** и ядром **Clash**.
2. Включите **Custom content** и поставьте `"GEOIP,private,DIRECT",` выше `"MATCH,PROXY"` в `rules`. Сохраните и примените.
3. Дайте клиентам их адрес с `clashmeta/` на конце.
