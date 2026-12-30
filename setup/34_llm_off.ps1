# Step 34: the local AI model of the bots off and on. Off - the mark llm\off.txt: llm\start_llm.bat sees it and starts nothing.
#  34_llm_off.ps1        - off (writes the mark);
#  34_llm_off.ps1 -Undo  - on again (removes the mark).
#  - A second run of the same kind changes nothing and ends with FINISHED.
#  - A running model is not touched: the change works from the next start of the language models.
#  - No questions: the launcher runs it without a window. A log line that cannot be written is skipped.
# Harness: tools\setup_test\LlmStepTest.ps1. Log: setup\logs\34_llm_off.log.
param([switch]$Undo)
$ErrorActionPreference = 'Stop'
$Root    = Split-Path -Parent $PSScriptRoot
$LlmDir  = Join-Path $Root 'llm'
$OffFile = Join-Path $LlmDir 'off.txt'
$LogFile = Join-Path $PSScriptRoot 'logs\34_llm_off.log'
$NoBom   = New-Object Text.UTF8Encoding($false)

# One write of the log with a few tries (somebody reads the fresh file); a write that never works is given up.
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
function Log($message) { Write-Host $message; Write-LogText (("$message" -replace "`r?`n", "`r`n") + "`r`n") $false 5 }
# The end line: the launcher reads the result from it, so it gets more tries.
function Write-EndLine($message) { Write-Host $message; Write-LogText (("$message" -replace "`r?`n", "`r`n") + "`r`n") $false 20 }
try { [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LogFile)) } catch { Write-Host "No folder for the log: $($_.Exception.Message)" }
Write-LogText "34_llm_off $(Get-Date)`r`n" $true 5

try {
  if (-not [IO.Directory]::Exists($LlmDir)) { throw "Not found: $LlmDir - there are no language models here. Nothing was changed." }
  $isOff = [IO.File]::Exists($OffFile)
  if ($Undo) {
    if ($isOff) {
      [IO.File]::Delete($OffFile)
      Log 'llm\off.txt is removed: the language models start again with the server.'
      Log 'A server that runs now has no model until the next start of the language models.'
      Write-EndLine "`nSETUP 34 UNDO FINISHED - the local AI model is on from the next start."
    } else {
      Write-EndLine "`nSETUP 34 UNDO FINISHED - the local AI model is on already, nothing to change."
    }
  } else {
    if ($isOff) {
      Write-EndLine "`nSETUP 34 FINISHED - the local AI model is off already, nothing to change."
    } else {
      [IO.File]::WriteAllText($OffFile, "The local AI model of the bots is off: llm\start_llm.bat starts nothing while this file is here.`r`nTo switch it on: the launcher, or setup\34_llm_off_undo.bat.`r`n", (New-Object Text.ASCIIEncoding))
      Log 'llm\off.txt is written: llm\start_llm.bat starts nothing while it is here.'
      Log 'A model that runs now keeps running: the change works from the next start of the language models.'
      Write-EndLine "`nSETUP 34 FINISHED - the local AI model is off from the next start."
    }
  }
} catch {
  $reason = $_.Exception.Message -replace '\s*[\r\n]+\s*', ' '
  if ($Undo) { Write-EndLine "`nSETUP 34 UNDO FAILED: $reason" } else { Write-EndLine "`nSETUP 34 FAILED: $reason" }
  exit 1
}
