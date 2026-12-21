"""The iOS benchmark's report.

  report.py env <out.json> [key=value ...]
      what the machine and the tools are, for the report; run on the Mac
      that measured. Extra key=value pairs are kept as given.
  report.py render <dir> <out-prefix>
      reads <dir>/results.jsonl (run-engines.sh), <dir>/env.json,
      <dir>/sizes-*.json (sizes.py), <dir>/pins-go.txt and writes
      <out-prefix>.json (all of it, every repeat) and <out-prefix>.md.

Every figure in the tables is the median of the repeats with the smallest and
the largest after it, or says that fewer runs than the repeats were ok.
"""

import glob
import json
import os
import re
import statistics
import subprocess
import sys

MIB = 1 << 20
GIB = 1 << 30
ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))


def sh(*cmd):
    try:
        return subprocess.run(cmd, capture_output=True, text=True, timeout=30).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return ""


def env(args):
    out = {
        "chip": sh("sysctl", "-n", "machdep.cpu.brand_string"),
        "cpus": sh("sysctl", "-n", "hw.ncpu"),
        "memory_bytes": sh("sysctl", "-n", "hw.memsize"),
        "model": sh("sysctl", "-n", "hw.model"),
        "macos": sh("sw_vers", "-productVersion") + " (" + sh("sw_vers", "-buildVersion") + ")",
        "xcode": " ".join(sh("xcodebuild", "-version").split("\n")),
        "swift": sh("xcrun", "swiftc", "--version").split("\n")[0],
        "python": sys.version.split()[0],
        "runner_image": os.environ.get("ImageOS", "") + " " + os.environ.get("ImageVersion", ""),
        "runner_name": os.environ.get("RUNNER_NAME", ""),
    }
    for pair in args[1:]:
        k, _, v = pair.partition("=")
        out[k] = v
    with open(args[0], "w", encoding="utf-8") as f:
        json.dump(out, f, indent=1)
    print(json.dumps(out, indent=1))


def load_lines(path):
    if not os.path.exists(path):
        return []
    with open(path, encoding="utf-8") as f:
        return [json.loads(line) for line in f if line.strip()]


def stat(values):
    values = sorted(v for v in values if v is not None)
    if not values:
        return None
    p90 = values[min(len(values) - 1, int(round(0.9 * (len(values) - 1) + 0.4999)))]
    return {"median": statistics.median(values), "min": values[0], "max": values[-1], "p90": p90, "n": len(values)}


def fmt(s, digits=1, scale=1.0, expected=None, p90=False):
    if s is None:
        return "n/a"
    f = f"{{:.{digits}f}}"
    text = f.format(s["median"] / scale)
    if p90:
        text += f" (p90 {f.format(s['p90'] / scale)}; {f.format(s['min'] / scale)} to {f.format(s['max'] / scale)}; n {s['n']})"
    elif s["n"] > 1 or s["min"] != s["max"]:
        text += f" ({f.format(s['min'] / scale)} to {f.format(s['max'] / scale)})"
    if expected and not p90 and s["n"] < expected:
        text += f" [{s['n']} of {expected}]"
    return text


def phase_of(run, name):
    for ph in run["phases"]:
        if ph["phase"] == name and ph["ok"]:
            return ph
    return None


def runs_of(runs, core, line, kind):
    return [r for r in runs if r["core"] == core and r["line"] == line and r["kind"] == kind and r["ok"]]


def pick(runs, core, line, kind, phase, key):
    out = []
    for r in runs_of(runs, core, line, kind):
        ph = phase_of(r, phase)
        if ph and ph.get(key) is not None:
            out.append(ph[key])
    return out


PHASES = (("down", "one stream, 512 MiB down"), ("up", "one stream, 512 MiB up"),
          ("pdown", "8 streams x 64 MiB down"), ("pup", "8 streams x 64 MiB up"))
SATURATED = 0.9  # a process using this share of one CPU is taken to be at its limit


def verdict(runs, core, line, phase):
    """'host', 'server', 'generator' or 'server and generator': what limited a phase, from the median shares."""
    sh = {}
    for key in ("host", "xray", "page", "generator"):
        v = stat(pick(runs, core, line, "seq", phase, "share_" + key))
        sh[key] = v["median"] if v else None
    if sh["host"] is None or sh["generator"] is None:
        return "unknown", sh
    server = max(x for x in (sh["xray"], sh["page"]) if x is not None) if (sh["xray"] is not None or sh["page"] is not None) else 0
    if sh["host"] >= SATURATED:
        return "host", sh
    srv, gen = server >= SATURATED, sh["generator"] >= SATURATED
    if srv and gen:
        return "server and generator", sh
    if srv:
        return "server", sh
    if gen:
        return "generator", sh
    return "none saturated", sh


