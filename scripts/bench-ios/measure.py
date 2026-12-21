"""One run of the iOS benchmark: a core in its own process, driven from outside.

  measure.py --core rust|go --line <line> --kind <kind> --repeat <n>
             --socks-port <port> --out <results.jsonl> -- <host command...>

The host command is rust-host (scripts/bench-ios/rust-host) or gohost
(scripts/bench-ios/go-host): a process that starts one core with a SOCKS
inbound on 127.0.0.1:<socks-port> (the login ios-tun-user / ios-tun-password),
prints `ready <...>`, and answers `stats` and `quit` on its standard input.

This program is the client. It reads the host's memory and CPU from outside,
with proc_pid_rusage (libproc): `ri_phys_footprint` is the same ledger value
as `phys_footprint` of TASK_VM_INFO, which the extension's limit is enforced
against, and `ri_lifetime_max_phys_footprint` is the kernel's peak of it
(`ledger_phys_footprint_peak` of the same call). The transfers run here, so the
client's buffers are not in the host's footprint. Every number comes from the
same code for both cores.

Kinds (phases, in order, in one process):
  idle   20 s at rest after the start
  down   one stream, BENCH_DOWN_MIB (512) MiB from the page
  up     one stream, BENCH_UP_MIB (512) MiB to the page
  pdown  BENCH_STREAMS (8) streams of BENCH_PAR_MIB (64) MiB each, down
  pup    the same, up
  seq    idle, down, up, pdown, pup in one process

A phase is measured as: the host's footprint sampled every 20 ms (the highest
is `footprint_peak_sampled`), its footprint at the end of the phase and
BENCH_SETTLE_S (2) s after it, the kernel's lifetime peak at the end of the
phase, the host's user and system CPU seconds over the phase, and the bytes
moved over the wall time. One JSON object per run is appended to --out.
"""

import argparse
import ctypes
import json
import os
import queue
import socket
import struct
import subprocess
import sys
import threading
import time

USER = b"ios-tun-user"
PASSWORD = b"ios-tun-password"
PAGE_ADDRESS = "203.0.113.10"
CHUNK = 1 << 20
MIB = 1 << 20


def env_int(name, default):
    return int(os.environ.get(name, default))


DOWN_MIB = env_int("BENCH_DOWN_MIB", 512)
UP_MIB = env_int("BENCH_UP_MIB", 512)
STREAMS = env_int("BENCH_STREAMS", 8)
PAR_MIB = env_int("BENCH_PAR_MIB", 64)
IDLE_S = env_int("BENCH_IDLE_S", 20)
SETTLE_S = env_int("BENCH_SETTLE_S", 2)
PHASE_TIMEOUT = env_int("BENCH_PHASE_TIMEOUT_S", 900)

KINDS = {
    "idle": ["idle"],
    "down": ["down"],
    "up": ["up"],
    "pdown": ["pdown"],
    "pup": ["pup"],
    "seq": ["idle", "down", "up", "pdown", "pup"],
    "seq20": ["idle", "down", "up", "pdown", "pup", "pup20"],
    # a start and a stop, nothing else: the start-time readings
    "start": [],
    # 8 x 64 MiB up, over and over for EVIDENCE_S s, with `sample` and the
    # per-thread CPU of the host: the evidence for a cell that is behind
    "pupx": ["pupx"],
}
EVIDENCE_S = env_int("BENCH_EVIDENCE_S", 8)


# ---------------------------------------------------------------- libproc

class RusageV4(ctypes.Structure):
    _fields_ = [("ri_uuid", ctypes.c_uint8 * 16)] + [
        (name, ctypes.c_uint64)
        for name in (
            "ri_user_time ri_system_time ri_pkg_idle_wkups ri_interrupt_wkups ri_pageins ri_wired_size "
            "ri_resident_size ri_phys_footprint ri_proc_start_abstime ri_proc_exit_abstime "
            "ri_child_user_time ri_child_system_time ri_child_pkg_idle_wkups ri_child_interrupt_wkups "
            "ri_child_pageins ri_child_elapsed_abstime ri_diskio_bytesread ri_diskio_byteswritten "
            "ri_cpu_time_qos_default ri_cpu_time_qos_maintenance ri_cpu_time_qos_background "
            "ri_cpu_time_qos_utility ri_cpu_time_qos_legacy ri_cpu_time_qos_user_initiated "
            "ri_cpu_time_qos_user_interactive ri_billed_system_time ri_serviced_system_time "
            "ri_logical_writes ri_lifetime_max_phys_footprint ri_instructions ri_cycles ri_billed_energy "
            "ri_serviced_energy ri_interval_max_phys_footprint ri_runnable_time"
        ).split()
    ]


