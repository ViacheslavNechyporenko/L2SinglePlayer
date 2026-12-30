# Harness of step 39 (setup\39_population.ps1 - the order of bots for the module, ADR-2015; the launcher runs it hidden): real runs of
# copies of the step in small temporary projects, never on this project. No server, no database, no network.
#  - Every run: powershell -NoProfile -ExecutionPolicy Bypass -NonInteractive -File <copy> with the input closed, as the launcher does; its
#    exit code, the end line of setup\logs\39_population.log, the bytes of population_order.json, every other file of the project.
#  - The jar of a case is a zip made here, with the class of the module that takes orders or without it; it is also held open by this
#    process as a running server holds it.
#  - The reasons of a refusal are written here word by word: the launcher translates them.
#  - The two .bat files are run too. The bounds of the numbers and the fields are compared with src\aibots\AiPopulation.java.
#  - A rule is proven by a "mutant": a copy of the step with that rule taken back - at least one check of its group must fail on it.
# -TempRoot: a new or empty folder (default - a fresh one under the TEMP folder); everything this run made there is removed.
# Result: the last line POPULATION STEP TEST ALL OK (N) (exit 0) or POPULATION STEP TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\PopulationStepTest.ps1 [-TempRoot <folder>]
param([string]$TempRoot = '')
$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$SetupSrc = Join-Path $ProjectRoot 'setup'
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Utf8 = New-Object Text.UTF8Encoding($false)
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
$script:CaseNo = 0
if (-not $TempRoot) { $TempRoot = Join-Path ([IO.Path]::GetTempPath()) ('population_step_' + [Guid]::NewGuid().ToString('N').Substring(0, 8)) }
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
Add-Type -AssemblyName System.IO.Compression
$OrderRel = 'server\game\data\aibots\population_order.json'
$StateRel = 'server\game\data\aibots\population.json'
$JarRel = 'server\libs\GameServer.jar'
$LogRel = 'setup\logs\39_population.log'
$LockRel = 'setup\logs\39_population.lock'
$TakerEntry = 'org/l2jmobius/gameserver/aibots/AiPopulation.class'
$Finished = 'SETUP 39 FINISHED'
$Good = '-Bots 60 -First 15 -Wave 4 -Pause 7'

