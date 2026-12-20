"""One root domain of Re:filter's list, as the core reads refilter.dat: usage refilter-root.py <refilter.dat>."""
import re
import sys

PLAIN, REGEX, ROOT_DOMAIN, FULL = 0, 1, 2, 3


def varint(data, i):
    value, shift = 0, 0
    while True:
        if i >= len(data) or shift > 63:
            sys.exit("a varint of refilter.dat runs past its end")
        byte = data[i]
        i += 1
        value |= (byte & 0x7F) << shift
        if not byte & 0x80:
            return value, i
        shift += 7


def fields(data):
    i = 0
    while i < len(data):
        key, i = varint(data, i)
        wire = key & 7
        if wire == 0:
            value, i = varint(data, i)
        elif wire == 2:
            size, i = varint(data, i)
            if i + size > len(data):
                sys.exit("a field of refilter.dat runs past its message")
            value, i = data[i:i + size], i + size
        else:
            sys.exit("a field of refilter.dat of wire type %d" % wire)
        yield key >> 3, value


def entry(data, code):
    for field, item in fields(data):
        parts = list(fields(item)) if field == 1 and isinstance(item, bytes) else []
        if any(f == 1 and isinstance(v, bytes) and v.decode("utf-8", "replace").upper() == code for f, v in parts):
            return [dict(fields(v)) for f, v in parts if f == 2 and isinstance(v, bytes)]
    sys.exit("refilter.dat holds no entry %s" % code)


data = open(sys.argv[1], "rb").read()
names = [(d.get(1, PLAIN), d.get(2, b"").decode("utf-8", "replace")) for d in entry(data, "DOMAINS")]
root = next((v for k, v in names if k == ROOT_DOMAIN and re.fullmatch(r"[a-z0-9-]+(\.[a-z0-9-]+)+", v)), None)
if root is None:
    sys.exit("refilter.dat:domains holds no root domain")
print(root)