class Timebase(ctypes.Structure):
    _fields_ = [("numer", ctypes.c_uint32), ("denom", ctypes.c_uint32)]


_libproc = ctypes.CDLL("/usr/lib/libproc.dylib")
_libsystem = ctypes.CDLL("/usr/lib/libSystem.B.dylib")
_base = Timebase()
_libsystem.mach_timebase_info(ctypes.byref(_base))
RUSAGE_INFO_V4 = 4


def ticks_to_s(ticks):
    return ticks * _base.numer / _base.denom / 1e9


def rusage(pid):
    info = RusageV4()
    rc = _libproc.proc_pid_rusage(pid, RUSAGE_INFO_V4, ctypes.byref(info))
    if rc != 0:
        return None
    return {
        "footprint": info.ri_phys_footprint,
        "footprint_peak": info.ri_lifetime_max_phys_footprint,
        "resident": info.ri_resident_size,
        "user_s": ticks_to_s(info.ri_user_time),
        "system_s": ticks_to_s(info.ri_system_time),
        "wk_idle": info.ri_pkg_idle_wkups,
        "wk_interrupt": info.ri_interrupt_wkups,
    }


class Sampler:
    """The host's footprint and resident size every 20 ms; the highest of each since reset()."""

    def __init__(self, pid):
        self.pid = pid
        self.lock = threading.Lock()
        self.fp_max = 0
        self.res_max = 0
        self.last = None
        self.running = True
        self.thread = threading.Thread(target=self.loop, daemon=True)
        self.thread.start()

    def loop(self):
        while self.running:
            now = rusage(self.pid)
            if now:
                with self.lock:
                    self.fp_max = max(self.fp_max, now["footprint"])
                    self.res_max = max(self.res_max, now["resident"])
                    self.last = now
            time.sleep(0.02)

    def reset(self):
        with self.lock:
            self.fp_max = 0
            self.res_max = 0

    def read(self):
        with self.lock:
            return self.fp_max, self.res_max

    def stop(self):
        self.running = False
        self.thread.join()


# ---------------------------------------------------------------- the client

def socks_connect(port):
    s = socket.create_connection(("127.0.0.1", port), timeout=120)
    s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, CHUNK)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_SNDBUF, CHUNK)
    s.sendall(b"\x05\x01\x02")
    if recv_exactly(s, 2) != b"\x05\x02":
        raise OSError("the SOCKS port did not ask for the login")
    s.sendall(b"\x01" + bytes([len(USER)]) + USER + bytes([len(PASSWORD)]) + PASSWORD)
    if recv_exactly(s, 2) != b"\x01\x00":
        raise OSError("the SOCKS port refused the login")
    s.sendall(b"\x05\x01\x00\x01" + socket.inet_aton(PAGE_ADDRESS) + struct.pack(">H", 80))
    head = recv_exactly(s, 4)
    if head[1] != 0:
        raise OSError(f"SOCKS CONNECT refused, reply {head[1]}")
    atyp = head[3]
    recv_exactly(s, {1: 6, 4: 18}.get(atyp, 0) if atyp != 3 else recv_exactly(s, 1)[0] + 2)
    return s


def recv_exactly(s, n):
    data = b""
    while len(data) < n:
        more = s.recv(n - len(data))
        if not more:
            raise OSError("closed")
        data += more
    return data


def read_head(s):
    data = b""
    while b"\r\n\r\n" not in data:
        more = s.recv(65536)
        if not more:
            raise OSError("closed inside the headers")
        data += more
        if len(data) > 65536:
            raise OSError("no end of headers")
    head, _, rest = data.partition(b"\r\n\r\n")
    status = head.split(b"\r\n")[0].split(b" ")
    if len(status) < 2 or status[1] != b"200":
        first = head.split(b"\r\n")[0]
        raise OSError(f"status {first!r}")
    return rest


