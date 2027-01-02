#!/usr/bin/env python3
"""The catalogue of services, made into Kotlin: whose sites are whose, the marks, the names of countries.

    python3 -I scripts/services/services.py make  [--copies DIR]
    python3 -I scripts/services/services.py move  [--dlc COMMIT] [--icons VERSION] [--cldr VERSION] [--telegram] [--copies DIR]
    python3 -I scripts/services/services.py check

`make` writes the three files again after a change of the table (catalogue.py beside this file), out of exactly what
services.lock pins; `move` takes newer sources, pins them and writes the files: read what the change came to before it
is kept, for it is where people's sites will go. `check` needs no network and fails when a file is not what the lock
says was made. What is written, under sharedUI/src/commonMain/kotlin/org/olcbox/app:

    net/services/ServiceSites.kt      every service with its sites and address ranges
    net/services/CountryNames.kt      the countries in English, Russian, Persian and Chinese, and what else they are called
    ui/components/marks/MarkPaths.kt  the marks, one path each

Taken, each file of it pinned by its SHA-256:

    domain-list-community   the sites, from v2fly's lists at a commit (MIT)
    simple-icons            the marks, from the npm package of a version (the drawings CC0)
    cldr-localenames-full   the names of countries, from Unicode's npm package of a version (Unicode licence)
    telegram                Telegram's own ranges, https://core.telegram.org/resources/cidr.txt; a page with no
                            version, so its text stands in the lock itself

--copies DIR reads what it finds in DIR/<name of a source> instead of downloading it; the lock holds for a copy too.
Needs Python 3.11 and nothing else.
"""
import argparse
import hashlib
import io
import ipaddress
import json
import os
import re
import sys
import tarfile
import urllib.request
import xml.etree.ElementTree
from dataclasses import dataclass, field

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
LOCK = os.path.join(HERE, "services.lock")
KOTLIN = os.path.join(ROOT, "sharedUI", "src", "commonMain", "kotlin", "org", "olcbox", "app")
SITES_FILE = "net/services/ServiceSites.kt"
COUNTRIES_FILE = "net/services/CountryNames.kt"
MARKS_FILE = "ui/components/marks/MarkPaths.kt"

DLC, ICONS, CLDR, TELEGRAM = "domain-list-community", "simple-icons", "cldr-localenames-full", "telegram"
ADDRESSES = {
    DLC: "https://codeload.github.com/v2fly/domain-list-community/tar.gz/{}",
    ICONS: "https://registry.npmjs.org/simple-icons/-/simple-icons-{}.tgz",
    CLDR: "https://registry.npmjs.org/cldr-localenames-full/-/cldr-localenames-full-{}.tgz",
}
TELEGRAM_RANGES = "https://core.telegram.org/resources/cidr.txt"
LANGUAGES = ("en", "ru", "fa", "zh")
NAME = re.compile(r"[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*")
WIDTH = 118


class Wrong(Exception):
    """What a person has to put right before anything is written."""


# ---- what is taken

class Sources:
    """The files of the sources, each held to the lock as it is read."""

    def __init__(self, lock, copies=None, moved=()):
        self.lock, self.copies, self.moved = lock, copies, set(moved)
        self.taken, self.archives = {}, {}

    def read(self, source, path):
        name = f"{source}/{path}"
        data = self._bytes(source, path)
        sha = hashlib.sha256(data).hexdigest()
        pinned = self.lock.files.get(name)
        if pinned and pinned != sha and source not in self.moved:
            raise Wrong(f"{name} is not the file services.lock pins ({sha[:12]}, pinned {pinned[:12]})")
        self.taken[name] = sha
        return data.decode("utf-8")

    def has(self, source, path):
        folder = self._copy(source)
        return os.path.isfile(os.path.join(folder, path)) if folder else path in self._archive(source)

    def holding(self, source, folder, pattern):
        """The files right in a folder of a source whose text has the pattern in it. They are not read for the lock."""
        copy = self._copy(source)
        if copy:
            names = [f"{folder}/{name}" for name in os.listdir(os.path.join(copy, folder))]
        else:
            names = [name for name in self._archive(source) if name.rpartition("/")[0] == folder]
        return [name for name in sorted(names) if self.has(source, name)
                and re.search(pattern, self._bytes(source, name).decode("utf-8"), re.M)]

    def _copy(self, source):
        folder = os.path.join(self.copies, source) if self.copies else ""
        return folder if os.path.isdir(folder) else None

    def _bytes(self, source, path):
        folder = self._copy(source)
        if folder:
            with open(os.path.join(folder, path), "rb") as f:
                return f.read()
        files = self._archive(source)
        if path not in files:
            raise Wrong(f"{source} {self.lock.pins[source]} has no {path}")
        return files[path]

    def _archive(self, source):
        if source not in self.archives:
            files = {}
            with tarfile.open(fileobj=io.BytesIO(fetch(ADDRESSES[source].format(self.lock.pins[source]))), mode="r:gz") as tar:
                for member in tar:
                    if member.isfile():
                        # Under one folder, whatever it is called: `package`, or the repository's name and the commit.
                        files[member.name.partition("/")[2]] = tar.extractfile(member).read()
            self.archives[source] = files
        return self.archives[source]


