#!/usr/bin/env python3
"""ghostlane-speed-hours.json out of what hours.py wrote for every engine, and a table of it.

  python3 -I hours_file.py --version 1.0.N [--run <address>] --out ghostlane-speed-hours.json <results.json>…

{version, run, line, engines: {engine: version}, hours: {engine: [[minute, MB at the end of its silence, the most of the
minute in MB, ms of a page, what failed], …]}}. Memory is in MB, as on the site's page and not as in the table (MiB).
"""
import argparse
import json
import os
import statistics
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lines as speed_lines  # noqa: E402

MIB = 1.048576


def rows(one):
    return [[minute, round(rest * MIB, 2), most and round(most * MIB, 2), page and round(page, 1), failed]
            for minute, rest, most, page, failed in one["hours"]]


def build(version, engines, files, run=None):
    hours, line = {}, None
    for name in files:
        with open(name) as f:
            results = json.load(f)
        for line, table in results["lines"].items():
            hours.update((engine, rows(entry["tries"][0])) for engine, entry in table.items() if entry["tries"])
    versions = {engine: version if engine == "ghostlane" else engines[engine]["version"] for engine in hours}
    return dict({"version": version, "line": line, "engines": versions, "hours": hours}, **({"run": run} if run else {}))


def near(measured, minute):
    """The middle of the ten minutes that end with this one: one minute says more of the moment it was looked at."""
    return statistics.median(r[1] for r in measured if minute - 10 < r[0] <= minute)


def table(data):
    last = max(rows_[-1][0] for rows_ in data["hours"].values())
    marks = sorted({m for m in (10, 60, last) if m <= last})
    out = ["| %s | %s | Most | Failed |" % (speed_lines.title(data["line"]), " | ".join("after %s" % ("%d min" % m if m < 60 else "%g h" % round(m / 60, 1)) for m in marks)),
           "|---" * (len(marks) + 3) + "|"]
    for engine, measured in data["hours"].items():
        out.append("| %s %s | %s | %.1f MB | %d |" % (engine, data["engines"][engine], " | ".join("%.1f MB" % near(measured, m) for m in marks),
                                                     max(r[2] for r in measured[1:]), sum(r[4] for r in measured)))
    return "\n".join(out)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--version", required=True)
    parser.add_argument("--run")
    parser.add_argument("--out", required=True)
    parser.add_argument("results", nargs="+")
    args = parser.parse_args(argv)
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "engines.json")) as f:
        data = build(args.version, json.load(f), args.results, args.run)
    if "ghostlane" not in data["hours"]:
        sys.exit("no numbers for Ghostlane in any of the results")
    with open(args.out, "w") as f:
        json.dump(data, f, separators=(",", ":"), allow_nan=False)
    print(table(data))


if __name__ == "__main__":
    main()
