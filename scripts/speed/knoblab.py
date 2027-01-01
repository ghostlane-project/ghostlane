"""One line through one engine told different things by its environment, against the release: one download, one upload,
and eight downloads with a page beside them, whose steps are timed. A lab's, not to be merged.

  knoblab.py measure … as speed.py's, with VARIANTS="A=1;A=2 B=3" (an empty one is the engine as it is)"""
import json, os, statistics, subprocess, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import speed
speed.at_rest = lambda command, ports, cpus, log, line: {}
speed.ceiling = lambda ports, seconds: {}
STEPS = ("socks", "hello", "echo", "ordered", "page")
VARIANTS = os.environ.get("VARIANTS", "").split(";")
FOUND = {}


def looked():
    """What crossed the cable, and what each processor thread did: pieces in, bytes in, pieces out, and (idle, all) of each."""
    row = next(r for r in open("/proc/self/net/dev") if r.strip().startswith(speed.NEAR + ":")).split(":")[1].split()
    threads = [[int(n) for n in r.split()[1:]] for r in open("/proc/stat") if r.startswith("cpu") and r[3] != " "]
    return int(row[1]), int(row[0]), int(row[9]), [(t[3] + t[4], sum(t[:8])) for t in threads]


def one(port, tls):
    at, began = [], time.monotonic()
    step = lambda: at.append((time.monotonic() - began) * 1000)
    conn = speed.reach(port, 20)
    step()
    try:
        if tls:
            conn = speed.CLIENT.wrap_socket(conn, server_hostname="example.com")
            step()
            conn.sendall(b"1")
            speed.read_exactly(conn, 1)
            step()
        else:
            step(), step()
        conn.sendall(b"P")
        speed.read_exactly(conn, 1)
        step()
        left = speed.PAGE
        while left > 0:
            count = speed.drop(conn)
            if not count:
                raise OSError("closed")
            left -= count
        step()
        return at
    finally:
        conn.close()


def at_work(command, ports, cpus, seconds, log, page_cpus, line):
    name = os.path.basename(log)[:-4].rsplit("-", 1)[1]
    tls = speed.speed_lines.inside_tls(line)
    for variant in VARIANTS if name == "ghostlane" else [""]:
        told = dict(word.split("=", 1) for word in variant.split())
        os.environ.update(told)
        group, _, _ = speed.started(command, ports[0], cpus, log)
        try:
            row = {}
            for load_name, order, streams in (("D", "D", 1), ("U", "U", 1), ("M", "D", 8)):
                load = speed.Load(ports[0], order, streams, tls)
                time.sleep(0.5)
                reader = None
                if load_name == "M":
                    reader = subprocess.Popen(["taskset", "-c", page_cpus, sys.executable, "-I", os.path.abspath(__file__), "phases", str(speed.Way.socks or 0),
                                               str(ports[1]), str(seconds), str(int(tls))], stdout=subprocess.PIPE, text=True)
                moved, cpu, at = sum(load.moved), group.cpu_seconds(), time.monotonic()
                first, held, until = looked(), 0.0, time.monotonic() + seconds
                while time.monotonic() < until:
                    held = max(held, group.own_mib())
                    time.sleep(0.1)
                last = looked()
                row["held " + load_name] = held
                took, bytes_, spent = time.monotonic() - at, sum(load.moved) - moved, group.cpu_seconds() - cpu
                row[load_name] = (bytes_ * 8 / took / 1e9, spent / (bytes_ / 1e9), spent / took)
                print("LINK %-10s %-40s %s %6.2f Gbit/s %.3f s/GB busy %.2f, %5.0f k/s of %5.1f KiB in, %5.0f k out, threads idle %s" % (
                    name, variant, load_name, *row[load_name], (last[0] - first[0]) / took / 1e3, (last[1] - first[1]) / max(1, last[0] - first[0]) / 1024,
                    (last[2] - first[2]) / took / 1e3, " ".join("%.2f" % ((b[0] - a[0]) / max(1, b[1] - a[1])) for a, b in zip(first[3], last[3]))), flush=True)
                if reader:
                    row["page"] = [float(n) for n in reader.communicate(timeout=60)[0].split()]
                load.stop()
                speed.settle(group.cpu_seconds)
            FOUND.setdefault((name, variant), []).append(row)
            with open(log, errors="replace") as told_by_engine:
                for said in [r.strip() for r in told_by_engine if r.startswith("SAY")][:14]:
                    print(said, flush=True)
        finally:
            group.end()
            for word in told:
                os.environ.pop(word, None)
    return {}


def table(line):
    print("\n### %s, %s\n" % (line, speed.machine()))
    print("| engine | one down | s/GB | busy | up | s/GB | eight | s/GB | page: socks | hello | echo | ordered | page | MiB down | up | eight |\n" + "|---" * 16 + "|")
    for (name, variant), rows in FOUND.items():
        middle = lambda load, i: statistics.median(r[load][i] for r in rows)
        print("| %s %s | %.2f | %.3f | %.0f%% | %.2f | %.3f | %.2f | %.3f | %s | %s |" % (
            name, variant, middle("D", 0), middle("D", 1), middle("D", 2) * 100, middle("U", 0), middle("U", 1), middle("M", 0), middle("M", 1),
            " | ".join("%.1f" % middle("page", i) for i in range(len(STEPS))),
            " | ".join("%.1f" % statistics.median(r["held " + load] for r in rows) for load in "DUM")))


if len(sys.argv) > 1 and sys.argv[1] == "phases":
    speed.Way.socks = int(sys.argv[2]) or None
    rows, until = [], time.monotonic() + float(sys.argv[4])
    while time.monotonic() < until:
        rows.append(one(int(sys.argv[3]), sys.argv[5] == "1"))
        time.sleep(0.03)
    print(*("%.2f" % statistics.median(r[i] for r in rows) for i in range(len(STEPS))))
else:
    speed.at_work = at_work
    if os.environ.get("GL_LAB_BOX"):  # our own machine keeps its settings
        speed.SYSTEM = {"net.ipv4.tcp_sack": lambda now: now}
    speed.main()
    table(sys.argv[sys.argv.index("--lines") + 1])
