# desktop-check-os: none (WindowsWatchRealTest runs it)
#
# A second adapter that is not connected, as a wireless one off its network: it
# has a fixed address, and its default route comes before every other by its
# metric. Windows keeps such a route in the table and passes it over.
#
# A Wintun adapter says that it is not connected until somebody opens a session
# on it, and nobody does here. It is there until a line comes on stdin, or this
# process ends.
#
#   powershell -File windows-adapter-without-network.ps1 <wintun.dll> <name>
# Needs an administrator. Prints `ready`.
param([string]$Dll, [string]$Name)
$ErrorActionPreference = 'Stop'
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class Wintun {
    [DllImport("kernel32", CharSet = CharSet.Unicode, SetLastError = true)] public static extern IntPtr LoadLibrary(string path);
    [DllImport("wintun.dll", CharSet = CharSet.Unicode, SetLastError = true)] public static extern IntPtr WintunCreateAdapter(string name, string type, IntPtr id);
    [DllImport("wintun.dll")] public static extern void WintunCloseAdapter(IntPtr adapter);
}
'@
if ([Wintun]::LoadLibrary($Dll) -eq [IntPtr]::Zero) { throw "$Dll did not load" }
$adapter = [Wintun]::WintunCreateAdapter($Name, 'Ghostlane checks', [IntPtr]::Zero)
if ($adapter -eq [IntPtr]::Zero) { throw 'Wintun made no adapter' }
try {
    New-NetIPAddress -InterfaceAlias $Name -IPAddress 192.168.77.3 -PrefixLength 24 -DefaultGateway 192.168.77.1 | Out-Null
    Set-NetRoute -InterfaceAlias $Name -DestinationPrefix '0.0.0.0/0' -RouteMetric 0
    Set-NetIPInterface -InterfaceAlias $Name -AddressFamily IPv4 -InterfaceMetric 1
    'ready'
    [Console]::In.ReadLine() | Out-Null
} finally {
    [Wintun]::WintunCloseAdapter($adapter)
}
