"""The lines the speed table measures, each as its server and as the settings of every engine.

One line is one way to reach a server. Every engine gets the settings its own documentation gives for that
line, with nothing tuned: a SOCKS5 port on 127.0.0.1 without a password, no sniffing, errors alone in the log, one
outbound. The routing lists go to each in the form its own project made for large ones. In VPN mode the port is
replaced by an interface of the system."""
import base64
import json
import os

# where the servers are: an address of the other computer that speed.py makes, out of TEST-NET-3, which nobody has
SERVER = "203.0.113.1"

TLS_NAME = "speed.example.com"
REALITY_NAME = "reality.example.com"
SS_METHOD = "2022-blake3-aes-128-gcm"
SERVICE = "speed"
PATH = "/speed"
USER = "speed"
MASQUE_PATH = "/speed/{target}/{ipproto}/"
# WireGuard and AmneziaWG: the server's interface on the other computer, its address, and the client's
WG_TUN = "gl-speed-wg"
WG_SERVER_IP = "10.77.0.1"
WG_CLIENT_IP = "10.77.0.2"
# AmneziaWG as 3x-ui fills in a new server (version 3.1), which also has a key of its own; packets that fit a cable of 1500 with all that is added
AMNEZIA = {"jc": 4, "jmin": 50, "jmax": 200, "s1": 25, "s2": 41, "s3": 30, "s4": 16, "h1": "100000000", "h2": "600000000", "h3": "1100000000", "h4": "1600000000",
           "i1": "<r 128>", "contentPaddingAddition": "16-40", "randomTrailers": True, "disableCookies": True, "rekeyAfterTime": "110-130",
           "rekeyTimeout": "4-7", "rejectAfterTime": "170-230", "keepaliveTimeout": "10-15", "maxHandshakeAttempts": "20-35"}
AMNEZIA_MTU = 1360

# The heaviest thing an app is asked to hold: the largest list of names and the largest list of addresses of the public
# routing files (engines.json, "lists"). What is on them goes directly, all else to the server.
NAMES = "ru-blocked-all"
ADDRESSES = "ru-blocked"

# line: (its name in the table, the server that serves it)
LINES = {
    "reality": ("VLESS + Reality", "xray"),
    "hysteria2": ("Hysteria 2", "hysteria"),
    "xhttp": ("VLESS + XHTTP + Reality", "xray"),
    "websocket": ("VLESS + WebSocket + TLS", "xray"),
    "httpupgrade": ("VLESS + HTTPUpgrade + TLS (WebTunnel)", "xray"),
    "grpc": ("VLESS + gRPC + Reality", "xray"),
    "trojan": ("Trojan + TLS", "xray"),
    "vmess": ("VMess", "xray"),
    "shadowsocks": ("Shadowsocks 2022", "xray"),
    "tuic": ("TUIC", "singbox"),
    "anytls": ("AnyTLS", "singbox"),
    "wireguard": ("WireGuard", "linux"),
    "amneziawg": ("AmneziaWG", "amneziawg-go"),
    "masque": ("MASQUE", "xray"),
}
# the other engines that have it, for a line not every one of them has; one that is not here is asked and may refuse
HAVE = {
    "tuic": ("singbox", "mihomo"),
    "anytls": ("singbox", "mihomo"),
    "wireguard": ("singbox", "xray", "mihomo"),
    "amneziawg": ("mihomo",),
    "masque": ("xray",),
}
# Ghostlane's own: no other engine has them, so they are held against the release before and have a table of their own
OWN = {
    "relay": ("Hysteria 2 through a TURN relay", "hysteria"),
    "olcrtc": ("olcRTC inside a video call (Jitsi)", "olcrtc"),
}
# not protocols: the first line with the routing lists loaded, the first line carrying what is not HTTPS, and the first
# line in VPN mode, where the system hands the engine the packets of programs that know of no proxy
LISTS = "lists"
PLAIN = "plain"
VPN = "vpn"
TUN = "gl-speed-tun"
TUN_IP = "198.18.0.1"  # out of the range for measurements


def title(line):
    first = LINES[next(iter(LINES))][0]
    return {LISTS: "The routing lists", PLAIN: first + ", not HTTPS inside", VPN: first + ", VPN mode"}.get(line) or {**LINES, **OWN}[line][0]


def server_kind(line):
    """Whose server serves it."""
    return {**LINES, **OWN}[line][1]


def carriers(line, engines):
    """The engines that have the line at all."""
    others = () if line in OWN else HAVE.get(line, engines)
    return [name for name in engines if name in ("ghostlane", "previous") or name in others]


