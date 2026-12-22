# Clicks through the installed Windows app and photographs it. For GitHub's
# computers, because it takes over the mouse: tour.ps1 INSTALLER FOLDER
param([string]$msi, [string]$out)
$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Force $out | Out-Null; $out = (Resolve-Path $out).Path
Set-DisplayResolution -Width 1920 -Height 1080 -Force -ErrorAction SilentlyContinue
Add-Type -AssemblyName System.Drawing, System.Windows.Forms
Add-Type @"
using System; using System.Runtime.InteropServices;
public static class W {
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern IntPtr FindWindow(string c, string t);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out R r);
  [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] public static extern int GetWindowLong(IntPtr h, int i);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, int x, int y, int d, IntPtr e);
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  public struct R { public int Left, Top, Right, Bottom; }
}
"@
[W]::SetProcessDPIAware() | Out-Null
$problems = 0
function check($what, $ok) { if ($ok) { "ok    $what" } else { "WRONG $what"; $script:problems++ } }
function rect($t = "proveit") { $r = New-Object W+R; [W]::GetWindowRect([W]::FindWindow("SunAwtFrame", $t), [ref]$r) | Out-Null; $r }
function shot($name) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $i = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $g = [System.Drawing.Graphics]::FromImage($i); $g.CopyFromScreen(0, 0, 0, 0, $i.Size); $i.Save("$out\$name.png"); $g.Dispose(); $i.Dispose()
}
function press($x, $y, $hold = 40, $rest = 700) { $r = rect; [W]::SetCursorPos($r.Left + $x, $r.Top + $y) | Out-Null; Start-Sleep -Milliseconds 150; [W]::mouse_event(2, 0, 0, 0, 0); Start-Sleep -Milliseconds $hold; [W]::mouse_event(4, 0, 0, 0, 0); Start-Sleep -Milliseconds $rest }
function enter($t) { [System.Windows.Forms.SendKeys]::SendWait($t); Start-Sleep -Milliseconds 600 }
function open { $script:app = Start-Process $exe -PassThru -RedirectStandardError "$out\stderr.txt"; for ($i = 0; $i -lt 80 -and -not [W]::IsWindowVisible([W]::FindWindow("SunAwtFrame", "proveit")); $i++) { Start-Sleep -Milliseconds 250 }; Start-Sleep 3; [W]::SetForegroundWindow([W]::FindWindow("SunAwtFrame", "proveit")) | Out-Null }
function files($f) { @(Get-ChildItem -Recurse $data -Filter $f -ErrorAction SilentlyContinue) }

$i = Start-Process msiexec -ArgumentList "/i `"$msi`" /qn /l*v `"$out\install.txt`"" -Wait -PassThru
check "installs without questions ($($i.ExitCode))" ($i.ExitCode -eq 0)
$exe = (Get-ChildItem -Recurse $env:LOCALAPPDATA, $env:ProgramFiles -Filter proveit.exe -ErrorAction SilentlyContinue | Select-Object -First 1).FullName; "at $exe"
check "is in the start menu" ((Get-ChildItem -Recurse "$env:APPDATA\Microsoft\Windows\Start Menu", "$env:ProgramData\Microsoft\Windows\Start Menu" -Filter "proveit*.lnk").Count -gt 0)

