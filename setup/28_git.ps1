# Step 28 (14.12, owner's quiz; replaces the Git for Windows installer of 12.12, ADR-0064): MinGit 2.56.1 (the portable Git of Git for
# Windows, the pinned official archive from GitHub) unpacked into the project folder, tools\git - as JDK and Ant are. Step 01 clones
# the server core with git, step 23 updates the project with it; both run this step themselves when no Git answers. The finding of
# Git is setup\28_git_find.ps1 (dot-sourced): the MinGit of the project is its candidate 'project' (tools\git\cmd\git.exe).
#  Nothing outside the project folder: this step never sets an environment variable of the machine or of the user, never writes the
#  registry, never changes a configuration of git (etc\gitconfig of MinGit stays as shipped), makes no entry in Windows Settings - Apps.
#  MinGit is not in PATH of a new window by design - steps 01, 23, 07, 00_check and the wizard find it themselves.
#  One run at a time: setup\logs\28_git.lock is held for the whole run of the step and of the undo (as the locks of steps 09 / 23:
#  the holder keeps the file open for writing, others may only read the token - the PID of the holder; a killed holder frees it by
#  itself). It is taken before the log starts: a second run never touches the log of the first one, it says "SETUP 28 FAILED: step 28
#  already runs ..." on the screen only and exits 1. The log starts anew right after the lock.
#  The record of this step: setup\logs\28_git_state.json, format 2 - kind mingit, version, archive, sha256, url, target_dir,
#  git_exe_print (the print of <target>\cmd\git.exe: size | CreationTimeUtc ticks | LastWriteTimeUtc ticks - a file put there again
#  has another creation time) and made_utc; written atomically (a temporary file, then replaced). A record of format 1 is the Git for
#  Windows the 12.12 version of this step installed: the install says so in one line and goes on (a new record replaces it when
#  MinGit is unpacked), the undo refuses it (that Git is removed via Windows Settings - Apps).
#  The install - what is found decides, before anything is downloaded:
#   - <target>\cmd\git.exe answers: made by this step (a record of format 2 for this folder with the same print) - FINISHED; no record
#     of format 2 and it answers the pinned version (a run killed between the move and the record) - the record is written (adopted),
#     FINISHED; any other answer - FINISHED, that Git is used and left alone;
#   - a Git found by Find-L2GitUsable of 28_git_find.ps1 (PATH of this process, PATH of the machine / the user, the registry, the
#     known folders) - FINISHED, nothing downloaded (the log names it);
#   - <target> is there and does not answer: an empty folder is removed; made by this step (its record names the folder) - it is
#     renamed aside to backup\git\broken_<time> (never deleted) and MinGit is unpacked anew: steps 01 and 23 run this step without a
#     question, and a broken folder (an antivirus took git.exe) cannot be told apart by the print, so a refusal would leave the user
#     with nothing to press; not made by this step - a refusal naming the folder, nothing deleted;
#   - nothing - MinGit is downloaded and unpacked.
#  The download: 64-bit Windows, else a refusal (the archive is 64-bit); an elevated window is allowed (a WARNING line: the folder is
#  owned by the administrators then). The pinned archive goes to backup\git\MinGit-2.56.1.2-64-bit.zip.part (30.12: by curl.exe of
#  Windows, setup\36_download_lib.ps1, as steps 01, 36 and 37 do it; a .part that is there is gone on with, a failed download keeps it),
#  its size and SHA-256 are checked, then it is renamed; an archive that is there already is checked again, a wrong one is deleted and
#  downloaded anew.
#  The unpack goes into backup\git\MinGit-2.56.1.2-64-bit.unpack: under backup\ (ignored by git, left out by step 23, never a candidate
#  of the finder - a half-unpacked folder is never taken for a Git) and on the volume of the project (the move into tools\git is a
#  rename). Every name of the archive is checked first (no full path, no drive, no '..', the full path stays under the staging folder)
#  - one bad name and nothing is unpacked. A staging folder that is there is left by a killed run - removed, unpacked anew.
#  <staging>\cmd\git.exe must answer exactly "git version 2.56.1.windows.2", else FAILED and tools\git is not made. Then the staging
#  folder is renamed to tools\git, git.exe asked again, the record written, the archive deleted (an archive left by a run stopped
#  just before that is deleted by the next run, which finds tools\git its own and answering).
#  -Undo: only a folder this step made - a record of format 2 for this folder and <target>\cmd\git.exe with the print of the record
#  (no record and no folder - nothing to undo; no record, another print - a refusal "not made by this step"). A program running from
#  the folder - a refusal. The folder is renamed aside to backup\git\removed_<time> first (a held file makes the rename fail - a
#  refusal, nothing half-deleted), then deleted, then the record.
# For the harness (tools\setup_test\GitStepTest.ps1): -ArchiveUrl / -ArchiveSha256 / -ArchiveBytes, -TargetDir, -StateFile, -ArchiveDir,
# -LogFile, -LockFile, -RegistryRoots / -KnownDirs / -MachinePath / -UserPath (see 28_git_find.ps1), -AssumeElevated (the WARNING of
# an elevated window), -Assume32Bit (the refusal of 32-bit Windows).
# Log: setup\logs\28_git.log.
param([switch]$Undo,
  [string]$ArchiveUrl = 'https://github.com/git-for-windows/git/releases/download/v2.56.1.windows.2/MinGit-2.56.1.2-64-bit.zip',
  [string]$ArchiveSha256 = 'e9a9cad9be796c049d2bf709aadb728d85615011675b8e0c67548bda66f30d28',
  [long]$ArchiveBytes = 52686313, [string]$TargetDir = '', [string]$StateFile = '', [string]$ArchiveDir = '', [string]$LogFile = '',
  [string]$LockFile = '', [string[]]$RegistryRoots = $null, [string[]]$KnownDirs = $null, $MachinePath = $null, $UserPath = $null,
  [switch]$AssumeElevated, [switch]$Assume32Bit)
