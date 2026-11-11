# KiKi auto sync: commit + push this project to GitHub whenever files change.
# Runs in the background (started by tools\install_auto_sync.bat at Windows logon).
# A commit is made only after changes have been stable for one interval,
# so it does not commit in the middle of typing.
param([int]$IntervalSeconds = 60)

$ErrorActionPreference = 'Continue'
$repo = Split-Path -Parent $PSScriptRoot
$log = Join-Path $PSScriptRoot 'auto_sync.log'
function Log([string]$m) { "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') $m" | Out-File -Append -Encoding utf8 $log }

$git = (Get-Command git -ErrorAction SilentlyContinue).Source
if (-not $git) {
  foreach ($c in @("$env:ProgramFiles\Git\cmd\git.exe", "$env:LOCALAPPDATA\Programs\Git\cmd\git.exe")) {
    if (Test-Path $c) { $git = $c; break }
  }
}
if (-not $git) { Log 'git.exe not found. Install Git for Windows.'; exit 1 }

# Only one instance at a time.
$mutex = New-Object System.Threading.Mutex($false, 'Local\KiKiAutoSync')
if (-not $mutex.WaitOne(0)) { exit 0 }

Set-Location $repo
Log "Watching $repo"
$lastSig = ''
while ($true) {
  try {
    $status = (& $git status --porcelain 2>&1) -join "`n"
    if ($LASTEXITCODE -ne 0) { Log "git status failed: $status" }
    elseif ($status) {
      $sig = $status + ((& $git diff 2>$null) -join "`n").Length
      if ($sig -eq $lastSig) {
        & $git add -A 2>&1 | Out-Null
        $msg = "Auto save $(Get-Date -Format 'yyyy-MM-dd HH:mm')"
        $out = (& $git commit -m $msg 2>&1) -join ' '
        if ($LASTEXITCODE -eq 0) { Log "Committed: $msg" } else { Log "Commit failed: $out" }
        $lastSig = ''
      } else { $lastSig = $sig }
    } else { $lastSig = '' }

    # Push any local commits that are not on GitHub yet.
    $ahead = (& $git rev-list --count '@{u}..HEAD' 2>$null)
    if ($LASTEXITCODE -eq 0 -and [int]$ahead -gt 0) {
      $out = (& $git push 2>&1) -join ' '
      if ($LASTEXITCODE -eq 0) { Log "Pushed $ahead commit(s)" } else { Log "Push failed (will retry): $out" }
    }
  } catch { Log "Error: $_" }
  Start-Sleep -Seconds $IntervalSeconds
}
