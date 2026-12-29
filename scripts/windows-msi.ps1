# Finishes the Windows installers jpackage made, before anybody signs or hashes
# them, and signs them with -Sign. jpackage has no setting for any of this and
# reads no override of its own templates once the app folder is given to it, so
# the finished MSI is edited:
#
#   - a silent run never restarts the computer (REBOOT), and closes the running
#     app also when it answers nobody (MSIRMSHUTDOWN);
#   - a removal takes away what the app made outside its own folder, in two
#     steps: `sweep` as the system, for what is the machine's, and `leave` as the
#     person, for what is theirs. Neither starts a program of the app: at that
#     point one would run with rights its settings were not written with. Neither
#     can hold the removal up: a failure is not fatal, and a hang has a limit;
#   - the app gets a folder of its own, named Ghostlane, also below one a person
#     chose, and outside Program Files that folder is closed as Program Files is:
#     only an administrator writes there. The app runs programs from it as the
#     administrator, and most other folders are open to everybody;
#   - the library of jpackage's own steps gets our signature: it is the one
#     program of the package that reaches it unsigned and that no earlier step
#     can sign, because jpackage takes it out of itself;
#   - the wizard wears our two pictures and not WiX's (scripts/windows-installer/art.py),
#     its last page offers to open the app, and the entry among the installed
#     programs links to help, to the project and to the newest release;
#   - the EXE says it is Ghostlane (scripts/windows-version.ps1): jpackage gives it
#     a second version record that names its Java.
#
# The EXE is a small program that carries the MSI, so the same finished and
# signed MSI is put into it: one package, whichever file a person downloads.
#
# Everything the edit relies on is asked for first and everything it wrote is
# read back. A jpackage or WiX that lays the package out in another way stops
# the job here.
#
#   pwsh -NoProfile -File scripts/windows-msi.ps1 -Msi <file> -Exe <file> [-Sign]
#
# -Sign needs what scripts/windows-sign.ps1 needs. Proven by
# scripts/windows-installer/check.ps1.
param(
    [Parameter(Mandatory = $true)][string]$Msi,
    [Parameter(Mandatory = $true)][string]$Exe,
    [switch]$Sign
)
$ErrorActionPreference = 'Stop'

# The scripts travel as a property of the package and are pasted into a command
# line by Windows Installer, which reads square brackets as its own: they hold
# none, and no double quote. Each line ends its statement, since the lines are
# joined into one.

# How both begin. Windows Installer waits for a step until nothing holds the pipe
# its output goes to, with no limit of its own, so one question Windows never
# answers would hold the removal for ever. A second PowerShell ends the step after
# five minutes, and with it the two programs `sweep` waits for, which hold that
# pipe as well. It watches the step and not the clock alone, so it is gone as soon
# as the step is; and Start-Process without -NoNewWindow hands it no pipe.
$beginScript = @'
$ErrorActionPreference = 'SilentlyContinue';
$env:PSModulePath = $PSHOME + '\Modules';
Start-Process -FilePath ($PSHOME + '\powershell.exe') -WindowStyle Hidden -ArgumentList ('-NoProfile -NonInteractive -ExecutionPolicy Bypass -Command $p = Get-Process -Name powershell | Where-Object { $_.Id -eq ' + $PID + ' }; if (-not $p.WaitForExit(300000)) { $t = $p.StartTime; $p.Kill(); Get-Process -Name pnputil, sc | Where-Object { $_.StartTime -gt $t } | Stop-Process -Force }');
'@