def fetch(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "ghostlane-services"}), timeout=120) as answer:
        return answer.read()


@dataclass
class Lock:
    """What is pinned: a commit or a version a source, the SHA-256 of every file read, Telegram's text, and of what was made."""
    pins: dict
    files: dict
    ranges: list
    made: dict

    @staticmethod
    def read(path):
        lock = Lock({}, {}, [], {})
        with open(path, encoding="utf-8") as f:
            for line in f:
                words = line.split()
                if not words or words[0].startswith("#"):
                    continue
                if words[0] in ADDRESSES:
                    lock.pins[words[0]] = words[1]
                elif words[0] == TELEGRAM:
                    lock.ranges.append(words[1])
                elif words[1].endswith(".kt"):
                    lock.made[words[1]] = words[0]
                else:
                    lock.files[words[1]] = words[0]
        return lock

    def text(self):
        out = ["# Written by scripts/services/services.py. Do not edit by hand."]
        out += [f"{source} {self.pins[source]}" for source in ADDRESSES]
        out += [f"{TELEGRAM} {prefix}" for prefix in self.ranges]
        out += [f"{sha}  {name}" for name, sha in sorted(self.files.items())]
        out.append("# Made of them:")
        out += [f"{sha}  {name}" for name, sha in sorted(self.made.items())]
        return "\n".join(out) + "\n"


# ---- v2fly's lists

@dataclass(frozen=True)
class Entry:
    kind: str  # domain, full, regexp, keyword
    value: str
    marks: frozenset  # ads, cn and the like


class Lists:
    """v2fly's lists as their own tool reads them: comments, marks, includes by mark, and names one list gives another."""

    def __init__(self, sources, names):
        self.sources, self.own, self.includes, self.given = sources, {}, {}, {}
        for name in names:
            self._load(name)
        # A name may be given to a list from any other one: `example.com &that-list`.
        for path in sources.holding(DLC, "data", r"^[^#\n]*\s&"):
            self._load(path.rpartition("/")[2])

    def _load(self, name):
        if name in self.own:
            return
        path = f"data/{name}"
        if not self.sources.has(DLC, path):
            raise Wrong(f"v2fly has no list {name}")
        self.own[name], self.includes[name] = [], []
        for line in self.sources.read(DLC, path).splitlines():
            words = line.partition("#")[0].split()
            if not words:
                continue
            kind, colon, value = words[0].partition(":")
            if not colon:
                kind, value = "domain", kind
            marks = [word[1:].lower() for word in words[1:] if word.startswith("@")]
            if kind == "include":
                self.includes[name].append((value.lower(), marks))
                self._load(value.lower())
                continue
            entry = Entry(kind, value if kind == "regexp" else value.lower(), frozenset(marks))
            self.own[name].append(entry)
            for word in words[1:]:
                if word.startswith("&"):
                    self.given.setdefault(word[1:].lower(), []).append(entry)

    def entries(self, name, without=(), within=()):
        """What the list holds, with what it includes but the lists named in [without]."""
        found = list(self.own[name]) + self.given.get(name, [])
        for included, marks in self.includes[name]:
            if included in without or included in within:
                continue
            must = {mark for mark in marks if not mark.startswith("-")}
            never = {mark[1:] for mark in marks if mark.startswith("-")}
            found += [entry for entry in self.entries(included, without, (*within, name))
                      if must <= entry.marks and not never & entry.marks]
        return found


# ---- the services

