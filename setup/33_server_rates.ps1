# Step 33: the rates of the server without questions - server\game\config\Rates.ini (owner quiz 25.12). The launcher runs it hidden,
# with the input closed; by hand the same is done with a question for each rate by setup\16_rates.bat.
#  - -Set "<key>=<value>;<key>=<value>", or -Undo (the values from before the first change of this step). No questions.
#  - 18 keys, exactly as they are spelled in $RateKeys. ADENA is not a key of the ini: it is N of the record 57,N in the list
#    DropAmountMultiplierByItemId, the other records of the list stay. QuestItemDropAmountMultiplier is not taken on purpose: the core
#    multiplies by it also what an NPC hands over, so more than 1 breaks the quests with an exact count (ADR-0056).
#  - The values are written as they are given. RatePartyXp / RatePartySp / PetXpRate are multipliers ON TOP of RateXp / RateSp in the
#    core: whoever shows a total rate (step 16, the launcher) divides it by the main rate before the call. No rate is a zero (owner 25.12).
#  - All or nothing: every pair is checked, and that the file has every key, before anything is written. Then one write through a .tmp
#    file and a read back. Every other byte stays (line ends, a BOM, comments). A key that stands in the file twice is changed in all
#    its lines (the server takes the last one); what follows the number on its line goes, blanks too (the core's getInt fails on them).
#  - Before the first change the whole file is kept as server\backup\rates\Rates_before_33.ini; later runs keep that first copy, -Undo
#    takes the 18 values from it (only them - a later change of another key stays) and removes it.
#  - The backup of the craft lab (server\backup\craftlab\Rates.ini, setup\14) gets the same values, so that the undo of step 14 does not
#    bring the old ones back - all but DropMaxOccurrencesNormal, which step 14 changes itself (as step 16 does). It cannot be written -
#    Rates.ini is put back as it was and the step fails.
#  - A running server is not disturbed: it reads the file only when it starts.
#  - A log line that cannot be written is skipped: the log never turns a done change into FAILED (tools\setup_test\ServerRatesStepTest.ps1).
param([string]$Set = '', [switch]$Undo)
$ErrorActionPreference = 'Stop'
$SetGiven   = $PSBoundParameters.ContainsKey('Set')
$ExtraArgs  = @($args)
$Root       = Split-Path -Parent $PSScriptRoot
$Ini        = Join-Path $Root 'server\game\config\Rates.ini'
$LabCopy    = Join-Path $Root 'server\backup\craftlab\Rates.ini'
$BackupDir  = Join-Path $Root 'server\backup\rates'
$BeforeCopy = Join-Path $BackupDir 'Rates_before_33.ini'
$BeforeTmp  = Join-Path $BackupDir 'Rates_before_33.ini.tmp'
$LogFile    = Join-Path $PSScriptRoot 'logs\33_server_rates.log'
$NoBom      = New-Object Text.UTF8Encoding($false)
# Every byte is one character and comes back as the same byte.
$Latin      = [Text.Encoding]::GetEncoding(28591)
$RateKeys   = @('RateXp', 'RateSp', 'RatePartyXp', 'RatePartySp', 'PetXpRate', 'ADENA',
  'DeathDropChanceMultiplier', 'DeathDropAmountMultiplier', 'SpoilDropChanceMultiplier', 'SpoilDropAmountMultiplier',
  'DropMaxOccurrencesNormal', 'RateQuestRewardXP', 'RateQuestRewardSP', 'RateQuestRewardAdena', 'RateQuestReward',
  'RaidDropChanceMultiplier', 'RaidDropAmountMultiplier', 'RateDropManor')
# Read by the core with getInt (RatesConfig.java): "2.5" would silently become the default value.
$WholeKeys  = @('DropMaxOccurrencesNormal', 'RateDropManor')
$MaxRate    = 10000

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
Write-LogText "33_server_rates $(Get-Date)`r`n" $true 5

# The pairs of -Set as an ordered table key -> value; throws on the first wrong one.
function Read-RatePairs([string]$pairsText) {
  $pairs = [ordered]@{}
  foreach ($pair in $pairsText.Split(';')) {
    $equalsAt = $pair.IndexOf('=')
    if ($equalsAt -lt 1) { throw "'$pair' is not <key>=<value>. Nothing was changed." }
    $name = $pair.Substring(0, $equalsAt)
    $number = $pair.Substring($equalsAt + 1)
    if ($name -ceq 'QuestItemDropAmountMultiplier') { throw "QuestItemDropAmountMultiplier is not taken: more than 1 breaks the quests with an exact count. Nothing was changed." }
    if ($RateKeys -cnotcontains $name) { throw "Unknown rate '$name'. Known: $($RateKeys -join ', '). Nothing was changed." }
    if ($pairs.Contains($name)) { throw "$name is given twice. Nothing was changed." }
    if ($number -cnotmatch '\A[0-9]{1,5}(\.[0-9]{1,8})?\z') { throw "$name = '$number' is not taken: a number like 10 or 1.5 (a point, no blanks, no sign). Nothing was changed." }
    if (($WholeKeys -ccontains $name) -and $number.Contains('.')) { throw "$name = $number is not taken: the server reads only a whole number here. Nothing was changed." }
    $amount = [decimal]::Parse($number, [Globalization.NumberStyles]::AllowDecimalPoint, [Globalization.CultureInfo]::InvariantCulture)
    if ($amount -gt $MaxRate) { throw "$name = $number is not taken: at most $MaxRate. Nothing was changed." }
    if ($amount -le 0) { throw "$name = $number is not taken: it must be more than 0. Nothing was changed." }
    $pairs[$name] = $number
  }
  return $pairs
}

