#!/usr/bin/env python3
"""The speed table of a release's page.

  card.py [--some] <version> <run url> <results.json>...

Reads what speed.py wrote, one file or several, and prints the section. Names and versions come from engines.json and
lines.py, and out of the results only numbers are taken, so nothing a measured program did can put a word on the page.
In a row the best number is bold, whoever it belongs to, and so is every other within three per cent of it. A line no
engine carried is left out, one that Ghostlane alone did not carry is not; without Ghostlane's numbers for the first
line, VLESS + Reality, there is no section for a release and the exit status is 1. --some is for a run of some lines
by hand: its section has what was measured.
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
VPN = speed_lines.VPN
LEVEL = 0.03  # two numbers this close are called equal
DASH = "–"
REPO = "ghostlane-project/ghostlane"
SITE = "https://ghostlane-project.github.io"  # where the documentation site draws the picture of every release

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
    "call_ms": ("A call's packet beside eight downloads, ms there and back (99 of 100 are faster)", 1, False),
    "open_cpu": ("Processor time for 1,000 new connections, seconds", 2, False),
    "far_page_ms": ("A 64 KB page from a server 40 ms away, ms", 0, False),
    "far_mbit": ("One download from there, Mbit/s of the line's 300", 0, True),
    "far_cpu": ("Processor time for 1 GB of it, seconds", 2, False),
}

# the first table's rows: the line, the number, and another name for it where it has one there
FIRST_TABLE = (
    (FIRST, "many_gbit", None),
    (FIRST, "down_gbit", None),
    (FIRST, "up_gbit", None),
    (FIRST, "page_ms", None),
    (FIRST, "call_ms", None),
    (FIRST, "far_page_ms", None),
    (FIRST, "far_mbit", None),
    (FIRST, "far_cpu", None),
    (FIRST, "down_cpu", None),
    (FIRST, "open_cpu", None),
    (FIRST, "rest_mib", None),
    (FIRST, "peak_mib", None),
    (FIRST, "open_mib", None),
    (LISTS, "rest_mib", "Memory with a list of 1.8 million sites, MB"),
    (LISTS, "starting_mib", "Memory while that list loads, MB"),
    (FIRST, "start_ms", None),
    (LISTS, "start_ms", "From start to the first byte with that list, ms"),
    (VPN, "many_gbit", "VPN mode: eight downloads at once, Gbit/s"),
    (VPN, "up_gbit", "VPN mode: upload, Gbit/s"),
    (VPN, "down_cpu", "VPN mode: processor time for 1 GB down, seconds"),
    (VPN, "peak_mib", "VPN mode: memory with eight downloads, MB"),
)
FOLDED = ("down_gbit", "up_gbit", "page_ms", "call_ms", "far_page_ms", "far_mbit", "far_cpu", "down_cpu", "up_cpu", "many_cpu", "open_cpu", "rest_mib", "peak_mib", "open_mib", "start_ms")
# the table of Ghostlane's own transports, a column for each: the number, its heading, digits and what it is multiplied by
OWN_TABLE = (("down_gbit", "One download, Mbit/s", 0, 1000), ("up_gbit", "Upload, Mbit/s", 0, 1000), ("many_gbit", "Eight downloads, Mbit/s", 0, 1000),
             ("down_cpu", "Processor time for 1 GB down, seconds", 2, 1), ("up_cpu", "Processor time for 1 GB up, seconds", 2, 1),
             ("peak_mib", "Memory with eight downloads, MB", 1, 1))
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
    return "On Linux, with one processor thread, Ghostlane is %.1f times as fast on %s as the next engine, and a gigabyte costs it %d %% of the processor time." % (
        math.floor(faster * 10 + 1e-6) / 10, speed_lines.LINES[FIRST][0], math.ceil(cost * 100 - 1e-6))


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


def own(results):
    """Ghostlane's own transports, or None where none was measured."""
    rows = []
    for line in speed_lines.OWN:
        values = [middle(results, line, COLUMNS[0], number) for number, *_ in OWN_TABLE]
        if any(value is not None for value in values):
            rows.append([speed_lines.title(line)] + [DASH if value is None else "%.*f" % (digits, value * times)
                                                     for value, (_, _, digits, times) in zip(values, OWN_TABLE)])
    return table(["Ghostlane's own"] + [name for _, name, _, _ in OWN_TABLE], rows) if rows else None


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


