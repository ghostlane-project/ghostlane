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

CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
FIREFOX = "/Applications/Firefox.app/Contents/MacOS/firefox"
SECONDS = 15
AT_MOST = 120


def stands_in(file, mark):
    """Whether [mark] stands in [file], the far side's record or a capture; with none named, nothing is waited for."""
    if not file:
        return True
    try:
        with open(file, "rb") as rows:
            return mark.encode() in rows.read().lower()
    except OSError:
        return False


def run_for(command, there):
    """Runs a browser; one still running after SECONDS has asked what it was going to ask, unless its question
    has to be seen somewhere and is not [there] yet: on a slow machine a start can take longer than that."""
    process = subprocess.Popen(command, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        process.wait(SECONDS)
    except subprocess.TimeoutExpired:
        until = time.time() + AT_MOST - SECONDS
        while process.poll() is None and not there() and time.time() < until:
            time.sleep(0.5)
        process.kill()
        process.wait()


def chrome(url, scratch, there):
    run_for([CHROME, "--headless=new", "--disable-gpu", "--no-first-run", "--user-data-dir=" + scratch,
             "--dump-dom", url], there)


def firefox(url, scratch, there):
    with open(os.path.join(scratch, "user.js"), "w") as f:
        # Names asked over HTTPS could not be read in the control.
        f.write('user_pref("network.trr.mode", 5);\n')
    run_for([FIREFOX, "--headless", "--no-remote", "-profile", scratch,
             "--screenshot", os.path.join(scratch, "page.png"), url], there)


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
        while not there() and time.time() < until:
            time.sleep(0.5)
        try:
            call("DELETE", "/session/%s" % session)
        except (OSError, http.client.HTTPException):
            pass  # the driver goes below, and the browser's session with it
    finally:
        driver.kill()
        driver.wait()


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
        mark = marks.make_mark("http", args.moment, args.run, who)
        start, reason = time.time(), None
        for _ in range(3):  # Safari's driver does not always come up the first time
            reason = None
            try:
                with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as scratch:
                    open_page("http://%s.%s/" % (mark, marks.SUFFIX), scratch, lambda: stands_in(args.seen_in, mark))
                break
            except Exception as error:  # said in the record; the judge decides
                reason = "%s: %s" % (type(error).__name__, error)
        record = ask.record_of(args.run, args.moment, "http", who, start, [], reason,
                               "skipped" if reason else "sent")
        with lock:
            ask.write(args.out, record)
        print("%-8s %s %s" % (who, record["status"], reason or ""))

    threads = [threading.Thread(target=one, args=pair)
               for pair in (("safari", safari), ("chrome", chrome), ("firefox", firefox))]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    return 0


if __name__ == "__main__":
    sys.exit(main())