@dataclass
class Sites:
    """A service's names: [under] with everything under them, [full] alone, [patterns] as regular expressions."""
    under: set = field(default_factory=set)
    full: set = field(default_factory=set)
    patterns: tuple = ()
    left_out: list = field(default_factory=list)

    def covers(self, name):
        return above(name, self.under) is not None

    def names(self):
        return self.under | self.full

    def add(self, text):
        for kind, name in spelled(text):
            (self.full if kind == "full" else self.under).add(name)

    def tidy(self):
        """Each name once: not one that is under another of them."""
        self.under = {name for name in self.under if above(name.partition(".")[2], self.under) is None}
        self.full = {name for name in self.full if not self.covers(name)}

    def words(self):
        return sorted(self.under) + [f"={name}" for name in sorted(self.full)] + [f"~{pattern}" for pattern in self.patterns]


def above(name, names):
    """The name of [names] that [name] is or is under, the nearest one."""
    while name:
        if name in names:
            return name
        name = name.partition(".")[2]
    return None


def spelled(text):
    """(kind, name) of every name in a text of the table: `full:` before a name that stands alone."""
    for word in text.split():
        kind, colon, name = word.partition(":")
        if not colon:
            kind, name = "domain", kind
        if kind not in ("domain", "full") or not NAME.fullmatch(name):
            raise Wrong(f"{word} is no name of a site")
        yield kind, name


def tail(pattern):
    """The name every site of a pattern is under: `^a[0-9]+\\.example\\.com$` is under example.com."""
    match = re.fullmatch(r"\^.*?\\\.((?:[a-z0-9-]+\\\.)+[a-z0-9-]+)\$", pattern)
    if not match or re.search(r"\s", pattern):
        raise Wrong(f"{pattern} has to begin with ^ and end with a whole name and $")
    return match.group(1).replace("\\.", ".")


def sites_of(service, lists):
    """A service's own sites, before the ones of others are taken out of them."""
    found, ads = Sites(), set()
    for name in service.lists:
        for entry in lists.entries(name, service.without):
            if "ads" in entry.marks:
                ads.add(entry.value)
            elif entry.kind in ("domain", "full"):
                if not NAME.fullmatch(entry.value):
                    raise Wrong(f"{entry.value} in v2fly's {name} is no name of a site")
                (found.full if entry.kind == "full" else found.under).add(entry.value)
            else:
                found.left_out.append(f"{entry.kind}:{entry.value}")
    # A name marked as advertising may stand in the same list once more without the mark.
    found.under = {name for name in found.under if above(name, ads) is None}
    found.full = {name for name in found.full if above(name, ads) is None}
    for name, picked in service.pick.items():
        there = {entry.value for entry in lists.entries(name) if "ads" not in entry.marks}
        for _, site in spelled(picked):
            if site not in there:
                raise Wrong(f"{service.id}: v2fly's {name} no longer has {site}")
        found.add(picked)
    for _, site in spelled(service.drop):
        if site not in found.names():
            raise Wrong(f"{service.id}: {site} is to be left out and is not there")
        found.under.discard(site)
        found.full.discard(site)
    for _, site in spelled(service.own):
        if site in found.full or found.covers(site):
            raise Wrong(f"{service.id}: {site} is written by hand and v2fly has it")
    found.add(service.own)
    for pattern in service.patterns:
        tail(pattern)
        re.compile(pattern)
    found.patterns = tuple(service.patterns)
    return found


def settle(services, lists):
    """Every service's sites by its id, no name in two of them but where one holds the other."""
    by_id = {service.id: service for service in services}
    if len(by_id) != len(services):
        raise Wrong("two services have one id")
    raw = {service.id: sites_of(service, lists) for service in services}
    for service in services:
        for other in service.without:
            if other in raw:
                theirs = raw[other]
                mine = raw[service.id]
                mine.under = {name for name in mine.under if name not in theirs.names() and not theirs.covers(name)}
                mine.full = {name for name in mine.full if name not in theirs.names() and not theirs.covers(name)}
    for service in services:
        for other in service.holds:
            raw[service.id].under |= raw[other].under
            raw[service.id].full |= raw[other].full
            raw[service.id].patterns += raw[other].patterns
    for service in services:
        raw[service.id].tidy()
        if not raw[service.id].names():
            raise Wrong(f"{service.id} has no site")
        if service.site and not raw[service.id].covers(service.site):
            raise Wrong(f"{service.site} is not in {service.id}")
    owner = {}
    for service in services:
        for name in raw[service.id].names():
            for other in owner.get(name, ()):
                if other not in service.holds and service.id not in by_id[other].holds:
                    raise Wrong(f"{name} is in {other} and in {service.id}")
            owner.setdefault(name, []).append(service.id)
    return raw


