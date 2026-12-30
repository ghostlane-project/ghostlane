"""A local port as the app's: SOCKS5 without a login and HTTP proxy requests on one port. Names under example.com are
answered here (TLS by a certificate of the lab), every other one is passed on. Each asked name is written down."""
import json, select, socket, socketserver, ssl, sys, threading, time
port, cert, key, out = int(sys.argv[1]), sys.argv[2], sys.argv[3], sys.argv[4]
context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); context.load_cert_chain(cert, key)
lock = threading.Lock()
PAGE = b"<!doctype html><title>ok</title><p>ok"
REPLY = b"HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: %d\r\nConnection: close\r\n\r\n" % len(PAGE) + PAGE

def note(way, name, to):
    with lock, open(out, "a") as f: f.write(json.dumps({"t": time.time(), "way": way, "name": name, "port": to}) + "\n")

def exact(s, n):
    b = b""
    while len(b) < n:
        c = s.recv(n - len(b))
        if not c: raise OSError("closed")
        b += c
    return b

def head(s, first=b""):
    b = first
    while b"\r\n\r\n" not in b and len(b) < 65536:
        c = s.recv(4096)
        if not c: break
        b += c
    return b

def serve(s, name, to, first=b""):
    if name.endswith("example.com"):
        if to == 443:
            s = context.wrap_socket(s, server_side=True)
        elif first:
            s.sendall(REPLY); return
        head(s); s.sendall(REPLY)
        try: s.unwrap() if to == 443 else None
        except OSError: pass
        return
    with socket.create_connection((name, to), 10) as far:
        if first: far.sendall(first)
        pair = [s, far]
        while True:
            ready, _, _ = select.select(pair, [], [], 30)
            if not ready: return
            for a in ready:
                data = a.recv(65536)
                if not data: return
                (far if a is s else s).sendall(data)

class One(socketserver.BaseRequestHandler):
    def handle(self):
        s = self.request; s.settimeout(40)
        try:
            b = exact(s, 1)
            if b == b"\x05":
                exact(s, exact(s, 1)[0]); s.sendall(b"\x05\x00"); h = exact(s, 4)
                if h[3] == 3: name = exact(s, exact(s, 1)[0]).decode()
                elif h[3] == 1: name = socket.inet_ntop(socket.AF_INET, exact(s, 4))
                else: name = socket.inet_ntop(socket.AF_INET6, exact(s, 16))
                to = int.from_bytes(exact(s, 2), "big"); note("socks", name, to)
                s.sendall(b"\x05\x00\x00\x01\0\0\0\0\0\0"); serve(s, name, to)
            else:
                b = head(s, b); line = b.split(b"\r\n", 1)[0].decode("latin1").split(" ")
                if line[0] == "CONNECT":
                    name, _, to = line[1].rpartition(":"); note("connect", name, int(to))
                    s.sendall(b"HTTP/1.1 200 Connection established\r\n\r\n"); serve(s, name, int(to))
                else:
                    rest = line[1].split("//", 1)[1]; name, _, path = rest.partition("/"); name, _, to = name.partition(":")
                    note("plain", name, int(to or 80))
                    serve(s, name, int(to or 80), b.replace(line[1].encode(), b"/" + path.encode(), 1))
        except (OSError, ssl.SSLError, IndexError, ValueError): pass

class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True; daemon_threads = True; request_queue_size = 128
Server(("127.0.0.1", port), One).serve_forever()
