# Builds the desktop app image from a worktree at origin/dev, checks it, trains its AOT cache and packs it into one
# portable dittoCAD.exe (Java runtime included) in PortableDir, the only place it installs, so that exe is always the
# newest dev that passed every check. Prints a few status lines; the first word says what happened (UNCHANGED,
# BUILD FAILED, CHECK FAILED, DEPLOYED...).
#   powershell -File tools\deploy\deploy-exe.ps1 -Config <settings.psd1> [-Force]
# Without PortableDir in the settings it only checks: it builds the worktree as it stands (no fetch, no checkout), runs
# every check below and stops, printing CHECKS OK or CHECK FAILED. A new --ui-edit check lands on probation: until it
# has passed once on the PC its failure is reported and blocks nothing (core-checks.txt beside this).
# The settings file (see deploy.example.psd1) names the build worktree, the install folder (PortableDir), the JDK the
# image ships, a folder for state and logs, and optional extra files: STEP files to open in the checks and the AOT
# training, and face moves that once crashed the app. Nothing is installed unless every core check passes; a failure keeps
# the installed exe. It writes nowhere else: no launcher folder, no images, no current.txt.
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
# Edits that build their own model in a new document, run on every deploy whatever the settings name (UiTurnChecks.kt,
# UiPivotChecks.kt, UiElementChecks.kt, UiReportChecks.kt, UiImportChecks.kt, UiParameterChecks.kt, UiSlicerChecks.kt, UiLiveImportChecks.kt, UiPendingChecks.kt, UiPendingDragChecks.kt, UiJointChecks.kt, UiInstanceChecks.kt, UiKeyChecks.kt, UiFileChecks.kt, UiPanelChecks.kt, UiInPlaceChecks.kt, UiTargetChecks.kt, UiRowChecks.kt, UiDatumChecks.kt, UiSketchFeatureChecks.kt, UiEnclosureChecks.kt, UiStepChecks.kt, UiDrawingChecks.kt, UiMenuChecks.kt, UiCodeNameChecks.kt, UiRadiusChecks.kt, UiStandardChecks.kt, UiPlacementChecks.kt, UiInspectorRuleChecks.kt, UiBallJointChecks.kt, UiCollisionChecks.kt, UiCornerChecks.kt, UiConstructionChecks.kt, UiPathPatternChecks.kt, UiMarkChecks.kt, UiViewMenuChecks.kt, UiSplitChecks.kt, UiMateChecks.kt, UiFreedomChecks.kt, UiSpaceSketchChecks.kt, UiBallChecks.kt, UiPrismChecks.kt). A deploy runs the script it started with: edits added here
# run from the deploy after the one that fetched them.
$ownModelEdits = @('rotate-volume', 'turn-face-twice', 'rotate-face-about-edge', 'rotate-about-pivot', 'move-element-with-rotated-face', 'parallel-link', 'move-face', 'move-past-cutter', 'face-sizes', 'suppress-several', 'delete-several', 'part-drag', 'split-circle', 'parameter-lock', 'assembly-parameters', 'inherited-material', 'default-material', 'labels-whole', 'search-and-quick-actions', 'fillet-halves', 'face-arrow-foreshortened', 'face-arrow-outlined', 'send-to-slicer', 'live-imports', 'shading', 'inspector-order', 'two-code-blocks', 'typed-live', 'link-question', 'sketch-text', 'composite-one-solid', 'fillet-face-inspector', 'add-part-plus', 'construction-point-click', 'side-face-drag', 'face-drag-undo', 'pin-joint', 'pin-stops', 'joint-offer', 'part-instance', 'assembly-instance', 'rebind-key', 'save-and-open', 'float-panel', 'edit-in-place', 'cut-reasons', 'row-priority', 'line-along-edge', 'sketch-on-face', 'revolve-sketch', 'enclosure', 'step-round-trip', 'drawing-views', 'menus-fit', 'code-names', 'radius-arrow', 'selection-groups', 'escape-steps', 'inferred-says', 'standard-keys', 'tool-life', 'made-in-place', 'inspector-rules', 'hinge', 'ball-joint', 'collision-warning', 'drawing-section', 'corner-blends', 'drawing-detail', 'construction-follows', 'path-pattern', 'back-and-tabs', 'inherited-mark', 'orbit-choices', 'unlink-choices', 'plane-split', 'mate-distance', 'sketch-freedom', 'space-sketch', 'two-faces-picked', 'tap-type', 'locked-arrow', 'volume-names', 'parameter-hover', 'combine-command', 'composite-one-volume', 'lock-rows', 'paste-instance-copy', 'tangent-pick', 'ball-one-face', 'row-across', 'prism-on-face', 'failure-letters')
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
# As the app's own options (appJvmOptions in dittocad-desktop/build.gradle.kts), so what is trained is what runs.
$scratchHome = Join-Path $home_ 'home'
New-Item -ItemType Directory -Force $scratchHome | Out-Null
$jvm = @('-Djpackage.app-version=1.0', "-Duser.home=$scratchHome", '--enable-native-access=ALL-UNNAMED', '-XX:+ExplicitGCInvokesConcurrent', '-XX:GCTimeRatio=4', '-XX:MaxHeapFreeRatio=30', '-XX:MinHeapFreeRatio=10', '-XX:G1PeriodicGCInterval=5000', '-XX:-UsePerfData')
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
    Copy-Item (Join-Path $home_ "$name.log.err") (Join-Path $home_ "$name-first.log.err") -ErrorAction SilentlyContinue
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
    (Run-Java 'mcp-check' 120 ($cp + @('--mcp-check', "`"$model`""))),
    (Retry-Java 'window-check' 900 ($cp + @('--window-check', "`"$model`"") + $quoted)),
    (Run-Java 'ui-check' 900 ($cp + @('--ui-check', "`"$(Join-Path $home_ 'ui-check.png')`"", "`"$model`"") + $quoted)),
    (Run-Java 'orbit-check' 180 ($cp + @('--orbit-check', '2', "`"$model`"")))
) | Where-Object { $_ }
# Edits made on a file off-screen through the app's own commands, each of which must stand at every step (UiEdits.kt).
$editAt = 0
# Checks that each run in a process of their own, so one before them that fails or runs out of time never hides their result.
$ownModelAlone = @('hold-menus')
# Core checks (tools\deploy\core-checks.txt) and every check that has passed on this PC (passed-checks.txt) block the
# install. A check that has never passed is on probation: it runs in a process of its own, so it holds up no other, and
# its failure is reported without blocking; the first time it passes it is recorded and blocks from then on.
$passedFile = Join-Path $home_ 'passed-checks.txt'
$core = @(Get-Content "$wt\tools\deploy\core-checks.txt" -ErrorAction SilentlyContinue | ForEach-Object { $_.Trim() } | Where-Object { $_ -and -not $_.StartsWith('#') })
$passed = @(Get-Content $passedFile -ErrorAction SilentlyContinue | ForEach-Object { $_.Trim() } | Where-Object { $_ })
function Blocks($name) { ($core -contains $name) -or ($passed -contains $name) }
$probation = @()
$promoted = @()
$together = @($ownModelEdits | Where-Object { Blocks $_ })
$alone = @($ownModelAlone) + @($ownModelEdits | Where-Object { -not (Blocks $_) })
$runs = @(@{ File = $model; Edits = $together; Blocks = $true }) + @($alone | ForEach-Object { @{ File = $model; Edits = @($_); Blocks = (Blocks $_) } }) + @($uiEdits | ForEach-Object { @{ File = $_.File; Edits = $_.Edits; Blocks = $true } })
foreach ($e in $runs | Where-Object { $_.Edits.Count -gt 0 }) {
    $editAt++
    $editArgs = @($e.Edits | ForEach-Object { '--ui-edit', "`"$_`"" })
    $failure = Run-Java "ui-edit-check-$editAt" 600 ($cp + @('--ui-check', "`"$(Join-Path $home_ "ui-edit-check-$editAt.png")`"") + $editArgs + @("`"$($e.File)`""))
    # A name this build's app does not know (its code not on dev yet) blocks nothing unless it is a core check.
    $log = Join-Path $home_ "ui-edit-check-$editAt.log"
    $unknown = $failure -and (Select-String -Path $log, "$log.err" -Pattern 'unknown --ui-edit' -Quiet -ErrorAction SilentlyContinue) -and -not ($e.Edits | Where-Object { $core -contains $_ })
    if ($failure -and $e.Blocks -and -not $unknown) { $checks = @($checks) + $failure }
    elseif ($failure) { $probation = @($probation) + "PROBATION $($e.Edits -join ', ') failed, not blocking: $failure" }
    elseif (-not $e.Blocks) { $promoted = @($promoted) + $e.Edits[0]; Add-Content $passedFile $e.Edits[0] }
}
# Edits made in the real window, off every screen and never focused (WindowEdits.kt): each in a process of its own,
# on probation until it has passed on this PC, as the edits above are.
$windowEdits = @('fillet-enter', 'menu-escape', 'bug-report', 'report-markup', 'file-pickers')
foreach ($w in $windowEdits) {
    $failure = Run-Java "window-edit-$w" 300 ($cp + @('--window-check', '--ui-edit', $w))
    $log = Join-Path $home_ "window-edit-$w.log"
    $unknown = $failure -and (Select-String -Path $log, "$log.err" -Pattern 'unknown --ui-edit' -Quiet -ErrorAction SilentlyContinue) -and -not ($core -contains $w)
    if ($failure -and (Blocks $w) -and -not $unknown) { $checks = @($checks) + $failure }
    elseif ($failure) { $probation = @($probation) + "PROBATION $w failed, not blocking: $failure" }
    elseif (-not (Blocks $w)) { $promoted = @($promoted) + $w; Add-Content $passedFile $w }
}
$promoted | ForEach-Object { "PROMOTED ${_}: passed for the first time and blocks from now on; add it to tools\deploy\core-checks.txt" }
$probation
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
$training = Run-Java 'aot-training' 900 (@("-XX:AOTCacheOutput=`"$aot`"") + $cp + @('--window-check', "`"$model`"") + $quoted)
if ($training -or -not (Test-Path $aot)) { Set-Content $failed $new; "AOT TRAINING FAILED ${new}: $training. The installed app stays as it was"; exit 1 }
"AOT CACHE $([int]((Get-Item $aot).Length / 1MB)) MB in $([int]((Get-Date) - $t0).TotalSeconds) s, trained on the sample$(($stepFiles | ForEach-Object { ', ' + (Split-Path $_ -Leaf) }) -join '')"
(Get-Item $aot).LastWriteTimeUtc = $fixedTime
# The portable exe (pack-portable.ps1): one file carrying the app, its Java runtime and the AOT cache, packed in the
# state folder and checked alone in an empty folder, unpacking into an empty cache, with the AOT cache required.
$packed = Join-Path $home_ 'portable'
New-Item -ItemType Directory -Force $packed | Out-Null
Get-ChildItem $packed -File | Remove-Item -ErrorAction SilentlyContinue
$exe = "$packed\dittoCAD.exe"
& (Join-Path $PSScriptRoot 'pack-portable.ps1') -Image $img -Out $exe -Icon $cfg.Icon | Out-Null
$metadata = if (Test-Path $exe) { Exe-Metadata-Failure $exe } else { "PORTABLE EXE MISSING $exe" }
if ($metadata) { Set-Content $failed $new; $metadata; 'nothing installed'; exit 1 }
$trial = Join-Path $home_ 'portable-trial'
Remove-Item -Recurse -Force $trial -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$trial\run", "$trial\cache" | Out-Null
Copy-Item $exe "$trial\run\"
$env:DITTOCAD_CACHE = "$trial\cache"; $env:JAVA_TOOL_OPTIONS = "-XX:AOTMode=required -Duser.home=$scratchHome"
$pp = Start-Process "$trial\run\dittoCAD.exe" -ArgumentList '--window-check', "`"$model`"" -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $home_ 'portable-check.log') -RedirectStandardError (Join-Path $home_ 'portable-check.log.err')
$env:DITTOCAD_CACHE = $null; $env:JAVA_TOOL_OPTIONS = $null
$null = $pp.Handle
if (-not $pp.WaitForExit(300000)) { $pp.Kill(); $portableCheck = 'TIMEOUT' } else { $portableCheck = $pp.ExitCode }
Remove-Item -Recurse -Force $trial -ErrorAction SilentlyContinue
if ($portableCheck -ne 0) { Set-Content $failed $new; "PORTABLE EXE FAILED its window check ($portableCheck): nothing installed"; exit 1 }
# What is installed, read back from the built jar's manifest (Git-Commit), the jar the exe carries.
$zip = [IO.Compression.ZipFile]::OpenRead($jarFile.FullName)
$reader = New-Object IO.StreamReader($zip.GetEntry('META-INF/MANIFEST.MF').Open())
$manifest = $reader.ReadToEnd(); $reader.Dispose(); $zip.Dispose()
$installed = if ($manifest -match 'Git-Commit:\s*([0-9a-f]{40})') { $Matches[1] } else { 'unrecorded' }
if ($installed -ne $new) { "INSTALLED MISMATCH: the installed jar says $installed, the build was for $new" }
# The exe at its stable path, so a taskbar pin keeps working: a running exe can be renamed but not overwritten, so the
# old one is renamed aside and removed once free; the new build is unpacked now, so the first start is quick.
$name = Get-Date -Format 'yyyyMMdd-HHmmss'
New-Item -ItemType Directory -Force $dst | Out-Null
$target = Join-Path $dst 'dittoCAD.exe'
if (Test-Path $target) { Rename-Item $target "dittoCAD.exe.old-$name" }
Copy-Item $exe $target
Get-ChildItem $dst -Filter 'dittoCAD.exe.old-*' | ForEach-Object { try { Remove-Item $_.FullName -ErrorAction Stop } catch { } }
$u = Start-Process $target -ArgumentList '--dittocad-unpack' -PassThru -WindowStyle Hidden
$null = $u.Handle; $null = $u.WaitForExit(300000)
Set-Content $state $new; Remove-Item $failed -ErrorAction SilentlyContinue
"DEPLOYED: $target $([int]((Get-Item $target).Length / 1MB)) MB, its jar says $installed"
"built $((Get-Item $log).LastWriteTime.ToString('HH:mm:ss')), installed $((Get-Date).ToString('HH:mm:ss')), jar $($jarFile.Name)"
if ($old) { git -C $wt log --format='%h %s' --no-merges "$old..$new" 2>$null | Select-Object -First 15 }