def rows_for_line(runs, line, cores):
    """[(label, {core: stat}, scale, digits, direction, p90, phase)] for one line; direction is 'low', 'high' or None."""
    rows = []

    def add(label, getter, scale=1.0, digits=1, direction="low", p90=False, phase=None):
        rows.append((label, {c: stat(getter(c)) for c in cores}, scale, digits, direction, p90, phase))

    def starts(key):
        return lambda c: [r[key] for r in runs if r["core"] == c and r["line"] == line and key in r and r["ok"] and (r["kind"] == "start" or c == "before")]

    add("Engine start in the host (ms; median, p90, range, n)", starts("engine_start_ms"), 1.0, 1, "low", True)
    add("Process spawn to ready (ms; median, p90, range, n)", starts("spawn_to_ready_ms"), 1.0, 0, "low", True)
    add("Footprint after 20 s at rest (MiB)", lambda c: pick(runs, c, line, "seq", "idle", "footprint_end"), MIB)
    add("Resident size at rest, highest sampled (MiB)", lambda c: pick(runs, c, line, "seq", "idle", "resident_max_sampled"), MIB)
    add("Idle CPU over the 20 s of rest (user + system, ms)", lambda c: pick(runs, c, line, "seq", "idle", "cpu_ms"), 1.0, 0)
    add("Idle wakeups over the rest, package idle exits", lambda c: pick(runs, c, line, "seq", "idle", "wakeups_pkg_idle"), 1.0, 0)
    add("Idle wakeups over the rest, interrupts", lambda c: pick(runs, c, line, "seq", "idle", "wakeups_interrupt"), 1.0, 0)
    for name, label in PHASES:
        add(f"Peak footprint sampled during the phase, {label} (MiB)", lambda c, n=name: pick(runs, c, line, "seq", n, "footprint_peak_sampled"), MIB)
        add(f"Footprint 10 s after the phase, {label} (MiB; 2 s in the run before)", lambda c, n=name: pick(runs, c, line, "seq", n, "footprint_settled"), MIB)
        add(f"Throughput, {label} (Mbit/s)", lambda c, n=name: pick(runs, c, line, "seq", n, "mbit_s"), 1.0, 0, "high", False, name)
        add(f"CPU of the host, {label} (user + system s per GiB)", lambda c, n=name: pick(runs, c, line, "seq", n, "cpu_s_per_gib"), 1.0, 2)
    add("Peak footprint over the whole sequence (MiB; one process: rest, 512 down, 512 up, 8x64 down, 8x64 up)",
        lambda c: [r["lifetime_peak_footprint"] for r in runs_of(runs, c, line, "seq")], MIB)
    add("Footprint at the end of the sequence (MiB)", lambda c: [r["footprint_now"] for r in runs_of(runs, c, line, "seq")], MIB)
    return rows


def load_baseline():
    path = os.path.join(os.path.dirname(__file__), "baseline-rust-50695425213.json")
    if not os.path.exists(path):
        return None
    with open(path, encoding="utf-8") as f:
        return json.load(f)


TITLES = {"reality": "VLESS + Reality, TCP, Vision", "hysteria2": "Hysteria 2", "xhttp": "VLESS + Reality, XHTTP"}
TAGS = {"server": "limited by the server", "generator": "limited by the generator", "server and generator": "limited by the server and the generator"}


