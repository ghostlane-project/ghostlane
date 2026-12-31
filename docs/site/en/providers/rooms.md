# olcRTC rooms

A server whose traffic rides inside a video call: the line that puts it into your list, and what the app does with it.

The server side is [olcRTC](https://github.com/ghostlane-project/olcrtc), which you run yourself. Keep it at 0.22.0 or newer: each connection then has keys of its own, and whoever learns the room's key later cannot read what was recorded before.

## The line

```text
olcrtc://<carrier>?<transport>@<room>#<key>$<name>
```

| Part | What to write |
| --- | --- |
| `<carrier>` | The meeting service, from the table below. |
| `<transport>` | How traffic rides inside the call, from the same table. |
| `<room>` | The room, in the form the table gives. |
| `<key>` | The key of your olcRTC server: 64 hex characters. Give each server a key of its own. |
| `<name>` | The server's name, as plain text with spaces and flags as they are: `%20` stays `%20`. Without it the room is the name. |

| Service | `<carrier>` | `<transport>` | `<room>` |
| --- | --- | --- | --- |
| Jitsi | `jitsi` | `datachannel` | `https://meet.example.com/room` |
| Sber SaluteJazz | `salutejazz` or `jazz` | `datachannel` | `<room id>:<password>` |
| VK Calls | `vkcalls` or `vk` | `vp8channel` | the call's join link, `https://vk.ru/call/join/<id>` |
| MTS Link | `mtslink` or `mts` | `vp8channel` | the meeting's link, `https://my.mts-link.ru/j/<owner>/<event>` |
| DION | `dion` | `vp8channel` | `https://dion.vc/event/<slug>`, or the slug alone |
| Kontur Talk | `ktalk` | `datachannel` | `<space>.ktalk.ru/<room>`, with or without `https://` |
| VK Teams | `vkteams` or `myteam` | `vp8channel` | `https://calls.myteam.mail.ru/join/<hash>`, or the hash alone |
| Bitrix24 | `bitrix24` | `datachannel` | `<portal>.bitrix24.ru/<alias>`, or the conference's link |
| Yandex Telemost | `telemost` or `yandex` | `vp8channel` | the meeting's link, `https://telemost.yandex.ru/j/<number>`, or the number alone |

- Take the transport from the table. With another one the card says so, and the app does not connect.
- A Telemost room needs an olcRTC server newer than 0.22.1: the service drops most of what an older one sends. Ghostlane joins these rooms from 1.0.566 on.
- WB Stream rooms (`wbstream`) are read from a list but not joined. The `seichannel` transport is not joined either. A service the app does not know is listed, and says so at connect.
- A service can stop letting guests in ([Protocols](../guide/protocols.md#olcrtc-and-the-meeting-services)).
- `vp8channel` may carry the frame rate and how many frames go at once: `vp8channel<vp8-fps=30&vp8-batch=8>`. Without them it is 60 and 64, and there is seldom a reason to write them. The command-line client reads past them.

## The server's own key

Everyone who holds the room's key could answer in the room like a server. A server with olcRTC 0.22.0 or newer can prove that it is yours, and the link says whom to expect:

```text
olcrtc://ktalk?datachannel@acme.ktalk.ru/first#<key>%server-key=<server key>$DE · olcRTC
```

1. In the server's configuration set `crypto.identity_file` to a file name. The server makes the file on its first start.
2. Run `olcrtc -server-key server.yaml`. It prints the server's key, 64 hex characters.
3. Write it into the link behind the room's key, as above. Rooms in `##rooms:` take the key of their line.

The app and the command-line client then connect to that server only, and say so when another one answers. Keep a copy of the file: with a new one the server has another key, and the link has to change. Ghostlane before 1.0.564 reads past the server's key.

## Spare rooms, a name and a picture

Right under an `olcrtc://` line you can add lines that begin with `##`. They belong to that line:

```text
olcrtc://ktalk?datachannel@acme.ktalk.ru/first#<key>$DE · olcRTC
##rooms: acme.ktalk.ru/second, acme.ktalk.ru/third
##name: DE · olcRTC
##icon: 🇩🇪
```

| Line | What it does |
| --- | --- |
| `##rooms:` | Spare rooms, separated by commas or spaces, all on this one line. They must be on the same service, with the same key and transport. The app moves to one when the room in use stops working. |
| `##name:` | The server's name, instead of the one after `$`. |
| `##icon:` | A picture beside the name, when the name has none. |

Other `##` lines have no effect. Spare rooms work in the app on Android, iPhone, iPad and computers. The command-line client does not use them and reads past the `##` lines.

## What the app does with your rooms

- **Rooms come first.** The app lists them above your other servers, wherever they stand in the list, and a new customer starts on the first of them. Put your best room first. When a customer connects a room, Smart connect does not check or try your other servers.
- **New rooms arrive without a reconnect.** While a customer is connected to a room on Android, iPhone or iPad, the app asks your list again right after it connects and then every 5 minutes, whatever `profile-update-interval` says. After a failure it asks again in 30 seconds. A room you add under the same key takes effect at once. Leave space for these requests in your rate limit. On a computer the session keeps the rooms it started with.
- **One key, one server.** On Android, iPhone and iPad all lines with the same key on the same service are rooms of one server, and a session can move between them. Two servers with one key would be mixed up.
- **Free seats are not counted for your own rooms.** The number of seats, and **ROOM IS FULL**, are known only for the rooms of the project's own servers. While the list is open the app asks about every room, by a one-way handle of its key ([Privacy](../../../privacy.md)); for yours there is no answer, and nothing is shown.
- **The server learns the device.** When a session starts, the app tells your olcRTC server the same identifier it sends with the list in `x-hwid` ([Devices](devices.md)).
