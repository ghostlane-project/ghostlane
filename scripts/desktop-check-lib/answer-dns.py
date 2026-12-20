"""A resolver for the desktop checks: it answers every A query with one address.

usage: answer-dns.py <bind address> <answer> <query log> <stop file> <ready file>

A check that sends a site straight out needs a resolver it controls: the name is
asked of this one, the answer is an address where the check's own page listens,
and the log says which names were asked. AAAA and every other type get an empty
answer. It runs until the stop file exists.
"""
import os
import socket
import struct
import sys
import time

bind, answer, log_path, stop, ready = sys.argv[1:6]


def question(data):
    """The name and the type of the first question, and where the question ends."""
    i, labels = 12, []
    while True:
        size = data[i]
        i += 1
        if size == 0:
            break
        labels.append(data[i:i + size].decode("ascii", "replace").lower())
        i += size
    qtype, _qclass = struct.unpack("!HH", data[i:i + 4])
    return ".".join(labels), qtype, i + 4


def reply(data):
    name, qtype, end = question(data)
    head = data[:2] + struct.pack("!HHHHH", 0x8180, 1, 1 if qtype == 1 else 0, 0, 0)
    body = data[12:end]
    if qtype == 1:
        body += b"\xc0\x0c" + struct.pack("!HHIH", 1, 1, 5, 4) + socket.inet_aton(answer)
    return head + body, name, qtype


sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
sock.bind((bind, 53))
sock.settimeout(0.5)
open(ready, "w").close()
print("answer-dns: %s:53 answers %s" % (bind, answer), flush=True)
with open(log_path, "a", buffering=1) as log:
    while not os.path.exists(stop):
        try:
            data, peer = sock.recvfrom(1500)
        except socket.timeout:
            continue
        except OSError:
            continue
        try:
            out, name, qtype = reply(data)
        except (IndexError, struct.error):
            continue
        log.write("%s %d %.3f\n" % (name, qtype, time.time()))
        sock.sendto(out, peer)
