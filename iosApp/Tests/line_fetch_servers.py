"""The two servers of LineFetchTests: a SOCKS5 port with the login u/p that
knows one name, list.invalid, and a web server on the machine's own address.

Arguments: the file the SOCKS port's number, the web server's port and address
are written into once both listen, and the file each request's path goes into.
Runs until killed."""

import socket
import socketserver
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

NAME = "list.invalid"


def own_address():
    """An address of this machine that is not loopback: the system's session
    keeps loopback out of its proxies, which would hide a way around."""
    probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        # Nothing is sent: this only picks the source of the default route.
        probe.connect(("192.0.2.1", 9))
        return probe.getsockname()[0]
    finally:
        probe.close()


ADDRESS = own_address()


class Web(BaseHTTPRequestHandler):
    hits = None

    def do_GET(self):
        with open(self.hits, "a", encoding="utf-8") as out:
            out.write(self.path + "\n")
        if self.path.startswith("/moved-"):
            self.send_response(302)
            self.send_header("Location", "/list")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        ok = self.headers.get("X-Line-Test") == "yes"
        body = b"room list" if ok else b"no header"
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_):
        pass


def read(conn, count):
    data = b""
    while len(data) < count:
        more = conn.recv(count - len(data))
        if not more:
            raise OSError("closed")
        data += more
    return data


def pipe(source, sink):
    try:
        while True:
            data = source.recv(4096)
            if not data:
                break
            sink.sendall(data)
    except OSError:
        pass
    try:
        sink.shutdown(socket.SHUT_WR)
    except OSError:
        pass


def serve(conn, web_port):
    try:
        methods = read(conn, read(conn, 2)[1])
        if 2 not in methods:
            conn.sendall(b"\x05\xff")
            return
        conn.sendall(b"\x05\x02")
        user = read(conn, read(conn, 2)[1])
        password = read(conn, read(conn, 1)[0])
        if (user, password) != (b"u", b"p"):
            conn.sendall(b"\x01\x01")
            return
        conn.sendall(b"\x01\x00")
        kind = read(conn, 4)[3]
        if kind == 3:
            host = read(conn, read(conn, 1)[0]).decode()
        else:
            host = socket.inet_ntop(
                socket.AF_INET if kind == 1 else socket.AF_INET6,
                read(conn, 4 if kind == 1 else 16),
            )
        port = int.from_bytes(read(conn, 2), "big")
        if host != NAME or port != web_port:
            conn.sendall(b"\x05\x04\x00\x01\x00\x00\x00\x00\x00\x00")
            return
        far = socket.create_connection((ADDRESS, web_port), timeout=10)
        conn.sendall(b"\x05\x00\x00\x01\x00\x00\x00\x00\x00\x00")
        other = threading.Thread(target=pipe, args=(conn, far), daemon=True)
        other.start()
        pipe(far, conn)
        other.join(timeout=10)
        far.close()
    except OSError:
        pass
    finally:
        conn.close()


class Server(ThreadingHTTPServer):
    def server_bind(self):
        """Without the library's question for this machine's own name, which a Mac can take a minute to answer."""
        socketserver.TCPServer.server_bind(self)
        self.server_name, self.server_port = self.server_address[:2]


def main():
    ready, Web.hits = sys.argv[1], sys.argv[2]
    open(Web.hits, "w", encoding="utf-8").close()
    web = Server((ADDRESS, 0), Web)
    threading.Thread(target=web.serve_forever, daemon=True).start()
    socks = socket.create_server(("127.0.0.1", 0))
    with open(ready + ".tmp", "w", encoding="utf-8") as out:
        out.write(f"{socks.getsockname()[1]} {web.server_port} {ADDRESS}\n")
    import os

    os.replace(ready + ".tmp", ready)
    while True:
        conn, _ = socks.accept()
        threading.Thread(target=serve, args=(conn, web.server_port), daemon=True).start()


if __name__ == "__main__":
    main()
