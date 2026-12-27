#!/usr/bin/env python3
"""Whole VPN apps on one Android, one after another: the same server, the same list. A trial."""
import base64, concurrent.futures, http.server, json, os, re, statistics, subprocess, sys, threading, time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "../../scripts/speed"))
import speed  # noqa: E402
import lines as speed_lines  # noqa: E402

HOST = "172.17.0.1"
SERVER, LIST = 8443, 8088
OUT = os.path.abspath("shots")
# An address no app takes for a private one. It is on this machine's lo alone, and Android is refused it but through
# the server, so what arrives has gone through the app.
speed.PAYLOAD_IP = "11.22.33.44"
TLS = True
URL = "http://%s:%d/sub/abc123" % (HOST, LIST)
APPS = {
    "a1": ("org.proofkit.app", "ghostlane://add/" + URL),
    "a2": ("su.happ.proxyutility", "happ://add/" + URL),
    "a3": ("com.v2raytun.android", "v2raytun://import/" + URL),
    "a4": ("com.v2ray.ang", "v2rayng://install-sub?url=" + URL + "&name=speed"),
    "a5": ("app.hiddify.com", "hiddify://import/" + URL),
}


# what a program written in Java needs around it, taken from the one all of Android's come from
ENVIRONMENT = "export $(tr '\\0' '\\n' < /proc/$(pidof zygote64)/environ | grep -E '^[A-Z0-9]+[A-Z0-9_]*='); "


def shell(command, text=True, timeout=60):
    """A command on the Android, past its network: with a VPN up, adb's own answers would go into it."""
    return subprocess.run(["docker", "exec", "droid", "sh", "-c", ENVIRONMENT + command], capture_output=True, text=text, timeout=timeout).stdout


def shot(name):
    with open("%s/%s.png" % (OUT, name), "wb") as f:
        f.write(shell("screencap -p", text=False))
    text = shell("rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml > /dev/null 2>&1; cat /data/local/tmp/ui.xml")
    with open("%s/%s.xml" % (OUT, name), "w") as f:
        f.write(text)
    return text


