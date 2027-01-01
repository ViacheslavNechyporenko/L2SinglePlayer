# Step 23: update the project from the main repository - one of its three branches - and rebuild the server.
#   main  = Stable, stage = Pre-release, dev = Experimental.
# How the files change - setup\23_update_tree.ps1 (ADR-0010, "snapshot -> switch -> check"): git never writes into the working folder;
# the version is laid out under backup\<tx>\new, every file that has to leave or be replaced is MOVED to backup\<tx>\files (a line in
# backup\<tx>\manifest.txt before each move), the new files are moved in, the folder is checked against the version, and only then
# git's index, the branch and HEAD are set. Any failure puts the snapshot back; a killed run is put back by the next run first
# (setup\logs\23_update_pending.txt; putting back - setup\23_update_restore.ps1). Nothing is overwritten and nothing is deleted.
#  0. one run at a time: setup\logs\23_update.lock is held for the whole run; a running step 09 (setup\logs\09_build_bots.lock)
#     refuses the run; the step 09 this step starts gets the token of the lock ($env:L2SP_UPDATE_TOKEN); 28.12 (ADR-2011): the mark of an
#     unfinished step 35 (setup\logs\35_world_reset_pending.txt) refuses every mode - a part of the world is in backup\ then;
#  1. checks before any change: Git is there (setup\28_git_find.ps1; none answers - step 28 runs as a child process and downloads
#     MinGit into tools\git, 14.12 owner's quiz), the Login / Game server is not running (a java with GameServer.jar / LoginServer.jar
#     on its command line, or server\libs\GameServer.jar / LoginServer.jar held by a program), the project's .git (if any) is readable;
#  2. no .git in the project folder (an install from a ZIP) -> git init; downloads the branch into refs/remotes/l2sp/<branch>
#     (git fetch with an explicit refspec: the user's own remotes are neither used nor changed). A branch the main repository has
#     rewritten (force push) is followed, the log says how many old commits left it;
#  3. the downloaded branch must have setup/23_update.ps1 - otherwise switching to it would remove the update itself: stop.
#     14.12 (owner's quiz): the Git in use is the MinGit of the project (tools\git), a new window finds no Git of its own and the
#     downloaded tip does not know tools\git (its setup/28_git_find.ps1 does not name it) - a WARNING line, the switch goes on;
#  4. an install from git: local changes in tracked files -> stop (the list goes to the log) - except the files the setup steps write
#     themselves (kb\l2db_quests.json of step 12, llm\VERSION.txt / start_llm.bat of step 08): they go to the backup and are replaced;
#     and except a file that is already the version of the branch, or differs from git only in line endings (CRLF / LF, text files).
#     The local branch <branch> has commits that no remote has -> stop. An install from a ZIP: the branch must have a .gitignore;
#     every file the version has not and its .gitignore does not name (and every untracked file under src) leaves for the backup -
#     more than -ExtraMaxFiles files or -ExtraMaxMb MB of them is a stop;
#  5. a new version: server\game\data\aibots is copied to backup\update_<time>\aibots_data (without kb\, map\, map_cache\, reports\
#     and agent.ini - setup\23_world.ps1); setup\logs\23_update_before.txt gets the branch and the commit from before (for -Undo), the
#     backup, the new branch and tip. Owner's quiz 03.12, before the switch: the log says when the target does not have every commit
#     of the current version (a return to an older or another version), the world formats of both (setup\world_format.txt of each
#     commit, no file - 1) go to tx.txt (world_format_from / world_format_to), a target with a smaller one is a warning line;
#  6. after the switch (an update or a switch, not -Undo; a git copy - the old version is known): every file of the old src\datapack
#     the new version has not is moved from server\game\data to backup\update_<time>\overlay_removed, and its original from
#     server\game\data_backup_l2bot (saved once by step 10) is put back - an old overlay script the new code does not compile with
#     would leave the server without every script (setup\23_update_overlay.ps1). tx.txt of the snapshot says overlay=pending
#     from its start, done or left:<N> after;
#     every -Branch run (also an up-to-date one) first finishes the overlay of the last finished operation that is not done (only
#     while HEAD is its target, else overlay=skipped); files that operation still cannot move away stop the run before anything else;
#     -WorldCopy <backup\...> (checked before any change - a copy that is not whole stops the run): the soul and the roads of the bots
#     come back from that copy (Restore-L2World of setup\23_world.ps1 - the world now goes to backup\world_<time> first);
#  7. runs step 09 (setup\09_build_bots.ps1 of the new files) when the server is installed; -SkipBuild skips it (the harness).
#     tx.txt of a new version says build=pending (setup\23_update_overlay.ps1) until a step 09 started here finishes (build=done); a later run builds while the
#     last finished operation is still pending (a build record newer than it counts as built).
#     Overlay files left (not moved, or moved without their original back, or not checked) - no step 09, FAILED naming them; a failed
#     return of the bots' data - step 09 still runs, then FAILED naming -RestoreWorld <the copy> to finish it.
# -Undo: back to the version of 23_update_before.txt, then step 09; the record is removed only after step 09 finished (or was not run).
#   A git version: the same switch to the old commit (its own snapshot backup\undo_<time>); a ZIP install: the snapshot of the update
#   is put back as a whole and .git goes. A run that stopped in the middle: -Undo only puts it back (one press - one action).
#   The undo touches neither the bots' data nor the overlay - the log says where the copy of the data is.
# -RestoreWorld <backup\...> [-Ledger]: no git, no build - the bots' data comes back from that copy (the soul, the roads; with -Ledger
#   the ledger too), with the same checks as an update (the server stopped, the locks of 23 and 09). Only a whole copy under backup\
#   (Find-L2WorldCopy); a return that stops in the middle says where the world from before it is - the same command finishes it.
# Log: setup\logs\23_update.log; the last line is "SETUP 23 FINISHED" / "SETUP 23 FAILED: <why>" (-Undo: "SETUP 23 UNDO ...";
# -RestoreWorld: "SETUP 23 FINISHED - the bots' data is back from <copy> ..." / "SETUP 23 FAILED: <why>").
# For the harness (tools\setup_test\GitStepTest.ps1): -GitRegistryRoots / -GitKnownDirs / -GitMachinePath / -GitUserPath - the places
# where Git is looked for (see 28_git_find.ps1); without them the real ones.
param([string]$Branch = '', [switch]$Undo, [string]$RepoUrl = 'https://github.com/ViacheslavNechyporenko/L2SinglePlayer.git', [switch]$SkipBuild,
  [int]$ExtraMaxFiles = 2000, [int]$ExtraMaxMb = 1024, [string]$WorldCopy = '', [string]$RestoreWorld = '', [switch]$Ledger,
  [string[]]$GitRegistryRoots = $null, [string[]]$GitKnownDirs = $null, $GitMachinePath = $null, $GitUserPath = $null)
