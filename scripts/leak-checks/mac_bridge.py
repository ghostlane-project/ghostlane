#!/usr/bin/env python3
"""The socket of the Mac's tunnel helper, in front of the checks' build of the daemon.

    mac_bridge.py --socket <path> [--without-hold] -- <helper-check> <unused> <uid> <hev>

One request a connection, as the daemon's own socket takes it, handed to the program on its standard
input with the number of the process that asks, and its one line of reply handed back.

--without-hold is the leak check's own guard switched off, to see it red once: a `tun` is asked for with
no hold, and the reply says one stands, so that the app goes on. The app has no such switch.
Standard library only; python3 -I.
"""
import argparse
import json
import os
import socket
import subprocess
import sys
import threading

LOCAL_PEERPID = 0x002  # <sys/un.h> of macOS, at level SOL_LOCAL (0)


def peer_pid(connection):
    if sys.platform == "darwin":
        return int.from_bytes(connection.getsockopt(0, LOCAL_PEERPID, 4), sys.byteorder)
    return None


def without_hold(request):
    """The request with no hold in it, and whether it had one."""
    try:
        asked = json.loads(request)
    except ValueError:
        return request, False
    if not isinstance(asked, dict) or asked.get("verb") != "tun" or "hold" not in asked:
        return request, False
    del asked["hold"]
    return json.dumps(asked, separators=(",", ":")), True


def claim_hold(reply):
    answered = json.loads(reply)
    answered["hold"] = True
    return json.dumps(answered, separators=(",", ":"))


def read_line(connection):
    data = b""
    while not data.endswith(b"\n"):
        piece = connection.recv(65536)
        if not piece:
            break
        data += piece
    return data.decode("utf-8", "replace").strip()


class Bridge:
    def __init__(self, program, unheld=False):
        self.helper = subprocess.Popen(program, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        self.unheld = unheld
        self.lock = threading.Lock()

    def ask(self, request, pid):
        stripped = False
        if self.unheld:
            request, stripped = without_hold(request)
        line = ("@%d %s" % (pid, request)) if pid else request
        with self.lock:
            self.helper.stdin.write(line.encode() + b"\n")
            self.helper.stdin.flush()
            reply = self.helper.stdout.readline().decode().strip()
        return claim_hold(reply) if stripped and reply else reply

    def serve(self, connection):
        with connection:
            request = read_line(connection)
            if request:
                connection.sendall(self.ask(request, peer_pid(connection)).encode() + b"\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--socket", required=True)
    parser.add_argument("--without-hold", action="store_true")
    parser.add_argument("program", nargs="+")
    args = parser.parse_args()
    bridge = Bridge(args.program, args.without_hold)
    if os.path.exists(args.socket):
        os.unlink(args.socket)
    listener = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    listener.bind(args.socket)
    os.chmod(args.socket, 0o666)
    listener.listen(16)
    while bridge.helper.poll() is None:
        listener.settimeout(1)
        try:
            connection, _ = listener.accept()
        except socket.timeout:
            continue
        connection.settimeout(120)
        threading.Thread(target=bridge.serve, args=(connection,), daemon=True).start()
    return 0


if __name__ == "__main__":
    sys.exit(main())
