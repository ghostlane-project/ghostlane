# What connect() says on Windows when the socket is bound to an interface (IP_UNICAST_IF) and the address is not one that interface reaches.
$ErrorActionPreference = 'Continue'
Get-NetIPInterface -ConnectionState Connected | Sort-Object ifIndex | Format-Table ifIndex, InterfaceAlias, AddressFamily, InterfaceMetric -AutoSize | Out-String | Write-Host
$route = Get-NetRoute -DestinationPrefix '0.0.0.0/0' | Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1
$index = [int]$route.ifIndex
$own = (Get-NetIPAddress -InterfaceIndex $index -AddressFamily IPv4)[0].IPAddress
$loop = [int](Get-NetIPInterface -AddressFamily IPv4 | Where-Object InterfaceAlias -like 'Loopback*').ifIndex
Write-Host "the way out: $index ($($route.InterfaceAlias)), its address $own; loopback: $loop"
$l4 = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Any, 0); $l4.Start(); $p4 = $l4.LocalEndpoint.Port
$l6 = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::IPv6Any, 0); $l6.Start(); $p6 = $l6.LocalEndpoint.Port
function Try-Connect([string]$what, [int]$bound, [string]$address, [int]$port) {
  $ip = [System.Net.IPAddress]::Parse($address)
  $s = [System.Net.Sockets.Socket]::new($ip.AddressFamily, 'Stream', 'Tcp')
  try {
    if ($bound -gt 0) {
      if ($ip.AddressFamily -eq 'InterNetwork') { $s.SetRawSocketOption(0, 31, [BitConverter]::GetBytes([System.Net.IPAddress]::HostToNetworkOrder($bound))) }
      else { $s.SetRawSocketOption(41, 31, [BitConverter]::GetBytes($bound)) }
    }
    $r = $s.BeginConnect([System.Net.IPEndPoint]::new($ip, $port), $null, $null)
    if (-not $r.AsyncWaitHandle.WaitOne(4000)) { $said = 'nothing in 4 s' }
    else { $s.EndConnect($r); $said = "connected from $($s.LocalEndPoint)" }
  } catch { $e = $_.Exception; while ($e.InnerException) { $e = $e.InnerException }; $said = "$($e.ErrorCode) $($e.Message)" }
  $s.Dispose()
  '{0,-58} {1}' -f $what, $said | Write-Host
}
foreach ($b in 0, $index, $loop) {
  $w = if ($b -eq 0) { 'unbound' } elseif ($b -eq $index) { 'bound to the way out' } else { 'bound to loopback' }
  Try-Connect "$w -> 127.0.0.1" $b '127.0.0.1' $p4
  Try-Connect "$w -> 0.0.0.0" $b '0.0.0.0' $p4
  Try-Connect "$w -> its own address $own" $b $own $p4
  Try-Connect "$w -> 1.1.1.1:443" $b '1.1.1.1' 443
  Try-Connect "$w -> [::1]" $b '::1' $p6
  Try-Connect "$w -> [2606:4700:4700::1111]:443" $b '2606:4700:4700::1111' 443
}
foreach ($i in (Get-NetIPInterface -AddressFamily IPv4 | Where-Object { $_.ifIndex -notin $index, $loop })) { Try-Connect "bound to $($i.ifIndex) ($($i.InterfaceAlias), $($i.ConnectionState)) -> 1.1.1.1:443" ([int]$i.ifIndex) '1.1.1.1' 443 }
Try-Connect 'bound to an index nobody has -> 1.1.1.1:443' 9999 '1.1.1.1' 443
exit 0
