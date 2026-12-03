# Step 22: the Interlude client crashes in some places (Forgotten Temple, map 18_23): "Can't bind to native class Fire.FractalTexture".
# client\system\Fire.dll was changed in 2009 - an import of nosleep.dll (an FPS patch: one function DllEntryPoint, never called by
# the code) was written into it. nosleep.dll is not in client\system, so Windows does not load Fire.dll at all.
# The script removes the nosleep.dll entry from the import table of Fire.dll (the file keeps its length; the other entries move up
# by one, the size of the import directory in the header is 20 bytes less). Nothing else in the file is changed.
# The original Fire.dll is copied once to client\backups\fire_dll\Fire.dll; a backup of another file there stops the step.
# If the written file does not read back as expected, the original bytes are written back at once.
# Run:   22_client_fire_dll.bat           (patch; close the game first)
# Undo:  22_client_fire_dll_undo.bat      (puts the original back, only if nothing else changed the file)
# Check: 22_client_fire_dll.bat -Check    (only reads; prints one state: NEEDS STEP 22 / OK nosleep present /
#                                          OK patched by step 22 / OK no nosleep import)
# 03.12: the PE functions, the state of Fire.dll and the game check are in setup\22_client_fire_pe.ps1 (dot-sourced; the wizard uses
# them in step 6 "Client"); without that file the step stops before reading anything.
# -ClientDir: another client folder (the harness tools\client_fire_test uses a temporary copy).
# -LogFile:   another log file (default setup\logs\22_client_fire_dll.log; the harness keeps its log in its temporary folder).
param([switch]$Undo, [switch]$Check, [string]$ClientDir, [string]$LogFile)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
if (-not $ClientDir) { $ClientDir = Join-Path $Root 'client' }
if (-not $LogFile) { $LogFile = Join-Path $PSScriptRoot 'logs\22_client_fire_dll.log' }
$Sys       = Join-Path $ClientDir 'system'
$Fire      = Join-Path $Sys 'Fire.dll'
$NoSleep   = Join-Path $Sys 'nosleep.dll'
$BackupDir = Join-Path $ClientDir 'backups\fire_dll'
$Backup    = Join-Path $BackupDir 'Fire.dll'
$DllName   = 'nosleep.dll'

function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
function Write-Imports($title, $peInfo) {
  Log "$title"
  foreach ($x in $peInfo.Descriptors) {
    if ($x.Dll -ieq $DllName) { Log "  $($x.Dll): $($x.Functions -join ', ')" } else { Log "  $($x.Dll): $($x.Functions.Count) functions" }
  }
}

