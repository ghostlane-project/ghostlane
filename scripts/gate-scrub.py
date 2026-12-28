#!/usr/bin/env python3
"""Scrub a release-gate artifact directory in place, then prove it is clean.

    gate-scrub.py <dir>               scrub, delete what may not be uploaded, verify
    gate-scrub.py --check-only <dir>  verify only (the verdict job, before anything
                                      becomes an artifact, a summary or a release asset)

The repository is public, and so is every workflow artifact and release asset
it makes. What the gate uploads is the report, the plan and the logs of a leg;
this runs over them first (spec section 10, engine plan A9):

1. Secrets, longest first: every entry of GATE_TELEMOST_ROOMS,
   GATE_WBSTREAM_ROOMS, GATE_VKCALLS_ROOMS, GATE_MTSLINK_ROOMS and
   GATE_DION_ROOMS (also as dion://<slug>, dion.vc/event/<slug> and the event
   link built from the slug, whatever form the entry was written in) and
   GATE_KTALK_ROOMS (also as <host>/<room>; the host and the space's label, its
   first label, become <ktalk-host>), GATE_VKTEAMS_ROOMS and
   GATE_BITRIX24_ROOMS (also <host>/video/<alias> and <host>/<alias>; the
   portal's host and its first label become <bitrix24-host>), its
   query-less form and its last path segment (a room link's id) become <room>,
   and so does the segment before the last of an MTS Link entry (the account
   the room belongs to); GATE_JITSI_HOSTS entries, with their port and without,
   become <jitsi-host>;
   GATE_WBSTREAM_TOKEN becomes <token>; GATE_BITRIX24_SESSION, a Cookie
   header's value, becomes <session>, and each cookie value of eight
   characters or more <cookie>, as given and percent-decoded;
   GATE_BITRIX24_GUESTS entries become <guest>. Each also in its
   JSON-escaped forms (Go escapes <, > and & as \\u003c, \\u003e, \\u0026) and
   percent-encoded, and matched without regard to case. The values come from the
   environment, the names the leg's steps carry them under; this prints none of
   them.
1a. Before those, three Kontur Talk shapes whatever the entries are: a conference
   id (<room>_ and 64 or more hex digits) becomes <conference>, the value of
   sessionToken= becomes <token>, and so does the credential in an
   "Authorization: Session <credential>" header. Matched without regard to case.
2. Runs of 64 or more hex digits become <key>: the suite's session keys. A
   40-hex commit is left alone.
3. gate-<12 hex> becomes gate-<room>: the suite's Jitsi rooms and channel ids.
4. A JSON Web Token becomes <jwt>: the session credentials a relay hands out
   (LiveKit, which serves WB Stream, is one) admit whoever holds them.
5. Under a jitsi leg's directory every public address, IPv4 with dashes too,
   becomes <jitsi-address>: an ICE trace names the host by it. Another service's
   relays keep theirs, which their traces are read for.
6. A public address that a trace calls server-reflexive (srflx) is that of the
   machine the leg ran on, our own runner's among them, and becomes
   <runner-address> wherever the file has it.

Only .json, .md, .log, .csv and .txt files stay; everything else under the
directory is deleted (a server YAML holds a room, a key and the WB token; the
suite's server binary is no artifact). A file whose name carries any of the
above is deleted too.

Then every file is read again. Anything left fails the run (exit 1) with the
file's name and the counts, never the text that matched, and never a name that
itself matched.
"""

import argparse
import ipaddress
import json
import os
import re
import shutil
import sys
from pathlib import Path
from urllib.parse import quote, quote_plus, unquote, unquote_plus

