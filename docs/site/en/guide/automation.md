# Widgets, shortcuts and automation

Switch the VPN without opening the app, and see its state: from the notification, a tile, Control Centre, the tray, Shortcuts, Siri or Tasker.

## Notification, tile, tray and menu bar

Android shows a notification with a **Stop** button while connected (not on TV):

| It says | Meaning |
| --- | --- |
| Connecting..., Checking the connection… | Wait |
| Connected to …, VPN connected, Proxy connected | The VPN is on |
| Reconnecting... | The app is restoring the connection |
| Reconnecting. Apps on the VPN wait. Press Stop to use them without it. | They have no network meanwhile. **Stop** releases them |
| Waiting for network... | The phone is offline |
| Looking for a working route… | It is trying other ways through |
| Connected. The new app list could not be applied; the VPN keeps the previous one. | Check Split tunneling |
| Could not connect. Open Ghostlane., Could not use your app list. Open Ghostlane. | Open the app to see why |
| Add a server first, Pick a server | Open the app and do so |

Android phones can also warn you, in the last three days, that a list is about to end, if its provider asks for it.

- Android tile: open Quick Settings, press the edit button, add **Ghostlane**. Until you have allowed the VPN, it opens the app.
- iPhone and iPad, iOS 18 and newer: add the **Ghostlane** switch to Control Centre, the Lock Screen or the Action button. On a locked iPhone you unlock it to turn the VPN off.
- Computers: the tray or menu bar icon offers the state, **Open**, **Connect** or **Disconnect**, **Settings** and **Quit**. Closing the window keeps Ghostlane running there. Where there is no tray, closing while connected asks **Disconnect and quit** or **Keep running**, and **Quit** is in Settings. Windows and Linux notify you if the VPN drops while the window is hidden.

## iPhone: Shortcuts and Siri

On iOS 16.4 and later the Shortcuts app has three actions under Ghostlane, with nothing to turn on: **Connect**, **Disconnect** and **Connect or disconnect**.

- By itself. In Shortcuts, Automation, make one that runs Connect when you open an app and Disconnect when you close it, or one for a Wi-Fi network or a time of day. Choose "Run Immediately" so that it does not ask.
- By voice. "Connect Ghostlane", "Disconnect Ghostlane".
- By a button. Put "Connect or disconnect" on the Action button, on Back Tap or on the home screen.

**Connect** does what the big button does: the server selected in the app, with [smart connect](main-screen.md) when it is on. The app stays closed. **Disconnect** and **Connect or disconnect** ask you to unlock a locked iPhone first. The action answers "Connected", or says why it did not connect, and a shortcut stops at that. When a connection takes longer than twenty seconds the action answers "Still connecting" and the app goes on in the background.

Connect once in the app first: the iPhone asks whether the app may add a VPN, and only an open app can ask that. After a restart, unlock the iPhone once.

## Android: the setting

Automation apps such as Tasker, Automate and MacroDroid can connect and disconnect the tunnel with an intent. It is a setting, and it is off until you turn it on.

Open **Settings**, **More connection settings**, **Control from other apps**. With it off, the app does nothing when it receives one of the three intents, and does not answer.

Turn it on only if you want an automation app to control the VPN: any app on the phone can then send the same intents, including a disconnect. There is no other check.

## The three actions

Each is a broadcast to the app's receiver. No extras are read.

| Action | What it does |
| --- | --- |
| `org.proofkit.app.action.CONNECT` | Connects, when the tunnel is down. Nothing if it is already up or coming up. |
| `org.proofkit.app.action.DISCONNECT` | Disconnects, when the tunnel is up or coming up. Nothing if it is down. |
| `org.proofkit.app.action.TOGGLE` | Disconnects when the tunnel is up or coming up, connects otherwise. |

A connect uses the server, connection mode and per-app choice you last saved.

## The broadcast must name the package

The broadcast has to name the package, `org.proofkit.app`, or nothing arrives.

### Tasker

Add the action **System, Send Intent** and fill in:

- Action: `org.proofkit.app.action.TOGGLE` (or `CONNECT`, or `DISCONNECT`)
- Package: `org.proofkit.app`
- Target: `Broadcast Receiver`

Leave Cat, Mime Type, Data and Extra empty.

### adb

```
adb shell am broadcast -a org.proofkit.app.action.CONNECT -p org.proofkit.app
```

Use `org.proofkit.app.action.DISCONNECT` or `org.proofkit.app.action.TOGGLE` the same way.

## When the VPN has not been allowed yet

The first time, Android asks you whether the app may set up a VPN connection. An intent cannot answer that question. If it has not been answered yet, the app tries to open itself instead of connecting. Android 10 and later may show nothing for an app opened from the background, so connect once by hand first, so that Android has asked its question. After that the intents connect without opening anything.

If the system refuses to start the tunnel from the background, the app tries to open itself in the same way.

## No answer to the sender

The app sends no result and no error. If a task needs to know, check afterwards, for example with a request to a page that shows your address.