def wider(services, sites):
    """For every service the ones that have a name over one of its names, or hold it: their rules stand after its."""
    found = {}
    for service in services:
        names = sites[service.id].names() | {tail(pattern) for pattern in sites[service.id].patterns}
        over = {other.id for other in services if other.id != service.id and service.id not in other.holds
                and other.id not in service.holds and any(sites[other.id].covers(name) for name in names)}
        over |= {other.id for other in services if service.id in other.holds}
        found[service.id] = [other.id for other in services if other.id in over]
    depths(found)
    return found


def said_once(services):
    """Refuses a name that two services are called by: a text that says it would say neither."""
    owner = {}
    for service in services:
        for name in (service.name, service.ru, service.fa, service.zh, *service.said.split(",")):
            key = re.sub(r"[\W_]", "", name).lower()
            if key and owner.setdefault(key, service.id) != service.id:
                raise Wrong(f"{name.strip()} is what {owner[key]} and {service.id} are called")


def depths(over):
    """How many others stand over each, one over another; refuses a ring: no order of their rules would be right."""
    known = {}

    def depth(name, on_the_way):
        if name in on_the_way:
            raise Wrong("each has a name under the other's: " + " > ".join((*on_the_way, name)))
        if name not in known:
            known[name] = max((depth(other, (*on_the_way, name)) + 1 for other in over[name]), default=0)
        return known[name]

    for name in over:
        depth(name, ())
    return known


# ---- the Kotlin

def head(package, *imports):
    lines = ["// Generated by scripts/services/services.py. Not edited by hand: the table is scripts/services/catalogue.py,",
             "// what it was made from is pinned in scripts/services/services.lock.", f"package {package}", ""]
    return "\n".join(lines + [f"import {name}" for name in imports] + ([""] if imports else [])) + "\n"


def quoted(text):
    return '"' + text.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'


def wrapped(words):
    """The words in lines of one width. Not indented: in a raw string that would be a part of the program."""
    lines, line = [], ""
    for word in words:
        if line and len(line) + 1 + len(word) > WIDTH:
            lines.append(line)
            line = ""
        line = f"{line} {word}" if line else word
    return "\n".join(lines + [line])


def raw_string(text):
    # A dollar sign opens a template in front of a name; at the end of a pattern nothing follows it.
    if '"""' in text or re.search(r"\$[A-Za-z_{`]", text):
        raise Wrong("a name would not survive in a raw string")
    return f'"""\n{text}\n"""'


def sites_kotlin(services, sites, ranges):
    over = wider(services, sites)
    parts = sorted({service.part for service in services})
    out = [head("org.olcbox.app.net.services", *(f"org.olcbox.app.net.services.ServicePart.{part}" for part in parts))]
    out.append("/**\n * Every service, in the order people look for them. Of its sites a bare name covers everything under it,\n"
               " * `=` a name alone, `~` is a pattern.\n */\ninternal val SERVICE_TABLE: List<Service> = listOf(\n")
    for service in services:
        site = quoted(service.site) if service.site else "null"
        out.append(f"    Service(\n        {quoted(service.id)}, {service.part}, {quoted(service.name)}, {site},")
        own = [f"{language} = {quoted(getattr(service, language))}" for language in LANGUAGES[1:] if getattr(service, language)]
        if own:
            out.append(" " + ", ".join(own) + ",")
        out.append("\n")
        if service.said:
            out.append(f"        said = {quoted(service.said)},\n")
        if service.alone:
            out.append("        alone = true,\n")
        if over[service.id]:
            out.append(f"        under = {quoted(' '.join(over[service.id]))},\n")
        if service.ranges:
            out.append(f"        ranges = {raw_string(wrapped(ranges))},\n")
        out.append(f"        table = {raw_string(wrapped(sites[service.id].words()))},\n    ),\n")
    return "".join(out) + ")\n"


# ---- the marks

NUMBERS = {"m": 2, "l": 2, "h": 1, "v": 1, "c": 6, "s": 4, "q": 4, "t": 2, "a": 7, "z": 0}


