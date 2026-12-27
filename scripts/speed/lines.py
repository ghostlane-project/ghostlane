"""The lines the speed table measures, each as its server and as the settings of every engine.

One line is one way to reach a server. Every engine gets the settings its own documentation gives for that
line, with nothing tuned: a SOCKS5 port on 127.0.0.1 without a password, no sniffing, no log, one outbound."""
import json

TLS_NAME = "speed.example.com"
REALITY_NAME = "reality.example.com"
SS_METHOD = "2022-blake3-aes-128-gcm"
SERVICE = "speed"
PATH = "/speed"

# line: (its name in the table, the server that serves it)
LINES = {
    "reality": ("VLESS + Reality", "xray"),
    "hysteria2": ("Hysteria 2", "hysteria"),
    "xhttp": ("VLESS + XHTTP + Reality", "xray"),
    "websocket": ("VLESS + WebSocket + TLS", "xray"),
    "grpc": ("VLESS + gRPC + Reality", "xray"),
    "trojan": ("Trojan + TLS", "xray"),
    "vmess": ("VMess", "xray"),
    "shadowsocks": ("Shadowsocks 2022", "xray"),
}


class Unsupported(Exception):
    """The engine has no such line."""


def xray_stream(line, keys, server):
    """`streamSettings` of an Xray inbound (`server`) or outbound, which is also how Ghostlane's engine takes them."""
    if line in ("vmess", "shadowsocks"):
        return {"network": "raw"}
    if line in ("reality", "xhttp", "grpc"):
        if server:
            security = {"security": "reality", "realitySettings": {
                "dest": keys["target"], "serverNames": [REALITY_NAME], "privateKey": keys["private"], "shortIds": [keys["short_id"]]}}
        else:
            security = {"security": "reality", "realitySettings": {
                "serverName": REALITY_NAME, "fingerprint": "chrome", "publicKey": keys["public"], "shortId": keys["short_id"]}}
    elif server:
        security = {"security": "tls", "tlsSettings": {"certificates": [{"certificateFile": keys["cert"], "keyFile": keys["cert_key"]}]}}
    else:
        security = {"security": "tls", "tlsSettings": {
            "serverName": TLS_NAME, "fingerprint": "chrome", "pinnedPeerCertSha256": keys["cert_sha256"]}}
    network = {
        "xhttp": {"network": "xhttp", "xhttpSettings": {"host": REALITY_NAME, "path": PATH, "mode": "auto"}},
        "grpc": {"network": "grpc", "grpcSettings": {"serviceName": SERVICE}},
        "websocket": {"network": "ws", "wsSettings": {"host": TLS_NAME, "path": PATH}},
    }.get(line, {"network": "raw"})
    return dict(network, **security)


def server_inbound(line, port, keys):
    """The line's inbound on the Xray server."""
    if line == "trojan":
        kind, settings = "trojan", {"clients": [{"password": keys["password"]}]}
    elif line == "vmess":
        kind, settings = "vmess", {"clients": [{"id": keys["uuid"]}]}
    elif line == "shadowsocks":
        kind, settings = "shadowsocks", {"method": SS_METHOD, "password": keys["ss_key"], "network": "tcp"}
    else:
        client = {"id": keys["uuid"]}
        if line == "reality":
            client["flow"] = "xtls-rprx-vision"
        kind, settings = "vless", {"clients": [client], "decryption": "none"}
    return {"tag": line, "listen": "127.0.0.1", "port": port, "protocol": kind, "settings": settings,
            "streamSettings": xray_stream(line, keys, server=True)}


def xray_config(line, port, keys, socks_port):
    """The client's settings for Xray-core."""
    if line == "hysteria2":
        kind, settings = "hysteria", {"version": 2, "address": "127.0.0.1", "port": port}
        stream = {"network": "hysteria", "security": "tls",
                  "tlsSettings": {"serverName": TLS_NAME, "pinnedPeerCertSha256": keys["cert_sha256"]},
                  "hysteriaSettings": {"version": 2, "auth": keys["password"]}}
    else:
        stream = xray_stream(line, keys, server=False)
        if line == "trojan":
            kind, settings = "trojan", {"servers": [{"address": "127.0.0.1", "port": port, "password": keys["password"]}]}
        elif line == "shadowsocks":
            kind, settings = "shadowsocks", {"servers": [
                {"address": "127.0.0.1", "port": port, "method": SS_METHOD, "password": keys["ss_key"]}]}
        else:
            if line == "vmess":
                kind, user = "vmess", {"id": keys["uuid"], "security": "aes-128-gcm"}
            else:
                kind, user = "vless", {"id": keys["uuid"], "encryption": "none"}
            if line == "reality":
                user["flow"] = "xtls-rprx-vision"
            settings = {"vnext": [{"address": "127.0.0.1", "port": port, "users": [user]}]}
    return {
        "log": {"loglevel": "none"},
        "inbounds": [{"tag": "in", "listen": "127.0.0.1", "port": socks_port, "protocol": "socks",
                      "settings": {"auth": "noauth", "udp": False}, "sniffing": {"enabled": False}}],
        "outbounds": [{"tag": "out", "protocol": kind, "settings": settings, "streamSettings": stream}],
    }


