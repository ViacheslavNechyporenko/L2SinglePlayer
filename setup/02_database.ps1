# Step 02: unpack the built server, create DB + dedicated DB user, import schema, write launchers.
# - MariaDB root password is typed by the user into THIS window, used once, never written anywhere.
# - Password for the 'l2bot' DB user is generated locally and written ONLY into server\*\config\Database.ini.
# - Nothing secret is printed to the console or the log.
# - 30.11: MariaDB is found by setup\19_find_mariadb (services, registry, Program Files) - any version, any folder; several on
#   the PC - the list is shown and the user picks (Enter = the recommended one). By hand: 02_database.bat -MariaDbDir "C:\...\MariaDB".
#   The port the chosen server listens on (3307 when 3306 was taken at its install) goes into the URL of both Database.ini.
#   A second run on an installed server does NOT import the schema again: 15 of its files start with DROP TABLE (accounts,
#   gameservers, item_variables...) - 30.11 a re-run wiped the accounts. It refreshes the l2bot password, the port and the
#   launchers only. To import the schema anew on purpose: 02_database.bat -Reimport.
# - 03.12 (owner's quiz; launcher plan 7.1 K3 / K4 / K5):
#   K4 - while the Login or Game server runs the step stops before it asks anything (it changes the l2bot password the running
#        server uses); the check is the one of step 09 (java.exe with GameServer.jar / LoginServer.jar); a process list that
#        cannot be read stops the step too.
#   Before the password changes both Database.ini must exist, be writable and have the lines Login =, Password =, URL = - else
#   the step stops with nothing changed (the error names the file and the missing line, never the content).
#   K3 - the state of the database is read as root before anything is changed: empty (read, 0 tables), installed (read, > 0) or
#        not read. Not read stops the step without a single schema command.
#   K5 - an import with failed SQL files ends in SETUP 02 FAILED with their names (fix the cause, then 02_database.bat -Reimport);
#        so does one after which l2bot counts no tables. A part of the schema (sql\login or sql\game) without SQL files stops the
#        step in step 4, before the password changes, with nothing changed.
#        The mark server\setup_state\db_schema_incomplete.txt (date, number of failed files, reason, no secrets) is written as
#        soon as the import starts (a mark that cannot be written stops the step before the first SQL file) and removed only
#        after a complete import - a window closed or a PC switched off in the middle of the import leaves it too; each failure
#        above rewrites it with its reason. The next run on an installed database sees it and imports anew as with -Reimport -
#        with the same confirmation (its log and refusal say "Re-import by the mark of an incomplete import"). The wizard is not
#        changed (its button starts the step without keys).
#   Both Database.ini are written right after the password change, before the import - a failed import never leaves the server
#   with the old l2bot password.
#   -Reimport on a database with characters shows the characters of players, of bots, the accounts and the tables the schema
#   files drop, and goes on only when REIMPORT is typed (anything else - refused, nothing changed). No characters - no question;
#   numbers not read - refused.
#   The temporary file with the root password is removed as soon as it is not needed: a failed login attempt at once, the good one
#   before the REIMPORT question (made again from the typed password after the answer) and right after the SQL of step 5.
# - 04.12 (owner's quiz): the temporary files go to setup\tmp (Get-L2TempDir of step 19), not the Windows TEMP - a TEMP in the short
#   8.3 form stopped step 3 on a tester's PC. A server without utf8mb4 (MySQL older than 5.5.3, TooOld by step 19; by hand - the same
#   version check) stops the step in step 2, before the root password is asked; a client that answers "Character set 'utf8mb4' is not
#   a compiled character set" stops it at once in step 3 - no more attempts, the password is not the cause. Review (owner's quiz
#   04.12): every server found too old - no number question, the advice at once; a too old one picked by number - the stop names the
#   usable one (run again, Enter); files older than 1 hour in setup\tmp (a window closed in the middle) are removed in step 3; every
#   cmdlet on a temporary file takes -LiteralPath (a project path may have [ ]).
# - 05.12 (owner's quiz): the temporary files of a run go to a folder of its own, setup\tmp\02_<PID>_<start> (a run waiting for the
#   REIMPORT answer longer than an hour lost its l2tables.sql to the clearing of another run); step 3 removes the folders of runs that ended (and the files older
#   than 1 hour right in setup\tmp), the finally removes this run's folder. A client of the picked server that answers without
#   utf8mb4 - when another usable server is in the list, the stop names its number (Enter would take the same server again); with
#   -MariaDbDir the list is read at the stop and the other one is named with 02_database.bat -MariaDbDir "<folder>".
# - 24.12 (owner's quiz "Launcher, local database"; step 32): a folder with the mark database\local_db.json uses the local database of
#   the folder (setup\32_local_db_lib.ps1). Step 2: a mark not ready - a refusal (creating - step 32 is not finished; one that cannot be
#   read - its reason), -MariaDbDir - a refusal (the key is for a database of the system), a Login / Game server of this folder that runs
#   or may run - a refusal; the client is tools\mariadb\bin\mariadb.exe, the port that of database\my.ini, the list of step 19 is not
#   read. Step 3 asks no password: the local database is stopped (the login of Database.ini) when it runs, New-L2LocalDbRoot gives a new
#   root password (only in memory; into the temporary file of the run as before). The client goes to --host=127.0.0.1 (the database
#   listens only there). Step 5 also grants SHUTDOWN to l2bot (the keeper and 32_local_db_stop.bat stop the database as l2bot). At the
#   end (success or failure) the database this run started is stopped again (the login of Database.ini) - start_server.bat starts it
#   with the server (its block runs setup\32_local_db_run.ps1 -Start). No mark - not a line of the path of the system database changes.
# - 24.12 (the review of P1b, owner's quiz): the mark is read and its refusals are made before step 1 (nothing is unpacked into server\
#   yet - "Nothing was changed" is true; none of them reads server\). The local branch holds the lock of the local database
#   (setup\logs\32_local_db.lock, Open-L2LocalDbLock of the library) from then to the end of the finally - after the database is stopped
#   again: start_server.bat (-Start), the keeper and the other steps never stop or take its database with --skip-grant-tables in the
#   middle of the run. A held lock - a refusal that names its holder, nothing changed. The finally removes the temporary files (the
#   root login among them) before it stops the database (that may take minutes), the folder of the run after.
param([string]$MariaDbDir = '', [switch]$Reimport)
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Tools   = Join-Path $Root 'tools'
$Server  = Join-Path $Root 'server'
$Build   = Join-Path $Root 'L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip'
$LogFile = Join-Path $PSScriptRoot 'logs\02_database.log'
$DbName  = 'l2jmobiusinterlude'
$DbUser  = 'l2bot'
$Mysql   = $null   # the client (mariadb.exe / mysql.exe) of the chosen server - step 2
$DbPort  = 3306    # the port of the chosen server - step 2, checked against the server itself in step 3
$dbList  = @()     # step 2: the servers of the list (empty when the folder is given by hand)
$dbPick  = $null   # step 2: the picked one of them
$TmpDir  = $null   # step 3: the folder of this run in setup\tmp - removed by the finally
$SchemaMark = Join-Path $Server 'setup_state\db_schema_incomplete.txt'   # 03.12: written when the import starts, removed after a complete one - step 7
$LocalDb = $null   # 24.12 (step 32): the local database of this folder (Get-L2LocalDbState) - $null: no mark, the database of the system
$LocalUp = $false  # 24.12: this run started the local database (step 3) - the finally stops it again
$LocalLock = $null # 24.12 (the review of P1b): the lock of the local database (its stream) - held to the end of the finally
. (Join-Path $PSScriptRoot '19_find_mariadb.ps1')
. (Join-Path $PSScriptRoot '32_local_db_lib.ps1')
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
Set-Content -Path $LogFile -Value "02_database $(Get-Date)" -Encoding UTF8

