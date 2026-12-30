# The keeper of the local database of this game folder (24.12, owner's quiz "Launcher, local database"; step 32 makes the database,
# setup\32_local_db_lib.ps1 holds the shared functions). Exactly one of:
#  -Start  for start_server.bat (it calls this only when database\local_db.json is there): no mark - exit 0, nothing done; a mark that
#          is not 'ready' (creating - step 32 did not finish; one that cannot be read - its reason) - FAILED with the advice to run
#          setup\32_local_db.bat, exit 1 (start_server.bat stops then - the servers never start without their database; 24.12, the
#          review of P1b). Otherwise the lock of the local database is taken (held - FAILED, its holder named, exit 1); run\login.bat or
#          run\game.bat that start the Java of another folder (a copied or moved game folder; 25.12, owner's quiz) - FAILED with the
#          advice to run setup\32_local_db.bat, exit 1; the stamp setup\logs\32_local_db_keep.start is written (the time, atomically),
#          the database is started (or a running one of this folder taken) and waited for, the lock is freed; then, when no keeper holds its lock, a hidden "-Keep" of this script is started,
#          and exit 0. A failure - the stamp is put back as it was before (25.12), the reason, exit 1.
#          28.12 (ADR-2011): the mark of unfinished work of step 35 (setup\logs\35_world_reset_pending.txt) - FAILED, exit 1: the world is
#          half in its place, half in backup\. Looked at first (the advice 'run step 32' is wrong then) and again under the lock. The steps
#          of that work never call -Start: 32 / 02 start the database by the library, which does not ask this. -Stop, -Keep - as before.
#  -Keep   holds setup\logs\32_local_db_keep.lock while it lives (a second -Keep ends at once). Waits for a Login / Game server of this
#          folder (the rule of the library: java of <root>\tools\ with GameServer.jar / LoginServer.jar; a java whose path cannot be read
#          counts too - not one of the session 0, the services of Windows; 25.12, owner's quiz) at most -AppearSeconds (600; none came - it
#          ends and leaves the database running: the launcher button or 32_local_db_stop.bat stops it); then, when no such java has been seen for -GoneSeconds (15) in a row (run\game.bat restarts
#          the server by its exit code 2), the database is stopped with the login of server\game\config\Database.ini. A stamp of -Start
#          newer than the start of the "no server" time (the server windows were closed and start_server.bat run again) sends it back
#          to waiting -AppearSeconds anew. The database stopped by somebody else - it ends too. Its window is hidden (owner's word 24.12).
#          While the lock of the local database is held (step 32 / 02 / 05, -Start, -Stop work with it) the "no server" time is not
#          counted - one line in the log per such time; the stop itself takes the lock (not taken - no stop, the time is counted anew).
#  -Stop   stops the database with the login of Database.ini (32_local_db_stop.bat - before a test folder is deleted): refused while a
#          Login / Game server of this folder runs or may run, or while the lock of the local database is held (its holder named); no
#          login or the soft way failed - the own PID is stopped hard (see Stop-L2LocalDb). The lock is held for the stop. 25.12 (owner's
#          quiz): refused too while the stamp of -Start is younger than -FreshStartSeconds (60) and no server of this folder runs yet -
#          start_server.bat has just taken the database and its servers are on the way (Test-L2LocalDbFreshStart). The keeper and the
#          stops inside steps 02 / 05 do not ask this.
#  The lock of the local database: setup\logs\32_local_db.lock (Open-L2LocalDbLock of the library; -LockFile - another path, for the
#  harness; -Start hands it on to its keeper).
# Log: setup\logs\32_local_db_run.log (appended, started anew past 512 KB) - never a password.
param([switch]$Start, [switch]$Stop, [switch]$Keep, [int]$AppearSeconds = 600, [int]$GoneSeconds = 15, [int]$StartTimeoutSec = 40, [string]$LockFile = '',
  [int]$FreshStartSeconds = 60)
$ErrorActionPreference = 'Stop'

# The lock of the keeper (the same two functions as in setup\23_update.ps1 and 28_git.ps1).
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

