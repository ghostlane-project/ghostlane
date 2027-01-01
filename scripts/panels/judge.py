#!/usr/bin/env python3
"""What the app made of the panels' lists, held against what the panels were told.

  judge.py --lab <lab.json> --seen <dir> --client <xray-rust> [--summary <file>] [--report <file>] [--keep <dir>] [--newest]

<dir> is where LivePanelsTest wrote seen.json and the configs. For each panel:

  - every list has to read as the panel was told: its name, support, page,
    notice, interval, traffic and end date; every server the app carries,
    once, under the panel's name for it; the others counted as left out; a
    second device refused where the panel has a limit;
  - a Clash list the app can go by the rules of is read as the groups the lab
    wrote, and through the one config of that session a page has to come; not
    with every server's address changed;
  - through every server a page has to come, fetched with the core from the
    config the app wrote. The same config with its server's address changed to
    one where nobody is must not bring the page: a config that goes round its
    server proves nothing.

An entry marked `quiet` is a working subscription. Its words are not printed,
and of its servers only the kind; each kind has to come through one of them, not
all: a node of a live network may be resting.

With --keep, what gave no page is left there to look into: its config and the
core's log of one more try, told to say more. Never of a `quiet` entry.

A panel whose newest image did not come up was judged on the one before. That is
a warning, and with --newest a failure: the daily run asks, a release does not.
"""
import argparse
import concurrent.futures
import hashlib
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import time

# What is fetched through every server: a public page, since panels refuse private addresses, and one of our own.
PAGE = "https://raw.githubusercontent.com/ghostlane-project/ghostlane/main/LICENSE"
# TEST-NET-1: nobody answers there.
NOBODY = "192.0.2.1"
SAID = {"name": "the name", "support": "the support address", "page": "the page", "announce": "the notice",
        "interval": "the interval", "expires": "the end date"}


def size(amount):
    """An amount of traffic as the app writes it: 107374182400 is "100 GB", 5368709120 is "5.0 GB"."""
    if amount < 1024:
        return f"{amount} B"
    value, units = amount / 1024, ["KB", "MB", "GB", "TB"]
    while value >= 1024 and len(units) > 1:
        value, units = value / 1024, units[1:]
    return f"{int(value * 10) / 10:.1f} {units[0]}" if value < 10 else f"{int(value)} {units[0]}"


def tag_of(name, tags):
    """Which of the panel's [tags] the app's server [name] is: a panel may write its own words round the tag."""
    return max((t for t in tags if t in name), key=len, default=None)


def kind_of(server):
    return " ".join(filter(None, [server.get("kind"), server.get("shape")])) or server["scheme"]


def label(entry, server):
    """A server's name for the log; a working subscription's servers are named by their kind alone."""
    return kind_of(server) if entry.get("quiet") else server["name"]


def compare(entry, item, seen):
    """What is wrong with what the app made of a list, in words: nothing when it is what the panel was told."""
    wrong, expect, says = [], item["expect"], seen["says"]
    for answer, what in (("refused", "a refusal"), ("failure", "a failure")):
        if answer in expect:
            if seen[answer] != expect[answer]:
                wrong.append(f"this has to be {what} ({expect[answer]}), and the app says {seen['refused'] or seen['failure'] or 'nothing'}")
            if seen["servers"]:
                wrong.append(f"{what}, and {len(seen['servers'])} servers with it")
            return wrong
    if not seen["imported"]:
        return [f"the app added nothing: {seen['refused'] or seen['failure'] or 'no reason given'}"]
    for key, what in SAID.items():
        if key in expect and says[key] != expect[key]:
            wrong.append(f"{what}: " + ("not what the panel says" if entry.get("quiet") else
                                        f"the panel says {expect[key]!r}, the app read {says[key]!r}"))
    if "total" in expect and says["available"] != size(expect["total"]):
        wrong.append(f"the traffic: the panel says {size(expect['total'])}, the app read {says['available']!r}")
    for key, words in (("damaged", "the app cannot read"), ("thisDevice", "taken for this device itself")):
        if seen["leftOut"][key]:
            wrong.append(f"{seen['leftOut'][key]} lines {words}")
    for s in seen["servers"]:
        if s.get("refusal"):
            why = re.sub(r"\S*[\d.@]\S*", "…", s["refusal"]) if entry.get("quiet") else s["refusal"]
            wrong.append(f"{label(entry, s)}: the app does not connect it: {why}")
    if "servers" in item:
        # A list of its own, beside the customer's: the servers it has and nothing else.
        shown = [tag_of(s["name"], item["servers"]) for s in seen["servers"]]
        if sorted(map(str, shown)) != sorted(item["servers"]):
            wrong.append(f"the list has {item['servers']}, and the app shows {[s['name'] for s in seen['servers']]}")
    elif "servers" in entry and item["id"] == "customer":
        tags = entry["servers"] + entry["leftOut"]
        shown = [tag_of(s["name"], tags) for s in seen["servers"]]
        for tag in entry["servers"]:
            if shown.count(tag) != 1:
                wrong.append(f"{tag}: open on the panel, and {shown.count(tag) or 'no'} such servers in the app")
        for tag in entry["leftOut"]:
            if tag in shown:
                wrong.append(f"{tag}: the app carries it now; take it out of NOT_CARRIED in lab.py")
        wrong += [f"{s['name']!r}: a server the panel does not have" for s, tag in zip(seen["servers"], shown) if tag is None]
        lines = entry.get("leftOutLines", len(entry["leftOut"]))
        if seen["leftOut"]["notSupported"] != lines:
            wrong.append(f"{seen['leftOut']['notSupported']} lines left out as unknown, and the panel's list has {lines} of such kinds")
    return wrong


