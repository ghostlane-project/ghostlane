"""Eight downloads for LONG seconds with a page beside them: the speed and the processor second by second, and what is
queued in the sockets, for every VARIANT of our engine and once for every other. A lab's, not to be committed."""
import collections, os, re, statistics, subprocess, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import speed
speed.at_rest = lambda *_: {}
speed.further = lambda *_: {}
speed.ceiling = lambda ports, seconds: {}
VARIANTS = os.environ.get("VARIANTS", "").split(";")
LONG = int(os.environ.get("LONG", "25"))
found = collections.defaultdict(list)
def queued():
    text = subprocess.run(["ss", "-tmnH", "state", "established"], capture_output=True, text=True).stdout
    r = [tuple(map(int, m)) for m in re.findall(r"skmem:\(r(\d+),rb(\d+),t(\d+),tb(\d+)", text)]
    return "%d sockets, received %.1f of %.1f MiB, to send %.1f of %.1f MiB" % (len(r), *(sum(x[i] for x in r) / 2**20 for i in range(4)))
def at_work(command, ports, cpus, seconds, log, page_cpus, line):
    name = os.path.basename(log)[:-4].rsplit("-", 1)[1]
    # "N=3" in a variant is how many downloads; another engine is asked for each number once.
    numbers = list(dict.fromkeys(word for v in VARIANTS for word in v.split() if word.startswith("N=")))
    for variant in VARIANTS if name == "ghostlane" else numbers or [""]:
        told = dict(word.split("=", 1) for word in variant.split())
        many = int(told.pop("N", "8"))
        os.environ.update(told)
        try:
            group, _, _ = speed.started(command, ports[0], cpus, log)
            try:
                tls = speed.speed_lines.inside_tls(line)
                load = speed.Load(ports[0], "D", many, tls)
                time.sleep(0.5)
                reader = speed.beside(page_cpus, "pages", speed.Way.socks or 0, ports[1], LONG, *["--tls"] * tls, seconds=LONG)
                rows, said = [], []
                at, moved, cpu = time.monotonic(), sum(load.moved), group.cpu_seconds()
                for second in range(LONG):
                    time.sleep(1)
                    now, m, c = time.monotonic(), sum(load.moved), group.cpu_seconds()
                    rows.append(((m - moved) * 8e-9 / (now - at), (c - cpu) / max(1, m - moved) * 1e9))
                    at, moved, cpu = now, m, c
                    if second in (2, LONG - 3):
                        said.append(queued())
                page, = reader("a page beside the downloads")
                load.stop()
                found[line, name, variant].append((rows, page, said))
            finally:
                group.end()
        finally:
            for word in told:
                os.environ.pop(word, None)
    return {}
speed.at_work = at_work
speed.main()
for (line, name, variant), tries in found.items():
    for rows, page, said in tries:
        half = lambda a, b, i: statistics.median(r[i] for r in rows[a:b])
        print("%-9s %-10s %-26s first 5 s %.1f Gbit/s %.3f s/GB | last 10 s %.1f %.3f | page %.0f ms | %s" % (line, name, variant, half(0, 5, 0), half(0, 5, 1), half(-10, None, 0), half(-10, None, 1), page, " ".join("%.0f" % r[0] for r in rows)), flush=True)
        for text in said:
            print("          ", text, flush=True)
