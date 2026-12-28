import socket,threading,sys
# A local proxy that says what it was asked (SOCKS4, SOCKS5 or HTTP; a name or an address), answers one page itself and dials nothing.
# Beside it, on the next port, the proxy file given on the command line.
port=int(sys.argv[1]); first=sys.argv[2]; log=open(sys.argv[3],"a",buffering=1)
def say(*a): log.write(" ".join(a)+"\n")
def page(c,body=b"FROM-THE-PROXY"): c.sendall(b"HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: %d\r\nConnection: close\r\n\r\n"%len(body)+body)
def serve(c):
    try:
        b=c.recv(4096)
        if not b: return
        if b[0]==4:
            ip=".".join(map(str,b[4:8])); rest=b[8:].split(b"\0"); name=rest[1].decode() if ip.startswith("0.0.0.") and len(rest)>1 else ""
            say("SOCKS4", "name "+name if name else "ADDRESS "+ip); c.sendall(b"\0\x5a"+b"\0"*6)
        elif b[0]==5:
            c.sendall(b"\5\0"); r=c.recv(262)
            say("SOCKS5", "name "+r[5:5+r[4]].decode() if r[3]==3 else "ADDRESS "+".".join(map(str,r[4:8]))); c.sendall(b"\5\0\0\1"+b"\0"*6)
        else:
            say("HTTP", b.split(b"\r\n")[0].decode(errors="replace")); page(c); return
        c.recv(4096); page(c)
    except Exception as e: say("err",type(e).__name__)
    finally: c.close()
def pac(c):
    try:
        c.recv(4096); t="function FindProxyForURL(url, host) {\n if (isPlainHostName(host) || host == \"127.0.0.1\") return \"DIRECT\";\n return \"%s\";\n}"%first.replace("PORT",str(port))
        b=t.encode(); c.sendall(b"HTTP/1.1 200 OK\r\nContent-Type: application/x-ns-proxy-autoconfig\r\nContent-Length: %d\r\nConnection: close\r\n\r\n"%len(b)+b)
    finally: c.close()
def loop(p,f):
    s=socket.socket(); s.bind(("127.0.0.1",p)); s.listen(50)
    while True:
        c,_=s.accept(); threading.Thread(target=f,args=(c,),daemon=True).start()
def door(c):
    # The site itself, on the machine's own address: whoever comes here came past the proxy.
    try: c.recv(4096); say("PAST THE PROXY, at the site itself"); page(c,b"THE-SITE")
    finally: c.close()
def out():
    s=socket.socket(); s.bind(("0.0.0.0",port+2)); s.listen(50)
    while True:
        c,_=s.accept(); threading.Thread(target=door,args=(c,),daemon=True).start()
threading.Thread(target=out,daemon=True).start()
threading.Thread(target=loop,args=(port+1,pac),daemon=True).start(); loop(port,serve)
