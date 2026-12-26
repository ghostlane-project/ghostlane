# A small SOCKS5 server for the experiment: it says what it is asked for and dials it.
import socket, sys, threading
def pipe(a, b):
    try:
        while True:
            d = a.recv(65536)
            if not d: break
            b.sendall(d)
    except OSError: pass
    for s in (a, b):
        try: s.shutdown(socket.SHUT_RDWR)
        except OSError: pass
def take(s, n):
    d = b''
    while len(d) < n:
        x = s.recv(n - len(d))
        if not x: raise OSError('closed')
        d += x
    return d
def serve(s):
    try:
        v, n = take(s, 2); take(s, n); s.sendall(b'\x05\x00')
        _, cmd, _, kind = take(s, 4)
        host = socket.inet_ntoa(take(s, 4)) if kind == 1 else take(s, take(s, 1)[0]).decode() if kind == 3 else socket.inet_ntop(socket.AF_INET6, take(s, 16))
        port = int.from_bytes(take(s, 2), 'big')
        print(f'asked for {host}:{port}', flush=True)
        o = socket.create_connection((host, port), 8)
        s.sendall(b'\x05\x00\x00\x01' + socket.inet_aton('0.0.0.0') + b'\x00\x00')
        threading.Thread(target=pipe, args=(s, o), daemon=True).start(); pipe(o, s)
    except Exception as e: print('ended:', e, flush=True); s.close()
l = socket.create_server(('127.0.0.1', 1080)); print('listening', flush=True)
while True: threading.Thread(target=serve, args=(l.accept()[0],), daemon=True).start()
