# Step 36 (ADR-2012): the geodata of the world - 139 maps X_Y.l2j from the Google Drive of the author into server\game\data\geodata.
# No admin rights, no questions, nothing outside the project folder: the launcher runs the step without a window and without input.
#  - The archive is pinned below: four values. Another archive (.rar or .zip) - change these four values and nothing else.
#  - It is downloaded to backup\download\<name>.part and goes on from the same place after a break. A file of the player
#    geodata_src\<name> with the right size and sum is taken instead, nothing is downloaded, and it is not deleted.
#  - Only *.l2j are unpacked, to backup\download\geodata.unpack. Not 139 of them, a wrong name or an empty file - nothing is installed.
#  - Then the maps are put one by one; other files of the folder of the server are not touched, a map that is the same already stays, how
#    many different ones were replaced is said in a NOTE. After that the archive is deleted.
#  - THE MARK OF AN UNFINISHED INSTALLATION: setup\logs\36_geodata_unfinished.txt, one line "Maps: unfinished". It is written before the
#    first map is put and deleted after the 139th. It is there while no step 36 runs (the lock is free) - the last run was stopped or
#    failed in between, the maps in the folder are of two kinds: run the step again. It goes to the end from any place: the archive is
#    still there, nothing is downloaded twice.
#  The launcher reads: the headers "== 1. Checks ==", "== 2. Download ==", "== 3. Unpack ==", "== 4. Install ==", the growing .part, the
#   line "Maps: 139", the mark above and the last line of the log - SETUP 36 FINISHED or SETUP 36 FAILED: <reason>; "Google Drive did not give the
#   file" in the reason - the Drive answered with a page or a refusal. Do not change them on one side only.
#  One run at a time: setup\logs\36_geodata_get.lock is held open for the whole run; a second run says FAILED on the screen only.
#  Not here: 06_geodata.ps1 installs maps the player has put to geodata_src himself.
# Harness: tools\setup_test\ClientGeodataStepTest.ps1. Log: setup\logs\36_geodata_get.log.
param()
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

# ---- the pinned archive (28.12): the name, the number of the file on the Drive, bytes, SHA-256
$Archive = @{
  Name    = 'geodata_src.rar'
  DriveId = '12D59GX2z7BvaEJcSuGo0UPlejv6ngam3'
  Size    = 278218177
  Sha     = 'bd9e287c9313bbd6d1d25e5b463bbb5b1d6c8d55b0b52246b3b0720fc0d3f697'
}
$UnpackedBytes = 554682654     # bytes, the 139 maps
$MapCount      = 139           # maps in the archive

$Root      = Split-Path -Parent $PSScriptRoot
$LogFile   = Join-Path $PSScriptRoot 'logs\36_geodata_get.log'
$LockFile  = Join-Path $PSScriptRoot 'logs\36_geodata_get.lock'
$MarkFile  = Join-Path $PSScriptRoot 'logs\36_geodata_unfinished.txt'
$LibFile   = Join-Path $PSScriptRoot '36_download_lib.ps1'
$ServerDir = Join-Path $Root 'server\game\data'
$MapsDir   = Join-Path $ServerDir 'geodata'
$HandFile  = Join-Path $Root "geodata_src\$($Archive.Name)"
$HandShown = "geodata_src\$($Archive.Name) in the project folder"

if (-not [IO.File]::Exists($LibFile)) {
  $noLib = "SETUP 36 FAILED: setup\36_download_lib.ps1 was not found - the setup folder is not whole, update the project. Nothing was changed.`r`n"
  Write-Host $noLib
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LogFile))
  [IO.File]::WriteAllText($LogFile, $noLib)
  exit 1
}
. $LibFile
$ArchivePath = Join-Path $DownloadDir $Archive.Name
$Staging     = Join-Path $DownloadDir 'geodata.unpack'

$lockState = Enter-StepLock
if ($lockState -eq 'busy') {
  Write-Host "`nSETUP 36 FAILED: step 36 already runs (setup\logs\36_geodata_get.lock is held) - wait until it ends, then run it again. Nothing was changed."
  exit 1
}
Start-Log
if ($lockState) {
  Write-EndLine "`nSETUP 36 FAILED: the lock file setup\logs\36_geodata_get.lock cannot be opened: $lockState Nothing was changed."
  exit 1
}

