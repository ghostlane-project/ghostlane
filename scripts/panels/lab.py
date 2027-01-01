#!/usr/bin/env python3
"""The panels whose lists Ghostlane reads, in their newest release, against the
app of this commit.

  lab.py --work <dir> [--known-good] [panel ...]

A run has three steps, and only the first is this script's:

  1. lab.py starts each panel from its own image, sets it up through the
     requests its own pages make, adds a customer with a traffic limit, an end
     date and (where the panel has one) a device limit, and opens every kind of
     server the panel can. What the panel was told goes to <dir>/lab.json: the
     address of each list, and what the app has to make of it.
  2. The app's half: sharedUI's jvmTest LivePanelsTest adds each list as the
     app does and writes down what it read (seen.json), with the config the app
     would start the core from for every server (<n>.core.json).
  3. judge.py holds what the app read against what the panel was told, and
     fetches a page through every server with the core itself.

It runs on a machine that is thrown away afterwards: the images are other
people's, one of them manages the machine's firewall. Never on a machine that
is kept, and never beside a secret.

The newest images are taken on purpose: a panel's update reaches its sellers
the day it comes out. One whose newest image does not come up is started again
from the image it was last seen working with (known-good.json), and lab.json
says so: the app is still held to that panel, and its trouble is not ours.

A kind of server the app does not carry yet is in NOT_CARRIED. The app has to
count those lines as left out; the day it carries one, the run fails until the
kind leaves that list, and its line is dialled like the others from then on.
"""
import argparse
import base64
import concurrent.futures
import contextlib
import hashlib
import http.client
import http.server
import json
import os
import re
import secrets
import shutil
import socket
import ssl
import subprocess
import sys
import time
import traceback
import urllib.parse
import uuid

GIB = 1024 ** 3
FRONT_PORT = 8443
DOMAIN = "panel.test"
# RosPanel's own machine on the runner: a network of its own, at an address known before it starts.
ROSPANEL_NET, ROSPANEL_ADDRESS = "10.77.77.0/24", "10.77.77.2"
# The site a REALITY server stands in front of: TLS 1.3, and always reachable from GitHub's machines.
REALITY_SITE = "github.com"
NOT_CARRIED = {"naive", "hysteria", "mtproto"}
# The schemes the app opens; a panel's own lane of any other kind is one it leaves out.
CARRIED_SCHEMES = {"vless", "vmess", "trojan", "ss", "hysteria2", "hy2", "socks", "socks5",
                   "tuic", "anytls", "wireguard", "wg", "awg", "amneziawg", "vpn", "masque"}
HERE = os.path.dirname(os.path.abspath(__file__))


# Containers started from an image other than the newest, and the digest each one really ran.
KNOWN_GOOD, IMAGES = {}, {}


def group(name, kind, *members):
    """A group the app has to make of a Clash list; "*" stands for every server the app shows in that list."""
    return {"name": name, "kind": kind, "members": list(members)}


def clash(address, device, expect, servers, groups=None, **more):
    """The panel's Clash list. With [groups] the app has to go by its rules, and they are its groups
    ("any": the template is not ours to name); with None it has nothing to add to the list of servers."""
    return {"id": "clash", "add": address, "device": device, "expect": expect, "servers": [t for t in servers if t not in NOT_CARRIED],
            "others": [t for t in servers if t in NOT_CARRIED], "groups": groups, **more}


# What the front serves beside the panels: the set of the lab's own Mihomo template.
SET_PATH = "/lab/sites.txt"
FILES = {SET_PATH: "+.githubusercontent.com\n+.set.panel.test\n"}


class LabError(Exception):
    pass


def run(*args, check=True, **kw):
    r = subprocess.run(args, capture_output=True, text=True, **kw)
    if check and r.returncode:
        raise LabError(f"{' '.join(args[:4])}: {(r.stderr or r.stdout).strip()[-600:]}")
    return r.stdout.strip()


def docker(name, image, *options, command=()):
    """Starts [name] from [image] and answers its version, as the image's own label says it."""
    image = KNOWN_GOOD.get(name, image)
    run("docker", "rm", "-f", "-v", name, check=False)
    run("docker", "pull", "-q", image)
    run("docker", "run", "-d", "--name", name, *options, image, *command)
    about = json.loads(run("docker", "image", "inspect", image))[0]
    IMAGES[name] = about["RepoDigests"][0]
    return (about["Config"].get("Labels") or {}).get("org.opencontainers.image.version") or "?"


def logs(name, lines=60):
    r = subprocess.run(["docker", "logs", "--tail", str(lines), name], capture_output=True, text=True)
    return (r.stdout + r.stderr)[-6000:]


def until(what, seconds, probe):
    """[probe] until it answers something true; its last complaint is in the error."""
    end, last = time.time() + seconds, None
    while time.time() < end:
        try:
            got = probe()
            if got:
                return got
        except (OSError, LabError, http.client.HTTPException, ValueError, KeyError) as e:
            last = e
        time.sleep(1)
    raise LabError(f"{what}: not in {seconds} s ({last})")


class Api:
    """One panel's requests: its cookies by hand, JSON or a form, and an error that says what was answered."""

    def __init__(self, base, host=None, ca=None, headers=None):
        u = urllib.parse.urlsplit(base)
        self.scheme, self.netloc, self.root = u.scheme, u.netloc, u.path.rstrip("/")
        self.ca, self.cookies, self.headers = ca, {}, dict(headers or {})
        if host:
            self.headers["Host"] = host

    def raw(self, method, path, body=None, form=None, headers=None):
        h = {"Accept": "application/json", **self.headers, **(headers or {})}
        if self.cookies:
            h["Cookie"] = "; ".join(f"{k}={v}" for k, v in self.cookies.items())
        data = None
        if form is not None:
            data, h["Content-Type"] = urllib.parse.urlencode(form).encode(), "application/x-www-form-urlencoded"
        elif body is not None:
            data, h["Content-Type"] = json.dumps(body).encode(), "application/json"
        if self.scheme == "https":
            con = http.client.HTTPSConnection(self.netloc, timeout=30, context=ssl.create_default_context(cafile=self.ca))
        else:
            con = http.client.HTTPConnection(self.netloc, timeout=30)
        with contextlib.closing(con):
            con.request(method, self.root + path, body=data, headers=h)
            r = con.getresponse()
            raw = r.read()
            for c in r.headers.get_all("Set-Cookie") or []:
                k, _, v = c.split(";", 1)[0].partition("=")
                self.cookies[k.strip()] = v
            return r.status, r.headers, raw

    def __call__(self, method, path, body=None, form=None, headers=None):
        status, _, raw = self.raw(method, path, body, form, headers)
        text = raw.decode(errors="replace")
        if status >= 300:
            raise LabError(f"{method} {path}: {status} {text[:500]}")
        try:
            answer = json.loads(text)
        except ValueError:
            return text
        if isinstance(answer, dict) and answer.get("success") is False:
            raise LabError(f"{method} {path}: {text[:500]}")
        return answer


def b64(text):
    return base64.b64encode(text.encode() if isinstance(text, str) else text).decode()


def wireguard_keys():
    """A WireGuard key pair in the base64 its configs write."""
    return tuple(base64.b64encode(base64.urlsafe_b64decode(k + "=")).decode() for k in x25519())


