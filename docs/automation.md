# Automation

Connect and disconnect without opening the app: from Shortcuts and Siri on an iPhone, and from Tasker and the like on Android. [Back to the README](../README.MD).

## iPhone: Shortcuts and Siri

On iOS 16.4 and later the Shortcuts app has three actions under Ghostlane, with nothing to turn on: **Connect**, **Disconnect** and **Connect or disconnect**.

- **By itself.** In Shortcuts, Automation, make one that runs Connect when you open an app and Disconnect when you close it, or one for a Wi-Fi network or a time of day. Choose "Run Immediately" so that it does not ask.
- **By voice.** "Connect Ghostlane", "Disconnect Ghostlane".
- **By a button.** Put "Connect or disconnect" on the Action button, on Back Tap or on the home screen.

**Connect** does what the big button does: the server selected in the app, with [smart connect](support.md#choose-and-connect) when it is on. The app stays closed. The action answers "Connected", or says why it did not connect, and a shortcut stops at that. When a connection takes longer than twenty seconds the action answers "Still connecting" and the app goes on in the background.

Connect once in the app first: the iPhone asks whether the app may add a VPN, and only an open app can ask that. After a restart, unlock the iPhone once.

## Android: the setting

Automation apps such as Tasker, Automate and MacroDroid can connect and disconnect the tunnel with an intent. It is a setting, and it is off until you turn it on.

Open **Settings**, **More connection settings**, **Control from other apps**. It is off by default. With it off, the app does nothing when it receives one of the three intents, and does not answer.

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
