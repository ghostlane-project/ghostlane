#!/usr/bin/env bash
# The file of the long measurement (scripts/speed/series_page.py), out of made-up results: its shape, who is ahead
# by the rule, and that nothing a result says but its numbers gets into the names. And what series.py measures, the lines
# it is asked for and the rows it writes, are those series_page.py reads.
#
#   scripts/p6-tests/speed-series.sh
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
exec python3 -I -B - "$root" <<'PY'
import json, os, subprocess, sys, tempfile
root = sys.argv[1]
script = os.path.join(root, "scripts/speed/series_page.py")


def series(gbit, mib, wait):
    rows = lambda at: [[at + i / 10, gbit, 1.0, mib, wait] for i in range(1, 41)]
    return {"rest": rows(0), "down": rows(5), "up": rows(10), "many": rows(15), "after": rows(20),
            "pages": [[15 + i / 10, 1.0, wait] for i in range(40)],
            "open": [[30 + i / 10, i, mib * 2] for i in range(40)]}


def engine(gbit, mib, wait, starts):
    return {"tries": [{"starts": starts, "series": series(gbit, mib, wait)}] * 2, "failed": 0, "error": None}


results = {"machine": "made up", "lines": {"reality": {
    "ghostlane": engine(20.0, 5.0, 2.0, [10.0, 11.0]),
    "previous": engine(20.1, 5.0, 2.0, [10.0, 11.0]),
    "singbox": engine(10.0, 20.0, 8.0, [30.0, 31.0]),
    "xray": engine(20.2, 10.0, 4.0, [20.0, 21.0]),
    "mihomo": {"tries": [], "failed": 2, "error": "<b>no</b>"},
    "stranger": engine(99.0, 1.0, 1.0, [1.0]),
}, "nonsense": {"ghostlane": engine(1.0, 1.0, 1.0, [1.0])}}}

with tempfile.TemporaryDirectory() as work:
    given, out = work + "/results.json", work + "/series.json"
    with open(given, "w") as f:
        json.dump(results, f)
    said = subprocess.run([sys.executable, "-I", "-B", script, "--version", "1.0.900", "--previous", "1.0.899",
                           "--out", out, given], check=True, capture_output=True, text=True).stdout
    with open(out) as f:
        data = json.load(f)

assert data["version"] == "1.0.900", data["version"]
assert data["engines"]["ghostlane"] == "1.0.900" and data["engines"]["previous"] == "1.0.899"
assert set(data["engines"]) == {"ghostlane", "singbox", "xray", "mihomo", "previous"}
assert [p["id"] for p in data["lines"]] == ["reality"], "an unknown line gets in"
one = data["lines"][0]
assert one["name"] == "VLESS + Reality" and set(one["e"]) == {"0", "1", "2", "4"}, one["e"].keys()
assert "<b>" not in json.dumps(data)
cells = one["map"]
# twice the memory of xray: ahead of it, the strongest other, by two; 1 % under it in speed: level
assert cells["mem"]["best"][0] == 2 and cells["mem"]["best"][2] == 2.0 and cells["mem"]["best"][3] == 1.0, cells["mem"]
assert abs(cells["mem"]["now"] - 5.0 * 1.048576) < 0.01, "memory is told in MB"
assert cells["down"]["best"][2] < 1.0 and cells["down"]["before"][0] == 4
assert set(one["e"]["0"][0]) == {"s", "d", "u", "m", "p", "g", "o"}
assert one["e"]["0"][0]["d"][0][:2] == [0.5, 20.0], one["e"]["0"][0]["d"][0]
assert "against the strongest other: 11 cells" in said and "0 behind" in said, said
print("ok: series_page.py")

sys.path.insert(0, os.path.join(root, "scripts/speed"))
import time  # noqa: E402

import series  # noqa: E402
import series_page  # noqa: E402

assert series.lines("") == list(series_page.LINES) and series.lines(" relay,vpn ") == ["vpn", "relay"]
try:
    series.lines("vpn,nope")
    raise AssertionError("a line that is none is taken")
except SystemExit as said:
    assert "nope" in str(said)


class Group:
    cpu_seconds = staticmethod(time.process_time)
    own_mib = staticmethod(lambda: 3.0)


class Load(series.Watched):
    def __init__(self):
        self.last, self.waited, self.moved = [time.monotonic(), None], [0.02, 0.0], [10 ** 9, 0]


zero = time.monotonic()
rows = series.watch(Group, Load(), 0.25, zero)
assert 2 <= len(rows) <= 4 and all(len(row) == 5 for row in rows), rows
assert rows[0][3] == 3.0 and rows[0][4] >= 20.0, "a wait that is not over counts: %s" % rows[0]
assert series_page.joined(rows, 2)[0][1] == 0.0, "nothing moved"
print("ok: series.py")
PY