def server_line(line):
    """The line whose server serves this one."""
    return next(iter(LINES)) if line in (LISTS, PLAIN, VPN) else line


def makes_its_tunnel(engine):
    """Whether it makes the interface of VPN mode itself. Ghostlane's app makes one and leaves it to the engine."""
    return engine not in ("ghostlane", "previous")


def inside_tls(line):
    """Whether the connections it carries are TLS 1.3, as nearly all of a person's are."""
    return line not in (LISTS, PLAIN)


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
        "httpupgrade": {"network": "httpupgrade", "httpupgradeSettings": {"host": TLS_NAME, "path": PATH}},
    }.get(line, {"network": "raw"})
    return dict(network, **security)


def server_inbound(line, port, keys):
    """The line's inbound on the Xray server."""
    if line == "masque":
        return {"tag": line, "listen": SERVER, "port": port, "protocol": "masque",
                "settings": {"users": [{"email": USER, "pass": keys["password"]}], "address": ["10.77.0.1/24"]},
                "streamSettings": {"network": "masque", "security": "tls", "masqueSettings": {"path": MASQUE_PATH},
                                   "tlsSettings": {"alpn": ["h3"], "certificates": [{"certificateFile": keys["cert"], "keyFile": keys["cert_key"]}]}}}
    if line == "trojan":
        kind, settings = "trojan", {"clients": [{"password": keys["password"]}]}
    elif line == "vmess":
        kind, settings = "vmess", {"clients": [{"id": keys["uuid"]}]}
    elif line == "shadowsocks":
        kind, settings = "shadowsocks", {"method": SS_METHOD, "password": keys["ss_key"], "network": "tcp,udp"}
    else:
        client = {"id": keys["uuid"]}
        if line == "reality":
            client["flow"] = "xtls-rprx-vision"
        kind, settings = "vless", {"clients": [client], "decryption": "none"}
    return {"tag": line, "listen": SERVER, "port": port, "protocol": kind, "settings": settings,
            "streamSettings": xray_stream(line, keys, server=True)}


def singbox_server(line, port, keys):
    """The line's server where sing-box is it."""
    tls = {"enabled": True, "certificate_path": keys["cert"], "key_path": keys["cert_key"]}
    if line == "tuic":
        more = {"users": [{"uuid": keys["uuid"], "password": keys["password"]}], "congestion_control": "bbr", "tls": dict(tls, alpn=["h3"])}
    else:
        more = {"users": [{"name": USER, "password": keys["password"]}], "tls": tls}
    return {"log": {"level": "error"}, "inbounds": [dict({"type": line, "tag": line, "listen": SERVER, "listen_port": port}, **more)]}


def amnezia_server(port, keys):
    """What the AmneziaWG server is told over its socket, in the words of WireGuard's cross-platform interface."""
    def word(name):
        return "".join("_" + c.lower() if c.isupper() else c for c in name)

    def hexadecimal(key):
        return base64.b64decode(key).hex()

    told = [("private_key", hexadecimal(keys["wg_server"][0])), ("listen_port", port), ("header_protection_key", hexadecimal(keys["wg_header"]))]
    told += [(word(name), str(value).lower() if isinstance(value, bool) else value) for name, value in AMNEZIA.items()]
    told += [("public_key", hexadecimal(keys["wg_client"][1])), ("allowed_ip", WG_CLIENT_IP + "/32")]
    return "set=1\n" + "".join("%s=%s\n" % pair for pair in told) + "\n"


def outbound(line, port, keys):
    """The kind of the client's outbound, its settings with who it signs in as, and its stream: Xray-core and Ghostlane name them alike."""
    server = {"address": SERVER, "port": port}
    if line in ("wireguard", "amneziawg"):
        settings = {"secretKey": keys["wg_client"][0], "address": [WG_CLIENT_IP + "/32"],
                    "peers": [{"endpoint": "%s:%d" % (SERVER, port), "publicKey": keys["wg_server"][1]}]}
        if line == "amneziawg":
            settings.update(mtu=AMNEZIA_MTU, amnezia=dict(AMNEZIA, headerProtectionKey=keys["wg_header"]))
        return "wireguard", settings, None
    kind, user, stream = signed_in(line, keys)
    return kind, dict(user, **server), stream


