# Step 38 (29.12, owner's quiz; the launcher, step 19): the characters of living people in the database of the game server and their
# administrator rights, without questions. The step with a question is 05_admin.bat, it stays as it was.
#   -List          the characters, those who played last first (no argument at all is the same)
#   -Give <name>   accesslevel 100 ("Master" in server\game\config\AccessLevels.xml, as step 05)
#   -Take <name>   accesslevel 0
#  - After every success: setup\logs\38_admin_rights.json (UTF-8 without BOM, written to .tmp and renamed):
#      {"format":1,"at":<unix ms>,"characters":[{"name":"Kain","level":40,"admin":true,"online":false,"banned":false}]}
#    admin - accesslevel above 0, banned - below 0. A character of a bot (its account begins with aibot_, AiBot.ACCOUNT_PREFIX) is not
#    there; the names of the accounts never leave the database. A failure leaves the file as it was.
#  - The last line of the log is SETUP 38 FINISHED or SETUP 38 FAILED: <reason>; exit code 0 / 1. The reason begins with one of the texts
#    of $Why below - the launcher translates them, do not change them on one side only; details may follow after a colon.
#  - "In the game": online is not 0 (1 - playing, 2 - in the world without a client, Player#isOnlineInt): the server writes the level of a
#    character in the world over ours. In the database of this folder with no game server of this folder running the mark is left by a
#    crash - it is no refusal and online is false in the list.
#  - The database: as step 05 - the address and the login are read from the settings of the game server; the mark database\local_db.json -
#    the database of this folder, under its lock, started here when it does not run and then stopped again. The password goes only into
#    MYSQL_PWD of the client, the SQL into its standard input: nothing of it is on a command line, in a file or in the log.
#  - One run at a time: setup\logs\38_admin_rights.lock is held open for the whole run; a second run says FAILED on the screen only.
#    While step 09, 23, 32 or 35 works (their locks; steps 02 and 05 hold the one of the local database) - a refusal.
# Harness: tools\setup_test\AdminRightsStepTest.ps1. Log: setup\logs\38_admin_rights.log.
[CmdletBinding(PositionalBinding = $false)]
param([switch]$List, [string]$Give, [string]$Take, [Parameter(ValueFromRemainingArguments = $true)][string[]]$Unknown)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

$AdminLevel    = 100           # accesslevel of an administrator, as step 05
$BotAccount    = 'aibot_'      # AiBot.ACCOUNT_PREFIX
$QueryLimitSec = 30            # seconds, one run of the client
$Why = @{
  InGame    = 'the character is in the game'
  Nobody    = 'no such character'
  Banned    = 'the character is banned'
  BadName   = 'the name is not a character name'
  NoAnswer  = 'the database does not answer'
  NotSetUp  = 'the server is not set up'
  Runs      = 'step 38 already runs'
  BeingMade = 'the project is being set up'
}

$Root     = Split-Path -Parent $PSScriptRoot
$LogFile  = Join-Path $PSScriptRoot 'logs\38_admin_rights.log'
$LockFile = Join-Path $PSScriptRoot 'logs\38_admin_rights.lock'
$JsonFile = Join-Path $PSScriptRoot 'logs\38_admin_rights.json'
$IniFile  = Join-Path $Root 'server\game\config\Database.ini'
foreach ($libName in '36_download_lib.ps1', '32_local_db_lib.ps1', '19_find_mariadb.ps1') {
  if (-not [IO.File]::Exists((Join-Path $PSScriptRoot $libName))) {
    $noLib = "SETUP 38 FAILED: $($Why.NotSetUp): setup\$libName was not found - the setup folder is not whole, update the project. Nothing was changed.`r`n"
    Write-Host $noLib
    [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LogFile))
    [IO.File]::WriteAllText($LogFile, $noLib)
    exit 1
  }
}
# 36: the log, the lock, the renaming of a finished file; 32: the local database, the client; 19: the databases of Windows.
. (Join-Path $PSScriptRoot '36_download_lib.ps1')
. (Join-Path $PSScriptRoot '32_local_db_lib.ps1')
. (Join-Path $PSScriptRoot '19_find_mariadb.ps1')
$L2LocalDbNote = { param($noteLine) Log "  $noteLine" }

# The URL line of Database.ini: the same function is in setup\05_admin.ps1 (the harness compares them).
function Get-L2DbUrl {
  param([string]$Text)
  $found = [regex]::Match($Text, '(?m)^URL\s*=\s*jdbc:(?:mysql|mariadb)://([^/:\s]+)(?::(\d+))?/([A-Za-z0-9_]+)')
  if (-not $found.Success) { return $null }
  $portNumber = 3306
  if ($found.Groups[2].Success) { $portNumber = [int]$found.Groups[2].Value }
  return [pscustomobject]@{ Server = $found.Groups[1].Value; Port = $portNumber; Database = $found.Groups[3].Value }
}

