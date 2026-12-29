"""The app's new question about the ways out, on a real Windows: with an adapter
that is not connected, after it is gone, and with a gateway that does not answer."""
import re
import socket
import subprocess
import sys
import time

kt = open("sharedUI/src/jvmMain/kotlin/org/olcbox/app/vpn/desktop/WindowsTunController.kt", encoding="utf-8").read()
SCRIPT = re.search(r'const val PHYSICAL_ROUTE_SCRIPT = """(.*?)"""', kt, re.S).group(1).replace("\u00a7", "$")
HEAD = "try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}\n$env:PSModulePath = $PSHOME + '\\Modules'\n"
SHELL = ["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass"]


def ps(text):
    t = time.time()
    done = subprocess.run(SHELL + ["-Command", HEAD + text], capture_output=True, text=True, stdin=subprocess.DEVNULL)
    return done.returncode, (done.stdout + done.stderr).strip(), time.time() - t


def ways(label):
    code, out, took = ps(SCRIPT)
    print("== %s (exit %d, %.1f s)" % (label, code, took))
    print("\n".join("   " + line for line in out.splitlines()), flush=True)


def ask(seconds):
    s = socket.socket()
    s.settimeout(seconds)
    t = time.time()
    try:
        s.connect(("1.1.1.1", 443))
        said = "connected, from " + s.getsockname()[0]
    except OSError as e:
        said = str(e.winerror or e)
    s.close()
    return "%s in %.1f s" % (said, time.time() - t)


ways("the machine as it is")
helper = subprocess.Popen(SHELL + ["-File", "scripts/desktop-checks/windows-adapter-without-network.ps1", sys.argv[1], "WatchDown"],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
while True:
    line = helper.stdout.readline()
    if not line:
        raise SystemExit("the helper ended: %s" % helper.wait())
    print("   helper:", line.strip(), flush=True)
    if line.strip() == "ready":
        break
ways("an adapter that is not connected")
print("== a longer route by the adapter that is not connected")
print(ps("New-NetRoute -DestinationPrefix '203.0.113.0/24' -InterfaceAlias 'WatchDown' -NextHop 192.168.77.1 -PolicyStore ActiveStore | Out-Null; "
         "Find-NetRoute -RemoteIPAddress 203.0.113.5 | ForEach-Object { [string]$_.InterfaceIndex + ' ' + $_.InterfaceAlias }; "
         "(Get-NetRoute -DestinationPrefix '203.0.113.0/24').State")[1])
helper.stdin.write("\n")
helper.stdin.close()
print("   helper ended with", helper.wait(30), helper.stdout.read().strip())
ways("after it is gone")
print("== a machine with no default route")
whole, SCRIPT = SCRIPT, SCRIPT.replace("0.0.0.0/0", "203.0.113.0/24")
ways("no such route")
SCRIPT = whole.replace("Get-NetRoute", "Get-NetNothing")
ways("a question that fails")
SCRIPT = whole
raise SystemExit(0)
code, other, _ = ps("(Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.InterfaceAlias -like 'vEthernet*' } | Select-Object -First 1 | ForEach-Object { $_.InterfaceAlias + '|' + $_.IPAddress })")
alias, address = other.split("|")
dead = address.rsplit(".", 1)[0] + ".77"
print("== a gateway that does not answer: %s on %s" % (dead, alias))
_, was, _ = ps("(Get-NetIPInterface -InterfaceAlias '%s' -AddressFamily IPv4).InterfaceMetric" % alias)
print(ps("New-NetRoute -DestinationPrefix '0.0.0.0/0' -InterfaceAlias '%s' -NextHop %s -RouteMetric 0 -PolicyStore ActiveStore | Out-Null; "
         "Set-NetIPInterface -InterfaceAlias '%s' -AddressFamily IPv4 -InterfaceMetric 1" % (alias, dead, alias))[1])
start = time.time()
while time.time() - start < 100:
    ways("%.0f s with it" % (time.time() - start))
    print("   a free connect:", ask(12), flush=True)
print(ps("Remove-NetRoute -DestinationPrefix '0.0.0.0/0' -InterfaceAlias '%s' -Confirm:$false; "
         "Set-NetIPInterface -InterfaceAlias '%s' -AddressFamily IPv4 -InterfaceMetric %s" % (alias, alias, was))[1])
ways("the machine as it was")
