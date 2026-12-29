# Downloads the exe the cloud built for the named commit or branch (tools/deploy/cloud-exe.sh: the branch
# exe/<time>-<commit>, holding dittoCAD-<commit>.exe in parts and its .sha256), joins and checks it and hands it to deploy-exe.ps1
# -CloudExe, which checks it alone, installs it in PortableDir and runs every check after the install. Nothing is built
# on this PC. Its first word says what happened: REFUSED, UNCHANGED, NOT PUBLISHED, DOWNLOAD FAILED, or deploy-exe.ps1's own
# (CHECK FAILED, DEPLOYED, CHECKED...).
#   powershell -File tools\deploy\install-cloud-exe.ps1 -Config <settings.psd1> -Commit <commit or exe/ branch name> [-Force]
# -Commit is required: the install is always explicit, never "the newest". It is a commit (12 or more hex digits) or the
# exact branch name exe/<time>-<commit>. -Force installs it even where it is the one installed or failed.
# The branch comes as GitHub's archive of it, asked with the token git keeps for github.com (git credential fill), so
# nothing of it is kept in the worktree's git.
param([Parameter(Mandatory)][string]$Config, [string]$Commit, [switch]$Force)
if (-not $Commit) { "REFUSED: -Commit is required; name the exact commit or exe/ branch to install (nothing picks the newest)"; exit 2 }
$ErrorActionPreference = 'Continue'
$cfg = Import-PowerShellDataFile $Config
$home_ = $cfg.StateDir
$wt = $cfg.Worktree
New-Item -ItemType Directory -Force $home_ | Out-Null
$repo = ((git -C $wt remote get-url origin) -replace '^(https://github\.com/|git@github\.com:)', '' -replace '\.git$', '').Trim()
$state = Join-Path $home_ 'last-built.txt'
$failed = Join-Path $home_ 'failed.txt'
git -C $wt fetch -q origin dev 2>$null
$branches = @(git -C $wt ls-remote origin 'refs/heads/exe/*' | ForEach-Object { ($_ -split 'refs/heads/')[1] } | Sort-Object)
if ($Commit -like 'exe/*') { $branch = $branches | Where-Object { $_ -eq $Commit } }
elseif ($Commit -match '^[0-9a-fA-F]{12,}$') { $branch = $branches | Where-Object { $_ -like "*-$($Commit.Substring(0, 12).ToLower())" } | Select-Object -Last 1 }
else { "REFUSED: -Commit '$Commit' is neither a commit (12 or more hex digits) nor an exe/ branch name"; exit 2 }
if (-not $branch) { "NOT PUBLISHED: no exe/ branch for $Commit"; exit 3 }
$short = $branch.Substring($branch.LastIndexOf('-') + 1)
$new = (git -C $wt rev-parse "$short^{commit}" 2>$null)
if (-not $new) { "NOT PUBLISHED: $branch names $short, which origin/dev does not hold"; exit 3 }
$new = $new.Trim()
$old = if (Test-Path $state) { (Get-Content $state).Trim() } else { '' }
$behind = git -C $wt rev-list --count "$new..origin/dev" 2>$null
if (-not $Force -and $new -eq $old) { "UNCHANGED $new is installed; dev is $behind commits past it"; exit 0 }
if (-not $Force -and (Test-Path $failed) -and (Get-Content $failed).Trim() -eq $new) { "UNCHANGED failed ${new}: its checks failed before; dev is $behind commits past it"; exit 0 }
$download = Join-Path $home_ 'cloud-download'
Remove-Item -Recurse -Force $download -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$download\branch" | Out-Null
# PowerShell 5.1 pipes CRLF and .NET Process.StandardInput prepends a UTF-8 BOM; pass LF-only ASCII bytes via file redirection.
$credReq = Join-Path $download 'cred.in'
[IO.File]::WriteAllBytes($credReq, [Text.Encoding]::ASCII.GetBytes("protocol=https`nhost=github.com`n`n"))
try {
    $credential = & cmd.exe /c "git credential fill < `"$credReq`""
} finally {
    Remove-Item -Force $credReq -ErrorAction SilentlyContinue
}
$token = ($credential | Where-Object { $_ -like 'password=*' }) -replace '^password=', ''
if (-not $token) { "DOWNLOAD FAILED: git keeps no credential for github.com"; exit 1 }
$archive = Join-Path $download 'branch.tar.gz'
# curl drops the token when GitHub redirects to its archive host, which takes the one it adds to the address.
& curl.exe -sfL -o $archive -H "Authorization: Bearer $token" "https://api.github.com/repos/$repo/tarball/refs/heads/$branch"
if ($LASTEXITCODE -ne 0) { "DOWNLOAD FAILED: $branch (curl exit $LASTEXITCODE)"; exit 1 }
& C:\Windows\System32\tar.exe -xzf $archive -C "$download\branch" --strip-components 1
if ($LASTEXITCODE -ne 0) { "DOWNLOAD FAILED: $branch's archive did not unpack (tar exit $LASTEXITCODE)"; exit 1 }
$name = "dittoCAD-$short.exe"
$parts = @(Get-ChildItem "$download\branch" -Filter "$name.part*" | Sort-Object Name)
if (-not $parts -or -not (Test-Path "$download\branch\$name.sha256")) { "DOWNLOAD FAILED: $branch holds no $name parts or hash"; exit 1 }
$exe = Join-Path $download $name
$o = [IO.File]::Open($exe, 'Create')
try { foreach ($part in $parts) { $i = [IO.File]::OpenRead($part.FullName); $i.CopyTo($o); $i.Dispose() } } finally { $o.Dispose() }
$expected = ((Get-Content "$download\branch\$name.sha256") -split '\s+')[0]
$actual = (Get-FileHash $exe -Algorithm SHA256).Hash.ToLower()
if ($actual -ne $expected) { "DOWNLOAD FAILED: $name hashes to $actual, the branch says $expected"; exit 1 }
Remove-Item -Recurse -Force "$download\branch", $archive
"DOWNLOADED $name from $branch for $new ($([int]((Get-Item $exe).Length / 1MB)) MB, dev is $behind commits past it)"
& (Join-Path $PSScriptRoot 'deploy-exe.ps1') -Config $Config -CloudExe $exe
exit $LASTEXITCODE