# The unpacked maps, every one checked; anything wrong - the step stops and nothing is installed.
function Get-UnpackedMaps {
  $mapFiles = @(Get-ChildItem -LiteralPath $Staging -Recurse -Force -File | Where-Object { $_.Extension -eq '.l2j' })
  $badMaps = @()
  $seenNames = @{}
  foreach ($mapFile in $mapFiles) {
    # The regions the server loads: X 16..26, Y 10..25 (step 06).
    $isMap = ($mapFile.Name -match '^(\d{2})_(\d{2})\.l2j$') -and ([int]$Matches[1] -ge 16) -and ([int]$Matches[1] -le 26) -and ([int]$Matches[2] -ge 10) -and ([int]$Matches[2] -le 25)
    if ((-not $isMap) -or ($mapFile.Length -eq 0) -or $seenNames.ContainsKey($mapFile.Name)) { $badMaps += "$($mapFile.Name) ($($mapFile.Length) bytes)" }
    $seenNames[$mapFile.Name] = $true
  }
  if ($badMaps.Count -gt 0) { throw "the archive has files that are no maps of the world: $(@($badMaps | Select-Object -First 5) -join ', ')$(if ($badMaps.Count -gt 5) { " and $($badMaps.Count - 5) more" }). Nothing was installed. Tell the developers." }
  if ($mapFiles.Count -ne $MapCount) { throw "the archive has $($mapFiles.Count) maps, $MapCount expected. Nothing was installed. Tell the developers." }
  return $mapFiles
}

# One map under its name in the folder of the server; an old one is replaced in one move. What it was: new, same (left as it is) or other.
function Install-Map($mapFile) {
  $placeFile = Join-Path $MapsDir $mapFile.Name
  try {
    $wasThere = 'new'
    if ([IO.File]::Exists($placeFile)) {
      $wasThere = 'other'
      if (((Get-Length $placeFile) -eq $mapFile.Length) -and ((Get-FileSha $placeFile) -eq (Get-FileSha $mapFile.FullName))) { return 'same' }
    }
    Move-File $mapFile.FullName $placeFile
    return $wasThere
  } catch { throw "cannot put $($mapFile.Name) into server\game\data\geodata ($(Get-OneLine $_.Exception.GetBaseException().Message)). Close the server and run this step again - nothing is downloaded twice." }
}

try {
  # ---------- 1. Checks ----------
  Log "`n== 1. Checks =="
  if (-not [IO.Directory]::Exists($ServerDir)) { throw 'there is no server here (server\game\data was not found): set up the server first (step 01), then run this step again. Nothing was downloaded.' }
  Initialize-Children
  if ([IO.File]::Exists($MarkFile)) { Log 'NOTE: the last run was stopped while the maps were put - they are put to the end now.' }
  Remove-Staging $Staging
  $readyFile = Find-Archive $Archive $HandFile $HandShown $ArchivePath
  $toGet = if ($readyFile) { [long]0 } else { Get-DownloadLeft $Archive $ArchivePath }
  Assert-Space ($toGet + $UnpackedBytes)

  # ---------- 2. Download ----------
  Log "`n== 2. Download =="
  if ($readyFile) {
    Log "$($Archive.Name) is here, nothing to download."
  } else {
    Get-PinnedFile $Archive $ArchivePath $HandShown
    $readyFile = $ArchivePath
  }

  # ---------- 3. Unpack ----------
  Log "`n== 3. Unpack =="
  Expand-Download $readyFile $Staging '*.l2j' @()
  $maps = @(Get-UnpackedMaps)

  # ---------- 4. Install ----------
  Log "`n== 4. Install =="
  [void][IO.Directory]::CreateDirectory($MapsDir)
  Write-SafeText $MarkFile "Maps: unfinished`r`n"
  $replaced = 0
  foreach ($map in $maps) { if ((Install-Map $map) -eq 'other') { $replaced++ } }
  [IO.File]::Delete($MarkFile)
  if ($replaced -gt 0) { Log "NOTE: $replaced of the maps that were in the folder of the server differed from the ones of the archive - they are replaced." }
  Log "Maps: $($maps.Count)"
  Log 'The maps work from the next start of the server.'
  Remove-Download $Archive
  Clear-Staging $Staging
  Write-EndLine "`nSETUP 36 FINISHED"
} catch {
  $stepError = Get-OneLine $_.Exception.Message
  Clear-Staging $Staging
  Write-EndLine "`nSETUP 36 FAILED: $stepError"
  exit 1
} finally {
  Exit-StepLock
}