$ErrorActionPreference = 'Continue'
$Root        = Split-Path -Parent $PSScriptRoot
$LogFile     = Join-Path $PSScriptRoot 'logs\23_update.log'
$BeforeFile  = Join-Path $PSScriptRoot 'logs\23_update_before.txt'
$PendingFile = Join-Path $PSScriptRoot 'logs\23_update_pending.txt'
$LockFile    = Join-Path $PSScriptRoot 'logs\23_update.lock'
$Lock09File  = Join-Path $PSScriptRoot 'logs\09_build_bots.lock'
$HalfWorldFile = Join-Path $PSScriptRoot 'logs\35_world_reset_pending.txt'
$EngineFile  = Join-Path $PSScriptRoot '23_update_tree.ps1'
# Tracked files the setup steps write themselves (path -> step): kb\l2db_quests.json - setup\12_l2db_import.ps1 (kb\tools\l2db_import.py
# writes it); llm\VERSION.txt and llm\start_llm.bat - setup\08_llm.ps1.
$StepWritten = @{ 'kb/l2db_quests.json' = '12'; 'llm/VERSION.txt' = '08'; 'llm/start_llm.bat' = '08' }
function Log {
  param($Text)
  Write-Host $Text
  Add-Content -LiteralPath $LogFile -Value $Text -Encoding UTF8
}
$RestoreFile = Join-Path $PSScriptRoot '23_update_restore.ps1'
$WorldFile   = Join-Path $PSScriptRoot '23_world.ps1'
$OverlayFile = Join-Path $PSScriptRoot '23_update_overlay.ps1'
if (Test-Path -LiteralPath $EngineFile) { . $EngineFile }
if (Test-Path -LiteralPath $RestoreFile) { . $RestoreFile }
if (Test-Path -LiteralPath $WorldFile) { . $WorldFile }
if (Test-Path -LiteralPath $OverlayFile) { . $OverlayFile }
# 12.12 (owner's quiz, ADR-0064): where Git is (setup\28_git_find.ps1 - Use-L2GitInPath); without the file - git of PATH only, as before.
# 14.12 (owner's quiz): no Git answers - step 28 (MinGit into tools\git) runs as a child process, as step 01 runs it.
$GitFindFile = Join-Path $PSScriptRoot '28_git_find.ps1'
$GitStepFile = Join-Path $PSScriptRoot '28_git.ps1'
if (Test-Path -LiteralPath $GitFindFile) { . $GitFindFile }

# Step locks of 23 and 09 (setup\logs\23_update.lock, 09_build_bots.lock): the holder keeps the file open for writing and lets others
# only read it - a second holder is refused, the token inside can be read. A killed holder frees the lock by itself.
# The same two functions are in setup\23_update.ps1, setup\09_build_bots.ps1 and setup\00_wizard.ps1 (the harness compares them).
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

# 14.12 (owner's quiz): old branches find Git only in PATH, and the MinGit of the project is never in PATH. When the git in use is that
# MinGit, a new window finds no Git of its own and the downloaded tip does not know tools\git - a WARNING line; the switch goes on.
function Write-L2GitBranchNote {
  param($RootDir, $BranchName, $TipSha)
  if (-not (Get-Command Test-L2GitTipKnowsProject -CommandType Function -ErrorAction SilentlyContinue)) { return }
  $gitInUse = @(Get-Command git -CommandType Application -ErrorAction SilentlyContinue) | Select-Object -First 1
  $projectGit = (Join-Path $RootDir 'tools\git') + '\'
  if ((-not $gitInUse) -or (-not ([string]$gitInUse.Source).StartsWith($projectGit, [StringComparison]::OrdinalIgnoreCase))) { return }
  if (Test-L2GitInNewWindow -MachinePath $GitMachinePath -UserPath $GitUserPath) { return }
  $knows = Test-L2GitTipKnowsProject -RepoDir $RootDir -Rev $TipSha
  if ($knows -eq $false) {
    Log "WARNING: branch $BranchName does not see the Git of the project folder (tools\git) - to come back from it with the wizard, Git must be installed on this PC (Git for Windows, https://git-scm.com). The switch goes on."
  } elseif ($null -eq $knows) {
    Log "Note: whether branch $BranchName sees the Git of the project folder (tools\git) could not be read - if the wizard of that branch does not find Git, install Git for Windows (https://git-scm.com)."
  }
}

# 30.12 (owner's word): the branch $BranchName ($TipSha) cannot start the database of this folder (database\local_db.json, step 32) - said
# before any change, the switch goes on (the launcher refuses it before it calls this step).
function Write-L2DbBranchNote {
  param($RootDir, $BranchName, $TipSha)
  if (-not [IO.File]::Exists((Join-Path $RootDir 'database\local_db.json'))) { return }
  $listed = Invoke-L2Git $RootDir @('ls-tree', '--name-only', "$TipSha", 'setup/32_local_db_run.ps1')
  if (($listed.Code -eq 0) -and (-not "$($listed.Out)".Trim())) {
    Log "WARNING: branch $BranchName does not know the database in the game folder (database\) - with it the server does not start until the way back (setup\23_update_undo.bat). The database itself stays as it is. The switch goes on."
  }
}

# A .git that git cannot read stops the step before any change (git would otherwise fail in the middle).
function Assert-L2GitDir {
  param($RepoDir)
  if (-not (Test-Path -LiteralPath (Join-Path $RepoDir '.git'))) { return }
  $probe = Invoke-L2Git $RepoDir @('rev-parse', '--git-dir')
  if ($probe.Code -ne 0) {
    throw "The .git folder of the project is broken (git: $(Get-L2FirstLine $probe.Err)). Rename .git and run again - the step then treats the folder as a ZIP install."
  }
}

# Where the project is now: the full SHA ('' - no commit yet: a ZIP install) and the branch ('' - detached HEAD).
function Get-L2Head {
  param($RepoDir)
  $now = @{ Sha = ''; Branch = '' }
  $head = Invoke-L2Git $RepoDir @('rev-parse', '--verify', '-q', 'HEAD^{commit}')
  if ($head.Code -ne 0) { return $now }
  $now.Sha = $head.Out.Trim()
  $name = Invoke-L2Git $RepoDir @('symbolic-ref', '-q', '--short', 'HEAD')
  if ($name.Code -eq 0) { $now.Branch = $name.Out.Trim() }
  return $now
}