def compare_groups(item, seen):
    """What is wrong with the groups and the rules the app made of a Clash list ([item] has "groups")."""
    want, got = item["groups"], seen.get("groups")
    if want is None:
        return [] if got is None else [f"the app goes by rules, and the list has nothing to go by: {[g['name'] for g in got]}"]
    if not got:
        return ["the app does not go by the list's rules"]
    wrong = []
    if want != "any":
        shown = [tag_of(s["name"], item["servers"]) or s["name"] for s in seen["servers"]]

        def member(m):
            return (tag_of(m["name"], item["servers"]) or m["name"]) if m["to"] == "server" else m["name"]

        def wanted(g):
            return sorted(x for m in g["members"] for x in (shown if m == "*" else [m]))

        if [g["name"] for g in got] != [g["name"] for g in want]:
            return [f"the groups are {[g['name'] for g in want]}, and the app has {[g['name'] for g in got]}"]
        for g, w in zip(got, want):
            if g["kind"] != w["kind"]:
                wrong.append(f"group {w['name']}: a {w['kind']}, read as {g['kind']}")
            if sorted(map(member, g["members"])) != wanted(w):
                wrong.append(f"group {w['name']}: holds {wanted(w)}, read with {sorted(map(member, g['members']))}")
    session = seen.get("session") or {}
    if "config" not in session:
        wrong.append(f"the app writes no session: {session.get('refusal') or 'no reason given'}")
    elif item.get("whole"):
        # Without the engine's converter a set cannot be made, and its rule is counted as missing.
        may = {} if session.get("converter") or not item.get("sets") else {"RULE-SET": item["sets"]}
        # A group that names every server names those the app does not carry too, and says it left them out.
        unknown = len(item.get("others", [])) * sum("*" in g["members"] for g in want)
        if seen.get("groupsLeftOut", {}) != ({"member": unknown} if unknown else {}):
            wrong.append(f"left out of the list: {seen.get('groupsLeftOut')}, and it names {unknown} members the app does not carry")
        if session.get("leftOut") != may:
            wrong.append(f"left out of the session: {session.get('leftOut')}, and may be {may}")
    return wrong


def nowhere(config):
    """The app's config with its server's address changed to one where nobody is."""
    changed = json.loads(json.dumps(config))
    away(changed["outbounds"][0])
    return changed


def nowhere_all(config):
    """A session's config with the address of every server changed, whichever group takes the page."""
    changed = json.loads(json.dumps(config))
    servers = [o for o in changed["outbounds"] if o.get("protocol") not in ("freedom", "blackhole", "dns")]
    if not servers:
        raise ValueError("no server in the session's config")
    for line in servers:
        away(line)
    return changed


