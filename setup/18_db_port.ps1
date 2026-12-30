# Step 18: point the Login and Game server at a MariaDB that does not listen on the default port 3306.
# When 3306 is taken (another MySQL / MariaDB on the PC), the MariaDB installer puts the new server on 3307 and its own
# mysql.exe goes there by itself - so setup\02_database creates the database and the user 'l2bot' on 3307, while the
# servers' Database.ini still says "jdbc:mysql://localhost/..." = port 3306. They then fail at start with
# "Database: Problem initializing connection pool" / "Unable to load authentication plugin 'auth_gssapi_client'".
#  - changes ONLY the host[:port] part of the URL line in server\login\config\Database.ini and server\game\config\Database.ini;
#  - never reads, prints or logs the password; the old host[:port] (no secrets in it) is kept in server\backup\db_port\url_before.txt;
#  - refuses to run while the Login / Game server is running;
#  - -Port N (default 3307); -Undo puts the old host[:port] back.
#  - 24.12 (owner's quiz "Launcher, local database"; step 32): a folder with the mark database\local_db.json - the port is that of the
#    local database (database\my.ini, setup\32_local_db_lib.ps1), another -Port is refused, a mark not ready too; the port is not probed
#    (the local database may sleep until start_server.bat starts it, and a raw probe writes "Aborted connection" into its log). -Undo
#    as before. No mark - as before.
param([int]$Port = 3307, [switch]$Undo)
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Server  = Join-Path $Root 'server'
$State   = Join-Path $Server 'backup\db_port\url_before.txt'
$LogFile = Join-Path $PSScriptRoot 'logs\18_db_port.log'
$LocalDb = $null   # 24.12 (step 32): the local database of this folder (Get-L2LocalDbState) - $null: no mark
. (Join-Path $PSScriptRoot '32_local_db_lib.ps1')
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
# 24.12 (step 32): the port for a folder with the local database - @{ Refusal; Port }: a mark not ready, no port in database\my.ini or
# another -Port asked ($Asked - 0 when -Port was not given) - Refusal says why; otherwise the port of database\my.ini.
function Get-L2LocalPort {
  param($LocalState, [int]$Asked)
  $pick = @{ Refusal = ''; Port = 0 }
  if ($LocalState.State -eq 'creating') { $pick.Refusal = 'step 32 (the local database of this folder) is not finished - run setup\32_local_db.bat. Nothing was changed.'; return $pick }
  if ($LocalState.State -ne 'ready') { $pick.Refusal = "the mark of the local database (database\local_db.json) cannot be used: $($LocalState.Why) - run setup\32_local_db.bat, its log says what to do. Nothing was changed."; return $pick }
  if ($LocalState.Port -le 0) { $pick.Refusal = 'database\my.ini of the local database has no line port = N - run setup\32_local_db.bat again. Nothing was changed.'; return $pick }
  if (($Asked -gt 0) -and ($Asked -ne $LocalState.Port)) { $pick.Refusal = "the local database has one port - database\my.ini ($($LocalState.Port)); run 18_db_port.bat without a port. Nothing was changed."; return $pick }
  $pick.Port = [int]$LocalState.Port
  return $pick
}
New-Item -ItemType Directory -Force -Path (Split-Path $LogFile) | Out-Null
Set-Content -Path $LogFile -Value "18_db_port $(Get-Date)" -Encoding UTF8
# URL = jdbc:mysql://HOST[:PORT]/database?... - groups: 1 prefix, 2 host, 3 port (may be empty), 4 the slash.
$UrlLine = [regex]'(?m)^(URL\s*=\s*jdbc:(?:mysql|mariadb)://)([^/:\s]+)(?::(\d+))?(/)'
try {
  # 1. Server must be stopped (it reads Database.ini only at start)
  $running = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match 'GameServer\.jar|LoginServer\.jar' }
  if ($running) { throw "Server is running (java pid $($running.ProcessId -join ', ')). Close the Login and Game server windows and run again." }
  if (($Port -lt 1) -or ($Port -gt 65535)) { throw "Port $Port is not a TCP port (1..65535)." }

  $inis = [ordered]@{ login = (Join-Path $Server 'login\config\Database.ini'); game = (Join-Path $Server 'game\config\Database.ini') }
  foreach ($name in $inis.Keys) { if (-not (Test-Path $inis[$name])) { throw "Not found: $($inis[$name]) (run setup\02_database.bat first)" } }

  if ($Undo) {
    Log "`n== Undo: the URL host[:port] from before step 18 =="
    if (-not (Test-Path $State)) { throw "Nothing to undo: $State is missing (step 18 was not run, or was undone already)." }
    $before = @{}
    foreach ($line in [IO.File]::ReadAllLines($State)) { if ($line -match '^(login|game)=(.+)$') { $before[$Matches[1]] = $Matches[2] } }
    foreach ($name in $inis.Keys) {
      if (-not $before.ContainsKey($name)) { throw "No saved value for '$name' in $State." }
      $text = [IO.File]::ReadAllText($inis[$name])
      $found = $UrlLine.Match($text)
      if (-not $found.Success) { throw "URL line (URL = jdbc:mysql://host/...) not found in $($inis[$name]) - tell Claude." }
      $now = $found.Groups[2].Value + $(if ($found.Groups[3].Success) { ':' + $found.Groups[3].Value } else { '' })
      $old = $before[$name]
      $text = $UrlLine.Replace($text, [System.Text.RegularExpressions.MatchEvaluator]{ param($hit) $hit.Groups[1].Value + $old + $hit.Groups[4].Value }, 1)
      [IO.File]::WriteAllText($inis[$name], $text, $Utf8NoBom)
      Log "  $name : $now -> $old"
    }
    Remove-Item $State -Force
    Log "`nSETUP 18 UNDO FINISHED - start the server."
    return
  }

  # 24.12 (step 32): the local database of this folder - its one port (database\my.ini), not probed.
  $LocalDb = Get-L2LocalDbState $Root
  if ($LocalDb) {
    $localPort = Get-L2LocalPort $LocalDb $(if ($PSBoundParameters.ContainsKey('Port')) { $Port } else { 0 })
    if ($localPort.Refusal) { throw $localPort.Refusal }
    $Port = $localPort.Port
    Log "`n== 1. The local database of this folder: MariaDB $($LocalDb.Version), port $Port (database\my.ini) =="
    Log "  the port is not probed: the local database may sleep until start_server.bat starts it with the server"
  } else {
    # 2. The port must answer - otherwise the servers would only fail in another way
    Log "`n== 1. MariaDB on 127.0.0.1:$Port =="
    $client = New-Object Net.Sockets.TcpClient
    try {
      $wait = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
      if (-not $wait.AsyncWaitHandle.WaitOne(3000) -or -not $client.Connected) { throw "Nothing listens on 127.0.0.1:$Port - is the MariaDB service running, is the port right? (18_db_port.bat <port>)" }
      Log "  the port answers"
    } finally { $client.Close() }
  }

  # 3. URL host[:port] in both files; the value from before the first run is remembered for -Undo
  Log "`n== 2. URL in Database.ini (login + game) =="
  $saved = @()
  $planned = @{}
  foreach ($name in $inis.Keys) {
    $text = [IO.File]::ReadAllText($inis[$name])
    $found = $UrlLine.Match($text)
    if (-not $found.Success) { throw "URL line (URL = jdbc:mysql://host/...) not found in $($inis[$name]) - nothing was changed. Tell Claude." }
    $now = $found.Groups[2].Value + $(if ($found.Groups[3].Success) { ':' + $found.Groups[3].Value } else { '' })
    $saved += "$name=$now"
    $planned[$name] = @{ text = $text; now = $now; target = ($found.Groups[2].Value + ':' + $Port) }
  }
  if (-not (Test-Path $State)) {
    New-Item -ItemType Directory -Force -Path (Split-Path $State) | Out-Null
    [IO.File]::WriteAllLines($State, [string[]]$saved, $Utf8NoBom)
    Log "  old values saved to $State"
  } else { Log "  $State is already there - the values from before the first run are kept" }
  foreach ($name in $inis.Keys) {
    $plan = $planned[$name]
    if ($plan.now -eq $plan.target) { Log "  $name : already $($plan.target)"; continue }
    $target = $plan.target
    $text = $UrlLine.Replace($plan.text, [System.Text.RegularExpressions.MatchEvaluator]{ param($hit) $hit.Groups[1].Value + $target + $hit.Groups[4].Value }, 1)
    [IO.File]::WriteAllText($inis[$name], $text, $Utf8NoBom)
    Log "  $name : $($plan.now) -> $target"
  }

  Log "`nSETUP 18 FINISHED - start the server (start_server.bat); the Game server log must not contain 'Problem initializing connection pool'."
} catch {
  Log "`nSETUP 18 FAILED: $($_.Exception.Message)"
  exit 1
}