# What the arguments ask for: @{ Kind = list | give | take; Name }.
function Read-Request {
  $asked = @(foreach ($kindName in 'List', 'Give', 'Take') { if ($AskedNames -contains $kindName) { $kindName.ToLowerInvariant() } })
  if (@($Unknown | Where-Object { $_ }).Count -gt 0) { throw "$($Why.BadName): not understood - $(Get-OneLine ($Unknown -join ' ')); use -List, -Give <name> or -Take <name>. Nothing was changed." }
  if ($asked.Count -gt 1) { throw "$($Why.BadName): give only one of -List, -Give <name>, -Take <name>. Nothing was changed." }
  if (($asked.Count -eq 0) -or ($asked[0] -eq 'list')) { return @{ Kind = 'list'; Name = '' } }
  $person = if ($asked[0] -eq 'give') { $Give } else { $Take }
  if ($person -notmatch '^[A-Za-z0-9]{1,35}\z') { throw "$($Why.BadName): letters and digits only, 1 to 35 of them. Nothing was changed." }
  return @{ Kind = $asked[0]; Name = $person }
}

# Another step works with the project now: a refusal. The lock of the local database is taken by the caller itself.
function Assert-NobodyWorks {
  foreach ($stepLock in '09_build_bots.lock', '23_update.lock', '35_world_reset.lock') {
    if ((Test-L2LocalDbLock (Join-Path $PSScriptRoot "logs\$stepLock")).Held) { throw "$($Why.BeingMade): step $($stepLock.Substring(0, 2)) runs now (setup\logs\$stepLock is held). Nothing was changed." }
  }
  if ([IO.File]::Exists((Join-Path $PSScriptRoot 'logs\35_world_reset_pending.txt'))) { throw "$($Why.BeingMade): a new world is not finished (setup\logs\35_world_reset_pending.txt). Nothing was changed." }
}

# Where the database is and who asks: @{ Client; Server; Port; Database; User; Secret; Local }. Nothing is started here.
function Get-DbTarget {
  if (-not [IO.File]::Exists($IniFile)) { throw "$($Why.NotSetUp): there is no server\game\config\Database.ini - step 02 makes it." }
  $login = Get-L2LocalDbLogin $Root
  $url = Get-L2DbUrl -Text ([IO.File]::ReadAllText($IniFile))
  if ((-not $url) -or (-not $login)) { throw "$($Why.NotSetUp): server\game\config\Database.ini has no $(if (-not $url) { 'line URL = jdbc:mysql://host[:port]/database' } else { 'line Login' })." }
  $target = @{ Client = ''; Server = $url.Server; Port = $url.Port; Database = $url.Database; User = $login.User; Secret = $login.Password; Local = $false }
  $localState = Get-L2LocalDbState $Root
  if ($localState) {
    if ($localState.State -ne 'ready') { throw "$($Why.NotSetUp): the database of this folder is not made to the end (database\local_db.json$(if ($localState.Why) { ": $($localState.Why)" })) - step 32 finishes it." }
    $target.Client = (Get-L2LocalDbPaths $Root).Client
    if (-not [IO.File]::Exists($target.Client)) { throw "$($Why.NotSetUp): there is no tools\mariadb\bin\mariadb.exe - step 32 puts it back." }
    if ($localState.Port -le 0) { throw "$($Why.NotSetUp): database\my.ini has no line port = N - step 32 writes it anew." }
    $target.Server = '127.0.0.1'
    $target.Port = [int]$localState.Port
    $target.Local = $true
    return $target
  }
  # As step 05: the install that listens on the port of the URL, else the recommended one, else any; never one without utf8mb4 when
  # there is a newer one - any client speaks to any server.
  $installs = @(Get-L2MariaDb | Where-Object { $_.Client })
  if ($installs.Count -eq 0) { throw "$($Why.NoAnswer): there is no MariaDB / MySQL client on this PC." }
  $chosen = $installs | Where-Object { $_.Port -eq $target.Port } | Select-Object -First 1
  if (-not $chosen) { $chosen = $installs | Where-Object { $_.Recommended } | Select-Object -First 1 }
  if (-not $chosen) { $chosen = $installs[0] }
  if ($chosen.TooOld) {
    $newer = $installs | Where-Object { -not $_.TooOld } | Select-Object -First 1
    if ($newer) { $chosen = $newer }
  }
  $target.Client = $chosen.Client
  return $target
}