function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
# 24.12: the messages of the library of step 32 go to the log of this step.
$L2LocalDbNote = { param($noteLine) Log $noteLine }
# 24.12 (step 32): the local database of this folder for step 2 - @{ Refusal; Client; Port }: a mark not ready, -MariaDbDir, no client
# or no port - Refusal says why (the step stops, nothing changed); otherwise the client tools\mariadb\bin\mariadb.exe and the port of
# database\my.ini. The same function is in setup\05_admin.ps1.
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
function New-Cnf($user, $pass) {
  $esc = $pass.Replace('\','\\').Replace('"','\"')
  $f = Join-Path $TmpDir ("l2cnf_" + [guid]::NewGuid().ToString('N') + '.cnf')
  [IO.File]::WriteAllText($f, "[client]`r`nuser=$user`r`npassword=`"$esc`"`r`n", $Utf8NoBom)
  return $f
}
# Runs mysql with a credentials file; SQL comes from a file. Returns combined output, sets $script:rc.
function Invoke-Sql($cnf, $sqlFile, $db = '') {
  # 24.12 (step 32): the local database listens only on 127.0.0.1 - its client is sent there; the database of the system as before.
  if ($LocalDb) {
    $out = cmd /c "`"$Mysql`" --defaults-extra-file=`"$cnf`" --protocol=TCP --host=127.0.0.1 --port=$DbPort --default-character-set=utf8mb4 $db < `"$sqlFile`" 2>&1"
  } else {
    $out = cmd /c "`"$Mysql`" --defaults-extra-file=`"$cnf`" --protocol=TCP --port=$DbPort --default-character-set=utf8mb4 $db < `"$sqlFile`" 2>&1"
  }
  $script:rc = $LASTEXITCODE
  return $out
}
# 03.12 (K4): the java.exe processes of the Login / Game server among the given ones (objects with CommandLine, as step 09 checks).
function Select-L2ServerProcess {
  param($processes)
  return @($processes | Where-Object { $_ -and ("$($_.CommandLine)" -match 'GameServer\.jar|LoginServer\.jar') })
}
# 03.12 (K3): the state of the database by the answer to SELECT COUNT(*) FROM information_schema.tables: empty (read, 0), installed
# (read, > 0) or unknown (exit code not 0, no output, the last line not a number). No database at all is 0 - empty.
function Get-L2TableState {
  param($output, $exitCode)
  $rows = @($output | ForEach-Object { "$_".Trim() } | Where-Object { $_ })
  $last = if ($rows.Count -gt 0) { $rows[$rows.Count - 1] } else { '' }
  if (($null -ne $exitCode) -and ($exitCode -eq 0) -and ($last -match '^\d{1,9}$')) {
    $num = [int]$last
    return @{ State = $(if ($num -gt 0) { 'installed' } else { 'empty' }); Count = $num; Error = '' }
  }
  $why = if (($null -eq $exitCode) -or ($exitCode -ne 0)) { "exit code $exitCode" + $(if ($rows.Count -gt 0) { ': ' + $rows[0] } else { ', no output' }) }
         elseif ($rows.Count -eq 0) { 'no output' } else { "not a number: $last" }
  if ($why.Length -gt 200) { $why = $why.Substring(0, 200) }
  return @{ State = 'unknown'; Count = $null; Error = $why }
}
# 03.12 (-Reimport): one SELECT COUNT(*). A missing table (error 1146, "doesn't exist") is 0 - after a partly imported schema
# -Reimport is the cure and must stay possible; any other error - not read (Ok = $false).
function Read-L2Count {
  param($output, $exitCode)
  $rows = @($output | ForEach-Object { "$_".Trim() } | Where-Object { $_ })
  $last = if ($rows.Count -gt 0) { $rows[$rows.Count - 1] } else { '' }
  if (($null -ne $exitCode) -and ($exitCode -eq 0) -and ($last -match '^\d{1,9}$')) { return @{ Ok = $true; Count = [int]$last; Error = '' } }
  $text = $rows -join ' '
  if (($null -ne $exitCode) -and ($exitCode -ne 0) -and ($text -match "\b1146\b|doesn't exist")) { return @{ Ok = $true; Count = 0; Error = '' } }
  $why = if ($rows.Count -gt 0) { $rows[0] } else { 'no output' }
  if ($why.Length -gt 200) { $why = $why.Substring(0, 200) }
  return @{ Ok = $false; Count = $null; Error = "exit code ${exitCode}: $why" }
}
# 03.12 (-Reimport on an installed database): go / ask / refuse. Any number not read ($null) - refuse; no characters (players 0, bots 0)
# - go without a question; else ask ($typed = $null - not asked yet) and go only for the exact word REIMPORT after Trim.
function Get-L2ReimportDecision {
  param($players, $bots, $accounts, $typed)
  if (($null -eq $players) -or ($null -eq $bots) -or ($null -eq $accounts)) { return 'refuse' }
  if (($players -eq 0) -and ($bots -eq 0)) { return 'go' }
  if ($null -eq $typed) { return 'ask' }
  if ("$typed".Trim() -ceq 'REIMPORT') { return 'go' }
  return 'refuse'
}
# 03.12 (-Reimport): the tables the schema files drop (a line DROP TABLE [IF EXISTS] name in sql\login\*.sql and sql\game\*.sql).
function Get-L2DroppedTables {
  param($sqlDir)
  $found = @()
  foreach ($sqlPart in 'login', 'game') {
    foreach ($sqlEntry in @(Get-ChildItem -LiteralPath (Join-Path $sqlDir $sqlPart) -Filter *.sql -File -ErrorAction SilentlyContinue | Sort-Object Name)) {
      foreach ($dropHit in [regex]::Matches([IO.File]::ReadAllText($sqlEntry.FullName), '(?im)^[ \t]*DROP[ \t]+TABLE[ \t]+(?:IF[ \t]+EXISTS[ \t]+)?`?([A-Za-z0-9_]+)`?')) {
        if ($found -notcontains $dropHit.Groups[1].Value) { $found += $dropHit.Groups[1].Value }
      }
    }
  }
  return $found
}
# 03.12 (K5): the names of the failed SQL files for the error line - at most 10, then "and N more".
function Format-L2FailList {
  param($names)
  $nameList = @($names)
  if ($nameList.Count -le 10) { return ($nameList -join ', ') }
  return (($nameList[0..9] -join ', ') + " and $($nameList.Count - 10) more")
}
# 03.12 (review): a Database.ini the step rewrites - '' when it can be rewritten, else what is wrong, with the file name and the missing
# line only (never its content): missing, read-only, cannot be read, cannot be opened for writing, no line Login = / Password = / URL =
# (case as step 6 replaces them).
function Test-L2DbIni {
  param($iniPath)
  if (-not (Test-Path -LiteralPath $iniPath -PathType Leaf)) { return "$iniPath is missing" }
  try {
    if ((Get-Item -LiteralPath $iniPath -ErrorAction Stop).IsReadOnly) { return "$iniPath is read-only" }
    # Read even while another program has it open for writing - that case is told by the write check below.
    $iniRead = [IO.File]::Open($iniPath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try { $iniText = (New-Object IO.StreamReader($iniRead)).ReadToEnd() } finally { $iniRead.Dispose() }
  } catch {
    $iniError = $_.Exception
    while ($iniError.InnerException) { $iniError = $iniError.InnerException }
    return "$iniPath cannot be read ($($iniError.GetType().Name))"
  }
  # Writable for real (NTFS rights, another program holding it for writing): opened for writing, nothing written, closed again.
  $iniStream = $null
  try { $iniStream = [IO.File]::Open($iniPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read) }
  catch {
    $iniError = $_.Exception
    while ($iniError.InnerException) { $iniError = $iniError.InnerException }
    return "$iniPath cannot be written ($($iniError.GetType().Name))"
  } finally {
    if ($iniStream) { $iniStream.Dispose() }
  }
  $missing = @()
  foreach ($iniKey in 'Login', 'Password', 'URL') { if ($iniText -cnotmatch "(?m)^$iniKey\s*=") { $missing += "'$iniKey ='" } }
  if ($missing.Count -gt 0) { return "$iniPath has no line " + ($missing -join ', ') }
  return ''
}
# 03.12 (owner's quiz): the mark "the schema is not imported completely" - date, number of failed files, reason (no secrets).
# $true when written; $false and a WARNING line when not (no exception) - the caller decides: the mark at the start of the import
# must be there (else throw), a failure path that only rewrites it goes on to its own throw.
function Save-L2SchemaMark {
  param($markFile, $failedCount, $reason)
  try {
    $markDir = Split-Path -Parent $markFile
    if (-not (Test-Path -LiteralPath $markDir)) { New-Item -ItemType Directory -Force -Path $markDir -ErrorAction Stop | Out-Null }
    $markText = "db_schema_incomplete`r`ndate`t$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')`r`nfailed_files`t$failedCount`r`nreason`t$reason`r`n"
    [IO.File]::WriteAllText($markFile, $markText, (New-Object System.Text.UTF8Encoding($false)))
    Log "Mark left: $markFile ($reason) - until a complete import the next run of this step imports the schema anew (with the same confirmation as -Reimport)."
    return $true
  } catch {
    Log "WARNING: the mark $markFile could not be written ($($_.Exception.Message)) - after fixing the cause run 02_database.bat -Reimport."
    return $false
  }
}
$tmpFiles = @()

try {
  # 03.12 (K4): the server must be stopped - checked before anything is asked or changed (each run changes the l2bot password and
  # both Database.ini; a running server keeps the old one and cannot open new connections). The check of step 09.
  # 03.12 (review): a process list that cannot be read is a refusal too (not read - refuse, as K3).
  try { $javaList = Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction Stop }
  catch { throw "Could not read the list of processes to see whether the server runs ($($_.Exception.Message)) - nothing was changed. Run this step again." }
  $running = @(Select-L2ServerProcess $javaList)
  if ($running.Count -gt 0) { throw "Server is running (java pid $($running.ProcessId -join ', ')). Close the Login and Game server windows and run again - this step changes the database password of the server." }

  # 24.12 (step 32; the review of P1b): the mark of the local database of this folder and its refusals - before step 1, so that nothing
  # is unpacked yet ("Nothing was changed" is true); the mark, the client and the port lie in database\ and tools\mariadb, not in server\.
  # The lock of the local database is taken here, before the database is stopped or started, and freed at the end of the finally.
  $LocalDb = Get-L2LocalDbState $Root
  if ($LocalDb) {
    $localPick = Get-L2LocalPick $LocalDb $MariaDbDir $Root '02_database.bat'
    if ($localPick.Refusal) { throw $localPick.Refusal }
    $localLockTry = Open-L2LocalDbLock (Get-L2LocalDbLockPath $Root) "step 02 PID $PID"
    if (-not $localLockTry.Lock) { throw "$($localLockTry.Why), then run this step again. Nothing was changed." }
    $LocalLock = $localLockTry.Lock
    # The rule of the library: a server of this folder that runs or may run (a java whose path cannot be read) - a refusal.
    try { $localBusy = Get-L2LocalDbServerRefusal $Root }
    catch { throw "$($_.Exception.Message) - nothing was changed. Run this step again." }
    if ($localBusy) { throw "$localBusy - nothing was changed. Close the Login and Game server windows and run again." }
  }

  # ---------- 1. Unpack server ----------
  Log "`n== 1. Unpack server =="
  # 28.12 (ADR-2011): the build zip is asked for only when it is unpacked - a new world on a finished server goes without L2J_Mobius\build.
  if (Test-Path (Join-Path $Server 'game')) {
    Log "server\ already exists - not overwriting (configs are kept)."
  } else {
    if (-not (Test-Path $Build)) { throw "Build zip not found: $Build (run 01_setup.bat first)" }
    Expand-Archive -Path $Build -DestinationPath $Server -Force -ErrorAction Stop
    Log "Unpacked to $Server"
  }
  Log ("server\ contains: " + ((Get-ChildItem $Server -Directory | Select-Object -ExpandProperty Name) -join ', '))
  # 03.12 (review): step 6 rewrites both Database.ini after the password changed - each must be writable and have the lines it
  # replaces, checked now, before anything is asked or changed (the error names the file and the line, never the content).
  foreach ($ini in (Join-Path $Server 'login\config\Database.ini'), (Join-Path $Server 'game\config\Database.ini')) {
    $iniProblem = Test-L2DbIni $ini
    if ($iniProblem) { throw "$iniProblem - nothing was changed. Fix the file (or take it from the build zip $Build) and run this step again." }
  }

  # ---------- 2. Which MariaDB ----------
  Log "`n== 2. MariaDB =="
  # 24.12 (step 32): the mark of the local database of this folder decides (read and checked before step 1); no mark - the database of
  # the system as before.
  if ($LocalDb) {
    $Mysql = $localPick.Client
    $DbPort = $localPick.Port
    Log "Local database of this folder: MariaDB $($LocalDb.Version), port $DbPort"
  }
  elseif ($MariaDbDir) {
    $Mysql = @('mariadb.exe', 'mysql.exe') | ForEach-Object { Join-Path (Join-Path $MariaDbDir 'bin') $_ } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $Mysql) { throw "No bin\mariadb.exe or bin\mysql.exe in $MariaDbDir" }
    # 04.12: the version check of step 19 for a folder given by hand - a server without utf8mb4 stops here, before the password.
    $handVersion = Get-L2DbInstallVersion (Get-Item -LiteralPath $Mysql).VersionInfo.ProductVersion $Mysql $MariaDbDir
    if (Test-L2DbTooOld $handVersion) { throw (Get-L2TooOldText "The server in $MariaDbDir (version $handVersion)") }
    $DbPort = Get-L2DbPort (Join-Path $MariaDbDir 'data\my.ini')
    Log "Given by hand: $MariaDbDir (version $(if ($handVersion) { $handVersion } else { 'unknown' }), port $DbPort by its my.ini)"
  } else {
    $dbList = @(Get-L2MariaDb | Where-Object { $_.Client })
    if ($dbList.Count -eq 0) { throw "No MariaDB found on this PC. Install MariaDB 12 with step 29 (the button 'Install MariaDB' of the wizard, or setup\29_mariadb.bat), or give the folder: 02_database.bat -MariaDbDir `"C:\path\to\MariaDB`"" }
    $n = 0
    foreach ($db in $dbList) {
      $n++
      Log ("  [$n] $($db.Product) $($db.Version) - $($db.Dir); service " + $(if ($db.Service) { "$($db.Service) ($($db.State))" } else { '-' }) + "; port $($db.Port) (" + $(if ($db.Answers) { 'answers' } else { 'does not answer' }) + ')' + $(if ($db.Recommended) { '   <- recommended' } elseif ($db.TooOld) { '   <- too old, no utf8mb4: cannot be used' } else { '' }))
    }
    # 04.12 (owner's quiz): every server found is too old (no utf8mb4) - no number question, the advice at once.
    $goodDb = Get-L2DbUsable $dbList
    if (-not $goodDb) { throw (Get-L2TooOldText ("Every database server found (" + (($dbList | ForEach-Object { "$($_.Product) $($_.Version)" }) -join ', ') + ")") $null) }
    $dbPick = $goodDb
    if ($dbList.Count -gt 1) {
      $answer = Read-Host "Several database servers found. Number of the one to use (Enter = the recommended one)"
      if ("$answer" -match '^\s*(\d+)\s*$') {
        $pickNo = [int]$Matches[1]
        if (($pickNo -ge 1) -and ($pickNo -le $dbList.Count)) { $dbPick = $dbList[$pickNo - 1] }
      }
    }
    # 04.12 (owner's quiz): a server without utf8mb4 - the only one or picked by number - stops here, before the root password.
    if ($dbPick.TooOld) { throw (Get-L2TooOldText "The picked $($dbPick.Product) $($dbPick.Version) ($($dbPick.Dir))" $goodDb) }
    if (-not $dbPick.Answers) { throw "$($dbPick.Product) $($dbPick.Version): port $($dbPick.Port) does not answer - start its service ($($dbPick.Service)) and run again." }
    $Mysql = $dbPick.Client
    $DbPort = $dbPick.Port
    Log "Using $($dbPick.Product) $($dbPick.Version): $Mysql, port $DbPort"
  }

  # ---------- 3. Root password (typed by the user) ----------
  Log "`n== 3. MariaDB root login =="
  # 03.12 (review, CLAUDE.md 4a.2): the file with the root password lives on disk no longer than needed - a failed attempt removes
  # its file before the next question; the file of the good attempt is removed before the REIMPORT question (made again from
  # $rootSec after 'go') and right after the SQL of step 5, its last use. Steps 6 and 7 run without it.
  # 04.12: the temporary files of the step (the password files too) in setup\tmp - removed by the finally below as before.
  # 05.12 (owner's quiz): in a folder of this run; what runs that ended left there goes first (never a run that may go on).
  $TmpDir = Get-L2TempDir '02' $PSScriptRoot
  $leftOver = Clear-L2TempDir $TmpDir 60
  Log "Temporary folder ${TmpDir}: removed $($leftOver.Folders) folder(s) of runs that ended and $($leftOver.Files) file(s) older than 60 min."
  foreach ($stuckPath in $leftOver.Failed) { Log "WARNING: $stuckPath (left by a run that ended) could not be removed - delete it by hand." }
  $rootCnf = $null
  $rootSec = $null
  # 24.12 (step 32): the local database - no question. Its root password of step 32 is forgotten: the database is stopped (it runs -
  # the login of Database.ini; the servers were checked before step 1) and New-L2LocalDbRoot gives a new one (only in memory), started.
  # This run holds the lock of the local database (taken before step 1) - nobody else stops or starts it meanwhile.
  if ($LocalDb) {
    $ownNow = @(Find-L2LocalDbProcess $Root)
    if ($ownNow.Count -gt 0) {
      Log "The local database runs (PID $(($ownNow | ForEach-Object { $_.ProcessId }) -join ', ')) - it is stopped first: a new root password needs it stopped."
      $dbLogin = Get-L2LocalDbLogin $Root
      $stopText = if ($dbLogin) { Stop-L2LocalDb $Root -User $dbLogin.User -Password $dbLogin.Password } else { Stop-L2LocalDb $Root }
      $dbLogin = $null
      Log "  $stopText"
    }
    $LocalUp = $true
    $plain = New-L2LocalDbRoot $Root
    $rootSec = New-Object Security.SecureString
    foreach ($secretChar in $plain.ToCharArray()) { $rootSec.AppendChar($secretChar) }
    $rootSec.MakeReadOnly()
    $rootCnf = New-Cnf 'root' $plain; $tmpFiles += $rootCnf
    $plain = $null
    $probe = Join-Path $TmpDir 'l2probe.sql'; 'SELECT VERSION();' | Set-Content -LiteralPath $probe -Encoding ASCII; $tmpFiles += $probe
    $out = Invoke-Sql $rootCnf $probe
    if ($rc -ne 0) { throw "The new root password of the local database does not log in: $($out -join ' ')" }
    Log "Root login OK (the local database, the new root password is not shown). Server version: $($out | Select-Object -Last 1)"
  }
  for ($i = 1; $i -le 3 -and -not $rootCnf; $i++) {
    $sec = Read-Host "Enter MariaDB ROOT password (attempt $i of 3; input is hidden)" -AsSecureString
    $plain = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec))
    $cnf = New-Cnf 'root' $plain; $tmpFiles += $cnf
    $plain = $null
    $probe = Join-Path $TmpDir 'l2probe.sql'; 'SELECT VERSION();' | Set-Content -LiteralPath $probe -Encoding ASCII; $tmpFiles += $probe
    $out = Invoke-Sql $cnf $probe
    if ($rc -eq 0) { $rootCnf = $cnf; $rootSec = $sec; Log "Root login OK. Server version: $($out | Select-Object -Last 1)" }
    # 04.12 (owner's quiz): a client without utf8mb4 - no next attempt, the password is not the cause; its file goes first.
    # 05.12 (owner's quiz): another usable server of the list is named by its number - Enter would pick the same one again; a folder
    # given by hand - the list is read now and the other one is named with 02_database.bat -MariaDbDir (as step 05 does).
    elseif (Test-L2NoUtf8mb4 $out) {
      Remove-Item -LiteralPath $cnf -Force -ErrorAction Stop
      $otherHow = ''
      if ($MariaDbDir) { $dbList = @(Get-L2MariaDb | Where-Object { $_.Client }); $dbPick = [pscustomobject]@{ Dir = $MariaDbDir }; $otherHow = '02_database.bat' }
      $otherDb = Get-L2DbAlternative $dbList $dbPick
      throw (Get-L2TooOldText "The database client $Mysql" $otherDb.Db $otherDb.Number $otherHow)
    }
    else { Remove-Item -LiteralPath $cnf -Force -ErrorAction Stop; Log "Root login failed: $($out -join ' ')" }
  }
  if (-not $rootCnf) { throw "Could not log in as root after 3 attempts." }
  # 30.11: the port by the server's own word (my.ini may be silent about it) - it goes into the URL of Database.ini in step 6.
  $portSql = Join-Path $TmpDir 'l2port.sql'; 'SELECT @@port;' | Set-Content -LiteralPath $portSql -Encoding ASCII; $tmpFiles += $portSql
  $seenPort = Invoke-Sql $rootCnf $portSql | Select-Object -Last 1
  if ("$seenPort" -match '^\s*(\d+)\s*$') {
    if ([int]$Matches[1] -ne $DbPort) { Log "The server says its port is $($Matches[1]) (expected $DbPort) - using $($Matches[1])." }
    $DbPort = [int]$Matches[1]
  }
  Log "Database port: $DbPort"

  # ---------- 4. State of the database (read as root, nothing changed yet) ----------
  # 03.12 (K3): empty / installed / unknown - unknown stops here, before the password or a single schema command.
  Log "`n== 4. State of database '$DbName' =="
  $sqlRoot = Join-Path $Server 'db_installer\sql'
  $tables = Join-Path $TmpDir 'l2tables.sql'; "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DbName';" | Set-Content -LiteralPath $tables -Encoding ASCII; $tmpFiles += $tables
  $stateOut = Invoke-Sql $rootCnf $tables
  $dbState = Get-L2TableState $stateOut $rc
  if ($dbState.State -eq 'unknown') { throw "Could not read the number of tables of $DbName ($($dbState.Error)) - nothing was changed. Run this step again; if it repeats, check the database server." }
  Log "Tables in ${DbName}: $($dbState.Count) ($($dbState.State))"
  # 03.12 (owner's quiz): the mark of an import that did not complete - this run imports anew as with -Reimport, same confirmation.
  $schemaMarked = Test-Path -LiteralPath $SchemaMark
  if ($schemaMarked) { Log "Found the mark $SchemaMark - the last import of the schema did not complete; this run imports it anew, as with -Reimport. If the database is complete (restored from a copy, for example), delete the mark by hand: $SchemaMark" }
  $wantReimport = $Reimport -or $schemaMarked
  # Who asked for the re-import - named in the lines and refusals below (a run by the mark has no -Reimport key); a refusal by the
  # mark also says how to leave it without a re-import.
  $reimportSource = if ($Reimport) { '-Reimport' } else { 'Re-import by the mark of an incomplete import' }
  $markHint = if ($Reimport) { '' } else { " If the database is complete (restored from a copy, for example), delete the mark by hand: $SchemaMark" }
  if (($dbState.State -eq 'installed') -and $wantReimport) {
    # 03.12 (-Reimport): the numbers first; characters there - only the typed word REIMPORT goes on.
    $countSql = [ordered]@{
      total    = "SELECT COUNT(*) FROM $DbName.characters;"
      bots     = "SELECT COUNT(*) FROM $DbName.characters WHERE account_name LIKE 'aibot\_%';"
      accounts = "SELECT COUNT(*) FROM $DbName.accounts;"
    }
    $dbCounts = @{}
    $countErrors = @()
    foreach ($countKey in @($countSql.Keys)) {
      $countFile = Join-Path $TmpDir ("l2count_" + [guid]::NewGuid().ToString('N') + '.sql'); $tmpFiles += $countFile
      $countSql[$countKey] | Set-Content -LiteralPath $countFile -Encoding ASCII
      $countOut = Invoke-Sql $rootCnf $countFile
      $countRead = Read-L2Count $countOut $rc
      $dbCounts[$countKey] = $countRead.Count
      if (-not $countRead.Ok) { $countErrors += "${countKey}: $($countRead.Error)" }
    }
    $players = $null
    if (($null -ne $dbCounts['total']) -and ($null -ne $dbCounts['bots'])) { $players = [math]::Max(0, $dbCounts['total'] - $dbCounts['bots']) }
    $decision = Get-L2ReimportDecision $players $dbCounts['bots'] $dbCounts['accounts'] $null
    if ($decision -eq 'refuse') { throw "$reimportSource refused - nothing was changed: the number of characters / accounts could not be read ($($countErrors -join '; ')).$markHint" }
    if ($decision -eq 'ask') {
      $dropped = @(Get-L2DroppedTables $sqlRoot)
      Log "$reimportSource on a database with characters: characters of players $players, characters of bots $($dbCounts['bots']), accounts $($dbCounts['accounts'])."
      Log ("The schema files drop these tables and create them empty: " + $(if ($dropped.Count -gt 0) { $dropped -join ', ' } else { '(none found in ' + $sqlRoot + ')' }))
      # 4a.2: no root password on disk while the step waits for an answer.
      Remove-Item -LiteralPath $rootCnf -Force -ErrorAction Stop
      $typed = Read-Host "Type REIMPORT to import the schema anew (anything else cancels, nothing is changed)"
      $decision = Get-L2ReimportDecision $players $dbCounts['bots'] $dbCounts['accounts'] "$typed"
      if ($decision -ne 'go') { throw "$reimportSource refused - nothing was changed (the word REIMPORT was not typed).$markHint" }
      Log "REIMPORT typed - the schema is imported anew."
      $plain = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($rootSec))
      $rootCnf = New-Cnf 'root' $plain; $tmpFiles += $rootCnf
      $plain = $null
    } else {
      Log "${reimportSource}: no characters in the database (accounts $($dbCounts['accounts'])) - the schema is imported anew without a question."
    }
  }
  # Import only on a database read as empty, or installed with -Reimport (or the mark) confirmed above. Unknown never gets here.
  $importSchema = ($dbState.State -eq 'empty') -or (($dbState.State -eq 'installed') -and $wantReimport)
  # 03.12 (review, K5): the schema is two parts, login and game - a part without SQL files is an incomplete schema even when no file
  # fails (no accounts, no gameservers). The lists are taken now, before the password changes; step 7 imports exactly them.
  $schemaFiles = @{}
  if ($importSchema) {
    foreach ($part in 'login', 'game') {
      $schemaFiles[$part] = @(Get-ChildItem -LiteralPath (Join-Path $sqlRoot $part) -Filter *.sql -File -ErrorAction SilentlyContinue | Sort-Object Name)
      if ($schemaFiles[$part].Count -eq 0) { throw "No SQL files of the schema in $sqlRoot\$part (the folder is empty or missing) - nothing was changed. Put db_installer of the build zip $Build into server\, then run this step again." }
    }
  }

  # ---------- 5. Database + dedicated user ----------
  Log "`n== 5. Create database '$DbName' and user '$DbUser' =="
  $chars = [char[]]'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
  $bytes = New-Object byte[] 24
  [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
  $botPass = -join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] })
  $setup = Join-Path $TmpDir ("l2setup_" + [guid]::NewGuid().ToString('N') + '.sql'); $tmpFiles += $setup
  $setupSql = @"