def x25519():
    """A REALITY key pair, as the panels write them: base64url without padding."""
    der = subprocess.run(["openssl", "genpkey", "-algorithm", "x25519", "-outform", "DER"], capture_output=True, check=True).stdout
    pub = subprocess.run(["openssl", "pkey", "-inform", "DER", "-pubout", "-outform", "DER"], input=der,
                         capture_output=True, check=True).stdout
    return tuple(base64.urlsafe_b64encode(k[-32:]).decode().rstrip("=") for k in (der, pub))


class Lab:
    """What every panel shares: the names, the certificates and the customer."""

    def __init__(self, work):
        self.work, self.certs = work, os.path.join(work, "certs")
        os.makedirs(self.certs, exist_ok=True)
        self.expires = int(time.time()) // 86400 * 86400 + 30 * 86400
        self.total = 100 * GIB
        self.phone, self.second_phone = "ghostlane-lab-phone-1", "ghostlane-lab-phone-2"

    def path(self, name):
        return os.path.join(self.certs, name)

    def certificates(self, names):
        """The lab's own authority for the lists, which the app's JVM is told to
        trust, and a self-signed certificate for the servers, which nothing
        trusts: a panel has to pin it in the link, and the app to read the pin."""
        san = "subjectAltName=" + ",".join(f"DNS:{n}" for n in names)
        run("openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes", "-days", "30",
            "-subj", "/CN=Ghostlane panel lab", "-keyout", self.path("ca.key"), "-out", self.path("ca.pem"),
            "-addext", "basicConstraints=critical,CA:TRUE", "-addext", "keyUsage=critical,keyCertSign,cRLSign")
        run("openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes", "-days", "30",
            "-subj", f"/CN={names[0]}", "-keyout", self.path("lab.key"), "-out", self.path("leaf.pem"), "-addext", san,
            "-addext", "basicConstraints=critical,CA:FALSE", "-CA", self.path("ca.pem"), "-CAkey", self.path("ca.key"))
        with open(self.path("lab.pem"), "w") as out:
            for part in ("leaf.pem", "ca.pem"):
                out.write(open(self.path(part)).read())
        run("openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes", "-days", "30",
            "-subj", f"/CN={names[0]}", "-keyout", self.path("self.key"), "-out", self.path("self.pem"), "-addext", san)
        for f in os.listdir(self.certs):
            os.chmod(self.path(f), 0o644)
        os.chmod(self.certs, 0o755)
        der = subprocess.run(["openssl", "x509", "-in", self.path("self.pem"), "-outform", "DER"], capture_output=True, check=True).stdout
        self.pin = hashlib.sha256(der).hexdigest()

    def says(self, panel):
        """The words each panel is given for its customer, told apart by the panel's name."""
        slug = panel.lower()
        return {
            "name": f"Лаборатория {panel}",
            "support": f"https://help.{DOMAIN}/{slug}",
            "page": f"https://www.{DOMAIN}/{slug}",
            "announce": f"Работы в субботу. {panel} lab.",
            "interval": 12,
        }

    def expect(self, panel, **changes):
        return {**self.says(panel), "total": self.total, "expires": self.expires, **changes}


# ---- S-UI (sing-box) -------------------------------------------------------------------------------------------------


def s_ui(lab):
    host, image = f"s-ui.{DOMAIN}", "alireza7/s-ui:latest"
    version = docker("s-ui", image, "-p", "127.0.0.1:12095:2095", "-p", "127.0.0.1:12096:2096",
                     "-p", "21001-21012:21001-21012/tcp", "-p", "21001-21012:21001-21012/udp", "-v", f"{lab.certs}:/certs:ro")
    api = Api("http://127.0.0.1:12095/app/api", host=host, headers={"X-Requested-With": "XMLHttpRequest"})
    until("S-UI answers", 60, lambda: api.raw("GET", "/logout")[0])
    api("POST", "/login", form={"user": "admin", "pass": "admin"})

    def save(thing, data, action="new", **more):
        return api("POST", "/save", form={"object": thing, "action": action, "data": json.dumps(data), **more})

    private, public = x25519()
    save("tls", {"id": 0, "name": "self", "client": {}, "server": {
        "enabled": True, "server_name": host, "certificate_path": "/certs/self.pem", "key_path": "/certs/self.key"}})
    save("tls", {"id": 0, "name": "reality", "client": {"utls": {"enabled": True, "fingerprint": "chrome"}, "reality": {"public_key": public}},
                 "server": {"enabled": True, "server_name": REALITY_SITE, "reality": {
                     "enabled": True, "handshake": {"server": REALITY_SITE, "server_port": 443},
                     "private_key": private, "short_id": ["0123456789abcdef"]}}})
    tls = {t["name"]: t["id"] for t in api("GET", "/tls")["obj"]["tls"]}
    kinds = [
        ("vless-reality", {"type": "vless"}, "reality"),
        ("vless-grpc-reality", {"type": "vless", "transport": {"type": "grpc", "service_name": "lab"}}, "reality"),
        ("vless-ws", {"type": "vless", "transport": {"type": "ws", "path": "/lab"}}, "self"),
        ("vless-httpupgrade", {"type": "vless", "transport": {"type": "httpupgrade", "path": "/up"}}, "self"),
        ("trojan", {"type": "trojan"}, "self"),
        # Its vmess links have no place for a certificate's pin, and ours is one it signed itself: without TLS then.
        ("vmess-ws", {"type": "vmess", "transport": {"type": "ws", "path": "/vm"}}, None),
        ("ss-2022", {"type": "shadowsocks", "method": "2022-blake3-aes-128-gcm", "password": b64(secrets.token_bytes(16))}, None),
        ("hysteria2", {"type": "hysteria2", "obfs": {"type": "salamander", "password": "lab-obfs"}}, "self"),
        ("tuic", {"type": "tuic", "congestion_control": "bbr"}, "self"),
        ("anytls", {"type": "anytls"}, "self"),
        ("naive", {"type": "naive"}, "self"),
        ("hysteria", {"type": "hysteria", "up_mbps": 100, "down_mbps": 100, "obfs": "lab"}, "self"),
    ]

    def keys(name):
        who, password = str(uuid.uuid4()), secrets.token_urlsafe(12)
        return {
            "vless": {"name": name, "uuid": who, "flow": "xtls-rprx-vision"},
            "vmess": {"name": name, "uuid": who, "alterId": 0},
            "trojan": {"name": name, "password": password},
            "shadowsocks": {"name": name, "password": b64(secrets.token_bytes(32))},
            "shadowsocks16": {"name": name, "password": b64(secrets.token_bytes(16))},
            "hysteria": {"name": name, "auth_str": password},
            "hysteria2": {"name": name, "password": password},
            "tuic": {"name": name, "uuid": who, "password": password},
            "anytls": {"name": name, "password": password},
            "naive": {"username": name, "password": password},
        }

    says = lab.says("S-UI")
    for name, expiry in (("lab", lab.expires), ("lab-ended", int(time.time()) - 86400)):
        save("clients", {"id": 0, "enable": True, "name": name, "remark": says["name"], "config": keys(name), "inbounds": [],
                         "links": [], "volume": lab.total, "expiry": expiry, "up": 0, "down": 0, "desc": "", "group": ""})

    def customers():
        return {c["name"]: c for c in api("GET", "/clients")["obj"]["clients"]}

    # The customers stand first: a naive inbound without a user is one its core refuses to open.
    everyone = ",".join(str(c["id"]) for c in customers().values())
    for n, (tag, inbound, cert) in enumerate(kinds):
        save("inbounds", {"id": 0, "tag": tag, "listen": "::", "listen_port": 21001 + n, "tls_id": tls[cert] if cert else 0,
                          "addrs": [], "out_json": {}, **inbound}, initUsers=everyone)
    save("settings", {"subUpdates": str(says["interval"]), "subCustomHeaders": "\n".join(
        [f"Support-Url: {says['support']}", f"Profile-Web-Page-Url: {says['page']}", f"Announce: base64:{b64(says['announce'])}"])}, "set")
    api("POST", "/restartApp")
    time.sleep(5)
    # Once a minute it looks whose time is up. Such a customer's list is then an error for it.
    until("S-UI has closed the ended customer", 90, lambda: not customers()["lab-ended"]["enable"])
    address = f"https://{host}:{FRONT_PORT}/sub"
    return {"version": version, "host": host, "port": 12096, "servers": [k[0] for k in kinds], "lists": [
        {"id": "customer", "add": f"{address}/lab", "device": lab.phone, "expect": lab.expect("S-UI")},
        {"id": "ended", "add": f"{address}/lab-ended", "device": lab.phone, "expect": {"failure": "Rejected 400"}},
        # Its own template: a `select` of "Auto" and every server, an `url-test`, GEOIP,Private and MATCH.
        # Of the kinds the app does not carry it writes Hysteria there and no naive (clashService.go).
        clash(f"{address}/lab?format=clash", lab.phone, lab.expect("S-UI"), [k[0] for k in kinds if k[0] != "naive"], [
            group("Proxy", "SELECT", "Auto", "*"), group("Auto", "FASTEST", "*")], whole=True),
    ]}


