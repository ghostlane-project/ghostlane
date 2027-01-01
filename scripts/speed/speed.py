#!/usr/bin/env python3
"""How fast Ghostlane's engine is, beside three other engines: the numbers of the release page's table.

To repeat it, on a Linux computer (x86-64, four processor threads) that has nothing else to do:

  sudo python3 scripts/speed/speed.py run            the whole of it, about an hour and a half
  sudo python3 scripts/speed/speed.py run --quick    one protocol, in five minutes

It downloads the four engines from their projects' releases, each held to its sha256, measures them and prints the
table. Everything it wrote is in the folder ghostlane-speed: every try, and the settings and the log of every program.
The parts, as the release uses them:

  speed.py fetch <dir>                    the other engines, the servers and the routing lists of engines.json
  speed.py release <dir> [--version V] [--before]
                                          Ghostlane's engine of a release: the latest one, V, or the one before V
  speed.py latest [--version V] [--before]
                                          prints the version of the latest one, or of the one before it or before V
  speed.py measure --engines <dir> --ghostlane <ghostlane-engine> --out <file.json>
                   [--previous <ghostlane-engine>] [--lines reality,...] [--tries 5] [--seconds 4]
  speed.py pins                           engines.json with the newest release of each project, for a person to look at

Measuring needs root: it makes cgroups and a second network and changes the three system settings in SYSTEM; all of it
it takes back. The programs it starts run as whoever called sudo. The second network stands for another computer: the
servers are in it, and what the engines are to reach, and a cable between the two is the only way there. For every
line of lines.py it starts one official server over there and then, try after try, each engine in turn (`in_turn`). An
engine has one processor thread to itself, and the work on its packets is on it too;
what loads it runs on the thread beside it, the servers on another core. A try is the engine started twice. First: its
start, the first answer through it, a rest, and 500 connections held open. Then, fresh again: one download, one
upload, and eight downloads at once with a small page fetched again and again beside them, each for the same few
seconds. The first few tries have three starts more: many new connections; a call beside eight downloads; and a page and
a download over the line between two towns, a router with a delay, a limit and some loss (ROAD).

What is carried is TLS 1.3, as nearly all of a person's traffic is: a real handshake, two short exchanges, and then
records of the right shape full of random bytes, so that the load is not spent on a cipher. It matters: with the
Vision flow an engine may stop encrypting what is encrypted already. The line "plain" is the first line without that.
In the line "vpn" the first line is used as a VPN: the engine has no port, the system hands it the packets of the
programs. The line "lists" is the first line with the largest public routing lists loaded: only its start and its
memory are taken. The memory is what the engine itself holds (anonymous memory: a phone counts that against a VPN),
the processor time is the kernel's count for its cgroup. The bytes are sent from a file in memory and dropped unread
by the kernel, so that this program costs little; what it can move with no engine between is measured too, as
"ceiling".

An engine that has no such line, or fails twice, is written down as that and never stops the others. The numbers go to
the file; the log says what ran, not how fast.
"""
import argparse
import base64
import concurrent.futures
import contextlib
import ctypes
import fcntl
import gzip
import hashlib
import io
import ipaddress
import json
import math
import os
import re
import resource
import select
import shutil
import signal
import socket
import ssl
import statistics
import struct
import subprocess
import sys
import tarfile
import tempfile
import threading
import time
import urllib.error
import urllib.request
import uuid
import zipfile

sys.dont_write_bytecode = True  # as root it would leave files a person cannot delete
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import lines as speed_lines  # noqa: E402

PAYLOAD_IP = "198.51.100.7"  # TEST-NET-2: an address no engine takes for a private one
NET, NEAR, FAR, HERE_IP = "ghostlane-speed", "gl-speed-near", "gl-speed-far", "203.0.113.2"
CLIENTS = ("ghostlane", "previous", "singbox", "xray", "mihomo")
PHASES = (("down", "D", 1), ("up", "U", 1), ("many", "D", 8))
SLOW = 0.1  # Gbit/s: a line below it takes seconds to carry what was queued in it, and the next load would share it with that
OPEN = 500  # connections held at once: a phone with a few busy apps has this many
PAGE = 1 << 16
# The line between two towns, which the cable is not: what the servers of most people are behind.
ROAD = {"rate": "300mbit", "delay": "20ms", "loss": "0.5%", "limit": "2500"}  # each way; the limit is the packets a router holds
# Which packets that line loses is chance, and in four seconds it made a twelfth of the speed: one and the same engine had
# 193 and 221 Mbit/s. And BBR stops for a fifth of a second every ten to see how near the other end is, which was within
# eight seconds or not: 285 or 276. Eleven have it in them once, and every try comes out within a hundredth.
ROAD_SECONDS = 11
ROAD_NET, ROAD_ENDS = "ghostlane-road", (("gl-road-near", "10.78.1."), ("gl-road-far", "10.78.2."))
CALL, CALL_EVERY = 160, 0.005  # bytes of a call's packet, and seconds from one to the next: enough of them for the slowest of a hundred
LOST = 1000.0  # ms: a packet that never came counts as this late
MANY_NEW = 32  # connections that are opened at the same time
FORGET = "net.ipv4.tcp_max_tw_buckets"  # how many closed connections the system remembers
REPO = "ghostlane-project/ghostlane"
RELEASE_KEY = os.path.join(HERE, "..", "..", "cli", "packaging", "cli-release.pub.pem")
# a full TLS 1.3 record as it is on the wire: its head, 16 KB, the kind of what is in it and the tag
RECORD = 5 + (1 << 14) + 17
RECORDS = 64
ROOM_HOST = "GATE_JITSI_HOSTS"  # where scripts/gate-jitsi.sh says its host is
AMNEZIAWG = "amneziawg-go"  # AmneziaWG's own server, which its project publishes as source alone
# out of the archive of sing-box's rule sets: the file it becomes, and its name there
RULE_SETS = {"names.srs": "rule-set-geosite/geosite-%s.srs" % speed_lines.NAMES,
             "addresses.srs": "rule-set-geoip/geoip-%s.srs" % speed_lines.ADDRESSES}


def say(text):
    print("speed %s  %s" % (time.strftime("%H:%M:%S"), text), flush=True)


def engines():
    with open(os.path.join(HERE, "engines.json")) as f:
        return json.load(f)


# ------------------------------------------------------------------ programs


def ask(url):
    """The answer of a page. GitHub's API lets an address without a token ask it sixty times an hour: `run` does without it."""
    request = urllib.request.Request(url, headers={"User-Agent": "ghostlane-speed"})
    token = os.environ.get("GH_TOKEN")
    if token and url.startswith("https://api.github.com/"):
        request.add_header("Authorization", "Bearer " + token)
    try:
        return urllib.request.urlopen(request, timeout=300)
    except urllib.error.URLError as e:
        raise SystemExit("%s: %s" % (url, e))


def get(url):
    with ask(url) as answer:
        return answer.read()


def unpack(url, blob, member):
    """The program inside a release's file."""
    if url.endswith(".tar.gz"):
        with tarfile.open(fileobj=io.BytesIO(blob)) as tar:
            name = next(m for m in tar.getmembers() if m.isfile() and os.path.basename(m.name) == member)
            return tar.extractfile(name).read()
    if url.endswith(".zip"):
        with zipfile.ZipFile(io.BytesIO(blob)) as archive:
            return archive.read(member)
    return gzip.decompress(blob) if url.endswith(".gz") else blob


def pinned(url, sha256):
    blob = get(url)
    if hashlib.sha256(blob).hexdigest() != sha256:
        raise SystemExit("%s: its sha256 is not the one it should have" % url)
    return blob


def write(path, blob):
    with open(path, "wb") as f:
        f.write(blob)


def varint(data, at):
    value = shift = 0
    while True:
        byte = data[at]
        at, value, shift = at + 1, value | (byte & 127) << shift, shift + 7
        if byte < 128:
            return value, at