$LogFile = Join-Path $PSScriptRoot 'logs\32_local_db_run.log'
$ModeName = if ($Start) { 'Start' } elseif ($Stop) { 'Stop' } elseif ($Keep) { 'Keep' } else { '' }

# A line into the log: the time, the mode and the PID first; several keepers may write at once - a few tries, a log that cannot be
# written never stops the keeper.
function Log {
  param([string]$Message)
  Write-Host $Message
  $stamped = "[$((Get-Date).ToString('yyyy-MM-dd HH:mm:ss', [Globalization.CultureInfo]::InvariantCulture))] [$ModeName $PID] $Message`r`n"
  for ($try = 0; $try -lt 5; $try++) {
    try {
      [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LogFile))
      if ([IO.File]::Exists($LogFile) -and ((New-Object IO.FileInfo($LogFile)).Length -gt 512KB)) { [IO.File]::WriteAllText($LogFile, '', (New-Object System.Text.UTF8Encoding($false))) }
      [IO.File]::AppendAllText($LogFile, $stamped, (New-Object System.Text.UTF8Encoding($false)))
      return
    } catch { Start-Sleep -Milliseconds 100 }
  }
}
$L2LocalDbNote = { param($noteLine) Log $noteLine }

# The Login / Game servers of this folder now (and the ones that may be of it): their PIDs, $null - the list cannot be read.
function Get-L2LocalDbKeepServers {
  param()
  try { $serverSet = Get-L2LocalDbServerSet $Root } catch { return $null }
  return , @(@($serverSet.Own) + @($serverSet.Maybe))
}

# The own database processes now: the count, -1 - the list cannot be read.
function Get-L2LocalDbKeepOwnCount {
  param()
  try { return @(Find-L2LocalDbProcess $Root).Count } catch { return -1 }
}

# The stamp of the last -Start: UTC ticks, 0 - none or unreadable.
function Get-L2LocalDbKeepStamp {
  param()
  $stampPath = Join-Path $PSScriptRoot 'logs\32_local_db_keep.start'
  try {
    if (-not [IO.File]::Exists($stampPath)) { return [long]0 }
    $stampText = [IO.File]::ReadAllText($stampPath).Trim()
    $stampTicks = [long]0
    if ([long]::TryParse($stampText, [ref]$stampTicks)) { return $stampTicks }
  } catch { }
  return [long]0
}

# The stamp of -Start written atomically (a temporary file next to it, then replaced). What was there before, for
# Restore-L2LocalDbKeepStamp: @{ Path; Before = its bytes, $null - no file }.
function Set-L2LocalDbKeepStamp {
  param()
  $stampPath = Join-Path $PSScriptRoot 'logs\32_local_db_keep.start'
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $stampPath))
  $stampSaved = @{ Path = $stampPath; Before = $null }
  if ([IO.File]::Exists($stampPath)) { $stampSaved.Before = [IO.File]::ReadAllBytes($stampPath) }
  $stampTemp = $stampPath + '.' + $PID + '.tmp'
  [IO.File]::WriteAllText($stampTemp, "$([DateTime]::UtcNow.Ticks)", (New-Object System.Text.ASCIIEncoding))
  if ([IO.File]::Exists($stampPath)) { [IO.File]::Replace($stampTemp, $stampPath, [NullString]::Value) } else { [IO.File]::Move($stampTemp, $stampPath) }
  return $stampSaved
}

# The database was not started (25.12): the stamp as it was before this -Start - start_server.bat has stopped, no server is on the way,
# and -Stop must not wait for it. A failure is only a line in the log: the reason of -Start itself goes on.
function Restore-L2LocalDbKeepStamp {
  param($OldStamp)
  try {
    if ($null -eq $OldStamp.Before) { [IO.File]::Delete($OldStamp.Path); return }
    $stampTemp = $OldStamp.Path + '.' + $PID + '.tmp'
    [IO.File]::WriteAllBytes($stampTemp, $OldStamp.Before)
    if ([IO.File]::Exists($OldStamp.Path)) { [IO.File]::Replace($stampTemp, $OldStamp.Path, [NullString]::Value) } else { [IO.File]::Move($stampTemp, $OldStamp.Path) }
  } catch { Log "WARNING: the stamp of -Start ($($OldStamp.Path)) could not be put back ($($_.Exception.GetBaseException().Message.Trim())) - setup\32_local_db_stop.bat may ask to wait a minute." }
}