def download(port, nbytes):
    s = socks_connect(port)
    try:
        s.sendall(f"GET /down?n={nbytes} HTTP/1.1\r\nHost: {PAGE_ADDRESS}\r\nConnection: close\r\n\r\n".encode())
        got = len(read_head(s))
        buf = bytearray(CHUNK)
        while got < nbytes:
            k = s.recv_into(buf)
            if k == 0:
                break
            got += k
        if got != nbytes:
            raise OSError(f"download: {got} of {nbytes} bytes")
        return got
    finally:
        s.close()


def upload(port, nbytes):
    s = socks_connect(port)
    try:
        s.sendall((f"POST /up HTTP/1.1\r\nHost: {PAGE_ADDRESS}\r\nContent-Type: application/octet-stream\r\n"
                   f"Content-Length: {nbytes}\r\nConnection: close\r\n\r\n").encode())
        block = os.urandom(CHUNK)
        view = memoryview(block)
        left = nbytes
        while left > 0:
            k = min(left, CHUNK)
            s.sendall(view[:k])
            left -= k
        rest = read_head(s)
        while b"\n" not in rest:
            more = s.recv(4096)
            if not more:
                break
            rest += more
        if rest.strip() != f"ok {nbytes}".encode():
            raise OSError(f"upload: the page heard {rest.strip()!r}")
        return nbytes
    finally:
        s.close()


def run_streams(port, fn, count, nbytes):
    results = [None] * count
    errors = []

    def work(i):
        try:
            results[i] = fn(port, nbytes)
        except Exception as e:  # noqa: BLE001 - recorded in the result
            errors.append(f"{type(e).__name__}: {e}")

    threads = [threading.Thread(target=work, args=(i,), daemon=True) for i in range(count)]
    for t in threads:
        t.start()
    deadline = time.time() + PHASE_TIMEOUT
    for t in threads:
        t.join(max(0.0, deadline - time.time()))
    if any(t.is_alive() for t in threads):
        errors.append(f"timeout after {PHASE_TIMEOUT} s")
    return sum(r or 0 for r in results), errors


# ---------------------------------------------------------------- the phases

def threads_of(pid):
    """[(user s, system s)] of each thread of pid, from `ps -M` (macOS)."""
    try:
        text = subprocess.run(["ps", "-M", "-p", str(pid)], capture_output=True, text=True, timeout=10).stdout
    except Exception:  # noqa: BLE001 - evidence only
        return []
    out = []
    for line in text.splitlines()[1:]:
        f = line.split()
        if len(f) < 9:
            continue

        def secs(t):
            m, _, rest = t.partition(":")
            try:
                return int(m) * 60 + float(rest)
            except ValueError:
                return 0.0

        out.append((secs(f[7]), secs(f[6])))
    return out


VM_TOOLS = os.environ.get("BENCH_VMMAP") == "1"
VM_MID_S = float(os.environ.get("BENCH_VMMAP_MID_S", "5"))


def snap(pid, tag, a, full=False):
    """The host's regions from outside: `vmmap -summary` (and `footprint`, and for `full` the whole `vmmap`), kept as files."""
    if not (VM_TOOLS and a.evidence_dir and a.core in ("rust", "rust-phone", "go", "rust-prev", "go-prev", "rust-nocap", "rust-phone-nocap")):
        return
    base = os.path.join(a.evidence_dir, f"{{}}-{a.core}-{a.line}-{tag}.txt")
    jobs = [("vmmap", ["vmmap", "-summary", str(pid)]), ("footprint", ["footprint", str(pid)])]
    if full:
        jobs.append(("vmmapfull", ["vmmap", str(pid)]))
    for name, cmd in jobs:
        try:
            r = subprocess.run(cmd, capture_output=True, text=True, timeout=120)
            if r.returncode != 0 and name != "footprint":
                r = subprocess.run(["sudo", "-n"] + cmd, capture_output=True, text=True, timeout=120)
            with open(base.format(name), "w", encoding="utf-8") as f:
                f.write(f"$ {' '.join(cmd)} (exit {r.returncode})\n{r.stdout}\n{r.stderr}")
        except Exception as e:  # noqa: BLE001 - evidence only
            print(f"{name} did not run: {type(e).__name__}: {e}")