def render_engines(runs, lines, out):
    if not runs:
        out.append("No engine run was recorded.\n")
        return
    base = load_baseline()
    base_runs = [dict(r, core="before") for r in base["engine_runs"]] if base else []
    cores = ("go", "before", "rust", "rust-phone")
    flagged = {}   # (line, label) -> the cores whose cell is limited by something else than the host
    worse_far, worse_near = [], []
    for line in lines:
        out.append(f"#### Line `{line}`: {TITLES.get(line, line)}\n")
        out.append("| Reading | Go cores of v1.0.472 | Rust before (the run before, core a2cd2d04) | Rust now (desktop runtime shape) | Rust now, phone profile |")
        out.append("|---|---|---|---|---|")
        rows = rows_for_line(runs + base_runs, line, cores)
        for label, st, scale, digits, direction, p90, phase in rows:
            cells = []
            for c in cores:
                text = fmt(st[c], digits, scale, None, p90)
                if phase and c != "before":
                    v, _ = verdict(runs, c, line, phase)
                    if v in TAGS:
                        text += f" [{TAGS[v]}]"
                        flagged.setdefault((line, label), set()).add(c)
                cells.append(text)
            out.append(f"| {label} | " + " | ".join(cells) + " |")
        out.append("")
        # the limit table
        out.append(f"Limit of each throughput phase, `{line}`: the CPU of each process over the phase as a share of one CPU "
                   f"(median of the repeats). A phase is limited by the server or by the generator when that process is at "
                   f"{SATURATED:.1f} of one CPU or more and the core's host is below it; such a throughput is not compared.\n")
        out.append("| Phase | Core | Host | Xray server | Page | Load generator | Verdict |")
        out.append("|---|---|---|---|---|---|---|")
        for name, label in PHASES:
            for c in ("rust", "rust-phone", "go"):
                v, sh = verdict(runs, c, line, name)
                f = lambda x: "n/a" if x is None else f"{x:.2f}"  # noqa: E731
                out.append(f"| {label} | {c} | {f(sh.get('host'))} | {f(sh.get('xray'))} | {f(sh.get('page'))} | {f(sh.get('generator'))} | {TAGS.get(v, v)} |")
        out.append("")
        # the two lists
        gokey = "go"
        for variant in ("rust", "rust-phone"):
            for label, st, scale, digits, direction, p90, phase in rows:
                r, g = st.get(variant), st.get(gokey)
                if not r or not g or direction is None or "Process spawn" in label:
                    continue
                if phase and ({variant, gokey} & flagged.get((line, label), set())):
                    continue
                behind = r["median"] < g["median"] if direction == "high" else r["median"] > g["median"]
                if not behind:
                    continue
                far = r["max"] < g["min"] if direction == "high" else r["min"] > g["max"]
                item = f"- `{line}`, {variant}: {label}: Rust {fmt(r, digits, scale, None, p90)}, Go {fmt(g, digits, scale, None, p90)}"
                (worse_far if far else worse_near).append(item)
    out.append("#### Cells where the Rust core is worse than the Go cores, beyond the repeats' range\n")
    out.extend(worse_far or ["- none."])
    out.append("")
    out.append("#### Cells where the Rust core is worse on the medians, with the ranges overlapping\n")
    out.extend(worse_near or ["- none."])
    out.append("")
    render_profile(runs, lines, out)
    render_accounts(runs, lines, out)
    render_start_timeline(runs, lines, out)
    render_evidence(runs, lines, out)
    render_trim(runs, lines, out)


def render_profile(runs, lines, out):
    out.append("#### The phone profile is in force\n")
    out.append("The switch is `GHOSTLANE_RUNTIME_PROFILE=phone` (one runtime worker, the constrained memory class). Each Rust host reports its runtime's worker count from the core's own account:\n")
    out.append("| Line | Rust now, workers | Rust now, phone profile, workers |")
    out.append("|---|---|---|")
    for line in lines:
        cells = []
        for core in ("rust", "rust-phone"):
            rs = runs_of(runs, core, line, "seq")
            w = {(r.get("host_final") or {}).get("core", {}).get("rt", {}).get("workers", "?") for r in rs}
            cells.append(", ".join(str(x) for x in sorted(w, key=str)) or "n/a")
        out.append(f"| {line} | {cells[0]} | {cells[1]} |")
    out.append("")


def render_accounts(runs, lines, out):
    out.append("#### What each host says about itself at the end of the sequence (last repeat)\n")
    out.append("| Line | Core | Its own account |")
    out.append("|---|---|---|")
    for line in lines:
        for core in ("rust", "rust-phone", "go"):
            rs = runs_of(runs, core, line, "seq")
            if not rs:
                continue
            f = rs[-1].get("host_final") or {}
            if core != "go":
                b = (f.get("core") or {}).get("bytes", {})
                rt = (f.get("core") or {}).get("rt", {})
                text = (f"phys_footprint read inside the process {f.get('phys_footprint', 0) / MIB:.1f} MiB, its peak {f.get('phys_footprint_peak', 0) / MIB:.1f} MiB, "
                        f"resident peak {f.get('resident_peak', 0) / MIB:.1f} MiB; payload bytes held at most {b.get('peak', 0)} of B {b.get('cap', 0)}; "
                        f"runtime: {rt.get('workers', '?')} workers, {json.dumps(rt, sort_keys=True)}")
            else:
                text = (f"Go runtime: heap in use {f.get('go_heap_inuse', 0) / MIB:.1f} MiB, sys {f.get('go_sys', 0) / MIB:.1f} MiB, released {f.get('go_released', 0) / MIB:.1f} MiB, "
                        f"stacks {f.get('go_stack_sys', 0) / MIB:.1f} MiB, {f.get('go_num_gc', 0)} collections, {f.get('go_goroutines', 0)} goroutines, GOMAXPROCS {f.get('go_maxprocs', '?')}, soft limit {f.get('go_limit_bytes', 0) / MIB:.0f} MiB")
            out.append(f"| {line} | {core} | {text} |")
    out.append("")


