#!/usr/bin/env python3
"""How fast Ghostlane's engine is, beside three other engines: the numbers of the release page's table.

  speed.py fetch <dir>                    the other engines and the servers of engines.json, each held to its sha256
  speed.py measure --engines <dir> --ghostlane <ghostlane-engine> --out <file.json>
                   [--lines reality,...] [--tries 5] [--seconds 4]
  speed.py pins                           engines.json with the newest release of each project, for a person to look at

`measure` needs root and a machine nobody needs (a GitHub runner): it puts an address on lo and makes cgroups. For
every line of lines.py it starts one official server on 127.0.0.1 and then, try after try, each engine in turn, the
order moving on by one each time. An engine has one processor thread to itself; what loads it runs on the thread
beside it, the servers on another core. A try is: start, the first answer through the engine, a rest, one download, one
upload, eight downloads at once, each for the same few seconds. The memory is what the engine itself holds (anonymous
memory: a phone counts that against a VPN), the processor time is the kernel's count for its cgroup.

An engine that has no such line, or fails, is written down as that and never stops the others. The numbers go to the
file; the log says what ran, not how fast.
"""
import argparse
import base64
import gzip
import hashlib
import io
import json
import os
import signal
import socket
import ssl
import struct
import subprocess
import sys
import tarfile
import threading
import time
import urllib.request
import uuid
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import lines as speed_lines  # noqa: E402

PAYLOAD_IP = "198.51.100.7"  # TEST-NET-2 on lo: an address no engine takes for a private one
SOCKS_PORT = 10800
CLIENTS = ("ghostlane", "singbox", "xray", "mihomo")
PHASES = (("down", "D", 1), ("up", "U", 1), ("many", "D", 8))


def say(text):
    print("speed %s  %s" % (time.strftime("%H:%M:%S"), text), flush=True)


def engines():
    with open(os.path.join(HERE, "engines.json")) as f:
        return json.load(f)


# ------------------------------------------------------------------ programs


def get(url):
    request = urllib.request.Request(url, headers={"User-Agent": "ghostlane-speed"})
    token = os.environ.get("GH_TOKEN")
    if token and url.startswith("https://api.github.com/"):
        request.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(request, timeout=300) as answer:
        return answer.read()


def unpack(url, blob, member):
    """The program inside a release's file."""
    if url.endswith(".tar.gz"):
        with tarfile.open(fileobj=io.BytesIO(blob)) as tar:
            name = next(m for m in tar.getmembers() if m.isfile() and os.path.basename(m.name) == member)
            return tar.extractfile(name).read()
    if url.endswith(".zip"):
        with zipfile.ZipFile(io.BytesIO(blob)) as archive:
            return archive.read(member)
    return gzip.decompress(blob) if url.endswith(".gz") else blob


def fetch(folder):
    os.makedirs(folder, exist_ok=True)
    for name, engine in engines().items():
        if "url" not in engine:
            continue
        blob = get(engine["url"])
        if hashlib.sha256(blob).hexdigest() != engine["sha256"]:
            raise SystemExit("%s: the file is not the one engines.json names" % engine["url"])
        path = os.path.join(folder, name)
        with open(path, "wb") as f:
            f.write(unpack(engine["url"], blob, engine["member"]))
        os.chmod(path, 0o755)
        say("%s %s: downloaded, its sha256 is the pinned one" % (engine["title"], engine["version"]))


def pins():
    table = engines()
    for engine in table.values():
        if "repo" not in engine:
            continue
        release = json.loads(get("https://api.github.com/repos/%s/releases/latest" % engine["repo"]))
        version = release["tag_name"].rsplit("/", 1)[-1].lstrip("v")
        url = engine["url"].replace(engine["version"], version)
        asset = next((a for a in release["assets"] if a["browser_download_url"] == url), None)
        if asset is None or not (asset.get("digest") or "").startswith("sha256:"):
            raise SystemExit("%s %s has no file %s with a sha256" % (engine["repo"], version, url))
        engine.update(version=version, url=url, sha256=asset["digest"].split(":", 1)[1])
    print(json.dumps(table, indent=2))


# ------------------------------------------------------------------- cgroups