def fields(data):
    """The fields of a protobuf message: their numbers and their values."""
    at = 0
    while at < len(data):
        tag, at = varint(data, at)
        if tag & 7 == 2:
            size, at = varint(data, at)
            yield tag >> 3, data[at:at + size]
            at += size
        elif tag & 7 == 0:
            value, at = varint(data, at)
            yield tag >> 3, value
        else:
            raise ValueError("a field of kind %d" % (tag & 7))


def entry(path, name):
    """The messages of one list in a geosite.dat or geoip.dat."""
    with open(path, "rb") as f:
        data = memoryview(f.read())
    for _, one in fields(data):
        first, code = next(fields(one))
        if first == 1 and bytes(code).decode().lower() == name:
            return [dict(fields(value)) for number, value in fields(one) if number == 2]
    raise SystemExit("%s has no list %s" % (path, name))


def mihomo_lists(folder, mihomo):
    """The two lists in mihomo's own compact form, which its own program makes out of a text."""
    names = entry(folder + "/geosite.dat", speed_lines.NAMES)
    if any(name.get(1) != 2 for name in names):
        raise SystemExit("the list of names has more than names and what is under them: mihomo's form cannot hold that")
    ranges = entry(folder + "/geoip.dat", speed_lines.ADDRESSES)
    for name, behavior, rows in (
            ("names", "domain", ("+." + bytes(n[2]).decode() for n in names)),
            ("addresses", "ipcidr", ("%s/%d" % (ipaddress.ip_address(bytes(r[1])), r.get(2, 0)) for r in ranges))):
        text = "%s/%s.txt" % (folder, name)
        with open(text, "w") as f:
            f.write("\n".join(rows) + "\n")
        subprocess.run([mihomo, "convert-ruleset", behavior, "text", text, "%s/%s.mrs" % (folder, name)], check=True, capture_output=True)
        os.remove(text)


def fetch(folder):
    os.makedirs(folder, exist_ok=True)
    for name, engine in engines().items():
        path = os.path.join(folder, name)
        if "files" in engine:
            os.makedirs(path, exist_ok=True)
            for file, sha256 in engine["files"].items():
                blob = pinned(engine["url"] + file, sha256)
                if file.endswith(".zip"):
                    with zipfile.ZipFile(io.BytesIO(blob)) as archive:
                        for target, member in RULE_SETS.items():
                            write(os.path.join(path, target), archive.read(member))
                else:
                    write(os.path.join(path, file), blob)
        elif "url" in engine:
            write(path, unpack(engine["url"], pinned(engine["url"], engine["sha256"]), engine["member"]))
            os.chmod(path, 0o755)
        else:
            continue
        say("%s %s: downloaded, its sha256 is the pinned one" % (engine["title"], engine["version"]))
    mihomo_lists(os.path.join(folder, speed_lines.LISTS), os.path.join(folder, "mihomo"))
    say("the routing lists: in mihomo's own form too")


