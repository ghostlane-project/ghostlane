#!/usr/bin/env python3
"""Whether a new Ghostlane is as fast as it has to be: the summary of the speed job, and what holds a release.

  barometer.py [--version 1.0.N] <results.json>... [--again <again.json>...]
  barometer.py --suspects <results.json>...

The rule: no number of a release is worse than the release before it had, nor than another engine has. speed.py
measured them all in turn on one machine, so the machine is not in the difference.

A number is behind when even the best of the new tries is behind the middle one it is held against, and the middle ones
are more than three per cent apart. One measurement can be wrong, so --suspects names what is to be measured once more
(the lines, a space, the engines; nothing when nothing is behind), and only what is behind both times holds the release.
What is not measured again stays as it was found. accepted.json has the numbers that one version may have worse, each
with the reason.

A line is called broken when the new engine failed on it and the one before, or another project's, did not, or when it
carried the line and has no number for something another engine has there: a call it does not carry looks so. With
GITHUB_OUTPUT set, `broken` and `worse` are written there: the release stops on either.
"""
import argparse
import json
import os
import statistics
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import card  # noqa: E402
import lines as speed_lines  # noqa: E402

NEW, OLD = card.COLUMNS[0], card.BEFORE
OTHERS = card.COLUMNS[1:]
APART = 0.03


def values(results, line, engine, number):
    return [t[number] for t in results.get(line, {}).get(engine, {}).get("tries", []) if isinstance(t.get(number), (int, float))]


def judge(new, old, more):
    """What the new tries are against the old: the change of the middle one, and "worse", "better" or nothing."""
    middle = statistics.median(old)
    change = statistics.median(new) / middle - 1
    if abs(change) <= APART:
        return change, ""
    if (change < 0) == more:
        behind = max(new) < middle if more else min(new) > middle
        return change, "worse" if behind else ""
    ahead = min(new) > middle if more else max(new) < middle
    return change, "better" if ahead else ""


def changes(results, every=False):
    """{(line, number, the engine it is held against): (its middle, ours, the change, the word)}: the release before in
    every number, and of the others the best one in it, or every one."""
    out = {}
    for line in results:
        for number, (_, _, more) in card.NUMBERS.items():
            new = values(results, line, NEW, number)
            if len(new) < 2:
                continue
            known = {name: tries for name in (OLD, *OTHERS) for tries in [values(results, line, name, number)]
                     if len(tries) > 1 and statistics.median(tries)}
            others = [name for name in OTHERS if name in known]
            best = (max if more else min)(others, key=lambda name: statistics.median(known[name])) if others else None
            for name in known:
                if every or name in (OLD, best):
                    change, word = judge(new, known[name], more)
                    out[line, number, name] = (statistics.median(known[name]), statistics.median(new), change, word)
    return out


def behind(found):
    return [what for what, (*_, word) in found.items() if word == "worse"]


def held(found, again, accepted=()):
    """What holds the release: behind in the first measurement, and in the second one too where there is one."""
    out = []
    for line, number, name in behind(found):
        second = again.get((line, number, name))
        if (second is None or second[3] == "worse") and "%s %s" % (line, number) not in accepted:
            out.append((line, number, name))
    return out


def broken(results):
    """The lines the new engine failed on while another engine carried them: how many of its tries failed, how many
    carried, and whether that is broken. One failure among tries that carried is told and holds nothing."""
    out = []
    for line, table in results.items():
        failed, carried = table.get(NEW, {}).get("failed", 0), len(table.get(NEW, {}).get("tries", []))
        others = [e for name, e in table.items() if name != NEW and e.get("tries") and not e.get("failed")]
        if (failed or not carried) and others:
            out.append((line, failed, carried, failed > 1 or not carried))
    return out


def lacking(results):
    """[(line, number, who has it)]: what the new engine has no number for on a line it carried, and another engine has."""
    out = []
    for line, table in results.items():
        if len(table.get(NEW, {}).get("tries", [])) < 2:
            continue  # told by broken()
        for number in card.NUMBERS:
            if not values(results, line, NEW, number):
                has = [name for name in (OLD, *OTHERS) if len(values(results, line, name, number)) > 1]
                out += [(line, number, name) for name in has[:1]]
    return out


