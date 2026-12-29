# What the Windows installers have to be so that the Microsoft Store can offer the
# MSI and a person can install, update and remove the app without a word: run
# on a GitHub runner by release.yml and windows-installer.yml.
#
#   Part 1  the package holds what scripts/windows-msi.ps1 writes, and the EXE
#           carries that same package
#   Part 2  every program in the package, at any depth, is signed; in a run that
#           signs nothing, the unsigned ones are exactly the ones a signed run signs;
#           and every program of ours says it is Ghostlane, in every language
#   Part 3  a silent removal takes away everything the app put on the machine and
#           leaves the person's lists and settings: with the app running, hung or
#           half deleted, with somebody else's proxy, with links planted in the
#           person's folder, and started by the system
#           Before that, the app stands in a folder of its own inside the one the
#           person named, and only an administrator can write there
#   Part 4  a silent update, from the last release without these steps and from
#           this one, takes away nothing of that, from the MSI and from the EXE,
#           with the app running
#   Part 5  part 3 finds what it is there for: it removes the published 1.0.544,
#           which has none of these steps, and copies of the new package with one
#           step taken out; and a removal ends when Windows never answers one of
#           its questions
#
# The other parts meet their own faults themselves. A fault that is not reported
# fails the run like a real one.
#
# Parts 3 to 5 install, remove and delete, so nothing runs outside a machine
# GitHub throws away.
#
#   ./scripts/windows-installer/check.ps1 -Part 1, 2 -Msi <file> -Exe <file> [-Signed -Publisher <name>]
#
# Without -Msi and -Exe, parts 1 and 2 meet the published release instead: whether
# they still find what is wrong with it, and whether scripts/windows-msi.ps1
# refuses it, and finishes it once its WiX is a later one. With them they do not
# ask for it: a release that is being built must not fail over the files of an
# old one. Parts 4 and 5 always do, since they install it.
param(
    [ValidateSet('1', '2', '3', '4', '5')][string[]]$Part = @('1', '2', '3', '4', '5'),
    [string]$Msi,
    [string]$Exe,
    [string]$Previous,
    [string]$PreviousExe,
    [switch]$Signed,
    [string]$Publisher
)
$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_ENVIRONMENT -ne 'github-hosted') {
    throw 'this check removes programs, drivers and settings: it runs only on a machine GitHub throws away'
}
if ($Signed -and [string]::IsNullOrWhiteSpace($Publisher)) { throw 'the publisher to expect is not configured' }
if ([bool]$Msi -ne [bool]$Exe) { throw 'the MSI and the EXE are checked together' }
$onMachine = @($Part | Where-Object { $_ -in '3', '4', '5' }).Count -gt 0
if (-not $Msi -and $onMachine) { throw 'parts 3 to 5 need the installers' }
if ($Msi) {
    $Msi = (Resolve-Path -LiteralPath $Msi).ProviderPath
    $Exe = (Resolve-Path -LiteralPath $Exe).ProviderPath
}
Add-Type -Path (Join-Path $PSScriptRoot 'native.cs') -IgnoreWarnings
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem

$work = Join-Path $env:RUNNER_TEMP "installer-check-$([Guid]::NewGuid())"
$logs = Join-Path $work 'logs'
New-Item -ItemType Directory $work, $logs | Out-Null
$system = Join-Path $env:SystemRoot 'System32'
$failures = [Collections.Generic.List[string]]::new()

function Say([string]$text) { Write-Host $text }
function Fail([string]$text) {
    $script:failures.Add($text)
    Write-Host "FAIL $text"
}
# $found is what a check said about something that is wrong on purpose.
function Expect([string]$planted, [string[]]$found, [string[]]$patterns) {
    foreach ($pattern in $patterns) {
        $seen = @($found | Where-Object { $_ -like $pattern })
        if ($seen.Count) { Say "PLANTED ${planted}: reported, $($seen[0])" }
        else { Fail "planted: ${planted}. The check does not report '$pattern'" }
    }
}
function Report([string]$what, [string[]]$problems) {
    foreach ($problem in $problems) { Fail "${what}: $problem" }
    if (-not $problems) { Say "ok   $what" }
}

