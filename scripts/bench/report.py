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


def ratio(a, b, floor=0):
    if a is None or b is None or a == 0 or a < floor:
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


PACED = " (paced by the transport, the client is idle)"


CLIENT_TITLES = {"old": "Go core (old)", "new": "Rust core (new)", "candidate": "Candidate (branch build)", "phone": "Candidate, phone profile", "singbox": "sing-box (stock)", "xraycore": "Xray-core (stock)", "mihomo": "mihomo (stock)"}
RATIOS = (("new", "old"), ("candidate", "old"), ("candidate", "new"), ("candidate", "singbox"), ("candidate", "xraycore"), ("candidate", "mihomo"))


def limit_of(runs, c, line, ph):
    """Who limited a throughput phase, from the medians: the client tree (>= 95 % of its pinned CPU), the server (the busier side), or neither."""
    g = lambda k: med(pick(runs, c, line, phase(ph, k)))
    cl, sv, gen, pay = g("client_cpu_pct_of_pinned"), g("server_cpu_pct"), g("generator_cpu_pct"), g("payload_cpu_pct")
    if cl is None or sv is None:
        return None, ""
    if cl >= 95:
        kind = "client"
    elif sv > cl:
        kind = "server"
    elif (gen or 0) + (pay or 0) > 90:
        kind = "generator"
    else:
        kind = "none"
    return kind, "client %.0f %%, server %.0f %%" % (cl, sv)


def table(runs, line, rows, clients):
    ratios = [(a, b) for a, b in RATIOS if a in clients and b in clients]
    head = "| Metric | " + " | ".join("%s median (min-max)" % CLIENT_TITLES[c] for c in clients) + " | " + " | ".join("%s / %s" % r for r in ratios) + " |"
    out = [head, "|" + "---|" * (1 + len(clients) + len(ratios))]
    for title, get, digits, opts in rows:
        vals = {c: pick(runs, c, line, get) for c in clients}
        paced = line == "xhttp" and opts.get("up")
        cells = [fmt(vals[c], digits) for c in clients]
        lim = {}
        if opts.get("thr"):
            for i, c in enumerate(clients):
                kind, why = limit_of(runs, c, line, opts["thr"])
                if paced:
                    kind = "paced"
                lim[c] = kind
                if kind:
                    note = {"server": "limited by the server", "client": "limited by the client", "generator": "limited by the load generator", "none": "no limit seen", "paced": "paced by the transport"}[kind]
                    cells[i] += " [%s: %s]" % (why, note)
        rs = ["n/a" if (paced and opts.get("cpu")) or any(lim.get(x) == "server" for x in (a, b)) else ratio(med(vals[b]), med(vals[a]), opts.get("floor", 0)) for a, b in ratios]
        out.append("| %s | %s | %s |" % (title + (PACED if paced else ""), " | ".join(cells), " | ".join(rs)))
    return "\n".join(out)


