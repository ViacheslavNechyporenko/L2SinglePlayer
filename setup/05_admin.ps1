# Step 05: give a character admin rights (accesslevel 100 = "Master" in server\game\config\AccessLevels.xml).
# DB credentials are read locally from server\game\config\Database.ini and never printed.
# The character must be OFFLINE (log out to character select or close the client) - the level is loaded on login.
# 01.12: the client (mariadb.exe / mysql.exe) is found by setup\19_find_mariadb, not taken from "C:\Program Files\MariaDB 12.0";
# the host and the port are those of the URL line of Database.ini - the database the game server itself uses (3307 when 3306
# was taken at the install). By hand: 05_admin.bat -MariaDbDir "C:\...\MariaDB".
# 05.12 (owner's quiz): temporary files in a folder of this run (setup\tmp\05_<PID>_<start>, removed by the finally; a run waiting for
# the character name longer than an hour keeps its file of l2bot); a client that answers without utf8mb4 - when another usable client
# is on the PC, the stop names its folder and the command 05_admin.bat -MariaDbDir "<folder>".
# 24.12 (owner's quiz "Launcher, local database"; step 32): a folder with the mark database\local_db.json - the client
# tools\mariadb\bin\mariadb.exe to 127.0.0.1 on the port of database\my.ini (setup\32_local_db_lib.ps1); a mark not ready or -MariaDbDir
# - a refusal, as in step 02. A local database that does not run is started here and stopped again at the end (success or failure;
# the login of Database.ini) unless a Login / Game server of this folder runs; one that ran is left running. No mark - as before.
# 24.12 (the review of P1b, owner's quiz): at the mark the lock of the local database (setup\logs\32_local_db.lock, Open-L2LocalDbLock of
# the library) is held from before the database is looked at or started to the end of the finally - after it is stopped again; a held
# lock - a refusal that names its holder, nothing changed. A database that did not run before this step is marked for the stop before
# it is started - a start that fails (not answering in time) is stopped too.
param([string]$MariaDbDir = '')
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Ini     = Join-Path $Root 'server\game\config\Database.ini'
$Mysql   = $null   # the client of an installed server - found below
$dbList  = @()     # the servers with a client (empty when the folder is given by hand)
$dbPick  = $null   # the one whose client is used
$TmpDir  = $null   # the folder of this run in setup\tmp - removed by the finally
$LogFile = Join-Path $PSScriptRoot 'logs\05_admin.log'
$LocalDb = $null   # 24.12 (step 32): the local database of this folder (Get-L2LocalDbState) - $null: no mark
$LocalUp = $false  # 24.12: this run started the local database - the finally stops it again
$LocalLock = $null # 24.12 (the review of P1b): the lock of the local database (its stream) - held to the end of the finally
. (Join-Path $PSScriptRoot '19_find_mariadb.ps1')
. (Join-Path $PSScriptRoot '32_local_db_lib.ps1')
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
# 24.12: the messages of the library of step 32 go to the log of this step.
$L2LocalDbNote = { param($noteLine) Log $noteLine }
# 24.12 (step 32): the local database of this folder - @{ Refusal; Client; Port }: a mark not ready, -MariaDbDir, no client or no port -
# Refusal says why (the step stops, nothing changed); otherwise the client tools\mariadb\bin\mariadb.exe and the port of database\my.ini.
# The same function is in setup\02_database.ps1.
function Get-L2LocalPick {
  param($LocalState, [string]$GivenDir, [string]$RootDir, [string]$StepBat)
  $pick = @{ Refusal = ''; Client = ''; Port = 0 }
  if ($LocalState.State -eq 'creating') { $pick.Refusal = "step 32 (the local database of this folder) is not finished - run setup\32_local_db.bat, then $StepBat again. Nothing was changed."; return $pick }
  if ($LocalState.State -ne 'ready') { $pick.Refusal = "the mark of the local database (database\local_db.json) cannot be used: $($LocalState.Why) - run setup\32_local_db.bat, its log says what to do. Nothing was changed."; return $pick }
  if ($GivenDir) { $pick.Refusal = "-MariaDbDir is for a database of the system; this folder has its local database (database\local_db.json) - run $StepBat without -MariaDbDir. Nothing was changed."; return $pick }
  $localClient = Join-Path ([IO.Path]::GetFullPath($RootDir).TrimEnd('\')) 'tools\mariadb\bin\mariadb.exe'
  if (-not [IO.File]::Exists($localClient)) { $pick.Refusal = "there is no $localClient - run setup\32_local_db.bat again, it puts the program back (the data stay). Nothing was changed."; return $pick }
  if ($LocalState.Port -le 0) { $pick.Refusal = "database\my.ini of the local database has no line port = N - run setup\32_local_db.bat again. Nothing was changed."; return $pick }
  $pick.Client = $localClient
  $pick.Port = [int]$LocalState.Port
  return $pick
}
# The URL line of Database.ini (URL = jdbc:mysql://host[:port]/database...): host, port (3306 when not written), database; $null without
# that line. Only the line itself, as steps 02, 18 and the wizard read it: 01.12 a jdbc address without a port above it (a comment)
# sent this step to another server on 3306 while the game server used 3307 ("Access denied for user 'l2bot'").
function Get-L2DbUrl {
  param([string]$Text)
  $found = [regex]::Match($Text, '(?m)^URL\s*=\s*jdbc:(?:mysql|mariadb)://([^/:\s]+)(?::(\d+))?/([A-Za-z0-9_]+)')
  if (-not $found.Success) { return $null }
  $portNumber = 3306
  if ($found.Groups[2].Success) { $portNumber = [int]$found.Groups[2].Value }
  return [pscustomobject]@{ Server = $found.Groups[1].Value; Port = $portNumber; Database = $found.Groups[3].Value }
}
Set-Content -Path $LogFile -Value "05_admin $(Get-Date)" -Encoding UTF8
$tmp = @()
try {
  if (-not (Test-Path -LiteralPath $Ini)) { throw "No $Ini - the server is not unpacked yet: run 02_database.bat first." }
  $t = [IO.File]::ReadAllText($Ini)
  $loginUser = ([regex]::Match($t, '(?m)^Login\s*=\s*(.*?)\s*$')).Groups[1].Value
  $pass = ([regex]::Match($t, '(?m)^Password\s*=\s*(.*?)\s*$')).Groups[1].Value
  $url  = Get-L2DbUrl -Text $t
  if (-not $url) { throw "No line 'URL = jdbc:mysql://host[:port]/database' in $Ini." }
  $dbHost = $url.Server
  $dbPort = $url.Port
  $db     = $url.Database
  Log "DB: $db at ${dbHost}:$dbPort, user: $loginUser (password not shown)"
  # 24.12 (step 32): the mark of the local database of this folder decides; no mark - the database of the system as before.
  $LocalDb = Get-L2LocalDbState $Root
  if ($LocalDb) {
    $localPick = Get-L2LocalPick $LocalDb $MariaDbDir $Root '05_admin.bat'
    if ($localPick.Refusal) { throw $localPick.Refusal }
    $Mysql = $localPick.Client
    $dbHost = '127.0.0.1'
    $dbPort = $localPick.Port
    Log "Local database of this folder: MariaDB $($LocalDb.Version), port $dbPort (database\my.ini), client $Mysql"
    # 24.12 (the review of P1b): the lock of the local database before it is looked at or started; freed at the end of the finally.
    $localLockTry = Open-L2LocalDbLock (Get-L2LocalDbLockPath $Root) "step 05 PID $PID"
    if (-not $localLockTry.Lock) { throw "$($localLockTry.Why), then run this step again. Nothing was changed." }
    $LocalLock = $localLockTry.Lock
    # Not running - started here (and stopped again by the finally, a start that fails too: marked before the start); running - taken
    # as it is and left running.
    $LocalUp = (@(Find-L2LocalDbProcess $Root).Count -eq 0)
    $localStart = Start-L2LocalDb $Root
    if (-not $localStart.Already) { $LocalUp = $true }
    Log "The local database answers on 127.0.0.1:$dbPort$(if ($LocalUp) { ' - started by this step, it is stopped again at the end' } else { ' - it ran already and is left running' })."
  }
  elseif ($MariaDbDir) {
    $Mysql = @('mariadb.exe', 'mysql.exe') | ForEach-Object { Join-Path (Join-Path $MariaDbDir 'bin') $_ } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $Mysql) { throw "No bin\mariadb.exe or bin\mysql.exe in $MariaDbDir" }
    Log "Client given by hand: $Mysql"
  } else {
    # The install that listens on the port of the URL; none such - the recommended one (any client speaks to any server).
    $dbList = @(Get-L2MariaDb | Where-Object { $_.Client })
    if ($dbList.Count -eq 0) { throw "mysql.exe not found: no MariaDB / MySQL on this PC (see 19_find_mariadb.bat), or give the folder: 05_admin.bat -MariaDbDir `"C:\path\to\MariaDB`"" }
    $dbPick = $dbList | Where-Object { $_.Port -eq $dbPort } | Select-Object -First 1
    if (-not $dbPick) { $dbPick = $dbList | Where-Object { $_.Recommended } | Select-Object -First 1 }
    if (-not $dbPick) { $dbPick = $dbList[0] }
    # 04.12: a client without utf8mb4 (TooOld) cannot run the queries below - any newer client of this PC talks to the same server.
    if ($dbPick.TooOld) {
      $newerPick = $dbList | Where-Object { -not $_.TooOld } | Select-Object -First 1
      if ($newerPick) { Log "The client of $($dbPick.Product) $($dbPick.Version) is too old (no utf8mb4) - using the one of $($newerPick.Product) $($newerPick.Version)."; $dbPick = $newerPick }
    }
    $Mysql = $dbPick.Client
    Log "Client: $Mysql ($($dbPick.Product) $($dbPick.Version))"
  }
  # 04.12: temporary files in setup\tmp (Get-L2TempDir of step 19), not the Windows TEMP - a short 8.3 TEMP broke step 02.
  # 05.12 (owner's quiz): in a folder of this run; the folders of runs that ended are removed, never one that may go on.
  $TmpDir = Get-L2TempDir '05' $PSScriptRoot
  $leftOver = Clear-L2TempDir $TmpDir 60
  Log "Temporary folder ${TmpDir}: removed $($leftOver.Folders) folder(s) of runs that ended and $($leftOver.Files) file(s) older than 60 min."
  foreach ($stuckPath in $leftOver.Failed) { Log "WARNING: $stuckPath (left by a run that ended) could not be removed - delete it by hand." }
  $cnf = Join-Path $TmpDir ("l2cnf_" + [guid]::NewGuid().ToString('N') + '.cnf'); $tmp += $cnf
  [IO.File]::WriteAllText($cnf, "[client]`r`nuser=$loginUser`r`npassword=`"$pass`"`r`n", $Utf8NoBom)
  $pass = $null
  function Q($sql) {
    $f = Join-Path $TmpDir ("l2q_" + [guid]::NewGuid().ToString('N') + '.sql'); $script:tmp += $f
    [IO.File]::WriteAllText($f, $sql, $Utf8NoBom)
    $o = cmd /c "`"$Mysql`" --defaults-extra-file=`"$cnf`" --protocol=TCP --host=$dbHost --port=$dbPort --default-character-set=utf8mb4 -N -B $db < `"$f`" 2>&1"
    $script:rc = $LASTEXITCODE; return $o
  }
  $roster = @(Q "SELECT char_name, account_name, level, accesslevel, online FROM characters ORDER BY lastAccess DESC;")
  # 04.12: a client without utf8mb4 (its version not known, so not replaced above) - say what it is, not its raw answer.
  if (($rc -ne 0) -and (Test-L2NoUtf8mb4 $roster)) {
    # 05.12 (owner's quiz): another usable client of this PC is named with the command that uses it (a folder given by hand - the list
    # is read now).
    if ($MariaDbDir) { $dbList = @(Get-L2MariaDb | Where-Object { $_.Client }); $dbPick = [pscustomobject]@{ Dir = $MariaDbDir } }
    $otherDb = Get-L2DbAlternative $dbList $dbPick
    throw (Get-L2TooOldText "The database client $Mysql" $otherDb.Db 0 '05_admin.bat')
  }
  if ($rc -ne 0) { throw "Cannot read the database $db at ${dbHost}:$dbPort - $($roster -join ' ')" }
  Log "`nCharacters in DB (name | account | level | accesslevel | online):"
  $roster | ForEach-Object { Log "  $_" }
  $name = Read-Host "`nCharacter name to make ADMIN"
  if ($name -notmatch '^[A-Za-z0-9]{1,35}$') { throw "Invalid character name: letters and digits only." }
  $online = Q "SELECT online FROM characters WHERE char_name='$name';"
  if (-not $online) { throw "Character '$name' not found." }
  if ("$online".Trim() -eq '1') { throw "Character '$name' is ONLINE. Log out to character select (or close the client) and run again." }
  Q "UPDATE characters SET accesslevel=100 WHERE char_name='$name';" | Out-Null
  if ($rc -ne 0) { throw "UPDATE failed." }
  Log ("Now: " + (Q "SELECT char_name, accesslevel FROM characters WHERE char_name='$name';"))
  Log "`nSETUP 05 FINISHED - log in with '$name' and type //admin in chat."
} catch {
  Log "`nSETUP 05 FAILED: $($_.Exception.Message)"
  exit 1
} finally {
  # 24.12 (step 32): the local database this run started is stopped again (the login of Database.ini) unless a server of this folder
  # runs now; a stop that fails is a WARNING, the end of the step stays.
  if ($LocalUp) {
    try {
      $serverNow = Get-L2LocalDbServerRefusal $Root
      if ($serverNow) { Log "The local database is left running: $serverNow." }
      else {
        $endLogin = Get-L2LocalDbLogin $Root
        $endText = if ($endLogin) { Stop-L2LocalDb $Root -User $endLogin.User -Password $endLogin.Password } else { Stop-L2LocalDb $Root }
        Log "The local database is stopped again: $endText."
      }
    } catch { Log "WARNING: the local database could not be stopped ($($_.Exception.Message)) - stop it with setup\32_local_db_stop.bat, or start_server.bat takes it as it is." }
    $endLogin = $null
  }
  foreach ($f in $tmp) { Remove-Item -LiteralPath $f -Force -ErrorAction SilentlyContinue }
  # 05.12 (owner's quiz): the folder of this run goes after its files; one that cannot go is named (the next run of 02 / 02a / 05 removes it).
  if ($TmpDir -and [IO.Directory]::Exists($TmpDir)) {
    try { [IO.Directory]::Delete($TmpDir, $true) } catch { Log "WARNING: the temporary folder $TmpDir could not be removed - the next run of step 02, 02a or 05 removes it, or delete it by hand." }
  }
  # 24.12 (the review of P1b): the lock of the local database is freed last - after the database is stopped again.
  if ($LocalLock) { $LocalLock.Dispose() }
}
