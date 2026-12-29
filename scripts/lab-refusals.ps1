$ErrorActionPreference = 'Continue'
$zip = Join-Path $env:RUNNER_TEMP 'wintun.zip'
Invoke-WebRequest -Uri 'https://www.wintun.net/builds/wintun-0.14.1.zip' -OutFile $zip
if ((Get-FileHash $zip -Algorithm SHA256).Hash -ne '07c256185d6ee3652e09fa55c0b673e2624b565e02c4b9091c79ca7d2f24ef51') { throw 'another Wintun' }
Expand-Archive $zip -DestinationPath $env:RUNNER_TEMP
$main = (Get-NetRoute -DestinationPrefix '0.0.0.0/0' | Select-Object -First 1).InterfaceAlias
Write-Host "main $main"
python scripts/lab-down.py (Join-Path $env:RUNNER_TEMP 'wintun\bin\amd64\wintun.dll') $main
exit 0
