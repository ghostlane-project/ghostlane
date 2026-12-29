import socket, struct, sys, time
index, bound, address, port = int(sys.argv[1]), sys.argv[2] == "bound", sys.argv[3], int(sys.argv[4])
for n in range(2):
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    if bound:
        s.setsockopt(socket.IPPROTO_IP, 31, struct.pack("!I", index))
    s.settimeout(30)
    t = time.time()
    try:
        s.connect((address, port)); said = "connected"
    except OSError as e:
        said = "%s %s" % (getattr(e, "winerror", None), type(e).__name__)
    print("   %-7s if %-3d %s:%d -> %s in %.2f s" % (sys.argv[2], index, address, port, said, time.time() - t), flush=True)
    s.close()
