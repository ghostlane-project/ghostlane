# What a click on ghostlane://add/<list URL> does on a real Windows, with the
# package a release published: its portable zip, unpacked, which holds the
# launcher and the files the installers carry.
#
# Held to:
#   - the app, started once, writes its own registration of ghostlane:// and
#     proofkit:// under HKEY_CURRENT_USER, naming the program it runs from,
#     and Windows' own lookup of the scheme answers with that command;
#   - a click while the app runs (the shell opens the link, as a browser's
#     "Open" does) starts no second app: the running one asks for the list
#     and keeps it;
#   - a click with no app running starts the app, and it adds the list;
#   - from release 1.0.537 on, the app puts a link to the person before it
#     fetches anything: for 15 s after a click the list is not asked for, then
#     the question is answered in the real window (Tab to Add, then Enter, as
#     a person at the keyboard does; from 1.0.553 on Tab comes to Cancel first
#     and to Add second), and only then is the list asked for and
#     kept. A release before it has no question: it asks within those 15 s and
#     is let through. Screenshots before and after each answer go to
#     LINK_CLICK_WORK\shots.
#
# The list is one line, served on 127.0.0.1 by list-server.py: the click's
# requests never leave the machine.
#
# It deletes the app's data and its registration, before and after, so it runs
# only on a throwaway machine: GitHub's runner, or LINK_CLICK_THROWAWAY=1.
#   pwsh -NoProfile -File scripts/link-click/windows.ps1
# with LINK_CLICK_PACKAGE (the zip) and LINK_CLICK_WORK (a directory of its own).
$ErrorActionPreference = 'Stop'

$summary = $env:GITHUB_STEP_SUMMARY
function Say([string]$m) { Write-Host "link-click: $m" }
function Note([string]$m) {
    Say $m
    if ($summary) { Add-Content -Path $summary -Value "- $m" }
}
function Need([string]$name) {
    $v = [Environment]::GetEnvironmentVariable($name)
    if ([string]::IsNullOrWhiteSpace($v)) { throw "$name is not set" }
    return $v
}

if ($env:GITHUB_ACTIONS -ne 'true' -and $env:LINK_CLICK_THROWAWAY -ne '1') {
    throw 'this check deletes the app''s data and its link registration: run it on a throwaway machine (LINK_CLICK_THROWAWAY=1)'
}
$zip = Need 'LINK_CLICK_PACKAGE'
$work = Need 'LINK_CLICK_WORK'
New-Item -ItemType Directory -Force $work | Out-Null
$work = (Resolve-Path $work).Path

$schemes = 'ghostlane', 'proofkit'
$data = Join-Path $env:APPDATA 'Olcbox'
$bundle = Join-Path $data 'locations_v4.json'
$portFile = Join-Path $work 'port.txt'
$requests = Join-Path $work 'requests.log'
$shots = Join-Path $work 'shots'
New-Item -ItemType Directory -Force $shots | Out-Null

# The package, unpacked; the launcher is the Ghostlane.exe nearest its top.
$appDir = Join-Path $work 'app'
Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $appDir
Expand-Archive -Path $zip -DestinationPath $appDir
$launcher = Get-ChildItem $appDir -Recurse -Filter 'Ghostlane.exe' | Sort-Object { $_.FullName.Length } | Select-Object -First 1
if (-not $launcher) { throw "the zip holds no Ghostlane.exe" }
$exe = $launcher.FullName
Say "the launcher is $exe"

# Windows' own answer to "what opens this scheme": what a click runs.
Add-Type -Namespace LinkClick -Name Shell -MemberDefinition @'
[DllImport("shlwapi.dll", CharSet = CharSet.Unicode)]
public static extern int AssocQueryStringW(int flags, int str, string assoc, string extra, System.Text.StringBuilder result, ref int size);
'@
function ShellCommand([string]$scheme) {
    $size = 2048
    $text = New-Object System.Text.StringBuilder $size
    # ASSOCSTR_COMMAND = 1
    $hr = [LinkClick.Shell]::AssocQueryStringW(0, 1, $scheme, 'open', $text, [ref]$size)
    if ($hr -eq 0) { return $text.ToString() }
    return $null
}
function RegistryCommand([string]$scheme) {
    $key = Get-Item -ErrorAction SilentlyContinue "HKCU:\Software\Classes\$scheme\shell\open\command"
    if ($key) { return $key.GetValue('') }
    return $null
}
function Ours { @(Get-CimInstance Win32_Process -Filter "Name='Ghostlane.exe'" | Where-Object { $_.ExecutablePath -ieq $exe }) }
function WaitFor([string]$what, [int]$seconds, [scriptblock]$test) {
    $end = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $end) {
        if (& $test) { return }
        Start-Sleep -Milliseconds 500
    }
    throw "waited $seconds s for $what"
}
function StopOurs {
    foreach ($p in Ours) { Stop-Process -Id $p.ProcessId -Force -ErrorAction SilentlyContinue }
    WaitFor 'the app to end' 30 { (Ours).Count -eq 0 }
}
function Clean {
    StopOurs
    foreach ($s in $schemes) { Remove-Item -Recurse -Force -ErrorAction SilentlyContinue "HKCU:\Software\Classes\$s" }
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $data
}
function Asked([string]$path) {
    (Test-Path $requests) -and [bool](Select-String -Path $requests -SimpleMatch -Pattern "$path`t" -Quiet)
}
function Kept([string]$address) {
    (Test-Path $bundle) -and (Get-Content -Raw $bundle).Contains($address)
}
function Tail([string]$path, [int]$lines = 60) {
    if (Test-Path $path) {
        Write-Host "--- $path"
        Get-Content -Tail $lines $path
    }
}
function Report {
    Write-Host '--- what the machine holds'
    foreach ($s in $schemes) {
        Write-Host "registry, ${s}: $(RegistryCommand $s)"
        Write-Host "Windows' lookup, ${s}: $(ShellCommand $s)"
    }
    foreach ($p in Ours) { Write-Host "process $($p.ProcessId): $($p.CommandLine)" }
    if (Test-Path $data) { Get-ChildItem -Recurse $data | Select-Object FullName, Length | Format-Table -AutoSize | Out-String -Width 300 | Write-Host }
    else { Write-Host "$data is not there" }
    Tail $requests
    Get-ChildItem $work -Filter '*.out' | ForEach-Object { Tail $_.FullName }
    Get-ChildItem $work -Filter '*.err' | ForEach-Object { Tail $_.FullName }
    if (Test-Path $data) { Get-ChildItem -Recurse $data -Filter '*.log' | ForEach-Object { Tail $_.FullName } }
}