# ---- 3x-ui (Xray) ----------------------------------------------------------------------------------------------------


def amneziawg_server(subnet, third):
    """The server block of 3x-ui's page: as it fills one in by itself ([third], version 3.1), or by its "AWG 2.0" preset."""
    private, public = wireguard_keys()
    return {
        "privateKey": private, "publicKey": public, "subnetIp": subnet, "subnetCidr": 24, "primaryDns": "8.8.8.8",
        "secondaryDns": "8.8.4.4", "externalInterface": "", "kernelMode": False, "ipv6Enabled": False, "ipv6Subnet": "",
        "ipv6ExternalInterface": "", "jc": 4, "jmin": 50, "jmax": 200, "s1": 25, "s2": 41, "s3": 30, "s4": 16,
        "i1": "<r 128>", "i2": "", "i3": "", "i4": "", "i5": "",
        **({"h1": "100000000", "h2": "600000000", "h3": "1100000000", "h4": "1600000000",
            "headerProtectionKey": wireguard_keys()[0], "contentPaddingAddition": "16-40", "rekeyAfterTime": "110-130",
            "rekeyTimeout": "4-7", "rejectAfterTime": "170-230", "keepaliveTimeout": "10-15", "maxHandshakeAttempts": "20-35"}
           if third else
           {"h1": "100000000-100100000", "h2": "600000000-600100000", "h3": "1100000000-1100100000", "h4": "1600000000-1600100000",
            "headerProtectionKey": "", "contentPaddingAddition": "", "rekeyAfterTime": "", "rekeyTimeout": "",
            "rejectAfterTime": "", "keepaliveTimeout": "", "maxHandshakeAttempts": ""}),
        "randomTrailers": third, "disableCookies": third,
    }