$ErrorActionPreference = 'Stop'

# The step lock (the same two functions as in setup\23_update.ps1): the holder keeps the file open for writing and lets others only
# read it - a second holder is refused, the token inside can be read. A killed holder frees the lock by itself.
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

# One run at a time: the lock first, before the log - a second run must not start the log of the running one anew.
if (-not $LockFile) {
  $LockFile = Join-Path $PSScriptRoot 'logs\28_git.lock'
}
$stepLock = $null
try {
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LockFile))
  $stepLock = Enter-L2StepLock $LockFile "$PID"
} catch { $stepLock = $null }
if (-not $stepLock) {
  $lockState = Test-L2StepLock $LockFile
  $reason = if ($lockState.Held) { "step 28 already runs (the lock $LockFile is held$(if ($lockState.Token) { " by PID $($lockState.Token)" })) - wait until it ends, then run this step again. Nothing was changed." } else { "the lock $LockFile cannot be opened. Nothing was changed." }
  if ($Undo) { Write-Host "`nSETUP 28 UNDO FAILED: $reason" } else { Write-Host "`nSETUP 28 FAILED: $reason" }
  exit 1
}

# The log starts anew before anything else (as steps 12, 24 and 27): a step that stops later never leaves the end line of an earlier run.
# A log that cannot be started - the end line on the screen only, exit 1.
if (-not $LogFile) {
  $LogFile = Join-Path $PSScriptRoot 'logs\28_git.log'
}
try {
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $LogFile) | Out-Null
  Set-Content -LiteralPath $LogFile -Value "28_git $(Get-Date)" -Encoding UTF8
} catch {
  $reason = "the log $LogFile cannot be started - $($_.Exception.Message)"
  if ($Undo) { Write-Host "`nSETUP 28 UNDO FAILED: $reason" } else { Write-Host "`nSETUP 28 FAILED: $reason" }
  exit 1
}

function Log { param($Message) Write-Host $Message; Add-Content -LiteralPath $LogFile -Value $Message -Encoding UTF8 }