def render_start_timeline(runs, lines, out):
    out.append("#### The Rust host's start, step by step (median over the starts, ms since the first line of `serve`)\n")
    out.append("| Line | Core | " + " | ".join(("resolvers", "arrangement", "substitute", "budget", "core_start")) + " | starts |")
    out.append("|---|---|---|---|---|---|---|---|")
    for line in lines:
        for core in ("rust", "rust-phone"):
            rs = [r for r in runs if r["core"] == core and r["line"] == line and r["kind"] == "start" and r["ok"] and r.get("start_timeline_ms")]
            if not rs:
                continue
            cells = []
            for k in ("resolvers", "arrangement", "substitute", "budget", "core_start"):
                v = stat([r["start_timeline_ms"].get(k) for r in rs])
                cells.append(f"{v['median']:.1f}" if v else "n/a")
            out.append(f"| {line} | {core} | " + " | ".join(cells) + f" | {len(rs)} |")
    out.append("")


def render_trim(runs, lines, out):
    rs = [r for r in runs if r["kind"] == "seq" and r.get("trim") and r["ok"]]
    if not rs:
        return
    out.append("#### What is held after a sequence, and what a trim gives back\n")
    out.append("After the last phase and its 10 s of rest the host is asked to give memory back and the footprint is read again 1 s later. "
               "Rust: the core's `trim()` (olc-ffi's UniFFI export, the call the extension's MemoryWatch makes; xray-ffi has no call of its own), "
               "which drops the pools and then calls `malloc_zone_pressure_relief(NULL, 0)`. Go: `debug.FreeOSMemory()`. "
               "Before the trim the Rust host also reads the system allocator (`malloc_zone_statistics`: in use, allocated) and the core's counting allocator "
               "(live and peak bytes of the heap it counts, which the core exports in its memory account).\n")
    out.append("| Line | Core | Footprint before the trim (MiB) | After, 1 s later (MiB) | Reported by the trim (MiB) | malloc in use / allocated (MiB) | Core heap live / peak (MiB) |")
    out.append("|---|---|---|---|---|---|---|")
    for line in lines:
        for core in ("rust", "rust-phone", "go"):
            t = [r["trim"] for r in rs if r["core"] == core and r["line"] == line]
            if not t:
                continue
            f = lambda key: fmt(stat([x[key] for x in t]), 1, MIB)  # noqa: E731
            if core == "go":
                gs = [x["answer"] for x in t if x.get("answer")]
                extra = ("n/a", "n/a", "n/a")
                if gs:
                    extra = ("n/a", "n/a", "heap in use " + fmt(stat([g.get("go_heap_inuse") for g in gs]), 1, MIB) + ", released " + fmt(stat([g.get("go_released") for g in gs]), 1, MIB))
                out.append(f"| {line} | {core} | {f('before')} | {f('after')} | {extra[0]} | {extra[1]} | {extra[2]} |")
                continue
            ans = [x["answer"] for x in t if x.get("answer")]
            ret = fmt(stat([a_["returned"] for a_ in ans]), 1, MIB)
            inuse = fmt(stat([a_["malloc_in_use"] for a_ in ans]), 1, MIB) + " / " + fmt(stat([a_["malloc_allocated"] for a_ in ans]), 1, MIB)
            heap = [((a_["before"].get("core") or {}).get("heap") or {}) for a_ in ans]
            hv = (fmt(stat([h.get("live") for h in heap]), 1, MIB) + " / " + fmt(stat([h.get("peak") for h in heap]), 1, MIB)) if any(heap) else "not exported"
            out.append(f"| {line} | {core} | {f('before')} | {f('after')} | {ret} | {inuse} | {hv} |")
    out.append("")


UNIT = {"K": 1 / 1024, "M": 1.0, "G": 1024.0, "B": 1 / (1 << 20)}


def mib_of(text):
    m = re.fullmatch(r"([0-9.]+)([KMGB]?)", text.strip())
    return float(m.group(1)) * UNIT.get(m.group(2) or "B", 1.0) if m else 0.0


ROW = re.compile(r"^(\S.*?)\s{2,}(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\d+)(?:\s.*)?$")
FULLROW = re.compile(r"^(\S.*?)\s+([0-9a-f]+-[0-9a-f]+)\s+\[\s*(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\]\s+(\S+)\s+(\S+)\s+(?:\S+\s+)?(.*)$")


