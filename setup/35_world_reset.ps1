# Step 35 (28.12, owner's quiz; docs\adr\ADR-2011): a new world without losing the old one, and the old world back. Exactly one of:
#  -Reset  the present world (the data folder of the local database and the bots' files) goes to backup\reset_<time>\ by renames only.
#          Then: 32_local_db.ps1 -NewWorld, 02_database.ps1, this step -Seal (setup\35_world_reset.bat runs all of it).
#  -Return the last whole copy that can come back does; the present world becomes the copy (an exchange). In the middle of an unfinished -Reset the
#          old world comes back, and what was made of the new one is kept as a copy state=unfinished. Then: 02_database.ps1, -Seal
#          (setup\35_world_reset_undo.bat).
#  -Seal   the end: the earlier copies are deleted and the mark of the unfinished work is removed - only after the new copy is whole and
#          step 02 finished on the database. When the new copy itself cannot come back (an incomplete import), an earlier one that can stays.
#  Only for the local database of this folder (step 32, database\local_db.json): a database of Windows is shared by the whole computer.
#  The mark setup\logs\35_world_reset_pending.txt (key=value): format=1, op=reset|return, copy=backup\reset_<time> (always without
#  .part), state=out|in|database. Written before the first move, removed by -Seal only (or when the very first move was refused and
#  nothing has moved: then everything is as before). A run that was stopped - the same key again finishes it: every move is a rename that
#  looks first - the source is there and the target is not: moved; the target is there and the source is not: done already; both - a stop,
#  nothing is ever written over.
#  A copy backup\reset_<yyyyMMdd_HHmmss, UTC>\ (.part while -Reset fills it):
#   copy.txt     format=1, kind=reset, time, state=moving|whole|returning|unfinished, version, project_sha, core_sha, world_format,
#                mariadb (of database\local_db.json), mariadb_program (what bin\mariadbd.exe said; empty - it did not answer), port,
#                db_files, db_bytes, bots_files, bots_bytes, schema_mark, clean_stop; while it is being returned also
#                out_name, out_state - the name and the state the present world gets as a copy
#                Empty or broken (28.12): nothing is guessed - a refusal that names the folders; only a world that has to be put back
#                and nothing else (no out\) comes back without it.
#   db_data\     the data folder; aibots\ - the bots' files; setup_state\ - the mark of an incomplete import of step 02, when it was there
#   out\         only during -Return: the present world, renamed to backup\<out_name> at the end
#  A whole copy: no .part, state=whole, db_data\mysql is there, the number of files and bytes is the written one. A copy with the mark of
#  an incomplete import does not come back (step 02 would ask to import its database anew, the launcher cannot answer): only by hand.
#  Of server\game\data\aibots these stay: the roads and the settings (Get-L2WorldParts of 23_world.ps1), kb, map, map_cache, reports,
#  web_cache.txt; everything else goes with its world. No password is ever in a copy: the connection settings of the server are not copied.
#  One run at a time: setup\logs\35_world_reset.lock and the lock of the local database (setup\logs\32_local_db.lock) for the whole run.
#  No questions: the launcher runs it without a window. Nothing of a world is deleted here but by -Seal.
# Harness: tools\setup_test\WorldResetTest.ps1. Log: setup\logs\35_world_reset.log.
param([switch]$Reset, [switch]$Return, [switch]$Seal)
$ErrorActionPreference = 'Stop'
$Root = (Split-Path -Parent $PSScriptRoot).TrimEnd('\')
$LogFile = Join-Path $PSScriptRoot 'logs\35_world_reset.log'
$ResetLockFile = Join-Path $PSScriptRoot 'logs\35_world_reset.lock'
$ResetMarkFile = Join-Path $PSScriptRoot 'logs\35_world_reset_pending.txt'
$ResetBots = Join-Path $Root 'server\game\data\aibots'
$ResetSchema = Join-Path $Root 'server\setup_state\db_schema_incomplete.txt'
$ResetBackup = Join-Path $Root 'backup'
$ResetNoBom = New-Object Text.UTF8Encoding($false)

# One write of the log with a few tries (somebody reads the fresh file); a write that never works is given up.
function Write-L2ResetLog {
  param([string]$LogLine, [bool]$Fresh, [int]$Tries)
  for ($attempt = 1; $attempt -le $Tries; $attempt++) {
    try {
      if ($Fresh) { [IO.File]::WriteAllText($LogFile, $LogLine, $ResetNoBom) } else { [IO.File]::AppendAllText($LogFile, $LogLine, $ResetNoBom) }
      return
    } catch { Start-Sleep -Milliseconds 100 }
  }
}
function Log { param($Message) Write-Host $Message; Write-L2ResetLog (("$Message" -replace "`r?`n", "`r`n") + "`r`n") $false 5 }
# The end line: the launcher reads the result from it, so it gets more tries.
function Write-L2ResetEnd { param($Message) Write-Host $Message; Write-L2ResetLog (("$Message" -replace "`r?`n", "`r`n") + "`r`n") $false 20 }

# A path from the game folder when it is inside it, else the full path.
function Get-L2ResetShown {
  param([string]$FullPath)
  if ($FullPath.StartsWith($Root + '\', [StringComparison]::OrdinalIgnoreCase)) { return $FullPath.Substring($Root.Length + 1) }
  return $FullPath
}

function Test-L2ResetThere {
  param([string]$AnyPath)
  return ([IO.File]::Exists($AnyPath) -or [IO.Directory]::Exists($AnyPath))
}

function Test-L2ResetLink {
  param([string]$AnyPath)
  return ((Test-L2ResetThere $AnyPath) -and (([IO.File]::GetAttributes($AnyPath) -band [IO.FileAttributes]::ReparsePoint) -ne 0))
}

# The names in a folder (its top level), sorted; no folder - nothing. Wrap the call in @().
function Get-L2ResetNames {
  param([string]$Folder)
  if (-not [IO.Directory]::Exists($Folder)) { return }
  [IO.Directory]::GetFileSystemEntries($Folder) | ForEach-Object { [IO.Path]::GetFileName($_) } | Sort-Object
}

# The files and the bytes under the given files and folders: @{ Files; Bytes; Link = the first link (a link is not entered) }.
function Measure-L2ResetTree {
  param([string[]]$Places)
  $sum = @{ Files = [long]0; Bytes = [long]0; Link = '' }
  $queue = New-Object 'System.Collections.Generic.Stack[string]'
  foreach ($place in @($Places)) { if ($place -and (Test-L2ResetThere $place)) { $queue.Push($place) } }
  while ($queue.Count -gt 0) {
    $item = $queue.Pop()
    try {
      $flags = [IO.File]::GetAttributes($item)
      if (($flags -band [IO.FileAttributes]::ReparsePoint) -ne 0) { if (-not $sum.Link) { $sum.Link = $item }; continue }
      if (($flags -band [IO.FileAttributes]::Directory) -ne 0) { foreach ($child in [IO.Directory]::GetFileSystemEntries($item)) { $queue.Push($child) }; continue }
      $itemBytes = (New-Object IO.FileInfo($item)).Length
    } catch {
      # Gone since its folder was listed (a temporary file): it is not counted.
      if (-not (Test-L2ResetThere $item)) { continue }
      throw "$(Get-L2ResetShown $item) could not be read ($($_.Exception.GetBaseException().Message.Trim())) - close the program that holds it, then run this step again"
    }
    $sum.Files++
    $sum.Bytes += $itemBytes
  }
  return $sum
}

# One rename inside the game folder, never over anything. $true - moved now, $false - nothing to move ($Optional) or moved already. A
# program that has just ended or a virus scanner may hold a file for a moment - tried again for $WaitSec.
function Move-L2ResetItem {
  param([string]$FromPath, [string]$ToPath, [bool]$Optional = $false, [int]$WaitSec = 10)
  $hasFrom = Test-L2ResetThere $FromPath
  $hasTo = Test-L2ResetThere $ToPath
  if ($hasFrom -and $hasTo) { throw "both $(Get-L2ResetShown $FromPath) and $(Get-L2ResetShown $ToPath) are there - nothing is ever written over; tell the developers" }
  if (-not $hasFrom) {
    if ($hasTo -or $Optional) { return $false }
    throw "neither $(Get-L2ResetShown $FromPath) nor $(Get-L2ResetShown $ToPath) is there - tell the developers"
  }
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($ToPath))
  $isFolder = [IO.Directory]::Exists($FromPath)
  $until = (Get-Date).AddSeconds($WaitSec)
  $noted = $false
  while ($true) {
    try {
      if ($isFolder) { [IO.Directory]::Move($FromPath, $ToPath) } else { [IO.File]::Move($FromPath, $ToPath) }
      break
    } catch {
      $moveError = $_.Exception.GetBaseException().Message.Trim()
      if ((Get-Date) -ge $until) { throw "$(Get-L2ResetShown $FromPath) could not be moved ($moveError) - close the program that holds it (an open file, a folder window), then run this step again" }
      if (-not $noted) { Log "  $(Get-L2ResetShown $FromPath) is held for a moment ($moveError) - trying again for at most $WaitSec s"; $noted = $true }
      Start-Sleep -Milliseconds 500
    }
  }
  Log "  $(Get-L2ResetShown $FromPath) -> $(Get-L2ResetShown $ToPath)"
  return $true
}

# The mark of the unfinished work: $null - none, else @{ Op; Copy; State }.
function Read-L2ResetMark {
  param()
  $keys = Read-L2WorldKeys $ResetMarkFile
  if ($null -eq $keys) { return $null }
  if (($keys.format -ne '1') -or (@('reset', 'return') -notcontains $keys.op) -or (@('out', 'in', 'database') -notcontains $keys.state) -or ("$($keys.copy)" -notmatch '^backup\\reset_\d{8}_\d{6}$')) {
    throw "the mark $(Get-L2ResetShown $ResetMarkFile) cannot be read (op '$($keys.op)', state '$($keys.state)', copy '$($keys.copy)') - tell the developers. Nothing was changed."
  }
  return @{ Op = $keys.op; Copy = $keys.copy; State = $keys.state }
}

function Save-L2ResetMark {
  param([string]$OpName, [string]$CopyRel, [string]$StateName)
  Write-L2WorldKeys $ResetMarkFile @('format=1', "op=$OpName", "copy=$CopyRel", "state=$StateName")
}

# The folder of a copy named without .part: the one that is there (with .part or without), '' - none.
function Get-L2ResetFolder {
  param([string]$CopyRel)
  $whole = Join-Path $Root $CopyRel
  if ([IO.Directory]::Exists($whole)) { return $whole }
  if ([IO.Directory]::Exists("$whole.part")) { return "$whole.part" }
  return ''
}

# A name for a new copy that no folder has (a second is added while the name is taken).
function New-L2ResetName {
  param()
  $moment = (Get-Date).ToUniversalTime()
  while ($true) {
    $freeName = 'reset_' + $moment.ToString('yyyyMMdd_HHmmss', [Globalization.CultureInfo]::InvariantCulture)
    if (@(Get-L2ResetNames $ResetBackup | Where-Object { $_ -like "$freeName*" }).Count -eq 0) { return $freeName }
    $moment = $moment.AddSeconds(1)
  }
}

# The commit a git folder is at, read from its files (no git needed): 40 letters, 'none' - no .git, 'unknown' - it cannot be read.
function Get-L2ResetCommit {
  param([string]$GitWorkDir)
  $gitDir = Join-Path $GitWorkDir '.git'
  if (-not (Test-L2ResetThere $gitDir)) { return 'none' }
  try {
    $headText = [IO.File]::ReadAllText((Join-Path $gitDir 'HEAD')).Trim()
    if ($headText -match '^ref:\s*(\S+)$') {
      $refName = $Matches[1]
      $headText = ''
      $loose = Join-Path $gitDir ($refName -replace '/', '\')
      $packed = Join-Path $gitDir 'packed-refs'
      if ([IO.File]::Exists($loose)) { $headText = [IO.File]::ReadAllText($loose).Trim() }
      elseif ([IO.File]::Exists($packed)) {
        foreach ($packedRow in [IO.File]::ReadAllLines($packed)) { if ($packedRow -match ('^([0-9a-f]{40}) ' + [regex]::Escape($refName) + '$')) { $headText = $Matches[1] } }
      }
    }
    if ($headText -match '^[0-9a-fA-F]{40}$') { return $headText.ToLowerInvariant() }
  } catch { }
  return 'unknown'
}

# What the present world is, for copy.txt (without its counts).
function Get-L2ResetFacts {
  param([string]$CopyTime, [string]$StateName, [string]$CleanStop)
  $versionFile = Join-Path $Root 'VERSION'
  $versionText = if ([IO.File]::Exists($versionFile)) { "$(@([IO.File]::ReadAllLines($versionFile))[0])".Trim() } else { '' }
  $dbState = Get-L2LocalDbState $Root
  return @('format=1', 'kind=reset', "time=$CopyTime", "state=$StateName", "version=$versionText", "project_sha=$(Get-L2ResetCommit $Root)",
    "core_sha=$(Get-L2ResetCommit (Join-Path $Root 'L2J_Mobius'))", "world_format=$(Get-L2WorldFormat $Root '')", "mariadb=$($dbState.Version)", "mariadb_program=$(Get-L2LocalDbVersion $DbPaths.Program)", "port=$($dbState.Port)", "clean_stop=$CleanStop")
}

# The bots' files that go with a world: everything of data\aibots but the roads, the settings and the derived files the server cannot
# start without. $AlsoNames - names that go in any case (the copy that comes back has them: a list of the project may have changed).
function Select-L2ResetLeaving {
  param([string[]]$AlsoNames = @())
  $parts = Get-L2WorldParts
  $staying = @($parts.Roads) + @($parts.Settings) + @('kb', 'map', 'map_cache', 'reports', 'web_cache.txt')
  Get-L2ResetNames $ResetBots | Where-Object { ($staying -notcontains $_) -or ($AlsoNames -contains $_) }
}

# Why the copy.txt of a folder cannot be used ('' - it can): there, format, kind, a state this step writes.
function Get-L2ResetKeysWhy {
  param([string]$CopyDir)
  $keys = Read-L2WorldKeys (Join-Path $CopyDir 'copy.txt')
  if ($null -eq $keys) { return 'it has no copy.txt' }
  if ($keys.Count -eq 0) { return 'its copy.txt is empty (or not a text any more)' }
  if (($keys.format -ne '1') -or ($keys.kind -ne 'reset')) { return "its copy.txt cannot be read (format '$($keys.format)', kind '$($keys.kind)')" }
  if (@('moving', 'whole', 'returning', 'unfinished') -notcontains $keys.state) { return "its copy.txt has the state '$($keys.state)'" }
  return ''
}

# Why out_name / out_state of a copy.txt cannot be used ('' - they can): a name of a copy and a state of a finished copy, nothing else.
# One that is not there - a fault only when $Needed: they are written one after the other, a run stopped between them has not begun yet.
function Get-L2ResetOutWhy {
  param([string]$CopyDir, [bool]$Needed)
  $keys = Read-L2WorldKeys (Join-Path $CopyDir 'copy.txt')
  if ($null -eq $keys) { return '' }
  if (($Needed -or $keys.ContainsKey('out_name')) -and ("$($keys.out_name)" -cnotmatch '\Areset_\d{8}_\d{6}\z')) { return "its copy.txt has out_name='$($keys.out_name)', reset_<time> expected" }
  if (($Needed -or $keys.ContainsKey('out_state')) -and (@('whole', 'unfinished') -cnotcontains $keys.out_state)) { return "its copy.txt has out_state='$($keys.out_state)', whole or unfinished expected" }
  return ''
}

# Where the parts of the worlds lie now, for a refusal that must not guess.
function Get-L2ResetWhere {
  param([string]$CopyDir)
  $seen = @()
  if ([IO.Directory]::Exists($DbPaths.DataDir)) { $seen += 'database\data' }
  foreach ($partRel in 'db_data', 'aibots', 'out\db_data', 'out\aibots') {
    $partDir = Join-Path $CopyDir $partRel
    if ([IO.Directory]::Exists($partDir) -and (@([IO.Directory]::GetFileSystemEntries($partDir)).Count -gt 0)) { $seen += (Get-L2ResetShown $partDir) }
  }
  return $(if ($seen.Count -gt 0) { $seen -join ', ' } else { 'nowhere' })
}

# Has something of a world been moved into a folder that a run fills.
function Test-L2ResetFilled {
  param([string]$CopyDir)
  return ((Test-L2ResetThere (Join-Path $CopyDir 'db_data')) -or (Test-L2ResetThere (Join-Path $CopyDir 'setup_state')) -or (@(Get-L2ResetNames (Join-Path $CopyDir 'aibots')).Count -gt 0))
}

# Why a copy cannot be returned ('' - it is whole): the name, the state, db_data\mysql, the counts.
function Get-L2ResetFlaw {
  param([string]$CopyDir)
  if ($CopyDir -notmatch '\\reset_\d{8}_\d{6}$') { return 'it was not made to the end' }
  $keysWhy = Get-L2ResetKeysWhy $CopyDir
  if ($keysWhy) { return $keysWhy }
  $keys = Read-L2WorldKeys (Join-Path $CopyDir 'copy.txt')
  if ($keys.state -ne 'whole') { return "its copy.txt says state=$($keys.state)" }
  $outWhy = Get-L2ResetOutWhy $CopyDir $false
  if ($outWhy) { return $outWhy }
  $dataCopy = Join-Path $CopyDir 'db_data'
  if (-not [IO.Directory]::Exists((Join-Path $dataCopy 'mysql'))) { return 'it has no db_data\mysql' }
  $dbSum = Measure-L2ResetTree @($dataCopy)
  $botSum = Measure-L2ResetTree @(Join-Path $CopyDir 'aibots')
  foreach ($oneSum in $dbSum, $botSum) { if ($oneSum.Link) { return "$(Get-L2ResetShown $oneSum.Link) is a link" } }
  if (("$($dbSum.Files)" -ne $keys.db_files) -or ("$($dbSum.Bytes)" -ne $keys.db_bytes)) { return "its database has $($dbSum.Files) files, $($dbSum.Bytes) bytes; copy.txt says $($keys.db_files), $($keys.db_bytes)" }
  if (("$($botSum.Files)" -ne $keys.bots_files) -or ("$($botSum.Bytes)" -ne $keys.bots_bytes)) { return "the bots' files are $($botSum.Files), $($botSum.Bytes) bytes; copy.txt says $($keys.bots_files), $($keys.bots_bytes)" }
  return ''
}

# May the copy come back to this project ('' - yes): the same MariaDB (the program that stood there and the one that stands now by their own
# word; a copy or a program that does not say it - by database\local_db.json), the same core, a world format this project knows. A commit of the
# core that the copy itself does not know is only a warning - otherwise that world could never come back.
function Get-L2ResetMisfit {
  param([string]$CopyDir)
  $keys = Read-L2WorldKeys (Join-Path $CopyDir 'copy.txt')
  $dbState = Get-L2LocalDbState $Root
  $programNow = Get-L2LocalDbVersion $DbPaths.Program
  if ($keys.mariadb_program -and $programNow) {
    if ("$($keys.mariadb_program)" -ne $programNow) { return "its database was made by MariaDB $($keys.mariadb_program), tools\mariadb of this folder is $programNow" }
  } elseif ("$($keys.mariadb)" -ne "$($dbState.Version)") { return "it was made by MariaDB '$($keys.mariadb)', this folder has '$($dbState.Version)'" }
  $coreNow = Get-L2ResetCommit (Join-Path $Root 'L2J_Mobius')
  if ("$($keys.core_sha)" -ne $coreNow) {
    if (@('', 'none', 'unknown') -contains "$($keys.core_sha)") { Log "WARNING: the copy does not say which server core it was made with (this folder: $coreNow)." }
    elseif (@('none', 'unknown') -contains $coreNow) { return "the sources of the server core (L2J_Mobius) cannot be read now - rebuild the server first (setup\01_setup.bat)" }
    else { return "it was made with the server core $("$($keys.core_sha)".Substring(0, [Math]::Min(8, "$($keys.core_sha)".Length))), this folder has $($coreNow.Substring(0, 8))" }
  }
  $formatNow = Get-L2WorldFormat $Root ''
  $formatCopy = 0
  if (-not [int]::TryParse("$($keys.world_format)", [ref]$formatCopy)) { return "its world format '$($keys.world_format)' is not a number" }
  if ($formatCopy -gt $formatNow) { return "its world format $formatCopy is newer than the one of this project ($formatNow) - update the project first" }
  return ''
}

# What stops -Reset and -Return before anything is changed.
function Assert-L2ResetGround {
  param()
  if (-not (Get-L2LocalDbState $Root)) { throw "the database of this folder is not in the game folder (there is no database\local_db.json) - a database of Windows is shared by the whole computer and is never set aside. Nothing was changed." }
  foreach ($stepLockName in '23_update.lock', '09_build_bots.lock') {
    if ((Test-L2LocalDbLock (Join-Path $PSScriptRoot "logs\$stepLockName")).Held) { throw "step $($stepLockName.Substring(0, 2)) runs now (setup\logs\$stepLockName is held) - wait until it ends, then run this step again. Nothing was changed." }
  }
  if ([IO.File]::Exists((Join-Path $PSScriptRoot 'logs\23_update_pending.txt'))) { throw "an update of the project stopped in the middle (setup\logs\23_update_pending.txt) - run setup\23_update.bat first, it finishes it. Nothing was changed." }
  foreach ($wayRel in 'server', 'server\game', 'server\game\data', 'server\game\data\aibots', 'server\setup_state', 'server\setup_state\db_schema_incomplete.txt', 'database', 'database\data', 'backup', 'setup', 'setup\logs') {
    if (Test-L2ResetLink (Join-Path $Root $wayRel)) { throw "$wayRel is a link (a junction or a symbolic link) - the world cannot be moved safely. Make it a plain folder and run this step again. Nothing was changed." }
  }
  $botLinks = @(Find-L2WorldLinks $ResetBots)
  if ($botLinks.Count -gt 0) { throw "server\game\data\aibots\$($botLinks[0]) is a link (a junction or a symbolic link) - the world cannot be moved safely. Make it a plain folder or file and run this step again. Nothing was changed." }
  try { $busyText = Get-L2LocalDbServerRefusal $Root }
  catch { throw "$($_.Exception.Message) - cannot see whether the server runs. Run this step again. Nothing was changed." }
  if ($busyText) { throw "$busyText - put the world to sleep, then run this step again. Nothing was changed." }
}

# What step 02 needs to fill a new world ('' - it is there): asked before the old world is moved, else the new one could not be made.
function Get-L2ResetStep02Need {
  param()
  if (-not [IO.Directory]::Exists((Join-Path $Root 'server\game'))) { return 'there is no server\game' }
  foreach ($schemaRel in 'server\db_installer\sql\login', 'server\db_installer\sql\game') {
    $schemaDir = Join-Path $Root $schemaRel
    if ((-not [IO.Directory]::Exists($schemaDir)) -or (@([IO.Directory]::GetFiles($schemaDir, '*.sql')).Count -eq 0)) { return "there is no *.sql in $schemaRel" }
  }
  return ''
}

# Is a server on its way: start_server.bat has just started the database (the stamp of 32_local_db_run.ps1 -Start is younger than a
# minute), it runs and no Login / Game server of this folder is there yet - the rule of 32_local_db_run.ps1 -Stop.
function Test-L2ResetFreshStart {
  param([int]$YoungSeconds = 60)
  $stampTicks = [long]0
  try { $stampText = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'logs\32_local_db_keep.start')).Trim() } catch { return $false }
  if (-not [long]::TryParse($stampText, [ref]$stampTicks)) { return $false }
  $stampAge = ([DateTime]::UtcNow.Ticks - $stampTicks) / 10000000
  if (($stampAge -lt 0) -or ($stampAge -ge $YoungSeconds)) { return $false }
  try {
    if (@(Find-L2LocalDbProcess $Root).Count -eq 0) { return $false }
    $serverSet = Get-L2LocalDbServerSet $Root
  } catch { return $false }
  return ((@($serverSet.Own).Count + @($serverSet.Maybe).Count) -eq 0)
}

# The database of the folder stopped ('yes' - by itself or it did not run, 'no' - hard: it recovers at its next start), then its files
# looked at: while it runs its temporary files come and go.
function Stop-L2ResetDb {
  param()
  if (Test-L2ResetFreshStart) { throw 'start_server.bat has just started the database (less than a minute ago), the Login / Game server of this folder is about to start - put the world to sleep, or run this step again in a minute. Nothing was changed.' }
  $botLogin = Get-L2LocalDbLogin $Root
  $stopText = if ($botLogin) { Stop-L2LocalDb $Root -User $botLogin.User -Password $botLogin.Password } else { Stop-L2LocalDb $Root }
  $botLogin = $null
  Log "  $stopText"
  $dataLink = (Measure-L2ResetTree @($DbPaths.DataDir)).Link
  if ($dataLink) { throw "$(Get-L2ResetShown $dataLink) is a link (a junction or a symbolic link) - the world cannot be moved safely. Nothing was changed." }
  if ($stopText -match 'stopped hard') { return 'no' }
  return 'yes'
}

# The database and the mark of step 02 into <$ToDir>\db_data and <$ToDir>\setup_state.
function Move-L2ResetDbOut {
  param([string]$ToDir, [bool]$MayBeMissing)
  if (-not (Move-L2ResetItem $DbPaths.DataDir (Join-Path $ToDir 'db_data') $MayBeMissing)) { Log '  the data folder: nothing to move, or moved already' }
  [void](Move-L2ResetItem $ResetSchema (Join-Path $ToDir 'setup_state\db_schema_incomplete.txt') $true)
}

# The bots' files into <$ToDir>\aibots, their number written into copy.txt of $ToDir first.
function Move-L2ResetBotsOut {
  param([string]$ToDir, [string[]]$AlsoNames = @())
  $leaving = @(Select-L2ResetLeaving $AlsoNames)
  $botSum = Measure-L2ResetTree (@($leaving | ForEach-Object { Join-Path $ResetBots $_ }) + @(Join-Path $ToDir 'aibots'))
  Set-L2WorldKey (Join-Path $ToDir 'copy.txt') 'bots_files' $botSum.Files
  Set-L2WorldKey (Join-Path $ToDir 'copy.txt') 'bots_bytes' $botSum.Bytes
  foreach ($leavingName in $leaving) { [void](Move-L2ResetItem (Join-Path $ResetBots $leavingName) (Join-Path $ToDir "aibots\$leavingName")) }
  Log "  $($leaving.Count) moved; they stay in server\game\data\aibots: $(@(Get-L2ResetNames $ResetBots) -join ', ')"
}

# The counts of the database into copy.txt of $ToDir while its data folder has not moved yet; moved - the written ones stay.
function Save-L2ResetDbCounts {
  param([string]$ToDir)
  if ([IO.Directory]::Exists((Join-Path $ToDir 'db_data'))) { return }
  $dbSum = Measure-L2ResetTree @($DbPaths.DataDir)
  Set-L2WorldKey (Join-Path $ToDir 'copy.txt') 'db_files' $dbSum.Files
  Set-L2WorldKey (Join-Path $ToDir 'copy.txt') 'db_bytes' $dbSum.Bytes
  Set-L2WorldKey (Join-Path $ToDir 'copy.txt') 'schema_mark' $(if ([IO.File]::Exists($ResetSchema)) { 'yes' } else { 'no' })
}

# A copy folder with nothing of a world in it (copy.txt and empty folders only) removed. $true - removed or not there.
function Remove-L2ResetShell {
  param([string]$CopyDir)
  if ((-not $CopyDir) -or (-not [IO.Directory]::Exists($CopyDir))) { return $true }
  $kept = @([IO.Directory]::GetFiles($CopyDir, '*', [IO.SearchOption]::AllDirectories) | Where-Object { ($_ -ine (Join-Path $CopyDir 'copy.txt')) -and ($_ -ine (Join-Path $CopyDir 'copy.txt.tmp')) -and ($_ -ine (Join-Path $CopyDir 'out\copy.txt')) -and ($_ -ine (Join-Path $CopyDir 'out\copy.txt.tmp')) })
  if (($kept.Count -gt 0) -or (Test-L2ResetThere (Join-Path $CopyDir 'db_data')) -or (@(Get-L2ResetNames (Join-Path $CopyDir 'aibots')).Count -gt 0)) { return $false }
  [IO.Directory]::Delete($CopyDir, $true)
  return $true
}

# Copy folders a finished return has emptied (a run stopped before it removed its own) removed.
function Clear-L2ResetShells {
  param()
  foreach ($shellName in @(Get-L2ResetNames $ResetBackup | Where-Object { $_ -match '^reset_\d{8}_\d{6}(\.part)?$' })) {
    $shellDir = Join-Path $ResetBackup $shellName
    if (Test-L2ResetLink $shellDir) { continue }
    if (@('whole', 'unfinished') -contains (Read-L2WorldKeys (Join-Path $shellDir 'copy.txt')).state) { continue }
    [void](Remove-L2ResetShell $shellDir)
  }
}

function Invoke-L2ResetAside {
  param()
  Log "`n== 1. Checks =="
  $work = Read-L2ResetMark
  Assert-L2ResetGround
  if ($work -and ($work.Op -ne 'reset')) { throw "the return of the earlier world is not finished - finish it first (this step with -Return, or setup\35_world_reset_undo.bat). Nothing was changed." }
  if ($work -and ($work.State -eq 'database')) {
    $flaw = Get-L2ResetFlaw (Join-Path $Root $work.Copy)
    if ($flaw) { throw "the old world is set aside, but its copy $($work.Copy) is not whole: $flaw. Nothing was changed - tell the developers." }
    return "the old world is set aside already ($($work.Copy)) - next: setup\32_local_db.ps1 -NewWorld, step 02, this step with -Seal"
  }
  $dbState = Get-L2LocalDbState $Root
  if (-not $work) {
    if ($dbState.State -ne 'ready') { throw "the local database of this folder is not made to the end (database\local_db.json$(if ($dbState.Why) { ": $($dbState.Why)" })) - run setup\32_local_db.bat first. Nothing was changed." }
    if (-not [IO.Directory]::Exists((Join-Path $DbPaths.DataDir 'mysql'))) { throw "database\data has no system folder mysql - there is no whole database here to set aside. Nothing was changed." }
    $needText = Get-L2ResetStep02Need
    if ($needText) { throw "$needText - step 02 could not fill a new world. Install the server again first (steps 01 and 02). Nothing was changed." }
  } else {
    $partDir = Join-Path $Root "$($work.Copy).part"
    $partWhy = if ([IO.Directory]::Exists($partDir)) { Get-L2ResetKeysWhy $partDir } else { '' }
    if ($partWhy -and (Test-L2ResetFilled $partDir)) { throw "$(Get-L2ResetShown $partDir): $partWhy, and a part of the old world is in it already (the parts now: $(Get-L2ResetWhere $partDir)) - it cannot be made a whole copy. Put the old world back: setup\35_world_reset_undo.bat. Nothing was changed." }
  }
  Log "  MariaDB $($dbState.Version), port $($dbState.Port)$(if ($work) { "; a run that was stopped is finished: $($work.Copy)" })"

  Log "`n== 2. Stop the database =="
  $cleanStop = Stop-L2ResetDb

  Log "`n== 3. Set the database aside =="
  $copyRel = if ($work) { $work.Copy } else { "backup\$(New-L2ResetName)" }
  $copyWhole = Join-Path $Root $copyRel
  $copyPart = "$copyWhole.part"
  if (-not $work) { Save-L2ResetMark 'reset' $copyRel 'out' }
  if (-not [IO.Directory]::Exists($copyWhole)) {
    $factsFile = Join-Path $copyPart 'copy.txt'
    [void][IO.Directory]::CreateDirectory((Join-Path $copyPart 'aibots'))
    if ((Get-L2ResetKeysWhy $copyPart) -and (-not (Test-L2ResetFilled $copyPart))) { Write-L2WorldKeys $factsFile (Get-L2ResetFacts $copyRel.Substring($copyRel.Length - 15) 'moving' $cleanStop) }
    try {
      Save-L2ResetDbCounts $copyPart
      Move-L2ResetDbOut $copyPart $false
    } catch {
      $asideWhy = $_.Exception.Message
      if ([IO.Directory]::Exists((Join-Path $copyPart 'db_data')) -or (-not [IO.Directory]::Exists($DbPaths.DataDir))) { throw }
      # Nothing has moved: everything is as before this run.
      if (Remove-L2ResetShell $copyPart) { [IO.File]::Delete($ResetMarkFile) }
      throw "$asideWhy. Nothing was changed."
    }

    Log "`n== 4. Set the bots' files aside =="
    Move-L2ResetBotsOut $copyPart

    Log "`n== 5. Check the copy =="
    Set-L2WorldKey $factsFile 'state' 'whole'
    [void](Move-L2ResetItem $copyPart $copyWhole)
  } else { Log '  the copy is made already' }
  $flaw = Get-L2ResetFlaw $copyWhole
  if ($flaw) { throw "the copy $copyRel is not whole: $flaw. The old world is in it, nothing was deleted - tell the developers" }
  $facts = Read-L2WorldKeys (Join-Path $copyWhole 'copy.txt')
  Log "  whole: the database $($facts.db_files) files, $($facts.db_bytes) bytes; the bots $($facts.bots_files) files, $($facts.bots_bytes) bytes"
  Save-L2ResetMark 'reset' $copyRel 'database'
  return "the old world is in $copyRel - next: setup\32_local_db.ps1 -NewWorld, step 02, this step with -Seal"
}

# Was the database of a copy itself never filled to the end (the mark of step 02): such a world cannot come back.
function Test-L2ResetHalf {
  param([string]$CopyDir)
  return ([IO.File]::Exists((Join-Path $CopyDir 'setup_state\db_schema_incomplete.txt')) -or ((Read-L2WorldKeys (Join-Path $CopyDir 'copy.txt')).schema_mark -eq 'yes'))
}

# The copy that comes back when no work is open: the newest whole one whose database was filled; without such - the newest whole one, and
# -Return says why it cannot.
function Select-L2ResetCopy {
  param()
  $marked = @(Get-L2ResetNames $ResetBackup | Where-Object { ($_ -match '^reset_\d{8}_\d{6}$') -and ((Read-L2WorldKeys (Join-Path $ResetBackup "$_\copy.txt")).state -eq 'whole') } | Sort-Object -Descending)
  if ($marked.Count -eq 0) {
    $broken = @(Get-L2ResetNames $ResetBackup | Where-Object { ($_ -match '^reset_\d{8}_\d{6}$') -and (Get-L2ResetKeysWhy (Join-Path $ResetBackup $_)) } | ForEach-Object { "backup\$_ ($(Get-L2ResetKeysWhy (Join-Path $ResetBackup $_)))" })
    throw "there is no whole copy of an earlier world (backup\reset_<time> with state=whole in its copy.txt)$(if ($broken.Count -gt 0) { "; there is $($broken -join ', ') - its files are left as they are, tell the developers" }). Nothing was changed."
  }
  $filled = @($marked | Where-Object { -not (Test-L2ResetHalf (Join-Path $ResetBackup $_)) })
  return "backup\$(@($filled + $marked)[0])"
}

function Invoke-L2ResetReturn {
  param()
  Log "`n== 1. Checks =="
  $work = Read-L2ResetMark
  Assert-L2ResetGround
  if ($work -and ($work.Op -eq 'return') -and ($work.State -eq 'database')) { Clear-L2ResetShells; return "the earlier world is in place already - next: step 02, this step with -Seal" }
  $copyRel = if ($work) { $work.Copy } else { Select-L2ResetCopy }
  $copyDir = Get-L2ResetFolder $copyRel
  # Three ways: finish a stopped return; only put back what a stopped -Reset has moved (there is no new world yet); the exchange.
  $resumed = [bool]($work -and ($work.Op -eq 'return'))
  $putBack = [bool]($work -and ($work.Op -eq 'reset') -and ($work.State -eq 'out'))
  if ((-not $resumed) -and (-not $putBack)) {
    if (-not $copyDir) { throw "the copy $copyRel is not there. Nothing was changed." }
    if (Test-L2ResetLink $copyDir) { throw "$copyRel is a link (a junction or a symbolic link) - it is not used. Nothing was changed." }
    $flaw = Get-L2ResetFlaw $copyDir
    if ($flaw) { throw "the copy $copyRel is not whole: $flaw. Nothing was changed." }
    $misfit = Get-L2ResetMisfit $copyDir
    if ($misfit) { throw "the copy $copyRel cannot come back: $misfit. Nothing was changed." }
  }
  # Step 02 asks to import anew a database with the mark of an incomplete import - the launcher has nobody to answer, and -Reset, -Seal
  # would stop at that mark. A return that has begun goes on.
  $schemaAway = if ($copyDir) { Join-Path $copyDir 'setup_state\db_schema_incomplete.txt' } else { '' }
  if ((-not $resumed) -and (($schemaAway -and [IO.File]::Exists($schemaAway)) -or ($putBack -and [IO.File]::Exists($ResetSchema)))) {
    throw "the database of that world was itself not filled to the end (the mark of step 02 db_schema_incomplete.txt is with it) - it cannot be brought back from the launcher. Its files are whole, they lie in $(if ($copyDir) { Get-L2ResetShown $copyDir } else { 'their places' })$(if ($work) { '; make the new world to the end: setup\35_world_reset.bat' }). Nothing was changed."
  }
  # What a stopped run has written into copy.txt: used only when it is whole; without it only a world that just goes back to its place.
  $copyWhy = ''
  if ($copyDir -and ($resumed -or $putBack)) {
    $outThere = [IO.Directory]::Exists((Join-Path $copyDir 'out'))
    $copyWhy = Get-L2ResetKeysWhy $copyDir
    $outWhy = if ($copyWhy) { '' } else { Get-L2ResetOutWhy $copyDir ($resumed -and (($work.State -eq 'out') -or $outThere)) }
    if ($outWhy) { throw "the copy $(Get-L2ResetShown $copyDir): $outWhy (the parts now: $(Get-L2ResetWhere $copyDir)). Nothing was changed - tell the developers." }
    if ($copyWhy) {
      $oneDb = [IO.Directory]::Exists((Join-Path $copyDir 'db_data\mysql')) -ne [IO.Directory]::Exists((Join-Path $DbPaths.DataDir 'mysql'))
      if ($outThere -or ($resumed -and ($work.State -ne 'in')) -or (-not $oneDb)) { throw "the copy $(Get-L2ResetShown $copyDir): $copyWhy - which world is which cannot be told for sure (the parts now: $(Get-L2ResetWhere $copyDir)). Nothing was changed - tell the developers." }
      Log "  WARNING: $(Get-L2ResetShown $copyDir): $copyWhy - its files are only put back, their number is not checked"
    }
    $outPart = Join-Path $copyDir 'out'
    if ($outThere -and (Get-L2ResetKeysWhy $outPart) -and (Test-L2ResetFilled $outPart)) { throw "$(Get-L2ResetShown $outPart): $(Get-L2ResetKeysWhy $outPart), and a part of the present world is in it already (the parts now: $(Get-L2ResetWhere $copyDir)). Nothing was changed - tell the developers." }
  }
  $copyBots = @()
  if ($copyDir) {
    $copyBots = @(Get-L2ResetNames (Join-Path $copyDir 'aibots'))
    $copyLink = (Measure-L2ResetTree @($copyDir)).Link
    if ($copyLink) { throw "$(Get-L2ResetShown $copyLink) is a link (a junction or a symbolic link) - the copy is not used. Nothing was changed." }
  }
  if (($copyBots.Count -gt 0) -and (-not [IO.Directory]::Exists((Split-Path -Parent $ResetBots)))) { throw "there is no server\game\data - the server is not installed, the bots' files have nowhere to go. Run steps 01, 02 and 09 first. Nothing was changed." }
  Log "  the copy: $copyRel$(if ($resumed -or $putBack) { ' (a run that was stopped is finished)' })"

  Log "`n== 2. Stop the database =="
  $cleanStop = Stop-L2ResetDb

  Log "`n== 3. Set the present world aside =="
  $factsFile = if ($copyDir -and (-not $copyWhy)) { Join-Path $copyDir 'copy.txt' } else { '' }
  $stage = if ($resumed) { $work.State } elseif ($putBack) { 'in' } else { 'out' }
  if ($putBack) {
    Save-L2ResetMark 'return' $copyRel 'in'
    if ($factsFile) { Set-L2WorldKey $factsFile 'state' 'returning' }
    Log '  there is no new world yet - the old one is only put back'
  } elseif (-not $resumed) {
    # The name and the state for the present world are written while the copy is still whole; the mark next; "returning" last.
    $outWhole = (-not $work) -and [IO.Directory]::Exists((Join-Path $DbPaths.DataDir 'mysql'))
    Set-L2WorldKey $factsFile 'out_name' (New-L2ResetName)
    Set-L2WorldKey $factsFile 'out_state' $(if ($outWhole) { 'whole' } else { 'unfinished' })
    Save-L2ResetMark 'return' $copyRel 'out'
  }
  $outDir = if ($copyDir) { Join-Path $copyDir 'out' } else { '' }
  if ($stage -eq 'out') {
    Set-L2WorldKey $factsFile 'state' 'returning'
    $facts = Read-L2WorldKeys $factsFile
    $outFacts = Join-Path $outDir 'copy.txt'
    [void][IO.Directory]::CreateDirectory((Join-Path $outDir 'aibots'))
    if ((Get-L2ResetKeysWhy $outDir) -and (-not (Test-L2ResetFilled $outDir))) { Write-L2WorldKeys $outFacts (Get-L2ResetFacts $facts.out_name.Substring(6) 'moving' $cleanStop) }
    $dataWasThere = [IO.Directory]::Exists($DbPaths.DataDir)
    try {
      Save-L2ResetDbCounts $outDir
      Move-L2ResetDbOut $outDir $true
    } catch {
      $asideWhy = $_.Exception.Message
      if ($resumed -or (-not $dataWasThere) -or (-not [IO.Directory]::Exists($DbPaths.DataDir))) { throw }
      # Nothing has moved: the copy, the mark and the world are as before this run.
      Set-L2WorldKey $factsFile 'state' 'whole'
      if (Remove-L2ResetShell $outDir) { if ($work) { Save-L2ResetMark $work.Op $work.Copy $work.State } else { [IO.File]::Delete($ResetMarkFile) } }
      throw "$asideWhy. Nothing was changed."
    }
    Move-L2ResetBotsOut $outDir $copyBots
    Save-L2ResetMark 'return' $copyRel 'in'
    $stage = 'in'
  } elseif (-not $putBack) { Log '  done already' }

  Log "`n== 4. Put the copy back =="
  $facts = if ($factsFile) { Read-L2WorldKeys $factsFile } else { $null }
  $dataCameBack = $false
  if ($copyDir) {
    $dataCameBack = Move-L2ResetItem (Join-Path $copyDir 'db_data') $DbPaths.DataDir
    [void](Move-L2ResetItem (Join-Path $copyDir 'setup_state\db_schema_incomplete.txt') $ResetSchema $true)
    foreach ($botName in $copyBots) { [void](Move-L2ResetItem (Join-Path $copyDir "aibots\$botName") (Join-Path $ResetBots $botName)) }
  }
  # Step 32 -NewWorld may have been stopped in its middle (the mark creating): the database that is back is made to the end.
  $dbState = Get-L2LocalDbState $Root
  if ($dbState.State -ne 'ready') {
    $dbVersion = Get-L2LocalDbVersion $DbPaths.Program
    if (-not $dbVersion) { $dbVersion = if ($facts -and $facts.mariadb) { $facts.mariadb } else { $dbState.Version } }
    $markText = ConvertTo-Json -InputObject ([ordered]@{ format = 1; state = 'ready'; version = $dbVersion; time = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ', [Globalization.CultureInfo]::InvariantCulture) }) -Depth 4
    Write-L2WorldKeys $DbPaths.Mark @($markText)
    Log '  database\local_db.json: ready'
  }

  Log "`n== 5. Check the world =="
  if (-not [IO.Directory]::Exists((Join-Path $DbPaths.DataDir 'mysql'))) { throw 'database\data has no system folder mysql after the return - nothing was deleted, tell the developers' }
  # Counted when it came back now: one that never left (a -Reset stopped before its first move) may have worked since it was counted.
  if ($dataCameBack -and $facts.db_files) {
    $dbSum = Measure-L2ResetTree @($DbPaths.DataDir)
    if (("$($dbSum.Files)" -ne $facts.db_files) -or ("$($dbSum.Bytes)" -ne $facts.db_bytes)) { throw "database\data has $($dbSum.Files) files, $($dbSum.Bytes) bytes after the return, $($facts.db_files), $($facts.db_bytes) expected - nothing was deleted, tell the developers" }
    Log "  the database: $($dbSum.Files) files, $($dbSum.Bytes) bytes"
  }
  # The present world gets its own folder: one rename, after its state is written.
  $markCopy = $copyRel
  if ($facts -and $facts.out_name) {
    $newCopy = Join-Path $ResetBackup $facts.out_name
    if ([IO.Directory]::Exists($outDir)) {
      if (Test-L2ResetFilled $outDir) {
        Set-L2WorldKey (Join-Path $outDir 'copy.txt') 'state' $facts.out_state
        [void](Move-L2ResetItem $outDir $newCopy)
      }
    }
    if ([IO.Directory]::Exists($newCopy)) { $markCopy = "backup\$($facts.out_name)"; Log "  the world that was here: $markCopy (state=$($facts.out_state))" }
  }
  Save-L2ResetMark 'return' $markCopy 'database'
  if (-not (Remove-L2ResetShell $copyDir)) { Log "WARNING: $(Get-L2ResetShown $copyDir) is not empty after the return - it is left as it is." }
  return "the earlier world is back in its place - next: step 02, this step with -Seal"
}

# Did step 02 finish after the moves of this work: '' - yes, else why not.
function Get-L2ResetStep02Flaw {
  param()
  $schemaLog = Join-Path $PSScriptRoot 'logs\02_database.log'
  if (-not [IO.File]::Exists($schemaLog)) { return 'step 02 has not run yet' }
  $reader = New-Object IO.StreamReader((New-Object IO.FileStream($schemaLog, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)))
  try { $schemaText = $reader.ReadToEnd() } finally { $reader.Dispose() }
  if (($schemaText -notmatch '(?m)^SETUP 02 FINISHED') -or ($schemaText -match '(?m)^SETUP 02 FAILED')) { return 'step 02 did not finish (setup\logs\02_database.log)' }
  $markMoment = [IO.File]::GetLastWriteTimeUtc($ResetMarkFile)
  # A mark of the future (the clock was moved back): the times say nothing.
  if (($markMoment -le [DateTime]::UtcNow.AddMinutes(5)) -and ([IO.File]::GetLastWriteTimeUtc($schemaLog) -lt $markMoment)) { return 'step 02 has not run since the world was changed' }
  return ''
}

# A copy folder deleted: first the name .gone (never a copy that looks whole), then the files; a link inside - it is left.
function Remove-L2ResetCopy {
  param([string]$CopyDir)
  $shownCopy = Get-L2ResetShown $CopyDir
  try {
    $copyLink = (Measure-L2ResetTree @($CopyDir)).Link
    if ($copyLink) { Log "WARNING: $shownCopy is not deleted: $(Get-L2ResetShown $copyLink) is a link."; return }
    $goneDir = $CopyDir
    if ($CopyDir -notmatch '\.gone$') { $goneDir = "$CopyDir.gone"; [void](Move-L2ResetItem $CopyDir $goneDir) }
    foreach ($oldFile in [IO.Directory]::GetFiles($goneDir, '*', [IO.SearchOption]::AllDirectories)) {
      if (([IO.File]::GetAttributes($oldFile) -band [IO.FileAttributes]::ReadOnly) -ne 0) { [IO.File]::SetAttributes($oldFile, [IO.FileAttributes]::Normal) }
    }
    [IO.Directory]::Delete($goneDir, $true)
    Log "  deleted: $shownCopy"
  } catch { Log "WARNING: $shownCopy could not be deleted ($($_.Exception.GetBaseException().Message.Trim())) - the next run of this kind deletes it, or delete it by hand." }
}

function Invoke-L2ResetSeal {
  param()
  Log "`n== 1. Checks =="
  $work = Read-L2ResetMark
  $keepDir = ''
  $mayDelete = $false
  $keepHalf = $false
  if ($work) {
    if ($work.State -ne 'database') { throw "the move of the world is not finished (state=$($work.State)) - run this step with -$($work.Op) again. Nothing was changed." }
    $dbState = Get-L2LocalDbState $Root
    if ((-not $dbState) -or ($dbState.State -ne 'ready')) { throw 'the database is not ready (database\local_db.json) - finish the steps 32 and 02 first. Nothing was changed.' }
    if ((-not [IO.Directory]::Exists($DbPaths.GameDb)) -or (-not [IO.Directory]::Exists((Join-Path $DbPaths.DataDir 'mysql')))) { throw 'the database of the game is not in database\data - finish the steps 32 and 02 first. Nothing was changed.' }
    if ([IO.File]::Exists($ResetSchema)) { throw 'the import of the database is not complete (server\setup_state\db_schema_incomplete.txt) - run step 02 again. Nothing was changed.' }
    $stepFlaw = Get-L2ResetStep02Flaw
    if ($stepFlaw) { throw "$stepFlaw - run setup\02_database.bat first. Nothing was changed." }
    $keepDir = Join-Path $Root $work.Copy
    if (Test-L2ResetLink $ResetBackup) { throw 'backup is a link (a junction or a symbolic link) - nothing in it is deleted. Nothing was changed.' }
    $flaw = if ([IO.Directory]::Exists($keepDir)) { Get-L2ResetFlaw $keepDir } else { 'it is not there' }
    if ($flaw -and ($work.Op -eq 'reset')) { throw "the copy of the old world $($work.Copy) is not whole: $flaw. Nothing was changed - tell the developers." }
    $mayDelete = -not $flaw
    $keepHalf = $mayDelete -and (Test-L2ResetHalf $keepDir)
    Log "  the database is ready, step 02 finished$(if ($mayDelete) { "; the copy $($work.Copy) is whole" } else { '; no new whole copy - the earlier ones stay' })"
  } else { Log '  no unfinished work' }

  Log "`n== 2. The last copy =="
  if (-not (Test-L2ResetLink $ResetBackup)) {
    Clear-L2ResetShells
    foreach ($copyName in @(Get-L2ResetNames $ResetBackup | Where-Object { $_ -match '^reset_\d{8}_\d{6}(\.part|\.gone)?$' })) {
      $otherDir = Join-Path $ResetBackup $copyName
      if (($otherDir -ieq $keepDir) -or (-not [IO.Directory]::Exists($otherDir))) { continue }
      if ($copyName -like '*.gone') { Remove-L2ResetCopy $otherDir; continue }
      $otherState = (Read-L2WorldKeys (Join-Path $otherDir 'copy.txt')).state
      if (-not $mayDelete) { continue }
      # The only world that can come back is not given away for one that cannot.
      if ($keepHalf -and ($otherState -eq 'whole') -and (-not (Test-L2ResetHalf $otherDir))) { Log "  backup\$copyName stays: the new copy cannot come back (its database was never filled to the end), this one can"; continue }
      if (($copyName -notlike '*.part') -and (@('whole', 'unfinished') -contains $otherState)) { Remove-L2ResetCopy $otherDir }
      else { Log "WARNING: backup\$copyName is left: a move stopped in it (state=$otherState) and its mark is gone - look into it before you delete it." }
    }
  }
  if (-not $work) { return 'nothing to finish' }
  [IO.File]::Delete($ResetMarkFile)
  Log '  the mark of the unfinished work is removed'
  if ($mayDelete) { return "done; the last copy is $($work.Copy)" }
  return 'done'
}

# The lock first, before the log: a second run must not start the log of the running one anew.
$modeName = if ($Reset) { 'Reset' } elseif ($Return) { 'Return' } else { 'Seal' }
$libFile = Join-Path $PSScriptRoot '32_local_db_lib.ps1'
$worldFile = Join-Path $PSScriptRoot '23_world.ps1'
foreach ($needFile in $libFile, $worldFile) {
  if (-not [IO.File]::Exists($needFile)) { Write-Host "`nSETUP 35 FAILED: $needFile is not next to this step - the setup folder is incomplete; take the whole folder again (setup\23_update.bat). Nothing was changed."; exit 1 }
}
. $libFile
. $worldFile
$L2LocalDbNote = { param($noteLine) Log "  $noteLine" }
$DbPaths = Get-L2LocalDbPaths $Root
$resetLock = Enter-L2LocalDbLock $ResetLockFile "step 35 PID $PID"
if (-not $resetLock) {
  Write-Host "`nSETUP 35 FAILED: $(if ((Test-L2LocalDbLock $ResetLockFile).Held) { 'step 35 runs already (setup\logs\35_world_reset.lock is held) - wait until it ends' } else { "the lock $ResetLockFile cannot be opened" }). Nothing was changed."
  exit 1
}
$dbLockTry = $null
try {
  Write-L2ResetLog "35_world_reset -$modeName $(Get-Date)`r`n" $true 20
  if (@($Reset, $Return, $Seal | Where-Object { $_ }).Count -ne 1) { throw 'give exactly one of -Reset, -Return, -Seal. Nothing was changed.' }
  $dbLockTry = Open-L2LocalDbLock (Get-L2LocalDbLockPath $Root) "step 35 PID $PID"
  if (-not $dbLockTry.Lock) { throw "$($dbLockTry.Why), then run this step again. Nothing was changed." }
  $doneText = if ($Reset) { Invoke-L2ResetAside } elseif ($Return) { Invoke-L2ResetReturn } else { Invoke-L2ResetSeal }
  Write-L2ResetEnd "`nSETUP 35 FINISHED: $doneText"
} catch {
  $reasonText = $_.Exception.Message -replace '\s*[\r\n]+\s*', ' '
  Write-L2ResetEnd "`nSETUP 35 FAILED: $reasonText"
  exit 1
} finally {
  if ($dbLockTry -and $dbLockTry.Lock) { $dbLockTry.Lock.Dispose() }
  $resetLock.Dispose()
}