def signed_in(line, keys):
    pinned = {"serverName": TLS_NAME, "pinnedPeerCertSha256": keys["cert_sha256"]}
    if line == "tuic":
        return "tuic", {"uuid": keys["uuid"], "password": keys["password"], "congestion": "bbr"}, {
            "network": "tuic", "security": "tls", "tlsSettings": dict(pinned, alpn=["h3"])}
    if line == "anytls":
        return "anytls", {"password": keys["password"]}, {"network": "raw", "security": "tls", "tlsSettings": dict(pinned, fingerprint="chrome")}
    if line == "masque":
        return "masque", {}, {"network": "masque", "security": "tls", "tlsSettings": dict(pinned, alpn=["h3"]),
                              "masqueSettings": {"path": MASQUE_PATH, "user": USER, "pass": keys["password"]}}
    if line in ("hysteria2", "relay"):
        stream = {"network": "hysteria", "security": "tls", "tlsSettings": pinned,
                  "hysteriaSettings": {"version": 2, "auth": keys["password"]}}
        if line == "relay":
            stream["finalmask"] = {"udp": [{"type": "relay", "settings": {
                "service": "turn", "servers": ["turn:%s:%d?transport=udp" % (SERVER, keys["relay_port"])],
                "username": USER, "password": keys["password"]}}]}
        return "hysteria", {"version": 2}, stream
    stream = xray_stream(line, keys, server=False)
    if line == "trojan":
        return "trojan", {"password": keys["password"]}, stream
    if line == "shadowsocks":
        return "shadowsocks", {"method": SS_METHOD, "password": keys["ss_key"]}, stream
    if line == "vmess":
        return "vmess", {"id": keys["uuid"], "security": "aes-128-gcm"}, stream
    user = {"id": keys["uuid"], "encryption": "none"}
    if line == "reality":
        user["flow"] = "xtls-rprx-vision"
    return "vless", user, stream


def xray_config(line, port, keys, socks_port, lists=None):
    kind, settings, stream = outbound(line, port, keys)
    config = {
        "log": {"loglevel": "error", "access": "none"},
        "inbounds": [{"tag": "in", "listen": "127.0.0.1", "port": socks_port, "protocol": "socks",
                      "settings": {"auth": "noauth", "udp": True, "ip": "127.0.0.1"}, "sniffing": {"enabled": False}}],
        "outbounds": [dict({"tag": "out", "protocol": kind, "settings": settings}, **({"streamSettings": stream} if stream else {}))],
    }
    if lists:
        config["outbounds"].append({"tag": "direct", "protocol": "freedom"})
        config["routing"] = {"domainStrategy": "AsIs", "rules": [
            {"type": "field", "domain": ["geosite:" + NAMES], "outboundTag": "direct"},
            {"type": "field", "ip": ["geoip:" + ADDRESSES], "outboundTag": "direct"}]}
    return config


def ghostlane_session(line, port, keys, socks_port, lists=None):
    """The session file Ghostlane's apps hand their engine: its version, and the core's settings as the apps write them."""
    core = xray_config(line, port, keys, socks_port, lists)
    out = core["outbounds"][0]
    kind = out["protocol"]
    if kind in ("vless", "vmess"):
        out["settings"] = {"vnext": [{"address": SERVER, "port": port, "users": [signed_in(line, keys)[1]]}]}
    elif kind == "trojan":
        out["settings"] = {"servers": [out["settings"]]}
    elif kind == "shadowsocks":
        del out["streamSettings"]
    return dict({"version": 1, "core": core}, **({"geodata_dir": lists} if lists else {}))


def singbox_config(line, port, keys, socks_port, lists=None):
    out = {"tag": "out", "server": SERVER, "server_port": port}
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
    elif line == "httpupgrade":
        out.update(type="vless", uuid=keys["uuid"], tls=tls, transport={"type": "httpupgrade", "host": TLS_NAME, "path": PATH})
    elif line == "trojan":
        out.update(type="trojan", password=keys["password"], tls=tls)
    elif line == "vmess":
        out.update(type="vmess", uuid=keys["uuid"], security="aes-128-gcm", alter_id=0)
    elif line == "shadowsocks":
        out.update(type="shadowsocks", method=SS_METHOD, password=keys["ss_key"])
    elif line == "hysteria2":
        out.update(type="hysteria2", password=keys["password"], tls={"enabled": True, "server_name": TLS_NAME, "insecure": True})
    elif line == "tuic":
        out.update(type="tuic", uuid=keys["uuid"], password=keys["password"], congestion_control="bbr",
                   tls={"enabled": True, "server_name": TLS_NAME, "insecure": True, "alpn": ["h3"]})
    elif line == "anytls":
        out.update(type="anytls", password=keys["password"], tls=tls)
    config = {"log": {"level": "error"},
              "inbounds": [{"type": "socks", "tag": "in", "listen": "127.0.0.1", "listen_port": socks_port}],
              "outbounds": [out], "route": {"final": "out"}}
    if line == "wireguard":
        del config["outbounds"]
        config["endpoints"] = [{"type": "wireguard", "tag": "out", "address": [WG_CLIENT_IP + "/32"], "private_key": keys["wg_client"][0],
                                "peers": [{"address": SERVER, "port": port, "public_key": keys["wg_server"][1], "allowed_ips": ["0.0.0.0/0"]}]}]
    if lists:
        config["outbounds"].append({"type": "direct", "tag": "direct"})
        config["route"].update(
            rule_set=[{"type": "local", "tag": name, "format": "binary", "path": "%s/%s.srs" % (lists, name)} for name in ("names", "addresses")],
            rules=[{"rule_set": ["names", "addresses"], "outbound": "direct"}])
    return config