class Group:
    """A cgroup of its own for one program and what it starts."""

    def __init__(self, name):
        self.path = "/sys/fs/cgroup/ghostlane-speed-" + name
        os.makedirs(self.path, exist_ok=True)

    def run(self, command, cpus, log):
        """Starts `command` in the group, on `cpus`; its stdin stays open, which is how Ghostlane's engine is kept running."""
        enter = 'echo $$ > "$0/cgroup.procs" && exec taskset -c "$1" "${@:2}"'
        with open(log, "ab") as out:
            return subprocess.Popen(["bash", "-c", enter, self.path, cpus] + command,
                                    stdin=subprocess.PIPE, stdout=out, stderr=out, start_new_session=True)

    def pids(self):
        with open(self.path + "/cgroup.procs") as f:
            return [int(pid) for pid in f.read().split()]

    def cpu_seconds(self):
        with open(self.path + "/cpu.stat") as f:
            return int(f.readline().split()[1]) / 1e6

    def own_mib(self):
        """The anonymous memory of every process in the group."""
        total = 0
        for pid in self.pids():
            try:
                with open("/proc/%d/status" % pid) as f:
                    total += sum(int(line.split()[1]) for line in f if line.startswith("RssAnon:"))
            except OSError:
                continue  # it has just ended
        return total / 1024

    def end(self):
        with open(self.path + "/cgroup.kill", "w") as f:
            f.write("1")
        for _ in range(100):
            if not self.pids():
                break
            time.sleep(0.05)
        os.rmdir(self.path)


# --------------------------------------------------------------- the payload


def payload(port):
    """What the engines carry: `D` is answered with bytes until the reader goes, `U` is read to its end, `?` with a line."""
    data = memoryview(os.urandom(1 << 20))

    def serve(conn):
        with conn:
            try:
                order = conn.recv(1)
                if order == b"?":
                    conn.sendall(b"here\n")
                elif order == b"D":
                    while True:
                        conn.sendall(data)
                elif order == b"U":
                    space = bytearray(1 << 20)
                    while conn.recv_into(space):
                        pass
            except OSError:
                pass

    with socket.create_server((PAYLOAD_IP, port), backlog=256) as listener:
        while True:
            conn, _ = listener.accept()
            threading.Thread(target=serve, args=(conn,), daemon=True).start()


def read_exactly(conn, count):
    data = b""
    while len(data) < count:
        part = conn.recv(count - len(data))
        if not part:
            raise OSError("closed")
        data += part
    return data


def through(port, timeout):
    """A connection to the payload through the SOCKS5 port of the engine."""
    conn = socket.create_connection(("127.0.0.1", SOCKS_PORT), timeout=timeout)
    try:
        conn.sendall(b"\x05\x01\x00")
        if read_exactly(conn, 2) != b"\x05\x00":
            raise OSError("SOCKS: no")
        conn.sendall(b"\x05\x01\x00\x01" + socket.inet_aton(PAYLOAD_IP) + struct.pack(">H", port))
        answer = read_exactly(conn, 4)
        if answer[1] != 0:
            raise OSError("SOCKS: refused")
        read_exactly(conn, (read_exactly(conn, 1)[0] if answer[3] == 3 else {1: 4, 4: 16}[answer[3]]) + 2)
        return conn
    except BaseException:
        conn.close()
        raise


def answers(port):
    """Whether one request goes through the engine and back."""
    try:
        with through(port, timeout=3) as conn:
            conn.sendall(b"?")
            return read_exactly(conn, 5) == b"here\n"
    except OSError:
        return False


class Load:
    """`streams` connections moving bytes one way until told to stop."""

    def __init__(self, port, order, streams):
        self.moved, self.failed, self.done = [0] * streams, [], False
        self.threads = [threading.Thread(target=self.move, args=(i, port, order), daemon=True) for i in range(streams)]
        for thread in self.threads:
            thread.start()

    def move(self, i, port, order):
        space = bytearray(os.urandom(1 << 20))
        try:
            with through(port, timeout=20) as conn:
                conn.sendall(order.encode())
                while not self.done:
                    count = conn.recv_into(space) if order == "D" else conn.send(space)
                    if not count:
                        raise OSError("closed")
                    self.moved[i] += count
        except OSError as e:
            if not self.done:
                self.failed.append(str(e))

    def stop(self):
        self.done = True
        for thread in self.threads:
            thread.join(25)


# --------------------------------------------------------------- the servers


def openssl(*words):
    subprocess.run(["openssl"] + list(words), check=True, capture_output=True)