def main():
    data = json.load(open(sys.argv[1]))
    runs, env, par = data["runs"], data["environment"], data["params"]
    all_clients = data["meta"].get("clients", ["old", "new"])
    clients = [c for c in all_clients if c != "phone"]
    md = ["# Ghostlane CLI benchmark: the Go core against the Rust core", ""]
    md += ["Old: `%s` (Go core). New: `%s` (Rust core). Both are the published `ghostlane-cli-<version>-linux-amd64.tar.gz`, "
           "run in proxy mode against the same neutral servers on one runner, alternating order between repeats." % (par["old_tag"], par["new_tag"]), ""]
    md += ["## Setup", ""]
    for k in ("runner_image", "cpu_model", "vcpus", "kernel", "memory", "thread_siblings", "cgroup"):
        md.append("- %s: %s" % (k.replace("_", " "), env.get(k)))
    md += ["- CPU layout: client cpu %s, servers cpu %s, load generator and payload server cpu %s. Reason: %s"
           % (par["client_cpus"], par["server_cpus"], par["gen_cpus"], data["meta"]["layout"]["reason"]),
           "- Go cores of the old client, as its own logs show them: the embedded Xray-core serves the XHTTP line (its log says `core: Xray ... started`); "
           "sing-box serves the Reality and Hysteria2 lines (it logs no Xray start for them).",
           "- Memory columns: RSS counts the file-backed pages of the binary; RssAnon is the memory a process owns; PSS divides shared pages among the processes sharing them. "
           "cgroup `memory.peak` is left out of the tables because it counts page cache charged to the group (it is in `bench-results.json` as `peak_cgroup_kib`).",
           "- Xray-core server: %s (official release)" % par["xray_version"],
           "- Hysteria 2 server: %s (official release)" % par["hysteria_tag"],
           "- repeats: %s, idle wait: %s s, transfer: %s GiB per phase, parallel streams: %s, phase time limit: %s s (XHTTP uploads: 20 s, bytes counted as sent)"
           % (par["repeats"], par["idle"], par["gib"], par["streams"], par["phase_timeout"]),
           "- target of the traffic: a local payload server on 198.51.100.7 (loopback alias), so no internet is used for the transfer",
           ] + ["- %s `version`: `%s`" % (c, data["meta"]["versions"][c].replace("\n", " | ")) for c in clients]
    if par.get("candidate_ref"):
        md.append("- candidate: ref `%s` (commit `%s`), core commit `%s`; built as the release builds the Linux CLI, unsigned" % (par["candidate_ref"], par.get("candidate_commit", "?"), par.get("candidate_core", "?")))
    md.append("")
    md += ["## Which core is which", ""]
    for label in [c for c in clients if c in data["inventory"]]:
        inv = data["inventory"][label]
        md.append("%s (`%s`):" % (label, par.get("%s_tag" % label, par.get("candidate_ref", ""))))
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
        for c in clients:
            good, bad = ok.get((c, line), [0, 0])
            first = next((r["error"] for r in runs if r["client"] == c and r["line"] == line and r["error"]), "")
            md.append("| %s | %s | %d | %d | %s |" % (LINE_NAMES.get(line, line), c, good, bad, first.replace("|", "/")[:160]))
    md.append("")
    N = {}
    def cpu_row(title, ph, up):
        return (title, phase(ph, "client_cpu_per_gib"), 2, {"up": up, "cpu": True})
    def thr_row(title, ph, up):
        return (title, phase(ph, "mbit_s"), 0, {"up": up, "thr": ph})
    rows = [("Daemon ready: milliseconds from launching `run` to its control socket", lambda r: r["daemon_ready_s"] * 1000, 0, {}),
            ("Start: milliseconds from `connect` to the first request through the proxy (polled every 5 ms)", lambda r: r["start_s"] * 1000, 0, {}),
            ("CPU milliseconds from `connect` to the first request", lambda r: r["start_cpu_s"] * 1000, 0, {}),
            ("Process start to the first proxied byte: milliseconds (for a two-process client: daemon launch to first byte)", lambda r: (r["daemon_ready_s"] + r["start_s"]) * 1000, 0, {}),
            ("CPU milliseconds from process start to the first proxied byte (whole tree)", lambda r: r["start_total_cpu_s"] * 1000, 0, {}),
            ("Memory idle: tree RSS MiB", lambda r: mib(r["idle_rss_kib"]), 1, {}),
            ("Memory idle: anonymous memory (RssAnon) MiB", lambda r: mib(r["idle_anon_kib"]), 1, {}),
            ("Memory idle: PSS MiB", lambda r: mib(r["idle_pss_kib"]), 1, {}),
            ("Memory under load: largest sampled tree RSS MiB", lambda r: mib(r["peak_rss_sampled_kib"]), 1, {}),
            ("Memory under load: largest sampled anonymous memory (RssAnon) MiB", lambda r: mib(r["peak_anon_sampled_kib"]), 1, {}),
            ("Memory under load: largest sampled PSS MiB", lambda r: mib(r["peak_pss_sampled_kib"]), 1, {}),
            ("Memory under load: sum of per-process peak RSS (VmHWM) MiB", lambda r: mib(r["peak_rss_hwm_kib"]), 1, {}),
            ("Idle: CPU milliseconds per minute", lambda r: r["idle_cpu_ms_per_min"], 1, {"floor": 1}),
            ("Idle: wakeups per minute (voluntary context switches, all threads)", lambda r: r["idle_wakeups_per_min"], 0, {"floor": 1}),
            cpu_row("CPU seconds per GiB downloaded (1 stream)", "down1", False),
            cpu_row("CPU seconds per GiB uploaded (1 stream)", "up1", True),
            cpu_row("CPU seconds per GiB downloaded (8 streams)", "down8", False),
            cpu_row("CPU seconds per GiB uploaded (8 streams)", "up8", True),
            thr_row("Throughput download, 1 stream, Mbit/s", "down1", False),
            thr_row("Throughput upload, 1 stream, Mbit/s", "up1", True),
            thr_row("Throughput download, 8 streams, Mbit/s", "down8", False),
            thr_row("Throughput upload, 8 streams, Mbit/s", "up8", True)]
    md += ["## Results per line", ""]
    for line in par["lines"]:
        md += ["### " + LINE_NAMES.get(line, line), "", table(runs, line, rows, clients), ""]
    def worse_table(base, base_title, heading):
        worse = []
        for line in par["lines"]:
            for title, get, digits, opts in rows:
                if line == "xhttp" and opts.get("up"):
                    continue  # paced by the transport
                co = [v for v in pick(runs, "candidate", line, get) if v is not None]
                ol = [v for v in pick(runs, base, line, get) if v is not None]
                if not co or not ol:
                    continue
                mc, mo = statistics.median(co), statistics.median(ol)
                rng = max(co) - min(co)
                thr = bool(opts.get("thr"))
                if thr:
                    kc, _ = limit_of(runs, "candidate", line, opts["thr"])
                    ko, _ = limit_of(runs, base, line, opts["thr"])
                    if "server" in (kc, ko):
                        continue
                diff = (mo - mc) if thr else (mc - mo)
                if diff > rng and diff > 0:
                    worse.append("| %s | %s | %.*f | %.*f | %s |" % (LINE_NAMES.get(line, line), title, digits, mo, digits, mc, ("%.2f" % (mc / mo)) if mo else "n/a"))
        top = ["## " + heading, "",
               "Every row where the candidate is worse than %s by more than the candidate's own repeat range (min to max of its repeats). "
               "Throughput rows limited by the server and paced XHTTP uploads are left out. Memory rows are included." % base_title, ""]
        top += (["| Line | Metric | %s (median) | Candidate (median) | Candidate / %s |" % (CLIENT_TITLES.get(base, base), base), "|---|---|---|---|---|"] + worse) if worse else ["none"]
        top.append("")
        return top

    if "candidate" in clients:
        tops = []
        for base, ttl in (("old", "the old client"), ("new", "the released Rust client (new)"), ("singbox", "the stock sing-box engine"), ("xraycore", "the stock Xray-core engine"), ("mihomo", "the stock mihomo engine")):
            if base in clients:
                tops += worse_table(base, ttl, "Candidate against " + {"old": "old", "new": "new"}.get(base, CLIENT_TITLES[base]))
        i = md.index("## Setup")
        md[i:i] = tops
    if "phone" in all_clients and "candidate" in clients:
        md += ["## Candidate, phone profile", "",
               "The same candidate with `GHOSTLANE_RUNTIME_PROFILE=phone` given to the engine through a wrapper (one worker thread, constrained memory class); "
               "three repeats, download and upload with one stream. The candidate column is the main comparison's medians for the same phases (five repeats), for reference only. "
               "The bench pins the client to one CPU, and the host profile already gives one worker thread on one CPU, so the engine's thread count is the same in both columns (4 at idle); "
               "the lower memory under load in the phone column shows the memory class is in force.", "",
               "| Line | Metric | Candidate as built | Candidate, phone profile |", "|---|---|---|---|"]
        prow = [("Memory idle: anonymous memory (RssAnon) MiB", lambda r: mib(r["idle_anon_kib"]), 1),
                ("Memory idle: tree RSS MiB", lambda r: mib(r["idle_rss_kib"]), 1),
                ("Memory under load: largest sampled anonymous memory (RssAnon) MiB", lambda r: mib(r["peak_anon_sampled_kib"]), 1),
                ("Memory under load: largest sampled tree RSS MiB", lambda r: mib(r["peak_rss_sampled_kib"]), 1),
                ("CPU seconds per GiB downloaded (1 stream)", phase("down1", "client_cpu_per_gib"), 2),
                ("CPU seconds per GiB uploaded (1 stream)", phase("up1", "client_cpu_per_gib"), 2),
                ("Throughput download, 1 stream, Mbit/s", phase("down1", "mbit_s"), 0),
                ("Throughput upload, 1 stream, Mbit/s", phase("up1", "mbit_s"), 0)]
        for line in par["lines"]:
            for title, get, digits in prow:
                if line == "xhttp" and "upload" in title:
                    title += PACED
                md.append("| %s | %s | %s | %s |" % (LINE_NAMES.get(line, line), title, fmt(pick(runs, "candidate", line, get), digits), fmt(pick(runs, "phone", line, get), digits)))
        md.append("")
    md += ["## Idle: what each process contributes", "",
           "Medians over the repeats of the idle wait: CPU milliseconds per minute and voluntary wakeups per minute of each process of the client tree, and the RssFile and RssAnon of each process (MiB).", "",
           "| Line | Client | Process | CPU ms/min | Wakeups/min | RssFile MiB | RssAnon MiB |", "|---|---|---|---|---|---|---|"]
    for line in par["lines"]:
        for c in clients:
            names = sorted({p for r_ in runs if r_["client"] == c and r_["line"] == line and not r_["error"] for p in (r_.get("idle_split") or {})})
            for pn in names:
                g = lambda k: med(pick(runs, c, line, lambda r_: r_["idle_split"][pn][k]))
                gm = lambda k: med(pick(runs, c, line, lambda r_: r_["idle_proc_mem"][pn][k]))
                f1 = lambda v, d=1: "n/a" if v is None else "%.*f" % (d, v)
                md.append("| %s | %s | %s | %s | %s | %s | %s |" % (line, c, pn, f1(g("cpu_ms_per_min")), f1(g("wakeups_per_min"), 0), f1(mib(gm("file"))), f1(mib(gm("anon")))))
    md.append("")
    md += ["## Was the client's CPU the limit?", "",
           "Median CPU of each process group during the throughput phases, as a percent of one core "
           "(the client has %s pinned core(s); the server has %s; the payload server and the load generator share their core). "
           "A client near 100%% of its cores was the limit; a server or generator near 100%% of its cores was in the way." % (par["client_cpus"].count(",") + 1, par["server_cpus"].count(",") + 1), "",
           "| Line | Client | Phase | Client CPU % of its pinned core(s) | Server CPU % | Payload server CPU % | Generator CPU % | Mbit/s |", "|---|---|---|---|---|---|---|---|"]
    for line in par["lines"]:
        for c in clients:
            for ph in [p for p in ("down1", "up1", "down8", "up8") if p in par.get("phases", ["down1", "up1", "down8", "up8"])]:
                g = lambda k: med(pick(runs, c, line, phase(ph, k)))
                f = lambda v: "n/a" if v is None else "%.0f" % v
                md.append("| %s | %s | %s | %s | %s | %s | %s | %s |" % (line, c, ph + (" (paced)" if line == "xhttp" and ph.startswith("up") else ""), f(g("client_cpu_pct_of_pinned")), f(g("server_cpu_pct")),
                                                                       f(g("payload_cpu_pct")), f(g("generator_cpu_pct")), f(g("mbit_s"))))
    md.append("")
    md += ["## Threads of the client's tree (first repeat of each client and line)", "",
           "CPU seconds per thread name during each phase (user + system), the busiest threads first. One thread near the length of the phase is a ceiling.", "",
           "| Line | Client | Phase | Threads: process / thread name user s + system s |", "|---|---|---|---|"]
    for line in par["lines"]:
        for c in clients:
            first = next((r for r in runs if r["client"] == c and r["line"] == line and not r["error"] and r.get("phases")), None)
            if not first:
                continue
            for ph, v in first["phases"].items():
                th = "; ".join("%s / %s %.2f + %.2f" % (t["process"], t["thread"], t["user_s"], t["system_s"]) for t in v.get("threads", [])[:4]) or "n/a"
                md.append("| %s | %s | %s (%.1f s) | %s |" % (line, c, ph, v["seconds"], th))
    md += ["", "## Idle wakeups by thread (first repeat of each client and line)", "",
           "Voluntary context switches per second during the idle wait, busiest threads first.", "",
           "| Line | Client | Threads: process / thread name wakeups per second |", "|---|---|---|"]
    for line in par["lines"]:
        for c in clients:
            first = next((r for r in runs if r["client"] == c and r["line"] == line and not r["error"]), None)
            if first:
                md.append("| %s | %s | %s |" % (line, c, "; ".join("%s / %s %.1f" % (t["process"], t["thread"], t["wakeups_per_s"]) for t in first.get("idle_threads", [])[:8]) or "none"))
    md.append("")
    flags = []
    for r in runs:
        for name, ph in (r.get("phases") or {}).items():
            tag = "%s %s r%d %s" % (r["client"], r["line"], r["repeat"], name)
            if ph["timed_out"] and not ph.get("paced"):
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
    inv = data["inventory"]
    md += ["## Unpacked executables", "", "| Client | Bytes |", "|---|---|"]
    for c in clients:
        if c in inv:
            md.append("| %s | %d |" % (CLIENT_TITLES.get(c, c), sum(f["bytes"] for f in inv[c])))
    for c, v in (data.get("stock_info") or {}).items():
        md.append("| %s | %d |" % (CLIENT_TITLES.get(c, c), v["unpacked_bytes"]))
    md.append("")
    if data.get("stock_info"):
        md += ["## The stock engines: what was downloaded", "", "| Engine | Version | Asset | Download bytes | sha256 of the download | Checked against |", "|---|---|---|---|---|---|"]
        for c, v in data["stock_info"].items():
            md.append("| %s | %s | %s | %d | %s | %s |" % (CLIENT_TITLES.get(c, c), v["version"], v["asset"], v["download_bytes"], v["sha256"], v["checked_against"]))
        md.append("")
    md += ["## Commands", "", "```", data["commands"].strip(), "```", ""]
    open(sys.argv[2], "w").write("\n".join(md))


main()
