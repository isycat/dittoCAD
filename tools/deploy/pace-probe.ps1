# Measures how evenly the app's frames come on a file, on this PC, with the app image the last deploy built. The window
# is the orbit check's: off every screen, never focused, driven by events posted inside the app, its own pixels only,
# and the run is ended after -Limit seconds whatever happens. Prints the pace lines of each phase (the window's frames,
# and the model's frames as they reached its surface) and the stalls the stall watch caught.
#   powershell -File tools\deploy\pace-probe.ps1 -Config <settings.psd1> -File <model or STEP file> [-Seconds 5] [-Limit 900] [-Mailbox]
# Off every screen Windows lets a Fifo surface present only every other refresh: half the screen's rate is full pace
# there. -Mailbox asks the surface for Mailbox, which is not capped off-screen.
param([Parameter(Mandatory)][string]$Config, [Parameter(Mandatory)][string]$File, [int]$Seconds = 5, [int]$Limit = 900, [switch]$Mailbox)
$ErrorActionPreference = 'Stop'
$cfg = Import-PowerShellDataFile $Config
$img = "$($cfg.Worktree)\dittocad-desktop\build\app-image\dittoCAD"
$java = "$img\runtime\bin\java.exe"
$jar = Get-ChildItem "$img\app" -Filter *.jar | Sort-Object Length -Descending | Select-Object -First 1
if (-not (Test-Path $java) -or -not $jar) { "PACE PROBE FAILED: no app image at $img (run a deploy first)"; exit 1 }
if (-not (Test-Path $File)) { "PACE PROBE FAILED: no file $File"; exit 1 }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($jar.FullName)
$manifest = (New-Object System.IO.StreamReader(($zip.Entries | Where-Object FullName -eq 'META-INF/MANIFEST.MF').Open())).ReadToEnd()
$zip.Dispose()
$commit = ([regex]::Match($manifest, 'Git-Commit: (\S+)')).Groups[1].Value
$out = Join-Path $cfg.StateDir 'pace-probe.log'
# Pauses of the whole JVM, garbage collections and other safepoints, logged with the time of day: a frame the stall
# watch looked at only once in a second was one in which every thread stood still. The file's name is quoted for the
# JVM, its drive's colon being -Xlog's separator, and the quotes escaped so the command line keeps them.
$gc = Join-Path $cfg.StateDir 'pace-probe-gc.log'
Remove-Item $gc -ErrorAction SilentlyContinue
$jvm = @('-Djpackage.app-version=1.0', '--enable-native-access=ALL-UNNAMED', '-XX:+ExplicitGCInvokesConcurrent', '-Ddittocad.stallWatch=true', "-Xlog:gc,safepoint:file=\`"$gc\`":time")
if ($Mailbox) { $jvm += '-Ddittocad.presentMode=mailbox' }
$args_ = $jvm + @('-cp', "`"$($jar.FullName)`"", 'dittocad.desktop.MainKt', '--orbit-check', "$Seconds", "`"$File`"")
$p = Start-Process $java -ArgumentList $args_ -PassThru -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError "$out.err"
$null = $p.Handle
$ended = if ($p.WaitForExit($Limit * 1000)) { "exit $($p.ExitCode)" } else { $p.Kill(); "STOPPED after ${Limit}s" }
"PACE PROBE commit $commit, $(Split-Path $File -Leaf), $Seconds s a phase$(if ($Mailbox) { ', Mailbox' }): $ended"
Select-String -Path $out -Pattern '^orbit check|^stall watch|^  ' | ForEach-Object Line
Select-String -Path "$out.err" -Pattern '(?i)exception|check failed' | Select-Object -First 5 | ForEach-Object Line
# The pauses of 20 ms or more: a collection's own line ends in its milliseconds, a safepoint's in its total nanoseconds.
"pauses of 20 ms or more:"
Get-Content $gc -ErrorAction SilentlyContinue | Where-Object {
    ($_ -match ' (\d+\.\d+)ms$' -and [double]$Matches[1] -ge 20) -or ($_ -match 'Total: (\d+) ns' -and [double]$Matches[1] -ge 20e6)
}