# SQL into the client by its standard input; its output. A failure throws with the reason.
function Invoke-Sql($target, [string]$sqlText) {
  $clientArgs = @('--no-defaults', '--protocol=tcp', "--host=$($target.Server)", "--port=$($target.Port)", '--connect-timeout=5', "--user=$($target.User)", '--default-character-set=utf8mb4', '--batch', '--skip-column-names', "--database=$($target.Database)")
  try { $answer = Invoke-L2LocalDbTool $target.Client $clientArgs $sqlText $target.Secret $QueryLimitSec }
  catch { throw "$($Why.NoAnswer): the client $($target.Client) does not start: $(Get-OneLine $_.Exception.GetBaseException().Message)" }
  if ($answer.Code -eq 0) { return $answer.Out }
  $words = Get-OneLine (@($answer.Out -split '\r?\n' | Where-Object { $_ -notmatch 'ssl-verify-server-cert' }) -join ' ')
  # 1049 - no such database, 1146 - no such table: step 02 has not filled it.
  if ($words -match 'ERROR (1049|1146)\b') { throw "$($Why.NotSetUp): the database is not filled ($words)." }
  throw "$($Why.NoAnswer): $words"
}

# The characters of living people, those who played last first. The name comes as hex: no code page of a console can spoil it.
function Get-Characters($target) {
  $sqlText = "SELECT 'L2CHAR', charId, HEX(CONVERT(char_name USING utf8mb4)), COALESCE(level, 0), COALESCE(accesslevel, 0), COALESCE(online, 0) FROM characters WHERE LEFT(COALESCE(account_name, ''), $($BotAccount.Length)) <> '$BotAccount' ORDER BY lastAccess DESC, charId;`n"
  foreach ($line in ((Invoke-Sql $target $sqlText) -split '\r?\n')) {
    # Anything else is a warning of the client - but not when most of a row is there: a character is never lost without a word.
    if ($line -notmatch '^L2CHAR\t(\d+)\t((?:[0-9A-Fa-f]{2})*)\t(\d+)\t(-?\d+)\t(\d+)$') {
      if ($line -match '\t.*\t.*\t') { throw "$($Why.NoAnswer): a row of the table characters cannot be read." }
      continue
    }
    $cells = $Matches
    $nameBytes = [byte[]]@(for ($at = 0; $at -lt $cells[2].Length; $at += 2) { [Convert]::ToByte($cells[2].Substring($at, 2), 16) })
    [pscustomobject]@{ Id = $cells[1]; Name = [Text.Encoding]::UTF8.GetString($nameBytes); Level = [int]$cells[3]; Access = [int]$cells[4]; Online = [int]$cells[5] }
  }
}

