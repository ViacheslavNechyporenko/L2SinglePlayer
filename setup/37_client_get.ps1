# Step 37 (ADR-2012): the game client in <project>\client - downloaded from the Google Drive of the author, or a link to the client the
# player has already. No admin rights, no questions: the launcher runs the step without a window and without input.
#  (no parameter)  downloads client.zip, unpacks it and puts it to client\; then the fixes. A client that is there already (a folder or
#                  a link with system\L2.exe) is kept: only the fixes. A client folder without the game is renamed to
#                  backup\client_old_<time>, never deleted.
#  -Own <folder>   client becomes a link (a junction) to the folder of the player; nothing is copied; the fixes go to that folder. The
#                  folder named "system" - the one above it is taken.
#  -Forget         only for the link: puts the changed files of the player back from the copies and removes the link. The folder of the
#                  player is never deleted or moved; after that it is byte for byte as it was, without a file of ours.
#  - The archive is pinned below: four values, and what is left out of it. It is downloaded to backup\download\client.zip.part, goes on
#    from the same place after a break; client.zip of the player in the project folder with the right size and sum is taken instead.
#  - The fixes are the steps 22 (the crash in Forgotten Temple), 13 (the big Alt+B window), 26 (Russian chat), started as they are. Each
#    knows its build, keeps a copy in client\backups and leaves a strange build alone. A fix that did not work is a NOTE, not a failure.
#  - THE FOLDER OF THE PLAYER. Before the first fix every file the fixes may change is copied to backups\l2sp_own of that folder, and
#    list.txt there says how it was (SHA-256, or that it was not there); after a fix - how it is then. -Forget works by this list and not
#    by the undo of the steps: a file that is still as the fix has left it goes back to how it was (deleted when there was none), a fix
#    stopped in the middle is taken back, a file changed since by the player, by the game or by another program stays - a NOTE names it
#    and its copy. Then our copies, the list and the folders that were not there are removed. A fix that was there before us stays.
#  - setup\logs\37_client_own.txt: the folder of the link; and the folders of before that could not be put back (the disk is off).
#  The launcher reads: the headers "== 1. Checks ==", "== 2. Download ==", "== 3. Unpack ==", "== 4. Put in place ==",
#   "== 5. Game files ==" (-Own has no 2 and 3, -Forget only 1 and 5), the growing .part, and these lines, exactly:
#     Client: downloaded | Client: own <full path> | Client: kept
#     Fix 22: done | already | skipped      Fix 13: done | already | skipped      Fix 26: done | already | skipped
#   the last line of the log - SETUP 37 FINISHED or SETUP 37 FAILED: <reason>; "Google Drive did not give the file" in the reason - the
#   Drive answered with a page or a refusal. Do not change them on one side only.
#  One run at a time: setup\logs\37_client_get.lock is held open for the whole run; a second run says FAILED on the screen only.
# Harness: tools\setup_test\ClientGeodataStepTest.ps1. Log: setup\logs\37_client_get.log.
param([string]$Own, [switch]$Forget)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

# ---- the pinned archive (28.12): the name, the number of the file on the Drive, bytes, SHA-256
$Archive = @{
  Name    = 'client.zip'
  DriveId = '1ar-RXRWwuBLjwFNstdfhooSIVt57WYr6'
  Size    = 3949922537
  Sha     = '4a4c6ecd754b805f4e1588a14dfd529d3d06aa924e14d3b0afa1948d2c8792f6'
}
# Copies made by hand, 1.5 GB: the project does not read them. backups\board and backups\ru_font stay - the undo of steps 13 and 26.
$SkipDirs      = @('client/backups/system', 'client/backups/systextures', 'client/backups/l2text')
$FileCount     = 1651          # files without these folders
$UnpackedBytes = 6584551188    # bytes of these files

$FixLimitSec = 300             # seconds, one step of a fix may work; then it is stopped and the fix is skipped
$GuardDir    = 'backups\l2sp_own'   # in the folder of the player: his files as they were, and the list
$GameOpenWhy = 'the game is open - close it and run this step again'

# ---- the fixes, in the order they are put
$Fixes = @(
  @{ No = '22'; Script = '22_client_fire_dll.ps1'; Title = 'the crash in Forgotten Temple' }
  @{ No = '13'; Script = '13_board_window.ps1'; Title = 'the big Alt+B window' }
  @{ No = '26'; Script = '26_client_ru.ps1'; Title = 'Russian chat' }
)

$Root      = Split-Path -Parent $PSScriptRoot
$LogFile   = Join-Path $PSScriptRoot 'logs\37_client_get.log'
$LockFile  = Join-Path $PSScriptRoot 'logs\37_client_get.lock'
$OwnFile   = Join-Path $PSScriptRoot 'logs\37_client_own.txt'
$LibFile   = Join-Path $PSScriptRoot '36_download_lib.ps1'
$ClientDir = Join-Path $Root 'client'
$HandShown = 'client.zip in the project folder'
$HandFile  = Join-Path $Root $Archive.Name

if (-not [IO.File]::Exists($LibFile)) {
  $noLib = "SETUP 37 FAILED: setup\36_download_lib.ps1 was not found - the setup folder is not whole, update the project. Nothing was changed.`r`n"
  Write-Host $noLib
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LogFile))
  [IO.File]::WriteAllText($LogFile, $noLib)
  exit 1
}
. $LibFile
# The states of the client files are read with the functions of the steps themselves (functions only, no top-level code).
foreach ($readerName in '22_client_fire_pe.ps1', '26_client_ru_state.ps1') {
  $readerPath = Join-Path $PSScriptRoot $readerName
  if ([IO.File]::Exists($readerPath)) { . $readerPath }
}
$ArchivePath = Join-Path $DownloadDir $Archive.Name
$Staging     = Join-Path $DownloadDir 'client.unpack'

