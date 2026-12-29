"""Which refusal a TCP connect gets on Windows when a filter of the system's
own firewall platform blocks it at each outbound layer, when a router says that
the host is unreachable, and when the way's neighbour does not answer.

One address of a public resolver is asked at port 443 each time. Everything
added is in a dynamic session, or on this throwaway machine alone."""
import ctypes as C
import socket
import struct
import subprocess
import sys
import threading
import time
import uuid
from ctypes import wintypes as W

fw = C.WinDLL("fwpuclnt")
UNICAST_IF = 31


class GUID(C.Structure):
    _fields_ = [("a", C.c_uint32), ("b", C.c_uint16), ("c", C.c_uint16), ("d", C.c_ubyte * 8)]


def guid(text):
    return GUID.from_buffer_copy(uuid.UUID(text).bytes_le)


class DisplayData(C.Structure):
    _fields_ = [("name", C.c_wchar_p), ("description", C.c_wchar_p)]


class Blob(C.Structure):
    _fields_ = [("size", C.c_uint32), ("data", C.c_void_p)]


class Union(C.Union):
    _fields_ = [("u8", C.c_uint8), ("u16", C.c_uint16), ("u32", C.c_uint32), ("p", C.c_void_p)]


class Value(C.Structure):
    _fields_ = [("type", C.c_uint32), ("v", Union)]


class Condition(C.Structure):
    _fields_ = [("field", GUID), ("match", C.c_uint32), ("value", Value)]


class Action(C.Structure):
    _fields_ = [("type", C.c_uint32), ("key", GUID)]


class Context(C.Union):
    _fields_ = [("raw", C.c_uint64), ("key", GUID)]


class Filter(C.Structure):
    _fields_ = [
        ("key", GUID), ("display", DisplayData), ("flags", C.c_uint32), ("provider", C.c_void_p),
        ("provider_data", Blob), ("layer", GUID), ("sublayer", GUID), ("weight", Value),
        ("conditions", C.c_uint32), ("condition", C.POINTER(Condition)), ("action", Action),
        ("context", Context), ("reserved", C.c_void_p), ("id", C.c_uint64), ("effective", Value),
    ]


class Session(C.Structure):
    _fields_ = [
        ("key", GUID), ("display", DisplayData), ("flags", C.c_uint32), ("wait", C.c_uint32),
        ("pid", C.c_uint32), ("sid", C.c_void_p), ("user", C.c_wchar_p), ("kernel", C.c_int),
    ]


LAYERS = {
    "ALE auth connect": "c38d57d1-05a7-4c33-904f-7fbceee60e82",
    "outbound transport": "09e61aea-d214-46e2-9b21-b26b0b2f28c8",
    "outbound IP packet": "1e5c9fae-8a84-4135-a331-950b54229ecd",
}
UNIVERSAL = "eebecc03-ced4-4380-819a-2734397b2b74"
REMOTE = "b235ae9a-1d64-49b8-a44c-5ff3d9095045"
BLOCK = 0x1001


def ask(label, address, index=None, port=443, seconds=30):
    for _ in range(3):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        if index:
            s.setsockopt(socket.IPPROTO_IP, UNICAST_IF, struct.pack("!I", index))
        s.settimeout(seconds)
        t = time.time()
        try:
            s.connect((address, port))
            said = "connected"
        except OSError as e:
            said = "%s" % (getattr(e, "winerror", None) or e)
        print("   %-46s -> %-10s in %.3f s" % (label, said, time.time() - t), flush=True)
        s.close()


def blocked(layer, address, index):
    engine = C.c_void_p()
    session = Session()
    session.flags = 1  # dynamic: it goes with this handle
    status = fw.FwpmEngineOpen0(None, 10, None, C.byref(session), C.byref(engine))
    if status:
        print("   the engine did not open: 0x%x" % status)
        return
    condition = Condition(guid(REMOTE), 0, Value(3, Union(u32=struct.unpack("!I", socket.inet_aton(address))[0])))
    f = Filter()
    f.display = DisplayData("lab", "lab")
    f.layer = guid(LAYERS[layer])
    f.sublayer = guid(UNIVERSAL)
    f.weight = Value(1, Union(u8=15))
    f.conditions = 1
    f.condition = C.pointer(condition)
    f.action = Action(BLOCK, GUID())
    said = C.c_uint64()
    status = fw.FwpmFilterAdd0(engine, C.byref(f), None, C.byref(said))
    if status:
        print("   %s: the filter was not taken: 0x%x" % (layer, status & 0xFFFFFFFF))
    else:
        ask("blocked at %s, held" % layer, address, index)
        ask("blocked at %s, free" % layer, address)
    fw.FwpmEngineClose0(engine)


def checksum(data):
    data += b"\0" * (len(data) % 2)
    total = sum(struct.unpack("!%dH" % (len(data) // 2), data))
    while total >> 16:
        total = (total & 0xFFFF) + (total >> 16)
    return ~total & 0xFFFF


def said_unreachable(me, address, index, code):
    """Answers the connect's own SYN with an ICMP `destination unreachable` of [code], as a router would."""
    sniff = socket.socket(socket.AF_INET, socket.SOCK_RAW, socket.IPPROTO_IP)
    sniff.bind((me, 0))
    sniff.ioctl(socket.SIO_RCVALL, socket.RCVALL_ON)
    sniff.settimeout(0.2)
    out = socket.socket(socket.AF_INET, socket.SOCK_RAW, socket.IPPROTO_ICMP)
    stop = threading.Event()
    seen = [0]

    def router():
        while not stop.is_set():
            try:
                p = sniff.recv(65535)
            except OSError:
                continue
            head = (p[0] & 15) * 4
            if p[9] != 6 or socket.inet_ntoa(p[16:20]) != address or not p[head + 13] & 2:
                continue
            seen[0] += 1
            body = struct.pack("!BBHI", 3, code, 0, 0) + p[:head + 8]
            body = body[:2] + struct.pack("!H", checksum(body)) + body[4:]
            out.sendto(body, (me, 0))

    t = threading.Thread(target=router, daemon=True)
    t.start()
    ask("a router says unreachable, code %d, held" % code, address, index)
    stop.set()
    t.join()
    sniff.ioctl(socket.SIO_RCVALL, socket.RCVALL_OFF)
    sniff.close()
    print("   (%d SYN answered)" % seen[0], flush=True)


what, index, me = sys.argv[1], int(sys.argv[2]), sys.argv[3]
if what == "filters":
    for name in LAYERS:
        blocked(name, "1.0.0.1", index)
elif what == "icmp":
    # An address nobody answers at, so the connect waits for the router's word alone.
    for code in (0, 1, 3, 13):
        said_unreachable(me, "192.0.2.%d" % (10 + code), index, code)
elif what == "neighbour":
    other, address = int(sys.argv[4]), sys.argv[5]
    ask("a neighbour that is not there, held", address, other)
    ask("a gateway that is not there, held", "9.9.9.9", other)
