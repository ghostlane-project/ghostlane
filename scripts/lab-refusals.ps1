$ErrorActionPreference = 'Continue'
function Ask($index, $how, $address, $port = 443) { python scripts/lab-refusals.py $index $how $address $port }
Get-NetIPInterface -AddressFamily IPv4 | Format-Table InterfaceIndex, InterfaceAlias, InterfaceMetric, ConnectionState | Out-String | Write-Host
$route = Get-NetRoute -DestinationPrefix '0.0.0.0/0' | Sort-Object { $_.RouteMetric + (Get-NetIPInterface -InterfaceIndex $_.InterfaceIndex -AddressFamily IPv4).InterfaceMetric } | Select-Object -First 1
$main = $route.InterfaceIndex
$me = (Get-NetIPAddress -InterfaceIndex $main -AddressFamily IPv4 | Select-Object -First 1)
$dead = ($me.IPAddress -replace '\.\d+$', '.253')
Write-Host "main $main gateway $($route.NextHop) dead $dead"
Write-Host '== as it is'; Ask $main bound 1.1.1.1
$other = Get-NetIPInterface -AddressFamily IPv4 | Where-Object { $_.InterfaceIndex -ne $main -and $_.InterfaceAlias -notlike 'Loopback*' } | Select-Object -First 1
if ($other) { Write-Host "== an adapter with no gateway ($($other.InterfaceAlias))"; Ask $other.InterfaceIndex bound 1.1.1.1 }
Write-Host '== a /32 on the link, no gateway'
New-NetRoute -DestinationPrefix 9.9.9.9/32 -InterfaceIndex $main -NextHop 0.0.0.0 -PolicyStore ActiveStore | Out-Null
Ask $main bound 9.9.9.9; Ask $main free 9.9.9.9
Write-Host '== a /32 by a gateway that is not there'
New-NetRoute -DestinationPrefix 8.8.4.4/32 -InterfaceIndex $main -NextHop $dead -PolicyStore ActiveStore | Out-Null
Ask $main bound 8.8.4.4; Ask $main free 8.8.4.4
Write-Host '== refused by the firewall'
New-NetFirewallRule -DisplayName lab -Direction Outbound -Action Block -RemoteAddress 1.0.0.1 | Out-Null
Ask $main bound 1.0.0.1
Write-Host '== addresses that are nobody''s: a made-up range, the link itself, documentation'
Ask $main bound 198.18.0.5; Ask $main bound 192.0.2.1; Ask $main bound $dead
if ($other) {
  Write-Host '== both halves of the internet on the other adapter'
  New-NetRoute -DestinationPrefix 0.0.0.0/1 -InterfaceIndex $other.InterfaceIndex -NextHop 0.0.0.0 -PolicyStore ActiveStore | Out-Null
  Ask $main bound 1.1.1.1; Ask $main free 1.1.1.1
}
exit 0
