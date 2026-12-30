# Список сделан для Happ

Что в Ghostlane работает сразу, если ваш список и его заголовки настроены для Happ, и что стоит изменить.

Ghostlane читает те же заголовки под теми же именами. Ему не нужны ни идентификатор провайдера, ни регистрация, ни тариф, и никто другой не получает отчётов о ваших клиентах. Дайте им тот же адрес.

## Работает сразу

| Что вы присылаете | В Ghostlane |
| --- | --- |
| `profile-title`, `subscription-userinfo`, `profile-update-interval`, `support-url`, `profile-web-page-url` | [То же самое](headers.md) |
| `announce`, `sub-info-*`, `sub-expire`, `sub-expire-button-link`, `notification-subs-expire` | [То же самое](notices.md). На iPhone приложение не показывает ни заметок, ни блока |
| `new-url`, `new-domain`, `fallback-url` | [То же самое](headers.md#когда-меняется-ваш-адрес), в заголовках |
| `hide-settings` | [То же самое](encrypted.md) |
| `routing` со ссылкой `happ://routing/…`, `routing-enable` | [То же самое](routing.md), вместе с вашими геофайлами. DNS, таблица hosts и FakeDNS из профиля не читаются |
| Заголовки устройства `x-hwid`, `x-device-os`, `x-ver-os`, `x-device-model` и ответы лимита устройств | [То же самое](devices.md) |
| Ссылки, base64 и JSON Xray в теле ответа | [То же самое](list.md); из конфига JSON берутся только серверы |

## Что изменить

| Что у вас есть | Что сделать для Ghostlane |
| --- | --- |
| Кнопка `happ://add/…` | Она открывается в Ghostlane, если её вставить или отсканировать. Для нажатия сделайте [отдельную кнопку](button.md) |
| Скрытая ссылка `happ://crypt…` | Сделайте [ссылку `ghostlane://crypt2`](encrypted.md#ссылка-прячущая-ваш-адрес) небольшой программой с этой страницы |
| Строки вроде `#profile-title:` или `happ://routing/…` в теле ответа | Они не читаются. Присылайте их заголовками |
| `?serverDescription=…` после названия сервера | Не читается и остаётся в названии. Для Ghostlane отдавайте названия без него |

Если ваш сервер отвечает по `User-Agent`, ищите [`Ghostlane`](devices.md).

## Что не читается

- `fragmentation-*`, `noises-*`, `mux-*` и `fragment` в ссылке.
- Заголовки, которые настраивают само приложение: `subscription-autoconnect`, `ping-type`, `per-app-proxy-*`, `color-profile`, `subscriptions-sort-type` и подобные. В Ghostlane это настройки самого клиента.
- `providerid`: включать им нечего.
- Ссылки, которые несут лимит в себе (`installid`). Считайте [устройства](devices.md) в своей панели.