# Is the server about to come (25.12, owner's quiz, for -Stop): the database of this folder runs, no Login / Game server of it yet, and
# the stamp of -Start is younger than $FreshStartSeconds. A stamp of the future (the clock was moved), an unreadable one, none - no.
# A list of processes that cannot be read - no: Stop-L2LocalDb refuses by itself then.
function Test-L2LocalDbFreshStart {
  param()
  $stampAge = ([DateTime]::UtcNow.Ticks - (Get-L2LocalDbKeepStamp)) / 10000000
  if (($stampAge -lt 0) -or ($stampAge -ge $FreshStartSeconds)) { return $false }
  if ((Get-L2LocalDbKeepOwnCount) -le 0) { return $false }
  $servers = Get-L2LocalDbKeepServers
  return (($null -ne $servers) -and ($servers.Count -eq 0))
}

# Why the world must not start now ('' - it may): step 35 has left the mark of its unfinished work.
function Get-L2LocalDbHalfWorld {
  param()
  $halfMark = Join-Path $PSScriptRoot 'logs\35_world_reset_pending.txt'
  if (-not [IO.File]::Exists($halfMark)) { return '' }
  $halfText = try { [IO.File]::ReadAllText($halfMark) } catch { '' }
  $halfWork = 'a new world is not made to the end'
  $halfAdvice = 'setup\35_world_reset.bat makes it to the end, setup\35_world_reset_undo.bat puts the earlier world back'
  if ($halfText -match '(?m)^op=return\r?$') { $halfWork = 'the return of the earlier world is not finished'; $halfAdvice = 'setup\35_world_reset_undo.bat finishes it' }
  return "$halfWork (setup\logs\35_world_reset_pending.txt), the world is not whole now - finish it: in the launcher, Diagnostics, the button Continue; or by hand - $halfAdvice; then start the server again. The database was not started."
}