New-Item -ItemType Directory -Force -Path (Split-Path -Parent $LogFile) | Out-Null
Set-Content -Path $LogFile -Value "22_client_fire_dll $(Get-Date) Undo=$Undo Check=$Check Client=$ClientDir" -Encoding UTF8
$failed = $false
try {
  # 03.12: the PE functions live in setup\22_client_fire_pe.ps1 - the wizard (step 6 "Client") reads the state of Fire.dll with them too.
  $peScript = Join-Path $PSScriptRoot '22_client_fire_pe.ps1'
  if (-not (Test-Path -LiteralPath $peScript -PathType Leaf)) { throw "setup\22_client_fire_pe.ps1 not found - the setup folder is incomplete; update the project again (setup\23_update.bat) or take the whole folder. Fire.dll not changed." }
  . $peScript
  if (-not (Test-Path -LiteralPath $Fire)) { throw "No $Fire" }
  $fireData = [IO.File]::ReadAllBytes($Fire)
  $fireInfo = Get-L2PeImports -Bytes $fireData
  $fireSha = Get-L2Sha256 -Bytes $fireData
  $hasImport = @($fireInfo.Descriptors | Where-Object { $_.Dll -ieq $DllName }).Count -gt 0
  $hasNoSleep = Test-Path -LiteralPath $NoSleep
  Log "Fire.dll: $($fireData.Length) bytes, sha256 $fireSha"
  Write-Imports 'Imports:' $fireInfo

  if ($Check) {
    # The same states the wizard shows (Get-L2FireState of setup\22_client_fire_pe.ps1).
    $fireState = Get-L2FireState -ClientDir $ClientDir
    switch ($fireState.State) {
      'need' { $state = 'NEEDS STEP 22' }
      'nosleep' { $state = 'OK nosleep present' }
      'patched' { $state = 'OK patched by step 22' }
      'clean' { $state = 'OK no nosleep import' }
      default { throw "Fire.dll cannot be checked: $($fireState.Why)" }
    }
    if ($fireState.Why) { Log $fireState.Why }
    Log $state
    Log "`nSETUP 22 FINISHED (check): $state"
  } else {
    if (Test-L2GameRunning -ClientDir $ClientDir) { throw 'The game (L2.exe) is running - close it and run this again.' }

    if ($Undo) {
      if (-not (Test-Path -LiteralPath $Backup)) { throw "No backup $Backup - nothing to undo, nothing changed." }
      $backupData = [IO.File]::ReadAllBytes($Backup)
      $backupSha = Get-L2Sha256 -Bytes $backupData
      Log "Backup: $($backupData.Length) bytes, sha256 $backupSha"
      if ($backupSha -eq $fireSha) {
        Log "`nSETUP 22 FINISHED (undo): Fire.dll is the original already - nothing to undo."
      } elseif (Test-L2PeImportOnlyChange -Original $backupData -Current $fireData) {
        [IO.File]::WriteAllBytes($Fire, $backupData)
        $restoredSha = Get-L2Sha256 -Bytes ([IO.File]::ReadAllBytes($Fire))
        if ($restoredSha -ne $backupSha) { throw "Fire.dll did not save (sha256 $restoredSha) - copy $Backup to $Sys by hand." }
        Log "Fire.dll: the original is back, sha256 $restoredSha"
        Log "`nSETUP 22 FINISHED (undo): the original Fire.dll (with the nosleep.dll import) is back."
      } else {
        throw 'Fire.dll changed by something else - nothing changed.'
      }
    } else {
      if (-not $hasImport) {
        Log "`nSETUP 22 FINISHED: Fire.dll is already without nosleep.dll import - nothing to do."
      } elseif ($hasNoSleep) {
        Log "`nSETUP 22 FINISHED: nosleep.dll is in client\system - Fire.dll loads, nothing changed."
      } else {
        $patchData = Remove-L2PeImport -Bytes $fireData -Dll $DllName
        if (-not (Test-Path -LiteralPath $Backup)) {
          New-Item -ItemType Directory -Force -Path $BackupDir | Out-Null
          Copy-Item -LiteralPath $Fire -Destination $Backup
          $copySha = Get-L2Sha256 -Bytes ([IO.File]::ReadAllBytes($Backup))
          if ($copySha -ne $fireSha) { throw "The backup $Backup did not save (sha256 $copySha) - Fire.dll not changed." }
          Log "Copied the original Fire.dll to $Backup"
        } else {
          $oldSha = Get-L2Sha256 -Bytes ([IO.File]::ReadAllBytes($Backup))
          if ($oldSha -ne $fireSha) { throw "The backup $Backup is another file (sha256 $oldSha) - move it away and run again; nothing changed." }
          Log "The backup $Backup is already there."
        }
        $savedInfo = Save-L2PatchedFile -Path $Fire -NewData $patchData -OldData $fireData -Dll $DllName -BackupPath $Backup
        Log "Fire.dll: sha256 before $fireSha"
        Log "Fire.dll: sha256 after  $(Get-L2Sha256 -Bytes ([IO.File]::ReadAllBytes($Fire)))"
        Log ('Import directory: {0} -> {1} bytes' -f $fireInfo.ImportSize, $savedInfo.ImportSize)
        Write-Imports 'Imports now:' $savedInfo
        Log "`nSETUP 22 FINISHED: Fire.dll loads without nosleep.dll. Start the game and go to Forgotten Temple."
      }
    }
  }
} catch {
  $failed = $true
  Log "`nSETUP 22 FAILED: $($_.Exception.Message)"
}
if ($failed) { exit 1 }
