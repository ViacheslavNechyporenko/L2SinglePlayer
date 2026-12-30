# Step 32 (24.12, owner's quiz "Launcher, local database"; the architect's note, trigger 5; the spike P0 on the real programs): a local
# MariaDB in this game folder instead of the database of the system - the program in tools\mariadb, the data in database\. For a folder
# that is set up from scratch and often removed; a folder that already uses the database of the system (step 02 finished) is left
# alone (moving the world between databases comes later). The database of the game and the user l2bot are made by step 02, not here.
#  The layout and the shared functions - setup\32_local_db_lib.ps1 (dot-sourced; it is the only place that knows the paths).
#   tools\mariadb\            - the pinned ZIP of MariaDB 12.3.4 (archive.mariadb.org), without *.pdb and include\
#   database\my.ini           - [mysqld] datadir, port, bind-address=127.0.0.1, log-error, log_warnings; [client] port. Never a
#                               password; no plugin-dir. Its paths lead into <root>\database\ - a copied or moved game folder gets
#                               them written anew by this step (the same port; the data are not touched).
#   database\data\            - the data folder (mariadb-install-db, never with --service or --password)
#   database\logs\mariadb.err - the error log of the database
#   database\local_db.json    - the mark: format 1, state creating | ready, version, time; written by this step only, atomically
#   setup\logs\32_local_db_state.json - the record "made by this step" of tools\mariadb (as step 28: version, SHA-256 of the archive,
#                               the print of bin\mariadbd.exe). Unlike step 28 the folder is written relative to the game folder
#                               (tools\mariadb) and the print is "<length>|<LastWriteTimeUtc ticks>" without the creation time: a
#                               copied or moved game folder (another drive too) keeps both, so it is not "not made by this step".
#  One run at a time: setup\logs\32_local_db.lock (the lock of steps 23 / 28: held open for the whole run; a second run says so on the
#  screen only and exits 1). The log starts anew after the lock: setup\logs\32_local_db.log. 24.12 (the review of P1b): the lock of
#  every run that starts or stops the local database of the folder (steps 02 / 05, -Start / -Stop, the keeper) - a held one is refused
#  the same way, its holder named by the token.
#  The install, in this order:
#   1. Refusals before anything is changed: the path of the folder (the rule of step 01 - no space, English letters only, not in
#      Program Files); 32-bit Windows; a Login / Game server of this folder runs or may run (the rule of the library: java of
#      <root>\tools\ with LoginServer.jar / GameServer.jar, or a java whose path cannot be read - not one of the session 0, 25.12; a
#      list that cannot be read is a refusal too); the folder already on the database of the system (step 02 finished, or server\game\config\Database.ini says Login = l2bot -
#      only that line is read) with no mark or with a mark creating; no mark and database\ is there and not empty (only
#      local_db.json.tmp - the rest of a run stopped while writing the mark - is deleted, and the step goes on); a mark that cannot be
#      read; a mark that is not ready and an own mariadbd of this folder runs (a run that was stopped - 32_local_db_stop.bat stops it); a
#      mark creating and database\data holds the database of the game (l2jmobiusinterlude) - nothing is deleted then, ever.
#   2. The program, unless the record and the print say it is there: the pinned archive into backup\mariadb\*.part (30.12: by curl.exe of
#      Windows, setup\36_download_lib.ps1; a .part that is there is gone on with, a failed download keeps it), its size and SHA-256,
#      every name checked (one folder mariadb-12.3.4-winx64/, nothing leads outside), unpacked without *.pdb and include\ into
#      backup\mariadb\*.unpack, bin\mariadbd.exe --version must say "Ver 12.3.4-MariaDB", the folder renamed to tools\mariadb, the record
#      written, the archive deleted. tools\mariadb that answers the pinned version without a record (a run stopped after the move) is
#      adopted; one made by this step that does not answer is renamed aside (backup\mariadb\broken_<time>); another one - a refusal.
#   3. A mark ready - FINISHED here (whether the database runs or sleeps); the data are never touched again. Paths of my.ini that lead
#      outside <root>\database\ (the folder was copied or moved) - my.ini is written anew with the same port first. 25.12 (owner's quiz):
#      also when my.ini is not there or has no port / datadir in [mysqld] - the port: the one of my.ini, else the one of the URL line of
#      server\game\config\Database.ini (127.0.0.1 / localhost, a port of point 4; only that line is used), else a free one. The database
#      runs - a refusal. On every run: that URL line names another port or address than my.ini - a WARNING and the word to run step 02 in
#      the end line. Then run\login.bat and run\game.bat (step 02 writes them): the full path of the Java of another folder
#      (\tools\jdk-27*\bin\java.exe) is replaced by the one of this folder; no JDK here - a refusal, the files stay.
#      A mark ready without database\data\mysql (a copy not made to the end) is refused in point 1, before anything is changed.
#   4. The port: the first free one of 3316..3325 (nothing listens on it, any address; read from the table of Windows, no connection).
#   5. The mark creating; database\, database\logs\, database\my.ini; a data folder of a run that was stopped is removed first.
#   6. mariadb-install-db --datadir=<root>\database\data --port=<port> (database\ is there before); the my.ini it writes into the data
#      folder (plugin-dir of the folder it was unpacked to) is deleted.
#   7. Root: the database started once without the network (--skip-networking --enable-named-pipe --socket=<random>, a hidden window) -
#      the TCP port is never open with a root without a password; through the standard input of mariadb.exe: ALTER USER of root
#      (localhost, 127.0.0.1, ::1) to a random password of 24 letters, DROP USER of the other root accounts and the anonymous ones, DROP
#      DATABASE test; stopped over the pipe with that password (MYSQL_PWD of mariadb-admin only); the password is forgotten - it is never
#      written to a file, the log or a command line. Step 02 makes its own root password later (New-L2LocalDbRoot of the library).
#   8. The mark ready; the version, the port and the path into the log.
#  -Undo: only tools\mariadb this step made (the record and the print of bin\mariadbd.exe); refused while an own mariadbd or a Login /
#  Game server of this folder runs (or may run). The folder is renamed aside to backup\mariadb\removed_<time> first, then deleted, then
#  the record; then what this step left in backup\mariadb (its archive, *.part, *.unpack, broken_* and removed_* folders - each
#  named in the log). database\ is never touched (a mark ready without the program - the next run puts only the program back).
#  -NewWorld (28.12, ADR-2011): a new data folder although the mark says ready - only between -Reset and -Seal of step 35: its mark
#  setup\logs\35_world_reset_pending.txt says op=reset, state=database, and database\data\mysql is not there (step 35 has renamed the
#  data folder away; a data folder with anything in it is never deleted at the mark ready). The same port, my.ini stays when it is in
#  order. A run that was stopped (the mark creating) - the same key again, although step 02 finished here before; the new data folder made
#  already by an earlier run with the key - as without the key.
# For the harness (tools\setup_test\LocalDbStepTest.ps1): -ArchiveUrl / -ArchiveSha256 / -ArchiveBytes, -ArchiveDir, -StateFile,
# -LogFile, -LockFile, -PortFirst / -PortLast, -StartTimeoutSec, -Assume32Bit (the refusal of 32-bit Windows).
# Log: setup\logs\32_local_db.log.
param([switch]$Undo, [switch]$NewWorld,
  [string]$ArchiveUrl = 'https://archive.mariadb.org/mariadb-12.3.4/winx64-packages/mariadb-12.3.4-winx64.zip',
  [string]$ArchiveSha256 = '178020ae8ff7d0caf77b5a3ad7e33e574e13001352d31b02503f97224e4b1f77',
  [long]$ArchiveBytes = 106623921, [string]$ArchiveDir = '', [string]$StateFile = '', [string]$LogFile = '', [string]$LockFile = '',
  [int]$PortFirst = 3316, [int]$PortLast = 3325, [int]$StartTimeoutSec = 60, [switch]$Assume32Bit)