def borrowed_site(folder):
    """The TLS 1.3 site the Reality server borrows its handshake from."""
    cert, key = folder + "/site.crt", folder + "/site.key"
    openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=" + speed_lines.REALITY_NAME,
            "-addext", "subjectAltName=DNS:" + speed_lines.REALITY_NAME, "-keyout", key, "-out", cert)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_3
    context.set_alpn_protocols(["h2", "http/1.1"])
    context.load_cert_chain(cert, key)
    listener = socket.create_server(("127.0.0.1", 0), backlog=64)

    def serve(conn):
        try:
            conn.settimeout(15)
            with context.wrap_socket(conn, server_side=True) as tls:
                while tls.recv(4096):
                    pass
        except OSError:
            conn.close()

    def accept():
        while True:
            conn, _ = listener.accept()
            threading.Thread(target=serve, args=(conn,), daemon=True).start()

    threading.Thread(target=accept, daemon=True).start()
    return "127.0.0.1:%d" % listener.getsockname()[1]


def make_keys(xray, folder):
    out = subprocess.run([xray, "x25519"], check=True, capture_output=True, text=True).stdout
    private, public = [row.split(":", 1)[1].strip() for row in out.splitlines() if ":" in row][:2]
    cert, cert_key = folder + "/server.crt", folder + "/server.key"
    openssl("req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256", "-nodes", "-days", "2",
            "-subj", "/CN=" + speed_lines.TLS_NAME, "-addext", "subjectAltName=DNS:" + speed_lines.TLS_NAME, "-keyout", cert_key, "-out", cert)
    with open(cert) as f:
        cert_sha256 = hashlib.sha256(ssl.PEM_cert_to_DER_cert(f.read())).hexdigest()
    return {"private": private, "public": public, "short_id": "ab12cd34", "uuid": str(uuid.uuid4()), "password": os.urandom(12).hex(),
            "ss_key": base64.b64encode(os.urandom(16)).decode(), "cert": cert, "cert_key": cert_key, "cert_sha256": cert_sha256,
            "target": borrowed_site(folder)}


def free_ports(count):
    held = [socket.create_server(("127.0.0.1", 0)) for _ in range(count)]
    ports = [s.getsockname()[1] for s in held]
    for s in held:
        s.close()
    return ports


def start_server(line, programs, keys, port, folder, cpus):
    kind = speed_lines.LINES[line][1]
    if kind == "hysteria":
        path = folder + "/server.json"
        settings = {"listen": "127.0.0.1:%d" % port, "tls": {"cert": keys["cert"], "key": keys["cert_key"]},
                    "auth": {"type": "password", "password": keys["password"]}}
        command = [programs + "/hysteria", "server", "-c", path]
    else:
        path = folder + "/server.json"
        settings = {"log": {"loglevel": "warning"}, "inbounds": [speed_lines.server_inbound(line, port, keys)],
                    # an Xray server refuses addresses like the payload's unless its list says something else
                    "outbounds": [{"protocol": "freedom", "settings": {"ipsBlocked": ["192.0.2.0/24"]}}]}
        command = [programs + "/xray", "run", "-c", path]
    with open(path, "w") as f:
        json.dump(settings, f)
    group = Group("server")
    process = group.run(command, cpus, folder + "/server.log")
    time.sleep(1.5)
    if process.poll() is not None:
        raise SystemExit("the server of %s did not start: %s" % (line, tail(folder + "/server.log")))
    return group


def tail(path):
    with open(path, errors="replace") as f:
        return " | ".join(row.strip() for row in f.read().splitlines()[-3:])[:400]


# -------------------------------------------------------------------- a try


def one_try(command, port, cpus, seconds, log):
    """One engine once: its numbers, or what went wrong."""
    group = Group("client")
    began = time.monotonic()
    process = group.run(command, cpus, log)
    try:
        while not answers(port):
            if process.poll() is not None:
                raise RuntimeError("it stopped: " + tail(log))
            if time.monotonic() - began > 20:
                raise RuntimeError("nothing came through in 20 s: " + tail(log))
            time.sleep(0.002)
        result = {"start_ms": (time.monotonic() - began) * 1000}
        time.sleep(1.5)
        result["rest_mib"] = peak = group.own_mib()
        for name, order, streams in PHASES:
            load = Load(port, order, streams)
            time.sleep(0.5)  # the first half second is not counted: connections open, windows grow
            t0, cpu0, moved0 = time.monotonic(), group.cpu_seconds(), sum(load.moved)
            while time.monotonic() - t0 < seconds:
                peak = max(peak, group.own_mib())
                time.sleep(0.1)
            t1, cpu1, moved1 = time.monotonic(), group.cpu_seconds(), sum(load.moved)
            load.stop()
            if load.failed or moved1 == moved0:
                raise RuntimeError("%s: %s" % (name, "; ".join(load.failed[:2]) or "nothing moved"))
            result[name + "_gbit"] = (moved1 - moved0) * 8 / 1e9 / (t1 - t0)
            result[name + "_cpu"] = (cpu1 - cpu0) / ((moved1 - moved0) / 1e9)
        result["peak_mib"] = peak
        return result
    finally:
        group.end()


