"""Why one download is sometimes slow: the same engine, one load changed at a time. Everything goes to why.json."""
import json
import os
import re
import signal
import ssl
import socket
import subprocess
import sys
import threading
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lines as speed_lines
import speed

KINDS = ("as it is", "no exchanges", "copied", "a pause", "copied, no exchanges")


def payload(port, folder, kind):
    data, plain = speed.Records(), speed.records()
    cert, key = ("%s/why-%d.%s" % (folder, port, k) for k in ("crt", "key"))
    speed.openssl("req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256", "-nodes", "-days", "2", "-subj", "/CN=payload",
                  "-keyout", key, "-out", cert)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_3
    context.load_cert_chain(cert, key)

    def serve(conn):
        try:
            if conn.recv(1, socket.MSG_PEEK) == b"\x16":
                conn = context.wrap_socket(conn, server_side=True)
                if "no exchanges" not in kind:
                    conn.sendall(conn.recv(1))
            with conn:
                order, at = conn.recv(1), 0
                if order == b"?":
                    conn.sendall(b"here\n")
                    return
                if "no exchanges" not in kind:
                    conn.sendall(b"+")
                if kind == "a pause":
                    time.sleep(0.2)
                while order == b"D":
                    if "copied" in kind:
                        speed.raw(conn).sendall(plain)
                    else:
                        at = data.send(conn, at)[1]
        except OSError:
            conn.close()

    with socket.create_server((speed.PAYLOAD_IP, port), backlog=1024) as listener:
        while True:
            conn, _ = listener.accept()
            threading.Thread(target=serve, args=(conn,), daemon=True).start()


def one(port, kind, seconds=1.2):
    conn = speed.reach(port, 20)
    conn = speed.CLIENT.wrap_socket(conn, server_hostname="example.com")
    if "no exchanges" not in kind:
        conn.sendall(b"1")
        speed.read_exactly(conn, 1)
    conn.sendall(b"D")
    if "no exchanges" not in kind:
        speed.read_exactly(conn, 1)
    with conn:
        until = time.monotonic() + 0.4
        while time.monotonic() < until:
            speed.drop(conn)
        moved, t0 = 0, time.monotonic()
        while time.monotonic() - t0 < seconds:
            moved += speed.drop(conn)
        return moved * 8 / 1e9 / (time.monotonic() - t0)


def main():
    speed.fit()
    engine_cpu, load_cpu, server_cpus = speed.layout()
    os.sched_setaffinity(0, {int(load_cpu)})
    subprocess.run(["ip", "address", "replace", speed.PAYLOAD_IP + "/32", "dev", "lo"], check=True)
    folder = os.path.abspath("speed-work")
    os.makedirs(folder, exist_ok=True)
    keys = speed.make_keys(os.path.abspath("engines/xray"), folder)
    server_port, socks_port, *ports = speed.free_ports(2 + len(KINDS))
    kids = []
    for port, kind in zip(ports, KINDS):
        child = os.fork()
        if child == 0:
            payload(port, folder, kind)
            os._exit(1)
        kids.append(child)
    out = {}
    try:
        server = speed.start_server("reality", os.path.abspath("engines"), keys, server_port, folder, server_cpus)
        speed.Way.socks = socks_port
        for engine in ("xray", "mihomo", "ghostlane"):
            program = os.path.abspath("package/ghostlane-engine" if engine == "ghostlane" else "engines/" + engine)
            command = speed_lines.command(engine, program, "reality", server_port, keys, socks_port, folder, "")
            if engine == "xray" and len(sys.argv) > 1:
                path = folder + "/reality-xray.json"
                with open(path) as f:
                    settings = json.load(f)
                settings["log"] = {"loglevel": "debug", "access": "none"}
                with open(path, "w") as f:
                    json.dump(settings, f)
            speed.give(folder)
            group, _, _ = speed.started(command, ports[0], engine_cpu, "%s/why-%s.log" % (folder, engine))
            try:
                for turn in range(8):
                    for port, kind in zip(ports, KINDS):
                        cpu = group.cpu_seconds()
                        rate = one(port, kind)
                        out.setdefault(engine, {}).setdefault(kind, []).append([round(rate, 2), round(group.cpu_seconds() - cpu, 2), round(time.time(), 1)])
            finally:
                group.end()
        server.end()
    finally:
        for child in kids:
            os.kill(child, signal.SIGKILL)
        with open("results.json", "w") as f:
            json.dump(out, f)


main()
