"""What an engine does with the Mac helper's socket, for scripts/mac-checks/own-tunnel.sh.

    python3 taker.py <socket> <interface> once
    python3 taker.py <socket> <interface> serve
    python3 taker.py <socket> '<a request line>' say

`once` asks for the interface, says what was answered and lets it go. `serve`
asks, keeps the descriptor, answers the pings that come out of it, and ends when
the helper closes the connection. `say` sends a line as it is and says the
answer. Every line printed is one fact.
"""

import array
import json
import os
import select
import signal
import socket
import struct
import sys


def ask(path, line):
    """The connection, the answer and the descriptor that came beside it."""
    connection = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    connection.connect(path)
    connection.sendall(line.encode() + b"\n")
    answer, fds = b"", []
    while b"\n" not in answer:
        space = socket.CMSG_LEN(4 * array.array("i").itemsize)
        data, control, _, _ = connection.recvmsg(4096, space)
        for level, kind, content in control:
            if level == socket.SOL_SOCKET and kind == socket.SCM_RIGHTS:
                got = array.array("i")
                got.frombytes(content[: len(content) - len(content) % got.itemsize])
                fds.extend(got)
        if not data:
            break
        answer += data
    return connection, json.loads(answer.decode() or "{}"), fds


def say(text):
    print(text, flush=True)


def checksum(data):
    if len(data) % 2:
        data += b"\0"
    total = sum(struct.unpack("!%dH" % (len(data) // 2), data))
    while total >> 16:
        total = (total & 0xFFFF) + (total >> 16)
    return (~total) & 0xFFFF


def answer_ping(packet):
    """The reply to an ICMP echo request as a utun gives it (four bytes of family first), or None."""
    family, ip = packet[:4], packet[4:]
    if struct.unpack("!I", family)[0] != socket.AF_INET or len(ip) < 28 or ip[9] != 1:
        return None, None
    header = (ip[0] & 15) * 4
    icmp = bytearray(ip[header:])
    if icmp[0] != 8:
        return None, None
    icmp[0] = 0
    icmp[2:4] = b"\0\0"
    icmp[2:4] = struct.pack("!H", checksum(bytes(icmp)))
    # The header's checksum is the same with its two addresses swapped.
    reply = ip[:12] + ip[16:20] + ip[12:16] + ip[20:header] + bytes(icmp)
    where = "%s to %s" % (socket.inet_ntoa(ip[12:16]), socket.inet_ntoa(ip[16:20]))
    return family + reply, where


def main():
    path, what, mode = sys.argv[1], sys.argv[2], sys.argv[3]
    signal.alarm(120)
    line = what if mode == "say" else json.dumps({"verb": "take", "interface": what})
    connection, answer, fds = ask(path, line)
    say("answer ok=%s state=%s mtu=%s fds=%d error=%s" % (
        answer.get("ok"), answer.get("state"), answer.get("mtu"), len(fds), answer.get("error")))
    if mode != "serve" or not answer.get("ok") or len(fds) != 1:
        return
    tun, seen = fds[0], False
    while True:
        ready, _, _ = select.select([tun, connection], [], [])
        if connection in ready and not connection.recv(4096):
            os.close(tun)
            say("closed by the helper")
            return
        if tun in ready:
            reply, where = answer_ping(os.read(tun, 65536))
            if reply:
                os.write(tun, reply)
                if not seen:
                    say("a ping from " + where)
                    seen = True


main()
