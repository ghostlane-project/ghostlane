# Writes the winget catalogue's three files for one finished installer, and
# refuses an installer the catalogue would not match with what Windows shows:
# another publisher, name or upgrade code, or a version other than the asked.
# The hash and the product code are read from the file itself, so they are never
# typed. release.yml runs it on every Windows build; winget.yml on the published
# installer, and sends the result.
#
#   pwsh -NoProfile -File scripts/winget-manifest.ps1 -Version 1.0.555 -Msi <file> -Out <folder>
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [Parameter(Mandatory = $true)][string]$Msi,
    [Parameter(Mandatory = $true)][string]$Out
)
$ErrorActionPreference = 'Stop'
if ($Version -notmatch '^\d+\.\d+\.\d+$') { throw "not a release's version: $Version" }
$file = (Resolve-Path -LiteralPath $Msi).Path

$installer = New-Object -ComObject WindowsInstaller.Installer
$db = $installer.GetType().InvokeMember('OpenDatabase', 'InvokeMethod', $null, $installer, @($file, 0))
function Get-MsiProperty([string]$name) {
    $view = $db.GetType().InvokeMember('OpenView', 'InvokeMethod', $null, $db, @("SELECT ``Value`` FROM ``Property`` WHERE ``Property`` = '$name'"))
    $view.GetType().InvokeMember('Execute', 'InvokeMethod', $null, $view, $null) | Out-Null
    $row = $view.GetType().InvokeMember('Fetch', 'InvokeMethod', $null, $view, $null)
    if ($null -eq $row) { return '' }
    return [string]$row.GetType().InvokeMember('StringData', 'GetProperty', $null, $row, @(1))
}
# jpackage writes "Unknown" as the publisher when the build names none.
$expected = [ordered]@{
    Manufacturer   = 'Ghostlane'
    ProductName    = 'Ghostlane'
    ProductVersion = $Version
    UpgradeCode    = '{6F0AAF78-DBED-4745-9D95-9E63F10A30DE}'
}
foreach ($name in $expected.Keys) {
    $got = Get-MsiProperty $name
    Write-Host "${name}: $got"
    if ($got -ne $expected[$name]) { throw "the installer's $name is '$got', not '$($expected[$name])'" }
}
$product = Get-MsiProperty 'ProductCode'
if ($product -notmatch '^\{[0-9A-F-]{36}\}$') { throw "the installer's ProductCode is '$product'" }
$sha = (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash

$schema = '1.12.0'
$repo = 'https://github.com/ghostlane-project/ghostlane'
$id = 'Ghostlane.Ghostlane'
$files = @{}
$files["$id.yaml"] = @"
# yaml-language-server: `$schema=https://aka.ms/winget-manifest.version.$schema.schema.json
PackageIdentifier: $id
PackageVersion: $Version
DefaultLocale: en-US
ManifestType: version
ManifestVersion: $schema
"@
$files["$id.installer.yaml"] = @"
# yaml-language-server: `$schema=https://aka.ms/winget-manifest.installer.$schema.schema.json
PackageIdentifier: $id
PackageVersion: $Version
Platform:
- Windows.Desktop
MinimumOSVersion: 10.0.17763.0
InstallerType: wix
Scope: machine
InstallModes:
- interactive
- silent
- silentWithProgress
UpgradeBehavior: install
ProductCode: '$product'
AppsAndFeaturesEntries:
- DisplayName: Ghostlane
  Publisher: Ghostlane
  ProductCode: '$product'
  UpgradeCode: '$($expected.UpgradeCode)'
Installers:
- Architecture: x64
  InstallerUrl: $repo/releases/download/v$Version/Ghostlane-$Version-windows-amd64.msi
  InstallerSha256: $sha
ManifestType: installer
ManifestVersion: $schema
"@
$files["$id.locale.en-US.yaml"] = @"
# yaml-language-server: `$schema=https://aka.ms/winget-manifest.defaultLocale.$schema.schema.json
PackageIdentifier: $id
PackageVersion: $Version
PackageLocale: en-US
Publisher: Ghostlane
PublisherUrl: https://github.com/ghostlane-project
PublisherSupportUrl: $repo/issues
PackageName: Ghostlane
PackageUrl: $repo
License: MIT
LicenseUrl: $repo/blob/main/LICENSE
ShortDescription: An open-source VPN client for VLESS Reality, Hysteria2, XHTTP and olcRTC.
Description: >-
  Ghostlane connects through the servers of your own subscription or link:
  VLESS with Reality, Hysteria2, XHTTP, and olcRTC, a tunnel inside a video
  call. It picks a server that answers, routes by country or by program, and
  runs with no account, no tracking and nothing to buy.
Moniker: ghostlane
Tags:
- hysteria2
- olcrtc
- proxy
- reality
- vless
- vpn
- xhttp
ReleaseNotesUrl: $repo/releases/tag/v$Version
ManifestType: defaultLocale
ManifestVersion: $schema
"@
New-Item -ItemType Directory -Force -Path $Out | Out-Null
foreach ($name in $files.Keys) {
    [IO.File]::WriteAllText((Join-Path (Resolve-Path $Out).Path $name), ($files[$name] -replace "`r`n", "`n") + "`n")
}
Write-Host "wrote $($files.Count) files for $id $Version, product code $product"
