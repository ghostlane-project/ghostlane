"""What a default route on an adapter that is not connected does on Windows:
whether it stays in the table, which adapter the app's script names, which one
the system itself takes, and which refusal a socket held to it gets.

A Wintun adapter says that it is not connected until a session is opened on it,
as a wireless adapter without a network does."""
import ctypes as C
import re
import socket
import struct
import subprocess
import sys
import time

UNICAST_IF = 31
NAME = "LabWireless"
PUBLIC = "1.1.1.1"


def ps(text, show=True):
    done = subprocess.run(["powershell.exe", "-NoProfile", "-Command", text], capture_output=True, text=True)
    out = (done.stdout + done.stderr).strip()
    if show:
        print("\n".join("   " + line.rstrip() for line in out.splitlines() if line.strip()), flush=True)
    return out


kt = open("sharedUI/src/jvmMain/kotlin/org/olcbox/app/vpn/desktop/WindowsTunController.kt", encoding="utf-8").read()
SCRIPT = re.search(r'const val PHYSICAL_ROUTE_SCRIPT = """(.*?)"""', kt, re.S).group(1).replace("\u00a7", "$")


def ask(label, index=None, times=3):
    for _ in range(times):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        if index:
            s.setsockopt(socket.IPPROTO_IP, UNICAST_IF, struct.pack("!I", index))
        s.settimeout(30)
        t = time.time()
        try:
            s.connect((PUBLIC, 443))
            said = "connected, from " + s.getsockname()[0]
        except OSError as e:
            said = str(e.winerror or e)
        print("   %-46s -> %-28s in %.3f s" % (label, said, time.time() - t), flush=True)
        s.close()


def datagram(label, index):
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.setsockopt(socket.IPPROTO_IP, UNICAST_IF, struct.pack("!I", index))
    try:
        s.sendto(b"x", (PUBLIC, 9))
        said = "sent"
    except OSError as e:
        said = str(e.winerror or e)
    print("   %-46s -> %s" % (label, said), flush=True)
    s.close()


def facts():
    ps("Get-NetAdapter | Format-Table Name, ifIndex, Status, MediaConnectionState, LinkSpeed -AutoSize | Out-String -Width 160")
    ps("Get-NetIPInterface -AddressFamily IPv4 | Format-Table InterfaceAlias, InterfaceIndex, ConnectionState, InterfaceMetric, AutomaticMetric, Dhcp -AutoSize | Out-String -Width 160")
    ps("Get-NetRoute -DestinationPrefix '0.0.0.0/0' | Format-Table InterfaceAlias, NextHop, RouteMetric, InterfaceMetric, State, Store -AutoSize | Out-String -Width 160")
    ps("Get-NetIPAddress -AddressFamily IPv4 | Format-Table InterfaceAlias, IPAddress, AddressState -AutoSize | Out-String -Width 160")


def choice(label):
    ours = ps(SCRIPT, show=False).splitlines()[-1:]
    system = ps("(Find-NetRoute -RemoteIPAddress %s | Select-Object -Last 1).InterfaceAlias" % PUBLIC, show=False)
    print("   %-46s -> the app's script: %s; the system: %s" % (label, ours, system), flush=True)


def metric(alias, value):
    ps("Set-NetIPInterface -InterfaceAlias '%s' -AddressFamily IPv4 -InterfaceMetric %d" % (alias, value))


dll, main = C.WinDLL(sys.argv[1]), sys.argv[2]
dll.WintunCreateAdapter.argtypes = [C.c_wchar_p, C.c_wchar_p, C.c_void_p]
dll.WintunCreateAdapter.restype = C.c_void_p
dll.WintunStartSession.argtypes = [C.c_void_p, C.c_uint32]
dll.WintunStartSession.restype = C.c_void_p
dll.WintunEndSession.argtypes = [C.c_void_p]
dll.WintunCloseAdapter.argtypes = [C.c_void_p]
print("State of a route:", ps("[enum]::GetNames((Get-NetRoute | Select-Object -First 1).State.GetType()) -join ', '", show=False))
adapter = dll.WintunCreateAdapter(NAME, "Lab", None)
if not adapter:
    raise SystemExit("no adapter")
session = None
try:
    print("== not connected, a fixed address and gateway, the metric left to the system")
    ps("New-NetIPAddress -InterfaceAlias '%s' -IPAddress 192.168.77.3 -PrefixLength 24 -DefaultGateway 192.168.77.1 | Out-Null" % NAME)
    index = int(ps("(Get-NetAdapter -Name '%s').ifIndex" % NAME, show=False))
    time.sleep(3)
    facts()
    choice("not connected, automatic metric")
    ask("held to the adapter that is not connected", index)
    datagram("a datagram held to it", index)
    ask("free", times=1)
    print("== the same, with the lowest metric")
    metric(NAME, 1)
    facts()
    choice("not connected, lowest metric")
    ask("held to the adapter that is not connected", index)
    ask("free", times=1)
    print("== connected, with the lowest metric; nobody answers there")
    session = dll.WintunStartSession(adapter, 0x400000)
    time.sleep(4)
    facts()
    choice("connected, lowest metric")
    print("== connected, both ways with one sum")
    row = ps("$r = Get-NetRoute -DestinationPrefix '0.0.0.0/0' -InterfaceAlias '%s'; $i = Get-NetIPInterface -InterfaceAlias '%s' -AddressFamily IPv4; \"$($r.RouteMetric)|$($i.InterfaceMetric)\"" % (main, main), show=False)
    route, own = (int(x) for x in row.split("|"))
    mine = int(ps("(Get-NetRoute -DestinationPrefix '0.0.0.0/0' -InterfaceAlias '%s').RouteMetric" % NAME, show=False))
    print("   main %d+%d, the other's route %d" % (route, own, mine))
    if route + own > mine:
        metric(NAME, route + own - mine)
    else:
        ps("Set-NetRoute -DestinationPrefix '0.0.0.0/0' -InterfaceAlias '%s' -RouteMetric %d" % (NAME, route))
        metric(NAME, own)
    facts()
    choice("one sum for both")
    choice("one sum for both, again")
    print("== the network went away")
    metric(NAME, 1)
    dll.WintunEndSession(session)
    session = None
    time.sleep(4)
    facts()
    choice("the network went away, lowest metric")
    ask("held to the adapter whose network went away", index)
finally:
    if session:
        dll.WintunEndSession(session)
    dll.WintunCloseAdapter(adapter)
