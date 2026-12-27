#!/usr/bin/env python3
"""Whole VPN apps on one Android, one after another: the same server, the same list. A trial."""
import base64, http.server, json, os, re, subprocess, sys, threading, time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "../../scripts/speed"))
import speed  # noqa: E402
import lines as speed_lines  # noqa: E402

HOST = "172.17.0.1"
SERVER, LIST = 8443, 8088
OUT = os.path.abspath("shots")
URL = "http://%s:%d/sub/abc123" % (HOST, LIST)
APPS = {
    "a1": ("org.proofkit.app", "ghostlane://add/" + URL),
    "a2": ("su.happ.proxyutility", "happ://add/" + URL),
    "a3": ("com.v2raytun.android", "v2raytun://import/" + URL),
    "a4": ("com.v2ray.ang", "v2rayng://install-sub?url=" + URL + "&name=speed"),
    "a5": ("app.hiddify.com", "hiddify://import/" + URL),
}


def adb(*words, text=True, timeout=60):
    return subprocess.run(["adb"] + list(words), capture_output=True, text=text, timeout=timeout).stdout


def shell(command, timeout=60):
    return adb("shell", command, timeout=timeout).replace("\r", "")


def shot(name):
    with open("%s/%s.png" % (OUT, name), "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", text=False))
    shell("uiautomator dump /sdcard/ui.xml")
    text = adb("exec-out", "cat", "/sdcard/ui.xml")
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


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    {"explore": explore}[sys.argv[1]]()
