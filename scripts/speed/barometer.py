#!/usr/bin/env python3
"""Whether a new Ghostlane is faster or slower than the release before it, for us: the summary of the speed job.

  barometer.py <results.json>...

speed.py measured both engines in turn on one machine, so the machine is not in the difference. Something is called
worse only when even the best of the new tries is behind the middle one of the old, and the middle ones are more than
eight per cent apart; better the same way round. A line is called broken when the new engine failed on it and the old
one, or another project's, did not. With GITHUB_OUTPUT set, `broken` is written there: the release stops on it. Worse
stops nothing: a person looks at it.
"""
import os
import statistics
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import card  # noqa: E402
import lines as speed_lines  # noqa: E402

NEW, OLD = card.COLUMNS[0], card.BEFORE
APART = 0.08


def values(results, line, engine, number):
    return [t[number] for t in results.get(line, {}).get(engine, {}).get("tries", []) if isinstance(t.get(number), (int, float))]


def judge(new, old, more):
    """What the new tries are against the old: the change of the middle one, and "worse", "better" or nothing."""
    change = statistics.median(new) / statistics.median(old) - 1
    if abs(change) <= APART:
        return change, ""
    if (change < 0) == more:
        behind = max(new) < statistics.median(old) if more else min(new) > statistics.median(old)
        return change, "worse" if behind else ""
    ahead = min(new) > statistics.median(old) if more else max(new) < statistics.median(old)
    return change, "better" if ahead else ""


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


def summary(results):
    """The text, and whether something is broken."""
    rows, counts = [], {"worse": 0, "better": 0}
    for line in results:
        for number, (name, digits, more) in card.NUMBERS.items():
            new, old = values(results, line, NEW, number), values(results, line, OLD, number)
            if len(new) < 2 or len(old) < 2 or not statistics.median(old):
                continue
            change, word = judge(new, old, more)
            if word:
                counts[word] += 1
                scale = 1.048576 if number.endswith("_mib") else 1
                rows.append([speed_lines.title(line), name, "%.*f" % (digits, statistics.median(old) * scale),
                             "%.*f" % (digits, statistics.median(new) * scale), "%+.0f %%" % (change * 100), word])
    gone = broken(results)
    parts = ["## Against the release before", ""]
    parts += ["**%s: %s** (%d of its tries failed, %d carried). Another engine carries it here." % (
        "Broken" if bad else "Failed once", speed_lines.title(line), failed, carried) for line, failed, carried, bad in gone]
    if gone:
        parts.append("")
    if rows:
        rows.sort(key=lambda row: row[5] != "worse")
        parts += ["%d worse, %d better." % (counts["worse"], counts["better"]), "",
                  card.table(["Line", "What", "Before", "Now", "Change", ""], rows)]
    elif any(values(results, line, OLD, "start_ms") for line in results):
        parts.append("Nothing changed by more than the measurement does.")
    else:
        parts.append("The release before was not measured beside this one.")
    return "\n".join(parts) + "\n", any(bad for *_, bad in gone)


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    text, stop = summary(card.read(sys.argv[1:]))
    print(text, end="")
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a") as f:
            f.write("broken=%s\n" % str(stop).lower())


if __name__ == "__main__":
    main()