# From 1.0.537 a link from outside is put to the person first.
$tag = $env:LINK_CLICK_TAG
$mustAsk = $false
# The buttons stand in the order Cancel, Add since 1.0.553; before it Add was first.
$tabs = 1
if ($tag -match '^v(\d+\.\d+\.\d+)$') {
    $release = [version]$Matches[1]
    $mustAsk = $release -ge [version]'1.0.537'
    if ($release -ge [version]'1.0.553') { $tabs = 2 }
}
Say "release ${tag}: the question is $(if ($mustAsk) { 'required' } else { 'not required' })"
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
Add-Type -Namespace LinkClick -Name Win -MemberDefinition @'
[DllImport("user32.dll")] public static extern bool SetForegroundWindow(System.IntPtr h);
[DllImport("user32.dll")] public static extern bool ShowWindow(System.IntPtr h, int cmd);
'@
function Shot([string]$name) {
    try {
        $b = [System.Windows.Forms.SystemInformation]::VirtualScreen
        $bmp = New-Object System.Drawing.Bitmap $b.Width, $b.Height
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        $g.CopyFromScreen($b.Left, $b.Top, 0, 0, $bmp.Size)
        $bmp.Save((Join-Path $shots "$name.png"), [System.Drawing.Imaging.ImageFormat]::Png)
        $g.Dispose(); $bmp.Dispose()
    } catch { Say "no screenshot ${name}: $($_.Exception.Message)" }
}
# The window of the app: the one of its processes that has a main window.
function AppWindow {
    foreach ($p in Ours) {
        $h = (Get-Process -Id $p.ProcessId -ErrorAction SilentlyContinue).MainWindowHandle
        if ($h -and $h -ne [IntPtr]::Zero) { return $h }
    }
    return $null
}
function Press([string]$keys) {
    $h = AppWindow
    if ($h) { [void][LinkClick.Win]::ShowWindow($h, 9); [void][LinkClick.Win]::SetForegroundWindow($h) }
    Start-Sleep -Milliseconds 500
    [System.Windows.Forms.SendKeys]::SendWait($keys)
}
# After a click: the list is not asked for before the answer; then the
# question is answered as a person does, with the keyboard (Tab to Add, then
# Enter); then the list is asked for. $label names the click for the
# screenshots. Returns $true when the question was shown and answered.
function Answer([string]$label, [string]$path) {
    # The 15 s count from the app's window, so a slow start is not a quiet app.
    WaitFor "the app's window" 180 { [bool](AppWindow) }
    $end = (Get-Date).AddSeconds(15)
    while ((Get-Date) -lt $end) {
        if (Asked $path) {
            if ($mustAsk) { throw "$path was asked for within 15 s of the click, before anyone answered: $tag must ask first" }
            Note "$tag asks for the list at once: it has no question (a release before 1.0.537)"
            return $false
        }
        Start-Sleep -Milliseconds 500
    }
    Shot "$label-1-question"
    Note "${label}: nothing was fetched for 15 s after the click"
    # Tab moves the focus to Add, Enter presses it. Nothing else is tried: a
    # Cancel would drop the link and leave nothing to prove.
    for ($i = 0; $i -lt $tabs; $i++) { Press '{TAB}'; Start-Sleep -Seconds 1 }
    Shot "$label-2-focused"
    Press '{ENTER}'
    Start-Sleep -Seconds 1
    Shot "$label-3-answered"
    return $true
}

$python = Get-Command python -ErrorAction SilentlyContinue
if (-not $python) { $python = Get-Command python3 -ErrorAction SilentlyContinue }
if (-not $python) { throw 'no python to serve the list with' }