def releases():
    """Ghostlane's published versions, the newest first."""
    found = json.loads(get("https://api.github.com/repos/%s/releases?per_page=100" % REPO))
    tags = [r["tag_name"][1:] for r in found if not r["draft"] and re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", r["tag_name"])]
    return sorted(tags, key=numbers, reverse=True)


def numbers(version):
    return tuple(int(part) for part in version.split("."))


def before(version, known):
    """The newest of the known versions below this one, or None."""
    return next((v for v in sorted(known, key=numbers, reverse=True) if numbers(v) < numbers(version)), None)


def release(folder, version):
    """Ghostlane's engine as a release has it, held to the sums of that release."""
    name = "ghostlane-cli-%s-linux-amd64.tar.gz" % version
    base = "https://github.com/%s/releases/download/v%s/" % (REPO, version)
    sums = get(base + "ghostlane-cli-%s-SHA256SUMS" % version)
    signed(sums, get(base + "ghostlane-cli-%s-SHA256SUMS.sig" % version))
    sums = sums.decode()
    sha256 = next(row.split()[0] for row in sums.splitlines() if row.endswith(" " + name))
    os.makedirs(folder, exist_ok=True)
    path = os.path.join(folder, "ghostlane-engine")
    write(path, unpack(name, pinned(base + name, sha256), "ghostlane-engine"))
    os.chmod(path, 0o755)
    say("Ghostlane %s: downloaded, its sha256 is in the release's signed list" % version)
    return path


def signed(blob, signature):
    """Whether it is signed with the key this repository holds."""
    with tempfile.TemporaryDirectory() as folder:
        write(folder + "/sums", blob)
        write(folder + "/sig", signature)
        checked = subprocess.run(["openssl", "pkeyutl", "-verify", "-pubin", "-inkey", RELEASE_KEY, "-rawin", "-in", folder + "/sums",
                                  "-sigfile", folder + "/sig"], capture_output=True)
    if checked.returncode:
        raise SystemExit("the release's list of sums is not signed with cli/packaging/cli-release.pub.pem")


def latest():
    """The version of the latest release: where its page leads."""
    with ask("https://github.com/%s/releases/latest" % REPO) as answer:
        return answer.geturl().rsplit("/v", 1)[1]


def pins():
    table = engines()
    for engine in table.values():
        if "repo" not in engine:
            continue
        release = json.loads(get("https://api.github.com/repos/%s/releases/latest" % engine["repo"]))
        version = release["tag_name"].rsplit("/", 1)[-1].lstrip("v")
        url = engine["url"].replace(engine["version"], version)
        digests = {a["browser_download_url"]: a.get("digest") or "" for a in release["assets"]}

        def sha256(of):
            if not digests.get(of, "").startswith("sha256:"):
                raise SystemExit("%s %s has no file %s with a sha256" % (engine["repo"], version, of))
            return digests[of].split(":", 1)[1]

        if "files" in engine:
            engine.update(version=version, url=url, files={file: sha256(url + file) for file in engine["files"]})
        else:
            engine.update(version=version, url=url, sha256=sha256(url))
    print(json.dumps(table, indent=2))


# ------------------------------------------------------- the other computer


def ip(*words):
    done = subprocess.run(["ip", *words], capture_output=True, text=True)
    if done.returncode:
        raise SystemExit("ip %s: %s" % (" ".join(words), done.stderr.strip()))


def mask(cpus):
    """A list of processors as /sys takes it: a hexadecimal number, with a comma between every 32 of them."""
    number, parts = sum(1 << int(cpu) for cpu in cpus.split(",")), []
    while number or not parts:
        parts.insert(0, "%x" % (number % (1 << 32)) if number < 1 << 32 else "%08x" % (number % (1 << 32)))
        number >>= 32
    return ",".join(parts)


def make_other_computer(engine_cpu, server_cpus):
    """A network of its own at the other end of a cable. Each side's packets are worked on by its own processors, as they
    are between two computers; with both ends on one, each would do some of the other's work."""
    remove_other_computer()
    ip("netns", "add", NET)
    ip("link", "add", NEAR, "mtu", "1500", "type", "veth", "peer", "name", FAR, "netns", NET)
    ip("address", "add", HERE_IP + "/24", "dev", NEAR)
    ip("link", "set", NEAR, "up")
    for device, address in (FAR, speed_lines.SERVER + "/24"), ("lo", PAYLOAD_IP + "/32"):
        ip("-n", NET, "address", "add", address, "dev", device)
        ip("-n", NET, "link", "set", device, "up")
    there = ["ip", "netns", "exec", NET]
    worked_on_by([], [NEAR], engine_cpu)
    worked_on_by(there, [FAR], server_cpus)
    for name in ("net.ipv4.tcp_rmem", "net.ipv4.tcp_wmem"):
        value = subprocess.run(["sysctl", "-n", name], check=True, capture_output=True, text=True).stdout
        subprocess.run(there + ["sysctl", "-qw", "%s=%s" % (name, " ".join(value.split()))], check=True)
    subprocess.run(there + ["sysctl", "-qw", FORGET + "=0"], check=True)
    Road.usual = subprocess.run(there + ["sysctl", "-n", "net.ipv4.tcp_congestion_control"], check=True, capture_output=True, text=True).stdout.strip()
    Road.there = make_road(server_cpus)
    payload_by()


def worked_on_by(where, devices, cpus):
    """Has what arrives at these devices worked on by these processors."""
    for device in devices:
        subprocess.run(where + ["unshare", "--mount", "bash", "-ec", 'at=$(mktemp -d); mount -t sysfs none "$at"; trap \'umount "$at"; rmdir "$at"\' EXIT; '
                                'echo "$1" > "$at/class/net/$0/queues/rx-0/rps_cpus"', device, mask(cpus)], check=True)


def remove_other_computer():
    """Also what a run that was killed left behind; what is not there is no mistake."""
    for words in (["route", "del", PAYLOAD_IP + "/32"], ["route", "del", speed_lines.SERVER + "/32"], ["link", "del", speed_lines.TUN],
                  ["link", "del", NEAR], ["link", "del", ROAD_ENDS[0][0]], ["netns", "del", ROAD_NET], ["netns", "del", NET]):
        subprocess.run(["ip", *words], capture_output=True)


def make_road(server_cpus):
    """A second way to the other computer, over a router that holds every packet back, lets no more through than a line
    does and loses some. Each packet is on it as it would be on a real one: what a system or an engine hands over as one
    large piece is taken apart before. Whether it is there: a system may come without netem or BBR."""
    for module in "sch_netem", "tcp_bbr":
        subprocess.run(["modprobe", module], capture_output=True)
    try:
        ip("netns", "add", ROAD_NET)
        for (device, network), where in zip(ROAD_ENDS, ([], ["-n", NET])):
            ip(*where, "link", "add", device, "mtu", "1500", "gso_max_segs", "1", "type", "veth", "peer", "name", device, "netns", ROAD_NET)
            ip(*where, "address", "add", network + "2/30", "dev", device)
            ip(*where, "link", "set", device, "up")
            ip("-n", ROAD_NET, "address", "add", network + "1/30", "dev", device)
            ip("-n", ROAD_NET, "link", "set", device, "up")
        for (device, network), end in zip(ROAD_ENDS, (HERE_IP, speed_lines.SERVER)):
            ip("-n", ROAD_NET, "route", "add", end + "/32", "via", network + "2", "dev", device)
            subprocess.run(["tc", "-n", ROAD_NET, "qdisc", "add", "dev", device, "root", "netem", *(word for pair in ROAD.items() for word in pair)], check=True, capture_output=True)
        router = ["ip", "netns", "exec", ROAD_NET]
        subprocess.run(router + ["sysctl", "-qw", "net.ipv4.ip_forward=1"], check=True, capture_output=True)
        worked_on_by(router, [device for device, _ in ROAD_ENDS], server_cpus)
        by_road(True)
        by_road(False)
        return True
    except (SystemExit, OSError, subprocess.CalledProcessError) as e:
        say("no line between two towns here: %s" % (getattr(e, "stderr", None) or e))
        by_road(False)
        return False


def by_road(there):
    """Has both computers send by the road, or by the cable again. The servers on the road have the system's BBR, as
    nearly everybody who sets one up gives it; on a cable without loss it has no work."""
    near, far = ROAD_ENDS
    if there:
        ip("route", "replace", speed_lines.SERVER + "/32", "via", near[1] + "1", "dev", near[0], "src", HERE_IP)
        ip("-n", NET, "route", "replace", HERE_IP + "/32", "via", far[1] + "1", "dev", far[0], "src", speed_lines.SERVER)
    else:
        for where, end in ([], speed_lines.SERVER), (["-n", NET], HERE_IP):
            subprocess.run(["ip", *where, "route", "del", end + "/32"], capture_output=True)
    control = "bbr" if there else Road.usual
    subprocess.run(["ip", "netns", "exec", NET, "sysctl", "-qw", "net.ipv4.tcp_congestion_control=" + control], check=there, capture_output=True)


class Road:
    """Whether there is one, and what the servers' system sends by otherwise."""
    there = False
    usual = "cubic"


def payload_by(*way):
    """The way from here to the payload past every engine. None when nothing is said, so that an engine that does not go
    by its server gets nowhere."""
    ip("route", "replace", *([] if way else ["unreachable"]), PAYLOAD_IP + "/32", *way)


@contextlib.contextmanager
def over_there():
    """What this thread opens in here, it opens on the other computer."""
    system = ctypes.CDLL(None, use_errno=True)

    def go(network):
        if system.setns(network.fileno(), 0x40000000):  # CLONE_NEWNET
            raise OSError(ctypes.get_errno(), "setns")

    with open("/proc/thread-self/ns/net") as here, open("/run/netns/" + NET) as there:
        go(there)
        try:
            yield
        finally:
            go(here)


def into_tunnel():
    """Sends what is meant for the payload into the interface of VPN mode, as soon as an engine is at the other end of it.
    Whether it is so."""
    def flags():
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as asked:
            try:
                said = fcntl.ioctl(asked, 0x8913, struct.pack("16s24x", speed_lines.TUN.encode()))  # SIOCGIFFLAGS
            except OSError:
                return None
        return struct.unpack_from("16xH", said)[0]

    def told(*words):
        return subprocess.run(["ip", *words], capture_output=True).returncode == 0

    now = flags()
    if now is not None and not now & 1:  # IFF_UP
        told("link", "set", speed_lines.TUN, "up")
        now = flags()
    if not (now or 0) & 0x40:  # IFF_RUNNING
        return False
    return told("address", "replace", speed_lines.TUN_IP + "/32", "dev", speed_lines.TUN) and told("route", "replace", PAYLOAD_IP + "/32", "dev", speed_lines.TUN)


def leave_tunnel():
    payload_by()
    subprocess.run(["ip", "link", "del", speed_lines.TUN], capture_output=True)  # Ghostlane's outlives its engine


# ------------------------------------------------------------------- cgroups


def caller():
    """Who called sudo, or None: the programs run as them and the files are theirs."""
    uid, gid = os.environ.get("SUDO_UID"), os.environ.get("SUDO_GID")
    return (int(uid), int(gid)) if uid and gid and uid != "0" else None


def give(folder):
    """Hands the folder and all in it to who called sudo."""
    who = caller()
    if who and os.path.isdir(folder):
        for path, _, files in os.walk(folder):
            for name in [path] + [os.path.join(path, file) for file in files]:
                os.lchown(name, *who)


class Peak:
    """The most a group held between this and `take`, looked at a hundred times a second."""

    def __init__(self, group):
        self.group, self.most, self.done = group, 0.0, False
        self.thread = threading.Thread(target=self.watch, daemon=True)
        self.thread.start()

    def watch(self):
        while not self.done:
            self.most = max(self.most, self.group.own_mib())
            time.sleep(0.01)

    def take(self):
        self.done = True
        self.thread.join(5)
        return self.most


class Group:
    """A cgroup of its own for one program and what it starts."""

    def __init__(self, name):
        self.path = "/sys/fs/cgroup/ghostlane-speed-" + name
        if os.path.exists(self.path):
            self.end()  # what a run that was killed left behind
        os.makedirs(self.path)

    def run(self, command, cpus, log, far=False, makes=False):
        """Starts `command` in the group, on `cpus`; its stdin stays open, which is how Ghostlane's engine is kept running.
        With `far` it runs on the other computer, where one that `makes` its interface may, and has a /run of its own. In VPN
        mode it may make its interface, or has one made for it."""
        enter = 'echo $$ > "$0/cgroup.procs" && exec taskset -c "$1" "${@:2}"'
        make = 'ip -batch - <<< "tuntap add dev $0 mode tun user $1"$\'\\n\'"address add $2/32 dev $0"$\'\\n\'"link set $0 up" && exec "${@:3}"'
        who = caller()
        if who:
            may = ["--inh-caps=+net_admin", "--ambient-caps=+net_admin"] if (makes if far else Way.tunnel == "its own") else []
            command = ["setpriv", "--reuid=%d" % who[0], "--regid=%d" % who[1], "--clear-groups"] + may + command
        if makes:
            command = ["bash", "-ec", 'mount -t tmpfs -o mode=1777 none /run; exec "$@"', "-"] + command
        if far:
            command = ["ip", "netns", "exec", NET] + command
        elif Way.tunnel == "made for it":
            command = ["bash", "-c", make, speed_lines.TUN, str(who[0] if who else 0), speed_lines.TUN_IP] + command
        with open(log, "ab") as out:
            return subprocess.Popen(["bash", "-c", enter, self.path, cpus] + command, stdin=subprocess.PIPE, stdout=out, stderr=out,
                                    start_new_session=True, env=dict(os.environ, HYSTERIA_DISABLE_UPDATE_CHECK="1", HYSTERIA_LOG_LEVEL="error"))

    def pids(self):
        with open(self.path + "/cgroup.procs") as f:
            return [int(pid) for pid in f.read().split()]

    def cpu_seconds(self):
        with open(self.path + "/cpu.stat") as f:
            return int(f.readline().split()[1]) / 1e6

    def own_mib(self):
        """The anonymous memory of every process in the group."""
        total = 0
        for pid in self.pids():
            try:
                with open("/proc/%d/status" % pid) as f:
                    total += sum(int(line.split()[1]) for line in f if line.startswith("RssAnon:"))
            except OSError:
                continue  # it has just ended
        return total / 1024

    def empty(self):
        """Whether nothing in the group lives: a program that is killed stays in it, unlisted, until the last of its threads is
        gone, which is a while where the system has to take down an interface of its."""
        with open(self.path + "/cgroup.events") as f:
            return "populated 0" in f.read()

    def end(self):
        with open(self.path + "/cgroup.kill", "w") as f:
            f.write("1")
        until = time.monotonic() + 20
        while not self.empty() and time.monotonic() < until:
            time.sleep(0.05)
        os.rmdir(self.path)


# --------------------------------------------------------------- the payload


def records():
    """TLS 1.3 records with data in them, as anyone sees them who has not the key: the content is random bytes."""
    head = b"\x17\x03\x03" + struct.pack(">H", RECORD - 5)
    return b"".join(head + os.urandom(RECORD - 5) for _ in range(RECORDS))


def raw(conn):
    """The connection under a TLS one: what is written to it goes out as it is."""
    return super(ssl.SSLSocket, conn) if isinstance(conn, ssl.SSLSocket) else conn


class Records:
    """The records in a file in memory. The kernel sends its pages as they are, so sending costs next to nothing."""

    def __init__(self):
        self.file = open(os.memfd_create("records"), "r+b", buffering=0)
        self.size = self.file.write(records())

    def send(self, conn, at):
        """Sends some of them from `at` on, and tells how many bytes went and where the next ones begin."""
        while True:
            try:
                count = os.sendfile(conn.fileno(), self.file.fileno(), at, min(self.size - at, 1 << 19))
                return count, (at + count) % self.size
            except BlockingIOError:
                select.select([], [conn], [], conn.gettimeout())


def at_once(conn):
    """Has small pieces leave as they are written, as web servers and browsers do. Otherwise each waits until the other
    side acknowledges the one before, for 40 ms, and a page through any engine takes that long at least."""
    conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)