# Downloads one branch of the main repository into refs/remotes/l2sp/<branch>. Tip - its full SHA now; OldTip - the tip of the
# last download ('' - none).
function Get-L2Branch {
  param($RepoDir, $Url, $BranchName)
  $got = @{ Tip = ''; OldTip = '' }
  $last = Invoke-L2Git $RepoDir @('rev-parse', '--verify', '-q', "refs/remotes/l2sp/$BranchName^{commit}")
  if ($last.Code -eq 0) { $got.OldTip = $last.Out.Trim() }
  $fetch = Invoke-L2Git $RepoDir @('fetch', '--no-tags', '--quiet', $Url, "+refs/heads/${BranchName}:refs/remotes/l2sp/$BranchName")
  if ($fetch.Code -ne 0) {
    $said = (($fetch.Err -split "`r?`n") | Where-Object { $_.Trim() } | ForEach-Object { $_.Trim() }) -join ' / '
    if (-not $said) { $said = "git gave no reason (exit code $($fetch.Code))." }
    throw "Download failed: $said"
  }
  $tip = Invoke-L2Git $RepoDir @('rev-parse', '--verify', '-q', "refs/remotes/l2sp/$BranchName^{commit}")
  if ($tip.Code -ne 0) { throw "Download failed: branch $BranchName did not arrive from $Url" }
  $got.Tip = $tip.Out.Trim()
  return $got
}

# How many commits of the last downloaded tip the new tip has not (0 - the branch only grew, or nothing was downloaded before).
function Get-L2Rewritten {
  param($RepoDir, $OldTip, $NewTip)
  if ((-not $OldTip) -or ($OldTip -eq $NewTip)) { return 0 }
  $grew = Invoke-L2Git $RepoDir @('merge-base', '--is-ancestor', $OldTip, $NewTip)
  if ($grew.Code -eq 0) { return 0 }
  $lost = Invoke-L2Git $RepoDir @('rev-list', '--count', $OldTip, '--not', $NewTip)
  if ($lost.Code -ne 0) { throw "git rev-list failed: $(Get-L2FirstLine $lost.Err)" }
  return [int]$lost.Out.Trim()
}

# Does the branch still have this step? Without it, switching to the branch removes the wizard's update with no way back from the wizard.
function Test-L2Updater {
  param($RepoDir, $BranchName)
  return ((Invoke-L2Git $RepoDir @('cat-file', '-e', "refs/remotes/l2sp/${BranchName}:setup/23_update.ps1")).Code -eq 0)
}

# Local changes split into the files the setup steps write ($StepMap: path -> step; Step - their paths) and the rest (Other).
function Split-L2Changes {
  param($Entries, $StepMap)
  $parts = @{ Step = @(); Other = @() }
  foreach ($entry in @($Entries)) {
    if (-not $entry) { continue }
    if ($StepMap -and $StepMap.ContainsKey($entry.Path)) { $parts.Step += $entry.Path } else { $parts.Other += $entry }
  }
  return $parts
}

# Local changes of tracked files (except the files of the setup steps) stop the run before any change. Owner's quiz 03.12: a file
# that is already the version the run goes to ($TargetSha, named $TargetLabel in the log) or differs from git only in line endings
# is not a change (Get-L2RealChanges); the log names those files. $TargetSha '' - no commit to go to (the undo of a ZIP install).
function Assert-L2NoLocalChanges {
  param($RepoDir, $StepMap, $Advice, $HeadSha, $TargetSha, $TargetLabel)
  $sorted = Get-L2RealChanges $RepoDir (Get-L2LocalChanges $RepoDir) $HeadSha $TargetSha
  if ($sorted.Same.Count -gt 0) {
    $what = if ($TargetSha) { "already match $TargetLabel, differ only in line endings, or are gone and not in $TargetLabel" } else { 'differ only in line endings' }
    Write-L2PathList "`n$($sorted.Same.Count) file(s) $what - not counted as changes:" $sorted.Same '  '
  }
  $changes = Split-L2Changes $sorted.Real $StepMap
  if ($changes.Other.Count -eq 0) { return }
  Log "`nLocal changes in tracked files:"
  foreach ($entry in $changes.Other) { Log "  $($entry.Code) $($entry.Path)" }
  throw "Local changes in tracked files ($($changes.Other.Count), the list is above). $Advice"
}

# True when the local branch <branch> has commits that no remote has: neither the new tip, nor the last downloaded tip ($OldTip),
# nor any other remote of the folder - somebody's own work.
function Test-L2OwnCommits {
  param($RepoDir, $BranchName, $OldTip)
  $local = Invoke-L2Git $RepoDir @('rev-parse', '--verify', '-q', "refs/heads/$BranchName")
  if ($local.Code -ne 0) { return $false }
  $revArgs = @('rev-list', '--max-count=1', "refs/heads/$BranchName", '--not', "refs/remotes/l2sp/$BranchName")
  if ($OldTip) { $revArgs += $OldTip }
  $revArgs += '--remotes'
  $own = Invoke-L2Git $RepoDir $revArgs
  if ($own.Code -ne 0) { throw "git rev-list failed: $(Get-L2FirstLine $own.Err)" }
  return [bool]$own.Out.Trim()
}

# 23_update_before.txt: branch, commit, time, backup, target, after; $null - no record.
function Read-L2UpdateBefore {
  param($RecordFile)
  $before = Read-L2KeyFile $RecordFile
  if ((-not $before) -or (-not $before.commit) -or (-not $before.branch)) { return $null }
  return $before
}

# The Login / Game server jars a program holds (a running server keeps them open): names of the held ones; a missing jar is not held.
function Get-L2BusyJars {
  param($RootDir)
  $busy = @()
  foreach ($jarName in 'GameServer.jar', 'LoginServer.jar') {
    $jarPath = Join-Path $RootDir "server\libs\$jarName"
    if (-not (Test-Path -LiteralPath $jarPath -PathType Leaf)) { continue }
    foreach ($access in [IO.FileAccess]::ReadWrite, [IO.FileAccess]::Read) {
      $stream = $null
      try { $stream = New-Object IO.FileStream($jarPath, [IO.FileMode]::Open, $access, [IO.FileShare]::None); break }
      catch [UnauthorizedAccessException] { continue }
      catch { $busy += "server\libs\$jarName"; break }
      finally { if ($stream) { $stream.Dispose() } }
    }
  }
  return $busy
}

