#!/usr/bin/env python3
"""A real Safari, Chrome and Firefox each open a page of a name of their own, for one moment of a leak check.

    mac_browsers.py --run m1 --moment tun --out asked.jsonl [--seconds 90] [--seen-in sink.jsonl]

Writes a line of asked.jsonl for each, as ask.py writes them (kind http, as safari, chrome, firefox). The
browsers take the system's settings, its proxy included. `safaridriver --enable` once before, as root.
Standard library only; python3 -I.
"""
import argparse
import http.client
import json
import os
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ask  # noqa: E402
import marks  # noqa: E402
from browsers import stands_in, until_seen  # noqa: E402

CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
FIREFOX = "/Applications/Firefox.app/Contents/MacOS/firefox"
SECONDS = 15
AT_MOST = 60  # of one start


def end_all_of(scratch, seconds=10):
    """Ends whatever still runs on the profile in [scratch], a folder that only one start of a browser is given.

    Now and then Firefox goes on as a process of a group of its own: one lived through three moments of a run, and
    asked for its page again when the VPN was switched off, which reads as a leak of the first of them."""
    until = time.time() + seconds
    while subprocess.run(["pkill", "-9", "-f", "--", scratch], stdout=subprocess.DEVNULL).returncode == 0:
        if time.time() > until:
            raise RuntimeError("a browser on %s does not end" % scratch)
        time.sleep(0.2)


def run_for(command, scratch, there):
    """Runs a browser for SECONDS, and longer while its question has to be seen somewhere ([there] is given) and is
    not there yet: on a slow machine a start can take longer than that. The end of the process is not the end of the
    browser: now and then Firefox goes on as another one, and asked the page of a control five seconds after the
    first was gone, when the tunnel was up already. So all its processes are ended together, not before their time."""
    process = subprocess.Popen(command, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
    began = time.time()
    try:
        while True:
            lived, over = time.time() - began, process.poll() is not None
            if there is not None and there():
                if over or lived >= SECONDS:
                    break
            elif lived >= (SECONDS if over or there is None else AT_MOST):
                break
            time.sleep(0.5)
    finally:
        try:
            os.killpg(process.pid, signal.SIGKILL)
        except OSError:
            pass  # nothing of it is left
        process.wait()
        end_all_of(scratch)


def chrome(url, scratch, there):
    run_for([CHROME, "--headless=new", "--disable-gpu", "--no-first-run", "--user-data-dir=" + scratch,
             "--dump-dom", url], scratch, there)


def firefox(url, scratch, there):
    with open(os.path.join(scratch, "user.js"), "w") as f:
        # Names asked over HTTPS could not be read in the control.
        f.write('user_pref("network.trr.mode", 5);\n')
    run_for([FIREFOX, "--headless", "--no-remote", "-profile", scratch,
             "--screenshot", os.path.join(scratch, "page.png"), url], scratch, there)


def safari(url, scratch, there):
    port = 4455
    driver = subprocess.Popen(["safaridriver", "-p", str(port)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def call(method, path, body=None, seconds=None):
        request = urllib.request.Request(
            "http://127.0.0.1:%d%s" % (port, path), method=method,
            data=None if body is None else json.dumps(body).encode(), headers={"Content-Type": "application/json"})
        # Not through the system's proxy: the driver is here.
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(request, timeout=seconds or SECONDS) as reply:
            return json.load(reply)

    try:
        for _ in range(SECONDS * 2):
            try:
                socket.create_connection(("127.0.0.1", port), 0.5).close()
                break
            except OSError:
                time.sleep(0.5)
        session = call("POST", "/session", {"capabilities": {"alwaysMatch": {"browserName": "safari"}}}, AT_MOST)
        session = session["value"]["sessionId"]
        until = time.time() + AT_MOST
        try:
            call("POST", "/session/%s/url" % session, {"url": url})
        except OSError:
            pass  # a page that never comes: the question was asked
        while there and not there() and time.time() < until:
            time.sleep(0.5)
        try:
            call("DELETE", "/session/%s" % session)
        except (OSError, http.client.HTTPException):
            pass  # the driver goes below, and the browser's session with it
    finally:
        driver.kill()
        driver.wait()


def asked_by(who, open_page, run, moment, seen_in):
    """One browser's page of this moment, and the record of it."""
    mark = marks.make_mark("http", moment, run, who)
    start, reason = time.time(), None
    there = (lambda: stands_in(seen_in, mark)) if seen_in else None

    def once():
        nonlocal reason
        reason = None
        try:
            with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as scratch:
                open_page("http://%s.%s/" % (mark, marks.SUFFIX), scratch, there)
        except Exception as error:  # Safari's driver does not always come up. Said in the record; the judge decides
            reason = "%s: %s" % (type(error).__name__, error)

    until_seen(once, lambda: reason is None and (there is None or there()),
               lambda number: print("%-8s start %d: %s" % (who, number, reason or "its page was not seen")))
    return ask.record_of(run, moment, "http", who, start, [], reason, "skipped" if reason else "sent")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--run", required=True)
    parser.add_argument("--moment", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--seconds", type=int, default=SECONDS, help="how long a browser may take (a first start is slow)")
    parser.add_argument("--seen-in", help="a browser stays until its mark stands in this file: the far side's, or a capture")
    args = parser.parse_args()
    globals()["SECONDS"] = args.seconds
    lock = threading.Lock()

    def one(who, open_page):
        record = asked_by(who, open_page, args.run, args.moment, args.seen_in)
        with lock:
            ask.write(args.out, record)
        print("%-8s %s %s" % (who, record["status"], record["reason"] or ""))

    threads = [threading.Thread(target=one, args=pair)
               for pair in (("safari", safari), ("chrome", chrome), ("firefox", firefox))]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    return 0


if __name__ == "__main__":
    sys.exit(main())
