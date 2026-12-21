#!/usr/bin/env python3
"""The benchmark driver: Python standard library only, run as root on a CI runner.

  bench.py inventory <dir>...       what is in each unpacked client package
  bench.py serve <port>             the payload source and sink (internal)
  bench.py run [options]            the measurements

Each client runs in a cgroup of its own, pinned to its own CPUs; the neutral
server and the payload server run in cgroups and CPUs of their own. See
scripts/bench/run.sh for how the pieces are put together.
"""
import argparse
import hashlib
import json
import os
import re
import resource
import shutil
import signal
import socket
import statistics
import ssl
import struct
import subprocess
import sys
import threading
import time

CG_ROOT = "/sys/fs/cgroup"
TARGET_IP = "198.51.100.7"  # TEST-NET-2, put on lo: a public-looking address, so no client treats it as a private range
GIB = 1 << 30


def log(msg):
    print("[bench %s] %s" % (time.strftime("%H:%M:%S"), msg), file=sys.stderr, flush=True)


# ----------------------------------------------------------------- inventory

GO_MARKERS = (b"\xff Go buildinf:", b"Go build ID", b"runtime.goexit", b"runtime.gopanic")
RUST_MARKERS = (b"/rustc/", b"rust_begin_unwind", b"core::panicking")


def scan_markers(path):
    """Which Go and Rust markers an executable holds (read in chunks, overlap kept)."""
    found = {m: False for m in GO_MARKERS + RUST_MARKERS}
    keep = max(len(m) for m in found) - 1
    tail = b""
    with open(path, "rb") as f:
        while True:
            chunk = f.read(8 << 20)
            if not chunk:
                break
            data = tail + chunk
            for m in found:
                if not found[m] and m in data:
                    found[m] = True
            tail = data[-keep:]
    go = [m.decode("latin1").strip() for m in GO_MARKERS if found[m]]
    rust = [m.decode("latin1") for m in RUST_MARKERS if found[m]]
    return go, rust


def inventory(dirs):
    out = {}
    for d in dirs:
        rows = []
        for name in sorted(os.listdir(d)):
            p = os.path.join(d, name)
            if not os.path.isfile(p) or not os.access(p, os.X_OK):
                continue
            with open(p, "rb") as f:
                magic = f.read(4)
            if magic != b"\x7fELF":
                continue
            go, rust = scan_markers(p)
            kind = "Go" if go else ("Rust" if rust else "unknown")
            rows.append({"file": name, "bytes": os.path.getsize(p), "kind": kind, "go_markers": go, "rust_markers": rust})
            log("%s/%s: %d bytes, %s (go markers %s, rust markers %s)" % (d, name, os.path.getsize(p), kind, go, rust))
        out[d] = rows
    return out


# ------------------------------------------------------------------ cgroups

CLK_TCK = os.sysconf("SC_CLK_TCK")


def proc_name(pid):
    try:
        return os.path.basename(os.readlink("/proc/%d/exe" % pid))
    except OSError:
        return "?"


def thread_table(cg):
    """{(pid, tid): (process, thread name, utime ticks, stime ticks, voluntary switches, involuntary switches)}."""
    t = {}
    for pid in cg.pids():
        pname = proc_name(pid)
        try:
            tids = os.listdir("/proc/%d/task" % pid)
        except OSError:
            continue
        for tid in tids:
            try:
                stat = open("/proc/%d/task/%s/stat" % (pid, tid)).read()
                status = open("/proc/%d/task/%s/status" % (pid, tid)).read()
            except OSError:
                continue
            comm = stat[stat.index("(") + 1:stat.rindex(")")]
            f = stat[stat.rindex(")") + 2:].split()
            vol = re.search(r"^voluntary_ctxt_switches:\s+(\d+)", status, re.M)
            inv = re.search(r"^nonvoluntary_ctxt_switches:\s+(\d+)", status, re.M)
            t[(pid, int(tid))] = (pname, comm, int(f[11]), int(f[12]), int(vol.group(1)) if vol else 0, int(inv.group(1)) if inv else 0)
    return t


def thread_diff(t0, t1):
    """Per (process, thread name): [user s, system s, voluntary, involuntary] grown between two tables."""
    out = {}
    for key, v in t1.items():
        b = t0.get(key, (v[0], v[1], 0, 0, 0, 0))
        row = out.setdefault((v[0], v[1]), [0.0, 0.0, 0, 0])
        row[0] += (v[2] - b[2]) / CLK_TCK
        row[1] += (v[3] - b[3]) / CLK_TCK
        row[2] += v[4] - b[4]
        row[3] += v[5] - b[5]
    return out


def thread_rows(diff, top=6):
    rows = sorted(diff.items(), key=lambda kv: -(kv[1][0] + kv[1][1]))[:top]
    return [{"process": k[0], "thread": k[1], "user_s": round(v[0], 2), "system_s": round(v[1], 2)} for k, v in rows if v[0] + v[1] > 0]




def enable_controllers():
    try:
        with open(CG_ROOT + "/cgroup.subtree_control", "w") as f:
            f.write("+cpu +memory")
    except OSError as e:
        log("could not enable cpu and memory in the root cgroup: %s" % e)
    try:
        log("root cgroup controllers: %s; subtree: %s" % (open(CG_ROOT + "/cgroup.controllers").read().strip(),
                                                         open(CG_ROOT + "/cgroup.subtree_control").read().strip()))
    except OSError as e:
        log("no cgroup v2 here: %s" % e)


class Cg:
    def __init__(self, name):
        self.path = "%s/gl-bench-%s" % (CG_ROOT, name)
        os.makedirs(self.path, exist_ok=True)

    def pids(self):
        try:
            return [int(x) for x in open(self.path + "/cgroup.procs").read().split()]
        except OSError:
            return []

    def cpu_usec(self):
        v = {}
        for line in open(self.path + "/cpu.stat"):
            k, _, n = line.partition(" ")
            v[k] = int(n)
        return v.get("user_usec", 0) + v.get("system_usec", 0)

    def mem_peak_kib(self):
        try:
            return int(open(self.path + "/memory.peak").read()) // 1024
        except (OSError, ValueError):
            return None

    def mem_current_kib(self):
        try:
            return int(open(self.path + "/memory.current").read()) // 1024
        except (OSError, ValueError):
            return None

    def rss_hwm_kib(self):
        """(sum of VmRSS, sum of VmHWM, process count) over the cgroup's processes."""
        m = self.mem_stats()
        return m["rss"], m["hwm"], m["n"]

    def mem_stats(self):
        """Sums over the cgroup's processes, in KiB: VmRSS, VmHWM, RssAnon, RssFile, RssShmem (status)
        and Pss, Pss_Anon, Pss_File (smaps_rollup); n is the process count."""
        t = {k: 0 for k in ("rss", "hwm", "anon", "file", "shmem", "pss", "pss_anon", "pss_file", "n")}
        keys = (("VmRSS", "rss"), ("VmHWM", "hwm"), ("RssAnon", "anon"), ("RssFile", "file"), ("RssShmem", "shmem"))
        for pid in self.pids():
            try:
                txt = open("/proc/%d/status" % pid).read()
            except OSError:
                continue
            if not re.search(r"^VmRSS:", txt, re.M):
                continue
            t["n"] += 1
            for name, key in keys:
                m = re.search(r"^%s:\s+(\d+)" % name, txt, re.M)
                if m:
                    t[key] += int(m.group(1))
            try:
                sm = open("/proc/%d/smaps_rollup" % pid).read()
            except OSError:
                continue
            for name, key in (("Pss", "pss"), ("Pss_Anon", "pss_anon"), ("Pss_File", "pss_file")):
                m = re.search(r"^%s:\s+(\d+)" % name, sm, re.M)
                if m:
                    t[key] += int(m.group(1))
        return t

    def voluntary_switches(self):
        """Sum of voluntary_ctxt_switches over every thread of every process in the cgroup."""
        total = 0
        for pid in self.pids():
            try:
                tasks = os.listdir("/proc/%d/task" % pid)
            except OSError:
                continue
            for tid in tasks:
                try:
                    for line in open("/proc/%d/task/%s/status" % (pid, tid)):
                        if line.startswith("voluntary_ctxt_switches:"):
                            total += int(line.split()[1])
                            break
                except OSError:
                    continue
        return total

    def io_bytes(self):
        """rchar + wchar over the cgroup's processes: the bytes a server read and wrote."""
        total = 0
        for pid in self.pids():
            try:
                for line in open("/proc/%d/io" % pid):
                    k, _, v = line.partition(":")
                    if k in ("rchar", "wchar"):
                        total += int(v)
            except OSError:
                continue
        return total

    def kill(self):
        try:
            with open(self.path + "/cgroup.kill", "w") as f:
                f.write("1")
        except OSError:
            for pid in self.pids():
                try:
                    os.kill(pid, signal.SIGKILL)
                except OSError:
                    pass
        for _ in range(50):
            if not self.pids():
                break
            time.sleep(0.1)

    def remove(self):
        self.kill()
        try:
            os.rmdir(self.path)
        except OSError:
            pass


def spawn(cmd, cg, cpus, logpath, env=None):
    """Starts cmd inside the cgroup and pinned to cpus (taskset); the shell moves itself in first."""
    script = 'echo $$ > "$0/cgroup.procs"; exec taskset -c "$1" "${@:2}"'
    lf = open(logpath, "ab")
    return subprocess.Popen(["bash", "-c", script, cg.path, cpus] + cmd, stdout=lf, stderr=subprocess.STDOUT,
                            stdin=subprocess.DEVNULL, env=env, start_new_session=True)


class Sampler(threading.Thread):
    """The largest tree RSS, RssAnon and PSS seen while it ran."""

    def __init__(self, cg, every=0.2):
        super().__init__(daemon=True)
        self.cg, self.every, self.stop_flag = cg, every, threading.Event()
        self.max = {"rss": 0, "anon": 0, "pss": 0}

    def run(self):
        while not self.stop_flag.is_set():
            m = self.cg.mem_stats()
            for k in self.max:
                self.max[k] = max(self.max[k], m[k])
            self.stop_flag.wait(self.every)

    def stop(self):
        self.stop_flag.set()
        self.join()
        return self.max


# ------------------------------------------------------------ payload server


def recv_until(s, token, limit=4096):
    data = b""
    while token not in data and len(data) < limit:
        c = s.recv(4096)
        if not c:
            break
        data += c
    return data


COUNTER = [0]  # probe requests answered by this process


def serve(port):
    buf = os.urandom(1 << 20)
    ls = socket.socket()
    ls.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    ls.bind((TARGET_IP, port))
    ls.listen(256)

    def handle(c):
        try:
            c.settimeout(120)
            head = recv_until(c, b"\n")
            if os.environ.get("BENCH_SINK_LOG"):
                print("sink: %s first bytes %r" % (c.getpeername(), head[:60]), file=sys.stderr, flush=True)
            if head.startswith(b"GET /count"):
                head = head if b"\r\n\r\n" in head else head + recv_until(c, b"\r\n\r\n")
                body = str(COUNTER[0]).encode()
                c.sendall(b"HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: %d\r\n\r\n" % len(body) + body)
                c.shutdown(socket.SHUT_WR)
                time.sleep(0.2)
                return
            if head.startswith(b"GET "):
                COUNTER[0] += 1
                # read the whole request first: closing with unread bytes sends a reset, and a reset can eat the answer
                head = head if b"\r\n\r\n" in head else head + recv_until(c, b"\r\n\r\n")
                c.sendall(b"HTTP/1.1 204 No Content\r\nConnection: close\r\nContent-Length: 0\r\n\r\n")
                c.shutdown(socket.SHUT_WR)
                time.sleep(0.2)
                return
            line, _, rest = head.partition(b"\n")
            parts = line.split()
            cmd, n = parts[0], int(parts[1])
            rate = int(parts[2]) if len(parts) > 2 else 0
            if cmd == b"D":
                mv = memoryview(buf)
                t_start, sent = time.time(), 0
                while n > 0:
                    k = min(n, 65536 if rate else len(buf))
                    c.sendall(mv[:k])
                    n -= k
                    if rate:
                        sent += k
                        d = t_start + sent * 8 / (rate * 1e6) - time.time()
                        if d > 0:
                            time.sleep(d)
            elif cmd == b"U":
                n -= len(rest)
                scratch = bytearray(1 << 20)
                while n > 0:
                    k = c.recv_into(scratch, min(n, len(scratch)))
                    if not k:
                        return
                    n -= k
                c.sendall(b"OK\n")
        except (OSError, ValueError):
            pass
        finally:
            c.close()

    while True:
        c, _ = ls.accept()
        threading.Thread(target=handle, args=(c,), daemon=True).start()


# ---------------------------------------------------------- SOCKS5 and loads


def recvn(s, n):
    data = b""
    while len(data) < n:
        c = s.recv(n - len(data))
        if not c:
            raise OSError("closed")
        data += c
    return data


def socks_connect(proxy_port, host, port, timeout):
    s = socket.create_connection(("127.0.0.1", proxy_port), timeout=timeout)
    s.settimeout(timeout)
    try:
        s.sendall(b"\x05\x01\x00")
        if recvn(s, 2) != b"\x05\x00":
            raise OSError("socks: no-auth refused")
        s.sendall(b"\x05\x01\x00\x01" + socket.inet_aton(host) + struct.pack(">H", port))
        head = recvn(s, 4)
        if head[1] != 0:
            raise OSError("socks: connect refused (%d)" % head[1])
        if head[3] == 3:
            recvn(s, recvn(s, 1)[0] + 2)
        else:
            recvn(s, {1: 4, 4: 16}.get(head[3], 0) + 2)
        s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        return s
    except Exception:
        s.close()
        raise


def probe_once(proxy_port, port, timeout=3):
    try:
        s = socks_connect(proxy_port, TARGET_IP, port, timeout)
    except OSError:
        return False
    try:
        s.sendall(b"GET /generate_204 HTTP/1.1\r\nHost: bench\r\nConnection: close\r\n\r\n")
        return b" 204" in s.recv(200)
    except OSError:
        return False
    finally:
        s.close()


RATE_MBIT = [0]


def transfer(proxy_port, port, kind, nbytes, streams, deadline_s):
    """kind D (download) or U (upload), `streams` parallel streams of nbytes each.
    Returns (bytes moved, wall seconds, errors, timed_out)."""
    socks = [socks_connect(proxy_port, TARGET_IP, port, 20) for _ in range(streams)]
    moved = [0] * streams
    errors = []
    timed_out = [False]
    buf = os.urandom(1 << 20)
    stop_at = [0.0]
    times = [None] * streams
    ready = threading.Barrier(streams + 1)

    def work(i):
        s = socks[i]
        s.settimeout(30)
        try:
            ready.wait()
            t0 = time.time()
            s.sendall((b"%s %d %d\n" % (kind.encode(), nbytes, RATE_MBIT[0])) if (RATE_MBIT[0] and kind == "D") else (b"%s %d\n" % (kind.encode(), nbytes)))
            if kind == "D":
                scratch = bytearray(1 << 20)
                while moved[i] < nbytes:
                    if time.time() > stop_at[0]:
                        timed_out[0] = True
                        break
                    k = s.recv_into(scratch, min(nbytes - moved[i], len(scratch)))
                    if not k:
                        raise OSError("closed after %d bytes" % moved[i])
                    moved[i] += k
            else:
                mv = memoryview(buf)
                t_pace = time.time()
                while moved[i] < nbytes:
                    if time.time() > stop_at[0]:
                        timed_out[0] = True
                        break
                    k = min(nbytes - moved[i], 65536 if RATE_MBIT[0] else len(buf))
                    s.sendall(mv[:k])
                    moved[i] += k
                    if RATE_MBIT[0]:
                        d = t_pace + moved[i] * 8 / (RATE_MBIT[0] * 1e6) - time.time()
                        if d > 0:
                            time.sleep(d)
                if moved[i] == nbytes:
                    if recvn(s, 3) != b"OK\n":
                        raise OSError("no OK")
            times[i] = time.time() - t0
        except OSError as e:
            errors.append(str(e))
        finally:
            s.close()

    threads = [threading.Thread(target=work, args=(i,), daemon=True) for i in range(streams)]
    for t in threads:
        t.start()
    stop_at[0] = time.time() + deadline_s
    ready.wait()
    t0 = time.time()
    for t in threads:
        t.join()
    wall = time.time() - t0
    return sum(moved), wall, errors, timed_out[0]


# ------------------------------------------------------------------- servers


def run_cmd(cmd, **kw):
    return subprocess.run(cmd, check=True, capture_output=True, text=True, **kw).stdout


def free_ports(n, lo=20000, hi=29999):
    out, socks = [], []
    for p in range(lo, hi):
        s = socket.socket()
        try:
            s.bind(("127.0.0.1", p))
        except OSError:
            s.close()
            continue
        socks.append(s)
        out.append(p)
        if len(out) == n:
            break
    for s in socks:
        s.close()
    return out


def start_reality_target(work):
    """What a REALITY server mirrors: a local TLS 1.3 site (h2 offered, an RSA certificate)."""
    cert, key = os.path.join(work, "target.crt"), os.path.join(work, "target.key")
    run_cmd(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=target.bench.test",
             "-addext", "subjectAltName=DNS:target.bench.test", "-keyout", key, "-out", cert])
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_3
    ctx.set_alpn_protocols(["h2", "http/1.1"])
    ctx.load_cert_chain(cert, key)
    ls = socket.socket()
    ls.bind(("127.0.0.1", 0))
    ls.listen(64)

    def one(conn):
        try:
            conn.settimeout(15)
            with ctx.wrap_socket(conn, server_side=True) as tls:
                while tls.recv(4096):
                    pass
        except (OSError, ssl.SSLError):
            pass
        finally:
            conn.close()

    def accept():
        while True:
            try:
                conn, _ = ls.accept()
            except OSError:
                return
            threading.Thread(target=one, args=(conn,), daemon=True).start()

    threading.Thread(target=accept, daemon=True).start()
    return "127.0.0.1:%d" % ls.getsockname()[1]


def reality_keys(xray):
    out = run_cmd([xray, "x25519"])
    vals = [l.split(":", 1)[1].strip() for l in out.splitlines() if ":" in l]
    if len(vals) < 2 or not all(vals[:2]):
        raise SystemExit("cannot read `xray x25519`: %r" % out)
    return vals[0], vals[1]


def write_servers(args, work):
    """Starts the neutral servers; returns {line: link} and the server cgroup."""
    ports = free_ports(4)
    p_reality, p_xhttp, p_hy2, p_sink = ports
    target = start_reality_target(work)
    priv, pub = reality_keys(args.xray)
    uuid_r, uuid_x = "11111111-1111-1111-1111-111111111111", "22222222-2222-2222-2222-222222222222"
    xray_cfg = {
        "log": {"loglevel": os.environ.get("BENCH_XRAY_LOG", "warning")},
        "inbounds": [
            {"tag": "reality", "listen": "127.0.0.1", "port": p_reality, "protocol": "vless",
             "settings": {"clients": [{"id": uuid_r, "flow": "xtls-rprx-vision"}], "decryption": "none"},
             "streamSettings": {"network": "raw", "security": "reality",
                                "realitySettings": {"dest": target, "serverNames": ["reality.bench.test"],
                                                    "privateKey": priv, "shortIds": ["ab12cd34"]}}},
            {"tag": "xhttp", "listen": "127.0.0.1", "port": p_xhttp, "protocol": "vless",
             "settings": {"clients": [{"id": uuid_x}], "decryption": "none"},
             "streamSettings": {"network": "xhttp", "security": "reality",
                                "realitySettings": {"dest": target, "serverNames": ["reality.bench.test"],
                                                    "privateKey": priv, "shortIds": ["cd34"]},
                                "xhttpSettings": {"host": "reality.bench.test", "path": "/download", "mode": "auto"}}},
        ],
        # the payload address is TEST-NET-2, which this Xray refuses by default (settings.ipsBlocked), so the list is set to an unrelated range
        "outbounds": [{"protocol": "freedom", "tag": "direct", "settings": {"ipsBlocked": ["192.0.2.0/24"]}}],
    }
    xray_path = os.path.join(work, "xray-server.json")
    json.dump(xray_cfg, open(xray_path, "w"))
    cert, key = os.path.join(work, "hy.crt"), os.path.join(work, "hy.key")
    run_cmd(["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256", "-nodes", "-days", "2",
             "-subj", "/CN=hy.example.com", "-addext", "subjectAltName=DNS:hy.example.com", "-keyout", key, "-out", cert])
    HY_CERT[0] = cert
    pw = hashlib.sha256(os.urandom(16)).hexdigest()[:24]
    hy_path = os.path.join(work, "hysteria-server.yaml")
    open(hy_path, "w").write("listen: 127.0.0.1:%d\ntls:\n  cert: %s\n  key: %s\nauth:\n  type: password\n  password: %s\n"
                             % (p_hy2, cert, key, pw))
    links = {
        "reality": "vless://%s@127.0.0.1:%d?security=reality&encryption=none&pbk=%s&sid=ab12cd34&fp=chrome&sni=reality.bench.test&flow=xtls-rprx-vision&type=tcp#bench-reality" % (uuid_r, p_reality, pub),
        "xhttp": "vless://%s@127.0.0.1:%d?type=xhttp&security=reality&encryption=none&pbk=%s&sid=cd34&fp=chrome&sni=reality.bench.test&path=%%2Fdownload&host=reality.bench.test&mode=packet-up#bench-xhttp" % (uuid_x, p_xhttp, pub),
        "hysteria2": "hysteria2://%s@127.0.0.1:%d?sni=hy.example.com&insecure=1#bench-hysteria2" % (pw, p_hy2),
    }
    args.hy_cmd = [args.hysteria, "server", "-c", hy_path]
    srv = {"xray": (Cg("xray"), [args.xray, "run", "-c", xray_path], args.server_cpus_a),
           "hysteria": (Cg("hysteria"), [args.hysteria, "server", "-c", hy_path], args.server_cpus_b),
           "sink": (Cg("sink"), [sys.executable, "-I", os.path.abspath(__file__), "serve", str(p_sink)], args.gen_cpus)}
    procs = {}
    for name, (cg, cmd, cpus) in srv.items():
        procs[name] = spawn(cmd, cg, cpus, os.path.join(args.logs, "server-%s.log" % name))
    # wait until each listens
    deadline = time.time() + 30
    for name, port, host in (("xray", p_reality, "127.0.0.1"), ("xray", p_xhttp, "127.0.0.1"), ("sink", p_sink, TARGET_IP)):
        while True:
            try:
                socket.create_connection((host, port), timeout=1).close()
                break
            except OSError:
                if time.time() > deadline or procs[name].poll() is not None:
                    raise SystemExit("%s does not listen on %s:%d, see server-%s.log" % (name, host, port, name))
                time.sleep(0.2)
    time.sleep(1.0)
    if procs["hysteria"].poll() is not None:
        raise SystemExit("hysteria server exited, see server-hysteria.log")
    return links, {n: s[0] for n, s in srv.items()}, p_sink


