# Gets a Windows runner ready for scripts/windows-sign.ps1: finds signtool,
# fetches Microsoft's Artifact Signing library at a pinned version and SHA-256,
# writes the account's description, and hands their paths to the next steps
# through GITHUB_ENV. Holds no secret. SIGN_ENDPOINT, SIGN_ACCOUNT and
# SIGN_PROFILE name the account.
#
#   pwsh -NoProfile -File scripts/windows-sign-setup.ps1 <new directory>
param([Parameter(Mandatory = $true)][string]$Out)
$ErrorActionPreference = 'Stop'
$version = '1.0.151'
$sha256 = '35375a4bc4e1102da729fc3d8d9925f774c3baae6b8b7ff6398d948ca9ab0d8a'
foreach ($name in 'SIGN_ENDPOINT', 'SIGN_ACCOUNT', 'SIGN_PROFILE', 'GITHUB_ENV') {
    if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($name))) { throw "$name is not set" }
}
$signtool = Get-ChildItem "${env:ProgramFiles(x86)}\Windows Kits\10\bin" -Recurse -Filter signtool.exe |
    Where-Object { $_.FullName -match '\\x64\\signtool\.exe$' } |
    Sort-Object { [version]($_.FullName -replace '^.*\\bin\\([\d.]+)\\.*$', '$1') } -Descending |
    Select-Object -First 1
if ($null -eq $signtool) { throw 'signtool.exe was not found on the Windows runner' }
# The library is a .NET 10 one, and signtool says nothing useful without it.
if (-not (& dotnet --list-runtimes | Select-String -Pattern '^Microsoft\.NETCore\.App (1\d|[2-9]\d)\.')) {
    throw 'the signing library needs the .NET 10 runtime, and this runner has none'
}
New-Item -ItemType Directory -Force $Out | Out-Null
$package = Join-Path $Out 'client.zip'
Invoke-WebRequest -MaximumRetryCount 3 -RetryIntervalSec 5 -OutFile $package `
    -Uri "https://api.nuget.org/v3-flatcontainer/microsoft.artifactsigning.client/$version/microsoft.artifactsigning.client.$version.nupkg"
$got = (Get-FileHash -Algorithm SHA256 -LiteralPath $package).Hash.ToLowerInvariant()
if ($got -ne $sha256) { throw "Microsoft's signing library is $got, not the pinned $sha256" }
Expand-Archive -LiteralPath $package -DestinationPath (Join-Path $Out 'client') -Force
$dlib = Join-Path $Out 'client/bin/x64/Azure.CodeSigning.Dlib.dll'
if (-not (Test-Path -LiteralPath $dlib)) { throw "the package holds no $dlib" }
$metadata = Join-Path $Out 'metadata.json'
# One way to say who we are, GitHub's token; the others only cost time.
[ordered]@{
    Endpoint               = $env:SIGN_ENDPOINT
    CodeSigningAccountName = $env:SIGN_ACCOUNT
    CertificateProfileName = $env:SIGN_PROFILE
    ExcludeCredentials     = @(
        'EnvironmentCredential', 'ManagedIdentityCredential', 'SharedTokenCacheCredential', 'VisualStudioCredential',
        'VisualStudioCodeCredential', 'AzureCliCredential', 'AzurePowerShellCredential', 'AzureDeveloperCliCredential',
        'InteractiveBrowserCredential')
} | ConvertTo-Json | Set-Content -LiteralPath $metadata -Encoding utf8NoBOM
"SIGNTOOL=$($signtool.FullName)" | Add-Content $env:GITHUB_ENV
"SIGN_DLIB=$dlib" | Add-Content $env:GITHUB_ENV
"SIGN_METADATA=$metadata" | Add-Content $env:GITHUB_ENV
'SIGN_READY=1' | Add-Content $env:GITHUB_ENV
Write-Host "signtool: $($signtool.FullName); library $version"
