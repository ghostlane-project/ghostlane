# The same questions with a well-known ad filter at work on the machine. It filters the programs it knows by name, so they are
# asked by a copy of PowerShell under a browser's name as well.
$ErrorActionPreference = 'Continue'
$ps = "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe"
$as = "$env:RUNNER_TEMP\as\chrome.exe"; New-Item -ItemType Directory -Force (Split-Path $as) | Out-Null; Copy-Item $ps $as
& $ps -NoProfile -ExecutionPolicy Bypass -File unicast.ps1 -Title 'no filter'
$setup = "$env:RUNNER_TEMP\filter-setup.exe"
Invoke-WebRequest 'https://static.adtidy.org/windows/setup-8.0.5604.exe' -OutFile $setup
$sum = (Get-FileHash $setup -Algorithm SHA256).Hash
Write-Host "the filter's installer: $((Get-Item $setup).Length) bytes, $sum"
if ($sum -ne '0E2A187F21769DBFF860DFEDEC936F49E8428E830C1D1590F5E379F02EDD7F7C') { Write-Host 'not the installer the catalogue names'; exit 1 }
$run = Start-Process $setup -ArgumentList '-quiet', '-norestart' -PassThru
if (-not $run.WaitForExit(300000)) { Write-Host 'the installer is still at work after 5 minutes' } else { Write-Host "the installer ended with $($run.ExitCode)" }
for ($i = 0; $i -lt 12; $i++) {
  Start-Sleep 5
  $svc = Get-Service | Where-Object { $_.Name -like 'Adguard*' }
  if ($svc -and $svc.Status -eq 'Running') { break }
}
Get-Service | Where-Object { $_.Name -like '*adg*' } | Format-Table Name, Status, StartType -AutoSize | Out-String | Write-Host
Get-CimInstance Win32_SystemDriver | Where-Object { $_.Name -like '*adg*' } | Format-Table Name, State, PathName -AutoSize | Out-String | Write-Host
Get-Process | Where-Object { $_.Name -like 'Adguard*' } | Format-Table Id, Name, Path -AutoSize | Out-String | Write-Host
Start-Sleep 20
& $ps -NoProfile -ExecutionPolicy Bypass -File unicast.ps1 -Title 'the filter runs, a program it does not know'
& $as -NoProfile -ExecutionPolicy Bypass -File unicast.ps1 -Title 'the filter runs, a program by a browser name'
Get-ChildItem -Recurse 'C:\ProgramData\Adguard' -ErrorAction SilentlyContinue | Select-Object -First 60 FullName, Length | Format-Table -AutoSize | Out-String -Width 200 | Write-Host
Get-ChildItem 'C:\ProgramData\Adguard\Logs' -Recurse -Filter *.log -ErrorAction SilentlyContinue | ForEach-Object { Write-Host "--- $($_.FullName)"; Get-Content $_.FullName -Tail 40 | Write-Host }
exit 0