# Did the last run of step 09 end well? Only the LAST end line counts - a refused second run adds its own line to the log of the
# running one, and the running one writes FINISHED after it.
function Test-L2BuildOk {
  param($LogPath)
  $said = "$(Get-Content -LiteralPath $LogPath -Raw -ErrorAction SilentlyContinue)"
  $marks = [regex]::Matches($said, 'SETUP 09 (FINISHED|FAILED)')
  return (($marks.Count -gt 0) -and ($marks[$marks.Count - 1].Groups[1].Value -eq 'FINISHED'))
}

# Step 09 of the files on the disk now, in its own process; it passes the lock of this step with the token. A failure stops this step.
# Returns $true - step 09 ran and finished; $false - the server is not installed (step 09 is not run).
function Invoke-L2Build {
  param($RootDir, $LockToken)
  if (-not (Test-Path -LiteralPath (Join-Path $RootDir 'server\game\config'))) {
    Log "`nThe server is not installed yet - finish the wizard steps (step 09 is not run now)."
    return $false
  }
  $step09 = Join-Path $RootDir 'setup\09_build_bots.ps1'
  $log09 = Join-Path $RootDir 'setup\logs\09_build_bots.log'
  if (-not (Test-Path -LiteralPath $step09)) { throw "step 09 failed - setup\09_build_bots.ps1 is missing" }
  Log "`n== Step 09: rebuild the server from the new files (its own log: setup\logs\09_build_bots.log) =="
  $env:L2SP_UPDATE_TOKEN = $LockToken
  try {
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $step09 | Out-Host
    $exitCode = $LASTEXITCODE
  } finally { Remove-Item -LiteralPath 'Env:\L2SP_UPDATE_TOKEN' -ErrorAction SilentlyContinue }
  if (($exitCode -ne 0) -or (-not (Test-L2BuildOk $log09))) { throw "step 09 failed - see 09_build_bots.log" }
  Log "Step 09 finished."
  return $true
}

# A run that stopped in the middle (the pointer is there): its snapshot is put back first. Returns the op of the pointer ('' - none).
function Complete-L2Pending {
  param($RootDir, $PointerFile)
  $pending = Read-L2Pending $PointerFile
  if (-not $pending) { return '' }
  $backupDir = Join-Path $RootDir $pending.backup
  # No tx.txt, but the folder is there: the files go back by its manifest (as with an empty tx.txt) - only a missing folder stops.
  if (-not (Test-Path -LiteralPath $backupDir -PathType Container)) {
    throw "The last run stopped in the middle, but its backup $($pending.backup) is missing - the files cannot be put back by this step. Delete setup\logs\23_update_pending.txt to go on with the folder as it is."
  }
  Log "The last run stopped in the middle - its files are put back first ($($pending.backup))."
  try { $null = Restore-L2Snapshot $RootDir $backupDir -KeepRecord:($pending.op -eq 'zipundo') }
  catch { throw (New-L2Final (Get-L2PutBackText 'The last run stopped in the middle' $_)) }
  return "$($pending.op)"
}