def away(line):
    """One outbound sent where nobody is."""
    settings, places = line["settings"], 0
    if line.get("protocol") == "wireguard":
        # Its `address` is the tunnel's own; the server is each peer's `endpoint`.
        for peer in settings.get("peers", []):
            peer["endpoint"], places = f"{NOBODY}:{peer['endpoint'].rpartition(':')[2]}", places + 1
    else:
        for place in [settings, *settings.get("vnext", []), *settings.get("servers", [])]:
            if "address" in place:
                place["address"], places = NOBODY, places + 1
    if places != 1:
        raise ValueError(f"{places} addresses in an outbound, not one")
    # A second address for the way back is the server's too.
    extra = line.get("streamSettings", {}).get("xhttpSettings", {}).get("extra", {})
    if isinstance(extra, dict) and "downloadSettings" in extra:
        extra["downloadSettings"]["address"] = NOBODY


def fetch(client, folder, name, config, seconds):
    """The page through the core started from [config]: its sha256, or why there is none."""
    inbound = config["inbounds"][0]
    account, port = inbound["settings"]["accounts"][0], inbound["port"]
    path, log = os.path.join(folder, f"{name}.run.json"), os.path.join(folder, f"{name}.log")
    with open(path, "w") as f:
        json.dump(config, f)
    with open(log, "w") as out:
        core = subprocess.Popen([client, "run", "-config", path], stdout=out, stderr=out)
    try:
        end = time.time() + 15
        while time.time() < end and core.poll() is None:
            try:
                socket.create_connection(("127.0.0.1", port), 1).close()
                break
            except OSError:
                time.sleep(0.2)
        else:
            return None, f"the core did not start: {open(log).read()[-600:].strip()}"
        r = subprocess.run(["curl", "-sS", "--fail", "--max-time", str(seconds), "--proxy", f"socks5h://127.0.0.1:{port}",
                            "--proxy-user", f"{account['user']}:{account['pass']}", PAGE], capture_output=True)
        if r.returncode:
            return None, f"{r.stderr.decode(errors='replace').strip()[:200]} | the core: {open(log).read()[-600:].strip()}"
        return hashlib.sha256(r.stdout).hexdigest(), None
    finally:
        core.terminate()
        try:
            core.wait(10)
        except subprocess.TimeoutExpired:
            core.kill()


def dial(client, folder, servers, change, seconds, mark=""):
    """[fetch] through each of [servers], six at a time, by port."""
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        jobs = {s["port"]: pool.submit(fetch, client, folder, f"{s['port']}{mark}", change(json.load(open(os.path.join(folder, s["config"])))), seconds)
                for s in servers}
        return {port: job.result() for port, job in jobs.items()}


def keep(args, entry, name, config, beside=None):
    """What gave no page, for a look: the config and the core's log of one more try. [beside] is a folder it reads from.
    A working subscription's is never kept."""
    if not getattr(args, "keep", None) or entry.get("quiet"):
        return
    folder = os.path.join(args.keep, f"{entry['panel']}-{name}")
    if beside:
        shutil.copytree(beside, folder, dirs_exist_ok=True)
    os.makedirs(folder, exist_ok=True)
    answer, why = fetch(args.client, folder, name, {**config, "log": {**config.get("log", {}), "loglevel": "debug"}}, 25)
    with open(os.path.join(folder, "again.txt"), "w") as f:
        f.write("a page came on this try\n" if answer else f"{why}\n")


def through_session(args, entry, session, want):
    """The page through a session that goes by its list's rules, and its control."""
    if not session or "config" not in session:
        return []
    path = os.path.join(args.seen, session["config"])
    folder, name = os.path.dirname(path), str(session["port"])
    config = json.load(open(path))
    wrong = []
    # The core reads the list's sets from the config's own folder.
    answer, why = fetch(args.client, folder, name, config, 30)
    if answer != want:
        wrong.append(f"no page through the session: {why or 'another page came'}")
        keep(args, entry, name, config, folder)
    if fetch(args.client, folder, f"{name}-nobody", nowhere_all(config), 5)[0]:
        wrong.append("the page came with every server's address changed: the session goes round its servers")
    return wrong


