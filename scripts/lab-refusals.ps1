$ErrorActionPreference = 'Continue'
$route = Get-NetRoute -DestinationPrefix '0.0.0.0/0' | Sort-Object { $_.RouteMetric + (Get-NetIPInterface -InterfaceIndex $_.InterfaceIndex -AddressFamily IPv4).InterfaceMetric } | Select-Object -First 1
$main = $route.InterfaceIndex
$me = (Get-NetIPAddress -InterfaceIndex $main -AddressFamily IPv4 | Select-Object -First 1).IPAddress
Write-Host "main $main ($($route.InterfaceAlias)) at $me by $($route.NextHop)"
Write-Host '== a filter at each outbound layer'
python scripts/lab-refusals.py filters $main $me
Write-Host '== a router that says so'
Set-NetFirewallProfile -All -Enabled False
python scripts/lab-refusals.py icmp $main $me
Set-NetFirewallProfile -All -Enabled True
$other = Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.InterfaceIndex -ne $main -and $_.InterfaceAlias -like 'vEthernet*' } | Select-Object -First 1
if ($other) {
  $dead = ($other.IPAddress -replace '\.\d+$', '.77')
  Write-Host "== a neighbour and a gateway that do not answer, on $($other.InterfaceAlias) ($($other.IPAddress), asking $dead)"
  New-NetRoute -DestinationPrefix 9.9.9.9/32 -InterfaceIndex $other.InterfaceIndex -NextHop $dead -PolicyStore ActiveStore | Out-Null
  python scripts/lab-refusals.py neighbour $main $me $other.InterfaceIndex $dead
  Get-NetNeighbor -InterfaceIndex $other.InterfaceIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue | Format-Table IPAddress, State | Out-String | Write-Host
}
exit 0
