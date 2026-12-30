# Step 30: how many slots the bot AI model (Qwen3-4B, port 8080) keeps - llm\slots_4b.txt (ADR-0100).
# llm\run_4b.bat reads the first line of the file when the model starts ("set /p"; no file - 2 slots, a BOM breaks the line):
#   2 - the talk and the bots' analyses and memories run side by side (--kv-unified, life.ini ParallelJobs);
#   1 - one slot: less video memory, the jobs wait for their turn.
#  - writes one line "N" + CRLF, ASCII without a BOM, through a .tmp file, then reads it back;
#  - before the first change keeps the file as it was in llm\backup\slots_4b_before.txt (through a .tmp file too), or the mark
#    slots_4b_absent.txt when there was no file; a later change keeps that first copy;
#  - does not touch a running model: the new number works from the next start of the language models;
#  - -Slots 1|2, or -Undo (puts back what was there before the first change). No questions: the launcher runs it without a window.
#  - a log line that cannot be written is skipped: the log never turns a done change into FAILED (tools\setup_test\LlmSlotsStepTest.ps1).
param([string]$Slots = '', [switch]$Undo)
$ErrorActionPreference = 'Stop'
$Root       = Split-Path -Parent $PSScriptRoot
$LlmDir     = Join-Path $Root 'llm'
$SlotsFile  = Join-Path $LlmDir 'slots_4b.txt'
$TmpFile    = Join-Path $LlmDir 'slots_4b.txt.tmp'
$BackupDir  = Join-Path $LlmDir 'backup'
$BeforeCopy = Join-Path $BackupDir 'slots_4b_before.txt'
$BeforeTmp  = Join-Path $BackupDir 'slots_4b_before.txt.tmp'
$AbsentMark = Join-Path $BackupDir 'slots_4b_absent.txt'
$LogFile    = Join-Path $PSScriptRoot 'logs\30_llm_slots.log'
$NoBom      = New-Object Text.UTF8Encoding($false)

# One write of the log with a few tries ("Stream was not readable" - somebody reads the fresh file); a write that never works is
# given up: the log must not decide the result of the step.
function Write-LogText([string]$line, [bool]$fresh, [int]$tries) {
  for ($attempt = 1; $attempt -le $tries; $attempt++) {
    try {
      if ($fresh) { [IO.File]::WriteAllText($LogFile, $line, $NoBom) } else { [IO.File]::AppendAllText($LogFile, $line, $NoBom) }
      return
    } catch {
      Start-Sleep -Milliseconds 100
    }
  }
}
function Log($m) { Write-Host $m; Write-LogText (($m -replace "`r?`n", "`r`n") + "`r`n") $false 5 }
# The end line: the launcher reads the result from it, so it gets more tries.
function Write-EndLine($m) { Write-Host $m; Write-LogText (($m -replace "`r?`n", "`r`n") + "`r`n") $false 20 }
try { [IO.Directory]::CreateDirectory((Split-Path $LogFile)) | Out-Null } catch { Write-Host "No folder for the log: $($_.Exception.Message)" }
Write-LogText "30_llm_slots $(Get-Date)`r`n" $true 5

# The first line of the file as run_4b.bat sees it; '(no file - 2 slots)' when there is none.
function Get-SlotsLine([string]$path) {
  if (-not [IO.File]::Exists($path)) { return '(no file - 2 slots)' }
  $bytes = [IO.File]::ReadAllBytes($path)
  $text = [Text.Encoding]::ASCII.GetString($bytes)
  return "'" + (($text -split "`r?`n")[0]) + "'"
}

# Puts these bytes into the slots file through the .tmp file.
function Set-SlotsBytes([byte[]]$content) {
  [IO.File]::WriteAllBytes($TmpFile, $content)
  if ([IO.File]::Exists($SlotsFile)) {
    [IO.File]::Replace($TmpFile, $SlotsFile, [NullString]::Value)
  } else {
    [IO.File]::Move($TmpFile, $SlotsFile)
  }
}

try {
  if ($Undo -and ($Slots -ne '')) { throw "Give either -Slots 1|2 or -Undo, not both." }
  if ((-not $Undo) -and ($Slots -eq '')) { throw "Give -Slots 1 or -Slots 2 (or -Undo)." }
  if (-not [IO.Directory]::Exists($LlmDir)) {
    throw "Not found: $LlmDir - the language models are not installed here (the wizard step 'Language model'). Nothing was changed."
  }
  # Left by a run that broke off: never a whole file.
  if ([IO.File]::Exists($TmpFile)) { [IO.File]::Delete($TmpFile) }
  if ([IO.File]::Exists($BeforeTmp)) { [IO.File]::Delete($BeforeTmp) }
  $was = Get-SlotsLine $SlotsFile

  if ($Undo) {
    if ([IO.File]::Exists($BeforeCopy)) {
      Set-SlotsBytes ([IO.File]::ReadAllBytes($BeforeCopy))
      Log "llm\slots_4b.txt is back as it was before step 30 (it was $was, now $(Get-SlotsLine $SlotsFile))."
    } elseif ([IO.File]::Exists($AbsentMark)) {
      if ([IO.File]::Exists($SlotsFile)) { [IO.File]::Delete($SlotsFile) }
      Log "llm\slots_4b.txt is removed: there was no such file before step 30 (it was $was; without the file - 2 slots)."
    } else {
      throw "Nothing to undo: neither $BeforeCopy nor $AbsentMark is there (step 30 was not run, or was undone already)."
    }
    if ([IO.File]::Exists($BeforeCopy)) { [IO.File]::Delete($BeforeCopy) }
    if ([IO.File]::Exists($AbsentMark)) { [IO.File]::Delete($AbsentMark) }
    Log "The running model keeps its slots: the old number works from the next start of the language models."
    Write-EndLine "`nSETUP 30 FINISHED - restart the language models when it suits you."
    return
  }

  if ($Slots -cnotmatch '\A[12]\z') { throw "-Slots $Slots is not taken: only 1 or 2." }
  if (-not ([IO.File]::Exists($BeforeCopy) -or [IO.File]::Exists($AbsentMark))) {
    [IO.Directory]::CreateDirectory($BackupDir) | Out-Null
    if ([IO.File]::Exists($SlotsFile)) {
      [IO.File]::Copy($SlotsFile, $BeforeTmp, $true)
      [IO.File]::Move($BeforeTmp, $BeforeCopy)
      Log "The file from before saved to $BeforeCopy"
    } else {
      [IO.File]::WriteAllText($AbsentMark, "llm\slots_4b.txt was not there before step 30.`r`n", (New-Object Text.ASCIIEncoding))
      Log "There was no llm\slots_4b.txt before: the mark $AbsentMark is left for the undo."
    }
  }
  $want = [Text.Encoding]::ASCII.GetBytes("$Slots`r`n")
  Set-SlotsBytes $want
  $readBack = [IO.File]::ReadAllBytes($SlotsFile)
  if ([Convert]::ToBase64String($readBack) -ne [Convert]::ToBase64String($want)) {
    throw "llm\slots_4b.txt reads back as $(Get-SlotsLine $SlotsFile), not '$Slots'. Tell Claude."
  }
  Log "`nSlots of the bot AI model: $was -> '$Slots'."
  Log "The running model keeps its slots: the new number works from the next start of the language models."
  Write-EndLine "`nSETUP 30 FINISHED - restart the language models when it suits you."
} catch {
  Write-EndLine "`nSETUP 30 FAILED: $($_.Exception.Message)"
  exit 1
}