def three_x_ui(lab):
    host, image = f"3x-ui.{DOMAIN}", "ghcr.io/mhsanaei/3x-ui:latest"
    version = docker("3x-ui", image, "-p", "127.0.0.1:12053:2053", "-p", "127.0.0.1:12097:2096",
                     "-p", "22001-22014:22001-22014/tcp", "-p", "22001-22014:22001-22014/udp", "-v", f"{lab.certs}:/certs:ro")
    api = Api("http://127.0.0.1:12053", host=host)
    login = until("3x-ui prints its first sign-in", 60, lambda: re.search(r"Username:\s*(\S+)\s+Password:\s*(\S+)", logs("3x-ui", 200)))
    until("3x-ui answers", 60, lambda: api.raw("GET", "/csrf-token")[0] == 200)
    token = api("GET", "/csrf-token")["obj"]
    api("POST", "/login", {"username": login[1], "password": login[2]}, headers={"X-CSRF-Token": token})
    token = api("GET", "/csrf-token")["obj"]
    key = api("POST", "/panel/api/setting/apiTokens/create", {"name": "lab", "scope": "admin", "expiresAt": 0},
              headers={"X-CSRF-Token": token})["obj"]["token"]
    api = Api("http://127.0.0.1:12053", host=host, headers={"Authorization": f"Bearer {key}"})
    says = lab.says("3x-ui")
    settings = api("POST", "/panel/api/setting/all")["obj"]
    settings.update(subClashEnable=True, subClashPath="/clash/", subEnable=True, subPath="/sub/", subTitle=says["name"], subSupportUrl=says["support"], subProfileMode="custom", subProfileUrl=says["page"],
                    subAnnounce=says["announce"], subUpdates=type(settings.get("subUpdates", 1))(says["interval"]))
    api("POST", "/panel/api/setting/update", settings)
    private, public = x25519()
    reality = {"security": "reality", "realitySettings": {
        "show": False, "xver": 0, "target": f"{REALITY_SITE}:443", "serverNames": [REALITY_SITE], "privateKey": private,
        "shortIds": ["0123456789abcdef"], "settings": {"publicKey": public, "fingerprint": "chrome", "serverName": "", "spiderX": "/"}}}

    def tls(*alpn):
        return {"security": "tls", "tlsSettings": {
            "serverName": host, "alpn": list(alpn), "certificates": [{"certificateFile": "/certs/self.pem", "keyFile": "/certs/self.key"}],
            "settings": {"fingerprint": "chrome", "pinnedPeerCertSha256": [lab.pin]}}}

    pair = api("GET", "/panel/api/server/getNewVlessEnc")["obj"]
    enc = next(a for a in pair["auths"] if "mlkem" in json.dumps(a).lower())
    ss_key = b64(secrets.token_bytes(16))
    kinds = [
        ("vless-reality", "vless", {"decryption": "none"}, {"network": "tcp", **reality}),
        ("vless-xhttp-reality", "vless", {"decryption": "none"}, {"network": "xhttp", "xhttpSettings": {"path": "/lab", "mode": "auto"}, **reality}),
        ("vless-ws", "vless", {"decryption": "none"}, {"network": "ws", "wsSettings": {"path": "/ws"}, **tls("http/1.1")}),
        ("vless-grpc", "vless", {"decryption": "none"}, {"network": "grpc", "grpcSettings": {"serviceName": "lab"}, **tls("h2")}),
        ("vless-encryption", "vless", {"decryption": enc["decryption"], "encryption": enc["encryption"]}, {"network": "tcp", "security": "none"}),
        ("trojan", "trojan", {}, {"network": "tcp", **tls("h2", "http/1.1")}),
        ("vmess-ws", "vmess", {}, {"network": "ws", "wsSettings": {"path": "/vm"}, **tls("http/1.1")}),
        ("ss-2022", "shadowsocks", {"method": "2022-blake3-aes-128-gcm", "password": ss_key, "network": "tcp,udp"},
         {"network": "tcp", "security": "none"}),
        ("hysteria2", "hysteria", {"version": 2}, {"network": "hysteria", **tls("h3"), "hysteriaSettings": {"version": 2, "udpIdleTimeout": 60},
                                                  "finalmask": {"udp": [{"type": "salamander", "settings": {"password": "lab-obfs"}}]}}),
        # What its page fills in for a new TUIC inbound, with the certificate's files.
        ("tuic", "tuic", {"server": {
            "certificate": "/certs/self.pem", "private_key": "/certs/self.key", "congestion_control": "bbr", "alpn": ["h3", "spdy/3.1"],
            "udp_relay_mode": "native", "zero_rtt_handshake": True, "log_level": "info", "max_idle_time": 15,
            "authentication_timeout": 3, "max_udp_relay_packet_size": 1500, "sni": ""}}, {}),
        ("wireguard", "wireguard", {"mtu": 1420, "secretKey": wireguard_keys()[0], "peers": [], "subnetIp": "10.0.0.0",
                                    "subnetCidr": 24}, {}),
        ("amneziawg", "amneziawg", {"server": amneziawg_server("10.8.1.0", True)}, {}),
        ("amneziawg-2", "amneziawg", {"server": amneziawg_server("10.8.2.0", False)}, {}),
        ("masque", "masque", {"address": ["10.14.0.1/24", "fd14::1/64"]},
         {"network": "masque", "masqueSettings": {"path": "/.well-known/masque/ip/*/*/"}, **tls("h3")}),
    ]
    ids = []
    for n, (tag, protocol, more, stream) in enumerate(kinds):
        answer = api("POST", "/panel/api/inbounds/add", {
            "enable": True, "remark": tag, "listen": "", "port": 22001 + n, "protocol": protocol, "expiryTime": 0, "total": 0,
            "settings": {"clients": [], **more}, "streamSettings": stream,
            "sniffing": {"enabled": False, "destOverride": ["http", "tls"]}})
        ids.append(answer["obj"]["id"])
        if protocol == "tuic":
            # Its tuic link has no place for a certificate's pin. A seller whose certificate is one it signed
            # itself gives the inbound a host that waives the check.
            api("POST", "/panel/api/hosts/add", {"inboundIds": [ids[-1]], "remark": tag, "security": "same", "allowInsecure": True})
    ended = int(time.time()) - 86400
    for name, expiry in (("lab", lab.expires), ("lab-ended", ended)):
        api("POST", "/panel/api/clients/add", {"inboundIds": ids, "client": {
            "email": name, "subId": f"{name}-0123456789", "flow": "xtls-rprx-vision", "totalGB": lab.total, "expiryTime": expiry * 1000,
            "limitIp": 0, "limitHwid": 1 if name == "lab" else 0, "tgId": 0, "enable": True}})
    api("POST", "/panel/api/setting/restartPanel")
    time.sleep(8)
    until("3x-ui is back", 60, lambda: api.raw("GET", "/csrf-token")[0] == 200)
    address = f"https://{host}:{FRONT_PORT}/sub"
    return {"version": version, "host": host, "port": 12097, "servers": [k[0] for k in kinds], "lists": [
        {"id": "customer", "add": f"{address}/lab-0123456789", "device": lab.phone, "expect": lab.expect("3x-ui")},
        {"id": "second device", "add": f"{address}/lab-0123456789", "device": lab.second_phone, "expect": {"refused": "LimitReached"}},
        {"id": "ended", "add": f"{address}/lab-ended-0123456789", "device": lab.phone, "expect": lab.expect("3x-ui", expires=ended)},
        # One `select` and MATCH: nothing to go by. Its Clash lists have no MASQUE.
        clash(f"https://{host}:{FRONT_PORT}/clash/lab-0123456789", lab.phone, lab.expect("3x-ui"),
              [k[0] for k in kinds if k[0] != "masque"]),
    ]}


# ---- Remnawave (Xray on a node of its own) ---------------------------------------------------------------------------


def remnawave_template(rules):
    """Our Mihomo template. The panel adds its servers under `proxies` and to every group that does not refuse them."""
    return f"""mode: rule
proxies:
proxy-groups:
  - name: Lab
    type: select
    proxies: [Fastest, Spare, DIRECT]
    remnawave: {{include-proxies: false}}
  - name: Fastest
    type: url-test
    url: https://www.gstatic.com/generate_204
    interval: 300
    proxies:
  - name: Spare
    type: fallback
    url: https://www.gstatic.com/generate_204
    interval: 300
    proxies:
  - name: Sites
    type: select
    proxies: [Lab, DIRECT]
    remnawave: {{include-proxies: false}}
rule-providers:
  lab-sites:
    type: http
    behavior: domain
    format: text
    url: "{rules}"
    interval: 86400
    path: ./lab-sites.txt
rules:
  - RULE-SET,lab-sites,Sites
  - DOMAIN-SUFFIX,github.com,Sites
  - GEOIP,private,DIRECT,no-resolve
  - MATCH,Lab
"""