# Where the values of a rate stand in the text: Start, Length, Value - one for each line of the key, the last one is what the server
# reads. Nothing - the file does not have it. ADENA: only the record whose id is exactly 57; the last line of the list must have it.
function Get-RateSpots([string]$iniText, [string]$rateKey) {
  $iniKey = $rateKey
  if ($rateKey -ceq 'ADENA') { $iniKey = 'DropAmountMultiplierByItemId' }
  $spots = @()
  foreach ($row in [regex]::Matches($iniText, '(?m)^[ \t]*' + [regex]::Escape($iniKey) + '[ \t]*=[ \t]*([^\r\n]*)')) {
    $cell = $row.Groups[1]
    if ($rateKey -cne 'ADENA') {
      $spots += [pscustomobject]@{ Start = $cell.Index; Length = $cell.Length; Value = $cell.Value }
      continue
    }
    $records = @([regex]::Matches($cell.Value, '(?:\A|(?<=;))57,([^;]*)'))
    if ($records.Count -eq 0) { $lastHasIt = $false } else { $lastHasIt = $true }
    foreach ($record in $records) {
      $count = $record.Groups[1]
      $spots += [pscustomobject]@{ Start = $cell.Index + $count.Index; Length = $count.Length; Value = $count.Value }
    }
  }
  if (($rateKey -ceq 'ADENA') -and (-not $lastHasIt)) { return }
  return $spots
}

# The text with these values in it: Text, Missing (keys the text does not have), Rows ("  key: was -> now" of the changed ones).
function Get-ChangedText([string]$iniText, $wantedValues) {
  $newText = $iniText
  $missing = @()
  $rows = @()
  foreach ($rateKey in @($wantedValues.Keys)) {
    $spots = @(Get-RateSpots $newText $rateKey)
    if ($spots.Count -eq 0) { $missing += $rateKey; continue }
    $newValue = [string]$wantedValues[$rateKey]
    if (@($spots | Where-Object { $_.Value -cne $newValue }).Count -eq 0) { continue }
    $rows += "  ${rateKey}: $($spots[-1].Value) -> $newValue"
    for ($spotNo = $spots.Count - 1; $spotNo -ge 0; $spotNo--) {
      $newText = $newText.Remove($spots[$spotNo].Start, $spots[$spotNo].Length).Insert($spots[$spotNo].Start, $newValue)
    }
  }
  return [pscustomobject]@{ Text = $newText; Missing = $missing; Rows = $rows }
}

function Test-SameBytes([byte[]]$left, [byte[]]$right) {
  return ([Convert]::ToBase64String($left) -ceq [Convert]::ToBase64String($right))
}

# Puts these bytes into an existing file through its .tmp file and reads them back.
function Set-FileBytes([string]$path, [byte[]]$content) {
  $tmpPath = "$path.tmp"
  try {
    [IO.File]::WriteAllBytes($tmpPath, $content)
    [IO.File]::Replace($tmpPath, $path, [NullString]::Value)
  } finally {
    if ([IO.File]::Exists($tmpPath)) { [IO.File]::Delete($tmpPath) }
  }
  if (-not (Test-SameBytes ([IO.File]::ReadAllBytes($path)) $content)) { throw "$path reads back not as it was written. Tell Claude." }
}

# After a failure: the file as it was at the start of this run. Returns what to add to the reason ('' - the file was not changed).
function Restore-FileBytes([string]$path, [byte[]]$content) {
  try {
    if ([IO.File]::Exists($path) -and (Test-SameBytes ([IO.File]::ReadAllBytes($path)) $content)) { return '' }
    try { Set-FileBytes $path $content } catch { [IO.File]::WriteAllBytes($path, $content) }
    return " $path is put back as it was."
  } catch {
    $script:RestoreBroken = $true
    return " $path could NOT be put back: $($_.Exception.Message)"
  }
}