SPACE = bytearray(1 << 20)


def drop(conn):
    """Takes up to a megabyte that came; the kernel throws it away and SPACE stays as it was. 0: the other side has ended."""
    return raw(conn).recv_into(SPACE, len(SPACE), socket.MSG_TRUNC)


def payload(port, folder):
    """What the engines carry: `D` is answered with bytes until the reader goes, `P` with one page, `?` with a line, and
    `U` and `K` are read to their end, which for `K` is all it is: a connection that is there. A connection that begins
    with a TLS hello has its handshake first, and inside it two short exchanges, the second of them its order. A packet
    (UDP, the same port) goes back to whoever sent it."""
    data = Records()
    cert, key = ("%s/payload-%d.%s" % (folder, port, kind) for kind in ("crt", "key"))  # two of these run at once
    openssl("req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256", "-nodes", "-days", "2", "-subj", "/CN=payload",
            "-keyout", key, "-out", cert)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_3
    context.load_cert_chain(cert, key)

    def serve(conn):
        try:
            at_once(conn)
            if conn.recv(1, socket.MSG_PEEK) == b"\x16":
                conn = context.wrap_socket(conn, server_side=True)
                conn.sendall(conn.recv(1))
            with conn:
                order, at = conn.recv(1), 0
                if order == b"?":
                    conn.sendall(b"here\n")
                    return
                if order != b"K":
                    conn.sendall(b"+")
                if order == b"P":
                    while at < PAGE:
                        at = data.send(conn, at)[1]
                elif order == b"D":
                    while True:
                        at = data.send(conn, at)[1]
                elif order in (b"U", b"K"):
                    while drop(conn):
                        pass
        except OSError:
            conn.close()

    def echo():
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as packets:
            packets.bind((PAYLOAD_IP, port))
            while True:
                packets.sendto(*packets.recvfrom(2048))

    threading.Thread(target=echo, daemon=True).start()
    with socket.create_server((PAYLOAD_IP, port), backlog=1024) as listener:
        while True:
            conn, _ = listener.accept()
            threading.Thread(target=serve, args=(conn,), daemon=True).start()


def read_exactly(conn, count):
    data = b""
    while len(data) < count:
        part = conn.recv(count - len(data))
        if not part:
            raise OSError("closed")
        data += part
    return data


def through(port, timeout, order, tls):
    """A connection to the payload through the engine, its order given and answered; TLS 1.3 when `tls`."""
    conn = reach(port, timeout)
    try:
        if tls:
            conn = CLIENT.wrap_socket(conn, server_hostname="example.com")
            conn.sendall(b"1")
            read_exactly(conn, 1)
        conn.sendall(order.encode())
        if order in "PDU":
            read_exactly(conn, 1)
        return conn
    except BaseException:
        conn.close()
        raise


def nobody_checks():
    """The load's own TLS: the certificate is made for the run, and it is the engines that are measured."""
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.check_hostname, context.verify_mode = False, ssl.CERT_NONE
    context.minimum_version = ssl.TLSVersion.TLSv1_3
    context.set_alpn_protocols(["h2", "http/1.1"])
    return context


CLIENT = nobody_checks()


def reach(port, timeout):
    """A connection to the payload through the SOCKS5 port of the engine; past every engine when there is no such port."""
    conn = socket.create_connection(("127.0.0.1", Way.socks) if Way.socks else (PAYLOAD_IP, port), timeout=timeout)
    at_once(conn)
    if not Way.socks:
        return conn
    try:
        conn.sendall(b"\x05\x01\x00")
        if read_exactly(conn, 2) != b"\x05\x00":
            raise OSError("SOCKS: no")
        conn.sendall(b"\x05\x01\x00\x01" + socket.inet_aton(PAYLOAD_IP) + struct.pack(">H", port))
        answer = read_exactly(conn, 4)
        if answer[1] != 0:
            raise OSError("SOCKS: refused")
        read_exactly(conn, (read_exactly(conn, 1)[0] if answer[3] == 3 else {1: 4, 4: 16}[answer[3]]) + 2)
        return conn
    except BaseException:
        conn.close()
        raise


def packets(port):
    """A socket for packets to the payload through the engine, what stands before each of them, and the connection that
    keeps the way open (None in VPN mode)."""
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    if not Way.socks:
        sock.connect((PAYLOAD_IP, port))
        return sock, b"", None
    asked = socket.create_connection(("127.0.0.1", Way.socks), timeout=10)
    try:
        asked.sendall(b"\x05\x01\x00")
        if read_exactly(asked, 2) != b"\x05\x00":
            raise OSError("SOCKS: no")
        asked.sendall(b"\x05\x03\x00\x01" + bytes(6))
        answer = read_exactly(asked, 4)
        if answer[1] != 0 or answer[3] != 1:
            raise OSError("SOCKS: no packets")
        address, there = socket.inet_ntoa(read_exactly(asked, 4)), struct.unpack(">H", read_exactly(asked, 2))[0]
        sock.connect(("127.0.0.1" if address == "0.0.0.0" else address, there))
        return sock, b"\x00\x00\x00\x01" + socket.inet_aton(PAYLOAD_IP) + struct.pack(">H", port), asked
    except BaseException:
        sock.close()
        asked.close()
        raise


