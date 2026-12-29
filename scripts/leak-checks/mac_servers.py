#!/usr/bin/env python3
"""The far side of the Mac's leak check: Xray as XTLS publishes it, a VLESS REALITY server on this Mac's own
address, sending everything it is asked for to sink.py on the loopback.

    mac_servers.py <work> <this Mac's address>

Writes <work>/links.json once it listens and runs until <work>/stop appears. The line is encrypted, so none
of the marks can be read on it. Standard library and openssl; python3 -I.
"""
import hashlib
import json
import os
import platform
import socket
import ssl
import stat
import subprocess
import sys
import threading
import time
import urllib.request
import zipfile

XRAY = "26.4.25"
# The sha256 of the .dgst XTLS publishes; the same as scripts/desktop-checks/proxy.sh pins.
ASSETS = {
    "arm64": ("Xray-macos-arm64-v8a", "b9d5df9f37e482f17289b105341218aaa614363a29ebb2b6054805e5396d50fe"),
    "x86_64": ("Xray-macos-64", "fde231da0e7edd29d7a7b51fee13cae2fa05dfc6583f31a15945d5c3302aedf5"),
}
SNI = "reality.mac-leaks.test"
UUID = "5a4e8c2d-6a1f-4c3b-9d7e-2f1b0c9a8e71"


def xray(work):
    asset, sum_ = ASSETS[platform.machine()]
    archive = os.path.join(work, asset + ".zip")
    urllib.request.urlretrieve(
        "https://github.com/XTLS/Xray-core/releases/download/v%s/%s.zip" % (XRAY, asset), archive)
    with open(archive, "rb") as f:
        got = hashlib.sha256(f.read()).hexdigest()
    if got != sum_:
        sys.exit("the Xray archive hashes to %s, the pin is %s" % (got, sum_))
    with zipfile.ZipFile(archive) as z:
        z.extract("xray", work)
    path = os.path.join(work, "xray")
    os.chmod(path, os.stat(path).st_mode | stat.S_IXUSR)
    return path


def reality_target(work):
    """What a REALITY server mirrors: TLS 1.3, h2 offered."""
    cert, key = os.path.join(work, "target.crt"), os.path.join(work, "target.key")
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2",
                    "-subj", "/CN=" + SNI, "-keyout", key, "-out", cert], check=True, capture_output=True)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_3
    context.set_alpn_protocols(["h2", "http/1.1"])
    context.load_cert_chain(cert, key)
    listener = socket.socket()
    listener.bind(("127.0.0.1", 0))
    listener.listen(64)

    def serve(conn):
        try:
            conn.settimeout(15)
            with context.wrap_socket(conn, server_side=True) as tls:
                while tls.recv(4096):
                    pass
        except (OSError, ssl.SSLError):
            pass

    def accept():
        while True:
            conn, _ = listener.accept()
            threading.Thread(target=serve, args=(conn,), daemon=True).start()

    threading.Thread(target=accept, daemon=True).start()
    return "127.0.0.1:%d" % listener.getsockname()[1]


def main():
    work, me = sys.argv[1], sys.argv[2]
    program = xray(work)
    target = reality_target(work)
    out = subprocess.run([program, "x25519"], check=True, capture_output=True, text=True).stdout
    private, public = [line.split(":", 1)[1].strip() for line in out.splitlines() if ":" in line][:2]
    ports = []
    for _ in range(2):
        with socket.socket() as s:
            s.bind((me, 0))
            ports.append(s.getsockname()[1])
    config = {
        "log": {"loglevel": "warning"},
        "inbounds": [{
            "tag": "in%d" % port, "listen": me, "port": port, "protocol": "vless",
            "settings": {"clients": [{"id": UUID, "flow": "xtls-rprx-vision"}], "decryption": "none"},
            "streamSettings": {"network": "raw", "security": "reality", "realitySettings": {
                "dest": target, "serverNames": [SNI], "privateKey": private, "shortIds": ["ab12cd34"]}},
        } for port in ports],
        # Port 0 keeps the port that was asked for.
        "outbounds": [{"tag": "direct", "protocol": "freedom", "settings": {
            "redirect": "127.0.0.1:0", "ipsBlocked": [],
            "finalRules": [{"action": "allow", "ip": ["127.0.0.0/8"]}]}}],
    }
    path = os.path.join(work, "xray-server.json")
    with open(path, "w") as f:
        json.dump(config, f, indent=2)
    log = open(os.path.join(work, "xray-server.log"), "w")
    server = subprocess.Popen([program, "run", "-c", path], stdout=log, stderr=subprocess.STDOUT)
    for port in ports:
        for _ in range(100):
            try:
                socket.create_connection((me, port), timeout=0.5).close()
                break
            except OSError:
                time.sleep(0.2)
        else:
            sys.exit("Xray did not open its port; its log is xray-server.log")
    links = ["vless://%s@%s:%d?security=reality&encryption=none&pbk=%s&sid=ab12cd34&fp=chrome"
             "&sni=%s&flow=xtls-rprx-vision&type=tcp#mac-leaks" % (UUID, me, port, public, SNI) for port in ports]
    with open(os.path.join(work, "links.json.part"), "w") as f:
        json.dump(links, f)
    os.replace(os.path.join(work, "links.json.part"), os.path.join(work, "links.json"))
    while not os.path.exists(os.path.join(work, "stop")) and server.poll() is None:
        time.sleep(0.5)
    server.terminate()


if __name__ == "__main__":
    main()