# May a mark "online" be believed: yes, but for the database of this folder while no game server of this folder runs. A java whose path
# cannot be read, or a list of processes that cannot be read - it may be the server. The login server alone does not count.
function Test-MarksHold($target) {
  if (-not $target.Local) { return $true }
  try {
    $javaList = @(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" -ErrorAction Stop | Where-Object { "$($_.CommandLine)" -notmatch '(?i)LoginServer\.jar' })
    $servers = Select-L2LocalDbServers $Root $javaList
  } catch { return $true }
  return ((@($servers.Own).Count + @($servers.Maybe).Count) -gt 0)
}

function Find-Character($people, [string]$person) {
  $same = @($people | Where-Object { $_.Name -ceq $person }) + @($people | Where-Object { $_.Name -ieq $person })
  if ($same.Count -eq 0) { throw "$($Why.Nobody): $person." }
  return $same[0]
}
function Assert-MayChange($character, [bool]$marksHold) {
  if ($character.Access -lt 0) { throw "$($Why.Banned): $($character.Name). Nothing was changed." }
  if ($marksHold -and ($character.Online -ne 0)) { throw "$($Why.InGame): $($character.Name). Nothing was changed." }
}

# The level written and looked at again; the list after it.
function Set-Rights($target, $people, $request, [bool]$marksHold) {
  $character = Find-Character $people $request.Name
  Assert-MayChange $character $marksHold
  $newLevel = if ($request.Kind -eq 'give') { $AdminLevel } else { 0 }
  # The same conditions once more inside the statement: the character may have entered the game since the list was read.
  $guard = if ($marksHold) { ' AND COALESCE(online, 0) = 0' } else { '' }
  [void](Invoke-Sql $target "UPDATE characters SET accesslevel = $newLevel WHERE charId = $($character.Id) AND COALESCE(accesslevel, 0) >= 0$guard;`n")
  $after = @(Get-Characters $target)
  $character = Find-Character $after $request.Name
  if ($character.Access -ne $newLevel) {
    Assert-MayChange $character $marksHold
    throw "$($Why.NoAnswer): the rights of $($character.Name) did not change (accesslevel is $($character.Access))."
  }
  Log "$($character.Name): accesslevel $newLevel$(if ($newLevel -gt 0) { ' - an administrator' } else { ' - no rights' })."
  return $after
}

# The answer for the launcher: into .tmp, on the disk for sure, then renamed. The array is written by hand: ConvertTo-Json of PS 5.1
# makes no array of one or no element.
function Write-Answer($people, [bool]$marksHold) {
  $word = { param([bool]$yes) if ($yes) { 'true' } else { 'false' } }
  $rows = @($people | ForEach-Object { "{`"name`":$(ConvertTo-Json $_.Name),`"level`":$($_.Level),`"admin`":$(& $word ($_.Access -gt 0)),`"online`":$(& $word ($marksHold -and ($_.Online -ne 0))),`"banned`":$(& $word ($_.Access -lt 0))}" })
  $jsonBytes = $NoBom.GetBytes("{`"format`":1,`"at`":$([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()),`"characters`":[$($rows -join ',')]}")
  $stream = New-Object IO.FileStream("$JsonFile.tmp", [IO.FileMode]::Create, [IO.FileAccess]::Write, [IO.FileShare]::Read)
  try { $stream.Write($jsonBytes, 0, $jsonBytes.Length); $stream.Flush($true) } finally { $stream.Dispose() }
  Move-File "$JsonFile.tmp" $JsonFile
}

# The database this run has started is stopped again - unless a server of this folder has come up meanwhile. No failure of the step.
function Stop-OwnDb($target) {
  try {
    $serverNow = Get-L2LocalDbServerRefusal $Root
    if ($serverNow) { Log "The database of this folder is left running: $serverNow."; return }
    Log "The database of this folder is stopped again: $(Stop-L2LocalDb $Root -User $target.User -Password $target.Secret)."
  } catch { Log "WARNING: the database of this folder could not be stopped ($(Get-OneLine $_.Exception.Message)) - stop it with setup\32_local_db_stop.bat." }
}

function Invoke-Step38 {
  $request = Read-Request
  $doing = @{ list = 'The characters'; give = 'Rights are given to'; take = 'Rights are taken from' }[$request.Kind]
  Log ("$doing $($request.Name)".Trim())
  $dbLock = $null
  $target = $null
  $startedHere = $false
  try {
    Assert-NobodyWorks
    $lockTry = Open-L2LocalDbLock (Get-L2LocalDbLockPath $Root) "step 38 PID $PID"
    if (-not $lockTry.Lock) { throw "$($Why.BeingMade): $($lockTry.Why). Nothing was changed." }
    $dbLock = $lockTry.Lock
    $target = Get-DbTarget
    Log "Database $($target.Database) at $($target.Server):$($target.Port)$(if ($target.Local) { ' (of this folder)' }), client $($target.Client)"
    if ($target.Local) {
      try {
        # Marked before the start: a start that fails half-way is stopped too.
        $startedHere = (@(Find-L2LocalDbProcess $Root).Count -eq 0)
        if (-not (Start-L2LocalDb $Root).Already) { $startedHere = $true }
      } catch { throw "$($Why.NoAnswer): $(Get-OneLine $_.Exception.Message)" }
    }
    $marksHold = Test-MarksHold $target
    $people = @(Get-Characters $target)
    if ($request.Kind -ne 'list') { $people = @(Set-Rights $target $people $request $marksHold) }
    $staleCount = if ($marksHold) { 0 } else { @($people | Where-Object { $_.Online -ne 0 }).Count }
    if ($staleCount -gt 0) { Log "NOTE: $staleCount character(s) marked as playing while the game server of this folder does not run - the marks are left by a crash." }
    Write-Answer $people $marksHold
    Log "Characters of living people: $($people.Count), administrators: $(@($people | Where-Object { $_.Access -gt 0 }).Count). The list: setup\logs\38_admin_rights.json"
  } finally {
    if ($startedHere) { Stop-OwnDb $target }
    if ($target) { $target.Secret = $null }
    if ($dbLock) { $dbLock.Dispose() }
  }
}

$AskedNames = @($PSBoundParameters.Keys)
$lockState = Enter-StepLock
if ($lockState -eq 'busy') {
  Write-Host "`nSETUP 38 FAILED: $($Why.Runs): setup\logs\38_admin_rights.lock is held - wait until it ends, then run it again. Nothing was changed."
  exit 1
}
Start-Log
if ($lockState) {
  Write-EndLine "`nSETUP 38 FAILED: the lock file setup\logs\38_admin_rights.lock cannot be opened: $lockState Nothing was changed."
  exit 1
}
try {
  [void](Invoke-Step38)
  Write-EndLine "`nSETUP 38 FINISHED"
} catch {
  Write-EndLine "`nSETUP 38 FAILED: $(Get-OneLine $_.Exception.Message)"
  exit 1
} finally { Exit-StepLock }