class Way:
    """The SOCKS5 port every connection goes through, or None. In VPN mode, whether the engine's interface is made by
    itself ("its own") or for it."""
    socks = None
    tunnel = None


def answers(port):
    """Whether one request goes through the engine and back."""
    try:
        with through(port, 3, "?", tls=False) as conn:
            return read_exactly(conn, 5) == b"here\n"
    except OSError:
        return False


class Load:
    """`streams` connections moving bytes one way until told to stop."""

    def __init__(self, port, order, streams, tls):
        self.moved, self.failed, self.done = [0] * streams, [], False
        self.data = Records() if order == "U" else None
        self.threads = [threading.Thread(target=self.move, args=(i, port, order, tls), daemon=True) for i in range(streams)]
        for thread in self.threads:
            thread.start()

    def move(self, i, port, order, tls):
        try:
            with through(port, 20, order, tls) as conn:
                at = 0
                while not self.done:
                    if self.data:
                        count, at = self.data.send(conn, at)
                    else:
                        count = drop(conn)
                    if not count:
                        raise OSError("closed")
                    self.moved[i] += count
        except OSError as e:
            if not self.done:
                self.failed.append(str(e))

    def stop(self):
        self.done = True
        for thread in self.threads:
            thread.join(25)
        if self.data:
            self.data.file.close()


def hold_open(port, tls):
    """OPEN connections through the engine, each with one byte sent, all of them there at once."""
    held = []

    def one(_):
        held.append(through(port, 20, "K", tls))

    try:
        with concurrent.futures.ThreadPoolExecutor(20) as pool:
            list(pool.map(one, range(OPEN)))
    except BaseException:
        let_go(held)
        raise
    return held


def let_go(held):
    for conn in held:
        conn.close()


def page_times(port, seconds, tls):
    """How long each page took in ms, one after another for so long."""
    took, until = [], time.monotonic() + seconds
    while time.monotonic() < until:
        began = time.monotonic()
        with through(port, 20, "P", tls) as conn:
            left = PAGE
            while left > 0:
                count = drop(conn)
                if not count:
                    raise OSError("closed")
                left -= count
        took.append((time.monotonic() - began) * 1000)
        time.sleep(0.03)
    return took


def pages(socks, port, seconds, tls):
    """The middle time in ms a page takes, one after another for so long. It runs as a program of its own, so that it
    waits for the engine and not for the threads that load it."""
    Way.socks = socks or None
    print(statistics.median(page_times(port, seconds, tls)))


def call(socks, port, seconds):
    """Says how many ms 99 of 100 packets of a call take at most to the other end and back, and which share was lost; one
    that was lost counts as LOST late. A program of its own, as `pages`."""
    Way.socks = socks or None
    sock, head, asked = packets(port)
    came = {}

    def listen():
        while True:
            try:
                data = sock.recv(2048)
            except TimeoutError:
                continue
            except OSError:
                return
            came.setdefault(struct.unpack(">I", data[-CALL:][:4])[0], time.monotonic())

    def send(number):
        sock.send(head + struct.pack(">I", number) + bytes(CALL - 4))

    with sock, asked or contextlib.nullcontext():
        sock.settimeout(0.5)
        threading.Thread(target=listen, daemon=True).start()
        for number in range(1 << 31, (1 << 31) + 50):  # the way is open when the first one is back
            send(number)
            time.sleep(0.1)
            if came:
                break
        else:
            raise OSError("no packet came back")
        sent, began = [], time.monotonic()
        for number in range(int(seconds / CALL_EVERY)):
            time.sleep(max(0, began + number * CALL_EVERY - time.monotonic()))
            sent.append(time.monotonic())
            send(number)
        time.sleep(LOST / 1000)
    late = sorted(min(LOST, (came[number] - at) * 1000) if number in came else LOST for number, at in enumerate(sent))
    print(late[math.ceil(len(late) * 0.99) - 1], sum(number not in came for number in range(len(sent))) / len(sent))


def beside(*words, seconds):
    """Starts a program of this file on its own processors; what it says is there once it has ended."""
    cpus, *words = words
    program = subprocess.Popen(["taskset", "-c", cpus, sys.executable, "-I", os.path.abspath(__file__), *map(str, words)],
                               stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)

    def said(what):
        out, wrong = program.communicate(timeout=seconds + 60)
        if program.returncode:
            raise RuntimeError("%s: %s" % (what, (wrong.strip().splitlines() or ["it ended"])[-1][:200]))
        return [float(word) for word in out.split()]
    return said


def opened(port, seconds):
    """How many connections were opened in so many seconds, each asked something and closed once it answered. Among
    thousands a system loses one now and then: more than one of a hundred is the engine's."""
    counts, failed, until = [0] * MANY_NEW, [], time.monotonic() + seconds

    def one(i):
        while time.monotonic() < until:
            try:
                with through(port, 3, "?", tls=False) as conn:
                    read_exactly(conn, 5)
                counts[i] += 1
            except OSError as e:
                failed.append(str(e))

    threads = [threading.Thread(target=one, args=(i,), daemon=True) for i in range(MANY_NEW)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join(seconds + 15)
    if not sum(counts) or len(failed) * 100 > sum(counts):
        raise RuntimeError("new connections: " + (failed or ["none"])[0])
    return sum(counts)


# --------------------------------------------------------------- the servers


def openssl(*words):
    subprocess.run(["openssl"] + list(words), check=True, capture_output=True)


def borrowed_site(folder):
    """The TLS 1.3 site the Reality server borrows its handshake from."""
    cert, key = folder + "/site.crt", folder + "/site.key"
    openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=" + speed_lines.REALITY_NAME,
            "-addext", "subjectAltName=DNS:" + speed_lines.REALITY_NAME, "-keyout", key, "-out", cert)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_3
    context.set_alpn_protocols(["h2", "http/1.1"])
    context.load_cert_chain(cert, key)
    listener = socket.create_server(("127.0.0.1", 0), backlog=64)

    def serve(conn):
        try:
            conn.settimeout(15)
            with context.wrap_socket(conn, server_side=True) as tls:
                while tls.recv(4096):
                    pass
        except OSError:
            conn.close()

    def accept():
        while True:
            conn, _ = listener.accept()
            threading.Thread(target=serve, args=(conn,), daemon=True).start()

    threading.Thread(target=accept, daemon=True).start()
    return "127.0.0.1:%d" % listener.getsockname()[1]


def pair(xray):
    """A private key and its public one, as Reality's settings have them."""
    out = subprocess.run([xray, "x25519"], check=True, capture_output=True, text=True).stdout
    return [row.split(":", 1)[1].strip() for row in out.splitlines() if ":" in row][:2]


def make_keys(xray, folder):
    private, public = pair(xray)
    client, server, (header, _) = ([base64.b64encode(base64.urlsafe_b64decode(key + "=")).decode() for key in pair(xray)] for _ in range(3))
    cert, cert_key = folder + "/server.crt", folder + "/server.key"
    openssl("req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256", "-nodes", "-days", "2",
            "-subj", "/CN=" + speed_lines.TLS_NAME, "-addext", "subjectAltName=DNS:" + speed_lines.TLS_NAME, "-keyout", cert_key, "-out", cert)
    with open(cert) as f:
        cert_sha256 = hashlib.sha256(ssl.PEM_cert_to_DER_cert(f.read())).hexdigest()
    return {"private": private, "public": public, "short_id": "ab12cd34", "uuid": str(uuid.uuid4()), "password": os.urandom(12).hex(),
            "wg_client": client, "wg_server": server, "wg_header": header,
            "ss_key": base64.b64encode(os.urandom(16)).decode(), "relay_port": free_ports(1)[0], "cert": cert,
            "room": "https://%s/speed%s" % (os.environ.get(ROOM_HOST), os.urandom(6).hex()), "room_key": os.urandom(32).hex(), "cert_key": cert_key, "cert_sha256": cert_sha256,
            "target": borrowed_site(folder)}


