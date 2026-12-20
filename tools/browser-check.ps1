# A browser check with nothing left behind: a headless Edge, InPrivate, sync off, in a throwaway profile on a free port,
# driven by one script (tools\cdp\Drive.java; its steps: open URL, click X Y [MODS], drag X0 Y0 X1 Y1, key NAME [MODS],
# type TEXT, gap MS, wait MS, shot FILE) under a hard time limit. However it ends, finished, failed or timed out, Edge
# is stopped and its profile deleted.
#   powershell -File tools\browser-check.ps1 -Script steps.txt [-TimeoutSeconds 300]
# Never without InPrivate: a plain scratch profile signed itself into the reference Microsoft account (2026-11-11).
param(
    [Parameter(Mandatory)] [string]$Script,
    [int]$TimeoutSeconds = 300
)
$ErrorActionPreference = 'Stop'
$repo = (git rev-parse --show-toplevel).Trim() -replace '/', '\'
$edge = @("${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe", "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe") |
    Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $edge) { throw 'Edge is not installed' }
$profileDir = Join-Path $repo "build\browser-check\profile-$([guid]::NewGuid().ToString('N'))"
New-Item -ItemType Directory -Force $profileDir | Out-Null
# A free port: one the system hands out and that is let go at once.
$listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
$listener.Start(); $port = $listener.LocalEndpoint.Port; $listener.Stop()

$driver = $null
try {
    Start-Process $edge -ArgumentList '--headless=new', '--inprivate', '--disable-sync', '--no-first-run', '--no-default-browser-check',
        "--remote-debugging-port=$port", "--user-data-dir=$profileDir", '--window-size=1280,900', 'about:blank' | Out-Null
    $driver = Start-Process java -ArgumentList (Join-Path $PSScriptRoot 'cdp\Drive.java'), $port, (Resolve-Path $Script).Path -NoNewWindow -PassThru
    $null = $driver.Handle  # without it, Windows PowerShell 5.1 loses the exit code
    if (-not $driver.WaitForExit($TimeoutSeconds * 1000)) {
        Write-Host "browser-check: stopped after $TimeoutSeconds s"
        exit 1
    }
    exit $driver.ExitCode
} finally {
    if ($driver -and -not $driver.HasExited) { & taskkill.exe /T /F /PID $driver.Id 2>&1 | Out-Null }
    # Every Edge process of this profile, and only those.
    Get-CimInstance Win32_Process -Filter "Name='msedge.exe'" | Where-Object { $_.CommandLine -like "*$profileDir*" } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    for ($i = 0; $i -lt 20 -and (Test-Path $profileDir); $i++) {
        Remove-Item -Recurse -Force $profileDir -ErrorAction SilentlyContinue
        if (Test-Path $profileDir) { Start-Sleep -Milliseconds 250 }
    }
    if (Test-Path $profileDir) { Write-Host "browser-check: could not delete $profileDir" }
}