def read_summary(path):
    """{'regions': {type: (dirty MiB, swapped MiB)}, 'footprint': text, 'head': lines} from a `vmmap -summary` file."""
    out = {"regions": {}, "footprint": "n/a", "head": []}
    if not os.path.exists(path):
        return None
    for line in open(path, encoding="utf-8", errors="replace"):
        line = line.rstrip("\n")
        if line.startswith(("Physical footprint:", "Physical footprint (peak):")):
            out["head"].append(line.strip())
        m = ROW.match(line)
        if m and m.group(1).strip() not in ("REGION TYPE",):
            out["regions"][m.group(1).strip()] = (mib_of(m.group(4)), mib_of(m.group(5)))
    return out


def render_regions(work, runs, lines, out, cores=("rust", "rust-phone", "go"), title="", moments=("rest", "during", "after")):
    if not glob.glob(os.path.join(work, "vmmap-*.txt")):
        return
    mac = (json.load(open(os.path.join(work, "env.json"), encoding="utf-8")) if os.path.exists(os.path.join(work, "env.json")) else {}).get("macos", "?")
    out.append(f"#### Where the footprint sits: the host's regions from outside (`vmmap -summary`, macOS {mac}){': ' + title if title else ''}\n")
    out.append("Dirty MiB (swapped in brackets when above zero) by region type, at three moments: at rest before the first phase, during the 8 x 64 MiB upload (about 0.3 s in on Reality, whose phase lasts about a second; 5 s in on XHTTP), and 10 s after the last phase. Types under 0.5 MiB in every column are left out; whole outputs are in the artifact (`vmmap-<core>-<line>-<moment>.txt`, `footprint-...`).\n")
    for line in lines:
        cols = [(c, m) for c in cores for m in moments]
        data = {(c, m): read_summary(os.path.join(work, f"vmmap-{c}-{line}-{m}.txt")) for c, m in cols}
        if not any(data.values()):
            continue
        types = []
        for d in data.values():
            for t, (dirty, sw) in ((d or {}).get("regions") or {}).items():
                if (dirty >= 0.5 or sw >= 0.5) and t not in types:
                    types.append(t)
        types.sort(key=lambda t: -max(((d or {}).get("regions") or {}).get(t, (0, 0))[0] for d in data.values()))
        out.append(f"`{line}`\n")
        out.append("| Region type | " + " | ".join(f"{c} {m}" for c, m in cols) + " |")
        out.append("|---|" + "---|" * len(cols))
        for t in types:
            cells = []
            for k in cols:
                d = data[k]
                if not d or t not in d["regions"]:
                    cells.append("0" if d else "n/a")
                    continue
                dirty, sw = d["regions"][t]
                cells.append(f"{dirty:.1f}" + (f" ({sw:.1f})" if sw >= 0.05 else ""))
            out.append(f"| {t} | " + " | ".join(cells) + " |")
        heads = [" ".join((data[k] or {}).get("head", [])[:1]) or "n/a" for k in cols]
        out.append("| Physical footprint, as vmmap says | " + " | ".join(h.replace("Physical footprint:", "").strip() or "n/a" for h in heads) + " |")
        out.append("")
    # every region above 1 MiB dirty, Rust, XHTTP, 10 s after
    path = os.path.join(work, "vmmapfull-rust-xhttp-after.txt")
    if os.path.exists(path) and not title:
        out.append("`xhttp`, Rust host, 10 s after the last phase: every region with more than 1 MiB dirty in the full `vmmap` listing\n")
        out.append("| Type | Address range | Virtual | Resident | Dirty | Swapped | Detail |")
        out.append("|---|---|---|---|---|---|---|")
        n = 0
        for raw in open(path, encoding="utf-8", errors="replace"):
            m = FULLROW.match(raw.rstrip("\n"))
            if m and mib_of(m.group(5)) > 1.0:
                n += 1
                out.append(f"| {m.group(1).strip()} | {m.group(2)} | {m.group(3)} | {m.group(4)} | {m.group(5)} | {m.group(6)} | {m.group(9).strip()[:80]} |")
        if not n:
            out.append("| none parsed | | | | | | the listing is in the artifact |")
        out.append("")
    # the malloc variants
    var = [r for r in runs if r["core"] in ("rust-nonano", "rust-nolargecache") and r["kind"] == "seq" and r["ok"]]
    if var:
        out.append("`xhttp`, Rust host with a malloc variable, one sequence each (MiB)\n")
        out.append("| Host | Peak during the 8x64 upload | Footprint 10 s after it | Whole-sequence peak |")
        out.append("|---|---|---|---|")
        for c, label in (("rust", "rust (no variable, this run)"), ("rust-nonano", "MallocNanoZone=0"), ("rust-nolargecache", "MallocLargeCache=0")):
            rs = [r for r in runs if r["core"] == c and r["line"] == "xhttp" and r["kind"] == "seq" and r["ok"]]
            if not rs:
                continue
            ph = phase_of(rs[-1], "pup") or {}
            out.append(f"| {label} | {ph.get('footprint_peak_sampled', 0) / MIB:.1f} | {ph.get('footprint_settled', 0) / MIB:.1f} | {rs[-1]['lifetime_peak_footprint'] / MIB:.1f} |")
        out.append("")


