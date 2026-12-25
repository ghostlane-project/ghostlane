# Gives a Windows program our version record, and the icon where it has none, in
# the place of whatever record it carries: Task Manager, the question before
# administrator rights and Properties then say Ghostlane, not the Java the app is
# built with, and the helpers beside it are no longer bare file names.
# Before anybody signs the file: a signature does not survive a change.
#
#   pwsh -NoProfile -File scripts/windows-version.ps1 -File <program> -Description <text>
#       -Version 1.0.N [-Copyright <text>] [-Icon <file.ico>]
#
# scripts/windows-version.py makes the bytes and checks what was written;
# scripts/windows-installer/native.cs has Windows write them.
param(
    [Parameter(Mandatory = $true)][string]$File,
    [Parameter(Mandatory = $true)][string]$Description,
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$Copyright,
    [string]$Icon
)
$ErrorActionPreference = 'Stop'
if (-not ('GhostlaneInstaller.Resources' -as [type])) {
    Add-Type -Path (Join-Path $PSScriptRoot 'windows-installer/native.cs') -IgnoreWarnings
}
$tool = Join-Path $PSScriptRoot 'windows-version.py'
$target = (Resolve-Path -LiteralPath $File).ProviderPath
# jpackage leaves its program read-only.
(Get-Item -LiteralPath $target).IsReadOnly = $false

$work = Join-Path ([IO.Path]::GetTempPath()) "windows-version-$([Guid]::NewGuid())"
try {
    $arguments = @('plan', '--file', $target, '--description', $Description, '--version', $Version, '--out', $work)
    if ($Copyright) { $arguments += '--copyright', $Copyright }
    if ($Icon) { $arguments += '--icon', (Resolve-Path -LiteralPath $Icon).ProviderPath }
    & python3 -I $tool @arguments
    if ($LASTEXITCODE -ne 0) { throw "no version record was made for ${target}: $LASTEXITCODE" }

    # Windows writes a program's resources by rewriting the file, and a scanner that holds it
    # at that moment makes the last call fail with the file half done: every try starts from
    # the program as it was.
    $original = Join-Path $work 'original'
    Copy-Item -LiteralPath $target -Destination $original
    for ($try = 1; ; $try++) {
        try {
            [GhostlaneInstaller.Resources]::Write($target, (Join-Path $work 'plan.tsv'))
            break
        } catch {
            Copy-Item -LiteralPath $original -Destination $target -Force
            if ($try -ge 5) { throw }
            Write-Host "try ${try}: $($_.Exception.Message)"
            Start-Sleep -Seconds (3 * $try)
        }
    }

    # Read back from the file, not from what was meant.
    $check = @('check', '--file', $target, '--description', $Description)
    if ($Icon) { $check += '--icon' }
    & python3 -I $tool @check
    if ($LASTEXITCODE -ne 0) { throw "$target does not say what it should" }
    Write-Host "named '$Description' $Version`: $target"
} finally {
    Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
}
