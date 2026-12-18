# TestFlight — What to Test

Paste the section below into App Store Connect → TestFlight → What to Test.
Kept under TestFlight's 4000-character limit. English, to match the app.

---

1.0.533 is 1.0.531 with one fix: rooms marked "Teams" in a list were refused with "unsupported provider". They now connect.

WHAT TO TEST

1. Teams rooms. Update your list (the arrow beside it), choose a room marked Teams, tap TAKE A SEAT and use the phone as usual for ten minutes: pages, a video, a messenger call. Switch between Wi-Fi and mobile data once.

2. Left alone. Stay connected with the screen off for half an hour, then open a page: it must load without connecting again by hand.

3. Everything else. Connect to a room of another kind and to a Reality or Hysteria2 server: all as in 1.0.531.

4. A list's own routing (new in 1.0.531). With a list that brings a routing profile, the sites it sends direct open outside the tunnel; Settings → Routing turns the profile off for that list.

If something fails, open Application Logs, copy them, and send them with the time it happened.
