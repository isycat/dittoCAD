# The landing check: lint and the JVM tests of the modules this branch changed since origin/dev, and of every module
# that depends on them, in minutes rather than the full check's half hour. The browser's V8 tests and link run only
# when the change touches browser code:
#   powershell -File tools\check.ps1          what this branch changed (committed or not)
#   powershell -File tools\check.ps1 -Full    everything: lint unitTests wasmTests, the desktop snapshot and the
#                                             optimised site; the daily check, not a landing one
#   add -DryRun to see what it would run, -Since <commit> to check what changed since that commit; a check that
#   runs past -TimeoutMinutes (45; 90 with -Full) is stopped and counts as red
# The browser app is linked in its development build, never optimised (wasm-opt), and only for browser changes; the
# desktop snapshot runs whenever the desktop app is affected. A change to the build itself (root scripts, gradle/, config/,
# the kotl or compose-lib submodules) checks every module. The slow tests listed in config\daily-tests.txt run only
# with -Full. Runs at below-normal priority; log in build\check.log.
# At most two checks run on the machine at once (-Slots): a third waits for a slot. A slot is an open file, which
# Windows releases when its holder ends, however it ends; check-slot-N.lock.txt names the holder.
param([switch]$Full, [switch]$DryRun, [string]$Since, [int]$TimeoutMinutes = 45, [int]$Slots = 2, [string]$LockFolder = 'D:\workspace\zz-scratch')
$ErrorActionPreference = 'Stop'
$root = (git rev-parse --show-toplevel).Trim() -replace '/', '\'
Set-Location $root
$log = Join-Path $root 'build\check.log'
# The verdict tools\land.ps1 reads: 'green <commit>' only when this check passed for that commit; no file is red.
$verdict = Join-Path $root 'build\check.verdict'
Remove-Item $verdict -ErrorAction SilentlyContinue
function Pass {
    New-Item -ItemType Directory -Force (Split-Path $verdict) | Out-Null
    Set-Content -Path $verdict -Encoding ascii -Value "green $((git rev-parse HEAD).Trim())"
    exit 0
}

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
    git fetch -q origin dev 2>&1 | Out-Null
    $ErrorActionPreference = 'Stop'
    $base = if ($Since) { $Since } else { (git merge-base HEAD origin/dev).Trim() }
    $changed = @(git diff --name-only $base) + @(git ls-files --others --exclude-standard)
    $build = $changed | Where-Object { $_ -match '^(build\.gradle\.kts|settings\.gradle\.kts|gradle\.properties|gradle/|config/|kotl$|compose-lib$)' }
    $affected = if ($build) {
        Say "the build itself changed ($(@($build)[0])...): checking every module"
        @($modules.Keys)
    } else {
        $direct = @($changed | ForEach-Object { ($_ -split '/')[0] } | Where-Object { $modules.ContainsKey($_) } | Sort-Object -Unique)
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
    # The landing scripts have their own test: a red check must never push.
    if ($changed | Where-Object { $_ -match '^tools/(land|land-test|landing-queue|check)\.ps1$' }) {
        Say 'the landing scripts changed: tools\land-test.ps1'
        if (-not $DryRun) {
            & powershell -NoProfile -File (Join-Path $PSScriptRoot 'land-test.ps1')
            if ($LASTEXITCODE -ne 0) { Say 'RED: land-test failed'; exit 1 }
        }
    }
    if ($affected.Count -eq 0) { Say 'no module changed: nothing more to check'; Pass }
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
New-Item -ItemType Directory -Force $LockFolder | Out-Null
$slot = $null
while (-not $slot) {
    foreach ($n in 1..$Slots) {
        try {
            $slot = New-Object System.IO.FileStream((Join-Path $LockFolder "check-slot-$n.lock"), [System.IO.FileMode]::OpenOrCreate,
                [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None, 1, [System.IO.FileOptions]::DeleteOnClose)
            $holderPath = Join-Path $LockFolder "check-slot-$n.lock.txt"
            break
        } catch [System.IO.IOException] { }
    }
    if (-not $slot) {
        $holders = (Get-ChildItem $LockFolder -Filter 'check-slot-*.lock.txt' | ForEach-Object { (Get-Content $_.FullName -Raw).Trim() }) -join '; '
        Say "waiting for one of $Slots check slots, held by: $holders"
        Start-Sleep -Seconds 30
    }
}
try {
Set-Content -Path $holderPath -Encoding utf8 -Value "$((git rev-parse --abbrev-ref HEAD).Trim()) in $root since $(Get-Date -Format 'HH:mm'), process $PID"
New-Item -ItemType Directory -Force (Split-Path $log) | Out-Null
Say "gradlew $($tasks -join ' '), log in $log"
$started = Get-Date
# Gradle writes straight into the log files and only Gradle's own process is waited for: a Kotlin compile daemon it
# starts outlives it and keeps whatever handles it inherited, so waiting for a pipe or the whole tree to close hangs.
$gradleArgs = "--console=plain --no-daemon --continue $(if (-not $Full) { '-PlandingCheck' }) $($tasks -join ' ')"
# (Paths unquoted: cmd's /c drops the outer quotes of a quoted command. Checkouts live under paths without spaces.)
# The inner cmd.exe /c matters: `start` runs a bare .bat in `cmd /K`, a shell that stays open after Gradle ends, so the
# check waited out its time limit after every green build.
$gradle = Start-Process cmd.exe -ArgumentList "/c start /belownormal /b /wait cmd.exe /c $root\gradlew.bat -p $root $gradleArgs" `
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
# gradlew's exit code doesn't survive start /wait: the log says how it went.
$green = (Select-String -Path $log -Pattern '^BUILD SUCCESSFUL' -Quiet) -and -not (Select-String -Path $log -Pattern '^BUILD FAILED' -Quiet)
Say ("{0} in {1:n1} min" -f $(if ($green) { 'green' } else { 'RED' }), ((Get-Date) - $started).TotalMinutes)
if (-not $green) {
    Select-String -Path $log -Pattern 'What went wrong' -Context 0, 6 | ForEach-Object { Write-Host $_.ToString() }
    exit 1
}
Pass
} finally {
    Remove-Item $holderPath -ErrorAction SilentlyContinue
    $slot.Dispose()
}
