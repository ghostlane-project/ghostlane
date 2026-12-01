#!/usr/bin/env python3
"""Ask a bundled sing-box rule-set (.srs) whether its names take a host name.

    python3 -I scripts/srs-domain-match.py <file.srs> <name>...

Prints one line per name, `<name>: yes` or `<name>: no`, and exits 0. It reads
the first rule's domain matcher, which is all a geosite file holds: sing-box's
succinct trie of reversed names, where a `\\r` edge means "and every name under
this one". Nothing is fetched and nothing is written.
"""
import bisect
import struct
import sys
import zlib

SUFFIX = 0x0D


def uvarint(data, at):
    value = shift = 0
    while True:
        byte = data[at]
        at += 1
        value |= (byte & 0x7F) << shift
        if byte < 0x80:
            return value, at
        shift += 7


class Names:
    def __init__(self, leaves, bitmap, labels):
        self.leaves, self.bitmap, self.labels = leaves, bitmap, labels
        self.ones = [w * 64 + k for w, word in enumerate(bitmap) for k in range(64) if word >> k & 1]

    @staticmethod
    def bit(words, at):
        return (words[at >> 6] >> (at & 63)) & 1 if (at >> 6) < len(words) else 1

    def takes(self, name):
        node = at = 0
        for char in name.lower().encode()[::-1]:
            while True:
                if self.bit(self.bitmap, at):
                    return False
                label = self.labels[at - node]
                if label == SUFFIX:
                    return True
                if label == char:
                    break
                at += 1
            node = at + 1 - bisect.bisect_left(self.ones, at + 1)
            at = self.ones[node - 1] + 1
        if (self.leaves[node >> 6] >> (node & 63)) & 1 if (node >> 6) < len(self.leaves) else 0:
            return True
        while not self.bit(self.bitmap, at):
            if self.labels[at - node] == SUFFIX:
                return True
            at += 1
        return False


def names_of(path):
    raw = open(path, "rb").read()
    if raw[:3] != b"SRS":
        raise SystemExit(f"{path}: not a sing-box rule-set")
    data = zlib.decompress(raw[4:])
    _, at = uvarint(data, 0)
    if data[at] != 0 or data[at + 1] != 2:
        raise SystemExit(f"{path}: the first rule does not open with a domain matcher")
    at += 3  # the rule's kind, the item's kind, the matcher's version

    def words(at):
        count, at = uvarint(data, at)
        return list(struct.unpack(f">{count}Q", data[at:at + 8 * count])), at + 8 * count

    leaves, at = words(at)
    bitmap, at = words(at)
    count, at = uvarint(data, at)
    return Names(leaves, bitmap, data[at:at + count])


if __name__ == "__main__":
    if len(sys.argv) < 3:
        raise SystemExit(__doc__)
    names = names_of(sys.argv[1])
    for name in sys.argv[2:]:
        print(f"{name}: {'yes' if names.takes(name) else 'no'}")
