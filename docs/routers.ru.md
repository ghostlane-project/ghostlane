# Ghostlane на роутере

На роутере Ghostlane работает для всего дома, в том числе для устройств, на
которых приложение запустить нельзя.

| Ваш роутер | Что делать |
|---|---|
| Keenetic или ASUS с прошивкой Merlin | Установите [пакет Entware](#keenetic-с-entware) и направьте на него XKeen |
| OpenWrt | Установите [пакет OpenWrt](#openwrt) и направьте на него [Podkop](#openwrt-с-podkop) |
| MikroTik с RouterOS 7 | Запустите [контейнер](#mikrotik-контейнер-в-routeros-7) |
| Любой роутер, если достаточно одного сервера | [Скопируйте этот сервер из приложения](#скопировать-один-сервер-из-приложения). Ghostlane на роутере не нужен |

Пакет для роутера содержит Ghostlane без экрана (`ghostlane`, та же программа,
что и [CLI для Linux](cli.ru.md)) и его движок (`ghostlane-engine`, с комнатами
olcRTC). Он хранит вашу подписку, её линии и комнаты, при сбое сам переходит с
одной из них на другую и открывает один локальный порт прокси: SOCKS5 и HTTP на
`127.0.0.1:1080`.

Сам он трафик роутера не маршрутизирует. Это делают средства самого роутера, и
делают уже хорошо: XKeen на Keenetic, Podkop на OpenWrt, собственное
перенаправление файрвола на MikroTik. Вы направляете их на порт Ghostlane, а
они решают, какие сайты и устройства идут через него.

Пакеты лежат на [странице релизов](https://github.com/ghostlane-project/ghostlane/releases):

| Файл | Для чего |
|---|---|
| `ghostlane-cli-<version>-router-mipsel.ipk` | Entware на роутерах mipsel (Keenetic, большинство устройств на MT7621): `mipsel-3.4` в Entware |
| `ghostlane-cli-<version>-router-aarch64.ipk` | Entware на роутерах ARM64: `aarch64-3.10` в Entware |
| `ghostlane_<version>_<openwrt-arch>.ipk` | OpenWrt 24.10 и старше (opkg), со службой procd: [OpenWrt](#openwrt) |
| `ghostlane_<version>_<openwrt-arch>.apk` | OpenWrt 25.12 и снапшоты (apk), то же самое |
| `ghostlane-cli-<version>-router-<arch>.tar.gz` | две программы, init-скрипт и конфиг, для любой другой прошивки |
| `ghostlane-cli-<version>-router-<arch>-engine.upx` | тот же движок, упакованный UPX, для роутера, которому не хватает встроенной памяти |
| `ghostlane-cli-<version>-router-<arch>-SHA256SUMS` (`.sig`) | контрольные суммы, подписанные ключом релизов CLI |

Как узнать архитектуру: `opkg print-architecture` в Entware или `uname -m`
(`mips` на little-endian Keenetic с MT7621 означает mipsel; `aarch64` означает
aarch64). Роутеры MIPS с порядком big-endian не поддерживаются.

Что нужно: около 19 МБ места для двух программ (около 6 МБ с движком UPX) и
примерно от 20 до 30 МБ оперативной памяти, пока линия занята. Роутер со 128 МБ
оперативной памяти справляется. На роутере с 64 МБ программа делит память с
его собственной работой. Движок UPX при каждом запуске распаковывается в
оперативную память, это ещё около 10 МБ.

## Keenetic с Entware

Нужны Entware на USB-накопителе или во встроенной памяти, настроенный по
инструкции самого Keenetic, и SSH в Entware (по умолчанию порт 222).

```sh
opkg update
opkg install /tmp/ghostlane-cli-<version>-router-mipsel.ipk   # скопирован туда через scp, или:
# opkg install https://github.com/ghostlane-project/ghostlane/releases/download/v<version>/ghostlane-cli-<version>-router-mipsel.ipk

ghostlane add -                    # спрашивает ссылку, которую дал ваш провайдер, и не показывает её
ghostlane list                     # линии и комнаты в ней
ghostlane connect DE               # страна, название или номер из списка
ghostlane status                   # подключённая линия и адрес прокси
```

Или наберите просто `ghostlane`: меню с пронумерованными строками спросит
ссылку и сервер и подключится.

Пакет устанавливает `/opt/bin/ghostlane` и `/opt/bin/ghostlane-engine` (а в
релизе, где есть программа внешнего модуля, ещё и `/opt/bin/ghostlane-ext`, см.
[CLI](cli.ru.md)), службу `/opt/etc/init.d/S99ghostlane` (Entware запускает её
вместе с роутером) и её настройки, `/opt/etc/ghostlane/ghostlane.conf`. Выбор
сохраняется: после перезагрузки Ghostlane снова подключает ту же линию. Журнал
находится в `/opt/var/log/ghostlane.log`.

```sh
/opt/etc/init.d/S99ghostlane status     # а также start, stop, restart
```

Настройки (`/opt/etc/ghostlane/ghostlane.conf`, при обновлении ваши правки
сохраняются):

- `GHOSTLANE_PROXY_LISTEN`, `GHOSTLANE_PROXY_PORT`: где слушает прокси,
  `127.0.0.1` и `1080`. XKeen и Podkop работают на самом роутере, поэтому для
  них подходит loopback. Чтобы устройства локальной сети пользовались прокси
  напрямую, задайте адрес роутера в локальной сети (например `192.168.1.1`, но
  никогда не `0.0.0.0`), а также `GHOSTLANE_PROXY_USER` и
  `GHOSTLANE_PROXY_PASS`: без них Ghostlane не открывает прокси, доступный из
  сети.
- `GHOSTLANE_SUBSCRIPTION`, `GHOSTLANE_CONNECT`: список и выбор для подключения
  при запуске, вместо ручных `ghostlane add` и `ghostlane connect`.

После изменения перезапустите службу.

Для роутеров ASUS с прошивкой Merlin и Entware подходит тот же пакет, и
устанавливается он так же.

### Вместе с XKeen

XKeen запускает Xray на роутере и маршрутизирует по своим правилам. Добавьте
Ghostlane как исходящее подключение (outbound) в файл исходящих подключений
XKeen (`/opt/etc/xray/configs/04_outbounds.json`):

```json
{
  "tag": "ghostlane",
  "protocol": "socks",
  "settings": {
    "servers": [{ "address": "127.0.0.1", "port": 1080 }]
  }
}
```

Затем в правилах маршрутизации XKeen (`05_routing.json`) отправьте на тег
`ghostlane` то, что должно идти через Ghostlane, например:

```json
{ "type": "field", "domain": ["geosite:youtube"], "outboundTag": "ghostlane" }
```

и перезапустите XKeen (`xkeen -restart`). Свои исходящие подключения XKeen
сохраняет: Ghostlane добавляется к ним ещё одним, и именно он несёт комнаты.

## OpenWrt

Для OpenWrt есть родные пакеты: `.ipk` для opkg (OpenWrt 24.10 и старше) и
`.apk` для apk (OpenWrt 25.12 и снапшоты). Они устанавливают две программы в
`/usr/bin`, службу procd `/etc/init.d/ghostlane`, которая запускается вместе с
роутером и перезапускается, если завершится, и настройки в
`/etc/ghostlane/ghostlane.conf`.

Эти пакеты проверены в эмулированной корневой файловой системе OpenWrt (при
выпуске релиза каждый файл устанавливается в собственную корневую файловую
систему OpenWrt под qemu-user, программа запускается из `/usr/bin`, а пакет
удаляется). На физическом роутере они ещё не проверены. Считайте первую
установку пробной и расскажите нам, как поведёт себя ваш роутер.

### Какой файл брать

OpenWrt устанавливает пакет, только если его архитектура входит в число
архитектур роутера. Узнайте свою:

```sh
opkg print-architecture      # OpenWrt 24.10 и старше: имя, отличное от `all` и `noarch`
cat /etc/apk/arch            # OpenWrt 25.12 и снапшоты
```

Возьмите файл с этим именем в названии. Программы во всех файлах одного
семейства процессоров одинаковы, различается только имя.

| Роутер сообщает | Процессор | Типичные роутеры |
|---|---|---|
| `mipsel_24kc` | MIPS little-endian | роутеры на MT7621 и MT7628/MT7688 (большинство недорогих) |
| `mipsel_74kc` | MIPS little-endian | некоторые устройства на Broadcom и Ralink |
| `aarch64_cortex-a53` | ARM64 | роутеры на MediaTek Filogic и MT7622, роутеры на Qualcomm IPQ807x, Raspberry Pi 3 |
| `aarch64_cortex-a72` | ARM64 | mvebu (Armada 8040), Raspberry Pi 4 |
| `aarch64_cortex-a76` | ARM64 | Raspberry Pi 5 |
| `aarch64_generic` | ARM64 | платы на Rockchip (RK33xx, RK35xx) и другие универсальные платы ARM64 |

Для любого другого имени (`mips_24kc`, `arm_cortex-a7_neon-vfpv4`, `x86_64`, а
также `mipsel_mips32`) пакета нет. MIPS с порядком big-endian и 32-битный ARM
не поддерживаются. На `mipsel_mips32`, старом процессоре Broadcom, наша сборка
не работает.

### Установка

Скопируйте файл на роутер (`scp` в `/tmp`) или скачайте его прямо там, затем:

```sh
opkg install /tmp/ghostlane_<version>_<openwrt-arch>.ipk              # 24.10 и старше
apk add --allow-untrusted /tmp/ghostlane_<version>_<openwrt-arch>.apk # 25.12 и снапшоты
```

Файл `.apk` не подписан ключом OpenWrt, поэтому apk нужен параметр
`--allow-untrusted`. Контрольные суммы есть в файле `SHA256SUMS` релиза
(подписанном): сверьте их перед установкой.

Установка включает автозапуск службы и запускает её. Затем:

```sh
ghostlane add -                    # спрашивает ссылку, которую дал ваш провайдер, и не показывает её
ghostlane list
ghostlane connect DE
ghostlane status
```

### Запуск и остановка

```sh
/etc/init.d/ghostlane start      # а также stop, restart, status, enable, disable
/etc/init.d/ghostlane reload     # перезапускает службу, только если файл конфигурации изменился
logread -e ghostlane             # журналом служит системный журнал
```

Служба запускается вместе с роутером (`enable` выполняется при установке,
`disable` отключает автозапуск). Выбор сохраняется: после перезагрузки
Ghostlane снова подключает ту же линию.

### Настройки

`/etc/ghostlane/ghostlane.conf`, настройки те же, что и в Entware:
`GHOSTLANE_PROXY_LISTEN`, `GHOSTLANE_PROXY_PORT` (прокси, `127.0.0.1:1080`),
`GHOSTLANE_PROXY_USER` и `GHOSTLANE_PROXY_PASS` (нужны, когда прокси слушает на
адресе локальной сети, но никогда не на `0.0.0.0`), `GHOSTLANE_SUBSCRIPTION` и
`GHOSTLANE_CONNECT`. При обновлении ваши правки сохраняются. После изменения
выполните `/etc/init.d/ghostlane reload`.

### Как направить на него устройства

Ghostlane предоставляет прокси, а маршрутизацией не занимается. На роутере
Podkop или другой инструмент, принимающий исходящее подключение SOCKS5,
отправляет выбранный вами трафик на `127.0.0.1:1080`: см.
[OpenWrt с Podkop](#openwrt-с-podkop). Устройство локальной сети может
пользоваться прокси напрямую, когда вы зададите в конфиге адрес роутера в
локальной сети, имя пользователя и пароль: в настройках прокси на устройстве
укажите SOCKS5 или HTTP по адресу `<адрес роутера>:1080`.

### Удаление

```sh
opkg remove ghostlane      # или: apk del ghostlane
```

Служба останавливается, её автозапуск отключается, программы удаляются. opkg
сохраняет `/etc/ghostlane/ghostlane.conf`, если вы его меняли. Состояние (ваши
списки и выбор) остаётся в `/etc/ghostlane`: чтобы забыть их, удалите этот
каталог.

### Место и оперативная память

Пакет занимает около 10 МБ при скачивании. После установки две программы
занимают около 21 МБ на роутере MIPS и 19 МБ на роутере ARM64 (замерено в
корневой файловой системе OpenWrt при выпуске релиза; сводка задания релиза
выводит обе цифры для каждого файла). Это не помещается во встроенную память
маленького роутера объёмом от 8 до 16 МБ: используйте роутер с 32 МБ и больше
или extroot (overlay на USB-накопителе). Движок, упакованный UPX (около 6 МБ на
две программы) лежит отдельным файлом (`-engine.upx` в таблице выше) для ручной
установки из `.tar.gz`: в эти пакеты он не входит. Во время работы Ghostlane
занимает примерно от 20 до 30 МБ оперативной памяти, пока линия занята: на
128 МБ это нормально, на 64 МБ тесно.

## OpenWrt с Podkop

Podkop направляет выбранные домены и подсети через прокси с помощью sing-box.
Сначала установите Ghostlane из пакетов выше. Если это невозможно (прошивка не
является собственной прошивкой OpenWrt или для имени архитектуры нет пакета),
распакуйте архив для своей архитектуры и запустите Ghostlane вручную:

```sh
mkdir -p /usr/libexec/ghostlane
tar -C /usr/libexec/ghostlane -xzf ghostlane-cli-<version>-router-mipsel.tar.gz
ln -s /usr/libexec/ghostlane/ghostlane /usr/bin/ghostlane
/usr/libexec/ghostlane/ghostlane run >> /tmp/ghostlane.log 2>&1 &   # или строка в /etc/rc.local
ghostlane add 'https://…/sub/…'
ghostlane connect DE
```

В OpenWrt профиль для роутера хранит состояние в `/etc/ghostlane`, а сокет в
`/var/run/ghostlane.sock`, поэтому настройки не нужны. Затем направьте Podkop
на порт: в LuCI откройте Services, Podkop, в секции выберите тип подключения
`Proxy` с конфигурацией исходящего подключения, а в качестве исходящего
подключения укажите порт SOCKS Ghostlane:

```json
{ "type": "socks", "server": "127.0.0.1", "server_port": 1080 }
```

После этого списки доменов и подсетей Podkop идут через Ghostlane, а всё
остальное остаётся напрямую.

## MikroTik (контейнер в RouterOS 7)

RouterOS 7 умеет запускать контейнеры, и CLI Ghostlane опубликован в виде
контейнера: `ghcr.io/ghostlane-project/ghostlane-cli` (amd64, arm64 и arm/v7,
тот же образ, что и для [Docker](cli.ru.md#контейнеры)). Контейнер запускает
Ghostlane в режиме прокси. Затем RouterOS сам направляет выбранные вами
устройства в его порт SOCKS5 с помощью своего перенаправления `socksify`,
поэтому ни одному устройству не нужны настройки прокси.

Это проверено на RouterOS 7.25.2, CHR (виртуальный роутер x86_64, бесплатная
лицензия) под QEMU, с линией до локального тестового сервера. На физическом
MikroTik и на ARM проверки ещё не было: образ для arm64 и arm/v7 взят из той же
сборки, но считайте первую установку на устройстве пробной и расскажите нам,
как поведёт себя ваш роутер. Каждая команда ниже выполнялась на этом роутере.
Диск там называется `pcie1`, на роутере с USB-накопителем это `usb1` или
`disk1` (имя покажет `/disk/print`).

### Какой MikroTik подойдёт

- Для контейнеров нужен пакет `container`, а он есть только для **arm, arm64 и
  x86**. `/system/resource/print` показывает `architecture-name`. Роутеры, где
  указано `mipsbe`, `mmips`, `smips`, `ppc` или `tile` (маленькие и старые,
  например hAP lite, hEX и hEX S), не могут запускать контейнеры вообще, ни с
  каким образом.
- MikroTik сообщает, что hEX Refresh (EN7562CT) запускает только 32-битные
  образы ARM v5, а наш образ другой (ему нужен v7): этот роутер для него не
  подходит.
- Нужен диск. Образ при скачивании занимает 49 МБ, а на диске после распаковки
  47 МиБ, поэтому встроенная память роутера (от 16 до 128 МБ у большинства
  моделей) для него не место: используйте USB-накопитель или диск NVMe/SATA.
  MikroTik рекомендует внешний диск со скоростью около 100 МБ/с.
- Оперативная память: при запуске вручную RouterOS показывал для контейнера от
  3 до 4 МиБ, а после перезагрузки роутера, во время шести скачиваний, 35 МиБ. Бесплатная
  лицензия CHR ограничивает каждый интерфейс скоростью 1 Мбит/с, поэтому линию
  на полной скорости не измеряли: рассчитывайте на большее. Сам RouterOS
  занимает часть оперативной памяти роутера, и эта часть зависит от модели:
  перед началом посмотрите `free-memory` в `/system/resource/print`. Для
  контейнеров обычно называют роутеры arm64 (hAP ax2 и ax3, RB5009, CCR2004) и
  arm (hAP ac2 и ac3). Этот список составлен пользователями MikroTik, а не по
  нашей проверке: решает ваш собственный `architecture-name`.
- RouterOS 7. Перенаправление, которое используется ниже (`socksify`), есть в
  RouterOS начиная с 7.20.

### Включить контейнеры (один раз)

Пакет `container` дополнительный: скачайте `container-<version>.npk` для своей
архитектуры и версии со страницы загрузок MikroTik, скопируйте его на роутер
(WinBox Files или `scp`) и перезагрузите. Роутер установит его при загрузке.

```routeros
/system/reboot
/system/package/print       # container есть в списке
```

Затем включите контейнеры в режиме устройства (device mode). Это защита от
того, чтобы кто-то включил их из сети: RouterOS требует физического действия.

```routeros
/system/device-mode/update container=yes
```

Команда выводит обратный отсчёт (`turn off power in 3m36s`). За это время
отключите питание роутера и включите снова (на CHR: остановите виртуальную
машину и запустите её снова). На странице MikroTik сказано, что на роутере с
кнопкой reset подходит и она. Здесь проверяли только CHR. После запуска:

```routeros
/system/device-mode/print     # container: yes
/disk/format pcie1 file-system=ext4 label=data
```

(В 7.25.2 команда пишется так: `/disk/format`. Если ваш RouterOS её не знает,
отформатируйте диск в WinBox, в разделе Disks.)

### Сеть для контейнера

Пара виртуальных интерфейсов ethernet подключает контейнер к отдельному мосту,
а роутер применяет masquerade к исходящему из него трафику:

```routeros
/interface/veth/add name=veth1 address=172.17.0.2/24 gateway=172.17.0.1
/interface/bridge/add name=containers
/ip/address/add address=172.17.0.1/24 interface=containers
/interface/bridge/port/add bridge=containers interface=veth1
/ip/firewall/nat/add chain=srcnat action=masquerade src-address=172.17.0.0/24 comment=containers
```

Чтобы скачать образ, роутеру нужен свой DNS-сервер:
`/ip/dns/set servers=1.1.1.1`. Без него загрузка завершается ошибкой
`check registry failed: resolving error`.

### Установка: образ из ghcr

Образ скачивается без учётной записи.

```routeros
/container/config/set registry-url=https://ghcr.io tmpdir=pcie1/pull
/container/envs/add list=gl key=GHOSTLANE_PROXY_LISTEN value=0.0.0.0
/container/envs/add list=gl key=GHOSTLANE_PROXY_USER value=lan
/container/envs/add list=gl key=GHOSTLANE_PROXY_PASS value=<ваш собственный пароль>
/container/envs/add list=gl key=GHOSTLANE_SUBSCRIPTION value=<URL подписки>
/container/mounts/add list=gl src=/pcie1/gl-data dst=/data
/container/add remote-image=ghostlane-project/ghostlane-cli:<version> interface=veth1 root-dir=pcie1/gl name=ghostlane logging=yes start-on-boot=yes envlist=gl mountlists=gl cmd="run --connect DE --mode proxy"
/container/print              # дождитесь S (stopped): образ скачан
/container/start ghostlane
```

После двоеточия стоит версия: берите самый новый релиз. `cmd` заменяет `run` из
образа: аргументы те же, что в разделе [Контейнеры](cli.ru.md#контейнеры), `--connect`
принимает страну, название или номер. Прокси слушает на всех адресах
контейнера, а Ghostlane разрешает это только с именем пользователя и паролем:
это три переменные выше. Состояние (ваш список, выбор, идентификатор
устройства) лежит в подключённом каталоге: оно сохраняется, когда вы
удаляете контейнер и добавляете его снова.

Заключите URL подписки в кавычки.

### Установка: из файла

Если роутер не может обратиться к ghcr, скачайте образ на компьютере, который
может (Docker или Podman), сохраните вариант для платформы вашего роутера и
скопируйте файл на диск роутера (`scp` или WinBox Files):

```sh
docker pull --platform linux/arm64 ghcr.io/ghostlane-project/ghostlane-cli:<version>   # linux/amd64, linux/arm/v7
docker save ghcr.io/ghostlane-project/ghostlane-cli:<version> -o ghostlane-cli.tar
```

Файл занимает около 43 МБ для arm64 и arm/v7 и 50 МБ для amd64. Затем вместо
`remote-image=` из шага выше (переменные, подключённый каталог и сеть те же):

```routeros
/container/add file=pcie1/ghostlane-cli.tar interface=veth1 root-dir=pcie1/gl name=ghostlane logging=yes start-on-boot=yes envlist=gl mountlists=gl cmd="run --connect DE --mode proxy"
/container/print
/container/start ghostlane
```

CHR (amd64) принял файл и запустил его. Файлы для arm64 и arm/v7 сохраняли так
же, но не запускали.

### Журнал и состояние

Образ distroless: в нём нет оболочки, и `/container/shell ghostlane` отвечает
`no shell found`. Увидеть, что делает Ghostlane, можно двумя способами:

```routeros
/log/print where topics~"container"                        # logging=yes отправляет вывод в журнал роутера
/container/shell ghostlane cmd="/usr/bin/ghostlane status" no-sh timeout=15
/container/shell ghostlane cmd="/usr/bin/ghostlane list" no-sh timeout=15
```

Когда линия подключена, в журнале появляется `up: DE test (vless)`. `status`
показывает то же, что `ghostlane status` в любом другом месте: линию, выбор,
адрес прокси. Запуск может начаться с `list ... fetch: io: Host is
unreachable`, пока поднимается veth. Следующая попытка проходит.

### Направить в него трафик устройства

**Устройство с настройкой прокси.** Порт контейнера находится на адресе
контейнера (172.17.0.2), который из локальной сети не виден. Опубликуйте его на
адресе роутера в локальной сети (здесь 192.168.88.1):

```routeros
/ip/firewall/nat/add chain=dstnat action=dst-nat dst-address=192.168.88.1 dst-port=1080 protocol=tcp to-addresses=172.17.0.2 to-ports=1080 comment=ghostlane-proxy
```

После этого на устройстве можно указать прокси SOCKS5 или HTTP по адресу
`192.168.88.1:1080` с именем пользователя и паролем из переменных
(`curl -x socks5h://lan:<password>@192.168.88.1:1080 …` и
`curl -x http://lan:<password>@192.168.88.1:1080 …` оба прошли через линию; без
пароля прокси отказывает).

**Устройство без настроек: `socksify` роутера.** RouterOS 7.20 и новее умеет
перенаправлять TCP-соединения выбранных устройств на сервер SOCKS5 без всяких
настроек на устройстве:

```routeros
/ip/socksify/add name=gl socks5-server=172.17.0.2 socks5-port=1080 connection-timeout=10 disabled=no
/ip/socksify/set 0 socks5-user=lan socks5-password=<пароль из переменных>
/ip/socksify/disable 0
/ip/socksify/enable 0
/ip/firewall/filter/add chain=input action=accept protocol=tcp dst-port=952 src-address=192.168.88.0/24 comment=socksify
/ip/firewall/nat/add chain=dstnat action=socksify socksify-service=gl protocol=tcp dst-port=80,443 dst-address-type=!local src-address=192.168.88.10 comment=socksify-lan
```

Теперь устройство `192.168.88.10` обращается к портам 80 и 443 в интернете
через линию, хотя на нём ничего не настроено (соединение этого устройства с
тестовым адресом вышло с сервера линии). Замечания:

- Имя пользователя и пароль нужны, потому что без них Ghostlane не открывает
  прокси на адресе, отличном от loopback. В RouterOS 7.25.2 у `/ip/socksify`
  есть `socks5-user` и `socks5-password`, но на странице MikroTik об этой
  команде они не названы. Запись меняется только после `disable` и `enable` (в
  `set`, `disable` и `enable` передаётся номер, а не имя).
- Правило `input` нужно, если ваша цепочка `input` отбрасывает всё чужое:
  перенаправленные соединения приходят на порт 952 роутера. Без него, при
  отбрасывающем правиле после, соединения устройства завершались по таймауту.
  Поставьте его перед отбрасывающим правилом.
- Только TCP. DNS устройства (UDP) и весь трафик по UDP идут собственным путём
  роутера, не через линию. Линия видит адреса, а не имена: устройство сначала
  само их разрешает. Это касается и HTTP/3: там, где сайт его предлагает,
  браузер сначала пробует UDP 443, и эти пакеты не идут по линии. Когда UDP 443
  не отвечает, браузер переходит на TCP, поэтому если отбрасывать UDP 443 от
  этих устройств в цепочке `forward` роутера, их просмотр сайтов останется на
  линии (само это правило в этой проверке не запускали).
- Соединения с частными адресами (192.168.x.x, 10.x.x.x…) не переносятся: роутер
  пишет в журнал `cannot socksify LAN destination` (чтобы увидеть это, добавьте
  `/system/logging/add topics=socksify action=memory`), и соединение
  закрывается.
- Перенаправление не ждёт контейнер: если контейнер остановлен, соединения
  устройства на эти порты зависают и обрываются. Собственным путём роутера они
  не уходят.
- Устройства отбираются по `src-address`. Проверено одно устройство.

### Обновление

У каждого нового релиза свой тег. Контейнер, его переменные и состояние остаются:

```routeros
/container/stop ghostlane
/container/set ghostlane remote-image=ghostlane-project/ghostlane-cli:<version>
/container/repull ghostlane
/container/start ghostlane
/container/shell ghostlane cmd="/usr/bin/ghostlane version" no-sh timeout=15
```

При переходе с 1.0.472 на 1.0.503 список и выбор сохранились, и линия
поднялась снова. Контейнер, созданный из файла, удалите и добавьте заново с
новым файлом.

### Что не работает

- **Ghostlane как шлюз роутера** (`--mode tun`, таблица маршрутизации с
  контейнером в качестве следующего узла). Контейнер принимает пересылаемые
  пакеты, но сразу отправляет их обратно, мимо туннеля: они зацикливаются между
  роутером и контейнером, пока не погибнут. Не используйте этот режим,
  пользуйтесь `socksify`.
- **UDP, DNS и IPv6** устройств через линию (см. `socksify` выше).
- **Роутеры без arm, arm64 или x86** (см. выше) и роутеры, у которых нет другого
  хранилища, кроме встроенной памяти.
- Оболочка в контейнере.

## Скопировать один сервер из приложения

Приложение, кроме версии для iPhone, может передать сервер в XKeen или Podkop,
и тогда они подключаются к нему сами. Ghostlane на роутере не нужен, но и
перехода между серверами нет. Комнаты и серверы за ретранслятором не
предлагаются: для них нужен Ghostlane.

1. В приложении откройте **Настройки**, затем **Мои списки серверов**.
2. Нажмите **Роутер** у нужного списка.
3. Под сервером нажмите **Ссылка**, **sing-box** или **Xray**. Текст будет
   скопирован.
4. Вставьте его в инструмент на своём роутере.

| Кнопка | Для чего |
|---|---|
| **Ссылка** | Режим ссылки в Podkop. |
| **sing-box** | Режим исходящего подключения в Podkop (исходящее подключение sing-box). |
| **Xray** | XKeen на Keenetic (исходящее подключение Xray, `"tag": "proxy"`). |

Кнопки нет там, где эта программа не может работать с сервером:

- у сервера TUIC, AnyTLS, WireGuard, AmneziaWG или MASQUE есть только кнопка
  **Ссылка**;
- нет кнопки **sing-box** для XHTTP, для шифрования VLESS, для линии с
  маскировкой под обычный HTTP и для сертификата, который закреплён или назван в
  ссылке (`pcs`, `vcn`);
- нет кнопки **Xray** для HTTP/2 и для сервера Hysteria2, который пропускает
  проверку сертификата и не имеет закреплённого отпечатка (pin).

Если серверу нужна более новая программа, кнопка называет её, например
`Xray 26.3+` или `sing-box 1.14+`. Разрезание первого пакета (`fragment` в
ссылке) передаётся только в форме для Xray: у sing-box для этого свои настройки.

У комнат olcRTC и линий через ретранслятор нет формы для роутера: для них нужен
Ghostlane. У списка, который скрывает свои настройки, и у зашифрованного списка
нет кнопки **Роутер**. Вы копируете ключ сервера: не передавайте его никуда,
кроме своего роутера.

## Без XKeen и Podkop

Портом может пользоваться любая программа, которая умеет работать с прокси
SOCKS5 или HTTP: на самом роутере или, если заданы адрес в локальной сети, имя
пользователя и пароль, из локальной сети.

## Чего пока нет

- страницы LuCI и настроек UCI для OpenWrt;
- пакетов OpenWrt в фиде (`opkg update` и `apk update` пока не находят
  Ghostlane: устанавливайте файл);
- для MikroTik: пакета для RouterOS (на него ставится только контейнер),
  контейнера в роли шлюза, проверки на физическом роутере;
- роутеров MIPS с порядком big-endian и 32-битных ARM.