$env:PROVEIT_CAMERA = "-re -f lavfi -i testsrc=size=640x360:rate=10"
$data = "$env:LOCALAPPDATA\io.github.edwrdq.proveit"
open; shot "01-start"; $r = rect; check "window is $($r.Right - $r.Left) x $($r.Bottom - $r.Top)" (($r.Right - $r.Left) -eq 1200)
press 85 206; enter "chem{ENTER}"; press 275 443; enter "7{ENTER}"; shot "02-chosen"
press 85 320; press 1050 600 40 12000; shot "03-recording"
check "frames are kept: $((files '*.jpg').Count)" ((files "*.jpg").Count -ge 2)
check "the computer stays awake" ((powercfg /requests | Out-String) -match "proveit")
press 460 692 40 1500; shot "04-corner"
$c = [W]::FindWindow("SunAwtFrame", "proveit timer"); check "the corner timer stays on top" ([W]::IsWindowVisible($c) -and ([W]::GetWindowLong($c, -20) -band 8))
Start-Process $exe -Wait; Start-Sleep 2; shot "05-opened-again" # a second start only shows the first
press 1110 692 1400 4000; shot "06-finished"
check "video is made" ((files "video.mp4").Count -eq 1 -and (files "*.jpg" | Where-Object Name -ne "still.jpg").Count -eq 0)
press 1020 670 40 500; shot "07-playing"; Start-Sleep 2
press 973 625; $kept = @(Get-ChildItem "$([Environment]::GetFolderPath('MyVideos'))\proveit *.mp4"); check "saved as $($kept.Name)" ($kept.Count -eq 1)
press 1030 585; $copied = [System.Windows.Forms.Clipboard]::GetFileDropList(); check "share copies $copied" ($copied.Count -eq 1)

# Dark mode while it is open.
$theme = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"; New-Item $theme -Force | Out-Null
press 1120 625 40 1000; shot "08-history"
Set-ItemProperty $theme AppsUseLightTheme 0 -Type DWord; Start-Sleep 3; shot "09-dark"; Set-ItemProperty $theme AppsUseLightTheme 1 -Type DWord
Stop-Process -Name proveit -Force; Start-Sleep 2

# The screen instead of the webcam. Killed in the middle, too.
$before = (files "*.jpg").Count
open; press 340 693 40 4000; shot "10-my-screen"; press 1050 600 40 12000; shot "11-filming-the-screen"
$new = (files "*.jpg").Count - $before; check "frames of the screen: $new" ($new -ge 2)
# The app takes the old way of filming where the new one does not start. This says why.
"the new way: " + (& (Get-Process ffmpeg).Path -hide_banner -loglevel error -f lavfi -i "gfxcapture=monitor_idx=0:max_framerate=5,hwdownload,format=bgra" -frames:v 2 -f null - 2>&1 | Select-Object -First 4 | Out-String)
files "*.jpg" | Where-Object Name -ne "still.jpg" | Select-Object -First 1 | ForEach-Object { Copy-Item $_.FullName "$out\12-one-frame.jpg" }
Get-Process ffmpeg -ErrorAction SilentlyContinue | ForEach-Object { (Get-CimInstance Win32_Process -Filter "ProcessId=$($_.Id)").CommandLine }
Stop-Process -Name proveit -Force; Start-Sleep 3
check "ffmpeg goes when the app does" (-not (Get-Process ffmpeg -ErrorAction SilentlyContinue))
open; shot "13-carry-on"

# Without a stand-in: this computer has no webcam, and the list must not break.
Stop-Process -Name proveit -Force; Start-Sleep 1; Remove-Item Env:PROVEIT_CAMERA; Remove-Item -Recurse -Force $data
open; [System.Windows.Forms.SendKeys]::SendWait(" "); $r = rect
$x = $r.Right - $r.Left; press ($x - 65) 20 40 1500; shot "14-maximized"; $m = rect
check "maximized leaves the taskbar: $($m.Left) $($m.Top) $($m.Right) $($m.Bottom)" ($m.Bottom -le [System.Windows.Forms.Screen]::PrimaryScreen.WorkingArea.Bottom -and $m.Right -eq 1920)
Stop-Process -Name proveit -Force; Start-Sleep 1
Get-Content "$out\stderr.txt" -ErrorAction SilentlyContinue | Select-Object -First 20

$u = Start-Process msiexec -ArgumentList "/x `"$msi`" /qn" -Wait -PassThru
check "uninstalls, and leaves the sessions" ($u.ExitCode -eq 0 -and -not (Test-Path $exe) -and (Test-Path $data))
"$problems wrong"; exit $problems
