#!/usr/bin/env python3
"""The samples of scripts/ios-app-memory/run.sh, and their table.

  memory.py sample <leg> <pid> <udid> <seconds> <out-dir>
  memory.py table <dir> [<dir> ...]     each <dir> holds <leg>.csv; its name labels it
  memory.py selftest
"""
import csv
import os
import re
import subprocess
import sys
import time

EVERY = 10
# A leg ends early once it has run this long and its last FLAT_WINDOW moved less than FLAT_MB.
FLAT_AFTER = 300
FLAT_WINDOW = 180
FLAT_MB = 2.0
KINDS = ["footprint", "malloc", "graphics", "kotlin", "other"]
COLUMNS = ["t_s"] + [k + "_mb" for k in KINDS] + ["gc_epoch", "kotlin_live_mb", "log_lines", "readings"]
SIZE = r"\d+(?:\.\d+)?[KMGT]?"
UNITS = {"": 1.0 / (1 << 20), "K": 1.0 / 1024, "M": 1.0, "G": 1024.0, "T": 1024.0 * 1024}


def megabytes(text):
    unit = text[-1] if text[-1] in UNITS else ""
    return float(text[: len(text) - len(unit)]) * UNITS[unit]


def kind_of(region):
    if region.startswith("MALLOC"):
        return "malloc"
    if re.match(r"(IOSurface|IOAccelerator|IOKit|CoreAnimation|CG image)", region) or "(graphics)" in region:
        return "graphics"
    # Kotlin/Native tags its heap's pages 246.
    if region == "Memory Tag 246":
        return "kotlin"
    return None


def parse_vmmap(text):
    """MB by kind from `vmmap --summary`: the footprint, and each kind's dirty plus swapped."""
    found = re.search(r"^Physical footprint:\s+(%s)" % SIZE, text, re.M)
    if not found:
        raise ValueError("no physical footprint in vmmap's output")
    total = {kind: 0.0 for kind in KINDS}
    total["footprint"] = megabytes(found.group(1))
    # The first table is the regions'; it ends at its TOTAL line. A row is a name and
    # VIRTUAL RESIDENT DIRTY SWAPPED VOLATILE NONVOL EMPTY, then the region count.
    row = re.compile(r"^(\S.*?)\s+((?:%s\s+){7})\d+(?=\s|$)" % SIZE)
    inside = False
    rows = 0
    for line in text.splitlines():
        if line.startswith("REGION TYPE"):
            inside = True
            continue
        if not inside:
            continue
        if line.startswith("TOTAL"):
            break
        m = row.match(line)
        if not m:
            continue
        rows += 1
        sizes = m.group(2).split()
        kind = kind_of(m.group(1))
        if kind:
            total[kind] += megabytes(sizes[2]) + megabytes(sizes[3])
    if not rows:
        raise ValueError("no region rows in vmmap's output")
    total["other"] = total["footprint"] - total["malloc"] - total["graphics"] - total["kotlin"]
    return total


def probe_line(path):
    """The app's last report of its own collector, or blanks."""
    try:
        with open(path, errors="replace") as f:
            lines = [l for l in f if l.startswith("probe ")]
    except OSError:
        lines = []
    if not lines:
        return {}
    return dict(re.findall(r"(\w+)=(-?\d+)", lines[-1]))


def vmmap(pid):
    errors = []
    for command in (["vmmap", "--summary", str(pid)], ["sudo", "-n", "vmmap", "--summary", str(pid)]):
        done = subprocess.run(command, capture_output=True, text=True, timeout=120)
        if done.returncode == 0:
            return done.stdout
        errors.append(done.stderr.strip()[-500:])
    raise RuntimeError("vmmap failed: " + " / ".join(errors))


def alive(pid):
    return subprocess.run(["ps", "-p", str(pid)], capture_output=True).returncode == 0


