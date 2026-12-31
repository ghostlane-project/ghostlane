"""One upload in VPN mode, engine by engine and with an engine told different things, and what held it up: the sender's
socket, the interface, who was busy. A lab's, not to be merged.

  vpnlab.py measure … as speed.py's, with VARIANTS="A=1;A=2 B=3" (an empty one is the engine as it is)"""
import os, re, resource, statistics, subprocess, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lines, speed
speed.at_rest = lambda command, ports, cpus, log, line: {}
speed.ceiling = lambda ports, seconds: {}
VARIANTS = os.environ.get("VARIANTS", "").split(";")
FOUND = {}


def interface():
    row = next(r for r in open("/proc/self/net/dev") if r.strip().startswith(lines.TUN + ":")).split(":")[1].split()
    return [int(row[i]) for i in (0, 1, 8, 9)]  # what the engine wrote, bytes and packets; what it read


def counted():
    told = {}
    for name in ("/proc/net/netstat", "/proc/net/snmp"):
        rows = open(name).read().splitlines()
        for head, row in zip(rows[::2], rows[1::2]):
            for key, value in list(zip(head.split(), row.split()))[1:]:
                told[head.split(":")[0] + "." + key] = int(value)
    return told


def at_work(command, ports, cpus, seconds, log, page_cpus, line):
    name = os.path.basename(log)[:-4].rsplit("-", 1)[1]
    for variant in VARIANTS if name == "ghostlane" else [""]:
        told = dict(word.split("=", 1) for word in variant.split())
        os.environ.update(told)
        group, _, _ = speed.started(command, ports[0], cpus, log)
        try:
            for order in ("U", "D"):
                load = speed.Load(ports[0], order, 1, True)
                time.sleep(0.5)
                mine = lambda: sum(resource.getrusage(resource.RUSAGE_SELF)[:2])
                before, moved, cpu, own, at = interface(), sum(load.moved), group.cpu_seconds(), mine(), time.monotonic()
                known = counted()
                time.sleep(seconds)
                took, bytes_, spent, own = time.monotonic() - at, sum(load.moved) - moved, group.cpu_seconds() - cpu, mine() - own
                after, more = interface(), counted()
                said = subprocess.run(["ss", "-tinm", "dst", speed.PAYLOAD_IP], capture_output=True, text=True).stdout
                load.stop()
                keep = " ".join(re.findall(r"(?<!\S)((?:bbr|cubic|reno)(?!\S)|mss:\S+|pmtu:\S+|rtt:\S+|cwnd:\S+|ssthresh:\S+|busy:\S+|rwnd_limited:\S+|sndbuf_limited:\S+|retrans:\S+|notsent:\S+|unacked:\S+|snd_wnd:\S+|rcv_space:\S+|skmem:\S+|dsack\S*|reord\S*)", said))
                changed = {k.split(".")[1]: more[k] - known.get(k, 0) for k in more if more[k] - known.get(k, 0) > 20 and re.search("Loss|Retr|Backlog|Drop|Prune|Delayed|AutoCork|SndQ|Coalesce|Recov|DSACK|Undo|Reorder|WantZero|Zero", k)}
                read, wrote = after[3] - before[3], after[1] - before[1]
                print("VPN %-10s %-30s %s %6.2f Gbit/s %.3f s/GB busy %.2f, the sender %.2f | %5.0f k packets/s of %5.1f KiB read, %5.0f k/s of %5.1f KiB written | %s | %s" % (
                    name, variant, order, bytes_ * 8 / took / 1e9, spent / (bytes_ / 1e9), spent / took, own / took,
                    read / took / 1e3, (after[2] - before[2]) / max(1, read) / 1024, wrote / took / 1e3, (after[0] - before[0]) / max(1, wrote) / 1024, keep, changed), flush=True)
                FOUND.setdefault((name, variant, order), []).append((bytes_ * 8 / took / 1e9, spent / (bytes_ / 1e9), spent / took, own / took))
        finally:
            group.end()
            for word in told:
                os.environ.pop(word, None)
    return {}


speed.at_work = at_work
speed.main()
print("\n### vpn, %s\n" % speed.machine())
print("| engine | way | Gbit/s | s/GB | busy | the sender |\n|---|---|---|---|---|---|")
for (name, variant, order), rows in sorted(FOUND.items(), key=lambda kv: kv[0][2]):
    print("| %s %s | %s | %s |" % (name, variant, order, " | ".join("%.3f" % statistics.median(r[i] for r in rows) for i in range(4))))
