# Bot Buddy - stop stale host processes before launch.
#
# The desktop app adopts whatever host run\host.json points at, so leftover host
# processes from earlier launches cause a split-brain: requests go to one host,
# the UI event stream stays attached to another. A process is only identified as
# a Bot Buddy host when it owns a listening TCP port whose /health answers with
# {"ok":true,...,"pid":<its own pid>} - no name-based guessing.

$ErrorActionPreference = 'SilentlyContinue'

$runFile = Join-Path $env:LOCALAPPDATA 'Bot Buddy\run\host.json'
$keepPid = 0
if (Test-Path $runFile) {
  try {
    $info = Get-Content $runFile -Raw | ConvertFrom-Json
    $proc = Get-Process -Id $info.pid -ErrorAction SilentlyContinue
    if ($proc -and $proc.ProcessName -eq 'node') { $keepPid = [int]$info.pid }
  } catch {}
}

function Test-IsBuddyHost([int]$port) {
  try {
    $resp = Invoke-WebRequest -UseBasicParsing -TimeoutSec 2 "http://127.0.0.1:$port/health"
    $json = $resp.Content | ConvertFrom-Json
    return ($json.ok -eq $true -and $json.version -ne $null -and $json.pid -ne $null)
  } catch { return $false }
}

$killed = 0
# One listener snapshot for the whole machine: querying per process made the launcher
# sit silent for ~25s on a machine running many node processes (ZCode MCP servers).
$listeners = @{}
foreach ($conn in (Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue)) {
  $owner = [int]$conn.OwningProcess
  if (-not $listeners.ContainsKey($owner)) { $listeners[$owner] = New-Object System.Collections.Generic.HashSet[int] }
  [void]$listeners[$owner].Add([int]$conn.LocalPort)
}

foreach ($candidate in (Get-Process -Name node -ErrorAction SilentlyContinue)) {
  if ($candidate.Id -eq $keepPid) { continue }
  $ports = $listeners[[int]$candidate.Id]
  if (-not $ports) { continue }
  foreach ($port in $ports) {
    if (Test-IsBuddyHost $port) {
      Write-Host "Stopping stale Bot Buddy host (pid $($candidate.Id), port $port)"
      Stop-Process -Id $candidate.Id -Force -ErrorAction SilentlyContinue
      $killed++
      break
    }
  }
}
if ($killed -eq 0) { Write-Host "Host check OK - no stale Bot Buddy hosts." }
