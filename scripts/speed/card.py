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
BEFORE = "previous"
FIRST = next(iter(speed_lines.LINES))
LISTS = speed_lines.LISTS
LEVEL = 0.03  # two numbers this close are called equal
DASH = "–"
REPO = "ghostlane-project/ghostlane"

# what is measured: its name on the page, digits, whether more is better
NUMBERS = {
    "many_gbit": ("Eight downloads at once, Gbit/s", 1, True),
    "down_gbit": ("One download, Gbit/s", 1, True),
    "up_gbit": ("Upload, Gbit/s", 1, True),
    "page_ms": ("A 64 KB page beside eight downloads, ms", 0, False),
    "down_cpu": ("Processor time for 1 GB down, seconds", 2, False),
    "up_cpu": ("Processor time for 1 GB up, seconds", 2, False),
    "many_cpu": ("Processor time for 1 GB in eight downloads, seconds", 2, False),
    "rest_mib": ("Memory at rest, MB", 1, False),
    "peak_mib": ("Memory with eight downloads, MB", 1, False),
    "open_mib": ("Memory with 500 connections open, MB", 1, False),
    "starting_mib": ("Memory while it starts, MB", 1, False),
    "start_ms": ("From start to the first byte, ms", 0, False),
}

# the first table's rows: the line, the number, and another name for it where it has one there
FIRST_TABLE = (
    (FIRST, "many_gbit", None),
    (FIRST, "down_gbit", None),
    (FIRST, "up_gbit", None),
    (FIRST, "page_ms", None),
    (FIRST, "down_cpu", None),
    (FIRST, "rest_mib", None),
    (FIRST, "peak_mib", None),
    (FIRST, "open_mib", None),
    (LISTS, "rest_mib", "Memory with a list of 1.8 million sites, MB"),
    (LISTS, "starting_mib", "Memory while that list loads, MB"),
    (FIRST, "start_ms", None),
    (LISTS, "start_ms", "From start to the first byte with that list, ms"),
)
FOLDED = ("down_gbit", "up_gbit", "page_ms", "down_cpu", "up_cpu", "many_cpu", "rest_mib", "peak_mib", "open_mib", "start_ms")
AGAINST_BEFORE = ("many_gbit", "down_gbit", "up_gbit", "down_cpu", "up_cpu", "peak_mib", "open_mib")


def middle(results, line, engine, number):
    """The median of the tries, or None. Memory is measured in MiB and told in MB."""
    tries = results.get(line, {}).get(engine, {}).get("tries", [])
    values = [float(t[number]) for t in tries if isinstance(t.get(number), (int, float)) and math.isfinite(t[number])]
    if not values:
        return None
    return statistics.median(values) * (1.048576 if number.endswith("_mib") else 1)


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
    say = []
    for number, best in (("many_gbit", max), ("down_cpu", min)):
        ours = middle(results, FIRST, COLUMNS[0], number)
        others = [v for v in (middle(results, FIRST, e, number) for e in COLUMNS[1:]) if v]
        if not ours or not others:
            return ""
        say.append(ours / best(others))
    faster, cost = say
    if faster < 1.1 or cost > 0.9:
        return ""
    return "On %s Ghostlane is %.1f times as fast as the next engine, and a gigabyte costs it %d %% of the processor time." % (
        speed_lines.LINES[FIRST][0], math.floor(faster * 10 + 1e-6) / 10, math.ceil(cost * 100 - 1e-6))


def table(head, rows):
    out = ["| " + " | ".join(head) + " |", "|" + " --- |" + " ---: |" * (len(head) - 1)]
    return "\n".join(out + ["| " + " | ".join(row) + " |" for row in rows])


def folded(title, parts):
    return ["<details><summary>%s</summary>" % title, ""] + parts + ["", "</details>", ""]


def by_line(results, lines, number, short):
    """A number's table, a row for every line."""
    name, digits, more = NUMBERS[number]
    rows = [[speed_lines.title(line)] + cells([middle(results, line, e, number) for e in COLUMNS], digits, more) for line in lines]
    return table([name] + short, rows)