# As the system. $r is the folder of the elevated app (WindowsSecureDir), which
# only administrators can write; the command line sets it.
#
# Wintun's own library removes its driver, and only while no other program uses
# it. rundll32 calls it because PowerShell would need a compiler for that, and gets
# no pipe either: one stuck in the driver cannot be ended. What Windows keeps of
# the driver after that is removed only when no package of that name is left and
# the driver has stopped: deleting the service of a running driver would only mark
# it, and no program could set Wintun up again until the computer is restarted.
# Windows always has drivers, so an empty list of them is no answer and not a
# driver that has stopped.
$sweepScript = @'
$running = @(Get-Process | Where-Object { $_.Path -and $_.Path.StartsWith($r + '\', 'OrdinalIgnoreCase') });
$running | Stop-Process -Force;
$running | Wait-Process -Timeout 20;
foreach ($x in @(Get-NetFirewallRule -Name 'Ghostlane-DNS-*')) { Remove-NetFirewallRule -Name $x.Name };
foreach ($x in @(Get-NetFirewallRule -Name 'Ghostlane-LAN-*')) { Remove-NetFirewallRule -Name $x.Name };
foreach ($x in @(Get-DnsClientNrptRule | Where-Object { $_.DisplayName -eq 'Ghostlane-DNS' })) { Remove-DnsClientNrptRule -Name $x.Name -Force };
Clear-DnsClientCache;
$s = $env:SystemRoot + '\System32\';
$q = (34 -as 'char') -as 'string';
$driver = { $list = & ($s + 'pnputil.exe') /enum-drivers | Out-String; ($LASTEXITCODE -ne 0) -or ($list -like '*wintun.inf*') };
$state = {
  $all = @(Get-CimInstance Win32_SystemDriver);
  $started = @($all | Where-Object { ($_.Name -eq 'wintun') -and $_.Started });
  if ($all.Count -eq 0) { 'unknown' } elseif ($started.Count -gt 0) { 'running' } else { 'stopped' };
};
if (Test-Path -LiteralPath ($r + '\wintun.dll')) {
  foreach ($i in 1..5) {
    if (-not (& $driver)) { break };
    if ($i -gt 1) { Start-Sleep -Seconds 2 };
    $p = Start-Process -FilePath ($s + 'rundll32.exe') -ArgumentList ($q + $r + '\wintun.dll' + $q + ',WintunDeleteDriver') -WorkingDirectory $s -WindowStyle Hidden -PassThru;
    if (-not $p.WaitForExit(20000)) { $p.Kill(); $p.WaitForExit(5000) | Out-Null };
  };
  if (-not (& $driver)) {
    foreach ($i in 1..15) {
      if ((& $state) -ne 'running') { break };
      Start-Sleep -Seconds 1;
    };
    if ((& $state) -eq 'stopped') {
      & ($s + 'sc.exe') delete wintun | Out-Null;
      Remove-Item -LiteralPath ($s + 'drivers\wintun.sys') -Force;
      Remove-Item -LiteralPath 'HKLM:\SYSTEM\CurrentControlSet\Services\EventLog\System\wintun' -Recurse -Force;
    };
  };
};
foreach ($i in 1..10) {
  Remove-Item -LiteralPath $r -Recurse -Force;
  if (-not (Test-Path -LiteralPath $r)) { break };
  Start-Sleep -Seconds 1;
};
'Ghostlane: the runtime folder is left: ' + (Test-Path -LiteralPath $r) + ', a Wintun driver is left: ' + (& $driver);
exit 0
'@

# As the person who removes the app.
#
# The proxy: a PAC of ours is one the app writes (OwnPacUrl), and what was there
# before it is in the app's journal (WindowsSystemProxy). Any other PAC is
# somebody else's and stays, with a journal that then says nothing any more.
#
# The links: a portable copy registers the same two, so a registration goes only
# when the program it names is gone.
#
# The files: programs the app put beside its lists and updates it downloaded, by
# the names it gives them. Never recursive and never through a link: the folder
# is the person's and may hold anything. The lists and the settings stay, so that
# an app installed again finds them.
#
# The session: the engine reads the line it carries from a folder of its own in the
# temporary folder (HostProcess), which only a living app deletes. The folder is
# named by the person's profile and not by TEMP: for the system that is one
# everybody can write, where a link put in at the right moment would lead the
# deletion elsewhere.
$leaveScript = @'
$q = (34 -as 'char') -as 'string';
$d = $env:APPDATA + '\Olcbox';
$k = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings';
$j = $d + '\windows-proxy.json';
$ours = foreach ($h in '127.0.0.1', 'localhost') { foreach ($p in 10809, 20809) { 'http://' + $h + ':' + $p + '/proxy.pac' } };
if ($ours -contains ('' + (Get-ItemProperty -LiteralPath $k).AutoConfigURL).Trim()) {
  $before = $null;
  if (Test-Path -LiteralPath $j) { $before = Get-Content -LiteralPath $j -Raw -Encoding UTF8 | ConvertFrom-Json };
  if ($before) {
    foreach ($n in 'ProxyEnable', 'AutoConfigURL') {
      $v = $before.$n;
      if ($v -and ($n -eq 'AutoConfigURL') -and ($ours -contains ('' + $v.data).Trim())) { $v = $null };
      if ($v) {
        $t = 'String'; $w = $v.data;
        if ($v.type -eq 'REG_EXPAND_SZ') { $t = 'ExpandString' };
        if ($v.type -eq 'REG_DWORD') { $t = 'DWord'; $w = $w -as 'int' };
        New-ItemProperty -LiteralPath $k -Name $n -PropertyType $t -Value $w -Force | Out-Null;
      } else {
        Remove-ItemProperty -LiteralPath $k -Name $n;
      };
    };
  } else {
    Remove-ItemProperty -LiteralPath $k -Name AutoConfigURL;
  };
};
Remove-Item -LiteralPath $j -Force;
foreach ($n in 'ghostlane', 'proofkit') {
  $c = 'HKCU:\Software\Classes\' + $n;
  $e = ('' + (Get-ItemProperty -LiteralPath ($c + '\shell\open\command')).'(default)') -split $q | Select-Object -Index 1;
  if ($e -and ((Get-ItemProperty -LiteralPath $c).'(default)' -eq 'URL:Ghostlane') -and -not (Test-Path -LiteralPath $e)) { Remove-Item -LiteralPath $c -Recurse -Force };
};
$real = { param($f) $i = Get-Item -LiteralPath $f -Force; $i -and $i.PSIsContainer -and ((($i.Attributes -as 'int') -band 1024) -eq 0) };
$clear = { param($f, $names)
  if (& $real $f) {
    Get-ChildItem -LiteralPath $f -Force -File | Where-Object { $n = $_.Name; @($names | Where-Object { $n -like $_ }).Count -gt 0 } | Remove-Item -Force;
    if (@(Get-ChildItem -LiteralPath $f -Force).Count -eq 0) { Remove-Item -LiteralPath $f -Force };
  };
};
$b = $d + '\bin';
if (& $real $d) {
  if (& $real $b) {
    $running = @(Get-Process | Where-Object { $_.Path -and $_.Path.StartsWith($b + '\', 'OrdinalIgnoreCase') });
    $running | Stop-Process -Force;
    $running | Wait-Process -Timeout 20;
  };
  & $clear $b ('hev.exe', 'wintun.dll', 'ghostlane-engine.exe', 'ghostlane-ext.exe', 'native-*.tmp', 'engine-*.tmp', 'sing-box', 'sing-box.exe', 'xray', 'xray.exe', 'olcrtc', 'olcrtc.exe', 'libolcrtc.so', 'windows-tun-cache.db', 'olcrtc-linux-*', 'libolcrtc-linux-*', 'olcrtc-darwin-*', 'libolcrtc-darwin-*', 'olcrtc-windows-*');
  & $clear ($d + '\updates') ('Ghostlane-*.msi', 'Ghostlane-*.exe', 'Ghostlane-*.zip', 'Ghostlane-*.part');
};
if ($env:LOCALAPPDATA) {
  foreach ($x in @(Get-ChildItem -LiteralPath ($env:LOCALAPPDATA + '\Temp') -Filter 'ghostlane-engine-*' -Directory -Force)) { & $clear $x.FullName 'session.json' };
};
exit 0
'@

function Join-Lines([string]$text) {
    $line = (($text -split '\r?\n') | ForEach-Object { $_.Trim() } | Where-Object { $_ }) -join ' '
    if ($line -match '[\[\]"#]') { throw "a script of the package holds '$($Matches[0])', which its command line cannot carry" }
    $errors = $null
    [void][System.Management.Automation.Language.Parser]::ParseInput($line, [ref]$null, [ref]$errors)
    if ($errors.Count) { throw "a script of the package is no PowerShell: $($errors[0].Message)" }
    return $line
}
$sweepScript = Join-Lines "$beginScript`n$sweepScript"
$leaveScript = Join-Lines "$beginScript`n$leaveScript"

# One condition for all four: the program is being removed, and not by the
# installer of a newer one, which removes the old version first at every update.
$removal = 'Installed AND REMOVE~="ALL" AND NOT UPGRADINGPRODUCTCODE'
$powershell = '"[System64Folder]WindowsPowerShell\v1.0\powershell.exe" -NoProfile -NonInteractive -ExecutionPolicy Bypass -Command'
$properties = [ordered]@{
    # The private spelling (not all capitals): a command line cannot set them.
    GhostlaneSweepScript = $sweepScript
    GhostlaneLeaveScript = $leaveScript
    REBOOT               = 'ReallySuppress'
    MSIRMSHUTDOWN        = '1'
    # The links of the entry among the installed programs.
    ARPHELPLINK          = 'https://github.com/ghostlane-project/ghostlane/blob/main/docs/support.md'
    ARPURLINFOABOUT      = 'https://github.com/ghostlane-project/ghostlane'
    ARPURLUPDATEINFO     = 'https://github.com/ghostlane-project/ghostlane/releases/latest'
    # The tick on the wizard's last page, on as it comes, and what it opens. The
    # wizard runs as the person who started it, not as the administrator that
    # installs, and a silent run has no wizard.
    WIXUI_EXITDIALOGOPTIONALCHECKBOXTEXT = 'Open Ghostlane'
    WIXUI_EXITDIALOGOPTIONALCHECKBOX     = '1'
    WixShellExecTarget   = '[INSTALLDIR]Ghostlane.exe'
}
# What the last page's Finish does when the tick is on: WiX's own way, a step of its
# library (type 65: from the Binary table, and its failure does not matter) that no
# sequence holds, so nothing but the button can run it.
$open = [pscustomobject]@{ Name = 'GhostlaneOpen'; Type = 65; Source = 'WixCA'; Target = 'WixShellExec' }
$openWhen = 'WIXUI_EXITDIALOGOPTIONALCHECKBOX = 1 AND NOT Installed'
# The app's own folder (type 35: sets a folder of the package). It stands right after
# CostFinalize, the first moment a folder can be set, beside a step of jpackage that has
# nothing to do with it and before the one that writes the folder down for Windows; and
# behind the wizard's Next, so that the pages after it name the folder that is meant.
# It is for a new installation: one that is there keeps the folder it has.
$own = [pscustomobject]@{ Name = 'GhostlaneFolder'; Type = 35; Source = 'INSTALLDIR'; Target = '[INSTALLDIR]Ghostlane\'; Sequence = 1001 }
$ownWhen = 'NOT Installed AND NOT (INSTALLDIR ~>> "\Ghostlane\")'
# Who may do what in it: the system and the administrators everything, everybody else reads
# and starts. Only a folder of that name is closed, never one a person has other things in.
$closed = 'O:BAD:PAI(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)(A;OICI;0x1200a9;;;BU)'
$closedWhen = 'INSTALLDIR ~>> "\Ghostlane\" AND NOT INSTALLDIR ~<< ProgramFiles64Folder'
$pictures = [ordered]@{
    WixUI_Bmp_Dialog = Join-Path $PSScriptRoot 'windows-installer/dialog.bmp'
    WixUI_Bmp_Banner = Join-Path $PSScriptRoot 'windows-installer/banner.bmp'
}
# The types: 51 sets a property, which is how a step that runs inside the
# installation gets its command line. 3137 runs such a step as the system and
# 17473 as the person, and with both a failure is logged and not fatal: a removal
# that stops half way leaves more behind than one that missed a file. The places:
# `sweep` before the files go, `leave` after them and after the empty folders, since
# it asks whether the program of a link is still there.
$steps = @(
    [pscustomobject]@{ Name = 'GhostlaneSetSweep'; Type = 51; Source = 'GhostlaneSweep'; Sequence = 1450
        Target = "$powershell ""`$r='[ProgramFiles64Folder]Ghostlane Runtime'; [GhostlaneSweepScript]""" }
    [pscustomobject]@{ Name = 'GhostlaneSetLeave'; Type = 51; Source = 'GhostlaneLeave'; Sequence = 1460
        Target = "$powershell ""[GhostlaneLeaveScript]""" }
    [pscustomobject]@{ Name = 'GhostlaneSweep'; Type = 3137; Source = 'WixCA'; Sequence = 3490; Target = 'WixQuietExec64' }
    [pscustomobject]@{ Name = 'GhostlaneLeave'; Type = 17473; Source = 'WixCA'; Sequence = 3610; Target = 'WixQuietExec64' }
)
foreach ($step in $steps) {
    if ($step.Target.Length -gt 255) { throw "the target of $($step.Name) is longer than its column" }
}

$msiFile = (Resolve-Path -LiteralPath $Msi).ProviderPath
$exeFile = (Resolve-Path -LiteralPath $Exe).ProviderPath
if (-not ('GhostlaneInstaller.Database' -as [type])) {
    Add-Type -Path (Join-Path $PSScriptRoot 'windows-installer/native.cs') -IgnoreWarnings
}
$work = Join-Path ([IO.Path]::GetTempPath()) "windows-msi-$([Guid]::NewGuid())"
New-Item -ItemType Directory $work | Out-Null

function Get-Digest([byte[]]$bytes) { [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes)) }
function Get-Value($db, [string]$property) {
    $rows = $db.Rows('SELECT `Value` FROM `Property` WHERE `Property` = ?', $property)
    if ($rows.Count -eq 0) { return $null }
    return $rows[0][0]
}

try {
    # What the edit relies on.
    $missing = @()
    $db = [GhostlaneInstaller.Database]::new($msiFile, $false)
    try {
        $productCode = Get-Value $db 'ProductCode'
        $upgradeCode = Get-Value $db 'UpgradeCode'
        if ($upgradeCode -ne '{6F0AAF78-DBED-4745-9D95-9E63F10A30DE}') { $missing += "the upgrade code is '$upgradeCode'" }
        foreach ($name in $properties.Keys) {
            if ($null -ne (Get-Value $db $name)) { $missing += "the property $name is there already" }
        }
        $order = @{}
        foreach ($row in $db.Rows('SELECT `Action`, `Sequence` FROM `InstallExecuteSequence`')) {
            if ($row[1]) { $order[$row[0]] = [int]$row[1] }
        }
        # Each step stands between two of Windows Installer's own.
        $places = @(
            'CostFinalize < InstallValidate', 'InstallValidate < GhostlaneSetSweep', 'GhostlaneSetSweep < GhostlaneSetLeave',
            'GhostlaneSetLeave < InstallInitialize', 'RemoveExistingProducts < InstallValidate', 'InstallInitialize < GhostlaneSweep',
            'GhostlaneSweep < RemoveFiles', 'RemoveFiles < RemoveFolders', 'RemoveFolders < GhostlaneLeave', 'GhostlaneLeave < InstallFinalize'
        )
        foreach ($step in $steps) {
            if ($order.ContainsKey($step.Name)) { $missing += "the step $($step.Name) is there already" }
            if ($order.Values -contains $step.Sequence) { $missing += "the place $($step.Sequence) of $($step.Name) is taken" }
            $order[$step.Name] = $step.Sequence
        }
        foreach ($place in $places) {
            $first, $second = $place -split ' < '
            if (-not $order.ContainsKey($first)) { $missing += "no step $first" }
            elseif (-not $order.ContainsKey($second)) { $missing += "no step $second" }
            elseif ($order[$first] -ge $order[$second]) { $missing += "$first ($($order[$first])) does not come before $second ($($order[$second]))" }
        }
        foreach ($row in $db.Rows('SELECT `Action` FROM `CustomAction`')) {
            if ($row[0] -like 'Ghostlane*') { $missing += "the action $($row[0]) is there already" }
        }
        if ($db.Rows('SELECT `Directory` FROM `Directory` WHERE `Directory` = ?', 'ProgramFiles64Folder').Count -ne 1) {
            $missing += 'no ProgramFiles64Folder in the table Directory: the package is not a 64-bit one'
        }
        foreach ($name in $pictures.Keys) {
            if ($null -eq $db.Stream('SELECT `Data` FROM `Binary` WHERE `Name` = ?', $name)) { $missing += "no $name, a picture of the wizard" }
        }
        if ($db.Rows('SELECT `Control` FROM `Control` WHERE `Dialog_` = ? AND `Control` = ?', 'ExitDialog', 'OptionalCheckBox').Count -ne 1) {
            $missing += 'the last page of the wizard has no place for a tick'
        }
        $finish = @($db.Rows('SELECT `Event`, `Ordering` FROM `ControlEvent` WHERE `Dialog_` = ? AND `Control_` = ?', 'ExitDialog', 'Finish'))
        if ($finish.Count -ne 1 -or $finish[0][0] -cne 'EndDialog' -or [int]$finish[0][1] -le 1) { $missing += 'the Finish button of the last page does something else' }
        if ($db.Rows('SELECT `Directory` FROM `Directory` WHERE `Directory` = ?', 'INSTALLDIR').Count -ne 1) { $missing += 'no INSTALLDIR in the table Directory' }
        # The folder of the app and its rights.
        foreach ($place in 'CostFinalize < JpSetARPINSTALLLOCATION', 'CostFinalize < CreateFolders', 'CreateFolders < InstallFiles') {
            $first, $second = $place -split ' < '
            if (-not $order.ContainsKey($first) -or -not $order.ContainsKey($second) -or $order[$first] -ge $order[$second]) { $missing += "$first does not come before $second" }
        }
        if ($order['CostFinalize'] -ge $own.Sequence -or $order['JpSetARPINSTALLLOCATION'] -le $own.Sequence) { $missing += "the place $($own.Sequence) of $($own.Name) is not between the two steps it belongs between" }
        $next = @($db.Rows('SELECT `Event`, `Argument`, `Ordering` FROM `ControlEvent` WHERE `Dialog_` = ? AND `Control_` = ?', 'InstallDirDlg', 'Next'))
        $sets = @($next | Where-Object { $_[0] -ceq 'SetTargetPath' })
        $looks = @($next | Where-Object { $_[1] -ceq 'JpCheckInstallDir' })
        if ($sets.Count -ne 1 -or [int]$sets[0][2] -ne 1 -or $looks.Count -ne 1 -or [int]$looks[0][2] -le 2) { $missing += 'the page of the wizard that asks for the folder is another one' }
        $holders = @($db.Rows('SELECT `Component` FROM `Component` WHERE `Directory_` = ?', 'INSTALLDIR') | ForEach-Object { $_[0] } | Sort-Object)
        if ($holders.Count -eq 0) { $missing += 'nothing of the package goes straight into INSTALLDIR' }
        $tables = @($db.Rows('SELECT `Name` FROM `_Tables`') | ForEach-Object { $_[0] })
        if ($tables -cnotcontains 'CreateFolder') { $missing += 'no table CreateFolder' }
        elseif ($db.Rows('SELECT `Directory_` FROM `CreateFolder` WHERE `Directory_` = ?', 'INSTALLDIR').Count -ne 0) { $missing += 'INSTALLDIR is in the table CreateFolder already' }
        # Windows Installer takes a package with one of the two tables of rights, never with both.
        foreach ($table in 'LockPermissions', 'MsiLockPermissionsEx') { if ($tables -ccontains $table) { $missing += "the table $table is there already" } }
        $library = $db.Stream('SELECT `Data` FROM `Binary` WHERE `Name` = ?', 'JpCaDll')
        if ($null -eq $library) { $missing += "no JpCaDll, the library of jpackage's steps" }
        $wix = $db.Stream('SELECT `Data` FROM `Binary` WHERE `Name` = ?', 'WixCA')
        if ($null -eq $wix) { $missing += "no WixCA, the library of WiX's steps" }
        else {
            # Before 3.14.1 the step that empties the program's folder, which runs as the system,
            # follows a link somebody put there (CVE-2024-29188). The version is read from its text:
            # the numbers beside it leave out the third part, so 3.14.0 reads 3.14.8606 there.
            $wixFile = Join-Path $work 'wixca.dll'
            [IO.File]::WriteAllBytes($wixFile, $wix)
            $text = [Diagnostics.FileVersionInfo]::GetVersionInfo($wixFile).FileVersion
            $version = $text -as [version]
            Write-Host "WiX's library: $text"
            if ($null -eq $version -or $version -lt [version]'3.14.1') { $missing += "WiX's library is $text, and it must be 3.14.1 or later (WIX_PATH names the WiX to pack with)" }
        }
    } finally { $db.Dispose() }
    $carried = [Text.Encoding]::ASCII.GetString([GhostlaneInstaller.Resources]::Read($exeFile, 'PRODUCT_CODE')).Trim([char]0)
    if ($carried -ne $productCode) { $missing += "the EXE is for the product $carried and the MSI is $productCode" }
    if ([GhostlaneInstaller.Program]::SignatureSize([IO.File]::ReadAllBytes($exeFile)) -ne 0) { $missing += 'the EXE is signed already: its signature would not survive a new package inside' }
    if ($missing.Count) { throw "the installer is not laid out as this script knows it:`n  $($missing -join "`n  ")" }

    # The library, signed in a file of its own.
    $libraryFile = Join-Path $work 'jpca.dll'
    [IO.File]::WriteAllBytes($libraryFile, $library)
    if ($Sign) { & (Join-Path $PSScriptRoot 'windows-sign.ps1') $libraryFile }
    $libraryDigest = Get-Digest ([IO.File]::ReadAllBytes($libraryFile))

    $db = [GhostlaneInstaller.Database]::new($msiFile, $true)
    try {
        if ($Sign) { $db.ReplaceBinary('JpCaDll', $libraryFile) }
        foreach ($name in $pictures.Keys) { $db.ReplaceBinary($name, $pictures[$name]) }
        $db.Run('INSERT INTO `CustomAction` (`Action`, `Type`, `Source`, `Target`) VALUES (?, ?, ?, ?)', $open.Name, [int]$open.Type, $open.Source, $open.Target)
        $db.Run('INSERT INTO `ControlEvent` (`Dialog_`, `Control_`, `Event`, `Argument`, `Condition`, `Ordering`) VALUES (?, ?, ?, ?, ?, ?)', 'ExitDialog', 'Finish', 'DoAction', $open.Name, $openWhen, 1)
        foreach ($name in $properties.Keys) {
            $db.Run('INSERT INTO `Property` (`Property`, `Value`) VALUES (?, ?)', $name, $properties[$name])
        }
        foreach ($step in $steps) {
            $db.Run('INSERT INTO `CustomAction` (`Action`, `Type`, `Source`, `Target`) VALUES (?, ?, ?, ?)', $step.Name, [int]$step.Type, $step.Source, $step.Target)
            $db.Run('INSERT INTO `InstallExecuteSequence` (`Action`, `Condition`, `Sequence`) VALUES (?, ?, ?)', $step.Name, $removal, [int]$step.Sequence)
        }
        $db.Run('INSERT INTO `CustomAction` (`Action`, `Type`, `Source`, `Target`) VALUES (?, ?, ?, ?)', $own.Name, [int]$own.Type, $own.Source, $own.Target)
        $db.Run('INSERT INTO `InstallExecuteSequence` (`Action`, `Condition`, `Sequence`) VALUES (?, ?, ?)', $own.Name, $ownWhen, [int]$own.Sequence)
        $db.Run('INSERT INTO `ControlEvent` (`Dialog_`, `Control_`, `Event`, `Argument`, `Condition`, `Ordering`) VALUES (?, ?, ?, ?, ?, ?)', 'InstallDirDlg', 'Next', 'DoAction', $own.Name, $ownWhen, 2)
        $db.Run('INSERT INTO `CreateFolder` (`Directory_`, `Component_`) VALUES (?, ?)', 'INSTALLDIR', $holders[0])
        $db.Run('CREATE TABLE `MsiLockPermissionsEx` (`MsiLockPermissionsEx` CHAR(72) NOT NULL, `LockObject` CHAR(72) NOT NULL, `Table` CHAR(32) NOT NULL, `SDDLText` LONGCHAR NOT NULL, `Condition` CHAR(255) PRIMARY KEY `MsiLockPermissionsEx`)')
        $db.Run('INSERT INTO `MsiLockPermissionsEx` (`MsiLockPermissionsEx`, `LockObject`, `Table`, `SDDLText`, `Condition`) VALUES (?, ?, ?, ?, ?)', $own.Name, 'INSTALLDIR', 'CreateFolder', $closed, $closedWhen)
        $db.Commit()
    } finally { $db.Dispose() }

    # Read back from the file, not from what was meant.
    $db = [GhostlaneInstaller.Database]::new($msiFile, $false)
    try {
        foreach ($name in $properties.Keys) {
            if ((Get-Value $db $name) -cne $properties[$name]) { throw "the property $name was not written as meant" }
        }
        foreach ($step in $steps) {
            $row = @($db.Rows('SELECT `Type`, `Source`, `Target` FROM `CustomAction` WHERE `Action` = ?', $step.Name))
            if ($row.Count -ne 1 -or ($row[0] -join '|') -cne "$($step.Type)|$($step.Source)|$($step.Target)") { throw "the action $($step.Name) was not written as meant" }
            $row = @($db.Rows('SELECT `Condition`, `Sequence` FROM `InstallExecuteSequence` WHERE `Action` = ?', $step.Name))
            if ($row.Count -ne 1 -or ($row[0] -join '|') -cne "$removal|$($step.Sequence)") { throw "the place of $($step.Name) was not written as meant" }
        }
        if ((Get-Digest ($db.Stream('SELECT `Data` FROM `Binary` WHERE `Name` = ?', 'JpCaDll'))) -ne $libraryDigest) { throw 'the library of the steps was not written as meant' }
        foreach ($name in $pictures.Keys) {
            if ((Get-Digest ($db.Stream('SELECT `Data` FROM `Binary` WHERE `Name` = ?', $name))) -ne (Get-Digest ([IO.File]::ReadAllBytes($pictures[$name])))) { throw "the picture $name was not written as meant" }
        }
        $row = @($db.Rows('SELECT `Argument`, `Condition` FROM `ControlEvent` WHERE `Dialog_` = ? AND `Control_` = ? AND `Event` = ?', 'ExitDialog', 'Finish', 'DoAction'))
        if ($row.Count -ne 1 -or ($row[0] -join '|') -cne "$($open.Name)|$openWhen") { throw 'the tick of the last page was not written as meant' }
        $row = @($db.Rows('SELECT `Type`, `Source`, `Target` FROM `CustomAction` WHERE `Action` = ?', $own.Name))
        if ($row.Count -ne 1 -or ($row[0] -join '|') -cne "$($own.Type)|$($own.Source)|$($own.Target)") { throw "the action $($own.Name) was not written as meant" }
        $row = @($db.Rows('SELECT `LockObject`, `Table`, `SDDLText`, `Condition` FROM `MsiLockPermissionsEx`'))
        if ($row.Count -ne 1 -or ($row[0] -join '|') -cne "INSTALLDIR|CreateFolder|$closed|$closedWhen") { throw "the rights of the app's folder were not written as meant" }
    } finally { $db.Dispose() }
    if ($Sign) { & (Join-Path $PSScriptRoot 'windows-sign.ps1') $msiFile }

    # The EXE. Windows writes a program's resources by rewriting the file, and a scanner that
    # holds it at that moment makes the last call fail with the file half done: every try starts
    # from the EXE as it was.
    $package = [IO.File]::ReadAllBytes($msiFile)
    $attempt = Join-Path $work 'installer.exe'
    for ($try = 1; ; $try++) {
        Copy-Item -LiteralPath $exeFile -Destination $attempt -Force
        (Get-Item -LiteralPath $attempt).IsReadOnly = $false
        try {
            [GhostlaneInstaller.Resources]::Replace($attempt, 'MSI', $package)
            break
        } catch {
            if ($try -ge 5) { throw }
            Write-Host "try ${try}: $($_.Exception.Message)"
            Start-Sleep -Seconds (3 * $try)
        }
    }
    $db = [GhostlaneInstaller.Database]::new($msiFile, $false)
    try { $productVersion = Get-Value $db 'ProductVersion' } finally { $db.Dispose() }
    & (Join-Path $PSScriptRoot 'windows-version.ps1') -File $attempt -Description 'Ghostlane' -Version $productVersion -Copyright 'Copyright (C) 2026 Ghostlane contributors' | Out-Host
    if ((Get-Digest ([GhostlaneInstaller.Resources]::Read($attempt, 'MSI'))) -ne (Get-Digest $package)) { throw 'the EXE does not carry the finished MSI' }
    if ([Text.Encoding]::ASCII.GetString([GhostlaneInstaller.Resources]::Read($attempt, 'PRODUCT_CODE')).Trim([char]0) -ne $productCode) { throw 'the EXE lost its product code' }
    Copy-Item -LiteralPath $attempt -Destination $exeFile -Force
    if ($Sign) { & (Join-Path $PSScriptRoot 'windows-sign.ps1') $exeFile }
    Write-Host "finished$(if ($Sign) { ' and signed' }): $msiFile, and $exeFile carries it"
} finally {
    Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
}