def carried(results, line, number="many_gbit"):
    """Whether any engine of the table has the number."""
    return any(middle(results, line, engine, number) is not None for engine in COLUMNS)


def picture(version, results):
    """The site's picture of this release, with the page behind it. It is drawn only when the site is published after
    the release, so the words under it and its own, for whoever does not see it, hold without it."""
    said = [(LISTS, "rest_mib", "memory with the large list %.1f MB"), (FIRST, "peak_mib", "memory with eight downloads %.1f MB"),
            (FIRST, "many_gbit", "eight downloads %.1f Gbit/s")]
    known = [words % value for value, words in ((middle(results, line, COLUMNS[0], number), words) for line, number, words in said) if value is not None]
    base = "%s/benchmarks-card/%s/card-en" % (SITE, version)
    return ['<a href="%s/benchmarks/">' % SITE,
            "<picture>",
            '<source media="(prefers-color-scheme: dark)" srcset="%s-dark.svg">' % base,
            '<img alt="Ghostlane %s: %s" src="%s-light.svg">' % (version, ", ".join(known), base),
            "</picture>",
            "</a>",
            "",
            "The [Benchmarks page](%s/benchmarks/) has the measurements as charts, release by release, and how to repeat them." % SITE,
            ""]


def card(version, run_url, results, engines, most=None, pictured=False):
    """The section. `most` is what the load moved with no engine between: one download, one upload, eight downloads.
    `pictured` is for a release's page."""
    short = ["Ghostlane"] + [engines[e]["title"] for e in COLUMNS[1:]]
    names = ["Ghostlane %s" % version] + ["%s %s" % (engines[e]["title"], engines[e]["version"]) for e in COLUMNS[1:]]
    measured = [line for line in [*speed_lines.LINES, VPN, speed_lines.PLAIN] if carried(results, line)]
    protocols = [line for line in measured if line in speed_lines.LINES]
    first = []
    for line, number, name in FIRST_TABLE:
        values = [middle(results, line, e, number) for e in COLUMNS]
        if any(value is not None for value in values):
            first.append([name or NUMBERS[number][0]] + cells(values, *NUMBERS[number][1:]))
    parts = ["## How fast it is", ""]
    if pictured and run_url:
        parts += picture(version, results)
    if headline(results):
        parts += [headline(results), ""]
    parts += ["Engines are compared here, the part of an app that carries the traffic. Ghostlane has one of its own, written in Rust, and it is the "
              "same in every Ghostlane app. The other three are the open ones many other clients are built on. Bold is the best in the row.", ""]
    if first:
        parts += [table([speed_lines.LINES[FIRST][0]] + names, first), ""]
    if protocols:
        parts += [by_line(results, protocols, "many_gbit", short), ""]
    if own(results):
        parts += ["Ghostlane also has transports of its own, which go through the servers of video calls. There is no other engine to hold them "
                  "against. What stands between, here on the same machine, has its part in the speed; the processor time and the memory are "
                  "the engine's alone.", "", own(results), ""]
    parts += [
        "On a home connection every one of them is fast enough; what is left to feel is the processor time. Compare across a row, "
        "not down a column: the rows were measured on different machines." if run_url else
        "On a home connection every one of them is fast enough; what is left to feel is the processor time.", "",
    ]
    if most:
        parts += ["With no engine between, the measuring program itself moved %.0f Gbit/s down, %.0f up and %.0f in eight downloads on the machine "
                  "of the first table. Speeds near that are equal; the processor time tells them apart." % tuple(most), ""]
    if run_url is None:
        return "\n".join(parts).rstrip() + "\n"
    parts += [
        "**Run it yourself.** On a Linux computer with nothing else to do, five minutes, or two hours without `--quick`:", "",
        "```bash", "git clone --depth 1 --branch v%s https://github.com/%s" % (version, REPO),
        "sudo python3 ghostlane/scripts/speed/speed.py run --version %s --quick" % version, "```", "",
        "Without a computer: fork the repository and start the workflow *Speed* on its Actions page. "
        "[The script](https://github.com/{0}/blob/v{1}/scripts/speed/speed.py), [the settings every engine gets]"
        "(https://github.com/{0}/blob/v{1}/scripts/speed/lines.py), [how it is measured](https://github.com/{0}/blob/v{1}/docs/speed.md) "
        "and [the run these numbers are from]({2}); every single try is in `ghostlane-speed-results.json` below.".format(REPO, version, run_url), "",
    ]
    if measured:
        more = []
        for number in FOLDED:
            more += [by_line(results, measured, number, short), ""]
        parts += folded("Every number by protocol", more[:-1])
    before = against_before(results, measured + [line for line in speed_lines.OWN if carried(results, line)])
    if before:
        parts += folded("Against the release before", [
            before, "", "Speed: more is better. Processor time and memory: less is better. One number that differs by up to a fifth may be the measurement: the same program differs that much from one run to the next."])
    parts += folded("How it is measured", [
        "Again for every release, on GitHub's machines: the source every Ghostlane app is built from, and the others, each in its own release "
        "for Linux and set up as its documentation says, with nothing tuned. One program runs at a time and has one processor thread. The server "
        "is the protocol's own one, or that of the engine most people serve it with. It stands in a network of its own on the same machine, as on another computer with a cable between, "
        "so no real line is in the numbers but in the two with a server 40 ms away: that line carries 300 Mbit/s and loses one packet of 200. What is carried is HTTPS, as nearly all of a "
        "person's traffic is. In VPN mode the system hands the engine the packets of programs that know of no proxy. "
        "Each number is the middle one of several tries. Memory is what the engine itself holds; inside a phone app any of "
        "them may be told to hold less, at the price of more work. A phone is not Linux on a server: some engines have ways through the kernel "
        "there that others do not, so take the order from here and not the numbers. The list of 1.8 million sites is the largest one in the "
        "public [routing lists](https://github.com/%s) many people load, with the largest list of addresses beside it, each engine reading it "
        "in the compact form its project has for that. %s: the engine does not have the protocol, or did not start here." % (engines[LISTS]["repo"], DASH)])
    return "\n".join(parts).rstrip() + "\n"


