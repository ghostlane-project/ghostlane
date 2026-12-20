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
    values = [v for v in values if v is not None]
    if not values:
        return None
    return {"median": statistics.median(values), "min": min(values), "max": max(values), "n": len(values), "values": values}


def fmt(s, digits=1, scale=1.0, expected=None):
    if s is None:
        return "n/a"
    f = f"{{:.{digits}f}}"
    text = f.format(s["median"] / scale)
    if s["n"] > 1 or s["min"] != s["max"]:
        text += f" ({f.format(s['min'] / scale)} to {f.format(s['max'] / scale)})"
    if expected and s["n"] < expected:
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


def rows_for_line(runs, line, repeats):
    """[(label, rust stat, go stat, scale, digits)] for one line."""
    rows = []

    def both(label, getter, scale=1.0, digits=1):
        rows.append((label, stat(getter("rust")), stat(getter("go")), scale, digits))

    both("Engine start (ms, inside the host)", lambda c: [r["engine_start_ms"] for r in runs if r["core"] == c and r["line"] == line and "engine_start_ms" in r and r["ok"]], 1.0, 1)
    both("Process spawn to ready (ms)", lambda c: [r["spawn_to_ready_ms"] for r in runs if r["core"] == c and r["line"] == line and "spawn_to_ready_ms" in r and r["ok"]], 1.0, 0)
    both("Footprint after 20 s at rest (MiB)", lambda c: pick(runs, c, line, "seq", "idle", "footprint_end"), MIB)
    both("Resident size at rest, highest sampled (MiB)", lambda c: pick(runs, c, line, "seq", "idle", "resident_max_sampled"), MIB)
    both("Idle CPU over the 20 s of rest (user + system, ms)", lambda c: pick(runs, c, line, "seq", "idle", "cpu_ms"), 1.0, 0)
    both("Idle wakeups over the rest, package idle exits", lambda c: pick(runs, c, line, "seq", "idle", "wakeups_pkg_idle"), 1.0, 0)
    both("Idle wakeups over the rest, interrupts", lambda c: pick(runs, c, line, "seq", "idle", "wakeups_interrupt"), 1.0, 0)
    for name, label in (("down", "one stream, 512 MiB down"), ("up", "one stream, 512 MiB up"),
                        ("pdown", "8 streams x 64 MiB down"), ("pup", "8 streams x 64 MiB up")):
        both(f"Peak footprint, {label}, fresh process (MiB; kernel peak, start included)",
             lambda c, n=name: [r["lifetime_peak_footprint"] for r in runs_of(runs, c, line, n)], MIB)
        both(f"Peak footprint sampled during the phase, {label} (MiB)", lambda c, n=name: pick(runs, c, line, n, n, "footprint_peak_sampled"), MIB)
        both(f"Footprint 2 s after, {label} (MiB)", lambda c, n=name: pick(runs, c, line, n, n, "footprint_settled"), MIB)
        both(f"Resident size, highest sampled, {label} (MiB)", lambda c, n=name: pick(runs, c, line, n, n, "resident_max_sampled"), MIB)
        both(f"Throughput, {label} (Mbit/s)", lambda c, n=name: pick(runs, c, line, n, n, "mbit_s"), 1.0, 0)
        both(f"CPU, {label} (user + system s per GiB)", lambda c, n=name: pick(runs, c, line, n, n, "cpu_s_per_gib"), 1.0, 2)
    both("Peak footprint over the whole sequence (MiB; one process: rest, 512 down, 512 up, 8x64 down, 8x64 up)",
         lambda c: [r["lifetime_peak_footprint"] for r in runs_of(runs, c, line, "seq")], MIB)
    both("Footprint at the end of the sequence (MiB)", lambda c: [r["footprint_now"] for r in runs_of(runs, c, line, "seq")], MIB)
    return rows


