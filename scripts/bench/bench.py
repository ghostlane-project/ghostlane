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
import signal
import socket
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
            if head.startswith(b"GET "):
                # read the whole request first: closing with unread bytes sends a reset, and a reset can eat the answer
                head = head if b"\r\n\r\n" in head else head + recv_until(c, b"\r\n\r\n")
                c.sendall(b"HTTP/1.1 204 No Content\r\nConnection: close\r\nContent-Length: 0\r\n\r\n")
                c.shutdown(socket.SHUT_WR)
                time.sleep(0.2)
                return
            line, _, rest = head.partition(b"\n")
            cmd, n = line.split()
            n = int(n)
            if cmd == b"D":
                mv = memoryview(buf)
                while n > 0:
                    k = min(n, len(buf))
                    c.sendall(mv[:k])
                    n -= k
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
            s.sendall(b"%s %d\n" % (kind.encode(), nbytes))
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
                while moved[i] < nbytes:
                    if time.time() > stop_at[0]:
                        timed_out[0] = True
                        break
                    k = min(nbytes - moved[i], len(buf))
                    s.sendall(mv[:k])
                    moved[i] += k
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
    pw = hashlib.sha256(os.urandom(16)).hexdigest()[:24]
    hy_path = os.path.join(work, "hysteria-server.yaml")
    open(hy_path, "w").write("listen: 127.0.0.1:%d\ntls:\n  cert: %s\n  key: %s\nauth:\n  type: password\n  password: %s\n"
                             % (p_hy2, cert, key, pw))
    links = {
        "reality": "vless://%s@127.0.0.1:%d?security=reality&encryption=none&pbk=%s&sid=ab12cd34&fp=chrome&sni=reality.bench.test&flow=xtls-rprx-vision&type=tcp#bench-reality" % (uuid_r, p_reality, pub),
        "xhttp": "vless://%s@127.0.0.1:%d?type=xhttp&security=reality&encryption=none&pbk=%s&sid=cd34&fp=chrome&sni=reality.bench.test&path=%%2Fdownload&host=reality.bench.test&mode=packet-up#bench-xhttp" % (uuid_x, p_xhttp, pub),
        "hysteria2": "hysteria2://%s@127.0.0.1:%d?sni=hy.example.com&insecure=1#bench-hysteria2" % (pw, p_hy2),
    }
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


def one_run(args, client, line, link, servers, p_sink, repeat):
    label = "%s-%s-r%d" % (client, line, repeat)
    binary = os.path.join(args.dirs[client], "ghostlane")
    state = os.path.join(args.work, "state-" + label)
    os.makedirs(state, mode=0o700, exist_ok=True)
    sock = os.path.join(state, "ghostlane.sock")
    cg = Cg("client-" + label)
    res = {"client": client, "line": line, "repeat": repeat, "error": None}
    probe_url = "http://%s:%d/generate_204" % (TARGET_IP, p_sink)
    env = {"PATH": os.environ.get("PATH", ""), "HOME": state}
    t_daemon = time.time()
    daemon = spawn([binary, "run", "--state-dir", state, "--socket", sock, "--probe-url", probe_url], cg, args.client_cpus,
                   os.path.join(args.logs, "client-%s.log" % label), env=env)
    try:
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
        proxy_port = 1080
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
        res["idle_threads"] = [{"process": k[0], "thread": k[1], "wakeups_per_s": round(v[2] / idle_wall, 2)}
                               for k, v in sorted(thread_diff(tt_idle, thread_table(cg)).items(), key=lambda kv: -kv[1][2])[:12] if v[2] > 0]

        # loads
        sampler = Sampler(cg)
        sampler.start()
        res["phases"] = {}
        srv_cg = servers[{"hysteria2": "hysteria", "reality": "xray", "xhttp": "xray"}[line]]
        sink_cg = servers["sink"]
        for name, kind, streams, per in (("down1", "D", 1, args.gib * GIB), ("up1", "U", 1, args.gib * GIB),
                                         ("down8", "D", args.streams, args.gib * GIB // args.streams),
                                         ("up8", "U", args.streams, args.gib * GIB // args.streams)):
            if name not in args.phases:
                continue
            per = int(per)
            tt0 = thread_table(cg)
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
            ph["threads"] = thread_rows(thread_diff(tt0, thread_table(cg)))
            res["phases"][name] = ph
            log("%s %s: %.0f Mbit/s, client cpu %.1f s (%s%% of its core), server %s%%, payload %s%%, generator %s%%%s"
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
            rc, out = cli(binary, sock, state, "disconnect", timeout=15)
        except Exception:
            pass
        try:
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
    args.clients = [c for c in args.clients.split(",") if c in args.dirs]
    meta = {"layout": {"client": args.client_cpus, "servers": args.server_cpus_a, "gen": args.gen_cpus, "reason": reason},
            "clients": args.clients,
            "versions": {c: versions(os.path.join(args.dirs[c], "ghostlane")) for c in args.clients}}
    for c, v in meta["versions"].items():
        log("%s: %s" % (c, v.replace("\n", " | ")))
    results = []
    lines = args.lines.split(",")
    for r in range(args.repeats):
        k = r % len(args.clients)  # the order rotates between repeats (two clients: old, new / new, old)
        order = args.clients[k:] + args.clients[:k]
        if len(args.clients) == 2 and r % 2:
            order = args.clients[::-1]
        for line in lines:
            for client in order:
                log("repeat %d: %s on %s" % (r, client, line))
                results.append(one_run(args, client, line, links[line], servers, p_sink, r))
                json.dump({"meta": meta, "runs": results}, open(args.out, "w"), indent=1)
    for cg in servers.values():
        cg.remove()
    json.dump({"meta": meta, "runs": results}, open(args.out, "w"), indent=1)
    bad = [r for r in results if r["error"]]
    log("%d runs, %d failed" % (len(results), len(bad)))
    return 0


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
    return main_run(a)


sys.exit(main())