def mark_path(svg, slug):
    """The mark's one path, with every number of it apart from the next.

    An arc has two flags, a digit each, and may be written with nothing between them and the number after: `0 00-4.88`.
    Written apart, `0 0 0-4.88`, whatever reads the path counts seven numbers; with one too few the mark is bent."""
    root = xml.etree.ElementTree.fromstring(svg)
    paths = [node.get("d", "") for node in root.iter() if node.tag.endswith("}path")]
    wrong = Wrong(f"{slug} is not one path of 24 by 24")
    if root.get("viewBox") != "0 0 24 24" or len(paths) != 1 or not paths[0][:1] in ("M", "m"):
        raise wrong
    out = []
    for part in re.findall(r"[A-Za-z][^A-Za-z]*", paths[0]):
        command, rest, numbers = part[0], part[1:].strip(" ,"), []
        while rest:
            is_flag = command in "Aa" and len(numbers) % 7 in (3, 4)
            number = re.match(r"[01]" if is_flag else r"-?(\d+(\.\d*)?|\.\d+)", rest)
            if not number:
                raise wrong
            numbers.append(number.group())
            rest = rest[number.end():].lstrip(" ,")
        each = NUMBERS.get(command.lower())
        if each is None or (len(numbers) % each or not numbers if each else numbers):
            raise wrong
        out.append(command)
        for at, number in enumerate(numbers):
            needs_no_space = at == 0 or number[0] == "-" or number[0] == "." and "." in numbers[at - 1]
            out.append(number if needs_no_space else f" {number}")
    return "".join(out)


def marks_kotlin(slugs, sources):
    known = {icon["slug"]: icon for icon in json.loads(sources.read(ICONS, "data/simple-icons.json"))}
    out = [head("org.olcbox.app.ui.components.marks"),
           "/** The marks of Simple Icons: one path each, drawn on a square of 24 by 24. Each is its owner's trademark. */\n"
           "internal object MarkPaths {\n"]
    for slug in sorted(slugs):
        if slug not in known:
            raise Wrong(f"Simple Icons has no {slug}")
        licence = known[slug].get("license", {}).get("type", "CC0-1.0")
        if licence != "CC0-1.0":
            raise Wrong(f"the drawing of {slug} is under a licence of its own ({licence})")
        path = mark_path(sources.read(ICONS, f"icons/{slug}.svg"), slug)
        out.append(f"    const val {slug.upper()} =\n        {quoted(path)}\n")
    return "".join(out) + "}\n"


# ---- the countries

def countries_kotlin(table, sources):
    names = {language: json.loads(sources.read(CLDR, f"main/{language}/territories.json"))
             ["main"][language]["localeDisplayNames"]["territories"] for language in LANGUAGES}
    rows, owner = [], {}
    for code in table.codes.split():
        shown = []
        for language in LANGUAGES:
            short = f"{code}-alt-short"
            use_short = (code, language) in table.short
            if use_short and short not in names[language]:
                raise Wrong(f"CLDR has no short name of {code} in {language}")
            shown.append(table.shown.get((code, language)) or names[language][short if use_short else code])
        said = []
        if code not in table.no_country:
            for language in LANGUAGES:
                said += [name for key, name in names[language].items() if key == code or key.startswith(f"{code}-alt-")]
            said += [form.strip() for form in table.said.get(code, "").split(",") if form.strip()]
            said += [name for name in shown if name not in said]
        said = [form for form in dict.fromkeys(said) if form not in table.unsaid]
        for form in said:
            if owner.setdefault(form.lower(), code) != code:
                raise Wrong(f"{form} is {owner[form.lower()]} and {code}")
        # A form that is shown is not written twice: a minus among the shown marks one that is not looked for.
        kept = [name if name in said else f"-{name}" for name in shown]
        rows.append("|".join([code, *kept, *(form for form in said if form not in shown)]))
    rows += ["|".join(["", *(form.strip() for form in table.nowhere.split(",") if form.strip())])]
    for cell in (cell for row in rows for cell in row.split("|")):
        if re.search(r'["$\\\n]', cell):
            raise Wrong(f"{cell} cannot stand in the table")
    unknown = set(table.said) - set(table.codes.split())
    if unknown:
        raise Wrong(f"no country: {sorted(unknown)}")
    return (head("org.olcbox.app.net.services") +
            "/**\n * A country a line: its code, its names in English, Russian, Persian and Chinese, then what else it is called.\n"
            " * A minus stands before a name that is shown and not looked for in a text: it means something else more often.\n"
            " * The line without a code is of places that are no country and have the name of one in theirs.\n */\n"
            "internal const val COUNTRY_TABLE: String = " + raw_string("\n".join(rows)) + "\n")