def render_3d(runs, lines, out):
    cores = ("rust-prev", "rust", "rust-phone", "go", "go-prev")
    if not any(r["core"] == "rust-prev" for r in runs):
        return
    out.append("#### The upload pipe change: the core before it (rust-prev), with it (rust), the phone profile and Go (go-prev is Go on the Mac of the before legs)\n")
    for line in ("reality", "xhttp"):
        out.append(f"`{line}`\n")
        out.append("| Reading | " + " | ".join(cores) + " |")
        out.append("|---|" + "---|" * len(cores))

        def row(label, getter, scale=1.0, digits=1):
            out.append(f"| {label} | " + " | ".join(fmt(stat(getter(c)), digits, scale) for c in cores) + " |")

        row("Footprint at rest (MiB)", lambda c: pick(runs, c, line, "seq", "idle", "footprint_end"), MIB)
        row("Peak during the 8x64 upload (MiB, sampled)", lambda c: pick(runs, c, line, "seq", "pup", "footprint_peak_sampled"), MIB)
        row("Footprint 10 s after the 8x64 upload (MiB)", lambda c: pick(runs, c, line, "seq", "pup", "footprint_settled"), MIB)
        row("Whole-sequence peak (MiB)", lambda c: [r["lifetime_peak_footprint"] for r in runs_of(runs, c, line, "seq")], MIB)
        for name, label in PHASES:
            row(f"CPU s/GiB, {label}", lambda c, n=name: pick(runs, c, line, "seq", n, "cpu_s_per_gib"), 1.0, 2)
            if line == "xhttp":
                row(f"Mbit/s, {label}", lambda c, n=name: pick(runs, c, line, "seq", n, "mbit_s"), 1.0, 0)
        out.append("")


def render_nocap(work, runs, out):
    kinds = [r for r in runs if r["kind"] == "seq20" and r["ok"]]
    if not kinds:
        return
    cores = ("rust-phone", "rust-phone-nocap", "rust-nocap", "go")
    ups = (("up", "one stream, 512 MiB"), ("pup", "8 streams x 64 MiB"), ("pup20", "20 streams x 32 MiB"))

    def get(c, ph, key):
        return [p[key] for r in kinds if r["core"] == c for p in [phase_of(r, ph)] if p and p.get(key) is not None]

    out.append("#### The phone profile without the app's 200000-byte POST cap (XHTTP; `nocap` mode)\n")
    out.append("`rust-phone` is the config as the app writes it (`scMaxEachPostBytes` 200000). `rust-phone-nocap` and `rust-nocap` have that key removed, so the transport's default of 1,000,000 applies; `rust-nocap` has the desktop's runtime shape. Medians (min to max), 3 sequences.\n")
    out.append("| Reading | " + " | ".join(cores) + " |")
    out.append("|---|" + "---|" * len(cores))
    rows = []

    def row(label, getter, scale=1.0, digits=1):
        st = {c: stat(getter(c)) for c in cores}
        rows.append((label, st))
        out.append(f"| {label} | " + " | ".join(fmt(st[c], digits, scale) for c in cores) + " |")

    row("Footprint at rest (MiB)", lambda c: get(c, "idle", "footprint_end"), MIB)
    for ph, label in ups:
        row(f"Throughput, {label} up (Mbit/s)", lambda c, p=ph: get(c, p, "mbit_s"), 1.0, 0)
        row(f"CPU of the host, {label} up (s/GiB)", lambda c, p=ph: get(c, p, "cpu_s_per_gib"), 1.0, 2)
        row(f"Peak during {label} up (MiB)", lambda c, p=ph: get(c, p, "footprint_peak_sampled"), MIB)
        row(f"Footprint 10 s after {label} up (MiB)", lambda c, p=ph: get(c, p, "footprint_settled"), MIB)
    row("Whole-sequence peak (MiB)", lambda c: [r["lifetime_peak_footprint"] for r in kinds if r["core"] == c], MIB)
    acc = []
    for c in cores:
        rs = [r for r in kinds if r["core"] == c]
        b = (((rs[-1].get("host_final") or {}).get("core") or {}).get("bytes") or {}) if rs else {}
        acc.append(f"held at most {b.get('peak', 'n/a')} of B {b.get('cap', 'n/a')}" if c != "go" else "n/a")
    out.append("| Host's own account, payload bytes | " + " | ".join(acc) + " |")
    out.append("")
    out.append("Footprint cells where `rust-phone-nocap` is above `rust-phone`:\n")
    lines_ = []
    for label, st in rows:
        a, b = st.get("rust-phone"), st.get("rust-phone-nocap")
        if not a or not b or not ("MiB" in label):
            continue
        d = (b["median"] - a["median"]) / MIB
        beyond = b["min"] > a["max"]
        if d > 0:
            lines_.append(f"- {label}: nocap {b['median'] / MIB:.1f} against {a['median'] / MIB:.1f}, +{d:.1f} MiB, {'beyond' if beyond else 'inside'} the spread of the repeats")
    out.extend(lines_ or ["- none: no footprint median of `rust-phone-nocap` is above `rust-phone`."])
    out.append("")
    render_regions(work, runs, ["xhttp"], out, ("rust-phone", "rust-phone-nocap"), "the phone profile with the cap and without it", ("rest", "during20", "after"))


