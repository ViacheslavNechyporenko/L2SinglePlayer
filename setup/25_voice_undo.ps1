# Step 25 undo (09.12): removes the voice helper's engines - the whole voice\ folder except voice\voice.ini (the player's settings).
# Close the voice helper window (start_voice.bat) first: while the helper works nothing is removed. It always runs as administrator, and the
# path of such a program is not seen from a usual window, so it is told by its lock, voice\tmp\helper.lock. Its programs may outlive it
# (whisper-server.exe, as administrator too): they are told by their files before anything is removed (Get-EngineHold).
# The lock of step 25 (setup\logs\25_voice.lock) is held for the whole undo: while step 25 downloads nothing is removed.
param()
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$VoiceDir = Join-Path $Root 'voice'
$LogFile = Join-Path $PSScriptRoot 'logs\25_voice_undo.log'
$LockFile = Join-Path $PSScriptRoot 'logs\25_voice.lock'
New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot 'logs') | Out-Null
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
# '' - no helper holds its lock, else how it is held. The helper (src\voice\VoiceDiag.java) locks the bytes of the file: Windows refuses to
# read them, of an empty file too. Only a read: taking the lock even for a moment would turn away a helper that starts right then.
function Get-HelperHold {
  $lockPath = Join-Path $VoiceDir 'tmp\helper.lock'
  if (-not [IO.File]::Exists($lockPath)) { return '' }
  try {
    $probe = New-Object IO.FileStream($lockPath, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
    try { [void]$probe.ReadByte() } finally { $probe.Dispose() }
    return ''
  } catch {
    $probeError = $_.Exception.GetBaseException()
    if ($probeError -is [IO.FileNotFoundException]) { return '' }
    if ($probeError.HResult -eq 0x80070021) { return 'voice\tmp\helper.lock is held' }
    return "voice\tmp\helper.lock cannot be read: $($probeError.Message)"
  }
}
# The running programs: Name, Id, Path ($null - the path cannot be read: started as administrator, or by another user).
function Get-ProcessPaths {
  return @(Get-Process -ErrorAction SilentlyContinue | ForEach-Object { $procPath = $null; try { $procPath = $_.Path } catch { }; [pscustomobject]@{ Name = $_.ProcessName; Id = $_.Id; Path = $procPath } })
}
# '' - no program of voice\ runs, else which one. By the path of the process and, where it cannot be read, by the file: Windows opens the
# file of a running program for writing to nobody, whoever started it. The file is only opened, nothing is written. A program with an engine's
# name and an unread path is another folder's when the file here is free; "may be" - when the file could not be asked either.
function Get-EngineHold {
  $voicePrefix = (Resolve-Path -LiteralPath $VoiceDir).Path.TrimEnd('\') + '\'
  $running = @(Get-ProcessPaths)
  $own = @($running | Where-Object { $_.Path -and $_.Path.StartsWith($voicePrefix, [StringComparison]::OrdinalIgnoreCase) })
  if ($own.Count -gt 0) { return "$(($own | ForEach-Object { "$($_.Name) PID $($_.Id)" }) -join ', ') runs from voice\" }
  $unread = @()
  foreach ($program in @(Get-ChildItem -LiteralPath $VoiceDir -Recurse -Force -Filter '*.exe' | Where-Object { -not $_.PSIsContainer })) {
    try { (New-Object IO.FileStream($program.FullName, [IO.FileMode]::Open, [IO.FileAccess]::Write, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))).Dispose() }
    catch {
      if ($_.Exception.GetBaseException().HResult -eq 0x80070020) { return "voice\$($program.FullName.Substring($voicePrefix.Length)) runs or is in use" }
      $unread += $program.BaseName
    }
  }
  $maybe = @($running | Where-Object { (-not $_.Path) -and ($unread -contains $_.Name) })
  if ($maybe.Count -gt 0) { return "$(($maybe | ForEach-Object { "$($_.Name) PID $($_.Id)" }) -join ', ') may be a program of voice\ - its path cannot be read" }
  return ''
}
$lockStream = $null
try {
  $lockStream = New-Object IO.FileStream($LockFile, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
} catch {
  # Added to the log, not started anew: the holder may be another undo.
  Log "`nSETUP 25 UNDO FAILED: step 25 runs now (setup\logs\25_voice.lock cannot be taken: $($_.Exception.GetBaseException().Message)) - wait until it ends, then run 25_voice_undo.bat again. Nothing was removed."
  exit 1
}
try {
  Set-Content -Path $LogFile -Value "25_voice_undo $(Get-Date)" -Encoding UTF8
  if (-not (Test-Path -LiteralPath $VoiceDir)) {
    Log "  voice\ is not there - nothing to remove"
  } else {
    $helperHold = Get-HelperHold
    if ($helperHold) { throw "the voice helper is running ($helperHold) - close the start_voice.bat window and run 25_voice_undo.bat again. Nothing was removed." }
    $engineHold = Get-EngineHold
    if ($engineHold) { throw "the voice helper still works ($engineHold) - close the start_voice.bat window and run 25_voice_undo.bat again; if the window is closed already, restart the computer first. Nothing was removed." }
    $items = @(Get-ChildItem -LiteralPath $VoiceDir -Force | Where-Object { $_.Name -ne 'voice.ini' })
    foreach ($item in $items) {
      Remove-Item -LiteralPath $item.FullName -Recurse -Force
      Log "  removed voice\$($item.Name)"
    }
    if (Test-Path -LiteralPath (Join-Path $VoiceDir 'voice.ini')) { Log "  kept voice\voice.ini (your settings)" }
    else { Remove-Item -LiteralPath $VoiceDir -Force; Log "  removed the empty voice\ folder" }
  }
  Log "`nSETUP 25 UNDO FINISHED - the voice engines are removed; setup\25_voice.bat installs them again."
} catch {
  Log "`nSETUP 25 UNDO FAILED: $($_.Exception.Message)"
  exit 1
} finally { $lockStream.Dispose() }