$lockState = Enter-StepLock
if ($lockState -eq 'busy') {
  Write-Host "`nSETUP 37 FAILED: step 37 already runs (setup\logs\37_client_get.lock is held) - wait until it ends, then run it again. Nothing was changed."
  exit 1
}
Start-Log
if ($lockState) {
  Write-EndLine "`nSETUP 37 FAILED: the lock file setup\logs\37_client_get.lock cannot be opened: $lockState Nothing was changed."
  exit 1
}

# ---------- the client folder ----------
function Test-Game([string]$folder) { return [IO.File]::Exists([IO.Path]::Combine($folder, 'system\l2.exe')) }

# What <project>\client is: none, file, empty, folder, link (a junction or a symbolic link, even when its folder is gone).
function Get-ClientPlace {
  if ([IO.File]::Exists($ClientDir)) { return 'file' }
  if (-not [IO.Directory]::Exists($ClientDir)) { return 'none' }
  if ((Get-Item -LiteralPath $ClientDir -Force).LinkType) { return 'link' }
  if (@([IO.Directory]::GetFileSystemEntries($ClientDir)).Count -eq 0) { return 'empty' }
  return 'folder'
}
# The folder the link leads to, as it is written in the link.
function Get-LinkTarget { return ("$(@((Get-Item -LiteralPath $ClientDir -Force).Target)[0])" -replace '^\\\\\?\\', '') }

