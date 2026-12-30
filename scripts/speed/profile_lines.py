#!/usr/bin/env python3
"""Where the engine's processor time goes, by function: one load of one line under perf.

  profile_lines.py --engines <dir> --ghostlane <ghostlane-engine with its symbols> --loads reality:D,reality:U,vmess:M
"""
import argparse
import os
import resource
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lines as speed_lines  # noqa: E402
import speed  # noqa: E402

COPIES = ("memcpy", "memmove", "memset", "malloc", "free", "mi_malloc", "mi_free", "clock_gettime", "__vdso_clock_gettime")


def report(data, *words):
    r = subprocess.run(["perf", "report", "-i", data, "--stdio", "--no-children"] + list(words), capture_output=True, text=True)
    return [row for row in r.stdout.splitlines() if row.strip() and not row.startswith("#")]


def show(title, data, callers=True):
    print("\n=== " + title)
    for row in report(data, "-g", "none", "--sort", "dso")[:4]:
        print("   " + row.strip()[:150])
    print("  --")
    for row in report(data, "-g", "none", "--sort", "symbol", "--percent-limit", "0.7")[:42]:
        print("   " + row.strip()[:190])
    if callers:
        for name in COPIES:
            rows = report(data, "-g", "caller,0.5,callee,function,percent", "--sort", "symbol", "--symbol-filter=" + name, "--percent-limit", "1.5")
            if rows:
                print("  -- who calls " + name)
                for row in rows[:26]:
                    print("   " + row.rstrip()[:170])
    sys.stdout.flush()


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--engines", required=True)
    p.add_argument("--ghostlane", required=True)
    p.add_argument("--loads", required=True)
    p.add_argument("--seconds", type=int, default=5)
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
    engines, program = os.path.abspath(args.engines), os.path.abspath(args.ghostlane)
    keys = speed.make_keys(os.path.join(engines, "xray"), folder)
    server_port, socks_port, *ports = speed.free_ports(4)
    speed.answering(ports[0], folder, os.sched_getaffinity(0))
    speed.answering(ports[1], folder, {int(c) for c in server_cpus.split(",")})
    print(speed.machine())
    speed.Way.socks = socks_port
    data = folder + "/perf.data"
    for item in args.loads.split(","):
        line, kind = item.split(":")
        server = speed.start_server(line, engines, keys, server_port, folder, server_cpus)
        log = "%s/%s-profile.log" % (folder, line)
        lists = os.path.join(engines, speed_lines.LISTS)
        command = speed_lines.command("ghostlane", program, line, server_port, keys, socks_port, folder, lists)
        speed.give(folder)
        if kind == "S":  # its start
            group = speed.Group("client")
            watch = subprocess.Popen(["perf", "record", "-q", "-F", "4999", "-e", "cpu-clock", "--call-graph", "fp", "-a", "-C", engine_cpu, "-o", data, "--", "sleep", "2.5"])
            time.sleep(0.5)
            t0 = time.monotonic()
            group.run(command, engine_cpu, log)
            while not speed.answers(ports[0]):
                time.sleep(0.002)
            took = time.monotonic() - t0
            watch.wait()
            print("\n%s: the first answer after %.0f ms" % (line, took * 1000))
            show("%s, its start" % line, data)
            group.end()
            server.end()
            continue
        group, _, _ = speed.started(command, ports[0], engine_cpu, log)
        load = speed.Load(ports[0], "U" if kind == "U" else "D", 8 if kind == "M" else 1, speed_lines.inside_tls(line))
        time.sleep(0.7)
        pids = ",".join(str(pid) for pid in group.pids())
        t0, m0, c0 = time.monotonic(), sum(load.moved), group.cpu_seconds()
        time.sleep(1.5)
        t1, m1, c1 = time.monotonic(), sum(load.moved), group.cpu_seconds()
        subprocess.run(["perf", "record", "-q", "-F", "1999", "-e", "cpu-clock", "--call-graph", "fp", "-p", pids, "-o", data, "--", "sleep", str(args.seconds)], check=True)
        load.stop()
        moved = (m1 - m0) / 1e9
        show("%s, %s: %.2f Gbit/s, %.2f s/GB" % (line, {"D": "one download", "U": "one upload", "M": "eight downloads"}[kind], moved * 8 / (t1 - t0), (c1 - c0) / moved), data)
        group.end()
        server.end()


if __name__ == "__main__":
    main()
