#!/usr/bin/env python3
"""Where a load's time goes: per engine and size of its writes, how fast it is, how long it and the server work, and how
large the calls of both are.

  probe.py --engines <dir> --ghostlane <ghostlane-engine> [--lab <ghostlane-engine>] --lines a,b [--rounds 3]
"""
import argparse
import json
import os
import re
import resource
import statistics
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lines as speed_lines  # noqa: E402
import speed  # noqa: E402

CALLS = ("write", "writev", "sendto", "sendmsg", "sendmmsg", "read", "readv", "recvfrom", "recvmsg", "recvmmsg", "splice", "epoll_wait",
         "epoll_pwait", "futex", "getrandom", "nanosleep")
# what the lab's engine is told, by the direction and by the line
# (BUFFER is the relay's own, in KiB; RMEM and WMEM are the most the kernel lets a socket's queues grow to, everybody's)
KNOBS = {
    "U": ["", "GL_AES=ring", "GL_AES=awslc"],
    "D": ["", "GL_ARRIVAL=0", "GL_AES=ring", "GL_AES=awslc"],
    # eight downloads with a small page beside them
    "M": ["", "GL_TURN=0", "GL_TURN=256", "GL_TURN=128", "GL_TURN=64"],
}
MORE = {
    ("reality", "M"): ["GL_KTURN=0", "GL_KTURN=128", "GL_KTURN=256", "GL_KTURN=1024", "GL_KTURN=2048", "GL_ARRIVAL=0"],
    ("grpc", "M"): ["GL_DTURN=512", "GL_DTURN=128", "GL_DTURN=128 GL_TURN=128", "GL_DTURN=256 GL_TURN=256"],
    ("xhttp", "M"): ["GL_DTURN=512", "GL_DTURN=128", "GL_DTURN=128 GL_TURN=128", "GL_DTURN=256 GL_TURN=256"],
}


def cpu(group):
    with open(group.path + "/cpu.stat") as f:
        return {k: int(v) / 1e6 for k, v in (row.split() for row in f) if k in ("usage_usec", "user_usec", "system_usec")}


def traced(client, server, seconds):
    """Every call of the two groups for `seconds`: how many and how many bytes each."""
    points = ",".join("tracepoint:syscalls:sys_exit_" + c for c in CALLS)
    where = 'cgroup == cgroupid("%s") || cgroup == cgroupid("%s")' % (client.path, server.path)
    who = 'cgroup == cgroupid("%s")' % client.path
    program = '%s /%s/ { @n[%s ? "c" : "s", probe] = count(); @b[%s ? "c" : "s", probe] = sum(args->ret > 0 ? (uint64)args->ret : 0); }' % (
        points, where, who, who)
    r = subprocess.run(["bpftrace", "-e", program + " interval:s:%d { exit(); }" % seconds], capture_output=True, text=True, timeout=60)
    found = {}
    for kind, side, call, value in re.findall(r"@(n|b)\[(\w), tracepoint:syscalls:sys_exit_(\w+)\]: (\d+)", r.stdout):
        found.setdefault((side, call), {})[kind] = int(value)
    if not found:
        print(r.stdout[-500:], r.stderr[-1500:])
    return found


def by_function(group, seconds):
    """What share of the group's processor time each function takes."""
    data = "/tmp/probe-perf.data"
    subprocess.run(["perf", "record", "-q", "-F", "2999", "-e", "cpu-clock", "-p", ",".join(str(pid) for pid in group.pids()), "-o", data,
                    "--", "sleep", str(seconds)], check=True, capture_output=True)
    r = subprocess.run(["perf", "report", "-i", data, "--stdio", "--no-children", "-g", "none", "--sort", "symbol", "--percent-limit", "0.2"],
                       capture_output=True, text=True)
    return {" ".join(row.split()[1:]): float(row.split()[0].rstrip("%")) / 100 for row in r.stdout.splitlines() if re.match(r"\s+[\d.]+%", row)}


def compare(title, shares, cost):
    """A table of seconds per GB, by function and variant, the widest differences first."""
    names = sorted({f for v in shares.values() for f in v}, key=lambda f: -max(shares[v].get(f, 0) * cost[v] for v in shares))[:60]
    print("\n--- %s, ms a GB by function" % title)
    for number, variant in enumerate(shares):
        print("   (%d) %s, %.0f in all" % (number, " ".join(variant), cost[variant] * 1000))
    print("   " + " ".join("%6s" % ("(%d)" % n) for n in range(len(shares))))
    for f in names:
        print("   " + " ".join("%6.0f" % (shares[v].get(f, 0) * cost[v] * 1000) for v in shares) + "  " + f[:140])