function Check {
  param([string]$Title, [bool]$Ok)
  $script:Checks++
  if ($Ok) { "  ok    $Title" } else { $script:Failed++; "  FAIL  $Title" }
}
function Write-Text {
  param([string]$FilePath, [string]$Text)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($FilePath))
  [IO.File]::WriteAllText($FilePath, $Text, $Utf8)
}
function Read-Rel {
  param([string]$ProjDir, [string]$Rel)
  $full = Join-Path $ProjDir $Rel
  if (-not [IO.File]::Exists($full)) { return '(none)' }
  $stream = New-Object IO.FileStream($full, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
  try { return (New-Object IO.StreamReader($stream, (New-Object Text.UTF8Encoding($false)), $false)).ReadToEnd() } finally { $stream.Dispose() }
}
function Write-Jar {
  param([string]$FilePath, [string[]]$Entries)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($FilePath))
  $stream = New-Object IO.FileStream($FilePath, [IO.FileMode]::Create)
  $zip = New-Object IO.Compression.ZipArchive($stream, [IO.Compression.ZipArchiveMode]::Create)
  foreach ($entryName in $Entries) { $entryStream = $zip.CreateEntry($entryName).Open(); $entryStream.WriteByte(202); $entryStream.Dispose() }
  $zip.Dispose()
  $stream.Dispose()
}
# A project with a server built by a module that takes orders.
function New-MiniProject {
  param([string]$StepText)
  $script:CaseNo++
  $dir = Join-Path $TempRoot ('p{0:d3}' -f $script:CaseNo)
  Write-Text (Join-Path $dir 'setup\39_population.ps1') $StepText
  foreach ($copyName in '36_download_lib.ps1', '32_local_db_lib.ps1', '39_population.bat', '39_population_undo.bat') { [IO.File]::Copy((Join-Path $SetupSrc $copyName), (Join-Path $dir "setup\$copyName")) }
  Write-Text (Join-Path $dir 'server\game\data\aibots\life.ini') 'MapPort = 8787'
  Write-Jar (Join-Path $dir $JarRel) @('org/l2jmobius/gameserver/GameServer.class', 'org/l2jmobius/gameserver/aibots/AiDynamic.class', $TakerEntry)
  return $dir
}
# Every file but those of the step itself: name, time, length.
function Get-Rest {
  param([string]$ProjDir)
  return ((@(Get-ChildItem -LiteralPath $ProjDir -Recurse -Force -File | ForEach-Object { $rel = $_.FullName.Substring($ProjDir.Length + 1); if (@($OrderRel, $LogRel, $LockRel) -notcontains $rel) { "$rel|$($_.LastWriteTimeUtc.Ticks)|$($_.Length)" } }) | Sort-Object) -join "`n")
}
function Invoke-StepCopy {
  param([string]$ProjDir, [string]$StepArgs, [string]$Bat = '')
  $restBefore = Get-Rest $ProjDir
  $orderBefore = Read-Rel $ProjDir $OrderRel
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $PsExe
  $info.Arguments = '-NoProfile -ExecutionPolicy Bypass -NonInteractive -File "' + (Join-Path $ProjDir 'setup\39_population.ps1') + '" ' + $StepArgs
  if ($Bat) {
    $info.FileName = Join-Path $env:SystemRoot 'System32\cmd.exe'
    $info.Arguments = '/d /c ""' + (Join-Path $ProjDir "setup\$Bat") + '" ' + $StepArgs + '"'
  }
  $info.UseShellExecute = $false
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.CreateNoWindow = $true
  $info.WorkingDirectory = $ProjDir
  $proc = [Diagnostics.Process]::Start($info)
  $proc.StandardInput.Close()
  $errTask = $proc.StandardError.ReadToEndAsync()
  $screen = $proc.StandardOutput.ReadToEnd()
  [void]$errTask.Result
  $proc.WaitForExit()
  $logText = Read-Rel $ProjDir $LogRel
  $orderNow = Read-Rel $ProjDir $OrderRel
  return [pscustomobject]@{
    Code   = $proc.ExitCode
    Screen = $screen
    Log    = $logText
    End    = [string](@($logText -split "`r?`n" | Where-Object { $_.Trim() }) | Select-Object -Last 1)
    Order  = $orderNow
    Same   = ($orderNow -ceq $orderBefore)
    Rest   = ((Get-Rest $ProjDir) -ceq $restBefore)
  }
}
# The order as it must be: the id by its form, everything else letter by letter.
function Test-Order {
  param([string]$OrderText, [string]$Numbers)
  return ($OrderText -cmatch ('\A\{"format": 1, "id": "\d{8}T\d{6}Z-[0-9a-f]{4}", ' + [regex]::Escape($Numbers) + '\}\z'))
}

