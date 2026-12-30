#!/usr/bin/env python3
"""Where a load's time goes: per engine and size of its writes, how fast it is, how long it and the server work, and how
large the calls of both are.

  probe.py --engines <dir> --ghostlane <ghostlane-engine> [--lab <ghostlane-engine>] --lines a,b [--rounds 3]
"""
import argparse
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
KNOBS = {
    "U": ["", "GL_NOTSENT=131072", "GL_INLOWAT=65536", "GL_SNDBUF=262144"],
    "D": ["", "GL_RCVLOWAT=32768", "GL_RCVLOWAT=65536", "GL_RCVLOWAT=131072", "GL_RCVLOWAT=262144", "GL_RCVLOWAT=65536 GL_INNOTSENT=131072"],
}
MORE = {
    ("grpc", "U"): ["GL_GRPC=16367", "GL_H2=16375", "GL_H2BUF=65536", "GL_H2BUF=131072", "GL_GRPC_TRUST=1", "GL_GRPC_TRUST=1 GL_H2BUF=65536",
                    "GL_GRPC_TRUST=1 GL_H2BUF=65536 GL_H2=16375"],
    ("xhttp", "U"): ["GL_H2=16375", "GL_H2BUF=65536", "GL_H2BUF=131072"],
    ("websocket", "U"): ["GL_WS=1048576", "GL_WS=1048576 GL_WSHEAD=1", "GL_WS=1048576 GL_WSHEAD=1 GL_NOTSENT=131072"],
    ("vmess", "U"): ["GL_BATCH=65536"],
    ("shadowsocks", "U"): ["GL_BATCH=65536"],
    ("reality", "U"): ["GL_TURN=131072", "GL_TURN=4194304", "XRAY_BUF_SPLICE=no"],
    ("reality", "D"): ["GL_TURN=131072", "GL_TURN=4194304"],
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


def one(line, order, command, port, engine_cpu, log, server, trace, quota):
    group, _, _ = speed.started(command, port, engine_cpu, log)
    try:
        if quota:
            with open(group.path + "/cpu.max", "w") as f:
                f.write("%d 20000" % (200 * quota))
        load = speed.Load(port, order, 1, speed_lines.inside_tls(line))
        time.sleep(0.7)
        t0, m0, c0, s0 = time.monotonic(), sum(load.moved), cpu(group), cpu(server)
        time.sleep(3)
        t1, m1, c1, s1 = time.monotonic(), sum(load.moved), cpu(group), cpu(server)
        calls = traced(group, server, 2) if trace else {}
        load.stop()
        took, moved = t1 - t0, max((m1 - m0) / 1e9, 1e-9)
        return dict({"gbit": moved * 8 / took, "busy": (c1["usage_usec"] - c0["usage_usec"]) / took, "server_busy": (s1["usage_usec"] - s0["usage_usec"]) / took},
                    **{"c_" + k[:4]: (c1[k] - c0[k]) / moved for k in c0}, **{"s_" + k[:4]: (s1[k] - s0[k]) / moved for k in s0}), calls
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
            found, seen = {v: [] for v in variants}, {}
            for number in range(args.rounds):
                first = number * 2 % len(variants)
                for name, told in variants[first:] + variants[:first]:
                    log = "%s/%s-%s.log" % (folder, line, name)
                    kind = "ghostlane" if name in ("released", "lab") else name
                    command = speed_lines.command(kind, programs[name], line, server_port, keys, socks_port, folder, folder)
                    if told:
                        command = ["env"] + told.split() + command
                    speed.give(folder)
                    try:
                        result, calls = one(line, order, command, ports[0], engine_cpu, log, server, number == args.rounds - 1, args.quota)
                    except RuntimeError as e:
                        print("%s, %s: %s" % (line, name, e))
                        continue
                    found[(name, told)].append(result)
                    if calls:
                        seen[(name, told)] = calls
            print("\n=== %s, %s" % (line, {"U": "one upload", "D": "one download"}[order]) + (", the engine has %d %% of its processor" % args.quota if args.quota else ""))
            for variant, tries in found.items():
                if not tries:
                    continue
                m = {k: statistics.median(t[k] for t in tries) for k in tries[0]}
                print("%-46s %6.2f Gbit/s (%s) | client %.2f of a core, %.2f s/GB (user %.2f, system %.2f) | server %.2f cores, %.2f s/GB (user %.2f, system %.2f)" % (
                    " ".join(variant), m["gbit"], " ".join("%.2f" % t["gbit"] for t in tries),
                    m["busy"], m["c_usag"], m["c_user"], m["c_syst"], m["server_busy"], m["s_usag"], m["s_user"], m["s_syst"]))
                for side in "cs":
                    row = ["%s %d/s of %d" % (call, v.get("n", 0) / 2, v.get("b", 0) / max(1, v.get("n", 0)))
                           for (of, call), v in sorted(seen.get(variant, {}).items(), key=lambda i: -i[1].get("n", 0)) if of == side and v.get("n", 0) > 100]
                    if row:
                        print("            %s: %s" % ("client" if side == "c" else "server", ", ".join(row)))
            sys.stdout.flush()
        server.end()


if __name__ == "__main__":
    main()