# The update. Returns Changed (the working files changed - step 09 must run), Undoable (a new version is in place, a record of this
# update is there for -Undo) and Overlay (Invoke-L2Overlay of the new version; $null - not run: no new version, or a ZIP install).
function Update-L2Project {
  param($RootDir, $BranchName, $Url, $StepMap, $Limits)
  $outcome = @{ Changed = $false; Undoable = $false; Overlay = $null }
  $gitDir = Join-Path $RootDir '.git'
  $madeGit = $false
  try {
    if (Test-Path -LiteralPath $gitDir) { Assert-L2GitDir $RootDir }
    else {
      Log "No .git in the project folder (an install from a ZIP) - it becomes a git copy of the main repository."
      $init = Invoke-L2Git $RootDir @('init', '-q')
      if ($init.Code -ne 0) { throw "git init failed: $(Get-L2FirstLine $init.Err)" }
      $madeGit = $true
    }
    $old = Get-L2Head $RootDir
    $wasBranch = if (-not $old.Sha) { 'none' } elseif ($old.Branch) { $old.Branch } else { 'detached' }
    $from = if ($old.Sha) { "$wasBranch $(Get-L2Short $old.Sha)" } else { 'a ZIP install' }
    Log "Now: $(if ($old.Sha) { $from } else { 'no commit (a ZIP install)' })"
    Log "Downloading branch $BranchName from $Url ..."
    $got = Get-L2Branch $RootDir $Url $BranchName
    $tip = $got.Tip
    Log "Branch $BranchName of the main repository: $(Get-L2Short $tip)"
    $lost = Get-L2Rewritten $RootDir $got.OldTip $tip
    if ($lost -gt 0) { Log "Branch $BranchName of the main repository was rewritten: $lost old commits are not in it any more (the last download had $(Get-L2Short $got.OldTip))." }
    Write-L2GitBranchNote $RootDir $BranchName $tip
    Write-L2DbBranchNote $RootDir $BranchName $tip
    if (-not (Test-L2Updater $RootDir $BranchName)) {
      throw "Branch $BranchName of the main repository has no setup/23_update.ps1 - switching to it would remove the wizard's update."
    }
    $policy = 'git'
    if ($old.Sha) {
      Assert-L2NoLocalChanges $RootDir $StepMap 'Commit them, or put the files back as they were, and run again.' $old.Sha $tip "branch $BranchName"
      if (Test-L2OwnCommits $RootDir $BranchName $got.OldTip) {
        throw "Local branch $BranchName has commits of its own that the main repository has not. Keep them on another branch, or remove the branch, and run again."
      }
      if (-not $got.OldTip) {
        $gone = Invoke-L2Git $RootDir @('rev-list', '--count', "refs/heads/$BranchName", '--not', "refs/remotes/l2sp/$BranchName")
        if (($gone.Code -eq 0) -and ([int]("0" + $gone.Out.Trim()) -gt 0)) {
          Log "Local branch $BranchName had $($gone.Out.Trim()) commits the main repository has not any more (they are on other remotes) - the branch follows the main repository."
        }
      }
    } else {
      $policy = 'zip'
      if ((Invoke-L2Git $RootDir @('cat-file', '-e', "${tip}:.gitignore")).Code -ne 0) {
        throw "Branch $BranchName of the main repository has no .gitignore - a ZIP install cannot be switched to it (its leftovers could not be told from the server, the client and the models)."
      }
    }
    # Owner's quiz 03.12: a return to an older (or another) version and the world formats of both versions - said before any change.
    $behindCount = ''
    if ($old.Sha) {
      $behindRes = Invoke-L2Git $RootDir @('rev-list', '--count', "$tip..$($old.Sha)")
      if ($behindRes.Code -eq 0) { $behindCount = $behindRes.Out.Trim() }
      if ((Invoke-L2Git $RootDir @('merge-base', '--is-ancestor', $old.Sha, $tip)).Code -ne 0) {
        Log "Note: return to an older (or another) version: $behindCount commit(s) of the current version are not in the target."
      }
    }
    $formatFrom = Get-L2WorldFormat $RootDir $old.Sha
    $formatTo = Get-L2WorldFormat $RootDir $tip
    Log "World format (setup\world_format.txt): the current version $formatFrom, the target $formatTo."
    $same = [bool]$old.Sha -and ($old.Sha -eq $tip) -and ($old.Branch -ceq $BranchName)
    $record = $null
    if (-not $same) {
      $record = @("branch=$wasBranch", "commit=$(if ($old.Sha) { $old.Sha } else { 'none' })", "time=$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')",
        "target=$BranchName", "after=$tip")
    }
    $spec = @{ TargetSha = $tip; TargetRef = "refs/heads/$BranchName"; Policy = $policy; Op = 'update'; Same = $same; StepMap = $StepMap
      MadeGit = $madeGit; RecordLines = $record; CopyData = (-not $same); MaxFiles = $Limits.Files; MaxMb = $Limits.Mb; Title = "$from -> $BranchName $(Get-L2Short $tip)"
      TxExtra = @("world_format_from=$formatFrom", "world_format_to=$formatTo") }
    # A new git version: the overlay is due (Invoke-L2Overlay sets done / left after the switch; a killed run leaves pending).
    if ($old.Sha -and (-not $same)) { $spec.TxExtra += 'overlay=pending' }
    # A new version needs step 09 (Get-L2BuildDue): build=pending until a step 09 of this step finishes (Set-L2BuildDone).
    if (-not $same) { $spec.TxExtra += 'build=pending' }
    $switch = Switch-L2Tree $RootDir $spec
  } catch {
    if ($_.Exception.Data['L2Final']) { throw }
    $why = Get-L2ErrorText $_
    if ($madeGit) {
      Remove-Item -LiteralPath $gitDir -Recurse -Force -ErrorAction SilentlyContinue
      if (Test-Path -LiteralPath $gitDir) { throw "$why The project files are not changed, but the .git folder made by this run could not be removed fully - delete it by hand ($gitDir)." }
      Log "The .git folder made by this run is removed."
      throw "$why The project files are not changed."
    }
    throw "$why The project files are not changed (.git may keep the downloaded branch)."
  }
  if ($switch.UpToDate) {
    Log "`nAlready up to date: $BranchName $(Get-L2Short $tip) - nothing to do."
    return $outcome
  }
  $outcome.Changed = $true
  Log ''
  Write-L2Summary $switch.BackupDir $switch.BackupRel $StepMap 'update'
  if ($switch.Op -eq 'leftovers') {
    Log "Already up to date; the leftovers moved to $($switch.BackupRel)\files (the record of the last update is kept)."
    return $outcome
  }
  if ($switch.Same) {
    # The same version, but files differed from it (assume-unchanged / skip-worktree, a file held at the last run): no new record.
    $placed = @(Read-L2Manifest (Join-Path $switch.BackupDir 'manifest.txt') | Where-Object { $_.Kind -in 'moved', 'added' }).Count
    Log "Already at $BranchName $(Get-L2Short $tip); $placed files put in place (the old ones are in $($switch.BackupRel)\files, the record of the last update is kept)."
    return $outcome
  }
  Log "Before the update: $wasBranch $(Get-L2Short $(if ($old.Sha) { $old.Sha } else { 'none' })) (kept in setup\logs\23_update_before.txt)"
  Log "`nUpdated: $from -> $BranchName $(Get-L2Short $tip)"
  if ($old.Sha) {
    $ahead = Invoke-L2Git $RootDir @('rev-list', '--count', "$($old.Sha)..$tip")
    Log "  commits new to this folder: $($ahead.Out.Trim()); commits of the old version not in the new one: $behindCount"
  }
  $outcome.Undoable = $true
  if ($formatTo -lt $formatFrom) {
    $worldCopyRel = if (Test-Path -LiteralPath (Join-Path $switch.BackupDir 'aibots_data')) { "$($switch.BackupRel)\aibots_data" } else { 'none (there was no server\game\data\aibots)' }
    Log "WARNING: the world format of the target ($formatTo) is older than the one of the current version ($formatFrom) - an older version may lose what a newer one wrote; the copy of the world - $worldCopyRel"
  }
  if ($old.Sha) { $outcome.Overlay = Invoke-L2Overlay $RootDir $switch.BackupDir $switch.BackupRel $old.Sha $tip }
  else { Log "`nDatapack overlay: not checked - the old version is not known (the first switch of a ZIP install)." }
  return $outcome
}

# The end of the log of a switch, built from manifest.txt: every file moved to files\ by name, the files written by the setup steps.
function Write-L2Summary {
  param($BackupDir, $BackupRel, $StepMap, $Op)
  $entries = @(Read-L2Manifest (Join-Path $BackupDir 'manifest.txt'))
  $moved = @($entries | Where-Object { $_.Kind -eq 'moved' })
  $added = @($entries | Where-Object { $_.Kind -eq 'added' })
  Log "Moved to $BackupRel\files: $($moved.Count)"
  foreach ($entry in $moved) { Log "  moved ($($entry.Reason)): $($entry.Path)" }
  Log "New files put in place: $($added.Count)"
  $when = if ($Op -eq 'undo') { 'the undo' } else { 'the update' }
  foreach ($entry in @($moved | Where-Object { $_.Reason -eq 'step' })) {
    $stepNo = $StepMap[$entry.Path]
    Log "$($entry.Path -replace '/', '\') was rewritten by step $stepNo - its copy is in $BackupRel\files; run step $stepNo again after $when."
  }
}