def queues(told):
    """Sets the kernel's limits for one variant; returns what puts them back."""
    was = {}
    for word in told.split():
        name, _, value = word.partition("=")
        if name in ("RMEM", "WMEM"):
            key = "net.ipv4.tcp_" + name.lower()
            was[key] = subprocess.run(["sysctl", "-n", key], check=True, capture_output=True, text=True).stdout.split()
            subprocess.run(["sysctl", "-qw", "%s=%s %s %s" % (key, was[key][0], was[key][1], value)], check=True)
    return was


def with_buffer(path, kib):
    """The relay's buffer, as a server's owner sets it in the policy."""
    with open(path) as f:
        session = json.load(f)
    core = session if "outbounds" in session else next(v for v in session.values() if isinstance(v, dict) and "outbounds" in v)
    core.setdefault("policy", {}).setdefault("levels", {}).setdefault("0", {})["bufferSize"] = kib
    with open(path, "w") as f:
        json.dump(session, f)


def one(line, order, command, port, engine_cpu, log, server, trace, quota, profile, page_port, page_cpus):
    group, _, _ = speed.started(command, port, engine_cpu, log)
    try:
        if quota:
            with open(group.path + "/cpu.max", "w") as f:
                f.write("%d 20000" % (200 * quota))
        tls = speed_lines.inside_tls(line)
        load = speed.Load(port, "D" if order == "M" else order, 8 if order == "M" else 1, tls)
        time.sleep(0.7)
        reader = order == "M" and subprocess.Popen(
            ["taskset", "-c", page_cpus, sys.executable, "-I", speed.__file__, "pages", str(speed.Way.socks), str(page_port), "4"] + ["--tls"] * tls,
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        t0, m0, c0, s0 = time.monotonic(), sum(load.moved), cpu(group), cpu(server)
        time.sleep(4 if reader else 3)
        t1, m1, c1, s1 = time.monotonic(), sum(load.moved), cpu(group), cpu(server)
        page = 0.0
        if reader:
            said, wrong = reader.communicate(timeout=60)
            if reader.returncode:
                raise RuntimeError("the page: " + wrong[-300:])
            page = float(said)
        calls = traced(group, server, 2) if trace else {}
        shares = (by_function(server, 3), by_function(group, 5)) if trace and profile else {}
        load.stop()
        took, moved = t1 - t0, max((m1 - m0) / 1e9, 1e-9)
        return dict({"page": page, "gbit": moved * 8 / took, "busy": (c1["usage_usec"] - c0["usage_usec"]) / took, "server_busy": (s1["usage_usec"] - s0["usage_usec"]) / took},
                    **{"c_" + k[:4]: (c1[k] - c0[k]) / moved for k in c0}, **{"s_" + k[:4]: (s1[k] - s0[k]) / moved for k in s0}), calls, shares
    finally:
        group.end()


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--engines", required=True)
    p.add_argument("--ghostlane", required=True)
    p.add_argument("--lab", required=True)
    p.add_argument("--lines", required=True)
    p.add_argument("--rounds", type=int, default=3)
    p.add_argument("--orders", default="U")
    p.add_argument("--quota", type=int, default=0, help="per cent of its processor the engine may use")
    p.add_argument("--profile", action="store_true", help="the server's time by function")
    p.add_argument("--work", default="probe-work")
    args = p.parse_args()
    speed.fit()
    engine_cpu, load_cpu, server_cpus = speed.layout()
    os.sched_setaffinity(0, {int(load_cpu)})
    subprocess.run(["ip", "address", "replace", speed.PAYLOAD_IP + "/32", "dev", "lo"], check=True)
    for name, fit_for in speed.SYSTEM.items():
        now = int(subprocess.run(["sysctl", "-n", name], check=True, capture_output=True, text=True).stdout)
        subprocess.run(["sysctl", "-qw", "%s=%d" % (name, fit_for(now))], check=True)
    _, most = resource.getrlimit(resource.RLIMIT_NOFILE)
    resource.setrlimit(resource.RLIMIT_NOFILE, (min(most, 65536), most))
    folder = os.path.abspath(args.work)
    os.makedirs(folder, exist_ok=True)
    engines = os.path.abspath(args.engines)
    programs = {name: os.path.join(engines, name) for name in ("singbox", "xray", "mihomo")}
    programs["released"] = os.path.abspath(args.ghostlane)
    programs["lab"] = os.path.abspath(args.lab)
    keys = speed.make_keys(programs["xray"], folder)
    server_port, socks_port, *ports = speed.free_ports(4)
    speed.answering(ports[0], folder, os.sched_getaffinity(0))
    speed.answering(ports[1], folder, {int(c) for c in server_cpus.split(",")})
    print(speed.machine(), "| the engine on", engine_cpu, "| the load on", load_cpu, "| the servers on", server_cpus)
    speed.Way.socks = socks_port
    for line in args.lines.split(","):
        server = speed.start_server(line, engines, keys, server_port, folder, server_cpus)
        for order in args.orders:
            variants = [("released", "")] + [("lab", told) for told in KNOBS[order] + MORE.get((line, order), [])]
            if line not in speed_lines.OWN:
                variants += [(n, "") for n in ("singbox", "xray", "mihomo")]
            found, seen, shares = {v: [] for v in variants}, {}, {}
            if (line, order) == ("reality", "M"):
                variants = [v for v in variants if "GL_TURN" not in v[1]]
                found = {v: [] for v in variants}
            by_client = {}
            for number in range(args.rounds):
                first = number * 2 % len(variants)
                for name, told in variants[first:] + variants[:first]:
                    log = "%s/%s-%s.log" % (folder, line, name)
                    kind = "ghostlane" if name in ("released", "lab") else name
                    command = speed_lines.command(kind, programs[name], line, server_port, keys, socks_port, folder, folder)
                    env = [w for w in told.split() if not w.startswith(("BUFFER=", "RMEM=", "WMEM="))]
                    for word in told.split():
                        if word.startswith("BUFFER="):
                            with_buffer(command[-1], int(word[7:]))
                    if env:
                        command = ["env"] + env + command
                    speed.give(folder)
                    was = queues(told)
                    try:
                        result, calls, by = one(line, order, command, ports[0], engine_cpu, log, server, number == args.rounds - 1, args.quota, args.profile,
                                                ports[1], server_cpus)
                    except RuntimeError as e:
                        print("%s, %s: %s" % (line, name, e))
                        continue
                    finally:
                        for key, value in was.items():
                            subprocess.run(["sysctl", "-qw", "%s=%s" % (key, " ".join(value))], check=True)
                    if by:
                        shares[(name, told)], by_client[(name, told)] = by
                    found[(name, told)].append(result)
                    if calls:
                        seen[(name, told)] = calls
            print("\n=== %s, %s" % (line, {"U": "one upload", "D": "one download", "M": "eight downloads with a page beside them"}[order]) + (", the engine has %d %% of its processor" % args.quota if args.quota else ""))
            for variant, tries in found.items():
                if not tries:
                    continue
                m = {k: statistics.median(t[k] for t in tries) for k in tries[0]}
                if m["page"]:
                    print("%-46s a page in %.0f ms (%s)" % (" ".join(variant), m["page"], " ".join("%.0f" % t["page"] for t in tries)))
                print("%-46s %6.2f Gbit/s (%s) | client %.2f of a core, %.2f s/GB (user %.2f, system %.2f) | server %.2f cores, %.2f s/GB (user %.2f, system %.2f)" % (
                    " ".join(variant), m["gbit"], " ".join("%.2f" % t["gbit"] for t in tries),
                    m["busy"], m["c_usag"], m["c_user"], m["c_syst"], m["server_busy"], m["s_usag"], m["s_user"], m["s_syst"]))
                for side in "cs":
                    row = ["%s %d/s of %d" % (call, v.get("n", 0) / 2, v.get("b", 0) / max(1, v.get("n", 0)))
                           for (of, call), v in sorted(seen.get(variant, {}).items(), key=lambda i: -i[1].get("n", 0)) if of == side and v.get("n", 0) > 100]
                    if row:
                        print("            %s: %s" % ("client" if side == "c" else "server", ", ".join(row)))
            if shares:
                compare("%s, %s: the server" % (line, order), shares, {v: statistics.median(t["s_usag"] for t in found[v]) for v in shares})
                compare("%s, %s: the client" % (line, order), by_client, {v: statistics.median(t["c_usag"] for t in found[v]) for v in by_client})
            sys.stdout.flush()
        server.end()


if __name__ == "__main__":
    main()
