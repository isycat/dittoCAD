# Measures the memory the app holds on a file, on this PC, with a copy of the app image the last deploy built (never the
# installed one, never the deploy's own image while a deploy may use it). The app runs the orbit check (its window off
# every screen, never focused, driven by events posted inside the app) with the installed app's options, plus native
# memory tracking. Every -Every seconds it writes one line: the heap's size and use, the process's private and working
# set bytes, the working set it alone holds (Task Manager's Memory column, as other apps are compared by) and the orbit
# check's phase; every -HistogramEvery samples a live class histogram (after a full collection) and the native memory
# summary go to files beside the log. The run is ended after -Limit seconds.
# Each line also has the native memory the JVM tracks and the process's private bytes beyond it and the heap: what the GPU
# driver, wgpu and other native libraries hold. -Jvm adds options to the app's, as a run with -Jvm '-XX:SoftMaxHeapSize=2g'.
# -FullJdk runs the image's jar on the settings' RuntimeJdk rather than the image's own runtime, which leaves out modules
# such as jdk.jfr: for a flight recording (-Jvm '-XX:StartFlightRecording=...'); its AOT cache is then not used.
#   powershell -File tools\deploy\memory-probe.ps1 -Config <settings.psd1> -File <model or STEP file> [-Every 5] [-HistogramEvery 6] [-Limit 900] [-Jvm <options>] [-FullJdk] [-Name <run>]
param([Parameter(Mandatory)][string]$Config, [Parameter(Mandatory)][string]$File, [int]$Every = 5, [int]$HistogramEvery = 6, [int]$Limit = 900, [string[]]$Jvm = @(), [switch]$FullJdk, [string]$Name = 'run')
$ErrorActionPreference = 'Stop'
$cfg = Import-PowerShellDataFile $Config
$source = "$($cfg.Worktree)\dittocad-desktop\build\app-image\dittoCAD"
$jcmd = "$($cfg.RuntimeJdk)\bin\jcmd.exe"
if (-not (Test-Path "$source\runtime\bin\java.exe")) { "MEMORY PROBE FAILED: no app image at $source (run a deploy first)"; exit 1 }
if (-not (Test-Path $jcmd)) { "MEMORY PROBE FAILED: no jcmd at $jcmd (RuntimeJdk in the settings)"; exit 1 }
if (-not (Test-Path $File)) { "MEMORY PROBE FAILED: no file $File"; exit 1 }
$img = Join-Path $cfg.StateDir 'memory-probe\image'
$out = Join-Path $cfg.StateDir "memory-probe\$Name"
New-Item -ItemType Directory -Force $out | Out-Null
New-Item -ItemType Directory -Force $img | Out-Null
# /IS /IT: a file the build made anew with the same size and time (the jar-packed wgpu library) is copied as well.
robocopy $source $img /MIR /IS /IT /NFL /NDL /NJH /NJS /NP | Out-Null
Get-ChildItem $out -Filter 'histogram-*.txt' | Remove-Item
Get-ChildItem $out -Filter 'native-*.txt' | Remove-Item
$java = if ($FullJdk) { "$($cfg.RuntimeJdk)\bin\java.exe" } else { "$img\runtime\bin\java.exe" }
$jar = Get-ChildItem "$img\app" -Filter *.jar | Sort-Object Length -Descending | Select-Object -First 1
$gc = Join-Path $out 'gc.log'
Remove-Item $gc -ErrorAction SilentlyContinue
# The installed app's options (appJvmOptions in dittocad-desktop/build.gradle.kts), and native memory tracking; named apart
# from -Jvm, as PowerShell names ignore case and one would overwrite the other.
$opts = @('-Djpackage.app-version=1.0', '--enable-native-access=ALL-UNNAMED', '-XX:+ExplicitGCInvokesConcurrent', '-XX:GCTimeRatio=4',
    '-XX:MaxHeapFreeRatio=30', '-XX:MinHeapFreeRatio=10', '-XX:G1PeriodicGCInterval=5000', '-XX:NativeMemoryTracking=summary',
    "-Xlog:gc*:file=\`"$gc\`":time")
$opts += $Jvm
$aot = "$img\app\dittoCAD.aot"
if ((Test-Path $aot) -and -not $FullJdk) { $opts += "-XX:AOTCache=$aot" }
$log = Join-Path $out 'app.log'
$args_ = $opts + @('-cp', "`"$($jar.FullName)`"", 'dittocad.desktop.MainKt', '--orbit-check', '5', "`"$File`"")
$p = Start-Process $java -ArgumentList $args_ -PassThru -WindowStyle Hidden -RedirectStandardOutput $log -RedirectStandardError "$log.err"
$null = $p.Handle
$started = Get-Date
$samples = Join-Path $out 'samples.txt'
"seconds heapMB usedMB privateMB workingMB ownMB nmtMB untrackedMB phase" | Set-Content $samples
$k = 0
while (-not $p.HasExited -and ((Get-Date) - $started).TotalSeconds -lt $Limit) {
    Start-Sleep -Seconds $Every
    if ($p.HasExited) { break }
    $p.Refresh()
    $heap = (& $jcmd $p.Id GC.heap_info 2>$null | Select-String 'garbage-first heap\s+total (?:reserved \d+K, committed )?(\d+)K, used (\d+)K' | Select-Object -First 1)
    $total, $used = if ($heap) { ([long]$heap.Matches[0].Groups[1].Value / 1024), ([long]$heap.Matches[0].Groups[2].Value / 1024) } else { 0, 0 }
    $nmt = (& $jcmd $p.Id VM.native_memory summary 2>$null | Select-String 'Total: reserved=\d+KB, committed=(\d+)KB' | Select-Object -First 1)
    $nmtMB = if ($nmt) { [long]$nmt.Matches[0].Groups[1].Value / 1024 } else { 0 }
    $phase = (Select-String -Path $log -Pattern '^orbit check' -ErrorAction SilentlyContinue | Select-Object -Last 1).Line
    $s = [int]((Get-Date) - $started).TotalSeconds
    $private = [long]($p.PrivateMemorySize64 / 1MB)
    # The working set the process alone holds: what Task Manager's Memory column shows, as other apps are measured by.
    $own = [long]((Get-CimInstance Win32_PerfFormattedData_PerfProc_Process -Filter "IDProcess=$($p.Id)").WorkingSetPrivate / 1MB)
    "$s $([long]$total) $([long]$used) $private $([long]($p.WorkingSet64 / 1MB)) $own $([long]$nmtMB) $($private - [long]$nmtMB) $phase" | Add-Content $samples
    if ($k % $HistogramEvery -eq 0) {
        & $jcmd $p.Id GC.class_histogram 2>$null | Select-Object -First 60 | Set-Content (Join-Path $out "histogram-$s.txt")
        & $jcmd $p.Id VM.native_memory summary 2>$null | Set-Content (Join-Path $out "native-$s.txt")
    }
    $k++
}
$ended = if ($p.HasExited) { "exit $($p.ExitCode)" } else { $p.Kill(); "STOPPED after ${Limit}s" }
"MEMORY PROBE $(Split-Path $File -Leaf): $ended; samples, live histograms and native summaries in $out"
Get-Content $samples