def phase(name, pid, sampler, port, others=None, evidence=None, args=None):
    sampler.reset()
    others = others or {}
    others_before = {k: rusage(v) for k, v in others.items() if v}
    before = rusage(pid)
    began = time.time()
    moved, errors = 0, []
    if name == "idle":
        time.sleep(IDLE_S)
    elif name == "down":
        moved, errors = run_streams(port, download, 1, DOWN_MIB * MIB)
    elif name == "up":
        moved, errors = run_streams(port, upload, 1, UP_MIB * MIB)
    elif name == "pdown":
        moved, errors = run_streams(port, download, STREAMS, PAR_MIB * MIB)
    elif name == "pup":
        if args is not None and VM_TOOLS:
            threading.Timer(VM_MID_S, snap, args=(pid, "during", args)).start()
        moved, errors = run_streams(port, upload, STREAMS, PAR_MIB * MIB)
    elif name == "pup20":
        if args is not None and VM_TOOLS:
            threading.Timer(VM_MID_S, snap, args=(pid, "during20", args)).start()
        moved, errors = run_streams(port, upload, 20, 32 * MIB)
    elif name == "pupx":
        t_before = threads_of(pid)
        sampler_proc = None
        if evidence:
            try:
                sampler_proc = subprocess.Popen(["sample", str(pid), "4", "1", "-file", evidence], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            except Exception as e:  # noqa: BLE001 - evidence only
                print(f"sample did not start: {type(e).__name__}: {e}")
        end = time.time() + EVIDENCE_S
        while time.time() < end:
            m, e = run_streams(port, upload, STREAMS, PAR_MIB * MIB)
            moved += m
            errors += e
        if sampler_proc:
            try:
                sampler_proc.wait(timeout=30)
            except subprocess.TimeoutExpired:
                sampler_proc.kill()
        t_after = threads_of(pid)
    seconds = time.time() - began
    after = rusage(pid)
    others_after = {k: rusage(v) for k, v in others.items() if v}
    peak_sampled, res_max = sampler.read()
    peak_sampled = max(peak_sampled, (before or {}).get("footprint", 0), (after or {}).get("footprint", 0))
    res_max = max(res_max, (before or {}).get("resident", 0), (after or {}).get("resident", 0))
    time.sleep(SETTLE_S)
    settled = rusage(pid)
    out = {
        "phase": name,
        "ok": not errors and (name == "idle" or moved > 0),
        "errors": errors,
        "seconds": round(seconds, 3),
        "bytes": moved,
        "footprint_start": before["footprint"] if before else None,
        "footprint_end": after["footprint"] if after else None,
        "footprint_settled": settled["footprint"] if settled else None,
        "footprint_peak_sampled": peak_sampled,
        "footprint_peak_kernel_so_far": after["footprint_peak"] if after else None,
        "resident_max_sampled": res_max,
    }
    if before and after:
        cpu = (after["user_s"] - before["user_s"]) + (after["system_s"] - before["system_s"])
        out["cpu_user_s"] = round(after["user_s"] - before["user_s"], 3)
        out["cpu_system_s"] = round(after["system_s"] - before["system_s"], 3)
        out["cpu_ms"] = round(cpu * 1000, 1)
        out["wakeups_pkg_idle"] = after["wk_idle"] - before["wk_idle"]
        out["wakeups_interrupt"] = after["wk_interrupt"] - before["wk_interrupt"]
        out["share_host"] = round(cpu / seconds, 3) if seconds > 0 else None
        for k in others_before:
            b, af = others_before[k], others_after.get(k)
            if b and af and seconds > 0:
                out["share_" + k] = round(((af["user_s"] - b["user_s"]) + (af["system_s"] - b["system_s"])) / seconds, 3)
        if name == "pupx":
            out["threads_before"] = t_before
            out["threads_after"] = t_after
        if moved:
            out["mbit_s"] = round(moved * 8 / seconds / 1e6, 1)
            out["cpu_s_per_gib"] = round(cpu / (moved / (1 << 30)), 3)
    return out


def reader(stream, lines):
    for raw in iter(stream.readline, ""):
        lines.put(raw.rstrip("\n"))
    lines.put(None)


def wait_line(lines, prefix, timeout):
    deadline = time.time() + timeout
    while True:
        try:
            line = lines.get(timeout=max(0.1, deadline - time.time()))
        except queue.Empty:
            return None
        if line is None:
            return None
        if line.startswith(prefix):
            return line
        if line.startswith("FAIL"):
            return line
        if time.time() > deadline:
            return None


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--core", required=True)
    p.add_argument("--label", default="")
    p.add_argument("--line", required=True)
    p.add_argument("--kind", required=True, choices=sorted(KINDS))
    p.add_argument("--repeat", type=int, required=True)
    p.add_argument("--socks-port", type=int, required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--xray-pid", type=int, default=0)
    p.add_argument("--page-pid", type=int, default=0)
    p.add_argument("--evidence-dir", default="")
    p.add_argument("command", nargs=argparse.REMAINDER)
    a = p.parse_args()
    command = a.command[1:] if a.command and a.command[0] == "--" else a.command

    a.core = a.label or a.core
    result = {"core": a.core, "line": a.line, "kind": a.kind, "repeat": a.repeat, "ok": False, "phases": []}
    spawned = time.time()
    host = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
    lines = queue.Queue()
    threading.Thread(target=reader, args=(host.stdout, lines), daemon=True).start()
    ready = wait_line(lines, "ready", 60)
    result["pid"] = host.pid
    if not ready or not ready.startswith("ready"):
        result["error"] = f"the host did not start: {ready}"
        host.kill()
    else:
        result["spawn_to_ready_ms"] = round((time.time() - spawned) * 1000, 1)
        parts = ready.split()
        result["engine_start_ms"] = float(parts[2] if len(parts) >= 3 else parts[1])
        result["start_timeline_ms"] = {k: float(v) for k, v in (t.split("=", 1) for t in parts[3:] if "=" in t)}
        sampler = Sampler(host.pid)
        time.sleep(0.3)
        others = {"xray": a.xray_pid, "page": a.page_pid, "generator": os.getpid()}
        snap(host.pid, "rest", a)
        evidence = os.path.join(a.evidence_dir, f"sample-{a.core}-{a.line}-{a.repeat}.txt") if a.evidence_dir else None
        try:
            for name in KINDS[a.kind]:
                result["phases"].append(phase(name, host.pid, sampler, a.socks_port, others, evidence, a))
            last = rusage(host.pid)
            result["lifetime_peak_footprint"] = last["footprint_peak"] if last else None
            result["footprint_now"] = last["footprint"] if last else None
            if a.kind in ("seq", "seq20"):
                snap(host.pid, "after", a, full=True)
            if os.environ.get("BENCH_TRIM") and a.kind == "seq":
                # After the last phase and its rest: ask the host to give memory back (the core's
                # trim, Go's FreeOSMemory), wait 1 s, read the footprint again.
                cmd = "free" if a.core == "go" else "trim"
                pre = rusage(host.pid)
                host.stdin.write(cmd + "\n")
                host.stdin.flush()
                answer = wait_line(lines, cmd, 30)
                time.sleep(1)
                post = rusage(host.pid)
                result["trim"] = {"command": cmd, "before": pre["footprint"] if pre else None, "after": post["footprint"] if post else None,
                                  "answer": json.loads(answer.split(" ", 1)[1]) if answer else None}
            host.stdin.write("stats\n")
            host.stdin.flush()
            stats = wait_line(lines, "stats", 10)
            if stats:
                result["host_stats"] = json.loads(stats.split(" ", 1)[1])
            host.stdin.write("quit\n")
            host.stdin.flush()
            final = wait_line(lines, "final", 20)
            if final:
                result["host_final"] = json.loads(final.split(" ", 1)[1])
            result["ok"] = all(ph["ok"] for ph in result["phases"])
        except Exception as e:  # noqa: BLE001 - recorded in the result
            result["error"] = f"{type(e).__name__}: {e}"
        finally:
            sampler.stop()
    try:
        host.wait(timeout=15)
    except subprocess.TimeoutExpired:
        host.kill()
    with open(a.out, "a", encoding="utf-8") as f:
        f.write(json.dumps(result) + "\n")
    state = "ok" if result["ok"] else "FAILED"
    peak = result.get("lifetime_peak_footprint")
    print(f"{state} {a.core} {a.line} {a.kind} #{a.repeat}: start {result.get('engine_start_ms')} ms, "
          f"peak {peak / MIB:.1f} MiB" if peak else f"{state} {a.core} {a.line} {a.kind} #{a.repeat}: {result.get('error')}")
    for ph in result["phases"]:
        if not ph["ok"]:
            print(f"     {ph['phase']}: {ph['errors']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
