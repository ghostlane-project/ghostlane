"""The Go core's config for a line, from the Rust core's client config for it.

  go_config.py <line> <client.json> <out.json> <socks-port>

<client.json> is what iosApp/Tests/EngineHost/lines.py wrote for the line (the
app's reference config for the Rust core, pointed at the local server). This
writes the config the old extension would have handed its Go engine for the
same line, with a SOCKS inbound on loopback where the extension had a tun:

  reality, hysteria2   sing-box: the outbound of the tag's own reference
                       configs, sharedUI/src/jvmTest/resources/reference-configs
                       at v1.0.472 (vless-reality.json, hysteria2.json), with the
                       server's address, the key and the credentials of the
                       line. Its inbound is the SOCKS inbound of those files with
                       the login the Rust config asks for.
  xhttp                the Xray config the Rust core takes, for Xray-core, with
                       the keys only the Rust core reads left out (the DNS
                       block's fake-IP pool and DNS outbound, and the HTTP/2
                       window field). The
                       tag has no reference file for it; the line's shape
                       (VLESS, REALITY, XHTTP packet-up) is the same.

Prints the engine to start it with: `sing` or `xray`.
"""

import json
import sys

USER = "ios-tun-user"
PASSWORD = "ios-tun-password"


def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def main(args):
    if len(args) != 4:
        raise SystemExit(__doc__)
    line, source, target, port = args[0], args[1], args[2], int(args[3])
    client = load(source)
    out = next(o for o in client["outbounds"] if o.get("tag") == "out")
    stream = out.get("streamSettings") or {}
    inbound = {
        "type": "socks",
        "tag": "in",
        "listen": "127.0.0.1",
        "listen_port": port,
        "users": [{"username": USER, "password": PASSWORD}],
    }
    if line == "xhttp":
        config = json.loads(json.dumps(client))
        config.pop("dns", None)
        # The Rust core's DNS outbound (its rules and fake-IP pool) is not Xray-core's.
        config["outbounds"] = [o for o in config["outbounds"] if o.get("tag") != "dns-out"]
        config["routing"] = {"domainStrategy": "AsIs", "rules": [
            r for r in (config.get("routing") or {}).get("rules", []) if r.get("outboundTag") != "dns-out"]}
        for o in config["outbounds"]:
            x = (o.get("streamSettings") or {}).get("xhttpSettings")
            if x:
                x.pop("h2StreamReceiveWindow", None)
        config["inbounds"][0]["port"] = port
        engine = "xray"
    elif line == "reality":
        server = out["settings"]["vnext"][0]
        reality = stream["realitySettings"]
        flow = server["users"][0].get("flow", "").replace("-udp443", "")
        config = {
            "log": {"level": "warn"},
            "inbounds": [inbound],
            "outbounds": [{
                "type": "vless",
                "tag": "out",
                "server": server["address"],
                "server_port": server["port"],
                "uuid": server["users"][0]["id"],
                "packet_encoding": "xudp",
                "flow": flow,
                "tls": {
                    "enabled": True,
                    "server_name": reality["serverName"],
                    "utls": {"enabled": True, "fingerprint": reality.get("fingerprint", "chrome")},
                    "reality": {"enabled": True, "public_key": reality["publicKey"], "short_id": reality.get("shortId", "")},
                },
            }],
        }
        engine = "sing"
    elif line == "hysteria2":
        settings = out["settings"]
        tls = stream["tlsSettings"]
        mask = stream["finalmask"]["udp"][0]["settings"]["password"]
        config = {
            "log": {"level": "warn"},
            "inbounds": [inbound],
            "outbounds": [{
                "type": "hysteria2",
                "tag": "out",
                "server": settings["address"],
                "server_port": settings["port"],
                "password": stream["hysteriaSettings"]["auth"],
                "obfs": {"type": "salamander", "password": mask},
                # The tag's reference config for the line says insecure: true.
                "tls": {"enabled": True, "server_name": tls["serverName"], "insecure": True},
            }],
        }
        engine = "sing"
    else:
        raise SystemExit(f"no Go config for the line {line}")
    with open(target, "w", encoding="utf-8") as f:
        json.dump(config, f, indent=1)
    print(engine)


if __name__ == "__main__":
    main(sys.argv[1:])