def ghostlane_session(line, port, keys, socks_port):
    """The session file Ghostlane's apps hand their engine: its version, and the core's settings."""
    core = xray_config(line, port, keys, socks_port)
    core["log"] = {"loglevel": "warning", "access": "none"}
    if line == "shadowsocks":  # the flat form is the one the apps write
        core["outbounds"][0]["settings"] = core["outbounds"][0]["settings"]["servers"][0]
        del core["outbounds"][0]["streamSettings"]
    return {"version": 1, "core": core}


def singbox_config(line, port, keys, socks_port):
    out = {"tag": "out", "server": "127.0.0.1", "server_port": port}
    tls = {"enabled": True, "server_name": TLS_NAME, "insecure": True, "utls": {"enabled": True, "fingerprint": "chrome"}}
    reality = {"enabled": True, "server_name": REALITY_NAME, "utls": {"enabled": True, "fingerprint": "chrome"},
               "reality": {"enabled": True, "public_key": keys["public"], "short_id": keys["short_id"]}}
    if line == "reality":
        out.update(type="vless", uuid=keys["uuid"], flow="xtls-rprx-vision", tls=reality)
    elif line == "xhttp":
        out.update(type="vless", uuid=keys["uuid"], tls=reality,
                   transport={"type": "xhttp", "host": REALITY_NAME, "path": PATH, "mode": "auto"})
    elif line == "grpc":
        out.update(type="vless", uuid=keys["uuid"], tls=reality, transport={"type": "grpc", "service_name": SERVICE})
    elif line == "websocket":
        out.update(type="vless", uuid=keys["uuid"], tls=tls,
                   transport={"type": "ws", "path": PATH, "headers": {"Host": TLS_NAME}})
    elif line == "trojan":
        out.update(type="trojan", password=keys["password"], tls=tls)
    elif line == "vmess":
        out.update(type="vmess", uuid=keys["uuid"], security="aes-128-gcm", alter_id=0)
    elif line == "shadowsocks":
        out.update(type="shadowsocks", method=SS_METHOD, password=keys["ss_key"])
    elif line == "hysteria2":
        out.update(type="hysteria2", password=keys["password"], tls={"enabled": True, "server_name": TLS_NAME, "insecure": True})
    return {"log": {"disabled": True},
            "inbounds": [{"type": "socks", "tag": "in", "listen": "127.0.0.1", "listen_port": socks_port}],
            "outbounds": [out], "route": {"final": "out"}}


def mihomo_config(line, port, keys, socks_port):
    """mihomo reads YAML, and JSON is YAML."""
    proxy = {"name": "out", "server": "127.0.0.1", "port": port}
    reality = {"tls": True, "servername": REALITY_NAME, "client-fingerprint": "chrome",
               "reality-opts": {"public-key": keys["public"], "short-id": keys["short_id"]}}
    if line == "reality":
        proxy.update(reality, type="vless", uuid=keys["uuid"], network="tcp", flow="xtls-rprx-vision")
    elif line == "xhttp":
        proxy.update(reality, type="vless", uuid=keys["uuid"], network="xhttp", alpn=["h2"],
                     **{"xhttp-opts": {"host": REALITY_NAME, "path": PATH, "mode": "auto"}})
    elif line == "grpc":
        proxy.update(reality, type="vless", uuid=keys["uuid"], network="grpc", **{"grpc-opts": {"grpc-service-name": SERVICE}})
    elif line == "websocket":
        proxy.update({"type": "vless", "uuid": keys["uuid"], "network": "ws", "tls": True, "servername": TLS_NAME,
                      "skip-cert-verify": True, "client-fingerprint": "chrome",
                      "ws-opts": {"path": PATH, "headers": {"Host": TLS_NAME}}})
    elif line == "trojan":
        proxy.update({"type": "trojan", "password": keys["password"], "sni": TLS_NAME, "skip-cert-verify": True,
                      "client-fingerprint": "chrome"})
    elif line == "vmess":
        proxy.update({"type": "vmess", "uuid": keys["uuid"], "alterId": 0, "cipher": "aes-128-gcm"})
    elif line == "shadowsocks":
        proxy.update({"type": "ss", "cipher": SS_METHOD, "password": keys["ss_key"]})
    elif line == "hysteria2":
        proxy.update({"type": "hysteria2", "password": keys["password"], "sni": TLS_NAME, "skip-cert-verify": True})
    return {"socks-port": socks_port, "allow-lan": False, "bind-address": "127.0.0.1", "mode": "rule", "log-level": "silent",
            "ipv6": False, "proxies": [proxy], "rules": ["MATCH,out"]}


def command(engine, program, line, port, keys, socks_port, folder):
    """Writes the engine's settings into `folder` and returns the command that runs it."""
    build = {"ghostlane": ghostlane_session, "xray": xray_config, "singbox": singbox_config, "mihomo": mihomo_config}[engine]
    path = "%s/%s.json" % (folder, engine)
    with open(path, "w") as f:
        json.dump(build(line, port, keys, socks_port), f)
    return {"ghostlane": [program, "run", "--session", path], "xray": [program, "run", "-c", path],
            "singbox": [program, "run", "-c", path], "mihomo": [program, "-f", path, "-d", folder]}[engine]
