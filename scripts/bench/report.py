#!/usr/bin/env python3
"""report.py <bench-results.json> <bench-results.md>: the tables, from the raw results."""
import json
import statistics
import sys

LINE_NAMES = {"reality": "VLESS + Reality (TCP, Vision)", "hysteria2": "Hysteria2", "xhttp": "VLESS + Reality over XHTTP (packet-up)"}


def mib(kib):
    return None if kib is None else kib / 1024.0


def fmt(vals, digits=1):
    vals = [v for v in vals if v is not None]
    if not vals:
        return "n/a"
    med = statistics.median(vals)
    return "%.*f (%.*f-%.*f)" % (digits, med, digits, min(vals), digits, max(vals))


def med(vals):
    vals = [v for v in vals if v is not None]
    return statistics.median(vals) if vals else None


def ratio(a, b):
    if a is None or b is None or a == 0:
        return "n/a"
    return "%.2f" % (b / a)


def pick(runs, client, line, get):
    out = []
    for r in runs:
        if r["client"] == client and r["line"] == line and not r["error"]:
            try:
                out.append(get(r))
            except (KeyError, TypeError):
                out.append(None)
    return out


def phase(name, key):
    return lambda r: r["phases"][name][key]


def table(runs, line, rows):
    out = ["| Metric | Go core (old) median (min-max) | Rust core (new) median (min-max) | new / old |", "|---|---|---|---|"]
    for title, get, digits in rows:
        o, n = pick(runs, "old", line, get), pick(runs, "new", line, get)
        out.append("| %s | %s | %s | %s |" % (title, fmt(o, digits), fmt(n, digits), ratio(med(o), med(n))))
    return "\n".join(out)


