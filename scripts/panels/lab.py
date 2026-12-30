#!/usr/bin/env python3
"""The panels whose lists Ghostlane reads, in their newest release, against the
app of this commit.

  lab.py up --work <dir> [panel ...]
  lab.py judge --work <dir> --seen <dir> --client <xray-rust> [--summary <file>]
  lab.py selftest

A run has three steps, and the middle one is not this script's:

  1. up: starts each panel from its own image, sets it up through the requests
     its own pages make, adds a customer with a traffic limit, an end date and
     (where the panel has one) a device limit, and opens every kind of server
     the panel can. What the panel was told goes to <dir>/lab.json: the address
     of each list, and what the app has to make of it.
  2. The app's half: sharedUI's jvmTest LivePanelsTest adds each list as the
     app does and writes down what it read (seen.json), with the config the app
     would start the core from for every server (<n>.core.json).
  3. judge: holds what the app read against what the panel was told, then
     fetches a page through every server with the core itself. Then the panels
     are stopped, and through none of the same configs may the page come: a
     config that goes round its server proves nothing.

It runs on a machine that is thrown away afterwards: the images are other
people's, one of them manages the machine's firewall. Never on a machine that
is kept, and never beside a secret.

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
import threading
import time
import traceback
import urllib.parse
import uuid

GIB = 1024 ** 3
FRONT_PORT = 8443
DOMAIN = "panel.test"
# The site a REALITY server stands in front of: TLS 1.3, and always reachable from GitHub's machines.
REALITY_SITE = "github.com"
NOT_CARRIED = {"tuic", "anytls", "naive+https", "hysteria", "wireguard", "vpn", "masque", "tg", "http", "https"}


class LabError(Exception):
    pass


def run(*args, check=True, **kw):
    r = subprocess.run(args, capture_output=True, text=True, **kw)
    if check and r.returncode:
        raise LabError(f"{' '.join(args[:4])}: {(r.stderr or r.stdout).strip()[-600:]}")
    return r.stdout.strip()


def docker(name, image, *options, command=()):
    run("docker", "rm", "-f", name, check=False)
    run("docker", "pull", "-q", image)
    run("docker", "run", "-d", "--name", name, *options, image, *command)
    label = run("docker", "image", "inspect", image, "--format",
                '{{index .Config.Labels "org.opencontainers.image.version"}}', check=False)
    return label or "?"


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
    api = Api("http://127.0.0.1:12095/app/api", host=host)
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
        ("vmess-ws", {"type": "vmess", "transport": {"type": "ws", "path": "/vm"}}, "self"),
        ("ss-2022", {"type": "shadowsocks", "method": "2022-blake3-aes-128-gcm", "password": b64(secrets.token_bytes(16))}, None),
        ("hysteria2", {"type": "hysteria2", "obfs": {"type": "salamander", "password": "lab-obfs"}}, "self"),
        ("tuic", {"type": "tuic", "congestion_control": "bbr"}, "self"),
        ("anytls", {"type": "anytls"}, "self"),
        ("naive", {"type": "naive"}, "self"),
        ("hysteria", {"type": "hysteria", "up_mbps": 100, "down_mbps": 100, "obfs": "lab"}, "self"),
    ]
    for n, (tag, inbound, cert) in enumerate(kinds):
        save("inbounds", {"id": 0, "tag": tag, "listen": "::", "listen_port": 21001 + n, "tls_id": tls[cert] if cert else 0,
                          "addrs": [], "out_json": {}, **inbound})
    ids = {i["tag"]: i["id"] for i in api("GET", "/inbounds")["obj"]["inbounds"]}
    who, password = str(uuid.uuid4()), secrets.token_urlsafe(12)
    config = {
        "vless": {"name": "lab", "uuid": who, "flow": "xtls-rprx-vision"},
        "vmess": {"name": "lab", "uuid": who, "alterId": 0},
        "trojan": {"name": "lab", "password": password},
        "shadowsocks": {"name": "lab", "password": b64(secrets.token_bytes(32))},
        "shadowsocks16": {"name": "lab", "password": b64(secrets.token_bytes(16))},
        "hysteria": {"name": "lab", "auth_str": password},
        "hysteria2": {"name": "lab", "password": password},
        "tuic": {"name": "lab", "uuid": who, "password": password},
        "anytls": {"name": "lab", "password": password},
        "naive": {"username": "lab", "password": password},
    }
    says = lab.says("S-UI")
    for name, expiry in (("lab", lab.expires), ("lab-ended", int(time.time()) - 86400)):
        save("clients", {"id": 0, "enable": True, "name": name, "remark": says["name"], "config": config, "inbounds": list(ids.values()),
                         "links": [], "volume": lab.total, "expiry": expiry, "up": 0, "down": 0, "desc": "", "group": ""})
    save("settings", {"subUpdates": str(says["interval"]), "subCustomHeaders": "\n".join(
        [f"Support-Url: {says['support']}", f"Profile-Web-Page-Url: {says['page']}", f"Announce: base64:{b64(says['announce'])}"])}, "set")
    api("POST", "/restartApp")
    time.sleep(5)
    address = f"https://{host}:{FRONT_PORT}/sub"
    return {"version": version, "host": host, "port": 12096, "servers": [k[0] for k in kinds], "lists": [
        {"id": "customer", "add": f"{address}/lab", "device": lab.phone, "expect": lab.expect("S-UI")},
        {"id": "ended", "add": f"{address}/lab-ended", "device": lab.phone, "expect": {}},
    ]}


# ---- 3x-ui (Xray) ----------------------------------------------------------------------------------------------------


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
    settings.update(subEnable=True, subPath="/sub/", subTitle=says["name"], subSupportUrl=says["support"], subProfileUrl=says["page"],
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
    ]
    ids = []
    for n, (tag, protocol, more, stream) in enumerate(kinds):
        answer = api("POST", "/panel/api/inbounds/add", {
            "enable": True, "remark": tag, "listen": "", "port": 22001 + n, "protocol": protocol, "expiryTime": 0, "total": 0,
            "settings": {"clients": [], **more}, "streamSettings": stream,
            "sniffing": {"enabled": False, "destOverride": ["http", "tls"]}})
        ids.append(answer["obj"]["id"])
    for name, expiry in (("lab", lab.expires), ("lab-ended", int(time.time()) - 86400)):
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
        {"id": "ended", "add": f"{address}/lab-ended-0123456789", "device": lab.phone, "expect": {}},
    ]}


# ---- Remnawave (Xray on a node of its own) ---------------------------------------------------------------------------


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
    version = docker("rw-panel", "remnawave/backend:latest", *net, "-p", "127.0.0.1:12300:3000", "-v", "rw-sock:/var/run/valkey",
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
    node_version = docker("rw-node", "remnawave/node:latest", *net, "--cap-add", "NET_ADMIN", "-p", "23001-23006:23001-23006/tcp",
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
    says = lab.says("Remnawave")
    settings = api("GET", "/api/subscription-settings")["response"]
    api("PATCH", "/api/subscription-settings", {
        "uuid": settings["uuid"], "hwidSettings": {"enabled": True, "fallbackDeviceLimit": 1, "maxDevicesAnnounce": "Only one device."},
        "customResponseHeaders": {
            "profile-title": f"rwEncodeBase64:{says['name']}", "support-url": says["support"], "profile-web-page-url": says["page"],
            "profile-update-interval": str(says["interval"]), "announce": f"rwEncodeBase64:{says['announce']}"}})
    short = {}
    for name, expiry in (("lab", lab.expires), ("lab-ended", int(time.time()) + 20)):
        short[name] = api("POST", "/api/users", {
            "username": name, "trafficLimitBytes": lab.total, "expireAt": time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime(expiry)),
            "hwidDeviceLimit": 1, "activeInternalSquads": [squad]})["response"]["shortUuid"]
    until("Remnawave's node is up", 90, lambda: api("GET", "/api/nodes")["response"][0].get("isConnected"))
    address = f"https://{host}:{FRONT_PORT}/api/sub"
    return {"version": f"{version}, node {node_version}", "host": host, "port": 12300, "servers": [k[0] for k in kinds], "lists": [
        {"id": "customer", "add": f"{address}/{short['lab']}", "device": lab.phone, "expect": lab.expect("Remnawave")},
        {"id": "second device", "add": f"{address}/{short['lab']}", "device": lab.second_phone, "expect": {"refused": "LimitReached"}},
        {"id": "ended", "add": f"{address}/{short['lab-ended']}", "device": lab.phone, "expect": {}},
    ]}


# ---- RosPanel (Xray, and the machine's own ports) --------------------------------------------------------------------


def rospanel(lab):
    host, image = f"rospanel.{DOMAIN}", "ghcr.io/appsganin/rospanel:latest"
    version = docker("rospanel", image, "--network", "host", "--cap-add", "NET_ADMIN", "--device", "/dev/net/tun",
                     "-e", f"ROSPANEL_HOST={host}", "-v", "rospanel-data:/data", "-v", f"{lab.certs}:/certs:ro")
    base, ca = f"https://{host}", lab.path("ca.pem")
    until("RosPanel starts", 90, lambda: "admin API listening" in logs("rospanel", 400))
    found = run("docker", "exec", "rospanel", "sh", "-c", "find /data -name '*.crt' -o -name '*.pem' -o -name '*.key' | head", check=False)
    print("RosPanel keeps its certificate at:", found.replace("\n", " "))
    return {"version": version, "host": host, "port": None, "servers": [], "lists": [], "base": base, "ca": ca}


PANELS = {"s-ui": s_ui, "3x-ui": three_x_ui, "remnawave": remnawave, "rospanel": rospanel}


# ---- the HTTPS in front of the lists ---------------------------------------------------------------------------------


def front(work):
    """What a seller has before the panel: HTTPS on a name, passed on to the panel's own port as it is."""
    routes = json.load(open(os.path.join(work, "front.json")))
    hop = {"connection", "keep-alive", "transfer-encoding", "te", "trailer", "upgrade", "proxy-authenticate", "content-length"}

    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def do_GET(self):
            name = (self.headers.get("Host") or "").split(":")[0]
            if name not in routes:
                return self.send_error(421)
            con = http.client.HTTPConnection("127.0.0.1", routes[name], timeout=30)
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