# ---- the commands

def build(catalogue, sources, ranges):
    """The three files by their paths, and a line a service on what it came to."""
    said_once(catalogue.SERVICES)
    lists = Lists(sources, [name for service in catalogue.SERVICES for name in (*service.lists, *service.pick)])
    sites = settle(catalogue.SERVICES, lists)
    files = {
        SITES_FILE: sites_kotlin(catalogue.SERVICES, sites, ranges),
        MARKS_FILE: marks_kotlin(catalogue.MARKS.split(), sources),
        COUNTRIES_FILE: countries_kotlin(catalogue.COUNTRIES, sources),
    }
    told = []
    for service in catalogue.SERVICES:
        words = sites[service.id].words()
        said = f"{service.id:14} {len(words):5} names {len(' '.join(words)):6} bytes"
        told.append(said + (f"  left out: {' '.join(sites[service.id].left_out)}" if sites[service.id].left_out else ""))
    return files, told


def make(args, lock):
    sys.path.insert(0, HERE)
    sys.dont_write_bytecode = True
    import catalogue
    moved = []
    for source, pin in ((DLC, args.dlc), (ICONS, args.icons), (CLDR, args.cldr)):
        if pin:
            lock.pins[source] = pin
            moved.append(source)
    if args.telegram:
        before, lock.ranges = lock.ranges, ranges_of(fetch(TELEGRAM_RANGES).decode("ascii"))
        for what, now, then in (("gone", before, lock.ranges), ("new", lock.ranges, before)):
            for prefix in now:
                if prefix not in then:
                    print(f"telegram: {prefix} is {what}")
    sources = Sources(lock, args.copies, moved)
    files, told = build(catalogue, sources, lock.ranges)
    for name, text in files.items():
        path = os.path.join(KOTLIN, name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
    lock.files = sources.taken
    lock.made = {name: hashlib.sha256(text.encode("utf-8")).hexdigest() for name, text in files.items()}
    with open(LOCK, "w", encoding="utf-8", newline="\n") as f:
        f.write(lock.text())
    print("\n".join(told))


def ranges_of(text):
    """The ranges of Telegram's page. They are the whole of its networks, so none is inside another: an answer with
    parts and single machines beside them is another list, which may lack a range, and is not taken for this one."""
    ranges = [ipaddress.ip_network(line.strip()) for line in text.splitlines() if line.strip()]
    for one in ranges:
        for other in ranges:
            if one is not other and one.version == other.version and one.subnet_of(other):
                raise Wrong(f"Telegram's page has {one} beside {other}: not the list of its networks. Ask it again")
    if not ranges:
        raise Wrong("Telegram's page has no range")
    return [str(one) for one in ranges]


def check(lock, root=KOTLIN):
    """The files that are not what the lock says was made."""
    wrong = []
    for name in (SITES_FILE, MARKS_FILE, COUNTRIES_FILE):
        with open(os.path.join(root, name), "rb") as f:
            # A checkout on Windows may have given the lines other ends.
            if hashlib.sha256(f.read().replace(b"\r\n", b"\n")).hexdigest() != lock.made.get(name):
                wrong.append(name)
    return wrong


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    for command in ("make", "move"):
        one = commands.add_parser(command)
        one.add_argument("--copies")
        one.set_defaults(dlc=None, icons=None, cldr=None, telegram=False)
        if command == "move":
            one.add_argument("--dlc")
            one.add_argument("--icons")
            one.add_argument("--cldr")
            one.add_argument("--telegram", action="store_true")
    commands.add_parser("check")
    args = parser.parse_args()
    try:
        lock = Lock.read(LOCK)
        if args.command == "check":
            wrong = check(lock)
            if wrong:
                sys.exit("not what scripts/services/services.py made: " + ", ".join(wrong) + "\n(change catalogue.py and run `make`)")
            print("the catalogue is what was made")
        else:
            make(args, lock)
    except Wrong as error:
        sys.exit(f"services.py: {error}")


if __name__ == "__main__":
    main()
