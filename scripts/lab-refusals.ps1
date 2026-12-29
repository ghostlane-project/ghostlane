# Two adapters with one metric: which of them does Windows take, address by address?
$ErrorActionPreference = 'Stop'
$zip = Join-Path $env:RUNNER_TEMP 'wintun.zip'
Invoke-WebRequest -Uri 'https://www.wintun.net/builds/wintun-0.14.1.zip' -OutFile $zip
if ((Get-FileHash $zip -Algorithm SHA256).Hash -ne '07c256185d6ee3652e09fa55c0b673e2624b565e02c4b9091c79ca7d2f24ef51') { throw 'another Wintun' }
Expand-Archive $zip -DestinationPath $env:RUNNER_TEMP
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class Wintun {
    [DllImport("kernel32", CharSet = CharSet.Unicode, SetLastError = true)] public static extern IntPtr LoadLibrary(string path);
    [DllImport("wintun.dll", CharSet = CharSet.Unicode, SetLastError = true)] public static extern IntPtr WintunCreateAdapter(string name, string type, IntPtr id);
    [DllImport("wintun.dll", SetLastError = true)] public static extern IntPtr WintunStartSession(IntPtr adapter, uint capacity);
    [DllImport("wintun.dll")] public static extern void WintunEndSession(IntPtr session);
    [DllImport("wintun.dll")] public static extern void WintunCloseAdapter(IntPtr adapter);
}
'@
if ([Wintun]::LoadLibrary((Join-Path $env:RUNNER_TEMP 'wintun\bin\amd64\wintun.dll')) -eq [IntPtr]::Zero) { throw 'no dll' }
$main = Get-NetRoute -DestinationPrefix '0.0.0.0/0' | Select-Object -First 1
$metric = $main.RouteMetric + (Get-NetIPInterface -InterfaceIndex $main.InterfaceIndex -AddressFamily IPv4).InterfaceMetric
Write-Host "main $($main.InterfaceAlias), metric $metric"
$addresses = @('1.1.1.1', '192.0.2.1', '8.8.8.8', '9.9.9.9') + (1..28 | ForEach-Object { "192.0.2.$($_ * 7)" }) + (1..28 | ForEach-Object { "$($_ * 7).44.55.66" })
function Taken($a) {
    try { (Find-NetRoute -RemoteIPAddress $a -ErrorAction Stop | Select-Object -Last 1).InterfaceAlias }
    catch { "refused ($($_.FullyQualifiedErrorId))" }
}
foreach ($round in 1..3) {
    $adapter = [Wintun]::WintunCreateAdapter('LabAlt', 'Lab', [IntPtr]::Zero)
    if ($adapter -eq [IntPtr]::Zero) { throw 'no adapter' }
    $session = [Wintun]::WintunStartSession($adapter, 0x400000)
    try {
        New-NetIPAddress -InterfaceAlias LabAlt -IPAddress 198.19.0.1 -PrefixLength 30 | Out-Null
        Set-NetIPInterface -InterfaceAlias LabAlt -AddressFamily IPv4 -AutomaticMetric Disabled -InterfaceMetric ($metric - 1)
        New-NetRoute -DestinationPrefix '0.0.0.0/0' -InterfaceAlias LabAlt -NextHop '0.0.0.0' -RouteMetric 1 -PolicyStore ActiveStore | Out-Null
        Start-Sleep 3
        $first = [ordered]@{}; foreach ($a in $addresses) { $first[$a] = Taken $a }
        $first.GetEnumerator() | Group-Object Value | ForEach-Object { Write-Host "round $round`: $($_.Count) addresses by $($_.Name)" }
        $first.GetEnumerator() | Where-Object { "$($_.Value)" -like 'refused*' } | Select-Object -First 5 | ForEach-Object { Write-Host "   $($_.Key): $($_.Value)" }
        Write-Host "   1.1.1.1 by $($first['1.1.1.1']); 192.0.2.1 by $($first['192.0.2.1']); 8.8.8.8 by $($first['8.8.8.8']); 9.9.9.9 by $($first['9.9.9.9'])"
        $changed = 0
        foreach ($again in 1..6) {
            Start-Sleep 4
            foreach ($a in '1.1.1.1', '192.0.2.1', '192.0.2.14', '192.0.2.21') { if ((Taken $a) -ne $first[$a]) { $changed++; Write-Host "   $a now by $(Taken $a)" } }
        }
        Write-Host "   asked again six times over half a minute: $changed answers changed"
    } finally {
        [Wintun]::WintunEndSession($session); [Wintun]::WintunCloseAdapter($adapter); Start-Sleep 2
    }
}