def mihomo_config(line, port, keys, socks_port, lists=None):
    """mihomo reads YAML, and JSON is YAML."""
    proxy = {"name": "out", "server": SERVER, "port": port, "udp": True}
    reality = {"tls": True, "servername": REALITY_NAME, "client-fingerprint": "chrome",
               # an Xray server since 26.7 answers only a hello with this key share; mihomo sends it when told to
               "reality-opts": {"public-key": keys["public"], "short-id": keys["short_id"], "support-x25519mlkem768": True}}
    if line == "reality":
        proxy.update(reality, type="vless", uuid=keys["uuid"], network="tcp", flow="xtls-rprx-vision")
    elif line == "xhttp":
        proxy.update(reality, type="vless", uuid=keys["uuid"], network="xhttp", alpn=["h2"],
                     # mihomo opens a connection for every request unless it is told to share them; these are Xray's own defaults
                     **{"xhttp-opts": {"host": REALITY_NAME, "path": PATH, "mode": "auto", "reuse-settings": {
                         "max-connections": "3", "h-max-request-times": "600-900", "h-max-reusable-secs": "1800-3000"}}})
    elif line == "grpc":
        proxy.update(reality, type="vless", uuid=keys["uuid"], network="grpc", **{"grpc-opts": {"grpc-service-name": SERVICE}})
    elif line == "websocket":
        proxy.update({"type": "vless", "uuid": keys["uuid"], "network": "ws", "tls": True, "servername": TLS_NAME,
                      "skip-cert-verify": True, "client-fingerprint": "chrome",
                      "ws-opts": {"path": PATH, "headers": {"Host": TLS_NAME}}})
    elif line == "httpupgrade":
        proxy.update({"type": "vless", "uuid": keys["uuid"], "network": "ws", "tls": True, "servername": TLS_NAME,
                      "skip-cert-verify": True, "client-fingerprint": "chrome",
                      "ws-opts": {"path": PATH, "headers": {"Host": TLS_NAME}, "v2ray-http-upgrade": True}})
    elif line == "trojan":
        proxy.update({"type": "trojan", "password": keys["password"], "sni": TLS_NAME, "skip-cert-verify": True,
                      "client-fingerprint": "chrome"})
    elif line == "vmess":
        proxy.update({"type": "vmess", "uuid": keys["uuid"], "alterId": 0, "cipher": "aes-128-gcm"})
    elif line == "shadowsocks":
        proxy.update({"type": "ss", "cipher": SS_METHOD, "password": keys["ss_key"]})
    elif line == "hysteria2":
        proxy.update({"type": "hysteria2", "password": keys["password"], "sni": TLS_NAME, "skip-cert-verify": True})
    elif line == "tuic":
        proxy.update({"type": "tuic", "uuid": keys["uuid"], "password": keys["password"], "sni": TLS_NAME, "skip-cert-verify": True,
                      "alpn": ["h3"], "congestion-controller": "bbr", "udp-relay-mode": "native"})
    elif line == "anytls":
        proxy.update({"type": "anytls", "password": keys["password"], "sni": TLS_NAME, "skip-cert-verify": True,
                      "client-fingerprint": "chrome"})
    elif line in ("wireguard", "amneziawg"):
        proxy.update({"type": "wireguard", "ip": WG_CLIENT_IP, "private-key": keys["wg_client"][0], "public-key": keys["wg_server"][1],
                      "allowed-ips": ["0.0.0.0/0"]})
        if line == "amneziawg":
            words = {"".join("-" + c.lower() if c.isupper() else c for c in name): value for name, value in AMNEZIA.items()}
            proxy.update({"mtu": AMNEZIA_MTU, "amnezia-wg-option": dict(words, version=3, **{"header-protection-key": keys["wg_header"]})})
    config = {"socks-port": socks_port, "allow-lan": False, "bind-address": "127.0.0.1", "mode": "rule", "log-level": "error",
              "ipv6": False, "proxies": [proxy], "rules": ["MATCH,out"]}
    if lists:
        config.update({"geo-auto-update": False,
                       "rule-providers": {name: {"type": "file", "behavior": behavior, "format": "mrs", "path": "%s/%s.mrs" % (lists, name)}
                                          for name, behavior in (("names", "domain"), ("addresses", "ipcidr"))},
                       "rules": ["RULE-SET,names,DIRECT", "RULE-SET,addresses,DIRECT,no-resolve", "MATCH,out"]})
    return config


