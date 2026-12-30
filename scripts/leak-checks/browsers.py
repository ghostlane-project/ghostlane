"""What the browsers' helpers of the leak checks share (mac_browsers.py, windows-leaks-browser.py)."""

STARTS = 5


def stands_in(file, mark):
    """Whether [mark] stands in [file], the far side's record or a capture; with none named, nothing is waited for."""
    if not file:
        return True
    try:
        with open(file, "rb") as rows:
            return mark.encode() in rows.read().lower()
    except OSError:
        return False


def until_seen(start, there, say=lambda number: None):
    """Starts a browser anew, up to STARTS times, until its page is [there].

    Now and then a fresh Firefox opens no page at all: its own requests go out, the page it was started with is
    never asked for (14 of 149 starts of version 162 under Windows, counted on 2026-12-30, two in a row among
    them). Such a start proves nothing, and judge.py rightly says that the question died. What every start sends
    is captured, and a page that the tunnel loses is lost each time.
    """
    for number in range(1, STARTS + 1):
        start()
        if there():
            return
        say(number)