# The cases on one text of the step, one group or all (''); a list of (title, ok).
function Invoke-Cases {
  param([string]$StepText, [string]$Group)
  $found = New-Object 'System.Collections.Generic.List[object]'
  $note = { param($Title, $Ok) $found.Add([pscustomobject]@{ Title = $Title; Ok = [bool]$Ok }) }
  $want = { param($Name) (-not $Group) -or ($Group -eq $Name) }
  $sixty = '"bots": 60, "first": 15, "wave": 4, "pause": 7'
  $none = '"bots": 0, "first": 0, "wave": 0, "pause": 0'
  $refused = { param($Run, $Reason) ($Run.Code -eq 1) -and ($Run.End -clike "SETUP 39 FAILED: ${Reason}: *") -and $Run.Same -and $Run.Rest }

  if (& $want 'write') {
    $dir = New-MiniProject $StepText
    $run = Invoke-StepCopy $dir $Good
    & $note "an order: code 0, '$($run.End)', the file letter by letter: $($run.Order)" (($run.Code -eq 0) -and ($run.End -ceq $Finished) -and (Test-Order $run.Order $sixty))
    & $note 'no BOM, nothing else in the project is touched, no temporary file' (([IO.File]::ReadAllBytes((Join-Path $dir $OrderRel))[0] -eq 123) -and $run.Rest)
    $firstOrder = $run.Order
    $again = Invoke-StepCopy $dir $Good
    & $note 'the same order again: replaced, a new id' (($again.Code -eq 0) -and (Test-Order $again.Order $sixty) -and ($again.Order -cne $firstOrder))
    $other = Invoke-StepCopy $dir '-Pause 60 -Wave 20 -First 0 -Bots 500'
    & $note 'other numbers in another order of the words: replaced' (($other.Code -eq 0) -and (Test-Order $other.Order '"bots": 500, "first": 0, "wave": 20, "pause": 60'))
    $least = Invoke-StepCopy $dir '-Bots 1 -First 50 -Wave 1 -Pause 1'
    & $note 'the least: 1 bot, a wave of 1, a pause of 1' (($least.Code -eq 0) -and (Test-Order $least.Order '"bots": 1, "first": 50, "wave": 1, "pause": 1'))
    $stop = Invoke-StepCopy $dir '-Cancel'
    & $note "-Cancel: bots 0 with a new id: $($stop.Order)" (($stop.Code -eq 0) -and ($stop.End -ceq $Finished) -and (Test-Order $stop.Order $none))
    $zero = Invoke-StepCopy $dir '-Bots 0'
    & $note '-Bots 0: the same as -Cancel, a new id' (($zero.Code -eq 0) -and (Test-Order $zero.Order $none) -and ($zero.Order -cne $stop.Order))
    $fresh = New-MiniProject $StepText
    $early = Invoke-StepCopy $fresh '-Cancel'
    & $note '-Cancel with no order before: written too' (($early.Code -eq 0) -and (Test-Order $early.Order $none))
  }

  if (& $want 'show') {
    $dir = New-MiniProject $StepText
    $run = Invoke-StepCopy $dir ''
    & $note "no arguments, no order: code 0, nothing made, says 'not there' (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq $Finished) -and ($run.Order -eq '(none)') -and $run.Rest -and $run.Log.Contains('population_order.json: not there') -and $run.Log.Contains('Nothing was changed.'))
    Write-Text (Join-Path $dir $OrderRel) '{"an": "order"}'
    Write-Text (Join-Path $dir $StateRel) '{"a": "state"}'
    $run = Invoke-StepCopy $dir ''
    & $note 'no arguments, both files there: shown, not changed' (($run.Code -eq 0) -and $run.Same -and $run.Rest -and $run.Log.Contains('population_order.json: {"an": "order"}') -and $run.Log.Contains('population.json: {"a": "state"}'))
    [IO.Directory]::Delete((Join-Path $dir 'server'), $true)
    $run = Invoke-StepCopy $dir ''
    & $note 'no arguments, no server: code 0, no folder made' (($run.Code -eq 0) -and (-not [IO.Directory]::Exists((Join-Path $dir 'server'))))
  }

  if (& $want 'numbers') {
    $dir = New-MiniProject $StepText
    Write-Text (Join-Path $dir $OrderRel) 'as it was'
    foreach ($argLine in @('-Bots 501 -First 15 -Wave 4 -Pause 7', '-Bots -1 -First 15 -Wave 4 -Pause 7', '-Bots 60 -First 51 -Wave 4 -Pause 7', '-Bots 60 -First -1 -Wave 4 -Pause 7',
        '-Bots 60 -First 15 -Wave 0 -Pause 7', '-Bots 60 -First 15 -Wave 21 -Pause 7', '-Bots 60 -First 15 -Wave 4 -Pause 0', '-Bots 60 -First 15 -Wave 4 -Pause 61',
        '-Bots x -First 15 -Wave 4 -Pause 7', '-Bots 6.5 -First 15 -Wave 4 -Pause 7', '-Bots "" -First 15 -Wave 4 -Pause 7', '-Bots 99999999999 -First 15 -Wave 4 -Pause 7',
        '-Bots 60 -First 15 -Wave 4', '-Bots 60', '-First 15', '-Cancel -Bots 60', "$Good more", '60 15 4 7', '-Bots 60 -First 15 -Wave 4 -Pause "7;8"')) {
      $run = Invoke-StepCopy $dir $argLine
      & $note "$argLine - refused, the order as it was: '$($run.End)'" (& $refused $run 'the numbers are out of range')
    }
  }

  if (& $want 'reasons') {
    $dir = New-MiniProject $StepText
    [IO.Directory]::Delete((Join-Path $dir 'server\game\data\aibots'), $true)
    $run = Invoke-StepCopy $dir $Good
    & $note "no data\aibots: '$($run.End)'" ((& $refused $run 'the server is not set up') -and (-not [IO.Directory]::Exists((Join-Path $dir 'server\game\data\aibots'))))
    $dir = New-MiniProject $StepText
    [IO.File]::Delete((Join-Path $dir $JarRel))
    $run = Invoke-StepCopy $dir $Good
    & $note "no GameServer.jar: '$($run.End)'" (& $refused $run 'the server is not set up')
    $dir = New-MiniProject $StepText
    [IO.File]::Delete((Join-Path $dir 'setup\32_local_db_lib.ps1'))
    $run = Invoke-StepCopy $dir $Good
    & $note "a file of the setup folder is missing: '$($run.End)'" (& $refused $run 'the server is not set up')
    $dir = New-MiniProject $StepText
    Write-Text (Join-Path $dir 'setup\logs\35_world_reset_pending.txt') 'format=1'
    $run = Invoke-StepCopy $dir $Good
    & $note "the mark of an unfinished step 35: '$($run.End)'" (& $refused $run 'the world is being changed')
    $run = Invoke-StepCopy $dir '-Cancel'
    & $note '...a cancel too' (& $refused $run 'the world is being changed')
    foreach ($lockName in '09_build_bots.lock', '23_update.lock', '35_world_reset.lock') {
      $dir = New-MiniProject $StepText
      $lockPath = Join-Path $dir "setup\logs\$lockName"
      Write-Text $lockPath ''
      $free = Invoke-StepCopy $dir $Good
      $held = New-Object IO.FileStream($lockPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
      try { $run = Invoke-StepCopy $dir $Good } finally { $held.Dispose() }
      & $note "$lockName is there but free - goes on; held: '$($run.End)'" (($free.Code -eq 0) -and (& $refused $run 'the world is being changed'))
    }
  }

  if (& $want 'jar') {
    $dir = New-MiniProject $StepText
    Write-Jar (Join-Path $dir $JarRel) @('org/l2jmobius/gameserver/GameServer.class', 'org/l2jmobius/gameserver/aibots/AiDynamic.class')
    $run = Invoke-StepCopy $dir $Good
    & $note "the jar without the class: '$($run.End)'" ((& $refused $run 'the bots are of an older build') -and $run.End.Contains('09_build_bots.bat'))
    $run = Invoke-StepCopy $dir '-Cancel'
    & $note '...a cancel too' (& $refused $run 'the bots are of an older build')
    Write-Text (Join-Path $dir $JarRel) 'no zip'
    $run = Invoke-StepCopy $dir $Good
    & $note "a jar that is no zip: '$($run.End)'" (& $refused $run 'the bots are of an older build')
    foreach ($share in 'Read', 'ReadWrite') {
      $dir = New-MiniProject $StepText
      $held = New-Object IO.FileStream((Join-Path $dir $JarRel), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]$share)
      try { $run = Invoke-StepCopy $dir $Good } finally { $held.Dispose() }
      & $note "the jar is open in another program for reading (it shares $share), as with a running server: written" (($run.Code -eq 0) -and (Test-Order $run.Order $sixty) -and $run.Rest)
    }
  }

  if (& $want 'lock') {
    $dir = New-MiniProject $StepText
    $first = Invoke-StepCopy $dir $Good
    $isFree = $true
    try { (New-Object IO.FileStream((Join-Path $dir $LockRel), [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)).Dispose() } catch { $isFree = $false }
    & $note 'after a run the lock is let go' $isFree
    $held = New-Object IO.FileStream((Join-Path $dir $LockRel), [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
    try { $run = Invoke-StepCopy $dir '-Cancel' } finally { $held.Dispose() }
    & $note 'a second run while the lock is held: code 1, the reason on the screen, the order and the log of the first one as they were' (($run.Code -eq 1) -and $run.Screen.Contains('SETUP 39 FAILED: step 39 already runs: ') -and $run.Same -and ($run.Log -ceq $first.Log))
    $run = Invoke-StepCopy $dir '-Cancel'
    & $note 'the lock is let go: the next run works' (($run.Code -eq 0) -and (Test-Order $run.Order $none))
  }

  if (& $want 'bat') {
    $dir = New-MiniProject $StepText
    $run = Invoke-StepCopy $dir '' '39_population.bat'
    & $note '39_population.bat alone: shows, changes nothing, FINISHED' (($run.Order -eq '(none)') -and $run.Rest -and ($run.End -ceq $Finished) -and $run.Screen.Contains('==== FINISHED'))
    $run = Invoke-StepCopy $dir $Good '39_population.bat'
    & $note "39_population.bat ${Good}: written" ((Test-Order $run.Order $sixty) -and $run.Screen.Contains('==== FINISHED'))
    $run = Invoke-StepCopy $dir '' '39_population_undo.bat'
    & $note '39_population_undo.bat: no new bots' ((Test-Order $run.Order $none) -and $run.Screen.Contains('==== FINISHED'))
    $run = Invoke-StepCopy $dir '-Bots 0x -First 1 -Wave 1 -Pause 1' '39_population.bat'
    & $note 'a refusal: FAILED in the window' ($run.Same -and $run.Screen.Contains('==== FAILED') -and (-not $run.Screen.Contains('==== FINISHED')))
  }
  return $found
}

try {
  "== The files of the step"
  $stepSource = [IO.File]::ReadAllText((Join-Path $SetupSrc '39_population.ps1'))
  foreach ($fileName in '39_population.ps1', '39_population.bat', '39_population_undo.bat') {
    $rawBytes = [IO.File]::ReadAllBytes((Join-Path $SetupSrc $fileName))
    $rawText = [Text.Encoding]::ASCII.GetString($rawBytes)
    Check "${fileName}: ASCII only, CRLF line ends only" ((@($rawBytes | Where-Object { $_ -gt 127 }).Count -eq 0) -and (($rawText -replace "`r`n", '') -notmatch "[`r`n]"))
  }
  $parseErrors = $null
  $tree = [Management.Automation.Language.Parser]::ParseInput($stepSource, [ref]$null, [ref]$parseErrors)
  Check 'the step parses' (@($parseErrors).Count -eq 0)
  $asking = @($tree.FindAll({ param($node) $node -is [Management.Automation.Language.CommandAst] }, $true) | Where-Object { @('Read-Host', 'pause') -contains $_.GetCommandName() })
  Check 'no question in it (Read-Host, pause)' ($asking.Count -eq 0)
  $catches = @($tree.FindAll({ param($node) $node -is [Management.Automation.Language.CatchClauseAst] }, $true) | Where-Object { $_.Body.Extent.Text.Contains('SETUP 39 FAILED') })
  $notExit = @($catches | Where-Object { $lastRow = @($_.Body.Statements) | Select-Object -Last 1; -not ($lastRow -and ($lastRow.Extent.Text -match '^exit\s+1$')) })
  Check "every catch that writes FAILED ends with exit 1 ($($catches.Count))" (($catches.Count -ge 1) -and ($notExit.Count -eq 0))
  # The two libraries are dot-sourced: one name in two spellings anywhere is one variable.
  $spellings = @{}
  $own = New-Object 'System.Collections.Generic.HashSet[string]'
  foreach ($sourceName in '39_population.ps1', '36_download_lib.ps1', '32_local_db_lib.ps1') {
    $sourceTree = [Management.Automation.Language.Parser]::ParseFile((Join-Path $SetupSrc $sourceName), [ref]$null, [ref]$null)
    foreach ($varNode in @($sourceTree.FindAll({ param($node) $node -is [Management.Automation.Language.VariableExpressionAst] }, $true))) {
      $varName = $varNode.VariablePath.UserPath -replace '^script:', ''
      $lower = $varName.ToLowerInvariant()
      if (-not $spellings.ContainsKey($lower)) { $spellings[$lower] = New-Object 'System.Collections.Generic.HashSet[string]' }
      [void]$spellings[$lower].Add($varName)
      if ($sourceName -eq '39_population.ps1') { [void]$own.Add($lower) }
    }
  }
  $clashes = @($own | Where-Object { $spellings[$_].Count -gt 1 } | ForEach-Object { ($spellings[$_] | Sort-Object) -join '/' })
  Check "no name of the step in two spellings, with its libraries$(if ($clashes) { ': ' + ($clashes -join ', ') })" ($clashes.Count -eq 0)

  "== The same numbers in the module"
  $javaText = [IO.File]::ReadAllText((Join-Path $ProjectRoot 'src\aibots\AiPopulation.java'))
  foreach ($pair in @(@('Bots', 'MAX_BOTS'), @('First', 'MAX_FIRST'), @('Wave', 'MAX_WAVE'), @('Pause', 'MAX_PAUSE'))) {
    $inStep = [regex]::Match($stepSource, "\b$($pair[0]) = @\((\d+), (\d+)\)")
    $inJava = [regex]::Match($javaText, "$($pair[1]) = (\d+);")
    $lowJava = [regex]::Match($javaText, "whole\(root, `"$($pair[0].ToLowerInvariant())`", (\d+), $($pair[1])\)")
    Check "-$($pair[0]): $($inStep.Groups[1].Value)-$($inStep.Groups[2].Value) in the step and in AiPopulation.java" ($inStep.Success -and $inJava.Success -and $lowJava.Success -and ($inStep.Groups[2].Value -eq $inJava.Groups[1].Value) -and ($inStep.Groups[1].Value -eq $lowJava.Groups[1].Value))
  }
  Check 'the module reads the file the step writes' ($javaText.Contains('Path.of("data", "aibots", "population_order.json")'))

  "== Runs of the step"
  foreach ($result in (Invoke-Cases $stepSource '')) { Check $result.Title $result.Ok }

  "== Mutants: each must fail at least one check of its group"
  $mutants = @(
    @('the id is always the same', 'write', '$orderId = "$([DateTime]', '$orderId = "20261229T101500Z-4f2a"; $null = "$([DateTime]'),
    @('-Cancel writes nothing', 'write', 'return $nothing', 'return $null'),
    @('-Bots 0 is out of range', 'write', "if (`$texts.Bots -cmatch '^0{1,3}\z') { return `$nothing }", ''),
    @('no arguments - a cancel', 'show', 'if ($given.Count -eq 0) { return $null }', 'if ($given.Count -eq 0) { return $nothing }'),
    @('501 bots', 'numbers', 'Bots = @(0, 500)', 'Bots = @(0, 501)'),
    @('a pause of 0', 'numbers', 'Pause = @(1, 60)', 'Pause = @(0, 60)'),
    @('-Cancel together with numbers', 'numbers', 'if ($given.Count -gt 0) {', 'if ($false) {'),
    @('a word too many is dropped', 'numbers', 'if (@($Unknown | Where-Object { $_ }).Count -gt 0) {', 'if ($false) {'),
    @('the folder of the bots is not asked for', 'reasons', 'if (-not [IO.Directory]::Exists($BotsDir)) {', 'if ($false) {'),
    @('the mark of step 35 passed over', 'reasons', "if ([IO.File]::Exists((Join-Path `$PSScriptRoot 'logs\35_world_reset_pending.txt'))) {", 'if ($false) {'),
    @('step 23 not looked at', 'reasons', "'23_update.lock', ", ''),
    @('an old build is not seen', 'jar', 'if (-not $hasTaker) {', 'if ($false) {'),
    @('the jar opened for itself alone', 'jar', '([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete)', '[IO.FileShare]::None'),
    @('a second run goes on', 'lock', "if (`$lockState -eq 'busy') {", 'if ($false) {')
  )
  foreach ($mutant in $mutants) {
    $spoiled = $stepSource.Replace($mutant[2], $mutant[3])
    if ($spoiled -ceq $stepSource) { Check "mutant '$($mutant[0])': its place is in the step" $false; continue }
    $failedHere = @(Invoke-Cases $spoiled $mutant[1] | Where-Object { -not $_.Ok })
    Check "mutant '$($mutant[0])' caught by $($failedHere.Count) checks of '$($mutant[1])'" ($failedHere.Count -gt 0)
  }
} catch {
  Check "the harness ran to the end: $($_.Exception.Message) $($_.ScriptStackTrace)" $false
} finally {
  try { [IO.Directory]::Delete($TempRoot, $true) } catch { "  (could not remove $TempRoot - $($_.Exception.Message))" }
}

"time: $([math]::Round($Watch.Elapsed.TotalSeconds, 1)) s"
if ($script:Failed -eq 0) {
  "POPULATION STEP TEST ALL OK ($($script:Checks))"
  exit 0
}
"POPULATION STEP TEST FAILED ($($script:Failed) of $($script:Checks))"
exit 1
