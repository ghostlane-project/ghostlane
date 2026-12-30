#!/usr/bin/env python3
"""Where an upload's time goes: per engine, how large its reads and writes are and how long it and the server work.

  probe.py --engines <dir> --ghostlane <ghostlane-engine> --lines a,b [--buffers 16,32,64] [--order U]
"""
import argparse
import json
import os
import re
import resource
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lines as speed_lines  # noqa: E402
import speed  # noqa: E402

CALLS = ("write", "writev", "sendto", "sendmsg", "read", "readv", "recvfrom", "recvmsg", "splice", "epoll_wait", "epoll_pwait", "futex", "getrandom", "nanosleep")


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


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--engines", required=True)
    p.add_argument("--ghostlane", required=True)
    p.add_argument("--lines", required=True)
    p.add_argument("--buffers", default="")
    p.add_argument("--order", default="U")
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
    programs["ghostlane"] = os.path.abspath(args.ghostlane)
    keys = speed.make_keys(programs["xray"], folder)
    server_port, socks_port, *ports = speed.free_ports(4)
    speed.answering(ports[0], folder, os.sched_getaffinity(0))
    speed.answering(ports[1], folder, {int(c) for c in server_cpus.split(",")})
    print(speed.machine(), "| the engine on", engine_cpu, "| the load on", load_cpu, "| the servers on", server_cpus)
    speed.Way.socks = socks_port
    variants = [("ghostlane", None)] + [("ghostlane", int(b)) for b in args.buffers.split(",") if b] + [(n, None) for n in ("singbox", "xray", "mihomo")]
    for line in args.lines.split(","):
        server = speed.start_server(line, engines, keys, server_port, folder, server_cpus)
        try:
            for name, buffer in variants:
                log = "%s/%s-%s.log" % (folder, line, name)
                command = speed_lines.command(name, programs[name], line, server_port, keys, socks_port, folder, folder)
                if buffer:
                    path = "%s/%s-%s.json" % (folder, line, name)
                    with open(path) as f:
                        session = json.load(f)
                    session["core"]["policy"] = {"levels": {"0": {"bufferSize": buffer}}}
                    with open(path, "w") as f:
                        json.dump(session, f)
                speed.give(folder)
                title = name + (" bufferSize %d" % buffer if buffer else "")
                try:
                    group, _, _ = speed.started(command, ports[0], engine_cpu, log)
                except RuntimeError as e:
                    print("%s, %s: %s" % (line, title, e))
                    continue
                try:
                    load = speed.Load(ports[0], args.order, 1, speed_lines.inside_tls(line))
                    time.sleep(0.7)
                    t0, m0, c0, s0 = time.monotonic(), sum(load.moved), cpu(group), cpu(server)
                    time.sleep(4)
                    t1, m1, c1, s1 = time.monotonic(), sum(load.moved), cpu(group), cpu(server)
                    took, moved = t1 - t0, (m1 - m0) / 1e9
                    m2, t2 = sum(load.moved), time.monotonic()
                    calls = traced(group, server, 2)
                    slow = (sum(load.moved) - m2) * 8 / 1e9 / (time.monotonic() - t2)
                    load.stop()
                finally:
                    group.end()
                print("%-11s %-24s %6.2f Gbit/s | client %.2f of a core, %.2f s/GB (user %.2f, system %.2f) | server %.2f cores, %.2f s/GB (user %.2f, system %.2f)" % (
                    line, title, moved * 8 / took,
                    (c1["usage_usec"] - c0["usage_usec"]) / took, *[(c1[k] - c0[k]) / moved for k in ("usage_usec", "user_usec", "system_usec")],
                    (s1["usage_usec"] - s0["usage_usec"]) / took, *[(s1[k] - s0[k]) / moved for k in ("usage_usec", "user_usec", "system_usec")]))
                for side in "cs":
                    row = ["%s %d/s of %d" % (call, v.get("n", 0) / 2, v.get("b", 0) / max(1, v.get("n", 0)))
                           for (of, call), v in sorted(calls.items(), key=lambda i: -i[1].get("n", 0)) if of == side and v.get("n", 0) > 100]
                    print("            %s: %s" % ("client" if side == "c" else "server", ", ".join(row)))
                print("            while traced: %.2f Gbit/s" % slow, flush=True)
        finally:
            server.end()


if __name__ == "__main__":
    main()