KEEP = {".json", ".md", ".log", ".csv", ".txt"}
# Nothing shorter is a secret worth the damage its mask does (gate-mask.sh).
MIN = 6
LISTS = (
    ("GATE_TELEMOST_ROOMS", b"<room>"),
    ("GATE_WBSTREAM_ROOMS", b"<room>"),
    ("GATE_VKCALLS_ROOMS", b"<room>"),
    ("GATE_MTSLINK_ROOMS", b"<room>"),
    ("GATE_DION_ROOMS", b"<room>"),
    ("GATE_KTALK_ROOMS", b"<room>"),
    ("GATE_VKTEAMS_ROOMS", b"<room>"),
    ("GATE_BITRIX24_ROOMS", b"<room>"),
    ("GATE_BITRIX24_GUESTS", b"<guest>"),
    ("GATE_JITSI_HOSTS", b"<jitsi-host>"),
)
# An MTS Link entry is .../j/<owner>/<event>: the segment before the last, the
# account the room belongs to, becomes <room> as well.
OWNED = ("GATE_MTSLINK_ROOMS",)
# A DION slug is the room, and a log builds three spellings from it.
DION_LISTS = ("GATE_DION_ROOMS",)
# A Kontur Talk entry is https://<space>.ktalk.ru/<room>: the host and the space's
# label are the owner's as much as the room is. The label is shorter than MIN
# often enough; gate-resolve.sh check holds it to this.
KTALK_LISTS = ("GATE_KTALK_ROOMS",)
MIN_LABEL = 3
# A Bitrix24 entry is https://<portal>/video/<alias>: the portal's host and its
# label are a company's. The alias can be as short as four characters.
BITRIX24_LISTS = ("GATE_BITRIX24_ROOMS",)
# A Jitsi entry is <host> or <host>:<port>.
HOST_LISTS = ("GATE_JITSI_HOSTS",)
# The portal session the Bitrix24 server signs in with, a Cookie header's value.
SESSION = "GATE_BITRIX24_SESSION"
MIN_COOKIE = 8
TOKEN = ("GATE_WBSTREAM_TOKEN", b"<token>")
KEY_RE = re.compile(rb"(?<![0-9A-Fa-f])[0-9A-Fa-f]{64,}(?![0-9A-Fa-f])")
ROOM_RE = re.compile(rb"gate-[0-9A-Fa-f]{12}(?![0-9A-Fa-f])")
JWT_RE = re.compile(rb"eyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}")
# The three shapes of a Kontur Talk run that name no entry of ours: the conference
# (the room, an underscore, a hex run), the session token of a signalling URL (a
# query value: anything up to the next separator, so a token with +/= or its
# percent-encoding goes whole) and the credential of an Authorization header.
# A replacement never matches its pattern again, which the check relies on.
TALK_PATTERNS = (
    (re.compile(rb"(?<![A-Za-z0-9_-])[A-Za-z0-9_-]{3,64}_[0-9A-Fa-f]{64,}(?![0-9A-Fa-f])"), b"<conference>"),
    (re.compile(rb"(sessionToken=)[^\s&\"'<>\\]+", re.IGNORECASE), rb"\1<token>"),
    (re.compile(rb"(Authorization:[ \t]*Session[ \t]+)[^\s\"'<>\\]+", re.IGNORECASE), rb"\1<token>"),
)


# An address as a log spells it; machine() tells one from a time or a version.
# The last form is IPv4 inside IPv6, ::ffff:192.0.2.1, which a socket of both prints.
V4 = rb"(?:[0-9]{1,3}\.){3}[0-9]{1,3}(?![0-9])"
V6 = rb"(?:[0-9A-Fa-f]{0,4}:){2,7}(?:" + V4 + rb"|[0-9A-Fa-f]{0,4}(?![0-9A-Za-z:]|\.[0-9]))"
ADDRESS_RE = re.compile(
    rb"(?<![0-9A-Za-z:.])" + V6 + rb"|(?<![0-9])" + V4 + rb"|(?<![0-9])(?:[0-9]{1,3}-){3}[0-9]{1,3}(?![0-9])")
