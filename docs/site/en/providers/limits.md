# Limits

Sizes, waits and what differs between platforms.

| What | Limit |
| --- | --- |
| Size of the list | 8 MiB in the app, 4 MiB in the command-line client. |
| Time to answer | The app allows 3 seconds to connect and 8 seconds for a request; the command-line client 30 seconds in all. |
| Refresh | The app fetches a list every hour unless the customer chooses another time in **List updates**. Your `profile-update-interval` can only make it more often, and only while the app is running. The command-line client follows your header, or [asks every hour](routers.md#refreshing-the-list) without one. |
| While connected | The app also fetches every list each time it connects, through the tunnel, and [in an olcRTC room](rooms.md#what-the-app-does-with-your-rooms) every 5 minutes. Let your list's server answer requests that come from your exit servers' addresses, and leave room for them in a rate limit. |
| Notes and button | `announce` and the block: 200 characters; the button: 25; a caption under a server's name: 60. |

## Where the platforms differ

| | iPhone | Android from Google Play | Android from the releases page, and computers | Command line, routers |
| --- | --- | --- | --- | --- |
| `announce` | not shown | shown | shown | only in a refusal |
| The block under the list | only the line about the end, without a button | without its button | with its button | none |
| Reminder before the end (`notification-subs-expire`) | yes | phones and tablets | phones and tablets | none |
| Your words in a refusal | the app's words instead | shown | shown | shown |
| Support and site buttons | shown | shown | shown | none |
| Captions under servers | shown | shown | shown | in `ghostlane list` |
| A second address for the answers of XHTTP (`downloadSettings`) | an IP address, or the server's own name | yes | yes | yes |
| "Only blocked sites through the tunnel" mode | yes | yes | yes; on Windows in proxy mode, not on Linux | none |
| Another server when one stops working | yes | yes; not for a silent server in proxy mode | the same | yes, among the lines the customer picked |

These are store rules and what each system allows. For customers on iPhone, say what matters with `sub-expire`, `sub-closed` and the support button.