def free_ports(count):
    held = [socket.create_server(("127.0.0.1", 0)) for _ in range(count)]
    ports = [s.getsockname()[1] for s in held]
    for s in held:
        s.close()
    return ports


def attribute(kind, value):
    """One of a netlink message. A list is one with others in it."""
    if isinstance(value, list):
        kind, value = kind | 0x8000, b"".join(attribute(*each) for each in value)
    return struct.pack("HH", 4 + len(value), kind) + value + bytes(-len(value) % 4)


def ask_system(asked, family, order, *attributes):
    """What the system answers to one order in generic netlink."""
    body = struct.pack("BBH", order, 1, 0) + b"".join(attribute(*each) for each in attributes)
    asked.send(struct.pack("IHHII", 16 + len(body), family, 5, 1, 0) + body)  # a request, to be answered
    said = asked.recv(1 << 16)
    if struct.unpack_from("H", said, 4)[0] == 2:  # an error, or 0 for a thing done
        code = -struct.unpack_from("i", said, 16)[0]
        if code:
            raise OSError(code, os.strerror(code))
    return said


class SystemsWireGuard:
    """The WireGuard of Linux itself, on the other computer. It is told its settings the way `wg` does it."""

    def __init__(self, port, keys):
        ip("-n", NET, "link", "add", speed_lines.WG_TUN, "type", "wireguard")
        peer = [(1, base64.b64decode(keys["wg_client"][1])),
                (9, [(0, [(1, struct.pack("H", socket.AF_INET)), (2, socket.inet_aton(speed_lines.WG_CLIENT_IP)), (3, b"\x20")])])]
        with over_there(), socket.socket(socket.AF_NETLINK, socket.SOCK_RAW, 16) as asked:
            said = ask_system(asked, 16, 3, (2, b"wireguard\0"))
            at, number = 20, None
            while number is None:  # the family's number stands among what is told of it
                size, kind = struct.unpack_from("HH", said, at)
                number = struct.unpack_from("H", said, at + 4)[0] if kind == 1 else None
                at += size + -size % 4
            ask_system(asked, number, 1, (2, speed_lines.WG_TUN.encode() + b"\0"), (3, base64.b64decode(keys["wg_server"][0])),
                       (6, struct.pack("H", port)), (8, [(0, peer)]))
        far_end(1420)

    def end(self):
        ip("-n", NET, "link", "del", speed_lines.WG_TUN)


def far_end(mtu):
    """Gives the server's end of the tunnel its address."""
    ip("-n", NET, "address", "add", speed_lines.WG_SERVER_IP + "/24", "dev", speed_lines.WG_TUN)
    ip("-n", NET, "link", "set", speed_lines.WG_TUN, "mtu", str(mtu), "up")


def start_server(line, programs, keys, port, folder, cpus):
    path, log = "%s/%s-server.json" % (folder, line), "%s/%s-server.log" % (folder, line)
    line = speed_lines.server_line(line)
    kind = speed_lines.server_kind(line)
    if kind == "linux":
        try:
            return SystemsWireGuard(port, keys)
        except (OSError, SystemExit) as e:
            raise RuntimeError("its server did not start: %s" % e)
    if kind == "hysteria":
        settings = {"listen": "%s:%d" % (speed_lines.SERVER, port), "tls": {"cert": keys["cert"], "key": keys["cert_key"]},
                    "auth": {"type": "password", "password": keys["password"]}}
        command = [programs + "/hysteria", "server", "-c", path]
    elif kind == "olcrtc":
        settings = speed_lines.room_server(keys)
        # a build for tests alone goes to an address like the payload's, and only when it is told so
        command = ["env", "OLCRTC_TEST_ALLOW_PRIVATE_TARGETS=1", programs + "/olcrtc", path]
    elif kind == "singbox":
        settings = speed_lines.singbox_server(line, port, keys)
        command = [programs + "/singbox", "run", "-c", path]
    elif kind == "amneziawg-go":
        settings = speed_lines.amnezia_server(port, keys)
        command = [AMNEZIAWG, "-f", speed_lines.WG_TUN]
    else:
        settings = {"log": {"loglevel": "error", "access": "none"}, "inbounds": [speed_lines.server_inbound(line, port, keys)],
                    # unless it is told so, an Xray server takes nobody to an address like the payload's
                    "outbounds": [{"protocol": "freedom", "settings": {"firewall": [{"action": "allow"}]}}]}
        command = [programs + "/xray", "run", "-c", path]
    with open(path, "w") as f:
        json.dump(settings, f)
    give(folder)
    group = Group("server")
    # a room's server has to reach the call from here
    processes = [group.run(command, cpus, log, far=kind != "olcrtc", makes=line == "amneziawg")]
    if line == "relay":
        processes.append(group.run(speed_lines.relay_command(keys["relay_port"], keys, folder), cpus, log, far=True))
    time.sleep(1.5)
    try:
        if any(process.poll() is not None for process in processes):
            raise RuntimeError("it stopped")
        if kind == "amneziawg-go":
            tell(processes[0], settings)
    except (RuntimeError, OSError) as e:
        group.end()
        raise RuntimeError("its server did not start: %s: %s" % (e, tail(log)))
    return group


def tell(process, settings):
    """Gives the AmneziaWG server its settings the way its own tools do, over the socket it opens, and its interface an address."""
    with socket.socket(socket.AF_UNIX) as asked:
        asked.settimeout(10)
        asked.connect("/proc/%d/root/run/amneziawg/%s.sock" % (process.pid, speed_lines.WG_TUN))
        asked.sendall(settings.encode())
        said = asked.recv(4096).decode().strip()
    if said != "errno=0":
        raise RuntimeError(said)
    far_end(speed_lines.AMNEZIA_MTU)


def tail(path):
    with open(path, errors="replace") as f:
        return " | ".join(row.strip() for row in f.read().splitlines()[-3:])[:400]


# -------------------------------------------------------------------- a try


def started(command, port, cpus, log):
    """The engine in a group of its own once the first answer came through it, how long that took in ms, and what it
    held meanwhile at most."""
    if Way.tunnel:
        leave_tunnel()
    group = Group("client")
    began = time.monotonic()
    process = group.run(command, cpus, log)
    starting = Peak(group)
    try:
        while not ((not Way.tunnel or into_tunnel()) and answers(port)):
            if process.poll() is not None:
                raise RuntimeError("it stopped: " + tail(log))
            if time.monotonic() - began > 40:
                raise RuntimeError("nothing came through in 40 s: " + tail(log))
            time.sleep(0.002)
        took = (time.monotonic() - began) * 1000
        time.sleep(1.5)
        return group, took, starting.take()
    except BaseException:
        starting.take()
        group.end()
        raise


def at_rest(command, ports, cpus, log, line):
    """The engine's start, what it holds then, and with many connections open."""
    group, took, most = started(command, ports[0], cpus, log)
    try:
        result = {"start_ms": took, "starting_mib": most, "rest_mib": group.own_mib()}
        if line != speed_lines.LISTS:
            held = hold_open(ports[0], speed_lines.inside_tls(line))
            try:
                time.sleep(1)
                result["open_mib"] = group.own_mib()
            finally:
                let_go(held)
        return result
    finally:
        group.end()


def at_work(command, ports, cpus, seconds, log, page_cpus, line):
    """What the engine moves, and what that costs it."""
    group, _, _ = started(command, ports[0], cpus, log)
    try:
        return moving(group, ports, seconds, page_cpus, speed_lines.inside_tls(line))
    finally:
        group.end()


def settle(cpu):
    """Waits until the engine has carried what it still held of the load before, thirty seconds at most."""
    until = time.monotonic() + 30
    while time.monotonic() < until:
        before = cpu()
        time.sleep(0.5)
        if cpu() - before < 0.004:
            return


