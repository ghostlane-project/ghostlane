param([string]$name,[string]$line,[int]$port)
$ErrorActionPreference='Continue'; $log="$env:TEMP\asked-$port.txt"; New-Item $log -Force | Out-Null
Start-Process python -ArgumentList "proxy.py",$port,"`"$line`"",$log -WindowStyle Hidden
Start-Sleep 2
$k='HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings'
Set-ItemProperty $k AutoConfigURL "http://127.0.0.1:$($port+1)/p.pac"; Set-ItemProperty $k ProxyEnable 0
Add-Type -Namespace W -Name I -MemberDefinition @'
[DllImport("wininet.dll",SetLastError=true,CharSet=CharSet.Unicode)] public static extern bool InternetSetOption(IntPtr h,int o,IntPtr b,int l);
[DllImport("wininet.dll",SetLastError=true,CharSet=CharSet.Unicode)] public static extern IntPtr InternetOpen(string a,int t,string p,string b,int f);
[DllImport("wininet.dll",SetLastError=true,CharSet=CharSet.Unicode)] public static extern IntPtr InternetOpenUrl(IntPtr h,string u,string hd,int hl,uint f,IntPtr c);
[DllImport("wininet.dll",SetLastError=true)] public static extern bool InternetReadFile(IntPtr h,byte[] b,int n,out int r);
'@
[W.I]::InternetSetOption(0,39,0,0) | Out-Null; [W.I]::InternetSetOption(0,37,0,0) | Out-Null
function Said($who,$got){ Start-Sleep 1; $a=@(Get-Content $log | Where-Object { $_ -match ('PAST|'+[regex]::Escape($ip)) } | Select-Object -Unique | Select-Object -First 3) -join ', '
  $way = if($got -match 'FROM-THE-PROXY'){'through the proxy'}elseif($got -match 'THE-SITE'){'PAST THE PROXY'}else{'no page: '+("$got" -replace '\s+',' ').Substring(0,[Math]::Min(90,("$got" -replace '\s+',' ').Length))}
  "RESULT | $name | $who | $way | asked: $a"; Clear-Content $log }
$ip=(Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } | Select-Object -First 1).IPAddress
$u="http://$($ip):$($port+2)/example"
$chrome="$env:ProgramFiles\Google\Chrome\Application\chrome.exe"; $edge="${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe"; $ff="$env:ProgramFiles\Mozilla Firefox\firefox.exe"
foreach($b in @(@('chrome',$chrome),@('edge',$edge))){ $o="$env:TEMP\o-$port-$($b[0]).txt"
  $p=Start-Process $b[1] -ArgumentList '--headless=new','--disable-gpu','--no-first-run',"--user-data-dir=$env:TEMP\$($b[0])$port",'--timeout=12000','--dump-dom',$u -RedirectStandardOutput $o -PassThru -WindowStyle Hidden
  if(-not $p.WaitForExit(25000)){ Stop-Process $p -Force }; Said $b[0] (Get-Content $o -Raw) }
if(Test-Path $ff){ $prof="$env:TEMP\ff$port"; New-Item -ItemType Directory $prof -Force | Out-Null; $shot="$env:TEMP\ff$port.png"
  $p=Start-Process $ff -ArgumentList '--headless','--profile',$prof,'--screenshot',$shot,$u -PassThru -WindowStyle Hidden; if(-not $p.WaitForExit(25000)){ Stop-Process $p -Force }
  Said 'firefox' '(see asked)' }
$h=[W.I]::InternetOpen('t',0,$null,$null,0); $r=[W.I]::InternetOpenUrl($h,$u,$null,0,[uint32]2214592512,0); $buf=New-Object byte[] 4000; $n=0
if($r -ne [IntPtr]::Zero){ [W.I]::InternetReadFile($r,$buf,4000,[ref]$n) | Out-Null; $got=[Text.Encoding]::ASCII.GetString($buf,0,$n) } else { $got="wininet error $([Runtime.InteropServices.Marshal]::GetLastWin32Error())" }
Said 'WinINET programs' $got
try{ $got=(Invoke-WebRequest $u -TimeoutSec 12).Content }catch{ $got="$($_.Exception.Message)" }; Said '.NET programs (pwsh 7)' ($got -is [byte[]] ? [Text.Encoding]::ASCII.GetString($got) : $got)
$got = powershell.exe -NoProfile -Command "try{ `$c=(New-Object Net.WebClient).DownloadString('$u'); `$c }catch{ `$_.Exception.InnerException.Message }" | Out-String; Said '.NET Framework programs' $got
exit 0
