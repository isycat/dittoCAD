# The check before a push: lint and the JVM tests of the modules this branch changed since origin/dev, and of every
# module that depends on them. Green: git push. The browser's V8 tests and link run only when the change touches
# browser code:
#   powershell -File tools\check.ps1          what this branch changed (committed or not)
#   powershell -File tools\check.ps1 -Full    everything: lint unitTests wasmTests, the desktop snapshot and the
#                                             optimised site; the daily check
#   add -DryRun to see what it would run, -Since <commit> to check what changed since that commit; a check that
#   runs past -TimeoutMinutes (45; 90 with -Full) is stopped and counts as red
# The browser app is linked in its development build, never optimised (wasm-opt), and only for browser changes; the
# desktop snapshot runs whenever the desktop app is affected. A change to the build itself (root scripts, gradle/,
# config/) checks every module; a moved submodule (compose-lib, kotl, kool) checks the modules that use it. The slow
# tests listed in config\daily-tests.txt run only with -Full. Runs at low priority through the Gradle daemon; log in build\check.log; exits 0 only when green.
param([switch]$Full, [switch]$DryRun, [string]$Since, [int]$TimeoutMinutes = 45)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'git-read.ps1')
$root = (Read-Git rev-parse --show-toplevel) -replace '/', '\'
Set-Location $root
$log = Join-Path $root 'build\check.log'

function Say($text) { Write-Host "check: $text" }

# Every module, and the modules each one uses, read from their build scripts' project(":...") references.
$modules = @{}
Get-ChildItem $root -Directory -Filter "dittocad-*" | Where-Object { Test-Path (Join-Path $_.FullName 'build.gradle.kts') } | ForEach-Object {
    $script = Get-Content (Join-Path $_.FullName 'build.gradle.kts') -Raw
    $modules[$_.Name] = @([regex]::Matches($script, 'project\(":([\w-]+)"\)') | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique)
}

if ($Full) {
    $tasks = @('lint', 'unitTests', 'wasmTests', ':dittocad-desktop:snapshot', ':dittocad-web:site')
} else {
    $ErrorActionPreference = 'Continue'
    Read-GitList fetch -q origin dev | Out-Null
    $ErrorActionPreference = 'Stop'
    $base = if ($Since) { $Since } else { (Read-Git merge-base HEAD origin/dev) }
    $changed = @(Read-GitList diff --name-only $base) + @(Read-GitList ls-files --others --exclude-standard)
    $build = $changed | Where-Object { $_ -match '^(build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties|gradle/|config/)' }
    $affected = if ($build) {
        Say "the build itself changed ($(@($build)[0])...): checking every module"
        @($modules.Keys)
    } else {
        # A submodule moved: the modules that use it directly (libs.compose.lib, libs.kotl..., kool-core), and their users.
        $users = @{ 'compose-lib' = 'libs\.compose\.lib\b'; 'kotl' = 'libs\.kotl\.'; 'kool' = 'de\.fabmax\.kool:' }
        $direct = @($changed | ForEach-Object {
            $top = ($_ -split '/')[0]
            if ($users.ContainsKey($top)) {
                $modules.Keys | Where-Object { (Get-Content (Join-Path $root "$_\build.gradle.kts") -Raw) -match $users[$top] }
            } elseif ($modules.ContainsKey($top)) { $top }
        } | Sort-Object -Unique)
        # Everything that uses a changed module, however indirectly.
        $set = [System.Collections.Generic.HashSet[string]]::new([string[]]$direct)
        do {
            $grew = $false
            foreach ($module in $modules.Keys) {
                if (-not $set.Contains($module) -and @($modules[$module] | Where-Object { $set.Contains($_) }).Count -gt 0) {
                    [void]$set.Add($module); $grew = $true
                }
            }
        } while ($grew)
        @($set)
    }
    if ($affected.Count -eq 0) { Say 'no module changed: nothing to check'; exit 0 }
    $affected = $affected | Sort-Object
    Say "modules: $($affected -join ', ')"
    # The browser is secondary to development speed: its tests (V8) and link run only when the change touches browser
    # code (a wasmJs source set, the web app or the STEP worker); the daily -Full check runs them every day regardless.
    $web = @($changed | Where-Object { $_ -match '^(dittocad-web|dittocad-exchange-worker)/|/src/wasmJs' }).Count -gt 0
    if ($web) { Say 'browser code changed: its V8 tests and link too' }
    $tasks = @($affected | ForEach-Object { ":$($_):$(if ($web) { 'moduleCheck' } else { 'jvmCheck' })" })
    if ($web -and $affected -contains 'dittocad-web') { $tasks += ':dittocad-web:link' }
    if ($affected -contains 'dittocad-desktop') { $tasks += ':dittocad-desktop:snapshot' }
    $tasks += 'slowestTests'
}

if ($DryRun) { Say "would run gradlew $($tasks -join ' ')"; exit 0 }
New-Item -ItemType Directory -Force (Split-Path $log) | Out-Null
Say "gradlew $($tasks -join ' '), log in $log"
$started = Get-Date
# Gradle writes straight into the log files and only Gradle's own process is waited for: a Kotlin compile daemon it
# starts outlives it and keeps whatever handles it inherited, so waiting for a pipe or the whole tree to close hangs.
$gradleArgs = "--console=plain --priority low --continue $(if (-not $Full) { '-PlandingCheck' }) $($tasks -join ' ')"
# Through the warm Gradle daemon, at low priority: no JVM start or configuration on each round, and the machine's own
# work comes first. (Paths unquoted: cmd's /c drops the outer quotes of a quoted command.)
$gradle = Start-Process cmd.exe -ArgumentList "/c $root\gradlew.bat -p $root $gradleArgs" `
    -RedirectStandardOutput $log -RedirectStandardError "$log.err" -NoNewWindow -PassThru
$limit = if ($Full) { 90 } else { $TimeoutMinutes }
if (-not $gradle.WaitForExit($limit * 60 * 1000)) {
    # Only this check's own processes: Gradle's tree, below the cmd started above.
    & taskkill.exe /T /F /PID $gradle.Id 2>&1 | Out-Null
    Say "RED: stopped after $limit min"
    exit 1
}
Get-Content "$log.err" -ErrorAction SilentlyContinue | Add-Content $log
Remove-Item "$log.err" -ErrorAction SilentlyContinue
# The log says how it went.
$green = (Select-String -Path $log -Pattern '^BUILD SUCCESSFUL' -Quiet) -and -not (Select-String -Path $log -Pattern '^BUILD FAILED' -Quiet)
Say ("{0} in {1:n1} min" -f $(if ($green) { 'green' } else { 'RED' }), ((Get-Date) - $started).TotalMinutes)
if (-not $green) {
    Select-String -Path $log -Pattern 'What went wrong' -Context 0, 6 | ForEach-Object { Write-Host $_.ToString() }
    exit 1
}
exit 0
