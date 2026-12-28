# TestFlight — What to Test

Paste the section below into App Store Connect → TestFlight → What to Test.
Kept under TestFlight's 4000-character limit. English, to match the app.

---

Hysteria2 servers with port hopping connect, pages start to open sooner over Hysteria2, and a meeting room knows your phone when it comes back.

WHAT TO TEST

1. Hysteria2. Connect to a server of this kind and open several pages one after another: each should start at once. If your server moves between ports, stay on it for ten minutes and use the phone as usual.

2. Rooms. Connect to a room, disconnect, connect again, three or four times. Then switch between Wi-Fi and mobile data once: the room should be back in seconds. While a big download runs, open a page: it should not wait for seconds.

3. Your list. Refresh it and check your servers. If one does not pass, open Application Logs: the log should say which request failed and how.

4. Left alone. Stay connected with the screen off for half an hour, then open a page: it should load without connecting again by hand.

If something fails, open Application Logs, save the log, and send it with the time it happened and the name of the server.