$ErrorActionPreference = 'Stop'

# The step lock (the same two functions as in setup\23_update.ps1 and 28_git.ps1): the holder keeps the file open for writing and lets
# others only read it - a second holder is refused, the token inside can be read. A killed holder frees the lock by itself.
function Enter-L2StepLock {
  param($LockPath, [string]$Token)
  $stream = $null
  try { $stream = New-Object IO.FileStream($LockPath, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read) }
  catch { return $null }
  try {
    $bytes = [Text.Encoding]::ASCII.GetBytes("$Token")
    $stream.SetLength(0)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
  } catch { $stream.Dispose(); return $null }
  return $stream
}

function Test-L2StepLock {
  param($LockPath)
  $state = @{ Held = $false; Token = '' }
  $probe = $null
  # 10.12 (ADR-0072): no typed catch - once PS 5.1 compiles this function it stops unwrapping the error of New-Object (a held lock read as free).
  try { $probe = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None) }
  catch {
    $failure = $_.Exception
    while ((($failure -is [Management.Automation.RuntimeException]) -or ($failure -is [Reflection.TargetInvocationException])) -and $failure.InnerException) { $failure = $failure.InnerException }
    if (($failure -is [IO.FileNotFoundException]) -or ($failure -is [IO.DirectoryNotFoundException])) { return $state }
    if ($failure -is [IO.IOException]) { $state.Held = $true } else { return $state }
  }
  finally { if ($probe) { $probe.Dispose() } }
  if (-not $state.Held) { return $state }
  try {
    $reader = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try {
      $buffer = New-Object byte[] 256
      $count = $reader.Read($buffer, 0, $buffer.Length)
      $state.Token = [Text.Encoding]::ASCII.GetString($buffer, 0, $count).Trim()
    } finally { $reader.Dispose() }
  } catch { }
  return $state
}

# One run at a time: the lock first, before the log - a second run must not start the log of the running one anew. 24.12 (the review of
# P1b): the same lock is held by every run that starts or stops the local database of this folder (steps 02 / 05, -Start / -Stop of
# 32_local_db_run.ps1, the keeper for its stop - setup\32_local_db_lib.ps1); the token "step 32 PID <n>" names this step to them, theirs
# name them here. A few tries for 2 s: the keeper looks at the lock every second (alone on the file for a moment) - that is no holder.
if (-not $LockFile) {
  $LockFile = Join-Path $PSScriptRoot 'logs\32_local_db.lock'
}
$stepLock = $null
$lockUntil = (Get-Date).AddSeconds(2)
while (-not $stepLock) {
  try {
    [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LockFile))
    $stepLock = Enter-L2StepLock $LockFile "step 32 PID $PID"
  } catch { $stepLock = $null }
  if ($stepLock -or ((Get-Date) -ge $lockUntil)) { break }
  Start-Sleep -Milliseconds 100
}
if (-not $stepLock) {
  $lockState = Test-L2StepLock $LockFile
  $reason = if ($lockState.Held) { "$(if ($lockState.Token) { $lockState.Token } else { 'another run' }) works with the local database of this folder (the lock $LockFile is held) - wait until it ends, then run this step again. Nothing was changed." } else { "the lock $LockFile cannot be opened. Nothing was changed." }
  if ($Undo) { Write-Host "`nSETUP 32 UNDO FAILED: $reason" } else { Write-Host "`nSETUP 32 FAILED: $reason" }
  exit 1
}

# The log starts anew before anything else; a log that cannot be started - the end line on the screen only, exit 1.
if (-not $LogFile) {
  $LogFile = Join-Path $PSScriptRoot 'logs\32_local_db.log'
}
try {
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $LogFile) | Out-Null
  Set-Content -LiteralPath $LogFile -Value "32_local_db $(Get-Date)" -Encoding UTF8
} catch {
  $reason = "the log $LogFile cannot be started - $($_.Exception.Message)"
  if ($Undo) { Write-Host "`nSETUP 32 UNDO FAILED: $reason" } else { Write-Host "`nSETUP 32 FAILED: $reason" }
  exit 1
}

function Log { param($Message) Write-Host $Message; Add-Content -LiteralPath $LogFile -Value $Message -Encoding UTF8 }
# The notes of the library go into this log.
$L2LocalDbNote = { param($noteLine) Log $noteLine }

# A path from the project folder when it is inside it, else the full path.
function Get-L2LocalDbShown {
  param([string]$FullPath)
  if ($FullPath.StartsWith($Root + '\', [StringComparison]::OrdinalIgnoreCase)) { return $FullPath.Substring($Root.Length + 1) }
  return $FullPath
}

# The print of a file: "<length>|<LastWriteTimeUtc ticks>"; '' - no file. No creation time (unlike step 28): a copy of the game folder
# (Explorer, robocopy, another drive) gets new creation times and keeps the times of writing.
function Get-L2LocalDbFilePrint {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return '' }
  $fileInfo = New-Object IO.FileInfo($FilePath)
  return "$($fileInfo.Length)|$($fileInfo.LastWriteTimeUtc.Ticks)"
}

# A JSON file written atomically: a temporary file next to it, then replaced.
function Save-L2LocalDbJson {
  param([string]$JsonPath, $JsonTable)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($JsonPath))
  $temp = $JsonPath + '.tmp'
  [IO.File]::WriteAllText($temp, (ConvertTo-Json -InputObject $JsonTable -Depth 4), (New-Object System.Text.UTF8Encoding($false)))
  if ([IO.File]::Exists($JsonPath)) { [IO.File]::Replace($temp, $JsonPath, [NullString]::Value) } else { [IO.File]::Move($temp, $JsonPath) }
}

