#!/usr/bin/env python3
"""The file of the long measurement that hangs on a release's page: ghostlane-speed-series.json.

  series_page.py --version 1.0.N [--previous 1.0.M] [--run <url>] --out <file> <results.json>...

Reads the raw results of the long measurement (every engine for minutes, sampled every tenth of a second: for each
line and engine its tries, each with "starts" and a "series") and writes one object for every protocol: its points,
thinned to what a chart can show, and a map of where Ghostlane stands beside the others. The documentation site
draws its page /benchmarks/ from this file (site/scripts/speed.mjs). Names and versions come from lines.py and
engines.json; out of the results only numbers are taken. The count of what is ahead, level and behind is printed.

Ahead: the middle value is more than 3 % better, and a value of ours is better than one of theirs in more than three
of four pairs. Behind: the same the other way round. Everything else is level.
"""
import argparse
import bisect
import json
import math
import os
import statistics
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import lines as speed_lines  # noqa: E402

# the protocols, in the order of the page
LINES = (speed_lines.VPN, "reality", speed_lines.PLAIN, "xhttp", "hysteria2", "websocket", "httpupgrade", "grpc", "trojan",
         "vmess", "shadowsocks", "tuic", "anytls", "wireguard", "amneziawg", "masque", "relay")
# an engine is said by its place here
ENGINES = ("ghostlane", "singbox", "xray", "mihomo", "previous")
BEFORE = ENGINES.index("previous")
# the numbers of the map
MAP = ("down", "up", "many", "page", "down_cpu", "up_cpu", "many_cpu", "mem", "open", "many_wait", "start")
MORE = ("down", "up", "many")  # a larger number is better
IN_MIB = ("mem", "open")
MIB = 1.048576  # memory is measured in MiB and told in MB
LEVEL = 0.03
PAIRS = 0.75


def short(value, digits=3):
    return float("%.*g" % (digits, value))