def peek(entry, item, ca):
    """The list as it comes, for the log: which lines there are, and which headers."""
    u = urllib.parse.urlsplit(item["add"])
    api = Api(f"{u.scheme}://{u.netloc}", ca=ca)
    status, headers, raw = api.raw("GET", u.path, headers={
        "User-Agent": "Ghostlane/1.0.566 (olcbox)", "Accept": "*/*", "x-hwid": item["device"], "x-device-os": "Linux", "x-ver-os": "24.04",
        "x-device-model": "lab"})
    text = raw.decode(errors="replace").strip()
    with contextlib.suppress(ValueError):
        text = base64.b64decode(text + "=" * (-len(text) % 4), validate=True).decode()
    print(f"\n== {entry['panel']} {entry['version']}, {item['id']}: {status}")
    for k, v in headers.items():
        if k.lower() not in ("date", "server", "content-length", "vary", "connection"):
            print(f"   {k}: {v[:200]}")
    for line in text.splitlines()[:30]:
        print("   |", line[:330])


def up(args):
    work = os.path.abspath(args.work)
    os.makedirs(work, exist_ok=True)
    names = args.panels or list(PANELS)
    lab = Lab(work)
    hosts = [f"{n}.{DOMAIN}" for n in PANELS]
    lab.certificates(hosts)
    subprocess.run(["sudo", "tee", "-a", "/etc/hosts"], input=f"{own_address()} {' '.join(hosts)}\n", text=True,
                   stdout=subprocess.DEVNULL, check=True)
    entries = []

    def start(name):
        t = time.time()
        try:
            entry = PANELS[name](lab)
        except Exception as e:  # noqa: BLE001 - a panel that does not start is a row of the table, and the others go on
            entry = {"version": "?", "error": f"{type(e).__name__}: {e}", "servers": [], "lists": [], "host": None, "port": None}
            traceback.print_exc()
        entry.update(panel=name, seconds=round(time.time() - t))
        return entry

    with concurrent.futures.ThreadPoolExecutor(len(names)) as pool:
        entries = list(pool.map(start, names))
    with open(os.path.join(work, "front.json"), "w") as f:
        json.dump({e["host"]: e["port"] for e in entries if e["port"]}, f)
    log = open(os.path.join(work, "front.log"), "w")
    subprocess.Popen([sys.executable, os.path.abspath(__file__), "front", "--work", work], stdout=log, stderr=log, start_new_session=True)
    until("the front listens", 15, lambda: socket.create_connection(("127.0.0.1", FRONT_PORT), 2).close() or True)
    for entry in entries:
        for item in entry["lists"]:
            with contextlib.suppress(OSError, http.client.HTTPException):
                peek(entry, item, lab.path("ca.pem"))
    with open(os.path.join(work, "lab.json"), "w") as f:
        json.dump({"panels": entries, "notCarried": sorted(NOT_CARRIED)}, f, indent=1, ensure_ascii=False)
    failed = [e for e in entries if e.get("error")]
    for e in entries:
        print(f"{e['panel']} {e['version']}: {'FAILED ' + e['error'][:600] if e.get('error') else 'up'} in {e['seconds']} s")
    for e in failed:
        print(f"--- the last lines of {e['panel']}")
        for box in run("docker", "ps", "-a", "--format", "{{.Names}}").split():
            if box == e["panel"] or (e["panel"] == "remnawave" and box.startswith("rw-")):
                print(f"[{box}]", logs(box, 25))
    return 1 if failed else 0


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="command", required=True)
    a = sub.add_parser("up")
    a.add_argument("--work", required=True)
    a.add_argument("panels", nargs="*", metavar="panel")
    f = sub.add_parser("front")
    f.add_argument("--work", required=True)
    args = p.parse_args()
    if args.command == "front":
        return front(args.work)
    unknown = set(args.panels) - set(PANELS)
    if unknown:
        p.error(f"no panel {', '.join(sorted(unknown))}; there are {', '.join(PANELS)}")
    return up(args)


if __name__ == "__main__":
    sys.exit(main())
