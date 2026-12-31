# Список сделан для Happ

Что в Ghostlane работает сразу, если ваш список и его заголовки настроены для Happ, и что стоит изменить.

Ghostlane читает те же заголовки под теми же именами. Ему не нужны ни идентификатор провайдера, ни регистрация, ни тариф, и никто другой не получает отчётов о ваших клиентах. Дайте им тот же адрес.

## Работает сразу

| Что вы присылаете | В Ghostlane |
| --- | --- |
| `profile-title`, `subscription-userinfo`, `profile-update-interval`, `support-url`, `profile-web-page-url` | [То же самое](headers.md) |
| `announce`, `sub-info-*`, `sub-expire`, `sub-expire-button-link`, `notification-subs-expire` | [То же самое](notices.md). На iPhone приложение не показывает заметок, а из блока показывает только строку о конце срока, без кнопки |
| `new-url`, `new-domain`, `fallback-url` | [То же самое](headers.md#когда-меняется-ваш-адрес) |
| `hide-settings` | [То же самое](encrypted.md) |
| `routing` со ссылкой `happ://routing/…`, `routing-enable` | [То же самое](routing.md), вместе с вашими геофайлами. DNS, таблица hosts и FakeDNS из профиля не читаются |
| Заголовки устройства `x-hwid`, `x-device-os`, `x-ver-os`, `x-device-model` и ответы лимита устройств | [То же самое](devices.md) |
| Ссылки, base64 и JSON Xray в теле ответа | [То же самое](list.md); из конфига JSON берутся только серверы |
| `?serverDescription=…` после названия сервера, `meta.serverDescription` в конфиге JSON | [То же самое](list.md#подпись-под-названием), до 60 знаков |
| Строки вроде `#profile-title:` и строка `happ://routing/…` в теле ответа | [То же самое](list.md#что-список-говорит-о-себе) |
| `fragment` в ссылке, `fragmentation-*` для всего списка, `noises` в ссылке Hysteria2 | [То же самое](links.md#первый-пакет-по-частям) |
| Запасной адрес внутри адреса списка, `#Name?fallback-url=…` | [То же самое](headers.md#когда-меняется-ваш-адрес) |

## Что изменить

| Что у вас есть | Что сделать для Ghostlane |
| --- | --- |
| Кнопка `happ://add/…` | Она открывается в Ghostlane, если её вставить или отсканировать. Для нажатия сделайте [отдельную кнопку](button.md) |
| Скрытая ссылка `happ://crypt…` | Сделайте [ссылку `ghostlane://crypt2`](encrypted.md#ссылка-прячущая-ваш-адрес) небольшой программой с этой страницы |

Если ваш сервер отвечает по `User-Agent`, ищите [`Ghostlane`](devices.md).

## Что не читается

- `noises-*` и `mux-*` для всего списка.
- Заголовки, которые настраивают само приложение: `subscription-autoconnect`, `ping-type`, `per-app-proxy-*`, `color-profile`, `subscriptions-sort-type` и подобные. В Ghostlane это настройки самого клиента.
- `providerid`: включать им нечего.
- Ссылки, которые несут лимит в себе (`installid`). Считайте [устройства](devices.md) в своей панели.