def moving(group, ports, seconds, page_cpus, tls):
    """The load one way after another through whatever is there; without a group nothing is asked about it."""
    port, page_port = ports
    result, peak = {}, 0.0
    cpu = group.cpu_seconds if group else lambda: 0.0
    for name, order, streams in PHASES:
        load = Load(port, order, streams, tls)
        time.sleep(0.5)  # the first half second is not counted: connections open, windows grow
        reader = None
        if name == "many" and group:
            reader = beside(page_cpus, "pages", Way.socks or 0, page_port, seconds, *["--tls"] * tls, seconds=seconds)
        t0, cpu0, moved0 = time.monotonic(), cpu(), sum(load.moved)
        while time.monotonic() - t0 < seconds:
            if name == "many" and group:
                peak = max(peak, group.own_mib())
            time.sleep(0.1)
        t1, cpu1, moved1 = time.monotonic(), cpu(), sum(load.moved)
        if reader:
            result["page_ms"], = reader("a page beside the downloads")
        load.stop()
        if load.failed or moved1 == moved0:
            raise RuntimeError("%s: %s" % (name, "; ".join(load.failed[:2]) or "nothing moved"))
        result[name + "_gbit"] = (moved1 - moved0) * 8 / 1e9 / (t1 - t0)
        result[name + "_cpu"] = (cpu1 - cpu0) / ((moved1 - moved0) / 1e9)
        if group and result[name + "_gbit"] < SLOW:
            settle(cpu)
    result["peak_mib"] = peak
    return result


def new_connections(command, ports, cpus, seconds, log):
    """What many new connections cost the engine."""
    group, _, _ = started(command, ports[0], cpus, log)
    try:
        cpu, began = group.cpu_seconds(), time.monotonic()
        count = opened(ports[0], seconds / 2)
        return {"opens": count / (time.monotonic() - began), "open_cpu": (group.cpu_seconds() - cpu) / count * 1000}
    finally:
        group.end()


def a_call(command, ports, cpus, seconds, log, page_cpus, line):
    """How late a call's packets are beside eight downloads. An engine that does not carry packets has no number."""
    group, _, _ = started(command, ports[0], cpus, log)
    try:
        load = Load(ports[0], "D", 8, speed_lines.inside_tls(line))
        try:
            time.sleep(0.5)
            late, lost = beside(page_cpus, "call", Way.socks or 0, ports[1], seconds, seconds=seconds)("a call")
        finally:
            load.stop()
        return {"call_ms": late, "call_lost": lost}
    finally:
        group.end()


def on_the_road(command, ports, cpus, seconds, log, line):
    """What a person far from the server has of the engine: a page alone, and one download."""
    by_road(True)
    try:
        group, _, _ = started(command, ports[0], cpus, log)
        try:
            tls = speed_lines.inside_tls(line)
            result = {"far_page_ms": statistics.median(page_times(ports[0], seconds, tls))}
            load = Load(ports[0], "D", 1, tls)
            time.sleep(2)  # not counted: both ends find out how wide the line is
            at, moved, cpu = time.monotonic(), sum(load.moved), group.cpu_seconds()
            time.sleep(ROAD_SECONDS)
            moved, cpu = sum(load.moved) - moved, group.cpu_seconds() - cpu
            result["far_mbit"] = moved * 8e-6 / (time.monotonic() - at)
            if moved:
                result["far_cpu"] = cpu / moved * 1e9
            load.stop()
            if load.failed:
                raise RuntimeError("on the road: " + load.failed[0])
            return result
        finally:
            group.end()
    finally:
        by_road(False)


def further(command, ports, cpus, seconds, log, page_cpus, line):
    """What the cable and the large loads do not show. What fails here leaves its own numbers out and no others."""
    found, parts = {}, [lambda: new_connections(command, ports, cpus, seconds, log), lambda: a_call(command, ports, cpus, seconds, log, page_cpus, line)]
    if Road.there and speed_lines.server_kind(speed_lines.server_line(line)) != "olcrtc":  # a room is not at the server's address
        parts.append(lambda: on_the_road(command, ports, cpus, seconds, log, line))
    for part in parts:
        try:
            found.update(part())
        except (RuntimeError, OSError, subprocess.TimeoutExpired) as e:
            say("%s: %s" % (os.path.basename(log)[:-4], e))
    return found


def layout():
    """Processor lists for the engine, what loads it, and the servers."""
    cores = set()
    for cpu in range(os.cpu_count()):
        with open("/sys/devices/system/cpu/cpu%d/topology/thread_siblings_list" % cpu) as f:
            cores.add(f.read().strip().replace("-", ","))
    pairs = sorted(core.split(",") for core in cores if len(core.split(",")) == 2)
    if len(pairs) >= 2:
        return pairs[0][0], pairs[0][1], ",".join(pairs[1])
    if os.cpu_count() >= 4:
        return "0", "3", "1,2"
    raise SystemExit("four processor threads are needed")


def machine():
    with open("/proc/cpuinfo") as f:
        return next((row.split(":", 1)[1].strip() for row in f if row.startswith("model name")), "unknown")


def fit():
    """Says what is missing before anything is changed."""
    missing = [word for word in ("bash", "ip", "mount", "openssl", "setpriv", "sysctl", "taskset", "unshare") if not shutil.which(word)]
    if sys.platform != "linux" or os.uname().machine != "x86_64":
        raise SystemExit("this needs Linux on an x86-64 processor")
    if missing:
        raise SystemExit("these programs are missing: " + ", ".join(missing))
    if os.geteuid() != 0:
        raise SystemExit("this needs root: it makes cgroups and a second network")
    layout()
    try:
        Group("client").end()
    except OSError as e:
        raise SystemExit("this needs cgroup v2 on /sys/fs/cgroup and Linux 5.14 or newer (%s)" % e)


# What the measuring changes in the system and takes back. The first two: the buffer Hysteria's documentation asks for. The
# third: what a person's pipes may hold together, 64 MB. An engine hands a stream to the kernel through one, and here the
# server's pipes would be counted with the engine's: after 500 connections nothing would be left for an engine but tiny ones.
# The last: the system keeps the port of a closed connection for a minute. With thousands of new ones a second it has none
# left, and whichever engine comes then pays for the long search: here it forgets them at once.
SYSTEM = {"net.core.rmem_max": lambda now: max(now, 7500000), "net.core.wmem_max": lambda now: max(now, 7500000),
          "fs.pipe-user-pages-soft": lambda now: 0, FORGET: lambda now: 0}


def measure(args):
    fit()
    for number in (signal.SIGTERM, signal.SIGHUP):
        signal.signal(number, lambda *_: sys.exit("stopped"))  # what follows takes back what it did
    engine_cpu, load_cpu, server_cpus = layout()
    os.sched_setaffinity(0, {int(load_cpu)})
    was = {}
    for name in SYSTEM:
        was[name] = subprocess.run(["sysctl", "-n", name], check=True, capture_output=True, text=True).stdout.strip()
    try:
        make_other_computer(engine_cpu, server_cpus)
        subprocess.run(["sysctl", "-qw"] + ["%s=%d" % (name, fit_for(int(was[name]))) for name, fit_for in SYSTEM.items()], check=True)
        prepared(args, engine_cpu, server_cpus)
    finally:
        remove_other_computer()
        subprocess.run(["sysctl", "-qw"] + ["%s=%s" % pair for pair in was.items()], check=False)


def prepared(args, engine_cpu, server_cpus):
    _, most = resource.getrlimit(resource.RLIMIT_NOFILE)
    resource.setrlimit(resource.RLIMIT_NOFILE, (min(most, 65536), most))  # the programs it starts have it from here
    folder = os.path.abspath(args.work)
    os.makedirs(folder, exist_ok=True)
    programs = {name: os.path.join(os.path.abspath(args.engines), name) for name in CLIENTS if name in engines()}
    programs["ghostlane"] = os.path.abspath(args.ghostlane)
    if args.previous:
        programs["previous"] = os.path.abspath(args.previous)
    with over_there():
        keys = make_keys(programs["xray"], folder)
    server_port, socks_port, *ports = free_ports(4)
    # The page beside the downloads is answered from the servers' processors, so that it waits for the engine alone.
    children = [answering(ports[0], folder, os.sched_getaffinity(0)), answering(ports[1], folder, {int(cpu) for cpu in server_cpus.split(",")})]
    try:
        run_lines(args, programs, keys, server_port, socks_port, ports, engine_cpu, server_cpus, folder)
    finally:
        for child in children:
            os.kill(child, signal.SIGKILL)