def remnawave(lab):
    host = f"remnawave.{DOMAIN}"
    run("docker", "network", "create", "remnawave", check=False)
    net = ("--network", "remnawave")
    env = {
        "APP_PORT": "3000", "METRICS_PORT": "3001", "API_INSTANCES": "1", "APP_SECRET": secrets.token_hex(64),
        "DATABASE_URL": "postgresql://postgres:postgres@rw-db:5432/postgres", "REDIS_SOCKET": "/var/run/valkey/valkey.sock",
        "IS_TELEGRAM_NOTIFICATIONS_ENABLED": "false", "PANEL_DOMAIN": host, "FRONT_END_DOMAIN": "*", "SUB_PUBLIC_DOMAIN": f"{host}/api/sub",
        "METRICS_USER": "lab", "METRICS_PASS": secrets.token_hex(16), "WEBHOOK_ENABLED": "false",
        "BANDWIDTH_USAGE_NOTIFICATIONS_ENABLED": "false", "NOT_CONNECTED_USERS_NOTIFICATIONS_ENABLED": "false",
        "EXPIRATION_NOTIFICATIONS_ENABLED": "false", "EXPORT_TO_STREAM_ENABLED": "false", "SHORT_UUID_METHOD": "nanoid",
        "SHORT_UUID_LENGTH": "16", "SERVICE_SNI_VERIFICATION": "true",
    }
    docker("rw-db", "postgres:18.4", *net, "-e", "POSTGRES_USER=postgres", "-e", "POSTGRES_PASSWORD=postgres", "-e", "POSTGRES_DB=postgres")
    docker("rw-redis", "valkey/valkey:9-alpine", *net, "-v", "rw-sock:/var/run/valkey", command=(
        "valkey-server", "--save", "", "--appendonly", "no", "--maxmemory-policy", "noeviction", "--loglevel", "warning",
        "--unixsocket", "/var/run/valkey/valkey.sock", "--unixsocketperm", "777", "--port", "0"))
    until("Postgres is ready", 60, lambda: "accepting" in run("docker", "exec", "rw-db", "pg_isready", "-U", "postgres"))
    docker("rw-panel", "remnawave/backend:latest", *net, "-p", "127.0.0.1:12300:3000", "-v", "rw-sock:/var/run/valkey",
           *[a for k, v in env.items() for a in ("-e", f"{k}={v}")])
    api = Api("http://127.0.0.1:12300", host=host, headers={
        "X-Remnawave-Client-Type": "browser", "x-forwarded-proto": "https", "x-forwarded-for": "192.0.2.10"})
    until("Remnawave answers", 120, lambda: api.raw("GET", "/api/auth/status")[0] == 200)
    password = "Aa1" + secrets.token_hex(16)
    api.headers["Authorization"] = "Bearer " + api("POST", "/api/auth/register", {"username": "lab", "password": password})["response"]["accessToken"]
    private, _ = x25519()

    def reality(network, **more):
        return {"network": network, "security": "reality", **more, "realitySettings": {
            "show": False, "xver": 0, "target": f"{REALITY_SITE}:443", "serverNames": [REALITY_SITE], "privateKey": private,
            "shortIds": ["0123456789abcdef"]}}

    def tls(network, *alpn, **more):
        return {"network": network, "security": "tls", **more, "tlsSettings": {
            "alpn": list(alpn), "certificates": [{"certificateFile": "/certs/self.pem", "keyFile": "/certs/self.key"}]}}

    kinds = [
        ("vless-reality", "vless", {"decryption": "none"}, reality("raw")),
        ("vless-xhttp-reality", "vless", {"decryption": "none"}, reality("xhttp", xhttpSettings={"path": "/lab", "mode": "auto"})),
        ("vless-ws", "vless", {"decryption": "none"}, tls("ws", "http/1.1", wsSettings={"path": "/ws"})),
        ("trojan", "trojan", {}, tls("raw", "h2", "http/1.1")),
        ("ss", "shadowsocks", {"network": "tcp,udp"}, None),
        ("hysteria2", "hysteria", {"version": 2}, tls("hysteria", "h3", hysteriaSettings={"version": 2})),
    ]
    profile = api("POST", "/api/config-profiles", {"name": "Lab", "config": {
        "log": {"loglevel": "warning"},
        "inbounds": [{"tag": tag, "port": 23001 + n, "listen": "0.0.0.0", "protocol": protocol, "settings": {"clients": [], **more},
                      **({"streamSettings": stream} if stream else {})} for n, (tag, protocol, more, stream) in enumerate(kinds)],
        "outbounds": [{"tag": "DIRECT", "protocol": "freedom"}, {"tag": "BLOCK", "protocol": "blackhole"}],
        "routing": {"rules": []}}})["response"]
    inbounds = {i["tag"]: i["uuid"] for i in profile["inbounds"]}
    key = api("GET", "/api/keygen")["response"]
    docker("rw-node", "remnawave/node:latest", *net, "--cap-add", "NET_ADMIN", "-p", "23001-23006:23001-23006/tcp",
           "-p", "23001-23006:23001-23006/udp", "-v", f"{lab.certs}:/certs:ro", "-e", "NODE_PORT=2222",
           "-e", f"SECRET_KEY={key.get('pubKey') or key.get('secretKey')}")
    api("POST", "/api/nodes", {"name": "lab-node", "address": "rw-node", "port": 2222, "countryCode": "XX", "configProfile": {
        "activeConfigProfileUuid": profile["uuid"], "activeInbounds": list(inbounds.values())}})
    for n, (tag, _, _, stream) in enumerate(kinds):
        pinned = {"sni": host, "pinnedPeerCertSha256": lab.pin} if stream and stream["security"] == "tls" else {}
        api("POST", "/api/hosts", {"inbound": {"configProfileUuid": profile["uuid"], "configProfileInboundUuid": inbounds[tag]},
                                   "remark": tag, "address": host, "port": 23001 + n, **pinned})
    squad = api("GET", "/api/internal-squads")["response"]["internalSquads"][0]["uuid"]
    api("PATCH", "/api/internal-squads", {"uuid": squad, "inbounds": list(inbounds.values())})
    # A second look: a Mihomo template of ours, which a squad of its own is given.
    template = api("POST", "/api/subscription-templates", {"name": "Lab groups", "templateType": "MIHOMO"})["response"]["uuid"]
    api("PATCH", "/api/subscription-templates", {"uuid": template, "encodedTemplateYaml": b64(
        remnawave_template(f"https://{host}:{FRONT_PORT}{SET_PATH}"))})
    external = api("POST", "/api/external-squads", {"name": "Lab groups"})["response"]["uuid"]
    api("PATCH", "/api/external-squads", {"uuid": external, "templates": [{"templateUuid": template, "templateType": "MIHOMO"}]})
    says = lab.says("Remnawave")
    settings = api("GET", "/api/subscription-settings")["response"]
    api("PATCH", "/api/subscription-settings", {
        "uuid": settings["uuid"], "hwidSettings": {"enabled": True, "fallbackDeviceLimit": 1, "maxDevicesAnnounce": "Only one device."},
        "customResponseHeaders": {
            "profile-title": f"rwEncodeBase64:{says['name']}", "support-url": says["support"], "profile-web-page-url": says["page"],
            "profile-update-interval": str(says["interval"]), "announce": f"rwEncodeBase64:{says['announce']}"}})
    short = {}
    for name, expiry in (("lab", lab.expires), ("lab-ended", int(time.time()) + 20), ("lab-groups", lab.expires)):
        short[name] = api("POST", "/api/users", {
            **({"externalSquadUuid": external} if name == "lab-groups" else {}),
            "username": name, "trafficLimitBytes": lab.total, "expireAt": time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime(expiry)),
            "hwidDeviceLimit": 1, "activeInternalSquads": [squad]})["response"]["shortUuid"]
    until("Remnawave's node is up", 90, lambda: api("GET", "/api/nodes")["response"][0].get("isConnected"))
    # Lines that say so stand in such a customer's list then, in place of the servers.
    until("Remnawave has closed the ended customer", 120, lambda: api("GET", "/api/users/by-username/lab-ended")["response"]["status"] == "EXPIRED")
    version = api("GET", "/api/system/metadata")["response"]["version"]
    node_version = (api("GET", "/api/nodes")["response"][0].get("versions") or {}).get("node") or "?"
    address = f"https://{host}:{FRONT_PORT}/api/sub"
    return {"version": f"{version}, node {node_version}", "host": host, "port": 12300, "servers": [k[0] for k in kinds], "lists": [
        {"id": "customer", "add": f"{address}/{short['lab']}", "device": lab.phone, "expect": lab.expect("Remnawave")},
        {"id": "second device", "add": f"{address}/{short['lab']}", "device": lab.second_phone, "expect": {"refused": "LimitReached"}},
        {"id": "ended", "add": f"{address}/{short['lab-ended']}", "device": lab.phone, "expect": {"refused": "Ended"}},
        # Its Mihomo template says `mode: global`: nothing to go by.
        clash(f"{address}/{short['lab']}/mihomo", lab.phone, lab.expect("Remnawave"), [k[0] for k in kinds]),
        {**clash(f"{address}/{short['lab-groups']}/mihomo", lab.phone, lab.expect("Remnawave"), [k[0] for k in kinds], [
            group("Lab", "SELECT", "Fastest", "Spare", "DIRECT"), group("Fastest", "FASTEST", "*"),
            group("Spare", "FIRST_ALIVE", "*"), group("Sites", "SELECT", "Lab", "DIRECT")], whole=True, sets=1),
         "id": "clash groups"},
    ]}


