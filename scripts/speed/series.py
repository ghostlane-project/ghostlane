#!/usr/bin/env python3
"""The long measurement: every engine under load for minutes, looked at ten times a second.

  sudo python3 -I series.py measure --engines <folder> --ghostlane <engine> [--previous <engine>] --lines <line,…> --out <results.json>

The servers, the networks, the load and the order of the engines are speed.py's, with its options; one turn of an engine
is another here: LONG seconds of one download and of one upload, MANY seconds of eight downloads with a page loaded
beside them again and again, 500 connections that open, stay and go, and STARTS starts. series_page.py makes
ghostlane-speed-series.json out of the results, which the site's page /benchmarks/ draws.

  python3 -I series.py lines [<line,…>]

prints the lines to measure as JSON: every one of the page's, or those named. .github/workflows/speed-series.yml asks.
"""
import concurrent.futures
import json
import os
import subprocess
import sys
import threading
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import series_page  # noqa: E402
import speed  # noqa: E402

LONG, MANY, STARTS = (float(os.environ.get(name, usual)) for name, usual in (("LONG", 30), ("MANY", 60), ("STARTS", 30)))
STEP = 0.1  # seconds from one look to the next
PHASES = (("down", "D", 1), ("up", "U", 1), ("many", "D", 8))


class Watched(speed.Load):
    """A load that knows how long each of its connections had to wait for something to move."""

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
                    self.waited[i] = max(self.waited[i], now - last)
                    self.last[i] = last = now
        except OSError as e:
            if not self.done:
                self.failed.append(str(e))

    def longest_wait(self):
        """The longest wait since the last look, one that is not over yet included."""
        now = time.monotonic()
        most = max(self.waited + [now - at for at in self.last if at])
        self.waited = [0.0] * len(self.waited)
        return most


def watch(group, load, seconds, zero):
    """[when, Gbit/s, processors busy, MiB, the longest wait in ms] at every look."""
    moved_by = (lambda: sum(load.moved)) if load else (lambda: 0)
    rows, at, moved, cpu = [], time.monotonic(), moved_by(), group.cpu_seconds()
    until = at + seconds
    while at < until:
        time.sleep(STEP)
        now, more, busy = time.monotonic(), moved_by(), group.cpu_seconds()
        rows.append([round(now - zero, 2), round((more - moved) * 8e-9 / (now - at), 3), round((busy - cpu) / (now - at), 3),
                     round(group.own_mib(), 2), round(load.longest_wait() * 1000, 1) if load else 0])
        at, moved, cpu = now, more, busy
    return rows


def pages(socks, port, seconds, tls):
    """[when, ms until the order was answered, ms until all of the page was there] of every page. A program of its own,
    on the processors of the other computer: it is not to take the load's."""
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


def beside(port, page_cpus, tls):
    """The program that loads pages, and a thread that takes what it says so that it never waits for a reader."""
    reader = subprocess.Popen(["taskset", "-c", page_cpus, sys.executable, "-I", os.path.abspath(__file__), "pages",
                               str(speed.Way.socks or 0), str(port), str(MANY)] + ["--tls"] * tls,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    said = []
    reading = threading.Thread(target=lambda: said.append(reader.communicate(timeout=MANY + 60)))
    reading.start()

    def ended():
        reading.join()
        if not said or reader.returncode:
            raise RuntimeError("a page beside the downloads: " + (said[0][1].strip().splitlines() or ["?"])[-1][:200] if said else "no end")
        return json.loads(said[0][0])
    return ended


def starts(command, port, cpus, log):
    """How long each start took until a connection through the engine was answered, in ms."""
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
    """[when, how many are open, MiB] while they open, stay and go."""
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
        for name, order, streams in PHASES:
            load = Watched(ports[0], order, streams, tls)
            time.sleep(0.5)  # as in the table: connections open, windows grow
            ended = beside(ports[1], page_cpus, tls) if name == "many" else None
            out[name] = watch(group, load, MANY if ended else LONG, zero)
            if ended:
                out["pages"] = [[round(at - zero, 2), first, whole] for at, first, whole in ended()]
            load.stop()
            if load.failed:
                raise RuntimeError("%s: %s" % (name, "; ".join(load.failed[:2])))
            speed.settle(group.cpu_seconds)
        out["after"] = watch(group, None, 6, zero)
        out["open"] = connections(group, ports[0], tls, zero)
        return {"series": out}
    finally:
        group.end()


def lines(named):
    """The lines of the page, in its order: all of them, or the ones named."""
    asked = [line.strip() for line in named.split(",") if line.strip()]
    unknown = [line for line in asked if line not in series_page.LINES]
    if unknown:
        sys.exit("not a line of the page: " + ", ".join(unknown))
    return [line for line in series_page.LINES if not asked or line in asked]


if __name__ == "__main__":
    if sys.argv[1:2] == ["pages"]:
        pages(int(sys.argv[2]), int(sys.argv[3]), float(sys.argv[4]), "--tls" in sys.argv)
    elif sys.argv[1:2] == ["lines"]:
        print(json.dumps(lines("".join(sys.argv[2:3]))))
    else:
        speed.at_rest, speed.at_work = at_rest, at_work  # what speed.py asks an engine for in its turn
        speed.main()
