#!/usr/bin/env bash
# The iPhone's probe of a line before a connect (iosApp/PacketTunnel/LineProbeClient.swift):
# compiled with its test (iosApp/Tests/LineProbeClientTests.swift) by xcrun on a Mac, by any
# swift.org toolchain's swiftc elsewhere (SWIFTC=/path/to/swiftc), and run against a stub on
# loopback (python3): a SOCKS5 port that takes one login and nothing else, whose hosts answer
# whole, in crumbs, up to 16 KB and then never again, short, not at all, or not in HTTP.
#
#   scripts/p6-tests/ios-line-probe.sh [root]     root defaults to the repository
# Needs bash and python3. With no Swift toolchain it fails on CI and skips elsewhere.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
tmp="$(mktemp -d)"
stub_pid=""
cleanup() {
  if [ -n "$stub_pid" ]; then kill "$stub_pid" 2>/dev/null || true; fi
  rm -rf "$tmp"
}
trap cleanup EXIT

swiftc="${SWIFTC:-}"
if [ -z "$swiftc" ]; then
  if command -v xcrun >/dev/null 2>&1; then
    swiftc="xcrun swiftc"
  elif command -v swiftc >/dev/null 2>&1; then
    swiftc="swiftc"
  elif [ -x /usr/share/swift/usr/bin/swiftc ]; then
    swiftc=/usr/share/swift/usr/bin/swiftc
  fi
fi
if [ -z "$swiftc" ]; then
  if [ -n "${CI:-}" ]; then
    echo "FAIL no Swift toolchain on this runner"
    exit 1
  fi
  echo "SKIP the line probe's Swift test: no Swift toolchain here (SWIFTC=/path/to/swiftc runs it)"
  exit 0
fi

cat > "$tmp/stub.py" <<'PY'
import socketserver
import sys
import time

BULK = 65536


class Stub(socketserver.BaseRequestHandler):
    def take(self, count):
        data = b""
        while len(data) < count:
            more = self.request.recv(count - len(data))
            if not more:
                raise ConnectionError
            data += more
        return data

    def handle(self):
        try:
            self.talk()
        except OSError:
            pass

    def talk(self):
        version, count = self.take(2)
        if version != 5 or 2 not in self.take(count):
            self.request.sendall(b"\x05\xff")
            return
        self.request.sendall(b"\x05\x02")
        self.take(1)
        user = self.take(self.take(1)[0])
        password = self.take(self.take(1)[0])
        if (user, password) != (b"stub-user", b"stub-password"):
            self.request.sendall(b"\x01\x01")
            return
        self.request.sendall(b"\x01\x00")
        if self.take(4) != b"\x05\x01\x00\x03":
            return
        host = self.take(self.take(1)[0]).decode()
        if self.take(2) != b"\x00\x50" or host == "refused.test":
            self.request.sendall(b"\x05\x05\x00\x01" + bytes(6))
            return
        self.request.sendall(b"\x05\x00\x00\x01" + bytes(6))
        request = b""
        while b"\r\n\r\n" not in request:
            request += self.take(1)
        if b"\r\nHost: " + host.encode() + b"\r\n" not in request or not request.startswith(b"GET /"):
            return
        head = b"HTTP/1.1 200 OK\r\nContent-Length: %d\r\n\r\n" % BULK
        if host == "small.test":
            self.request.sendall(b"HTTP/1.1 204 No Content\r\n\r\n")
        elif host == "forbidden.test":
            self.request.sendall(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n")
        elif host == "whole.test":
            self.request.sendall(head + bytes(BULK))
        elif host == "crumbs.test":
            for at in range(0, len(head), 7):
                self.request.sendall(head[at:at + 7])
                time.sleep(0.005)
            for _ in range(16):
                self.request.sendall(bytes(BULK // 16))
                time.sleep(0.005)
        elif host == "frozen.test":
            self.request.sendall(head + bytes(16384))
            time.sleep(30)
        elif host == "short.test":
            self.request.sendall(head + bytes(16384))
        elif host == "noise.test":
            self.request.sendall(b"\x16\x03\x01" + bytes(200) + b"\r\n\r\n" + bytes(BULK))


class Server(socketserver.ThreadingTCPServer):
    daemon_threads = True
    allow_reuse_address = True


with Server(("127.0.0.1", 0), Stub) as server:
    print(server.server_address[1], flush=True)
    server.serve_forever()
PY

$swiftc -swift-version 6 -parse-as-library -o "$tmp/probe-test" \
  "$root/iosApp/PacketTunnel/LineProbeClient.swift" "$root/iosApp/Tests/LineProbeClientTests.swift"
python3 -I "$tmp/stub.py" > "$tmp/port" &
stub_pid=$!
for _ in $(seq 50); do [ -s "$tmp/port" ] && break; sleep 0.1; done
[ -s "$tmp/port" ] || { echo "FAIL the stub did not start"; exit 1; }
"$tmp/probe-test" "$(cat "$tmp/port")"