function Invoke-L2LocalDbKeep {
  param()
  $keepLockFile = Join-Path $PSScriptRoot 'logs\32_local_db_keep.lock'
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $keepLockFile))
  $keepLock = Enter-L2StepLock $keepLockFile "$PID"
  if (-not $keepLock) { Log 'Another keeper of this folder runs - this one ends.'; return }
  $keepDbLock = $null
  try {
    $waitAnew = $true
    while ($waitAnew) {
      $waitAnew = $false
      Log "The keeper waits for the Login / Game server of this folder (at most $AppearSeconds s)."
      $until = (Get-Date).AddSeconds($AppearSeconds)
      while ($true) {
        if ((Get-L2LocalDbKeepOwnCount) -eq 0) { Log 'The local database is not running any more - the keeper ends.'; return }
        $servers = Get-L2LocalDbKeepServers
        if (($null -ne $servers) -and ($servers.Count -gt 0)) { Log "The server runs (java PID $($servers -join ', ')) - the keeper watches it."; break }
        if ((Get-Date) -gt $until) { Log "No Login / Game server came in $AppearSeconds s - the keeper ends; the database is left running (setup\32_local_db_stop.bat stops it)."; return }
        Start-Sleep -Seconds 1
      }
      # $goneTicks - the start of the count of -GoneSeconds (0 - none); $quietTicks - the start of the "no server" time, kept while the
      # lock of the local database stops the count (a stamp of -Start newer than it still sends the keeper back to waiting).
      $goneTicks = [long]0
      $quietTicks = [long]0
      $lockNoted = $false
      while ($true) {
        if ((Get-L2LocalDbKeepOwnCount) -eq 0) { Log 'The local database is not running any more - the keeper ends.'; return }
        $servers = Get-L2LocalDbKeepServers
        # 24.12 (the review of P1b): another run works with the database (step 32 / 02 / 05, -Start, -Stop hold the lock) - no count.
        $lockNow = if (($null -ne $servers) -and ($servers.Count -eq 0)) { Test-L2LocalDbLock $LockFile } else { @{ Held = $false; Token = '' } }
        if (-not $lockNow.Held) { $lockNoted = $false }
        if (($null -eq $servers) -or ($servers.Count -gt 0)) { $goneTicks = [long]0; $quietTicks = [long]0 }
        elseif (($quietTicks -ne 0) -and ((Get-L2LocalDbKeepStamp) -gt $quietTicks)) { Log '-Start ran again - the keeper waits for the server anew.'; $waitAnew = $true; break }
        elseif ($lockNow.Held) {
          if (-not $lockNoted) { Log "$(if ($lockNow.Token) { $lockNow.Token } else { 'another run' }) works with the local database of this folder (its lock is held) - the keeper does not count while it is held."; $lockNoted = $true }
          $goneTicks = [long]0
          if ($quietTicks -eq 0) { $quietTicks = [DateTime]::UtcNow.Ticks }
        }
        elseif ($goneTicks -eq 0) {
          $goneTicks = [DateTime]::UtcNow.Ticks
          if ($quietTicks -eq 0) { $quietTicks = $goneTicks }
          Log "No Login / Game server of this folder - the database stops in $GoneSeconds s unless one comes back."
        }
        elseif ((([DateTime]::UtcNow.Ticks - $goneTicks) / 10000000) -ge $GoneSeconds) {
          # The stop under the lock of the local database; not taken - no stop now, the time is counted anew.
          $keepDbLock = Open-L2LocalDbLock $LockFile "the keeper of the local database (32_local_db_run.ps1 -Keep) PID $PID"
          if ($keepDbLock.Lock) { break }
          Log "$($keepDbLock.Why) - the keeper does not stop the database now."
          $keepDbLock = $null
          $lockNoted = $true
          $goneTicks = [long]0
        }
        Start-Sleep -Seconds 1
      }
    }
    Log "No Login / Game server for $GoneSeconds s - the database is stopped."
    $login = Get-L2LocalDbLogin $Root
    $userName = ''; $loginSecret = ''
    if ($login) { $userName = $login.User; $loginSecret = $login.Password }
    $stopped = Stop-L2LocalDb $Root $userName $loginSecret
    $loginSecret = $null
    Log "SETUP 32 FINISHED (local database, -Keep): $stopped"
  } finally {
    if ($keepDbLock -and $keepDbLock.Lock) { $keepDbLock.Lock.Dispose() }
    $keepLock.Dispose()
  }
}

