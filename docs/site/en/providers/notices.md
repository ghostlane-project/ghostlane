# Notes, the end date and a closed list

What you can tell a customer under the list, how to say that it has ended and how to remind them to renew.

## Notices, the block and reminders

A note. `announce` is at most 200 characters, plain or `base64:`. It stands under the list on Android and computers, and is hidden while the list is folded. `0` takes it down. A note that stops being sent stays.

The block. `sub-info-text` puts a coloured block under the list, at most 200 characters, shown as plain text. A button needs both `sub-info-button-text` (at most 25 characters) and `sub-info-button-link`, an `https://` address with no user name in it; it opens in the browser. The text, the colour and the button are one thing: each answer with `sub-info-text` replaces all of them. `0` or an empty value takes the block down. Like the note, it is hidden while the list is folded.

The end of the list. With `sub-expire: true` the app takes the end date from `subscription-userinfo`. In the last three days, and after the end, the block says so in the app's own words, in place of yours. `sub-expire-button-link`, sent in the same answer, adds **Renew**. On iPhone these words stand under the list too, without the button, and they are all that shows of the block there.

A reminder on a phone. With `notification-subs-expire: true` the app posts a notice in each of the last three days, once a day, if the customer allows notifications. There is none on a television or a computer.

- Android: while the app is open or connected, and with a list fetched within the last day.
- iPhone: at 11 in the morning, when the app is closed or in the background. The date is the one the app read last, so the notice asks the customer to open the app and check it. The app asks once: when it is connected and holds a list with this header and a date still ahead, it says what the notices are for, and iOS asks for permission.

## A list that is closed

When a list serves nobody, say why with one header, on any status:

| Header and value | What the customer reads |
| --- | --- |
| `sub-closed: ended` | This list has ended. Ask your provider. |
| `sub-closed: traffic` | This list's traffic is used up. Ask your provider. |
| `sub-closed: paused` | Your provider has paused this list. With `sub-closed-until` (Unix time in seconds) the date is added. |
| `sub-closed: suspended`, or any other word | Your provider has closed access to this list. Ask your provider. |
| `sub-closed: 0` | The same as no header. |

The list stays in the app under its name, with no servers. On Android and computers your `announce` stands in place of these words. `support-url` gives the customer the way to you. The first answer with servers and without the header opens the list again; the customer may have to choose a server anew.

It takes the servers out of the app and does not end a connection that is already running. To cut a customer off, close their key on your servers as well.

The command-line client shows your `announce`, or the same words as above without the date.

A panel that knows no such header is understood by its numbers. When `subscription-userinfo` says that the time or the traffic has run out, and every link in the body goes to `0.0.0.0` or an address of `192.0.2.0/24`, the list is closed as `ended` or `traffic`, and the names of the links stand for your `announce`. Remnawave answers so.

In any other list do not write the reason as the name of a server: the app would offer to connect to it.

## A list that is not ready yet

A `503` with `Retry-After: <seconds>` is asked again after that time, also when the list is first added, as long as the waits come to 30 seconds at most. The command-line client does not wait.
