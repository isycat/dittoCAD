# Measures the memory the app holds on a file, on this PC, with a copy of the app image the last deploy built (never the
# installed one, never the deploy's own image while a deploy may use it). The app runs the orbit check (its window off
# every screen, never focused, driven by events posted inside the app) with the installed app's options, plus native
# memory tracking. Every -Every seconds it writes one line: the heap's size and use, the process's private and working
# set bytes, and the orbit check's phase; every -HistogramEvery samples a live class histogram (after a full
# collection) and the native memory summary go to files beside the log. The run is ended after -Limit seconds.
#   powershell -File tools\deploy\memory-probe.ps1 -Config <settings.psd1> -File <model or STEP file> [-Every 5] [-HistogramEvery 6] [-Limit 900]
param([Parameter(Mandatory)][string]$Config, [Parameter(Mandatory)][string]$File, [int]$Every = 5, [int]$HistogramEvery = 6, [int]$Limit = 900)
$ErrorActionPreference = 'Stop'
$cfg = Import-PowerShellDataFile $Config
$source = "$($cfg.Worktree)\dittocad-desktop\build\app-image\dittoCAD"
$jcmd = "$($cfg.RuntimeJdk)\bin\jcmd.exe"
if (-not (Test-Path "$source\runtime\bin\java.exe")) { "MEMORY PROBE FAILED: no app image at $source (run a deploy first)"; exit 1 }
if (-not (Test-Path $jcmd)) { "MEMORY PROBE FAILED: no jcmd at $jcmd (RuntimeJdk in the settings)"; exit 1 }
if (-not (Test-Path $File)) { "MEMORY PROBE FAILED: no file $File"; exit 1 }
$out = Join-Path $cfg.StateDir 'memory-probe'
$img = Join-Path $out 'image'
New-Item -ItemType Directory -Force $out | Out-Null
robocopy $source $img /MIR /NFL /NDL /NJH /NJS /NP | Out-Null
Get-ChildItem $out -Filter 'histogram-*.txt' | Remove-Item
Get-ChildItem $out -Filter 'native-*.txt' | Remove-Item
$java = "$img\runtime\bin\java.exe"
$jar = Get-ChildItem "$img\app" -Filter *.jar | Sort-Object Length -Descending | Select-Object -First 1
$gc = Join-Path $out 'gc.log'
Remove-Item $gc -ErrorAction SilentlyContinue
# The installed app's options (appJvmOptions in dittocad-desktop/build.gradle.kts), and native memory tracking.
$jvm = @('-Djpackage.app-version=1.0', '--enable-native-access=ALL-UNNAMED', '-XX:+ExplicitGCInvokesConcurrent', '-XX:GCTimeRatio=4',
    '-XX:MaxHeapFreeRatio=30', '-XX:MinHeapFreeRatio=10', '-XX:G1PeriodicGCInterval=5000', '-XX:NativeMemoryTracking=summary',
    "-Xlog:gc*:file=\`"$gc\`":time")
$aot = "$img\app\dittoCAD.aot"
if (Test-Path $aot) { $jvm += "-XX:AOTCache=$aot" }
$log = Join-Path $out 'app.log'
$args_ = $jvm + @('-cp', "`"$($jar.FullName)`"", 'dittocad.desktop.MainKt', '--orbit-check', '5', "`"$File`"")
$p = Start-Process $java -ArgumentList $args_ -PassThru -WindowStyle Hidden -RedirectStandardOutput $log -RedirectStandardError "$log.err"
$null = $p.Handle
$started = Get-Date
$samples = Join-Path $out 'samples.txt'
"seconds heapMB usedMB privateMB workingMB phase" | Set-Content $samples
$k = 0
while (-not $p.HasExited -and ((Get-Date) - $started).TotalSeconds -lt $Limit) {
    Start-Sleep -Seconds $Every
    if ($p.HasExited) { break }
    $p.Refresh()
    $heap = (& $jcmd $p.Id GC.heap_info 2>$null | Select-String 'garbage-first heap\s+total (?:reserved \d+K, committed )?(\d+)K, used (\d+)K' | Select-Object -First 1)
    $total, $used = if ($heap) { ([long]$heap.Matches[0].Groups[1].Value / 1024), ([long]$heap.Matches[0].Groups[2].Value / 1024) } else { 0, 0 }
    $phase = (Select-String -Path $log -Pattern '^orbit check' -ErrorAction SilentlyContinue | Select-Object -Last 1).Line
    $s = [int]((Get-Date) - $started).TotalSeconds
    "$s $([long]$total) $([long]$used) $([long]($p.PrivateMemorySize64 / 1MB)) $([long]($p.WorkingSet64 / 1MB)) $phase" | Add-Content $samples
    if ($k % $HistogramEvery -eq 0) {
        & $jcmd $p.Id GC.class_histogram 2>$null | Select-Object -First 60 | Set-Content (Join-Path $out "histogram-$s.txt")
        & $jcmd $p.Id VM.native_memory summary 2>$null | Set-Content (Join-Path $out "native-$s.txt")
    }
    $k++
}
$ended = if ($p.HasExited) { "exit $($p.ExitCode)" } else { $p.Kill(); "STOPPED after ${Limit}s" }
"MEMORY PROBE $(Split-Path $File -Leaf): $ended; samples, live histograms and native summaries in $out"
Get-Content $samples