def against_before(results, lines):
    """What changed since the release before, in per cent; nothing where it was not measured beside this one."""
    rows = []
    for line in lines:
        row = [speed_lines.title(line)]
        for number in AGAINST_BEFORE:
            now, before = (middle(results, line, e, number) for e in (COLUMNS[0], BEFORE))
            row.append("%+.0f %%" % ((now / before - 1) * 100) if now and before else DASH)
        if set(row[1:]) != {DASH}:
            rows.append([cell.replace("-", "−").replace("+0 %", "0 %").replace("−0 %", "0 %") for cell in row])
    return table(["Since the release before"] + [NUMBERS[n][0].rsplit(",", 1)[0] for n in AGAINST_BEFORE], rows) if rows else None


def card(version, run_url, results, engines):
    if middle(results, FIRST, COLUMNS[0], "many_gbit") is None:
        return None
    short = ["Ghostlane"] + [engines[e]["title"] for e in COLUMNS[1:]]
    names = ["Ghostlane %s" % version] + ["%s %s" % (engines[e]["title"], engines[e]["version"]) for e in COLUMNS[1:]]
    measured = [line for line in [*speed_lines.LINES, speed_lines.PLAIN] if middle(results, line, COLUMNS[0], "many_gbit") is not None]
    protocols = [line for line in measured if line != speed_lines.PLAIN]
    first = []
    for line, number, name in FIRST_TABLE:
        values = [middle(results, line, e, number) for e in COLUMNS]
        if values[0] is not None:
            first.append([name or NUMBERS[number][0]] + cells(values, *NUMBERS[number][1:]))
    parts = ["## How fast it is", ""]
    if headline(results):
        parts += [headline(results), ""]
    parts += [
        "Beside it are the three open engines many other clients are built on. Bold is the best in the row. An iPhone gives a VPN "
        "50 MB of memory and stops one that takes more.", "",
        table([speed_lines.LINES[FIRST][0]] + names, first), "",
        by_line(results, protocols, "many_gbit", short), "",
        "On a home connection every one of them is fast enough. What a phone feels there is the processor time: heat and battery.", "",
    ]
    if run_url is None:
        return "\n".join(parts).rstrip() + "\n"
    parts += [
        "**Run it yourself.** On a Linux computer with nothing else to do, about two hours, or ten minutes with `--quick`:", "",
        "```bash", "git clone --depth 1 https://github.com/%s" % REPO, "sudo python3 ghostlane/scripts/speed/speed.py run", "```", "",
        "Without a computer: fork the repository and start the workflow *Speed* on its Actions page. "
        "[The script](https://github.com/%s/blob/main/scripts/speed/speed.py), [the settings every engine gets]"
        "(https://github.com/%s/blob/main/scripts/speed/lines.py), [how it is measured](https://github.com/%s/blob/main/docs/speed.md) "
        "and [the run these numbers are from](%s); every single try is in `ghostlane-speed-results.json` below." % (REPO, REPO, REPO, run_url), "",
    ]
    more = []
    for number in FOLDED:
        more += [by_line(results, measured, number, short), ""]
    parts += folded("Every number by protocol", more[:-1])
    before = against_before(results, measured)
    if before:
        parts += folded("Against the release before", [
            before, "", "Speed: more is better. Processor time and memory: less is better. A few per cent either way is the measurement."])
    parts += folded("How it is measured", [
        "Again for every release, on GitHub's machines: the engine that is in every Ghostlane app, and the others' official builds for Linux, "
        "each set up as its documentation says, with nothing tuned. One program runs at a time and has one processor thread. The server is the "
        "official one of its kind on the same machine, so no network is in the numbers. What is carried is HTTPS, as nearly all of a person's "
        "traffic is. Each number is the middle one of several tries. Memory is what the engine itself holds. The list of 1.8 million sites is "
        "the largest one in the public [routing lists](https://github.com/%s) many people load, with the largest list of addresses beside it. "
        "%s: the engine does not have the protocol, or did not start here." % (engines[LISTS]["repo"], DASH)])
    return "\n".join(parts).rstrip() + "\n"


def read(files):
    """The lines of every results file, together."""
    results = {}
    for name in files:
        with open(name) as f:
            results.update(json.load(f)["lines"])
    return results


def main():
    if len(sys.argv) < 4:
        sys.exit(__doc__)
    with open(os.path.join(HERE, "engines.json")) as f:
        text = card(sys.argv[1], sys.argv[2], read(sys.argv[3:]), json.load(f))
    if text is None:
        sys.exit("no numbers for Ghostlane on %s: no table" % speed_lines.LINES[FIRST][0])
    print(text, end="")


if __name__ == "__main__":
    main()
