"""How an engine behaves over a long load, every tenth of a second. Not to be committed to the app's branches.
serieslab.py measure … as speed.py's. LONG: seconds of one download and of one upload; MANY: of eight downloads with a page
beside them; STARTS: how many times it is started."""
import concurrent.futures
import json
import os
import subprocess
import sys
import threading
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import speed  # noqa: E402

LONG, MANY, STARTS = (float(os.environ.get(name, usual)) for name, usual in (("LONG", 30), ("MANY", 60), ("STARTS", 30)))
STEP = 0.1

if os.environ.get("GL_LAB_BOX"):
    speed.SYSTEM = {"net.ipv4.tcp_sack": lambda now: now}
    made_like = speed.make_other_computer

    def like_github(*words):
        made_like(*words)
        for way in ([], ["ip", "netns", "exec", speed.NET]):
            subprocess.run(way + ["sysctl", "-qw", "net.ipv4.tcp_congestion_control=cubic"], check=True)

    speed.make_other_computer = like_github


class Watched(speed.Load):
    """A load that knows how long its connections waited for something to move."""

    def __init__(self, port, order, streams, tls):
        self.last, self.waited = [None] * streams, [0.0] * streams
        super().__init__(port, order, streams, tls)

    def move(self, i, port, order, tls):
        try:
            with speed.through(port, 20, order, tls) as conn:
                at, last = 0, time.monotonic()
                while not self.done:
                    if self.data:
                        count, at = self.data.send(conn, at)
                    else:
                        count = speed.drop(conn)
                    if not count:
                        raise OSError("closed")
                    self.moved[i] += count
                    now = time.monotonic()
                    if now - last > self.waited[i]:
                        self.waited[i] = now - last
                    self.last[i] = last = now
        except OSError as e:
            if not self.done:
                self.failed.append(str(e))

    def longest_wait(self):
        now = time.monotonic()
        most = max([w for w in self.waited] + [now - at for at in self.last if at])
        self.waited = [0.0] * len(self.waited)
        return most


def watch(group, load, seconds, zero):
    """[when, Gbit/s, processors busy, MiB, the longest wait in ms] of every step."""
    rows = []
    at, moved, cpu = time.monotonic(), sum(load.moved) if load else 0, group.cpu_seconds()
    until = at + seconds
    while at < until:
        time.sleep(STEP)
        now, more, busy = time.monotonic(), sum(load.moved) if load else 0, group.cpu_seconds()
        rows.append([round(now - zero, 2), round((more - moved) * 8e-9 / (now - at), 3), round((busy - cpu) / (now - at), 3),
                     round(group.own_mib(), 2), round(load.longest_wait() * 1000, 1) if load else 0])
        at, moved, cpu = now, more, busy
    return rows


def pages(socks, port, seconds, tls):
    """[when, ms until the order was answered, ms until all of the page was there] of every page."""
    speed.Way.socks = socks or None
    took, until = [], time.monotonic() + seconds
    while time.monotonic() < until:
        began = time.monotonic()
        with speed.through(port, 20, "P", tls) as conn:
            first, left = time.monotonic(), speed.PAGE
            while left > 0:
                count = speed.drop(conn)
                if not count:
                    raise OSError("closed")
                left -= count
        took.append([round(began, 3), round((first - began) * 1000, 2), round((time.monotonic() - began) * 1000, 2)])
        time.sleep(0.03)
    json.dump(took, sys.stdout)


def starts(command, port, cpus, log):
    took, until = [], time.monotonic() + 20
    while len(took) < STARTS and time.monotonic() < until:
        if speed.Way.tunnel:
            speed.leave_tunnel()
        group = speed.Group("client")
        try:
            began = time.monotonic()
            process = group.run(command, cpus, log)
            while not ((not speed.Way.tunnel or speed.into_tunnel()) and speed.answers(port)):
                if process.poll() is not None or time.monotonic() - began > 20:
                    raise RuntimeError("it did not start: " + speed.tail(log))
                time.sleep(0.001)
            took.append(round((time.monotonic() - began) * 1000, 2))
        finally:
            group.end()
    return took


def connections(group, port, tls, zero):
    """[when, how many are open, MiB] while 500 open, stay and go."""
    held, rows, over = [], [], threading.Event()

    def look():
        while not over.wait(0.05):
            rows.append([round(time.monotonic() - zero, 2), len(held), round(group.own_mib(), 2)])

    looking = threading.Thread(target=look)
    looking.start()
    try:
        with concurrent.futures.ThreadPoolExecutor(20) as pool:
            list(pool.map(lambda _: held.append(speed.through(port, 20, "K", tls)), range(speed.OPEN)))
        time.sleep(3)
    finally:
        gone, held[:] = list(held), []
        speed.let_go(gone)
        time.sleep(6)
        over.set()
        looking.join()
    return rows


def at_rest(command, ports, cpus, log, line):
    return {"starts": starts(command, ports[0], cpus, log)}


def at_work(command, ports, cpus, seconds, log, page_cpus, line):
    tls = speed.speed_lines.inside_tls(line)
    group, _, _ = speed.started(command, ports[0], cpus, log)
    zero, out = time.monotonic(), {}
    try:
        out["rest"] = watch(group, None, 2, zero)
        for name, order, streams in (("down", "D", 1), ("up", "U", 1), ("many", "D", 8)):
            load = Watched(ports[0], order, streams, tls)
            time.sleep(0.5)
            reader = None
            if name == "many":
                reader = subprocess.Popen(["taskset", "-c", page_cpus, sys.executable, "-I", os.path.abspath(__file__), "pages", str(speed.Way.socks or 0),
                                           str(ports[1]), str(MANY)] + ["--tls"] * tls, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
                page = []
                reading = threading.Thread(target=lambda: page.append(reader.communicate(timeout=MANY + 60)))
                reading.start()
            out[name] = watch(group, load, MANY if reader else LONG, zero)
            if reader:
                reading.join()
                if reader.returncode:
                    raise RuntimeError("a page beside the downloads: " + page[0][1].strip().splitlines()[-1][:200])
                out["pages"] = [[round(at - zero, 2), first, whole] for at, first, whole in json.loads(page[0][0])]
            load.stop()
            if load.failed:
                raise RuntimeError("%s: %s" % (name, "; ".join(load.failed[:2])))
            speed.settle(group.cpu_seconds)
        out["after"] = watch(group, None, 6, zero)
        out["open"] = connections(group, ports[0], tls, zero)
        return {"series": out}
    finally:
        group.end()


if __name__ == "__main__":
    if sys.argv[1:2] == ["pages"]:
        pages(int(sys.argv[2]), int(sys.argv[3]), float(sys.argv[4]), "--tls" in sys.argv)
    else:
        speed.at_rest, speed.at_work = at_rest, at_work
        speed.main()