def read(files):
    """The lines of every results file, together."""
    results = {}
    for name in files:
        with open(name) as f:
            results.update(json.load(f)["lines"])
    return results


def ceiling(files):
    """What the load moved with no engine between, on the machine the first line was measured on, or None."""
    for name in files:
        with open(name) as f:
            found = json.load(f)
        if FIRST in found["lines"]:
            values = [(found.get("ceiling") or {}).get(n) for n in ("down_gbit", "up_gbit", "many_gbit")]
            return values if all(isinstance(v, (int, float)) and math.isfinite(v) for v in values) else None
    return None


def whole(version, run_url, files, engines, pictured=False):
    return card(version, run_url, read(files), engines, ceiling(files), pictured)


def main():
    args = sys.argv[1:]
    some = args[:1] == ["--some"]
    version, run_url, *files = args[some:] if len(args) - some > 2 else sys.exit(__doc__)
    if not some and middle(read(files), FIRST, COLUMNS[0], "many_gbit") is None:
        sys.exit("no numbers for Ghostlane on %s: no table" % speed_lines.LINES[FIRST][0])
    with open(os.path.join(HERE, "engines.json")) as f:
        text = whole(version, run_url, files, json.load(f), pictured=not some)
    print(text, end="")


if __name__ == "__main__":
    main()