def render_evidence(runs, lines, out):
    rs = [r for r in runs if r["kind"] == "pupx" and r["ok"]]
    if not rs:
        return
    out.append("#### Evidence for the Reality 8 x 64 MiB upload: the phase over and over, per-thread CPU of the host\n")
    out.append("Each core ran 8 x 64 MiB up repeatedly for a few seconds. CPU is `ps -M` user + system seconds per thread of the host over those seconds, the busiest first; the `sample` output of each host is in the artifact (`sample-<core>-reality-1.txt`).\n")
    out.append("| Core | Mbit/s | Host / Xray / page / generator (CPUs) | Busiest threads of the host (CPU s over the run) |")
    out.append("|---|---|---|---|")
    for r in sorted(rs, key=lambda r: r["core"]):
        ph = r["phases"][0]
        tb, ta = ph.get("threads_before") or [], ph.get("threads_after") or []
        deltas = []
        if tb and ta:
            for i in range(min(len(tb), len(ta))):
                deltas.append((ta[i][0] + ta[i][1]) - (tb[i][0] + tb[i][1]))
            deltas += [sum(ta[i]) for i in range(len(tb), len(ta))]
        deltas = sorted(deltas, reverse=True)
        top = ", ".join(f"{d:.2f}" for d in deltas[:8]) or "n/a"
        shares = " / ".join(f"{ph.get('share_' + k, float('nan')):.2f}" for k in ("host", "xray", "page", "generator"))
        out.append(f"| {r['core']} | {ph.get('mbit_s', 'n/a')} | {shares} | {top} ({len(deltas)} threads) |")
    out.append("")


def mb(n):
    return "n/a" if n is None else f"{n:,}"


def render_sizes(sizes, out):
    old = sizes.get("old")
    new = sizes.get("new")
    if not old and not new:
        out.append("No size was recorded.\n")
        return
    out.append("| Bytes | v1.0.472 (Go cores) | This tree (Rust core) | Difference |")
    out.append("|---|---|---|---|")

    def row(label, a, b):
        diff = "" if a is None or b is None else f"{b - a:+,} ({(b / a - 1) * 100:+.1f} %)" if a else ""
        out.append(f"| {label} | {mb(a)} | {mb(b)} | {diff} |")

    def g(d, k):
        return None if not d else d.get(k)

    row("The whole .app", g(old, "app_bytes"), g(new, "app_bytes"))
    row("PlugIns (all .appex)", g(old, "plugins_bytes"), g(new, "plugins_bytes"))

    def ext(d, key):
        if not d or not d.get("appex"):
            return None
        return d["appex"][0].get(key)

    row("The tunnel extension's main executable", ext(old, "executable_bytes"), ext(new, "executable_bytes"))
    row("The app's main executable", g(old, "app_executable_bytes"), g(new, "app_executable_bytes"))
    row("A zip of the .app (approximate download)", g(old, "zip_bytes"), g(new, "zip_bytes"))
    out.append("")
    for key, d in (("v1.0.472", old), ("this tree", new)):
        if not d:
            continue
        out.append(f"**{key}**: version {d.get('version')} ({d.get('build')}), `{d.get('app')}`\n")
        if d.get("appex"):
            out.append("Extensions: " + "; ".join(f"`{e['name']}` {e['bytes']:,} bytes, executable {e['executable_bytes']:,}" for e in d["appex"]) + "\n")
        if d.get("frameworks"):
            out.append("Embedded frameworks: " + "; ".join(f"`{e['name']}` {e['bytes']:,}" + (f" (executable {e['executable_bytes']:,})" if "executable_bytes" in e else "") for e in d["frameworks"]) + "\n")
        else:
            out.append("Embedded frameworks: none\n")
        libs = d.get("libraries_before_linking") or []
        if libs:
            out.append("Libraries the build left, device slice, before linking:\n")
            for e in libs:
                out.append(f"- `{e['xcframework']}` / {e['slice']}: {e['kind']} `{os.path.basename(e['path'])}`, binary {mb(e['binary_bytes'])} bytes")
            out.append("")