# A path from the project folder when it is inside it, else the full path.
function Get-L2GitShown {
  param([string]$FullPath)
  if ($FullPath.StartsWith($Root + '\', [StringComparison]::OrdinalIgnoreCase)) { return $FullPath.Substring($Root.Length + 1) }
  return $FullPath
}

# The print of a file: "<length>|<CreationTimeUtc ticks>|<LastWriteTimeUtc ticks>"; '' - no file.
function Get-L2GitFilePrint {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return '' }
  $fileInfo = New-Object IO.FileInfo($FilePath)
  return "$($fileInfo.Length)|$($fileInfo.CreationTimeUtc.Ticks)|$($fileInfo.LastWriteTimeUtc.Ticks)"
}

# The record written atomically: a temporary file next to it, then replaced (as Save-L2BuildRecord of step 09).
function Save-L2GitRecord {
  param($RecordTable)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($StateFile))
  $temp = $StateFile + '.tmp'
  [IO.File]::WriteAllText($temp, (ConvertTo-Json -InputObject $RecordTable -Depth 4), (New-Object System.Text.UTF8Encoding($false)))
  if ([IO.File]::Exists($StateFile)) { [IO.File]::Replace($temp, $StateFile, [NullString]::Value) } else { [IO.File]::Move($temp, $StateFile) }
}

