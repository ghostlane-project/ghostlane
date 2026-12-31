"""Where the time of the engine's processor thread goes, engine by engine: what the program itself does, by call and by
function, and what the system does on top of it. A lab's, not to be merged.

  perflab.py measure … as speed.py's, with VARIANTS as knoblab.py's, ORDER=U|D, STREAMS=n and PERF=the program"""
import collections, os, re, subprocess, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import speed
speed.at_rest = lambda command, ports, cpus, log, line: {}
speed.ceiling = lambda ports, seconds: {}
VARIANTS = os.environ.get("VARIANTS", "").split(";")
PERF = os.environ.get("PERF", "perf")
CALLS = (("read the tunnel", "tun_chr_read_iter"), ("write the tunnel", "tun_chr_write_iter"), ("send", "tcp_sendmsg"), ("send datagrams", "udp_sendmsg"),
         ("receive", "tcp_recvmsg"), ("receive datagrams", "udp_recvmsg"), ("receive datagrams", "__x64_sys_recvmmsg"), ("wait", "do_epoll_wait"), ("wait", "__x64_sys_futex"))


def split(data, comm, rate):
    """Seconds of a gigabyte by what was being done, and by function."""
    text = subprocess.run([PERF, "script", "-i", data, "-F", "comm,ip,sym"], capture_output=True, text=True).stdout
    groups, leaves, total = collections.Counter(), collections.defaultdict(collections.Counter), 0
    for sample in text.split("\n\n"):
        rows = [r for r in sample.split("\n") if r.strip()]
        if not rows:
            continue
        total += 1
        chain = [p[1].split("+0x")[0].strip() for p in (r.split(None, 1) for r in rows[1:]) if len(p) > 1]
        if not chain:
            continue
        if not rows[0].strip().startswith(comm):
            key = "(others)"
        elif any(n in ("handle_softirqs", "__do_softirq") for n in chain):
            key = "(softirq)"
        elif any(re.match("(asm_)?sysvec_|asm_common_int|asm_exc", n) for n in chain):
            key = "(interrupt)"
        else:
            key = next((label for n in chain for label, mark in CALLS if n == mark), None) or ("other calls" if any(n.startswith("do_syscall_64") or n.startswith("entry_SYSCALL") for n in chain) else "the program")
        groups[key] += 1
        leaves[key][chain[0]] += 1
    for key, n in groups.most_common(12):
        print("  %-20s %5.1f %%  %.4f s/GB | %s" % (key, 100 * n / total, n / total / rate, ", ".join("%s %.1f" % (leaf[:60], 100 * k / total) for leaf, k in leaves[key].most_common((40 if key == "the program" else 14) if n > total / 20 else 3))), flush=True)


def at_work(command, ports, cpus, seconds, log, page_cpus, line):
    name = os.path.basename(log)[:-4].rsplit("-", 1)[1]
    for variant in VARIANTS if name == "ghostlane" else [""]:
        told = dict(word.split("=", 1) for word in variant.split())
        os.environ.update(told)
        group, _, _ = speed.started(command, ports[0], cpus, log)
        try:
            load = speed.Load(ports[0], os.environ.get("ORDER", "D"), int(os.environ.get("STREAMS", "1")), True)
            time.sleep(0.5)
            moved, cpu, at = sum(load.moved), group.cpu_seconds(), time.monotonic()
            data = os.path.abspath("perf-%s.data" % name)
            subprocess.run([PERF, "record", "-q", "-F", "3000", "-g", "-a", "-C", str(speed.layout()[0]), "-o", data, "--", "sleep", str(seconds)], stderr=subprocess.DEVNULL)
            took, bytes_, spent = time.monotonic() - at, sum(load.moved) - moved, group.cpu_seconds() - cpu
            load.stop()
            print("\nPERF %s %s %s: %.2f Gbit/s, %.3f s/GB, busy %.2f" % (line, name, variant, bytes_ * 8 / took / 1e9, spent / (bytes_ / 1e9), spent / took), flush=True)
            split(data, {"ghostlane": "ghostlane", "previous": "ghostlane"}.get(name, name[:12]), bytes_ / took / 1e9)
        finally:
            group.end()
            for word in told:
                os.environ.pop(word, None)
    return {}


print(next((l.split(":", 1)[1].strip() for l in open("/proc/cpuinfo") if l.startswith("model name")), "?"), flush=True)
speed.at_work = at_work
speed.main()