CREATE DATABASE IF NOT EXISTS $DbName CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS '$DbUser'@'localhost' IDENTIFIED BY '$botPass';
CREATE USER IF NOT EXISTS '$DbUser'@'127.0.0.1' IDENTIFIED BY '$botPass';
ALTER USER '$DbUser'@'localhost' IDENTIFIED BY '$botPass';
ALTER USER '$DbUser'@'127.0.0.1' IDENTIFIED BY '$botPass';
GRANT ALL PRIVILEGES ON $DbName.* TO '$DbUser'@'localhost';
GRANT ALL PRIVILEGES ON $DbName.* TO '$DbUser'@'127.0.0.1';
FLUSH PRIVILEGES;
"@
  # 24.12 (step 32): the local database - l2bot may also stop it (the keeper of setup\32_local_db_run.ps1 and 32_local_db_stop.bat);
  # the SQL for the database of the system stays as it was.
  if ($LocalDb) { $setupSql += "`nGRANT SHUTDOWN ON *.* TO '$DbUser'@'localhost';`nGRANT SHUTDOWN ON *.* TO '$DbUser'@'127.0.0.1';`nFLUSH PRIVILEGES;" }
  $setupSql | Set-Content -LiteralPath $setup -Encoding ASCII
  $setupSql = $null
  $out = Invoke-Sql $rootCnf $setup
  $setupRc = $rc
  Remove-Item -LiteralPath $setup -Force -ErrorAction SilentlyContinue
  # 03.12 (review, 4a.2): the last use of the root password - its file goes now, on success and on failure alike.
  Remove-Item -LiteralPath $rootCnf -Force -ErrorAction Stop
  if ($setupRc -ne 0) { throw "Creating DB/user failed: $($out -join ' ')" }
  Log "Database and user ready (privileges limited to $DbName only)."

  # ---------- 6. Point server configs at l2bot ----------
  # 03.12 (K5): right after the password change, before the import - a failed import never leaves the server with the old password.
  Log "`n== 6. Update Database.ini (login + game) =="
  foreach ($ini in (Join-Path $Server 'login\config\Database.ini'), (Join-Path $Server 'game\config\Database.ini')) {
    $t = [IO.File]::ReadAllText($ini)
    $t = [regex]::Replace($t, '(?m)^Login\s*=.*$', "Login = $DbUser")
    $t = [regex]::Replace($t, '(?m)^Password\s*=.*$', "Password = $botPass")
    # 30.11: the port of the chosen server into the URL (jdbc:mysql://host[:port]/...) - without it the servers go to 3306.
    $urlLine = [regex]'(?m)^(URL\s*=\s*jdbc:(?:mysql|mariadb)://)([^/:\s]+)(?::(\d+))?(/)'
    if ($urlLine.IsMatch($t)) {
      $t = $urlLine.Replace($t, [System.Text.RegularExpressions.MatchEvaluator]{ param($hit) $hit.Groups[1].Value + $hit.Groups[2].Value + ':' + $DbPort + $hit.Groups[4].Value }, 1)
    } else { Log "WARNING: no URL line in $ini - the database port $DbPort was not written; the server will try 3306 (setup\18_db_port.bat)." }
    [IO.File]::WriteAllText($ini, $t, $Utf8NoBom)
    Log "Updated $ini (password not shown; database port $DbPort)"
  }
  $botCnf = New-Cnf $DbUser $botPass; $tmpFiles += $botCnf
  $botPass = $null

  # ---------- 7. Import schema as l2bot ----------
  Log "`n== 7. Import SQL schema =="
  if ($importSchema) {
    # 03.12 (owner's quiz): the mark goes down as soon as the import starts and comes off only after a complete import - a window
    # closed or a PC switched off in the middle of the import leaves it too, and the next run imports anew. No mark - no import:
    # the password and both Database.ini agree already, the schema is not touched yet.
    if (-not (Save-L2SchemaMark $SchemaMark 0 'import started')) { throw "Could not write the mark $SchemaMark - the schema was not imported, nothing dropped; fix the cause (server\setup_state) and run this step again" }
    $ok = 0; $fail = 0; $failNames = @()
    # The lists of step 4 - both parts have files (checked there, before the password changed).
    foreach ($part in 'login','game') {
      foreach ($f in $schemaFiles[$part]) {
        $out = Invoke-Sql $botCnf $f.FullName $DbName
        if ($rc -eq 0) { $ok++ } else { $fail++; $failNames += "$part\$($f.Name)"; Log "FAILED $part\$($f.Name): $($out -join ' ')" }
      }
    }
    Log "Imported OK: $ok, failed: $fail"
    # 03.12 (K5): a partly imported schema is not a finished step. Each failure rewrites the mark with its reason; a rewrite that
    # fails is only a WARNING - the mark of the start is there already.
    if ($fail -gt 0) {
      $null = Save-L2SchemaMark $SchemaMark $fail "$fail of $($ok + $fail) SQL files failed"
      throw "$fail of $($ok + $fail) SQL files of the schema failed: $(Format-L2FailList $failNames). Fix the cause (the FAILED lines above), then run 02_database.bat -Reimport"
    }
    # 03.12 (review): the import is complete only when l2bot counts the tables and there are some.
    $afterOut = Invoke-Sql $botCnf $tables
    $afterState = Get-L2TableState $afterOut $rc
    if ($afterState.State -ne 'installed') {
      $null = Save-L2SchemaMark $SchemaMark 0 "tables after the import: $($afterState.State)"
      throw "After the import l2bot counts no tables in $DbName ($($afterState.State)$(if ($afterState.Error) { ': ' + $afterState.Error })) - run this step again"
    }
    Log "Tables in ${DbName}: $($afterState.Count)"
    if (Test-Path -LiteralPath $SchemaMark) {
      try { Remove-Item -LiteralPath $SchemaMark -Force -ErrorAction Stop }
      catch { throw "The schema is imported, but the mark $SchemaMark could not be removed ($($_.Exception.Message)) - delete it by hand, or the next run imports the schema again" }
      Log "Mark removed: $SchemaMark (the schema is imported completely)."
    }
  } else {
    Log "The database already has $($dbState.Count) tables - the schema is NOT imported again (accounts and characters are kept)."
    Log "To import it anew on purpose (accounts will be wiped): 02_database.bat -Reimport"
    Log ("Tables in ${DbName}: " + ((Invoke-Sql $botCnf $tables) | Select-Object -Last 1))
  }

  # ---------- 8. Launchers using the portable JDK 27 ----------
  Log "`n== 8. Write launchers =="
  $Jdk = (Get-ChildItem $Tools -Directory -Filter 'jdk-27*' | Select-Object -First 1).FullName
  if (-not $Jdk) { throw "JDK 27 not found in tools" }
  $RunDir = Join-Path $Root 'run'
  New-Item -ItemType Directory -Force -Path $RunDir | Out-Null
  foreach ($srv in @(@{n='login'; jar='LoginServer.jar'; title='L2 Login Server'}, @{n='game'; jar='GameServer.jar'; title='L2 Game Server'})) {
    $bat = @"
@echo off
title $($srv.title)
cd /d "%~dp0..\server\$($srv.n)"
set /p JAVA_OPTS=<java.cfg
:start
"$Jdk\bin\java.exe" %JAVA_OPTS% -jar ..\libs\$($srv.jar)
if %ERRORLEVEL%==2 goto start
echo.
echo Server stopped with exit code %ERRORLEVEL%. Logs: %CD%\log
pause
"@
    [IO.File]::WriteAllText((Join-Path $RunDir "$($srv.n).bat"), $bat.Replace("`n", "`r`n").Replace("`r`r", "`r"), [Text.Encoding]::ASCII)
  }
  # 30.11: the language models first, when they are installed (llm\start_llm.bat skips a model that already runs) - the launcher
  # written here before started only Login and Game, and a fresh install had silent bots until the models were started by hand.
  # 11.12 (ADR-0050): the launcher refuses a second start (ports 2106 / 7777 busy) - two game servers on one database froze the
  # world and corrupted item saves on 11.12. Keep this template equal to the project root's start_server.bat.
  # 24.12 (step 32): after the check of the ports and before the models / Login - the local database of the folder, when it has the
  # mark (the keeper starts it and stops it after the servers; a database that does not start stops the launcher with exit /b 1).
  $all = (@(
    '@echo off',
    'rem Starts: local LLM (if the chat model is not running yet - llm\start_llm.bat opens its own windows) -> Login server -> Game server.',
    'rem 11.12 (ADR-0050): refuse a second start - two game servers on one database freeze the world and corrupt item saves.',
    'set "L2_BUSY="',
    'netstat -ano | findstr /c:":2106 " | findstr /c:"LISTENING" >nul',
    'if not errorlevel 1 set "L2_BUSY=1"',
    'netstat -ano | findstr /c:":7777 " | findstr /c:"LISTENING" >nul',
    'if not errorlevel 1 set "L2_BUSY=1"',
    'if defined L2_BUSY (',
    '  echo.',
    '  echo SERVER IS ALREADY RUNNING - port 2106 or 7777 is busy - second start refused.',
    '  echo If the server is really stopped, wait a few seconds and run this file again.',
    '  echo.',
    '  pause',
    '  exit /b 1',
    ')',
    'rem 24.12 (step 32): the local database of this folder (database\local_db.json) - started before the models and the Login server.',
    'if exist "%~dp0database\local_db.json" (',
    '  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0setup\32_local_db_run.ps1" -Start',
    '  if errorlevel 1 (',
    '    echo.',
    '    echo LOCAL DATABASE DID NOT START - see setup\logs\32_local_db_run.log',
    '    echo.',
    '    pause',
    '    exit /b 1',
    '  )',
    ')',
    'netstat -ano | findstr /c:":8080 " | findstr /c:"LISTENING" >nul',
    'if errorlevel 1 (',
    '  if exist "%~dp0llm\start_llm.bat" start "L2 LLM launcher" "%~dp0llm\start_llm.bat"',
    ')',
    'start "" "%~dp0run\login.bat"',
    'timeout /t 5 >nul',
    'start "" "%~dp0run\game.bat"'
  ) -join "`r`n") + "`r`n"
  [IO.File]::WriteAllText((Join-Path $Root 'start_server.bat'), $all, [Text.Encoding]::ASCII)
  Log "Launchers: start_server.bat, run\login.bat, run\game.bat (JDK: $Jdk)"

  Log "`nSETUP 02 FINISHED"
} catch {
  Log "`nSETUP 02 FAILED: $($_.Exception.Message)"
  exit 1
} finally {
  # 24.12 (the review of P1b): the temporary files first - the file of the root login among them must not lie on disk while the local
  # database is stopped below (up to minutes).
  foreach ($f in $tmpFiles) { Remove-Item -LiteralPath $f -Force -ErrorAction SilentlyContinue }
  # 24.12 (step 32): the local database this run started is stopped again (success or failure) with the login of Database.ini (the new
  # l2bot after step 6) - start_server.bat starts it with the server. A stop that fails is a WARNING; the end of the step stays.
  if ($LocalUp) {
    try {
      $endLogin = Get-L2LocalDbLogin $Root
      $endText = if ($endLogin) { Stop-L2LocalDb $Root -User $endLogin.User -Password $endLogin.Password } else { Stop-L2LocalDb $Root }
      Log "The local database is stopped again: $endText (start_server.bat starts it with the server)."
    } catch { Log "WARNING: the local database could not be stopped ($($_.Exception.Message)) - start_server.bat takes it as it is, or stop it with setup\32_local_db_stop.bat." }
    $endLogin = $null
  }
  # 05.12 (owner's quiz): the folder of this run goes after its files; one that cannot go is named (the next run of 02 / 02a / 05 removes it).
  if ($TmpDir -and [IO.Directory]::Exists($TmpDir)) {
    try { [IO.Directory]::Delete($TmpDir, $true) } catch { Log "WARNING: the temporary folder $TmpDir could not be removed - the next run of step 02, 02a or 05 removes it, or delete it by hand." }
  }
  # 24.12 (the review of P1b): the lock of the local database is freed last - after the database is stopped again.
  if ($LocalLock) { $LocalLock.Dispose() }
}