# ---- RosPanel (Xray, and the ports of its machine) --------------------------------------------------------------------


def rospanel(lab):
    host, image = f"rospanel.{DOMAIN}", "ghcr.io/appsganin/rospanel:latest"
    data = os.path.join(lab.work, "rospanel")
    run("sudo", "rm", "-rf", data)
    os.makedirs(os.path.join(data, "certs"), exist_ok=True)
    # A panel nobody could give a certificate serves one it signed itself, and pins it in every link. Ours is in
    # its place from the start, so that this script knows whom it talks to.
    for ours, theirs in (("self.pem", "cert.pem"), ("self.key", "key.pem")):
        shutil.copy(lab.path(ours), os.path.join(data, "certs", theirs))
    # It opens its ports itself, 80 and 443 first, and rules the firewall in front of them: on a network of its own
    # they are its alone. The runner's own 443 was taken once, and it waited for that port without end.
    run("docker", "network", "create", "--subnet", ROSPANEL_NET, "rospanel", check=False)
    version = docker("rospanel", image, "--network", "rospanel", "--ip", ROSPANEL_ADDRESS, "--cap-add", "NET_ADMIN",
                     "--device", "/dev/net/tun", "-e", f"ROSPANEL_HOST={host}", "-v", f"{data}:/data")
    ca = lab.path("self.pem")
    page = Api(f"https://{host}/rospanel", ca=ca, headers={"X-RosPanel-CSRF": "1"})
    until("RosPanel answers", 120, lambda: page.raw("GET", "/api/branding")[0] == 200)
    page("POST", "/api/login", {"username": "admin", "password": "admin"})
    page("POST", "/api/setup/password", {"password": "Aa1-" + secrets.token_urlsafe(18)})
    page("POST", "/api/setup/timezone", {"timezone": "UTC"})
    page("POST", "/api/setup/finish", {})
    says = lab.says("RosPanel")
    words = page("GET", "/api/settings")
    words.update(sub_title=says["name"], sub_announce=says["announce"], sub_update_interval=says["interval"])
    page("POST", "/api/settings/subscription", {k: v for k, v in words.items() if k.startswith("sub_") and k not in (
        "sub_dpi", "sub_apps", "sub_wizard_apps")})
    page("POST", "/api/settings/api-path", {"enabled": True})
    made = page("POST", "/api/apikeys", {"name": "lab", "full_access": True})
    api = Api(made["base_url"].rstrip("/").removesuffix("/v1"), ca=ca, headers={"Authorization": f"Bearer {made['key']['raw_key']}"})
    api("PATCH", "/v1/settings", {"hwid_enabled": True, "hwid_fallback_limit": 1, "hwid_require": False,
                                  "trusted_nets": ["127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12"]})
    reality = {"security": "reality", "reality_dest": REALITY_SITE, "sni": REALITY_SITE, "fp": "chrome"}
    kinds = [
        ("vless-ws", {"protocol": "vless", "transport": "ws", "security": "tls", "path": "/ws"}),
        ("vless-httpupgrade", {"protocol": "vless", "transport": "httpupgrade", "security": "tls", "path": "/up"}),
        ("vless-grpc-reality", {"protocol": "vless", "transport": "grpc", "service_name": "lab", **reality}),
        ("trojan", {"protocol": "trojan", "transport": "tcp", "security": "tls"}),
        ("ss-2022", {"protocol": "shadowsocks", "method": "2022-blake3-aes-128-gcm"}),
        ("hysteria2-obfs", {"protocol": "hysteria2", "regen_obfs": True}),
    ]
    refused = []
    for n, (tag, inbound) in enumerate(kinds):
        try:
            api("POST", "/v1/servers/0/inbounds", {"enabled": True, "name": tag, "port": 24001 + n, **inbound})
        except LabError as e:
            refused.append(f"{tag}: {e}")
    if refused:
        raise LabError("; ".join(refused) + " | the catalogue: " + json.dumps(api("GET", "/v1/inbounds/catalog"))[:1500])
    # Plain WireGuard has no line in a list: the customer downloads its file from their page.
    wireguard = api("POST", "/v1/servers/0/inbounds", {"enabled": True, "name": "wireguard", "port": 24001 + len(kinds),
                                                       "protocol": "wg"})["data"]["id"]
    people, ended = {}, int(time.time()) + 60
    for name, expiry in (("lab", lab.expires), ("lab-ended", ended)):
        people[name] = api("POST", "/v1/users", {"name": name, "data_limit": lab.total, "expire_at": expiry, "hwid_limit": 1})["data"]
    # It hands each app the lanes it knows that app to read: its own ones and ours, by the names in this app's list.
    status, _, lines = listed(Api(f"https://{host}", ca=ca), urllib.parse.urlsplit(people["lab"]["sub_url"]).path, lab.phone)
    named = {urllib.parse.unquote(line.rsplit("#", 1)[1]): line.split(":", 1)[0] for line in lines if "#" in line}
    print("RosPanel's lanes for this app, its own and ours:", named)
    missing = [tag for tag, _ in kinds if tag not in named]
    if missing:
        raise LabError(f"opened, and not in the customer's list: {missing}; the list: {status}, {lines[:3]}")

    def address(name):
        return people[name]["sub_url"].replace(f"https://{host}", f"https://{host}:{FRONT_PORT}", 1)

    expect = lab.expect("RosPanel", page=people["lab"]["sub_url"])
    expect.pop("support")  # Its support address is its Telegram bot's, and the lab has none.
    return {"version": version, "host": host, "port": 443, "tls": True,
            "servers": [n for n, scheme in named.items() if scheme in CARRIED_SCHEMES],
            "leftOut": [n for n, scheme in named.items() if scheme not in CARRIED_SCHEMES], "lists": [
        {"id": "customer", "add": address("lab"), "device": lab.phone, "expect": expect},
        {"id": "second device", "add": address("lab"), "device": lab.second_phone, "expect": {"refused": "LimitReached"}},
        {"id": "ended", "add": address("lab-ended"), "device": lab.phone,
         "expect": {**expect, "expires": ended, "page": people["lab-ended"]["sub_url"]}},
        # Out of the box the panel fills a third party's Mihomo template (0001_init.sql, sub_routing_mihomo):
        # its groups are not ours to name. It writes no HTTPUpgrade for Clash.
        clash(f"{address('lab')}?format=clash", lab.phone, expect,
              [n for n, scheme in named.items() if scheme in CARRIED_SCHEMES and n != "vless-httpupgrade"], "any"),
        # The file names no server: the app shows the host.
        {"id": "wireguard file", "add": f"{address('lab')}/wg/{wireguard}.conf", "device": lab.phone, "expect": {}, "servers": [host]},
    ]}


# ---- Marzban (Xray) --------------------------------------------------------------------------------------------------


def newer_core(lab):
    """Xray's newest release beside Marzban, where `marzban core-update` puts it.

    The image's own is 24.12.31. It looks for the padding of XHTTP's requests where no client has put it since
    25.1.30, and answers every one of them with an error. With a core from 25.8.29 on, which prints a key in other words,
    the panel takes no REALITY inbound that leaves its `publicKey` out.
    """
    image = KNOWN_GOOD.get("marzban-core", "ghcr.io/xtls/xray-core:latest")
    folder = os.path.join(lab.work, "marzban-core")
    os.makedirs(folder, exist_ok=True)
    run("docker", "rm", "-f", "marzban-core", check=False)
    run("docker", "pull", "-q", image)
    run("docker", "create", "--name", "marzban-core", image)
    run("docker", "cp", "marzban-core:/usr/local/bin/xray", os.path.join(folder, "xray"))
    run("docker", "rm", "marzban-core")
    IMAGES["marzban-core"] = json.loads(run("docker", "image", "inspect", image))[0]["RepoDigests"][0]
    return folder