# ----------------------------------------------------------------- one run


def cli(binary, sock, work, *a, timeout=60):
    env = {"PATH": os.environ.get("PATH", ""), "HOME": work}
    r = subprocess.run(["taskset", "-c", ARGS.gen_cpus, binary] + list(a) + ["--socket", sock], capture_output=True, text=True,
                       timeout=timeout, env=env)
    return r.returncode, (r.stdout + r.stderr).strip()


def warm_files(d):
    """The bench's rule before every start: every file of the client's package is read once, so its pages are in the page cache."""
    n = 0
    for root, _, files in os.walk(d):
        for f in files:
            try:
                with open(os.path.join(root, f), "rb") as fh:
                    while fh.read(1 << 20):
                        pass
                n += 1
            except OSError:
                pass
    return n


def drop_caches():
    os.sync()
    open("/proc/sys/vm/drop_caches", "w").write("3")


def proc_mem_rows(cg):
    """Per process of the client tree: Rss, RssAnon, RssFile (KiB), keyed by executable name."""
    out = {}
    for pid in cg.pids():
        try:
            st = open("/proc/%d/status" % pid).read()
        except OSError:
            continue
        row = out.setdefault(proc_name(pid), {"rss": 0, "anon": 0, "file": 0})
        for k, key in (("rss", "VmRSS"), ("anon", "RssAnon"), ("file", "RssFile")):
            m = re.search(r"^%s:\s+(\d+)" % key, st, re.M)
            row[k] += int(m.group(1)) if m else 0
    return out


class CpuSampler(threading.Thread):
    """Every 20 ms: the processor of each running thread of the given cgroups. {group: {cpu: samples}}."""
    def __init__(self, cgs):
        super().__init__(daemon=True)
        self.cgs, self.done, self.out = cgs, False, {k: {} for k in cgs}

    def run(self):
        while not self.done:
            for k, cg in self.cgs.items():
                for pid in cg.pids():
                    try:
                        for tid in os.listdir("/proc/%d/task" % pid):
                            st = open("/proc/%d/task/%s/stat" % (pid, tid)).read()
                            f = st[st.rindex(")") + 2:].split()
                            if f[0] == "R":
                                self.out[k][int(f[36])] = self.out[k].get(int(f[36]), 0) + 1
                    except (OSError, ValueError, IndexError):
                        pass
            time.sleep(0.02)

    def stop(self):
        self.done = True
        self.join(timeout=2)
        return {k: {str(c): n for c, n in sorted(v.items())} for k, v in self.out.items()}



STOCK_NAMES = ("singbox", "xraycore", "mihomo")
PRIVATE = False


def parse_link(link):
    """The parameters of one of the bench's links: (scheme, userinfo, port, {query})."""
    import urllib.parse as up
    u = up.urlsplit(link)
    q = {k: v[0] for k, v in up.parse_qs(u.query).items()}
    return u.scheme, up.unquote(u.username or ""), u.port, q


HY_CERT = [""]


def xray_pin():
    """This Xray has no switch that skips certificate checks; it takes the SHA-256 of the server's certificate instead (the bench's own self-signed one)."""
    import ssl
    pem = open(HY_CERT[0]).read()
    return {"pinnedPeerCertSha256": hashlib.sha256(ssl.PEM_cert_to_DER_cert(pem)).hexdigest()}


def stock_config(name, line, link, socks_port=1080):
    """(file name, text, command words after the binary) for a stock engine: one process, a SOCKS5 inbound on 127.0.0.1, one outbound.
    Settings that are not the engine's defaults are the log level, the sniffing switch, the TLS fingerprint option and the listener's address."""
    scheme, user, port, q = parse_link(link)
    sni, fp = q.get("sni", ""), q.get("fp", "chrome")
    if name == "singbox":
        if line == "hysteria2":
            ob = {"type": "hysteria2", "tag": "proxy", "server": "127.0.0.1", "server_port": port, "password": user,
                  "tls": {"enabled": True, "server_name": sni, "insecure": q.get("insecure") == "1"}}
        else:
            ob = {"type": "vless", "tag": "proxy", "server": "127.0.0.1", "server_port": port, "uuid": user,
                  "tls": {"enabled": True, "server_name": sni, "utls": {"enabled": True, "fingerprint": fp},
                          "reality": {"enabled": True, "public_key": q["pbk"], "short_id": q["sid"]}}}
            if line == "reality":
                ob["flow"] = q.get("flow", "")
            else:
                ob["transport"] = {"type": "xhttp", "path": q.get("path", "/"), "host": q.get("host", ""), "mode": q.get("mode", "auto")}
        cfg = {"log": {"disabled": True}, "inbounds": [{"type": "socks", "tag": "in", "listen": "127.0.0.1", "listen_port": socks_port}],
               "outbounds": [ob], "route": {"final": "proxy"}}
        return "config.json", json.dumps(cfg, indent=1), ["run", "-c"]
    if name == "xraycore":
        if line == "hysteria2":
            ob = {"protocol": "hysteria", "tag": "proxy", "settings": {"version": 2, "address": "127.0.0.1", "port": port},
                  "streamSettings": {"network": "hysteria", "security": "tls", "tlsSettings": dict({"serverName": sni}, **xray_pin()),
                                     "hysteriaSettings": {"version": 2, "auth": user}}}
        else:
            usr = {"id": user, "encryption": "none"}
            ss = {"security": "reality", "realitySettings": {"serverName": sni, "fingerprint": fp, "publicKey": q["pbk"], "shortId": q["sid"]}}
            if line == "reality":
                usr["flow"] = q.get("flow", "")
                ss["network"] = "raw"
            else:
                ss["network"] = "xhttp"
                ss["xhttpSettings"] = {"host": q.get("host", ""), "path": q.get("path", "/"), "mode": q.get("mode", "auto")}
            ob = {"protocol": "vless", "tag": "proxy", "settings": {"vnext": [{"address": "127.0.0.1", "port": port, "users": [usr]}]}, "streamSettings": ss}
        cfg = {"log": {"loglevel": "none"}, "inbounds": [{"listen": "127.0.0.1", "port": socks_port, "protocol": "socks", "settings": {"udp": False, "auth": "noauth"},
                                                          "sniffing": {"enabled": False}}], "outbounds": [ob]}
        return "config.json", json.dumps(cfg, indent=1), ["run", "-c"]
    if name == "mihomo":
        if line == "hysteria2":
            px = "{name: proxy, type: hysteria2, server: 127.0.0.1, port: %d, password: \"%s\", sni: \"%s\", skip-cert-verify: %s}" % (port, user, sni, "true" if q.get("insecure") == "1" else "false")
        else:
            px = ("{name: proxy, type: vless, server: 127.0.0.1, port: %d, uuid: \"%s\", udp: false, tls: true, servername: \"%s\", client-fingerprint: %s, "
                  "reality-opts: {public-key: \"%s\", short-id: \"%s\"}" % (port, user, sni, fp, q["pbk"], q["sid"]))
            if line == "reality":
                px += ", network: tcp, flow: %s}" % q.get("flow", "")
            else:
                px += ", network: xhttp, xhttp-opts: {path: \"%s\", host: \"%s\", mode: %s}}" % (q.get("path", "/"), q.get("host", ""), q.get("mode", "auto"))
        text = "\n".join(["socks-port: %d" % socks_port, "allow-lan: false", "bind-address: 127.0.0.1", "mode: rule", "log-level: silent", "ipv6: false",
                          "proxies:", "  - " + px, "rules:", "  - MATCH,proxy", ""])
        return "config.yaml", text, ["-f"]
    raise RuntimeError("unknown stock engine %s" % name)


def stock_cmd(args, name, line, link, state):
    fname, text, words = stock_config(name, line, link)
    path = os.path.join(state, fname)
    open(path, "w").write(text)
    binary = os.path.join(args.dirs[name], "engine")
    if name == "mihomo":
        return [binary, "-f", path, "-d", state]
    return [binary] + words + [path]


def stock_failure_text(logpath):
    try:
        txt = open(logpath, errors="replace").read()
    except OSError:
        return ""
    txt = re.sub(r"\x1b\[[0-9;]*m", "", txt)
    lines = [l.strip() for l in txt.splitlines() if l.strip()]
    return " | ".join(lines[-4:])[:700]


def quiet_log(msg):
    if not PRIVATE:
        log(msg)


