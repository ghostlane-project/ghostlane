$ErrorActionPreference = 'Continue'
New-Item -ItemType Directory -Force shots | Out-Null
$log = 'shots/facts.txt'
function Say($t) { $t | Out-String -Width 220 | Tee-Object -FilePath $log -Append }
Add-Type -AssemblyName System.Drawing, System.Windows.Forms, UIAutomationClient, UIAutomationTypes
Add-Type -Namespace L -Name W -MemberDefinition @'
[DllImport("user32.dll")] public static extern bool MoveWindow(IntPtr h, int x, int y, int w, int t, bool r);
[DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
[DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h, uint m, IntPtr w, IntPtr l);
[DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
[DllImport("user32.dll")] public static extern void mouse_event(uint f, uint x, uint y, uint d, UIntPtr e);
[DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
[DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int c);
'@
function Shot($n) {
  $b = [Windows.Forms.SystemInformation]::VirtualScreen
  $m = New-Object Drawing.Bitmap $b.Width, $b.Height; $g = [Drawing.Graphics]::FromImage($m)
  $g.CopyFromScreen(0, 0, 0, 0, $m.Size); $m.Save((Join-Path (Resolve-Path shots) "$n.png")); "$n $($b.Width)x$($b.Height)"
}
function Click($x, $y, [switch]$Right) {
  [void][L.W]::SetCursorPos($x, $y); Start-Sleep -Milliseconds 400
  if ($Right) { [L.W]::mouse_event(8,0,0,0,[UIntPtr]::Zero); [L.W]::mouse_event(16,0,0,0,[UIntPtr]::Zero) }
  else { [L.W]::mouse_event(2,0,0,0,[UIntPtr]::Zero); [L.W]::mouse_event(4,0,0,0,[UIntPtr]::Zero) }
}
$root = [Windows.Automation.AutomationElement]::RootElement
function Named($like) {
  $root.FindAll('Descendants', (New-Object Windows.Automation.PropertyCondition([Windows.Automation.AutomationElement]::ControlTypeProperty, [Windows.Automation.ControlType]::Button))) |
    Where-Object { $_.Current.Name -like $like -and -not $_.Current.IsOffscreen } | Select-Object -First 1
}
function Middle($e) { $r = $e.Current.BoundingRectangle; [int]($r.X + $r.Width / 2), [int]($r.Y + $r.Height / 2) }
try { Set-DisplayResolution -Width 1600 -Height 1000 -Force } catch { }
try { Set-DisplayResolution -Width 1920 -Height 1080 -Force } catch { }
(New-Object -ComObject Shell.Application).MinimizeAll()

$data = Join-Path $env:APPDATA 'Olcbox'; New-Item -ItemType Directory -Force $data | Out-Null
Copy-Item look/seed.json (Join-Path $data 'locations_v4.json')
$msi = (Get-ChildItem pkg -Recurse -Filter '*.msi')[0].FullName
$p = Start-Process msiexec -ArgumentList '/i', "`"$msi`"", '/qn', '/l*v', 'shots\msi.log' -Wait -PassThru; Say "msi exit $($p.ExitCode)"
Say (Get-ItemProperty HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*, HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\* -ErrorAction SilentlyContinue | Where-Object { $_.DisplayName -match 'ghostlane|olcbox' } | Format-List DisplayName, DisplayVersion, Publisher, DisplayIcon, EstimatedSize, URLInfoAbout, HelpLink, InstallLocation, NoModify, Comments)
$links = Get-ChildItem "$env:ProgramData\Microsoft\Windows\Start Menu", "$env:APPDATA\Microsoft\Windows\Start Menu", "$env:PUBLIC\Desktop", "$env:USERPROFILE\Desktop" -Recurse -Filter '*host*.lnk' -ErrorAction SilentlyContinue
$sh = New-Object -ComObject WScript.Shell
foreach ($l in $links) { $s = $sh.CreateShortcut($l.FullName); Say "$($l.FullName) -> $($s.TargetPath) | icon $($s.IconLocation) | '$($s.Description)'" }
$exe = $links | ForEach-Object { $sh.CreateShortcut($_.FullName).TargetPath } | Where-Object { $_ -like '*.exe' } | Select-Object -First 1
if (-not $exe) { $exe = (Get-ChildItem 'C:\Program Files', "$env:LOCALAPPDATA" -Recurse -Filter Ghostlane.exe -ErrorAction SilentlyContinue)[0].FullName }
Say "exe $exe"
Get-ChildItem (Split-Path $exe) -Recurse -Filter *.exe | ForEach-Object { $v = $_.VersionInfo; Say "$($_.Name) | desc '$($v.FileDescription)' | company '$($v.CompanyName)' | product '$($v.ProductName)' | $($v.FileVersion) | '$($v.LegalCopyright)'" }
Shot 'win-01-desktop-installed'

# Start, as a person looks for it
[Windows.Forms.SendKeys]::SendWait('^{ESC}'); Start-Sleep 4; [Windows.Forms.SendKeys]::SendWait('Ghostlane'); Start-Sleep 8; Shot 'win-02-start-search'
[Windows.Forms.SendKeys]::SendWait('{ESC}'); Start-Sleep 1; [Windows.Forms.SendKeys]::SendWait('{ESC}'); Start-Sleep 1
Start-Process 'ms-settings:appsfeatures'; Start-Sleep 12; Shot 'win-03-installed-apps'
Get-Process SystemSettings -ErrorAction SilentlyContinue | Stop-Process -Force

Start-Process $exe
function Window { (Get-Process Ghostlane -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1).MainWindowHandle }
$h = $null; foreach ($i in 1..60) { $h = Window; if ($h) { break }; Start-Sleep 1 }
Start-Sleep 12; [void][L.W]::SetForegroundWindow($h); Start-Sleep 1; Shot 'win-04-opened'
foreach ($s in @(@(446,820,'430'), @(656,820,'640'), @(1000,820,'980'), @(1616,1000,'1600'))) { [void][L.W]::MoveWindow($h, 60, 10, $s[0], $s[1], $true); Start-Sleep 3; Shot "win-05-wide-$($s[2])" }
[void][L.W]::MoveWindow($h, 60, 10, 446, 820, $true)
# close to the tray
[void][L.W]::PostMessage($h, 0x10, [IntPtr]::Zero, [IntPtr]::Zero); Start-Sleep 5
Say "after closing: visible $([L.W]::IsWindowVisible($h)), processes $((Get-Process Ghostlane -ErrorAction SilentlyContinue).Count)"
Shot 'win-06-closed'
$chev = Named '*idden*'; if ($chev) { $m = Middle $chev; Click $m[0] $m[1]; Start-Sleep 3 } else { Say 'no chevron' }
Shot 'win-07-tray'
# The icons of the flyout have no names there: ours is the newest, the first of them.
if ($chev) {
  $x = $m[0] - 41; $y = $m[1] - 61
  [void][L.W]::SetCursorPos($x, $y); Start-Sleep 3; Shot 'win-08-tray-tooltip'
  Click $x $y -Right; Start-Sleep 2; Shot 'win-09-tray-menu'; [Windows.Forms.SendKeys]::SendWait('{ESC}'); Start-Sleep 2
  Shot 'win-09a-after-escape'
  # The flyout stays open under the menu; where it has gone, it is opened again.
  Click $x $y; Start-Sleep 3
  if (-not ([L.W]::IsWindowVisible($h))) { Say 'the flyout had closed'; $chev = Named '*idden*'; $m = Middle $chev; Click $m[0] $m[1]; Start-Sleep 3; Click $x $y; Start-Sleep 3 }
  Say "after a left click on the tray icon: visible $([L.W]::IsWindowVisible($h))"; Shot 'win-10-tray-left-click'
  [void][L.W]::PostMessage($h, 0x10, [IntPtr]::Zero, [IntPtr]::Zero); Start-Sleep 3
}
# a second start brings the window back
Start-Process $exe; Start-Sleep 12; Say "after a second start: visible $([L.W]::IsWindowVisible($h)), processes $((Get-Process Ghostlane -ErrorAction SilentlyContinue).Count)"; Shot 'win-11-second-start'
# minimised, and started again; a link; the settings; killed and started anew
Add-Type -Namespace L -Name R -MemberDefinition @'
public struct RECT { public int l, t, r, b; }
[DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
[DllImport("user32.dll")] public static extern bool IsIconic(IntPtr h);
'@
function Rect($w) { $r = New-Object L.R+RECT; [void][L.R]::GetWindowRect($w, [ref]$r); "$($r.r - $r.l)x$($r.b - $r.t) at $($r.l),$($r.t)" }
[void][L.W]::ShowWindow($h, 6); Start-Sleep 2; Say "minimised: iconic $([L.R]::IsIconic($h))"
Start-Process $exe; Start-Sleep 10; Say "a second start of a minimised one: iconic $([L.R]::IsIconic($h)), $(Rect $h)"; Shot 'win-11a-second-start-minimised'
Start-Process 'ghostlane://add?url=https%3A%2F%2Fexample.invalid%2Fsub'; Start-Sleep 12; Shot 'win-11b-link'
[void][L.W]::MoveWindow($h, 200, 40, 516, 760, $true); Start-Sleep 3; Say "moved: $(Rect $h)"
Get-Process Ghostlane | Stop-Process -Force; Start-Sleep 4; Start-Process $exe
$h = $null; foreach ($i in 1..60) { $h = Window; if ($h) { break }; Start-Sleep 1 }; Start-Sleep 12; Say "started anew: $(Rect $h)"; Shot 'win-11c-anew'
# the light taskbar
Set-ItemProperty HKCU:\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize SystemUsesLightTheme 1
Set-ItemProperty HKCU:\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize AppsUseLightTheme 1
Stop-Process -Name explorer -Force; Start-Sleep 10; if (-not (Get-Process explorer -ErrorAction SilentlyContinue)) { Start-Process explorer; Start-Sleep 10 }
$chev = Named '*idden*'; if ($chev) { $m = Middle $chev; Click $m[0] $m[1]; Start-Sleep 3 }; Shot 'win-12-light-taskbar-after-explorer-restart'
Say (Get-NetAdapter -IncludeHidden | Where-Object { $_.Name -match 'olc|ghost' } | Format-List Name, InterfaceDescription)
exit 0