def answering(port, folder, cpus):
    """A payload of its own on these processors."""
    child = os.fork()
    if child == 0:
        try:
            ctypes.CDLL(None).prctl(1, signal.SIGKILL)  # it ends with the program that started it
            os.sched_setaffinity(0, cpus)
            with over_there():
                payload(port, folder)
        finally:
            os._exit(1)
    return child


def ceiling(ports, seconds):
    """What the load moves with no engine between: a number of the table near it says more about this program."""
    Way.socks = None
    payload_by("via", speed_lines.SERVER)
    until = time.monotonic() + 20
    while not (answers(ports[0]) and answers(ports[1])):
        if time.monotonic() > until:
            raise SystemExit("what the engines are to carry does not answer")
        time.sleep(0.05)
    found = {name: value for name, value in moving(None, ports, seconds, None, True).items() if name.endswith("_gbit")}
    payload_by()
    return found


def in_turn(names, number):
    """Who goes in try `number`: each is the first in its turn, and every other time the rest goes the other way round. An
    engine that starts where a large program has just ended needs two milliseconds more, and no one always gets that."""
    first = number % len(names)
    order = names[first:] + names[:first]
    return order if number % 2 == 0 else order[:1] + order[:0:-1]


def run_lines(args, programs, keys, server_port, socks_port, ports, engine_cpu, server_cpus, folder):
    results = {"machine": machine(), "tries": args.tries, "seconds": args.seconds, "ceiling": ceiling(ports, args.seconds), "lines": {}}
    lists = os.path.join(os.path.abspath(args.engines), speed_lines.LISTS)
    for line in args.lines.split(","):
        if line in lacking():
            say("%s: left out, what it needs is not here (docs/speed.md)" % line)
            continue
        Way.socks = None if line == speed_lines.VPN else socks_port
        payload_by(*(["via", speed_lines.SERVER] if speed_lines.server_kind(speed_lines.server_line(line)) == "olcrtc" else []))
        clients = speed_lines.carriers(line, [name for name in CLIENTS if name in programs and name in (args.only or name).split(",")])
        table = results["lines"][line] = {name: {"tries": [], "failed": 0, "error": None} for name in clients}
        try:
            server = start_server(line, os.path.abspath(args.engines), keys, server_port, folder, server_cpus)
        except RuntimeError as e:
            say("%s: %s" % (line, e))
            for entry in table.values():
                entry["error"] = str(e)
            continue
        try:
            for number in range(args.tries):
                for name in in_turn(clients, number):
                    entry = table[name]
                    if entry["error"]:
                        continue
                    log = "%s/%s-%s.log" % (folder, line, name)
                    command = speed_lines.command(name, programs[name], line, server_port, keys, socks_port, folder, lists)
                    give(folder)
                    if line == speed_lines.VPN:
                        Way.tunnel = "its own" if speed_lines.makes_its_tunnel(name) else "made for it"
                    try:
                        result = at_rest(command, ports, engine_cpu, log, line)
                        if line != speed_lines.LISTS:
                            result.update(at_work(command, ports, engine_cpu, args.seconds, log, server_cpus, line))
                            if number < args.further:
                                result.update(further(command, ports, engine_cpu, args.seconds, log, server_cpus, line))
                        entry["tries"].append(result)
                    except (RuntimeError, OSError, subprocess.TimeoutExpired) as e:
                        entry["failed"] += 1
                        if entry["failed"] == 2:
                            entry["error"] = str(e)
                        say("%s, %s, try %d: %s" % (line, name, number + 1, e))
                    finally:
                        if Way.tunnel:
                            leave_tunnel()
                            Way.tunnel = None
                say("%s: try %d of %d done" % (line, number + 1, args.tries))
        finally:
            server.end()
        for entry in table.values():
            if not entry["tries"]:
                entry["error"] = entry["error"] or "it carried nothing"
        with open(args.out, "w") as f:
            json.dump(results, f, indent=1)


def run(args):
    """All of it, for a person: the programs, the numbers and the table."""
    fit()
    base = os.path.abspath("ghostlane-speed")
    args.engines, args.work, args.out = base + "/engines", base + "/work", base + "/results.json"
    version = args.version or latest()
    if os.path.exists(args.out):
        os.remove(args.out)
    try:
        fetch(args.engines)
        args.ghostlane = release(base + "/ghostlane", version)
        args.previous = args.only = None
        if args.quick:
            args.lines, args.tries, args.further = next(iter(speed_lines.LINES)), 3, 1
        give(base)
        measure(args)
    except KeyboardInterrupt:
        say("stopped by you; what was finished before that is kept")
    finally:
        give(base)
    if not os.path.exists(args.out):
        return
    import card
    print("\n" + card.whole(version, None, [args.out], engines()))
    say("every try is in %s, the settings and the logs in %s" % (args.out, args.work))


def lacking():
    """The lines that cannot be measured here: the relay's needs coturn, olcRTC's a video call, AmneziaWG's its server, and
    engines.json has none of them."""
    here = {"relay": shutil.which("turnserver"), "olcrtc": os.environ.get(ROOM_HOST), "amneziawg": shutil.which(AMNEZIAWG)}
    return [line for line, has in here.items() if not has]


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parts = parser.add_subparsers(dest="part", required=True)
    parts.add_parser("fetch").add_argument("folder")
    newest = parts.add_parser("latest")
    newest.add_argument("--version", help="take this one for the latest")
    newest.add_argument("--before", action="store_true", help="the release before it")
    parts.add_parser("pins")
    reader = parts.add_parser("pages")  # what `measure` starts beside the eight downloads
    reader.add_argument("socks", type=int)
    reader.add_argument("port", type=int)
    reader.add_argument("seconds", type=float)
    reader.add_argument("--tls", action="store_true")
    caller_ = parts.add_parser("call")  # and beside eight more of them
    caller_.add_argument("socks", type=int)
    caller_.add_argument("port", type=int)
    caller_.add_argument("seconds", type=float)
    whole = parts.add_parser("run")
    whole.add_argument("--quick", action="store_true", help="the first protocol alone, three tries")
    whole.add_argument("--version", help="the release of Ghostlane to measure, such as 1.0.557; the latest one if not given")
    one = parts.add_parser("release")
    one.add_argument("folder")
    one.add_argument("--version")
    one.add_argument("--before", action="store_true", help="the release before that version")
    part = parts.add_parser("measure")
    part.add_argument("--engines", required=True)
    part.add_argument("--ghostlane", required=True)
    part.add_argument("--previous", help="the engine of the release before, measured beside the new one")
    part.add_argument("--only", help="these engines alone, such as ghostlane,previous")
    part.add_argument("--out", required=True)
    part.add_argument("--work", default="speed-work")
    for one_of in (whole, part):
        one_of.add_argument("--lines", default=",".join([*speed_lines.LINES, speed_lines.VPN, speed_lines.PLAIN, speed_lines.LISTS, *speed_lines.OWN]))
        one_of.add_argument("--tries", type=int, default=5)
        one_of.add_argument("--seconds", type=float, default=4)
        one_of.add_argument("--further", type=int, default=3, metavar="N", help="measure calls, new connections and the line with a delay in the first N tries")
    args = parser.parse_args()
    if args.part == "fetch":
        fetch(args.folder)
    elif args.part == "pins":
        pins()
    elif args.part == "pages":
        pages(args.socks, args.port, args.seconds, args.tls)
    elif args.part == "call":
        call(args.socks, args.port, args.seconds)
    elif args.part == "latest":
        version = args.version or latest()
        print(before(version, releases()) or "" if args.before else version)
    elif args.part == "run":
        run(args)
    elif args.part == "release":
        version = args.version or latest()
        if args.before:
            version = before(version, releases())
        if version:
            release(args.folder, version)
        else:
            say("there is no release before it")
    else:
        measure(args)


if __name__ == "__main__":
    main()