def sample(leg, pid, udid, seconds, out):
    start = time.monotonic()
    rows = []
    shot = False
    with open(os.path.join(out, leg + ".csv"), "w", newline="") as f:
        writer = csv.DictWriter(f, COLUMNS)
        writer.writeheader()
        for step in range(1, seconds // EVERY + 1):
            time.sleep(max(0.0, start + step * EVERY - time.monotonic()))
            if not alive(pid):
                sys.exit("FAIL %s: the app is gone at %d s" % (leg, step * EVERY))
            text = vmmap(pid)
            t = int(round(time.monotonic() - start))
            # Before it is read: a vmmap this cannot parse is then in the artifact.
            with open(os.path.join(out, leg + ".vmmap-last.txt"), "w") as raw:
                raw.write(text)
            mb = parse_vmmap(text)
            probe = probe_line(os.path.join(out, leg + ".out"))
            row = {kind + "_mb": "%.1f" % mb[kind] for kind in KINDS}
            row["t_s"] = t
            row["gc_epoch"] = probe.get("gcEpoch", "")
            live = int(probe.get("heapBytes", -1))
            row["kotlin_live_mb"] = "%.1f" % (live / (1 << 20)) if live >= 0 else ""
            row["log_lines"] = probe.get("logLines", "")
            row["readings"] = probe.get("readings", "")
            writer.writerow(row)
            f.flush()
            print("%s %s" % (leg, " ".join("%s=%s" % (k, row[k]) for k in COLUMNS)), flush=True)
            rows.append((t, mb["footprint"]))
            # What vmmap said in full, to check the kinds against: first, two minutes, last (above).
            for name, wanted in (("first", step == 1), ("2min", step == 120 // EVERY)):
                if wanted:
                    with open(os.path.join(out, "%s.vmmap-%s.txt" % (leg, name)), "w") as raw:
                        raw.write(text)
            if not shot and t >= 30:
                shot = True
                subprocess.run(["xcrun", "simctl", "io", udid, "screenshot", os.path.join(out, leg + ".png")],
                               capture_output=True, timeout=60)
            if flat(rows):
                print("%s: flat, ended at %d s" % (leg, t))
                break
    # A screen that is not there measures nothing: the app must have reported,
    # and a connected home screen reads the counters every second.
    last = probe_line(os.path.join(out, leg + ".out"))
    if not last:
        sys.exit("FAIL %s: the app never reported" % leg)
    if leg != "idle" and int(last.get("readings", 0)) < 10:
        sys.exit("FAIL %s: the home screen read the counters %s times" % (leg, last.get("readings")))


def flat(rows):
    if not rows or rows[-1][0] < FLAT_AFTER:
        return False
    window = [mb for t, mb in rows if t >= rows[-1][0] - FLAT_WINDOW]
    return max(window) - min(window) < FLAT_MB


def slope_per_minute(points):
    """Least squares over (seconds, MB), in MB a minute; None with fewer than two."""
    if len(points) < 2:
        return None
    mean_t = sum(t for t, _ in points) / len(points)
    mean_v = sum(v for _, v in points) / len(points)
    spread = sum((t - mean_t) ** 2 for t, _ in points)
    if not spread:
        return None
    return 60.0 * sum((t - mean_t) * (v - mean_v) for t, v in points) / spread


def table(dirs):
    print("| run | leg | kind (MB) | start | 2 min | end | MB/min after 2 min | ran (s) |")
    print("|---|---|---|---:|---:|---:|---:|---:|")
    for d in dirs:
        label = os.path.basename(os.path.normpath(d))
        for leg in ("home", "idle", "logs", "gc"):
            path = os.path.join(d, leg + ".csv")
            if not os.path.exists(path):
                print("| %s | %s | not run | | | | | |" % (label, leg))
                continue
            with open(path) as f:
                rows = list(csv.DictReader(f))
            if not rows:
                print("| %s | %s | no samples | | | | | |" % (label, leg))
                continue
            for kind in KINDS + ["kotlin_live"]:
                points = [(int(r["t_s"]), float(r[kind + "_mb"])) for r in rows if r[kind + "_mb"]]
                if not points:
                    continue
                two = [v for t, v in points if t >= 120]
                slope = slope_per_minute([p for p in points if p[0] >= 120])
                print("| %s | %s | %s | %.1f | %s | %.1f | %s | %s |" % (
                    label, leg, kind, points[0][1], "%.1f" % two[0] if two else "",
                    points[-1][1], "" if slope is None else "%+.2f" % slope, rows[-1]["t_s"]))


def selftest():
    text = """Process:         MemoryProbe [1]
Physical footprint:         135.5M
Physical footprint (peak):  140.0M
----

                                VIRTUAL RESIDENT    DIRTY  SWAPPED VOLATILE   NONVOL    EMPTY   REGION
REGION TYPE                        SIZE     SIZE     SIZE     SIZE     SIZE     SIZE     SIZE    COUNT (non-coalesced)
===========                     ======= ========    =====  ======= ========   ======    =====  =======
IOAccelerator (graphics)          20.0M    10.0M    10.0M       0K       0K       0K       0K        4
IOSurface                          8.0M     8.0M     6.0M     2.0M       0K       0K       0K        2
MALLOC_SMALL                      64.0M    30.0M    20.0M    4096K       0K       0K       0K        8         see MALLOC ZONE table below
Memory Tag 246                    32.0M    16.0M    16.0M       0K       0K       0K       0K        3
__TEXT                           200.0M   100.0M       0K       0K       0K       0K       0K      500
===========                     ======= ========    =====  ======= ========   ======    =====  =======
TOTAL                            324.0M   164.0M    52.0M     6.0M       0K       0K       0K      517

                                 VIRTUAL   RESIDENT      DIRTY
MALLOC ZONE                         SIZE       SIZE       SIZE
MallocDefaultZone                  64.0M      30.0M      20.0M
"""
    got = parse_vmmap(text)
    assert got == {"footprint": 135.5, "malloc": 24.0, "graphics": 18.0, "kotlin": 16.0, "other": 77.5}, got
    assert megabytes("1.5G") == 1536.0 and megabytes("512K") == 0.5
    assert abs(slope_per_minute([(120, 10.0), (180, 13.0), (240, 16.0)]) - 3.0) < 1e-9
    assert not flat([(290, 1.0)]) and flat([(150, 1.0), (300, 2.0)]) and not flat([(150, 1.0), (300, 9.0)])
    print("ok")


if __name__ == "__main__":
    command, args = sys.argv[1], sys.argv[2:]
    if command == "sample":
        sample(args[0], int(args[1]), args[2], int(args[3]), args[4])
    elif command == "table":
        table(args)
    elif command == "selftest":
        selftest()
    else:
        sys.exit(__doc__)