def thin(points, most):
    """No more than about `most` of the points, and every one of the slowest of them."""
    if len(points) <= most:
        return points
    slow = sorted(p[-1] for p in points)[-max(3, len(points) // 50)]
    step = len(points) / most
    kept = {int(i * step) for i in range(most)}
    return [p for i, p in enumerate(points) if i in kept or p[-1] >= slow]


def joined(rows, every):
    """The rows of one try, `every` of them made one: [when, Gbit/s, busy, MiB, longest wait]."""
    out = []
    for i in range(0, len(rows) - every + 1, every):
        part = rows[i:i + every]
        out.append([part[-1][0], sum(r[1] for r in part) / every, sum(r[2] for r in part) / every, part[-1][3],
                    max(r[4] for r in part)])
    return out


def numbers(tries):
    """{number: every value it had}: speeds and waits of 0.1 s, processor time of 1 s, every page, every start."""
    out = {}
    for one in tries:
        for phase in ("down", "up", "many"):
            rows = one[phase]
            out.setdefault(phase, []).extend(r[1] for r in rows)
            out.setdefault(phase + "_cpu", []).extend(r[2] * 8 / r[1] for r in joined(rows, 10) if r[1] > 0.01)
        out.setdefault("many_wait", []).extend(r[4] for r in one["many"])
        out.setdefault("page", []).extend(p[2] for p in one["pages"])
        out.setdefault("mem", []).extend(r[3] for r in one["many"])
        held = [r[2] for r in one["open"] if r[1]]
        if held:
            out.setdefault("open", []).append(max(held))
        out.setdefault("start", []).extend(one["starts"])
    return out


def better(ours, theirs, more):
    """How often a value of ours is better than one of theirs, between 0 and 1; a tie counts half."""
    theirs = sorted(theirs)
    below = equal = 0
    for x in ours:
        low, high = bisect.bisect_left(theirs, x), bisect.bisect_right(theirs, x)
        below += low
        equal += high - low
    share = (below + equal / 2) / (len(ours) * len(theirs))
    return share if more else 1 - share


def compare(ours, theirs, number):
    """[their middle value, how many times ours is better, the share of pairs where it is]."""
    more = number in MORE
    was, now = statistics.median(theirs), statistics.median(ours)
    if not was or not now:  # one that stands still most of the time
        was, now = statistics.mean(theirs), statistics.mean(ours)
    ratio = (now / was if more else was / now) if was and now else 1
    scale = MIB if number in IN_MIB else 1
    return [short(was * scale), short(ratio, 4), round(better(ours, theirs, more), 3)]


def state(ratio, share):
    if ratio > 1 + LEVEL and share > PAIRS:
        return "ahead"
    if ratio < 1 - LEVEL and share < 1 - PAIRS:
        return "behind"
    return "level"


def cells(every):
    """The map of one protocol: our middle value, the strongest of the others and the release before."""
    ours, out = every["ghostlane"], {}
    for number in MAP:
        if not ours.get(number):
            continue
        rivals = [[place] + compare(ours[number], every[engine][number], number)
                  for place, engine in enumerate(ENGINES) if place and engine in every and every[engine].get(number)]
        others = [r for r in rivals if r[0] != BEFORE]
        scale = MIB if number in IN_MIB else 1
        out[number] = {"now": short(statistics.median(ours[number]) * scale),
                       "best": min(others, key=lambda r: r[2]) if others else None,
                       "before": next((r for r in rivals if r[0] == BEFORE), None)}
    return out


def compact(one):
    """The points of one try. d, u, m: [s, Gbit/s, processor s for 1 GB, longest wait ms] every half second; p: [s, ms]
    of a page; g: [s, MB] over the whole try; o: [s, connections, MB]; s: ms of every start."""
    zero = {phase: one[phase][0][0] - 0.1 for phase in ("down", "up", "many")}
    out = {"s": [short(x) for x in one["starts"]]}
    for phase in ("down", "up", "many"):
        out[phase[0]] = [[round(r[0] - zero[phase], 1), short(r[1]), short(r[2] * 8 / r[1]) if r[1] > 0.01 else None,
                          short(r[4])] for r in joined(one[phase], 5)]
    out["p"] = [[round(p[0] - zero["many"], 1), short(p[2])] for p in thin(one["pages"], 220)]
    whole = [r for phase in ("rest", "down", "up", "many", "after") for r in joined(one[phase], 10)]
    first = one["rest"][0][0]
    out["g"] = [[round(r[0] - first, 1), short(r[3] * MIB)] for r in whole]
    first = one["open"][0][0]
    out["o"] = [[round(r[0] - first, 2), r[1], short(r[2] * MIB)] for r in one["open"][::4]]
    return out


def read(files):
    """{line: {engine: [the series of every try, with its starts]}} and the machine of every line."""
    found, machines = {}, {}
    for name in files:
        with open(name) as f:
            results = json.load(f)
        for line, engines in results["lines"].items():
            machines[line] = results["machine"]
            for engine, entry in engines.items():
                for one in entry["tries"]:
                    found.setdefault(line, {}).setdefault(engine, []).append(dict(one["series"], starts=one["starts"]))
    return found, machines


def build(version, previous, engines, files, run=None):
    found, machines = read(files)
    out = []
    for line in LINES:
        tries = {e: t for e, t in found.get(line, {}).items() if e in ENGINES}
        if "ghostlane" not in tries:
            continue
        out.append({"id": line, "name": speed_lines.title(line), "machine": str(machines[line]),
                    "map": cells({e: numbers(t) for e, t in tries.items()}),
                    "e": {str(ENGINES.index(e)): [compact(t) for t in tries[e]] for e in ENGINES if e in tries}})
    versions = {"ghostlane": version}
    versions.update({e: engines[e]["version"] for e in ENGINES[1:] if e != "previous"})
    if previous:
        versions["previous"] = previous
    return dict({"version": version, "engines": versions, "lines": out}, **({"run": run} if run else {}))


def count(protocols, against="best"):
    """How many cells of the map are ahead, level and behind: against the strongest other, or the release before."""
    out = {"ahead": 0, "level": 0, "behind": 0}
    for protocol in protocols:
        for cell in protocol["map"].values():
            if cell[against]:
                out[state(cell[against][2], cell[against][3])] += 1
    return out


def finite(value):
    """JSON has no infinity, and a chart cannot draw one."""
    if isinstance(value, dict):
        return {k: finite(v) for k, v in value.items()}
    if isinstance(value, list):
        return [finite(v) for v in value]
    return None if isinstance(value, float) and not math.isfinite(value) else value


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--version", required=True)
    parser.add_argument("--previous", help="the version of the release before, where it was measured beside this one")
    parser.add_argument("--run", help="where it was measured: the address of the run, for the page")
    parser.add_argument("--engines", default=os.path.join(HERE, "engines.json"))
    parser.add_argument("--out", required=True)
    parser.add_argument("results", nargs="+")
    args = parser.parse_args(argv)
    with open(args.engines) as f:
        engines = json.load(f)
    data = build(args.version, args.previous, engines, args.results, args.run)
    if not data["lines"]:
        sys.exit("no numbers for Ghostlane in any of the results")
    with open(args.out, "w") as f:
        json.dump(finite(data), f, separators=(",", ":"), allow_nan=False)
    for against, words in (("best", "the strongest other"), ("before", "the release before")):
        c = count(data["lines"], against)
        print("against %s: %d cells, %d ahead, %d level, %d behind" % (words, sum(c.values()), c["ahead"], c["level"], c["behind"]))
    print("%s: %d protocols, %d bytes" % (args.out, len(data["lines"]), os.path.getsize(args.out)))


if __name__ == "__main__":
    main()