# What a STUN server saw a run come from, in a trace and in a candidate line.
SRFLX_RE = re.compile(
    rb"\bsrflx(?:[ \t]+|=)(?:(" + V4 + rb")|\[?(" + V6 + rb"))"
    rb"|(?<![0-9])(" + V4 + rb")[ \t]+[0-9]+[ \t]+typ[ \t]+srflx\b"
    rb"|(?<![0-9A-Za-z:.])(" + V6 + rb")[ \t]+[0-9]+[ \t]+typ[ \t]+srflx\b")
# What names no machine of the internet's: a trace is unreadable without these.
INSIDE = tuple(ipaddress.ip_network(net) for net in (
    "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.168.0.0/16",
    "224.0.0.0/3", "::/127", "fc00::/7", "fe80::/10", "ff00::/8"))
JITSI_LEG_RE = re.compile(r"(?:^|[/-])jitsi(?:[/-]|$)")


def entries(value):
    """Trimmed, non-empty entries; commas and newlines both separate."""
    return [e.strip() for e in re.split(r"[,\r\n]", value or "") if e.strip()]


def forms(entry, owned=False):
    """The entry, without its query or fragment, and its last path segment.

    An entry of an OWNED list has the segment before the last as well.

    A Jitsi host has itself and itself without its port, which is what a Go
    error prints ("lookup <host>"); gate-resolve.sh check refuses one with a
    scheme or a path.
    """
    out = {entry}
    base = re.split(r"[?#]", entry, maxsplit=1)[0]
    out.add(base)
    segments = base.rstrip("/").rsplit("/", 2)
    out.add(segments[-1])
    if owned and len(segments) > 1:
        out.add(segments[-2])
    return out


def dion_forms(entry):
    """The spellings of a DION room a log can hold, from the entry's slug."""
    base = re.split(r"[?#]", entry, maxsplit=1)[0]
    slug = base.rstrip("/").rsplit("/", 1)[-1]
    return {f"dion://{slug}", f"https://dion.vc/event/{slug}", f"dion.vc/event/{slug}"}


def ktalk_forms(entry):
    """[(spelling, placeholder, shortest length)] of a Kontur Talk room, from its link.

    The link, <host>/<room>, the room (as written and in lower case) are the
    room; the host and the space's label are the space's.
    """
    base = re.split(r"[?#]", entry, maxsplit=1)[0].rstrip("/")
    rest = re.sub(r"^[A-Za-z][A-Za-z0-9+.-]*://", "", base)
    host, _, room = rest.partition("/")
    out = [(entry, b"<room>", MIN), (base, b"<room>", MIN)]
    if room:
        out += [(rest, b"<room>", MIN), (room, b"<room>", MIN), (room.lower(), b"<room>", MIN)]
    if host:
        out += [(host, b"<ktalk-host>", MIN), (host.split(".", 1)[0], b"<ktalk-host>", MIN_LABEL)]
    return out


def bitrix24_forms(entry):
    """[(spelling, placeholder, shortest length)] of a Bitrix24 conference, from its link."""
    base = re.split(r"[?#]", entry, maxsplit=1)[0].rstrip("/")
    rest = re.sub(r"^[A-Za-z][A-Za-z0-9+.-]*://", "", base)
    host, _, path = rest.partition("/")
    alias = path.rsplit("/", 1)[-1]
    out = [(entry, b"<room>", MIN), (base, b"<room>", MIN)]
    if alias:
        out += [(rest, b"<room>", MIN), (f"{host}/{alias}", b"<room>", MIN), (alias, b"<room>", MIN_LABEL)]
    if host:
        out += [(host, b"<bitrix24-host>", MIN), (host.split(".", 1)[0], b"<bitrix24-host>", MIN_LABEL)]
    return out


def session_forms(session):
    """[(spelling, placeholder)] of a portal session: each line whole, and each cookie value worth withholding."""
    values = [(line.strip(), b"<session>") for line in session.splitlines()]
    for part in re.split(r"[;\r\n]", session):
        name, equals, value = part.strip().partition("=")
        # A part with no "=" is a value with no name.
        value = value.strip().strip('"') if equals else name
        if len(value) >= MIN_COOKIE:
            values.append((value, b"<cookie>"))
    return [(form, placeholder) for value, placeholder in values
            for form in (value, unquote(value), unquote_plus(value))]