function Get-L2LocalDbUtcText {
  param()
  return (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ', [Globalization.CultureInfo]::InvariantCulture)
}

# The mark of the local database (database\local_db.json); step 35 writes it too, for a world it brings back. The version in it is the one
# of the program that stands in tools\mariadb now (28.12, ADR-2011: a program made by an earlier step may stay), not the pinned one.
function Write-L2LocalDbMark {
  param([string]$MarkState)
  $standsVersion = Get-L2LocalDbVersion $DbPaths.Program
  if (-not $standsVersion) { $standsVersion = $PinnedVersion }
  Save-L2LocalDbJson $DbPaths.Mark ([ordered]@{ format = 1; state = $MarkState; version = $standsVersion; time = (Get-L2LocalDbUtcText) })
  Log "Mark: $(Get-L2LocalDbShown $DbPaths.Mark) - $MarkState"
}

# The record of this step: @{ Why; Data }. Why '' - read and checked; 'none' - no file; otherwise why it cannot be used.
function Read-L2LocalDbRecord {
  param()
  $read = @{ Why = ''; Data = $null }
  if (-not [IO.File]::Exists($StateFile)) { $read.Why = 'none'; return $read }
  try {
    $recordText = (New-Object System.Text.UTF8Encoding($false, $true)).GetString([IO.File]::ReadAllBytes($StateFile)).TrimStart([char]0xFEFF)
    $data = ConvertFrom-Json $recordText
  } catch { $read.Why = "it cannot be read: $($_.Exception.Message)"; return $read }
  if ($data -isnot [Management.Automation.PSCustomObject]) { $read.Why = 'not a JSON object'; return $read }
  $damaged = ''
  if ($data.format -ne 1) { $damaged = "format '$($data.format)', 1 expected" }
  elseif ([string]$data.kind -ne 'mariadb') { $damaged = "kind '$($data.kind)', mariadb expected" }
  elseif ([string]$data.version -notmatch '^\d+\.\d+\.\d+$') { $damaged = "version '$($data.version)'" }
  elseif ([string]$data.sha256 -notmatch '^[0-9a-f]{64}$') { $damaged = "sha256 '$($data.sha256)' is not 64 hex digits" }
  elseif ([string]$data.daemon_print -notmatch '^\d+\|\d+$') { $damaged = "daemon_print '$($data.daemon_print)'" }
  elseif (-not ([string]$data.target_dir)) { $damaged = 'no target_dir' }
  elseif ([string]$data.target_dir -ine $ProgramRel) { $damaged = "target_dir '$($data.target_dir)', $ProgramRel expected (a folder relative to the game folder)" }
  if ($damaged) { $read.Why = "it is damaged: $damaged"; return $read }
  $read.Data = $data
  return $read
}

function Write-L2LocalDbRecord {
  param()
  $table = [ordered]@{ format = 1; kind = 'mariadb'; version = $PinnedVersion; archive = $ArchiveName; sha256 = $ArchiveSha256.ToLowerInvariant(); url = $ArchiveUrl
    target_dir = $ProgramRel; daemon_print = (Get-L2LocalDbFilePrint $DbPaths.Daemon); made_utc = (Get-L2LocalDbUtcText) }
  Save-L2LocalDbJson $StateFile $table
  Log "Record: $(Get-L2LocalDbShown $StateFile) (print of bin\mariadbd.exe $($table.daemon_print))"
}

# Is tools\mariadb the one the record names (a record read by Read-L2LocalDbRecord names only tools\mariadb of this game folder), with
# the print of its bin\mariadbd.exe now ($WithPrint).
function Test-L2LocalDbOurs {
  param($RecordRead, [bool]$WithPrint)
  if (-not $RecordRead.Data) { return $false }
  if ([string]$RecordRead.Data.target_dir -ine $ProgramRel) { return $false }
  if (-not $WithPrint) { return $true }
  return ((Get-L2LocalDbFilePrint $DbPaths.Daemon) -ceq [string]$RecordRead.Data.daemon_print)
}

# The archive at $ArchiveFile, checked (its size and SHA-256): the one that is there, else it is downloaded to <file>.part and renamed after
# the check; a wrong one is deleted and downloaded anew. Everything of the library stays inside this function; it writes to the log of
# this step.
function Get-L2LocalDbArchive {
  param()
  $downloadLib = Join-Path $PSScriptRoot '36_download_lib.ps1'
  if (-not [IO.File]::Exists($downloadLib)) { throw 'setup\36_download_lib.ps1 was not found - the setup folder is not whole, update the project. Nothing was downloaded.' }
  . $downloadLib
  # Without it a killed step would take the mariadbd it has started along (Set-L2LocalDbRootLocked), in the middle of its writing.
  Initialize-Children -stepStays
  $archivePin = @{ Name = $ArchiveName; Urls = @(([Uri]$ArchiveUrl).AbsoluteUri); Size = $ArchiveBytes; Sha = $ArchiveSha256.ToLowerInvariant() }
  [void][IO.Directory]::CreateDirectory($ArchiveDir)
  $readyFile = Find-Archive $archivePin '' '' $ArchiveFile
  $toGet = if ($readyFile) { [long]0 } else { Get-DownloadLeft $archivePin $ArchiveFile }
  Assert-Space ($toGet + $UnpackedBytes)
  if (-not $readyFile) {
    try { Get-PinnedFile $archivePin $ArchiveFile '' } catch { throw "$($_.Exception.Message) Nothing was unpacked." }
  }
  Log "Archive: $(Get-L2LocalDbShown $ArchiveFile), $ArchiveBytes bytes, SHA-256 $($archivePin.Sha) (pinned)"
}

# The archive unpacked into $Staging: every name checked first (inside the one folder $TopName/, a relative path without a drive and
# without '..', its full path under $Staging) - one bad name and nothing is written; *.pdb and include\ are left out. The number of files.
function Expand-L2LocalDbArchive {
  param()
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  $zip = [IO.Compression.ZipFile]::OpenRead($ArchiveFile)
  try {
    $plan = @()
    $leftOut = 0
    foreach ($entry in $zip.Entries) {
      $entryName = [string]$entry.FullName
      $relName = $entryName.Replace('/', '\')
      $bad = (-not $relName) -or $relName.StartsWith('\') -or $relName.Contains(':') -or (@($relName.Split('\') | Where-Object { $_ -eq '..' }).Count -gt 0)
      $entryFull = ''
      if (-not $bad) {
        try { $entryFull = [IO.Path]::GetFullPath([IO.Path]::Combine($Staging, $relName)) } catch { $bad = $true }
      }
      if ((-not $bad) -and (-not $entryFull.StartsWith($Staging + '\', [StringComparison]::OrdinalIgnoreCase))) { $bad = $true }
      if ($bad) { throw "the archive $ArchiveName has the entry '$entryName' that leads outside the folder it is unpacked to - nothing was unpacked, tools\mariadb was not made. Tell the developers." }
      if (-not $relName.StartsWith($TopName + '\', [StringComparison]::OrdinalIgnoreCase)) { throw "the archive $ArchiveName has the entry '$entryName' outside its folder $TopName/ - nothing was unpacked, tools\mariadb was not made. Tell the developers." }
      $inner = $relName.Substring($TopName.Length + 1)
      if ($inner.StartsWith('include\', [StringComparison]::OrdinalIgnoreCase) -or ($inner -ieq 'include') -or $inner.EndsWith('.pdb', [StringComparison]::OrdinalIgnoreCase)) { $leftOut++; continue }
      $plan += ,@($entry, $entryFull, $relName.EndsWith('\'))
    }
    [void][IO.Directory]::CreateDirectory($Staging)
    $fileCount = 0
    foreach ($item in $plan) {
      if ($item[2]) { [void][IO.Directory]::CreateDirectory($item[1]); continue }
      [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($item[1]))
      [IO.Compression.ZipFileExtensions]::ExtractToFile($item[0], $item[1], $false)
      $fileCount++
    }
    Log "Left out $leftOut entries (*.pdb, include\)"
    return $fileCount
  } finally { $zip.Dispose() }
}

# A folder of this step's own under $ArchiveDir removed (a staging folder) - nothing outside $ArchiveDir is ever removed here.
function Remove-L2LocalDbOwnDir {
  param([string]$Folder)
  if (-not $Folder.StartsWith($ArchiveDir + '\', [StringComparison]::OrdinalIgnoreCase)) { throw "internal: $Folder is not under $ArchiveDir - not removed" }
  if ([IO.Directory]::Exists($Folder)) { Remove-Item -LiteralPath $Folder -Recurse -Force }
}

# A folder renamed (same volume). A program of it that has just run (--version) or a virus scanner may hold its files for a moment -
# a refused rename is tried again for at most $WaitSec; still refused - the error of the last try.
function Move-L2LocalDbFolder {
  param([string]$FromDir, [string]$ToDir, [int]$WaitSec = 15)
  $until = (Get-Date).AddSeconds($WaitSec)
  $noted = $false
  while ($true) {
    try { [IO.Directory]::Move($FromDir, $ToDir); return }
    catch {
      $moveError = $_.Exception.GetBaseException()
      if ((-not (($moveError -is [UnauthorizedAccessException]) -or ($moveError -is [IO.IOException]))) -or ((Get-Date) -gt $until)) { throw }
      if (-not $noted) { Log "$(Get-L2LocalDbShown $FromDir) is held for a moment ($($moveError.Message.Trim())) - trying again for at most $WaitSec s"; $noted = $true }
      Start-Sleep -Milliseconds 500
    }
  }
}

# The folder renamed to backup\mariadb\<Prefix>_<time> (same volume: a rename; a file held longer makes it fail). The new path.
function Move-L2LocalDbAside {
  param([string]$Folder, [string]$Prefix)
  [void][IO.Directory]::CreateDirectory($ArchiveDir)
  $aside = Join-Path $ArchiveDir ("$Prefix" + '_' + (Get-Date).ToString('yyyyMMdd_HHmmss_fff', [Globalization.CultureInfo]::InvariantCulture))
  Move-L2LocalDbFolder $Folder $aside
  return $aside
}

# The rest of a run that was stopped when the program is in place already: the unpack folder, the download, the archive.
function Remove-L2LocalDbLeftArchive {
  param()
  if ([IO.Directory]::Exists($Staging)) {
    try { Remove-L2LocalDbOwnDir $Staging; Log "Deleted $(Get-L2LocalDbShown $Staging) left by a run that was stopped" }
    catch { Log "WARNING: $(Get-L2LocalDbShown $Staging) left by a run that was stopped could not be deleted ($($_.Exception.Message)) - delete it by hand." }
  }
  $partFile = $ArchiveFile + '.part'
  if ([IO.File]::Exists($partFile)) {
    try { [IO.File]::Delete($partFile); Log "Deleted $(Get-L2LocalDbShown $partFile) left by a run that was stopped" }
    catch { Log "WARNING: $(Get-L2LocalDbShown $partFile) left by a run that was stopped could not be deleted ($($_.Exception.Message)) - delete it by hand." }
  }
  if (-not [IO.File]::Exists($ArchiveFile)) { return }
  try {
    [IO.File]::Delete($ArchiveFile)
    Log "Deleted the archive $(Get-L2LocalDbShown $ArchiveFile) left by a run that was stopped"
  } catch { Log "WARNING: the archive $(Get-L2LocalDbShown $ArchiveFile) left by a run that was stopped could not be deleted ($($_.Exception.Message)) - delete it by hand." }
}

# The program: there already (the record and the print), adopted, or downloaded and unpacked. A text for the log.
function Install-L2LocalDbProgram {
  param()
  $shownState = Get-L2LocalDbShown $StateFile
  $shownTarget = Get-L2LocalDbShown $DbPaths.Program
  $record = Read-L2LocalDbRecord
  if ($record.Why -and ($record.Why -ne 'none')) { throw "the record of step 32 ($shownState) cannot be used: $($record.Why). Nothing was changed - if step 32 made no $shownTarget here, remove that file and run this step again." }
  if ([IO.Directory]::Exists($DbPaths.Program)) {
    if (Test-L2LocalDbOurs $record $true) {
      Remove-L2LocalDbLeftArchive
      return "the program $shownTarget made by this step is there"
    }
    $haveVersion = Get-L2LocalDbVersion $DbPaths.Program
    if ((-not $record.Data) -and ($haveVersion -eq $PinnedVersion)) {
      Log "$shownTarget\bin\mariadbd.exe answers $haveVersion and there is no record of this step - a run that was stopped after the move; the record is written now."
      Write-L2LocalDbRecord
      Remove-L2LocalDbLeftArchive
      return "the program $shownTarget ($haveVersion) is there (the record of this step written)"
    }
    if (@([IO.Directory]::GetFileSystemEntries($DbPaths.Program)).Count -eq 0) {
      [IO.Directory]::Delete($DbPaths.Program)
      Log "Removed the empty folder $shownTarget"
    } elseif (Test-L2LocalDbOurs $record $false) {
      $aside = Move-L2LocalDbAside $DbPaths.Program 'broken'
      Log "$shownTarget (made by this step) is there, but its bin\mariadbd.exe is not the one of the record - it was renamed to $(Get-L2LocalDbShown $aside) (delete it when you like) and the program is unpacked anew."
    } else {
      throw "$($DbPaths.Program) is there and was not made by this step (no record of step 32 for it$(if ($haveVersion) { "; it answers $haveVersion" })) - nothing was deleted. Rename or remove that folder yourself, then run this step again."
    }
  }
  Get-L2LocalDbArchive
  if ([IO.Directory]::Exists($Staging)) {
    Log "$(Get-L2LocalDbShown $Staging) is there - left by a run that was stopped; it is removed and the archive unpacked anew."
    Remove-L2LocalDbOwnDir $Staging
  }
  $unpackWatch = [Diagnostics.Stopwatch]::StartNew()
  try { $fileCount = Expand-L2LocalDbArchive }
  catch { Remove-L2LocalDbOwnDir $Staging; throw }
  Log "Unpacked $fileCount files into $(Get-L2LocalDbShown $Staging) ($([Math]::Round($unpackWatch.Elapsed.TotalSeconds, 1)) s)"
  $stagedProgram = Join-Path $Staging $TopName
  $stagedVersion = Get-L2LocalDbVersion $stagedProgram
  if ($stagedVersion -ne $PinnedVersion) {
    Remove-L2LocalDbOwnDir $Staging
    throw "bin\mariadbd.exe of the unpacked archive answers '$stagedVersion', not Ver $PinnedVersion-MariaDB - tools\mariadb was not made (the unpacked files were removed). Tell the developers."
  }
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($DbPaths.Program))
  Move-L2LocalDbFolder $stagedProgram $DbPaths.Program
  Remove-L2LocalDbOwnDir $Staging
  Log "Moved $(Get-L2LocalDbShown $stagedProgram) -> $shownTarget"
  $placedVersion = Get-L2LocalDbVersion $DbPaths.Program
  if ($placedVersion -ne $PinnedVersion) { throw "$($DbPaths.Daemon) answers '$placedVersion' after the move - no record written; run this step again." }
  Write-L2LocalDbRecord
  [IO.File]::Delete($ArchiveFile)
  Log "Deleted the archive $(Get-L2LocalDbShown $ArchiveFile)"
  return "MariaDB $placedVersion is in $shownTarget"
}

# The first free port of $PortFirst..$PortLast (nothing listens on it).
function Select-L2LocalDbPort {
  param()
  for ($candidate = $PortFirst; $candidate -le $PortLast; $candidate++) {
    if (-not (Test-L2LocalDbPortBusy $candidate)) { return $candidate }
    Log "Port $candidate is taken$(if ($owner = Get-L2LocalDbPortOwner $candidate) { " ($owner)" }) - the next one"
  }
  throw "every port of $PortFirst..$PortLast is taken - close the program that holds them (perhaps the local database of another game folder) and run this step again. The program is in place; nothing was written into database\."
}

# database\my.ini: the only truth about the port. No password, no plugin-dir. log_warnings=1: "is it alive" asks mariadb-admin ping as
# root without a password (Test-L2LocalDbAlive) - with the default level 2 every such ask writes an "Access denied" warning into
# database\logs\mariadb.err (seen on the real program, the harness counts them); level 1 keeps the other warnings and errors.
function Write-L2LocalDbIni {
  param([int]$IniPort)
  $slashData = $DbPaths.DataDir.Replace('\', '/')
  $slashErr = $DbPaths.ErrLog.Replace('\', '/')
  $iniText = "# The local database of this game folder (setup\32_local_db.ps1). No password is ever written here.`r`n# log_warnings=1: the probes of the keeper (root without a password) do not fill the error log with Access denied.`r`n[mysqld]`r`ndatadir=$slashData`r`nport=$IniPort`r`nbind-address=127.0.0.1`r`nlog-error=$slashErr`r`nlog_warnings=1`r`n[client]`r`nport=$IniPort`r`n"
  [IO.File]::WriteAllText($DbPaths.MyIni, $iniText, (New-Object System.Text.ASCIIEncoding))
  Log "Config: $(Get-L2LocalDbShown $DbPaths.MyIni) - port $IniPort, 127.0.0.1 only"
}

# Root of the new data folder: the pipe instance (no TCP), ALTER USER through the standard input, other root accounts and the anonymous
# ones dropped, the database test dropped, stopped with the password, the password forgotten.
function Set-L2LocalDbRootLocked {
  param()
  $rootPipe = Start-L2LocalDbPipe $DbPaths.Root $false
  try {
    Wait-L2LocalDbPipe $DbPaths.Root $rootPipe $StartTimeoutSec
    $accounts = Invoke-L2LocalDbPipeSql $DbPaths.Root $rootPipe "SELECT User, Host FROM mysql.user;`n" '' 'Reading the accounts'
    $dropText = ''
    $dropCount = 0
    foreach ($accountRow in @($accounts -split '\r?\n' | Where-Object { $_ -match "`t" })) {
      $cells = $accountRow.Split("`t")
      $accountUser = $cells[0]
      $accountHost = $cells[1]
      if (($accountUser -eq 'root') -and (@('localhost', '127.0.0.1', '::1') -contains $accountHost)) { continue }
      if (($accountUser -ne 'root') -and ($accountUser -ne '')) { continue }
      $dropText += "DROP USER '$($accountUser.Replace('\', '\\').Replace("'", "\'"))'@'$($accountHost.Replace('\', '\\').Replace("'", "\'"))';`n"
      $dropCount++
    }
    $rootSecret = New-L2LocalDbPassword
    $sqlBody = "ALTER USER 'root'@'localhost' IDENTIFIED BY '$rootSecret';`nALTER USER IF EXISTS 'root'@'127.0.0.1' IDENTIFIED BY '$rootSecret';`nALTER USER IF EXISTS 'root'@'::1' IDENTIFIED BY '$rootSecret';`n$dropText" + "DROP DATABASE IF EXISTS test;`nFLUSH PRIVILEGES;`n"
    # The password is masked in the output of mariadb.exe: an error quotes the statement ("near '...'") and goes into the log.
    [void](Invoke-L2LocalDbPipeSql $DbPaths.Root $rootPipe $sqlBody '' 'Closing root' @($rootSecret))
    $sqlBody = $null
    Log "Root: a random password (not shown, not written anywhere); $dropCount other account(s) dropped; the database test dropped."
    Stop-L2LocalDbPipe $DbPaths.Root $rootPipe $rootSecret
    $rootSecret = $null
  } finally {
    if (-not $rootPipe.Proc.HasExited) {
      Log "WARNING: the local database started by this step (PID $($rootPipe.Proc.Id)) is stopped hard - the step did not end well."
      try { $rootPipe.Proc.Kill(); [void]$rootPipe.Proc.WaitForExit(15000) } catch { }
    }
  }
}

# Does this folder use the database of the system: '' - no; else why (step 02 finished - its log; or server\game\config\Database.ini has
# Login = l2bot - only that line is read, Get-L2LocalDbLoginName).
function Get-L2LocalDbSystemSign {
  param()
  $dbLog = Join-Path $PSScriptRoot 'logs\02_database.log'
  if ([IO.File]::Exists($dbLog) -and ([IO.File]::ReadAllText($dbLog).Contains('SETUP 02 FINISHED'))) { return 'step 02 finished - setup\logs\02_database.log' }
  if ((Get-L2LocalDbLoginName $Root) -eq 'l2bot') { return 'server\game\config\Database.ini has Login = l2bot' }
  return ''
}

# The port the game server is set to on this PC (25.12): of server\game\config\Database.ini only the line
# URL = jdbc:mysql://127.0.0.1:<port>/... is used (no port in it - 3306, where the server goes then); 0 - no file, no such line, another
# address. Any port: whether it may be one of the local database, the caller looks.
function Get-L2LocalDbUrlPort {
  param()
  if (-not [IO.File]::Exists($GameIni)) { return 0 }
  foreach ($iniLine in [IO.File]::ReadAllLines($GameIni)) {
    if ($iniLine -notmatch '^URL\s*=') { continue }
    if ($iniLine -notmatch '^URL\s*=\s*jdbc:(?:mysql|mariadb)://(?:127\.0\.0\.1|localhost)(?::(\d{1,5}))?/') { return 0 }
    if ($Matches[1]) { return [int]$Matches[1] }
    return 3306
  }
  return 0
}

# The Java of another folder in run\login.bat and run\game.bat replaced by the one of this folder (25.12, owner's quiz: a copied or moved
# game folder; the rule - Select-L2LocalDbForeignJava of the library; the JDK - as step 02 takes it, the first folder tools\jdk-27*).
# Only the path changes, every other byte stays; each file is replaced at once (a temporary file next to it). No JDK in this folder - a
# refusal, the files stay as they are (start_server.bat refuses them too). $IniWritten - my.ini was written anew by this run: a refusal
# says that it stays.
function Repair-L2LocalDbRunJava {
  param([bool]$IniWritten)
  $foreignJava = @(Get-L2LocalDbRunForeign $DbPaths.Root)
  if ($foreignJava.Count -eq 0) { return }
  $foreignText = @($foreignJava | ForEach-Object { "$($_.File) -> $($_.Java)" }) -join '; '
  $staysText = if ($IniWritten) { ' (database\my.ini, written anew by this run, stays)' } else { '' }
  $homeJdk = @(Get-ChildItem -LiteralPath (Join-Path $DbPaths.Root 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Select-Object -First 1)
  $homeJava = if ($homeJdk.Count -gt 0) { Join-Path $homeJdk[0].FullName 'bin\java.exe' } else { '' }
  if ((-not $homeJava) -or (-not [IO.File]::Exists($homeJava))) {
    # Step 01 brings the JDK only when there is no folder tools\jdk-27* at all.
    if ($homeJava) { $jdkText = "tools\$($homeJdk[0].Name) of this one has no bin\java.exe"; $jdkAdvice = "delete the folder tools\$($homeJdk[0].Name), run setup\01_setup.bat (it brings the JDK)" }
    else { $jdkText = 'there is no folder tools\jdk-27* in this one'; $jdkAdvice = 'run setup\01_setup.bat (it brings the JDK)' }
    throw "the servers of this folder start the Java of another folder ($foreignText) - the game folder was moved or copied, and $jdkText. run\login.bat and run\game.bat were not changed$staysText. Now $jdkAdvice, then run this step again; start_server.bat refuses until then."
  }
  $byteText = [Text.Encoding]::GetEncoding(28591)
  foreach ($batRel in @($foreignJava | ForEach-Object { $_.File } | Select-Object -Unique)) {
    $batPath = Join-Path $DbPaths.Root $batRel
    $batTemp = $batPath + '.tmp'
    try {
      $batBody = $byteText.GetString([IO.File]::ReadAllBytes($batPath))
      $places = @(Select-L2LocalDbForeignJava $DbPaths.Root $batBody | Sort-Object At -Descending)
      foreach ($place in $places) { $batBody = $batBody.Remove($place.At, $place.Len).Insert($place.At, $homeJava) }
      [IO.File]::WriteAllBytes($batTemp, $byteText.GetBytes($batBody))
      [IO.File]::Replace($batTemp, $batPath, [NullString]::Value)
    } catch {
      $batError = $_.Exception.GetBaseException().Message.Trim()
      try { if ([IO.File]::Exists($batTemp)) { [IO.File]::Delete($batTemp) } } catch { }
      throw "$batRel starts the Java of another folder and could not be written ($batError) - close the program that holds it (or take off its 'read-only'), then run this step again$staysText."
    }
    Log "${batRel}: the Java of another folder ($(@($places | ForEach-Object { $_.Java } | Select-Object -Unique) -join ', ')) replaced by $homeJava - the game folder was moved or copied."
  }
  if (@(Find-L2LocalDbProcess $DbPaths.Root).Count -gt 0) { Log "NOTE: the local database runs now. If a Login / Game server of this folder was started before this repair, close its window and run start_server.bat again - the keeper does not see a server on the Java of another folder." }
}

# What this step left in backup\mariadb: its archive, the download (*.part), the unpack folder (*.unpack), the folders renamed aside
# (broken_*, removed_*) - each removed and named in the log; nothing else there is touched. Then an empty backup\mariadb is removed.
function Remove-L2LocalDbLeftovers {
  param()
  if (-not [IO.Directory]::Exists($ArchiveDir)) { return }
  foreach ($leftFile in @($ArchiveFile, ($ArchiveFile + '.part'))) {
    if ([IO.File]::Exists($leftFile)) {
      try { [IO.File]::Delete($leftFile); Log "Deleted $(Get-L2LocalDbShown $leftFile) (left by this step)" }
      catch { Log "WARNING: $(Get-L2LocalDbShown $leftFile) could not be deleted ($($_.Exception.Message)) - delete it by hand." }
    }
  }
  $leftDirs = @([IO.Directory]::GetDirectories($ArchiveDir) | Where-Object {
      $leftName = [IO.Path]::GetFileName($_)
      ($leftName -ieq ($TopName + '.unpack')) -or ($leftName -match '^(broken|removed)_\d{8}_\d{6}_\d{3}$') })
  foreach ($leftDir in $leftDirs) {
    try { Remove-L2LocalDbOwnDir $leftDir; Log "Deleted $(Get-L2LocalDbShown $leftDir) (left by this step)" }
    catch { Log "WARNING: $(Get-L2LocalDbShown $leftDir) could not be deleted completely ($($_.Exception.Message)) - delete it by hand." }
  }
  if (@([IO.Directory]::GetFileSystemEntries($ArchiveDir)).Count -eq 0) { [IO.Directory]::Delete($ArchiveDir) }
}

# Why -NewWorld is not allowed now ('' - it is): the mark of step 35 must say op=reset, state=database.
function Get-L2LocalDbNewWorldRefusal {
  param()
  $resetMark = Join-Path $PSScriptRoot 'logs\35_world_reset_pending.txt'
  if (-not [IO.File]::Exists($resetMark)) { return "the old world was not set aside by step 35 (no setup\logs\35_world_reset_pending.txt)" }
  $resetText = [IO.File]::ReadAllText($resetMark)
  if (($resetText -notmatch '(?m)^op=reset\r?$') -or ($resetText -notmatch '(?m)^state=database\r?$')) { return "step 35 has not finished setting the old world aside (setup\logs\35_world_reset_pending.txt) - run setup\35_world_reset.bat" }
  return ''
}

function Invoke-L2LocalDbInstall {
  param()
  $shownDb = Get-L2LocalDbShown $DbPaths.DbDir

  # 1. Refusals before anything is changed.
  if ($Root -match '\s') { throw "The project folder has a space in its path: `"$Root`". Move the whole folder to a plain path, for example C:\L2SinglePlayer or D:\L2Offline. Nothing was changed." }
  if ($Root -match '[^\x00-\x7F]') { throw "The project folder has non-English letters in its path: `"$Root`". Move it to a path of English letters only. Nothing was changed." }
  if ($Root -match '(?i)\\Program Files') { throw "The project folder is inside Program Files - Windows protects it. Move it out, for example to C:\L2SinglePlayer. Nothing was changed." }
  if ($Assume32Bit -or (-not [Environment]::Is64BitOperatingSystem)) { throw "MariaDB $PinnedVersion of this step is 64-bit and this Windows is 32-bit - use the database of the system (the wizard, step 'Database'). Nothing was changed." }
  try { $busyText = Get-L2LocalDbServerRefusal $DbPaths.Root }
  catch { throw "$($_.Exception.Message) - cannot see whether the server runs; nothing was changed. Run this step again." }
  if ($busyText) { throw "$busyText - run this step again then. Nothing was changed." }
  $mark = Get-L2LocalDbState $DbPaths.Root
  $systemWhy = Get-L2LocalDbSystemSign
  # $freshWorld - the data folder is made anew at the mark of a finished database (-NewWorld).
  $freshWorld = $false
  if ($NewWorld) {
    $newWhy = Get-L2LocalDbNewWorldRefusal
    if ($newWhy) { throw "-NewWorld is refused: $newWhy. Nothing was changed." }
    if (-not $mark) { throw "-NewWorld is refused: there is no mark database\local_db.json - this folder had no local database. Nothing was changed." }
    if (($mark.State -eq 'ready') -and [IO.Directory]::Exists((Join-Path $DbPaths.DataDir 'mysql'))) { Log 'The new data folder is made already by an earlier run.' }
    elseif (($mark.State -eq 'ready') -and [IO.Directory]::Exists($DbPaths.DataDir) -and (@([IO.Directory]::GetFileSystemEntries($DbPaths.DataDir)).Count -gt 0)) { throw "-NewWorld is refused: $(Get-L2LocalDbShown $DbPaths.DataDir) is there and not empty - nothing was deleted. Move that folder away, then run this step again." }
    else { $freshWorld = $true; $systemWhy = '' }
  }
  if ((-not $mark) -or ($mark.State -eq 'creating')) {
    if ($systemWhy) { throw "this folder already uses the database of the system ($systemWhy) - a local database is chosen only for a new folder; moving the world to a local database comes later. Nothing was changed." }
  }
  if (-not $mark) {
    $markTemp = $DbPaths.Mark + '.tmp'
    if ([IO.Directory]::Exists($DbPaths.DbDir)) {
      $dbEntries = @([IO.Directory]::GetFileSystemEntries($DbPaths.DbDir))
      if (($dbEntries.Count -eq 1) -and ($dbEntries[0] -ieq $markTemp) -and [IO.File]::Exists($markTemp)) {
        [IO.File]::Delete($markTemp)
        Log "Deleted $(Get-L2LocalDbShown $markTemp) - the only file of $shownDb, left by a run stopped while it wrote the mark; the step starts from scratch."
      } elseif ($dbEntries.Count -gt 0) {
        throw "$($DbPaths.DbDir) is there without the mark of this step (database\local_db.json) - it was not made by this step; nothing was deleted. Move that folder away, then run this step again."
      }
    }
  } elseif (-not $mark.State) {
    throw "the mark $($DbPaths.Mark) cannot be used: $($mark.Why). Nothing was changed - tell the developers."
  } elseif ($freshWorld) {
    Log '-NewWorld: step 35 has set the old world aside - a new data folder is made'
  } elseif (($mark.State -eq 'ready') -and (-not [IO.Directory]::Exists((Join-Path $DbPaths.DataDir 'mysql')))) {
    # 25.12: a mark ready without the data - a copy of the game folder that was not made to the end. The other way (a new world) goes
    # only for a folder without a sign of step 02: without the mark this step would refuse it as one on the database of the system.
    $dataWhy = 'is not there'
    if ([IO.Directory]::Exists($DbPaths.DataDir)) { $dataWhy = if (@([IO.Directory]::GetFileSystemEntries($DbPaths.DataDir)).Count -eq 0) { 'is empty' } else { 'has no system folder mysql' } }
    $newWorldText = if ($systemWhy) { '' } else { " Or, for a new world, move the whole folder $shownDb away and run this step again." }
    throw "the mark says that the local database is ready, but $(Get-L2LocalDbShown $DbPaths.DataDir) $dataWhy - the game folder was not copied to the end. Copy the whole folder $shownDb from the old game folder (its database must be stopped there - setup\32_local_db_stop.bat), then run this step again.$newWorldText Nothing was changed."
  }
  if ($freshWorld -or (-not $mark) -or ($mark.State -ne 'ready')) {
    try { $own = @(Find-L2LocalDbProcess $DbPaths.Root) }
    catch { throw "$($_.Exception.Message) - nothing was changed. Run this step again." }
    if ($own.Count -gt 0) { throw "a database of this folder runs (mariadbd PID $(($own | ForEach-Object { $_.ProcessId }) -join ', ')) - left by a run that was stopped; stop it with setup\32_local_db_stop.bat, then run this step again. Nothing was changed." }
  }
  if ($mark -and ($mark.State -eq 'creating') -and [IO.Directory]::Exists($DbPaths.GameDb)) {
    throw "the mark says 'creating', but $($DbPaths.GameDb) holds the database of the game - nothing was deleted. Tell the developers; do not delete $shownDb unless you do not need that world."
  }

  # 2. The program.
  $programDone = Install-L2LocalDbProgram
  Log $programDone

  # 3. Made already; my.ini written anew when the folder was copied or moved, or when the file, its datadir or its port is gone
  # (25.12, owner's quiz); then the Java of another folder in run\*.bat.
  if ($mark -and ($mark.State -eq 'ready') -and (-not $freshWorld)) {
    $leftToDo = @()
    $urlPort = Get-L2LocalDbUrlPort
    $portChosen = $false
    $foreign = Get-L2LocalDbIniForeign $DbPaths.Root
    $iniWhy = ''
    if (-not [IO.File]::Exists($DbPaths.MyIni)) { $iniWhy = 'is not there' }
    elseif ($foreign -eq '(no datadir)') { $iniWhy = 'has no datadir in [mysqld]' }
    elseif ($foreign) { $iniWhy = 'has the paths of another folder' }
    elseif ($mark.Port -le 0) { $iniWhy = 'has no port in [mysqld]' }
    if ($iniWhy) {
      $own = @(Find-L2LocalDbProcess $DbPaths.Root)
      if ($own.Count -gt 0) { throw "the database of this folder runs (PID $(($own | ForEach-Object { $_.ProcessId }) -join ', ')) and $(Get-L2LocalDbShown $DbPaths.MyIni) $iniWhy - nothing was changed; stop it with setup\32_local_db_stop.bat, then run this step again." }
      $keptPort = $mark.Port
      $portText = "port $keptPort kept"
      if (($keptPort -le 0) -and ($urlPort -ge $PortFirst) -and ($urlPort -le $PortLast)) {
        $keptPort = $urlPort
        $portText = "port $keptPort - the one the game server is set to (the URL line of server\game\config\Database.ini)"
      }
      if ($keptPort -le 0) {
        $keptPort = Select-L2LocalDbPort
        $portText = "port $keptPort chosen"
        $portChosen = $true
      }
      if ($iniWhy -eq 'has the paths of another folder') { Log "The paths in $(Get-L2LocalDbShown $DbPaths.MyIni) lead to $foreign - the game folder was moved or copied; my.ini is written for $Root ($portText, the data are not touched)." }
      else { Log "$(Get-L2LocalDbShown $DbPaths.MyIni) $iniWhy - it is written anew ($portText, the data are not touched)." }
      [void][IO.Directory]::CreateDirectory($DbPaths.LogsDir)
      Write-L2LocalDbIni $keptPort
      $mark = Get-L2LocalDbState $DbPaths.Root
    }
    # 25.12: the game server is set to another port or address than my.ini - said on every run until step 02 sets it. No Database.ini -
    # step 02 has not run yet: only a port chosen anew is worth a word.
    $serverSays = ''
    if ([IO.File]::Exists($GameIni)) {
      if ($urlPort -ne $mark.Port) { $serverSays = "the URL line of server\game\config\Database.ini names $(if ($urlPort -gt 0) { "the port $urlPort of this PC" } else { 'no database of this PC' })" }
    } elseif ($portChosen) { $serverSays = 'my.ini had no port and there is no server\game\config\Database.ini to take it from' }
    if ($serverSays) {
      Log "WARNING: $serverSays, the local database is on the port $($mark.Port) - the game server has to be set to it: run setup\02_database.bat."
      $leftToDo += "run setup\02_database.bat now, it sets the game server to the port $($mark.Port)"
    }
    Repair-L2LocalDbRunJava ([bool]$iniWhy)
    if ($leftToDo.Count -eq 0) { $leftToDo += 'nothing else to do' }
    $own = @(Find-L2LocalDbProcess $DbPaths.Root)
    $nowText = if ($own.Count -gt 0) { "it runs, PID $(($own | ForEach-Object { $_.ProcessId }) -join ', ')" } else { 'it sleeps' }
    return "the local database of this folder is made (port $($mark.Port), $shownDb; $nowText) - $($leftToDo -join '; ')"
  }

  # 4. The port.
  $keepIni = $false
  if ($freshWorld) {
    # -NewWorld: the port of my.ini, else the one the game server is set to, else a free one.
    $portNumber = $mark.Port
    $keepIni = ($portNumber -gt 0) -and (-not (Get-L2LocalDbIniForeign $DbPaths.Root))
    if ($portNumber -le 0) { $portNumber = Get-L2LocalDbUrlPort }
    if (($mark.Port -le 0) -and (($portNumber -lt $PortFirst) -or ($portNumber -gt $PortLast))) { $portNumber = Select-L2LocalDbPort }
  } else { $portNumber = Select-L2LocalDbPort }
  Log "Port: $portNumber"

  # 5. The mark creating, the folders, the config; a data folder left by a run that was stopped is removed.
  [void][IO.Directory]::CreateDirectory($DbPaths.DbDir)
  Write-L2LocalDbMark 'creating'
  if ([IO.Directory]::Exists($DbPaths.DataDir)) {
    if ([IO.Directory]::Exists($DbPaths.GameDb)) { throw "internal: $($DbPaths.GameDb) is there - nothing was deleted" }
    Remove-Item -LiteralPath $DbPaths.DataDir -Recurse -Force
    Log "Removed $(Get-L2LocalDbShown $DbPaths.DataDir) left by a run that was stopped"
  }
  [void][IO.Directory]::CreateDirectory($DbPaths.LogsDir)
  if (-not $keepIni) { Write-L2LocalDbIni $portNumber }

  # 6. The data folder.
  $installWatch = [Diagnostics.Stopwatch]::StartNew()
  $made = Invoke-L2LocalDbTool $DbPaths.InstallDb @("--datadir=$($DbPaths.DataDir)", "--port=$portNumber") '' '' 600
  foreach ($madeLine in @($made.Out -split '\r?\n' | Where-Object { $_.Trim() } | Select-Object -Last 8)) { Log "  install-db: $madeLine" }
  if ($made.Code -ne 0) { throw "mariadb-install-db failed (exit code $($made.Code)) - the mark stays 'creating'; run this step again." }
  Log "The data folder $(Get-L2LocalDbShown $DbPaths.DataDir) is made ($([Math]::Round($installWatch.Elapsed.TotalSeconds, 1)) s)"
  $dataIni = Join-Path $DbPaths.DataDir 'my.ini'
  if ([IO.File]::Exists($dataIni)) {
    [IO.File]::Delete($dataIni)
    Log "Deleted $(Get-L2LocalDbShown $dataIni) written by mariadb-install-db (the config is $(Get-L2LocalDbShown $DbPaths.MyIni))"
  }

  # 7. Root.
  Set-L2LocalDbRootLocked

  # 8. Ready.
  Write-L2LocalDbMark 'ready'
  return "the local database MariaDB $PinnedVersion is made: $shownDb, port $portNumber (127.0.0.1 only); it is asleep - start_server.bat starts it with the server"
}

function Invoke-L2LocalDbUndo {
  param()
  $shownState = Get-L2LocalDbShown $StateFile
  $shownTarget = Get-L2LocalDbShown $DbPaths.Program
  try { $busyText = Get-L2LocalDbServerRefusal $DbPaths.Root }
  catch { throw "$($_.Exception.Message) - nothing was changed. Run the undo again." }
  if ($busyText) { throw "$busyText - run the undo again then. Nothing was changed." }
  try { $own = @(Find-L2LocalDbProcess $DbPaths.Root) }
  catch { throw "$($_.Exception.Message) - nothing was changed. Run the undo again." }
  if ($own.Count -gt 0) { throw "the local database of this folder runs (mariadbd PID $(($own | ForEach-Object { $_.ProcessId }) -join ', ')) - stop it with setup\32_local_db_stop.bat, then run the undo again. Nothing was changed." }
  $record = Read-L2LocalDbRecord
  if ($record.Why -eq 'none') {
    if (-not [IO.Directory]::Exists($DbPaths.Program)) {
      Remove-L2LocalDbLeftovers
      return "step 32 made no $shownTarget here - nothing to undo (database\ is never touched)"
    }
    throw "$($DbPaths.Program) was not made by this step (there is no record of step 32) - it is left as it is. Nothing was changed."
  }
  if ($record.Why) { throw "the record of step 32 ($shownState) cannot be used: $($record.Why). Nothing was changed." }
  if (-not [IO.Directory]::Exists($DbPaths.Program)) {
    [IO.File]::Delete($StateFile)
    Remove-L2LocalDbLeftovers
    return "$shownTarget is not there any more - the record $shownState is removed (database\ is never touched)"
  }
  if (-not (Test-L2LocalDbOurs $record $true)) { throw "$($DbPaths.Program) was not made by this step (its bin\mariadbd.exe is not the one the record of step 32 names) - it is left as it is. Nothing was changed." }
  $busy = @(Get-Process -ErrorAction SilentlyContinue | Where-Object { $procPath = $null; try { $procPath = $_.Path } catch { }; $procPath -and $procPath.StartsWith($DbPaths.Program + '\', [StringComparison]::OrdinalIgnoreCase) })
  if ($busy.Count -gt 0) { throw "a program from $($DbPaths.Program) runs ($(($busy | ForEach-Object { "$($_.ProcessName) PID $($_.Id)" }) -join ', ')) - close it and run the undo again. Nothing was changed." }
  try { $aside = Move-L2LocalDbAside $DbPaths.Program 'removed' }
  catch { throw "$($DbPaths.Program) cannot be moved aside ($($_.Exception.GetBaseException().Message.Trim())) - a file of it is in use; close the program that holds it and run the undo again. Nothing was changed." }
  Log "Moved $shownTarget -> $(Get-L2LocalDbShown $aside)"
  try {
    Remove-Item -LiteralPath $aside -Recurse -Force
    Log "Deleted $(Get-L2LocalDbShown $aside)"
  } catch { Log "WARNING: $(Get-L2LocalDbShown $aside) could not be deleted completely ($($_.Exception.Message)) - delete it by hand; tools\mariadb is gone already." }
  [IO.File]::Delete($StateFile)
  Remove-L2LocalDbLeftovers
  return "MariaDB removed from $shownTarget (the record $shownState removed; database\ is not touched)"
}

try {
  $Root = (Split-Path -Parent $PSScriptRoot).TrimEnd('\')
  $PinnedVersion = '12.3.4'
  $ArchiveName = 'mariadb-12.3.4-winx64.zip'
  $TopName = 'mariadb-12.3.4-winx64'
  $UnpackedBytes = 245434949   # bytes, for the check of the disk: the files of the archive without *.pdb and include\ (30.12)
  $ProgramRel = 'tools\mariadb'
  $libScript = Join-Path $PSScriptRoot '32_local_db_lib.ps1'
  if (-not [IO.File]::Exists($libScript)) { throw "setup\32_local_db_lib.ps1 is not next to this step - the setup folder is incomplete; take the whole folder again (setup\23_update.bat). Nothing was changed." }
  . $libScript
  $DbPaths = Get-L2LocalDbPaths $Root
  $GameIni = Join-Path $Root 'server\game\config\Database.ini'
  if (-not $StateFile) { $StateFile = Join-Path $PSScriptRoot 'logs\32_local_db_state.json' }
  if (-not $ArchiveDir) { $ArchiveDir = Join-Path $Root 'backup\mariadb' }
  try { $ArchiveDir = [IO.Path]::GetFullPath($ArchiveDir).TrimEnd('\') } catch { throw "-ArchiveDir '$ArchiveDir' is not a folder path - $($_.Exception.GetBaseException().Message) Nothing was changed." }
  $ArchiveFile = Join-Path $ArchiveDir $ArchiveName
  $Staging = Join-Path $ArchiveDir ($TopName + '.unpack')
  Log "Game folder: $Root"
  if ($Undo -and $NewWorld) { throw '-NewWorld is not for the undo - run one of them. Nothing was changed.' }
  if ($Undo) {
    $done = Invoke-L2LocalDbUndo
    Log "`nSETUP 32 UNDO FINISHED: $done"
  } else {
    $done = Invoke-L2LocalDbInstall
    Log "`nSETUP 32 FINISHED: $done"
  }
} catch {
  $reason = $_.Exception.Message
  if ($Undo) { Log "`nSETUP 32 UNDO FAILED: $reason" } else { Log "`nSETUP 32 FAILED: $reason" }
  exit 1
}
