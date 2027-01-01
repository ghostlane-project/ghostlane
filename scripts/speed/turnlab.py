"""Eight downloads with a page beside them, then with a call beside them, for every VARIANT of our engine (words NAME=value, ';'
between variants) and once for every other. turnlab.py measure … as speed.py's. A lab's, not to be committed."""
import collections, os, statistics, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import speed
speed.at_rest = lambda *_: {}
speed.further = lambda *_: {}
speed.ceiling = lambda ports, seconds: {}
if os.environ.get("CALL", "1") == "1":
    speed.PHASES = (("many", "D", 8),)
VARIANTS = [v.replace(",", " ") for v in os.environ.get("VARIANTS", "").replace("/", ";").split(";")]
found = collections.defaultdict(list)
_moving, _call = speed.moving, speed.a_call
def at_work(command, ports, cpus, seconds, log, page_cpus, line):
    name = os.path.basename(log)[:-4].rsplit("-", 1)[1]
    for variant in VARIANTS if name == "ghostlane" else [""]:
        told = dict(word.split("=", 1) for word in variant.split())
        os.environ.update(told)
        try:
            group, _, _ = speed.started(command, ports[0], cpus, log)
            try:
                r = _moving(group, ports, seconds, page_cpus, speed.speed_lines.inside_tls(line))
            finally:
                group.end()
            if os.environ.get("CALL", "1") == "1":
                r.update(_call(command, ports, cpus, seconds, log, page_cpus, line))
            found[line, name, variant].append(r)
        finally:
            for word in told:
                os.environ.pop(word, None)
    return {}
speed.at_work = at_work
speed.main()
for (line, name, variant), rows in found.items():
    print("%-12s %-10s %-34s" % (line, name, variant), "  ".join("%s %s" % (k, "/".join("%.4g" % r[k] for r in rows if k in r)) for k in ("down_gbit", "down_cpu", "up_gbit", "up_cpu", "many_gbit", "many_cpu", "page_ms", "call_ms", "peak_mib")), flush=True)
