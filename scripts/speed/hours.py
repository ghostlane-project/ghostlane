#!/usr/bin/env python3
"""One engine for hours: whether its memory grows with the time it runs.

  sudo python3 -I hours.py measure --engines <folder> --ghostlane <engine> --only <engine> --lines reality --tries 1 --out <results.json>

The servers, the networks and the options are speed.py's. An engine's turn is HOURS hours here, the same minute again and
again: PAGES pages one after another, eight downloads and an upload for a few seconds, NEW connections that open, stay and
go, and silence for the rest of it, as a phone is used and put away. Written down for every minute are the memory at the
end of the silence, the most of the minute, and how long a page took. hours_file.py makes ghostlane-speed-hours.json out of
the results of every engine; .github/workflows/speed-hours.yml gives each a machine of its own, side by side.
"""
import concurrent.futures
import os
import statistics
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import speed  # noqa: E402

HOURS, MINUTE = float(os.environ.get("HOURS", 5)), float(os.environ.get("MINUTE", 60))
PAGES, DOWN, UP, NEW = 20, 4, 2, 50


def page(port, tls):
    began = time.monotonic()
    with speed.through(port, 20, "P", tls) as conn:
        left = speed.PAGE
        while left > 0:
            count = speed.drop(conn)
            if not count:
                raise OSError("closed")
            left -= count
    return (time.monotonic() - began) * 1000


def used(port, tls):
    """What a person does in a minute: how long a page took in ms, the middle of them, and what failed."""
    took, failed = [], 0
    for _ in range(PAGES):
        try:
            took.append(page(port, tls))
        except OSError:
            failed += 1
    for order, streams, seconds in (("D", 8, DOWN), ("U", 1, UP)):
        load = speed.Load(port, order, streams, tls)
        time.sleep(seconds)
        load.stop()
        failed += len(load.failed)
    held = []

    def open_one(_):
        try:
            held.append(speed.through(port, 20, "K", tls))
            return 0
        except OSError:
            return 1

    with concurrent.futures.ThreadPoolExecutor(20) as pool:
        failed += sum(pool.map(open_one, range(NEW)))
    time.sleep(2)
    speed.let_go(held)
    return statistics.median(took) if took else None, failed


def at_work(command, ports, cpus, seconds, log, page_cpus, line):
    tls = speed.speed_lines.inside_tls(line)
    group, _, _ = speed.started(command, ports[0], cpus, log)
    try:
        rows, began = [[0, round(group.own_mib(), 2), None, None, 0]], time.monotonic()
        for number in range(1, round(HOURS * 3600 / MINUTE) + 1):
            most = speed.Peak(group)
            took, failed = used(ports[0], tls)
            time.sleep(max(0, began + number * MINUTE - 1 - time.monotonic()))
            rows.append([number, round(group.own_mib(), 2), round(most.take(), 2), took and round(took, 2), failed])
            time.sleep(max(0, began + number * MINUTE - time.monotonic()))
            if number % 30 == 0:
                speed.say("minute %d: %s" % (number, rows[-1]))
        return {"hours": rows, "cpu": round(group.cpu_seconds(), 1)}
    finally:
        group.end()


if __name__ == "__main__":
    speed.at_rest, speed.at_work = lambda *_: {}, at_work  # what speed.py asks an engine for in its turn
    speed.further = lambda *_: {}
    speed.main()