def rows(found, again, stops, accepted, names):
    """The table's rows for the engines of `names`, what holds the release first."""
    out = []
    for (line, number, name), (was, now, change, word) in found.items():
        if name not in names or not word or (word == "better" and name != OLD):
            continue
        if word == "worse":
            if (line, number, name) in stops:
                word = "**worse**" + ("" if (line, number, name) in again else ", not measured again")
            elif "%s %s" % (line, number) in accepted:
                word = "worse, accepted: " + accepted["%s %s" % (line, number)]
            else:
                word = "not the second time (%+.0f %%)" % (again[line, number, name][2] * 100)
        title, digits, _ = card.NUMBERS[number]
        scale = 1.048576 if number.endswith("_mib") else 1
        numbers = ["%.*f" % (digits, value * scale) for value in (was, now)]
        if numbers[0] == numbers[1]:
            numbers = ["%.*f" % (digits + 1, value * scale) for value in (was, now)]
        out.append([speed_lines.title(line), title] + ([] if names == (OLD,) else [name]) + numbers + ["%+.0f %%" % (change * 100), word])
    out.sort(key=lambda row: (not row[-1].startswith("**"), row[-1] == "better"))
    return out


def summary(results, again=None, accepted=None):
    """The text, whether something is broken, and whether something is worse."""
    found, second, accepted = changes(results), changes(again or {}, every=True), accepted or {}
    stops = held(found, second, accepted)
    gone = broken(results)
    none = [(line, number, name) for line, number, name in lacking(results)
            if not values(again or {}, line, NEW, number) and "%s %s" % (line, number) not in accepted]
    parts = ["## Against the release before", ""]
    parts += ["**%s: %s** (%d of its tries failed, %d carried). Another engine carries it here." % (
        "Broken" if bad else "Failed once", speed_lines.title(line), failed, carried) for line, failed, carried, bad in gone]
    parts += ["**No number: %s, %s.** %s has one here." % (speed_lines.title(line), card.NUMBERS[number][0], name) for line, number, name in none]
    if gone or none:
        parts.append("")
    against = rows(found, second, stops, accepted, (OLD,))
    if against:
        parts += ["%d worse, %d better." % (sum(name == OLD for *_, name in stops), sum(row[-1] == "better" for row in against)), "",
                  card.table(["Line", "What", "Before", "Now", "Change", ""], against)]
    elif any(name == OLD for *_, name in found):
        parts.append("Nothing changed by more than the measurement does.")
    else:
        parts.append("The release before was not measured beside this one.")
    against = rows(found, second, stops, accepted, OTHERS)
    if against:
        parts += ["", "## Behind another engine", "", card.table(["Line", "What", "Engine", "Its", "Ours", "Change", ""], against)]
    if stops:
        parts += ["", "**%d numbers are worse than they may be.** A release does not go out like this (docs/speed.md)." % len(stops)]
    return "\n".join(parts) + "\n", bool(none) or any(bad for *_, bad in gone), bool(stops)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("results", nargs="+")
    parser.add_argument("--again", nargs="*", default=[], help="what the second measurement of the suspects wrote")
    parser.add_argument("--suspects", action="store_true")
    parser.add_argument("--version", default="", help="the release being made: what accepted.json has for it is let through")
    args = parser.parse_args()
    if args.suspects:
        results = card.read(args.results)
        suspects = behind(changes(results)) + lacking(results)
        if suspects:
            print(",".join(dict.fromkeys(line for line, *_ in suspects)), ",".join(dict.fromkeys([NEW] + [name for *_, name in suspects])))
        return
    with open(os.path.join(HERE, "accepted.json")) as f:
        accepted = json.load(f).get(args.version, {})
    text, stop, worse = summary(card.read(args.results), card.read(args.again) if args.again else None, accepted)
    print(text, end="")
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a") as f:
            f.write("broken=%s\nworse=%s\n" % (str(stop).lower(), str(worse).lower()))


if __name__ == "__main__":
    main()
