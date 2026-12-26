# What connect() says on Windows when the socket is held to an interface (IP_UNICAST_IF) or to an address of it (bind),
# without and with a program on the computer that takes connections over to itself.
param([string]$Title = 'plain')
$ErrorActionPreference = 'Continue'
Write-Host "==== $Title, asked by $((Get-Process -Id $PID).Path)"
$route = Get-NetRoute -DestinationPrefix '0.0.0.0/0' | Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1
$index = [int]$route.ifIndex
$own = @(Get-NetIPAddress -InterfaceIndex $index -AddressFamily IPv4)[0].IPAddress
Write-Host "the way out: $index ($($route.InterfaceAlias)), its address $own"
$l4 = New-Object System.Net.Sockets.TcpListener ([System.Net.IPAddress]::Any), 0; $l4.Start(); $p4 = $l4.LocalEndpoint.Port
function Ask([string]$how, [string]$address, [int]$port, [string]$kind = 'Tcp') {
  $ip = [System.Net.IPAddress]::Parse($address)
  $type = if ($kind -eq 'Tcp') { 'Stream' } else { 'Dgram' }
  $s = New-Object System.Net.Sockets.Socket $ip.AddressFamily, $type, $kind
  $clock = [System.Diagnostics.Stopwatch]::StartNew()
  try {
    if ($how -like '*card*') { $s.SetSocketOption([System.Net.Sockets.SocketOptionLevel]::IP, [System.Net.Sockets.SocketOptionName]31, [System.Net.IPAddress]::HostToNetworkOrder($index)) }
    if ($how -like '*address*') { $s.Bind((New-Object System.Net.IPEndPoint ([System.Net.IPAddress]::Parse($own)), 0)) }
    $r = $s.BeginConnect((New-Object System.Net.IPEndPoint $ip, $port), $null, $null)
    if (-not $r.AsyncWaitHandle.WaitOne(5000)) { $said = 'nothing in 5 s' }
    else { $s.EndConnect($r); $said = "connected, from $($s.LocalEndPoint) to $($s.RemoteEndPoint)" }
  } catch { $e = $_.Exception; while ($e.InnerException) { $e = $e.InnerException }; $said = "$($e.ErrorCode) $($e.Message)" }
  $s.Dispose()
  '{0,-4} {1,-24} -> {2,-20} {3} ({4} ms)' -f $kind, $how, "${address}:$port", $said, $clock.ElapsedMilliseconds | Write-Host
}
foreach ($how in 'free', 'held to the card', 'held to its address') {
  Ask $how '127.0.0.1' $p4
  Ask $how '1.1.1.1' 443
  Ask $how '1.1.1.1' 80
  Ask $how '1.1.1.1' 443 'Udp'
  Ask $how '1.1.1.1' 9 'Udp'
  Ask $how '127.0.0.1' 9 'Udp'
  Ask $how '0.0.0.0' 9 'Udp'
}
exit 0
