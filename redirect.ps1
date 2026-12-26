# The engine beside a program that takes the connections of one program (ghostlane-engine.exe, by name) over to itself.
$ErrorActionPreference = 'Continue'
$socks = Start-Process python -ArgumentList 'socks.py' -PassThru -NoNewWindow -RedirectStandardOutput "$env:RUNNER_TEMP\socks.log" -RedirectStandardError "$env:RUNNER_TEMP\socks.err"
$setup = "$env:RUNNER_TEMP\setup.exe"
Invoke-WebRequest 'https://www.proxifier.com/download/ProxifierSetup.exe' -OutFile $setup
$sum = (Get-FileHash $setup -Algorithm SHA256).Hash
Write-Host "the installer: $((Get-Item $setup).Length) bytes, $sum, signed by $((Get-AuthenticodeSignature $setup).SignerCertificate.Subject), $((Get-AuthenticodeSignature $setup).Status)"
if ($sum -ne '0DFE0030C0F7EE6F9A717A695AE54DE85FA946D86AE6F39C29064CB9DF2FCF6D') { Write-Host 'not the installer the catalogue names'; exit 1 }
$run = Start-Process $setup -ArgumentList '/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART' -PassThru
if (-not $run.WaitForExit(180000)) { Write-Host 'the installer is still at work' } else { Write-Host "the installer ended with $($run.ExitCode)" }
$home4 = "${env:ProgramFiles(x86)}\Proxifier"; Get-ChildItem $home4 -ErrorAction SilentlyContinue | Format-Table Name, Length -AutoSize | Out-String | Write-Host
$profile4 = "$env:RUNNER_TEMP\lab.ppx"
@'
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<ProxifierProfile version="102" platform="Windows" product_id="0" product_minver="400">
	<Options>
		<Resolve>
			<AutoModeDetection enabled="false" />
			<ViaProxy enabled="false" />
			<BlockNonATypes enabled="false" />
			<ExclusionList OnlyFromListMode="false">%ComputerName%; localhost; *.local</ExclusionList>
			<DnsUdpMode>0</DnsUdpMode>
		</Resolve>
		<Encryption mode="basic" />
		<ConnectionLoopDetection enabled="true" resolve="true" />
		<Udp mode="mode_bypass" />
		<LeakPreventionMode enabled="false" />
		<ProcessOtherUsers enabled="true" />
		<ProcessServices enabled="true" />
		<HandleDirectConnections enabled="false" />
		<HttpProxiesSupport enabled="false" />
	</Options>
	<ProxyList>
		<Proxy id="100" type="SOCKS5">
			<Address>127.0.0.1</Address>
			<Port>1080</Port>
			<Options>48</Options>
		</Proxy>
	</ProxyList>
	<ChainList />
	<RuleList>
		<Rule enabled="true">
			<Name>Localhost</Name>
			<Targets>localhost; 127.0.0.1; %ComputerName%; ::1</Targets>
			<Action type="Direct" />
		</Rule>
		<Rule enabled="true">
			<Name>Taken</Name>
			<Applications>ghostlane-engine.exe</Applications>
			<Action type="Proxy">100</Action>
		</Rule>
		<Rule enabled="true">
			<Name>Default</Name>
			<Action type="Direct" />
		</Rule>
	</RuleList>
</ProxifierProfile>
'@ | Set-Content -Encoding utf8 $profile4
# The same, sent on to the engine's own port, by a program that does not look for loops.
$loop4 = "$env:RUNNER_TEMP\loop.ppx"
(Get-Content -Raw $profile4) -replace '<Port>1080</Port>', '<Port>10807</Port>' -replace '<ConnectionLoopDetection .*/>', '<ConnectionLoopDetection enabled="false" resolve="false" />' | Set-Content -Encoding utf8 $loop4
New-Item -ItemType Directory -Force "$env:APPDATA\Proxifier4\Profiles" | Out-Null; Copy-Item $profile4 "$env:APPDATA\Proxifier4\Profiles\Default.ppx"
Start-Process "$home4\Proxifier.exe"
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes, System.Windows.Forms, System.Drawing
$any = [System.Windows.Automation.Condition]::TrueCondition
function Windows4 {
  foreach ($w in [System.Windows.Automation.AutomationElement]::RootElement.FindAll([System.Windows.Automation.TreeScope]::Children, $any)) {
    if ((Get-Process -Id $w.Current.ProcessId -ErrorAction SilentlyContinue).Name -like 'Proxifier*') { $w }
  }
}
function Press([string[]]$names) {
  foreach ($w in Windows4) {
    foreach ($e in $w.FindAll([System.Windows.Automation.TreeScope]::Descendants, $any)) {
      foreach ($n in $names) {
        $i = $null
        if ($e.Current.Name -like $n -and $e.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$i)) { Write-Host "press '$($e.Current.Name)'"; $i.Invoke(); return $true }
      }
    }
  }
  return $false
}
for ($i = 0; $i -lt 5; $i++) {
  Start-Sleep 5
  Write-Host "---- look $i"
  foreach ($w in Windows4) {
    Write-Host "window '$($w.Current.Name)'"
    foreach ($e in $w.FindAll([System.Windows.Automation.TreeScope]::Descendants, $any)) {
      $t = $e.Current.ControlType.ProgrammaticName -replace 'ControlType.', ''
      if ($e.Current.Name -and $t -in 'Button', 'Text', 'CheckBox', 'Hyperlink', 'Edit') { Write-Host "   $t '$($e.Current.Name)' on=$($e.Current.IsEnabled)" }
    }
  }
  if (-not (Press '*Continue*', '*Evaluat*', '*Trial*', 'OK', 'Yes', 'Close*')) { Write-Host 'nothing to press'; break }
}
Start-Process "$home4\Proxifier.exe" -ArgumentList "`"$profile4`"", 'silent-load'; Start-Sleep 5
Get-Process Proxifier* | Format-Table Id, Name, StartTime -AutoSize | Out-String | Write-Host
Get-CimInstance Win32_SystemDriver | Where-Object { $_.Name -like '*proxif*' -or $_.PathName -like '*proxif*' } | Format-Table Name, State, PathName -AutoSize | Out-String | Write-Host
Get-NetTCPConnection -State Listen | Where-Object { (Get-Process -Id $_.OwningProcess).Name -like 'Proxifier*' } | Format-Table LocalAddress, LocalPort, OwningProcess -AutoSize | Out-String | Write-Host
python -I engine.py $env:ENGINE "$env:RUNNER_TEMP\socks.log" $env:BEFORE "$home4\Proxifier.exe" $loop4
$verdict = $LASTEXITCODE
Write-Host '---- the SOCKS server says'; Get-Content "$env:RUNNER_TEMP\socks.log", "$env:RUNNER_TEMP\socks.err" | Write-Host
try {
  $b = [System.Windows.Forms.SystemInformation]::VirtualScreen
  $m = New-Object System.Drawing.Bitmap $b.Width, $b.Height; $g = [System.Drawing.Graphics]::FromImage($m); $g.CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size); $m.Save("$env:RUNNER_TEMP\screen.png")
} catch { Write-Host "no picture: $_" }
Stop-Process -Id $socks.Id -ErrorAction SilentlyContinue
exit $verdict
