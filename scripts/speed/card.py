#!/usr/bin/env python3
"""The speed table of a release's page.

  card.py <version> <run url> <results.json>...

Reads what speed.py wrote, one file or several, and prints the section. Names and versions come from engines.json and
lines.py, and out of the results only numbers are taken, so nothing a measured program did can put a word on the page.
In a row the best number is bold, whoever it belongs to, and so is every other within three per cent of it. A line
Ghostlane was not measured on is left out; without its first line, VLESS + Reality, there is no section and the exit
status is 1.
"""
import json
import math
import os
import statistics
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import lines as speed_lines  # noqa: E402

COLUMNS = ("ghostlane", "singbox", "xray", "mihomo")
FIRST = "reality"
LEVEL = 0.03  # two numbers this close are called equal
DASH = "–"

# the rows of the first table: name, the number, digits, whether more is better
ROWS = (
    ("Download, Gbit/s", "down_gbit", 1, True),
    ("Upload, Gbit/s", "up_gbit", 1, True),
    ("Processor time for 1 GB down, seconds", "down_cpu", 2, False),
    ("Memory under load, MB", "peak_mib", 1, False),
    ("From start to the first byte, ms", "start_ms", 0, False),
)


def middle(results, line, engine, number):
    """The median of the tries, or None."""
    tries = results.get(line, {}).get(engine, {}).get("tries", [])
    values = [float(t[number]) for t in tries if isinstance(t.get(number), (int, float)) and math.isfinite(t[number])]
    return statistics.median(values) if values else None


def cells(values, digits, more):
    """The row's cells: the number, bold where it is the best or level with it."""
    known = [v for v in values if v is not None]
    best = (max if more else min)(known) if known else None
    out = []
    for value in values:
        if value is None:
            out.append(DASH)
            continue
        text = "%.*f" % (digits, value)
        level = value >= best * (1 - LEVEL) if more else value <= best * (1 + LEVEL)
        out.append("**%s**" % text if level else text)
    return out


def headline(results):
    """What the first line's numbers say in one sentence, or nothing when Ghostlane is not clearly ahead."""
    ours, theirs = [[middle(results, FIRST, e, n) for n in ("down_gbit", "down_cpu")] for e in COLUMNS[:1]][0], []
    for number, best in (("down_gbit", max), ("down_cpu", min)):
        others = [v for v in (middle(results, FIRST, e, number) for e in COLUMNS[1:]) if v]
        if not others or not ours[len(theirs)]:
            return ""
        theirs.append(best(others))
    faster, cost = ours[0] / theirs[0], ours[1] / theirs[1]
    if faster < 1.1 or cost > 0.9:
        return ""
    return "On %s Ghostlane is %.1f times as fast as the next engine, for %d %% of its processor time." % (
        speed_lines.LINES[FIRST][0], math.floor(faster * 10) / 10, math.ceil(cost * 100))


def table(head, rows):
    out = ["| " + " | ".join(head) + " |", "|" + " --- |" + " ---: |" * (len(head) - 1)]
    return "\n".join(out + ["| " + " | ".join(row) + " |" for row in rows])


def card(version, run_url, results, engines):
    if middle(results, FIRST, "ghostlane", "down_gbit") is None:
        return None
    names = ["Ghostlane %s" % version] + ["%s %s" % (engines[e]["title"], engines[e]["version"]) for e in COLUMNS[1:]]
    short = ["Ghostlane"] + [engines[e]["title"] for e in COLUMNS[1:]]
    measured = [line for line in speed_lines.LINES if middle(results, line, "ghostlane", "down_gbit") is not None]

    def by_line(number, digits, more):
        return [[speed_lines.LINES[line][0]] + cells([middle(results, line, e, number) for e in COLUMNS], digits, more) for line in measured]

    first = [[name] + cells([middle(results, FIRST, e, number) for e in COLUMNS], digits, more) for name, number, digits, more in ROWS]
    parts = ["## How fast it is", ""]
    if headline(results):
        parts += [headline(results), ""]
    parts += [
        "Beside it are the three open engines many other clients are built on. Bold is the best in the row.", "",
        table([speed_lines.LINES[FIRST][0]] + names, first), "",
        table(["Download by protocol, Gbit/s"] + short, by_line("down_gbit", 1, True)), "",
        "On a home connection every one of them is fast enough. What a phone feels there is the processor time: heat and battery.", "",
        "<details><summary>The other numbers, and how they are measured</summary>", "",
        table(["Upload, Gbit/s"] + short, by_line("up_gbit", 1, True)), "",
        table(["Processor time for 1 GB down, seconds"] + short, by_line("down_cpu", 2, False)), "",
        table(["Processor time for 1 GB up, seconds"] + short, by_line("up_cpu", 2, False)), "",
        table(["Memory at rest, MB"] + short, by_line("rest_mib", 1, False)), "",
        table(["Memory under load, MB"] + short, by_line("peak_mib", 1, False)), "",
        "Measured by [this release's own build](%s), again for every release: the engine that is in every Ghostlane app, and the others' "
        "official builds for Linux, each as its documentation sets it up, with nothing tuned. One program runs at a time and has one processor "
        "thread. The server is the official one of its kind on the same machine, so no network is in the numbers. Each number is the middle one "
        "of several tries. Memory is what the engine itself holds, eight downloads at once. %s: the engine does not have the protocol, or did "
        "not start here. To repeat it: the workflow [`speed.yml`](https://github.com/ghostlane-project/ghostlane/actions/workflows/speed.yml), "
        "or [`scripts/speed`](https://github.com/ghostlane-project/ghostlane/tree/main/scripts/speed) on a spare machine." % (run_url, DASH), "",
        "</details>",
    ]
    return "\n".join(parts)


def main():
    version, run_url, files = sys.argv[1], sys.argv[2], sys.argv[3:]
    results = {}
    for name in files:
        with open(name) as f:
            results.update(json.load(f)["lines"])
    with open(os.path.join(HERE, "engines.json")) as f:
        text = card(version, run_url, results, json.load(f))
    if text is None:
        sys.exit("no numbers for Ghostlane on %s: no table" % speed_lines.LINES[FIRST][0])
    print(text)


if __name__ == "__main__":
    main()
