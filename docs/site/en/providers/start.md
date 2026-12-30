# Start in five steps

This page takes you from a server list to a button your customers press. Ghostlane is a client. It runs the list you serve. There is nothing to register and no provider id.

1. Serve your list at an `https://` address. One address for each customer. A list made for another client usually works as it is: see [a list made for Happ](from-happ.md).
2. Try it. In the app press **+**, then **Paste a link**. Check that your servers are there.
3. Send a name and an end date, the headers `profile-title` and `subscription-userinfo`. S-UI and Remnawave send both. 3x-ui sends the second; for the name, fill in the title in its subscription settings.
4. Put a button on your page or in your bot. Its link is `ghostlane://add/` and then the list's address.
5. Tell your customers what to press. Copy [the text at the end](customer-text.md).

To check the headers, ask your list as the app does:

```text
curl -sD - -o /dev/null -A 'Ghostlane/<version> (olcbox)' -H 'x-hwid: test-device' https://sub.example.com/abc123
```

`olcbox` is the app's former name. The app still sends it, so that rules made for it keep working ([Devices](devices.md)).

A panel that counts devices counts this one too. Remove `test-device` afterwards.

The app sends no statistics about your customers. It does ask the project's own server how full an olcRTC room is, by a one-way handle of the room's key, and it sends an encrypted link of another client there to be opened ([Privacy](../../../privacy.md)).
