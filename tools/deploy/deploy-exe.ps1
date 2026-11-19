# Builds the desktop app image from a worktree at origin/dev, checks it, trains its AOT cache and installs it beside a
# small launcher, so the installed dittoCAD.exe is always the newest dev that passed every check. Prints a few status
# lines; the first word says what happened (UNCHANGED, BUILD FAILED, CHECK FAILED, DEPLOYED...).
#   powershell -File tools\deploy\deploy-exe.ps1 -Config <settings.psd1> [-Force]
# Without Install in the settings it only checks: it builds the worktree as it stands (no fetch, no checkout), runs every
# check below and stops, printing CHECKS OK or CHECK FAILED. A new --ui-check or --window-check step lands on dev only
# after this has passed with it on a PC (see AGENTS.md).
# The settings file (see deploy.example.psd1) names the build worktree, the install folder, the JDK the image ships, a
# folder for state and logs, and optional extra files: STEP files to open in the checks and the AOT training, and face
# moves that once crashed the app. Nothing is installed unless every check passes; a failure keeps the installed app.
# Rules it keeps (owner 2026-11-12): one build at a time, only when dev moved and something the exe ships changed;
# ~10 minutes between deploys, except after a failure; a moved dev is built within 40 minutes of the last deploy.
param([Parameter(Mandatory)][string]$Config, [switch]$Force)
$ErrorActionPreference = 'Continue'
$cfg = Import-PowerShellDataFile $Config
$wt = $cfg.Worktree
$dst = $cfg.Install
$jdk = $cfg.RuntimeJdk
$home_ = $cfg.StateDir
$stepFiles = @($cfg.StepFiles | Where-Object { $_ -and (Test-Path $_) })
$faceMoves = @($cfg.FaceMoves | Where-Object { $_ -and (Test-Path $_.File) })
$uiEdits = @($cfg.UiEdits | Where-Object { $_ -and (Test-Path $_.File) })
# Edits that build their own model in a new document, run on every deploy whatever the settings name (UiTurnChecks.kt,
# UiPivotChecks.kt, UiElementChecks.kt, UiReportChecks.kt, UiImportChecks.kt, UiParameterChecks.kt). A deploy runs the script it started with: edits added here
# run from the deploy after the one that fetched them.
$ownModelEdits = @('rotate-volume', 'turn-face-twice', 'rotate-face-about-edge', 'rotate-about-pivot', 'move-element-with-rotated-face', 'parallel-link', 'move-face', 'move-past-cutter', 'face-sizes', 'suppress-several', 'part-drag', 'split-circle', 'parameter-lock', 'assembly-parameters', 'inherited-material')
New-Item -ItemType Directory -Force $home_ | Out-Null
$state = Join-Path $home_ 'last-built.txt'
$failed = Join-Path $home_ 'failed.txt'
$checkOnly = -not $dst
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
# jpackage refuses an image folder that is left over, as a build stopped halfway leaves it.
Remove-Item -Recurse -Force "$wt\dittocad-desktop\build\app-image\dittoCAD" -ErrorAction SilentlyContinue
$log = Join-Path $home_ 'build.log'
cmd.exe /c "start /normal /b /wait cmd.exe /c `"$wt\gradlew.bat -p $wt --console=plain --no-daemon :dittocad-desktop:appImage -PruntimeJdk=$jdk > `"$log`" 2>&1`""
if (-not (Select-String -Path $log -Pattern 'BUILD SUCCESSFUL' -Quiet)) {
    Set-Content $failed $new; "BUILD FAILED $new"; Select-String -Path $log -Pattern '^e: |What went wrong|FAILED' | Select-Object -First 8 | ForEach-Object { $_.Line }; exit 1
}
$img = "$wt\dittocad-desktop\build\app-image\dittoCAD"
$jarFile = Get-ChildItem "$img\app" -Filter *.jar | Sort-Object Length -Descending | Select-Object -First 1
$java = "$img\runtime\bin\java.exe"
$jvm = @('-Djpackage.app-version=1.0', '--enable-native-access=ALL-UNNAMED', '-XX:+ExplicitGCInvokesConcurrent')
$model = Join-Path $home_ 'smoke-model.dittocad'
Copy-Item -Force "$wt\samples\sample-model.dittocad" $model
$quoted = @($stepFiles | ForEach-Object { "`"$_`"" })
Add-Type -AssemblyName System.IO.Compression.FileSystem
function Run-Java($name, $limit, [string[]]$more) {
    $out = Join-Path $home_ "$name.log"
    $p = Start-Process $java -ArgumentList ($jvm + $more) -PassThru -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError "$out.err"
    $null = $p.Handle
    if (-not $p.WaitForExit($limit * 1000)) { $p.Kill(); return "$name TIMEOUT after ${limit}s" }
    if ($p.ExitCode -ne 0) { return "$name FAILED exit $($p.ExitCode): $((Get-Content "$out.err" | Select-String '(?i)check failed|error' | Select-Object -Last 2 | ForEach-Object Line) -join ' ')" }
    return $null
}
# The window check fails now and then on a busy machine where it passes again at once (report 398): one more try,
# and both results are reported.
function Retry-Java($name, $limit, [string[]]$more) {
    $first = Run-Java $name $limit $more
    if (-not $first) { return $null }
    Copy-Item (Join-Path $home_ "$name.log") (Join-Path $home_ "$name-first.log") -ErrorAction SilentlyContinue
    $second = Run-Java $name $limit $more
    if (-not $second) { Write-Host "RETRIED $name passed on its second try; the first: $first"; return $null }
    return "$first; again: $second"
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
# The checks, on this image's runtime and jar before anything is installed. All run off every screen: the window
# check's window is placed off-screen, never takes focus, and is driven by events inside the app.
$checks = @(
    (Run-Java 'gpu-check' 90 ($cp + @('--gpu-check', "`"$(Join-Path $home_ 'gpu-check.png')`"", "`"$model`""))),
    (Retry-Java 'window-check' 300 ($cp + @('--window-check', "`"$model`"") + $quoted)),
    (Run-Java 'ui-check' 900 ($cp + @('--ui-check', "`"$(Join-Path $home_ 'ui-check.png')`"", "`"$model`"") + $quoted)),
    (Run-Java 'orbit-check' 180 ($cp + @('--orbit-check', '2', "`"$model`"")))
) | Where-Object { $_ }
# Edits made on a file off-screen through the app's own commands, each of which must stand at every step (UiEdits.kt).
$editAt = 0
foreach ($e in @(@{ File = $model; Edits = $ownModelEdits }) + $uiEdits) {
    $editAt++
    $editArgs = @($e.Edits | ForEach-Object { '--ui-edit', "`"$_`"" })
    $failure = Run-Java "ui-edit-check-$editAt" 600 ($cp + @('--ui-check', "`"$(Join-Path $home_ "ui-edit-check-$editAt.png")`"") + $editArgs + @("`"$($e.File)`""))
    if ($failure) { $checks = @($checks) + $failure }
}
$surface = @(Get-Content (Join-Path $home_ 'orbit-check.log') -ErrorAction SilentlyContinue | Select-String '^frames surface: (\d+)' | ForEach-Object { [int]$_.Matches[0].Groups[1].Value })
if ($surface.Count -eq 0 -or ($surface | Where-Object { $_ -eq 0 })) { $checks = @($checks) + "orbit-check FAILED: surface frame counts $($surface -join ', ')" }
# Face moves that once crashed the app: each must finish; a refusal is fine.
foreach ($m in $faceMoves) {
    $what = "$(Split-Path $m.File -Leaf) solid $($m.Solid) $($m.Face) $($m.Pull)"
    $flog = Join-Path $home_ "face-move-check-$($m.Solid)-$($m.Face)$($m.Pull).log"
    $fp = Start-Process cmd.exe -ArgumentList '/c', "`"$wt\gradlew.bat -p $wt --console=plain --no-daemon :dittocad-bench:stepFaceBench `"-Pstep=$($m.File -replace '\\', '/')`" -PstepOnly=$($m.Solid) -PstepFace=$($m.Face) -PstepPull=$($m.Pull) > `"$flog`" 2>&1`"" -PassThru -WindowStyle Hidden
    $null = $fp.Handle
    if (-not $fp.WaitForExit(600000)) { $checks = @($checks) + "face-move-check TIMEOUT $what"; continue }
    if ((Select-String -Path $flog -Pattern 'StackOverflowError|OutOfMemoryError' -Quiet) -or -not (Select-String -Path $flog -Pattern 'BUILD SUCCESSFUL' -Quiet)) { $checks = @($checks) + "face-move-check FAILED $what" }
}
if ($checks) {
    $keep = Join-Path $home_ "failed-$(Get-Date -Format yyyyMMdd-HHmmss)"
    New-Item -ItemType Directory -Force $keep | Out-Null
    Get-ChildItem $home_ -Filter '*-check*' -File | Copy-Item -Destination $keep
    Set-Content $failed $new; "CHECK FAILED ${new}: the installed app stays as it was"; $checks; exit 1
}
"CHECKS OK: $((Get-Content (Join-Path $home_ 'ui-check.log') | Select-String '^UI check' | ForEach-Object Line) -join ' | ')"
for ($i = 1; $i -le $editAt; $i++) { Get-Content (Join-Path $home_ "ui-edit-check-$i.log") | Select-String '^UI edit: ' | ForEach-Object Line }
if ($checkOnly) { "CHECKS OK $new (check only: nothing trained or installed)"; exit 0 }
# The AOT cache the image's launcher names (-XX:AOTCache=$APPDIR\dittoCAD.aot): without it the JVM does not start.
# Trained on a real off-screen window opening the sample and every STEP file, clicking faces on each (2026-11-16:
# 607 classes left out of the cache, against 2,307 when trained on the off-screen UI check).
$aot = "$img\app\dittoCAD.aot"
Remove-Item $aot -ErrorAction SilentlyContinue
# The cache records its jar's and runtime's times; the portable exe unpacks every file with this one time, so the
# image gets it before training (Portable.cs FixedTime).
$fixedTime = New-Object DateTime 2020, 1, 1, 0, 0, 0, ([DateTimeKind]::Utc)
Get-ChildItem $img -Recurse -File | ForEach-Object { $_.LastWriteTimeUtc = $fixedTime }
$t0 = Get-Date
$training = Run-Java 'aot-training' 420 (@("-XX:AOTCacheOutput=`"$aot`"") + $cp + @('--window-check', "`"$model`"") + $quoted)
if ($training -or -not (Test-Path $aot)) { Set-Content $failed $new; "AOT TRAINING FAILED ${new}: $training. The installed app stays as it was"; exit 1 }
"AOT CACHE $([int]((Get-Item $aot).Length / 1MB)) MB in $([int]((Get-Date) - $t0).TotalSeconds) s, trained on the sample$(($stepFiles | ForEach-Object { ', ' + (Split-Path $_ -Leaf) }) -join '')"
(Get-Item $aot).LastWriteTimeUtc = $fixedTime
# The portable exes (pack-portable.ps1): one file carrying the app, its Java runtime and the AOT cache, and one that
# finds Java 25 or newer on the machine. The bundled one is checked alone in an empty folder, unpacking into an empty
# cache, with the AOT cache required.
$portable = @()
if ($cfg.PortableDir) {
    $packed = Join-Path $home_ 'portable'
    New-Item -ItemType Directory -Force $packed | Out-Null
    Get-ChildItem $packed -File | Remove-Item -ErrorAction SilentlyContinue
    & (Join-Path $PSScriptRoot 'pack-portable.ps1') -Image $img -Out "$packed\dittoCAD.exe" -Icon $cfg.Icon | Out-Null
    & (Join-Path $PSScriptRoot 'pack-portable.ps1') -Image $img -Out "$packed\dittoCAD-nojre.exe" -Icon $cfg.Icon -NoJre | Out-Null
    $metadata = @("$packed\dittoCAD.exe", "$packed\dittoCAD-nojre.exe" | ForEach-Object { if (Test-Path $_) { Exe-Metadata-Failure $_ } else { "PORTABLE EXE MISSING $_" } } | Where-Object { $_ })
    if ($metadata) { Set-Content $failed $new; $metadata; 'nothing installed'; exit 1 }
    $trial = Join-Path $home_ 'portable-trial'
    Remove-Item -Recurse -Force $trial -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force "$trial\run", "$trial\cache" | Out-Null
    Copy-Item "$packed\dittoCAD.exe" "$trial\run\"
    $env:DITTOCAD_CACHE = "$trial\cache"; $env:JAVA_TOOL_OPTIONS = '-XX:AOTMode=required'
    $pp = Start-Process "$trial\run\dittoCAD.exe" -ArgumentList '--window-check', "`"$model`"" -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $home_ 'portable-check.log') -RedirectStandardError (Join-Path $home_ 'portable-check.log.err')
    $env:DITTOCAD_CACHE = $null; $env:JAVA_TOOL_OPTIONS = $null
    $null = $pp.Handle
    if (-not $pp.WaitForExit(300000)) { $pp.Kill(); $portableCheck = 'TIMEOUT' } else { $portableCheck = $pp.ExitCode }
    Remove-Item -Recurse -Force $trial -ErrorAction SilentlyContinue
    if ($portableCheck -ne 0) { Set-Content $failed $new; "PORTABLE EXE FAILED its window check ($portableCheck): nothing installed"; exit 1 }
    $portable = @('dittoCAD.exe', 'dittoCAD-nojre.exe')
}
# Installed in a folder of its own: a running dittoCAD keeps its files; dittoCAD.exe beside them starts the one
# current.txt names.
$name = Get-Date -Format 'yyyyMMdd-HHmmss'
$imgHome = "$dst\images\$name"
New-Item -ItemType Directory -Force $imgHome | Out-Null
robocopy $img $imgHome /E /NFL /NDL /NJH /NJS /NP | Out-Null
# The installed image itself, through its own launcher, cfg and cache: its window check, off every screen.
$q = Start-Process "$imgHome\dittoCAD.exe" -ArgumentList '--window-check', "`"$model`"" -PassThru -WindowStyle Hidden
$null = $q.Handle
if (-not $q.WaitForExit(180000)) { $q.Kill(); $installedCheck = 'TIMEOUT' } else { $installedCheck = $q.ExitCode }
if ($installedCheck -ne 0) { Remove-Item -Recurse -Force $imgHome -ErrorAction SilentlyContinue; Set-Content $failed $new; "INSTALLED IMAGE FAILED its window check ($installedCheck): the installed app stays as it was"; exit 1 }
# The launcher (Launcher.cs, built by build-launcher.ps1 into the state folder), built again when the images' version
# moves, Launcher.cs changes, or it has no version resource.
$starter = Join-Path $home_ 'dittoCAD-start.exe'
$starterSource = "$starter.source"
$launcherHash = (Get-FileHash (Join-Path $PSScriptRoot 'Launcher.cs')).Hash
$appVersion = (Get-Content "$img\app\dittoCAD.cfg" | Where-Object { $_ -like 'java-options=-Djpackage.app-version=*' }) -replace '^java-options=-Djpackage.app-version=', ''
$builtFrom = if (Test-Path $starterSource) { (Get-Content $starterSource -Raw).Trim() } else { '' }
if (-not (Test-Path $starter) -or (Get-Item $starter).VersionInfo.ProductVersion -ne $appVersion -or $builtFrom -ne $launcherHash) {
    Remove-Item $starter -ErrorAction SilentlyContinue
    & (Join-Path $PSScriptRoot 'build-launcher.ps1') -Out $starter -Version $appVersion -Icon $cfg.Icon | Out-Null
    if (Test-Path $starter) { Set-Content -Encoding ascii $starterSource $launcherHash }
}
$metadata = if (Test-Path $starter) { Exe-Metadata-Failure $starter } else { "LAUNCHER MISSING $starter" }
if ($metadata) { Remove-Item -Recurse -Force $imgHome -ErrorAction SilentlyContinue; Set-Content $failed $new; $metadata; 'the installed app stays as it was'; exit 1 }
if (-not (Test-Path "$dst\dittoCAD.exe") -or (Get-FileHash "$dst\dittoCAD.exe").Hash -ne (Get-FileHash $starter).Hash) { Copy-Item -Force $starter "$dst\dittoCAD.exe" }
Set-Content -Encoding ascii "$dst\current.txt" $name
# What is installed, read back from the installed jar's manifest (Git-Commit).
$installedJar = Get-ChildItem "$imgHome\app" -Filter *.jar | Sort-Object Length -Descending | Select-Object -First 1
$zip = [IO.Compression.ZipFile]::OpenRead($installedJar.FullName)
$reader = New-Object IO.StreamReader($zip.GetEntry('META-INF/MANIFEST.MF').Open())
$manifest = $reader.ReadToEnd(); $reader.Dispose(); $zip.Dispose()
$installed = if ($manifest -match 'Git-Commit:\s*([0-9a-f]{40})') { $Matches[1] } else { 'unrecorded' }
if ($installed -ne $new) { "INSTALLED MISMATCH: the installed jar says $installed, the build was for $new" }
# Earlier images go once nothing runs from them: a folder in use cannot be renamed.
Get-ChildItem "$dst\images" -Directory | Where-Object { $_.Name -ne $name -and $_.Name -notlike 'gone-*' } | ForEach-Object {
    $gone = Join-Path $_.Parent.FullName "gone-$($_.Name)"
    $was = $_.Name
    try { Rename-Item $_.FullName $gone -ErrorAction Stop; Remove-Item -Recurse -Force $gone } catch { "KEPT images\$was (in use)" }
}
# The portable exes at their stable path, so a taskbar pin keeps working: a running exe can be renamed but not
# overwritten, so the old one is renamed aside and removed once free; the new build is unpacked now, so the first
# start is quick.
foreach ($exeName in $portable) {
    New-Item -ItemType Directory -Force $cfg.PortableDir | Out-Null
    $target = Join-Path $cfg.PortableDir $exeName
    if (Test-Path $target) { Rename-Item $target "$exeName.old-$name" }
    Copy-Item (Join-Path $home_ "portable\$exeName") $target
    Get-ChildItem $cfg.PortableDir -Filter "$exeName.old-*" | ForEach-Object { try { Remove-Item $_.FullName -ErrorAction Stop } catch { } }
}
if ($portable) {
    $u = Start-Process (Join-Path $cfg.PortableDir 'dittoCAD.exe') -ArgumentList '--dittocad-unpack' -PassThru -WindowStyle Hidden
    $null = $u.Handle; $null = $u.WaitForExit(300000)
    "PORTABLE $(Join-Path $cfg.PortableDir 'dittoCAD.exe') $([int]((Get-Item (Join-Path $cfg.PortableDir 'dittoCAD.exe')).Length / 1MB)) MB, and dittoCAD-nojre.exe $([int]((Get-Item (Join-Path $cfg.PortableDir 'dittoCAD-nojre.exe')).Length / 1MB)) MB"
}
Set-Content $state $new; Remove-Item $failed -ErrorAction SilentlyContinue
"DEPLOYED: installed jar says $installed (images\$name)"
"built $((Get-Item $log).LastWriteTime.ToString('HH:mm:ss')), installed $((Get-Date).ToString('HH:mm:ss')), jar $($installedJar.Name)"
if ($old) { git -C $wt log --format='%h %s' --no-merges "$old..$new" 2>$null | Select-Object -First 15 }
