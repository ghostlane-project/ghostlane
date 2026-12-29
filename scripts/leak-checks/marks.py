"""What ask.py, sink.py and judge.py agree on: the kinds of question, and the mark each one carries.

A mark is one DNS label, <kind>-<moment>-<run> (and -<who> when --as is given). It is asked as
<mark>.example.com or <mark>.local, or sent as the bytes of a payload, so it can be found on the wire.
"""
import re

KINDS = (
    "system", "router", "own-dns", "dot", "sni", "http", "udp", "quic", "tcp", "ipv6", "icmp", "mdns",
    "bound-udp", "bound-tcp", "server-other-port", "pushed", "lan", "old-connection",
)
SUFFIX = "example.com"
_LABEL = re.compile(r"[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\Z")
# A mark inside any bytes, lower-cased first. The longer kinds stand first, so bound-udp is not read as udp.
TOKEN = re.compile(
    rb"(?:%s)-[a-z0-9](?:[a-z0-9-]*[a-z0-9])?" % "|".join(sorted(KINDS, key=len, reverse=True)).encode()
)


def check_label(what, text):
    if not _LABEL.match(text):
        raise ValueError("%s %r: small letters, digits and dashes, no dash at either end" % (what, text))
    return text


def make_mark(kind, moment, run, who=None):
    check_label("moment", moment)
    check_label("run", run)
    mark = "%s-%s-%s" % (kind, moment, run)
    if who:
        mark += "-" + check_label("--as", who)
    if len(mark) > 63:
        raise ValueError("the mark %r is longer than the 63 letters of a DNS label: shorten the moment or the run" % mark)
    return mark
