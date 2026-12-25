# Signs each file named on the command line with Microsoft Artifact Signing, as
# release.yml's Windows job does for every PE we build and for the finished
# assets. No key and no password: the certificate's key never leaves Microsoft,
# and the job proves who it is by GitHub's own token for the environment
# `windows-signing`, which only the release branches have. The caller has put
# signtool's path in SIGNTOOL, Microsoft's library in SIGN_DLIB and the
# account's description in SIGN_METADATA (scripts/windows-sign-setup.ps1), and
# has AZURE_TENANT_ID and AZURE_CLIENT_ID in the environment. A file that
# cannot be signed stops the job.
#
# The certificate lives three days and a new one is made every day: a signature
# holds after that by its time stamp alone, so one without it is refused here.
#
#   pwsh -NoProfile -File scripts/windows-sign.ps1 <file>...
param([Parameter(Mandatory = $true, ValueFromRemainingArguments = $true)][string[]]$Path)
$ErrorActionPreference = 'Stop'
foreach ($name in 'SIGNTOOL', 'SIGN_DLIB', 'SIGN_METADATA', 'AZURE_TENANT_ID', 'AZURE_CLIENT_ID',
    'ACTIONS_ID_TOKEN_REQUEST_URL', 'ACTIONS_ID_TOKEN_REQUEST_TOKEN') {
    if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($name))) { throw "$name is not set" }
}
foreach ($file in $Path) {
    if (-not (Test-Path -LiteralPath $file)) { throw "no file to sign: $file" }
}
$tokenFile = Join-Path ([IO.Path]::GetTempPath()) "sign-$([Guid]::NewGuid()).jwt"
try {
    foreach ($file in $Path) {
        # The token lives five minutes: a new one for every file.
        $answer = Invoke-RestMethod -MaximumRetryCount 3 -RetryIntervalSec 5 `
            -Uri "$env:ACTIONS_ID_TOKEN_REQUEST_URL&audience=api://AzureADTokenExchange" `
            -Headers @{ Authorization = "bearer $env:ACTIONS_ID_TOKEN_REQUEST_TOKEN" }
        [IO.File]::WriteAllText($tokenFile, $answer.value)
        $env:AZURE_FEDERATED_TOKEN_FILE = $tokenFile
        for ($try = 1; ; $try++) {
            & $env:SIGNTOOL sign /q /fd SHA256 /tr 'http://timestamp.acs.microsoft.com' /td SHA256 `
                /dlib $env:SIGN_DLIB /dmdf $env:SIGN_METADATA $file
            if ($LASTEXITCODE -eq 0) { break }
            if ($try -ge 3) { throw "Failed to sign $file" }
            Start-Sleep -Seconds (10 * $try)
        }
        $signature = Get-AuthenticodeSignature -LiteralPath $file
        if ($signature.Status -ne 'Valid') { throw "the signature of $file is $($signature.Status)" }
        if ($null -eq $signature.TimeStamperCertificate) { throw "the signature of $file has no time stamp" }
        Write-Host "signed $file"
    }
} finally {
    Remove-Item -LiteralPath $tokenFile -Force -ErrorAction SilentlyContinue
}
