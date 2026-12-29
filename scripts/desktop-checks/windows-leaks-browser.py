# desktop-check-os: none (windows-leaks.yml runs it)
"""One browser, or one WinINET program, opens a page for the leak check, and what it asked is written
down for judge.py: the page's picture by name (kind http), and the STUN server's name its WebRTC
candidates are gathered with (kind udp). With --names-only the page gathers none and only the picture is
written down: the system proxy mode says nothing about calls.

    python -I windows-leaks-browser.py --run r1 --moment tun --out asked.jsonl --browser chrome
"""
import argparse
import ctypes
import os
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "leak-checks"))
import ask  # noqa: E402
import marks  # noqa: E402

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


def page(folder, http_mark, stun_mark, calls):
    path = os.path.join(folder, "page.html")
    with open(path, "w", encoding="utf-8") as out:
        out.write('<!DOCTYPE html><meta charset="utf-8"><img src="http://%s.example.com/p">\n' % http_mark)
        if calls:
            out.write("""<script>
const c = new RTCPeerConnection({iceServers: [{urls: "stun:198.51.100.10:3478"}, {urls: "stun:%s.example.com:3478"}]});
c.createDataChannel("d");
c.createOffer().then(o => c.setLocalDescription(o));
</script>""" % stun_mark)
    return "file:///" + path.replace("\\", "/")


def arrived(sink, mark):
    """Whether the far side has written [mark] down; with no far side named, nothing is waited for."""
    if not sink:
        return True
    try:
        with open(sink, encoding="utf-8") as rows:
            return mark in rows.read()
    except OSError:
        return False


def browse(name, url, folder, seconds, there=lambda: True, at_most=60.0):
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
    http = marks.make_mark("http", args.moment, args.run, args.browser)
    stun = marks.make_mark("udp", args.moment, args.run, args.browser)
    if args.browser == "wininet":
        wininet("http://%s.example.com/p" % http)
        asked = ["http"]
    else:
        with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as folder:
            browse(args.browser, page(folder, http, stun, not args.names_only), folder, args.seconds,
                   lambda: arrived(args.sink, http))
        asked = ["http"] if args.names_only else ["http", "udp"]
    for kind in asked:
        ask.write(args.out, ask.record_of(args.run, args.moment, kind, args.browser, start, []))


if __name__ == "__main__":
    main()