# The path with every link on the way opened; the path itself when Windows does not tell.
function Get-RealPath([string]$folder) {
  try { $opened = [L2DownloadNative]::RealPath($folder) } catch { $opened = '' }
  if ($opened) { return $opened }
  return $folder
}
# Is the first folder the second one or inside it.
function Test-Inside([string]$inner, [string]$outer) { return ($inner.TrimEnd('\') + '\').StartsWith($outer.TrimEnd('\') + '\', [StringComparison]::OrdinalIgnoreCase) }

# The folder of the player for -Own: the full path, or a reason to refuse. Reads only.
function Resolve-OwnFolder([string]$given) {
  $asked = $given.Trim().Trim('"').Trim()
  if (-not $asked) { throw '-Own needs the folder of your client. Nothing was changed.' }
  $asked = $asked.Replace('/', '\')
  if ($asked.StartsWith('\\')) { throw "the folder $asked is on a network drive - the game has to be on a disk of this PC. Nothing was changed." }
  if ($asked -notmatch '^[A-Za-z]:\\') { throw "-Own needs the full path of the folder, like D:\Games\Lineage 2 (given: $asked). Nothing was changed." }
  try { $full = [IO.Path]::GetFullPath($asked) } catch { throw "-Own: $asked is not a path of a folder ($(Get-OneLine $_.Exception.GetBaseException().Message)). Nothing was changed." }
  if ($full.Length -gt 3) { $full = $full.TrimEnd('\') }
  if ((New-Object IO.DriveInfo($full.Substring(0, 3))).DriveType -eq [IO.DriveType]::Network) { throw "the folder $full is on a network drive - the game has to be on a disk of this PC. Nothing was changed." }
  if (-not [IO.Directory]::Exists($full)) { throw "the folder $full was not found. Nothing was changed." }
  if ((-not (Test-Game $full)) -and ((Split-Path -Leaf $full) -eq 'system') -and [IO.File]::Exists((Join-Path $full 'l2.exe'))) { $full = Split-Path -Parent $full }
  if (-not (Test-Game $full)) { throw "there is no game in the folder $full (system\l2.exe was not found). Nothing was changed." }
  $realOwn = Get-RealPath $full
  $realRoot = Get-RealPath $Root
  if ($realOwn.StartsWith('\\')) { throw "the folder $full is on a network drive - the game has to be on a disk of this PC. Nothing was changed." }
  if (($full -eq $ClientDir) -and ((Get-ClientPlace) -eq 'link')) { throw "the folder $full is the link of this project itself, not your client. Nothing was changed." }
  if ((Test-Inside $full $Root) -or (Test-Inside $realOwn $realRoot)) { throw "the folder $full is inside this project. Nothing was changed." }
  if ((Test-Inside $Root $full) -or (Test-Inside $realRoot $realOwn)) { throw "this project is inside the folder $full. Nothing was changed." }
  return $full
}

# ---------- the folders of the player this project has changed ----------
# setup\logs\37_client_own.txt: Folder - where the link leads to; Fixes - what is put there (only for the words of a NOTE: what to put
# back is in the list in that folder itself); Left - the folders of before whose changes could not be taken back. No file - all empty.
function Read-OwnRecord {
  $record = @{ Folder = ''; Fixes = @(); Left = @() }
  if ([IO.File]::Exists($OwnFile)) {
    foreach ($line in [IO.File]::ReadAllLines($OwnFile)) {
      if ($line -match '^Folder: (.+)$') { $record.Folder = $Matches[1] }
      if ($line -match '^Fixes: (.*)$') { $record.Fixes = @($Matches[1].Split(' ') | Where-Object { $_ -match '^\d\d$' }) }
      if ($line -match '^Left: ([\d ]*)\| (.+)$') { $record.Left += @{ Folder = $Matches[2]; Fixes = @($Matches[1].Split(' ') | Where-Object { $_ }) } }
    }
  }
  return $record
}
function Write-OwnRecord($record) {
  if ((-not $record.Folder) -and ($record.Left.Count -eq 0)) { [IO.File]::Delete($OwnFile); return }
  $lines = @('# Step 37: the client folder of the player the link leads to, and the folders of before where changes of this project were left.')
  if ($record.Folder) { $lines += "Folder: $($record.Folder)", "Fixes: $($record.Fixes -join ' ')" }
  foreach ($leftOne in $record.Left) { $lines += "Left: $($leftOne.Fixes -join ' ') | $($leftOne.Folder)" }
  Write-SafeText $OwnFile (($lines -join "`r`n") + "`r`n")
}
function Get-FixNames([string[]]$numbers) { return (@($Fixes | Where-Object { $numbers -contains $_.No } | ForEach-Object { "$($_.Title) (step $($_.No))" }) -join ', ') }
# Are changes of ours still in this folder: the folder is not here now, or the list of them is in it.
function Test-StillChanged($leftOne) {
  if ($leftOne.Fixes.Count -eq 0) { return $false }
  return ((-not (Test-Game $leftOne.Folder)) -or [IO.File]::Exists((Join-Path $leftOne.Folder "$GuardDir\list.txt")))
}
# The link leads to this folder now (called when the link is there, never before: a link that was not made must not cost the memory of
# another folder). Another folder in the record goes to Left while it is changed still.
function Set-OwnRecord([string]$folder) {
  $record = Read-OwnRecord
  $record.Left = @(@($record.Left) + @{ Folder = $record.Folder; Fixes = $record.Fixes } | Where-Object { $_.Folder -and ($_.Folder -ne $folder) -and (Test-StillChanged $_) })
  if ($record.Folder -ne $folder) { $record.Fixes = @() }
  $record.Folder = $folder
  $script:OwnRecord = $record
  # A damaged list is told about at every fix; what is known here stays known.
  try { Update-OwnRecord (Read-Guard $folder) } catch { Write-OwnRecord $record }
  foreach ($leftOne in $record.Left) { Log "NOTE: the folder $($leftOne.Folder) still has changes of this project: $(Get-FixNames $leftOne.Fixes). To take them back, connect its disk, point to that folder again and take the link away." }
}
# The numbers of the fixes in the record as the list of the folder has them.
function Update-OwnRecord($guard) {
  $script:OwnRecord.Fixes = @($Fixes | Where-Object { $fixNo = $_.No; $guard -and (@($guard.Rows | Where-Object { ($_.Fix -eq $fixNo) -and (Test-Touched $_) }).Count -gt 0) } | ForEach-Object { $_.No })
  Write-OwnRecord $script:OwnRecord
}

# ---------- the files of the player: as they were, and back ----------
# <folder of the player>\backups\l2sp_own: a copy of every file a fix may change, and list.txt - written before the first change:
#   File: <path> | <before> | <after>   SHA-256 of the file before the fix and after it; none - there is no such file; after: "-" - the
#                                       fix was not put, "?" - begun and not finished
#   Copy: <path> | new or there         the copies the steps 22, 13, 26 make: were they there before us
#   Folder: <path> | new or there       the same of the folders
# Only the paths of the tables below are read from the list and touched, whatever is written in it.
# Whole = false: the file is big and a step only puts it where there was none - it is not copied, its sum is enough.
$GuardFiles = @(
  @{ Fix = '22'; Path = 'system\Fire.dll'; Whole = $true }
  @{ Fix = '13'; Path = 'system\interface.xdat'; Whole = $true }
  @{ Fix = '13'; Path = 'system\WindowsInfo.ini'; Whole = $true }
  @{ Fix = '26'; Path = 'system\nwindow.dll'; Whole = $true }
  @{ Fix = '26'; Path = 'system\Localization.ini'; Whole = $true }
  @{ Fix = '26'; Path = 'system\SmallFont-r.gly'; Whole = $true }
  @{ Fix = '26'; Path = 'system\LargeFont-r.gly'; Whole = $true }
  @{ Fix = '26'; Path = 'systextures\l2font-r.utx'; Whole = $false }
)
$StepCopies = @(
  @{ Path = 'backups\fire_dll\Fire.dll'; Of = 'system\Fire.dll' }
  @{ Path = 'backups\board\interface.xdat'; Of = 'system\interface.xdat' }
  @{ Path = 'backups\ru_font\nwindow.dll'; Of = 'system\nwindow.dll' }
  @{ Path = 'backups\ru_font\Localization.ini'; Of = 'system\Localization.ini' }
  @{ Path = 'backups\ru_font\SmallFont-r.gly'; Of = 'system\SmallFont-r.gly' }
  @{ Path = 'backups\ru_font\LargeFont-r.gly'; Of = 'system\LargeFont-r.gly' }
)
# In the order they are deleted; backups itself is the last one.
$StepDirs = @('backups\fire_dll', 'backups\board', 'backups\ru_font', 'backups')

# The SHA-256 of a file of the player, none - it is not there.
function Get-NowSha([string]$playerDir, [string]$rel) {
  $playerFile = Join-Path $playerDir $rel
  if ([IO.File]::Exists($playerFile)) { return (Get-FileSha $playerFile) }
  return 'none'
}
function Get-CopyPath([string]$playerDir, $row) { return (Join-Path $playerDir "$GuardDir\$(Split-Path -Leaf $row.Path)") }
# Has a fix of ours changed this file, or begun to.
function Test-Touched($row) { return (($row.After -ne '-') -and ($row.After -ne $row.Before)) }

# The list of a folder; $null - there is none.
function Read-Guard([string]$playerDir) {
  $listFile = Join-Path $playerDir "$GuardDir\list.txt"
  if (-not [IO.File]::Exists($listFile)) { return $null }
  $files = @{}; $olds = @{}
  $known = $false
  foreach ($line in [IO.File]::ReadAllLines($listFile)) {
    if ($line -eq 'Format: 1') { $known = $true }
    if ($line -match '^File: (.+?) \| ([0-9a-f]{64}|none) \| ([0-9a-f]{64}|none|-|\?)$') { $files[$Matches[1]] = @($Matches[2], $Matches[3]) }
    if ($line -match '^(Copy|Folder): (.+?) \| (new|there)$') { $olds[$Matches[2]] = $Matches[3] }
  }
  $guard = @{ Dir = $playerDir; Rows = @(); Olds = $olds }
  foreach ($guardFile in $GuardFiles) {
    if (-not $files.ContainsKey($guardFile.Path)) { $known = $false; break }
    $guard.Rows += @{ Fix = $guardFile.Fix; Path = $guardFile.Path; Whole = $guardFile.Whole; Before = $files[$guardFile.Path][0]; After = $files[$guardFile.Path][1] }
  }
  if (-not $known) { throw "the list of the files of the player $listFile is damaged or of another version of this project" }
  return $guard
}
function Write-Guard($guard) {
  $lines = @('# L2SinglePlayer: the files of this game client the project has changed, as they were before. Needed to put them back:', '# setup\37_client_get_undo.bat of the project. Do not delete this folder.', 'Format: 1')
  foreach ($row in $guard.Rows) { $lines += "File: $($row.Path) | $($row.Before) | $($row.After)" }
  foreach ($stepCopy in $StepCopies) { $lines += "Copy: $($stepCopy.Path) | $($guard.Olds[$stepCopy.Path])" }
  foreach ($stepDir in $StepDirs) { $lines += "Folder: $stepDir | $($guard.Olds[$stepDir])" }
  Write-SafeText (Join-Path $guard.Dir "$GuardDir\list.txt") (($lines -join "`r`n") + "`r`n")
}

# How the file is now becomes its "before". $keepOld - a different copy that is there (left by an older run for the player) gets a name
# with a number instead of being replaced.
function Save-Before($guard, $row, [bool]$keepOld) {
  $row.After = '-'
  $row.Before = Get-NowSha $guard.Dir $row.Path
  if (($row.Before -eq 'none') -or (-not $row.Whole)) { return }
  $copyFile = Get-CopyPath $guard.Dir $row
  if ([IO.File]::Exists($copyFile)) {
    if ((Get-FileSha $copyFile) -eq $row.Before) { return }
    if ($keepOld) {
      for ($number = 1; [IO.File]::Exists("$copyFile.$number"); $number++) { }
      Move-File $copyFile "$copyFile.$number"
    }
  }
  Copy-SafeFile (Join-Path $guard.Dir $row.Path) "$copyFile.part" $copyFile $row.Before
}
# The copies and the list of a folder nothing of ours is in yet.
function New-Guard([string]$playerDir) {
  $guard = @{ Dir = $playerDir; Rows = @(); Olds = @{} }
  foreach ($stepDir in $StepDirs) { $guard.Olds[$stepDir] = if ([IO.Directory]::Exists((Join-Path $playerDir $stepDir))) { 'there' } else { 'new' } }
  # A run stopped before its list was written has left backups with our folder alone in it.
  $madeDir = Join-Path $playerDir 'backups'
  if ([IO.Directory]::Exists($madeDir) -and [IO.Directory]::Exists((Join-Path $playerDir $GuardDir)) -and (@([IO.Directory]::GetFileSystemEntries($madeDir)).Count -eq 1)) { $guard.Olds['backups'] = 'new' }
  foreach ($stepCopy in $StepCopies) { $guard.Olds[$stepCopy.Path] = if ([IO.File]::Exists((Join-Path $playerDir $stepCopy.Path))) { 'there' } else { 'new' } }
  [void][IO.Directory]::CreateDirectory((Join-Path $playerDir $GuardDir))
  foreach ($guardFile in $GuardFiles) {
    $row = @{ Fix = $guardFile.Fix; Path = $guardFile.Path; Whole = $guardFile.Whole; Before = ''; After = '-' }
    Save-Before $guard $row $true
    $guard.Rows += $row
  }
  Write-Guard $guard
  return $guard
}

# One file as it was before the fix, by way of a new file beside it: never a half of it under its name.
function Restore-Row($guard, $row) {
  $playerFile = Join-Path $guard.Dir $row.Path
  if ((Get-NowSha $guard.Dir $row.Path) -eq $row.Before) { return }
  if ($row.Before -eq 'none') { [IO.File]::Delete($playerFile); return }
  $copyFile = Get-CopyPath $guard.Dir $row
  if (-not [IO.File]::Exists($copyFile)) { throw "$playerFile cannot be put back: its copy $copyFile is not there" }
  Copy-SafeFile $copyFile "$playerFile.l2sp_new" $playerFile $row.Before
}
# The copies the steps have made: only those that were not there before us and hold the very file of before.
function Remove-StepCopies($guard, [string]$onlyFix) {
  foreach ($stepCopy in $StepCopies) {
    $row = @($guard.Rows | Where-Object { $_.Path -eq $stepCopy.Of })[0]
    if ($onlyFix -and ($row.Fix -ne $onlyFix)) { continue }
    $stepFile = Join-Path $guard.Dir $stepCopy.Path
    if ($guard.Olds[$stepCopy.Path] -ne 'new') { continue }
    if ([IO.File]::Exists("$stepFile.part")) { [IO.File]::Delete("$stepFile.part") }
    if (-not [IO.File]::Exists($stepFile)) { continue }
    if ((Get-FileSha $stepFile) -eq $row.Before) { [IO.File]::Delete($stepFile) } else { Log "NOTE: $stepFile stays: it is not the file this project has copied there." }
  }
}
function Remove-EmptyDir([string]$dir) { if ([IO.Directory]::Exists($dir) -and (@([IO.Directory]::GetFileSystemEntries($dir)).Count -eq 0)) { [IO.Directory]::Delete($dir, $false) } }
# Everything of ours out of the folder of the player when his files are back: our copies, the list, the empty folders that were not
# there. $changedRows - files he has changed himself: their copies stay for him.
function Remove-Guard($guard, $changedRows) {
  Remove-StepCopies $guard ''
  foreach ($stepDir in $StepDirs) { if (($stepDir -ne 'backups') -and ($guard.Olds[$stepDir] -eq 'new')) { Remove-EmptyDir (Join-Path $guard.Dir $stepDir) } }
  foreach ($row in $guard.Rows) {
    $copyFile = Get-CopyPath $guard.Dir $row
    foreach ($restFile in "$copyFile.part", (Join-Path $guard.Dir "$($row.Path).l2sp_new")) { if ([IO.File]::Exists($restFile)) { [IO.File]::Delete($restFile) } }
    if ([IO.File]::Exists($copyFile) -and (@($changedRows | Where-Object { $_ -and ($_.Path -eq $row.Path) }).Count -eq 0)) { [IO.File]::Delete($copyFile) }
  }
  $listFile = Join-Path $guard.Dir "$GuardDir\list.txt"
  [IO.File]::Delete("$listFile.part")
  [IO.File]::Delete($listFile)
  Remove-EmptyDir (Join-Path $guard.Dir $GuardDir)
  if ($guard.Olds['backups'] -eq 'new') { Remove-EmptyDir (Join-Path $guard.Dir 'backups') }
}
# No list: a run stopped before it had written one has changed nothing, but its copies are there. A copy that is not the file of now was
# left for the player and stays.
function Clear-GuardRest([string]$playerDir) {
  $restDir = Join-Path $playerDir $GuardDir
  if (-not [IO.Directory]::Exists($restDir)) { return }
  foreach ($guardFile in $GuardFiles) {
    $copyFile = Get-CopyPath $playerDir $guardFile
    [IO.File]::Delete("$copyFile.part")
    if ([IO.File]::Exists($copyFile) -and ((Get-FileSha $copyFile) -eq (Get-NowSha $playerDir $guardFile.Path))) { [IO.File]::Delete($copyFile) }
  }
  [IO.File]::Delete((Join-Path $restDir 'list.txt.part'))
  Remove-EmptyDir $restDir
  if (-not [IO.Directory]::Exists($restDir)) { Remove-EmptyDir (Join-Path $playerDir 'backups') }
}

# ---------- the fixes ----------
# BoardWnd of interface.xdat, the numbers step 13 changes: own - as the client has it, ours - changed as step 13 does, other.
function Get-BoardState {
  $xdatPath = Join-Path $ClientDir 'system\interface.xdat'
  if ((Get-Length $xdatPath) -ne 534267) { return 'other' }
  $xdat = [IO.File]::ReadAllBytes($xdatPath)
  if ([Text.Encoding]::ASCII.GetString($xdat, 4226, 8) -cne 'BoardWnd') { return 'other' }
  $width = [BitConverter]::ToInt32($xdat, 4289)
  $height = [BitConverter]::ToInt32($xdat, 4293)
  $numbers = @(4940, 4853, 4857, 5300, 5304 | ForEach-Object { [BitConverter]::ToInt32($xdat, $_) }) -join ' '
  if ("$width $height $numbers" -eq '646 530 1 646 482 633 474') { return 'own' }
  if ($numbers -eq "0 $width $($height - 48) $($width - 13) $($height - 56)") { return 'ours' }
  return 'other'
}

# Step 26 keeps a copy that is there already, and its own undo puts it back as it is: a copy that differs from the file of now (left
# there before us) would give the player another file one day. Its name, '' - no such copy.
function Get-StrangeCopy {
  foreach ($chatFile in 'nwindow.dll', 'Localization.ini') {
    $copyPath = Join-Path $ClientDir "backups\ru_font\$chatFile"
    if ([IO.File]::Exists($copyPath) -and ((Get-FileSha $copyPath) -ne (Get-FileSha (Join-Path $ClientDir "system\$chatFile")))) { return "client\backups\ru_font\$chatFile" }
  }
  return ''
}

# State: need - the step has work; there - done already; cannot - it would not work or would do harm (Why).
function Get-FixState([string]$number) {
  if ($number -eq '22') {
    $fire = Get-L2FireState -ClientDir $ClientDir
    if ($fire.State -eq 'need') { return @{ State = 'need'; Why = '' } }
    if (@('patched', 'nosleep', 'clean') -contains $fire.State) { return @{ State = 'there'; Why = '' } }
    return @{ State = 'cannot'; Why = $fire.Why }
  }
  if ($number -eq '13') {
    $board = Get-BoardState
    if ($board -eq 'own') { return @{ State = 'need'; Why = '' } }
    if ($board -eq 'ours') { return @{ State = 'there'; Why = '' } }
    return @{ State = 'cannot'; Why = 'system\interface.xdat is not the one of the Interlude client this fix is made for' }
  }
  $chat = Get-L2ClientRuState -ClientDir $ClientDir -RootDir $Root
  if ($chat.State -eq 'patched') { return @{ State = 'there'; Why = '' } }
  if ($chat.State -eq 'notex') { return @{ State = 'cannot'; Why = 'the client has no systextures\l2font-r.utx' } }
  if (@('need', 'partial') -notcontains $chat.State) { return @{ State = 'cannot'; Why = $chat.Why } }
  if ($chat.BadCopies.Count -gt 0) { return @{ State = 'cannot'; Why = "the copy $($chat.BadCopies[0]) is spoiled" } }
  if ($chat.ReadOnly.Count -gt 0) { return @{ State = 'cannot'; Why = "the file $($chat.ReadOnly[0]) is read-only" } }
  if ($script:IsLink) {
    if ($chat.State -eq 'partial') { return @{ State = 'cannot'; Why = 'a part of a Russian chat patch is in this client already - it is left as it is' } }
    $strangeCopy = Get-StrangeCopy
    if ($strangeCopy) { return @{ State = 'cannot'; Why = "$strangeCopy is a copy of another file" } }
  }
  return @{ State = 'need'; Why = '' }
}
# Runs the step of a fix: Code ($null - it was stopped) and Why - its own FAILED reason.
function Invoke-FixStep($fix) {
  $begun = [DateTime]::UtcNow.AddSeconds(-2)
  $run = Invoke-Exe (Join-Path $PSHOME 'powershell.exe') "-NoProfile -ExecutionPolicy Bypass -NonInteractive -File `"$(Join-Path $PSScriptRoot $fix.Script)`"" $Root $FixLimitSec
  if ($null -eq $run.Code) { return @{ Code = $null; Why = "$($run.Text)." } }
  $why = ''
  $fixLog = Join-Path $PSScriptRoot "logs\$([IO.Path]::GetFileNameWithoutExtension($fix.Script)).log"
  try {
    if ([IO.File]::Exists($fixLog) -and ([IO.File]::GetLastWriteTimeUtc($fixLog) -ge $begun)) {
      $lastLine = @([IO.File]::ReadAllLines($fixLog) | Where-Object { $_ -match '^SETUP \d\d ' }) | Select-Object -Last 1
      $why = "$lastLine" -replace '^SETUP \d\d FAILED: ', ''
    }
  } catch { $why = '' }
  if (-not $why) { $why = Get-OneLine "$($run.Text)" }
  if ($why.Length -gt 400) { $why = $why.Substring(0, 400) + '...' }
  return @{ Code = $run.Code; Why = $why }
}

# Does the game of this client run: started through the link or right from the folder of the player. A game whose path Windows does not
# tell (it runs as administrator) counts.
function Test-GameOpen([string]$realFolder) {
  foreach ($gameDir in @($ClientDir, $realFolder, $(if ($realFolder) { Get-RealPath $realFolder }))) {
    if ($gameDir -and (Test-L2GameRunning -ClientDir $gameDir)) { return $true }
  }
  return $false
}

function Skip-Fix($fix, [string]$why) {
  Log "NOTE: $($fix.Title) was not put (step $($fix.No)): $why"
  Log "Fix $($fix.No): skipped"
}

# Puts one fix. Whatever goes wrong here is a NOTE: the game can be played without it.
function Set-Fix($fix, [bool]$gameOpen) {
  $state = Get-FixState $fix.No
  if ($state.State -eq 'there') { Log "Fix $($fix.No): already"; return }
  if ($state.State -eq 'cannot') { Skip-Fix $fix $state.Why; return }
  if ($gameOpen) { Skip-Fix $fix $GameOpenWhy; return }
  $ran = Invoke-FixStep $fix
  if (($ran.Code -eq 0) -and ((Get-FixState $fix.No).State -eq 'there')) { Log "Fix $($fix.No): done"; return }
  Skip-Fix $fix $ran.Why
}

# The same in the folder of the player: the copies and the list are there before the first change, "?" stands in the list while the
# step works, and a fix that did not work out leaves nothing behind.
function Set-OwnFix($fix, [bool]$gameOpen, [string]$playerDir) {
  $guard = Read-Guard $playerDir
  $rows = @(if ($guard) { $guard.Rows | Where-Object { $_.Fix -eq $fix.No } })
  $begun = @($rows | Where-Object { $_.After -eq '?' }).Count -gt 0
  $state = if ($begun) { @{ State = 'begun'; Why = '' } } else { Get-FixState $fix.No }
  if ($state.State -eq 'there') { Log "Fix $($fix.No): already"; return }
  if ($gameOpen -and ($state.State -ne 'cannot')) { Skip-Fix $fix $GameOpenWhy; return }
  # What is left of this fix in the files - a stopped run, a file of it deleted since - is taken back first, then it is put anew.
  $ourRows = @()
  foreach ($row in @($rows | Where-Object { Test-Touched $_ })) {
    $nowSha = Get-NowSha $playerDir $row.Path
    if (($row.After -eq '?') -or ($nowSha -eq $row.After)) { $ourRows += $row }
    elseif ($nowSha -ne $row.Before) { Skip-Fix $fix "$(Join-Path $playerDir $row.Path) was changed after this fix had been put - it is left as it is. To put the fix again, take the link away and point to the folder once more"; return }
  }
  if ($ourRows.Count -gt 0) {
    if ($gameOpen) { Skip-Fix $fix $GameOpenWhy; return }
    foreach ($row in $ourRows) { Restore-Row $guard $row }
    foreach ($row in $rows) { $row.After = '-' }
    Write-Guard $guard
    Update-OwnRecord $guard
    $state = Get-FixState $fix.No
    if ($state.State -eq 'there') { Log "Fix $($fix.No): already"; return }
  }
  if ($state.State -eq 'cannot') { Skip-Fix $fix $state.Why; return }

  if (-not $guard) { $guard = New-Guard $playerDir }
  $rows = @($guard.Rows | Where-Object { $_.Fix -eq $fix.No })
  # Changed since the copies were made (the game writes WindowsInfo.ini whenever it is closed): the file of now is the one to put back.
  foreach ($row in $rows) { if ((Get-NowSha $playerDir $row.Path) -ne $row.Before) { Save-Before $guard $row $false } }
  # A big file that is there is not written by the step.
  foreach ($row in $rows) { $row.After = if ($row.Whole -or ($row.Before -eq 'none')) { '?' } else { '-' } }
  Write-Guard $guard
  Update-OwnRecord $guard
  $ran = Invoke-FixStep $fix
  if (($ran.Code -eq 0) -and ((Get-FixState $fix.No).State -eq 'there')) {
    foreach ($row in $rows) { $row.After = Get-NowSha $playerDir $row.Path }
    Write-Guard $guard
    Log "Fix $($fix.No): done"
    return
  }
  try {
    foreach ($row in $rows) { if ($row.After -eq '?') { Restore-Row $guard $row } }
    Remove-StepCopies $guard $fix.No
    foreach ($row in $rows) { $row.After = '-' }
    Write-Guard $guard
    Update-OwnRecord $guard
  } catch { $ran.Why = "$($ran.Why) The files of the game are not back yet ($(Get-OneLine $_.Exception.GetBaseException().Message)) - run this step again." }
  Skip-Fix $fix $ran.Why
}

function Set-AllFixes([string]$playerDir) {
  Log "`n== 5. Game files =="
  $script:IsLink = [bool]$playerDir
  $gameOpen = $false
  foreach ($needed in 'Get-L2FireState', 'Get-L2ClientRuState', 'Test-L2GameRunning') {
    if (-not (Get-Command -Name $needed -CommandType Function -ErrorAction SilentlyContinue)) {
      foreach ($fix in $Fixes) { Skip-Fix $fix 'the setup folder is not whole - update the project and run this step again' }
      return
    }
  }
  try { $gameOpen = Test-GameOpen $playerDir } catch { $gameOpen = $true }
  foreach ($fix in $Fixes) {
    try { if ($script:IsLink) { Set-OwnFix $fix $gameOpen $playerDir } else { Set-Fix $fix $gameOpen } } catch { Skip-Fix $fix (Get-OneLine $_.Exception.GetBaseException().Message) }
  }
  if (-not $script:IsLink) { return }
  # Not one fix was put: nothing of ours stays in the folder of the player.
  try {
    $guard = Read-Guard $playerDir
    if (-not $guard) { Clear-GuardRest $playerDir }
    elseif (@($guard.Rows | Where-Object { Test-Touched $_ }).Count -eq 0) { Remove-Guard $guard @() }
  } catch { Log "NOTE: the copies in $playerDir\$GuardDir stay: $(Get-OneLine $_.Exception.GetBaseException().Message)" }
}

# ---------- the three calls ----------
# An empty folder left where the link has to be; everything else is refused by the caller.
function Remove-EmptyClient { if ((Get-ClientPlace) -eq 'empty') { [IO.Directory]::Delete($ClientDir, $false) } }

function Invoke-Own {
  $ownDir = Resolve-OwnFolder $Own
  $place = Get-ClientPlace
  $linked = $false
  if ($place -eq 'link') {
    $target = Get-LinkTarget
    if ((Get-RealPath $target) -ne (Get-RealPath $ownDir)) { throw "the project has a client already: client is a link to $target. Remove it first (setup\37_client_get_undo.bat), then run this step again. Nothing was changed." }
    # The run that made this link was stopped: go on.
    $linked = $true
    $ownDir = $target
  } elseif (($place -eq 'folder') -or ($place -eq 'file')) {
    throw 'the project has a client already: the folder client is not empty. Move it away first, then run this step again. Nothing was changed.'
  }

  Log "`n== 4. Put in place =="
  if (-not $linked) {
    Remove-EmptyClient
    try {
      # New-Item reads the target as a pattern: [ ] of the path are escaped, the link gets the real letters.
      [void](New-Item -ItemType Junction -Path $ClientDir -Target ([Management.Automation.WildcardPattern]::Escape($ownDir)))
      if (-not (Test-Game $ClientDir)) { throw 'the game is not seen through the link' }
    } catch {
      $linkError = Get-OneLine $_.Exception.GetBaseException().Message
      $madePlace = Get-ClientPlace
      if (($madePlace -eq 'link') -or ($madePlace -eq 'empty')) { [IO.Directory]::Delete($ClientDir, $false) }
      throw "Windows did not make the link to $ownDir ($linkError). Nothing was changed."
    }
  }
  Set-OwnRecord $ownDir
  Log "Client: own $ownDir"
  if (Test-Path -LiteralPath "$ArchivePath.part") { Log 'NOTE: a part of the client downloaded before stays in backup\download - delete that folder if you do not need it.' }
  Set-AllFixes $ownDir
}

function Invoke-Forget {
  $place = Get-ClientPlace
  if ($place -eq 'none') { Log 'There is no client in the project - nothing to do.'; return }
  if ($place -ne 'link') { throw 'client is not a link to a folder of yours but a folder of the project itself. Nothing was changed.' }
  $target = Get-LinkTarget
  Log "client is a link to $target"
  $record = Read-OwnRecord
  $putFixes = @(if ($record.Folder -eq $target) { $record.Fixes })
  $leftHere = $null
  $listFile = Join-Path $target "$GuardDir\list.txt"

  if ((-not (Test-Game $target)) -and (-not [IO.File]::Exists($listFile))) {
    if ($putFixes.Count -gt 0) {
      Log "NOTE: the game is not in $target now (the disk is off, or the folder was moved) - what was changed there stays: $(Get-FixNames $putFixes). To take it back, connect the disk, point to that folder again and take the link away."
      $leftHere = @{ Folder = $target; Fixes = $putFixes }
    }
  } else {
    if (-not (Get-Command -Name 'Test-L2GameRunning' -CommandType Function -ErrorAction SilentlyContinue)) { throw 'setup\22_client_fire_pe.ps1 was not found - the setup folder is not whole, update the project. Nothing was changed.' }
    if (Test-GameOpen $target) { throw 'the game is open - close it and run this step again. Nothing was changed.' }
    $letGo = "The link stays. Run this step again; to take the link away and leave the files as they are, delete $listFile first."
    try { $guard = Read-Guard $target } catch { throw "$(Get-OneLine $_.Exception.GetBaseException().Message). $letGo" }
    if ($guard) {
      Log "`n== 5. Game files =="
      $changedRows = @()
      try {
        foreach ($row in $guard.Rows) {
          if (-not (Test-Touched $row)) { continue }
          $nowSha = Get-NowSha $target $row.Path
          if ($nowSha -eq $row.Before) { continue }
          if (($row.After -eq '?') -or ($nowSha -eq $row.After)) {
            Restore-Row $guard $row
            Log "$($row.Path): as it was before."
          } else {
            $changedRows += $row
            $oldFile = if ($row.Before -eq 'none') { 'there was no such file before' } else { "as it was before this project - $(Get-CopyPath $target $row)" }
            Log "NOTE: $(Join-Path $target $row.Path) was changed after this project had changed it - it is left as it is; $oldFile."
          }
        }
        Remove-Guard $guard $changedRows
      } catch { throw "the files of the game were not put back: $(Get-OneLine $_.Exception.GetBaseException().Message). $letGo" }
    } else {
      Clear-GuardRest $target
      if ($putFixes.Count -gt 0) { Log "NOTE: the list $listFile is not there - what was changed stays: $(Get-FixNames $putFixes)." } else { Log 'This project has nothing of its own in that folder.' }
    }
  }
  # Never recursive: only the link itself goes.
  [IO.Directory]::Delete($ClientDir, $false)
  $record.Folder = ''
  $record.Fixes = @()
  $record.Left = @(@($record.Left) + $leftHere | Where-Object { $_ -and (Test-StillChanged $_) })
  Write-OwnRecord $record
  Log "The link is removed. The folder $target stays."
}

function Invoke-Download {
  $place = Get-ClientPlace
  if ($place -eq 'file') { throw 'client in the project folder is a file, not a folder. Move it away and run this step again. Nothing was changed.' }
  if (($place -eq 'link') -and (-not (Test-Game $ClientDir))) { throw "client is a link to $(Get-LinkTarget) and there is no game now (the disk is off, or the folder was moved). Connect the disk, or remove the link (setup\37_client_get_undo.bat) and run this step again. Nothing was changed." }
  if (Test-Game $ClientDir) {
    Log 'Client: kept'
    if ($place -eq 'folder') { Remove-Download $Archive; Clear-Staging $Staging }
    $playerDir = if ($place -eq 'link') { Get-LinkTarget } else { '' }
    if ($playerDir) { Set-OwnRecord $playerDir }
    Set-AllFixes $playerDir
    return
  }
  Remove-Staging $Staging
  $readyFile = Find-Archive $Archive $HandFile $HandShown $ArchivePath
  $toGet = if ($readyFile) { [long]0 } else { Get-DownloadLeft $Archive $ArchivePath }
  Assert-Space ($toGet + $UnpackedBytes)

  Log "`n== 2. Download =="
  if ($readyFile) {
    Log "$($Archive.Name) is here, nothing to download."
  } else {
    Get-PinnedFile $Archive $ArchivePath $HandShown
    $readyFile = $ArchivePath
  }

  Log "`n== 3. Unpack =="
  Expand-Download $readyFile $Staging '' $SkipDirs
  $freshDir = Join-Path $Staging 'client'
  foreach ($skipDir in $SkipDirs) { Remove-Tree (Join-Path $Staging $skipDir.Replace('/', '\')) }
  if (-not (Test-Game $freshDir)) { throw 'the unpacked client has no system\l2.exe - an antivirus may have taken it away. Allow it and run this step again, nothing is downloaded twice.' }
  $gotFiles = [IO.Directory]::GetFiles($freshDir, '*', [IO.SearchOption]::AllDirectories).Length
  if ($gotFiles -ne $FileCount) { throw "the unpacked client has $gotFiles files, $FileCount expected - an antivirus may have taken some away. Allow them and run this step again, nothing is downloaded twice." }
  Log "Files: $gotFiles"

  Log "`n== 4. Put in place =="
  # Looked at anew: the download takes a quarter of an hour.
  Remove-EmptyClient
  $place = Get-ClientPlace
  if (($place -eq 'folder') -and (Test-Game $ClientDir)) { throw 'a client appeared in the project folder while this one was downloaded. Nothing was changed; run this step again to use it.' }
  if (($place -eq 'link') -or ($place -eq 'file')) { throw 'client in the project folder is not a folder any more. Move it away and run this step again, nothing is downloaded twice.' }
  if ($place -eq 'folder') {
    $aside = Join-Path $Root ('backup\client_old_' + (Get-Date).ToString('yyyyMMdd_HHmmss_fff', [Globalization.CultureInfo]::InvariantCulture))
    try { Move-Folder $ClientDir $aside } catch { throw "the old folder client (there is no game in it) cannot be moved aside ($(Get-OneLine $_.Exception.GetBaseException().Message)) - close the programs that use it and run this step again, nothing is downloaded twice." }
    Log "The old folder client had no game in it - renamed to backup\$([IO.Path]::GetFileName($aside))."
  }
  try { Move-Folder $freshDir $ClientDir } catch { throw "the unpacked client cannot be put to the folder client ($(Get-OneLine $_.Exception.GetBaseException().Message)) - an antivirus may hold it; run this step again, nothing is downloaded twice." }
  Log 'Client: downloaded'
  Remove-Download $Archive
  Clear-Staging $Staging
  Set-AllFixes ''
}

$OwnRecord = @{ Folder = ''; Fixes = @(); Left = @() }
$IsLink = $false
try {
  Log "`n== 1. Checks =="
  Initialize-Children
  $ownGiven = $PSBoundParameters.ContainsKey('Own')
  if ($ownGiven -and $Forget) { throw '-Own and -Forget cannot go together. Nothing was changed.' }
  if ($ownGiven) { Invoke-Own } elseif ($Forget) { Invoke-Forget } else { Invoke-Download }
  Write-EndLine "`nSETUP 37 FINISHED"
} catch {
  $stepError = Get-OneLine $_.Exception.Message
  if ((-not $Own) -and (-not $Forget)) { Clear-Staging $Staging }
  Write-EndLine "`nSETUP 37 FAILED: $stepError"
  exit 1
} finally {
  Exit-StepLock
}