# Back to the version of the record. The record itself is removed by the caller after step 09.
function Undo-L2Update {
  param($RootDir, $StateFile, $StepMap, $Limits)
  $before = Read-L2UpdateBefore $StateFile
  if (-not $before) { throw "Nothing to undo: setup\logs\23_update_before.txt is missing (no update was made, or it was undone already)." }
  $gitDir = Join-Path $RootDir '.git'
  $updateRel = "$($before.backup)"
  $updateDir = if ($updateRel -and ($updateRel -ne '-')) { Join-Path $RootDir $updateRel } else { '' }
  $undoAdvice = 'Nothing was changed. Put the files back as they were (or keep a copy of them) and run the undo again.'
  if ($before.commit -eq 'none') {
    # Before the update the folder was a ZIP install: the snapshot of the update goes back as a whole, .git goes. Done already - only
    # by the mark undone=<time> that a finished putting back writes into the record (it stays until step 09 finished).
    if ($before.undone) { Log "The folder is a ZIP install already (the undo put it back at $($before.undone)) - the files are not touched, only step 09 runs again."; return }
    if (-not (Test-Path -LiteralPath $gitDir)) {
      throw ".git is missing, but the undo was not done - the files of the version before the update are in $updateRel\files, the record is kept (setup\logs\23_update_before.txt). Nothing was changed."
    }
    Assert-L2GitDir $RootDir
    $now = Get-L2Head $RootDir
    if ((-not $updateDir) -or (-not (Test-Path -LiteralPath $updateDir))) { throw "The backup of the update ($updateRel) is missing - the ZIP install cannot be put back. Nothing was changed." }
    if (-not (Test-Path -LiteralPath (Join-Path $updateDir 'manifest.txt'))) {
      throw "The backup of the update ($updateRel) has no manifest.txt - it was made by an older version of this step, and the ZIP install cannot be put back by the undo. Nothing was changed."
    }
    $tx = Read-L2KeyFile (Join-Path $updateDir 'tx.txt')
    if ((-not $tx) -or ($tx.target_sha -ne $before.after)) { throw "The backup $updateRel is not the one of the update in the record. Nothing was changed." }
    if ($now.Sha -ne $before.after) { throw "The folder is at $(Get-L2Short $now.Sha), not at the version of the update ($(Get-L2Short $before.after)) - the ZIP install cannot be put back. Nothing was changed." }
    Assert-L2NoLocalChanges $RootDir $StepMap $undoAdvice $now.Sha '' ''
    # A link on a path of the snapshot stops the undo before the pointer: nothing outside the project is touched.
    Assert-L2NoLinks $RootDir @(Read-L2Manifest (Join-Path $updateDir 'manifest.txt') | ForEach-Object { $_.Path })
    Write-L2KeyFile $PendingFile @("backup=$updateRel", 'op=zipundo')
    try { $count = Restore-L2Snapshot $RootDir $updateDir -KeepRecord }
    catch { throw (New-L2Final (Get-L2PutBackText 'The undo stopped' $_)) }
    $gitWord = if (Test-Path -LiteralPath $gitDir) { '.git is kept (it was there before the update)' } else { '.git removed' }
    Log "`nThe ZIP install is back: $count files put back, the files of the update are in $updateRel\aside, $gitWord."
  } else {
    if (-not (Test-Path -LiteralPath $gitDir)) { throw "No .git in the project folder - the update cannot be undone with git. Nothing was changed." }
    Assert-L2GitDir $RootDir
    $known = Invoke-L2Git $RootDir @('cat-file', '-e', "$($before.commit)^{commit}")
    if ($known.Code -ne 0) { throw "Commit $(Get-L2Short $before.commit) of 23_update_before.txt is not in this folder's git. Nothing was changed." }
    $targetRef = 'detached'
    if ($before.branch -ne 'detached') {
      $targetRef = "refs/heads/$($before.branch)"
      # The branch may point only at the commit from before or at the one the update put there - anything else is somebody's work.
      $tipNow = Invoke-L2Git $RootDir @('rev-parse', '--verify', '-q', $targetRef)
      if (($tipNow.Code -eq 0) -and ($tipNow.Out.Trim() -ne $before.commit) -and ($tipNow.Out.Trim() -ne $before.after)) {
        throw "Branch $($before.branch) has commits of its own since the update - undo would drop them from the branch. Nothing was changed."
      }
    }
    $now = Get-L2Head $RootDir
    if ($now.Sha -eq $before.commit) {
      Log "The folder is at $($before.branch) $(Get-L2Short $before.commit) already (an earlier undo got this far) - the files are not touched, only step 09 runs again."
      return
    }
    Assert-L2NoLocalChanges $RootDir $StepMap $undoAdvice $now.Sha $before.commit "the version of the undo ($($before.branch) $(Get-L2Short $before.commit))"
    $nowLabel = "$(if ($now.Branch) { $now.Branch } else { 'detached' }) $(Get-L2Short $now.Sha)"
    $spec = @{ TargetSha = $before.commit; TargetRef = $targetRef; Policy = 'git'; Op = 'undo'; Same = $false; StepMap = $StepMap; MadeGit = $false
      RecordLines = $null; CopyData = $false; MaxFiles = $Limits.Files; MaxMb = $Limits.Mb; Title = "$nowLabel -> $($before.branch) $(Get-L2Short $before.commit)" }
    try { $switch = Switch-L2Tree $RootDir $spec }
    catch {
      if ($_.Exception.Data['L2Final']) { throw }
      throw "$(Get-L2ErrorText $_) Nothing was changed."
    }
    Log ''
    Write-L2Summary $switch.BackupDir $switch.BackupRel $StepMap 'undo'
    Log "`nBack to: $($before.branch) $(Get-L2Short $before.commit) (it was $nowLabel)"
    if ($updateDir -and (Test-Path -LiteralPath (Join-Path $updateDir 'files'))) { Log "Files moved away by the update are not put back - they are in $updateRel\files" }
  }
  if ($updateDir -and (Test-Path -LiteralPath (Join-Path $updateDir 'aibots_data'))) {
    Log "The bots' data is NOT put back by itself: the copy from before the update is $updateRel\aibots_data - to put the bots' memory back, use the button 'Return the bots' data from a copy' of step 8 of the wizard, or run setup\23_update.bat -RestoreWorld `"$updateRel`" (the server stopped)."
  }
}

[void][IO.Directory]::CreateDirectory((Split-Path -Parent $LogFile))
$Tag = if ($Undo) { 'SETUP 23 UNDO' } else { 'SETUP 23' }
$Limits = @{ Files = $ExtraMaxFiles; Mb = $ExtraMaxMb }
# One run at a time; a running step 09 refuses the run too. A refused run does not truncate the log - it adds its own last line.
$LockToken = [guid]::NewGuid().ToString('N')
$lock = Enter-L2StepLock $LockFile $LockToken
if (-not $lock) {
  $refusal = "`n$Tag FAILED: Another update is running (setup\logs\23_update.lock is held) - wait until its window says FINISHED, then run again."
  Write-Host $refusal
  try { Add-Content -LiteralPath $LogFile -Value $refusal -Encoding UTF8 -ErrorAction Stop } catch { }
  exit 1
}
$failedRun = $false
try {
  if ((Test-L2StepLock $Lock09File).Held) {
    $refusal = "`n$Tag FAILED: Step 09 (build) is running (setup\logs\09_build_bots.lock is held) - wait until its window says FINISHED, then run again."
    Write-Host $refusal
    try { Add-Content -LiteralPath $LogFile -Value $refusal -Encoding UTF8 -ErrorAction Stop } catch { }
    $failedRun = $true
  } elseif (Test-Path -LiteralPath $HalfWorldFile) {
    # 28.12 (ADR-2011): step 35 stopped in the middle - a part of the world is in backup\. No mode goes on: the files of the project, the
    # copies of the world and its return would be made of a half of it.
    $refusal = "`n$Tag FAILED: Finish the change of the world first (setup\logs\35_world_reset_pending.txt: step 35 is not finished): in the launcher, Diagnostics, the button Continue; or by hand - setup\35_world_reset.bat (a new world) or setup\35_world_reset_undo.bat (the earlier one back). Then run again. Nothing was changed."
    Write-Host $refusal
    try { Add-Content -LiteralPath $LogFile -Value $refusal -Encoding UTF8 -ErrorAction Stop } catch { }
    $failedRun = $true
  } else {
    Set-Content -LiteralPath $LogFile -Value "23_update $(Get-Date)" -Encoding UTF8
    try {
      # 1. Before any change: the engine, Git, a stopped server, a known branch.
      foreach ($part in @(@('Switch-L2Tree', '23_update_tree.ps1'), @('Restore-L2Snapshot', '23_update_restore.ps1'), @('Restore-L2World', '23_world.ps1'), @('Resume-L2Overlay', '23_update_overlay.ps1'))) {
        if (-not (Get-Command $part[0] -CommandType Function -ErrorAction SilentlyContinue)) { throw "setup\$($part[1]) is missing - get the files of the project again." }
      }
      if ($RestoreWorld -and ($Undo -or $Branch -or $WorldCopy)) { throw "-RestoreWorld goes alone (with -Ledger or without) - not with -Branch, -Undo or -WorldCopy." }
      if ($Undo -and $WorldCopy) { throw "-WorldCopy does not go with -Undo (the undo does not touch the bots' data; -WorldCopy goes with -Branch only)." }
      if ($WorldCopy -and (-not $Branch)) { throw "-WorldCopy goes with -Branch only (the undo does not touch the bots' data)." }
      if ($Ledger -and (-not $RestoreWorld)) { throw "-Ledger goes with -RestoreWorld only (a switch with -WorldCopy never puts the ledger back)." }
      if ((-not $Undo) -and (-not $RestoreWorld) -and ($Branch -cnotin 'main', 'stage', 'dev')) { throw "-Branch must be main, stage or dev (got '$Branch')." }
      # A Git found outside PATH of this process (the MinGit of the project, PATH of the machine / the user, the registry) - its cmd folder
      # goes in front of PATH. None - step 28 downloads MinGit into tools\git (its own process, no pipe), then Git is looked for again.
      if ((-not $RestoreWorld) -and (Get-Command Use-L2GitInPath -CommandType Function -ErrorAction SilentlyContinue)) {
        $gitSeen = Use-L2GitInPath -RegistryRoots $GitRegistryRoots -KnownDirs $GitKnownDirs -MachinePath $GitMachinePath -UserPath $GitUserPath
        if ((-not $gitSeen) -and (Test-Path -LiteralPath $GitStepFile -PathType Leaf)) {
          Log "Git not found - running step 28 (setup\28_git.ps1: MinGit, about 50 MB, into tools\git; its log setup\logs\28_git.log)"
          & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $GitStepFile
          Log "step 28 ended with code $LASTEXITCODE"
          $gitSeen = Use-L2GitInPath -RegistryRoots $GitRegistryRoots -KnownDirs $GitKnownDirs -MachinePath $GitMachinePath -UserPath $GitUserPath
        }
        if ($gitSeen) { Log "git found ($($gitSeen.Source)): $($gitSeen.Exe)" }
      }
      if ((-not $RestoreWorld) -and (-not (Get-Command git -CommandType Application -ErrorAction SilentlyContinue))) { throw "Git is not installed - step 28 downloads MinGit into tools\git of the project: the button Download Git of the wizard (step Build or Update) or setup\28_git.bat (its log setup\logs\28_git.log), then run again." }
      $running = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match 'GameServer\.jar|LoginServer\.jar' }
      if ($running) { throw "Server is running (java pid $($running.ProcessId -join ', ')). Close the Login and Game server windows and run again." }
      $heldJars = @(Get-L2BusyJars $Root)
      if ($heldJars.Count -gt 0) { throw "Server is running ($($heldJars -join ', ') in use by a program). Close the Login and Game server windows and run again." }

      # -RestoreWorld: no git at all - a run of the update that stopped in the middle is put back by the next update or undo.
      $pendingOp = if ($RestoreWorld) { '' } else { Complete-L2Pending $Root $PendingFile }
      if ($RestoreWorld) {
        # No git, no build: the bots' data comes back from the copy (setup\23_world.ps1); the files of the project are not touched.
        $found = Find-L2WorldCopy $Root $RestoreWorld
        if ($found.Problem) { throw "$($found.Problem). Nothing was changed." }
        $worldRel = Get-L2WorldRel $Root $found.Dir
        if (Test-Path -LiteralPath $PendingFile) { Log "Note: the last run of the update stopped in the middle - the next update or undo puts its files back (the bots' data is not part of it)." }
        try { $back = Restore-L2World -RootDir $Root -CopyDir $found.Dir -Ledger:$Ledger -Log ${function:Log} }
        catch {
          $worldBackup = "$($_.Exception.Data['L2WorldBackup'])"
          if (-not $worldBackup) { throw }
          $ledgerArg = if ($Ledger) { ' -Ledger' } else { '' }
          throw "returning the bots' data from $worldRel stopped in the middle: $((Get-L2ErrorText $_).TrimEnd('.')). The world from before it is in $worldBackup\aibots_data; run the same command again to finish it (or -RestoreWorld `"$worldBackup`"$ledgerArg to go back)."
        }
        Log "`n$Tag FINISHED - the bots' data is back from $worldRel (the world from before it: $($back.BackupRel)\aibots_data). Start the server (start_server.bat)."
      } elseif ($Undo -and ($pendingOp -eq 'rollback')) {
        # One press - one action: the unfinished run is back, the undo of the last update is the next press.
        Log "`n$Tag FINISHED - the unfinished run is put back; nothing else was undone. Press the undo again to go back to the version before the last update."
      } elseif ($Undo) {
        Undo-L2Update $Root $BeforeFile $StepWritten $Limits
        if (-not $SkipBuild) { $null = Invoke-L2Build $Root $LockToken }
        # Only now: a failed step 09 keeps the record, and the undo can be run again.
        try { Remove-Item -LiteralPath $BeforeFile -Force -ErrorAction Stop }
        catch { throw "the undo is done, but setup\logs\23_update_before.txt could not be removed ($(Get-L2ErrorText $_)) - delete it by hand." }
        Log "The record of the update (setup\logs\23_update_before.txt) is removed."
        Log "`n$Tag FINISHED - start the server (start_server.bat)."
      } else {
        # -WorldCopy: the copy is checked before the switch - a copy that cannot be used stops the run before any change.
        $worldSource = ''
        $worldRel = ''
        if ($WorldCopy) {
          $found = Find-L2WorldCopy $Root $WorldCopy
          if ($found.Problem) { throw "-WorldCopy: $($found.Problem). Nothing was changed." }
          $worldSource = $found.Dir
          $worldRel = Get-L2WorldRel $Root $worldSource
          Log "After the switch the bots' memory and roads come back from $worldRel (-WorldCopy; the ledger is not touched)."
        }
        # The overlay a killed or failed run left on the last finished operation - before anything else (also when up to date).
        # Files it could not move away stop the run here: nothing else is done, the same command does that operation again.
        $overlays = @()
        $resumed = Resume-L2Overlay $Root
        if ($resumed) {
          if (($resumed.Stuck.Count + $resumed.NoStock.Count) -gt 0) {
            throw "the datapack overlay of the last update ($($resumed.BackupRel)) is not finished: $(Get-L2OverlayLeft @($resumed)) - nothing else was done; fix it and run the same command again."
          }
          $overlays += $resumed
        }
        # A finished operation whose step 09 never ran after it (tx.txt build=pending, no build record newer than it) - built below.
        $buildDue = Get-L2BuildDue $Root
        $result = Update-L2Project $Root $Branch $RepoUrl $StepWritten $Limits
        if ($result.Overlay) { $overlays += $result.Overlay }
        # Order: the overlay (above), the bots' data (a failure is kept for the end line), the build, the end line.
        $worldError = ''
        if ($worldSource) {
          if (-not $result.Undoable) { Log "`nNo new version was put in place - the bots' data is not touched (the copy $worldRel is not used)." }
          elseif (-not (Test-Path -LiteralPath (Join-Path $Root 'server\game\data'))) { Log "`nThe server is not installed - the bots' data is not touched (the copy $worldRel is not used)." }
          else {
            try { $null = Restore-L2World -RootDir $Root -CopyDir $worldSource -Log ${function:Log} }
            catch {
              $worldBackup = "$($_.Exception.Data['L2WorldBackup'])"
              $worldWhy = (Get-L2ErrorText $_).TrimEnd('.')
              $worldWord = if ($worldBackup) { 'stopped' } else { 'not returned' }
              Log "  ${worldWord}: $worldWhy"
              # A backup of the world was made: the return stopped in the middle - the same copy finishes it. No backup: a refusal
              # before any change (a link in the world, the copy of the world failed) - nothing to finish (review 03.12).
              if ($worldBackup) { $worldError = "returning the bots' data stopped: $worldWhy (the world from before it is in $worldBackup\aibots_data) - run setup\23_update.bat -RestoreWorld `"$worldRel`" (the server stopped) to finish it." }
              else {
                $plainWhy = ($worldWhy -replace '^Nothing was changed: ', '') -replace "\.? The bots' data is not changed$", ''
                $worldError = "the bots' data was not returned: $plainWhy. The bots' data was not changed."
              }
            }
          }
        }
        $overlayText = Get-L2OverlayLeft $overlays
        if ($overlayText) {
          throw "the update is done, but $overlayText - step 09 is not run; then run the same command again (it finishes the overlay and runs step 09)$(if ($worldError) { "; $worldError" } else { '.' })"
        }
        $changed = [bool]$result.Changed -or [bool]$buildDue
        if ($buildDue -and (-not $result.Changed) -and (-not $SkipBuild)) { Log "The last update ($($buildDue.Rel)) was not built yet (tx.txt build=pending) - step 09 runs now." }
        # Already up to date, but the last step 09 did not finish (a failed build after an earlier update) - it runs again.
        $lastBuildOk = Test-L2BuildOk (Join-Path $Root 'setup\logs\09_build_bots.log')
        if ((-not $changed) -and (-not $lastBuildOk) -and (-not $SkipBuild)) { Log "The last step 09 did not finish - it runs again." }
        $built = $false
        if (($changed -or (-not $lastBuildOk)) -and (-not $SkipBuild)) {
          try { $built = Invoke-L2Build $Root $LockToken }
          catch { if ($worldError) { throw "$(Get-L2ErrorText $_); $worldError" } else { throw } }
          if ($built) { Set-L2BuildDone $Root @($buildDue) }
        }
        if ($result.Undoable) { Log "`nUndo: setup\23_update_undo.bat" }
        if ($worldError) { throw "the update is done$(if ($built) { ' and built' }), but $worldError" }
        Log "`n$Tag FINISHED - start the server (start_server.bat)."
      }
    } catch {
      $why = if (Get-Command Get-L2ErrorText -CommandType Function -ErrorAction SilentlyContinue) { Get-L2ErrorText $_ } else { "$($_.Exception.Message)" }
      Log "`n$Tag FAILED: $why"
      $failedRun = $true
    }
  }
} finally {
  $lock.Dispose()
}
if ($failedRun) { exit 1 }