# The last release whose installers have none of these steps, by its hashes.
function Get-Published([string]$given, [string]$name, [string]$hash) {
    $file = $given
    if (-not $file) {
        $file = Join-Path $work $name
        $url = "https://github.com/ghostlane-project/ghostlane/releases/download/v1.0.544/$name"
        & "$system\curl.exe" -fsSL --retry 5 --retry-all-errors --connect-timeout 20 --max-time 900 -o $file $url
        if ($LASTEXITCODE -ne 0) { throw "$url was not downloaded: $LASTEXITCODE" }
    }
    $got = (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash
    if ($got -ne $hash) { throw "$file has SHA-256 $got, not the $hash of the release" }
    return (Resolve-Path -LiteralPath $file).ProviderPath
}
if (-not $Msi -or $Part -contains '4' -or $Part -contains '5') {
    $Previous = Get-Published $Previous 'Ghostlane-1.0.544-windows-amd64.msi' '73a7cb8f592dcc2f31383e15d1a72f2c830ba740c75ad25a0b6b9f353f41f74a'
    $PreviousExe = Get-Published $PreviousExe 'Ghostlane-1.0.544-windows-amd64.exe' '36c153b00bcee874172bfa93899c4cb0f5b47d7eb557cea713123bcdd2b7dbdb'
}

function Get-Property([string]$file, [string]$name) {
    $db = [GhostlaneInstaller.Database]::new($file, $false)
    try { foreach ($row in $db.Rows('SELECT `Value` FROM `Property` WHERE `Property` = ?', $name)) { $row[0] } } finally { $db.Dispose() }
}
function Get-Binary([string]$file, [string]$name) {
    $db = [GhostlaneInstaller.Database]::new($file, $false)
    try { return , $db.Stream('SELECT `Data` FROM `Binary` WHERE `Name` = ?', $name) } finally { $db.Dispose() }
}
# A copy of a package with something changed in it, and a package code of its own.
function New-Variant([string]$from, [string]$name, [scriptblock]$edit) {
    $file = Join-Path $work $name
    Copy-Item -LiteralPath $from -Destination $file -Force
    (Get-Item -LiteralPath $file).IsReadOnly = $false
    $db = [GhostlaneInstaller.Database]::new($file, $true)
    try {
        & $edit $db
        $db.SetPackageCode([Guid]::NewGuid().ToString('B').ToUpperInvariant())
        $db.Commit()
    } finally { $db.Dispose() }
    return $file
}

# ---------------------------------------------------------------- part 1
# Written out here a second time, and not read from windows-msi.ps1: a check that
# asks the script what to expect agrees with whatever it says.
$removal = 'Installed AND REMOVE~="ALL" AND NOT UPGRADINGPRODUCTCODE'
$shell = '"[System64Folder]WindowsPowerShell\v1.0\powershell.exe" -NoProfile -NonInteractive -ExecutionPolicy Bypass -Command '
$steps = [ordered]@{
    GhostlaneSetSweep = @('51', 'GhostlaneSweep', ($shell + '"$r=''[ProgramFiles64Folder]Ghostlane Runtime''; [GhostlaneSweepScript]"'), '1450')
    GhostlaneSetLeave = @('51', 'GhostlaneLeave', ($shell + '"[GhostlaneLeaveScript]"'), '1460')
    GhostlaneSweep    = @('3137', 'WixCA', 'WixQuietExec64', '3490')
    GhostlaneLeave    = @('17473', 'WixCA', 'WixQuietExec64', '3610')
}
# The app gets a folder of its own, and outside Program Files only an administrator writes there.
$ownWhen = 'NOT Installed AND NOT (INSTALLDIR ~>> "\Ghostlane\")'
$rights = 'INSTALLDIR|CreateFolder|O:BAD:PAI(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)(A;OICI;0x1200a9;;;BU)|INSTALLDIR ~>> "\Ghostlane\" AND NOT INSTALLDIR ~<< ProgramFiles64Folder'

function Get-TableProblems([string]$msiFile, [string]$exeFile) {
    $problems = [Collections.Generic.List[string]]::new()
    $db = [GhostlaneInstaller.Database]::new($msiFile, $false)
    try {
        $property = @{}
        foreach ($row in $db.Rows('SELECT `Property`, `Value` FROM `Property`')) { $property[$row[0]] = $row[1] }
        $wanted = @{
            REBOOT = 'ReallySuppress'; MSIRMSHUTDOWN = '1'
            ARPHELPLINK = 'https://github.com/ghostlane-project/ghostlane/blob/main/docs/support.md'
            ARPURLINFOABOUT = 'https://github.com/ghostlane-project/ghostlane'
            ARPURLUPDATEINFO = 'https://github.com/ghostlane-project/ghostlane/releases/latest'
            WIXUI_EXITDIALOGOPTIONALCHECKBOXTEXT = 'Open Ghostlane'; WIXUI_EXITDIALOGOPTIONALCHECKBOX = '1'
            WixShellExecTarget = '[INSTALLDIR]Ghostlane.exe'
        }
        foreach ($name in $wanted.Keys) {
            if ($property[$name] -cne $wanted[$name]) { $problems.Add("property ${name}: '$($property[$name])', not '$($wanted[$name])'") }
        }
        foreach ($name in 'GhostlaneSweepScript', 'GhostlaneLeaveScript') {
            $text = $property[$name]
            if (-not $text) { $problems.Add("property ${name}: not there"); continue }
            if ($text -match '[\[\]"]') { $problems.Add("property ${name}: holds $($Matches[0]), which its command line cannot carry") }
            $errors = $null
            [void][Management.Automation.Language.Parser]::ParseInput($text, [ref]$null, [ref]$errors)
            if ($errors.Count) { $problems.Add("property ${name}: no PowerShell, $($errors[0].Message)") }
        }
        # What runs as the system must not be led by anything the person can write.
        if ($property['GhostlaneSweepScript'] -match 'APPDATA|USERPROFILE|HKCU|INSTALLDIR|Ghostlane\.exe|ghostlane-engine') {
            $problems.Add("names: the script of the system names $($Matches[0])")
        }
        $actions = @{}
        foreach ($row in $db.Rows('SELECT `Action`, `Type`, `Source`, `Target` FROM `CustomAction`')) { $actions[$row[0]] = $row }
        $places = @{}
        foreach ($row in $db.Rows('SELECT `Action`, `Condition`, `Sequence` FROM `InstallExecuteSequence`')) { $places[$row[0]] = $row }
        foreach ($name in $steps.Keys) {
            $type, $source, $target, $sequence = $steps[$name]
            if (-not $actions.ContainsKey($name)) { $problems.Add("action ${name}: not there") }
            elseif (($actions[$name][1..3] -join '|') -cne "$type|$source|$target") { $problems.Add("action ${name}: is $($actions[$name][1..3] -join '|')") }
            if (-not $places.ContainsKey($name)) { $problems.Add("place of ${name}: not there") }
            elseif (($places[$name][1..2] -join '|') -cne "$removal|$sequence") { $problems.Add("place of ${name}: is $($places[$name][1..2] -join '|')") }
        }
        # The tick of the last page: the button runs it, and no sequence does.
        if (-not $actions.ContainsKey('GhostlaneOpen')) { $problems.Add('action GhostlaneOpen: not there') }
        elseif (($actions['GhostlaneOpen'][1..3] -join '|') -cne '65|WixCA|WixShellExec') { $problems.Add("action GhostlaneOpen: is $($actions['GhostlaneOpen'][1..3] -join '|')") }
        if ($places.ContainsKey('GhostlaneOpen')) { $problems.Add('action GhostlaneOpen: a sequence runs it') }
        $tick = @($db.Rows('SELECT `Argument`, `Condition` FROM `ControlEvent` WHERE `Dialog_` = ? AND `Control_` = ? AND `Event` = ?', 'ExitDialog', 'Finish', 'DoAction'))
        if ($tick.Count -ne 1 -or ($tick[0] -join '|') -cne 'GhostlaneOpen|WIXUI_EXITDIALOGOPTIONALCHECKBOX = 1 AND NOT Installed') { $problems.Add("tick: the Finish button does '$($tick | ForEach-Object { $_ -join '|' })'") }
        if (-not $actions.ContainsKey('GhostlaneFolder')) { $problems.Add('action GhostlaneFolder: not there') }
        elseif (($actions['GhostlaneFolder'][1..3] -join '|') -cne '35|INSTALLDIR|[INSTALLDIR]Ghostlane\') { $problems.Add("action GhostlaneFolder: is $($actions['GhostlaneFolder'][1..3] -join '|')") }
        if (-not $places.ContainsKey('GhostlaneFolder')) { $problems.Add('place of GhostlaneFolder: not there') }
        elseif (($places['GhostlaneFolder'][1..2] -join '|') -cne "$ownWhen|1001") { $problems.Add("place of GhostlaneFolder: is $($places['GhostlaneFolder'][1..2] -join '|')") }
        $next = @($db.Rows('SELECT `Condition`, `Ordering` FROM `ControlEvent` WHERE `Dialog_` = ? AND `Control_` = ? AND `Argument` = ?', 'InstallDirDlg', 'Next', 'GhostlaneFolder'))
        if ($next.Count -ne 1 -or ($next[0] -join '|') -cne "$ownWhen|2") { $problems.Add("folder: the Next button does '$($next | ForEach-Object { $_ -join '|' })'") }
        if ($db.Rows('SELECT `Component_` FROM `CreateFolder` WHERE `Directory_` = ?', 'INSTALLDIR').Count -ne 1) { $problems.Add('folder: the package does not make it') }
        $locks = @()
        if ($db.Rows('SELECT `Name` FROM `_Tables` WHERE `Name` = ?', 'MsiLockPermissionsEx').Count) { $locks = @($db.Rows('SELECT `LockObject`, `Table`, `SDDLText`, `Condition` FROM `MsiLockPermissionsEx`')) }
        if ($locks.Count -ne 1 -or ($locks[0] -join '|') -cne $rights) { $problems.Add("folder: its rights are '$($locks | ForEach-Object { $_ -join '|' })'") }
        foreach ($picture in @(@('WixUI_Bmp_Dialog', 'dialog.bmp'), @('WixUI_Bmp_Banner', 'banner.bmp'))) {
            $held = $db.Stream('SELECT `Data` FROM `Binary` WHERE `Name` = ?', $picture[0])
            if ($null -eq $held -or [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($held)) -ne (Get-FileHash -LiteralPath (Join-Path $PSScriptRoot $picture[1]) -Algorithm SHA256).Hash) {
                $problems.Add("picture $($picture[0]): not ours")
            }
        }
        foreach ($name in @($actions.Keys | Where-Object { $_ -like 'Ghostlane*' -and $_ -notin 'GhostlaneOpen', 'GhostlaneFolder' })) {
            if (-not $steps.Contains($name)) { $problems.Add("action ${name}: nobody knows it") }
            if ($actions[$name][3] -match 'INSTALLDIR|RM_RF|AppData|Ghostlane\.exe|hev\.exe|ghostlane-e') { $problems.Add("names: $name names $($Matches[0])") }
        }
        $wix = $db.Stream('SELECT `Data` FROM `Binary` WHERE `Name` = ?', 'WixCA')
        if ($null -eq $wix) { $problems.Add('WixCA: not there') }
        else {
            $file = Join-Path $work "wixca-$([Guid]::NewGuid()).dll"
            [IO.File]::WriteAllBytes($file, $wix)
            # The text, whose third part the numbers beside it leave out: by them 3.14.0 is 3.14.8606.
            $text = [Diagnostics.FileVersionInfo]::GetVersionInfo($file).FileVersion
            $version = $text -as [version]
            if ($null -eq $version -or $version -lt [version]'3.14.1') { $problems.Add("WixCA: $text, older than 3.14.1") }
        }
    } finally { $db.Dispose() }
    $carried = [GhostlaneInstaller.Resources]::Read($exeFile, 'MSI')
    if ([Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($carried)) -ne (Get-FileHash -LiteralPath $msiFile -Algorithm SHA256).Hash) {
        $problems.Add('EXE: carries another MSI')
    }
    return $problems.ToArray()
}

# What the step of the system makes of Windows' answer about the driver. The question is taken
# out of the script and asked where Get-CimInstance answers what it is told to: a machine whose
# drivers cannot be asked is not to be had here.
function Get-AnswerProblems([string]$script) {
    $tree = [Management.Automation.Language.Parser]::ParseInput($script, [ref]$null, [ref]$null)
    $found = $tree.Find({ param($node) $node -is [Management.Automation.Language.AssignmentStatementAst] -and $node.Left.Extent.Text -eq '$state' }, $true)
    if (-not $found) { return 'the script never asks whether the driver runs' }
    $question = & ([scriptblock]::Create($found.Right.Extent.Text))
    $other = [pscustomobject]@{ Name = 'another'; Started = $true }
    $answers = @(
        @('unknown', 'nothing at all', @()),
        @('running', 'the driver, started', @($other, [pscustomobject]@{ Name = 'Wintun'; Started = $true })),
        @('stopped', 'the driver, stopped', @($other, [pscustomobject]@{ Name = 'Wintun'; Started = $false })),
        @('stopped', 'other drivers alone', @($other))
    )
    foreach ($answer in $answers) {
        function Get-CimInstance { $answer[2] }
        $got = & $question
        if ($got -cne $answer[0]) { "the answer '$($answer[1])' is read as '$got', not '$($answer[0])'" }
    }
}
# WixCA as another WiX would have it: its version as a text, and as the numbers beside it, which
# leave out the third part.
function New-WixLibrary([byte[]]$library, [string]$version) {
    $latin = [Text.Encoding]::Latin1
    $all = $latin.GetString($library)
    $was = $latin.GetString([Text.Encoding]::Unicode.GetBytes('3.11.2.4516'))
    $now = $latin.GetString([Text.Encoding]::Unicode.GetBytes($version))
    $numbers = $all.IndexOf($latin.GetString([byte[]](0xBD, 0x04, 0xEF, 0xFE)), [StringComparison]::Ordinal)
    if ($now.Length -ne $was.Length -or -not $all.Contains($was) -or $numbers -lt 0) { throw 'the WixCA of 1.0.544 is not the one this check knows' }
    $bytes = $latin.GetBytes($all.Replace($was, $now))
    $place = $numbers + 8
    foreach ($number in ([version]$version).Minor, ([version]$version).Major, 0, ([version]$version).Revision) {
        [BitConverter]::GetBytes([uint16]$number).CopyTo($bytes, $place)
        $place += 2
    }
    return , $bytes
}

if ($Part -contains '1') {
    Say '== part 1: the tables'
    # The question as it was first written: silence was read as a driver that has stopped.
    $careless = '$state = { $x = Get-CimInstance Win32_SystemDriver | Where-Object { $_.Name -eq ''wintun'' }; if ($x.Started) { ''running'' } else { ''stopped'' } }'
    Expect 'a question about the driver that takes silence for an answer' @(Get-AnswerProblems $careless) @("*'nothing at all' is read as 'stopped'*")

    if (-not $Msi) {
        $absent = @('property REBOOT*', 'property MSIRMSHUTDOWN*', 'property GhostlaneSweepScript*', 'property GhostlaneLeaveScript*', 'WixCA: 3.11.2*', 'EXE: carries another MSI')
        $absent += 'property ARPHELPLINK*', 'property ARPURLINFOABOUT*', 'property ARPURLUPDATEINFO*', 'property WixShellExecTarget*'
        $absent += 'action GhostlaneOpen: not there', 'tick: *', 'picture WixUI_Bmp_Dialog: not ours', 'picture WixUI_Bmp_Banner: not ours'
        $absent += 'folder: the Next button*', 'folder: the package does not make it', 'folder: its rights are*'
        foreach ($name in @($steps.Keys) + 'GhostlaneFolder') { $absent += "action ${name}: not there", "place of ${name}: not there" }
        Expect 'the published 1.0.544' (Get-TableProblems $Previous $PreviousExe) $absent

        # The script refuses a package it does not know, and leaves the files as they were. Of this one it
        # knows all but the WiX, so it meets it with its own, with the last one that has the hole, and with
        # the first without it, which it has to finish.
        $library = Get-Binary $Previous 'WixCA'
        foreach ($wixVersion in '3.11.2.4516', '3.14.0.8606', '3.14.1.8722') {
            $wixFile = Join-Path $work "wixca-$wixVersion.dll"
            [IO.File]::WriteAllBytes($wixFile, (New-WixLibrary $library $wixVersion))
            $packed = New-Variant $Previous "wix-$wixVersion.msi" { param($db) $db.ReplaceBinary('WixCA', $wixFile) }
            $packedExe = Join-Path $work "wix-$wixVersion.exe"
            Copy-Item -LiteralPath $PreviousExe $packedExe
            $before = @(Get-FileHash $packed, $packedExe).Hash -join ' '
            $said = @(try { & (Join-Path $PSScriptRoot '../windows-msi.ps1') -Msi $packed -Exe $packedExe | Out-Null } catch { $_.Exception.Message })
            if ($wixVersion -eq '3.14.1.8722') {
                Report "windows-msi.ps1 finishes 1.0.544 with WiX $wixVersion" $said
                Report 'the tables it wrote' (Get-TableProblems $packed $packedExe)
                Report 'the question about the driver it wrote' @(Get-AnswerProblems (Get-Property $packed 'GhostlaneSweepScript'))
            } else {
                Expect "windows-msi.ps1 on 1.0.544 with WiX $wixVersion" $said @("*WiX's library is $wixVersion*")
                Expect "the tables of 1.0.544 with WiX $wixVersion" (Get-TableProblems $packed $packedExe) @("WixCA: $wixVersion*")
                if ($said -match 'no step|not come before|is taken|there already|upgrade code|for the product|signed already') {
                    Fail "windows-msi.ps1 finds more wrong with 1.0.544 than its WiX: $said"
                }
                if ((@(Get-FileHash $packed, $packedExe).Hash -join ' ') -ne $before) { Fail "windows-msi.ps1 refused 1.0.544 with WiX $wixVersion and changed it" }
            }
            Remove-Item -LiteralPath $packed, $packedExe, $wixFile -Force
        }
    }

    if ($Msi) {
        Report 'the tables of the installers' (Get-TableProblems $Msi $Exe)
        Report 'the question about the driver' @(Get-AnswerProblems (Get-Property $Msi 'GhostlaneSweepScript'))

        $variant = New-Variant $Msi 'names-the-folder.msi' {
            param($db)
            $db.Run('UPDATE `CustomAction` SET `Target` = ? WHERE `Action` = ?', '"[INSTALLDIR]Ghostlane.exe" --leave', 'GhostlaneSetLeave')
        }
        # One byte of the carried package: found by the first bytes of every MSI.
        $bytes = [IO.File]::ReadAllBytes($Exe)
        $start = [Text.Encoding]::Latin1.GetString($bytes).IndexOf([Text.Encoding]::Latin1.GetString([byte[]](0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)), [StringComparison]::Ordinal)
        if ($start -lt 0) { throw 'the EXE holds no MSI' }
        $bytes[$start + 5000000] = $bytes[$start + 5000000] -bxor 1
        $changed = Join-Path $work 'one-byte.exe'
        [IO.File]::WriteAllBytes($changed, $bytes)
        $bytes = $null
        $found = Get-TableProblems $variant $changed
        Expect 'a step that starts a program of the app' $found @('action GhostlaneSetLeave: is*', 'names: GhostlaneSetLeave names*')
        Expect 'one other byte in the package of the EXE' (Get-TableProblems $Msi $changed) @('EXE: carries another MSI')
        Remove-Item $variant, $changed -Force
    }
}

# ---------------------------------------------------------------- part 2
$number = 0
function Invoke-Installer([string]$what, [string]$program, [string]$arguments, [int]$seconds = 900) {
    $script:number++
    $log = Join-Path $logs ('{0:d2}-{1}.log' -f $script:number, ($what -replace '[^A-Za-z0-9.]+', '-'))
    # Told not to restart, it answers 3010 instead: 1.0.544 has no word of its own on that, and a
    # restart would take the machine and what the check said with it. Part 1 holds the new package to its.
    $process = Start-Process -FilePath $program -ArgumentList "$arguments /qn /norestart /l*v `"$log`"" -PassThru
    # Without it the exit code is lost with the process.
    $null = $process.Handle
    if (-not $process.WaitForExit($seconds * 1000)) {
        Show-Log $log
        throw "$what did not end within $seconds s"
    }
    $code = $process.ExitCode
    Say "     ${what}: $code"
    if (Test-Path -LiteralPath $log) {
        # What the step of the system says at its end.
        Select-String -LiteralPath $log -Pattern 'QuietExec\w*:\s+Ghostlane: ' | ForEach-Object { Say "     $($_.Line.Trim())" }
        if ($code -ne 0) { Show-Log $log }
    }
    return [pscustomobject]@{ Code = $code; Log = $log }
}
function Show-Log([string]$log) {
    if (-not (Test-Path -LiteralPath $log)) { Say "(no log at $log)"; return }
    Write-Host "::group::$(Split-Path -Leaf $log)"
    $lines = @(Get-Content -LiteralPath $log)
    # The steps of ours and what went wrong, then the end.
    $lines | Select-String -Pattern 'Ghostlane(Set)?(Sweep|Leave)|WixQuietExec|RestartManager|return value 3|\berror\b|reboot' | Select-Object -First 200 | ForEach-Object { Write-Host $_.Line }
    Write-Host '...'
    $lines | Select-Object -Last 120 | ForEach-Object { Write-Host $_ }
    Write-Host '::endgroup::'
}

function Get-Programs([string]$msiFile) {
    $folder = Join-Path $work "unpacked-$([Guid]::NewGuid())"
    $run = Invoke-Installer 'unpack' "$system\msiexec.exe" "/a `"$msiFile`" TARGETDIR=`"$folder`""
    if ($run.Code -ne 0) { throw "msiexec could not unpack ${msiFile}: $($run.Code)" }
    $app = @(Get-ChildItem -LiteralPath $folder -Recurse -Filter 'Ghostlane.exe')
    if ($app.Count -ne 1) { throw "$msiFile holds $($app.Count) Ghostlane.exe" }
    $root = $app[0].DirectoryName
    $found = [Collections.Generic.List[GhostlaneInstaller.Program]]::new()
    foreach ($file in Get-ChildItem -LiteralPath $root -Recurse -File -Force) {
        # Compose writes a digest into the name of every jar.
        $name = $file.FullName.Substring($root.Length + 1) -replace '-[0-9a-f]{20,40}(?=\.jar$)', ''
        [GhostlaneInstaller.Program]::Find($name, [IO.File]::ReadAllBytes($file.FullName), $found)
    }
    $db = [GhostlaneInstaller.Database]::new($msiFile, $false)
    try {
        foreach ($table in 'Binary', 'Icon') {
            foreach ($row in $db.Rows("SELECT ``Name`` FROM ``$table``")) {
                [GhostlaneInstaller.Program]::Find("$table.$($row[0])", $db.Stream("SELECT ``Data`` FROM ``$table`` WHERE ``Name`` = ?", $row[0]), $found)
            }
        }
    } finally { $db.Dispose() }
    Remove-Item -LiteralPath $folder -Recurse -Force
    return $found.ToArray()
}

function Get-Signature([string]$name, [string]$file, [int]$size) {
    $signature = Get-AuthenticodeSignature -LiteralPath $file
    return [pscustomobject]@{
        Name      = $name
        # Windows also calls a file signed whose hash a catalogue of this machine names; a
        # package needs the signature inside the file.
        Carried   = $size -gt 0
        Status    = [string]$signature.Status
        Type      = [string]$signature.SignatureType
        Publisher = $(if ($signature.SignerCertificate) { $signature.SignerCertificate.GetNameInfo('SimpleName', $false) } else { '' })
        Stamped   = $null -ne $signature.TimeStamperCertificate
    }
}
function Get-Signatures($programs) {
    foreach ($program in $programs) {
        $file = Join-Path $work "program-$([Guid]::NewGuid()).dll"
        [IO.File]::WriteAllBytes($file, $program.Bytes)
        Get-Signature $program.Name $file ([GhostlaneInstaller.Program]::SignatureSize($program.Bytes))
        Remove-Item -LiteralPath $file -Force
    }
}
# Every program of ours, and what its version records have to say it is, asked of
# scripts/windows-version.py. Wintun and the Java runtime keep their makers' names.
function Get-NameProblems($programs, [string]$exeFile) {
    $ours = [ordered]@{
        'Ghostlane.exe'                                = 'Ghostlane'
        'app\desktopApp.jar!native/ghostlane-engine.exe' = 'Ghostlane engine'
        'app\desktopApp.jar!native/hev.exe'              = 'Ghostlane tunnel'
        'app\desktopApp.jar!native/ghostlane-ext.exe'    = 'Ghostlane module'
    }
    $tool = Join-Path $PSScriptRoot '../windows-version.py'
    $folder = Join-Path $work "named-$([Guid]::NewGuid())"
    foreach ($program in $programs) {
        if (-not $ours.Contains($program.Name)) { continue }
        $into = Join-Path $folder ([Guid]::NewGuid().ToString())
        New-Item -ItemType Directory $into | Out-Null
        $file = Join-Path $into ($program.Name -split '[\\/]')[-1]
        [IO.File]::WriteAllBytes($file, $program.Bytes)
        & python3 -I $tool check --file $file --description $ours[$program.Name]
    }
    & python3 -I $tool check --file $exeFile --description 'Ghostlane'
    Remove-Item -LiteralPath $folder -Recurse -Force -ErrorAction SilentlyContinue
    $global:LASTEXITCODE = 0
}
function Get-AllSignatures($programs, [string]$msiFile, [string]$exeFile) {
    Get-Signatures $programs
    Get-Signature 'the EXE' $exeFile ([GhostlaneInstaller.Program]::SignatureSize([IO.File]::ReadAllBytes($exeFile)))
    # An MSI has no header to ask; Windows reads its signature from a stream of its own.
    $signature = Get-Signature 'the MSI' $msiFile 1
    $signature.Carried = $signature.Status -ne 'NotSigned'
    $signature
}
function New-Jar([string]$file, [string]$entry, [byte[]]$content) {
    $archive = [IO.Compression.ZipFile]::Open($file, [IO.Compression.ZipArchiveMode]::Create)
    try {
        $stream = $archive.CreateEntry($entry).Open()
        try { $stream.Write($content, 0, $content.Length) } finally { $stream.Dispose() }
    } finally { $archive.Dispose() }
}
function Compare-Unsigned($signatures, [string[]]$expected) {
    $unsigned = @($signatures | Where-Object { -not $_.Carried } | ForEach-Object Name)
    foreach ($name in $unsigned) { if ($expected -cnotcontains $name) { "unsigned and not known to be: $name" } }
    foreach ($name in $expected) { if ($unsigned -cnotcontains $name) { "not among the unsigned programs: $name" } }
    foreach ($signature in $signatures) {
        if ($signature.Carried -and $signature.Status -ne 'Valid') { "the signature of $($signature.Name) is $($signature.Status)" }
    }
}

# What a run that signs has to find: nothing without a signature, and on each of $names our own,
# with a time stamp. The publisher is compared as release.yml does, without case.
function Get-SignedProblems($signatures, [string[]]$names, [string]$publisher) {
    Compare-Unsigned $signatures @()
    foreach ($name in $names) {
        $found = @($signatures | Where-Object Name -CEQ $name)
        if ($found.Count -ne 1) { "there are $($found.Count) of $name"; continue }
        if ($found[0].Type -ne 'Authenticode') { "Windows reads the signature of $name from $($found[0].Type)" }
        if ($found[0].Publisher -ne $publisher) { "$name is signed by another publisher" }
        if (-not $found[0].Stamped) { "the signature of $name has no time stamp" }
    }
}
# For the log, which is public. Our name stays out of it, also when the one to expect is spelled
# in another way than the certificate's: a file we sign is called ours whatever is on it, and
# Get-SignedProblems says when that is not true.
function Get-SignatureLine($signature, [string[]]$names, [string]$publisher) {
    if (-not $signature.Carried) { return "$($signature.Name): unsigned" }
    $signer = $signature.Publisher
    if ($names -ccontains $signature.Name -or $signer -eq $publisher) { $signer = 'ours' }
    return "$($signature.Name): $($signature.Status), $signer"
}
function New-Signature([string]$name, [hashtable]$but = @{}) {
    $made = @{ Name = $name; Carried = $true; Status = 'Valid'; Type = 'Authenticode'; Publisher = 'The Right Name'; Stamped = $true }
    foreach ($key in $but.Keys) { $made[$key] = $but[$key] }
    return [pscustomobject]$made
}
# The same program without its signature: the header no longer says where one is.
function Clear-Signature([byte[]]$program) {
    $header = [BitConverter]::ToInt32($program, 60) + 24
    $directories = $header + $(if ([BitConverter]::ToUInt16($program, $header) -eq 0x20b) { 112 } else { 96 })
    [Array]::Clear($program, $directories + 4 * 8, 8)
    return , $program
}

if ($Part -contains '2') {
    Say '== part 2: the signatures'
    # Signatures made up by hand, since no run that signs nothing meets a wrong one of ours.
    $made = @(
        New-Signature 'good.dll'
        New-Signature 'other.dll' @{ Publisher = 'Somebody Else' }
        New-Signature 'unstamped.dll' @{ Stamped = $false }
        New-Signature 'catalogue.dll' @{ Type = 'Catalog' }
        New-Signature 'broken.dll' @{ Status = 'HashMismatch' }
        New-Signature 'bare.dll' @{ Carried = $false; Status = 'NotSigned'; Type = 'None'; Publisher = ''; Stamped = $false }
    )
    Expect 'programs of ours with a wrong signature' @(Get-SignedProblems $made (@($made.Name) + 'absent.dll') 'the right name') @(
        'other.dll is signed by another publisher', 'the signature of unstamped.dll has no time stamp', 'Windows reads the signature of catalogue.dll from Catalog',
        'the signature of broken.dll is HashMismatch', 'unsigned and not known to be: bare.dll', 'there are 0 of absent.dll'
    )
    Report 'a right signature is let through, however the name to expect is spelled' @(Get-SignedProblems @($made[0]) @('good.dll') 'the right name')
    $lines = @(
        Get-SignatureLine $made[0] @('good.dll') 'The Right Name, spelled otherwise'
        Get-SignatureLine $made[0] @() 'the right name'
        Get-SignatureLine $made[1] @() 'the right name'
    )
    Expect "another vendor's signature" $lines @('other.dll: Valid, Somebody Else')
    if ($lines -like '*The Right Name*') { Fail 'the log names our publisher' }

    # By what it is, not by its name, and two archives deep.
    $jar = Join-Path $work 'planted.jar'
    $inner = Join-Path $work 'inner.jar'
    $holder = if ($Msi) { $Msi } else { $Previous }
    New-Jar $inner 'data/table.bin' (Clear-Signature (Get-Binary $holder 'JpCaDll'))
    New-Jar $jar 'lib/inner.jar' ([IO.File]::ReadAllBytes($inner))
    $found = [Collections.Generic.List[GhostlaneInstaller.Program]]::new()
    [GhostlaneInstaller.Program]::Find('app\planted.jar', [IO.File]::ReadAllBytes($jar), $found)
    Expect 'an unsigned program with another name in a jar of a jar' @(Compare-Unsigned @(Get-Signatures $found) @()) @('unsigned and not known to be: app\planted.jar!lib/inner.jar!data/table.bin')

    if (-not $Msi) {
        $jna = 'app\jna-5.19.1.jar!com/sun/jna'
        $known = @(
            'Ghostlane.exe', 'app\skiko-windows-x64.dll', 'app\desktopApp.jar!native/ghostlane-engine.exe', 'app\desktopApp.jar!native/ghostlane-ext.exe',
            'app\desktopApp.jar!native/hev.exe', "$jna/win32-x86/jnidispatch.dll", "$jna/win32-x86-64/jnidispatch.dll", "$jna/win32-aarch64/jnidispatch.dll",
            'Binary.JpCaDll', 'Icon.JpARPPRODUCTICON', 'the MSI', 'the EXE'
        )
        $programs = @(Get-Programs $Previous)
        Expect "the names of 1.0.544's programs" @(Get-NameProblems $programs $PreviousExe) @(
            'Ghostlane.exe, language *: names openjdk', '*.exe, language *: names eclipse', 'ghostlane-engine.exe has no version record', 'hev.exe has no version record'
        )
        $signatures = @(Get-AllSignatures $programs $Previous $PreviousExe)
        Report 'the unsigned programs of 1.0.544 are the known ones' @(Compare-Unsigned $signatures $known)
    } else {
        $programs = @(Get-Programs $Msi)
        Report 'every program of ours says it is Ghostlane' @(Get-NameProblems $programs $Exe)
        $signatures = @(Get-AllSignatures $programs $Msi $Exe)
        # Every program that comes to the package without a signature. A run that signs has
        # put ours on each of them.
        $ours = @(
            'Ghostlane.exe', 'app\skiko-windows-x64.dll', 'app\jnidispatch.dll', 'app\desktopApp.jar!native/ghostlane-engine.exe',
            'app\desktopApp.jar!native/hev.exe', 'Binary.JpCaDll', 'Icon.JpARPPRODUCTICON', 'the MSI', 'the EXE'
        )
        $module = 'app\desktopApp.jar!native/ghostlane-ext.exe'
        if ($signatures.Name -ccontains $module) { $ours += $module }
        foreach ($signature in $signatures) { Say "     $(Get-SignatureLine $signature $ours $Publisher)" }
        if ($Signed) { Report 'every program is signed' @(Get-SignedProblems $signatures $ours $Publisher) }
        else { Report 'the unsigned programs are the ones a signed run signs' @(Compare-Unsigned $signatures $ours) }
    }
}

# ---------------------------------------------------------------- parts 3 to 5
$runtime = Join-Path $env:ProgramFiles 'Ghostlane Runtime'
$data = Join-Path $env:APPDATA 'Olcbox'
$journal = Join-Path $data 'windows-proxy.json'
$settings = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings'
$ourPac = 'http://127.0.0.1:10809/proxy.pac'
$foreignPac = 'http://corp.example/wpad.pac'
$folder = Join-Path $env:SystemDrive 'Installer Check'
# The folder a person names, one that is theirs and holds something already, and the app's own in it.
$asked = Join-Path $folder 'Programs of mine'
$chosen = Join-Path $asked 'Ghostlane'
$standard = Join-Path $env:ProgramFiles 'Ghostlane'
$temporary = Join-Path $env:LOCALAPPDATA 'Temp'
$schemes = 'ghostlane', 'proofkit'

# The code of a product as Windows Installer writes it into the registry: the
# characters of each group turned round.
function Get-Packed([string]$code) {
    $hex = $code -replace '[{}-]', ''
    $packed = ''
    foreach ($group in @(@(0, 8), @(8, 4), @(12, 4))) {
        $part = $hex.Substring($group[0], $group[1]).ToCharArray()
        [Array]::Reverse($part)
        $packed += -join $part
    }
    for ($i = 16; $i -lt 32; $i += 2) { $packed += "$($hex[$i + 1])$($hex[$i])" }
    return $packed
}

function Get-ProxyLines {
    $key = Get-Item -LiteralPath $settings
    foreach ($name in 'ProxyEnable', 'AutoConfigURL') {
        $value = $key.GetValue($name, $null, 'DoNotExpandEnvironmentNames')
        if ($null -eq $value) { "proxy: $name is not set" } else { "proxy: $name = $value ($($key.GetValueKind($name)))" }
    }
}
function Set-Proxy([int]$enable, [string]$pac) {
    New-ItemProperty -LiteralPath $settings -Name ProxyEnable -PropertyType DWord -Value $enable -Force | Out-Null
    New-ItemProperty -LiteralPath $settings -Name AutoConfigURL -PropertyType String -Value $pac -Force | Out-Null
}

# Places where nothing new may be, whoever made it; and places that change by the
# minute, where only a name of ours counts.
function Get-Snapshot([string[]]$codes) {
    $entries = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    $words = @('ghostlane', 'olcbox', 'proofkit', 'wintun', 'hev.exe', $folder) + $codes + @($codes | ForEach-Object { Get-Packed $_ })
    $option = [IO.EnumerationOptions]::new()
    $option.IgnoreInaccessible = $true
    $option.AttributesToSkip = [IO.FileAttributes]::ReparsePoint
    $option.RecurseSubdirectories = $true
    foreach ($place in @(
            @($env:ProgramFiles, 1), @(${env:ProgramFiles(x86)}, 1), @($env:APPDATA, 0), @($folder, 9),
            @("$env:ProgramData\Microsoft\Windows\Start Menu", 9), @("$env:APPDATA\Microsoft\Windows\Start Menu", 9),
            @("$env:PUBLIC\Desktop", 9), @([Environment]::GetFolderPath('Desktop'), 9),
            @("$system\drivers", 0), @("$env:SystemRoot\Installer", 0))) {
        if (-not (Test-Path -LiteralPath $place[0])) { continue }
        $option.MaxRecursionDepth = $place[1]
        foreach ($entry in [IO.Directory]::EnumerateFileSystemEntries($place[0], '*', $option)) { [void]$entries.Add($entry) }
    }
    $option.MaxRecursionDepth = 0
    foreach ($entry in [IO.Directory]::EnumerateFileSystemEntries("$env:SystemRoot\INF", 'oem*.inf', $option)) { [void]$entries.Add($entry) }
    foreach ($place in $env:ProgramData, $env:LOCALAPPDATA, "$system\config\systemprofile\AppData", "$env:SystemRoot\Temp") {
        if (-not (Test-Path -LiteralPath $place)) { continue }
        foreach ($entry in [GhostlaneInstaller.Search]::Files($place, [string[]]$words)) { [void]$entries.Add($entry) }
    }
    foreach ($place in @(@('LocalMachine', 'SOFTWARE'), @('CurrentUser', 'Software'), @('LocalMachine', 'SYSTEM\CurrentControlSet\Services'))) {
        foreach ($entry in [GhostlaneInstaller.Search]::Registry([Microsoft.Win32.RegistryHive]$place[0], $place[1], [string[]]$words)) { [void]$entries.Add($entry) }
    }
    foreach ($rule in @(Get-NetFirewallRule -Name 'Ghostlane*' -ErrorAction SilentlyContinue)) { [void]$entries.Add("firewall rule $($rule.Name)") }
    foreach ($rule in @(Get-DnsClientNrptRule)) { [void]$entries.Add("name rule $($rule.DisplayName)") }
    foreach ($package in Get-WintunPackages) { [void]$entries.Add("driver package wintun.inf ($package)") }
    foreach ($line in Get-ProxyLines) { [void]$entries.Add($line) }
    # What Windows does at the next start, because it could not now.
    $later = (Get-ItemProperty -LiteralPath 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager' -ErrorAction SilentlyContinue).PendingFileRenameOperations
    foreach ($line in @($later)) {
        foreach ($word in $words) { if ($line -and $line.Contains($word, [StringComparison]::OrdinalIgnoreCase)) { [void]$entries.Add("waits for a restart: $line"); break } }
    }
    return , $entries
}
function Get-WintunPackages {
    # A block of lines for each package, in the language of the machine: only the file names are read.
    $text = & "$system\pnputil.exe" /enum-drivers | Out-String
    foreach ($block in $text -split '(?:\r?\n){2,}') {
        if ($block -match 'wintun\.inf' -and $block -match '\boem\d+\.inf\b') { $Matches[0] }
    }
}

# Records Windows keeps for itself about every program it ran or every network it
# saw. No installer owns them and none may delete them.
$windowsOwn = [ordered]@{
    '\\MuiCache\b'                          = 'the names the Explorer showed'
    '\\Services\\bam\\State\\UserSettings\\' = 'when a program last ran'
    '\\AppCompatFlags\\'                    = 'the compatibility record of programs'
    '\\NetworkList\\'                       = 'the networks this machine saw'
    '\\RestartManager\\'                    = 'the sessions of the Restart Manager'
    '\\Microsoft\\Tracing\\'                = 'the trace switches of a program that used the network'
    '\\RADAR\\'                             = 'the leak watcher'
    '\\Direct3D\\MostRecentApplication'     = 'the last program that drew'
    '\\PnpLockdownFiles'                    = 'the drivers Windows guards'
    '\\Windows\\WER\\'                      = 'error reports'
    '\\CapabilityAccessManager\\'           = 'what a program asked for'
    '\\CurrentVersion\\UFH\\SHC\b'          = 'the shortcuts the Start menu showed'
    '\\CloudStore\\Store\\Cache\\.*\$\$windows\.data\.unifiedtile\.' = 'the tiles the Start menu showed'
    '\\Program Files\\WindowsApps\\'         = 'an app of the Store that Windows updated meanwhile'
    # The app never names this folder: the Firefox of GitHub's image starts its own tasks.
    '\\AppData\\Roaming\\Mozilla(\\|$)'     = 'the Firefox of this machine'
}
function Get-Changes($before, $after) {
    foreach ($entry in $after) {
        if ($before.Contains($entry) -or $entry.StartsWith('proxy: ')) { continue }
        if ($entry -ieq $data) { continue }
        $reason = $windowsOwn.Keys | Where-Object { $entry -match $_ } | Select-Object -First 1
        if ($reason) { Say "     not ours, $($windowsOwn[$reason]): $entry" } else { "left behind: $entry" }
    }
    foreach ($entry in $before) {
        if ($entry.StartsWith('proxy: ') -and -not $after.Contains($entry)) { "the person had '$entry' and now: $(@($after | Where-Object { $_.StartsWith('proxy: ') }) -join ', ')" }
    }
}

function Get-Running([string]$below) {
    # Asked once: a program that ends between two questions has no path at the second.
    @(Get-Process | Where-Object { $path = $_.Path; $path -and $path.StartsWith("$below\", [StringComparison]::OrdinalIgnoreCase) })
}
function Stop-Running([string[]]$folders) {
    foreach ($place in $folders) {
        $running = @(Get-Running $place)
        if (-not $running.Count) { continue }
        $running | Stop-Process -Force -ErrorAction SilentlyContinue
        $running | Wait-Process -Timeout 30 -ErrorAction SilentlyContinue
    }
}
function Wait-For([string]$what, [int]$seconds, [scriptblock]$test) {
    $end = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $end) {
        if (& $test) { return }
        Start-Sleep -Milliseconds 500
    }
    throw "waited $seconds s for $what"
}
function Get-LinkCommand([string]$scheme) {
    $key = Get-Item -LiteralPath "HKCU:\Software\Classes\$scheme\shell\open\command" -ErrorAction SilentlyContinue
    if ($key) { return [string]$key.GetValue('') }
    return ''
}
function Get-Installed {
    @(Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*', 'HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*' -ErrorAction SilentlyContinue |
            Where-Object { $_.PSObject.Properties['DisplayName'] -and $_.DisplayName -eq 'Ghostlane' })
}

# Everybody but the system and the administrators only reads in a folder and starts what is there.
function Get-FolderProblems([string]$place) {
    # The last number is reading and starting as Windows writes them for what is made later.
    $reads = [int][Security.AccessControl.FileSystemRights]'ReadAndExecute, Synchronize' -bor 0xA0000000
    $seen = @{}
    foreach ($entry in @(Get-Item -LiteralPath $place -Force) + @(Get-ChildItem -LiteralPath $place -Recurse -Force)) {
        $acl = Get-Acl -LiteralPath $entry.FullName
        $owner = $acl.GetOwner([Security.Principal.SecurityIdentifier]).Value
        $may = @(foreach ($rule in $acl.GetAccessRules($true, $true, [Security.Principal.SecurityIdentifier])) {
                $who = $rule.IdentityReference.Value
                # Trusted Installer is Windows itself; the maker of a file (S-1-3-0) can only be one who may make it.
                if ($rule.AccessControlType -ne 'Allow' -or $who -in 'S-1-5-18', 'S-1-5-32-544', 'S-1-3-0' -or $who -like 'S-1-5-80-956008885-*') { continue }
                if ([int]$rule.FileSystemRights -band -bnot $reads) { "$who may write" }
            })
        if ($owner -notin 'S-1-5-18', 'S-1-5-32-544') { $may += "$owner owns it" }
        # One line for each fault, with the first place that has it.
        foreach ($fault in $may) { if (-not $seen.ContainsKey($fault)) { $seen[$fault] = $true; "not closed: $fault, $($entry.FullName)" } }
    }
}

# Back to a machine that never saw the app, whatever a planted fault left.
function Reset-Machine {
    Stop-Running @($chosen, $standard, $runtime, $data)
    if ($script:child) { Stop-Process -Id $script:child -Force -ErrorAction SilentlyContinue; $script:child = $null }
    foreach ($entry in Get-Installed) {
        [void](Invoke-Installer 'clean up' "$system\msiexec.exe" "/x $($entry.PSChildName) REBOOT=ReallySuppress")
    }
    Get-NetFirewallRule -Name 'Ghostlane*' -ErrorAction SilentlyContinue | Remove-NetFirewallRule
    Get-DnsClientNrptRule | Where-Object DisplayName -EQ 'Ghostlane-DNS' | ForEach-Object { Remove-DnsClientNrptRule -Name $_.Name -Force }
    foreach ($package in Get-WintunPackages) { & "$system\pnputil.exe" /delete-driver $package /uninstall /force | Out-Null }
    if (Test-Path -LiteralPath 'HKLM:\SYSTEM\CurrentControlSet\Services\wintun') {
        # Deleted while it runs, it would be in the way of the next case.
        Wait-For 'the driver to stop' 60 { -not (Get-CimInstance Win32_SystemDriver -Filter "Name = 'wintun'").Started }
        & "$system\sc.exe" delete wintun | Out-Null
    }
    # A link goes as a link, before anything is deleted by folder.
    if (Test-Path -LiteralPath $data) {
        Get-ChildItem -LiteralPath $data -Recurse -Force -Attributes ReparsePoint | ForEach-Object { [IO.Directory]::Delete($_.FullName) }
    }
    foreach ($entry in @(Get-ChildItem -LiteralPath $temporary -Filter 'ghostlane-engine-*' -Directory -Force)) {
        if ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) { [IO.Directory]::Delete($entry.FullName) }
        else { Remove-Item -LiteralPath $entry.FullName -Recurse -Force }
    }
    foreach ($path in @($runtime, $data, $folder, "$system\drivers\wintun.sys", 'HKLM:\SYSTEM\CurrentControlSet\Services\EventLog\System\wintun') + @($schemes | ForEach-Object { "HKCU:\Software\Classes\$_" })) {
        if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path -Recurse -Force -ErrorAction SilentlyContinue }
    }
    New-Item -ItemType Directory -Force $folder | Out-Null
    Set-Proxy 1 $foreignPac
    $global:LASTEXITCODE = 0
}

# The real program, until it did what it does at every start: write its links, take its
# lock and put back the proxy of a run that was killed. What an earlier start left of the
# first two is deleted first, or it would answer for this one. The journal is laid for the
# third: one that a case lays while the app still starts is taken by the app, and the
# installer is blamed for it.
function Start-App([string]$place) {
    foreach ($path in @($schemes | ForEach-Object { "HKCU:\Software\Classes\$_" }) + @(Join-Path $data 'instance.lock')) {
        if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path -Recurse -Force }
    }
    Write-Journal $foreignPac 1
    $program = Join-Path $place 'Ghostlane.exe'
    $output = Join-Path $logs "app-$([Guid]::NewGuid())"
    $started = Start-Process -FilePath $program -PassThru -RedirectStandardOutput "$output.out" -RedirectStandardError "$output.err"
    try {
        Wait-For 'the app to register its links' 240 {
            if ($started.HasExited) { throw "the app ended with $($started.ExitCode) before it registered its links" }
            @($schemes | Where-Object { (Get-LinkCommand $_) -ine "`"$program`" `"%1`"" }).Count -eq 0
        }
        Wait-For 'the app to hold its lock' 60 { Test-Path -LiteralPath (Join-Path $data 'instance.lock') }
        Wait-For 'the app to put back the proxy of a killed run' 60 { -not (Test-Path -LiteralPath $journal) }
    } catch {
        Get-Content -LiteralPath "$output.out", "$output.err" -Tail 60 -ErrorAction SilentlyContinue | Out-Host
        throw
    }
}
# The library that links Java to Windows is the signed one of the app's folder. Unpacked
# from the jar, it would run from a folder the person can write.
function Get-LoaderProblems([string]$place) {
    $modules = @(Get-Running $place | ForEach-Object { $_.Modules } | Where-Object { $_ } | ForEach-Object FileName)
    if ($modules -inotcontains (Join-Path $place 'app\jnidispatch.dll')) { 'the running app does not hold app\jnidispatch.dll' }
    foreach ($module in @($modules | Where-Object { $_ -match '\\Local\\Temp\\' })) { "the running app holds $module" }
}

function Expand-FromJar([string]$place, [string]$name, [string]$target) {
    $jar = @(Get-ChildItem -LiteralPath (Join-Path $place 'app') -Filter 'desktopApp-*.jar')
    if ($jar.Count -ne 1) { throw "$place holds $($jar.Count) desktopApp jars" }
    $archive = [IO.Compression.ZipFile]::OpenRead($jar[0].FullName)
    try { [IO.Compression.ZipFileExtensions]::ExtractToFile($archive.GetEntry("native/$name"), $target, $true) } finally { $archive.Dispose() }
}
# The folder of the elevated app, as WindowsSecureDir makes it.
function Add-Runtime([string]$place) {
    New-Item -ItemType Directory -Force $runtime | Out-Null
    & "$system\icacls.exe" $runtime /inheritance:r /grant:r '*S-1-5-18:(OI)(CI)F' '*S-1-5-32-544:(OI)(CI)F' | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "icacls: $LASTEXITCODE" }
    foreach ($name in 'hev.exe', 'wintun.dll', 'ghostlane-engine.exe') { Expand-FromJar $place $name (Join-Path $runtime $name) }
    Set-Content -LiteralPath (Join-Path $runtime 'witness.txt') -Value 'planted by the check'
}
function Write-Journal([string]$pac, [int]$enable) {
    New-Item -ItemType Directory -Force $data | Out-Null
    $value = [ordered]@{ ProxyEnable = [ordered]@{ type = 'REG_DWORD'; data = "0x$enable" }; AutoConfigURL = [ordered]@{ type = 'REG_SZ'; data = $pac } }
    [IO.File]::WriteAllText($journal, ($value | ConvertTo-Json -Compress))
}
# Everything a connected app has outside its folder when it is closed without a chance
# to tidy up. The names are the ones the code uses; the rules reach no real address.
function Add-Traces([string]$place, [string]$proxy) {
    Add-Runtime $place
    $config = Join-Path $runtime 'hev.yml'
    Set-Content -LiteralPath $config -Value @'
tunnel:
  name: Ghostlane-Tun
  mtu: 1500
  ipv4: 198.18.0.1

socks5:
  address: 127.0.0.1
  port: 10999
  udp: 'udp'

misc:
  log-file: stderr
  log-level: warn
'@
    # Really run: the driver, its service and its adapter are made by Windows and cannot be planted.
    [void](Start-Process -FilePath (Join-Path $runtime 'hev.exe') -ArgumentList "`"$config`"" -WorkingDirectory $runtime -WindowStyle Hidden -PassThru)
    Wait-For 'the adapter of hev' 90 { [bool](Get-NetAdapter -Name 'Ghostlane-Tun' -ErrorAction SilentlyContinue | Where-Object Status -EQ 'Up') }
    if (-not @(Get-WintunPackages).Count) { throw 'hev made its adapter and Windows names no Wintun package' }
    New-NetFirewallRule -Name 'Ghostlane-DNS-Cache-UDP-4' -DisplayName 'Ghostlane DNS guard (UDP, IPv4)' -Group 'Ghostlane DNS guard' -Direction Outbound -Action Block -Protocol UDP -RemotePort 53, 853 -RemoteAddress 203.0.113.1 | Out-Null
    New-NetFirewallRule -Name "Ghostlane-LAN-$([Guid]::NewGuid())" -DisplayName 'Ghostlane LAN SOCKS5' -Direction Inbound -Action Allow -Protocol TCP -LocalPort 10808 -RemoteAddress LocalSubnet -Profile Private -Program (Join-Path $runtime 'ghostlane-engine.exe') | Out-Null
    Add-DnsClientNrptRule -Namespace '.installer-check.invalid' -NameServers 1.1.1.1 -DisplayName 'Ghostlane-DNS' | Out-Null

    Set-Content -LiteralPath (Join-Path $data 'list-of-the-check.json') -Value '{"kept":true}'
    $bin = Join-Path $data 'bin'
    $updates = Join-Path $data 'updates'
    New-Item -ItemType Directory -Force $bin, $updates | Out-Null
    foreach ($name in 'sing-box.exe', 'olcrtc-windows-amd64.dll', 'native-1.tmp') { Set-Content -LiteralPath (Join-Path $bin $name) -Value 'planted' }
    foreach ($name in 'Ghostlane-1.0.1-windows-amd64.msi', 'Ghostlane-1.0.2-windows-amd64.exe.part') { Set-Content -LiteralPath (Join-Path $updates $name) -Value 'planted' }
    # Where the engine reads its session from: only an app that lives deletes it.
    $session = Join-Path $temporary 'ghostlane-engine-1234567890'
    New-Item -ItemType Directory -Force $session | Out-Null
    Set-Content -LiteralPath (Join-Path $session 'session.json') -Value '{"planted":true}'
    if ($proxy -eq 'ours') {
        Write-Journal $foreignPac 1
        Set-Proxy 0 $ourPac
    } else {
        # The journal of a run long gone: the person has set something else since.
        Write-Journal 'http://old.example/wpad.pac' 0
    }
}
# An engine that runs from the person's folder, as in an app without administrator rights:
# the shell under its name, waiting.
function Start-Engine {
    $engine = Join-Path $data 'bin\ghostlane-engine.exe'
    Copy-Item -LiteralPath "$system\cmd.exe" -Destination $engine -Force
    $started = Start-Process -FilePath $engine -ArgumentList '/d /c ping.exe -n 1800 127.0.0.1 > nul' -WindowStyle Hidden -PassThru
    Wait-For 'the engine to wait' 30 {
        $script:child = (Get-CimInstance Win32_Process -Filter "ParentProcessId = $($started.Id) AND Name = 'PING.EXE'" | Select-Object -First 1).ProcessId
        [bool]$script:child
    }
}

# One removal, from a clean machine to a clean machine. Returns what is wrong after it.
#   $app    running, hung (its programs are suspended), stopped, or gone (it and the runtime folder deleted by hand)
#   $proxy  ours or foreign
function Invoke-Removal([string]$package, [string]$app = 'running', [string]$proxy = 'ours', [switch]$Links, [switch]$AsSystem, [switch]$Show) {
    Reset-Machine
    $code = Get-Property $package 'ProductCode'
    New-Item -ItemType Directory -Force $asked | Out-Null
    $theirs = Join-Path $asked 'something of mine.txt'
    Set-Content -LiteralPath $theirs -Value 'mine'
    & "$system\icacls.exe" $asked /grant '*S-1-5-32-545:(OI)(CI)M' | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "icacls: $LASTEXITCODE" }
    $open = @($asked, $theirs | ForEach-Object { (Get-Acl -LiteralPath $_).Sddl }) -join ' '
    $before = Get-Snapshot @($code)
    $problems = [Collections.Generic.List[string]]::new()
    # 1.0.544 puts itself right into the folder it is told.
    $told = if ($package -eq $Previous) { $chosen } else { $asked }
    $run = Invoke-Installer 'install' "$system\msiexec.exe" "/i `"$package`" INSTALLDIR=`"$told`""
    if ($run.Code -ne 0) { $problems.Add("the installation ended with $($run.Code)"); return $problems.ToArray() }
    if (-not (Test-Path -LiteralPath (Join-Path $chosen 'Ghostlane.exe'))) { $problems.Add("the app is not in a folder of its own: $(@(Get-ChildItem -LiteralPath $asked -Name) -join ', ')"); return $problems.ToArray() }
    foreach ($problem in @(Get-FolderProblems $chosen)) { $problems.Add($problem) }
    if ((@($asked, $theirs | ForEach-Object { (Get-Acl -LiteralPath $_).Sddl }) -join ' ') -cne $open) { $problems.Add("the rights of the person's own folder are other ones") }
    Start-App $chosen
    if ($package -ne $Previous) { foreach ($problem in @(Get-LoaderProblems $chosen)) { $problems.Add($problem) } }
    if ($app -in 'stopped', 'gone') { Stop-Running @($chosen) }
    Add-Traces $chosen $proxy
    if (-not $Links) { Start-Engine }

    $outside = Join-Path $work 'outside'
    $behindLinks = 'bin\hev.exe', 'bin\sing-box.exe', 'updates\Ghostlane-1.0.3-windows-amd64.msi', 'session\session.json'
    if ($Links) {
        # Files with the app's own names that are not in the app's folder.
        Remove-Item -LiteralPath $outside -Recurse -Force -ErrorAction SilentlyContinue
        New-Item -ItemType Directory (Join-Path $outside 'bin'), (Join-Path $outside 'updates'), (Join-Path $outside 'session') | Out-Null
        foreach ($name in $behindLinks) { Set-Content -LiteralPath (Join-Path $outside $name) -Value 'not the app''s' }
        Remove-Item -LiteralPath (Join-Path $data 'bin') -Recurse -Force
        New-Item -ItemType Junction -Path (Join-Path $data 'bin') -Target (Join-Path $outside 'bin') | Out-Null
        New-Item -ItemType Junction -Path (Join-Path $data 'updates\Ghostlane-1.0.4-windows-amd64.msi') -Target (Join-Path $outside 'updates') | Out-Null
        New-Item -ItemType Junction -Path (Join-Path $temporary 'ghostlane-engine-link') -Target (Join-Path $outside 'session') | Out-Null
    }
    if ($Show) {
        # A check that compares two lists shows here that it sees each thing it is about.
        Expect 'the traces of a connected app' @(Get-Changes $before (Get-Snapshot @($code))) @(
            "*$runtime", '*Classes\ghostlane', '*Classes\proofkit', '*driver package wintun.inf*', '*\drivers\wintun.sys', '*\Services\wintun',
            '*firewall rule Ghostlane-DNS-*', '*firewall rule Ghostlane-LAN-*', '*name rule Ghostlane-DNS', "*and now: *$ourPac*", "*$chosen", '*Start Menu*Ghostlane*', '*\Uninstall\*',
            '*\ghostlane-engine-*\session.json'
        )
    }
    if ($app -eq 'hung') { foreach ($process in Get-Running $chosen) { [GhostlaneInstaller.Processes]::Suspend($process.Id) } }
    if ($app -eq 'gone') {
        Stop-Running @($runtime)
        # Windows holds the file of a program for a moment after its end.
        Wait-For 'the runtime folder to be deleted' 30 {
            Remove-Item -LiteralPath $runtime -Recurse -Force -ErrorAction SilentlyContinue
            -not (Test-Path -LiteralPath $runtime)
        }
        Remove-Item -LiteralPath (Join-Path $chosen 'Ghostlane.exe') -Force
    }

    if ($AsSystem) {
        $log = Join-Path $logs 'remove-as-system.log'
        Register-CimIndicationEvent -ClassName Win32_ProcessStartTrace -SourceIdentifier starts
        $task = 'Installer check removal'
        try {
            Register-ScheduledTask -TaskName $task -User 'NT AUTHORITY\SYSTEM' -RunLevel Highest -Action (New-ScheduledTaskAction -Execute "$system\msiexec.exe" -Argument "/x $code /qn /norestart /l*v `"$log`"") | Out-Null
            Start-ScheduledTask -TaskName $task
            Start-Sleep -Seconds 3
            Wait-For 'the removal by the system' 900 { (Get-ScheduledTask -TaskName $task).State -ne 'Running' }
            $result = (Get-ScheduledTaskInfo -TaskName $task).LastTaskResult
        } finally {
            Unregister-ScheduledTask -TaskName $task -Confirm:$false -ErrorAction SilentlyContinue
            Unregister-Event -SourceIdentifier starts
        }
        Start-Sleep -Seconds 2
        $names = @(Get-Event -SourceIdentifier starts -ErrorAction SilentlyContinue | ForEach-Object { $_.SourceEventArgs.NewEvent.ProcessName })
        Get-Event -SourceIdentifier starts -ErrorAction SilentlyContinue | Remove-Event
        if ($names -inotcontains 'msiexec.exe') { $problems.Add('the watch over starting programs saw no msiexec, so it says nothing') }
        foreach ($name in @($names | Where-Object { $_ -in 'Ghostlane.exe', 'hev.exe', 'ghostlane-engine.exe' } | Select-Object -Unique)) { $problems.Add("the removal started $name") }
        if ($result -ne 0) { $problems.Add("the removal ended with $result"); Show-Log $log }
    } else {
        $run = Invoke-Installer 'remove' "$system\msiexec.exe" "/x $code"
        $log = $run.Log
        if ($run.Code -ne 0) { $problems.Add("the removal ended with $($run.Code)") }
    }

    $changes = @(Get-Changes $before (Get-Snapshot @($code)))
    # Without the folder there is no library to take the driver away with.
    if ($app -eq 'gone') { $changes = @($changes | Where-Object { $_ -notmatch 'wintun|\\oem\d+\.(inf|pnf)$' }) }
    # Started by the system, the step of the person is the system's own: it finds nothing of theirs.
    if ($AsSystem) { $changes = @($changes | Where-Object { $_ -notmatch 'HKEY_CURRENT_USER|proxy: |\\Temp\\ghostlane-engine-' }) }
    foreach ($change in $changes) { $problems.Add($change) }
    if ((Get-Content -LiteralPath $theirs -Raw -ErrorAction SilentlyContinue) -notmatch '^mine') { $problems.Add("the person's own file beside the app is gone") }
    if (-not (Test-Path -LiteralPath (Join-Path $data 'list-of-the-check.json'))) { $problems.Add("the person's list is gone") }
    if (-not $AsSystem) {
        foreach ($process in Get-Running $data) { $problems.Add("still running: $($process.Path)") }
        if (Test-Path -LiteralPath $journal) { $problems.Add('the journal of the proxy is still there') }
        if (-not $Links) {
            foreach ($name in 'bin', 'updates') { if (Test-Path -LiteralPath (Join-Path $data $name)) { $problems.Add("$name of the person's folder is still there") } }
        }
    }
    if ($Links) {
        foreach ($name in $behindLinks) {
            if (-not (Test-Path -LiteralPath (Join-Path $outside $name))) { $problems.Add("a file behind a link is gone: $name") }
        }
        if (Test-Path -LiteralPath (Join-Path $data 'updates\Ghostlane-1.0.1-windows-amd64.msi')) { $problems.Add('an update beside the link is still there') }
    }
    if ($problems.Count) { Show-Log $log }
    return $problems.ToArray()
}

# A removal that breaks off is a problem of its own case: the cases after it still run.
function Test-Removal([string]$package, [string]$app = 'running', [string]$proxy = 'ours', [switch]$Links, [switch]$AsSystem, [switch]$Show) {
    try { Invoke-Removal @PSBoundParameters }
    catch { "the case broke off at line $($_.InvocationInfo.ScriptLineNumber): $($_.Exception.Message)" }
}

# One update over a running app that is connected. Returns what is wrong after it, before the
# new app starts: at its start it would write its links again and hide their loss.
function Test-Update([string]$what, [string]$program, [string]$arguments, [string]$version) {
    Add-Runtime $standard
    Set-Content -LiteralPath (Join-Path $data 'list-of-the-check.json') -Value '{"kept":true}'
    Write-Journal $foreignPac 1
    Set-Proxy 0 $ourPac
    $files = @{}
    foreach ($file in Get-ChildItem -LiteralPath $runtime -File) { $files[$file.FullName] = (Get-FileHash -LiteralPath $file.FullName).Hash }
    if (-not (Get-Running $standard).Count) { throw 'the app to update does not run' }

    $run = Invoke-Installer $what $program $arguments
    if ($run.Code -ne 0) { "the update ended with $($run.Code)" }
    $entries = @(Get-Installed)
    if ($entries.Count -ne 1 -or $entries[0].DisplayVersion -ne $version) { "Windows lists $(@($entries | ForEach-Object DisplayVersion) -join ', '), not $version alone" }
    foreach ($file in $files.Keys) {
        if (-not (Test-Path -LiteralPath $file)) { "gone from the runtime folder: $(Split-Path -Leaf $file)" }
        elseif ((Get-FileHash -LiteralPath $file).Hash -ne $files[$file]) { "changed in the runtime folder: $(Split-Path -Leaf $file)" }
    }
    foreach ($scheme in $schemes) { if (-not (Get-LinkCommand $scheme)) { "the link $scheme is gone" } }
    if (-not (Test-Path -LiteralPath (Join-Path $data 'list-of-the-check.json'))) { "the person's list is gone" }
    if (-not (Test-Path -LiteralPath $journal)) { 'the journal of the proxy is gone' }
    if (@(Get-ProxyLines) -notcontains "proxy: AutoConfigURL = $ourPac (String)") { "the proxy was touched: $(@(Get-ProxyLines) -join ', ')" }
    if (-not (Test-Path -LiteralPath (Join-Path $standard 'Ghostlane.exe'))) { 'the program is not in its folder' }
}

if ($onMachine) {
    # The strictest machine a person may have: Windows PowerShell runs no script file at all.
    $policyKey = 'HKLM:\SOFTWARE\Microsoft\PowerShell\1\ShellIds\Microsoft.PowerShell'
    $policy = (Get-ItemProperty -LiteralPath $policyKey -ErrorAction SilentlyContinue).ExecutionPolicy
    New-ItemProperty -LiteralPath $policyKey -Name ExecutionPolicy -PropertyType String -Value 'Restricted' -Force | Out-Null
    try {
        $msiexec = "$system\msiexec.exe"
        if ($Part -contains '3') {
            Say '== part 3: the removal'
            Report 'removed while the app and its tunnel run' @(Test-Removal $Msi -Show)
            Report 'removed while the app hangs' @(Test-Removal $Msi -app 'hung')
            Report 'removed after the program and the runtime folder were deleted by hand' @(Test-Removal $Msi -app 'gone')
            Report "removed with somebody else's proxy and an old journal" @(Test-Removal $Msi -app 'stopped' -proxy 'foreign')
            Report "removed with links in the person's folder" @(Test-Removal $Msi -app 'stopped' -Links)
            Report 'removed by the system' @(Test-Removal $Msi -app 'stopped' -AsSystem)
        }

        if ($Part -contains '5') {
            Say '== part 5: the faults of a removal are found'
            Expect 'the published 1.0.544, removed' @(Test-Removal $Previous) @(
                'not closed: S-1-5-32-545 may write, *',
                "*left behind: $runtime", '*left behind: *Classes\ghostlane', '*left behind: *Classes\proofkit', '*driver package wintun.inf*',
                '*firewall rule Ghostlane-DNS-*', '*firewall rule Ghostlane-LAN-*', '*name rule Ghostlane-DNS', "*and now: *$ourPac*", 'the journal of the proxy is still there',
                '*left behind: *\ghostlane-engine-*\session.json'
            )
            $variant = New-Variant $Msi 'without-leave.msi' { param($db) $db.Run('DELETE FROM `InstallExecuteSequence` WHERE `Action` = ?', 'GhostlaneLeave') }
            Expect 'no step of the person' @(Test-Removal $variant) @('*Classes\ghostlane', '*Classes\proofkit', "*and now: *$ourPac*", "bin of the person's folder is still there", '*left behind: *\ghostlane-engine-*\session.json')
            Expect "no step of the person, somebody else's proxy" @(Test-Removal $variant -app 'stopped' -proxy 'foreign') @('the journal of the proxy is still there')
            $variant = New-Variant $Msi 'without-sweep.msi' { param($db) $db.Run('DELETE FROM `InstallExecuteSequence` WHERE `Action` = ?', 'GhostlaneSweep') }
            Expect 'no step of the system' @(Test-Removal $variant) @("*left behind: $runtime", '*driver package wintun.inf*', '*firewall rule Ghostlane-LAN-*')
            # A question Windows never answers. A shell that turns for ever stands where pnputil is asked, under its
            # name; it holds the step and the pipe of its output. The step has to be ended, and the removal with it.
            $never = Join-Path $work 'pnputil.exe'
            Copy-Item -LiteralPath "$system\cmd.exe" -Destination $never -Force
            $variant = New-Variant $Msi 'never-answers.msi' {
                param($db)
                $text = $db.Rows('SELECT `Value` FROM `Property` WHERE `Property` = ?', 'GhostlaneSweepScript')[0][0]
                foreach ($change in @(@('WaitForExit(300000)', 'WaitForExit(90000)'), @('($s + ''pnputil.exe'') /enum-drivers', "'$never' /d /c 'for /l %x in (1,0,2) do @rem'"))) {
                    if (-not $text.Contains($change[0])) { throw "the script of the system no longer holds $($change[0])" }
                    $text = $text.Replace($change[0], $change[1])
                }
                $db.Run('UPDATE `Property` SET `Value` = ? WHERE `Property` = ?', $text, 'GhostlaneSweepScript')
            }
            $found = @(Test-Removal $variant)
            Expect 'a question Windows never answers' $found @("*left behind: $runtime", '*driver package wintun.inf*')
            Report 'the removal ends all the same, and what comes before and after the question is done' @(
                $found | Where-Object { $_ -like 'the removal ended with*' -or $_ -like '*firewall rule*' -or $_ -like '*Classes\*' }
                foreach ($process in Get-Running $work) { "still running: $($process.Path)" }
            )
            Stop-Running @($work)
            # Shown and not judged: how long the Restart Manager waits for a hung program without being
            # told to end it is for Windows to say. Last, since it may leave work for a restart.
            $variant = New-Variant $Msi 'without-force.msi' { param($db) $db.Run('DELETE FROM `Property` WHERE `Property` = ?', 'MSIRMSHUTDOWN') }
            try { foreach ($problem in @(Test-Removal $variant -app 'hung')) { Say "     without MSIRMSHUTDOWN, a hung app: $problem" } }
            catch { Say "     without MSIRMSHUTDOWN, a hung app: $($_.Exception.Message)" }
        }

        if ($Part -contains '4') {
            Say '== part 4: the update'
            $version = Get-Property $Msi 'ProductVersion'
            if ([version]$version -le [version]'1.0.544') { throw "$version is no update of 1.0.544: build a later version to check" }
            $next = '{0}.{1}.{2}' -f ([version]$version).Major, ([version]$version).Minor, (([version]$version).Build + 1)
            # The release after this one, as far as an update goes: another product of the same line.
            $newer = {
                param($db)
                $upgrade = '{6F0AAF78-DBED-4745-9D95-9E63F10A30DE}'
                $db.Run('UPDATE `Property` SET `Value` = ? WHERE `Property` = ?', $next, 'ProductVersion')
                $db.Run('UPDATE `Property` SET `Value` = ? WHERE `Property` = ?', [Guid]::NewGuid().ToString('B').ToUpperInvariant(), 'ProductCode')
                $rows = $db.Rows('SELECT `UpgradeCode`, `VersionMin`, `VersionMax`, `Attributes`, `ActionProperty` FROM `Upgrade`')
                if (@($rows).Count -ne 2) { throw "the table Upgrade has $(@($rows).Count) rows" }
                $db.Run('DELETE FROM `Upgrade` WHERE `UpgradeCode` = ?', $upgrade)
                foreach ($row in $rows) {
                    $bounds = foreach ($bound in $row[1], $row[2]) { if ($bound) { $next } else { $null } }
                    $db.Run('INSERT INTO `Upgrade` (`UpgradeCode`, `VersionMin`, `VersionMax`, `Attributes`, `ActionProperty`) VALUES (?, ?, ?, ?, ?)', $upgrade, $bounds[0], $bounds[1], [int]$row[3], $row[4])
                }
                foreach ($row in $db.Rows('SELECT `Registry`, `Key` FROM `Registry`')) {
                    if ($row[1].EndsWith("\$version")) { $db.Run('UPDATE `Registry` SET `Key` = ? WHERE `Registry` = ?', ($row[1].Substring(0, $row[1].Length - $version.Length) + $next), $row[0]) }
                }
            }
            $later = New-Variant $Msi 'later.msi' $newer

            Reset-Machine
            $run = Invoke-Installer 'install 1.0.544' $msiexec "/i `"$Previous`""
            if ($run.Code -ne 0) { throw "1.0.544 was not installed: $($run.Code)" }
            Start-App $standard
            Report 'the MSI over a running 1.0.544' @(Test-Update 'update to this one' $msiexec "/i `"$Msi`"" $version)
            Start-App $standard
            Report 'the updated app runs' @(Get-LoaderProblems $standard)
            Report 'its folder below Program Files is closed' @(Get-FolderProblems $standard)
            Report 'the next MSI over this one, running' @(Test-Update 'update to the next one' $msiexec "/i `"$later`"" $next)
            Start-App $standard

            Reset-Machine
            $run = Invoke-Installer 'install 1.0.544 from the EXE' $PreviousExe ''
            if ($run.Code -ne 0) { throw "1.0.544 was not installed from its EXE: $($run.Code)" }
            Start-App $standard
            Report 'the EXE over a running 1.0.544' @(Test-Update 'update from the EXE' $Exe '' $version)
            Start-App $standard

            Reset-Machine
            $variant = New-Variant $Msi 'sweeps-at-updates.msi' {
                param($db)
                foreach ($name in $steps.Keys) { $db.Run('UPDATE `InstallExecuteSequence` SET `Condition` = ? WHERE `Action` = ?', 'Installed AND REMOVE~="ALL"', $name) }
            }
            $run = Invoke-Installer 'install the variant' $msiexec "/i `"$variant`""
            if ($run.Code -ne 0) { throw "the variant was not installed: $($run.Code)" }
            Start-App $standard
            Expect 'steps that also run at an update' @(Test-Update 'update the variant' $msiexec "/i `"$later`"" $next) @('gone from the runtime folder: witness.txt', 'the link ghostlane is gone', 'the link proofkit is gone')
        }
    } finally {
        try { Reset-Machine } catch { Say "cleaning up: $($_.Exception.Message)" }
        Remove-ItemProperty -LiteralPath $settings -Name AutoConfigURL -ErrorAction SilentlyContinue
        New-ItemProperty -LiteralPath $settings -Name ProxyEnable -PropertyType DWord -Value 0 -Force | Out-Null
        if ($policy) { New-ItemProperty -LiteralPath $policyKey -Name ExecutionPolicy -PropertyType String -Value $policy -Force | Out-Null }
        else { Remove-ItemProperty -LiteralPath $policyKey -Name ExecutionPolicy -ErrorAction SilentlyContinue }
    }
}

$parts = $Part -join ', '
if ($failures.Count) {
    Write-Host "::error::the installers fail part $parts of the check: $($failures.Count) problem(s), listed at the end of this step"
    foreach ($failure in $failures) { Write-Host "  $failure" }
    if ($env:GITHUB_STEP_SUMMARY) { Add-Content -LiteralPath $env:GITHUB_STEP_SUMMARY -Value (@("**The installers fail part $parts**") + @($failures | ForEach-Object { "- $_" })) }
    exit 1
}
Say "the installers pass part $parts"
if ($env:GITHUB_STEP_SUMMARY) { Add-Content -LiteralPath $env:GITHUB_STEP_SUMMARY -Value "The installers pass part $parts of scripts/windows-installer/check.ps1" }
$global:LASTEXITCODE = 0