def load_baseline():
    path = os.path.join(os.path.dirname(__file__), "baseline-rust-50687052907.json")
    if not os.path.exists(path):
        return None
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def render_engines(runs, repeats, lines, out):
    base = load_baseline()
    base_runs = base["engine_runs"] if base else []
    if not runs:
        out.append("No engine run was recorded.\n")
        return
    failed = [r for r in runs if not r["ok"]]
    for line in lines:
        title = {"reality": "VLESS + Reality, TCP, Vision", "hysteria2": "Hysteria 2", "xhttp": "VLESS + Reality, XHTTP"}.get(line, line)
        out.append(f"#### Line `{line}`: {title}\n")
        out.append("| Reading | Go cores of v1.0.472 | Rust before (run 50687052907, core ae393c23) | Rust now |")
        out.append("|---|---|---|---|")
        before = {row[0]: row[1] for row in rows_for_line(base_runs, line, 3)} if base_runs else {}
        for label, r, g, scale, digits in rows_for_line(runs, line, repeats):
            out.append(f"| {label} | {fmt(g, digits, scale, repeats)} | {fmt(before.get(label), digits, scale, 3)} | {fmt(r, digits, scale, repeats)} |")
        out.append("")
    # The cells where the Rust core is worse than the Go cores by more than the repeats' range.
    out.append("#### Where the Rust core is still worse than the Go cores, beyond the repeats' range\n")
    worse = []
    for line in lines:
        for label, r, g, scale, digits in rows_for_line(runs, line, repeats):
            if not r or not g or "Process spawn" in label or "wakeups" in label:
                continue
            higher_is_better = "Throughput" in label
            if higher_is_better:
                bad = r["max"] < g["min"]
            else:
                bad = r["min"] > g["max"]
            if bad:
                worse.append(f"- `{line}`: {label}: Rust {fmt(r, digits, scale)}, Go {fmt(g, digits, scale)}")
    out.extend(worse or ["- none: every Rust cell is better than, or overlaps, the Go cores' range."])
    out.append("")
    # The Go runtime's and the Rust core's own accounts.
    out.append("#### What each host says about itself at the end of the sequence\n")
    out.append("| Line | Core | Its own account |")
    out.append("|---|---|---|")
    for line in lines:
        for core in ("rust", "go"):
            rs = runs_of(runs, core, line, "seq")
            if not rs:
                continue
            f = rs[-1].get("host_final") or {}
            if core == "rust":
                b = (f.get("core") or {}).get("bytes", {})
                text = (f"phys_footprint read inside the process {f.get('phys_footprint', 0) / MIB:.1f} MiB, its peak {f.get('phys_footprint_peak', 0) / MIB:.1f} MiB, "
                        f"resident peak {f.get('resident_peak', 0) / MIB:.1f} MiB; payload bytes held at most {b.get('peak', 0)} of B {b.get('cap', 0)}; "
                        f"runtime: {(f.get('core') or {}).get('rt', {}).get('workers', '?')} workers")
            else:
                text = (f"Go runtime: heap in use {f.get('go_heap_inuse', 0) / MIB:.1f} MiB, sys {f.get('go_sys', 0) / MIB:.1f} MiB, released {f.get('go_released', 0) / MIB:.1f} MiB, "
                        f"stacks {f.get('go_stack_sys', 0) / MIB:.1f} MiB, {f.get('go_num_gc', 0)} collections, {f.get('go_goroutines', 0)} goroutines, GOMAXPROCS {f.get('go_maxprocs', '?')}, soft limit {f.get('go_limit_bytes', 0) / MIB:.0f} MiB")
            out.append(f"| {line} | {core} | {text} |")
    out.append("")
    if failed:
        out.append("#### Runs that did not finish ok\n")
        for r in failed:
            what = r.get("error") or "; ".join(f"{p['phase']}: {p['errors']}" for p in r["phases"] if not p["ok"])
            out.append(f"- {r['core']} {r['line']} {r['kind']} repeat {r['repeat']}: {what}")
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
    runs = load_lines(os.path.join(work, "results.jsonl"))
    meta = json.load(open(os.path.join(work, "env.json"), encoding="utf-8")) if os.path.exists(os.path.join(work, "env.json")) else {}
    sizes = {}
    for name in ("old", "new"):
        p = os.path.join(work, f"sizes-{name}.json")
        if os.path.exists(p):
            sizes[name] = json.load(open(p, encoding="utf-8"))
    pins = open(os.path.join(work, "pins-go.txt"), encoding="utf-8").read() if os.path.exists(os.path.join(work, "pins-go.txt")) else ""
    repeats = max([r["repeat"] for r in runs] or [0])
    lines = []
    for r in runs:
        if r["line"] not in lines:
            lines.append(r["line"])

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
    render_engines(runs, repeats, lines, out)
    out.append("## Part B: sizes of the iOS app, Release, device, unsigned\n")
    render_sizes(sizes, out)
    out.append((open(os.path.join(os.path.dirname(__file__), "LIMITS.md"), encoding="utf-8").read()))
    with open(prefix + ".md", "w", encoding="utf-8") as f:
        f.write("\n".join(out) + "\n")
    print("\n".join(out))


if __name__ == "__main__":
    main(sys.argv[1:])