def in_vpn_mode(engine, config):
    """The same settings with the system's tunnel in the place of the port. What an engine's documentation leaves to it
    is left to it: the size of its packets, and how it takes them apart where the project recommends nothing."""
    if engine == "xray":
        config["inbounds"] = [{"tag": "in", "protocol": "tun", "port": 0, "settings": {"name": TUN}}]
    elif engine == "singbox":
        config["inbounds"] = [{"type": "tun", "tag": "in", "interface_name": TUN, "address": [TUN_IP + "/30"], "auto_route": False}]
    elif engine == "mihomo":
        for port in ("socks-port", "bind-address"):
            del config[port]
        config["tun"] = {"enable": True, "device": TUN, "stack": "mixed", "auto-route": False, "auto-detect-interface": False}
    else:
        config["core"]["inbounds"] = [{"tag": "in", "protocol": "tun"}]
        config["tunnel"] = {"interface": TUN}
    return config


def room(keys, **more):
    """What both ends of a room are told: the same room, the same key, and the resolver that knows its host."""
    return dict({"provider": "jitsi", "room": keys["room"], "key": keys["room_key"], "transport": "datachannel", "dns": "8.8.8.8:53"}, **more)


def room_server(keys):
    """The settings of olcRTC's server. It reads YAML, and JSON is YAML."""
    told = room(keys)
    return {"mode": "srv", "auth": {"provider": told["provider"]}, "room": {"id": told["room"]}, "crypto": {"key": told["key"]},
            "net": {"transport": told["transport"], "dns": told["dns"]}}


def room_session(keys, socks_port):
    """The session file of a room, as the apps write it."""
    told = room(keys, socks={"port": socks_port}, udp=False)
    told["rooms"] = [told.pop("room")]
    return {"version": 1, "room": told}


def relay_command(port, keys, folder):
    """The relay between, coturn: it takes the engine in with a name and a password and sends its datagrams on."""
    return ["turnserver", "-n", "--listening-ip=" + SERVER, "--relay-ip=" + SERVER, "--listening-port=%d" % port,
            "--lt-cred-mech", "--realm=" + TLS_NAME, "--user=%s:%s" % (USER, keys["password"]), "--no-tls", "--no-dtls",
            "--no-cli", "--relay-threads=2", "--log-file=stdout", "--simple-log",
            "--pidfile=%s/relay.pid" % folder, "--userdb=%s/relay.db" % folder]


def command(engine, program, line, port, keys, socks_port, folder, lists):
    """Writes the engine's settings into `folder` and returns the command that runs it. `lists` holds the routing lists."""
    build = {"ghostlane": ghostlane_session, "previous": ghostlane_session, "xray": xray_config,
             "singbox": singbox_config, "mihomo": mihomo_config}[engine]
    path = "%s/%s-%s.json" % (folder, line, engine)
    if line != LISTS:
        lists = None
    settings = room_session(keys, socks_port) if line == "olcrtc" else build(server_line(line), port, keys, socks_port, lists)
    if line == VPN:
        settings = in_vpn_mode(engine, settings)
    with open(path, "w", opener=lambda name, flags: os.open(name, flags, 0o600)) as f:
        json.dump(settings, f)
    if engine == "xray":
        return ["env", "XRAY_LOCATION_ASSET=%s" % (lists or folder), program, "run", "-c", path]
    if engine == "mihomo":
        return [program, "-f", path, "-d", lists or folder]
    return [program, "run", "-c" if engine == "singbox" else "--session", path]