def layout():
    """Processor lists for the engine, what loads it, and the servers."""
    cores = set()
    for cpu in range(os.cpu_count()):
        with open("/sys/devices/system/cpu/cpu%d/topology/thread_siblings_list" % cpu) as f:
            cores.add(f.read().strip().replace("-", ","))
    pairs = sorted(core.split(",") for core in cores if len(core.split(",")) == 2)
    if len(pairs) >= 2:
        return pairs[0][0], pairs[0][1], ",".join(pairs[1])
    if os.cpu_count() >= 4:
        return "0", "3", "1,2"
    raise SystemExit("four processor threads are needed")


def machine():
    with open("/proc/cpuinfo") as f:
        return next((row.split(":", 1)[1].strip() for row in f if row.startswith("model name")), "unknown")


def measure(args):
    engine_cpu, load_cpu, server_cpus = layout()
    os.sched_setaffinity(0, {int(load_cpu)})
    subprocess.run(["ip", "address", "replace", PAYLOAD_IP + "/32", "dev", "lo"], check=True)
    subprocess.run(["sysctl", "-qw", "net.core.rmem_max=7500000", "net.core.wmem_max=7500000"], check=True)
    folder = os.path.abspath(args.work)
    os.makedirs(folder, exist_ok=True)
    programs = {"ghostlane": os.path.abspath(args.ghostlane)}
    programs.update({name: os.path.join(os.path.abspath(args.engines), name) for name in CLIENTS[1:]})
    keys = make_keys(programs["xray"], folder)
    server_port, payload_port = free_ports(2)
    child = os.fork()
    if child == 0:
        payload(payload_port)
    try:
        run_lines(args, programs, keys, server_port, payload_port, engine_cpu, server_cpus, folder)
    finally:
        os.kill(child, signal.SIGKILL)


def run_lines(args, programs, keys, server_port, payload_port, engine_cpu, server_cpus, folder):
    results = {"machine": machine(), "tries": args.tries, "seconds": args.seconds, "lines": {}}
    for line in args.lines.split(","):
        server = start_server(line, os.path.abspath(args.engines), keys, server_port, folder, server_cpus)
        table = results["lines"][line] = {name: {"tries": [], "error": None} for name in CLIENTS}
        try:
            for number in range(args.tries):
                order = CLIENTS[number % len(CLIENTS):] + CLIENTS[:number % len(CLIENTS)]
                for name in order:
                    if table[name]["error"]:
                        continue
                    log = "%s/%s-%s.log" % (folder, line, name)
                    command = speed_lines.command(name, programs[name], line, server_port, keys, SOCKS_PORT, folder)
                    try:
                        table[name]["tries"].append(one_try(command, payload_port, engine_cpu, args.seconds, log))
                    except (RuntimeError, OSError) as e:
                        table[name]["error"] = str(e)
                        say("%s, %s, try %d: %s" % (line, name, number + 1, e))
                say("%s: try %d of %d done" % (line, number + 1, args.tries))
        finally:
            server.end()
        with open(args.out, "w") as f:
            json.dump(results, f, indent=1)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parts = parser.add_subparsers(dest="part", required=True)
    parts.add_parser("fetch").add_argument("folder")
    parts.add_parser("pins")
    run = parts.add_parser("measure")
    run.add_argument("--engines", required=True)
    run.add_argument("--ghostlane", required=True)
    run.add_argument("--out", required=True)
    run.add_argument("--work", default="speed-work")
    run.add_argument("--lines", default=",".join(speed_lines.LINES))
    run.add_argument("--tries", type=int, default=5)
    run.add_argument("--seconds", type=float, default=4)
    args = parser.parse_args()
    if args.part == "fetch":
        fetch(args.folder)
    elif args.part == "pins":
        pins()
    else:
        measure(args)


if __name__ == "__main__":
    main()