def marzban(lab):
    host, image = f"marzban.{DOMAIN}", "gozargah/marzban:latest"
    says, password = lab.says("Marzban"), secrets.token_urlsafe(16)
    settings = {
        "UVICORN_PORT": "12800", "SUDO_USERNAME": "lab", "SUDO_PASSWORD": password,
        "XRAY_SUBSCRIPTION_URL_PREFIX": f"https://{host}:{FRONT_PORT}", "SUB_PROFILE_TITLE": says["name"],
        "SUB_SUPPORT_URL": says["support"], "SUB_UPDATE_INTERVAL": str(says["interval"]),
        "XRAY_EXECUTABLE_PATH": "/var/lib/marzban/xray-core/xray",
    }
    # On the machine's own network, as its installer puts it: without a certificate it answers this machine alone.
    docker("marzban", image, "--network", "host", "-v", f"{lab.certs}:/certs:ro",
           "-v", f"{newer_core(lab)}:/var/lib/marzban/xray-core:ro", *[a for k, v in settings.items() for a in ("-e", f"{k}={v}")])
    api = Api("http://127.0.0.1:12800", host=host)
    api.headers["Authorization"] = "Bearer " + until("Marzban lets its admin in", 90, lambda: api(
        "POST", "/api/admin/token", form={"username": "lab", "password": password})["access_token"])
    version = api("GET", "/api/system")["version"]
    private, public = x25519()

    def reality(network, **more):
        return {"network": network, "security": "reality", **more, "realitySettings": {
            "show": False, "xver": 0, "dest": f"{REALITY_SITE}:443", "serverNames": [REALITY_SITE], "privateKey": private,
            "publicKey": public, "shortIds": ["0123456789abcdef"]}}

    def tls(network, **more):
        return {"network": network, "security": "tls", **more, "tlsSettings": {
            "certificates": [{"certificateFile": "/certs/self.pem", "keyFile": "/certs/self.key"}]}}

    kinds = [
        ("vless-reality", "vless", {"decryption": "none"}, reality("tcp")),
        ("vless-grpc-reality", "vless", {"decryption": "none"}, reality("grpc", grpcSettings={"serviceName": "lab"})),
        ("vless-xhttp-reality", "vless", {"decryption": "none"}, reality("xhttp", xhttpSettings={"path": "/lab", "mode": "auto"})),
        ("vmess-ws", "vmess", {}, {"network": "ws", "security": "none", "wsSettings": {"path": "/vm"}}),
        ("ss", "shadowsocks", {"network": "tcp,udp"}, None),
        # Read and not dialled: this panel's links have no place for a certificate's pin, and ours is one it signed itself.
        ("tls-vless-ws", "vless", {"decryption": "none"}, tls("ws", wsSettings={"path": "/ws"})),
        ("tls-trojan", "trojan", {}, tls("tcp")),
    ]
    api("PUT", "/api/core/config", {
        "log": {"loglevel": "warning"},
        "inbounds": [{"tag": tag, "listen": "0.0.0.0", "port": 24001 + n, "protocol": protocol, "settings": {"clients": [], **more},
                      **({"streamSettings": stream} if stream else {})} for n, (tag, protocol, more, stream) in enumerate(kinds)],
        "outbounds": [{"tag": "DIRECT", "protocol": "freedom"}, {"tag": "BLOCK", "protocol": "blackhole"}],
        "routing": {"rules": []}})
    api("PUT", "/api/hosts", {tag: [{"remark": tag, "address": host}] for tag, *_ in kinds})
    ended, lists = int(time.time()) - 86400, []
    for name, expiry in (("lab", lab.expires), ("lab-ended", ended)):
        address = api("POST", "/api/user", {
            "username": name, "status": "active", "expire": expiry, "data_limit": lab.total, "data_limit_reset_strategy": "no_reset", "inbounds": {},
            "proxies": {"vless": {"flow": "xtls-rprx-vision"}, "vmess": {}, "trojan": {}, "shadowsocks": {"method": "chacha20-ietf-poly1305"}},
        })["subscription_url"]
        # The provider's site is the customer's own page there. It has no notice to send.
        expect = lab.expect("Marzban", expires=expiry, page=address)
        del expect["announce"]
        lists.append({"id": "customer" if name == "lab" else "ended", "add": address, "device": lab.phone, "expect": expect})
        if name == "lab":
            # templates/clash/default.yml says `mode: Global`; clash.py writes no XHTTP.
            lists.append(clash(f"{address}/clash-meta", lab.phone, {**expect, "page": f"{address}/clash-meta"},
                               [k[0] for k in kinds if "xhttp" not in k[0]]))
    return {"version": version, "host": host, "port": 12800, "servers": [k[0] for k in kinds], "dial": "^(?!tls-)", "lists": lists}


TITLES = {"s-ui": "S-UI", "3x-ui": "3x-ui", "remnawave": "Remnawave", "rospanel": "RosPanel", "marzban": "Marzban"}
PANELS = {"s-ui": s_ui, "3x-ui": three_x_ui, "remnawave": remnawave, "rospanel": rospanel, "marzban": marzban}


# ---- the HTTPS in front of the lists ---------------------------------------------------------------------------------


def front(work):
    """What a seller has before the panel: HTTPS on a name, passed on to the panel's own port as it is."""
    routes = json.load(open(os.path.join(work, "front.json")))
    hop = {"connection", "keep-alive", "transfer-encoding", "te", "trailer", "upgrade", "proxy-authenticate", "content-length"}

    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def do_GET(self):
            if self.path in FILES:
                body = FILES[self.path].encode()
                self.send_response(200)
                self.send_header("Content-Type", "text/plain")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                return self.wfile.write(body)
            name = (self.headers.get("Host") or "").split(":")[0]
            if name not in routes:
                return self.send_error(421)
            port, tls = routes[name]
            con = (http.client.HTTPSConnection(name, port, timeout=30, context=ssl._create_unverified_context()) if tls
                   else http.client.HTTPConnection("127.0.0.1", port, timeout=30))
            with contextlib.closing(con):
                headers = {k: v for k, v in self.headers.items() if k.lower() not in hop}
                headers.update({"X-Forwarded-Proto": "https", "X-Forwarded-For": self.client_address[0], "X-Forwarded-Host": name})
                con.request("GET", self.path, headers=headers)
                r = con.getresponse()
                body = r.read()
                self.send_response_only(r.status)
                for k, v in r.getheaders():
                    if k.lower() not in hop:
                        self.send_header(k, v)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

        def log_message(self, *_):
            pass

    server = http.server.ThreadingHTTPServer(("0.0.0.0", FRONT_PORT), Handler)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(os.path.join(work, "certs", "lab.pem"), os.path.join(work, "certs", "lab.key"))
    server.socket = context.wrap_socket(server.socket, server_side=True)
    server.serve_forever()


# ---- up --------------------------------------------------------------------------------------------------------------