def encodings(value, minimum=MIN):
    """How a value can be spelled in a log or a JSON report."""
    out = {value, quote(value, safe=""), quote_plus(value, safe="")}
    for ascii_only in (True, False):
        escaped = json.dumps(value, ensure_ascii=ascii_only)[1:-1]
        out.add(escaped)
        out.add(escaped.replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026"))
        out.add(escaped.replace("/", "\\/"))
    return {v for v in out if len(v) >= minimum}


def secret_table(env):
    """{lower-cased bytes: placeholder} for every spelling of every secret."""
    table = {}
    for name, placeholder in LISTS:
        for entry in entries(env.get(name, "")):
            extra = dion_forms(entry) if name in DION_LISTS else set()
            if name in HOST_LISTS:
                extra = {entry.partition(":")[0]}
            for form in forms(entry, owned=name in OWNED) | extra:
                for spelled in encodings(form):
                    table.setdefault(spelled.encode().lower(), placeholder)
            shaped = []
            if name in KTALK_LISTS:
                shaped = ktalk_forms(entry)
            if name in BITRIX24_LISTS:
                shaped = bitrix24_forms(entry)
            for form, own, minimum in shaped:
                for spelled in encodings(form, minimum):
                    table.setdefault(spelled.encode().lower(), own)
    for form, placeholder in session_forms(env.get(SESSION) or ""):
        for spelled in encodings(form):
            table.setdefault(spelled.encode().lower(), placeholder)
    token = (env.get(TOKEN[0]) or "").strip()
    if token:
        for spelled in encodings(token):
            table[spelled.encode().lower()] = TOKEN[1]
    return table


def matcher_for(table):
    if not table:
        return None
    alternatives = sorted(table, key=len, reverse=True)
    return re.compile(b"|".join(re.escape(a) for a in alternatives), re.IGNORECASE)


def machine(spelled):
    """The address of the internet's that ADDRESS_RE found, or None."""
    try:
        address = ipaddress.ip_address(spelled.decode().replace("-", "."))
    except ValueError:
        return None
    address = getattr(address, "ipv4_mapped", None) or address
    return None if any(address in net for net in INSIDE) else address


def runner_addresses(data):
    """The public addresses a file says its run was seen at."""
    return {machine(spelled) for found in SRFLX_RE.finditer(data) for spelled in found.groups() if spelled} - {None}


def tree_addresses(root):
    """The same of every file that may stay: one of a leg's files says it, the others may only hold it."""
    own = set()
    for path in root.rglob("*"):
        if path.is_file() and allowed(path):
            own |= runner_addresses(path.read_bytes())
    return own


def withheld_addresses(rel):
    """Whether a file's addresses are the host's: a jitsi leg's are."""
    return JITSI_LEG_RE.search(rel) is not None


def scrub(data, matcher, table, addresses=False, own=frozenset()):
    for pattern, replacement in TALK_PATTERNS:
        data = pattern.sub(replacement, data)
    if matcher is not None:
        data = matcher.sub(lambda m: table[m.group(0).lower()], data)
    data = KEY_RE.sub(b"<key>", data)
    data = ROOM_RE.sub(b"gate-<room>", data)
    own = own | runner_addresses(data)
    if own:  # in every spelling of them, a name made of the address included
        data = ADDRESS_RE.sub(lambda m: b"<runner-address>" if machine(m.group(0)) in own else m.group(0), data)
    if addresses:
        data = ADDRESS_RE.sub(lambda m: b"<jitsi-address>" if machine(m.group(0)) else m.group(0), data)
    return JWT_RE.sub(b"<jwt>", data)


def residue(data, matcher, addresses=False, own=frozenset()):
    """(secrets, keys, room names, tokens) still in data; an address that is withheld counts with the secrets."""
    secrets = len(matcher.findall(data)) if matcher is not None else 0
    own = own | runner_addresses(data)
    if own or addresses:
        seen = (machine(found.group(0)) for found in ADDRESS_RE.finditer(data))
        secrets += sum(address is not None and (addresses or address in own) for address in seen)
    # A Talk shape that is left counts with the tokens: the report's wording stays one.
    tokens = len(JWT_RE.findall(data)) + sum(len(p.findall(data)) for p, _ in TALK_PATTERNS)
    return secrets, len(KEY_RE.findall(data)), len(ROOM_RE.findall(data)), tokens


def name_carries_secret(rel, matcher):
    raw = rel.encode(errors="surrogateescape")
    return any(residue(raw, matcher))


def allowed(path):
    return path.suffix.lower() in KEEP and not path.is_symlink()


def scrub_tree(root, matcher, table):
    """Scrub what may stay, delete the rest. Returns (scrubbed, removed)."""
    scrubbed = removed = 0
    own = tree_addresses(root)
    for path in sorted(root.rglob("*")):
        if path.is_dir() and not path.is_symlink():
            continue
        rel = path.relative_to(root).as_posix()
        if name_carries_secret(rel, matcher) or not allowed(path):
            path.unlink()
            removed += 1
            continue
        data = path.read_bytes()
        clean = scrub(data, matcher, table, withheld_addresses(rel), own)
        if clean != data:
            path.write_bytes(clean)
            scrubbed += 1
    # Every file under a directory named after a secret went above; the names go too.
    for path in sorted(root.rglob("*"), key=lambda p: len(p.parts), reverse=True):
        if path.is_dir() and not path.is_symlink():
            if name_carries_secret(path.relative_to(root).as_posix(), matcher):
                shutil.rmtree(path)
    return scrubbed, removed


def verify_tree(root, matcher):
    """One line per problem; a name that carries a secret is never printed."""
    problems = []
    hidden = 0
    own = tree_addresses(root)
    for path in sorted(root.rglob("*")):
        rel = path.relative_to(root).as_posix()
        if name_carries_secret(rel, matcher):
            hidden += 1
            problems.append(f"entry #{hidden} under the directory: its name carries a secret")
            continue
        if path.is_dir() and not path.is_symlink():
            continue
        if not allowed(path):
            problems.append(f"{rel}: may not be uploaded (only {', '.join(sorted(KEEP))} files may)")
            continue
        secrets, keys, rooms, jwts = residue(path.read_bytes(), matcher, withheld_addresses(rel), own)
        if secrets or keys or rooms or jwts:
            problems.append(f"{rel}: {secrets} secret value(s), {keys} key(s), {rooms} room name(s), "
                            f"{jwts} token(s) remain")
    return problems


def run(root, check_only, env):
    table = secret_table(env)
    matcher = matcher_for(table)
    root = Path(root)
    if not root.is_dir():
        if check_only:
            print(f"gate-scrub: {root} does not exist; nothing to vouch for", file=sys.stderr)
            return 1
        print(f"gate-scrub: {root} does not exist; nothing to scrub")
        return 0
    what = "checked"
    if not check_only:
        scrubbed, removed = scrub_tree(root, matcher, table)
        what = f"{scrubbed} file(s) scrubbed, {removed} removed"
    problems = verify_tree(root, matcher)
    if problems:
        for p in problems:
            print(f"gate-scrub: {p}", file=sys.stderr)
        print(f"gate-scrub: {len(problems)} problem(s) under {root}; nothing here may be uploaded", file=sys.stderr)
        return 1
    print(f"gate-scrub: {root} is clean ({what})")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check-only", action="store_true", help="verify, change nothing")
    parser.add_argument("dir")
    args = parser.parse_args(argv)
    return run(args.dir, args.check_only, os.environ)


if __name__ == "__main__":
    sys.exit(main())
