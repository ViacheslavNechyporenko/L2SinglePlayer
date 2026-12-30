# Harness of step 30 (setup\30_llm_slots.ps1 - the slots of the bot AI model in llm\slots_4b.txt, ADR-0100): real runs of the step
# on copies in small temporary projects, never on this project.
#  - Every run: powershell -NoProfile -ExecutionPolicy Bypass -NonInteractive -File <copy> with the input closed (as the launcher
#    runs it); its exit code, the last line of setup\logs\30_llm_slots.log, the bytes of llm\slots_4b.txt and the files of
#    llm\backup\ are checked.
#  - The log held open by the harness without a share for writing: the step must still change the file and end with code 0 (a log
#    that cannot be written never turns a done change into FAILED).
#  - The text of the step: ASCII only, no Read-Host, every catch that writes FAILED ends with exit 1, no two spellings of one name.
#  - A rule is proven by a "mutant": a copy of the step with that rule taken back - at least one check of the cases must fail on it.
# -TempRoot: a new or empty folder (default - a fresh one under the TEMP folder); everything this run made there is removed.
# Result: the last line LLM SLOTS STEP TEST ALL OK (N) (exit 0) or LLM SLOTS STEP TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\LlmSlotsStepTest.ps1 [-TempRoot <folder>]
param([string]$TempRoot = '')
$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$StepSrc = Join-Path $ProjectRoot 'setup\30_llm_slots.ps1'
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
if (-not $TempRoot) { $TempRoot = Join-Path ([IO.Path]::GetTempPath()) ('llm_slots_step_' + [Guid]::NewGuid().ToString('N').Substring(0, 8)) }
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
if ([IO.File]::Exists($TempRoot) -or ([IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0))) {
  "REFUSED: -TempRoot $TempRoot is a file or a folder that is not empty. Nothing was done."
  exit 1
}
if ($TempRoot.StartsWith($ProjectRoot + '\', [StringComparison]::OrdinalIgnoreCase)) {
  "REFUSED: -TempRoot $TempRoot is inside this project. Nothing was done."
  exit 1
}
[void][IO.Directory]::CreateDirectory($TempRoot)
$script:CaseNo = 0

function Check {
  param([string]$Title, [bool]$Ok)
  $script:Checks++
  if ($Ok) { "  ok    $Title" } else { $script:Failed++; "  FAIL  $Title" }
}

function Get-Hex {
  param([byte[]]$Data)
  if ($null -eq $Data) { return '(none)' }
  return ((@($Data) | ForEach-Object { $_.ToString('X2') }) -join ' ')
}

# A small project: setup\30_llm_slots.ps1 (this text), setup\logs\ and, unless told otherwise, llm\.
function New-MiniProject {
  param([string]$StepText, [bool]$WithLlm)
  $script:CaseNo++
  $dir = Join-Path $TempRoot ('p' + $script:CaseNo)
  [void][IO.Directory]::CreateDirectory((Join-Path $dir 'setup\logs'))
  if ($WithLlm) { [void][IO.Directory]::CreateDirectory((Join-Path $dir 'llm')) }
  [IO.File]::WriteAllText((Join-Path $dir 'setup\30_llm_slots.ps1'), $StepText, (New-Object Text.ASCIIEncoding))
  return $dir
}

# One run of the step copy the way the launcher runs it; what it left.
function Invoke-StepCopy {
  param([string]$ProjDir, [string[]]$StepArgs)
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $PsExe
  $info.Arguments = (@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-NonInteractive', '-File', ('"' + (Join-Path $ProjDir 'setup\30_llm_slots.ps1') + '"')) + @($StepArgs)) -join ' '
  $info.UseShellExecute = $false
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.CreateNoWindow = $true
  $info.WorkingDirectory = $ProjDir
  $proc = [Diagnostics.Process]::Start($info)
  $proc.StandardInput.Close()
  $errTask = $proc.StandardError.ReadToEndAsync()
  [void]$proc.StandardOutput.ReadToEnd()
  [void]$errTask.Result
  $proc.WaitForExit()
  $logPath = Join-Path $ProjDir 'setup\logs\30_llm_slots.log'
  $lastLine = ''
  if ([IO.File]::Exists($logPath)) {
    $lastLine = [string](@(([IO.File]::ReadAllText($logPath)) -split "`r?`n" | Where-Object { $_.Trim() }) | Select-Object -Last 1)
  }
  $slotsPath = Join-Path $ProjDir 'llm\slots_4b.txt'
  $backupDir = Join-Path $ProjDir 'llm\backup'
  $backupList = @()
  if ([IO.Directory]::Exists($backupDir)) {
    $backupList = @(Get-ChildItem -LiteralPath $backupDir -Force -File | Sort-Object Name | ForEach-Object { "$($_.Name)=$(Get-Hex ([IO.File]::ReadAllBytes($_.FullName)))" })
  }
  return [pscustomobject]@{
    Code   = $proc.ExitCode
    End    = $lastLine
    Bytes  = $(if ([IO.File]::Exists($slotsPath)) { Get-Hex ([IO.File]::ReadAllBytes($slotsPath)) } else { '(none)' })
    Backup = ($backupList -join '; ')
    Tmp    = (@(Get-ChildItem -LiteralPath (Join-Path $ProjDir 'llm') -Recurse -Force -File -Filter '*.tmp' -ErrorAction SilentlyContinue)).Count
  }
}

$OneLine = '31 0D 0A'
$TwoLine = '32 0D 0A'
$Finished = 'SETUP 30 FINISHED*'
$FailedEnd = 'SETUP 30 FAILED: *'
# The file the player had before: a BOM, a space and a second line.
$OwnBytes = [byte[]](0xEF, 0xBB, 0xBF, 0x32, 0x20, 0x0D, 0x0A, 0x6D, 0x6F, 0x72, 0x65, 0x0D, 0x0A)
$OwnHex = Get-Hex $OwnBytes

# The cases on one text of the step; a list of (title, ok).
function Invoke-Cases {
  param([string]$StepText)
  $found = New-Object 'System.Collections.Generic.List[object]'
  $note = { param($Title, $Ok) $found.Add([pscustomobject]@{ Title = $Title; Ok = [bool]$Ok }) }

  # No llm folder: nothing is made.
  $dir = New-MiniProject $StepText $false
  $run = Invoke-StepCopy $dir @('-Slots', '1')
  & $note "no llm folder: code 1, FAILED 'Not found', nothing made (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "$($FailedEnd)Not found*") -and (-not [IO.Directory]::Exists((Join-Path $dir 'llm'))))

  # Wrong arguments: code 1, FAILED, no file and no backup.
  foreach ($bad in @(@(), @('-Slots', '1', '-Undo'), @('-Slots', '3'), @('-Slots', '0'), @('-Slots', '01'))) {
    $dir = New-MiniProject $StepText $true
    $run = Invoke-StepCopy $dir $bad
    $shown = if ($bad.Count) { $bad -join ' ' } else { '(no arguments)' }
    & $note "${shown}: code 1, FAILED, no file, no backup (code $($run.Code), end '$($run.End)', file $($run.Bytes), backup '$($run.Backup)')" (($run.Code -eq 1) -and ($run.End -like $FailedEnd) -and ($run.Bytes -eq '(none)') -and ($run.Backup -eq ''))
  }

  # No file before: the mark, then the same mark; the undo removes both; a second undo has nothing.
  $dir = New-MiniProject $StepText $true
  $run = Invoke-StepCopy $dir @('-Slots', '1')
  $markOnly = $run.Backup
  & $note "no file, -Slots 1: code 0, FINISHED, file $OneLine, only the mark in backup (code $($run.Code), end '$($run.End)', file $($run.Bytes), backup '$($run.Backup)')" (($run.Code -eq 0) -and ($run.End -like $Finished) -and ($run.Bytes -eq $OneLine) -and ($run.Backup -like 'slots_4b_absent.txt=*') -and ($run.Backup -notlike '*;*'))
  $run = Invoke-StepCopy $dir @('-Slots', '2')
  & $note "then -Slots 2: code 0, file $TwoLine, the same mark (file $($run.Bytes), backup '$($run.Backup)')" (($run.Code -eq 0) -and ($run.End -like $Finished) -and ($run.Bytes -eq $TwoLine) -and ($run.Backup -eq $markOnly))
  $run = Invoke-StepCopy $dir @('-Undo')
  & $note "then -Undo: code 0, FINISHED, no file, backup empty (code $($run.Code), file $($run.Bytes), backup '$($run.Backup)')" (($run.Code -eq 0) -and ($run.End -like $Finished) -and ($run.Bytes -eq '(none)') -and ($run.Backup -eq ''))
  $run = Invoke-StepCopy $dir @('-Undo')
  & $note "a second -Undo: code 1, FAILED 'Nothing to undo' (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "$($FailedEnd)Nothing to undo*"))

  # The player's own file: the copy is taken once, byte for byte, and comes back.
  $dir = New-MiniProject $StepText $true
  [IO.File]::WriteAllBytes((Join-Path $dir 'llm\slots_4b.txt'), $OwnBytes)
  $run = Invoke-StepCopy $dir @('-Slots', '1')
  & $note "own file, -Slots 1: code 0, file $OneLine, the copy byte for byte (file $($run.Bytes), backup '$($run.Backup)')" (($run.Code -eq 0) -and ($run.End -like $Finished) -and ($run.Bytes -eq $OneLine) -and ($run.Backup -eq "slots_4b_before.txt=$OwnHex"))
  $run = Invoke-StepCopy $dir @('-Slots', '2')
  & $note "then -Slots 2: file $TwoLine, the first copy kept (file $($run.Bytes), backup '$($run.Backup)')" (($run.Code -eq 0) -and ($run.Bytes -eq $TwoLine) -and ($run.Backup -eq "slots_4b_before.txt=$OwnHex"))
  $run = Invoke-StepCopy $dir @('-Undo')
  & $note "then -Undo: the own bytes back, backup empty (code $($run.Code), file $($run.Bytes), backup '$($run.Backup)')" (($run.Code -eq 0) -and ($run.End -like $Finished) -and ($run.Bytes -eq $OwnHex) -and ($run.Backup -eq ''))

  # Left by a run that broke off.
  $dir = New-MiniProject $StepText $true
  [IO.File]::WriteAllBytes((Join-Path $dir 'llm\slots_4b.txt.tmp'), [byte[]](0x39))
  [void][IO.Directory]::CreateDirectory((Join-Path $dir 'llm\backup'))
  [IO.File]::WriteAllBytes((Join-Path $dir 'llm\backup\slots_4b_before.txt.tmp'), [byte[]](0x39))
  $run = Invoke-StepCopy $dir @('-Slots', '2')
  & $note "old .tmp files left: code 0, file $TwoLine, no .tmp after (file $($run.Bytes), .tmp $($run.Tmp), backup '$($run.Backup)')" (($run.Code -eq 0) -and ($run.Bytes -eq $TwoLine) -and ($run.Tmp -eq 0) -and ($run.Backup -like 'slots_4b_absent.txt=*') -and ($run.Backup -notlike '*;*'))
  # The log held by somebody without a share for writing: the change is done and the step ends with code 0.
  $dir = New-MiniProject $StepText $true
  $logPath = Join-Path $dir 'setup\logs\30_llm_slots.log'
  [IO.File]::WriteAllText($logPath, "held`r`n")
  $held = New-Object IO.FileStream($logPath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
  try {
    $run = Invoke-StepCopy $dir @('-Slots', '1')
  } finally {
    $held.Dispose()
  }
  & $note "the log held without a write share: code 0, file $OneLine, the log untouched (code $($run.Code), file $($run.Bytes), log end '$($run.End)')" (($run.Code -eq 0) -and ($run.Bytes -eq $OneLine) -and ($run.End -eq 'held'))
  return $found
}

try {
  if (-not [IO.File]::Exists($StepSrc)) { throw "Not found: $StepSrc" }
  $stepSource = [IO.File]::ReadAllText($StepSrc) -replace '\r?\n', "`r`n"

  "== The text of the step"
  Check 'ASCII only' (-not ([IO.File]::ReadAllBytes($StepSrc) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  Check 'no Read-Host' (-not $stepSource.Contains('Read-Host'))
  $tokens = $null
  $parseErrors = $null
  $tree = [Management.Automation.Language.Parser]::ParseInput($stepSource, [ref]$tokens, [ref]$parseErrors)
  Check "parses ($($parseErrors.Count) errors)" ($parseErrors.Count -eq 0)
  $catches = @($tree.FindAll({ param($node) $node -is [Management.Automation.Language.CatchClauseAst] }, $true) | Where-Object { $_.Body.Extent.Text.Contains('FAILED') })
  $notExit = @($catches | Where-Object {
      $last = @($_.Body.Statements) | Select-Object -Last 1
      -not ($last -and ($last.Extent.Text -match '^exit\s+1$'))
    })
  Check "every catch that writes FAILED ends with exit 1 ($($catches.Count) such catch blocks)" (($catches.Count -ge 1) -and ($notExit.Count -eq 0))
  $spellings = @{}
  foreach ($varNode in @($tree.FindAll({ param($node) $node -is [Management.Automation.Language.VariableExpressionAst] }, $true))) {
    $varName = $varNode.VariablePath.UserPath
    $lower = $varName.ToLowerInvariant()
    if (-not $spellings.ContainsKey($lower)) { $spellings[$lower] = New-Object 'System.Collections.Generic.HashSet[string]' }
    [void]$spellings[$lower].Add($varName)
  }
  $clashes = @($spellings.Keys | Where-Object { $spellings[$_].Count -gt 1 } | ForEach-Object { ($spellings[$_] | Sort-Object) -join '/' })
  Check "no name with two spellings$(if ($clashes) { ': ' + ($clashes -join ', ') })" ($clashes.Count -eq 0)

  "== Runs of the step"
  foreach ($result in (Invoke-Cases $stepSource)) { Check $result.Title $result.Ok }

  "== Mutants: each must fail at least one check"
  $mutants = @(
    @('no copy "as it was"', '[IO.File]::Move($BeforeTmp, $BeforeCopy)', '[IO.File]::Delete($BeforeTmp)'),
    @('written with a BOM', '$want = [Text.Encoding]::ASCII.GetBytes("$Slots`r`n")', '$want = [Text.Encoding]::UTF8.GetPreamble() + [Text.Encoding]::ASCII.GetBytes("$Slots`r`n")'),
    @('3 taken', '''\A[12]\z''', '''\A[123]\z'''),
    @('-Undo keeps the mark', 'if ([IO.File]::Exists($AbsentMark)) { [IO.File]::Delete($AbsentMark) }', ''),
    @('a log line that cannot be written stops the step', 'function Log($m) { Write-Host $m; Write-LogText (($m -replace "`r?`n", "`r`n") + "`r`n") $false 5 }', 'function Log($m) { Write-Host $m; [IO.File]::AppendAllText($LogFile, "$m`r`n") }')
  )
  foreach ($mutant in $mutants) {
    $count = ([regex]::Matches($stepSource, [regex]::Escape($mutant[1]))).Count
    if ($count -ne 1) {
      Check "mutant '$($mutant[0])': its place is in the step once (found $count)" $false
      continue
    }
    $spoiled = $stepSource.Replace($mutant[1], $mutant[2])
    $failedHere = @(Invoke-Cases $spoiled | Where-Object { -not $_.Ok })
    Check "mutant '$($mutant[0])' caught by $($failedHere.Count) checks" ($failedHere.Count -gt 0)
  }
} catch {
  Check "the harness ran to the end: $($_.Exception.Message)" $false
} finally {
  try { [IO.Directory]::Delete($TempRoot, $true) } catch { "  (could not remove $TempRoot - $($_.Exception.Message))" }
}

"time: $([math]::Round($Watch.Elapsed.TotalSeconds, 1)) s"
if ($script:Failed -eq 0) {
  "LLM SLOTS STEP TEST ALL OK ($($script:Checks))"
  exit 0
}
"LLM SLOTS STEP TEST FAILED ($($script:Failed) of $($script:Checks))"
exit 1