def own_address():
    with contextlib.closing(socket.socket(socket.AF_INET, socket.SOCK_DGRAM)) as s:
        s.connect(("192.0.2.1", 9))
        return s.getsockname()[0]


def listed(api, path, device):
    """A list as the app is given it: the status, the headers and the lines."""
    status, headers, raw = api.raw("GET", path, headers={
        "User-Agent": "Ghostlane/1.0.566 (olcbox)", "Accept": "*/*", "x-hwid": device, "x-device-os": "Linux", "x-ver-os": "24.04",
        "x-device-model": "lab"})
    text = raw.decode(errors="replace").strip()
    with contextlib.suppress(ValueError):
        text = base64.b64decode(text + "=" * (-len(text) % 4), validate=True).decode()
    return status, headers, text.splitlines()


def peek(entry, item, ca):
    """The list as it comes, for the log: which lines there are, and which headers. And how many of its lines are of a
    scheme the app does not open: a panel may write one server in several forms, as S-UI does for naive."""
    u = urllib.parse.urlsplit(item["add"])
    path = f"{u.path}?{u.query}" if u.query else u.path
    status, headers, lines = listed(Api(f"{u.scheme}://{u.netloc}", ca=ca), path, item["device"])
    print(f"\n== {entry['panel']} {entry['version']}, {item['id']}: {status}")
    for k, v in headers.items():
        if k.lower() not in ("date", "server", "content-length", "vary", "connection"):
            print(f"   {k}: {v[:200]}")
    # A Clash list is a document: its groups and rules stand after the servers.
    for line in lines[:200 if item["id"].startswith("clash") else 30]:
        print("   |", line[:330])
    if item["id"] == "customer":
        entry["leftOutLines"] = sum("://" in line and line.split("://")[0] not in CARRIED_SCHEMES for line in lines)


def start(lab, name):
    """One panel, set up: from its newest image, or from the one it last worked with when the newest does not come up."""
    began = time.time()
    kept = json.load(open(os.path.join(HERE, "known-good.json"))).get(name, {})
    entry = {"version": "?", "host": None, "port": None, "servers": [], "lists": []}
    for newest in (True, False):
        if newest and lab.known_good or not newest and not kept:
            continue
        KNOWN_GOOD.update({} if newest else kept)
        try:
            entry.update(PANELS[name](lab))
            entry["newest"] = newest
            entry.pop("error", None)
            break
        except Exception as e:  # noqa: BLE001 - a panel that does not start is a row of the table, and the others go on
            entry["trouble"] = entry["error"] = f"{type(e).__name__}: {e}"
            traceback.print_exc()
            print("Who listens here:", run("sudo", "ss", "-Hltnp", check=False)[-3000:])
            for box in run("docker", "ps", "-a", "--format", "{{.Names}}").split():
                if box == name or (name == "remnawave" and box.startswith("rw-")):
                    print(f"--- [{box}]", logs(box, 25))
    entry["leftOut"] = [t for t in entry["servers"] if t in NOT_CARRIED] + entry.get("leftOut", [])
    entry["servers"] = [t for t in entry["servers"] if t not in NOT_CARRIED]
    entry.update(panel=name, title=TITLES[name], seconds=round(time.time() - began))
    return entry


def shut_the_outside():
    """No panel and no server of one is reachable from outside: the machine's way out lets no new connection in.

    Their first passwords are the ones every copy ships with. The machine's own connections, to itself and
    outwards, do not pass here. The rule stands in the table a packet meets before the machine's firewall and
    Docker's, where a panel that opened ports of the machine would open them behind it. Before the first
    container, and a machine that cannot do it starts none.
    """
    way_out = re.search(r" dev (\S+)", run("ip", "-4", "route", "get", "1.1.1.1"))[1]
    for tables in ("iptables", "ip6tables"):
        run("sudo", tables, "-t", "mangle", "-I", "PREROUTING", "-i", way_out, "-m", "conntrack", "--ctstate", "NEW", "-j", "DROP")


def outside_is_shut():
    """What [shut_the_outside] put there still comes first, whatever the panels did with the machine's network since."""
    for tables in ("iptables", "ip6tables"):
        rules = [r for r in run("sudo", tables, "-t", "mangle", "-S", "PREROUTING").splitlines() if r.startswith("-A")]
        if not rules or "--ctstate NEW -j DROP" not in rules[0]:
            raise LabError(f"{tables}: the outside is open again: {rules[:3]}")


def up(args):
    work = os.path.abspath(args.work)
    os.makedirs(work, exist_ok=True)
    shut_the_outside()
    names = args.panels or list(PANELS)
    lab = Lab(work)
    lab.known_good = args.known_good
    hosts = [f"{n}.{DOMAIN}" for n in PANELS]
    lab.certificates(hosts)
    table = "".join(f"{ROSPANEL_ADDRESS if n == 'rospanel' else own_address()} {n}.{DOMAIN}\n" for n in PANELS)
    subprocess.run(["sudo", "tee", "-a", "/etc/hosts"], input=table, text=True, stdout=subprocess.DEVNULL, check=True)
    # Every list is asked for at the front, which stands on the runner: its port at RosPanel's address leads there.
    run("sudo", "iptables", "-t", "nat", "-I", "OUTPUT", "-p", "tcp", "-d", ROSPANEL_ADDRESS, "--dport", str(FRONT_PORT),
        "-j", "REDIRECT", "--to-ports", str(FRONT_PORT))
    with concurrent.futures.ThreadPoolExecutor(len(names)) as pool:
        entries = list(pool.map(lambda name: start(lab, name), names))
    outside_is_shut()
    with open(os.path.join(work, "front.json"), "w") as f:
        json.dump({e["host"]: (e["port"], e.get("tls", False)) for e in entries if e["port"]}, f)
    log = open(os.path.join(work, "front.log"), "w")
    subprocess.Popen([sys.executable, os.path.abspath(__file__), "--front", "--work", work], stdout=log, stderr=log, start_new_session=True)
    until("the front listens", 15, lambda: socket.create_connection(("127.0.0.1", FRONT_PORT), 2).close() or True)
    for entry in entries:
        # Folded in the job's log: the table is what is read first.
        print(f"::group::{entry['panel']} {entry['version']}: its lists as they come")
        for item in entry["lists"]:
            with contextlib.suppress(OSError, http.client.HTTPException):
                peek(entry, item, lab.path("ca.pem"))
        print("::endgroup::", flush=True)
    with open(os.path.join(work, "lab.json"), "w") as f:
        json.dump({"panels": entries}, f, indent=1, ensure_ascii=False)
    for e in entries:
        print(f"{e['panel']} {e['version']}: {'FAILED ' + e['error'][:600] if e.get('error') else 'up'} in {e['seconds']} s")
    print("The images:", json.dumps(IMAGES, indent=1))
    return 0


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--work", required=True)
    p.add_argument("--known-good", action="store_true", help="start each panel from known-good.json at once")
    p.add_argument("--front", action="store_true", help=argparse.SUPPRESS)
    p.add_argument("panels", nargs="*", metavar="panel")
    args = p.parse_args()
    if args.front:
        return front(args.work)
    unknown = set(args.panels) - set(PANELS)
    if unknown:
        p.error(f"no panel {', '.join(sorted(unknown))}; there are {', '.join(PANELS)}")
    return up(args)


if __name__ == "__main__":
    sys.exit(main())