def one_run(args, client, line, link, servers, p_sink, repeat):
    label = "%s-%s-r%d" % (client, line, repeat)
    stock = client in STOCK_NAMES
    binary = os.path.join(args.dirs[client], "ghostlane")
    state = os.path.join(args.work, "state-" + label)
    os.makedirs(state, mode=0o700, exist_ok=True)
    sock = os.path.join(state, "ghostlane.sock")
    cg = Cg("client-" + label)
    res = {"client": client, "line": line, "repeat": repeat, "error": None}
    probe_url = "http://%s:%d/generate_204" % (TARGET_IP, p_sink)
    env = {"PATH": os.environ.get("PATH", ""), "HOME": state}
    warm_files(args.dirs[client])
    t_daemon = time.time()
    daemon = None
    if not stock:
        daemon = spawn([binary, "run", "--state-dir", state, "--socket", sock, "--probe-url", probe_url], cg, args.client_cpus,
                       os.path.join(args.logs, "client-%s.log" % label), env=env)
    try:
        proxy_port = 1080
        if stock:
            elog = os.path.join(args.logs, "client-%s.log" % label)
            cmd = stock_cmd(args, client, line, link, state)
            cpu0 = cg.cpu_usec()
            t0 = time.time()
            daemon = spawn(cmd, cg, args.client_cpus, elog, env=env)
            ok = False
            while time.time() - t0 < min(args.start_timeout, 25):
                if probe_once(proxy_port, p_sink):
                    ok = True
                    break
                if daemon.poll() is not None:
                    break
                time.sleep(0.005)
            res["daemon_ready_s"] = 0.0
            res["start_s"] = round(time.time() - t0, 3) if ok else None
            res["start_cpu_s"] = round((cg.cpu_usec() - cpu0) / 1e6, 3)
            if not ok:
                if daemon.poll() is not None:
                    raise RuntimeError("config refused: the engine exited (code %s): %s" % (daemon.returncode, stock_failure_text(elog)))
                raise RuntimeError("failed: no request went through the proxy in %d s: %s" % (min(args.start_timeout, 25), stock_failure_text(elog)))
        else:
            while not os.path.exists(sock):
                if daemon.poll() is not None or time.time() - t_daemon > 30:
                    raise RuntimeError("the daemon did not open its socket")
                time.sleep(0.02)
            res["daemon_ready_s"] = round(time.time() - t_daemon, 3)
            rc, out = cli(binary, sock, state, "add", link)
            if rc != 0:
                raise RuntimeError("add failed: %s" % out)
            rc, out = cli(binary, sock, state, "list")
            if repeat == 0:
                log("%s list: %s" % (label, out.replace("\n", " | ")[:300]))
                cpu0 = cg.cpu_usec()
            t0 = time.time()
            conn = subprocess.Popen(["taskset", "-c", args.gen_cpus, binary, "connect", "1", "--proxy", "--socket", sock],
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, env=env)
            ok = False
            while time.time() - t0 < args.start_timeout:
                if probe_once(proxy_port, p_sink):
                    ok = True
                    break
                if daemon.poll() is not None:
                    break
                time.sleep(0.005)
            res["start_s"] = round(time.time() - t0, 3) if ok else None
            res["start_cpu_s"] = round((cg.cpu_usec() - cpu0) / 1e6, 3)
            try:
                conn_out, _ = conn.communicate(timeout=30)
            except subprocess.TimeoutExpired:
                conn.kill()
                conn_out = "(connect did not return)"
            res["connect_exit_s"] = round(time.time() - t0, 3)
            if repeat == 0:
                log("%s connect said: %s" % (label, (conn_out or "").strip().replace("\n", " | ")[:300]))
                log("%s status: %s" % (label, cli(binary, sock, state, "status")[1].replace("\n", " | ")[:400]))
            if not ok:
                raise RuntimeError("no request went through the proxy in %d s" % args.start_timeout)

        res["start_total_cpu_s"] = round(cg.cpu_usec() / 1e6, 3)

        # idle memory, CPU and wakeups
        idle_cpu0, sw0, t_idle, tt_idle = cg.cpu_usec(), cg.voluntary_switches(), time.time(), thread_table(cg)
        time.sleep(args.idle)
        m = cg.mem_stats()
        idle_wall = time.time() - t_idle
        res["idle_rss_kib"], res["idle_procs"] = m["rss"], m["n"]
        res["idle_anon_kib"], res["idle_pss_kib"] = m["anon"], m["pss"]
        res["idle_file_kib"], res["idle_shmem_kib"] = m["file"], m["shmem"]
        res["idle_cpu_s"] = round((cg.cpu_usec() - idle_cpu0) / 1e6, 4)
        res["idle_cpu_ms_per_min"] = round((cg.cpu_usec() - idle_cpu0) / 1e3 * 60 / idle_wall, 2)
        res["idle_wakeups_per_min"] = round((cg.voluntary_switches() - sw0) * 60 / idle_wall, 1)
        res["idle_cgroup_kib"] = cg.mem_current_kib()
        td = thread_diff(tt_idle, thread_table(cg))
        res["idle_threads"] = [{"process": k[0], "thread": k[1], "wakeups_per_s": round(v[2] / idle_wall, 2)}
                               for k, v in sorted(td.items(), key=lambda kv: -kv[1][2])[:12] if v[2] > 0]
        split = {}
        for (pn, _), v in td.items():
            row = split.setdefault(pn, {"cpu_ms_per_min": 0.0, "wakeups_per_min": 0.0})
            row["cpu_ms_per_min"] += (v[0] + v[1]) * 1000 * 60 / idle_wall
            row["wakeups_per_min"] += v[2] * 60 / idle_wall
        res["idle_split"] = {k: {a: round(b, 2) for a, b in v.items()} for k, v in split.items()}
        res["idle_proc_mem"] = proc_mem_rows(cg)

        # loads
        sampler = Sampler(cg)
        sampler.start()
        res["phases"] = {}
        srv_cg = servers[{"hysteria2": "hysteria", "reality": "xray", "xhttp": "xray"}[line]]
        sink_cg = servers["sink"]
        size1 = int(getattr(args, "size_bytes", 0) or args.gib * GIB)
        for name, kind, streams, per in (("down1", "D", 1, size1), ("up1", "U", 1, size1),
                                         ("down8", "D", args.streams, size1 // args.streams),
                                         ("up8", "U", args.streams, size1 // args.streams)):
            if name not in args.phases:
                continue
            per = int(per)
            tt0 = thread_table(cg)
            st0 = thread_table(srv_cg)
            smp = CpuSampler({"client": cg, "server": srv_cg, "payload": sink_cg}) if getattr(args, "sample_cpus", False) else None
            if smp:
                smp.start()
            c0, s0, k0, g0, io0 = cg.cpu_usec(), srv_cg.cpu_usec(), sink_cg.cpu_usec(), time.process_time(), srv_cg.io_bytes()
            paced = line == "xhttp" and kind == "U"  # the transport paces uploads: a short box, bytes counted as sent
            moved, wall, errors, timed_out = transfer(proxy_port, p_sink, kind, per, streams,
                                                      args.paced_timeout if paced else args.phase_timeout)
            c1, s1, k1, g1, io1 = cg.cpu_usec(), srv_cg.cpu_usec(), sink_cg.cpu_usec(), time.process_time(), srv_cg.io_bytes()
            ph = {"paced": paced, "bytes": moved, "seconds": round(wall, 3), "streams": streams, "timed_out": timed_out, "errors": errors[:3],
                  "mbit_s": round(moved * 8 / 1e6 / wall, 1) if wall > 0 else None,
                  "client_cpu_s": round((c1 - c0) / 1e6, 3),
                  "client_cpu_per_gib": round((c1 - c0) / 1e6 / (moved / GIB), 3) if moved else None,
                  "client_cpu_pct_of_pinned": round((c1 - c0) / 1e6 / wall * 100 / len(cpu_list(args.client_cpus)), 1) if wall > 0 else None,
                  "server_cpu_pct": round((s1 - s0) / 1e6 / wall * 100, 1) if wall > 0 else None,
                  "server_cpus": len(cpu_list(args.server_cpus_a if line != "hysteria2" else args.server_cpus_b)),
                  "payload_cpu_pct": round((k1 - k0) / 1e6 / wall * 100, 1) if wall > 0 else None,
                  "generator_cpu_pct": round((g1 - g0) / wall * 100, 1) if wall > 0 else None,
                  "server_io_bytes": io1 - io0}
            tdc = thread_diff(tt0, thread_table(cg))
            tds = thread_diff(st0, thread_table(srv_cg))
            gib_ = moved / GIB if moved else None
            if gib_:
                ph["client_vol_per_gib"] = round(sum(v[2] for v in tdc.values()) / gib_)
                ph["client_inv_per_gib"] = round(sum(v[3] for v in tdc.values()) / gib_)
                ph["server_vol_per_gib"] = round(sum(v[2] for v in tds.values()) / gib_)
                ph["server_inv_per_gib"] = round(sum(v[3] for v in tds.values()) / gib_)
                ph["server_cpu_s_per_gib"] = round((s1 - s0) / 1e6 / gib_, 3)
            if smp:
                ph["cpu_samples"] = smp.stop()
            ph["threads"] = thread_rows(tdc)
            res["phases"][name] = ph
            quiet_log("%s %s: %.0f Mbit/s, client cpu %.1f s (%s%% of its core), server %s%%, payload %s%%, generator %s%%%s"
                % (label, name, ph["mbit_s"] or 0, ph["client_cpu_s"], ph["client_cpu_pct_of_pinned"], ph["server_cpu_pct"],
                   ph["payload_cpu_pct"], ph["generator_cpu_pct"], " ERR %s" % errors[:1] if errors else ""))
        peaks = sampler.stop()
        res["peak_rss_sampled_kib"], res["peak_anon_sampled_kib"], res["peak_pss_sampled_kib"] = peaks["rss"], peaks["anon"], peaks["pss"]
        res["peak_rss_hwm_kib"] = cg.mem_stats()["hwm"]
        res["peak_cgroup_kib"] = cg.mem_peak_kib()
    except Exception as e:  # a failed run is recorded, the next one goes on
        res["error"] = str(e)
        log("%s FAILED: %s" % (label, e))
    finally:
        try:
            if not stock:
                rc, out = cli(binary, sock, state, "disconnect", timeout=15)
        except Exception:
            pass
        try:
            if daemon is not None:
                daemon.send_signal(signal.SIGTERM)
                daemon.wait(timeout=10)
        except Exception:
            pass
        cg.remove()
        time.sleep(0.5)
    return res


def cpu_list(s):
    out = []
    for part in s.split(","):
        if "-" in part:
            a, b = part.split("-")
            out += list(range(int(a), int(b) + 1))
        else:
            out.append(int(part))
    return out


ARGS = None


def versions(binary):
    try:
        return subprocess.run([binary, "version"], capture_output=True, text=True, timeout=20).stdout.strip()
    except Exception as e:
        return "(version failed: %s)" % e


def stock_version(args, name):
    binary = os.path.join(args.dirs[name], "engine")
    cmd = [binary, "-v"] if name == "mihomo" else [binary, "version"]
    try:
        return subprocess.run(cmd, capture_output=True, text=True, timeout=20).stdout.strip().splitlines()[0]
    except Exception as e:
        return "(version failed: %s)" % e


def choose_layout():
    """(client, servers, generator, reason) from the CPU topology: the client alone on one hyperthread, its sibling
    to the lightest party (generator and payload server), both hyperthreads of another core to the servers."""
    groups = set()
    for i in range(os.cpu_count() or 1):
        try:
            sib = open("/sys/devices/system/cpu/cpu%d/topology/thread_siblings_list" % i).read().strip()
        except OSError:
            continue
        groups.add(tuple(cpu_list(sib)))
    pairs = sorted(g for g in groups if len(g) == 2)
    if (os.cpu_count() or 1) >= 4 and len(pairs) >= 2:
        a, b = pairs[0], pairs[1]
        return (str(a[0]), "%d,%d" % b, str(a[1]),
                "physical core %s holds the client on cpu%d and, on its sibling cpu%d, the load generator and payload server; "
                "physical core %s holds both hyperthreads of the servers" % (list(a), a[0], a[1], list(b)))
    return "0", "1,2", "3", "the topology has no two cores of two hyperthreads, so the plain layout is used (client 0, servers 1,2, generator 3)"


def main_run(args):
    global ARGS
    ARGS = args
    reason = "set by hand"
    if "auto" in (args.client_cpus, args.server_cpus_a, args.server_cpus_b, args.gen_cpus):
        args.client_cpus, srv, args.gen_cpus, reason = choose_layout()
        args.server_cpus_a = args.server_cpus_b = srv
    log("layout: client %s, servers %s, generator %s (%s)" % (args.client_cpus, args.server_cpus_a, args.gen_cpus, reason))
    os.makedirs(args.logs, exist_ok=True)
    os.makedirs(args.work, exist_ok=True)
    os.sched_setaffinity(0, cpu_list(args.gen_cpus))
    enable_controllers()
    links, servers, p_sink = write_servers(args, args.work)
    log("servers up: sink on %s:%d" % (TARGET_IP, p_sink))
    if "phone" in args.clients.split(",") and "candidate" in args.dirs:
        make_wrapper_dir(args, "candidate", "phone")
        set_engine_env(args.dirs["phone"], ["GHOSTLANE_RUNTIME_PROFILE=phone"])
    args.clients = [c for c in args.clients.split(",") if c in args.dirs]
    meta = {"layout": {"client": args.client_cpus, "servers": args.server_cpus_a, "gen": args.gen_cpus, "reason": reason},
            "clients": args.clients,
            "versions": {c: (stock_version(args, c) if c in STOCK_NAMES else versions(os.path.join(args.dirs[c], "ghostlane"))) for c in args.clients}}
    for c, v in meta["versions"].items():
        if not PRIVATE:
            log("%s: %s" % (c, v.replace("\n", " | ")))
    results = []
    lines = args.lines.split(",")
    for r in range(args.repeats):
        main = [c for c in args.clients if c != "phone"]
        k = r % len(main)  # the order rotates between repeats (two clients: old, new / new, old)
        order = main[k:] + main[:k]
        if len(main) == 2 and r % 2:
            order = main[::-1]
        if "phone" in args.clients and r < 3:
            order = order + ["phone"]  # the phone profile: three repeats, down1 and up1 only
        for line in lines:
            for client in order:
                log("repeat %d: %s on %s" % (r, client, line))
                saved = args.phases
                if client == "phone":
                    args.phases = "down1,up1"
                try:
                    results.append(one_run(args, client, line, links[line], servers, p_sink, r))
                finally:
                    args.phases = saved
                json.dump({"meta": meta, "runs": results}, open(args.out, "w"), indent=1)
    json.dump({"meta": meta, "runs": results}, open(args.out, "w"), indent=1)
    if args.evidence:
        args.evidence_engine = args.candidate_engine
        try:
            args.clients = [c for c in args.clients if c != "phone"]
            evidence(args, links, servers, p_sink, args.hy_cmd)
        except Exception as e:
            log("evidence failed: %s" % e)
            open(os.path.join(args.evidence_dir, "..", "bench-evidence.md"), "w").write("# Evidence\n\nThe evidence passes failed: %s\n" % e)
    for cg in servers.values():
        cg.remove()
    bad = [r for r in results if r["error"]]
    log("%d runs, %d failed" % (len(results), len(bad)))
    if PRIVATE:
        seen = {}
        for r_ in results:
            seen.setdefault((r_["client"], r_["line"]), []).append(r_)
        out_lines = []
        for (c_, l_), rs in sorted(seen.items()):
            good = [x for x in rs if not x["error"]]
            err = next((x["error"] for x in rs if x["error"]), "")
            out_lines.append("%s %s: %s" % (c_, l_, ("ran %d of %d runs" % (len(good), len(rs))) if good else ("not supported (%s)" % err if err.startswith("config refused") else "failed (%s)" % err)))
        for l_ in out_lines:
            log("status " + l_)
        open(os.path.join(os.path.dirname(os.path.abspath(args.out)), "status-summary.txt"), "w").write("\n".join(out_lines) + "\n")
    return 0


# ------------------------------------------------------------------ evidence
# Separate passes after the timed ones: where the client's time goes. Nothing
# here changes the timed numbers (they are done by then).

EV_FAMILIES = ("read", "recvfrom", "recvmsg", "write", "sendto", "sendmsg", "writev", "readv")
EV_SIZE_BYTES = 256 << 20
EV_PACED_SECONDS = 10
EV_PERF_BYTES = 6 << 30  # enough seconds of work for about a thousand samples a second


def ev_boot(args, client, line, link, p_sink, tag, engine=None, wrap=None):
    """Starts a client daemon, adds the line, connects, and waits for the first request through it."""
    binary = os.path.join(args.dirs[client], "ghostlane")
    state = os.path.join(args.work, "ev-state-" + tag)
    os.makedirs(state, mode=0o700, exist_ok=True)
    sock = os.path.join(state, "ghostlane.sock")
    cg = Cg("ev-" + tag)
    env = {"PATH": os.environ.get("PATH", ""), "HOME": state}
    if engine:
        env["GHOSTLANE_ENGINE"] = engine
    cmd = [binary, "run", "--state-dir", state, "--socket", sock, "--probe-url", "http://%s:%d/generate_204" % (TARGET_IP, p_sink)]
    daemon = spawn((wrap or []) + cmd, cg, args.client_cpus, os.path.join(args.logs, "ev-client-%s.log" % tag), env=env)
    t0 = time.time()
    while not os.path.exists(sock):
        if daemon.poll() is not None or time.time() - t0 > 30:
            raise RuntimeError("the daemon did not open its socket")
        time.sleep(0.02)
    rc, out = cli(binary, sock, state, "add", link)
    if rc != 0:
        raise RuntimeError("add failed: %s" % out)
    conn = subprocess.Popen(["taskset", "-c", args.gen_cpus, binary, "connect", "1", "--proxy", "--socket", sock],
                            stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT, env=env)
    t0 = time.time()
    while not probe_once(1080, p_sink):
        if time.time() - t0 > args.start_timeout or daemon.poll() is not None:
            raise RuntimeError("no request went through the proxy")
        time.sleep(0.01)
    try:
        conn.wait(timeout=30)
    except subprocess.TimeoutExpired:
        conn.kill()
    return {"binary": binary, "state": state, "sock": sock, "cg": cg, "daemon": daemon, "env": env}


def ev_drop(c):
    try:
        cli(c["binary"], c["sock"], c["state"], "disconnect", timeout=15)
    except Exception:
        pass
    try:
        c["daemon"].send_signal(signal.SIGTERM)
        c["daemon"].wait(timeout=10)
    except Exception:
        pass
    c["cg"].remove()
    time.sleep(0.5)


def ev_strace(args, pids, outfile, extra):
    cmd = ["taskset", "-c", args.gen_cpus, "strace", "-f", "-qq", "-o", outfile] + extra
    for p in pids:
        cmd += ["-p", str(p)]
    pr = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=open(outfile + ".err", "wb"), stdin=subprocess.DEVNULL)
    time.sleep(2.5)  # the attach
    return pr


def ev_stop(pr):
    try:
        pr.send_signal(signal.SIGINT)
        pr.wait(timeout=60)
    except Exception:
        pr.kill()


CALLS_RE = re.compile(r"^\s*(\d+\.\d+)\s+(\d+\.\d+)\s+(\d+)\s+(\d+)\s+(?:(\d+)\s+)?([a-z_0-9]+)\s*$")
RET_RE = re.compile(r"^(?:\[pid\s+\d+\]\s+|\d+\s+)?(\w+)\(.*\)\s+=\s+(-?\d+)")
RESUMED_RE = re.compile(r"<\.\.\. (\w+) resumed>.*\)\s+=\s+(-?\d+)")


def parse_calls(path):
    out = {}
    for line in open(path, errors="replace"):
        m = CALLS_RE.match(line)
        if m:
            out[m.group(6)] = int(m.group(4))
    return out


def parse_sizes(path):
    """{syscall: [calls, calls that returned bytes, bytes]} from an strace log of the data calls."""
    out = {}
    for line in open(path, errors="replace"):
        m = RESUMED_RE.search(line) or RET_RE.match(line)
        if not m:
            continue
        name, ret = m.group(1), int(m.group(2))
        row = out.setdefault(name, [0, 0, 0])
        row[0] += 1
        if ret > 0:
            row[1] += 1
            row[2] += ret
    return out


def ev_phase(args, client, line, kind, c, p_sink, evdir, tag):
    """The three passes of one phase: a plain transfer (context switches), strace -c, strace of the data calls."""
    cg = c["cg"]
    paced = line == "xhttp" and kind == "U"
    nbytes = EV_SIZE_BYTES
    deadline = EV_PACED_SECONDS if paced else 120
    res = {"paced": paced}
    t0 = thread_table(cg)
    moved, wall, errs, _ = transfer(1080, p_sink, kind, nbytes, 1, deadline)
    d = thread_diff(t0, thread_table(cg))
    res["plain"] = {"bytes": moved, "seconds": round(wall, 2), "voluntary": sum(v[2] for v in d.values()),
                    "involuntary": sum(v[3] for v in d.values()), "errors": errs[:2]}
    pids = cg.pids()
    f1 = os.path.join(evdir, "strace-c-%s.txt" % tag)
    pr = ev_strace(args, pids, f1, ["-c"])
    moved1, wall1, errs1, _ = transfer(1080, p_sink, kind, nbytes, 1, deadline)
    ev_stop(pr)
    res["counts"] = {"bytes": moved1, "seconds": round(wall1, 2), "calls": parse_calls(f1)}
    f2 = os.path.join(evdir, "strace-data-%s.txt" % tag)
    pr = ev_strace(args, cg.pids(), f2, ["-e", "trace=" + ",".join(EV_FAMILIES)])
    moved2, wall2, errs2, _ = transfer(1080, p_sink, kind, nbytes, 1, deadline)
    ev_stop(pr)
    res["sizes"] = {"bytes": moved2, "calls": parse_sizes(f2)}
    # the raw log is long: keep its head and the count of lines
    try:
        n = sum(1 for _ in open(f2, errors="replace"))
        with open(f2, errors="replace") as f:
            head = [next(f, "") for _ in range(200)]
        open(f2, "w").write("".join(head) + "... (%d lines in all)\n" % n)
    except OSError:
        pass
    return res


def sig_args(argstr):
    """Splits strace's argument text at top-level commas."""
    out, depth, cur, quote = [], 0, "", False
    for ch in argstr:
        if ch == '"':
            quote = not quote
        if not quote:
            if ch in "[{(":
                depth += 1
            elif ch in "]})":
                depth -= 1
            elif ch == "," and depth == 0:
                out.append(cur.strip())
                cur = ""
                continue
        cur += ch
    out.append(cur.strip())
    return out


TV_RE = re.compile(r"tv_sec=(\d+), tv_nsec=(\d+)")
STRACE_LINE = re.compile(r"^(?:\[pid\s+(\d+)\]\s+|(\d+)\s+)?(\d\d:\d\d:\d\d\.\d+)\s+(\w+)\((.*)$")


def timer_signature(name, rest):
    a = sig_args(rest.split("<unfinished")[0].rsplit(") ", 1)[0] if ") = " in rest else rest.split("<unfinished")[0])
    try:
        if name in ("epoll_wait", "epoll_pwait", "epoll_pwait2"):
            return "timeout %s" % a[3]
        if name == "futex":
            tv = TV_RE.search(rest)
            op = a[1].split("|")[0] if len(a) > 1 else "?"
            return "%s%s" % (op, (" %ss %sns" % tv.groups()) if tv else "")
        if name in ("nanosleep", "clock_nanosleep"):
            tv = TV_RE.search(rest)
            return "%ss %sns" % tv.groups() if tv else "?"
        if name in ("poll", "ppoll"):
            tv = TV_RE.search(rest)
            return ("%ss %sns" % tv.groups()) if tv else "timeout %s" % a[2]
        if name in ("select", "pselect6"):
            tv = TV_RE.search(rest)
            return "%ss %sns" % tv.groups() if tv else "?"
    except IndexError:
        pass
    return ""


def parse_idle_strace(path, comms, seconds):
    """{(thread, syscall, signature): count} from `strace -f -tt` text."""
    out = {}
    for line in open(path, errors="replace"):
        m = STRACE_LINE.match(line)
        if not m:
            continue
        tid = int(m.group(1) or m.group(2) or 0)
        name, rest = m.group(4), m.group(5)
        key = (comms.get(tid, "tid"), name, timer_signature(name, rest))
        out[key] = out.get(key, 0) + 1
    return out


def ev_idle(args, client, line, link, p_sink, evdir, engine=None):
    c = ev_boot(args, client, line, link, p_sink, "idle-%s-%s" % (client, line), engine=engine)
    try:
        cg = c["cg"]
        time.sleep(3)
        t0 = thread_table(cg)
        time.sleep(args.idle)
        t1 = thread_table(cg)
        rows = []
        for key, v in t1.items():
            b = t0.get(key)
            rate = (v[4] - (b[4] if b else 0)) / args.idle
            rows.append({"process": v[0], "thread": v[1], "tid": key[1], "wakeups_per_s": round(rate, 2)})
        comms = {key[1]: "%s/%s" % (v[0], v[1]) for key, v in t1.items()}
        f = os.path.join(evdir, "strace-idle-%s-%s.txt" % (client, line))
        pr = ev_strace(args, cg.pids(), f, ["-tt"])
        t_a = time.time()
        time.sleep(5)
        ev_stop(pr)
        sigs = parse_idle_strace(f, comms, time.time() - t_a)
        try:
            n = sum(1 for _ in open(f, errors="replace"))
            with open(f, errors="replace") as fh:
                head = [next(fh, "") for _ in range(120)]
            open(f, "w").write("".join(head) + "... (%d lines in all)\n" % n)
        except OSError:
            pass
        return {"threads": rows, "signatures": [[k[0], k[1], k[2], n] for k, n in sigs.items()]}
    finally:
        ev_drop(c)


def find_perf():
    import glob
    found = []
    for p in ["perf"] + sorted(glob.glob("/usr/lib/linux-tools/*/perf")) + sorted(glob.glob("/usr/lib/linux-tools-*/perf")):
        try:
            r = subprocess.run([p, "--version"], capture_output=True, text=True, timeout=20)
            if r.returncode == 0:
                return p, r.stdout.strip()
            found.append("%s: exit %d %s" % (p, r.returncode, (r.stderr or r.stdout).strip()[:150]))
        except (OSError, subprocess.TimeoutExpired) as e:
            found.append("%s: %s" % (p, e))
    return None, "; ".join(found) or "no perf binary found"


def ev_perf(args, perf, line, kind, c, p_sink, evdir, tag):
    cg = c["cg"]
    paced = line == "xhttp" and kind == "U"
    data = os.path.join(evdir, "perf-%s.data" % tag)
    rec = subprocess.Popen(["taskset", "-c", args.gen_cpus, perf, "record", "-e", "cpu-clock", "-F", "999", "-o", data, "-p",
                            ",".join(str(p) for p in cg.pids())], stdout=subprocess.DEVNULL, stderr=open(data + ".err", "wb"))
    time.sleep(2)
    moved, wall, errs, _ = transfer(1080, p_sink, kind, EV_PERF_BYTES, 1, EV_PACED_SECONDS if paced else 90)
    ev_stop(rec)
    out = {"bytes": moved, "seconds": round(wall, 2)}
    for name, sortkey in (("symbols", "dso,symbol"), ("dso", "dso")):
        r = subprocess.run([perf, "report", "--stdio", "--no-children", "-i", data, "--sort", sortkey, "--percent-limit", "0.3"],
                           capture_output=True, text=True, timeout=300)
        text = "\n".join(l for l in r.stdout.splitlines() if l.strip() and not l.startswith("#"))
        out[name] = text.splitlines()[:60 if name == "symbols" else 12]
        out[name + "_err"] = r.stderr.strip()[:300]
    try:
        os.remove(data)  # raw perf data is large; the text reports are kept
    except OSError:
        pass
    return out


def ev_hy2_buffers(args, links, p_sink, evdir, hy_cmd, servers):
    """The UDP socket buffer sizes set by the Hysteria server and each client, from strace of setsockopt."""
    res = {}
    servers["hysteria"].kill()  # the server of the timed passes; this pass starts its own, under strace
    srv_cg = Cg("ev-hysteria")
    srv_log = os.path.join(evdir, "strace-setsockopt-hysteria-server.txt")
    spawn(["strace", "-f", "-qq", "-e", "trace=setsockopt", "-o", srv_log] + hy_cmd, srv_cg, args.server_cpus_b, os.path.join(args.logs, "ev-hysteria.log"))
    time.sleep(2)
    for client in args.clients:
        wrapf = os.path.join(evdir, "strace-setsockopt-%s-hysteria2.txt" % client)
        try:
            c = ev_boot(args, client, "hysteria2", links["hysteria2"], p_sink, "buf-" + client, wrap=["strace", "-f", "-qq", "-e", "trace=setsockopt", "-o", wrapf])
        except Exception as e:
            res[client] = {"error": str(e)}
            continue
        transfer(1080, p_sink, "D", 64 << 20, 1, 60)
        ev_drop(c)
        res[client] = wrapf
    srv_cg.remove()
    return res, srv_log


def buf_lines(path):
    out = []
    try:
        for line in open(path, errors="replace"):
            if "SO_RCVBUF" in line or "SO_SNDBUF" in line:
                out.append(re.sub(r"^\[pid\s+\d+\]\s+|^\d+\s+", "", line.strip()))
    except OSError:
        pass
    return out


def render_phase(title, per_client, clients):
    gib = lambda b: b / GIB if b else 0
    names = {}
    for c in clients:
        for n, v in per_client[c]["counts"]["calls"].items():
            names[n] = max(names.get(n, 0), v)
    shown = [n for n, _ in sorted(names.items(), key=lambda kv: -kv[1])[:12]]
    for n in ("futex", "epoll_wait", "epoll_pwait") + EV_FAMILIES:
        if n in names and n not in shown:
            shown.append(n)
    md = ["#### " + title, "", "| Syscall | " + " | ".join("%s: calls (per GiB) [avg bytes per ok call]" % c for c in clients) + " |", "|---|" + "---|" * len(clients)]
    for n in shown:
        cells = []
        for c in clients:
            d = per_client[c]
            calls = d["counts"]["calls"].get(n, 0)
            g = gib(d["counts"]["bytes"])
            cell = "%d (%.0f)" % (calls, calls / g if g else 0)
            sz = d["sizes"]["calls"].get(n)
            if sz and sz[1]:
                cell += " [%.0f B, %d%% fail]" % (sz[2] / sz[1], 100 * (sz[0] - sz[1]) / sz[0])
            cells.append(cell)
        md.append("| %s | %s |" % (n, " | ".join(cells)))
    for label, f in (("moved MiB (strace -c pass)", lambda d: "%.0f" % (d["counts"]["bytes"] / 1048576)),
                     ("context switches per GiB, voluntary (plain pass)", lambda d: "%.0f" % (d["plain"]["voluntary"] / gib(d["plain"]["bytes"])) if d["plain"]["bytes"] else "n/a"),
                     ("context switches per GiB, involuntary (plain pass)", lambda d: "%.0f" % (d["plain"]["involuntary"] / gib(d["plain"]["bytes"])) if d["plain"]["bytes"] else "n/a")):
        md.append("| %s | %s |" % (label, " | ".join(f(per_client[c]) for c in clients)))
    return md + [""]


# ------------------------------------------------------------------ part 4: start, Hysteria2 limit, memory

START_TRACE = ("execve,execveat,clone,clone3,fork,vfork,exit,exit_group,openat,open,read,mmap,socket,bind,listen,"
               "connect,accept,accept4,epoll_wait,epoll_pwait,futex,nanosleep,clock_nanosleep,poll,ppoll,wait4,prctl,madvise,mprotect")
START_WAITS = ("epoll_wait", "epoll_pwait", "futex", "nanosleep", "clock_nanosleep", "poll", "ppoll", "wait4")
START_KEEP = ("execve", "execveat", "clone", "clone3", "fork", "vfork", "exit", "exit_group", "openat", "open",
              "socket", "bind", "listen", "connect", "accept", "accept4")


def med(vals):
    vals = sorted(v for v in vals if v is not None)
    return vals[len(vals) // 2] if vals else None


def sched_table(cg):
    """{(pid, tid): (process, thread name, nanoseconds on a CPU)} from schedstat (exact, unlike the 10 ms ticks)."""
    t = {}
    for pid in cg.pids():
        pname = proc_name(pid)
        try:
            tids = os.listdir("/proc/%d/task" % pid)
        except OSError:
            continue
        for tid in tids:
            try:
                comm = open("/proc/%d/task/%s/comm" % (pid, tid)).read().strip()
                ns = int(open("/proc/%d/task/%s/schedstat" % (pid, tid)).read().split()[0])
            except (OSError, ValueError, IndexError):
                continue
            t[(pid, int(tid))] = (pname, comm, ns)
    return t


def sched_diff(t0, t1):
    out = {}
    for key, v in t1.items():
        b = t0.get(key)
        out[(v[0], v[1])] = out.get((v[0], v[1]), 0) + v[2] - (b[2] if b else 0)
    return out


def sink_count(p_sink):
    """How many probe requests (GET /generate_204) the payload server has answered so far."""
    try:
        s = socket.create_connection((TARGET_IP, p_sink), timeout=3)
        s.sendall(b"GET /count HTTP/1.1\r\nHost: b\r\nConnection: close\r\n\r\n")
        data = b""
        while True:
            d = s.recv(300)
            if not d:
                break
            data += d
        s.close()
        return int(data.split(b"\r\n\r\n", 1)[1].strip())
    except (OSError, ValueError, IndexError):
        return -1


def ev_start_once(args, client, link, p_sink, tag, engine=None, wrap=None, binary=None, on_connect=None, on_up=None, poll=0.002):
    """One start: a fresh daemon, the line added, then the window from the connect command to the first request through the proxy."""
    binary = binary or os.path.join(args.dirs[client], "ghostlane")
    state = os.path.join(args.work, "ev-start-" + tag)
    shutil.rmtree(state, ignore_errors=True)
    os.makedirs(state, mode=0o700)
    sock = os.path.join(state, "ghostlane.sock")
    cg = Cg("ev-" + tag)
    env = {"PATH": os.environ.get("PATH", ""), "HOME": state}
    if engine:
        env["GHOSTLANE_ENGINE"] = engine
    cmd = [binary, "run", "--state-dir", state, "--socket", sock, "--probe-url", "http://%s:%d/generate_204" % (TARGET_IP, p_sink)]
    daemon = spawn((wrap or []) + cmd, cg, args.client_cpus, os.path.join(args.logs, "ev-client-%s.log" % tag), env=env)
    t0 = time.time()
    while not os.path.exists(sock):
        if daemon.poll() is not None or time.time() - t0 > 30:
            raise RuntimeError("the daemon did not open its socket")
        time.sleep(0.005)
    rc, out = cli(binary, sock, state, "add", link)
    if rc != 0:
        raise RuntimeError("add failed: %s" % out)
    time.sleep(0.5)
    c = {"binary": binary, "state": state, "sock": sock, "cg": cg, "daemon": daemon, "env": env}
    before = sched_table(cg) if not wrap else {}
    cpu0 = cg.cpu_usec()
    n0 = sink_count(p_sink)
    if on_connect:
        on_connect()
    c["t_connect"] = time.time()
    conn = subprocess.Popen(["taskset", "-c", args.gen_cpus, binary, "connect", "1", "--proxy", "--socket", sock],
                            stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT, env=env)
    while True:
        ok = probe_once(1080, p_sink)
        if ok:
            break
        if time.time() - c["t_connect"] > args.start_timeout or daemon.poll() is not None:
            ev_drop(c)
            raise RuntimeError("no request went through the proxy")
        time.sleep(poll)
    c["t_up"] = time.time()
    if on_up:
        on_up()
    c["cpu_ms"] = (cg.cpu_usec() - cpu0) / 1000.0
    c["threads"] = sched_diff(before, sched_table(cg)) if not wrap else {}
    c["sink_requests"] = sink_count(p_sink) - n0
    try:
        conn.wait(timeout=30)
    except subprocess.TimeoutExpired:
        conn.kill()
    return c


LINE_RE = re.compile(r"^(\d+)\s+(\d+\.\d+)\s+(.*)$")
DUR_RE = re.compile(r"<(\d+\.\d+)>\s*$")
RET_RE2 = re.compile(r"\)\s+=\s+(-?\d+|0x[0-9a-f]+|\?)")
QUOTED_RE = re.compile(r'"((?:[^"\\]|\\.)*)"')


def parse_start_trace(path):
    ev, names, pending = [], {}, {}
    for raw in open(path, errors="replace"):
        m = LINE_RE.match(raw.rstrip("\n"))
        if not m:
            continue
        tid, ts, body = int(m.group(1)), float(m.group(2)), m.group(3)
        if body.startswith("+++"):
            ev.append({"t": ts, "dur": 0.0, "tid": tid, "sc": "exit", "text": "exited", "ret": None})
            continue
        if body.startswith("---"):
            continue
        if "<unfinished ...>" in body:
            pending[tid] = (ts, body.split(" <unfinished")[0])
            continue
        dm = DUR_RE.search(body)
        dur = float(dm.group(1)) if dm else 0.0
        rm = re.match(r"<\.\.\. (\w+) resumed>(.*)$", body)
        if rm:
            t_start, prefix = pending.pop(tid, (ts - dur, rm.group(1) + "("))
            sc, text = rm.group(1), prefix + rm.group(2)
        else:
            t_start = ts
            sm = re.match(r"(\w+)\(", body)
            if not sm:
                continue
            sc, text = sm.group(1), body
        rr = RET_RE2.search(text)
        ret = None
        if rr and rr.group(1) not in ("?",):
            try:
                ret = int(rr.group(1), 0)
            except ValueError:
                ret = None
        if sc in ("execve", "execveat") and ret == 0:
            q = QUOTED_RE.search(text)
            if q:
                names[tid] = os.path.basename(q.group(1))
        if sc == "prctl" and "PR_SET_NAME" in text:
            q = QUOTED_RE.search(text)
            if q:
                names[tid] = q.group(1)
        ev.append({"t": t_start, "dur": dur, "tid": tid, "sc": sc, "text": text, "ret": ret})
    return ev, names


def sockaddr_of(text):
    m = re.search(r'sin_port=htons\((\d+)\).*?inet_addr\("([^"]+)"\)', text)
    if m:
        return "%s:%s" % (m.group(2), m.group(1))
    m = re.search(r'sin6_port=htons\((\d+)\).*?inet_pton\(AF_INET6, "([^"]+)"', text)
    if m:
        return "[%s]:%s" % (m.group(2), m.group(1))
    m = re.search(r'sun_path="([^"]+)"', text)
    if m:
        return "unix:" + os.path.basename(m.group(1))
    return "?"


def render_start_timeline(ev, names, t0, t_up, limit=150):
    rows = [(0.0, "bench", "the connect command is sent", False)]
    quiet = {}
    for e in sorted(ev, key=lambda e: e["t"]):
        if e["t"] < t0 or e["t"] > t_up + 0.003:
            continue
        sc, text, ret, dur = e["sc"], e["text"], e["ret"], e["dur"]
        who = "%s[%d]" % (names.get(e["tid"], "?"), e["tid"])
        label = None
        if sc in START_KEEP:
            if sc in ("openat", "open"):
                q = QUOTED_RE.search(text)
                label = "%s %s = %s" % (sc, q.group(1) if q else "?", ret)
            elif sc in ("connect", "bind", "accept", "accept4"):
                label = "%s %s = %s" % (sc, sockaddr_of(text), ret)
            elif sc in ("execve", "execveat"):
                q = QUOTED_RE.search(text)
                label = "%s %s = %s" % (sc, q.group(1) if q else "?", ret)
            elif sc in ("clone", "clone3", "fork", "vfork"):
                label = "%s -> thread %s" % (sc, ret)
            else:
                label = "%s%s" % (sc, " = %s" % ret if ret is not None else "")
        elif sc == "madvise":
            a = sig_args(text[text.index("(") + 1:])
            try:
                length = int(a[1])
            except (IndexError, ValueError):
                length = 0
            if length >= (1 << 20):
                label = "madvise %.1f MiB %s = %s" % (length / 1048576, a[2].split(")")[0].strip() if len(a) > 2 else "?", ret)
        elif sc == "prctl":
            q = QUOTED_RE.search(text)
            label = "names itself %s" % (q.group(1) if q else "?") if "PR_SET_NAME" in text else None
        elif sc == "read":
            if ret is not None and ret >= 65536:
                label = "read %d bytes" % ret
        elif sc == "mmap":
            a = sig_args(text[text.index("(") + 1:])
            try:
                length = int(a[1])
            except (IndexError, ValueError):
                length = 0
            if length >= (1 << 20):
                label = "mmap %.1f MiB" % (length / 1048576)
        elif sc in START_WAITS:
            key = names.get(e["tid"], "?")
            q = quiet.setdefault(key, [0, 0.0])
            q[0] += 1
            q[1] += dur
            if dur >= 0.001:
                label = "%s waits %.2f ms" % (sc, dur * 1000)
        if label:
            rows.append(((e["t"] - t0) * 1000, who, label, False))
    rows.append(((t_up - t0) * 1000, "bench", "the first request through the proxy is answered", False))
    rows.sort(key=lambda r: r[0])
    out, prev = [], 0.0
    for off, who, label, _ in rows:
        gap = off - prev
        out.append("+%8.2f ms  gap %7.2f%s  %s  %s" % (off, gap, " <<<" if gap > 1.0 else "    ", who, label))
        prev = off
    short = ["%s: %d waits in all, %.1f ms" % (k, v[0], v[1] * 1000) for k, v in sorted(quiet.items(), key=lambda kv: -kv[1][1])[:8]]
    return out, short


def start_opens(ev, names, t0, size_of):
    """Files opened before the connect command (the daemon's boot) and inside the window, with their sizes."""
    boot, win = [], []
    for e in sorted(ev, key=lambda e: e["t"]):
        if e["sc"] not in ("openat", "open") or e["ret"] is None or e["ret"] < 0:
            continue
        q = QUOTED_RE.search(e["text"])
        if not q:
            continue
        p = q.group(1)
        (win if e["t"] >= t0 else boot).append((names.get(e["tid"], "?"), p, size_of(p)))
    return boot, win


def start_connects(ev, t0, t_up):
    out = {}
    for e in ev:
        if e["sc"] == "connect" and t0 <= e["t"] <= t_up + 0.003:
            d = sockaddr_of(e["text"])
            out[d] = out.get(d, 0) + 1
    return out


def ev_start_perf_session(args, perf, client, line, link, p_sink, evdir, tag, engine, binary, n=20):
    """n starts under one perf session (system wide on the client's CPU), recording only between connect and the first request."""
    data = os.path.join(evdir, "perf-start-%s.data" % tag)
    ctl, ack = os.path.join(evdir, "perf-ctl-" + tag), os.path.join(evdir, "perf-ack-" + tag)
    for p in (ctl, ack):
        try:
            os.remove(p)
        except OSError:
            pass
        os.mkfifo(p)
    rec = subprocess.Popen(["taskset", "-c", args.gen_cpus, perf, "record", "-e", "cpu-clock", "-F", "9999", "-a", "-C", args.client_cpus,
                            "-D", "-1", "--control=fifo:%s,%s" % (ctl, ack), "-o", data],
                           stdout=subprocess.DEVNULL, stderr=open(data + ".err", "wb"), stdin=subprocess.DEVNULL)
    fds = {}

    def opener():
        fds["ctl"] = os.open(ctl, os.O_WRONLY)
        fds["ack"] = os.open(ack, os.O_RDONLY)

    th = threading.Thread(target=opener, daemon=True)
    th.start()
    th.join(15)
    if "ack" not in fds:
        rec.kill()
        raise RuntimeError("perf did not open its control pipes")

    def send(cmd):
        os.write(fds["ctl"], cmd.encode() + b"\n")
        os.read(fds["ack"], 64)

    done = 0
    try:
        for i in range(n):
            try:
                c = ev_start_once(args, client, link, p_sink, "%s-%d" % (tag, i), engine=engine, binary=binary,
                                  on_connect=lambda: send("enable"), on_up=lambda: send("disable"))
            except Exception as e:
                log("perf start %d failed: %s" % (i, e))
                try:
                    send("disable")
                except OSError:
                    pass
                continue
            done += 1
            ev_drop(c)
    finally:
        ev_stop(rec)
    return data, done


def perf_start_report(perf, data):
    r = subprocess.run([perf, "report", "--stdio", "--no-children", "-i", data, "--sort", "comm,dso,symbol", "--percent-limit", "0.15"],
                       capture_output=True, text=True, timeout=300)
    samples = ""
    rows = []
    for l in r.stdout.splitlines():
        if l.startswith("# Samples"):
            samples = l.strip("# ").strip()
        m = re.match(r"\s*(\d+\.\d+)%\s+(\S+)\s+(\S+)\s+\[(.)\]\s+(.*?)\s*$", l)
        if m:
            rows.append((float(m.group(1)), m.group(2), m.group(3), m.group(5)))
    return samples, rows, r.stderr.strip()[:200]


def ev_start_section(args, links, p_sink, evdir, md, ev):
    md += ["## Start: where the time goes", "",
           "Separate passes, not timed rows. The window runs from the moment the `connect` command is sent to the moment the bench's first request through the proxy is answered "
           "(the bench polls every 2 ms here, the timed rows every 5 ms). strace slows the client, so the timeline shows order and gaps, not the timed milliseconds; "
           "the CPU pass runs without strace.", ""]
    plan = [(c, "reality") for c in args.clients]
    if "candidate" in args.dirs and "hysteria2" in args.lines.split(","):
        plan.append(("candidate", "hysteria2"))
    results = {}
    for client, line in plan:
        if line not in args.lines.split(","):
            continue
        tag = "%s-%s" % (client, line)
        res = {}
        # the timeline
        try:
            f = os.path.join(evdir, "start-strace-%s.txt" % tag)
            wrap = ["strace", "-f", "-q", "--seccomp-bpf", "-ttt", "-T", "-s", "96", "-e", "trace=" + START_TRACE, "-o", f]
            n0 = len(os.listdir(args.logs))
            c = ev_start_once(args, client, links[line], p_sink, "tl-" + tag, wrap=wrap)
            ev_t, names = parse_start_trace(f)
            lines_, short = render_start_timeline(ev_t, names, c["t_connect"], c["t_up"])
            open(os.path.join(evdir, "start-timeline-%s.txt" % tag), "w").write("\n".join(lines_ + short) + "\n")
            sizes = lambda p: (os.path.getsize(p) if os.path.isfile(p) else None)
            boot, win = start_opens(ev_t, names, c["t_connect"], sizes)
            conns = start_connects(ev_t, c["t_connect"], c["t_up"])
            res.update({"timeline": lines_, "short_waits": short, "boot_opens": boot, "win_opens": win, "connects": conns,
                        "sink_requests": c["sink_requests"], "window_ms_strace": round((c["t_up"] - c["t_connect"]) * 1000, 1)})
            try:
                res["log"] = open(os.path.join(args.logs, "ev-client-tl-%s.log" % tag), errors="replace").read().splitlines()[:30]
            except OSError:
                res["log"] = []
            ev_drop(c)
        except Exception as e:
            res["timeline_error"] = str(e)
        # CPU by thread without strace, 5 starts
        try:
            totals, per = [], {}
            for i in range(5):
                c = ev_start_once(args, client, links[line], p_sink, "cpu-%s-%d" % (tag, i))
                totals.append(c["cpu_ms"])
                for k, ns in c["threads"].items():
                    per.setdefault(k, []).append(ns / 1e6)
                ev_drop(c)
            res["cpu_total_ms"] = sorted(totals)[len(totals) // 2]
            res["cpu_totals"] = [round(x, 1) for x in totals]
            res["cpu_threads"] = sorted(((k, sum(v) / 5) for k, v in per.items()), key=lambda kv: -kv[1])[:10]
        except Exception as e:
            res["cpu_error"] = str(e)
        results[(client, line)] = res
        # print this client's part
        md += ["### %s, %s" % (client, line), ""]
        if "timeline_error" in res:
            md += ["timeline failed: %s" % res["timeline_error"], ""]
        else:
            md += ["Timeline (strace -f -ttt -T; waits under 1 ms are only counted; `<<<` marks a gap above 1 ms; the whole window took %.1f ms under strace):" % res["window_ms_strace"], "", "```"]
            md += res["timeline"][:150]
            if len(res["timeline"]) > 150:
                md.append("... (%d more lines, in the artifact)" % (len(res["timeline"]) - 150))
            md += ["```", "", "Short waits by thread (all calls, in the window): " + ("; ".join(res["short_waits"]) or "none"), ""]
            md += ["Connections opened in the window: " + (", ".join("%s x%d" % kv for kv in sorted(res["connects"].items())) or "none"), "",
                   "Probe requests the payload server answered in the window: %d (one of them is the bench's own successful request; the rest are the client's own probe and any bench poll that got through)." % res["sink_requests"], ""]
            for title, lst in (("Files opened before the connect command (the daemon's boot)", res["boot_opens"]), ("Files opened in the window", res["win_opens"])):
                md += [title + ":", ""]
                if lst:
                    md += ["| By | File | Bytes |", "|---|---|---|"]
                    for who, p, sz in lst[:40]:
                        md.append("| %s | %s | %s |" % (who, p, sz if sz is not None else "n/a"))
                    if len(lst) > 40:
                        md.append("| ... | %d more | |" % (len(lst) - 40))
                else:
                    md.append("none")
                md.append("")
            if res.get("log"):
                md += ["The client's own log lines at start:", "", "```"] + [l[:200] for l in res["log"]] + ["```", ""]
        if "cpu_error" in res:
            md += ["CPU pass failed: %s" % res["cpu_error"], ""]
        else:
            md += ["CPU between the connect command and the first request, 5 starts without strace: whole cgroup %s ms (median %.1f). "
                   "Per thread, mean of 5, from schedstat; a thread that exited before the end of the window is missing, so the rows can sum to less than the cgroup." % (res["cpu_totals"], res["cpu_total_ms"]), "",
                   "| Process / thread | CPU ms |", "|---|---|"]
            for (p, t), ms in res["cpu_threads"]:
                md.append("| %s / %s | %.2f |" % (p, t, ms))
            md.append("")
    ev["start"] = {"%s-%s" % k: v for k, v in results.items()}
    # perf
    cand = "candidate" if "candidate" in args.dirs else None
    md += ["### CPU profile of the start (candidate)", ""]
    if not cand or not args.evidence_engine:
        md += ["not run: no candidate with a symbolized engine in this run", ""]
        return
    perf, why = find_perf()
    if not perf:
        md += ["perf could not be run: %s" % why, ""]
        return
    subprocess.run(["sysctl", "-w", "kernel.perf_event_paranoid=-1", "kernel.kptr_restrict=0"], capture_output=True)
    sym_cli = os.path.join(os.path.dirname(args.evidence_engine), "ghostlane")
    binary = sym_cli if os.path.isfile(sym_cli) else None
    for line in ("reality", "hysteria2"):
        if line not in args.lines.split(","):
            continue
        tag = "candidate-" + line
        try:
            data, done = ev_start_perf_session(args, perf, cand, line, links[line], p_sink, evdir, tag, args.evidence_engine, binary)
            samples, rows, err = perf_start_report(perf, data)
        except Exception as e:
            md += ["%s: failed: %s" % (line, e), ""]
            continue
        md += ["#### %s: %d starts under one perf session (`perf record -e cpu-clock -F 9999 -a -C %s`, enabled only from connect to the first request; flat, no call graph; %s)" % (line, done, args.client_cpus, samples or "samples unknown"), "",
               "The daemon is %s." % ("the candidate's own `ghostlane` with its symbols" if binary else "the stripped `ghostlane`, so its rows have no names"), ""]
        by_comm = {}
        for pct, comm, dso, sym in rows:
            by_comm[comm] = by_comm.get(comm, 0) + pct
        md += ["By thread name: " + "; ".join("%s %.1f%%" % kv for kv in sorted(by_comm.items(), key=lambda kv: -kv[1])[:8]), ""]
        for title, pred in (("ghostlane-engine", lambda d: d == "ghostlane-engine"), ("ghostlane (the daemon)", lambda d: d == "ghostlane"), ("the kernel", lambda d: d.startswith("[kernel"))):
            sel = [r for r in rows if pred(r[2])][:40]
            tot = sum(r[0] for r in rows if pred(r[2]))
            md += ["Top symbols by self time, %s (%.1f%% of the samples):" % (title, tot), "", "```"] + ["%6.2f%%  %-18s %s" % (p, comm, sym[:110]) for p, comm, dso, sym in sel] + ["```", ""]
        if err:
            md += ["perf said: `%s`" % err.replace("\n", " "), ""]
        try:
            os.remove(data)
        except OSError:
            pass


def read_udp_drops():
    out = {}
    try:
        for l in list(open("/proc/net/udp"))[1:] + list(open("/proc/net/udp6"))[1:]:
            f = l.split()
            out[f[1]] = (int(f[4].split(":")[1], 16), int(f[-1]))
    except (OSError, ValueError, IndexError):
        pass
    return out


def read_udp_snmp():
    try:
        lines = [l.split() for l in open("/proc/net/snmp") if l.startswith("Udp:")]
        return dict(zip(lines[0][1:], (int(x) for x in lines[1][1:])))
    except (OSError, ValueError, IndexError):
        return {}


def ev_hy2_limit(args, links, p_sink, servers, evdir, md, ev):
    md += ["## Hysteria2 download, one stream: who is the limit", "",
           "One stream, 1 GiB, separate pass. CPU is the share of one CPU over the transfer's wall time. The server, the payload server and the load generator are the bench's own processes.", ""]
    cols = {}
    for client in args.clients:
        try:
            c = ev_boot(args, client, "hysteria2", links["hysteria2"], p_sink, "hylim-" + client)
        except Exception as e:
            cols[client] = {"error": str(e)}
            continue
        try:
            cg = c["cg"]
            time.sleep(1)
            ss_snap = {}
            t_c0, t_s0 = thread_table(cg), thread_table(servers["hysteria"])
            cpu_c0, cpu_s0, cpu_k0 = cg.cpu_usec(), servers["hysteria"].cpu_usec(), servers["sink"].cpu_usec()
            ru0 = resource.getrusage(resource.RUSAGE_SELF)
            snmp0, drops0 = read_udp_snmp(), read_udp_drops()
            timer = threading.Timer(1.0, lambda: ss_snap.update(txt=subprocess.run(["ss", "-u", "-a", "-n", "-m"], capture_output=True, text=True).stdout))
            timer.start()
            moved, wall, errs, _ = transfer(1080, p_sink, "D", 1 << 30, 1, 90)
            timer.cancel()
            ru1 = resource.getrusage(resource.RUSAGE_SELF)
            snmp1, drops1 = read_udp_snmp(), read_udp_drops()
            d_c = thread_diff(t_c0, thread_table(cg))
            d_s = thread_diff(t_s0, thread_table(servers["hysteria"]))
            pct = lambda s: 100.0 * s / wall if wall else 0
            top = lambda d, n: sorted(d.items(), key=lambda kv: -(kv[1][0] + kv[1][1]))[:n]
            col = {"mbit": moved * 8 / wall / 1e6 if wall else 0, "wall": wall,
                   "client_threads": [("%s / %s" % k, pct(v[0] + v[1])) for k, v in top(d_c, 3)],
                   "client_total": pct((cg.cpu_usec() - cpu_c0) / 1e6),
                   "server_total": pct((servers["hysteria"].cpu_usec() - cpu_s0) / 1e6),
                   "server_threads": [("%s / %s" % k, pct(v[0] + v[1])) for k, v in top(d_s, 2)],
                   "sink": pct((servers["sink"].cpu_usec() - cpu_k0) / 1e6),
                   "generator": pct(ru1.ru_utime + ru1.ru_stime - ru0.ru_utime - ru0.ru_stime),
                   "in_errors": snmp1.get("InErrors", 0) - snmp0.get("InErrors", 0),
                   "rcvbuf_errors": snmp1.get("RcvbufErrors", 0) - snmp0.get("RcvbufErrors", 0),
                   "sock_drops": ["%s +%d" % (k, v[1] - drops0.get(k, (0, 0))[1]) for k, v in drops1.items() if v[1] - drops0.get(k, (0, 0))[1] > 0],
                   "ss": ss_snap.get("txt", "")}
            cols[client] = col
            open(os.path.join(evdir, "hy2-limit-ss-%s.txt" % client), "w").write(col["ss"])
        except Exception as e:
            cols[client] = {"error": str(e)}
        finally:
            ev_drop(c)
    have = [c for c in args.clients if c in cols and "error" not in cols[c]]
    for c in args.clients:
        if c in cols and "error" in cols[c]:
            md += ["%s failed: %s" % (c, cols[c]["error"]), ""]
    if have:
        md += ["| Row | " + " | ".join(have) + " |", "|---|" + "---|" * len(have)]
        row = lambda label, f: md.append("| %s | %s |" % (label, " | ".join(f(cols[c]) for c in have)))
        row("Throughput Mbit/s (this pass)", lambda x: "%.0f" % x["mbit"])
        row("Client, whole tree, % of a CPU", lambda x: "%.0f" % x["client_total"])
        for i in range(3):
            row("Client thread %d (name, %% of a CPU)" % (i + 1), lambda x, i=i: ("%s %.0f" % x["client_threads"][i]) if len(x["client_threads"]) > i else "-")
        row("Hysteria server, whole, % of a CPU", lambda x: "%.0f" % x["server_total"])
        for i in range(2):
            row("Hysteria server thread %d" % (i + 1), lambda x, i=i: ("%s %.0f" % x["server_threads"][i]) if len(x["server_threads"]) > i else "-")
        row("Payload server, % of a CPU", lambda x: "%.0f" % x["sink"])
        row("Load generator, % of a CPU", lambda x: "%.0f" % x["generator"])
        row("UDP InErrors in the phase (all of the machine)", lambda x: str(x["in_errors"]))
        row("UDP RcvbufErrors in the phase", lambda x: str(x["rcvbuf_errors"]))
        row("UDP sockets whose drop counter grew", lambda x: "; ".join(x["sock_drops"]) or "none")
        md += ["", "The `ss -u -a -n -m` snapshot taken one second into each transfer is in the artifact (`hy2-limit-ss-<client>.txt`).", ""]
    ev["hy2_limit"] = cols


def status_rows(cg):
    rows = []
    for pid in cg.pids():
        try:
            txt = open("/proc/%d/status" % pid).read()
        except OSError:
            continue
        g = lambda k: int((re.search(r"^%s:\s+(\d+)" % k, txt, re.M) or [0, 0])[1]) if re.search(r"^%s:\s+(\d+)" % k, txt, re.M) else 0
        rows.append((proc_name(pid), g("VmRSS"), g("RssAnon"), g("RssFile"), pid))
    return rows


def smaps_top(pid, n=6):
    by = {}
    cur = None
    try:
        for l in open("/proc/%d/smaps" % pid):
            if re.match(r"^[0-9a-f]+-[0-9a-f]+ ", l):
                parts = l.split(None, 5)
                cur = parts[5].strip() if len(parts) > 5 else "[anonymous]"
            elif l.startswith("Rss:") and cur is not None:
                by[cur] = by.get(cur, 0) + int(l.split()[1])
    except OSError:
        pass
    return sorted(by.items(), key=lambda kv: -kv[1])[:n]


def elf_sections(path):
    r = subprocess.run(["readelf", "-SW", path], capture_output=True, text=True)
    secs = {}
    for l in r.stdout.splitlines():
        m = re.match(r"\s*\[\s*\d+\]\s+(\S+)\s+(\S+)\s+([0-9a-f]+)\s+([0-9a-f]+)\s+([0-9a-f]+)\s+", l)
        if m and m.group(1) != "NULL":
            secs[m.group(1)] = int(m.group(5), 16)
    return secs


def ev_memory_section(args, links, p_sink, evdir, md, ev):
    md += ["## Engines and memory", "",
           "The candidate's timed rows come from the stripped engine the release's own build makes (no debug-info setting is changed; the symbolized copy is the same build before its strip step and is used only for perf).", ""]
    import hashlib
    paths = {}
    for c in args.clients:
        if c != "old":
            paths[c + " ghostlane-engine"] = os.path.join(args.dirs[c], "ghostlane-engine")
        paths[c + " ghostlane"] = os.path.join(args.dirs[c], "ghostlane")
    if args.evidence_engine:
        paths["candidate ghostlane-engine, symbolized (perf only)"] = args.evidence_engine
    md += ["| Program | Bytes | sha256 (first 16) | .text | .rodata | .data | .bss | .eh_frame | .symtab | .debug_* total | all allocated sections |", "|---|---|---|---|---|---|---|---|---|---|---|"]
    for name, p in paths.items():
        if not os.path.isfile(p):
            continue
        h = hashlib.sha256(open(p, "rb").read()).hexdigest()[:16]
        s = elf_sections(p)
        dbg = sum(v for k, v in s.items() if k.startswith(".debug"))
        alloc = sum(v for k, v in s.items() if not k.startswith(".debug") and k not in (".symtab", ".strtab", ".shstrtab", ".comment"))
        md.append("| %s | %d | %s | %s | %s | %s | %s | %s | %s | %s | %s |" % (name, os.path.getsize(p), h, *(s.get(k, "-") for k in (".text", ".rodata", ".data", ".bss", ".eh_frame", ".symtab")), dbg, alloc))
    md += [""]
    rows_by = {}
    for client in args.clients:
        try:
            c = ev_boot(args, client, "reality", links["reality"], p_sink, "mem-" + client)
        except Exception as e:
            md += ["%s: failed: %s" % (client, e), ""]
            continue
        try:
            time.sleep(3)
            rows = status_rows(c["cg"])
            tops = {}
            for name, rss, anon, file_, pid in rows:
                tops[name] = smaps_top(pid)
            rows_by[client] = (rows, tops)
        finally:
            ev_drop(c)
    # the same engine bytes run from another file, to see whether the difference follows the bytes or the file
    for client, label in (("new", "new, its engine run from a copy made by cp"), ("candidate", "candidate, running the new release's engine file")):
        if client not in args.dirs or "new" not in args.dirs:
            continue
        src = os.path.join(args.dirs["new" if client == "candidate" else "new"], "ghostlane-engine")
        dst = os.path.join(args.work, "engine-copy-" + client)
        shutil.copyfile(src, dst)
        os.chmod(dst, 0o755)
        try:
            c = ev_boot(args, client, "reality", links["reality"], p_sink, "memcopy-" + client, engine=dst)
        except Exception as e:
            md += ["%s: failed: %s" % (label, e), ""]
            continue
        try:
            time.sleep(3)
            rows_by[label] = (status_rows(c["cg"]), {})
        finally:
            ev_drop(c)
    md += ["Resident memory at idle, per process (KiB, from /proc/<pid>/status), then the largest mappings by resident size:", "",
           "| Client | Process | VmRSS | RssAnon | RssFile |", "|---|---|---|---|---|"]
    for client, (rows, tops) in rows_by.items():
        for name, rss, anon, file_, pid in rows:
            md.append("| %s | %s | %d | %d | %d |" % (client, name, rss, anon, file_))
    md += [""]
    for client, (rows, tops) in rows_by.items():
        for name, top in tops.items():
            md.append("- %s / %s: " % (client, name) + "; ".join("%s %d KiB" % (os.path.basename(k) if k.startswith("/") else k, v) for k, v in top))
    md += [""]
    ev["memory"] = {c: v[0] for c, v in rows_by.items()}



# ------------------------------------------------------------------ part 6: what holds the anonymous memory

ALLOC_VARIANTS = [
    ("V0 defaults (wrapper only)", []),
    ("V1 ARENA_EAGER_COMMIT=0", ["MIMALLOC_ARENA_EAGER_COMMIT=0"]),
    ("V7 ALLOW_THP=0", ["MIMALLOC_ALLOW_THP=0"]),
    ("V8 ARENA_EAGER_COMMIT=0 ARENA_RESERVE=0", ["MIMALLOC_ARENA_EAGER_COMMIT=0", "MIMALLOC_ARENA_RESERVE=0"]),
    ("V9 V8 + ALLOW_THP=0", ["MIMALLOC_ARENA_EAGER_COMMIT=0", "MIMALLOC_ARENA_RESERVE=0", "MIMALLOC_ALLOW_THP=0"]),
    ("V10 V8 + PURGE_DELAY=0", ["MIMALLOC_ARENA_EAGER_COMMIT=0", "MIMALLOC_ARENA_RESERVE=0", "MIMALLOC_PURGE_DELAY=0"]),
    ("V11 ARENA_EAGER_COMMIT=0 ARENA_RESERVE=65536 (a 64 MiB arena)", ["MIMALLOC_ARENA_EAGER_COMMIT=0", "MIMALLOC_ARENA_RESERVE=65536"]),
]


def make_wrapper_dir(args, src_key, dst_key):
    """A copy of a client's directory whose ghostlane-engine is a small sh script that reads engine.env and execs ghostlane-engine.real."""
    dst = os.path.join(args.work, "wrap-" + dst_key)
    shutil.rmtree(dst, ignore_errors=True)
    shutil.copytree(args.dirs[src_key], dst, symlinks=True)
    eng = os.path.join(dst, "ghostlane-engine")
    os.rename(eng, eng + ".real")
    open(eng, "w").write('#!/bin/sh\nd=$(dirname "$0")\n[ ! -f "$d/engine.env" ] || . "$d/engine.env"\nexec "$d/ghostlane-engine.real" "$@"\n')
    os.chmod(eng, 0o755)
    args.dirs[dst_key] = dst
    return dst


def set_engine_env(d, envs, stderr_to=None):
    lines = ["export " + e for e in envs]
    if stderr_to:
        lines.append('exec 2>>"%s"' % stderr_to)
    open(os.path.join(d, "engine.env"), "w").write("\n".join(lines) + "\n")


def engine_pid(cg):
    for pid in cg.pids():
        if proc_name(pid).startswith("ghostlane-engine"):
            return pid
    return None


SMAPS_HEAD = re.compile(r"^([0-9a-f]+)-([0-9a-f]+)\s+(\S+)\s+\S+\s+\S+\s+\S+\s*(.*)$")


def mem_snapshot(pid):
    """Threads, VmHWM, RssAnon and every mapping of the process (KiB)."""
    snap = {"pid": pid, "maps": []}
    try:
        st = open("/proc/%d/status" % pid).read()
    except OSError:
        return snap
    for key in ("Threads", "VmHWM", "VmRSS", "RssAnon", "RssFile"):
        m = re.search(r"^%s:\s+(\d+)" % key, st, re.M)
        snap[key] = int(m.group(1)) if m else None
    cur = None
    try:
        for l in open("/proc/%d/smaps" % pid):
            h = SMAPS_HEAD.match(l)
            if h and not l.startswith(("Size", "Rss")):
                cur = {"start": int(h.group(1), 16), "end": int(h.group(2), 16), "perms": h.group(3), "name": h.group(4).strip()}
                snap["maps"].append(cur)
            elif cur is not None and ":" in l:
                k, _, v = l.partition(":")
                if k in ("Size", "Rss", "Anonymous", "AnonHugePages"):
                    cur[k] = int(v.split()[0])
    except OSError:
        pass
    return snap


def map_what(m):
    n, size = m["name"], m.get("Size", 0)
    if n.startswith("[stack"):
        return "a thread stack"
    if n and not n.startswith("["):
        return "file %s (%s)" % (os.path.basename(n), m["perms"])
    if n:
        return n
    if size * 1024 == 1 << 30:
        return "anonymous, the 1 GiB arena"
    if size * 1024 == 2359296:
        return "anonymous, the 2,359,296 B map"
    return "anonymous, %d KiB" % size


def render_smaps(label, snap):
    big = [m for m in snap["maps"] if m.get("Rss", 0) >= 64]
    rest = [m for m in snap["maps"] if m.get("Rss", 0) < 64]
    out = ["Engine `%s`: threads %s, VmHWM %s KiB, VmRSS %s KiB, RssAnon %s KiB, RssFile %s KiB" % (label, snap.get("Threads"), snap.get("VmHWM"), snap.get("VmRSS"), snap.get("RssAnon"), snap.get("RssFile")), "",
           "| Mapping | Size KiB | Rss KiB | Anonymous KiB | AnonHugePages KiB | What |", "|---|---|---|---|---|---|"]
    for m in sorted(big, key=lambda m: -m.get("Rss", 0)):
        out.append("| %x-%x | %d | %d | %d | %d | %s |" % (m["start"], m["end"], m.get("Size", 0), m.get("Rss", 0), m.get("Anonymous", 0), m.get("AnonHugePages", 0), map_what(m)))
    out.append("| %d other mappings under 64 KiB | %d | %d | %d | %d | |" % (len(rest), sum(m.get("Size", 0) for m in rest), sum(m.get("Rss", 0) for m in rest), sum(m.get("Anonymous", 0) for m in rest), sum(m.get("AnonHugePages", 0) for m in rest)))
    return out + [""]


def ev_alloc_run(args, links, p_sink, evdir, wkey, idx, label, envs, wrapped=True, hy_n=1):
    if wrapped:
        set_engine_env(args.dirs[wkey], envs)
    out = {"label": label, "envs": envs, "hy2": []}
    tag = "al%d-%s" % (idx, wkey)
    c = ev_boot(args, wkey, "reality", links["reality"], p_sink, tag)
    try:
        cg = c["cg"]
        pid = engine_pid(cg)
        time.sleep(20)
        out["idle"] = mem_snapshot(pid)
        cpu0 = cg.cpu_usec()
        moved, _, _, _ = transfer(1080, p_sink, "U", 1 << 30, 1, 120)
        transfer(1080, p_sink, "D", 1 << 30, 1, 120)
        time.sleep(10)
        out["after_reality"] = mem_snapshot(pid)
        f = os.path.join(evdir, "alloc-strace-%s.txt" % tag)
        pr = ev_strace(args, cg.pids(), f, ["-c", "-e", "trace=mmap,munmap,madvise,mremap,brk"])
        moved, _, _, _ = transfer(1080, p_sink, "U", 256 << 20, 1, 120)
        ev_stop(pr)
        calls = parse_calls(f)
        out["calls_per_gib"] = {k: round(calls.get(k, 0) / (moved / GIB)) if moved else None for k in ("mmap", "munmap", "madvise", "mremap", "brk")}
        f2 = os.path.join(evdir, "alloc-strace-down-%s.txt" % tag)
        pr = ev_strace(args, cg.pids(), f2, ["-c", "-e", "trace=splice,read,write,sendto,recvfrom,recvmsg,sendmsg"])
        moved2, _, _, _ = transfer(1080, p_sink, "D", 256 << 20, 1, 120)
        ev_stop(pr)
        calls2 = parse_calls(f2)
        out["down1_calls_per_gib"] = {k: round(calls2.get(k, 0) / (moved2 / GIB)) if moved2 else None for k in ("splice", "read", "write", "sendto", "recvfrom", "recvmsg", "sendmsg")}
    except Exception as e:
        out["error_reality"] = str(e)
    finally:
        ev_drop(c)
    for n in range(hy_n):
        try:
            c = ev_boot(args, wkey, "hysteria2", links["hysteria2"], p_sink, "%s-hy%d" % (tag, n))
        except Exception as e:
            out["error_hy2"] = str(e)
            break
        try:
            cg = c["cg"]
            pid = engine_pid(cg)
            time.sleep(5)
            transfer(1080, p_sink, "U", (2 << 30) // 8, 8, 120)
            time.sleep(10)
            out["hy2"].append(mem_snapshot(pid))
        except Exception as e:
            out["error_hy2"] = str(e)
        finally:
            ev_drop(c)
    out["after_hy2"] = out["hy2"][0] if out["hy2"] else None
    return out


FILE_RE = re.compile(r"^PERF_RECORD_MMAP2?\s.*?\[0x([0-9a-f]+)\(0x([0-9a-f]+)\)[^\]]*\]:\s+\S+\s+(\S.*)$")
FRAME_RE = re.compile(r"^\s+([0-9a-f]+)\s+(.+?)\s+\((.+)\)\s*$")
ALLOC_SYM = re.compile(r"^(_?mi_|_mi_|mi_|malloc|calloc|realloc|free$|aligned_alloc|posix_memalign|memalign|__rust_|__rdl_|__rg_|alloc::raw_vec|alloc::alloc|core::alloc|<mimalloc|mimalloc::|__libc_(malloc|calloc|realloc|free))")


def parse_faults(text):
    ranges, samples, cur = [], [], None
    for l in text.splitlines():
        l = l.rstrip()
        m = FILE_RE.match(l.lstrip(" 0123456789"))
        if m:
            path = m.group(3).strip()
            if not path.startswith(("[", "//")):
                ranges.append((int(m.group(1), 16), int(m.group(1), 16) + int(m.group(2), 16)))
            continue
        if "PERF_RECORD" in l:
            continue
        if l.strip() and not l.startswith("\t"):
            a = re.search(r"\b([0-9a-f]{9,16})\b", l)
            dso = re.search(r"\(([^()]*)\)\s*$", l)
            cur = {"addr": int(a.group(1), 16) if a else 0, "adso": dso.group(1) if dso else "", "frames": []}
            samples.append(cur)
            continue
        f = FRAME_RE.match(l)
        if f and cur is not None:
            cur["frames"].append((re.sub(r"\+0x[0-9a-f]+$", "", f.group(2)), os.path.basename(f.group(3))))
    return ranges, samples


def classify_faults(ranges, samples):
    by_top, by_asker, anon = {}, {}, 0
    for s in samples:
        fr = s["frames"]
        if not fr or not any(d.startswith("ghostlane-engine") for _, d in fr):
            continue
        adso = s.get("adso", "")
        if (adso.startswith("/") and not adso.startswith("//")) or any(a <= s["addr"] < b for a, b in ranges):
            continue
        anon += 1
        idx = [i for i, (sym, _) in enumerate(fr) if ALLOC_SYM.match(sym)]
        if not idx:
            k = "not through the allocator: " + fr[0][0][:80]
            by_top[k] = by_top.get(k, 0) + 1
            by_asker[k] = by_asker.get(k, 0) + 1
            continue
        k = fr[0][0] if fr[0][0] == fr[idx[0]][0] else "%s (in %s)" % (fr[0][0][:60], fr[idx[0]][0][:60])
        by_top[k] = by_top.get(k, 0) + 1
        j = idx[0]
        while j + 1 < len(fr) and ALLOC_SYM.match(fr[j + 1][0]):
            j += 1
        asker = fr[j + 1][0][:110] if j + 1 < len(fr) else "(no frame above the allocator)"
        by_asker[asker] = by_asker.get(asker, 0) + 1
    return anon, by_top, by_asker


def ev_alloc_faults(args, links, p_sink, evdir, md, ev):
    perf, why = find_perf()
    if not perf or not args.evidence_engine:
        md += ["Page-fault profile not run: %s" % (why if not perf else "no symbolized engine"), ""]
        return
    subprocess.run(["sysctl", "-w", "kernel.perf_event_paranoid=-1", "kernel.kptr_restrict=0"], capture_output=True)
    data = os.path.join(evdir, "perf-pf.data")
    wrap = [perf, "record", "-e", "page-faults", "-c", "1", "-d", "--call-graph", "dwarf,8192", "-m", "64M", "-o", data, "--"]
    c = ev_boot(args, "candidate", "reality", links["reality"], p_sink, "pf", engine=args.evidence_engine, wrap=wrap)
    time.sleep(20)
    ev_drop(c)
    time.sleep(2)
    r = subprocess.run([perf, "script", "-i", data, "--show-mmap-events", "-F", "tid,addr,ip,sym,dso"], capture_output=True, text=True, timeout=600)
    import gzip
    gzip.open(os.path.join(evdir, "perf-pf-script.txt.gz"), "wt").write(r.stdout)
    body = [l for l in r.stdout.splitlines() if "PERF_RECORD" not in l]
    open(os.path.join(evdir, "perf-pf-script-head.txt"), "w").write("\n".join(body[:150]) + "\n" + r.stderr[:500])
    ranges, samples = parse_faults(r.stdout)
    anon, by_top, by_asker = classify_faults(ranges, samples)
    md += ["#### Page faults of the candidate's symbolized engine, from its exec to the end of the 20 s rest",
           "", "`perf record -e page-faults -c 1 -d --call-graph dwarf,16384`, the daemon started under perf (the engine is its child). %d fault samples in all, %d of them in anonymous memory (not inside a mapped file) with the engine in the stack; each stands for 4 KiB. A stack is \"through the allocator\" when one of its frames is a mimalloc, malloc or Rust allocator routine." % (len(samples), anon), ""]
    for title, d in (("By the function that took the fault, with the allocator routine it ran under", by_top), ("By the first frame above the allocator (who asked)", by_asker)):
        md += ["Top 15, " + title.lower() + ":", "", "| Function | Faults | KiB |", "|---|---|---|"]
        for k, n in sorted(d.items(), key=lambda kv: -kv[1])[:15]:
            md.append("| %s | %d | %d |" % (k.replace("|", "/"), n, n * 4))
        md.append("")
    if not samples:
        md += ["perf script gave no samples; its first lines are in the artifact (`perf-pf-script-head.txt`).", ""]
    try:
        os.remove(data)
    except OSError:
        pass
    ev["alloc_faults"] = {"samples": len(samples), "anon": anon, "top": sorted(by_top.items(), key=lambda kv: -kv[1])[:15], "asker": sorted(by_asker.items(), key=lambda kv: -kv[1])[:15]}


def huge_kib(snap):
    return sum(m.get("AnonHugePages", 0) for m in (snap or {}).get("maps", []))


def ev_alloc_section(args, links, p_sink, evdir, md, ev):
    md += ["## Allocation: the engine's anonymous memory", "",
           "Engine process only. Moments: idle after a 20 s rest; 10 s after Reality up1 (1 GiB) + down1 (1 GiB); 10 s after Hysteria2 up8 (2 GiB; for the candidate as built three separate starts). "
           "RssAnon and VmHWM in MiB, AnonHugePages is summed over the engine's mappings (MiB).", ""]
    if "candidate" not in args.dirs or "new" not in args.dirs:
        md += ["not run: needs the candidate and the released client", ""]
        return
    make_wrapper_dir(args, "candidate", "wcand")
    make_wrapper_dir(args, "new", "wrel")
    plan = [("candidate", 0, "C candidate, engine as built (no wrapper, no MIMALLOC variable)", [], False, 1),
            ("wrel", 2, "R released engine (musl allocator), through the wrapper", [], True, 1)]
    results = []
    for wkey, i, lab, envs, wrapped, hy_n in plan:
        log("alloc: %s" % lab)
        try:
            results.append(ev_alloc_run(args, links, p_sink, evdir, wkey, i, lab, envs, wrapped, hy_n))
        except Exception as e:
            results.append({"label": lab, "envs": envs, "error_reality": str(e), "hy2": []})
    ev["alloc_rows"] = [{k: v for k, v in r.items() if k not in ("idle", "after_reality", "hy2", "after_hy2")} for r in results]
    mib = lambda v: "n/a" if v is None else "%.1f" % (v / 1024.0)
    md += ["| Row | RssAnon idle | RssAnon after Reality up1+down1 | RssAnon after Hysteria2 up8 (each start) | AnonHugePages idle / after Reality / after Hysteria2 | VmHWM idle / after Reality / after Hysteria2 | Threads at idle | mmap / munmap / madvise per GiB, Reality up1 |", "|---|---|---|---|---|---|---|---|"]
    for r in results:
        cp = r.get("calls_per_gib") or {}
        hy = r.get("hy2") or []
        dc = r.get("down1_calls_per_gib") or {}
        md.append("| %s | %s | %s | %s | %s | %s | %s | %s | %s |" % (
            r["label"], mib((r.get("idle") or {}).get("RssAnon")), mib((r.get("after_reality") or {}).get("RssAnon")),
            " / ".join(mib(h.get("RssAnon")) for h in hy) or "n/a",
            " / ".join(mib(huge_kib(x)) for x in (r.get("idle"), r.get("after_reality"), hy[0] if hy else None)),
            " / ".join(mib((x or {}).get("VmHWM")) for x in (r.get("idle"), r.get("after_reality"), hy[0] if hy else None)),
            (r.get("idle") or {}).get("Threads", "n/a"),
            "%s / %s / %s" % (cp.get("mmap", "n/a"), cp.get("munmap", "n/a"), cp.get("madvise", "n/a")),
            " / ".join(str(dc.get(k, "n/a")) for k in ("splice", "read", "write", "sendto", "recvfrom"))))
        for k in ("error_reality", "error_hy2"):
            if r.get(k):
                md.append("| | %s: %s | | | | | | | |" % (k, str(r[k])[:100]))
    md.append("")
    # the engine's biggest mappings at idle, as built
    c0 = results[0] if results else None
    if c0 and c0.get("idle"):
        md += ["Mappings with Rss of 64 KiB or more, candidate as built, at idle:", ""] + render_smaps("candidate as built", c0["idle"])


MADV_RE = re.compile(r"^(\d+)\s+(\d+\.\d+)\s+(madvise|mprotect)\((.*)\)\s+=\s+(-?\d+|0x[0-9a-f]+)")


def ev_madvise_section(args, links, p_sink, evdir, md, ev):
    md += ["## madvise and mprotect calls from the start of the client", "",
           "`strace -f -e trace=madvise,mprotect` on the whole client tree from the daemon's start to the first request through the proxy (Reality line). Grouped by call, size and advice, address left out.", ""]
    make_wrapper_dir(args, "candidate", "wcand")
    found = {}
    for key, label, envs in (("candidate", "candidate as built", None), ("wcand", "candidate through the wrapper with MIMALLOC_ARENA_EAGER_COMMIT=2", ["MIMALLOC_ARENA_EAGER_COMMIT=2"])):
        f = os.path.join(evdir, "madvise-strace-%s.txt" % key)
        wrap = ["strace", "-f", "-q", "--seccomp-bpf", "-ttt", "-T", "-s", "96", "-e", "trace=madvise,mprotect", "-o", f]
        try:
            if envs is not None:
                set_engine_env(args.dirs[key], envs)
            c = ev_start_once(args, key, links["reality"], p_sink, "mv-" + key, wrap=wrap)
            groups = {}
            t_end = c["t_up"] + 0.003
            for ln in open(f, errors="replace"):
                m = MADV_RE.match(ln)
                if not m or float(m.group(2)) > t_end:
                    continue
                a = [x.strip() for x in m.group(4).split(",")]
                k = (m.group(3), a[1] if len(a) > 1 else "?", a[2] if len(a) > 2 else "?", m.group(5))
                groups[k] = groups.get(k, 0) + 1
            ev_drop(c)
            found[key] = groups
            md += ["### %s" % label, "", "| Call | Bytes | Advice or protection | Return | Calls |", "|---|---|---|---|---|"]
            for k, n in sorted(groups.items(), key=lambda kv: (kv[0][0] != "madvise", -kv[1]))[:40]:
                md.append("| %s | %s | %s | %s | %d |" % (k[0], k[1], k[2], k[3], n))
            hp = sum(n for k, n in groups.items() if k[0] == "madvise" and "HUGEPAGE" in k[2])
            md += ["", "madvise calls: %d in all; with MADV_HUGEPAGE: %d; madvise of 1 GiB (1073741824 bytes): %d." % (
                sum(n for k, n in groups.items() if k[0] == "madvise"), hp, sum(n for k, n in groups.items() if k[0] == "madvise" and k[1] == "1073741824")), ""]
        except Exception as e:
            md += ["### %s" % label, "", "failed: %s" % e, ""]
    ev["madvise"] = {k: sorted(v.items(), key=lambda kv: -kv[1])[:20] for k, v in found.items()}


def text_maps(snap, fname):
    return [m for m in snap["maps"] if m["name"].endswith("/" + fname) and m["perms"] in ("r-xp", "r--p")]


def ev_filecache_section(args, links, p_sink, evdir, md, ev, clients=("new", "candidate"), title="File-backed memory: page-cache state", windows=False, cases=("a", "b")):
    md += ["## " + title, "",
           "Reality line, idle after a 20 s rest, per process. Case (a): `sync` and `echo 3 > /proc/sys/vm/drop_caches` before each start. "
           "Case (b): the same drop, then every file of that client's package read to /dev/null before the start. Three starts per case and client. "
           "KiB. The engine's r-xp and r--p columns are the resident pages of those mappings of the engine file.", "",
           "| Case | Client | Start | Daemon RssFile | Engine RssFile | Daemon Rss | Engine Rss | Engine r-xp Rss (of Size) | Engine r--p Rss (of Size) | Engine RssAnon |", "|---|---|---|---|---|---|---|---|---|---|"]
    rows, wins = [], {}
    for case in cases:
        for client in clients:
            for i in range(3):
                try:
                    drop_caches()
                    if case == "b":
                        warm_files(args.dirs[client])
                    time.sleep(1)
                    c = ev_boot(args, client, "reality", links["reality"], p_sink, "fc-%s-%s-%d" % (case, client, i))
                    time.sleep(20)
                    cg = c["cg"]
                    pm = proc_mem_rows(cg)
                    epid = engine_pid(cg)
                    snap = mem_snapshot(epid)
                    if windows and i == 0:
                        rxm = [m for m in snap["maps"] if m["name"].endswith("/ghostlane-engine") and m["perms"] == "r-xp"]
                        if rxm:
                            w = {}
                            for a in pagemap_present(epid, rxm[0]["start"], rxm[0]["end"]):
                                w[(a - rxm[0]["start"]) >> 20] = w.get((a - rxm[0]["start"]) >> 20, 0) + 4
                            wins[(case, client)] = [w.get(k, 0) for k in range(((rxm[0]["end"] - rxm[0]["start"]) >> 20) + 1)]
                    ev_drop(c)
                    d, e = pm.get("ghostlane", {}), pm.get("ghostlane-engine", {})
                    tx = text_maps(snap, "ghostlane-engine")
                    rx = sum(m.get("Rss", 0) for m in tx if m["perms"] == "r-xp"); rxs = sum(m.get("Size", 0) for m in tx if m["perms"] == "r-xp")
                    ro = sum(m.get("Rss", 0) for m in tx if m["perms"] == "r--p"); ros = sum(m.get("Size", 0) for m in tx if m["perms"] == "r--p")
                    rows.append((case, client, i, d.get("file"), e.get("file"), d.get("rss"), e.get("rss"), rx, rxs, ro, ros, e.get("anon")))
                    md.append("| %s | %s | %d | %s | %s | %s | %s | %d (%d) | %d (%d) | %s |" % (case, client, i + 1, d.get("file"), e.get("file"), d.get("rss"), e.get("rss"), rx, rxs, ro, ros, e.get("anon")))
                except Exception as ex:
                    md.append("| %s | %s | %d | failed: %s | | | | | | |" % (case, client, i + 1, str(ex)[:80]))
    md.append("")
    ev["filecache"] = rows
    md += ["Medians of the three starts:", "", "| Case | Client | Daemon RssFile | Engine RssFile | Engine r-xp Rss | Engine r--p Rss |", "|---|---|---|---|---|---|"]
    for case in cases:
        for client in clients:
            sel = [r for r in rows if r[0] == case and r[1] == client]
            if sel:
                md.append("| %s | %s | %s | %s | %s | %s |" % (case, client, *(statistics.median(r[k] for r in sel) for k in (3, 4, 7, 9))))
    md.append("")
    for (case, client), w in sorted(wins.items()):
        md += ["Resident KiB per MiB window of the engine's r-xp mapping, case %s, %s: %s" % (case, client, " ".join(str(x) for x in w)), ""]
    # section sizes of both engines
    for client in (clients if not windows else ()):
        p = os.path.join(args.dirs[client], "ghostlane-engine")
        r = subprocess.run(["size", "-A", p], capture_output=True, text=True)
        keep = [l for l in r.stdout.splitlines() if l.startswith(".") and len(l.split()) >= 2 and l.split()[1].isdigit() and int(l.split()[1]) >= 65536]
        md += ["`size -A` of the %s engine (sections of 64 KiB and more; bytes):" % client, "", "```"] + keep[:30] + ["```", ""]
        if r.returncode:
            md += ["size said: `%s`" % r.stderr.strip()[:200], ""]


def pagemap_present(pid, start, end):
    out = []
    with open("/proc/%d/pagemap" % pid, "rb") as f:
        f.seek(start // 4096 * 8)
        raw = f.read((end - start) // 4096 * 8)
    for i in range(len(raw) // 8):
        v = int.from_bytes(raw[i * 8:i * 8 + 8], "little")
        if v >> 63 & 1:
            out.append(start + i * 4096)
    return out


CRATE_RE = re.compile(r"^[<&*\[\(]*([A-Za-z_][A-Za-z0-9_]*)::")


def crate_of(sym):
    if sym.startswith(("mi_", "_mi_")):
        return "mimalloc (C)"
    m = CRATE_RE.match(sym)
    if m:
        return m.group(1)
    return "(no crate path) " + re.sub(r"[^A-Za-z0-9_].*", "", sym)[:24]


def ev_pagemap_section(args, links, p_sink, evdir, md, ev):
    md += ["## Resident text pages of the engine, by crate", "",
           "Reality line, idle after a 20 s rest, started after the package was read into the page cache (case b). Present bits from `/proc/<pid>/pagemap` for the engine's r-xp mapping; each resident page is given to the symbol at its first byte (`nm -n -S -C` of the symbolized candidate engine, same code as the timed one). "
           "The released engine has no symbols: for it and the candidate the resident KiB per MiB of the r-xp mapping is listed.", ""]
    import bisect
    def window_profile(pid, snap, fname):
        rx = [m for m in snap["maps"] if m["name"].endswith("/" + fname) and m["perms"] == "r-xp"]
        if not rx:
            return None, []
        base = min(m["start"] for m in snap["maps"] if m["name"].endswith("/" + fname))
        pres = pagemap_present(pid, rx[0]["start"], rx[0]["end"])
        win = {}
        for a in pres:
            win[(a - rx[0]["start"]) >> 20] = win.get((a - rx[0]["start"]) >> 20, 0) + 4
        return (base, rx[0], pres), [win.get(i, 0) for i in range(((rx[0]["end"] - rx[0]["start"]) >> 20) + 1)]
    results = {}
    for key, client, engine in (("candidate", "candidate", args.evidence_engine), ("new", "new", None)):
        if client == "candidate" and not engine:
            md += ["no symbolized candidate engine in this run", ""]
            continue
        drop_caches()
        warm_files(args.dirs[client])
        if engine:
            warm_files(os.path.dirname(engine))
        c = ev_boot(args, client, "reality", links["reality"], p_sink, "pm-" + key, engine=engine)
        time.sleep(20)
        pid = engine_pid(c["cg"])
        snap = mem_snapshot(pid)
        fname = os.path.basename(engine) if engine else "ghostlane-engine"
        info, prof = window_profile(pid, snap, fname)
        ev_drop(c)
        if not info:
            md += ["%s: the r-xp mapping was not found" % key, ""]
            continue
        base, rxm, pres = info
        md += ["### %s engine: %d resident pages (%d KiB) of an r-xp mapping of %d KiB" % (key, len(pres), len(pres) * 4, (rxm["end"] - rxm["start"]) // 1024), "",
               "Resident KiB per MiB window of the mapping: " + " ".join(str(x) for x in prof), ""]
        results[key] = {"resident_kib": len(pres) * 4, "windows": prof}
        if key != "candidate":
            continue
        r = subprocess.run(["nm", "-n", "-S", "-C", "--defined-only", engine], capture_output=True, text=True)
        syms = []
        for l in r.stdout.splitlines():
            p = l.split(None, 3)
            if len(p) == 4 and p[2] in "tTwW":
                try:
                    syms.append((int(p[0], 16), int(p[1], 16), p[3]))
                except ValueError:
                    pass
        if not syms:
            md += ["nm gave no text symbols: `%s`" % (r.stderr or r.stdout)[:200], ""]
            continue
        addrs = [x[0] for x in syms]
        by, mapped = {}, {}
        for a in pres:
            v = a - base
            i = bisect.bisect_right(addrs, v) - 1
            cr = crate_of(syms[i][2]) if i >= 0 else "(before the first symbol)"
            by[cr] = by.get(cr, 0) + 4
        for ad, sz, nm_ in syms:
            mapped[crate_of(nm_)] = mapped.get(crate_of(nm_), 0) + sz // 1024
        md += ["Top 25 crates by resident KiB (symbol bytes of the crate in the whole text, KiB):", "", "| Crate | Resident KiB | Symbol KiB in text |", "|---|---|---|"]
        for cr, kb in sorted(by.items(), key=lambda kv: -kv[1])[:25]:
            md.append("| %s | %d | %d |" % (cr.replace("|", "/"), kb, mapped.get(cr, 0)))
        md.append("")
        results[key]["by_crate"] = sorted(by.items(), key=lambda kv: -kv[1])[:25]
    ev["pagemap"] = results


ALLOC_RE = re.compile(r"^(mi_(malloc|zalloc|calloc|realloc|malloc_aligned|zalloc_aligned|realloc_aligned|malloc_small|rezalloc|rezalloc_aligned|heap_malloc|heap_zalloc)|_mi_heap_malloc_zero\w*)$")
ALLOC_FRAME = re.compile(r"^(_?mi_|__rust_|__rdl_|__rg_|alloc::alloc::|alloc::raw_vec::|alloc::alloc|<alloc::alloc::|<mimalloc|__libc_|malloc|realloc|calloc)")


def parse_alloc_script(text):
    """[(event, size, [frames])] from perf script -F event,trace,ip,sym: a sample header starts with a space, its frames with a tab."""
    out, cur = [], None
    for l in text.splitlines():
        if not l.strip():
            continue
        if l[0] == "\t":
            if cur is not None:
                p = l.split(None, 1)
                if len(p) == 2:
                    cur[2].append(re.sub(r"\+0x[0-9a-f]+(\s.*)?$", "", re.sub(r"\s+\(.*\)$", "", p[1].strip())))
        else:
            m = re.search(r"(gl:\w+):.*?\bsize=(0x[0-9a-f]+|\d+)", l)
            cur = (m.group(1), int(m.group(2), 0), []) if m else None
            if cur:
                out.append(cur)
    return out


def ev_allocsize_section(args, links, p_sink, evdir, md, ev):
    md += ["## Allocation sizes on XHTTP up8 and down8 (candidate, symbolized engine)", ""]
    perf, why = find_perf()
    if not perf or not args.evidence_engine:
        md += ["not run: %s" % (why if not perf else "no symbolized engine"), ""]
        return
    eng = args.evidence_engine
    subprocess.run(["sysctl", "-w", "kernel.perf_event_paranoid=-1", "kernel.kptr_restrict=0"], capture_output=True)
    nmo = subprocess.run(["nm", "-n", eng], capture_output=True, text=True).stdout
    found = sorted({l.split()[-1] for l in nmo.splitlines() if len(l.split()) == 3 and l.split()[1] in "tTwW" and ALLOC_RE.match(l.split()[-1])})
    md += ["Allocator entry points present in the engine: %s." % (", ".join("`%s`" % f for f in found) or "none"), ""]
    if not found:
        md += ["no entry point to probe", ""]
        return
    log_probe = []
    subprocess.run([perf, "probe", "-d", "gl:*"], capture_output=True)
    placed = []
    for fn in found:
        if fn.startswith(("mi_calloc",)):
            continue
        arg = "%si" if "realloc" in fn or "rezalloc" in fn else "%di"
        if "heap" in fn:
            arg = "%si"
        r = subprocess.run([perf, "probe", "-x", eng, "--add", "gl:%s=%s size=%s:u64" % (fn, fn, arg)], capture_output=True, text=True)
        log_probe.append("%s -> rc %d %s" % (fn, r.returncode, (r.stderr or r.stdout).strip().replace("\n", " ")[:160]))
        if r.returncode == 0:
            placed.append(fn)
    md += ["Probes (`perf probe -x <engine> --add 'gl:FN=FN size=%di:u64'`; second argument `%si` for realloc and heap calls):", "", "```"] + log_probe + ["```", ""]
    if not placed:
        md += ["No probe could be placed. Fallback: `MIMALLOC_SHOW_STATS=1`.", ""]
        return
    per8 = args.gib * GIB // args.streams
    for vi, (phase, kind, per, deadline, cg_opt) in enumerate((("XHTTP up8, dwarf unwinding", "U", per8, 20, "dwarf,16384"), ("XHTTP up8, frame-pointer unwinding", "U", per8, 20, "fp"), ("XHTTP down8, dwarf unwinding", "D", per8, 120, "dwarf,16384"))):
        data = os.path.join(evdir, "perf-allocsize-%s%d.data" % (kind, vi))
        try:
            c = ev_boot(args, "candidate", "xhttp", links["xhttp"], p_sink, "as-" + kind, engine=eng)
            pid = engine_pid(c["cg"])
            time.sleep(3)
            cmd = [perf, "record", "-p", str(pid), "-m", "128M", "--call-graph", cg_opt, "-o", data]
            for fn in placed:
                cmd += ["-e", "gl:" + fn, "--filter", "size >= 4096"]
            pr = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=open(data + ".err", "wb"), stdin=subprocess.DEVNULL)
            time.sleep(3)
            moved, wall, errs, to = transfer(1080, p_sink, kind, per, args.streams, deadline)
            ev_stop(pr)
            ev_drop(c)
        except Exception as e:
            md += ["%s failed: %s" % (phase, e), ""]
            continue
        r = subprocess.run([perf, "script", "-i", data, "-F", "event,trace,ip,sym"], capture_output=True, text=True, timeout=900)
        samples = parse_alloc_script(r.stdout)
        import gzip
        gzip.open(os.path.join(evdir, "perf-allocsize-%s%d-script.txt.gz" % (kind, vi)), "wt").write(r.stdout)
        nfr = {}
        for _, _, fr in samples:
            nfr[min(len(fr), 6)] = nfr.get(min(len(fr), 6), 0) + 1
        gib = moved / GIB if moved else 0
        md += ["### %s" % phase, "", "%d bytes carried (%.3f GiB) in %.1f s; %d allocations of 4 KiB or more sampled (perf lost-chunk or error notes: `%s`)." % (moved, gib, wall, len(samples), open(data + ".err", errors="replace").read().strip()[-200:].replace("\n", " ")), ""]
        md += ["Frames per sample (6 = six or more): %s. perf script said: `%s`" % (", ".join("%d: %d" % kv for kv in sorted(nfr.items())), r.stderr.strip()[:200].replace("\n", " ")), ""]
        if not samples:
            md += ["no sample: perf said `%s`" % r.stderr.strip()[:300], ""]
            continue
        bk = {}
        for ev_, size, fr in samples:
            b = size.bit_length() - 1
            row = bk.setdefault(b, [0, 0, {}])
            row[0] += 1
            row[1] += size
            top = [f for f in fr if not ALLOC_FRAME.match(f)][:2]
            key = " <- ".join(top) if top else "(no frame above the allocator)"
            row[2][key] = row[2].get(key, 0) + size
        md += ["| Bucket (bytes) | Allocations | Allocations per GiB | MiB allocated | MiB per GiB carried |", "|---|---|---|---|---|"]
        for b in sorted(bk):
            n, tot, _ = bk[b]
            md.append("| %d to %d | %d | %.0f | %.1f | %.1f |" % (1 << b, (2 << b) - 1, n, n / gib if gib else 0, tot / 1048576.0, tot / 1048576.0 / gib if gib else 0))
        md.append("")
        for b in sorted(bk, key=lambda b: -bk[b][1])[:3]:
            md += ["Top callers in the bucket %d to %d bytes (bytes allocated):" % (1 << b, (2 << b) - 1), ""]
            for key, tot in sorted(bk[b][2].items(), key=lambda kv: -kv[1])[:6]:
                md.append("- %s: %.1f MiB" % (key.replace("|", "/")[:220], tot / 1048576.0))
            md.append("")
        ex = {}
        for _, size, _f in samples:
            ex[size] = ex.get(size, 0) + 1
        md += ["Most common exact sizes (bytes: allocations): " + ", ".join("%d: %d" % kv for kv in sorted(ex.items(), key=lambda kv: -kv[1] * kv[0])[:8]), ""]
        ev["allocsize_" + kind + str(vi)] = {"bytes": moved, "buckets": {str(1 << b): [bk[b][0], bk[b][1]] for b in bk}}
    subprocess.run([perf, "probe", "-d", "gl:*"], capture_output=True)


def ev_placement_section(args, links, p_sink, evdir, md, ev):
    md += ["## Placement of the engine file: facts, then equal placement", ""]
    def sh(cmd):
        try:
            r = subprocess.run(cmd, capture_output=True, text=True, timeout=60)
            return (r.stdout + r.stderr).strip().replace("\n", " | ")
        except Exception as e:
            return "failed: %s" % e
    md += ["- kernel: `%s`" % sh(["uname", "-r"]),
           "- transparent_hugepage/enabled: `%s`" % (open("/sys/kernel/mm/transparent_hugepage/enabled").read().strip() if os.path.exists("/sys/kernel/mm/transparent_hugepage/enabled") else "absent"),
           "- how the files got there: `new` = the release tarball, downloaded and extracted by the workflow; `candidate` = built by the release scripts, packaged as an artifact of the build step, restored or built in the job, then `cp -a` into the bench's work directory by run.sh; the equal-placement copies below = one `cp -r` each, then `sync`", ""]
    md += ["| File | Path | Filesystem and device | read_ahead_kb | Size | Modified / born | Extents |", "|---|---|---|---|---|---|---|"]
    def facts(label, p):
        fm = sh(["findmnt", "-n", "-o", "SOURCE,FSTYPE,OPTIONS", "-T", p])
        src = fm.split()[0] if fm.split() else ""
        ra = "n/a"
        name = os.path.basename(os.path.realpath(src)) if src.startswith("/dev/") else ""
        for cand in ("/sys/class/block/%s/queue/read_ahead_kb" % name, "/sys/class/block/%s/../queue/read_ahead_kb" % name):
            if name and os.path.exists(cand):
                ra = open(cand).read().strip()
                break
        md.append("| %s | %s | %s | %s | %s | %s | %s |" % (label, p, fm.replace("|", "/")[:120], ra, sh(["stat", "-c", "%s", p]), sh(["stat", "-c", "%y / %w", p]).replace("|", "/"), sh(["filefrag", p]).replace(p + ": ", "").replace("|", "/")[:80]))
    for key in ("new", "candidate"):
        facts(key, os.path.join(args.dirs[key], "ghostlane-engine"))
    for key in ("new", "candidate"):
        src = args.dirs[key]
        dst = os.path.join(args.work, "eq-" + key)
        shutil.rmtree(dst, ignore_errors=True)
        subprocess.run(["cp", "-r", src, dst], check=True)
        args.dirs["eq" + key] = dst
    os.sync()
    for key in ("new", "candidate"):
        facts("eq-" + key + " (cp -r)", os.path.join(args.dirs["eq" + key], "ghostlane-engine"))
    md.append("")
    ev_filecache_section(args, links, p_sink, evdir, md, ev, clients=("eqnew", "eqcandidate"), title="Equal placement: both packages copied with `cp -r` into sibling directories, cases (a) and (b)", windows=True)


def size_hist(path):
    """{syscall: {power-of-two bucket: calls}} from an strace log of data calls."""
    out = {}
    for line in open(path, errors="replace"):
        m = RESUMED_RE.search(line) or RET_RE.match(line)
        if not m:
            continue
        ret = int(m.group(2))
        if ret > 0:
            b = ret.bit_length() - 1
            out.setdefault(m.group(1), {})[b] = out.setdefault(m.group(1), {}).get(b, 0) + 1
    return out


def ev_regime_section(args, links, p_sink, servers, evdir, md, ev):
    md += ["## Reality download, one stream: what picks the regime", "",
           "Ten repeats, new and candidate alternating (the order flips every repeat), 1 GiB, the package files read into the page cache before each start. "
           "Switches are per GiB carried (voluntary / involuntary), summed over every thread of the client tree and of the Xray server. CPUs: how often a running thread of that group was seen on each CPU (sampled every 20 ms, the `processor` field).", "",
           "| Repeat | Client | Mbit/s | Client s/GiB | Client % | Server % | Server s/GiB | Client switches /GiB (vol / inv) | Server switches /GiB (vol / inv) | Server CPUs seen | Payload CPUs seen | Client CPUs seen |", "|---|---|---|---|---|---|---|---|---|---|---|---|"]
    saved = (args.phases, getattr(args, "sample_cpus", False))
    args.phases, args.sample_cpus = "down1", True
    rows = []
    try:
        for r in range(10):
            for c in (("new", "candidate") if r % 2 == 0 else ("candidate", "new")):
                res = one_run(args, c, "reality", links["reality"], servers, p_sink, 200 + r)
                ph = (res.get("phases") or {}).get("down1")
                if not ph:
                    md.append("| %d | %s | failed: %s | | | | | | | | | |" % (r + 1, c, res.get("error")))
                    continue
                cs = ph.get("cpu_samples", {})
                fmtc = lambda d: " ".join("cpu%s:%d" % kv for kv in d.items()) or "-"
                rows.append((r, c, ph))
                md.append("| %d | %s | %.0f | %.2f | %.0f | %.0f | %.2f | %s / %s | %s / %s | %s | %s | %s |" % (
                    r + 1, c, ph["mbit_s"], ph["client_cpu_per_gib"], ph["client_cpu_pct_of_pinned"], ph["server_cpu_pct"], ph.get("server_cpu_s_per_gib", 0),
                    ph.get("client_vol_per_gib"), ph.get("client_inv_per_gib"), ph.get("server_vol_per_gib"), ph.get("server_inv_per_gib"),
                    fmtc(cs.get("server", {})), fmtc(cs.get("payload", {})), fmtc(cs.get("client", {}))))
    finally:
        args.phases, args.sample_cpus = saved
    md.append("")
    ev["regime"] = [(r, c, {k: v for k, v in ph.items() if k != "threads"}) for r, c, ph in rows]
    md += ["### Traced repeats (strace -f on the client tree; strace slows the client, so the rate differs from the untraced rows)", ""]
    for client, n in (("candidate", 3), ("new", 2)):
        for i in range(n):
            tag = "rg-%s-%d" % (client, i)
            try:
                warm_files(args.dirs[client])
                c = ev_boot(args, client, "reality", links["reality"], p_sink, tag)
                time.sleep(2)
                f = os.path.join(evdir, "regime-strace-%s.txt" % tag)
                pr = ev_strace(args, c["cg"].pids(), f, ["-e", "trace=" + ",".join(EV_FAMILIES + ("splice", "epoll_wait", "epoll_pwait", "futex"))])
                moved, wall, _, _ = transfer(1080, p_sink, "D", 1 << 30, 1, 120)
                ev_stop(pr)
                ev_drop(c)
                h = size_hist(f)
                tot = parse_sizes(f)
                gib = moved / GIB
                md += ["#### %s, trace %d: %.0f Mbit/s under strace" % (client, i + 1, moved * 8 / 1e6 / wall), "",
                       "Calls per GiB: " + ", ".join("%s %d" % (k, v[0] / gib) for k, v in sorted(tot.items(), key=lambda kv: -kv[1][0])), ""]
                for name in ("recvfrom", "read", "write", "sendto", "sendmsg", "writev", "splice"):
                    if name in h:
                        md.append("- %s sizes (power-of-two bucket: calls per GiB): %s" % (name, ", ".join("%d: %d" % (1 << b, n_ / gib) for b, n_ in sorted(h[name].items()))))
                md.append("")
                try:
                    keep = open(f, errors="replace").read(20000)
                    open(f, "w").write(keep)
                except OSError:
                    pass
            except Exception as e:
                md += ["#### %s trace %d failed: %s" % (client, i + 1, e), ""]


def ev_equalrate_section(args, links, p_sink, servers, evdir, md, ev):
    md += ["## At an equal rate", "",
           "The load is paced at 1000 and at 100 Mbit/s (a token bucket in the payload server for downloads, in the load generator for uploads; 64 KiB writes), so no client is the limit. "
           "1 GiB at 1000 Mbit/s, 256 MiB at 100 Mbit/s, three repeats, the order rotating between repeats. Medians. The CPU per GiB at 100 Mbit/s includes the time the client spends with nothing to do. "
           "Voluntary switches are per GiB carried, summed over every thread of the client tree.", "",
           "| Rate cap | Line | Phase | Client | Achieved Mbit/s | Client CPU s/GiB | Client % | Voluntary switches /GiB | Involuntary switches /GiB |", "|---|---|---|---|---|---|---|---|---|"]
    plan = [("reality", "down1,up1"), ("hysteria2", "down1,up1"), ("xhttp", "down1")]
    cl = [c for c in args.clients if c in args.dirs and c != "phone"]
    rows = {}
    saved = (args.phases, getattr(args, "size_bytes", 0))
    try:
        for rate, size in ((1000, 1 << 30), (100, 256 << 20)):
            if saved[1]:
                size = min(size, saved[1])
            RATE_MBIT[0], args.size_bytes = rate, size
            for rep in range(3):
                for line, ph in plan:
                    if line not in args.lines.split(","):
                        pass
                    order = cl[rep % len(cl):] + cl[:rep % len(cl)]
                    for c in order:
                        args.phases = ph
                        res = one_run(args, c, line, links[line], servers, p_sink, 300 + rep)
                        for name, v in (res.get("phases") or {}).items():
                            rows.setdefault((rate, line, name, c), []).append(v)
    finally:
        RATE_MBIT[0] = 0
        args.phases, args.size_bytes = saved
    for rate in (1000, 100):
        for line, ph in plan:
            for name in ph.split(","):
                for c in cl:
                    v = rows.get((rate, line, name, c))
                    if not v:
                        continue
                    m = lambda k: med([x.get(k) for x in v])
                    md.append("| %d | %s | %s | %s | %s | %s | %s | %s | %s |" % (rate, line, name, c, "%.0f" % m("mbit_s"), "%.2f" % m("client_cpu_per_gib"), "%.0f" % m("client_cpu_pct_of_pinned"),
                                                                       m("client_vol_per_gib"), m("client_inv_per_gib")))
    md.append("")
    ev["equalrate"] = {"%s|%s|%s|%s" % k: [{kk: vv for kk, vv in x.items() if kk != "threads"} for x in v] for k, v in rows.items()}


def ev_thp_section(args, links, p_sink, evdir, md, ev):
    md += ["## Is the engine's text mapped by huge pages?", "",
           "Program headers (`readelf -lW`, PT_LOAD rows) of both engine files, then smaps of the engine's r-xp mapping after a cold start (caches dropped; Reality line, 20 s rest): start address, whether it is 2 MiB aligned, `FilePmdMapped`, `THPeligible`, Rss. "
           "Then the same with /sys/kernel/mm/transparent_hugepage/enabled set to `never` (restored after).", ""]
    for client in ("new", "candidate"):
        p = os.path.join(args.dirs[client], "ghostlane-engine")
        r = subprocess.run(["readelf", "-lW", p], capture_output=True, text=True)
        keep = [l for l in r.stdout.splitlines() if "LOAD" in l or "Type" in l]
        md += ["`%s` engine:" % client, "", "```"] + keep + ["```", ""]
    thp = "/sys/kernel/mm/transparent_hugepage/enabled"
    orig = open(thp).read()
    md += ["| THP setting | Client | r-xp start | 2 MiB aligned | Size KiB | Rss KiB | FilePmdMapped KiB | THPeligible | Engine RssFile KiB |", "|---|---|---|---|---|---|---|---|---|"]
    try:
        for setting in ("as found", "never"):
            if setting == "never":
                open(thp, "w").write("never")
            for client in ("new", "candidate"):
                for i in range(2):
                    drop_caches()
                    c = ev_boot(args, client, "reality", links["reality"], p_sink, "thp-%s-%s-%d" % (setting.replace(" ", ""), client, i))
                    time.sleep(20)
                    pid = engine_pid(c["cg"])
                    cur, found = None, None
                    for l in open("/proc/%d/smaps" % pid):
                        h = SMAPS_HEAD.match(l)
                        if h and not l.startswith(("Size", "Rss")):
                            cur = {"start": int(h.group(1), 16), "perms": h.group(3), "name": h.group(4)}
                            if cur["perms"] == "r-xp" and cur["name"].endswith("/ghostlane-engine"):
                                found = cur
                        elif cur is found and found is not None and ":" in l:
                            k, _, v = l.partition(":")
                            if k in ("Size", "Rss", "FilePmdMapped", "THPeligible"):
                                found[k] = v.strip().split()[0]
                    st = open("/proc/%d/status" % pid).read()
                    rf = re.search(r"^RssFile:\s+(\d+)", st, re.M)
                    ev_drop(c)
                    if found:
                        md.append("| %s | %s | %x | %s | %s | %s | %s | %s | %s |" % (setting, client, found["start"], "yes" if found["start"] % (2 << 20) == 0 else "no", found.get("Size"), found.get("Rss"),
                                                                           found.get("FilePmdMapped"), found.get("THPeligible"), rf.group(1) if rf else "?"))
    finally:
        open(thp, "w").write(orig.split("[")[1].split("]")[0] if "[" in orig else "madvise")
    md.append("")


def ev_faults_section(args, links, p_sink, evdir, md, ev):
    import bisect, gzip
    md += ["## Page faults of one cold start of the engine (symbolized build)", ""]
    perf, why = find_perf()
    eng = args.evidence_engine
    if not perf or not eng:
        md += ["not run: %s" % (why if not perf else "no symbolized engine"), ""]
        return
    subprocess.run(["sysctl", "-w", "kernel.perf_event_paranoid=-1", "kernel.kptr_restrict=0"], capture_output=True)
    data = os.path.join(evdir, "perf-faults.data")
    drop_caches()
    pr = subprocess.Popen([perf, "record", "-a", "-k", "CLOCK_MONOTONIC", "-e", "exceptions:page_fault_user", "-m", "128M", "-o", data],
                          stdout=subprocess.DEVNULL, stderr=open(data + ".err", "wb"), stdin=subprocess.DEVNULL)
    time.sleep(3)
    t_spawn = time.monotonic()
    c = ev_boot(args, "candidate", "reality", links["reality"], p_sink, "flt", engine=eng)
    t_ready = time.monotonic() - t_spawn
    time.sleep(3)
    pid = engine_pid(c["cg"])
    snap = mem_snapshot(pid)
    fname = os.path.basename(eng)
    mine = [m for m in snap["maps"] if m["name"].endswith("/" + fname)]
    rx = [m for m in mine if m["perms"] == "r-xp"][0]
    base = min(m["start"] for m in mine)
    present = set(pagemap_present(pid, rx["start"], rx["end"]))
    ev_drop(c)
    ev_stop(pr)
    nmo = subprocess.run(["nm", "-n", "-S", "-C", "--defined-only", eng], capture_output=True, text=True).stdout
    syms = []
    for l in nmo.splitlines():
        p = l.split(None, 3)
        if len(p) == 4 and p[2] in "tTwW":
            try:
                syms.append((int(p[0], 16), int(p[1], 16), p[3]))
            except ValueError:
                pass
    addrs = [x[0] for x in syms]
    sym_at = lambda v: (syms[max(bisect.bisect_right(addrs, v) - 1, 0)][2][:90] if syms else "?")
    off = rx["start"] - base
    # item 3: crates in text MiB 0 to 8.2, and the edge of the resident run
    run = 0
    while rx["start"] + run * 4096 in present:
        run += 1
    lim = int(8.2 * (1 << 20))
    per = {}
    for a, sz, nm_ in syms:
        lo, hi = max(a, off), min(a + sz, off + lim)
        if hi > lo:
            per[crate_of(nm_)] = per.get(crate_of(nm_), 0) + (hi - lo)
    md += ["The r-xp mapping starts %d bytes above the load base. The fully resident run from its first page is %d pages (%.2f MiB); the symbol at its end (first page not resident): `%s`." % (off, run, run * 4 / 1024.0, sym_at(off + run * 4096)), "",
           "Crates by code bytes in the first 8.2 MiB of the text mapping (KiB):", "", "| Crate | KiB |", "|---|---|"]
    for k, v in sorted(per.items(), key=lambda kv: -kv[1])[:20]:
        md.append("| %s | %d |" % (k.replace("|", "/"), v // 1024))
    md.append("")
    r = subprocess.run([perf, "script", "-i", data, "-F", "pid,time,trace"], capture_output=True, text=True, timeout=900)
    ev_rows = []
    keep = []
    for l in r.stdout.splitlines():
        m = re.match(r"\s*(\d+)\s+([0-9.]+):.*address=(0x[0-9a-f]+).*ip=(0x[0-9a-f]+).*error_code=(0x[0-9a-f]+)", l)
        if m and int(m.group(1)) == pid:
            keep.append(l)
            ev_rows.append((float(m.group(2)) - 0, int(m.group(3), 16), int(m.group(4), 16), int(m.group(5), 16)))
    gzip.open(os.path.join(evdir, "perf-faults-engine-pid.txt.gz"), "wt").write("\n".join(keep) + "\n")
    gzip.open(os.path.join(evdir, "perf-faults-script-head.txt.gz"), "wt").write("\n".join(r.stdout.splitlines()[:300]) + "\n" + r.stderr[:300])
    if not ev_rows:
        md += ["no fault sample of pid %d parsed; perf script said `%s`; first lines: `%s`" % (pid, r.stderr[:200], " | ".join(r.stdout.splitlines()[:3])[:300]), ""]
        return
    t_first = ev_rows[0][0]
    # perf time is CLOCK_MONOTONIC seconds; the spawn time is the bench's own
    tx = [(t, a - rx["start"], ip, ec) for t, a, ip, ec in ev_rows if rx["start"] <= a < rx["end"]]
    t8 = [x for x in tx if x[1] < 8 << 20]
    instr = [x for x in t8 if x[3] & 0x10]
    data_rd = [x for x in tx if not x[3] & 0x10]
    md += ["Faults of the engine process (pid %d): %d in all, %d with an address in the r-xp mapping, %d of those in text MiB 0 to 8 (%d instruction fetches there, %d data accesses)." % (pid, len(ev_rows), len(tx), len(t8), len(instr), len([x for x in t8 if not x[3] & 0x10])),
           "Timing, seconds on the monotonic clock relative to the bench starting the daemon (t=0, perf's clock set to CLOCK_MONOTONIC): first engine fault %.3f, first text fault %.3f, last text fault in MiB 0 to 8 %.3f, boot (connect and first proxied request) returned at %.3f." % (
               t_first - t_spawn, tx[0][0] - t_spawn, ((t8[-1][0] - t_spawn) if t8 else 0), t_ready), ""]
    ev["faults"] = {"pid": pid, "all": len(ev_rows), "text": len(tx), "text_0_8": len(t8), "instr_0_8": len(instr)}
    asc = sum(1 for a, b in zip(instr, instr[1:]) if b[1] > a[1])
    md += ["Instruction fetches in MiB 0 to 8, in time order: %d of %d consecutive pairs ascend in address (%.0f %%); distinct 64 KiB blocks touched: %d of 128." % (asc, max(len(instr) - 1, 1), 100.0 * asc / max(len(instr) - 1, 1), len({x[1] >> 16 for x in instr})), ""]
    ips = {}
    for t, a, ip, ec in data_rd:
        k = sym_at(ip - base)
        ips[k] = ips.get(k, 0) + 1
    md += ["Data accesses to the text (error_code bit 4 clear), top instruction pointers by symbol:", ""] + ["- %s: %d" % (k, n) for k, n in sorted(ips.items(), key=lambda kv: -kv[1])[:12]] + [""]
    def listing(rows_):
        return ["| %.1f | %d KiB | %s | %s |" % ((t - t_spawn) * 1000, a // 1024, sym_at(a + off), sym_at(ip - base)) for t, a, ip, ec in rows_]
    step = max(len(instr) // 30, 1)
    md += ["First 30 instruction fetches in MiB 0 to 8 (time in ms on the same clock as above, offset in the mapping, symbol at the address, symbol at the faulting ip):", "", "| ms | Offset | Address symbol | IP symbol |", "|---|---|---|---|"] + listing(instr[:30]) + [""]
    md += ["A sample of 30 more, evenly spread over the list:", "", "| ms | Offset | Address symbol | IP symbol |", "|---|---|---|---|"] + listing(instr[30::step][:30]) + [""]
    md.append("(ms are relative to the bench starting the daemon; the raw per-pid script output is in the artifact.)")


def ev_foliotrace_section(args, links, p_sink, evdir, md, ev):
    import gzip
    md += ["## Who puts the engine's text into the page cache (one cold start, kernel call chains)", ""]
    perf, why = find_perf()
    eng = args.evidence_engine
    if not perf or not eng:
        md += ["not run: %s" % (why if not perf else "no symbolized engine"), ""]
        return
    subprocess.run(["sysctl", "-w", "kernel.perf_event_paranoid=-1", "kernel.kptr_restrict=0"], capture_output=True)
    listing = subprocess.run([perf, "list", "tracepoint"], capture_output=True, text=True).stdout
    want_ev = ["filemap:mm_filemap_add_to_page_cache", "filemap:mm_filemap_map_pages", "filemap:mm_filemap_fault"] + ["syscalls:sys_enter_" + n for n in ("madvise", "mlock", "mlock2", "mlockall", "readahead", "fadvise64", "mmap", "mremap", "prctl")]
    events = [e for e in want_ev if e in listing]
    md += ["Kernel `%s`. Events recorded (system-wide, `-g`): %s. Not offered by this kernel: %s." % (os.uname().release, ", ".join(events), ", ".join(e for e in want_ev if e not in events) or "none"), ""]
    ino = os.stat(eng).st_ino
    data = os.path.join(evdir, "perf-folio.data")
    drop_caches()
    cmd = [perf, "record", "-a", "-g", "-m", "64M", "-o", data]
    for e in events:
        cmd += ["-e", e]
    pr = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=open(data + ".err", "wb"), stdin=subprocess.DEVNULL)
    time.sleep(3)
    c = ev_boot(args, "candidate", "reality", links["reality"], p_sink, "folio", engine=eng)
    time.sleep(3)
    pid = engine_pid(c["cg"])
    rxoff = None
    for l in open("/proc/%d/maps" % pid):
        p = l.split()
        if len(p) >= 6 and p[1] == "r-xp" and p[5].endswith("/" + os.path.basename(eng)):
            rxoff = int(p[2], 16)
    ev_drop(c)
    ev_stop(pr)
    r = subprocess.run([perf, "script", "-i", data, "-F", "comm,pid,time,event,trace,ip,sym"], capture_output=True, text=True, timeout=900)
    gzip.open(os.path.join(evdir, "perf-folio-script.txt.gz"), "wt").write(r.stdout)
    recs, cur = [], None
    for l in r.stdout.splitlines():
        if not l.strip():
            continue
        if l[0] == "\t":
            if cur is not None:
                p = l.split(None, 1)
                if len(p) == 2:
                    cur["frames"].append(re.sub(r"\+0x[0-9a-f]+(\s.*)?$", "", p[1].strip()))
        else:
            m = re.match(r"^\s*(\S.*?)\s+(\d+)\s+([0-9.]+):\s+(\S+?):\s*(.*)$", l)
            cur = {"comm": m.group(1), "pid": int(m.group(2)), "t": float(m.group(3)), "ev": m.group(4), "rest": m.group(5), "frames": []} if m else None
            if cur:
                recs.append(cur)
    inode_hex = "%x" % ino
    mine = [x for x in recs if re.search(r"\bino[ =]%s\b" % inode_hex, x["rest"]) or re.search(r"\bino[ =]%d\b" % ino, x["rest"])]
    adds = [x for x in mine if x["ev"].endswith("add_to_page_cache")]
    for x in adds:
        m = re.search(r"ofs=(\d+)", x["rest"]); o = re.search(r"order=(\d+)", x["rest"])
        x["ofs"], x["order"] = (int(m.group(1)) if m else None), (int(o.group(1)) if o else None)
    lo = (rxoff or 0)
    inr = [x for x in adds if x["ofs"] is not None and lo <= x["ofs"] < lo + (8 << 20)]
    md += ["Engine file inode %s, r-xp mapping at file offset %d. Events seen for the inode: %s." % (inode_hex, lo, ", ".join("%s %d" % (e, len([x for x in mine if x["ev"] == e])) for e in sorted({x["ev"] for x in mine})) or "none"), "",
           "Page-cache additions for the engine file: %d in all, %d covering text MiB 0 to 8 (file offsets %d to %d)." % (len(adds), len(inr), lo, lo + (8 << 20)), "",
           "| Who (comm, pid) | Additions in text MiB 0 to 8 | Orders (order: count) | File offset range KiB |", "|---|---|---|---|"]
    by = {}
    for x in inr:
        by.setdefault((x["comm"], x["pid"]), []).append(x)
    for (cm, pd), xs in sorted(by.items(), key=lambda kv: -len(kv[1])):
        oh = {}
        for x in xs:
            oh[x["order"]] = oh.get(x["order"], 0) + 1
        md.append("| %s %d | %d | %s | %d to %d |" % (cm, pd, len(xs), ", ".join("%s: %d" % kv for kv in sorted(oh.items(), key=lambda kv: (kv[0] is None, kv[0]))), min(x["ofs"] for x in xs) // 1024, max(x["ofs"] for x in xs) // 1024))
    md.append("")
    ch = {}
    for x in inr:
        k = " <- ".join(x["frames"][:8])
        ch[k] = ch.get(k, 0) + 1
    md += ["Top two kernel call chains of those additions (innermost first):", ""] + ["- %d x %s" % (n, k) for k, n in sorted(ch.items(), key=lambda kv: -kv[1])[:2]] + [""]
    oh_all = {}
    for x in adds:
        oh_all[x["order"]] = oh_all.get(x["order"], 0) + 1
    md += ["Orders of all additions for the engine file (order: count): %s. Index ranges of the first 12 additions (offset KiB, order, by whom): %s" % (", ".join("%s: %d" % kv for kv in sorted(oh_all.items(), key=lambda kv: (kv[0] is None, kv[0]))),
           "; ".join("%d/o%s/%s" % (x["ofs"] // 1024, x["order"], x["comm"]) for x in adds[:12] if x["ofs"] is not None)), ""]
    mp = [x for x in mine if "map_pages" in x["ev"] or x["ev"].endswith("mm_filemap_fault")]
    if mp:
        md += ["Map and fault events for the inode (%d): first 8:" % len(mp), ""] + ["- %s %d %s: %s" % (x["comm"], x["pid"], x["ev"], x["rest"][:120]) for x in mp[:8]] + [""]
        ch2 = {}
        for x in mp:
            k = " <- ".join(x["frames"][:8])
            ch2[k] = ch2.get(k, 0) + 1
        md += ["Top call chains of the map events:", ""] + ["- %d x %s" % (n, k) for k, n in sorted(ch2.items(), key=lambda kv: -kv[1])[:2]] + [""]
    sc = [x for x in recs if x["ev"].startswith("syscalls:sys_enter_") and x["pid"] == pid]
    cnt = {}
    for x in sc:
        cnt[x["ev"][19:]] = cnt.get(x["ev"][19:], 0) + 1
    md += ["Syscalls of the engine pid %d (counts): %s." % (pid, ", ".join("%s %d" % kv for kv in sorted(cnt.items())) or "none"), ""]
    for x in sc:
        n = x["ev"][19:]
        if n in ("madvise", "mlock", "mlock2", "mlockall", "readahead", "fadvise64", "mremap", "prctl") or (n == "mmap" and re.search(r"len: 0x([0-9a-f]{6,})", x["rest"])):
            md.append("- %s: %s" % (n, x["rest"][:150]))
    md.append("")
    ev["folio"] = {"adds": len(adds), "in_text_0_8": len(inr)}


def evidence(args, links, servers, p_sink, hy_cmd):
    evdir = args.evidence_dir
    os.makedirs(evdir, exist_ok=True)
    clients = args.clients
    md = ["# Evidence: where the client spends time", "",
          "Separate passes after the timed ones; the timed tables are not changed by them. strace slows a client down a lot, so only counts and sizes are read from the strace passes, never rates. "
          "Transfers are %d MiB on one stream (the paced XHTTP upload: %d s)." % (EV_SIZE_BYTES >> 20, EV_PACED_SECONDS), ""]
    ev = {}
    parts = set(os.environ.get("EVIDENCE_PARTS", "all").split(","))
    want = lambda p: "all" in parts or p in parts
    # 1. system calls
    plan = (("reality", "U"), ("reality", "D"), ("xhttp", "D"), ("xhttp", "U"), ("hysteria2", "D"), ("hysteria2", "U"))
    lines_used = set(args.lines.split(","))
    md += ["## System calls per phase", ""]
    per = {}
    for line in ("reality", "xhttp", "hysteria2"):
        if line not in lines_used or not want("syscalls"):
            continue
        for client in clients:
            try:
                c = ev_boot(args, client, line, links[line], p_sink, "sys-%s-%s" % (client, line))
            except Exception as e:
                log("evidence: %s on %s: %s" % (client, line, e))
                per.setdefault((line, "err"), {})[client] = str(e)
                continue
            try:
                for ln, kind in plan:
                    if ln != line:
                        continue
                    key = (line, kind)
                    log("evidence: syscalls %s %s %s" % (client, line, kind))
                    per.setdefault(key, {})[client] = ev_phase(args, client, line, kind, c, p_sink, evdir, "%s-%s-%s" % (client, line, kind))
            except Exception as e:
                log("evidence: syscalls %s on %s failed: %s" % (client, line, e))
            finally:
                ev_drop(c)
    for ln, kind in plan:
        got = per.get((ln, kind), {})
        have = [c for c in clients if c in got]
        if have:
            title = "%s %s%s" % (ln, "upload" if kind == "U" else "download", " (paced by the transport, %d s)" % EV_PACED_SECONDS if (ln == "xhttp" and kind == "U") else "")
            md += render_phase(title, got, have)
    ev["syscalls"] = {"%s-%s" % k: v for k, v in per.items() if k[1] != "err"}
    # 2. idle wakeups by thread
    md += ["## Idle wakeups by thread", "",
           "Voluntary context switches per second over the idle wait, per thread (only threads above 0.2 per second), then 5 s of `strace -f -tt`: the calls that returned, how often, with their timeout argument.", ""]
    for line in [l for l in ("reality", "xhttp") if l in lines_used and want("idle")]:
        for client in clients:
            try:
                r = ev_idle(args, client, line, links[line], p_sink, evdir)
            except Exception as e:
                md += ["### %s on %s: failed: %s" % (client, line, e), ""]
                continue
            ev.setdefault("idle", {})["%s-%s" % (client, line)] = r
            md += ["### %s, %s" % (client, line), "", "| Thread | tid | wakeups per second |", "|---|---|---|"]
            for t in sorted(r["threads"], key=lambda t: -t["wakeups_per_s"]):
                if t["wakeups_per_s"] >= 0.2:
                    md.append("| %s / %s | %d | %.1f |" % (t["process"], t["thread"], t["tid"], t["wakeups_per_s"]))
            md += ["", "| Thread | Syscall | Timeout or argument | Calls in 5 s |", "|---|---|---|---|"]
            for thr, name, sig, n in sorted(r["signatures"], key=lambda x: -x[3])[:30]:
                md.append("| %s | %s | %s | %d |" % (thr, name, sig or "-", n))
            md.append("")
    # 3. CPU profile
    md += ["## CPU profile of the candidate's engine", ""]
    cand = "candidate" if "candidate" in args.dirs else None
    if cand and args.evidence_engine and want("perf"):
        perf, why = find_perf()
        if not perf:
            md += ["perf could not be run: %s" % why, ""]
        else:
            subprocess.run(["sysctl", "-w", "kernel.perf_event_paranoid=-1", "kernel.kptr_restrict=0"], capture_output=True)
            md += ["perf: %s. `perf record -e cpu-clock -F 999 -p <the client's processes>`, `perf report --no-children`; the engine is the candidate's with its symbols." % why, ""]
            for line, kind, name in (("reality", "U", "reality upload, 1 stream"), ("xhttp", "D", "xhttp download, 1 stream"),
                                     ("xhttp", "U", "xhttp upload, paced, %d s" % EV_PACED_SECONDS), ("reality", "D", "reality download, 1 stream (control)")):
                try:
                    c = ev_boot(args, cand, line, links[line], p_sink, "perf-%s-%s" % (line, kind), engine=args.evidence_engine)
                    try:
                        r = ev_perf(args, perf, line, kind, c, p_sink, evdir, "%s-%s" % (line, kind))
                    finally:
                        ev_drop(c)
                except Exception as e:
                    md += ["### %s: failed: %s" % (name, e), ""]
                    continue
                ev.setdefault("perf", {})[name] = r
                md += ["### " + name, "", "Samples by shared object:", "", "```"] + r["dso"] + ["```", "", "Top symbols by self time:", "", "```"] + r["symbols"] + ["```", ""]
                if r["symbols_err"]:
                    md += ["perf said: `%s`" % r["symbols_err"].replace("\n", " "), ""]
    else:
        md += ["not run: no candidate with a symbolized engine in this run", ""]
    if want("start"):
        try:
            ev_start_section(args, links, p_sink, evdir, md, ev)
        except Exception as e:
            md += ["The start section failed: %s" % e, ""]
    if want("hy2") and "hysteria2" in lines_used:
        try:
            ev_hy2_limit(args, links, p_sink, servers, evdir, md, ev)
        except Exception as e:
            md += ["The Hysteria2 limit section failed: %s" % e, ""]
    if want("mem"):
        try:
            ev_memory_section(args, links, p_sink, evdir, md, ev)
        except Exception as e:
            md += ["The memory section failed: %s" % e, ""]
    if want("madvise"):
        try:
            ev_madvise_section(args, links, p_sink, evdir, md, ev)
        except Exception as e:
            md += ["The madvise section failed: %s" % e, ""]
    if want("coldwin"):
        try:
            ev_filecache_section(args, links, p_sink, evdir, md, ev, clients=("candidate",), title="Cold start (a) of the candidate: file-backed memory and text density", windows=True, cases=("a",))
        except Exception as e:
            md += ["The coldwin section failed: %s" % e, ""]
    for part, fn in (("placement", ev_placement_section), ("thp", ev_thp_section), ("faults", ev_faults_section), ("foliotrace", ev_foliotrace_section)):
        if want(part):
            try:
                fn(args, links, p_sink, evdir, md, ev)
            except Exception as e:
                md += ["The %s section failed: %s" % (part, e), ""]
    for part, fn in (("regime", ev_regime_section), ("equalrate", ev_equalrate_section)):
        if want(part):
            try:
                fn(args, links, p_sink, servers, evdir, md, ev)
            except Exception as e:
                md += ["The %s section failed: %s" % (part, e), ""]
    for part, fn in (("filecache", ev_filecache_section), ("pagemap", ev_pagemap_section), ("allocsize", ev_allocsize_section)):
        if want(part):
            try:
                fn(args, links, p_sink, evdir, md, ev)
            except Exception as e:
                md += ["The %s section failed: %s" % (part, e), ""]
    if want("allocpf") and not want("alloc"):
        try:
            md += ["## Allocation: page faults only", ""]
            ev_alloc_faults(args, links, p_sink, evdir, md, ev)
        except Exception as e:
            md += ["The page-fault profile failed: %s" % e, ""]
    if want("alloc"):
        try:
            ev_alloc_section(args, links, p_sink, evdir, md, ev)
        except Exception as e:
            md += ["The allocation section failed: %s" % e, ""]
    # C. Hysteria2 buffers
    if "hysteria2" in lines_used and want("buffers"):
        md += ["## Hysteria2 UDP socket buffers (setsockopt seen by strace)", ""]
        try:
            res, srv_log = ev_hy2_buffers(args, links, p_sink, evdir, hy_cmd, servers)
            md += ["server: %s" % ("; ".join(sorted(set(buf_lines(srv_log)))) or "no SO_RCVBUF or SO_SNDBUF call seen")]
            for client, path in res.items():
                md.append("")
                md.append("%s client: %s" % (client, "; ".join(sorted(set(buf_lines(path)))) if isinstance(path, str) and buf_lines(path) else ("no SO_RCVBUF or SO_SNDBUF call seen" if isinstance(path, str) else path.get("error"))))
            md.append("")
        except Exception as e:
            md += ["failed: %s" % e, ""]
    open(os.path.join(evdir, "..", "bench-evidence.md"), "w").write("\n".join(md))
    try:
        json.dump(ev, open(os.path.join(evdir, "evidence.json"), "w"), indent=1, default=str)
    except (TypeError, ValueError) as e:
        log("evidence.json not written: %s" % e)



def main():
    p = argparse.ArgumentParser()
    sub = p.add_subparsers(dest="cmd", required=True)
    inv = sub.add_parser("inventory")
    inv.add_argument("dirs", nargs="+")
    sv = sub.add_parser("serve")
    sv.add_argument("port", type=int)
    r = sub.add_parser("run")
    r.add_argument("--work", required=True)
    r.add_argument("--logs", required=True)
    r.add_argument("--out", required=True)
    r.add_argument("--old", required=True)
    r.add_argument("--new", required=True)
    r.add_argument("--candidate", default="", help="the directory of a client built from a branch")
    r.add_argument("--candidate-engine", default="", help="the same engine with its symbols, for the profile")
    r.add_argument("--clients", default="old,new,candidate")
    r.add_argument("--stock-dir", default="", help="a directory with one subdirectory per stock engine (engine binary inside)")
    r.add_argument("--private", type=int, default=0, help="1: no figure is written to the log")
    r.add_argument("--size-bytes", type=int, default=0, help="bytes per single-stream phase (default: --gib)")
    r.add_argument("--phases", default="down1,up1,down8,up8")
    r.add_argument("--evidence", type=int, default=0)
    r.add_argument("--evidence-dir", default="")
    r.add_argument("--xray", required=True)
    r.add_argument("--hysteria", required=True)
    r.add_argument("--repeats", type=int, default=5)
    r.add_argument("--idle", type=float, default=20)
    r.add_argument("--gib", type=float, default=1.0)
    r.add_argument("--streams", type=int, default=8)
    r.add_argument("--phase-timeout", type=float, default=150)
    r.add_argument("--paced-timeout", type=float, default=20, help="time box of an upload the transport paces (xhttp)")
    r.add_argument("--start-timeout", type=float, default=90)
    r.add_argument("--lines", default="reality,hysteria2,xhttp")
    r.add_argument("--client-cpus", default="auto")
    r.add_argument("--server-cpus-a", default="auto", help="the Xray server")
    r.add_argument("--server-cpus-b", default="auto", help="the Hysteria server")
    r.add_argument("--gen-cpus", default="auto", help="load generator and payload server")
    a = p.parse_args()
    if a.cmd == "inventory":
        print(json.dumps(inventory(a.dirs), indent=1))
        return 0
    if a.cmd == "serve":
        serve(a.port)
        return 0
    a.dirs = {"old": a.old, "new": a.new}
    if a.candidate:
        a.dirs["candidate"] = a.candidate
    a.phases = a.phases.split(",")
    global PRIVATE
    PRIVATE = bool(a.private)
    if a.stock_dir:
        for name in STOCK_NAMES:
            if os.path.isfile(os.path.join(a.stock_dir, name, "engine")):
                a.dirs[name] = os.path.join(a.stock_dir, name)
    return main_run(a)


sys.exit(main())