$server = $null
$passed = $false
Clean
try {
    Remove-Item -Force -ErrorAction SilentlyContinue $portFile, $requests
    $serverArgs = @('-I', "`"$(Join-Path $PSScriptRoot 'list-server.py')`"", "`"$portFile`"", "`"$requests`"")
    $server = Start-Process -FilePath $python.Source -ArgumentList $serverArgs -PassThru -NoNewWindow `
        -RedirectStandardOutput (Join-Path $work 'server.out') -RedirectStandardError (Join-Path $work 'server.err')
    WaitFor 'the list server to name its port' 30 { Test-Path $portFile }
    $port = [int](Get-Content -Raw $portFile)
    $base = "http://127.0.0.1:$port"
    Say "the list is at $base"

    # 1. The app registers itself.
    $first = Start-Process -FilePath $exe -PassThru `
        -RedirectStandardOutput (Join-Path $work 'app-1.out') -RedirectStandardError (Join-Path $work 'app-1.err')
    $want = "`"$exe`" `"%1`""
    WaitFor "the app to register both schemes as $want" 180 {
        if ($first.HasExited) { throw "the app ended (exit $($first.ExitCode)) before it registered" }
        -not ($schemes | Where-Object { (RegistryCommand $_) -ine $want })
    }
    foreach ($s in $schemes) {
        $key = Get-Item "HKCU:\Software\Classes\$s"
        if ($key.GetValue('') -ne 'URL:Ghostlane') { throw "$s is not described as a URL scheme: '$($key.GetValue(''))'" }
        if ($key.GetValueNames() -notcontains 'URL Protocol') { throw "$s has no 'URL Protocol' value, so Windows does not treat it as a link" }
        $shell = ShellCommand $s
        if ($shell -ine $want) { throw "Windows' lookup of ${s}:// answers '$shell', not $want" }
    }
    WaitFor 'the running app to hold its lock' 60 { Test-Path (Join-Path $data 'instance.lock') }
    # One app is more than one process here: the launcher starts itself again
    # to run the JVM and waits for it. So an app is counted as what one start
    # left running, not as one.
    $running = (Ours).Count
    if ($running -lt 1) { throw 'no process of the app is found by its program' }
    Say "one running app is $running process(es) of the launcher"
    Note "the app registered ghostlane:// and proofkit:// for its own program, and Windows' lookup answers with it"

    # 2. A click while it runs.
    $link = "ghostlane://add/$base/first"
    Start-Process $link
    $question = Answer 'click-1' '/first'
    WaitFor 'the app to ask for the list of the click' 90 { Asked '/first' }
    WaitFor 'the list to be kept' 60 { Kept "$base/first" }
    Shot 'click-1-4-kept'
    if ($question) { Note 'click 1: the app showed its question, nothing was fetched until Add, then the list was asked for' }
    WaitFor "the click's own process to end" 60 { (Ours).Count -eq $running }
    if ($first.HasExited) { throw 'the app that was running is gone after the click' }
    Note 'a click while the app runs: the running app asked for the list and kept it; no second app stayed'

    # 3. A click with no app running, by the older scheme.
    StopOurs
    $link = "proofkit://add/$base/second"
    Start-Process $link
    $question = Answer 'click-2' '/second'
    WaitFor 'an app started by the click to ask for the list' 180 { Asked '/second' }
    WaitFor 'the list to be kept' 60 { Kept "$base/second" }
    Shot 'click-2-4-kept'
    if ($question) { Note 'click 2: the app showed its question, nothing was fetched until Add, then the list was asked for' }
    $now = Ours
    if ($now.Count -ne $running) { throw "$($now.Count) processes of the app run after a click with none running, where one app is $running" }
    if (-not ($now | Where-Object { $_.CommandLine -and $_.CommandLine.Contains($link) })) {
        throw "the app the click started was not handed the link: $(($now | ForEach-Object { $_.CommandLine }) -join ' | ')"
    }
    Note 'a click with no app running: Windows started the app with the link, and it asked for the list and kept it'

    $lines = @(Get-Content $requests)
    Note "the app called itself: $(($lines[0] -split "`t")[1])"
    foreach ($path in '/first', '/second') {
        $times = @($lines | Where-Object { $_.StartsWith("$path`t") } | ForEach-Object { [double](($_ -split "`t")[2]) })
        $spread = if ($times.Count -gt 1) { ", $([math]::Round($times[-1] - $times[0], 1)) s from the first to the last" } else { '' }
        Note "$path was asked for $($times.Count) time(s)$spread"
    }
    $passed = $true
} catch {
    Write-Host "link-click: FAILED: $($_.Exception.Message)"
    if ($summary) { Add-Content -Path $summary -Value "- **failed**: $($_.Exception.Message)" }
    Report
} finally {
    try { Clean } catch { Write-Host "link-click: cleaning up: $($_.Exception.Message)" }
    if ($server -and -not $server.HasExited) { Stop-Process -Id $server.Id -Force -ErrorAction SilentlyContinue }
}
if (-not $passed) { exit 1 }
Say 'passed'
