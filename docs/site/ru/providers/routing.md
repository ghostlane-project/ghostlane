# Маршрутизация из списка

Вместе со списком можно прислать правила: какие сайты открывать напрямую, а какие через туннель.

Заголовок `routing` передаёт ссылку в формате Happ, `happ://routing/add/<base64>` или `happ://routing/onadd/<base64>`, где base64 это JSON профиля. Он говорит, какие сайты открывать напрямую, какие через туннель и какие блокировать, и может указать ваши геофайлы (`Geositeurl`, `Geoipurl`). `happ://routing/off` или `routing-enable: 0` отменяют его. Такие же ссылки, которые начинаются с `incy://`, и один base64 без ссылки тоже читаются.

Клиент видит это в разделе **Маршрутизация** на карточке **От вашего провайдера** и может выключить. Его собственные правила важнее.

Присылать профиль умеют S-UI, 3x-ui и Remnawave. Поля профиля, ограничения геофайлов и где это настроить в панелях: [профили маршрутизации](routing-profiles.md).

## Пример

Профиль, который открывает российские сайты напрямую, оставляет один ваш сайт в туннеле и блокирует рекламную сеть:

```json
{"Name":"Example VPN","GlobalProxy":"true",
 "DirectSites":["geosite:category-ru","bank.example.com"],"DirectIp":["geoip:ru"],
 "ProxySites":["video.example.com"],"BlockSites":["ads.example.com"],
 "LastUpdated":"1798675200"}
```

Закодируйте его в base64 и поставьте после `happ://routing/onadd/`.

## Правила конфига Clash

Список в виде конфига Clash, полученный по `https://`, приносит свои группы и правила. Клиент видит ваши группы на первом экране под заголовком **По правилам списка**, меняет там сервер группы и видит, какое правило отправило сайт и куда ([как это выглядит для него](../guide/routing.md#по-правилам-списка)). Конфиг, который работает в Clash, переделывать не нужно.

| Из конфига | Что читается |
| --- | --- |
| `proxy-groups` | `select`, `url-test`, `fallback` и `load-balance` со стратегиями `consistent-hashing`, `sticky-sessions` и `round-robin`. Группы внутри групп до восьми уровней. `default-selected`, `hidden`, `icon` (картинка по адресу `https://`), `use`, `include-all`, `include-all-proxies`, `include-all-providers`, `filter`, `exclude-filter`, `exclude-type`, `url`, `interval`, `timeout`, `tolerance`, `lazy`, `expected-status` |
| `proxy-providers` | `http` с адресом `https://` и `inline`. `filter`, `exclude-filter`, `exclude-type`, `interval`, `header`, `health-check` (`enable`, `url`, `interval`, `timeout`), а из `override` `additional-prefix`, `additional-suffix`, `proxy-name` и `skip-cert-verify`. До 16: [списки внутри конфига Clash](list.md#списки-внутри-конфига-clash) |
| `rules` | `DOMAIN`, `DOMAIN-SUFFIX`, `DOMAIN-KEYWORD`, `DOMAIN-REGEX`, `DOMAIN-WILDCARD`, `GEOSITE`, `GEOIP`, `IP-CIDR`, `IP-CIDR6`, `DST-PORT`, `SRC-PORT`, `NETWORK`, `PROCESS-NAME`, `PROCESS-PATH` и они же с `-REGEX` и `-WILDCARD`, `RULE-SET`, `AND`, `OR`, `MATCH`, а также `no-resolve`. Решает первое подходящее |
| `rule-providers` | `http` с адресом `https://` и `inline`; `yaml`, `text` и `mrs`; `domain`, `ipcidr` и `classical`. До 64 наборов, каждый до 20 МБ |
| `geox-url` | `geosite` и `geoip`: ваши собственные геофайлы, по адресам `https://` |

- Пропускаются, а остальное работает: группы `relay`, `SUB-RULE`, `NOT`, `IP-ASN`, правила `SRC-` и `IN-`, `DSCP`, `UID` и `proxy-providers` с `type: file`, `dialer-proxy` или `override-expr`. На iPhone пропускаются и правила по программам, а в группы входит до 200 серверов списка.
- Сервер по ссылке `olcrtc://` и Hysteria2 через ретранслятор в группу не входят: каждая их проверка занимала бы место в звонке. Если такой сервер пришёл из вложенного списка, он стоит только среди серверов.
- Пока набор правил не скачан, неназванные сайты идут через сервер, а не напрямую; когда он появится, приложение подключится заново само.
- Клиент может выбрать один сервер для всего. Тогда от правил остаётся только их цель: `DIRECT` это напрямую, `REJECT` это никуда, всё прочее идёт в туннель. Правила по программам, портам и сетям, `RULE-SET` и составные правила в этом случае не действуют, а с `MATCH,DIRECT` или без `MATCH` через туннель идёт только то, что ваши правила отправляют на сервер.
- При `mode: global` всё идёт через группу `GLOBAL` или первую. При `mode: direct` не берётся ничего.
- Если есть и заголовок `routing`, он действует раньше правил конфига, когда выбран один сервер.

**Маршрутизация** в настройках пишет, сколько правил отброшено, и позволяет выключить правила списка.
