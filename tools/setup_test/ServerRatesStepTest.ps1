# Harness of step 33 (setup\33_server_rates.ps1 - the rates of server\game\config\Rates.ini without questions, owner quiz 25.12): real
# runs of the step on copies in small temporary projects with a made-up Rates.ini, never on this project.
#  - Every run: powershell -NoProfile -ExecutionPolicy Bypass -NonInteractive -File <copy> with the input closed (as the launcher
#    runs it); its exit code, the end line and the text of setup\logs\33_server_rates.log and every file under server\ are checked
#    byte for byte against a text built by this harness.
#  - The two .bat files are run too, with the pairs in quotes and without.
#  - The log, Rates.ini and the backup of the craft lab held open by the harness: a log that cannot be written changes nothing, a
#    file that cannot be written - FAILED and every file as it was.
#  - The text of the step: ASCII only, no BOM, CRLF, no Read-Host, every catch that writes FAILED ends with exit 1, no two spellings of
#    one name, the 18 keys.
#  - A rule is proven by a "mutant": a copy of the step with that rule taken back - at least one check of its group must fail on it.
# -TempRoot: a new or empty folder (default - a fresh one under the TEMP folder); everything this run made there is removed.
# Result: the last line SERVER RATES STEP TEST ALL OK (N) (exit 0) or SERVER RATES STEP TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\ServerRatesStepTest.ps1 [-TempRoot <folder>]
param([string]$TempRoot = '')
$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$StepSrc = Join-Path $ProjectRoot 'setup\33_server_rates.ps1'
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
if (-not $TempRoot) { $TempRoot = Join-Path ([IO.Path]::GetTempPath()) ('server_rates_step_' + [Guid]::NewGuid().ToString('N').Substring(0, 8)) }
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
if ([IO.File]::Exists($TempRoot) -or ([IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0))) {
  "REFUSED: -TempRoot $TempRoot is a file or a folder that is not empty. Nothing was done."
  exit 1
}
if (($TempRoot + '\').StartsWith($ProjectRoot + '\', [StringComparison]::OrdinalIgnoreCase)) {
  "REFUSED: -TempRoot $TempRoot is inside this project. Nothing was done."
  exit 1
}
[void][IO.Directory]::CreateDirectory($TempRoot)
$script:CaseNo = 0
# One character - one byte, both ways.
$Latin = [Text.Encoding]::GetEncoding(28591)
$IniRel = 'server\game\config\Rates.ini'
$CopyRel = 'server\backup\rates\Rates_before_33.ini'
$LabRel = 'server\backup\craftlab\Rates.ini'
$LogRel = 'setup\logs\33_server_rates.log'
$Finished = 'SETUP 33 FINISHED - *'
$FailedEnd = 'SETUP 33 FAILED: *'

function Check {
  param([string]$Title, [bool]$Ok)
  $script:Checks++
  if ($Ok) { "  ok    $Title" } else { $script:Failed++; "  FAIL  $Title" }
}

# A made-up Rates.ini with the lines of the real one: comments that look like keys, keys that begin alike, odd blanks, bytes above 127.
$BaseIni = (@(
    '# ---------------------------------------------------------------------------',
    '# Rate Settings (' + [char]0xD0 + [char]0x9F + ')',
    '# RateXp = 1',
    '#RateXp = 1',
    'RateXp = 1',
    '# Skill points multiplier',
    'RateSp = 1',
    'RatePartyXp = 1',
    'RatePartySp = 1',
    'RateDropManor = 1',
    'RateKarmaLost = -1',
    'RateExtractable = 1.',
    '',
    'QuestItemDropAmountMultiplier = 1',
    'RateQuestRewardXP = 1',
    'RateQuestRewardSP=1',
    'RateQuestRewardAdena = 1',
    'UseQuestRewardMultipliers = False',
    'RateQuestReward = 1',
    'RateQuestRewardPotion = 1',
    '',
    'DeathDropAmountMultiplier = 1',
    'SpoilDropAmountMultiplier = 1',
    'HerbDropAmountMultiplier = 1',
    'RaidDropAmountMultiplier = 1',
    '  DeathDropChanceMultiplier   =   1',
    'SpoilDropChanceMultiplier = 1',
    'RaidDropChanceMultiplier = 1',
    '# Default: 57,1',
    '# DropAmountMultiplierByItemId = 57,1',
    'DropAmountMultiplierByItemId = 1057,3;57,1;6656,1;6657,1;557,2;8191,1',
    'DropChanceMultiplierByItemId = 57,1',
    'DropMaxOccurrencesNormal = 2',
    'DropMaxOccurrencesRaidboss = 7',
    'PetXpRate = 1',
    'SinEaterXpRate = 1',
    'BossDropList = 4356,1,2,100;'
  ) -join "`r`n")

# What the harness itself expects: these lines of the text replaced, each found exactly once.
function Edit-Ini {
  param([string]$Text, [string[]]$Pairs)
  for ($i = 0; $i -lt $Pairs.Count; $i += 2) {
    $places = [regex]::Matches($Text, '(?m)^' + [regex]::Escape($Pairs[$i]) + '(?=\r?\n|\z)')
    if ($places.Count -ne 1) { throw "the harness: the line '$($Pairs[$i])' stands $($places.Count) times" }
    $Text = $Text.Remove($places[0].Index, $places[0].Length).Insert($places[0].Index, $Pairs[$i + 1])
  }
  return $Text
}

# A small project: the step (this text), setup\logs\ and the named files (path -> text of bytes).
function New-MiniProject {
  param([string]$StepText, [hashtable]$Files)
  $script:CaseNo++
  $dir = Join-Path $TempRoot ('p' + $script:CaseNo)
  [void][IO.Directory]::CreateDirectory((Join-Path $dir 'setup\logs'))
  [IO.File]::WriteAllText((Join-Path $dir 'setup\33_server_rates.ps1'), $StepText, (New-Object Text.ASCIIEncoding))
  foreach ($rel in $Files.Keys) { Write-Rel $dir $rel $Files[$rel] }
  return $dir
}
function Write-Rel {
  param([string]$ProjDir, [string]$Rel, [string]$Text)
  $full = Join-Path $ProjDir $Rel
  [void][IO.Directory]::CreateDirectory((Split-Path $full))
  [IO.File]::WriteAllBytes($full, $Latin.GetBytes($Text))
}
function Read-Rel {
  param([string]$ProjDir, [string]$Rel)
  $full = Join-Path $ProjDir $Rel
  if (-not [IO.File]::Exists($full)) { return '(none)' }
  return $Latin.GetString([IO.File]::ReadAllBytes($full))
}

# One run of the step copy the way the launcher runs it (-StepArgs - the end of the command line as it is); what it left.
function Invoke-StepCopy {
  param([string]$ProjDir, [string]$StepArgs)
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $PsExe
  $info.Arguments = '-NoProfile -ExecutionPolicy Bypass -NonInteractive -File "' + (Join-Path $ProjDir 'setup\33_server_rates.ps1') + '" ' + $StepArgs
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
  $logText = Read-Rel $ProjDir $LogRel
  $serverDir = Join-Path $ProjDir 'server'
  $list = @()
  if ([IO.Directory]::Exists($serverDir)) {
    $list = @(Get-ChildItem -LiteralPath $serverDir -Recurse -Force -File | ForEach-Object { $_.FullName.Substring($ProjDir.Length + 1) } | Sort-Object)
  }
  return [pscustomobject]@{
    Code  = $proc.ExitCode
    End   = [string](@($logText -split "`r?`n" | Where-Object { $_.Trim() }) | Select-Object -Last 1)
    Log   = $logText
    Ini   = Read-Rel $ProjDir $IniRel
    Copy  = Read-Rel $ProjDir $CopyRel
    Lab   = Read-Rel $ProjDir $LabRel
    Files = ($list -join '; ')
  }
}

# The cases on one text of the step, one group or all (''); a list of (title, ok).
function Invoke-Cases {
  param([string]$StepText, [string]$Group)
  $found = New-Object 'System.Collections.Generic.List[object]'
  $note = { param($Title, $Ok) $found.Add([pscustomobject]@{ Title = $Title; Ok = [bool]$Ok }) }
  $want = { param($Name) (-not $Group) -or ($Group -eq $Name) }

  if (& $want 'none') {
    foreach ($argLine in @('-Set RateXp=10', '-Undo')) {
      $dir = New-MiniProject $StepText @{}
      $run = Invoke-StepCopy $dir $argLine
      & $note "no server, ${argLine}: code 1, FAILED 'not installed' with the wizard named, nothing made (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "$($FailedEnd)Not found:*not installed*00_wizard.bat*") -and (-not [IO.Directory]::Exists((Join-Path $dir 'server'))))
    }
  }

  if (& $want 'args') {
    $dir = New-MiniProject $StepText @{ $IniRel = $BaseIni }
    foreach ($bad in @(
        @('', 'Give -Set'), @('-Set RateXp=10 -Undo', 'not both'), @('-Set "" -Undo', 'not both'), @('-Set ""', 'is not <key>=<value>'),
        @('-Set RateXp=10; RateSp=10', 'Not understood'), @('-Set RateXp=10;', 'is not <key>=<value>'), @('-Set RateXp', 'is not <key>=<value>'), @('-Set =5', 'is not <key>=<value>'),
        @('-Set RateXp=', 'RateXp = '''''), @('-Set RateXp=1,5', 'RateXp = ''1,5'''), @('-Set "RateXp= 5"', 'RateXp = '' 5'''), @('-Set "RateXp=5 "', 'RateXp = ''5 '''),
        @('-Set "RateXp =5"', 'Unknown rate'), @('-Set RateXp=-5', 'RateXp = ''-5'''), @('-Set RateXp=+5', 'RateXp = ''+5'''), @('-Set RateXp=1e3', 'RateXp = ''1e3'''),
        @('-Set RateXp=5.', 'RateXp = ''5.'''), @('-Set RateXp=.5', 'RateXp = ''.5'''), @('-Set RateXp=1.123456789', 'a number like'), @('-Set RateXp=123456', 'a number like'),
        @('-Set RateXp==5', 'RateXp = ''=5'''), @('-Set RateSp=10000.1', 'at most 10000'), @('-Set RateXp=0', 'more than 0'), @('-Set RateSp=0.000', 'more than 0'),
        @('-Set RateXp=5;RateXp=5', 'given twice'), @('-Set ratexp=5', 'Unknown rate'), @('-Set RateKarmaLost=5', 'Unknown rate'),
        @('-Set DropAmountMultiplierByItemId=5', 'Unknown rate'), @('-Set QuestItemDropAmountMultiplier=5', 'breaks the quests'),
        @('-Set DropMaxOccurrencesNormal=2.5', 'whole number'), @('-Set DropMaxOccurrencesNormal=0', 'more than 0'), @('-Set RateDropManor=1.0', 'whole number'),
        @('-Set RateDropManor=0', 'more than 0'), @('-Set ADENA=0', 'more than 0'), @('-Set RatePartyXp=0.00000000', 'more than 0'),
        @('-Set RateXp=10;RateSp=abc', 'RateSp = ''abc''')
      )) {
      $run = Invoke-StepCopy $dir $bad[0]
      & $note "'$($bad[0])': code 1, FAILED '$($bad[1])', no file touched (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like $FailedEnd) -and $run.End.Contains($bad[1]) -and ($run.Ini -ceq $BaseIni) -and ($run.Files -eq $IniRel))
    }
  }

  if (& $want 'set') {
    # The launcher: the value of -Set without quotes, one argument of the process.
    $dir = New-MiniProject $StepText @{ $IniRel = $BaseIni }
    $run = Invoke-StepCopy $dir '-Set RateXp=10;RateSp=10'
    $two = Edit-Ini $BaseIni @('RateXp = 1', 'RateXp = 10', 'RateSp = 1', 'RateSp = 10')
    & $note "-Set RateXp=10;RateSp=10 without quotes: code 0, FINISHED, only these two values changed, comments and other bytes as they were (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like $Finished) -and ($run.Ini -ceq $two))
    & $note 'the whole file from before is kept, no other file and no .tmp left' (($run.Copy -ceq $BaseIni) -and ($run.Files -eq "$CopyRel; $IniRel"))
    & $note 'the log: a line for each change and the next start of the server' ($run.Log.Contains("`r`n  RateXp: 1 -> 10`r`n") -and $run.Log.Contains("`r`n  RateSp: 1 -> 10`r`n") -and $run.Log.Contains('next start') -and ($run.End -like '*next start of the server*'))
    $run = Invoke-StepCopy $dir '-Set "RateXp=10;RateSp=10"'
    & $note "the same again, in quotes: FINISHED 'nothing changed', the file and the copy as they were (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like "$($Finished)") -and $run.End.Contains('nothing changed') -and ($run.Ini -ceq $two) -and ($run.Copy -ceq $BaseIni))
    $run = Invoke-StepCopy $dir '-Set RateXp=7'
    & $note 'another value: written, the first copy kept, the log starts anew' (($run.Code -eq 0) -and ($run.Ini -ceq (Edit-Ini $two @('RateXp = 10', 'RateXp = 7'))) -and ($run.Copy -ceq $BaseIni) -and (-not $run.Log.Contains('RateSp')))

    # All 18 at once.
    $dir = New-MiniProject $StepText @{ $IniRel = $BaseIni }
    $run = Invoke-StepCopy $dir '-Set RateXp=10;RateSp=9.5;RatePartyXp=1.6667;RatePartySp=0.4;PetXpRate=0.5;ADENA=12;DeathDropChanceMultiplier=3.3333;DeathDropAmountMultiplier=3;SpoilDropChanceMultiplier=1.25;SpoilDropAmountMultiplier=10;DropMaxOccurrencesNormal=5;RateQuestRewardXP=2;RateQuestRewardSP=3;RateQuestRewardAdena=4;RateQuestReward=5;RaidDropChanceMultiplier=6;RaidDropAmountMultiplier=10000;RateDropManor=4'
    $all = Edit-Ini $BaseIni @('RateXp = 1', 'RateXp = 10', 'RateSp = 1', 'RateSp = 9.5', 'RatePartyXp = 1', 'RatePartyXp = 1.6667', 'RatePartySp = 1', 'RatePartySp = 0.4',
      'PetXpRate = 1', 'PetXpRate = 0.5', 'DropAmountMultiplierByItemId = 1057,3;57,1;6656,1;6657,1;557,2;8191,1', 'DropAmountMultiplierByItemId = 1057,3;57,12;6656,1;6657,1;557,2;8191,1',
      '  DeathDropChanceMultiplier   =   1', '  DeathDropChanceMultiplier   =   3.3333', 'DeathDropAmountMultiplier = 1', 'DeathDropAmountMultiplier = 3',
      'SpoilDropChanceMultiplier = 1', 'SpoilDropChanceMultiplier = 1.25', 'SpoilDropAmountMultiplier = 1', 'SpoilDropAmountMultiplier = 10', 'DropMaxOccurrencesNormal = 2', 'DropMaxOccurrencesNormal = 5',
      'RateQuestRewardXP = 1', 'RateQuestRewardXP = 2', 'RateQuestRewardSP=1', 'RateQuestRewardSP=3', 'RateQuestRewardAdena = 1', 'RateQuestRewardAdena = 4', 'RateQuestReward = 1', 'RateQuestReward = 5',
      'RaidDropChanceMultiplier = 1', 'RaidDropChanceMultiplier = 6', 'RaidDropAmountMultiplier = 1', 'RaidDropAmountMultiplier = 10000', 'RateDropManor = 1', 'RateDropManor = 4')
    & $note "all 18 keys: code 0, exactly the 18 values changed, 18 lines '->' (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.Ini -ceq $all) -and ([regex]::Matches($run.Log, ' -> ').Count -eq 18) -and $run.Log.Contains('  ADENA: 1 -> 12'))
    $run = Invoke-StepCopy $dir '-Undo'
    & $note "then -Undo: every byte as it was, the copy removed (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like $Finished) -and ($run.Ini -ceq $BaseIni) -and ($run.Files -eq $IniRel) -and $run.Log.Contains('  ADENA: 12 -> 1'))

    $dir = New-MiniProject $StepText @{ $IniRel = $BaseIni }
    $run = Invoke-StepCopy $dir '-Set RateXp=1;ADENA=1'
    & $note "the values are there already: FINISHED 'nothing changed', no copy made (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like $Finished) -and $run.End.Contains('nothing changed') -and ($run.Ini -ceq $BaseIni) -and ($run.Files -eq $IniRel))
  }

  if (& $want 'bytes') {
    # LF line ends, a BOM, a line end at the end of the file, a key as the last line without one.
    foreach ($kind in @('LF', 'BOM', 'mixed')) {
      $text = $BaseIni
      if ($kind -eq 'LF') { $text = $BaseIni.Replace("`r`n", "`n") + "`n" }
      if ($kind -eq 'BOM') { $text = [string][char]0xEF + [char]0xBB + [char]0xBF + $BaseIni + "`r`n`r`n" }
      if ($kind -eq 'mixed') { $text = $BaseIni.Replace("`r`nRateSp", "`nRateSp").Replace("`r`nBossDropList = 4356,1,2,100;", '').Replace("`r`nSinEaterXpRate = 1", '') }
      $dir = New-MiniProject $StepText @{ $IniRel = $text }
      $run = Invoke-StepCopy $dir '-Set RateXp=10;RateSp=2.5;ADENA=3;PetXpRate=2'
      $expected = Edit-Ini $text @('RateXp = 1', 'RateXp = 10', 'RateSp = 1', 'RateSp = 2.5', 'PetXpRate = 1', 'PetXpRate = 2',
        'DropAmountMultiplierByItemId = 1057,3;57,1;6656,1;6657,1;557,2;8191,1', 'DropAmountMultiplierByItemId = 1057,3;57,3;6656,1;6657,1;557,2;8191,1')
      & $note "a file with ${kind}: every other byte as it was, the copy is the whole file (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.Ini -ceq $expected) -and ($run.Copy -ceq $text))
    }
    # A key and the list twice: every line changed; blanks after the number go; an empty value does not swallow the next line.
    $text = Edit-Ini $BaseIni @('RatePartyXp = 1', "RatePartyXp = 1`r`nRateXp = 4", 'DropMaxOccurrencesNormal = 2', 'DropMaxOccurrencesNormal = 2  ', 'RatePartySp = 1', 'RatePartySp =',
      'PetXpRate = 1', "PetXpRate = 1`r`nDropAmountMultiplierByItemId = 57,8;57,9")
    $dir = New-MiniProject $StepText @{ $IniRel = $text }
    $run = Invoke-StepCopy $dir '-Set RateXp=10;DropMaxOccurrencesNormal=2;RatePartySp=3;ADENA=6'
    $expected = (Edit-Ini $text @('RateXp = 1', 'RateXp = 10', 'RateXp = 4', 'RateXp = 10', 'DropMaxOccurrencesNormal = 2  ', 'DropMaxOccurrencesNormal = 2', 'RatePartySp =', 'RatePartySp =3',
        'DropAmountMultiplierByItemId = 1057,3;57,1;6656,1;6657,1;557,2;8191,1', 'DropAmountMultiplierByItemId = 1057,3;57,6;6656,1;6657,1;557,2;8191,1', 'DropAmountMultiplierByItemId = 57,8;57,9', 'DropAmountMultiplierByItemId = 57,6;57,6'))
    & $note "a key in two lines: both changed, 'was' is the last one; an empty value; blanks after a number (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.Ini -ceq $expected) -and $run.Log.Contains('  RateXp: 4 -> 10') -and $run.Log.Contains('  ADENA: 9 -> 6'))
  }

  if (& $want 'missing') {
    $text = Edit-Ini $BaseIni @('RateSp = 1', '# RateSp = 1')
    $dir = New-MiniProject $StepText @{ $IniRel = $text }
    $run = Invoke-StepCopy $dir '-Set RateXp=10;RateSp=10'
    & $note "RateSp only in a comment: FAILED with its name, nothing written, no copy (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "$($FailedEnd)Not in *RateSp*") -and ($run.Ini -ceq $text) -and ($run.Files -eq $IniRel))
    foreach ($listLine in @('DropAmountMultiplierByItemId = 1057,3;557,2', 'DropAmountMultiplierByItemId = 6657,1; 57,1', "DropAmountMultiplierByItemId = 57,1`r`nDropAmountMultiplierByItemId = 6657,1", '# no list')) {
      $text = Edit-Ini $BaseIni @('DropAmountMultiplierByItemId = 1057,3;57,1;6656,1;6657,1;557,2;8191,1', $listLine)
      $dir = New-MiniProject $StepText @{ $IniRel = $text }
      $run = Invoke-StepCopy $dir '-Set RateXp=10;ADENA=10'
      & $note "ADENA with '$($listLine -replace "`r`n", ' | ')' (the server reads no 57 there): FAILED with ADENA, nothing written (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "$($FailedEnd)Not in *ADENA*") -and ($run.Ini -ceq $text) -and ($run.Files -eq $IniRel))
    }
  }

  if (& $want 'undo') {
    $dir = New-MiniProject $StepText @{ $IniRel = $BaseIni }
    $run = Invoke-StepCopy $dir '-Undo'
    & $note "-Undo without a copy: FAILED 'Nothing to undo' (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "$($FailedEnd)Nothing to undo*") -and ($run.Ini -ceq $BaseIni))
    # Between the change and the undo somebody changed another key, a comment and another record of the list, and lost PetXpRate.
    $run = Invoke-StepCopy $dir '-Set RateXp=10;ADENA=20;PetXpRate=3'
    $later = Edit-Ini $run.Ini @('RateKarmaLost = -1', 'RateKarmaLost = 0.5', '# Skill points multiplier', '# my own note', 'PetXpRate = 3', '# PetXpRate = 3', 'RateSp = 1', 'RateSp = 8',
      'DropAmountMultiplierByItemId = 1057,3;57,20;6656,1;6657,1;557,2;8191,1', 'DropAmountMultiplierByItemId = 1057,3;57,20;6656,1;6657,4')
    Write-Rel $dir $IniRel $later
    $run = Invoke-StepCopy $dir '-Undo'
    $expected = Edit-Ini $later @('RateXp = 10', 'RateXp = 1', 'RateSp = 8', 'RateSp = 1', 'DropAmountMultiplierByItemId = 1057,3;57,20;6656,1;6657,4', 'DropAmountMultiplierByItemId = 1057,3;57,1;6656,1;6657,4')
    & $note "-Undo after a later change by hand: the 18 values back, the other lines as they are now, the lost key skipped with a line (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like $Finished) -and ($run.Ini -ceq $expected) -and $run.Log.Contains('  PetXpRate: not in Rates.ini - skipped') -and ($run.Files -eq $IniRel))
    $run = Invoke-StepCopy $dir '-Undo'
    & $note "a second -Undo: FAILED 'Nothing to undo' (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "$($FailedEnd)Nothing to undo*") -and ($run.Ini -ceq $expected))
    # A key the copy does not have; a copy with nothing in it.
    $dir = New-MiniProject $StepText @{ $IniRel = (Edit-Ini $BaseIni @('RateXp = 1', 'RateXp = 10', 'RateSp = 1', 'RateSp = 10')); $CopyRel = (Edit-Ini $BaseIni @('RateSp = 1', '')) }
    $run = Invoke-StepCopy $dir '-Undo'
    & $note 'a key that is not in the copy: skipped with a line, the others come back' (($run.Code -eq 0) -and ($run.Ini -ceq (Edit-Ini $BaseIni @('RateSp = 1', 'RateSp = 10'))) -and $run.Log.Contains('  RateSp: not in the copy from before step 33 - skipped'))
    $dir = New-MiniProject $StepText @{ $IniRel = $BaseIni; $CopyRel = "nothing here`r`n" }
    $run = Invoke-StepCopy $dir '-Undo'
    & $note "a copy without a single rate: FAILED, the file and the copy stay (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like $FailedEnd) -and ($run.Ini -ceq $BaseIni) -and ($run.Copy -ceq "nothing here`r`n"))
  }

  if (& $want 'lab') {
    # The backup of the craft lab: its own DropMaxOccurrencesNormal, its own other lines.
    $labText = Edit-Ini $BaseIni @('RateKarmaLost = -1', 'RateKarmaLost = -7', 'PetXpRate = 1', '# no PetXpRate')
    $mainText = Edit-Ini $BaseIni @('DropMaxOccurrencesNormal = 2', 'DropMaxOccurrencesNormal = 5')
    $dir = New-MiniProject $StepText @{ $IniRel = $mainText; $LabRel = $labText }
    $run = Invoke-StepCopy $dir '-Set RateXp=10;ADENA=20;DropMaxOccurrencesNormal=7;PetXpRate=2'
    $labNew = Edit-Ini $labText @('RateXp = 1', 'RateXp = 10', 'DropAmountMultiplierByItemId = 1057,3;57,1;6656,1;6657,1;557,2;8191,1', 'DropAmountMultiplierByItemId = 1057,3;57,20;6656,1;6657,1;557,2;8191,1')
    & $note "the backup of the craft lab: the same values but DropMaxOccurrencesNormal, a line in the log (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.Lab -ceq $labNew) -and $run.Ini.Contains("`r`nDropMaxOccurrencesNormal = 7`r`n") -and $run.Log.Contains('backup of the craft lab') -and ($run.Files -eq "$LabRel; $CopyRel; $IniRel"))
    $run = Invoke-StepCopy $dir '-Undo'
    & $note 'then -Undo: both files as they were' (($run.Code -eq 0) -and ($run.Ini -ceq $mainText) -and ($run.Lab -ceq $labText) -and ($run.Files -eq "$LabRel; $IniRel"))
    # Held for reading only: the step reads it, but cannot write it.
    $held = New-Object IO.FileStream((Join-Path $dir $LabRel), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
    try { $run = Invoke-StepCopy $dir '-Set RateXp=10' } finally { $held.Dispose() }
    & $note "the backup of the lab cannot be written: FAILED, Rates.ini put back byte for byte, no copy and no .tmp left (code $($run.Code), end '$($run.End)', files $($run.Files))" (($run.Code -eq 1) -and ($run.End -like "$($FailedEnd)*craft lab*put back*") -and ($run.Ini -ceq $mainText) -and ($run.Lab -ceq $labText) -and ($run.Files -eq "$LabRel; $IniRel"))
    [void](Invoke-StepCopy $dir '-Set RateXp=10')
    $before = Read-Rel $dir $IniRel
    $held = New-Object IO.FileStream((Join-Path $dir $LabRel), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
    try { $run = Invoke-StepCopy $dir '-Undo' } finally { $held.Dispose() }
    & $note "-Undo with the same: FAILED, Rates.ini as before the undo, the copy kept (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like $FailedEnd) -and ($run.Ini -ceq $before) -and ($run.Copy -ceq $mainText))
    # Rates.ini has the value already, the backup of the lab does not.
    $dir = New-MiniProject $StepText @{ $IniRel = (Edit-Ini $BaseIni @('RateXp = 1', 'RateXp = 10')); $LabRel = $BaseIni }
    $run = Invoke-StepCopy $dir '-Set RateXp=10'
    & $note "only the backup of the lab has another value: it is brought in line, no copy of Rates.ini (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like $Finished) -and ($run.Lab -ceq (Edit-Ini $BaseIni @('RateXp = 1', 'RateXp = 10'))) -and ($run.Files -eq "$LabRel; $IniRel"))
  }

  if (& $want 'busy') {
    foreach ($share in @([IO.FileShare]::Read, [IO.FileShare]::None)) {
      $dir = New-MiniProject $StepText @{ $IniRel = $BaseIni }
      $held = New-Object IO.FileStream((Join-Path $dir $IniRel), [IO.FileMode]::Open, [IO.FileAccess]::Read, $share)
      try {
        $run = Invoke-StepCopy $dir '-Set RateXp=10' 2>$null
      } catch {
        # The harness itself cannot read a file held without any share: the state is read after the release.
        $run = $null
      } finally { $held.Dispose() }
      $left = Read-Rel $dir $IniRel
      $endLine = [string](@((Read-Rel $dir $LogRel) -split "`r?`n" | Where-Object { $_.Trim() }) | Select-Object -Last 1)
      $made = @(Get-ChildItem -LiteralPath (Join-Path $dir 'server') -Recurse -Force -File).Count
      & $note "Rates.ini held (share $share): FAILED, the file whole, no copy, no .tmp (end '$endLine', files $made)" (($endLine -like $FailedEnd) -and ($left -ceq $BaseIni) -and ($made -eq 1) -and (($null -eq $run) -or ($run.Code -eq 1)))
    }
  }

  if (& $want 'log') {
    $dir = New-MiniProject $StepText @{ $IniRel = $BaseIni }
    Write-Rel $dir $LogRel "held`r`n"
    $held = New-Object IO.FileStream((Join-Path $dir $LogRel), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
    try { $run = Invoke-StepCopy $dir '-Set RateXp=10' } finally { $held.Dispose() }
    & $note "the log held without a write share: code 0, the value written, the log untouched (code $($run.Code), log end '$($run.End)')" (($run.Code -eq 0) -and ($run.Ini -ceq (Edit-Ini $BaseIni @('RateXp = 1', 'RateXp = 10'))) -and ($run.End -eq 'held'))
  }

  if (& $want 'bat') {
    # The .bat files as they are typed: cmd takes ";" and "=" for separators, the pairs must reach the step whole with quotes and without.
    foreach ($pairsArg in @('"RateXp=10;ADENA=2.5"', 'RateXp=10;ADENA=2.5')) {
      $dir = New-MiniProject $StepText @{ $IniRel = $BaseIni }
      foreach ($batName in @('33_server_rates.bat', '33_server_rates_undo.bat')) { [IO.File]::Copy((Join-Path $ProjectRoot "setup\$batName"), (Join-Path $dir "setup\$batName")) }
      [IO.File]::WriteAllText((Join-Path $dir 'do.cmd'), "@call `"%~dp0setup\33_server_rates.bat`" -Set $pairsArg <nul`r`n", (New-Object Text.ASCIIEncoding))
      [IO.File]::WriteAllText((Join-Path $dir 'undo.cmd'), "@call `"%~dp0setup\33_server_rates_undo.bat`" <nul`r`n", (New-Object Text.ASCIIEncoding))
      $screen = (& (Join-Path $dir 'do.cmd')) -join "`n"
      $changed = Read-Rel $dir $IniRel
      $undoScreen = (& (Join-Path $dir 'undo.cmd')) -join "`n"
      $expected = Edit-Ini $BaseIni @('RateXp = 1', 'RateXp = 10', 'DropAmountMultiplierByItemId = 1057,3;57,1;6656,1;6657,1;557,2;8191,1', 'DropAmountMultiplierByItemId = 1057,3;57,2.5;6656,1;6657,1;557,2;8191,1')
      & $note "33_server_rates.bat -Set ${pairsArg}: both pairs written, FINISHED on the screen; 33_server_rates_undo.bat puts them back" (($changed -ceq $expected) -and $screen.Contains('==== FINISHED') -and $undoScreen.Contains('==== FINISHED') -and ((Read-Rel $dir $IniRel) -ceq $BaseIni))
    }
  }
  return $found
}

try {
  if (-not [IO.File]::Exists($StepSrc)) { throw "Not found: $StepSrc" }
  $stepSource = [IO.File]::ReadAllText($StepSrc) -replace '\r?\n', "`r`n"

  "== The text of the step"
  Check 'ASCII only, no BOM' (-not ([IO.File]::ReadAllBytes($StepSrc) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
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
    $varName = $varNode.VariablePath.UserPath -replace '^script:', ''
    $lower = $varName.ToLowerInvariant()
    if (-not $spellings.ContainsKey($lower)) { $spellings[$lower] = New-Object 'System.Collections.Generic.HashSet[string]' }
    [void]$spellings[$lower].Add($varName)
  }
  $clashes = @($spellings.Keys | Where-Object { $spellings[$_].Count -gt 1 } | ForEach-Object { ($spellings[$_] | Sort-Object) -join '/' })
  Check "no name with two spellings$(if ($clashes) { ': ' + ($clashes -join ', ') })" ($clashes.Count -eq 0)

  "== Runs of the step"
  foreach ($result in (Invoke-Cases $stepSource '')) { Check $result.Title $result.Ok }

  "== Mutants: each must fail at least one check of its group"
  $mutants = @(
    @('no copy "as it was"', 'set', '[IO.File]::Move($BeforeTmp, $BeforeCopy)', '[IO.File]::Delete($BeforeTmp)'),
    @('every run takes a new copy', 'set', 'if ((-not $Undo) -and (-not [IO.File]::Exists($BeforeCopy))) {', 'if (-not $Undo) { [IO.File]::Delete($BeforeCopy)'),
    @('a comment taken for the key', 'set', "'(?m)^[ \t]*'", "'(?m)^[ \t#]*'"),
    @('1057 taken for 57', 'set', '(?:\A|(?<=;))57,', '57,'),
    @('read and written as UTF-8', 'bytes', '$Latin      = [Text.Encoding]::GetEncoding(28591)', '$Latin      = New-Object Text.UTF8Encoding($true)'),
    @('blanks after the key may cross the line end', 'bytes', "'[ \t]*=[ \t]*([^\r\n]*)'", "'\s*=\s*([^\r\n]*)'"),
    @('only the last of two lines changed', 'bytes', 'for ($spotNo = $spots.Count - 1; $spotNo -ge 0; $spotNo--)', 'for ($spotNo = $spots.Count - 1; $spotNo -ge $spots.Count - 1; $spotNo--)'),
    @('a missing key is passed over', 'missing', 'if (-not $Undo) { throw "Not in', 'if ($false) { throw "Not in'),
    @('the last line of the list without 57 does not matter', 'missing', "if ((`$rateKey -ceq 'ADENA') -and (-not `$lastHasIt)) { return }", ''),
    @('-Undo puts the whole copy back', 'undo', '$iniWas = $iniBytes', '$iniWas = $iniBytes; if ($Undo) { $iniPlan.Text = $beforeText }'),
    @('-Undo keeps the copy', 'undo', 'try { [IO.File]::Delete($BeforeCopy) } catch { Log', 'try { } catch { Log'),
    @('DropMaxOccurrencesNormal goes to the lab too', 'lab', "if (`$givenKey -cne 'DropMaxOccurrencesNormal') {", 'if ($true) {'),
    @('Rates.ini is not put back when the lab fails', 'lab', 'if ($null -ne $iniWas) { $reason += Restore-FileBytes $Ini $iniWas }', ''),
    @('a comma taken', 'args', '(\.[0-9]{1,8})?\z', '([.,][0-9]{1,8})?\z'),
    @('a second argument dropped without a word', 'args', 'if ($ExtraArgs.Count -gt 0) {', 'if ($false) {'),
    @('a log line that cannot be written stops the step', 'log', 'function Log($m) { Write-Host $m; Write-LogText (($m -replace "`r?`n", "`r`n") + "`r`n") $false 5 }', 'function Log($m) { Write-Host $m; [IO.File]::AppendAllText($LogFile, "$m`r`n") }')
  )
  foreach ($mutant in $mutants) {
    $count = ([regex]::Matches($stepSource, [regex]::Escape($mutant[2]))).Count
    if ($count -ne 1) {
      Check "mutant '$($mutant[0])': its place is in the step once (found $count)" $false
      continue
    }
    $spoiled = $stepSource.Replace($mutant[2], $mutant[3])
    $failedHere = @(Invoke-Cases $spoiled $mutant[1] | Where-Object { -not $_.Ok })
    Check "mutant '$($mutant[0])' caught by $($failedHere.Count) checks of '$($mutant[1])'" ($failedHere.Count -gt 0)
  }
} catch {
  Check "the harness ran to the end: $($_.Exception.Message)" $false
} finally {
  try { [IO.Directory]::Delete($TempRoot, $true) } catch { "  (could not remove $TempRoot - $($_.Exception.Message))" }
}

"time: $([math]::Round($Watch.Elapsed.TotalSeconds, 1)) s"
if ($script:Failed -eq 0) {
  "SERVER RATES STEP TEST ALL OK ($($script:Checks))"
  exit 0
}
"SERVER RATES STEP TEST FAILED ($($script:Failed) of $($script:Checks))"
exit 1