# The record of this step: @{ Why; Format; Data }. Why '' - read and checked; 'none' - no file; otherwise why it cannot be used.
# Format 1 (Git for Windows of the 12.12 version) is only told apart; format 2 is checked field by field.
function Read-L2GitOwnRecord {
  param()
  $read = @{ Why = ''; Format = 0; Data = $null }
  if (-not [IO.File]::Exists($StateFile)) { $read.Why = 'none'; return $read }
  try {
    $text = (New-Object System.Text.UTF8Encoding($false, $true)).GetString([IO.File]::ReadAllBytes($StateFile)).TrimStart([char]0xFEFF)
    $data = ConvertFrom-Json $text
  } catch { $read.Why = "it cannot be read: $($_.Exception.Message)"; return $read }
  if ($data -isnot [Management.Automation.PSCustomObject]) { $read.Why = 'not a JSON object'; return $read }
  if ($data.format -eq 1) { $read.Format = 1; $read.Data = $data; return $read }
  if ($data.format -ne 2) { $read.Why = "format '$($data.format)', 2 expected"; return $read }
  $targetText = [string]$data.target_dir
  $targetFull = ''
  try { if ($targetText -and [IO.Path]::IsPathRooted($targetText)) { $targetFull = [IO.Path]::GetFullPath($targetText) } } catch { $targetFull = '' }
  $damaged = ''
  if ([string]$data.kind -ne 'mingit') { $damaged = "kind '$($data.kind)', mingit expected" }
  elseif ((-not $targetFull) -or ($targetFull.TrimEnd('\') -cne $targetText.TrimEnd('\'))) { $damaged = "target_dir '$targetText' is not a full path" }
  elseif ([string]$data.version -notmatch '^\d+\.\d+\.\d+(\.windows\.\d+)?$') { $damaged = "version '$($data.version)'" }
  elseif ([string]$data.sha256 -notmatch '^[0-9a-f]{64}$') { $damaged = "sha256 '$($data.sha256)' is not 64 hex digits" }
  elseif ([string]$data.git_exe_print -notmatch '^\d+\|\d+\|\d+$') { $damaged = "git_exe_print '$($data.git_exe_print)'" }
  if ($damaged) { $read.Why = "it is damaged: $damaged"; return $read }
  $read.Format = 2
  $read.Data = $data
  return $read
}

# The record of format 2 for $Folder now: the pinned archive, the print of <Folder>\cmd\git.exe.
function Write-L2GitRecord {
  param([string]$Folder)
  $table = [ordered]@{ format = 2; kind = 'mingit'; version = $PinnedVersion; archive = $ArchiveName; sha256 = $ArchiveSha256.ToLowerInvariant(); url = $ArchiveUrl
    target_dir = $Folder; git_exe_print = (Get-L2GitFilePrint (Join-Path $Folder 'cmd\git.exe'))
    made_utc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ', [Globalization.CultureInfo]::InvariantCulture) }
  Save-L2GitRecord $table
  Log "Record: $(Get-L2GitShown $StateFile) (format 2, print of cmd\git.exe $($table.git_exe_print))"
}

# Is the record a record of this step for that folder with the print of its git.exe now.
function Test-L2GitOurs {
  param($Record, [string]$Folder, [bool]$WithPrint)
  if ($Record.Format -ne 2) { return $false }
  if (([string]$Record.Data.target_dir).TrimEnd('\') -ine $Folder) { return $false }
  if (-not $WithPrint) { return $true }
  return ((Get-L2GitFilePrint (Join-Path $Folder 'cmd\git.exe')) -ceq [string]$Record.Data.git_exe_print)
}

# The archive at $ArchiveFile, checked (its size and SHA-256): the one that is there, else it is downloaded to <file>.part and renamed after
# the check. Everything of the library stays inside this function; it writes to the log of this step.
function Get-L2GitArchive {
  param()
  $downloadLib = Join-Path $PSScriptRoot '36_download_lib.ps1'
  if (-not [IO.File]::Exists($downloadLib)) { throw 'setup\36_download_lib.ps1 was not found - the setup folder is not whole, update the project. Nothing was downloaded.' }
  . $downloadLib
  Initialize-Children -stepStays
  $archivePin = @{ Name = $ArchiveName; Urls = @(([Uri]$ArchiveUrl).AbsoluteUri); Size = $ArchiveBytes; Sha = $ArchiveSha256.ToLowerInvariant() }
  [void][IO.Directory]::CreateDirectory($ArchiveDir)
  if (-not (Find-Archive $archivePin '' '' $ArchiveFile)) {
    # Only the archive: how much comes out of it was never measured. The library wants 500 MB more than this in any case.
    Assert-Space (Get-DownloadLeft $archivePin $ArchiveFile)
    try { Get-PinnedFile $archivePin $ArchiveFile '' }
    catch { throw "$($_.Exception.Message) Nothing was unpacked. You may also install Git for Windows yourself (https://git-scm.com)." }
  }
  Log "Archive: $(Get-L2GitShown $ArchiveFile), $ArchiveBytes bytes, SHA-256 $($archivePin.Sha) (pinned)"
}

# The archive unpacked into $Staging: every name checked first (a relative path without a drive and without '..', its full path under
# $Staging) - one bad name and nothing is written; then entry by entry. The number of files.
function Expand-L2GitArchive {
  param([string]$Staging)
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  $zip = [IO.Compression.ZipFile]::OpenRead($ArchiveFile)
  try {
    $plan = @()
    foreach ($entry in $zip.Entries) {
      $entryName = [string]$entry.FullName
      $relName = $entryName.Replace('/', '\')
      $bad = (-not $relName) -or $relName.StartsWith('\') -or $relName.Contains(':') -or (@($relName.Split('\') | Where-Object { $_ -eq '..' }).Count -gt 0)
      $entryFull = ''
      if (-not $bad) {
        try { $entryFull = [IO.Path]::GetFullPath([IO.Path]::Combine($Staging, $relName)) } catch { $bad = $true }
      }
      if ((-not $bad) -and (-not $entryFull.StartsWith($Staging + '\', [StringComparison]::OrdinalIgnoreCase))) { $bad = $true }
      if ($bad) { throw "the archive $ArchiveName has the entry '$entryName' that leads outside the folder it is unpacked to - nothing was unpacked, tools\git was not made. Tell the developers." }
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
    return $fileCount
  } finally { $zip.Dispose() }
}

# Is <Folder>\cmd\git.exe there and what does it answer: @{ Exists; Answer; Why } (Why - for a message).
function Get-L2GitCheck {
  param([string]$Folder)
  $exeFile = Join-Path $Folder 'cmd\git.exe'
  if (-not [IO.File]::Exists($exeFile)) { return [pscustomobject]@{ Exists = $false; Answer = $null; Why = 'is not there' } }
  # Asked anew every time: a folder unpacked again has the same git.exe (size, time) - only its neighbours made it answer or not.
  $script:L2GitMemo = $null
  $answer = Test-L2GitExe $exeFile
  if (-not $answer) { return [pscustomobject]@{ Exists = $true; Answer = $null; Why = 'does not answer git --version (in 10 s)' } }
  return [pscustomobject]@{ Exists = $true; Answer = $answer; Why = '' }
}

# A folder of this step's own: removed (a staging folder of a killed run) - nothing outside $ArchiveDir is ever removed here.
function Remove-L2GitOwnDir {
  param([string]$Folder)
  if (-not $Folder.StartsWith($ArchiveDir + '\', [StringComparison]::OrdinalIgnoreCase)) { throw "internal: $Folder is not under $ArchiveDir - not removed" }
  if ([IO.Directory]::Exists($Folder)) { Remove-Item -LiteralPath $Folder -Recurse -Force }
}

# The folder renamed to backup\git\<Prefix>_<time> (same volume: a rename; a held file makes it fail). The new path.
function Move-L2GitAside {
  param([string]$Folder, [string]$Prefix)
  [void][IO.Directory]::CreateDirectory($ArchiveDir)
  $aside = Join-Path $ArchiveDir ("$Prefix" + '_' + (Get-Date).ToString('yyyyMMdd_HHmmss_fff', [Globalization.CultureInfo]::InvariantCulture))
  [IO.Directory]::Move($Folder, $aside)
  return $aside
}

# The archive is deleted last: a run stopped after the record leaves it - removed once tools\git is ours and answers; a half of it too.
function Remove-L2GitLeftArchive {
  param()
  foreach ($leftFile in @($ArchiveFile, ($ArchiveFile + '.part'))) {
    if (-not [IO.File]::Exists($leftFile)) { continue }
    try {
      [IO.File]::Delete($leftFile)
      Log "Deleted the archive $(Get-L2GitShown $leftFile) left by a run that was stopped"
    } catch { Log "WARNING: the archive $(Get-L2GitShown $leftFile) left by a run that was stopped could not be deleted ($($_.Exception.Message)) - delete it by hand." }
  }
}

function Invoke-L2GitInstall {
  param()
  $shownState = Get-L2GitShown $StateFile
  $record = Read-L2GitOwnRecord
  if ($record.Why -and ($record.Why -ne 'none')) { throw "the record of step 28 ($shownState) cannot be used: $($record.Why). Nothing was changed - if step 28 made no $(Get-L2GitShown $TargetDir) here, remove that file and run this step again." }
  if ($record.Format -eq 1) { Log "The record of step 28 is of format 1: Git for Windows installed by an earlier version of this step in $($record.Data.target_dir) - this step does not touch it (remove it via Windows Settings - Apps if you want); a new record replaces this one when MinGit is unpacked." }
  $shownTarget = Get-L2GitShown $TargetDir

  # 1. The target folder answers: ours, adopted (a run killed between the move and the record) or a Git that is simply used.
  $target = Get-L2GitCheck $TargetDir
  if ($target.Answer) {
    if (Test-L2GitOurs $record $TargetDir $true) {
      Remove-L2GitLeftArchive
      return "MinGit $($target.Answer.Version) made by this step answers ($TargetDir\cmd\git.exe) - nothing to download"
    }
    if (($record.Format -ne 2) -and ($target.Answer.Version -eq $PinnedVersion)) {
      Log "$shownTarget\cmd\git.exe answers $($target.Answer.Line) and there is no record of this step - a run that was stopped after the move; the record is written now."
      Write-L2GitRecord $TargetDir
      Remove-L2GitLeftArchive
      return "MinGit $($target.Answer.Version) in $TargetDir answers - nothing to download (the record of this step written)"
    }
    return "a Git in $TargetDir answers ($($target.Answer.Line); not the one this step recorded) - it is used as it is, nothing to download"
  }

  # 2. Any other Git that answers (the rule of steps 01 / 23 and the wizard).
  $seenLines = New-Object 'System.Collections.Generic.List[string]'
  $usable = Find-L2GitUsable $RegistryRoots $KnownDirs $MachinePath $UserPath @() $seenLines
  foreach ($seenLine in $seenLines) { Log "Found $seenLine" }
  if ($usable) {
    if ($target.Exists) { Log "WARNING: $shownTarget\cmd\git.exe $($target.Why) - the Git above is used; run this step again after 28_git_undo.bat if you want MinGit in $shownTarget." }
    return "Git $($usable.Version) answers ($($usable.Exe), $($usable.Source)) - nothing to download"
  }

  # 3. No Git answers: the target folder must be free.
  if ([IO.Directory]::Exists($TargetDir)) {
    if (@([IO.Directory]::GetFileSystemEntries($TargetDir)).Count -eq 0) {
      [IO.Directory]::Delete($TargetDir)
      Log "Removed the empty folder $shownTarget"
    } elseif (Test-L2GitOurs $record $TargetDir $false) {
      $aside = Move-L2GitAside $TargetDir 'broken'
      Log "$shownTarget (made by this step) is there, but its cmd\git.exe $($target.Why) - it was renamed to $(Get-L2GitShown $aside) (delete it when you like) and MinGit is unpacked anew."
    } else {
      throw "$TargetDir is there, its cmd\git.exe $($target.Why), and it was not made by this step (no record of step 28 for it) - nothing was deleted. Rename or remove that folder yourself, then run this step again."
    }
  }

  # 4. Download, unpack, check, move, record.
  if ($Assume32Bit -or (-not [Environment]::Is64BitOperatingSystem)) { throw "MinGit $PinnedShort is 64-bit and this Windows is 32-bit - install Git yourself (https://git-scm.com), then run this step again. Nothing was downloaded." }
  if ($AssumeElevated -or ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Log "WARNING: this window runs with administrator rights - tools\git is made by the administrators then; nothing outside the project folder is written either way."
  }
  Get-L2GitArchive
  if ([IO.Directory]::Exists($Staging)) {
    Log "$(Get-L2GitShown $Staging) is there - left by a run that was stopped; it is removed and the archive unpacked anew."
    Remove-L2GitOwnDir $Staging
  }
  $unpackWatch = [Diagnostics.Stopwatch]::StartNew()
  try { $fileCount = Expand-L2GitArchive $Staging }
  catch { Remove-L2GitOwnDir $Staging; throw }
  Log "Unpacked $fileCount files into $(Get-L2GitShown $Staging) ($([Math]::Round($unpackWatch.Elapsed.TotalSeconds, 1)) s)"
  $staged = Get-L2GitCheck $Staging
  if ((-not $staged.Answer) -or ($staged.Answer.Version -ne $PinnedVersion)) {
    $stagedSaid = if ($staged.Answer) { "answers $($staged.Answer.Line)" } else { $staged.Why }
    Remove-L2GitOwnDir $Staging
    throw "cmd\git.exe of the unpacked archive $stagedSaid, not git version $PinnedVersion - tools\git was not made (the unpacked files were removed). Tell the developers."
  }
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($TargetDir))
  [IO.Directory]::Move($Staging, $TargetDir)
  Log "Moved $(Get-L2GitShown $Staging) -> $shownTarget"
  $placed = Get-L2GitCheck $TargetDir
  if ((-not $placed.Answer) -or ($placed.Answer.Version -ne $PinnedVersion)) { throw "$TargetDir\cmd\git.exe $(if ($placed.Answer) { "answers $($placed.Answer.Line)" } else { $placed.Why }) after the move - no record written; run this step again." }
  Write-L2GitRecord $TargetDir
  [IO.File]::Delete($ArchiveFile)
  Log "Deleted the archive $(Get-L2GitShown $ArchiveFile)"
  Log "A new window does not find this Git by the command git (it is not put in PATH) - steps 01, 23 and the wizard find it themselves."
  return "MinGit $PinnedShort ($($placed.Answer.Line)) is in $TargetDir"
}

function Invoke-L2GitUndo {
  param()
  $shownState = Get-L2GitShown $StateFile
  $shownTarget = Get-L2GitShown $TargetDir
  $record = Read-L2GitOwnRecord
  if ($record.Why -eq 'none') {
    if (-not [IO.Directory]::Exists($TargetDir)) { return "step 28 made no $shownTarget here - nothing to undo" }
    throw "$TargetDir was not made by this step (there is no record of step 28) - it is left as it is. Nothing was changed."
  }
  if ($record.Why) { throw "the record of step 28 ($shownState) cannot be used: $($record.Why). Nothing was changed." }
  if ($record.Format -eq 1) { throw "the record of step 28 ($shownState) is of format 1: Git for Windows installed by an earlier version of this step in $($record.Data.target_dir) - remove that Git for Windows via Windows Settings - Apps; this step removes only tools\git. Nothing was changed." }
  $ourDir = ([string]$record.Data.target_dir).TrimEnd('\')
  if ($ourDir -ine $TargetDir) { throw "the record of step 28 ($shownState) is for the folder $ourDir, not $TargetDir. Nothing was changed." }
  if (-not [IO.Directory]::Exists($TargetDir)) {
    [IO.File]::Delete($StateFile)
    return "$shownTarget is not there any more - the record $shownState is removed"
  }
  if (-not (Test-L2GitOurs $record $TargetDir $true)) { throw "$TargetDir was not made by this step (its cmd\git.exe is not the one the record of step 28 names) - it is left as it is. Nothing was changed." }
  $busy = @(Get-Process -ErrorAction SilentlyContinue | Where-Object { $procPath = $null; try { $procPath = $_.Path } catch { }; $procPath -and $procPath.StartsWith($TargetDir + '\', [StringComparison]::OrdinalIgnoreCase) })
  if ($busy.Count -gt 0) { throw "a program from $TargetDir runs ($(($busy | ForEach-Object { "$($_.ProcessName) PID $($_.Id)" }) -join ', ')) - close it and run the undo again. Nothing was changed." }
  try { $aside = Move-L2GitAside $TargetDir 'removed' }
  catch { throw "$TargetDir cannot be moved aside ($($_.Exception.GetBaseException().Message.Trim())) - a file of it is in use; close the program that holds it and run the undo again. Nothing was changed." }
  Log "Moved $shownTarget -> $(Get-L2GitShown $aside)"
  try {
    Remove-Item -LiteralPath $aside -Recurse -Force
    Log "Deleted $(Get-L2GitShown $aside)"
  } catch { Log "WARNING: $(Get-L2GitShown $aside) could not be deleted completely ($($_.Exception.Message)) - delete it by hand; tools\git is gone already." }
  [IO.File]::Delete($StateFile)
  if ([IO.Directory]::Exists($ArchiveDir) -and (@([IO.Directory]::GetFileSystemEntries($ArchiveDir)).Count -eq 0)) { [IO.Directory]::Delete($ArchiveDir) }
  return "MinGit removed from $TargetDir (the record $shownState removed)"
}

try {
  $Root = (Split-Path -Parent $PSScriptRoot).TrimEnd('\')
  $PinnedVersion = '2.56.1.windows.2'
  $PinnedShort = '2.56.1'
  $ArchiveName = 'MinGit-2.56.1.2-64-bit.zip'
  $findScript = Join-Path $PSScriptRoot '28_git_find.ps1'
  if (-not [IO.File]::Exists($findScript)) { throw "setup\28_git_find.ps1 is not next to this step - the setup folder is incomplete; take the whole folder again (setup\23_update.bat). Nothing was changed." }
  . $findScript
  if (-not $TargetDir) { $TargetDir = Join-Path $Root 'tools\git' }
  try { $TargetDir = [IO.Path]::GetFullPath($TargetDir).TrimEnd('\') } catch { throw "-TargetDir '$TargetDir' is not a folder path - $($_.Exception.GetBaseException().Message) Nothing was changed." }
  if (-not $StateFile) { $StateFile = Join-Path $PSScriptRoot 'logs\28_git_state.json' }
  if (-not $ArchiveDir) { $ArchiveDir = Join-Path $Root 'backup\git' }
  try { $ArchiveDir = [IO.Path]::GetFullPath($ArchiveDir).TrimEnd('\') } catch { throw "-ArchiveDir '$ArchiveDir' is not a folder path - $($_.Exception.GetBaseException().Message) Nothing was changed." }
  $ArchiveFile = Join-Path $ArchiveDir $ArchiveName
  $Staging = Join-Path $ArchiveDir ([IO.Path]::GetFileNameWithoutExtension($ArchiveName) + '.unpack')
  Log "Target folder: $TargetDir"
  if ($Undo) {
    $done = Invoke-L2GitUndo
    Log "`nSETUP 28 UNDO FINISHED: $done"
  } else {
    $done = Invoke-L2GitInstall
    Log "`nSETUP 28 FINISHED: $done"
  }
} catch {
  $reason = $_.Exception.Message
  if ($Undo) { Log "`nSETUP 28 UNDO FAILED: $reason" } else { Log "`nSETUP 28 FAILED: $reason" }
  exit 1
}