def panel(entry, seen, args, want):
    """What is wrong with one panel's lists and servers, and through how many kinds of server the page came."""
    wrong = []
    for item in entry["lists"]:
        read = seen[item["id"]]
        wrong += [f"{item['id']}: {w}" for w in compare(entry, item, read)]
        if "groups" in item:
            wrong += [f"{item['id']}: {w}" for w in compare_groups(item, read)]
        if not entry.get("quiet"):
            print(f"{entry['panel']}, {item['id']}: the app says", json.dumps(
                {**{k: v for k, v in read.items() if k not in ("panel", "list")}, "servers": [s["name"] for s in read["servers"]]}, ensure_ascii=False))
    servers = [s for s in seen["customer"]["servers"] if s.get("config") and re.search(entry.get("dial", ""), s["name"])]
    servers += [s for item in entry["lists"] if "servers" in item for s in seen[item["id"]]["servers"]
                if s.get("config") and re.search(entry.get("dial", ""), s["name"])]
    for item in entry["lists"]:
        wrong += [f"{item['id']}: {w}" for w in through_session(args, entry, seen[item["id"]].get("session"), want)]
    if not servers:
        wrong.append("no server to fetch a page through")
    answers = dial(args.client, args.seen, servers, lambda c: c, 25)
    control = dial(args.client, args.seen, servers, nowhere, 5, "-nobody")
    came = {port: answer == want for port, (answer, _) in answers.items()}
    for s in servers:
        if not came[s["port"]]:
            keep(args, entry, str(s["port"]), json.load(open(os.path.join(args.seen, s["config"]))))
    kinds = {}
    for s in servers:
        kinds.setdefault(kind_of(s) if entry.get("quiet") else s["port"], []).append(s)
        if control[s["port"]][0]:
            wrong.append(f"{label(entry, s)}: the page came with the server's address changed: the config goes round its server")
    for same in kinds.values():
        if not any(came[s["port"]] for s in same):
            why = answers[same[0]["port"]][1] or "another page came"
            wrong.append(f"{label(entry, same[0])}: no page through it" + ("" if entry.get("quiet") else f": {why}"))
    return list(dict.fromkeys(wrong)), sum(any(came[s["port"]] for s in same) for same in kinds.values()), len(kinds)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--lab", required=True)
    p.add_argument("--seen", required=True)
    p.add_argument("--client", required=True)
    p.add_argument("--summary", help="a markdown file to append the table to")
    p.add_argument("--report", help="where the rows go for the release gate's own report")
    p.add_argument("--keep", help="where the configs and logs of what gave no page are left; for the lab's own keys only")
    p.add_argument("--newest", action="store_true")
    args = p.parse_args()
    lab = json.load(open(args.lab))
    seen = {}
    for s in json.load(open(os.path.join(args.seen, "seen.json"))):
        seen.setdefault(s["panel"], {})[s["list"]] = s
    page = subprocess.run(["curl", "-sS", "--fail", "--retry", "5", "--retry-all-errors", PAGE], capture_output=True, check=True).stdout
    want = hashlib.sha256(page).hexdigest()
    rows, complaints, warnings = [], [], []
    for entry in lab["panels"]:
        name = entry["title"]
        wrong, came, kinds = ([f"did not come up: {entry['error']}"], 0, 0) if entry.get("error") else panel(entry, seen[entry["panel"]], args, want)
        rows.append({"panel": name, "release": entry["version"], "passed": not wrong, "came": came, "kinds": kinds,
                     "left out": ", ".join(entry.get("leftOut", [])) or "none"})
        complaints += [f"{name}: {w}" for w in wrong]
        if entry.get("trouble") and not entry.get("error"):
            (complaints if args.newest else warnings).append(
                f"{name}: its newest image did not come up, the one before was taken: {entry['trouble']}")
    table = ["| Panel | Release | Result | Kinds of server a page came through | Kinds the app leaves out |", "| --- | --- | --- | --- | --- |"]
    table += [f"| {r['panel']} | {r['release']} | {'passed' if r['passed'] else '**failed**'} | {r['came']} of {r['kinds']} | {r['left out']} |" for r in rows]
    text = "\n".join(table) + "\n" + "".join(f"\n- {c}" for c in complaints + warnings) + "\n"
    print(text)
    for level, lines in (("error", complaints), ("warning", warnings)):
        for line in lines:
            print(f"::{level}::{line[:900].replace('%', '%25').replace(chr(10), '%0A')}")
    if args.summary:
        with open(args.summary, "a") as f:
            f.write("### The panels and the app\n\n" + text)
    if args.report:
        os.makedirs(os.path.dirname(os.path.abspath(args.report)), exist_ok=True)
        with open(args.report, "w") as f:
            json.dump(rows, f)
    return 1 if complaints else 0


if __name__ == "__main__":
    sys.exit(main())
