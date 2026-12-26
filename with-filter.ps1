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
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes, System.Windows.Forms, System.Drawing
Start-Process "$env:ProgramFiles\AdGuard\Adguard.exe"
function Show-Windows {
  $root = [System.Windows.Automation.AutomationElement]::RootElement
  $all = $root.FindAll([System.Windows.Automation.TreeScope]::Children, [System.Windows.Automation.Condition]::TrueCondition)
  foreach ($w in $all) {
    $p = (Get-Process -Id $w.Current.ProcessId -ErrorAction SilentlyContinue).Name
    if ($p -notlike 'Adguard*') { continue }
    Write-Host "window '$($w.Current.Name)' of $p"
    foreach ($e in $w.FindAll([System.Windows.Automation.TreeScope]::Descendants, [System.Windows.Automation.Condition]::TrueCondition)) {
      $t = $e.Current.ControlType.ProgrammaticName -replace 'ControlType.', ''
      if ($t -in 'Button', 'Text', 'CheckBox', 'Hyperlink') { Write-Host "   $t '$($e.Current.Name)' id '$($e.Current.AutomationId)' on=$($e.Current.IsEnabled)" }
    }
  }
}
function Press([string[]]$names) {
  $root = [System.Windows.Automation.AutomationElement]::RootElement
  foreach ($w in $root.FindAll([System.Windows.Automation.TreeScope]::Children, [System.Windows.Automation.Condition]::TrueCondition)) {
    $p = (Get-Process -Id $w.Current.ProcessId -ErrorAction SilentlyContinue).Name
    if ($p -notlike 'Adguard*') { continue }
    foreach ($e in $w.FindAll([System.Windows.Automation.TreeScope]::Descendants, [System.Windows.Automation.Condition]::TrueCondition)) {
      foreach ($n in $names) {
        if ($e.Current.Name -like $n -or $e.Current.AutomationId -like $n) {
          $i = $null
          if ($e.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$i)) { Write-Host "press '$($e.Current.Name)' id '$($e.Current.AutomationId)'"; $i.Invoke(); return $true }
          if ($e.TryGetCurrentPattern([System.Windows.Automation.TogglePattern]::Pattern, [ref]$i)) { Write-Host "toggle '$($e.Current.Name)' id '$($e.Current.AutomationId)'"; $i.Toggle(); return $true }
        }
      }
    }
  }
  return $false
}
Start-Sleep 15
for ($i = 0; $i -lt 8; $i++) {
  Write-Host "---- look $i"
  Show-Windows
  $log = Get-ChildItem 'C:\ProgramData\Adguard\Logs\service' -Filter *.log | Select-Object -Last 1
  if (Select-String -Path $log.FullName -Pattern 'Network filtering status is Started|filtering has been started|Starting the network filtering' -Quiet) { Write-Host 'the filter says it filters'; break }
  if (-not (Press 'Enable protection*', 'Start protection*', 'Turn on*', 'Get started*', 'Skip*', 'Continue*', 'Next*', 'Agree*', 'Accept*', 'Finish*', 'Done*', 'Let*s go*', 'Later*', 'Not now*')) { Write-Host 'nothing to press' }
  Start-Sleep 6
}
try {
  $b = [System.Windows.Forms.SystemInformation]::VirtualScreen
  $m = New-Object System.Drawing.Bitmap $b.Width, $b.Height; $g = [System.Drawing.Graphics]::FromImage($m); $g.CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size); $m.Save("$env:RUNNER_TEMP\screen.png")
} catch { Write-Host "no picture: $_" }
@"
import sqlite3
c = sqlite3.connect(r'file:C:\ProgramData\Adguard\adguard.db?mode=ro', uri=True)
for (n,) in c.execute("select name from sqlite_master where type='table' order by 1"):
    k = [r[1] for r in c.execute(f'pragma table_info({n})')]
    print(n, k, c.execute(f'select count(*) from {n}').fetchone()[0])
    if any(w in n.lower() for w in ('setting', 'config', 'preference', 'option')):
        for r in c.execute(f'select * from {n} limit 80'): print('   ', str(r)[:300])
"@ | Set-Content "$env:RUNNER_TEMP\look.py"
python "$env:RUNNER_TEMP\look.py" 2>&1 | Select-Object -First 160 | Write-Host
Get-CimInstance Win32_SystemDriver | Where-Object { $_.PathName -like '*adg*' -or $_.Name -like '*adg*' } | Format-Table Name, State, PathName -AutoSize | Out-String | Write-Host
Get-NetTCPConnection -State Listen | Where-Object { (Get-Process -Id $_.OwningProcess).Name -like 'Adguard*' } | Format-Table LocalAddress, LocalPort, OwningProcess -AutoSize | Out-String | Write-Host
& $ps -NoProfile -ExecutionPolicy Bypass -File unicast.ps1 -Title 'the filter runs, a program it does not know'
& $as -NoProfile -ExecutionPolicy Bypass -File unicast.ps1 -Title 'the filter runs, a program by a browser name'
Get-ChildItem -Recurse 'C:\ProgramData\Adguard' -ErrorAction SilentlyContinue | Select-Object -First 60 FullName, Length | Format-Table -AutoSize | Out-String -Width 200 | Write-Host
Get-ChildItem 'C:\ProgramData\Adguard\Logs' -Recurse -Filter *.log -ErrorAction SilentlyContinue | ForEach-Object { Write-Host "--- $($_.FullName)"; Get-Content $_.FullName -Tail 40 | Write-Host }
exit 0