try {
  if (@($Start, $Stop, $Keep | Where-Object { $_ }).Count -ne 1) { throw 'give exactly one of -Start, -Stop, -Keep' }
  $Root = (Split-Path -Parent $PSScriptRoot).TrimEnd('\')
  $libScript = Join-Path $PSScriptRoot '32_local_db_lib.ps1'
  if (-not [IO.File]::Exists($libScript)) { throw "setup\32_local_db_lib.ps1 is not next to this script - the setup folder is incomplete; take the whole folder again (setup\23_update.bat)." }
  . $libScript
  if (-not $LockFile) { $LockFile = Get-L2LocalDbLockPath $Root }
  $mark = Get-L2LocalDbState $Root
  if ($Start) {
    $halfWorld = if ($mark) { Get-L2LocalDbHalfWorld } else { '' }
    if ($halfWorld) { throw $halfWorld }
    # No mark - this folder has no local database, nothing to do. A mark that is not ready - a refusal: start_server.bat stops on exit 1
    # (24.12, the review of P1b: before it, the servers started without their database).
    if (-not $mark) { exit 0 }
    if ($mark.State -eq 'creating') { throw "the local database of this folder is not made to the end (database\local_db.json says 'creating' - step 32 did not finish) - run setup\32_local_db.bat, then start the server again. The database was not started." }
    if ($mark.State -ne 'ready') { throw "the mark of the local database (database\local_db.json) cannot be used: $($mark.Why) - run setup\32_local_db.bat, its log says what to do; then start the server again. The database was not started." }
    # The lock of the local database for the start (a run of step 02 / 05 / 32 between its stop and start is never taken for a rest).
    $runLockTry = Open-L2LocalDbLock $LockFile "start_server.bat (32_local_db_run.ps1 -Start) PID $PID"
    if (-not $runLockTry.Lock) { throw "$($runLockTry.Why), then start the server again. The database was not started." }
    try {
      $stampSaved = $null
      # Again under the lock: step 35 may have begun while this run waited for it.
      $halfWorld = Get-L2LocalDbHalfWorld
      if ($halfWorld) { throw $halfWorld }
      # 25.12 (owner's quiz): a copied or moved folder whose run\*.bat start the Java of the old one - its server is not seen as the
      # server of this folder and the database would be stopped under the living world (only here - steps 02 / 05 start no server).
      $foreignJava = @(Get-L2LocalDbRunForeign $Root)
      if ($foreignJava.Count -gt 0) { throw "the game folder was moved or copied - $($foreignJava[0].File) starts the Java of another folder ($($foreignJava[0].Java)); run setup\32_local_db.bat, it writes the path of this folder, then start the server again. The database was not started." }
      $stampSaved = Set-L2LocalDbKeepStamp
      $started = Start-L2LocalDb $Root $StartTimeoutSec
    } catch {
      $startFailure = $_
      if ($stampSaved) { Restore-L2LocalDbKeepStamp $stampSaved }
      throw $startFailure
    } finally { $runLockTry.Lock.Dispose() }
    $keepLockPath = Join-Path $PSScriptRoot 'logs\32_local_db_keep.lock'
    $keeperText = 'a keeper runs already'
    if (-not (Test-L2StepLock $keepLockPath).Held) {
      $keepArgs = "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$PSCommandPath`" -Keep -AppearSeconds $AppearSeconds -GoneSeconds $GoneSeconds"
      if ($PSBoundParameters.ContainsKey('LockFile')) { $keepArgs += " -LockFile `"$LockFile`"" }
      $keeper = Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -ArgumentList $keepArgs -WorkingDirectory $PSScriptRoot -WindowStyle Hidden -PassThru
      $keeperText = "the keeper started (PID $($keeper.Id), hidden)"
    }
    Log "SETUP 32 FINISHED (local database, -Start): $(if ($started.Already) { 'it ran already' } else { 'started' }) - PID $($started.ProcessId), port $($started.Port); $keeperText"
  } elseif ($Stop) {
    if (-not $mark) { Log 'SETUP 32 FINISHED (local database, -Stop): this folder has no local database (no database\local_db.json) - nothing to stop'; exit 0 }
    # The lock of the local database for the stop: a run of step 02 / 05 / 32 or -Start in the middle of its work is not stopped.
    $runLockTry = Open-L2LocalDbLock $LockFile "setup\32_local_db_stop.bat (32_local_db_run.ps1 -Stop) PID $PID"
    if (-not $runLockTry.Lock) { throw "$($runLockTry.Why), then run setup\32_local_db_stop.bat again. The database was not stopped." }
    try {
      if (Test-L2LocalDbFreshStart) { throw "start_server.bat has just started the database (less than $FreshStartSeconds seconds ago), the Login / Game server of this folder is about to start - run setup\32_local_db_stop.bat again in a minute. The database was not stopped." }
      $login = Get-L2LocalDbLogin $Root
      $userName = ''; $loginSecret = ''
      if ($login) { $userName = $login.User; $loginSecret = $login.Password }
      $stopped = Stop-L2LocalDb $Root $userName $loginSecret
    } finally { $loginSecret = $null; $runLockTry.Lock.Dispose() }
    Log "SETUP 32 FINISHED (local database, -Stop): $stopped"
  } else {
    if (-not $mark) { exit 0 }
    Invoke-L2LocalDbKeep
  }
} catch {
  Log "SETUP 32 FAILED (local database, -$ModeName): $($_.Exception.Message)"
  exit 1
}