def main(args):
    if args and args[0] == "env":
        env(args[1:])
        return
    if len(args) != 3 or args[0] != "render":
        raise SystemExit(__doc__)
    work, prefix = args[1], args[2]
    runs = []
    for path in sorted(glob.glob(os.path.join(work, "results*.jsonl"))):
        runs += load_lines(path)
    meta = json.load(open(os.path.join(work, "env.json"), encoding="utf-8")) if os.path.exists(os.path.join(work, "env.json")) else {}
    sizes = {}
    for name in ("old", "new"):
        p = os.path.join(work, f"sizes-{name}.json")
        if os.path.exists(p):
            sizes[name] = json.load(open(p, encoding="utf-8"))
    pins = open(os.path.join(work, "pins-go.txt"), encoding="utf-8").read() if os.path.exists(os.path.join(work, "pins-go.txt")) else ""
    repeats = max([r["repeat"] for r in runs if r["kind"] == "seq"] or [0])
    lines = []
    for line in ("reality", "hysteria2", "xhttp"):
        if any(r["line"] == line for r in runs):
            lines.append(line)

    result = {"environment": meta, "go_pins": pins, "engine_runs": runs, "sizes": sizes}
    with open(prefix + ".json", "w", encoding="utf-8") as f:
        json.dump(result, f, indent=1)

    relief = open(os.path.join(ROOT, "iosApp/PacketTunnel/MemoryRelief.swift"), encoding="utf-8").read()
    m = re.search(r"under the (\d+) MiB the whole extension is to stay within", relief)
    own = m.group(1) if m else "?"

    out = ["# The iOS benchmark: the Go cores of v1.0.472 against the Rust core\n"]
    out.append("## Where and with what\n")
    for k in ("benchmark_commit", "base", "rust_core_commit", "rust_toolchain", "xray_server", "mode", "runner_image", "runner_name", "chip", "model", "cpus", "memory_bytes", "macos", "xcode", "swift", "python"):
        if meta.get(k):
            v = meta[k]
            if k == "memory_bytes":
                v = f"{int(v) / GIB:.0f} GiB"
            out.append(f"- {k.replace('_', ' ')}: {v}")
    if pins:
        out.append("- Go side, the pins of v1.0.472 as built here:")
        for line in pins.strip().split("\n"):
            out.append(f"    - {line}")
    out.append("")
    out.append("## Part A: memory, start and CPU of the engine\n")
    out.append("Footprint is `phys_footprint` of the host process, read from outside with `proc_pid_rusage` "
               "(`ri_phys_footprint`, the figure `TASK_VM_INFO` calls `phys_footprint`, which an extension's limit is enforced against); "
               "peak is the kernel's `ri_lifetime_max_phys_footprint`, the same ledger's peak since the process began, so a fresh-process peak includes the start. "
               f"The limit on a phone is about 50 MB; the extension's own stated target is {own} MiB (MemoryRelief.swift). "
               f"Each cell is the median of the repeats, then the smallest to the largest; {repeats} repeat(s) were made.\n")
    render_engines(runs, lines, out)
    render_regions(work, runs, lines, out)
    if glob.glob(os.path.join(work, "vmmap-rust-prev-*.txt")):
        render_regions(work, runs, ["xhttp"], out, ("rust-prev", "rust"), "the core before this change (rust-prev) against the core with it (rust)")
    render_3d(runs, lines, out)
    render_nocap(work, runs, out)
    out.append("## Part B: sizes of the iOS app, Release, device, unsigned\n")
    render_sizes(sizes, out)
    out.append((open(os.path.join(os.path.dirname(__file__), "LIMITS.md"), encoding="utf-8").read()))
    with open(prefix + ".md", "w", encoding="utf-8") as f:
        f.write("\n".join(out) + "\n")
    print("\n".join(out))


if __name__ == "__main__":
    main(sys.argv[1:])
