# desktop-check-os: none (windows-leaks.yml runs it)
"""One browser, or one WinINET program, opens a page for the leak check, and what it asked is written
down for judge.py: the page's picture by name (kind http), and the STUN server's name its WebRTC
candidates are gathered with (kind udp). With --names-only the page gathers none and only the picture is
written down: the system proxy mode says nothing about calls. The page comes from a server of this
helper's own on the loopback, which so knows whether the browser opened it.

    python -I windows-leaks-browser.py --run r1 --moment tun --out asked.jsonl --browser chrome
"""
import argparse
import ctypes
import http.server
import os
import subprocess
import sys
import tempfile
import threading
import time

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "leak-checks"))
import ask  # noqa: E402
import marks  # noqa: E402
from browsers import stands_in, until_seen  # noqa: E402

PROGRAMS = {
    "chrome": r"Google\Chrome\Application\chrome.exe",
    "edge": r"Microsoft\Edge\Application\msedge.exe",
    "firefox": r"Mozilla Firefox\firefox.exe",
}


def program(name):
    for root in (os.environ.get("ProgramFiles"), os.environ.get("ProgramFiles(x86)")):
        path = os.path.join(root or "", PROGRAMS[name])
        if os.path.isfile(path):
            return path
    raise SystemExit("windows-leaks-browser: %s is not installed" % name)


def page(http_mark, stun_mark, calls):
    text = '<!DOCTYPE html><meta charset="utf-8"><img src="http://%s.example.com/p">\n' % http_mark
    if calls:
        text += """<script>
const c = new RTCPeerConnection({iceServers: [{urls: "stun:198.51.100.10:3478"}, {urls: "stun:%s.example.com:3478"}]});
c.createDataChannel("d");
c.createOffer().then(o => c.setLocalDescription(o));
</script>""" % stun_mark
    return text


class Page:
    """A page on a port of this computer's own. [opened] once a browser has asked for it, and [asked] when it has
    had the time to ask for the picture as well."""
    SETTLES = 5.0

    def __init__(self, text):
        self.opened = opened = threading.Event()
        self.since = 0.0
        page = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                there = self.path == "/"
                self.send_response(200 if there else 404)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.end_headers()
                if there:
                    self.wfile.write(text.encode())
                    page.since = page.since or time.time()
                    opened.set()

            def log_message(self, *args):
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = "http://127.0.0.1:%d/" % self.server.server_address[1]

    def asked(self):
        return self.opened.is_set() and time.time() - self.since >= self.SETTLES

    def __enter__(self):
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        return self

    def __exit__(self, *args):
        self.server.shutdown()
        self.server.server_close()


def browse(name, url, folder, seconds, there, at_most=30.0):
    exe = program(name)
    if name == "firefox":
        with open(os.path.join(folder, "user.js"), "w", encoding="utf-8") as out:
            out.write('user_pref("browser.shell.checkDefaultBrowser", false);\n'
                      'user_pref("datareporting.policy.dataSubmissionEnabled", false);\n'
                      'user_pref("network.proxy.type", 5);\n'
                      # Names are asked of the system, where the capture reads them.
                      'user_pref("network.trr.mode", 5);\n')
        command = [exe, "-headless", "-no-remote", "-profile", folder, url]
    else:
        command = [exe, "--headless=new", "--no-first-run", "--no-default-browser-check",
                   "--user-data-dir=" + folder, "--remote-debugging-port=0", url]
    process = subprocess.Popen(command, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        time.sleep(seconds)
        # A new profile on a busy machine can take longer to open its first page.
        until = time.time() + at_most - seconds
        while not there() and time.time() < until:
            time.sleep(0.5)
        if name != "firefox" and process.poll() is not None:
            raise SystemExit("windows-leaks-browser: %s ended at once (%s)" % (name, process.returncode))
    finally:
        subprocess.run(["taskkill", "/T", "/F", "/PID", str(process.pid)],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        if name == "firefox":  # it goes on as another process, which is known by its profile
            subprocess.run(["powershell", "-NoProfile", "-Command",
                            "Get-CimInstance Win32_Process -Filter \"Name='firefox.exe'\" | Where-Object "
                            "{ $_.CommandLine -like '*%s*' } | ForEach-Object { Stop-Process -Force -Id $_.ProcessId }"
                            % os.path.basename(folder)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def opened(name, text, seconds, arrived=None):
    """Has the browser open the page, until its question has [arrived] where it has to. Where nobody can tell
    ([arrived] is not given), until the page was asked for here and had time to ask."""
    with Page(text) as shown:
        there = arrived or shown.asked

        def once():
            with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as folder:
                browse(name, shown.url, folder, seconds, there)

        until_seen(once, there, lambda number: print("%s start %d: its page was %s" % (
            name, number, "lost on the way" if shown.opened.is_set() else "never opened"), flush=True))


def wininet(url):
    """A program of WinINET's, which reads the system's proxy setting as such programs do."""
    library = ctypes.WinDLL("wininet", use_last_error=True)
    library.InternetOpenW.restype = ctypes.c_void_p
    library.InternetOpenW.argtypes = [ctypes.c_wchar_p, ctypes.c_uint32, ctypes.c_wchar_p, ctypes.c_wchar_p,
                                      ctypes.c_uint32]
    library.InternetOpenUrlW.restype = ctypes.c_void_p
    library.InternetOpenUrlW.argtypes = [ctypes.c_void_p, ctypes.c_wchar_p, ctypes.c_wchar_p, ctypes.c_uint32,
                                         ctypes.c_uint32, ctypes.c_void_p]
    library.InternetCloseHandle.argtypes = [ctypes.c_void_p]
    session = library.InternetOpenW("leak-check", 0, None, None, 0)  # 0: the system's own setting
    if not session:
        raise SystemExit("windows-leaks-browser: InternetOpenW failed (%s)" % ctypes.get_last_error())
    request = library.InternetOpenUrlW(session, url, None, 0, 0x80000000, None)  # reload, past the cache
    if request:
        library.InternetCloseHandle(request)
    library.InternetCloseHandle(session)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--run", required=True)
    parser.add_argument("--moment", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--browser", required=True, choices=sorted(PROGRAMS) + ["wininet"])
    parser.add_argument("--seconds", type=float, default=10.0)
    parser.add_argument("--names-only", action="store_true")
    parser.add_argument("--sink", help="the far side's file: the browser stays until its page has arrived there")
    args = parser.parse_args()

    start = time.time()
    mark = marks.make_mark("http", args.moment, args.run, args.browser)
    if args.browser == "wininet":
        wininet("http://%s.example.com/p" % mark)
        asked = ["http"]
    else:
        stun = marks.make_mark("udp", args.moment, args.run, args.browser)
        opened(args.browser, page(mark, stun, not args.names_only), args.seconds,
               (lambda: stands_in(args.sink, mark)) if args.sink else None)
        asked = ["http"] if args.names_only else ["http", "udp"]
    for kind in asked:
        ask.write(args.out, ask.record_of(args.run, args.moment, kind, args.browser, start, []))


if __name__ == "__main__":
    main()
