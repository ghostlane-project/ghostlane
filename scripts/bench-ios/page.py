"""The page the iOS benchmark's transfers reach, on loopback.

  page.py <port-file>

GET /down?n=<bytes> answers that many bytes; POST /up with a Content-Length
reads that many and answers `ok <bytes>`. One thread per connection, one
shared buffer, so the page itself costs next to nothing and is no faster or
slower for one core than for the other. The Xray servers in front of the cores
send the address the clients ask for (203.0.113.10:80) to this port.
"""

import os
import socket
import sys
import threading

CHUNK = 1 << 20
BUFFER = os.urandom(CHUNK)


def head(sock):
    data = b""
    while b"\r\n\r\n" not in data:
        more = sock.recv(4096)
        if not more:
            return None, b""
        data += more
        if len(data) > 65536:
            return None, b""
    text, _, rest = data.partition(b"\r\n\r\n")
    return text.decode("latin-1"), rest


def handle(sock):
    try:
        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        text, rest = head(sock)
        if text is None:
            return
        lines = text.split("\r\n")
        method, target = lines[0].split(" ")[0:2]
        headers = {}
        for line in lines[1:]:
            if ":" in line:
                k, v = line.split(":", 1)
                headers[k.strip().lower()] = v.strip()
        if method == "GET" and target.startswith("/down?n="):
            n = int(target.split("=", 1)[1])
            sock.sendall(f"HTTP/1.1 200 OK\r\nContent-Length: {n}\r\nConnection: close\r\n\r\n".encode())
            view = memoryview(BUFFER)
            left = n
            while left > 0:
                k = min(left, CHUNK)
                sock.sendall(view[:k])
                left -= k
        elif method == "POST" and target == "/up":
            left = int(headers.get("content-length", "0"))
            total = left
            left -= len(rest)
            buf = bytearray(CHUNK)
            while left > 0:
                got = sock.recv_into(buf, min(left, CHUNK))
                if got == 0:
                    break
                left -= got
            body = f"ok {total - max(left, 0)}\n".encode()
            sock.sendall(f"HTTP/1.1 200 OK\r\nContent-Length: {len(body)}\r\nConnection: close\r\n\r\n".encode() + body)
        else:
            sock.sendall(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
    except OSError as e:
        sys.stderr.write(f"page: {e}\n")
    finally:
        try:
            sock.close()
        except OSError:
            pass


def main():
    server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind(("127.0.0.1", 0))
    server.listen(128)
    port = server.getsockname()[1]
    tmp = sys.argv[1] + ".tmp"
    with open(tmp, "w", encoding="ascii") as f:
        f.write(f"{port}\n")
    os.replace(tmp, sys.argv[1])
    while True:
        conn, _ = server.accept()
        threading.Thread(target=handle, args=(conn,), daemon=True).start()


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    main()