$RestoreBroken = $false
$copyMade = $false
$iniWas = $null
$labWas = $null
try {
  if ($ExtraArgs.Count -gt 0) { throw "Not understood: $($ExtraArgs -join ' ') - all the pairs go into one -Set without blanks. Nothing was changed." }
  if ($Undo -and $SetGiven) { throw "Give either -Set or -Undo, not both. Nothing was changed." }
  if (-not ($Undo -or $SetGiven)) { throw "Give -Set `"RateXp=10;RateSp=10`" (or -Undo). Nothing was changed." }
  $wanted = $null
  if (-not $Undo) { $wanted = Read-RatePairs $Set }
  if (-not [IO.File]::Exists($Ini)) {
    throw "Not found: $Ini - the server is not installed here (the wizard, setup\00_wizard.bat, installs it). Nothing was changed."
  }

  if ($Undo) {
    if (-not [IO.File]::Exists($BeforeCopy)) { throw "Nothing to undo: $BeforeCopy is not there (step 33 changed nothing yet, or was undone already)." }
    $beforeText = $Latin.GetString([IO.File]::ReadAllBytes($BeforeCopy))
    $wanted = [ordered]@{}
    foreach ($knownKey in $RateKeys) {
      $beforeSpots = @(Get-RateSpots $beforeText $knownKey)
      if ($beforeSpots.Count -eq 0) { Log "  ${knownKey}: not in the copy from before step 33 - skipped"; continue }
      $wanted[$knownKey] = $beforeSpots[-1].Value
    }
    if ($wanted.Count -eq 0) { throw "$BeforeCopy has none of the rates - nothing to take from it. Nothing was changed." }
  }

  # Everything is read and worked out before the first write.
  $iniBytes = [IO.File]::ReadAllBytes($Ini)
  $iniPlan = Get-ChangedText ($Latin.GetString($iniBytes)) $wanted
  if ($iniPlan.Missing.Count -gt 0) {
    if (-not $Undo) { throw "Not in ${Ini}: $($iniPlan.Missing -join ', ') (ADENA is the record 57,N of DropAmountMultiplierByItemId). Nothing was changed." }
    foreach ($lostKey in $iniPlan.Missing) { Log "  ${lostKey}: not in Rates.ini - skipped" }
  }
  $labPlan = $null
  if ([IO.File]::Exists($LabCopy)) {
    $labBytes = [IO.File]::ReadAllBytes($LabCopy)
    $labWanted = [ordered]@{}
    foreach ($givenKey in @($wanted.Keys)) { if ($givenKey -cne 'DropMaxOccurrencesNormal') { $labWanted[$givenKey] = $wanted[$givenKey] } }
    $labPlan = Get-ChangedText ($Latin.GetString($labBytes)) $labWanted
    foreach ($lostKey in $labPlan.Missing) { Log "  ${lostKey}: not in the backup of the craft lab - skipped there" }
  }

  if ($iniPlan.Rows.Count -gt 0) {
    if ((-not $Undo) -and (-not [IO.File]::Exists($BeforeCopy))) {
      [IO.Directory]::CreateDirectory($BackupDir) | Out-Null
      [IO.File]::WriteAllBytes($BeforeTmp, $iniBytes)
      [IO.File]::Move($BeforeTmp, $BeforeCopy)
      $copyMade = $true
      Log "The file from before saved to $BeforeCopy"
    }
    $iniWas = $iniBytes
    Set-FileBytes $Ini ($Latin.GetBytes($iniPlan.Text))
  }
  $labChanged = ($null -ne $labPlan) -and ($labPlan.Rows.Count -gt 0)
  if ($labChanged) {
    $labWas = $labBytes
    try { Set-FileBytes $LabCopy ($Latin.GetBytes($labPlan.Text)) } catch { throw "The backup of the craft lab $LabCopy could not be written: $($_.Exception.Message)" }
  }

  # Done: from here on nothing may turn the change into a failure.
  $iniWas = $null
  $labWas = $null
  foreach ($doneRow in $iniPlan.Rows) { Log $doneRow }
  if ($labChanged) { Log "The same values are in the backup of the craft lab: $LabCopy" }
  if ($Undo) {
    try { [IO.File]::Delete($BeforeCopy) } catch { Log "The copy $BeforeCopy could not be removed: $($_.Exception.Message)" }
  }
  if ($iniPlan.Rows.Count -gt 0) {
    Log "A running server keeps its rates: the new ones work from its next start."
    if ($Undo) { Write-EndLine "`nSETUP 33 FINISHED - the rates from before step 33 are back, they work from the next start of the server." }
    else { Write-EndLine "`nSETUP 33 FINISHED - the new rates work from the next start of the server." }
  } else {
    Log "Rates.ini has these values already."
    Write-EndLine "`nSETUP 33 FINISHED - nothing changed in Rates.ini."
  }
} catch {
  $reason = $_.Exception.Message
  if ($null -ne $labWas) { $reason += Restore-FileBytes $LabCopy $labWas }
  if ($null -ne $iniWas) { $reason += Restore-FileBytes $Ini $iniWas }
  # The copy made by this run is of no use when nothing was changed: the next run takes the file as it is then.
  try { if ([IO.File]::Exists($BeforeTmp)) { [IO.File]::Delete($BeforeTmp) } } catch { $reason += " ($BeforeTmp is left there.)" }
  if ($copyMade -and (-not $RestoreBroken)) { try { [IO.File]::Delete($BeforeCopy) } catch { $reason += " The copy $BeforeCopy could not be removed." } }
  Write-EndLine "`nSETUP 33 FAILED: $reason"
  exit 1
}
