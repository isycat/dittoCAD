# Builds the desktop app image from a worktree at origin/dev, trains its AOT cache and packs it into one portable
# dittoCAD.exe (Java runtime included) in PortableDir, the only place it installs. Prints a few status lines; the first
# word says what happened (UNCHANGED, BUILD FAILED, CHECK FAILED, DEPLOYED, CHECKED...).
#   powershell -File tools\deploy\deploy-exe.ps1 -Config <settings.psd1> [-Force]
# Two stages, so the exe is installed within minutes of a push (owner rule: 5 minutes from dev to the installed exe):
# 1. Before the install: the build, the GPU and MCP checks with the AOT training beside them, the pack, and the packed
#    exe's own window check, alone in an empty folder with its AOT cache required. A failure installs nothing.
# 2. After the install: every other check (the window check on every file, UI check, orbit, UI edits, window edits, face
#    moves), several at once (CheckParallel, 3 unless the settings say). A blocking failure puts back the last exe that
#    passed every check (StateDir\good) and marks the commit failed; DEPLOYED then CHECKED means every check passed.
# The window and exe checks are smoke checks of the shipped app, not its tests: the tests run before each push.
# Without PortableDir in the settings it only checks: it builds the worktree as it stands (no fetch, no checkout), runs
# every check and stops, printing CHECKS OK or CHECK FAILED. A new --ui-edit check lands on probation: until it has
# passed once on the PC its failure is reported and blocks nothing (core-checks.txt beside this).
# The settings file (see deploy.example.psd1) names the build worktree, the install folder (PortableDir), the JDK the
# image ships, a folder for state and logs, and optional extra files: STEP files to open in the checks and the AOT
# training, and face moves that once crashed the app. It writes nowhere else: no launcher folder, no images.
# Each deploy adds a line to StateDir	imings.log with how long each step took.
# Rules it keeps (owner 2026-11-12): one build at a time, only when dev moved and something the exe ships changed;
# ~10 minutes between deploys, except after a failure; a moved dev is built within 40 minutes of the last deploy.
param([Parameter(Mandatory)][string]$Config, [switch]$Force)
$ErrorActionPreference = 'Continue'
# wgpu's native library is built with cargo (:wgpuNativeBuild); a process started from here has no cargo on its PATH.
$cargoBin = Join-Path $env:USERPROFILE '.cargo\bin'
if ((Test-Path $cargoBin) -and ($env:PATH -notlike "*$cargoBin*")) { $env:PATH = "$cargoBin;$env:PATH" }
$cfg = Import-PowerShellDataFile $Config
# bindgen, in wgpu-native's build, needs libclang: the settings may name the folder holding libclang.dll.
if ($cfg.LibclangPath -and (Test-Path $cfg.LibclangPath)) { $env:LIBCLANG_PATH = $cfg.LibclangPath }
$wt = $cfg.Worktree
$dst = $cfg.PortableDir
$jdk = $cfg.RuntimeJdk
$home_ = $cfg.StateDir
$stepFiles = @($cfg.StepFiles | Where-Object { $_ -and (Test-Path $_) })
$faceMoves = @($cfg.FaceMoves | Where-Object { $_ -and (Test-Path $_.File) })
$uiEdits = @($cfg.UiEdits | Where-Object { $_ -and (Test-Path $_.File) })
# The edits that build their own model (tools/deploy/own-model-edits.txt, hold-menus) run before every push as
# OwnModelEditsTest; the deploy runs only the edits the settings name on their own files.
New-Item -ItemType Directory -Force $home_ | Out-Null
$state = Join-Path $home_ 'last-built.txt'
$failed = Join-Path $home_ 'failed.txt'
$checkOnly = -not $dst
if ($cfg.Install) { "NOTE Install is no longer used and nothing is written to $($cfg.Install): PortableDir is the only install" }
if (-not (Test-Path "$wt\.git") -or (git -C $wt rev-parse --show-toplevel 2>$null) -ne ($wt -replace '\\', '/')) { "GUARD worktree missing or wrong: $wt"; exit 2 }
if ($checkOnly) { $new = (git -C $wt rev-parse HEAD).Trim(); $Force = $true; $state = Join-Path $home_ 'check-only-state.txt'; $failed = Join-Path $home_ 'check-only-failed.txt' }
else {
git -C $wt fetch -q origin dev 2>$null
$new = (git -C $wt rev-parse origin/dev).Trim()
}
# Pin: a known-good commit to install while dev carries a crash; the file is removed when the fix lands.
$pinFile = Join-Path $home_ 'pin.txt'
if (Test-Path $pinFile) { $new = (git -C $wt rev-parse (Get-Content $pinFile).Trim()).Trim() }
$old = if (Test-Path $state) { (Get-Content $state).Trim() } else { '' }
# Commits that ship nothing in the desktop exe (web-only, docs, tools, tests) count as dev not moving.
if (-not $Force -and $old -and $new -ne $old) {
    $shipped = git -C $wt diff --name-only "$old..$new" 2>$null | Where-Object { $_ -notmatch '^(dittocad-web/|docs/|tools/)|\.md$|/src/(jvmTest|commonTest|test|wasmJsTest|jsTest)/' }
    if (-not $shipped) { "UNCHANGED nothing-shipped $new"; exit 0 }
}
# An urgent fix (a regex over commit subjects in urgent.txt, e.g. a crash fix) builds at once, past the rest.
$urgentFile = Join-Path $home_ 'urgent.txt'
if (-not $Force -and $old -and $new -ne $old -and (Test-Path $urgentFile)) {
    $pattern = (Get-Content $urgentFile).Trim()
    if (git -C $wt log --format='%s' --no-merges "$old..$new" 2>$null | Where-Object { $_ -match $pattern }) { $Force = $true; "URGENT fix found" }
}
# A deployed exe at least every hour, build time and a failed try included: a moved dev builds by 40 minutes.
if ((Test-Path $state) -and ((Get-Date) - (Get-Item $state).LastWriteTime).TotalMinutes -ge 40 -and $new -ne $old -and -not ((Test-Path $failed) -and (Get-Content $failed).Trim() -eq $new)) { $Force = $true }
if (-not $Force -and $new -eq $old) { "UNCHANGED $new"; exit 0 }
if (-not $Force -and (Test-Path $failed) -and (Get-Content $failed).Trim() -eq $new) { "UNCHANGED failed $new"; exit 0 }
# Ten minutes between deploys; a failed build is fixed by the next push, which builds at once.
if (-not $Force -and -not (Test-Path $failed) -and (Test-Path $state) -and ((Get-Date) - (Get-Item $state).LastWriteTime).TotalMinutes -lt 10) { "UNCHANGED resting $new"; exit 0 }
if (-not $checkOnly) {
    git -C $wt checkout -q --detach $new 2>&1 | Out-Null
    if ((git -C $wt rev-parse HEAD).Trim() -ne $new) { "CHECKOUT FAILED: the worktree is not on $new"; exit 1 }
}
git -C $wt -c protocol.file.allow=always submodule update -q --init kotl compose-lib kool 2>&1 | Out-Null
# How long each step took, printed at the end and kept one line a deploy in StateDir\timings.log.
$clock = [Diagnostics.Stopwatch]::StartNew()
$times = [ordered]@{}
$lap = [Diagnostics.Stopwatch]::StartNew()
function Lap($step) { $times[$step] = [int]$lap.Elapsed.TotalSeconds; $lap.Restart() }
function Times { ($times.Keys | ForEach-Object { "$_ $($times[$_]) s" }) -join ', ' }
function Keep-Times($what) { Add-Content (Join-Path $home_ 'timings.log') "$(Get-Date -Format s) $new $what in $([int]$clock.Elapsed.TotalSeconds) s: $(Times)" }
# jpackage refuses an image folder that is left over, as a build stopped halfway leaves it.
Remove-Item -Recurse -Force "$wt\dittocad-desktop\build\app-image\dittoCAD" -ErrorAction SilentlyContinue
$log = Join-Path $home_ 'build.log'
# Gradle's daemon for this worktree stays warm between deploys when the settings ask (GradleDaemon = $true): it quits by
# itself after the idle time gradle.properties names. Otherwise each build starts and stops its own.
$daemon = if ($cfg.GradleDaemon) { '--daemon' } else { '--no-daemon' }
cmd.exe /c "start /normal /b /wait cmd.exe /c `"$wt\gradlew.bat -p $wt --console=plain $daemon :dittocad-desktop:appImage -PruntimeJdk=$jdk > `"$log`" 2>&1`""
if (-not (Select-String -Path $log -Pattern 'BUILD SUCCESSFUL' -Quiet)) {
    Set-Content $failed $new; "BUILD FAILED $new"; Select-String -Path $log -Pattern '^e: |What went wrong|FAILED' | Select-Object -First 8 | ForEach-Object { $_.Line }; exit 1
}
Lap 'build'
$img = "$wt\dittocad-desktop\build\app-image\dittoCAD"
$jarFile = Get-ChildItem "$img\app" -Filter *.jar | Sort-Object Length -Descending | Select-Object -First 1
$java = "$img\runtime\bin\java.exe"
# The toolkit's desktop program (toolkit.ui.host.PrivateDesktop), from the app's own classes: what it starts runs on a
# private desktop of its own from the start, so a window check runs in that very JVM, never started again there.
$desktop = Join-Path $home_ 'toolkit-desktop.exe'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$desktopFailure = try {
    $zip = [IO.Compression.ZipFile]::OpenRead($jarFile.FullName)
    try {
        $entry = $zip.GetEntry('toolkit/single/native/windows-x86_64/toolkit-desktop.exe')
        if ($entry) { [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $desktop, $true); $null } else { "the app's classes hold no toolkit-desktop.exe" }
    } finally { $zip.Dispose() }
} catch { "toolkit-desktop.exe was not written: $($_.Exception.Message)" }
if ($desktopFailure) { Set-Content $failed $new; "DESKTOP PROGRAM FAILED ${new}: $desktopFailure. The installed app stays as it was"; exit 1 }
# A run's whole process tree: a run on a private desktop is the desktop program and the JVM it started.
function Stop-Tree($process) { try { & taskkill.exe /T /F /PID $process.Id 2>&1 | Out-Null } catch { } }
# As the app's own options (appJvmOptions in dittocad-desktop/build.gradle.kts), so what is trained is what runs. Each
# run has a home folder of its own, as several run at once.
$homes = Join-Path $home_ 'homes'
Remove-Item -Recurse -Force $homes -ErrorAction SilentlyContinue
$scratchHome = Join-Path $home_ 'home'
New-Item -ItemType Directory -Force $scratchHome, $homes | Out-Null
$jvm = @('-Djpackage.app-version=1.0', '--enable-native-access=ALL-UNNAMED', '-XX:+ExplicitGCInvokesConcurrent', '-XX:GCTimeRatio=4', '-XX:MaxHeapFreeRatio=30', '-XX:MinHeapFreeRatio=10', '-XX:G1PeriodicGCInterval=5000', '-XX:-UsePerfData')
$model = Join-Path $home_ 'smoke-model.dittocad'
Copy-Item -Force "$wt\samples\sample-model.dittocad" $model
$quoted = @($stepFiles | ForEach-Object { "`"$_`"" })
# A check's java process, started and not waited for: Wait-Java gives its failure, or null where it passed.
function Start-Java($name, $limit, [string[]]$more, [switch]$OnPrivateDesktop) {
    $out = Join-Path $home_ "$name.log"
    $own = Join-Path $homes $name
    New-Item -ItemType Directory -Force $own | Out-Null
    # The check's own hang guard ends it first, naming what it waited on and every thread's stack, where it hangs.
    $guard = "-Ddittocad.hungAfterSeconds=$([Math]::Max(1, $limit - 30))"
    $arguments = $jvm + @("-Duser.home=`"$own`"", $guard) + $more
    $p = if ($OnPrivateDesktop) {
        Start-Process $desktop -ArgumentList (@("`"$java`"") + $arguments) -PassThru -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError "$out.err"
    } else {
        Start-Process $java -ArgumentList $arguments -PassThru -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError "$out.err"
    }
    $null = $p.Handle
    [pscustomobject]@{ Name = $name; Process = $p; Limit = $limit; Started = Get-Date; Out = $out }
}
function Wait-Java($run) {
    $left = [Math]::Max(0, [int]($run.Limit * 1000 - ((Get-Date) - $run.Started).TotalMilliseconds))
    if (-not $run.Process.WaitForExit($left)) { Stop-Tree $run.Process; return "$($run.Name) TIMEOUT after $($run.Limit)s" }
    $run.Process.WaitForExit()
    if ($run.Process.ExitCode -ne 0) { return "$($run.Name) FAILED exit $($run.Process.ExitCode): $((Get-Content "$($run.Out).err" | Select-String '(?i)check failed|error' | Select-Object -Last 2 | ForEach-Object Line) -join ' ')" }
    return $null
}
function Run-Java($name, $limit, [string[]]$more) { Wait-Java (Start-Java $name $limit $more) }
# Runs [jobs] (each Name, Limit, Args and, called with its failure or null, Done), [width] of them at a time.
function Run-Pool($jobs, $width) {
    $queue = New-Object Collections.Queue
    $jobs | ForEach-Object { $queue.Enqueue($_) }
    $running = @()
    while ($queue.Count -or $running.Count) {
        while ($queue.Count -and $running.Count -lt $width) { $j = $queue.Dequeue(); $running += , @{ Job = $j; Run = (Start-Java $j.Name $j.Limit $j.Args) } }
        # Woken by the first to end, or by the first one's limit.
        $handles = @($running | ForEach-Object {
            $h = New-Object Threading.ManualResetEvent $false
            $h.SafeWaitHandle = New-Object Microsoft.Win32.SafeHandles.SafeWaitHandle($_.Run.Process.Handle, $false)
            $h
        })
        $soonest = ($running | ForEach-Object { $_.Run.Limit * 1000 - ((Get-Date) - $_.Run.Started).TotalMilliseconds } | Measure-Object -Minimum).Minimum
        $null = [Threading.WaitHandle]::WaitAny([Threading.WaitHandle[]]$handles, [int][Math]::Max(0, $soonest))
        $still = @()
        foreach ($r in $running) {
            $over = ((Get-Date) - $r.Run.Started).TotalSeconds -ge $r.Run.Limit
            if (-not ($r.Run.Process.HasExited -or $over)) { $still += , $r; continue }
            $f = Wait-Java $r.Run
            & $r.Job.Done $f
        }
        $running = $still
    }
}
# Every exe this writes says what it is in Windows (its version resource): a product name, and a product version that is
# neither empty nor 0.0.0.0.
function Exe-Metadata-Failure($exe) {
    $info = (Get-Item $exe).VersionInfo
    if (-not $info.ProductName -or -not $info.ProductVersion -or $info.ProductVersion -eq '0.0.0.0') {
        return "EXE METADATA FAILED ${exe}: ProductName '$($info.ProductName)', ProductVersion '$($info.ProductVersion)'"
    }
    return $null
}
$cp = @('-cp', "`"$($jarFile.FullName)`"", 'dittocad.desktop.MainKt')

# --- Before the install: the build, two quick checks and the AOT cache, side by side. ---
# The AOT cache the image's launcher names (-XX:AOTCache=$APPDIR\dittoCAD.aot): without it the JVM does not start.
# Trained on a real off-screen window opening the sample and every STEP file, clicking faces on each (2026-11-16:
# 607 classes left out of the cache, against 2,307 when trained on the off-screen UI check). The training is no check:
# it leaves out the pointer rate check, which waits out the collision search first, and a step of it failing costs only
# the cache what that step would have loaded. The installed exe's own window check, below, is the check.
$aot = "$img\app\dittoCAD.aot"
$aotFloorMb = 150
Remove-Item $aot -ErrorAction SilentlyContinue
# The cache records its jar's and runtime's times; the portable exe unpacks every file with this one time, so the
# image gets it before training (Portable.cs FixedTime).
$fixedTime = New-Object DateTime 2020, 1, 1, 0, 0, 0, ([DateTimeKind]::Utc)
if (-not $checkOnly) {
    Get-ChildItem $img -Recurse -File | ForEach-Object { $_.LastWriteTimeUtc = $fixedTime }
    # Recorded by the training run, then made into the cache by a JVM of its own: made at the training run's exit, the
    # cache was made beside the collision search that run had left going, which took the cache twice as long.
    $aotConfig = "$img\app\dittoCAD.aotconf"
    Remove-Item $aotConfig -ErrorAction SilentlyContinue
    # On a private desktop from the start: started on this one, the window check starts itself again there, and the JVM
    # recording the training is one that leaves the window to its child (a 22 MB cache, 2026-12-10).
    $training = Start-Java 'aot-training' 600 (@('-XX:AOTMode=record', "-XX:AOTConfiguration=`"$aotConfig`"", '-Ddittocad.windowCheck.pointerRate=off') + $cp + @('--window-check', "`"$model`"") + $quoted) -OnPrivateDesktop
}
$checks = @(
    (Run-Java 'gpu-check' 90 ($cp + @('--gpu-check', "`"$(Join-Path $home_ 'gpu-check.png')`"", "`"$model`""))),
    (Run-Java 'mcp-check' 120 ($cp + @('--mcp-check', "`"$model`"")))
) | Where-Object { $_ }
if ($checks) {
    if ($training) { Stop-Tree $training.Process }
    Set-Content $failed $new; "CHECK FAILED ${new}: the installed app stays as it was"; $checks; exit 1
}
Lap 'gpu and mcp checks'
if (-not $checkOnly) {
    $trainingFailure = Wait-Java $training
    Lap 'aot training'
    $making = if (Test-Path $aotConfig) { Run-Java 'aot-cache' 300 @('-XX:AOTMode=create', "-XX:AOTConfiguration=`"$aotConfig`"", "-XX:AOTCache=`"$aot`"", '-cp', "`"$($jarFile.FullName)`"") }
    Remove-Item $aotConfig -ErrorAction SilentlyContinue
    if (-not (Test-Path $aot)) { Set-Content $failed $new; "AOT TRAINING FAILED ${new}: $trainingFailure $making. The installed app stays as it was"; exit 1 }
    if ($trainingFailure) { "AOT TRAINING STEP FAILED, cache made: $trainingFailure" }
    # A cache trained on the window holds the app's classes: 300 to 359 MB (2026-11 to 2026-12). One far smaller was
    # trained on a JVM that ran little of the app, and gives the exe's start nothing.
    $aotMb = [int]((Get-Item $aot).Length / 1MB)
    if ($aotMb -lt $aotFloorMb) { Set-Content $failed $new; "AOT CACHE TOO SMALL ${new}: $aotMb MB, under $aotFloorMb MB: the training ran little of the app. The installed app stays as it was"; exit 1 }
    "AOT CACHE $aotMb MB, trained on the sample$(($stepFiles | ForEach-Object { ', ' + (Split-Path $_ -Leaf) }) -join '')"
    (Get-Item $aot).LastWriteTimeUtc = $fixedTime
    Lap 'aot cache made'
    # The portable exe (pack-portable.ps1): one file carrying the app, its Java runtime and the AOT cache, packed in the
    # state folder and checked alone in an empty folder, unpacking into an empty cache, with the AOT cache required: that
    # it starts, opens, draws and answers. The pointer rate is the full window check's, after the install.
    $packed = Join-Path $home_ 'portable'
    New-Item -ItemType Directory -Force $packed | Out-Null
    Get-ChildItem $packed -File | Remove-Item -ErrorAction SilentlyContinue
    $exe = "$packed\dittoCAD.exe"
    & (Join-Path $PSScriptRoot 'pack-portable.ps1') -Image $img -Out $exe -Icon $cfg.Icon | Out-Null
    $metadata = if (Test-Path $exe) { Exe-Metadata-Failure $exe } else { "PORTABLE EXE MISSING $exe" }
    if ($metadata) { Set-Content $failed $new; $metadata; 'nothing installed'; exit 1 }
    Lap 'pack'
    $trial = Join-Path $home_ 'portable-trial'
    Remove-Item -Recurse -Force $trial -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force "$trial\run", "$trial\cache" | Out-Null
    Copy-Item $exe "$trial\run\"
    $env:DITTOCAD_CACHE = "$trial\cache"; $env:JAVA_TOOL_OPTIONS = "-XX:AOTMode=required -Duser.home=$scratchHome -Ddittocad.windowCheck.pointerRate=off"
    $pp = Start-Process "$trial\run\dittoCAD.exe" -ArgumentList '--window-check', "`"$model`"" -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $home_ 'portable-check.log') -RedirectStandardError (Join-Path $home_ 'portable-check.log.err')
    $env:DITTOCAD_CACHE = $null; $env:JAVA_TOOL_OPTIONS = $null
    $null = $pp.Handle
    if (-not $pp.WaitForExit(300000)) { Stop-Tree $pp; $portableCheck = 'TIMEOUT' } else { $portableCheck = $pp.ExitCode }
    Remove-Item -Recurse -Force $trial -ErrorAction SilentlyContinue
    if ($portableCheck -ne 0) {
        # Kept apart, named by the commit and the time, so the next deploy's check does not write over what failed.
        $kept = Join-Path $home_ 'failures'
        New-Item -ItemType Directory -Force $kept | Out-Null
        $stamp = "portable-check-$($new.Substring(0, 9))-$(Get-Date -Format 'yyyyMMdd-HHmmss')"
        foreach ($log in 'portable-check.log', 'portable-check.log.err') {
            $from = Join-Path $home_ $log
            if (Test-Path $from) { Copy-Item $from (Join-Path $kept ($log -replace '^portable-check', $stamp)) }
        }
        Set-Content $failed $new; "PORTABLE EXE FAILED its window check ($portableCheck), its logs kept in $kept\$stamp.*: nothing installed"; exit 1
    }
    Lap 'portable check'
    # What is installed, read back from the built jar's manifest (Git-Commit), the jar the exe carries.
    $zip = [IO.Compression.ZipFile]::OpenRead($jarFile.FullName)
    $reader = New-Object IO.StreamReader($zip.GetEntry('META-INF/MANIFEST.MF').Open())
    $manifest = $reader.ReadToEnd(); $reader.Dispose(); $zip.Dispose()
    $installed = if ($manifest -match 'Git-Commit:\s*([0-9a-f]{40})') { $Matches[1] } else { 'unrecorded' }
    if ($installed -ne $new) { "INSTALLED MISMATCH: the installed jar says $installed, the build was for $new" }
    New-Item -ItemType Directory -Force $dst | Out-Null
    $target = Join-Path $dst 'dittoCAD.exe'
    # The exe at its stable path, so a taskbar pin keeps working: a running exe can be renamed but not overwritten, so the
    # old one is renamed aside and removed once free; the new build is unpacked now, so the first start is quick.
    function Install-Exe($from) {
        $name = Get-Date -Format 'yyyyMMdd-HHmmss'
        if (Test-Path $target) { Rename-Item $target "dittoCAD.exe.old-$name" }
        Copy-Item $from $target
        Get-ChildItem $dst -Filter 'dittoCAD.exe.old-*' | ForEach-Object { try { Remove-Item $_.FullName -ErrorAction Stop } catch { } }
        $u = Start-Process $target -ArgumentList '--dittocad-unpack' -PassThru -WindowStyle Hidden
        $null = $u.Handle; $null = $u.WaitForExit(300000)
    }
    # The exe to put back where a check after the install fails: the last that passed them all. The first deploy made
    # this way keeps the one installed before it, which the deploy then installed only once every check had passed.
    $good = Join-Path $home_ 'good\dittoCAD.exe'
    if (-not (Test-Path $good) -and (Test-Path $target) -and (Test-Path $state)) { New-Item -ItemType Directory -Force (Split-Path $good) | Out-Null; Copy-Item $target $good }
    Install-Exe $exe
    Lap 'install'
    "DEPLOYED: $target $([int]((Get-Item $target).Length / 1MB)) MB, its jar says $installed, installed after $([int]$clock.Elapsed.TotalSeconds) s ($(Times))"
    Keep-Times 'installed'
}

# --- After the install: every other check, several at once. A blocking failure puts the last exe that passed them all
# back in place. ---
$width = if ($cfg.CheckParallel) { [int]$cfg.CheckParallel } else { 3 }
# Face moves that once crashed the app, each through the bench in this worktree, one after another beside the checks:
# each must finish; a refusal is fine.
$faceChain = $null
if ($faceMoves) {
    $commands = @($faceMoves | ForEach-Object {
        $flog = Join-Path $home_ "face-move-check-$($_.Solid)-$($_.Face)$($_.Pull).log"
        "`"$wt\gradlew.bat`" -p $wt --console=plain $daemon :dittocad-bench:stepFaceBench `"-Pstep=$($_.File -replace '\\', '/')`" -PstepOnly=$($_.Solid) -PstepFace=$($_.Face) -PstepPull=$($_.Pull) > `"$flog`" 2>&1"
    })
    $faceChain = Start-Process cmd.exe -ArgumentList '/c', "`"$($commands -join ' & ')`"" -PassThru -WindowStyle Hidden
    $null = $faceChain.Handle
}
$blocking = New-Object Collections.ArrayList
$probation = New-Object Collections.ArrayList
$promoted = New-Object Collections.ArrayList
# Core checks (tools\deploy\core-checks.txt) and every check that has passed on this PC (passed-checks.txt) block. A
# check that has never passed is on probation: it runs in a process of its own, so it holds up no other, and its failure
# is reported without blocking; the first time it passes it is recorded and blocks from then on.
$passedFile = Join-Path $home_ 'passed-checks.txt'
$core = @(Get-Content "$wt\tools\deploy\core-checks.txt" -ErrorAction SilentlyContinue | ForEach-Object { $_.Trim() } | Where-Object { $_ -and -not $_.StartsWith('#') })
$passed = @(Get-Content $passedFile -ErrorAction SilentlyContinue | ForEach-Object { $_.Trim() } | Where-Object { $_ })
function Blocks($name) { ($core -contains $name) -or ($passed -contains $name) }
function Check-Job($name, $limit, [string[]]$jobArgs) { @{ Name = $name; Limit = $limit; Args = $jobArgs; Done = { param($f) if ($f) { [void]$blocking.Add($f) } }.GetNewClosure() } }
# A run of edits: a name this build's app does not know (its code not on dev yet) blocks nothing unless it is a core check.
function Edit-Job($name, $limit, [string[]]$jobArgs, [string[]]$edits, $blocks) {
    $log = Join-Path $home_ "$name.log"
    @{ Name = $name; Limit = $limit; Args = $jobArgs; Done = {
        param($f)
        $unknown = $f -and (Select-String -Path $log, "$log.err" -Pattern 'unknown --ui-edit' -Quiet -ErrorAction SilentlyContinue) -and -not ($edits | Where-Object { $core -contains $_ })
        if ($f -and $blocks -and -not $unknown) { [void]$blocking.Add($f) }
        elseif ($f) { [void]$probation.Add("PROBATION $($edits -join ', ') failed, not blocking: $f") }
        elseif (-not $blocks) { [void]$promoted.Add($edits[0]); Add-Content $passedFile $edits[0] }
    }.GetNewClosure() }
}
# The longest first, so the pool ends soonest: the window check waits out each file's collision search.
$jobs = @(
    (Check-Job 'window-check' 900 ($cp + @('--window-check', "`"$model`"") + $quoted)),
    (Check-Job 'ui-check' 900 ($cp + @('--ui-check', "`"$(Join-Path $home_ 'ui-check.png')`"", "`"$model`"") + $quoted)),
    (Check-Job 'orbit-check' 300 ($cp + @('--orbit-check', '2', "`"$model`"")))
)
# Edits made on a file off-screen through the app's own commands, each of which must stand at every step (UiEdits.kt).
# Checks that each run in a process of their own, so one before them that fails or runs out of time never hides their result.
$runs = @($uiEdits | ForEach-Object { @{ File = $_.File; Edits = $_.Edits; Blocks = $true } })
$editAt = 0
foreach ($e in $runs | Where-Object { $_.Edits.Count -gt 0 }) {
    $editAt++
    $editArgs = @($e.Edits | ForEach-Object { '--ui-edit', "`"$_`"" })
    $jobs += , (Edit-Job "ui-edit-check-$editAt" 600 ($cp + @('--ui-check', "`"$(Join-Path $home_ "ui-edit-check-$editAt.png")`"") + $editArgs + @("`"$($e.File)`"")) @($e.Edits) $e.Blocks)
}
# Edits made in the real window, off every screen and never focused (WindowEdits.kt): each in a process of its own,
# on probation until it has passed on this PC, as the edits above are.
$windowEdits = @('fillet-enter', 'menu-escape', 'bug-report', 'preferences-report', 'report-markup', 'file-pickers')
foreach ($w in $windowEdits) { $jobs += , (Edit-Job "window-edit-$w" 300 ($cp + @('--window-check', '--ui-edit', $w)) @($w) (Blocks $w)) }
Run-Pool $jobs $width
$surface = @(Get-Content (Join-Path $home_ 'orbit-check.log') -ErrorAction SilentlyContinue | Select-String '^frames surface: (\d+)' | ForEach-Object { [int]$_.Matches[0].Groups[1].Value })
if ($surface.Count -eq 0 -or ($surface | Where-Object { $_ -eq 0 })) { [void]$blocking.Add("orbit-check FAILED: surface frame counts $($surface -join ', ')") }
if ($faceChain) {
    if (-not $faceChain.WaitForExit(600000 * $faceMoves.Count)) { try { $faceChain.Kill() } catch { }; [void]$blocking.Add('face-move-check TIMEOUT') }
    foreach ($m in $faceMoves) {
        $flog = Join-Path $home_ "face-move-check-$($m.Solid)-$($m.Face)$($m.Pull).log"
        if ((Select-String -Path $flog -Pattern 'StackOverflowError|OutOfMemoryError' -Quiet) -or -not (Select-String -Path $flog -Pattern 'BUILD SUCCESSFUL' -Quiet)) { [void]$blocking.Add("face-move-check FAILED $(Split-Path $m.File -Leaf) solid $($m.Solid) $($m.Face) $($m.Pull)") }
    }
}
Lap 'checks after install'
$promoted | ForEach-Object { "PROMOTED ${_}: passed for the first time and blocks from now on; add it to tools\deploy\core-checks.txt" }
$probation
$good = Join-Path $home_ 'good\dittoCAD.exe'
if ($blocking.Count) {
    $keep = Join-Path $home_ "failed-$(Get-Date -Format yyyyMMdd-HHmmss)"
    New-Item -ItemType Directory -Force $keep | Out-Null
    Get-ChildItem $home_ -Filter '*-check*' -File | Copy-Item -Destination $keep
    Set-Content $failed $new
    if ($checkOnly) { "CHECK FAILED ${new}"; $blocking; exit 1 }
    if (Test-Path $good) { Install-Exe $good; "CHECK FAILED ${new} after its install: ROLLED BACK to the last exe that passed every check ($(Get-Content $state -ErrorAction SilentlyContinue))" }
    else { "CHECK FAILED ${new} after its install, and no exe that passed every check is kept to put back: it stays installed" }
    $blocking; Keep-Times 'check failed'; exit 1
}
"CHECKS OK: $((Get-Content (Join-Path $home_ 'ui-check.log') | Select-String '^UI check' | ForEach-Object Line) -join ' | ')"
for ($i = 1; $i -le $editAt; $i++) { Get-Content (Join-Path $home_ "ui-edit-check-$i.log") | Select-String '^UI edit: ' | ForEach-Object Line }
if ($checkOnly) { "CHECKS OK $new (check only: nothing trained or installed) in $([int]$clock.Elapsed.TotalSeconds) s ($(Times))"; exit 0 }
New-Item -ItemType Directory -Force (Split-Path $good) | Out-Null
Copy-Item -Force $exe $good
Set-Content $state $new; Remove-Item $failed -ErrorAction SilentlyContinue
Keep-Times 'checked'
"CHECKED after install: every check passed, $(Times)"
"built $((Get-Item $log).LastWriteTime.ToString('HH:mm:ss')), installed $((Get-Item $target).LastWriteTime.ToString('HH:mm:ss')), jar $($jarFile.Name)"
if ($old) { git -C $wt log --format='%h %s' --no-merges "$old..$new" 2>$null | Select-Object -First 15 }