def main():
    data = json.load(open(sys.argv[1]))
    runs, env, par = data["runs"], data["environment"], data["params"]
    md = ["# Ghostlane CLI benchmark: the Go core against the Rust core", ""]
    md += ["Old: `%s` (Go core). New: `%s` (Rust core). Both are the published `ghostlane-cli-<version>-linux-amd64.tar.gz`, "
           "run in proxy mode against the same neutral servers on one runner, alternating order between repeats." % (par["old_tag"], par["new_tag"]), ""]
    md += ["## Setup", ""]
    for k in ("runner_image", "cpu_model", "vcpus", "kernel", "memory", "thread_siblings", "cgroup"):
        md.append("- %s: %s" % (k.replace("_", " "), env.get(k)))
    md += ["- Xray-core server: %s (official release)" % par["xray_version"],
           "- Hysteria 2 server: %s (official release)" % par["hysteria_tag"],
           "- repeats: %s, idle wait: %s s, transfer: %s GiB per phase, parallel streams: %s, phase time limit: %s s"
           % (par["repeats"], par["idle"], par["gib"], par["streams"], par["phase_timeout"]),
           "- CPUs: client %s (alone), servers %s, load generator and payload server %s"
           % (par["client_cpus"], par["server_cpus"], par["gen_cpus"]),
           "- target of the traffic: a local payload server on 198.51.100.7 (loopback alias), so no internet is used for the transfer",
           "- old `version`: `%s`" % data["meta"]["versions"]["old"].replace("\n", " | "),
           "- new `version`: `%s`" % data["meta"]["versions"]["new"].replace("\n", " | "), ""]
    md += ["## Which core is which", ""]
    for label in ("old", "new"):
        inv = data["inventory"][label]
        md.append("%s (`%s`):" % (label, par["%s_tag" % label]))
        md += ["", "| Executable | Bytes | Evidence |", "|---|---|---|"]
        for f in inv:
            ev = "Go markers: %s" % ", ".join(f["go_markers"]) if f["go_markers"] else ("Rust markers: %s" % ", ".join(f["rust_markers"]) if f["rust_markers"] else "no Go or Rust marker")
            md.append("| %s | %d | %s -> %s |" % (f["file"], f["bytes"], ev, f["kind"]))
        md.append("")
    ok = {}
    for r in runs:
        ok.setdefault((r["client"], r["line"]), [0, 0])[0 if not r["error"] else 1] += 1
    md += ["## Runs", "", "| Line | Client | Runs ok | Runs failed | First failure |", "|---|---|---|---|---|"]
    for line in par["lines"]:
        for c in ("old", "new"):
            good, bad = ok.get((c, line), [0, 0])
            first = next((r["error"] for r in runs if r["client"] == c and r["line"] == line and r["error"]), "")
            md.append("| %s | %s | %d | %d | %s |" % (LINE_NAMES.get(line, line), c, good, bad, first.replace("|", "/")[:160]))
    md.append("")
    rows = [("Daemon ready: seconds from launching `run` to its control socket", lambda r: r["daemon_ready_s"], 2),
            ("Start: seconds from `connect` to the first request through the proxy", lambda r: r["start_s"], 2),
            ("CPU seconds from `connect` to the first request", lambda r: r["start_cpu_s"], 2),
            ("Memory idle, 20 s after connect: tree RSS MiB", lambda r: mib(r["idle_rss_kib"]), 1),
            ("Memory under load: sum of per-process peak RSS (VmHWM) MiB", lambda r: mib(r["peak_rss_hwm_kib"]), 1),
            ("Memory under load: largest sampled tree RSS MiB", lambda r: mib(r["peak_rss_sampled_kib"]), 1),
            ("Memory under load: cgroup memory.peak MiB (includes file cache)", lambda r: mib(r["peak_cgroup_kib"]), 1),
            ("CPU at idle: seconds used during the idle wait", lambda r: r["idle_cpu_s"], 2),
            ("CPU seconds per GiB downloaded (1 stream)", phase("down1", "client_cpu_per_gib"), 2),
            ("CPU seconds per GiB uploaded (1 stream)", phase("up1", "client_cpu_per_gib"), 2),
            ("CPU seconds per GiB downloaded (8 streams)", phase("down8", "client_cpu_per_gib"), 2),
            ("CPU seconds per GiB uploaded (8 streams)", phase("up8", "client_cpu_per_gib"), 2),
            ("Throughput download, 1 stream, Mbit/s", phase("down1", "mbit_s"), 0),
            ("Throughput upload, 1 stream, Mbit/s", phase("up1", "mbit_s"), 0),
            ("Throughput download, 8 streams, Mbit/s", phase("down8", "mbit_s"), 0),
            ("Throughput upload, 8 streams, Mbit/s", phase("up8", "mbit_s"), 0)]
    md += ["## Results per line", ""]
    for line in par["lines"]:
        md += ["### " + LINE_NAMES.get(line, line), "", table(runs, line, rows), ""]
    md += ["## Was the client's CPU the limit?", "",
           "Median CPU of each process group during the throughput phases, as a percent of one core "
           "(the client has %s pinned core(s); the server has %s; the payload server and the load generator share their core). "
           "A client near 100%% of its cores was the limit; a server or generator near 100%% of its cores was in the way." % (par["client_cpus"].count(",") + 1, par["server_cpus"].count(",") + 1), "",
           "| Line | Client | Phase | Client CPU % of its pinned core(s) | Server CPU % | Payload server CPU % | Generator CPU % | Mbit/s |", "|---|---|---|---|---|---|---|---|"]
    for line in par["lines"]:
        for c in ("old", "new"):
            for ph in ("down1", "up1", "down8", "up8"):
                g = lambda k: med(pick(runs, c, line, phase(ph, k)))
                f = lambda v: "n/a" if v is None else "%.0f" % v
                md.append("| %s | %s | %s | %s | %s | %s | %s | %s |" % (line, c, ph, f(g("client_cpu_pct_of_pinned")), f(g("server_cpu_pct")),
                                                                       f(g("payload_cpu_pct")), f(g("generator_cpu_pct")), f(g("mbit_s"))))
    md.append("")
    flags = []
    for r in runs:
        for name, ph in (r.get("phases") or {}).items():
            tag = "%s %s r%d %s" % (r["client"], r["line"], r["repeat"], name)
            if ph["timed_out"]:
                flags.append("%s: stopped at the time limit after %d bytes" % (tag, ph["bytes"]))
            if ph["errors"]:
                flags.append("%s: errors %s" % (tag, ph["errors"]))
            if ph["bytes"] and ph["server_io_bytes"] < 0.9 * ph["bytes"]:
                flags.append("%s: the server moved only %d bytes for %d payload bytes (traffic may not have gone through it)" % (tag, ph["server_io_bytes"], ph["bytes"]))
    md += ["## Checks and flags", ""] + (["- " + x for x in flags[:60]] or ["- none"]) + [""]
    sz = data["sizes"]
    md += ["## Release asset sizes", "", "Assets present in both releases, names with the version normalised (VERSION).", "",
           "| Asset | %s bytes | %s bytes | Change |" % (sz["old_tag"], sz["new_tag"]), "|---|---|---|---|"]
    for row in sz["rows"]:
        md.append("| %s | %d | %d | %+.1f%% |" % (row["asset"], row["old_bytes"], row["new_bytes"], row["change_pct"]))
    md += ["", "Only in %s: %s" % (sz["old_tag"], ", ".join(sz["only_in_old"]) or "none"), "",
           "Only in %s: %s" % (sz["new_tag"], ", ".join(sz["only_in_new"]) or "none"), ""]
    ot, nt = sum(f["bytes"] for f in data["inventory"]["old"]), sum(f["bytes"] for f in data["inventory"]["new"])
    md += ["## Unpacked client executables (linux-amd64 tarball)", "",
           "Sum of the executables: old %d bytes, new %d bytes (%+.1f%%)." % (ot, nt, (nt - ot) * 100.0 / ot if ot else 0), ""]
    md += ["## Commands", "", "```", data["commands"].strip(), "```", ""]
    open(sys.argv[2], "w").write("\n".join(md))


main()
