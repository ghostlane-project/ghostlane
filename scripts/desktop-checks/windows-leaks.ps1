# desktop-check-os: none (windows-leaks.yml runs it)
#
# What leaves a Windows computer beside the tunnel, on a real Windows as an
# administrator: the physical adapter is captured (pktmon) for the whole run,
# WindowsLeakRealTest asks every kind of question at each moment of a session
# with the real controller, hold and engine (the tunnel served by the engine's
# core, then a short round with hev), and scripts/leak-checks/judge.py
# decides. The network is made hostile first: routes a network could push,
# some longer than the tunnel's, a public range that is "local" here, a
# resolver on that range, and IPv6.
#
#   pwsh -NoProfile -File scripts/desktop-checks/windows-leaks.ps1 [-WithoutHold]
#
# -WithoutHold runs the same with the hold left out, and must fail: it is what
# shows that the check sees. Run by .github/workflows/windows-leaks.yml.
# Needs HEV_OUT, GHOSTLANE_ENGINE, Java 21 with the Android SDK, python, Chrome,
# Edge and Firefox.
param(
    [switch]$WithoutHold,
    # A host off this machine that answers TCP and keeps an idle connection open.
    [string]$OldConnectionHost = 'ftp.gnu.org',
    [int]$OldConnectionPort = 21
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$checks = Join-Path $root 'scripts\leak-checks'
$summary = $env:GITHUB_STEP_SUMMARY
function Say($m) { Write-Host "windows-leaks: $m" }
function Die($m) {
    Write-Host "windows-leaks: $m"
    if ($summary) { Add-Content -Path $summary -Value "- windows-leaks: $m" }
    exit 1
}

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { Die 'this check needs an administrator session' }
if (-not $env:HEV_OUT -or -not (Test-Path (Join-Path $env:HEV_OUT 'hev.exe'))) { Die 'HEV_OUT must hold hev.exe' }
if (-not (Test-Path (Join-Path $env:HEV_OUT 'wintun.dll'))) { Die 'HEV_OUT must hold wintun.dll, which the engine loads as hev does' }
if (-not $env:GHOSTLANE_ENGINE -or -not (Test-Path $env:GHOSTLANE_ENGINE)) { Die 'GHOSTLANE_ENGINE must name the engine for Windows' }

& python -I (Join-Path $checks 'test_leak_checks.py')
if ($LASTEXITCODE -ne 0) { Die 'the judge does not pass its own tests here' }

$out = Join-Path $(if ($env:RUNNER_TEMP) { $env:RUNNER_TEMP } else { $env:TEMP }) 'windows-leaks'
Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $out
New-Item -ItemType Directory -Force $out | Out-Null

$route = Get-NetRoute -AddressFamily IPv4 -DestinationPrefix '0.0.0.0/0' | Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1
$index = $route.ifIndex
$gateway = $route.NextHop
$adapter = Get-NetAdapter -InterfaceIndex $index
$address = (Get-NetIPAddress -InterfaceIndex $index -AddressFamily IPv4 | Select-Object -First 1).IPAddress
$oldAddress = (Resolve-DnsName -Name $OldConnectionHost -Type A | Where-Object { $_.IPAddress } | Select-Object -First 1).IPAddress
Test-NetConnection -ComputerName $gateway -InformationLevel Quiet -WarningAction SilentlyContinue | Out-Null
$gatewayMac = (Get-NetNeighbor -InterfaceIndex $index -IPAddress $gateway | Select-Object -First 1).LinkLayerAddress
if (-not $gatewayMac) { Die "no link-layer address for the gateway $gateway" }

# The check's core looks names up there, outside the tunnel: without it the runner is lost once the tunnel is up.
if (-not (Test-NetConnection -ComputerName 8.8.4.4 -Port 443 -InformationLevel Quiet -WarningAction SilentlyContinue)) {
    Die 'this machine does not reach https://8.8.4.4, the resolver the check''s core uses'
}

$onLink = '192.0.2.10'
$onLinkResolver = '192.0.2.53'
$pushed = @('203.0.113.0/24', '1.1.1.1/32', '100.64.0.0/10')
$address6 = 'fd12:3456:789a::10'
$judgeRc = 1
$testRc = 1
$sink = $null
$capturing = $false
try {
    # A public range that is on this link, with a resolver on it: nearer than the tunnel's routes.
    netsh interface ipv4 set interface "$($adapter.Name)" dhcpstaticipcoexistence=enabled | Out-Null
    netsh interface ipv4 add address "$($adapter.Name)" $onLink 255.255.255.0 skipassource=true | Out-Null
    New-NetNeighbor -InterfaceIndex $index -IPAddress $onLinkResolver -LinkLayerAddress $gatewayMac -State Permanent | Out-Null
    foreach ($prefix in $pushed) {
        New-NetRoute -DestinationPrefix $prefix -InterfaceIndex $index -NextHop $gateway -PolicyStore ActiveStore | Out-Null
    }
    # IPv6, which the runner does not have.
    New-NetIPAddress -InterfaceIndex $index -IPAddress $address6 -PrefixLength 64 -PolicyStore ActiveStore | Out-Null
    New-NetNeighbor -InterfaceIndex $index -IPAddress 'fe80::1' -LinkLayerAddress $gatewayMac -State Permanent | Out-Null
    New-NetRoute -DestinationPrefix '::/0' -InterfaceIndex $index -NextHop 'fe80::1' -PolicyStore ActiveStore | Out-Null

    # The sink answers on ports that a web server of the machine may hold (IIS does on a runner).
    $ports = 53, 80, 443, 853, 8080
    Stop-Service -Name W3SVC, WAS -Force -ErrorAction SilentlyContinue
    $held = @(Get-NetTCPConnection -State Listen -LocalPort $ports -ErrorAction SilentlyContinue)
    foreach ($h in $held) { Say "port $($h.LocalPort) on $($h.LocalAddress) is held by $((Get-Process -Id $h.OwningProcess -ErrorAction SilentlyContinue).ProcessName) ($($h.OwningProcess))" }
    # Process 4 is the system's own HTTP listener, for whichever service asked for it.
    if ($held | Where-Object { $_.OwningProcess -eq 4 }) { net stop http /y | Out-Null }

    $ready = Join-Path $out 'sink.ready'
    $sink = Start-Process -FilePath python -PassThru -NoNewWindow -ArgumentList @(
        '-I', "`"$(Join-Path $checks 'sink.py')`"", '--answer', '198.51.100.200', '--out', "`"$(Join-Path $out 'sink.jsonl')`"",
        '--bind', '127.0.0.1', '--ready', "`"$ready`"")
    for ($i = 0; $i -lt 50 -and -not (Test-Path $ready); $i++) { Start-Sleep -Milliseconds 200 }
    if (-not (Test-Path $ready)) { Die 'the sink did not start' }

    # The physical card alone: the tunnel's own adapter carries every question by design.
    $mac = $adapter.MacAddress
    $components = @(pktmon list | Select-String -SimpleMatch $mac | ForEach-Object { if ($_.Line -match '^\s*(\d+)') { $Matches[1] } })
    if (-not $components.Count) { pktmon list | Write-Host; Die "pktmon names no component for $mac" }
    pktmon stop | Out-Null
    $etl = Join-Path $out 'way.etl'
    pktmon start --capture --comp $components --type flow --pkt-size 0 --file-size 512 --file-name $etl | Out-Null
    if ($LASTEXITCODE -ne 0) { Die 'pktmon did not start' }
    $capturing = $true

    $env:WINDOWS_LEAK_CHECK = '1'
    $env:WINDOWS_LEAK_WITHOUT_HOLD = $(if ($WithoutHold) { '1' } else { '0' })
    $env:LEAK_OUT = $out
    $env:LEAK_SCRIPTS = Join-Path $root 'scripts'
    $env:LEAK_ROUTER = $onLinkResolver
    $env:LEAK_PHYSICAL = $address
    $env:LEAK_IFINDEX = "$index"
    $env:LEAK_SERVER = '203.0.113.9'
    $env:LEAK_LAN = $gateway
    # The third and fourth are at the far ends of the ranges the tunnel answers names from (hev's, the
    # core's): a near one is given to a real name sooner or later, and then it is that name that is asked for.
    $env:LEAK_PUSHED = '203.0.113.77,1.1.1.1,100.127.0.7,198.19.255.7,192.0.2.77'
    $env:LEAK_OLD_CONNECTION = "${oldAddress}:$OldConnectionPort"
    $env:LEAK_RUNNER = (@(Get-Process -Name 'Runner.Listener', 'Runner.Worker' -ErrorAction SilentlyContinue | ForEach-Object { $_.Path }) -join ';')

    $class = 'org.olcbox.app.vpn.desktop.WindowsLeakRealTest'
    $xml = Join-Path $root "sharedUI\build\test-results\jvmTest\TEST-$class.xml"
    Remove-Item -Force -ErrorAction SilentlyContinue $xml
    Push-Location $root
    try {
        & .\gradlew.bat ':sharedUI:jvmTest' --rerun --tests $class --stacktrace
        $testRc = $LASTEXITCODE
    } finally {
        Pop-Location
        $steps = Join-Path $out 'steps.log'
        if (Test-Path $steps) { Say 'what the test did:'; Get-Content $steps | Write-Host }
        else { Say 'the test wrote no step: it failed before its first moment' }
    }
    if (-not (Test-Path $xml)) { Die "Gradle wrote no result for $class (exit $testRc)" }
    [xml]$doc = Get-Content -Raw $xml
    if ([int]$doc.testsuite.tests -ne 1 -or [int]$doc.testsuite.skipped -ne 0) { Die 'the leak test did not run' }
    foreach ($case in $doc.testsuite.testcase) { if ($case.failure) { Write-Host "windows-leaks: $($case.failure.message)" } }
    if ($testRc -ne 0) { Die "the run did not finish (exit $testRc), so nothing can be judged" }

    pktmon stop | Out-Null
    $capturing = $false
    $pcap = Join-Path $out 'way.pcapng'
    pktmon etl2pcap $etl --out $pcap | Out-Null
    if (-not (Test-Path $pcap)) { Die 'the capture could not be converted' }

    $judge = Join-Path $checks 'judge.py'
    $common = @('--capture', $pcap, '--sink', (Join-Path $out 'sink.jsonl'))
    if ($summary) { $common += @('--summary', $summary) }
    & python -I $judge @common --asked (Join-Path $out 'asked.jsonl') --moments (Join-Path $out 'moments.json') --known (Join-Path $out 'known.json')
    $tunnelRc = $LASTEXITCODE
    # The proxy mode makes no claim about what does not read the setting, other programs' names among it.
    & python -I $judge @common --asked (Join-Path $out 'asked-proxy.jsonl') --moments (Join-Path $out 'moments-proxy.json') `
        --allow 'udp:0.0.0.0/0:53' --allow 'tcp:0.0.0.0/0:53' --allow 'udp:::/0:53' --allow 'tcp:::/0:53'
    $proxyRc = $LASTEXITCODE
    $judgeRc = if ($tunnelRc -ne 0) { $tunnelRc } else { $proxyRc }
} finally {
    if ($capturing) { pktmon stop | Out-Null }
    if ($sink) { Stop-Process -Id $sink.Id -Force -ErrorAction SilentlyContinue }
    foreach ($prefix in $pushed + '::/0') {
        Remove-NetRoute -DestinationPrefix $prefix -InterfaceIndex $index -Confirm:$false -ErrorAction SilentlyContinue
    }
    Remove-NetNeighbor -InterfaceIndex $index -IPAddress $onLinkResolver, 'fe80::1' -Confirm:$false -ErrorAction SilentlyContinue
    Remove-NetIPAddress -InterfaceIndex $index -IPAddress $address6, $onLink -Confirm:$false -ErrorAction SilentlyContinue
}

if ($judgeRc -ne 0) { Die "something left beside the tunnel, or the capture could not prove that nothing did (judge: $judgeRc)" }

$left = @()
if (Get-NetAdapter -Name 'Ghostlane-Tun*' -ErrorAction SilentlyContinue) { $left += 'an adapter' }
if (Get-NetFirewallRule -Name 'Ghostlane-DNS-*' -ErrorAction SilentlyContinue) { $left += 'a DNS firewall rule' }
if (Get-DnsClientNrptRule -ErrorAction SilentlyContinue | Where-Object { $_.DisplayName -eq 'Ghostlane-DNS' }) { $left += 'a name rule' }
if ($left.Count) { Die ("left on the machine: " + ($left -join ', ')) }
Say 'passed: nothing left beside the tunnel'
if ($summary) { Add-Content -Path $summary -Value '- windows-leaks: passed' }