def nodes(text):
    out = []
    for node in re.findall(r"<node [^>]*>", text):
        field = dict(re.findall(r'([\w-]+)="([^"]*)"', node))
        box = [int(x) for x in re.findall(r"\d+", field.get("bounds", ""))]
        if len(box) == 4:
            out.append((field.get("text") or field.get("content-desc") or "", field.get("resource-id", ""), field.get("clickable"),
                        (box[0] + box[2]) // 2, (box[1] + box[3]) // 2))
    return out


def tap(text, pattern):
    """Presses the first thing whose words match, and says whether there was one."""
    for words, name, _, x, y in nodes(text):
        if re.search(pattern, words or name, re.I):
            shell("input tap %d %d" % (x, y))
            print("   pressed", repr(words or name), flush=True)
            return True
    return False


def servers(folder):
    subprocess.run(["ip", "address", "replace", speed.PAYLOAD_IP + "/32", "dev", "lo"], check=True)
    subprocess.run(["iptables", "-I", "INPUT", "-i", "docker0", "-d", speed.PAYLOAD_IP, "-j", "DROP"], check=True)
    os.sched_setaffinity(0, {2, 3})  # Android has the other two processors
    os.makedirs(folder, exist_ok=True)
    xray = os.path.abspath("engines/xray")
    keys = speed.make_keys(xray, folder)
    inbound = speed_lines.server_inbound("reality", SERVER, keys)
    inbound["listen"] = "0.0.0.0"
    config = {"log": {"loglevel": "warning"}, "inbounds": [inbound],
              "outbounds": [{"protocol": "freedom", "settings": {"firewall": [{"action": "allow"}]}}]}
    with open(folder + "/server.json", "w") as f:
        json.dump(config, f)
    subprocess.Popen([xray, "run", "-c", folder + "/server.json"], stdout=open(folder + "/server.log", "w"), stderr=subprocess.STDOUT)
    link = ("vless://%s@%s:%d?encryption=none&flow=xtls-rprx-vision&security=reality&sni=%s&fp=chrome&pbk=%s&sid=%s&type=tcp#Speed" % (
        keys["uuid"], HOST, SERVER, speed_lines.REALITY_NAME, keys["public"], keys["short_id"]))

    class Sub(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            print("   list asked by", self.headers.get("User-Agent"), flush=True)
            body = base64.b64encode((link + "\n").encode())
            self.send_response(200)
            self.send_header("Content-Type", "text/plain")
            self.send_header("profile-title", "Speed")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *_):
            pass

    threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", LIST), Sub).serve_forever, daemon=True).start()
    port = speed.free_ports(1)[0]
    if os.fork() == 0:
        speed.payload(port, folder)
    return port


def explore():
    servers(os.path.abspath("work"))
    time.sleep(1)
    print("server:", subprocess.run("head -3 work/server.log", shell=True, capture_output=True, text=True).stdout.strip())
    shell("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0")
    for app, (package, link) in APPS.items():
        print("==", app, flush=True)
        shell("appops set %s ACTIVATE_VPN allow; pm grant %s android.permission.POST_NOTIFICATIONS" % (package, package))
        name = shell("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER %s | tail -1" % package).strip()
        print("  ", shell("am start -W -n '%s' | grep -E 'Status|TotalTime|Error'" % name).split())
        time.sleep(9)
        seen = shot(app + "-1-open")
        for step in range(5):
            if not tap(seen, r"^(skip|continue|next|agree|accept|i agree|got it|ok|allow|start|get started|done|продолжить|далее)\b"):
                break
            time.sleep(2)
            seen = shot("%s-2-step%d" % (app, step))
        print("   link:", shell("am start -W -a android.intent.action.VIEW -d '%s' %s 2>&1 | grep -E 'Status|Error|Activity'" % (link, package)).split())
        time.sleep(7)
        seen = shot(app + "-3-link")
        if tap(seen, r"^(add|import|ok|yes|confirm|continue|добавить)\b"):
            time.sleep(6)
            shot(app + "-4-added")
        for words, ident, clickable, x, y in nodes(open("%s/%s-3-link.xml" % (OUT, app)).read())[:60]:
            if words or ident:
                print("    ", repr(words[:60]), ident.split("/")[-1], clickable, x, y)
        shell("am force-stop " + package)
    os.system("pkill -f 'xray run'")
    os._exit(0)


PRESS = {  # what starts the connection on each app's first screen: words, or the name of the thing
    "a1": r"^(connect|start|tap to connect)", "a2": r"btn_power$", "a3": r"btn_switch$", "a4": r"^start service$", "a5": r"(tap to connect|^connect|^not connected)"}


def press(text, pattern):
    for words, name, _, x, y in nodes(text):
        if re.search(pattern, words, re.I) or re.search(pattern, name, re.I):
            shell("input tap %d %d" % (x, y))
            return True
    return False


def inside(*words, wait=60):
    """This script again, in Android's own network and as its shell, whose traffic the VPN takes. Its answer, or None."""
    pid = subprocess.run(["docker", "inspect", "-f", "{{.State.Pid}}", "droid"], capture_output=True, text=True).stdout.strip()
    out = subprocess.run(["nsenter", "-t", pid, "-n", "setpriv", "--reuid", "2000", "--regid", "2000", "--clear-groups",
                          sys.executable, os.path.abspath(__file__)] + [str(w) for w in words], capture_output=True, text=True, timeout=wait)
    try:
        return json.loads(out.stdout.strip().splitlines()[-1])
    except (IndexError, ValueError):
        return None


def load(order, streams, port, seconds):
    going = speed.Load(int(port), order, int(streams), TLS)
    time.sleep(1.5)
    before, began = sum(going.moved), time.monotonic()
    print("go", flush=True)
    time.sleep(float(seconds))
    moved, took = sum(going.moved) - before, time.monotonic() - began
    print(json.dumps({"bytes": moved, "seconds": took, "failed": len(going.failed)}), flush=True)
    os._exit(0)


def page(port, seconds):
    speed.pages(None, int(port), float(seconds), TLS)
    sys.stdout.flush()
    os._exit(0)


def hold(port):
    held = speed.hold_open(int(port), TLS)
    print(json.dumps(len(held)), flush=True)
    time.sleep(12)
    os._exit(0)


def answer(port):
    print(json.dumps(speed.answers(int(port))), flush=True)
    os._exit(0)


class Used:
    """What every process of one app holds and has used: its processor time in seconds, its memory (PSS) in MiB."""

    def __init__(self, package):
        self.uid = int(re.search(r"(?:userId|appId)=(\d+)", shell("dumpsys package %s | grep -m1 -E 'userId=|appId='" % package)).group(1))

    def pids(self):
        out = []
        for pid in filter(str.isdigit, os.listdir("/proc")):
            try:
                if os.stat("/proc/" + pid).st_uid == self.uid:
                    out.append(pid)
            except OSError:
                pass
        return out

    def cpu(self):
        total = 0
        for pid in self.pids():
            try:
                with open("/proc/%s/stat" % pid) as f:
                    total += sum(int(x) for x in f.read().rsplit(")", 1)[1].split()[11:13])
            except OSError:
                pass
        return total / os.sysconf("SC_CLK_TCK")

    def threads(self):
        """The processor time of every thread by name: which part of the app the work is in."""
        out = {}
        for pid in self.pids():
            try:
                for tid in os.listdir("/proc/%s/task" % pid):
                    with open("/proc/%s/task/%s/stat" % (pid, tid)) as f:
                        head, rest = f.read().rsplit(")", 1)
                    name, words = head.split("(", 1)[1], rest.split()
                    user, kernel = out.get(name, (0, 0))
                    out[name] = (user + int(words[11]), kernel + int(words[12]))
            except OSError:
                pass
        return out

    def memory(self):
        total = 0
        for pid in self.pids():
            try:
                with open("/proc/%s/smaps_rollup" % pid) as f:
                    total += int(re.search(r"^Pss:\s+(\d+)", f.read(), re.M).group(1))
            except (OSError, AttributeError):
                pass
        return total / 1024


def wires():
    """Bytes and packets of every device of the Android: what went through the VPN, and what went to the server."""
    pid = subprocess.run(["docker", "inspect", "-f", "{{.State.Pid}}", "droid"], capture_output=True, text=True).stdout.strip()
    out = {}
    with open("/proc/%s/net/dev" % pid) as f:
        for line in f.readlines()[2:]:
            name, words = line.split(":")[0].strip(), line.split(":")[1].split()
            out[name] = [int(words[0]), int(words[1]), int(words[8]), int(words[9])]
    return out


def add(app):
    """The app as a person gets it, with the server's list added."""
    package, link = APPS[app]
    shell("pm clear " + package)
    shell("appops set %s ACTIVATE_VPN allow; pm grant %s android.permission.POST_NOTIFICATIONS" % (package, package))
    name = shell("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER %s | tail -1" % package).strip()
    shell("am start -W -n '%s'" % name)
    time.sleep(6)
    if app == "a5":
        press(shot(app + "-0"), r"^start$")
        time.sleep(3)
    shell("am start -W -a android.intent.action.VIEW -d '%s' %s" % (link, package))
    time.sleep(5)
    if app in ("a1", "a5"):
        press(shot(app + "-1"), r"^(add|ok)$")
    time.sleep(6)
    if app == "a4":
        press(shot(app + "-1"), r"^import sub$")
        time.sleep(1)
        press(shot(app + "-2"), r"^speed$")
        time.sleep(1)


def one(app, port, number, seconds):
    """Everything about one app, once."""
    package = APPS[app][0]
    add(app)
    seen, found = shot("%s-%d-ready" % (app, number)), {}
    began = time.monotonic()
    if app == "a2":
        shell("am start -a android.intent.action.VIEW -d happ://connect " + package)
    elif not press(seen, PRESS[app]):
        raise RuntimeError("nothing to press")
    if app == "a1":  # what a person is asked the first time
        time.sleep(1.5)
        press(shot(app + "-asked"), r"^i understand$")
        began = time.monotonic()
    while not inside("answer", port):
        if time.monotonic() - began > 40:
            shot("%s-%d-failed" % (app, number))
            raise RuntimeError("nothing came through")
        time.sleep(0.2)
    found["connect_s"] = time.monotonic() - began
    found["device"] = shell("ip -d link show | grep -A3 tun").split("\n")
    time.sleep(2)
    shot("%s-%d-connected" % (app, number))
    shell("input keyevent HOME")
    used = Used(package)
    time.sleep(15)
    found["rest_mib"], before = used.memory(), used.cpu()
    time.sleep(20)
    found["rest_cpu"] = (used.cpu() - before) / 20 * 100
    for name, order, streams in (("down", "D", 1), ("up", "U", 1), ("many", "D", 8)):
        with concurrent.futures.ThreadPoolExecutor(2) as pool:
            going = pool.submit(inside, "load", order, streams, port, seconds)
            beside = pool.submit(lambda: (time.sleep(2.2), inside("page", port, seconds - 1.5))[1]) if name == "many" else None
            time.sleep(2)
            threads, devices = used.threads(), wires()
            before, at, peak = used.cpu(), time.monotonic(), []
            while time.monotonic() - at < seconds - 1:
                peak.append(used.memory())
                time.sleep(0.3)
            cost = (used.cpu() - before) / (time.monotonic() - at)
            after = {n: (v[0] - threads.get(n, (0, 0))[0], v[1] - threads.get(n, (0, 0))[1]) for n, v in used.threads().items()}
            found.setdefault("where", {})[name] = {
                "threads": sorted(((n, u, k) for n, (u, k) in after.items() if u + k > 5), key=lambda x: -x[1] - x[2])[:8],
                "devices": {n: [b - a for a, b in zip(devices.get(n, [0] * 4), v)] for n, v in wires().items()}}
            moved = going.result()
        if not moved or moved["failed"]:
            raise RuntimeError(name + " broke off")
        rate = moved["bytes"] / moved["seconds"]
        found.update({name + "_gbit": rate * 8 / 1e9, name + "_cpu": cost / (rate / 1e9), name + "_mib": max(peak)})
        if beside:
            found["page_ms"] = beside.result()
        time.sleep(3)
    with concurrent.futures.ThreadPoolExecutor(1) as pool:
        held = pool.submit(inside, "hold", port)
        time.sleep(9)
        found["open_mib"] = used.memory()
        found["open"] = held.result()
    return found


def measure(tries, seconds):
    port = servers(os.path.abspath("work"))
    time.sleep(1)
    # An app may ask the server for the name inside the TLS hello and not for the address. Here they are one place.
    with open("/etc/hosts", "a") as f:
        f.write("%s example.com\n" % speed.PAYLOAD_IP)
    print("the screen can be read:", len(nodes(shot("0-home"))) > 0, flush=True)
    print("the VPN's device:", shell("ls -l /dev/tun").strip(), flush=True)
    print("past every app nothing arrives:", inside("answer", port) is not True, flush=True)
    shell("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0")
    results = {app: {"tries": [], "failed": []} for app in APPS}
    order = list(APPS)
    for number in range(int(tries)):
        for app in order[number % 5:] + order[:number % 5]:
            began = time.monotonic()
            try:
                results[app]["tries"].append(one(app, port, number, float(seconds)))
                print(app, number, "measured in %d s" % (time.monotonic() - began), flush=True)
            except Exception as e:
                results[app]["failed"].append(str(e))
                with open("%s/%s-%d.log" % (OUT, app, number), "w") as f:
                    f.write(shell("logcat -d -t 600"))
                print(app, number, "failed:", type(e).__name__, str(e)[:100], flush=True)
            shell("am force-stop " + APPS[app][0])
            time.sleep(2)
            with open("results.json", "w") as f:
                json.dump(results, f)
    os.system("pkill -f 'xray run'")
    os._exit(0)


if __name__ == "__main__":
    if sys.argv[1] in ("explore", "measure"):
        os.makedirs(OUT, exist_ok=True)
    {"explore": explore, "measure": measure, "load": load, "page": page, "hold": hold, "answer": answer}[sys.argv[1]](*sys.argv[2:])
