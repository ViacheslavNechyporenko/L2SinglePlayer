# Checks the wizard side of step 23 (setup\00_wizard.ps1, its texts setup\00_wizard_text.json) and the .bat files of the wizard and of
# step 23 - without the window and without the real main repository:
#  - the functions of step 8 "Update" (parsed out of the wizard): the tips of a bare "main repository" in a temporary folder, the state
#    of a folder (branch, SHA, newer / up to date, a ZIP install, a broken .git - finding 13), the record of the last update;
#  - the locks of steps 23 / 09 on real file handles: Get-L2HeldLocks, Test-L2ClickBlocked (a running step blocks the server button
#    too - finding 14), the last end line of a log (Test-L2LogEnd), the wizard's name after an update (Get-L2WizardName);
#  - the copies: Invoke-L2Git of the engine and of the wizard, Enter-L2StepLock / Test-L2StepLock of 23, 09 and the wizard - equal
#    character by character (line ends aside); every function of the wizard declares its parameters with param() (finding 16);
#    10.12 (ADR-0072): Test-L2StepLock of 23, 09, 12 and the wizard - each copy 200 + 200 calls in a fresh Windows PowerShell 5.1 on a
#    held lock (held, the token read), then on a free one, no file, no folder (the typed catch of the old text missed after ~57 calls);
#  - the texts: "ru" and "en" have the same keys, every key the wizard asks for is there, the undo hints never advise to commit;
#  - the .bat files (00_wizard, 23_update, 23_update_undo): ASCII, CRLF, the powershell call inside the last ( ... ) block that ends with
#    exit /b; no setup\20_wizard.* is left and no setup file calls it;
#  - 03.12: the record of a build (setup\09_build_record.ps1) on a temporary project - same / changed / none / bad, the hash only when the
#    time differs and once (the memo), a held file; step 4 and step 7 of the wizard on made-up states; the real wizard -SmokeTest in its
#    own powershell (every button visible at two sizes) and a spoiled copy of it in a temporary setup\. Spoiled copies of the key
#    checks (the hash, step 4 "done", the height of the strip) must fail.
#  - 03.12 (the bots' world, setup\00_wizard_world.ps1 + setup\23_world.ps1): Age of a branch on temporary repositories (forward / older
#    with the count / not known, the memo); the switch button - forward, older, not known, with and without the copy of leaving the
#    branch (kind and arguments); the return button only with a whole copy and a step that is not blocked / to fix / running; the
#    arguments -RestoreWorld <copy> [-Ledger]; both windows built without showing them; the smoke test checks both windows at two sizes.
#  - 04.12 (owner's quiz: close and open the wizard again): the print of the wizard's files (Get-L2WizardPrint) on a temporary copy -
#    the same files, line ends only, each file changed / deleted / held; its list = the files 00_wizard.ps1 loads (parsed); taken once,
#    before the loading and the first view; Test-L2WizardStale; Get-L2Steps of a stale window (no buttons, wizard_stale first); the
#    smoke test shows the stale view in both languages at two sizes (the short status line fits its label); the click of a step
#    button asks Test-L2WizardStale before it starts anything (parsed). Spoiled copies of each must fail.
#  - 10.12 (owner's quiz): step 4 "Bot module" - the l2db.ru help button and the Python line on made-up states (Py ok / old / store /
#    none x L2db 111 / 343 / no file x every status: the status never changes, run / confirm), its log; Get-L2L2dbCount on temporary json
#    files, Get-L2PyView (memo) with a stand-in, the real Get-L2PythonState of setup\27_python_find.ps1 on stand-ins (a fake python in
#    PATH, in a Store folder, in a venv); 27_python_find.ps1 dot-sourced and in the print; no function name in two files loaded together;
#    the worst set of step 4 and a too wide l2db.ru button in the smoke test. Spoiled copies of each must fail.
#  - 10.12 (owner's quiz, ADR-0072): step 9 "Voice and companions" (setup\00_wizard_voice.ps1) - Get-L2VoiceState on a temporary project
#    (the 7 engine files, *.part, voice.ini only, the helper's lock on a real handle, a stand-in piper process, MapPort of life.ini,
#    the page on a real TcpListener), Get-L2VoiceStep on made-up states (status, lines, buttons and their kinds), its place after step
#    8 and the stale view, kind open never waits (Test-L2ClickBlocked), Start-L2OpenAction with a stand-in Start-Process (only a local
#    address or a .pdf / .html file that is there), the worst set of step 9, the file in the print and the lists. Spoiled copies of
#    each must fail.
#  - 14.12 (owner's quiz): steps 1 and 8 and the Git in use (none / the MinGit of tools\git / another) - the button Download Git runs
#    step 28 without a question, step 8 is not blocked without Git, the line git_project; the paragraph of an old branch q_upd_nogit
#    (Add-L2GitLost / Get-L2TipKnowsGit / Add-L2GitNote with stand-ins of Test-L2GitInNewWindow / Test-L2GitTipKnowsProject: source x
#    new window x the tip knows x every kind of the question, the memos), with the real texts and in the worst window. Spoils of each.
#  - 16.12 (owner's decision): step 7 "Client" and Russian chat (setup\26_client_ru_state.ps1, step 26) on made-up states - the status of
#    the step never changes, the lines and buttons after the ones of Fire.dll, nothing without a client, the log - the newest of three,
#    the worst set of four buttons, the texts. The states themselves: tools\client_ru_test\ClientRuTest.ps1. Spoils of each.
#  - 24.12 (owner's quiz "move the Database step out", ADR-0106): step 2 lives in setup\00_wizard_db.ps1 (Get-L2DbStep, Get-L2DbLocalStep)
#    - only functions, dot-sourced before the first Get-L2Steps, in the print and the lists; a spoil of step 2 replaces Get-L2DbStep.
# The hints of the log view on the real logs of step 23: tools\setup_test\UpdateTest.ps1.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\UpdateWizardTest.ps1
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$Work = Join-Path $env:TEMP ("l2wizardtest_" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$script:Checks = 0
$script:Failed = 0
function Check {
  param($title, [bool]$ok)
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}
function Get-FunctionAst {
  param($scriptFile, $functionName)
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }
  $fn = $ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1
  if (-not $fn) { throw "No function $functionName in $scriptFile" }
  return $fn
}
# A function of the wizard: the window (00_wizard.ps1) or the steps (00_wizard_steps.ps1) - round 6 split them; 24.12: step 2 (00_wizard_db.ps1).
function Find-WizardFile { param($functionName) foreach ($file in $Wizard, $Steps, $WorldUi, $VoiceUi, $DbUi, $RuUi) { $errs = $null; $tokens = $null; $ast = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$tokens, [ref]$errs); if ($ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1) { return $file } }; throw "No function $functionName in the wizard" }
function Get-Body { param($scriptFile, $functionName) return (Get-FunctionAst $scriptFile $functionName).Body.GetScriptBlock() }
# PowerShell names are case-blind: $pendingFile IS $PendingFile. Files dot-sourced together share the script scope, so a script-scope
# name ($x outside any function, or $script:x) must have one spelling in all of them; inside one function, one spelling per name.
function Get-NameClashes {
  param([string[]]$Files)
  $automatic = @('_', 'args', 'this', 'null', 'true', 'false', 'matches', 'lastexitcode', 'psscriptroot', 'myinvocation', 'erroractionpreference', 'input', 'psboundparameters', 'host', 'pid', 'home', 'error', 'foreach', 'switch', 'sender', 'eventargs', 'pscmdlet')
  $names = New-Object 'System.Collections.Generic.List[object]'
  foreach ($file in $Files) {
    $tree = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$null, [ref]$null)
    foreach ($var in $tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true)) {
      $path = $var.VariablePath.UserPath
      $name = $path -replace '^(script|global|local|private|using):', ''
      if (($name -match ':') -or ($automatic -contains $name.ToLowerInvariant())) { continue }
      $owner = $var.Parent
      while ($owner -and (-not ($owner -is [System.Management.Automation.Language.FunctionDefinitionAst]))) { $owner = $owner.Parent }
      $names.Add([pscustomobject]@{ Name = $name; Script = (($path -match '^script:') -or (-not $owner)); Owner = $owner; Where = "$(Split-Path -Leaf $file):$($var.Extent.StartLineNumber)" })
    }
  }
  $clashes = @()
  foreach ($entry in @($names | Where-Object { $_.Script })) {
    $other = @($names | Where-Object { ($_.Name -ieq $entry.Name) -and ($_.Name -cne $entry.Name) } | Select-Object -First 1)
    if ($other.Count -gt 0) { $clashes += "`$$($entry.Name) ($($entry.Where)) ~ `$$($other[0].Name) ($($other[0].Where))" }
  }
  foreach ($group in @($names | Where-Object { $_.Owner } | Group-Object { "$($_.Owner.Extent.File)|$($_.Owner.Extent.StartOffset)" })) {
    $first = @{}
    foreach ($entry in $group.Group) {
      $low = $entry.Name.ToLowerInvariant()
      if (-not $first.ContainsKey($low)) { $first[$low] = $entry.Name }
      elseif ($first[$low] -cne $entry.Name) { $clashes += "in $($entry.Owner.Name): `$$($first[$low]) ~ `$$($entry.Name) ($($entry.Where))" }
    }
  }
  return @($clashes | Sort-Object -Unique)
}
# A spoiled copy of a function body (the text of its { ... }): the check it serves must fail on it.
function New-SpoiledBlock { param($bodyText, $old, $new) $spoiled = $bodyText.Replace($old, $new); return [scriptblock]::Create($spoiled.Substring(1, $spoiled.Length - 2)) }
function Get-FunctionText { param($scriptFile, $functionName) return ((Get-FunctionAst $scriptFile $functionName).Extent.Text -replace "`r`n", "`n") }
# 10.12 (ADR-0072): a text of Test-L2StepLock called many times in a fresh Windows PowerShell 5.1 (the wizard and the steps run there;
# after ~57 calls PS 5.1 compiles a function and the old typed catch missed). The lock is held by a FileStream with FileShare.ReadWrite
# and holds a token: $Calls calls with $ErrorActionPreference Continue (the steps' own), $Calls more with Stop (this harness), then
# $Calls calls after Dispose, then no file, then no folder. Back: a hashtable of the counts (HeldContinue, HeldStop, Token, Free,
# NoFile, NoDir), $null when the child did not answer.
function Invoke-LockProbeChild {
  param($functionText, $tag, $Calls)
  $childDir = Join-Path $Work ("lockprobe_" + $tag)
  New-Item -ItemType Directory -Force -Path $childDir | Out-Null
  $childScript = Join-Path $childDir 'probe.ps1'
  $childText = @(
    'param($LockDir, $Calls)',
    $functionText,
    '$lockFile = Join-Path $LockDir ''x.lock''',
    '[IO.File]::WriteAllText($lockFile, ''tok-42'')',
    '$holder = New-Object IO.FileStream($lockFile, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::ReadWrite)',
    '$heldContinue = 0; $heldStop = 0; $tokens = 0; $freeCount = 0; $noFile = 0; $noDir = 0',
    'try {',
    '  $ErrorActionPreference = ''Continue''',
    '  for ($i = 0; $i -lt $Calls; $i++) { $seen = Test-L2StepLock $lockFile; if ($seen.Held) { $heldContinue++ }; if ($seen.Token -eq ''tok-42'') { $tokens++ } }',
    '  $ErrorActionPreference = ''Stop''',
    '  for ($i = 0; $i -lt $Calls; $i++) { $seen = Test-L2StepLock $lockFile; if ($seen.Held) { $heldStop++ }; if ($seen.Token -eq ''tok-42'') { $tokens++ } }',
    '} finally { $holder.Dispose() }',
    'for ($i = 0; $i -lt $Calls; $i++) { if (-not (Test-L2StepLock $lockFile).Held) { $freeCount++ } }',
    'Remove-Item -LiteralPath $lockFile -Force',
    'for ($i = 0; $i -lt $Calls; $i++) { $seen = Test-L2StepLock $lockFile; if ((-not $seen.Held) -and ($seen.Token -eq '''')) { $noFile++ } }',
    '$noFolder = Join-Path $LockDir ''no_such_dir\x.lock''',
    'for ($i = 0; $i -lt $Calls; $i++) { $seen = Test-L2StepLock $noFolder; if ((-not $seen.Held) -and ($seen.Token -eq '''')) { $noDir++ } }',
    '"PROBE $heldContinue $heldStop $tokens $freeCount $noFile $noDir"'
  ) -join "`r`n"
  [IO.File]::WriteAllText($childScript, $childText, $Utf8)
  $windowsPs = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
  $childOut = @(& $windowsPs -NoProfile -ExecutionPolicy Bypass -File $childScript -LockDir $childDir -Calls $Calls 2>&1 | ForEach-Object { "$_" })
  $answer = @($childOut | Where-Object { $_ -match '^PROBE \d+ \d+ \d+ \d+ \d+ \d+$' }) | Select-Object -Last 1
  if (-not $answer) { return $null }
  $numbers = @($answer.Substring(6).Split(' ') | ForEach-Object { [int]$_ })
  return @{ HeldContinue = $numbers[0]; HeldStop = $numbers[1]; Token = $numbers[2]; Free = $numbers[3]; NoFile = $numbers[4]; NoDir = $numbers[5] }
}

$Setup = Join-Path $Root 'setup'
$Wizard = Join-Path $Setup '00_wizard.ps1'
$Steps = Join-Path $Setup '00_wizard_steps.ps1'
$WorldUi = Join-Path $Setup '00_wizard_world.ps1'
$VoiceUi = Join-Path $Setup '00_wizard_voice.ps1'
$DbUi = Join-Path $Setup '00_wizard_db.ps1'
$RuUi = Join-Path $Setup '26_client_ru_state.ps1'
$WorldScript = Join-Path $Setup '23_world.ps1'
$Step23 = Join-Path $Setup '23_update.ps1'
$Engine = Join-Path $Setup '23_update_tree.ps1'
$Step09 = Join-Path $Setup '09_build_bots.ps1'
$Step12 = Join-Path $Setup '12_l2db_import.ps1'
$RecordScript = Join-Path $Setup '09_build_record.ps1'
$FirePeScript = Join-Path $Setup '22_client_fire_pe.ps1'
$TextFile = Join-Path $Setup '00_wizard_text.json'
$Utf8 = New-Object Text.UTF8Encoding($false)
foreach ($fn in 'Invoke-L2Git', 'Read-L2Text', 'Get-L2RemoteHeads', 'Get-L2UpdateState', 'Read-L2UpdateBefore', 'Get-L2ShortSha', 'Test-L2LogEnd',
  'Enter-L2StepLock', 'Test-L2StepLock', 'Get-L2HeldLocks', 'Test-L2ClickBlocked', 'Get-L2WizardName', 'New-L2Action', 'New-L2Step', 'Get-L2Steps', 'Get-L2DbStep', 'Get-L2DbLocalStep', 'Test-L2PendingRestored', 'Get-L2NewerLog',
  'Get-L2StateWord', 'Get-L2StepHeading', 'Get-L2UpdStateText', 'Get-L2TitleTail', 'Get-L2CopyVersion', 'Get-L2CopyWhen', 'Get-L2CopyText', 'Get-L2SwitchAction',
  'New-L2RestoreAction', 'Get-L2CopyArg', 'Get-L2SwitchArgs', 'Get-L2RestoreArgs', 'New-L2Dialog', 'Add-L2DialogPart', 'New-L2WrapLabel', 'New-L2Choice', 'Get-L2PartHeight',
  'Set-L2DialogLayout', 'New-L2SwitchDialog', 'Read-L2SwitchDialog', 'New-L2RestoreDialog', 'Read-L2RestoreDialog', 'Add-L2TipFacts', 'Get-L2BranchAge', 'Test-L2CopyName',
  'Get-L2WorldState', 'Get-L2RestoreActs', 'Get-L2LogView', 'Test-L2LessStable', 'Add-L2UnstableNote', 'New-L2ScrollText', 'Get-L2WorstDialogs', 'Add-L2GitLost', 'Get-L2TipKnowsGit', 'Add-L2GitNote', 'Add-L2DbLost', 'Get-L2TipKnowsDb', 'Add-L2DbNote',
  'Get-L2WizardPrint', 'Test-L2WizardStale', 'Get-L2StaleStatus', 'Get-L2VoiceState', 'Get-L2VoiceStep', 'Start-L2OpenAction', 'Get-L2VoiceWorstActs', 'Get-L2ClientRuPart',
  'Get-L2RamGb', 'Get-L2MemorySizes') {
  Set-Item "function:$fn" (Get-Body (Find-WizardFile $fn) $fn)
}
function Invoke-TestGit {
  param($dir, [string[]]$gitArgs)
  $res = Invoke-L2Git $dir $gitArgs
  if ($res.Code -ne 0) { throw "git $($gitArgs -join ' ') in $dir failed: $($res.Err)" }
  return $res.Out.Trim()
}
function Write-TestFile {
  param($dir, $rel, $text)
  $path = Join-Path $dir $rel
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $path) | Out-Null
  [IO.File]::WriteAllText($path, $text, $Utf8)
}
function Save-TestCommit {
  param($dir, $message)
  Invoke-TestGit $dir @('add', '-A') | Out-Null
  Invoke-TestGit $dir @('-c', 'user.name=L2 Test', '-c', 'user.email=test@example.invalid', 'commit', '-q', '-m', $message) | Out-Null
  return (Invoke-TestGit $dir @('rev-parse', 'HEAD'))
}

try {
  "== the copies of the shared functions"
  Check 'Invoke-L2Git: the engine and the wizard have the same text' ((Get-FunctionText $Engine 'Invoke-L2Git') -ceq (Get-FunctionText $Steps 'Invoke-L2Git'))
  foreach ($fn in 'Enter-L2StepLock', 'Test-L2StepLock') {
    $text23 = Get-FunctionText $Step23 $fn
    Check "${fn}: 23_update.ps1, 09_build_bots.ps1 and 00_wizard_steps.ps1 have the same text" (($text23 -ceq (Get-FunctionText $Step09 $fn)) -and ($text23 -ceq (Get-FunctionText $Steps $fn)))
  }
  Check 'Test-L2StepLock: 12_l2db_import.ps1 has the same text as 23_update.ps1 (all four copies equal, line ends aside)' ((Get-FunctionText $Step12 'Test-L2StepLock') -ceq (Get-FunctionText $Step23 'Test-L2StepLock'))
  # 10.12 (ADR-0072): each copy in a fresh Windows PowerShell 5.1, 200 calls a case - the old typed catch read a held lock as free
  # after ~57 calls. The old text must be caught by the same check.
  $lockCalls = 200
  $lockCopies = [ordered]@{ '23_update.ps1' = $Step23; '09_build_bots.ps1' = $Step09; '12_l2db_import.ps1' = $Step12; '00_wizard_steps.ps1' = $Steps }
  $lockRuns = @{}
  foreach ($copyName in $lockCopies.Keys) {
    $copyText = (Get-FunctionAst $lockCopies[$copyName] 'Test-L2StepLock').Extent.Text
    $lockRuns[$copyName] = Invoke-LockProbeChild $copyText ($copyName -replace '\W', '_') $lockCalls
  }
  foreach ($copyName in $lockCopies.Keys) {
    $run = $lockRuns[$copyName]
    $counts = if ($run) { "held $($run.HeldContinue) + $($run.HeldStop), token $($run.Token), free $($run.Free), no file $($run.NoFile), no folder $($run.NoDir)" } else { 'the child did not answer' }
    $whole = [bool]($run -and ($run.HeldContinue -eq $lockCalls) -and ($run.HeldStop -eq $lockCalls) -and ($run.Token -eq (2 * $lockCalls)) -and ($run.Free -eq $lockCalls) -and ($run.NoFile -eq $lockCalls) -and ($run.NoDir -eq $lockCalls))
    Check "Test-L2StepLock of ${copyName} in Windows PowerShell 5.1: $lockCalls calls held with the token (Continue and Stop), $lockCalls free after Dispose, no file, no folder - not held ($counts)" $whole
  }
  # The spoil: the general catch of the probe (catch { $failure = $_.Exception ... }) back to the typed catches of the text before 10.12.
  $newCatch = '(?s)\n  catch \{\n    \$failure = \$_\.Exception\n.*?\n  \}\n  finally '
  $oldCatch = (@('', '  catch [IO.FileNotFoundException] { return $state }', '  catch [IO.DirectoryNotFoundException] { return $state }', '  catch [IO.IOException] { $state.Held = $true }', '  catch { return $state }', '  finally ') -join "`n")
  $lockText = Get-FunctionText $Step23 'Test-L2StepLock'
  $spoiledLock = [regex]::Replace($lockText, $newCatch, $oldCatch.Replace('$', '$$'))
  Check 'spoil: the general catch of Test-L2StepLock is there (one), the spoiled text has no unwrapping left' (([regex]::Matches($lockText, $newCatch).Count -eq 1) -and (-not $spoiledLock.Contains('$failure')) -and $spoiledLock.Contains('catch [IO.IOException] { $state.Held = $true }'))
  $spoiledRun = Invoke-LockProbeChild $spoiledLock 'spoiled' $lockCalls
  Check "spoil caught: the typed catch of the old text misses a held lock in some of the $lockCalls + $lockCalls calls ($(if ($spoiledRun) { "held $($spoiledRun.HeldContinue) + $($spoiledRun.HeldStop)" } else { 'the child did not answer' }))" ([bool]($spoiledRun -and (($spoiledRun.HeldContinue -lt $lockCalls) -or ($spoiledRun.HeldStop -lt $lockCalls))))
  $wizardText = [IO.File]::ReadAllText($Wizard) + [IO.File]::ReadAllText($Steps) + [IO.File]::ReadAllText($WorldUi) + [IO.File]::ReadAllText($VoiceUi) + [IO.File]::ReadAllText($DbUi) + [IO.File]::ReadAllText($RuUi)
  $wizardUrl = [regex]::Match($wizardText, "(?m)^\`$UpdateRepo = '([^']+)'").Groups[1].Value
  $stepUrl = [regex]::Match([IO.File]::ReadAllText($Step23), "\[string\]\`$RepoUrl = '([^']+)'").Groups[1].Value
  Check 'the wizard asks the same main repository as the default of step 23' (($wizardUrl -ne '') -and ($wizardUrl -eq $stepUrl))
  foreach ($file in $Wizard, $Steps, $WorldUi, $VoiceUi, $DbUi, $RuUi, $RecordScript, $FirePeScript) {
    $errs = $null; $tokens = $null
    $ast = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$tokens, [ref]$errs)
    $name = Split-Path -Leaf $file
    Check "$name parses without errors" ($errs.Count -eq 0)
    $noParam = @($ast.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true) | Where-Object { $_.Parameters -or (-not $_.Body.ParamBlock) } | ForEach-Object { $_.Name })
    Check "finding 16: every function of $name declares its parameters with param()$(if ($noParam) { ': ' + ($noParam -join ', ') })" ($noParam.Count -eq 0)
  }
  $stepsAst = [System.Management.Automation.Language.Parser]::ParseFile($Steps, [ref]$null, [ref]$null)
  $loose = @($stepsAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  Check 'round 6: 00_wizard_steps.ps1 has only functions (no top-level code); 00_wizard.ps1 dot-sources it' (($loose.Count -eq 0) -and ([IO.File]::ReadAllText($Wizard) -match "(?m)^\. \(Join-Path \`$Setup '00_wizard_steps\.ps1'\)"))
  $recordAst = [System.Management.Automation.Language.Parser]::ParseFile($RecordScript, [ref]$null, [ref]$null)
  $recordLoose = @($recordAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  Check '03.12: 09_build_record.ps1 has only functions; 00_wizard.ps1 and 09_build_bots.ps1 dot-source it' (($recordLoose.Count -eq 0) -and (-not $recordAst.ParamBlock) -and ([IO.File]::ReadAllText($Wizard) -match "(?m)^\. \(Join-Path \`$Setup '09_build_record\.ps1'\)") -and ([IO.File]::ReadAllText($Step09) -match "(?m)^  \. \`$recordScript"))
  foreach ($file in $Wizard, $Steps, $WorldUi, $VoiceUi, $DbUi, $RuUi) { Check "round 6: $(Split-Path -Leaf $file) is well under 800 lines ($(@([IO.File]::ReadAllLines($file)).Count))" (@([IO.File]::ReadAllLines($file)).Count -lt 700) }
  $worldUiAst = [System.Management.Automation.Language.Parser]::ParseFile($WorldUi, [ref]$null, [ref]$null)
  $worldUiLoose = @($worldUiAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  $wizardSource = [IO.File]::ReadAllText($Wizard)
  Check '03.12: 00_wizard_world.ps1 has only functions; 00_wizard.ps1 dot-sources 23_world.ps1 and then 00_wizard_world.ps1 (after 00_wizard_steps.ps1)' (($worldUiLoose.Count -eq 0) -and (-not $worldUiAst.ParamBlock) -and ($wizardSource -match "(?m)^\. \(Join-Path \`$Setup '23_world\.ps1'\)\r?\n\. \(Join-Path \`$Setup '00_wizard_world\.ps1'\)") -and ($wizardSource.IndexOf("'00_wizard_steps.ps1')") -lt $wizardSource.IndexOf("'00_wizard_world.ps1')")))
  # 10.12 (owner's quiz): 00_wizard_voice.ps1 - only functions, dot-sourced right after 00_wizard_world.ps1 (a comment line between them).
  $voiceUiAst = [System.Management.Automation.Language.Parser]::ParseFile($VoiceUi, [ref]$null, [ref]$null)
  $voiceUiLoose = @($voiceUiAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  $voiceLoadForm = "(?m)^\. \(Join-Path \`$Setup '00_wizard_world\.ps1'\)\r?\n(#[^\r\n]*\r?\n)?\. \(Join-Path \`$Setup '00_wizard_voice\.ps1'\)"
  Check '10.12: 00_wizard_voice.ps1 has only functions; 00_wizard.ps1 dot-sources it right after 00_wizard_world.ps1' (($voiceUiLoose.Count -eq 0) -and (-not $voiceUiAst.ParamBlock) -and ($wizardSource -match $voiceLoadForm))
  Check 'spoil caught: 00_wizard.ps1 without the line that dot-sources 00_wizard_voice.ps1' (-not ($wizardSource.Replace(". (Join-Path `$Setup '00_wizard_voice.ps1')", '') -match $voiceLoadForm))
  # 24.12 (owner's quiz "move the Database step out", ADR-0106): 00_wizard_db.ps1 - only functions, no param(); 00_wizard.ps1
  # dot-sources it once at the top level before the first call of Get-L2Steps and keeps it in the print.
  $dbDot = ". (Join-Path `$Setup '00_wizard_db.ps1')"
  function Test-DbWiring {
    param($windowText, $dbSource)
    $dbTree = [System.Management.Automation.Language.Parser]::ParseInput($dbSource, [ref]$null, [ref]$null)
    $dbLoose = @($dbTree.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
    $windowTree = [System.Management.Automation.Language.Parser]::ParseInput($windowText, [ref]$null, [ref]$null)
    $dotAt = @($windowTree.EndBlock.Statements | Where-Object { $_.Extent.Text -ceq $dbDot } | ForEach-Object { $_.Extent.StartOffset })
    $stepsCalls = $windowTree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Get-L2Steps') }, $true)
    $stepsAt = @($stepsCalls | ForEach-Object { $_.Extent.StartOffset })
    if (($dbLoose.Count -ne 0) -or $dbTree.ParamBlock -or ($dotAt.Count -ne 1) -or ($stepsAt.Count -eq 0)) { return $false }
    $printHas = (Get-L2WizardPrint $Setup) -match '(^|;)00_wizard_db\.ps1=[0-9A-F]{64}(;|$)'
    return ($printHas -and ($dotAt[0] -lt ($stepsAt | Measure-Object -Minimum).Minimum))
  }
  $dbSourceNow = [IO.File]::ReadAllText($DbUi)
  Check '24.12: 00_wizard_db.ps1 has only functions, no param(); 00_wizard.ps1 dot-sources it before the first Get-L2Steps; the print keeps it' (Test-DbWiring $wizardSource $dbSourceNow)
  Check 'spoil caught (24.12): 00_wizard.ps1 without the line that dot-sources 00_wizard_db.ps1' ($wizardSource.Contains($dbDot) -and (-not (Test-DbWiring $wizardSource.Replace($dbDot, '# no step 2') $dbSourceNow)))
  Check 'spoil caught (24.12): 00_wizard_db.ps1 dot-sourced after the first Get-L2Steps' (-not (Test-DbWiring ($wizardSource.Replace($dbDot, '# no step 2') + "`r`n$dbDot`r`n") $dbSourceNow))
  Check 'spoil caught (24.12): a copy of 00_wizard_db.ps1 with top-level code' (-not (Test-DbWiring $wizardSource ($dbSourceNow + "`r`n`$dbStepSeen = 1`r`n")))

  # 16.12 (owner's decision): setup\26_client_ru_state.ps1 - only functions, dot-sourced and in the print, its memo made in 00_wizard.ps1, the
  # state taken by Get-L2State from the client and the project folder.
  $ruUiAst = [System.Management.Automation.Language.Parser]::ParseFile($RuUi, [ref]$null, [ref]$null)
  $ruUiLoose = @($ruUiAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  $ruLoad = ". (Join-Path `$Setup '26_client_ru_state.ps1')"
  function Test-RuWiring {
    param($windowText, $stateText)
    return (($windowText -match ('(?m)^' + [regex]::Escape($ruLoad) + '\r?$')) -and ($windowText -match '(?m)^\$script:RuMemo = @\{\}\r?$') -and ((Get-L2WizardPrint $Setup) -match '(^|;)26_client_ru_state\.ps1=[0-9A-F]{64}(;|$)') -and ($stateText -match '(?m)^  \$st\.Ru = Get-L2ClientRuView -ClientDir \(Join-Path \$Root ''client''\) -RootDir \$Root\b') -and ($stateText -match '(?m)^  \$st\.RuGame = Test-L2ClientRuGame\r?$'))
  }
  Check '16.12: 26_client_ru_state.ps1 has only functions; 00_wizard.ps1 dot-sources it, keeps it in the print and makes its memo; Get-L2State takes the state and the sign of a running game' (($ruUiLoose.Count -eq 0) -and (-not $ruUiAst.ParamBlock) -and (Test-RuWiring $wizardSource ([IO.File]::ReadAllText($Steps))))
  Check 'spoil caught (16.12): 00_wizard.ps1 that does not load 26_client_ru_state.ps1' ($wizardSource.Contains($ruLoad) -and (-not (Test-RuWiring $wizardSource.Replace($ruLoad, '') ([IO.File]::ReadAllText($Steps)))))

  "== the state of step 8 on temporary repositories (finding 13)"
  $seed = Join-Path $Work 'seed'
  Invoke-TestGit $null @('init', '-q', $seed) | Out-Null
  Invoke-TestGit $seed @('symbolic-ref', 'HEAD', 'refs/heads/main') | Out-Null
  Write-TestFile $seed 'setup/23_update.ps1' '# the updater'
  Write-TestFile $seed 'README.txt' 'v1'
  $v1 = Save-TestCommit $seed 'v1'
  Write-TestFile $seed 'README.txt' 'v2'
  $v2 = Save-TestCommit $seed 'v2'
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'stage') | Out-Null
  Write-TestFile $seed 'stage.txt' 'stage'
  $stageSha = Save-TestCommit $seed 'stage'
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'dev', $v1) | Out-Null
  Invoke-TestGit $seed @('rm', '-q', 'setup/23_update.ps1') | Out-Null
  $devSha = Save-TestCommit $seed 'dev'
  $bare = Join-Path $Work 'main.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $seed, $bare) | Out-Null
  $heads = Get-L2RemoteHeads $bare
  Check 'remote heads: main / stage / dev tips of the bare repository' ($heads -and ($heads.main -eq $v2) -and ($heads.stage -eq $stageSha) -and ($heads.dev -eq $devSha))
  Check 'remote heads: a repository that does not answer - $null' ($null -eq (Get-L2RemoteHeads (Join-Path $Work 'no_such_repo.git')))
  $proj = Join-Path $Work 'proj'
  Invoke-TestGit $null @('clone', '-q', $bare, $proj) | Out-Null
  Invoke-TestGit $proj @('checkout', '-q', '-B', 'main', $v1) | Out-Null
  $upd = Get-L2UpdateState $proj $heads
  Check 'state behind: branch main, its SHA, newer by 1 commit, not a ZIP, not broken' (($upd.Branch -eq 'main') -and ($upd.Sha -eq $v1) -and $upd.Newer -and (-not $upd.Latest) -and ($upd.Count -eq 1) -and (-not $upd.Zip) -and (-not $upd.Broken))
  Check 'state: the downloaded dev tip has no updater, main and stage have' ((@($upd.NoUpdater) -join ',') -eq 'dev')
  Invoke-TestGit $proj @('checkout', '-q', '-B', 'main', $v2) | Out-Null
  $upd = Get-L2UpdateState $proj $heads
  Check 'state at the tip: up to date' ($upd.Latest -and (-not $upd.Newer))
  $upd = Get-L2UpdateState $proj @{ main = ('a' * 40); stage = ''; dev = '' }
  Check 'state: a tip not downloaded yet - newer, count unknown' ($upd.Newer -and ($upd.Count -eq -1))
  $upd = Get-L2UpdateState $proj $null
  Check 'state without an answer of the main repository: branch known, neither newer nor up to date' (($upd.Branch -eq 'main') -and (-not $upd.Newer) -and (-not $upd.Latest))
  Invoke-TestGit $proj @('checkout', '-q', '-b', 'feature/x') | Out-Null
  $upd = Get-L2UpdateState $proj $heads
  Check 'state on a working branch: its name, neither newer nor up to date' (($upd.Branch -eq 'feature/x') -and (-not $upd.Newer) -and (-not $upd.Latest))
  $zipDir = Join-Path $Work 'zip'
  New-Item -ItemType Directory -Force -Path $zipDir | Out-Null
  Check 'state of a ZIP install (no .git)' ((Get-L2UpdateState $zipDir $heads).Zip)
  Invoke-TestGit $null @('init', '-q', $zipDir) | Out-Null
  $upd = Get-L2UpdateState $zipDir $heads
  Check 'state of a .git without a commit (a run killed after git init): a ZIP install' ($upd.Zip -and (-not $upd.Broken))
  $outer = Join-Path $Work 'outer'
  Invoke-TestGit $null @('init', '-q', $outer) | Out-Null
  $broken = Join-Path $outer 'proj'
  New-Item -ItemType Directory -Force -Path (Join-Path $broken '.git') | Out-Null
  $upd = Get-L2UpdateState $broken $heads
  Check 'finding 13: an empty .git inside another repository - Broken (what git said), not Zip' ($upd.Broken -and (-not $upd.Zip))
  $brokenFile = Join-Path $Work 'brokenfile'
  Write-TestFile $brokenFile '.git' 'gitdir: C:/no/such/gitdir'
  $upd = Get-L2UpdateState $brokenFile $heads
  Check 'finding 13: a .git file pointing nowhere - Broken, not Zip' ($upd.Broken -and (-not $upd.Zip))
  $recordFile = Join-Path $Work 'before.txt'
  [IO.File]::WriteAllText($recordFile, "branch=main`r`ncommit=$v1`r`ntime=2026-12-02 10:00:00`r`nbackup=backup\update_20261202_100000`r`ntarget=stage`r`nafter=$v2`r`n", $Utf8)
  $record = Read-L2UpdateBefore $recordFile
  Check 'the record of the last update is read (branch, commit, backup); no record - $null' ($record -and ($record.branch -eq 'main') -and ($record.commit -eq $v1) -and ($record.backup -eq 'backup\update_20261202_100000') -and ($null -eq (Read-L2UpdateBefore (Join-Path $Work 'none.txt'))))
  Check 'short SHA: 7 letters, none for none' (((Get-L2ShortSha $v1) -eq $v1.Substring(0, 7)) -and ((Get-L2ShortSha 'none') -eq 'none'))

  "== the locks on real handles (findings 12 and 14)"
  $Logs = Join-Path $Work 'logs'
  New-Item -ItemType Directory -Force -Path $Logs | Out-Null
  Check 'no lock file: nothing held' (@(Get-L2HeldLocks $Logs).Count -eq 0)
  $lock23 = Enter-L2StepLock (Join-Path $Logs '23_update.lock') 'token23'
  Check 'the 23 lock held: 23' ((@(Get-L2HeldLocks $Logs) -join ',') -eq '23')
  Check 'the token of a held lock can be read' ((Test-L2StepLock (Join-Path $Logs '23_update.lock')).Token -eq 'token23')
  Check 'a second holder of the same lock is refused' ($null -eq (Enter-L2StepLock (Join-Path $Logs '23_update.lock') 'other'))
  $lock09 = Enter-L2StepLock (Join-Path $Logs '09_build_bots.lock') ''
  Check 'both held: 23 and 09' ((@(Get-L2HeldLocks $Logs) -join ',') -eq '23,09')
  $setupDir = Join-Path $Root 'setup'
  $serverAct = @{ Label = 'Start the server'; File = (Join-Path $Root ('start_' + 'server.bat')); Kind = 'run' }
  $stepAct = @{ Label = 'Update: Stable (main)'; File = (Join-Path $setupDir '23_update.bat'); Kind = 'run' }
  $runAct = @{ Label = 'Build the bots'; File = (Join-Path $setupDir '09_build_bots.bat'); Kind = 'run' }
  $folderAct = @{ Label = 'Open geodata_src'; File = (Join-Path $Root 'geodata_src'); Kind = 'folder' }
  $undoAct = @{ File = (Join-Path $setupDir '23_update_undo.bat'); Kind = 'confirm' }
  $heldNow = @(Get-L2HeldLocks $Logs)
  Check 'a lock held by a step started elsewhere: the server button waits' (Test-L2ClickBlocked $serverAct $null $false $setupDir $heldNow)
  Check 'a lock held: a step button and a confirm button wait' ((Test-L2ClickBlocked $runAct $null $false $setupDir $heldNow) -and (Test-L2ClickBlocked $undoAct $null $false $setupDir $heldNow))
  Check 'a lock held: opening a folder does not wait' (-not (Test-L2ClickBlocked $folderAct $null $false $setupDir $heldNow))
  $lock23.Dispose()
  $lock09.Dispose()
  $heldNow = @(Get-L2HeldLocks $Logs)
  Check 'the locks released: nothing held' ($heldNow.Count -eq 0)
  Check 'finding 14: a step of setup\ runs from the window - the server button waits' (Test-L2ClickBlocked $serverAct $stepAct $true $setupDir $heldNow)
  Check 'a step runs: another step and a confirm action wait, a folder does not' ((Test-L2ClickBlocked $runAct $stepAct $true $setupDir $heldNow) -and (Test-L2ClickBlocked $undoAct $stepAct $true $setupDir $heldNow) -and (-not (Test-L2ClickBlocked $folderAct $stepAct $true $setupDir $heldNow)))
  Check 'the server started from the window runs: the steps do not wait' (-not (Test-L2ClickBlocked $runAct $serverAct $true $setupDir $heldNow))
  Check 'the step is over, no lock: nothing waits' (-not (Test-L2ClickBlocked $serverAct $stepAct $false $setupDir $heldNow))

  "== the last end line of a log, the wizard's name"
  [IO.File]::WriteAllText((Join-Path $Logs '09_build_bots.log'), "09_build_bots`r`n`r`nSETUP 09 FAILED: Another build is running (lock)`r`n== 9. ==`r`n`r`nSETUP 09 FINISHED - start`r`n", $Utf8)
  Check 'a refusal in the middle, FINISHED at the end: the build counts as finished' (Test-L2LogEnd '09_build_bots.log' 'SETUP 09 FINISHED')
  [IO.File]::WriteAllText((Join-Path $Logs '09_build_bots.log'), "09_build_bots`r`nSETUP 09 FINISHED - start`r`n`r`nSETUP 09 FAILED: Step 23 (update) is running`r`n", $Utf8)
  Check 'FINISHED, then a refusal at the end: not finished' (-not (Test-L2LogEnd '09_build_bots.log' 'SETUP 09 FINISHED'))
  Check 'no log: not finished' (-not (Test-L2LogEnd 'none.log' 'SETUP 09 FINISHED'))
  $fakeSetup = Join-Path $Work 'fakesetup'
  New-Item -ItemType Directory -Force -Path $fakeSetup | Out-Null
  Check 'the wizard name: 00_wizard.bat when setup\ has none' ((Get-L2WizardName $fakeSetup) -eq '00_wizard.bat')
  Write-TestFile $fakeSetup '00_wizard.bat' '@echo off'
  Check 'the wizard name: the .bat of the wizard that is there' ((Get-L2WizardName $fakeSetup) -eq '00_wizard.bat')
  # 04.12 (owner's quiz): wizard_stale names the wizard there now - also the case of a moved wizard (its own file gone: another print).
  Check 'after a run the status line says the short wizard_stale_status (Get-L2StaleStatus) when the files of the window changed' ($wizardText -match "if \(\`$script:WizardStale\) \{ \`$lblStatus\.Text = \(Get-L2StaleStatus\) \}")

  "== step 8 of the wizard with a stopped run (Get-L2Steps on a made-up state; T answers with the key)"
  function T { param($key) return $key }
  $UpdateBranches = @('main', 'stage', 'dev')
  $record = @{ branch = 'main'; commit = $v1; time = '2026-12-02 10:00:00'; backup = 'backup\update_1' }
  $fakeState = @{ Git = $true; Db = @(); UpdBefore = $record; UpdPending = $true; ServerRunning = $false
    Upd = @{ Zip = $false; Broken = ''; Sha = $v2; Branch = 'main'; Heads = $heads; Latest = $true; Newer = $false; Count = 0; NoUpdater = @() } }
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  $undoActs = @($step8.Actions | Where-Object { "$($_.File)" -like '*23_update_undo.bat' })
  Check 'finding 9 of the review: a record and the pointer - one undo button, about the stopped run (a_upd_pending, q_upd_pending)' (($undoActs.Count -eq 1) -and ($undoActs[0].Label -eq 'a_upd_pending') -and ($undoActs[0].Question -eq 'q_upd_pending') -and (@($step8.Lines) -contains 'upd_pending'))
  $fakeState.UpdPending = $false
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  $undoActs = @($step8.Actions | Where-Object { "$($_.File)" -like '*23_update_undo.bat' })
  Check 'a record, no pointer - the undo of the version (a_upd_undo, q_upd_undo)' (($undoActs.Count -eq 1) -and ($undoActs[0].Label -eq 'a_upd_undo') -and ($undoActs[0].Question -eq 'q_upd_undo'))
  $fakeState.UpdPending = $true
  $fakeState.UpdRunning = $true
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  $undoActs = @($step8.Actions | Where-Object { "$($_.File)" -like '*23_update_undo.bat' })
  Check 'section 9: the pointer while the lock of 23 is held - "an update is running" (upd_running), not "stopped"; no put-back button' ((@($step8.Lines) -contains 'upd_running') -and (-not (@($step8.Lines) -contains 'upd_pending')) -and (-not ($undoActs | Where-Object { $_.Label -eq 'a_upd_pending' })))
  $fakeState.UpdRunning = $false
  $fakeState.UpdRestored = $true
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  Check 'section 10: the pointer, restored=files, a readable .git - "the files are back, git is left" (upd_pending_git), the put-back button' ((@($step8.Lines) -contains 'upd_pending_git') -and (-not (@($step8.Lines) -contains 'upd_pending')) -and (@($step8.Actions | Where-Object { $_.Label -eq 'a_upd_pending' }).Count -eq 1))
  $fakeState.Upd = @{ Zip = $false; Broken = 'fatal: not a git repository'; Heads = $heads; NoUpdater = @() }
  $fakeState.UpdRestored = $false
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  Check 'section 9: a broken .git, the pointer, the files not back yet - "the button puts the files back", the button is there (fix)' ((@($step8.Lines) -contains 'upd_broken_pending_files') -and ($step8.Status -eq 'fix') -and (@($step8.Actions | Where-Object { $_.Label -eq 'a_upd_pending' }).Count -eq 1))
  $fakeState.UpdRestored = $true
  $step8 = @(Get-L2Steps $fakeState | Where-Object { $_.Id -eq 'update' })[0]
  Check 'a broken .git, the pointer, restored=files - the way out (upd_broken_pending), blocked, no buttons' ((@($step8.Lines) -contains 'upd_broken_pending') -and ($step8.Status -eq 'blocked') -and ($step8.Actions.Count -eq 0))
  $pointerDir = Join-Path $Work 'pointer'
  Write-TestFile $pointerDir 'setup/logs/23_update_pending.txt' "backup=backup\update_1`r`nop=rollback`r`n"
  Write-TestFile $pointerDir 'backup/update_1/tx.txt' "format=1`r`nop=update`r`n"
  $pointerFile = Join-Path $pointerDir 'setup\logs\23_update_pending.txt'
  $restoredBefore = Test-L2PendingRestored $pointerDir $pointerFile
  Write-TestFile $pointerDir 'backup/update_1/tx.txt' "format=1`r`nop=update`r`nrestored=files`r`n"
  Check 'Test-L2PendingRestored: reads tx.txt of the backup the pointer names (restored=files)' ((-not $restoredBefore) -and (Test-L2PendingRestored $pointerDir $pointerFile) -and (-not (Test-L2PendingRestored $pointerDir (Join-Path $Work 'none.txt'))))

  "== the record of a build (setup\09_build_record.ps1) on a temporary project (03.12, the owner's finding 1)"
  foreach ($fn in 'Get-L2BuildInputs', 'Get-L2BuildHash', 'New-L2BuildRecord', 'Save-L2BuildRecord', 'Read-L2BuildRecord', 'Compare-L2BuildRecord') { Set-Item "function:$fn" (Get-Body $RecordScript $fn) }
  $bp = Join-Path $Work 'buildproj'
  $bpRecord = Join-Path $bp 'server\setup_state\bots_built.txt'
  foreach ($rel in 'src/aibots/AiA.java', 'src/aibots/web/index.html', 'src/datapack/multisell/100.xml', 'kb/a.json', 'setup/09_build_bots.ps1', 'setup/09_build_record.ps1', 'setup/10_server_rules.ps1', 'setup/10_rules_keep.ps1', 'docs/notes.md') { Write-TestFile $bp $rel "content of $rel" }
  Write-TestFile $bp 'src/aibots/AiA.java' 'class AiA { }'
  # A fresh record of the project as it is now (the build of step 09).
  function Save-TestRecord { $snap = New-L2BuildRecord $bp; Save-L2BuildRecord $bpRecord $snap.Text; return $snap }
  function Set-TestTime { param($rel, [DateTime]$when) [IO.File]::SetLastWriteTimeUtc((Join-Path $bp $rel), $when) }
  $snap = Save-TestRecord
  $recordBytes = [IO.File]::ReadAllBytes($bpRecord)
  $recordText = [Text.Encoding]::UTF8.GetString($recordBytes)
  $recordRows = @($recordText.Substring(0, $recordText.Length - 2).Split([string[]]@("`r`n"), [StringSplitOptions]::None))
  $recordPaths = @($recordRows | Select-Object -Skip 1 | ForEach-Object { $_.Split([char]9)[1] })
  $sortedPaths = [string[]]@($recordPaths)
  [Array]::Sort($sortedPaths, [StringComparer]::Ordinal)
  Check "the record: 8 inputs (src\ all folders, kb\*.json, the four steps; not docs\), count $($snap.Count)" (($snap.Count -eq 8) -and ($recordPaths.Count -eq 8) -and (-not ($recordPaths | Where-Object { $_ -like 'docs*' })) -and ($recordPaths -contains 'src\aibots\web\index.html') -and ($recordPaths -contains 'setup\09_build_record.ps1'))
  Check 'the record: "format<TAB>1" first, CRLF, no BOM, sorted ordinal, file<TAB>path<TAB>length<TAB>ticks<TAB>SHA-256 upper hex' (($recordRows[0] -ceq "format`t1") -and ($recordBytes[0] -ne 0xEF) -and ($recordText.EndsWith("`r`n")) -and (($recordText -replace "`r`n", '') -notmatch "[`r`n]") -and ((@($recordPaths) -join '|') -ceq ($sortedPaths -join '|')) -and (-not ($recordRows | Select-Object -Skip 1 | Where-Object { $_ -cnotmatch "^file`t[^`t]+`t\d+`t\d+`t[0-9A-F]{64}$" })))
  $javaFile = Join-Path $bp 'src\aibots\AiA.java'
  $javaRow = @($recordRows | Where-Object { $_.StartsWith("file`tsrc\aibots\AiA.java`t") })
  Check 'the record: the row of a file has its length, its time (ticks UTC) and its SHA-256' (($javaRow.Count -eq 1) -and ($javaRow[0] -ceq "file`tsrc\aibots\AiA.java`t$((Get-Item -LiteralPath $javaFile).Length)`t$((Get-Item -LiteralPath $javaFile).LastWriteTimeUtc.Ticks)`t$((Get-FileHash -LiteralPath $javaFile -Algorithm SHA256).Hash)"))
  $memo = @{}
  $verdict = Compare-L2BuildRecord $bp $bpRecord $memo
  Check 'right after the build: same, nothing changed, nothing hashed' (($verdict.State -eq 'same') -and (@($verdict.Changed).Count -eq 0) -and ($memo.Count -eq 0))
  # A new ZIP where only docs changed: every file gets the time of the commit, the content of the inputs is the same.
  $commitTime = [DateTime]::new(2026, 12, 3, 2, 3, 0, [DateTimeKind]::Utc)
  foreach ($rel in $recordPaths) { Set-TestTime $rel $commitTime }
  Write-TestFile $bp 'docs/notes.md' 'new docs'
  $verdict = Compare-L2BuildRecord $bp $bpRecord $memo
  Check 'a new ZIP with changes only in docs (other times, the same content): same, each input hashed once (memo 8)' (($verdict.State -eq 'same') -and ($memo.Count -eq 8))
  # The memo: the second check does not read the files - a file held by another program is still "same".
  $held = New-Object IO.FileStream($javaFile, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::None)
  try {
    $again = Compare-L2BuildRecord $bp $bpRecord $memo
    $noMemo = $null; $threw = $false
    try { $noMemo = Compare-L2BuildRecord $bp $bpRecord @{} } catch { $threw = $true }
  } finally { $held.Dispose() }
  Check 'the memo: the second check hashes nothing (the held file is not read: same, memo still 8)' (($again.State -eq 'same') -and ($memo.Count -eq 8))
  Check 'a file that cannot be read (FileShare.None) and is not in the memo: changed, no exception' ((-not $threw) -and ($noMemo.State -eq 'changed') -and ((@($noMemo.Changed) -join '|') -eq 'src\aibots\AiA.java'))
  # The owner's case: the build is newer than the commit, the file has another content of the same length and an OLDER time.
  $null = Save-TestRecord
  Write-TestFile $bp 'src/aibots/AiA.java' 'class AiB { }'
  Set-TestTime 'src\aibots\AiA.java' $commitTime.AddDays(-30)
  $verdict = Compare-L2BuildRecord $bp $bpRecord @{}
  Check 'the owner''s case: an older time, the same length, another content - changed (that file)' (($verdict.State -eq 'changed') -and ((@($verdict.Changed) -join '|') -eq 'src\aibots\AiA.java'))
  # Spoiled copies: by the time only (the old check) / without the hash - each must fail its check.
  $compareText = (Get-FunctionAst $RecordScript 'Compare-L2BuildRecord').Body.Extent.Text
  $hashLine = 'if ($fileSha -ne $row[2]) { $diff.Add($inputRel) }'
  $timeLine = 'if ($ticks -eq $row[1]) { continue }'
  Check 'spoil: the parts of Compare-L2BuildRecord the spoiled copies change are there' ($compareText.Contains($hashLine) -and $compareText.Contains($timeLine))
  Set-Item function:Compare-SpoiledNoHash (New-SpoiledBlock $compareText $hashLine '')
  Set-Item function:Compare-SpoiledByTime (New-SpoiledBlock $compareText $timeLine 'if ($ticks -ne $row[1]) { $diff.Add($inputRel) }; continue')
  Check 'spoil caught: without the hash the owner''s case is taken as same' ((Compare-SpoiledNoHash $bp $bpRecord @{}).State -eq 'same')
  Write-TestFile $bp 'src/aibots/AiA.java' 'class AiA { }'
  Set-TestTime 'src\aibots\AiA.java' $commitTime.AddDays(1)
  Check 'the same content back (another time): same again' ((Compare-L2BuildRecord $bp $bpRecord @{}).State -eq 'same')
  Check 'spoil caught: by the time only, a new ZIP with the same content asks for a rebuild' ((Compare-SpoiledByTime $bp $bpRecord @{}).State -eq 'changed')
  Write-TestFile $bp 'src/aibots/AiA.java' 'class AiA { int x; }'
  Check 'another length: changed' ((@((Compare-L2BuildRecord $bp $bpRecord @{}).Changed) -join '|') -eq 'src\aibots\AiA.java')
  $null = Save-TestRecord
  Write-TestFile $bp 'src/datapack/new.xml' '<new />'
  Remove-Item -LiteralPath (Join-Path $bp 'src\aibots\web\index.html') -Force
  $verdict = Compare-L2BuildRecord $bp $bpRecord @{}
  Check 'a file added and a file gone under src\: changed, both, sorted ordinal' (($verdict.State -eq 'changed') -and ((@($verdict.Changed) -join '|') -ceq 'src\aibots\web\index.html|src\datapack\new.xml'))
  $null = Save-TestRecord
  Write-TestFile $bp 'kb/sub/y.json' '{}'
  Write-TestFile $bp 'kb/x.txt' 'text'
  Check 'kb\sub\y.json and kb\x.txt are not inputs: same' ((Compare-L2BuildRecord $bp $bpRecord @{}).State -eq 'same')
  Write-TestFile $bp 'kb/x.json' '{}'
  $verdict = Compare-L2BuildRecord $bp $bpRecord @{}
  Check 'kb\x.json added: changed (kb\x.json)' (($verdict.State -eq 'changed') -and ((@($verdict.Changed) -join '|') -eq 'kb\x.json'))
  $null = Save-TestRecord
  Write-TestFile $bp 'setup/10_server_rules.ps1' 'the project changed step 10'
  $verdict = Compare-L2BuildRecord $bp $bpRecord @{}
  Check 'setup\10_server_rules.ps1 changed: changed' (($verdict.State -eq 'changed') -and ((@($verdict.Changed) -join '|') -eq 'setup\10_server_rules.ps1'))
  $null = Save-TestRecord
  Check 'the record of the inputs as they are: same' ((Compare-L2BuildRecord $bp $bpRecord @{}).State -eq 'same')
  $goodText = [IO.File]::ReadAllText($bpRecord)
  $verdict = Compare-L2BuildRecord $bp (Join-Path $bp 'server\setup_state\none.txt') @{}
  Check 'no record: none' (($verdict.State -eq 'none') -and (@($verdict.Changed).Count -eq 0))
  $badCases = [ordered]@{
    'another format' = $goodText.Replace("format`t1", "format`t2")
    'its last line is cut' = $goodText.Substring(0, $goodText.Length - 2)
    'line 2 is not a record' = $goodText.Replace("file`tkb\a.json`t", "file`tkb\a.json`tx")
    'line 3 repeats a file' = ("format`t1`r`n" + (@($goodText.Split([string[]]@("`r`n"), [StringSplitOptions]::None))[1]) + "`r`n" + (@($goodText.Split([string[]]@("`r`n"), [StringSplitOptions]::None))[1]) + "`r`n")
  }
  foreach ($why in $badCases.Keys) {
    [IO.File]::WriteAllText($bpRecord, $badCases[$why], $Utf8)
    $verdict = $null; $threw = $false
    try { $verdict = Compare-L2BuildRecord $bp $bpRecord @{} } catch { $threw = $true }
    Check "a broken record ($why): bad, the reason, no exception" ((-not $threw) -and ($verdict.State -eq 'bad') -and ($verdict.Why -eq $why))
  }
  [IO.File]::WriteAllText($bpRecord, $goodText, $Utf8)
  $held = New-Object IO.FileStream($bpRecord, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::None)
  try { $verdict = $null; $threw = $false; try { $verdict = Compare-L2BuildRecord $bp $bpRecord @{} } catch { $threw = $true } } finally { $held.Dispose() }
  Check 'a record held by another program: bad (it cannot be read), no exception' ((-not $threw) -and ($verdict.State -eq 'bad') -and ($verdict.Why -like 'it cannot be read*'))
  Save-L2BuildRecord $bpRecord "format`t1`r`n"
  Check 'Save-L2BuildRecord replaces a record that is there (temporary file, then replace; no .tmp left)' (([IO.File]::ReadAllText($bpRecord) -ceq "format`t1`r`n") -and (-not (Test-Path -LiteralPath ($bpRecord + '.tmp'))))

  "== step 4 and step 7 of the wizard against the record (Get-L2Steps on made-up states; T answers with the key and its arguments)"
  function T { param($key) if ($args.Count -gt 0) { return "$key|$($args -join '|')" } return $key }
  function Get-TestState {
    param($build)
    $made = @{ Zip = $true; Server = $true; BotsLogOk = $true; Kb = $true; DbLogOk = $true; ServerRunning = $false; Db = @(); Git = $false; Client = $true; LlmBin = $true; LlmAnswers = $false }
    if ($build) { $made.Build = $build }
    return $made
  }
  function Get-TestStep { param($made, $stepId, $stepsFn = 'Get-L2Steps') return @(& $stepsFn $made | Where-Object { $_.Id -eq $stepId })[0] }
  $five = @('kb\a.json', 'setup\10_server_rules.ps1', 'src\aibots\AiA.java', 'src\aibots\AiB.java', 'src\datapack\new.xml')
  $step4 = Get-TestStep (Get-TestState @{ State = 'same'; Changed = @(); Why = '' }) 'bots'
  # 10.12: the l2db.ru button is in every status of step 4 - "no button" is "no build button, only a_l2db".
  Check 'step 4, the record same: done (bots_done), no build button (only a_l2db)' (($step4.Status -eq 'done') -and (@($step4.Lines) -contains 'bots_done') -and ((@($step4.Actions | ForEach-Object { $_.Label }) -join ',') -eq 'a_l2db'))
  $step4 = Get-TestStep (Get-TestState @{ State = 'none'; Changed = @(); Why = '' }) 'bots'
  Check 'step 4, no record (an older step 09): ready, bots_norecord, the build button' (($step4.Status -eq 'ready') -and (@($step4.Lines) -contains 'bots_norecord') -and (@($step4.Actions | Where-Object { $_.Label -eq 'a_bots' }).Count -eq 1))
  $changedState = Get-TestState @{ State = 'changed'; Changed = $five; Why = '' }
  $step4 = Get-TestStep $changedState 'bots'
  Check 'step 4, files changed: ready, bots_changed with the count and three paths + ", ...", the build button' (($step4.Status -eq 'ready') -and (@($step4.Lines) -contains 'bots_changed|5|kb\a.json, setup\10_server_rules.ps1, src\aibots\AiA.java, ...') -and (@($step4.Actions | Where-Object { $_.Label -eq 'a_bots' }).Count -eq 1))
  $step4 = Get-TestStep (Get-TestState @{ State = 'changed'; Changed = @('kb\a.json', 'src\x.java'); Why = '' }) 'bots'
  Check 'step 4, two files changed: both paths, no ", ..."' (@($step4.Lines) -contains 'bots_changed|2|kb\a.json, src\x.java')
  $step4 = Get-TestStep (Get-TestState @{ State = 'bad'; Changed = @(); Why = 'another format' }) 'bots'
  Check 'step 4, a broken record: ready, bots_badrecord with the reason' (($step4.Status -eq 'ready') -and (@($step4.Lines) -contains 'bots_badrecord|another format'))
  $noBuild = $null; $threw = $false
  try { $noBuild = Get-TestStep (Get-TestState $null) 'bots' } catch { $threw = $true }
  Check 'step 4, a state without Build: no error, not done' ((-not $threw) -and $noBuild -and ($noBuild.Status -ne 'done'))
  $runState = Get-TestState @{ State = 'changed'; Changed = $five; Why = '' }
  $runState.ServerRunning = $true
  $step4 = Get-TestStep $runState 'bots'
  Check 'step 4, files changed while the server runs: blocked, server_running, no build button (only a_l2db)' (($step4.Status -eq 'blocked') -and (@($step4.Lines) -contains 'server_running') -and ((@($step4.Actions | ForEach-Object { $_.Label }) -join ',') -eq 'a_l2db'))
  $step7 = Get-TestStep (Get-TestState @{ State = 'same'; Changed = @(); Why = '' }) 'play'
  Check 'step 7, the record same: no play_stale' (($step7.Status -eq 'info') -and (-not (@($step7.Lines) -contains 'play_stale')))
  $step7 = Get-TestStep $changedState 'play'
  $hintAt = [array]::IndexOf([object[]]@($step7.Lines), 'play_hint')
  Check 'step 7, an out-of-date build: play_stale right after play_hint, the status info, the server button stays' (($step7.Status -eq 'info') -and ($hintAt -ge 0) -and (@($step7.Lines)[$hintAt + 1] -eq 'play_stale') -and (@($step7.Actions | Where-Object { $_.Label -eq 'a_server' }).Count -eq 1))
  $step7 = Get-TestStep (Get-TestState $null) 'play'
  Check 'step 7, a state without Build: play_stale, no error' (@($step7.Lines) -contains 'play_stale')
  # 30.12 (owner's quiz): 6 GB too, and no size step 21 would refuse on this PC.
  function Get-MemoryView {
    param($ram, $heap, $stepsFn = 'Get-L2Steps')
    $memState = Get-TestState $null
    $memState.RamGb = $ram; $memState.HeapGb = $heap
    $play = Get-TestStep $memState 'play' $stepsFn
    $gbs = @($play.Actions | Where-Object { $_.Label -like 'a_mem|*' } | ForEach-Object { $_.Args -replace '^-Gb ', '' }) -join ','
    return "$gbs$(if (@($play.Lines) -contains 'mem_none') { ' none' })"
  }
  $memSeen = @(foreach ($pc in @(64, 4), @(32, 12), @(24, 16), @(23, 4), @(16, 4), @(15, 4), @(15, 6), @(14, 4), @(12, 4), @(8, 4), @(0, 4), @(0, 16), @(64, 24), @(12, 0)) { Get-MemoryView $pc[0] $pc[1] })
  Check "step 7, memory: the buttons by the memory of the PC and of the server ($($memSeen -join ' / '))" (($memSeen -join '/') -eq '6,8,12,16/6,8,16/6,8,12/6,8,12/6,8/6/ none/6/ none/ none/6,8,12,16/6,8,12/6,8,12,16/')
  $memStep = [IO.File]::ReadAllText((Join-Path $Setup '21_server_memory.ps1'))
  Check 'step 7, memory: the bound is that of step 21 (RAM - 8, not less than 2, whole GB)' ($memStep.Contains('$max = [math]::Max(2, $ram - 8)') -and $memStep.Contains('$ram = [math]::Floor((Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1GB)') -and (Get-FunctionText $Steps 'Get-L2MemorySizes').Contains('[math]::Max(2, $RamGb - 8)') -and (Get-FunctionText $Steps 'Get-L2RamGb').Contains('[math]::Floor((Get-CimInstance Win32_ComputerSystem -ErrorAction Stop).TotalPhysicalMemory / 1GB)'))
  $memRun = Get-TestState $null
  $memRun.RamGb = 64; $memRun.HeapGb = 4; $memRun.ServerRunning = $true
  Check 'step 7, memory: no buttons while the server runs' (@((Get-TestStep $memRun 'play').Actions | Where-Object { $_.Label -like 'a_mem|*' }).Count -eq 0)
  # Spoiled copy: step 4 "done" without the record - the "files changed" state must then fail its check.
  $stepsText = (Get-FunctionAst $Steps 'Get-L2Steps').Body.Extent.Text
  $sizesLine = 'Get-L2MemorySizes ([int]$st.RamGb)'
  Check 'spoil: the line of the sizes of the memory is there' $stepsText.Contains($sizesLine)
  Set-Item function:Get-SpoiledMemory (New-SpoiledBlock $stepsText $sizesLine 'Get-L2MemorySizes 0')
  Check 'spoil caught: sizes without looking at the PC - 16 GB are offered on a PC with 15' ((Get-MemoryView 15 4 'Get-SpoiledMemory') -eq '6,8,12,16')
  $doneLine = 'elseif ($st.BotsLogOk -and $st.Kb -and $buildSame)'
  Check 'spoil: the line of "done" of step 4 is there' $stepsText.Contains($doneLine)
  Set-Item function:Get-SpoiledSteps (New-SpoiledBlock $stepsText $doneLine 'elseif ($st.BotsLogOk -and $st.Kb)')
  Check 'spoil caught: step 4 done without looking at the record - files changed show as done' ((Get-TestStep $changedState 'bots' 'Get-SpoiledSteps').Status -eq 'done')

  "== 04.12 (owner's quiz): step 2 of the wizard with a server too old for utf8mb4 (Get-L2Steps on made-up states)"
  $oldDb = [pscustomobject]@{ Product = 'MySQL'; Version = '5.1'; Dir = 'C:\Program Files\MySQL\MySQL Server 5.1'; Service = 'MySQL'; State = 'Running'; Port = 3306; Answers = $true; TooOld = $true; Recommended = $false }
  $newDb = [pscustomobject]@{ Product = 'MariaDB'; Version = '12.0.2'; Dir = 'C:\Program Files\MariaDB 12.0'; Service = 'MariaDB'; State = 'Running'; Port = 3307; Answers = $true; TooOld = $false; Recommended = $true }
  $onlyOldState = Get-TestState $null
  $onlyOldState.Db = @($oldDb); $onlyOldState.DbRec = $null
  $mixedState = Get-TestState $null
  $mixedState.Db = @($newDb, $oldDb); $mixedState.DbRec = $newDb; $mixedState.Server = $false
  $noDbState = Get-TestState $null
  $noDbState.Db = @(); $noDbState.DbRec = $null
  $oldLine = 'db_old|MySQL|5.1|C:\Program Files\MySQL\MySQL Server 5.1'
  $dbStep = Get-TestStep $onlyOldState 'db'
  Check 'step 2, only MySQL 5.1 (TooOld): blocked, db_old for it, db_only_old instead of db_none' (($dbStep.Status -eq 'blocked') -and (@($dbStep.Lines) -contains $oldLine) -and (@($dbStep.Lines) -contains 'db_only_old') -and (-not (@($dbStep.Lines) -contains 'db_none')))
  $dbStep = Get-TestStep $mixedState 'db'
  Check 'step 2, MariaDB 12 recommended + MySQL 5.1: db_old for the old one only, db_rec, no db_only_old / db_none' ((@($dbStep.Lines) -contains $oldLine) -and (@($dbStep.Lines | Where-Object { "$_" -like 'db_old|*' }).Count -eq 1) -and (@($dbStep.Lines | Where-Object { "$_" -like 'db_rec|*' }).Count -eq 1) -and (-not (@($dbStep.Lines) -contains 'db_only_old')) -and (-not (@($dbStep.Lines) -contains 'db_none')))
  $dbStep = Get-TestStep $noDbState 'db'
  Check 'step 2, nothing found: db_none, no db_only_old' ((@($dbStep.Lines) -contains 'db_none') -and (-not (@($dbStep.Lines) -contains 'db_only_old')))
  # 05.12 (owner's quiz 3b): db_only_old only when every server found is too old - an old one next to a usable one without a client
  # (not recommended: no client) is not "only old".
  $noClientDb = [pscustomobject]@{ Product = 'MariaDB'; Version = '12.0.2'; Dir = 'C:\Program Files\MariaDB 12.0'; Client = $null; Service = 'MariaDB'; State = 'Running'; Port = 3307; Answers = $true; TooOld = $false; Recommended = $false }
  $oldNoClientState = Get-TestState $null
  $oldNoClientState.Db = @($oldDb, $noClientDb); $oldNoClientState.DbRec = $null
  $dbStep = Get-TestStep $oldNoClientState 'db'
  Check 'step 2, MySQL 5.1 + MariaDB 12 without a client: blocked, db_old for the old one, db_none, no db_only_old' (($dbStep.Status -eq 'blocked') -and (@($dbStep.Lines) -contains $oldLine) -and (@($dbStep.Lines) -contains 'db_none') -and (-not (@($dbStep.Lines) -contains 'db_only_old')))
  # 24.12 (owner's quiz "move the Database step out"): step 2 is Get-L2DbStep of 00_wizard_db.ps1 (its text with CRLF line ends). A spoil
  # of it takes the place of the real one for one probe - Get-L2Steps then gives the spoiled step 2 - and the real one is put back.
  $dbText = (Get-FunctionAst $DbUi 'Get-L2DbStep').Body.Extent.Text -replace '\r?\n', "`r`n"
  $dbReal = Get-Body $DbUi 'Get-L2DbStep'
  function Test-DbSpoil {
    param($old, $new, [scriptblock]$probe)
    Set-Item function:Get-L2DbStep (New-SpoiledBlock $dbText $old $new)
    try { return [bool](& $probe) } finally { Set-Item function:Get-L2DbStep $dbReal }
  }
  $onlyOldIf = 'if ((@($st.Db).Count -gt 0) -and (@($st.Db | Where-Object { -not $_.TooOld }).Count -eq 0)) {'
  Check 'spoil: the db_only_old line of step 2 is there' $dbText.Contains($onlyOldIf)
  Check 'spoil caught: db_only_old never chosen - only MySQL 5.1 shows db_none' (Test-DbSpoil $onlyOldIf 'if ($false) {' { @((Get-TestStep $onlyOldState 'db').Lines) -contains 'db_none' })
  Check 'spoil caught: db_only_old always - nothing found shows db_only_old' (Test-DbSpoil $onlyOldIf 'if ($true) {' { @((Get-TestStep $noDbState 'db').Lines) -contains 'db_only_old' })
  $anyOldIf = 'if (@($st.Db | Where-Object { $_.TooOld }).Count -gt 0) {'
  Check 'spoil caught: db_only_old for any old one (04.12) - MySQL 5.1 + MariaDB 12 without a client shows db_only_old' (Test-DbSpoil $onlyOldIf $anyOldIf { @((Get-TestStep $oldNoClientState 'db').Lines) -contains 'db_only_old' })
  $oldLineIf = 'if ($db.TooOld) {'
  Check 'spoil: the db_old line of step 2 is there (once)' (([regex]::Matches($dbText, [regex]::Escape($oldLineIf))).Count -eq 1)
  Check 'spoil caught: db_old for the recommended one - MariaDB 12 is called too old, MySQL 5.1 is not' (Test-DbSpoil $oldLineIf 'if ($db.Recommended) {' { -not (@((Get-TestStep $mixedState 'db').Lines) -contains $oldLine) })
  # 12.12 (owner's quiz, ADR-0065): no usable server - the button a_mariadb (confirm q_mariadb, 29_mariadb.bat), the status stays blocked,
  # then the list a_find_db; a recommended server (ready, done, port to fix, no build) - no a_mariadb.
  $mariaAct = 'a_mariadb:confirm:q_mariadb:29_mariadb.bat:'
  function Get-DbActText { param($step) return (@($step.Actions | ForEach-Object { "$($_.Label):$($_.Kind):$($_.Question):$(Split-Path -Leaf "$($_.File)"):$($_.Args)" }) -join ', ') }
  $recDone = Get-TestState $null
  $recDone.Db = @($newDb); $recDone.DbRec = $newDb; $recDone.UrlPort = 3307
  $recPort = Get-TestState $null
  $recPort.Db = @($newDb); $recPort.DbRec = $newDb; $recPort.UrlPort = 3306
  $recNoZip = Get-TestState $null
  $recNoZip.Db = @($newDb); $recNoZip.DbRec = $newDb; $recNoZip.Server = $false; $recNoZip.Zip = $false
  function Test-MariaSteps {
    param($stepsFn)
    $bad = @()
    foreach ($noRec in @(@{ N = 'nothing found'; S = $noDbState }, @{ N = 'only MySQL 5.1'; S = $onlyOldState }, @{ N = 'MySQL 5.1 + MariaDB 12 without a client'; S = $oldNoClientState })) {
      $dbHere = Get-TestStep $noRec.S 'db' $stepsFn
      if (($dbHere.Status -ne 'blocked') -or ((Get-DbActText $dbHere) -cne "$mariaAct, a_find_db:run::19_find_mariadb.bat:")) { $bad += "$($noRec.N) -> $($dbHere.Status) [$(Get-DbActText $dbHere)]" }
    }
    foreach ($withRec in @(@{ N = 'recommended, ready'; S = $mixedState }, @{ N = 'recommended, done'; S = $recDone }, @{ N = 'recommended, port to fix'; S = $recPort }, @{ N = 'recommended, no build'; S = $recNoZip })) {
      $dbHere = Get-TestStep $withRec.S 'db' $stepsFn
      if (@($dbHere.Actions | Where-Object { $_.Label -eq 'a_mariadb' }).Count -ne 0) { $bad += "$($withRec.N) -> a_mariadb [$(Get-DbActText $dbHere)]" }
    }
    return @($bad)
  }
  $mariaBad = @(Test-MariaSteps 'Get-L2Steps')
  Check "step 2: no usable server (3 states) - blocked, a_mariadb (confirm q_mariadb, 29_mariadb.bat) then a_find_db; a recommended server (4 states) - no a_mariadb$(if ($mariaBad) { ': ' + ($mariaBad -join '; ') })" ($mariaBad.Count -eq 0)
  # 24.12: the two statements of the branch without a recommended server are one after another in Get-L2DbStep (4 spaces in).
  $mariaLine = "`$acts += (New-L2Action (T 'a_mariadb') (Join-Path `$Setup '29_mariadb.bat') '' 'confirm' (T 'q_mariadb'))"
  $mariaPair = "`$status = 'blocked'`r`n    $mariaLine"
  Check 'spoil: the a_mariadb line of step 2 is there (once), right after blocked' ((([regex]::Matches($dbText, [regex]::Escape($mariaLine))).Count -eq 1) -and $dbText.Contains($mariaPair))
  Check 'spoil caught: step 2 without the button a_mariadb' (Test-DbSpoil $mariaLine '$null = 0' { @(Test-MariaSteps 'Get-L2Steps').Count -gt 0 })
  Check 'spoil caught: step 2 runs step 29 without the question' (Test-DbSpoil $mariaLine $mariaLine.Replace("'confirm' (T 'q_mariadb')", "'run'") { @(Test-MariaSteps 'Get-L2Steps').Count -gt 0 })
  Check 'spoil caught: step 2 not blocked with the button' (Test-DbSpoil $mariaPair $mariaPair.Replace("`$status = 'blocked'", "`$status = 'ready'") { @(Test-MariaSteps 'Get-L2Steps').Count -gt 0 })
  $recLine = '$lines += (T ''db_rec'' $rec.Product $rec.Version $rec.Port)'
  Check 'spoil: the db_rec line of step 2 is there' $dbText.Contains($recLine)
  Check 'spoil caught: the button a_mariadb next to a recommended server' (Test-DbSpoil $recLine ("$mariaLine; " + $recLine) { @(Test-MariaSteps 'Get-L2Steps').Count -gt 0 })
  # 24.12 (owner's quiz "Launcher, local database"; step 32): the mark of the local database - its own view of step 2 (its line, step 02
  # or step 32; no servers of the system, no buttons of 29 / 18 / 19); without the mark a new folder gets the local database first
  # (confirm q_local_db), the way of the system after it and db_choice, and is ready instead of blocked; a folder on the system - as before.
  # Every case has a server of the system found and recommended, so a line or a button of it at the mark would show.
  $ldReady = @{ State = 'ready'; Version = '12.3.4'; Port = 3316; Why = '' }
  function Get-LdState {
    param($mark, [bool]$serverDone, [int]$urlPort, $runs, [bool]$zipThere = $true, [bool]$running = $false)
    $made = Get-TestState $null
    $made.Db = @($newDb); $made.DbRec = $newDb
    $made.LocalDb = $mark; $made.LocalDbRun = $runs
    $made.Server = $serverDone; $made.DbLogOk = $serverDone; $made.UrlPort = $urlPort; $made.Zip = $zipThere; $made.ServerRunning = $running
    return $made
  }
  function Test-LdSteps {
    param($stepsFn)
    $bad = @()
    $ldCreating = @{ State = 'creating'; Version = ''; Port = 0; Why = '' }
    $ldBroken = @{ State = ''; Version = ''; Port = 0; Why = 'the file is not JSON' }
    $ldCases = @(
      @{ N = 'ready, step 02 done, the URL on its port'; S = (Get-LdState $ldReady $true 3316 $true); Status = 'done'; Acts = ''; Lines = @('db_local|12.3.4|3316|db_local_on', 'db_done', 'db_port_ok|3316'); Log = '' },
      @{ N = 'ready, step 02 done, the URL on the port of the system'; S = (Get-LdState $ldReady $true 3307 $false); Status = 'fix'; Acts = 'a_db:run::02_database.bat:'; Lines = @('db_local|12.3.4|3316|db_local_off', 'db_local_port_bad|3307|3316'); Log = '' },
      @{ N = 'ready, another port, the server runs'; S = (Get-LdState $ldReady $true 3307 $true $true $true); Status = 'fix'; Acts = ''; Lines = @('db_local_port_bad|3307|3316', 'server_running'); Log = '' },
      @{ N = 'ready, step 02 not run'; S = (Get-LdState $ldReady $false 3306 $false); Status = 'ready'; Acts = 'a_db:run::02_database.bat:'; Lines = @('db_local|12.3.4|3316|db_local_off', 'db_local_ready'); Log = '' },
      @{ N = 'ready, no build'; S = (Get-LdState $ldReady $false 3306 $null $false); Status = 'blocked'; Acts = ''; Lines = @('db_local|12.3.4|3316|db_local_unknown', 'db_need_build'); Log = '' },
      @{ N = 'creating'; S = (Get-LdState $ldCreating $false 3306 $null); Status = 'fix'; Acts = 'a_local_db_fix:run::32_local_db.bat:'; Lines = @('db_local_creating'); Log = '32_local_db.log' },
      @{ N = 'a mark that cannot be read'; S = (Get-LdState $ldBroken $true 3307 $null); Status = 'fix'; Acts = 'a_local_db_fix:run::32_local_db.bat:'; Lines = @('db_local_bad|the file is not JSON'); Log = '32_local_db.log' })
    foreach ($ldCase in $ldCases) {
      $dbHere = Get-TestStep $ldCase.S 'db' $stepsFn
      $why = @()
      if ($dbHere.Status -ne $ldCase.Status) { $why += "status $($dbHere.Status)" }
      if ((Get-DbActText $dbHere) -cne $ldCase.Acts) { $why += "buttons [$(Get-DbActText $dbHere)]" }
      foreach ($want in $ldCase.Lines) { if (-not (@($dbHere.Lines) -contains $want)) { $why += "no line $want" } }
      if (@($dbHere.Lines | Where-Object { ("$_" -like 'db_found|*') -or ("$_" -like 'db_rec|*') -or ("$_" -eq 'db_none') -or ("$_" -eq 'db_only_old') -or ("$_" -eq 'db_choice') }).Count -gt 0) { $why += 'a line of the servers of the system' }
      if ($ldCase.Log -and ($dbHere.Log -ne $ldCase.Log)) { $why += "log $($dbHere.Log)" }
      if ($why) { $bad += "$($ldCase.N): $($why -join ', ')" }
    }
    $freshNoRec = Get-TestState $null
    $freshNoRec.Db = @(); $freshNoRec.DbRec = $null; $freshNoRec.Server = $false; $freshNoRec.DbLogOk = $false
    $dbHere = Get-TestStep $freshNoRec 'db' $stepsFn
    if (($dbHere.Status -ne 'ready') -or ((Get-DbActText $dbHere) -cne "a_local_db:confirm:q_local_db:32_local_db.bat:, $mariaAct, a_find_db:run::19_find_mariadb.bat:") -or (-not (@($dbHere.Lines) -contains 'db_none')) -or (-not (@($dbHere.Lines) -contains 'db_choice'))) { $bad += "no mark, a new folder, no server: $($dbHere.Status) [$(Get-DbActText $dbHere)]" }
    $dbHere = Get-TestStep $mixedState 'db' $stepsFn
    if (($dbHere.Status -ne 'ready') -or ((Get-DbActText $dbHere) -cne 'a_local_db:confirm:q_local_db:32_local_db.bat:, a_db:run::02_database.bat:, a_find_db:run::19_find_mariadb.bat:') -or (-not (@($dbHere.Lines) -contains 'db_choice'))) { $bad += "no mark, a new folder, a recommended server: $($dbHere.Status) [$(Get-DbActText $dbHere)]" }
    foreach ($onSystem in @(@{ N = 'no mark, on the system, done'; S = $recDone }, @{ N = 'no mark, on the system, port to fix'; S = $recPort }, @{ N = 'no mark, on the system, nothing found'; S = $noDbState })) {
      $dbHere = Get-TestStep $onSystem.S 'db' $stepsFn
      if ((@($dbHere.Actions | Where-Object { $_.Label -eq 'a_local_db' }).Count -ne 0) -or (@($dbHere.Lines) -contains 'db_choice')) { $bad += "$($onSystem.N): a_local_db or db_choice [$(Get-DbActText $dbHere)]" }
    }
    return @($bad)
  }
  $ldBad = @(Test-LdSteps 'Get-L2Steps')
  Check "step 2 with the mark of the local database (7 states: done / fix with 02 / fix while the server runs / ready / blocked / creating / unreadable - step 32): no line or button of the system; without the mark - a new folder (2 states) the local database first, db_choice, ready; on the system (3 states) - no a_local_db$(if ($ldBad) { ': ' + ($ldBad -join '; ') })" ($ldBad.Count -eq 0)
  # 24.12: Get-L2DbLocalStep is in 00_wizard_db.ps1 (its text with CRLF line ends); every anchor is there once.
  $ldBody = (Get-FunctionAst $DbUi 'Get-L2DbLocalStep').Body.Extent.Text -replace '\r?\n', "`r`n"
  $ldSpoils = [ordered]@{
    'the mark: the URL port not compared - done on the port of the system' = @('if ($st.Server -and $st.DbLogOk -and ($st.UrlPort -eq $markState.Port)) {', 'if ($st.Server -and $st.DbLogOk) {')
    'the mark: another port fixed by step 18' = @("else {`r`n      `$acts += `$dbAct", "else {`r`n      `$acts += (New-L2Action (T 'a_port' `$markState.Port) (Join-Path `$Setup '18_db_port.bat') ""-Port `$(`$markState.Port)"" 'run')")
    'the mark: creating sends to step 29' = @("New-L2Action (T 'a_local_db_fix') (Join-Path `$Setup '32_local_db.bat') '' 'run'", "New-L2Action (T 'a_mariadb') (Join-Path `$Setup '29_mariadb.bat') '' 'confirm' (T 'q_mariadb')")
    'the mark: no build not blocked' = @('elseif (-not $st.Zip) {', 'elseif ($false) {')
  }
  foreach ($ldSpoilName in $ldSpoils.Keys) {
    $ldPair = $ldSpoils[$ldSpoilName]
    $ldThere = ([regex]::Matches($ldBody, [regex]::Escape($ldPair[0]))).Count -eq 1
    Set-Item function:Get-L2DbLocalStep (New-SpoiledBlock $ldBody $ldPair[0] $ldPair[1])
    try { $ldCaught = @(Test-LdSteps 'Get-L2Steps').Count -gt 0 } finally { Set-Item function:Get-L2DbLocalStep (Get-Body $DbUi 'Get-L2DbLocalStep') }
    Check "spoil caught ($ldSpoilName)" ($ldThere -and $ldCaught)
  }
  $ldStepSpoils = [ordered]@{
    'the mark not looked at - the servers of the system shown' = @('if ($st.LocalDb) {', 'if ($false) {')
    'a new folder without a server stays blocked' = @("if (`$freshFolder) {`r`n      `$status = 'ready'", "if (`$false) {`r`n      `$status = 'ready'")
    'the local database offered to a folder on the system' = @('$freshFolder = -not ($st.Server -and $st.DbLogOk)', '$freshFolder = $true')
    'no db_choice' = @("`$lines += (T 'db_choice')", '$null = 0')
    'the local database without its question' = @("`$acts += (New-L2Action (T 'a_local_db') (Join-Path `$Setup '32_local_db.bat') '' 'confirm' (T 'q_local_db'))", "`$acts += (New-L2Action (T 'a_local_db') (Join-Path `$Setup '32_local_db.bat') '' 'run')")
  }
  foreach ($ldSpoilName in $ldStepSpoils.Keys) {
    $ldPair = $ldStepSpoils[$ldSpoilName]
    $ldThere = ([regex]::Matches($dbText, [regex]::Escape($ldPair[0]))).Count -eq 1
    Check "spoil caught ($ldSpoilName)" ($ldThere -and (Test-DbSpoil $ldPair[0] $ldPair[1] { @(Test-LdSteps 'Get-L2Steps').Count -gt 0 }))
  }

  "== 04.12 (owner's quiz): the files of the wizard changed on disk - no buttons, close and open the wizard again"
  # The files the wizard loads at its start, by parsing 00_wizard.ps1: dot-sourced or read whole (ReadAll*) with Join-Path $Setup
  # '<name>' outside the functions, and the wizard itself - a new file of the wizard must not drop out of the print silently.
  function Get-WizardLoads {
    param($wizardSource)
    $tree = [System.Management.Automation.Language.Parser]::ParseInput($wizardSource, [ref]$null, [ref]$null)
    $loads = @('00_wizard.ps1')
    foreach ($joinCall in $tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Join-Path') }, $true)) {
      $parts = $joinCall.CommandElements
      if (($parts.Count -ne 3) -or ($parts[1].Extent.Text -ne '$Setup') -or (-not ($parts[2] -is [System.Management.Automation.Language.StringConstantExpressionAst]))) { continue }
      $loaded = $false
      $up = $joinCall.Parent
      while ($up) {
        if ($up -is [System.Management.Automation.Language.FunctionDefinitionAst]) { $loaded = $false; break }
        if (($up -is [System.Management.Automation.Language.CommandAst]) -and ($up.InvocationOperator -eq 'Dot')) { $loaded = $true }
        if (($up -is [System.Management.Automation.Language.InvokeMemberExpressionAst]) -and ("$($up.Member.Extent.Text)" -match '^ReadAll')) { $loaded = $true }
        $up = $up.Parent
      }
      if ($loaded) { $loads += $parts[2].Value }
    }
    return @($loads | Sort-Object -Unique)
  }
  function Get-PrintNames { param($print) return @(("$print" -split ';') | ForEach-Object { ($_ -split '=', 2)[0] } | Sort-Object -Unique) }
  # The print is taken at the top level of 00_wizard.ps1 before the first dot-sourced file and before the first Update-L2View; once
  # more only by a top-level if on an unreadable file, after the last dot-sourced file and before the first view; no other assignment
  # of $script:WizardPrint in the wizard's files (a print taken again at a refresh never sees a change).
  function Test-PrintOnce {
    param($wizardSource, [string[]]$otherSources)
    $tree = [System.Management.Automation.Language.Parser]::ParseInput($wizardSource, [ref]$null, [ref]$null)
    $assigns = @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$script:WizardPrint') }, $true))
    $elsewhere = @($otherSources | Where-Object { $_ -match '\$script:WizardPrint\s*=[^=]' })
    if (($assigns.Count -ne 2) -or ($elsewhere.Count -gt 0)) { return $false }
    $top = @($tree.EndBlock.Statements)
    $assign = $assigns[0]
    $again = $assigns[1]
    if (-not ($top | Where-Object { [object]::ReferenceEquals($_, $assign) })) { return $false }
    if (($assign.Right.Extent.Text -notmatch 'Get-L2WizardPrint \$Setup') -or ($again.Right.Extent.Text -ne 'Get-L2WizardPrint $Setup')) { return $false }
    $retake = $again.Parent.Parent
    if ((-not ($retake -is [System.Management.Automation.Language.IfStatementAst])) -or (-not ($top | Where-Object { [object]::ReferenceEquals($_, $retake) }))) { return $false }
    if (($retake.Clauses.Count -ne 1) -or $retake.ElseClause -or (@($retake.Clauses[0].Item2.Statements).Count -ne 1)) { return $false }
    # The condition on made-up prints: true only with an unreadable file.
    $condition = [scriptblock]::Create($retake.Clauses[0].Item1.Extent.Text)
    $keepPrint = $script:WizardPrint
    $answers = foreach ($sample in 'a.ps1=none;b.ps1=unreadable', 'a.ps1=unreadable;b.ps1=AB12', 'a.ps1=AB12;b.ps1=none', 'a.ps1=AB12;b.ps1=CD34') { $script:WizardPrint = $sample; [bool](& $condition) }
    $script:WizardPrint = $keepPrint
    if ((@($answers) -join ',') -ne 'True,True,False,False') { return $false }
    $dotted = @($top | Where-Object { ($_ -is [System.Management.Automation.Language.PipelineAst]) -and ($_.PipelineElements[0] -is [System.Management.Automation.Language.CommandAst]) -and ($_.PipelineElements[0].InvocationOperator -eq 'Dot') } | ForEach-Object { $_.Extent.StartOffset })
    $viewed = @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Update-L2View') }, $true) | ForEach-Object { $_.Extent.StartOffset })
    if (($dotted.Count -eq 0) -or ($viewed.Count -eq 0)) { return $false }
    $firstDot = ($dotted | Measure-Object -Minimum).Minimum
    $lastDot = ($dotted | Measure-Object -Maximum).Maximum
    $viewAt = ($viewed | Measure-Object -Minimum).Minimum
    return (($assign.Extent.StartOffset -lt $firstDot) -and ($assign.Extent.StartOffset -lt $viewAt) -and ($retake.Extent.StartOffset -gt $lastDot) -and ($retake.Extent.StartOffset -lt $viewAt))
  }
  function Set-TestLineEnds {
    param($file, [bool]$crlf)
    $latin1 = [Text.Encoding]::GetEncoding(28591)
    $flatText = $latin1.GetString([IO.File]::ReadAllBytes($file)).Replace("`r`n", "`n")
    if ($crlf) { $flatText = $flatText.Replace("`n", "`r`n") }
    [IO.File]::WriteAllBytes($file, $latin1.GetBytes($flatText))
  }
  $wizardSource = [IO.File]::ReadAllText($Wizard)
  $realPrint = Get-L2WizardPrint $Setup
  $printNames = Get-PrintNames $realPrint
  $wizardLoads = Get-WizardLoads $wizardSource
  Check "the print names exactly the files 00_wizard.ps1 loads at its start ($($wizardLoads -join ', '))" ((($printNames -join '|') -ceq ($wizardLoads -join '|')) -and ($wizardLoads.Count -ge 8))
  $worldLoad = ". (Join-Path `$Setup '00_wizard_world.ps1')"
  Check 'spoil: the line that dot-sources 00_wizard_world.ps1 is there' $wizardSource.Contains($worldLoad)
  $moreLoads = Get-WizardLoads ($wizardSource.Replace($worldLoad, "$worldLoad`r`n. (Join-Path `$Setup '00_wizard_more.ps1')"))
  Check 'spoil caught: a new file dot-sourced by the wizard and not in the print - the lists differ' ((($printNames -join '|') -cne ($moreLoads -join '|')) -and ($moreLoads -contains '00_wizard_more.ps1'))
  $printBody = (Get-FunctionAst $Wizard 'Get-L2WizardPrint').Body.Extent.Text
  $listTail = "'00_wizard_world.ps1', '00_wizard_voice.ps1', '00_wizard.ps1')"
  Check 'spoil: the end of the list of the print is there (10.12: 00_wizard_voice.ps1 after 00_wizard_world.ps1, the order of loading)' $printBody.Contains($listTail)
  Set-Item function:Get-SpoiledPrint (New-SpoiledBlock $printBody $listTail "'00_wizard_voice.ps1', '00_wizard.ps1')")
  Check 'spoil caught: a print without 00_wizard_world.ps1 - the lists differ' (((Get-PrintNames (Get-SpoiledPrint $Setup)) -join '|') -cne ($wizardLoads -join '|'))
  Set-Item function:Get-SpoiledPrint (New-SpoiledBlock $printBody $listTail "'00_wizard_world.ps1', '00_wizard.ps1')")
  $noVoiceNames = Get-PrintNames (Get-SpoiledPrint $Setup)
  Check 'spoil caught (10.12): a print without 00_wizard_voice.ps1 - the lists differ' ((($noVoiceNames -join '|') -cne ($wizardLoads -join '|')) -and ($wizardLoads -contains '00_wizard_voice.ps1') -and ($noVoiceNames -notcontains '00_wizard_voice.ps1'))
  # 04.12 (review): no load the list above cannot see - the files of the print other than 00_wizard.ps1 load no other file (no
  # dot-source, no & of a .ps1, no Import-Module, no ReadAll* / Get-Content of $Setup / $PSScriptRoot / a .ps1 or .json, no "$Setup\x.ps1"),
  # and 00_wizard.ps1 outside its functions loads only with . (Join-Path $Setup '<name>') / [IO.File]::ReadAll*((Join-Path $Setup '<name>')).
  function Find-HiddenLoads {
    param($sourceText, [bool]$isWizard)
    $tree = [System.Management.Automation.Language.Parser]::ParseInput($sourceText, [ref]$null, [ref]$null)
    $found = @()
    $joinForm = '^\(Join-Path \$Setup ''[^'']+''\)$'
    foreach ($node in $tree.FindAll({ param($any) $true }, $true)) {
      $owner = $node.Parent
      while ($owner -and (-not ($owner -is [System.Management.Automation.Language.FunctionDefinitionAst]))) { $owner = $owner.Parent }
      if ($isWizard -and $owner) { continue }
      $where = "line $($node.Extent.StartLineNumber)"
      if ($node -is [System.Management.Automation.Language.CommandAst]) {
        $head = "$($node.CommandElements[0].Extent.Text)"
        if ($node.InvocationOperator -eq 'Dot') {
          if ((-not $isWizard) -or ($head -notmatch $joinForm)) { $found += "dot-source $head ($where)" }
        }
        elseif (($node.InvocationOperator -eq 'Ampersand') -and ($head -match '\.ps1|\$PSScriptRoot|\$Setup\b')) { $found += "& $head ($where)" }
        elseif ($node.GetCommandName() -eq 'Import-Module') { $found += "Import-Module ($where)" }
        elseif (($node.GetCommandName() -eq 'Get-Content') -and ($node.Extent.Text -match '\.ps1|\.json|\$PSScriptRoot|\$Setup\b')) { $found += "Get-Content ($where)" }
      }
      elseif (($node -is [System.Management.Automation.Language.InvokeMemberExpressionAst]) -and ("$($node.Member.Extent.Text)" -match '^ReadAll')) {
        $what = (@($node.Arguments) | Select-Object -First 1 | ForEach-Object { $_.Extent.Text })
        if ("$what" -match '\.ps1|\.json|\$PSScriptRoot|\$Setup\b') {
          if ((-not $isWizard) -or ("$what" -notmatch $joinForm)) { $found += "ReadAll $what ($where)" }
        }
      }
      elseif (($node -is [System.Management.Automation.Language.ExpandableStringExpressionAst]) -and ($node.Value -match '\$(\{)?(Setup|PSScriptRoot)\b') -and ($node.Value -match '\.(ps1|json)')) { $found += "path string $($node.Extent.Text) ($where)" }
      elseif ($isWizard -and ($node -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($node.VariablePath.UserPath -eq 'PSScriptRoot') -and ($node.Parent.Extent.Text -ne '$Setup = $PSScriptRoot') -and ($node.Parent.Parent.Extent.Text -ne '$Setup = $PSScriptRoot')) { $found += "`$PSScriptRoot ($where)" }
    }
    return @($found)
  }
  $hidden = @()
  foreach ($name in $printNames) {
    if ($name -notmatch '\.ps1$') { continue }
    $hidden += @(Find-HiddenLoads ([IO.File]::ReadAllText((Join-Path $Setup $name))) ($name -eq '00_wizard.ps1') | ForEach-Object { "${name}: $_" })
  }
  Check "the files of the print load no other file; 00_wizard.ps1 outside functions only by . / ReadAll* (Join-Path `$Setup '<name>')$(if ($hidden) { ': ' + ($hidden -join '; ') })" ($hidden.Count -eq 0)
  $worldUiText = [IO.File]::ReadAllText($WorldUi)
  $nestedWorld = $worldUiText + "`r`n. (Join-Path `$PSScriptRoot '00_wizard_more.ps1')`r`n"
  Check 'spoil caught: a copy of 00_wizard_world.ps1 that dot-sources another file' (@(Find-HiddenLoads $nestedWorld $false).Count -gt 0)
  $nestedSteps = (([IO.File]::ReadAllText($Steps)) -replace '\r?\n', "`r`n").Replace("function T {`r`n  param(`$key)`r`n", "function T {`r`n  param(`$key)`r`n  . `"`$Setup\00_wizard_more.ps1`"`r`n")
  Check 'spoil caught: a copy of 00_wizard_steps.ps1 that dot-sources "$Setup\x.ps1" inside a function' ((@(Find-HiddenLoads $nestedSteps $false).Count -gt 0) -and ($nestedSteps.Contains('00_wizard_more.ps1')))
  $otherWizard = $wizardSource.Replace($worldLoad, "$worldLoad`r`n. `"`$Setup\00_wizard_more.ps1`"")
  Check 'spoil caught: 00_wizard.ps1 that dot-sources "$Setup\x.ps1" (a form the list above does not see)' ((@(Find-HiddenLoads $otherWizard $true).Count -gt 0) -and ((Get-WizardLoads $otherWizard) -join '|') -ceq ($wizardLoads -join '|'))
  $rootWizard = $wizardSource.Replace($worldLoad, "$worldLoad`r`n`$moreText = [IO.File]::ReadAllText((Join-Path `$PSScriptRoot 'more.json'))")
  Check 'spoil caught: 00_wizard.ps1 that reads a file by $PSScriptRoot' (@(Find-HiddenLoads $rootWizard $true).Count -gt 0)
  $printDir = Join-Path $Work 'printsetup'
  New-Item -ItemType Directory -Force -Path $printDir | Out-Null
  foreach ($name in $printNames) { Copy-Item -LiteralPath (Join-Path $Setup $name) -Destination $printDir }
  $startPrint = Get-L2WizardPrint $printDir
  Check "the print of the same files is equal (setup\ twice, its copy); every file read ($($printNames.Count))" (($startPrint -ceq $realPrint) -and ((Get-L2WizardPrint $Setup) -ceq $realPrint) -and (-not ($realPrint -match '=(none|unreadable)(;|$)')))
  # The line ends only (ADR-0020 / ADR-0024: a ZIP install becoming a git copy): LF everywhere, then CRLF everywhere - no change.
  foreach ($name in $printNames) { Set-TestLineEnds (Join-Path $printDir $name) $false }
  $lfPrint = Get-L2WizardPrint $printDir
  $lfBytes = @($printNames | Where-Object { [IO.File]::ReadAllBytes((Join-Path $printDir $_)) -contains 13 }).Count
  Set-Item function:Get-SpoiledPrint (New-SpoiledBlock $printBody '.Replace("`r`n", "`n")' '')
  $lfSpoiled = Get-SpoiledPrint $printDir
  foreach ($name in $printNames) { Set-TestLineEnds (Join-Path $printDir $name) $true }
  $crlfPrint = Get-L2WizardPrint $printDir
  Check 'only the line ends changed (CRLF -> LF -> CRLF, every file): the print is equal' (($lfBytes -eq 0) -and ($lfPrint -ceq $startPrint) -and ($crlfPrint -ceq $startPrint))
  Check 'spoil: the CRLF -> LF line of the print is there' $printBody.Contains('.Replace("`r`n", "`n")')
  Check 'spoil caught: a print without CRLF -> LF - the files with LF give another print' ($lfSpoiled -cne (Get-SpoiledPrint $printDir))
  # Every file of the list: one letter changed (the same length) - another print; put back - equal again.
  $hashCall = "[BitConverter]::ToString(`$hasher.ComputeHash(`$flat)).Replace('-', '')"
  Check 'spoil: the hash line of the print is there' $printBody.Contains($hashCall)
  Set-Item function:Get-SpoiledPrint (New-SpoiledBlock $printBody $hashCall '"$($flat.Length)"')
  $lengthOnly = @()
  foreach ($name in $printNames) {
    $partPath = Join-Path $printDir $name
    $original = [IO.File]::ReadAllBytes($partPath)
    $changed = [byte[]]$original.Clone()
    $at = 0
    while (($at -lt $changed.Length) -and (-not ((($changed[$at] -ge 65) -and ($changed[$at] -le 90)) -or (($changed[$at] -ge 97) -and ($changed[$at] -le 122))))) { $at++ }
    $changed[$at] = $(if ($changed[$at] -eq 97) { 98 } else { 97 })
    $spoiledBefore = Get-SpoiledPrint $printDir
    [IO.File]::WriteAllBytes($partPath, $changed)
    $changedPrint = Get-L2WizardPrint $printDir
    $lengthOnly += [bool]((Get-SpoiledPrint $printDir) -ceq $spoiledBefore)
    [IO.File]::WriteAllBytes($partPath, $original)
    Check "$name changed (one letter, the same length): the print differs; put back: equal" (($changedPrint -cne $startPrint) -and ((Get-L2WizardPrint $printDir) -ceq $startPrint))
  }
  Check "spoil caught: a print of the lengths only misses a change of the same length ($(@($lengthOnly | Where-Object { $_ }).Count) of $($lengthOnly.Count) files)" ((@($lengthOnly | Where-Object { $_ }).Count -eq $lengthOnly.Count) -and ($lengthOnly.Count -gt 0))
  # Every file of the list deleted: another print with its 'none'; an empty file is not a missing one.
  $outside = Join-Path $Work 'printaside'
  New-Item -ItemType Directory -Force -Path $outside | Out-Null
  $goneOk = @()
  foreach ($name in $printNames) {
    Move-Item -LiteralPath (Join-Path $printDir $name) -Destination $outside
    $gonePrint = Get-L2WizardPrint $printDir
    Move-Item -LiteralPath (Join-Path $outside $name) -Destination $printDir
    if (($gonePrint -cne $startPrint) -and ($gonePrint -match "(^|;)$([regex]::Escape($name))=none(;|$)")) { $goneOk += $name }
  }
  Check "a deleted file (each of $($printNames.Count)): the print differs, the file is 'none'; all back: equal" (($goneOk.Count -eq $printNames.Count) -and ((Get-L2WizardPrint $printDir) -ceq $startPrint))
  $emptyName = '23_world.ps1'
  $emptyPath = Join-Path $printDir $emptyName
  $emptyKeep = [IO.File]::ReadAllBytes($emptyPath)
  [IO.File]::WriteAllBytes($emptyPath, [byte[]]@())
  $emptyPrint = Get-L2WizardPrint $printDir
  Set-Item function:Get-SpoiledPrint (New-SpoiledBlock $printBody "`$mark = 'none'" "`$mark = 'E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855'")
  $emptySpoiled = Get-SpoiledPrint $printDir
  Move-Item -LiteralPath $emptyPath -Destination $outside
  $missingPrint = Get-L2WizardPrint $printDir
  $missingSpoiled = Get-SpoiledPrint $printDir
  [IO.File]::WriteAllBytes($emptyPath, $emptyKeep)
  Remove-Item -LiteralPath (Join-Path $outside $emptyName)
  Check 'an empty file and a missing one give two prints' ($emptyPrint -cne $missingPrint)
  Check "spoil caught: 'none' as the hash of an empty file - an empty and a missing file give one print" ($emptySpoiled -ceq $missingSpoiled)
  # A file held by a program: shared writing - still read (the same print); held exclusively - 'unreadable', another print.
  $heldPath = Join-Path $printDir '00_wizard_steps.ps1'
  $sharedHold = New-Object IO.FileStream($heldPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::ReadWrite)
  try { $sharedPrint = Get-L2WizardPrint $printDir } finally { $sharedHold.Dispose() }
  $wholeHold = New-Object IO.FileStream($heldPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  try { $heldPrint = Get-L2WizardPrint $printDir } finally { $wholeHold.Dispose() }
  Check "a file another program writes is read (the same print); one held exclusively - 'unreadable', another print" (($sharedPrint -ceq $startPrint) -and ($heldPrint -cne $startPrint) -and ($heldPrint -match '(^|;)00_wizard_steps\.ps1=unreadable(;|$)') -and ((Get-L2WizardPrint $printDir) -ceq $startPrint))
  # Taken once, before the files are loaded and before the first view.
  $stepsSource = [IO.File]::ReadAllText($Steps)
  $worldUiSource = [IO.File]::ReadAllText($WorldUi)
  Check '00_wizard.ps1 takes the print at the top level before the first dot-sourced file and the first Update-L2View, once more only on an unreadable file after the loading; no other file sets it' (Test-PrintOnce $wizardSource @($stepsSource, $worldUiSource))
  $viewStart = '  $pcState = Get-L2State'
  Check 'spoil: the first line of Update-L2View is there' $wizardSource.Contains($viewStart)
  Check 'spoil caught: the print taken again at every Update-L2View' (-not (Test-PrintOnce $wizardSource.Replace($viewStart, "  `$script:WizardPrint = Get-L2WizardPrint `$Setup`r`n$viewStart") @($stepsSource, $worldUiSource)))
  $printLine = ([regex]::Match($wizardSource, '(?m)^\$script:WizardPrint = [^\r\n]+')).Value
  $firstView = '  if ($SmokeTest) { $script:RemoteAt = Get-Date }'
  Check 'spoil: the line of the print and the first view are there' (($printLine -ne '') -and $wizardSource.Contains($firstView))
  $lateSource = $wizardSource.Replace($printLine, '').Replace($firstView, "$firstView`r`n$printLine")
  Check 'spoil caught: the print taken after the files are loaded, at the first view' (-not (Test-PrintOnce $lateSource @($stepsSource, $worldUiSource)))
  Check 'spoil caught: the steps file sets the print too' (-not (Test-PrintOnce $wizardSource @(($stepsSource + "`r`n`$script:WizardPrint = ''"), $worldUiSource)))
  # 04.12 (review): an unreadable file at the start - the print once more after the loading, only then.
  $retakeLine = "if (`$script:WizardPrint -match '=unreadable(;|`$)') { `$script:WizardPrint = Get-L2WizardPrint `$Setup }"
  Check 'spoil: the line that takes the print again on an unreadable file is there' $wizardSource.Contains($retakeLine)
  Check 'spoil caught: no second print on an unreadable file (the window stale for good)' (-not (Test-PrintOnce $wizardSource.Replace($retakeLine, '') @($stepsSource, $worldUiSource)))
  Check 'spoil caught: the print taken again always, not only on an unreadable file' (-not (Test-PrintOnce $wizardSource.Replace($retakeLine, '$script:WizardPrint = Get-L2WizardPrint $Setup') @($stepsSource, $worldUiSource)))
  Check 'spoil caught: the second print on any print, not on an unreadable file' (-not (Test-PrintOnce $wizardSource.Replace($retakeLine, 'if ($script:WizardPrint) { $script:WizardPrint = Get-L2WizardPrint $Setup }') @($stepsSource, $worldUiSource)))
  Check 'spoil caught: the second print before the files are loaded' (-not (Test-PrintOnce $wizardSource.Replace($retakeLine, '').Replace($printLine, "$printLine`r`n$retakeLine") @($stepsSource, $worldUiSource)))
  Check 'Get-L2State says WizardStale by Test-L2WizardStale; Update-L2View keeps it for the status line' (($stepsSource -match '\$st\.WizardStale = \[bool\]\(Test-L2WizardStale\)') -and ($wizardSource -match '\$script:WizardStale = \[bool\]\$pcState\.WizardStale'))
  # Test-L2WizardStale: no print (-Check, before the start) - not stale; the print of now - not stale; another - stale; the smoke test
  # never compares, only its own flag.
  $script:WizardPrint = ''
  $noPrint = Test-L2WizardStale
  $script:WizardPrint = $realPrint
  $samePrint = Test-L2WizardStale
  $script:WizardPrint = $startPrint.Replace('00_wizard.ps1=', '00_wizard.ps1=0')
  $otherPrint = Test-L2WizardStale
  $SmokeTest = $true
  $script:ForceStale = $false
  $smokeOther = Test-L2WizardStale
  $script:ForceStale = $true
  $smokeForced = Test-L2WizardStale
  $staleBody = (Get-FunctionAst $Wizard 'Test-L2WizardStale').Body.Extent.Text
  $smokeGuard = 'if ($SmokeTest) { return [bool]$script:ForceStale }'
  Check 'spoil: the smoke line of Test-L2WizardStale is there' $staleBody.Contains($smokeGuard)
  Set-Item function:Test-SpoiledStale (New-SpoiledBlock $staleBody $smokeGuard '')
  $script:ForceStale = $false
  $smokeSpoiled = Test-SpoiledStale
  Remove-Variable -Name SmokeTest
  $script:ForceStale = $false
  $script:WizardPrint = $null
  Check 'Test-L2WizardStale: no print - no; the print of now - no; another print - yes; -SmokeTest - only its flag' ((-not $noPrint) -and (-not $samePrint) -and $otherPrint -and (-not $smokeOther) -and $smokeForced)
  Check 'spoil caught: the smoke test compares the files - a stale view in the smoke test without its flag' $smokeSpoiled
  # The click of a step button (Set-L2Buttons): its first statement asks Test-L2WizardStale; when stale - the view again, the short
  # status line, return; nothing in that branch starts anything, no else; Start-L2Action comes only after it.
  function Test-ClickGuard {
    param($wizardSource)
    $tree = [System.Management.Automation.Language.Parser]::ParseInput($wizardSource, [ref]$null, [ref]$null)
    $buttonsFn = @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'Set-L2Buttons') }, $true))
    if ($buttonsFn.Count -ne 1) { return $false }
    $clicks = @($buttonsFn[0].FindAll({ param($node) ($node -is [System.Management.Automation.Language.InvokeMemberExpressionAst]) -and ($node.Member.Extent.Text -eq 'Add_Click') }, $true))
    if (($clicks.Count -ne 1) -or (@($clicks[0].Arguments).Count -ne 1) -or (-not ($clicks[0].Arguments[0] -is [System.Management.Automation.Language.ScriptBlockExpressionAst]))) { return $false }
    $clickBlock = $clicks[0].Arguments[0].ScriptBlock
    $first = @($clickBlock.EndBlock.Statements)[0]
    if ((-not ($first -is [System.Management.Automation.Language.IfStatementAst])) -or ($first.Clauses.Count -ne 1) -or $first.ElseClause) { return $false }
    if ($first.Clauses[0].Item1.Extent.Text -ne 'Test-L2WizardStale') { return $false }
    $branch = @($first.Clauses[0].Item2.Statements)
    if (($branch.Count -lt 3) -or (-not ($branch[$branch.Count - 1] -is [System.Management.Automation.Language.ReturnStatementAst])) -or $branch[$branch.Count - 1].Pipeline) { return $false }
    if (-not ($branch | Where-Object { $_.Extent.Text -eq 'Update-L2View' })) { return $false }
    if (-not ($branch | Where-Object { $_.Extent.Text -eq '$lblStatus.Text = (Get-L2StaleStatus)' })) { return $false }
    $starts = { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -in 'Start-L2Action', 'Start-Process') }
    if (@($first.Clauses[0].Item2.FindAll($starts, $true)).Count -gt 0) { return $false }
    $later = @($clickBlock.FindAll($starts, $true) | Where-Object { $_.Extent.StartOffset -gt $first.Extent.EndOffset })
    return ($later.Count -gt 0)
  }
  Check 'a click of a step button: Test-L2WizardStale first; stale - Update-L2View, the short status (Get-L2StaleStatus), return; Start-L2Action only after it' (Test-ClickGuard $wizardSource)
  $guardLine = 'if (Test-L2WizardStale) { Update-L2View; $lblStatus.Text = (Get-L2StaleStatus); return }'
  Check 'spoil: the guard line of the click is there' $wizardSource.Contains($guardLine)
  Check 'spoil caught: the click without the guard' (-not (Test-ClickGuard $wizardSource.Replace($guardLine, '')))
  Check 'spoil caught: the guard without return (the step would start anyway)' (-not (Test-ClickGuard $wizardSource.Replace($guardLine, 'if (Test-L2WizardStale) { Update-L2View; $lblStatus.Text = (Get-L2StaleStatus) }')))
  Check 'spoil caught: the guard that starts the action itself' (-not (Test-ClickGuard $wizardSource.Replace($guardLine, 'if (Test-L2WizardStale) { Update-L2View; $lblStatus.Text = (Get-L2StaleStatus); [void](Start-L2Action $this.Tag); return }')))
  Check "spoil caught: the guard with the long wizard_stale in the status line" (-not (Test-ClickGuard $wizardSource.Replace($guardLine, "if (Test-L2WizardStale) { Update-L2View; `$lblStatus.Text = (T 'wizard_stale' (Get-L2WizardName `$Setup)); return }")))
  # 04.12 (review): Start-L2Action asks again right before the start - after every question (the Yes / No box, the windows of the
  # bots' world), before the Start-Process of the step; stale - the view again, the short status line, nothing started.
  function Test-StartGuard {
    param($wizardSource)
    $tree = [System.Management.Automation.Language.Parser]::ParseInput($wizardSource, [ref]$null, [ref]$null)
    $startFn = @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'Start-L2Action') }, $true))
    if ($startFn.Count -ne 1) { return $false }
    $guards = @(@($startFn[0].Body.EndBlock.Statements) | Where-Object { ($_ -is [System.Management.Automation.Language.IfStatementAst]) -and ($_.Clauses[0].Item1.Extent.Text -eq 'Test-L2WizardStale') })
    if ($guards.Count -ne 1) { return $false }
    $guard = $guards[0]
    if (($guard.Clauses.Count -ne 1) -or $guard.ElseClause) { return $false }
    $branch = @($guard.Clauses[0].Item2.Statements)
    if (($branch.Count -lt 3) -or (-not ($branch[$branch.Count - 1] -is [System.Management.Automation.Language.ReturnStatementAst]))) { return $false }
    $returned = $branch[$branch.Count - 1].Pipeline
    if ($returned -and ($returned.Extent.Text -ne '$null')) { return $false }
    if (-not ($branch | Where-Object { $_.Extent.Text -eq 'Update-L2View' })) { return $false }
    if (-not ($branch | Where-Object { $_.Extent.Text -eq '$lblStatus.Text = (Get-L2StaleStatus)' })) { return $false }
    $starts = { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -in 'Start-L2Action', 'Start-Process') }
    if (@($guard.Clauses[0].Item2.FindAll($starts, $true)).Count -gt 0) { return $false }
    $asks = @($startFn[0].FindAll({ param($node) (($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Show-L2WorldDialog')) -or (($node -is [System.Management.Automation.Language.InvokeMemberExpressionAst]) -and ($node.Member.Extent.Text -eq 'Show')) }, $true))
    if (($asks.Count -lt 3) -or ($asks | Where-Object { $_.Extent.StartOffset -gt $guard.Extent.StartOffset })) { return $false }
    $lastStart = @($startFn[0].FindAll($starts, $true) | Sort-Object { $_.Extent.StartOffset } | Select-Object -Last 1)
    return (($lastStart.Count -eq 1) -and ($lastStart[0].Extent.StartOffset -gt $guard.Extent.EndOffset))
  }
  Check 'Start-L2Action asks Test-L2WizardStale after every question and before the start: stale - Update-L2View, the short status, return $null' (Test-StartGuard $wizardSource)
  $startGuardLine = '  if (Test-L2WizardStale) { Update-L2View; $lblStatus.Text = (Get-L2StaleStatus); return $null }'
  $launchLine = '  $launch = @{'
  Check 'spoil: the second guard line and the launch line of Start-L2Action are there' ($wizardSource.Contains($startGuardLine) -and $wizardSource.Contains($launchLine))
  Check 'spoil caught: Start-L2Action without the second guard (an answer to the question starts the old step)' (-not (Test-StartGuard $wizardSource.Replace($startGuardLine, '')))
  $earlyGuard = ($wizardSource -replace '\r?\n', "`r`n").Replace($startGuardLine, '').Replace("function Start-L2Action {`r`n  param(`$act)`r`n", "function Start-L2Action {`r`n  param(`$act)`r`n$startGuardLine`r`n")
  Check 'spoil caught: the second guard before the questions, not after them' ((-not (Test-StartGuard $earlyGuard)) -and $earlyGuard.Contains("param(`$act)`r`n$startGuardLine"))
  # Get-L2Steps on made-up states: steps 4, 7 and 8 with buttons; stale - no button anywhere, wizard_stale with the name first.
  $staleState = Get-TestState @{ State = 'changed'; Changed = $five; Why = '' }
  $staleState.Git = $true
  $staleState.Upd = @{ Zip = $false; Broken = ''; Sha = $v2; Branch = 'main'; Heads = $heads; Latest = $true; Newer = $false; Count = 0; NoUpdater = @() }
  $freshSteps = @(Get-L2Steps $staleState)
  $staleState.WizardStale = $false
  $falseSteps = @(Get-L2Steps $staleState)
  $staleState.WizardStale = $true
  $staleSteps = @(Get-L2Steps $staleState)
  $staleWant = "wizard_stale|$(Get-L2WizardName $Setup)"
  $freshActs = ($freshSteps | ForEach-Object { $_.Actions.Count } | Measure-Object -Sum).Sum
  $falseActs = ($falseSteps | ForEach-Object { $_.Actions.Count } | Measure-Object -Sum).Sum
  $withButtons = @($freshSteps | Where-Object { $_.Actions.Count -gt 0 } | ForEach-Object { $_.Id })
  Check "WizardStale absent or false: the buttons as before ($freshActs in $($withButtons -join ', ')), no wizard_stale line" (($freshActs -gt 0) -and ($falseActs -eq $freshActs) -and ($withButtons -contains 'update') -and ($withButtons -contains 'bots') -and (-not ($falseSteps | Where-Object { @($_.Lines) -match '^wizard_stale' })))
  function Test-StaleSteps {
    param($fresh, $stale, $want)
    if (($fresh.Count -eq 0) -or ($fresh.Count -ne $stale.Count)) { return $false }
    for ($i = 0; $i -lt $fresh.Count; $i++) {
      $was = $fresh[$i]; $now = $stale[$i]
      if (($now.Actions.Count -ne 0) -or ($now.Status -ne $was.Status) -or ($now.Id -ne $was.Id) -or ("$($now.StateText)" -ne "$($was.StateText)")) { return $false }
      if ((@($now.Lines)[0] -ne $want) -or (((@($now.Lines) | Select-Object -Skip 1) -join "`n") -cne (@($was.Lines) -join "`n"))) { return $false }
    }
    return $true
  }
  Check "WizardStale: none of the $($staleSteps.Count) steps has a button; the first line of each is $staleWant; the rest and the states as before" (Test-StaleSteps $freshSteps $staleSteps $staleWant)
  $stepsBodyText = (Get-FunctionAst $Steps 'Get-L2Steps').Body.Extent.Text
  $clearActs = '$step.Actions = @(); '
  $staleFirst = '@($staleLine) + @($step.Lines)'
  Check 'spoil: the lines of the stale view in Get-L2Steps are there' ($stepsBodyText.Contains($clearActs) -and $stepsBodyText.Contains($staleFirst))
  Set-Item function:Get-SpoiledSteps (New-SpoiledBlock $stepsBodyText $clearActs '')
  Check 'spoil caught: the stale view keeps the buttons' (-not (Test-StaleSteps $freshSteps @(Get-SpoiledSteps $staleState) $staleWant))
  Set-Item function:Get-SpoiledSteps (New-SpoiledBlock $stepsBodyText $staleFirst '@($step.Lines) + @($staleLine)')
  Check 'spoil caught: wizard_stale as the last line, not the first' (-not (Test-StaleSteps $freshSteps @(Get-SpoiledSteps $staleState) $staleWant))

  "== step 6 of the wizard and Fire.dll (03.12, the owner's quiz; Get-L2Steps on made-up states)"
  function Get-FireTestState {
    param($fireSeen, [bool]$hostsOk, [bool]$gameOn)
    $made = Get-TestState @{ State = 'same'; Changed = @(); Why = '' }
    $made.Hosts = $hostsOk
    $made.GameRunning = $gameOn
    if ($fireSeen) { $made.Fire = $fireSeen }
    return $made
  }
  $needFire = @{ State = 'need'; Why = '' }
  $patchedFire = @{ State = 'patched'; Why = '' }
  $needHosts = Get-FireTestState $needFire $true $false
  $step6 = Get-TestStep $needHosts 'client'
  $fireActs = @($step6.Actions | Where-Object { $_.Label -eq 'a_fire' })
  Check 'step 6, Fire.dll needs step 22, hosts done: fix, client_done + client_fire_need, the a_fire button (22_client_fire_dll.bat, run)' (($step6.Status -eq 'fix') -and (@($step6.Lines) -contains 'client_done') -and (@($step6.Lines) -contains 'client_fire_need') -and ($fireActs.Count -eq 1) -and ("$($fireActs[0].File)" -like '*\setup\22_client_fire_dll.bat') -and ($fireActs[0].Kind -eq 'run') -and ($step6.Actions.Count -eq 1))
  $step6 = Get-TestStep (Get-FireTestState $needFire $false $false) 'client'
  Check 'step 6, needs step 22, no hosts yet: ready, both lines, both buttons (a_client, a_fire)' (($step6.Status -eq 'ready') -and (@($step6.Lines) -contains 'client_ready') -and (@($step6.Lines) -contains 'client_fire_need') -and ((@($step6.Actions | ForEach-Object { $_.Label }) -join ',') -eq 'a_client,a_fire'))
  $step6 = Get-TestStep (Get-FireTestState $needFire $true $true) 'client'
  Check 'step 6, needs step 22, the game runs: still fix, client_fire_game, no a_fire' (($step6.Status -eq 'fix') -and (@($step6.Lines) -contains 'client_fire_game') -and (-not ($step6.Actions | Where-Object { $_.Label -eq 'a_fire' })))
  $step6 = Get-TestStep (Get-FireTestState $patchedFire $true $false) 'client'
  $undoFire = @($step6.Actions | Where-Object { $_.Label -eq 'a_fire_undo' })
  Check 'step 6, patched by step 22: done, client_fire_patched, a_fire_undo (22_client_fire_dll_undo.bat, confirm, q_fire_undo)' (($step6.Status -eq 'done') -and (@($step6.Lines) -contains 'client_fire_patched') -and ($undoFire.Count -eq 1) -and ("$($undoFire[0].File)" -like '*\setup\22_client_fire_dll_undo.bat') -and ($undoFire[0].Kind -eq 'confirm') -and ($undoFire[0].Question -eq 'q_fire_undo'))
  $step6 = Get-TestStep (Get-FireTestState $patchedFire $false $false) 'client'
  Check 'step 6, patched, no hosts: ready (the state of Fire.dll does not change it), a_client and a_fire_undo' (($step6.Status -eq 'ready') -and ((@($step6.Actions | ForEach-Object { $_.Label }) -join ',') -eq 'a_client,a_fire_undo'))
  $step6 = Get-TestStep (Get-FireTestState $patchedFire $true $true) 'client'
  Check 'step 6, patched, the game runs: no undo button, client_fire_game, done' (($step6.Status -eq 'done') -and (@($step6.Lines) -contains 'client_fire_game') -and ($step6.Actions.Count -eq 0))
  $step6 = Get-TestStep (Get-FireTestState @{ State = 'nosleep'; Why = '' } $true $false) 'client'
  Check 'step 6, nosleep.dll there: client_fire_nosleep, done, no button' (($step6.Status -eq 'done') -and (@($step6.Lines) -contains 'client_fire_nosleep') -and ($step6.Actions.Count -eq 0))
  $step6 = Get-TestStep (Get-FireTestState @{ State = 'clean'; Why = '' } $true $false) 'client'
  Check 'step 6, no import, no backup: client_fire_ok, done, no button' (($step6.Status -eq 'done') -and (@($step6.Lines) -contains 'client_fire_ok') -and ($step6.Actions.Count -eq 0))
  $step6 = Get-TestStep (Get-FireTestState @{ State = 'bad'; Why = 'not a PE file (no MZ header)' } $true $false) 'client'
  Check 'step 6, Fire.dll not a PE: client_fire_bad with the reason, done, no button' (($step6.Status -eq 'done') -and (@($step6.Lines) -contains 'client_fire_bad|not a PE file (no MZ header)') -and ($step6.Actions.Count -eq 0))
  $step6 = Get-TestStep (Get-FireTestState @{ State = 'nofile'; Why = 'no Fire.dll' } $false $false) 'client'
  Check 'step 6, no Fire.dll: client_fire_bad with the reason, ready (hosts), a_client only' (($step6.Status -eq 'ready') -and (@($step6.Lines) -contains 'client_fire_bad|no Fire.dll') -and ((@($step6.Actions | ForEach-Object { $_.Label }) -join ',') -eq 'a_client'))
  $noFire = $null; $threw = $false
  try { $noFire = Get-TestStep (Get-FireTestState $null $true $false) 'client' } catch { $threw = $true }
  Check 'step 6, a state without Fire: no error, done, no client_fire line' ((-not $threw) -and ($noFire.Status -eq 'done') -and (-not (@($noFire.Lines) | Where-Object { $_ -like 'client_fire*' })))
  $noClient = Get-FireTestState $needFire $true $false
  $noClient.Client = $false
  $step6 = Get-TestStep $noClient 'client'
  Check 'step 6, no client: blocked, client_none, no Fire.dll line or button' (($step6.Status -eq 'blocked') -and (@($step6.Lines) -contains 'client_none') -and (-not (@($step6.Lines) | Where-Object { $_ -like 'client_fire*' })) -and (-not ($step6.Actions | Where-Object { $_.Label -like 'a_fire*' })))
  # The memo of the window (Get-L2FireView): the PE is parsed again only when Fire.dll, nosleep.dll or the backup change.
  foreach ($fn in 'Get-L2PeOffset', 'Get-L2PeImports', 'Get-L2FireState') { Set-Item "function:$fn" (Get-Body $FirePeScript $fn) }
  Set-Item function:Get-L2FireView (Get-Body $Steps 'Get-L2FireView')
  $memoClient = Join-Path $Work 'fireclient'
  Write-TestFile $memoClient 'system/Fire.dll' 'not a PE at all'
  $script:FireMemo = @{}
  $firstView = Get-L2FireView $memoClient
  $heldDll = New-Object IO.FileStream((Join-Path $memoClient 'system\Fire.dll'), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::None)
  try {
    $heldView = $null; $threw = $false
    try { $heldView = Get-L2FireView $memoClient } catch { $threw = $true }
  } finally { $heldDll.Dispose() }
  Check "Get-L2FireView: not a PE - bad ($($firstView.Why)); held by a program - bad ($($heldView.Why)), no exception; a bad read is not kept in the memo" (($firstView.State -eq 'bad') -and ($firstView.Why -match '^not a PE file') -and (-not $threw) -and ($heldView.State -eq 'bad') -and ($heldView.Why -ne $firstView.Why) -and ($script:FireMemo.Count -eq 0))
  # The memo with a stand-in Get-L2FireState (it counts its calls): a good state is kept for the same files, a bad one is not - a Fire.dll
  # held for a moment reads well at the next refresh (review 03.12); nosleep.dll appearing changes the key.
  $script:FireCalls = 0
  $script:FireAnswer = @{ State = 'need'; Why = '' }
  Set-Item function:Get-L2FireState { param($ClientDir) $script:FireCalls++; return $script:FireAnswer }
  $script:FireAnswer = @{ State = 'bad'; Why = 'held for a moment' }
  $momentView = Get-L2FireView $memoClient
  $script:FireAnswer = @{ State = 'need'; Why = '' }
  $laterView = Get-L2FireView $memoClient
  $againView = Get-L2FireView $memoClient
  Check 'Get-L2FireView: a bad read, then the same files read well - need at the next refresh, then from the memo (2 parses for 3 views)' (($momentView.State -eq 'bad') -and ($laterView.State -eq 'need') -and ($againView.State -eq 'need') -and ($script:FireCalls -eq 2) -and ($script:FireMemo.Count -eq 1))
  Write-TestFile $memoClient 'system/nosleep.dll' ''
  $script:FireAnswer = @{ State = 'nosleep'; Why = '' }
  $freshView = Get-L2FireView $memoClient
  Check 'Get-L2FireView: nosleep.dll appears - parsed again (another key)' (($freshView.State -eq 'nosleep') -and ($script:FireCalls -eq 3) -and ($script:FireMemo.Count -eq 2))
  Set-Item function:Get-L2FireState (Get-Body $FirePeScript 'Get-L2FireState')
  # The log of step 6: the newer of 03_client.log and 22_client_fire_dll.log in $Logs (the temporary logs folder of this harness).
  foreach ($logName in '03_client.log', '22_client_fire_dll.log') { Remove-Item -LiteralPath (Join-Path $Logs $logName) -Force -ErrorAction SilentlyContinue }
  $noLogs = (Get-TestStep $needHosts 'client').Log
  [IO.File]::WriteAllText((Join-Path $Logs '22_client_fire_dll.log'), "22 only`r`n", $Utf8)
  $only22 = (Get-TestStep $needHosts 'client').Log
  [IO.File]::WriteAllText((Join-Path $Logs '03_client.log'), "03`r`n", $Utf8)
  [IO.File]::SetLastWriteTimeUtc((Join-Path $Logs '03_client.log'), [DateTime]::UtcNow.AddMinutes(-10))
  [IO.File]::SetLastWriteTimeUtc((Join-Path $Logs '22_client_fire_dll.log'), [DateTime]::UtcNow.AddMinutes(-5))
  $newer22 = (Get-TestStep $needHosts 'client').Log
  [IO.File]::SetLastWriteTimeUtc((Join-Path $Logs '03_client.log'), [DateTime]::UtcNow)
  $newer03 = (Get-TestStep $needHosts 'client').Log
  Check "step 6 log: no logs - 03_client.log; only 22 - 22; 22 newer - 22; 03 newer - 03 ($noLogs, $only22, $newer22, $newer03)" (($noLogs -eq '03_client.log') -and ($only22 -eq '22_client_fire_dll.log') -and ($newer22 -eq '22_client_fire_dll.log') -and ($newer03 -eq '03_client.log'))
  # Spoiled copy: "need" does not make the step "fix" - the first check of this section must then fail.
  $fixLine = 'if ($st.Hosts) { $status = ''fix'' }'
  Check 'spoil: the "fix" line of step 6 is there' $stepsText.Contains($fixLine)
  Set-Item function:Get-SpoiledFireSteps (New-SpoiledBlock $stepsText $fixLine '')
  Check 'spoil caught: without the "fix" line, Fire.dll in need with hosts done shows as done' ((Get-TestStep $needHosts 'client' 'Get-SpoiledFireSteps').Status -eq 'done')
  $gameLine = 'if ($st.GameRunning) { $lines += (T ''client_fire_game'') }'
  Check 'spoil: the game lines of step 6 are there (2)' (([regex]::Matches($stepsText, [regex]::Escape($gameLine))).Count -eq 2)
  Set-Item function:Get-SpoiledGameSteps (New-SpoiledBlock $stepsText ($gameLine + "`r`n      else {") 'if ($false) { } else {')
  Check 'spoil caught: the a_fire button while the game runs' (@((Get-TestStep (Get-FireTestState $needFire $true $true) 'client' 'Get-SpoiledGameSteps').Actions | Where-Object { $_.Label -eq 'a_fire' }).Count -eq 1)

  "== step 7 of the wizard and Russian chat (16.12, owner's decision; Get-L2Steps on made-up states)"
  # Acts: the buttons Russian chat may add while no game runs.
  function New-RuView { param($state, [bool]$changed, [bool]$good, $why = '', $badCopies = @(), $readOnly = @()) return @{ State = $state; Why = $why; Changed = $changed; Backup = $good; BadCopies = @($badCopies); ReadOnly = @($readOnly) } }
  $ruViews = [ordered]@{
    'need'                   = New-RuView 'need' $false $false
    'need, a spoiled copy'   = New-RuView 'need' $false $false '' 'X:\kept'
    'need, a read-only file' = New-RuView 'need' $false $true '' @() 'X:\locked'
    'partial'                = New-RuView 'partial' $true $true
    'partial, no originals'  = New-RuView 'partial' $true $false
    'partial, read-only'     = New-RuView 'partial' $true $true '' @() 'X:\locked'
    'patched'                = New-RuView 'patched' $true $true
    'patched, no originals'  = New-RuView 'patched' $true $false
    'notex'                  = New-RuView 'notex' $false $true
    'notex, changed'         = New-RuView 'notex' $true $true
    'unknown'                = New-RuView 'unknown' $false $false 'another build'
    'nofile'                 = New-RuView 'nofile' $false $false 'no nwindow.dll'
    'bad'                    = New-RuView 'bad' $false $false 'held'
  }
  $ruOffers = @{ 'need' = 'a_ru'; 'partial' = 'a_ru,a_ru_undo'; 'partial, no originals' = 'a_ru'; 'partial, read-only' = 'a_ru_undo'; 'patched' = 'a_ru_undo'; 'notex, changed' = 'a_ru_undo' }
  $ruFires = [ordered]@{ 'need' = $needFire; 'patched' = $patchedFire; 'clean' = @{ State = 'clean'; Why = '' } }
  # For every Fire.dll state x hosts x game (of this client - GameRunning; of any - RuGame) x client there or not x Russian chat: the step with Ru against the same step without it - the
  # same status and log, its lines and buttons first and unchanged, the ones of Russian chat after them; without a client nothing is added.
  function Find-WrongRuSteps {
    param($stepsFn)
    $wrong = @(); $script:RuCases = 0; $statuses = @{}
    foreach ($fireName in $ruFires.Keys) {
      foreach ($hostsOk in $true, $false) {
        foreach ($gameOf in 'none', 'another', 'this') {
          $gameOn = ($gameOf -eq 'this')
          foreach ($clientOk in $true, $false) {
            $made = Get-FireTestState $ruFires[$fireName] $hostsOk $gameOn
            $made.Client = $clientOk
            $made.RuGame = ($gameOf -ne 'none')
            $bare = Get-TestStep $made 'client' $stepsFn
            $statuses[$bare.Status] = $true
            foreach ($ruName in $ruViews.Keys) {
              $script:RuCases++
              $made.Ru = $ruViews[$ruName]
              $full = Get-TestStep $made 'client' $stepsFn
              $bareLines = @($bare.Lines); $fullLines = @($full.Lines)
              $bareActs = @($bare.Actions | ForEach-Object { $_.Label }); $fullActs = @($full.Actions | ForEach-Object { $_.Label })
              $ruLinesNow = @($fullLines | Select-Object -Skip $bareLines.Count); $ruActsNow = @($fullActs | Select-Object -Skip $bareActs.Count)
              $good = ($full.Status -eq $bare.Status) -and ($full.Log -eq $bare.Log) -and ((@($fullLines | Select-Object -First $bareLines.Count) -join '|') -ceq ($bareLines -join '|')) -and ((@($fullActs | Select-Object -First $bareActs.Count) -join '|') -ceq ($bareActs -join '|'))
              if ($clientOk) { $good = $good -and ($ruLinesNow.Count -ge 1) -and (-not ($ruLinesNow | Where-Object { $_ -notlike 'client_ru_*' })) -and (($ruActsNow -join ',') -ceq $(if ($made.RuGame) { '' } else { "$($ruOffers[$ruName])" })) -and ((@($ruLinesNow) -contains 'client_ru_game') -eq ($made.RuGame -and $ruOffers.ContainsKey($ruName))) }
              else { $good = $good -and ($ruLinesNow.Count -eq 0) -and ($ruActsNow.Count -eq 0) }
              if (-not $good) { $wrong += "fire $fireName, hosts $hostsOk, game $gameOf, client ${clientOk}: $ruName" }
            }
            $made.Remove('Ru')
          }
        }
      }
    }
    $script:RuStatuses = (@($statuses.Keys) | Sort-Object) -join ','
    return @($wrong)
  }
  $wrongRu = @(Find-WrongRuSteps 'Get-L2Steps')
  Check "Russian chat never changes the status ($($script:RuStatuses)) nor the lines and buttons before it; at most one a_ru, then one a_ru_undo, none while any game runs; without a client - nothing of it ($($script:RuCases) cases)$(if ($wrongRu) { ': ' + (@($wrongRu | Select-Object -First 5) -join '; ') })" (($wrongRu.Count -eq 0) -and ($script:RuCases -eq (3 * 2 * 3 * 2 * $ruViews.Count)) -and ($script:RuStatuses -eq 'blocked,done,fix,ready'))
  $ruState = Get-FireTestState $needFire $false $false
  $ruState.Ru = $ruViews['need']
  $ruStep = Get-TestStep $ruState 'client'
  Check 'step 7, no hosts, Fire.dll and Russian chat needed: client_ready, client_fire_need, client_ru_need; a_client, a_fire, a_ru (26_client_ru.bat, run)' (($ruStep.Status -eq 'ready') -and ((@($ruStep.Lines) -join ',') -eq 'client_ready,client_fire_need,client_ru_need') -and ((@($ruStep.Actions | ForEach-Object { $_.Label }) -join ',') -eq 'a_client,a_fire,a_ru') -and ("$($ruStep.Actions[2].File)" -like '*\setup\26_client_ru.bat') -and ($ruStep.Actions[2].Kind -eq 'run'))
  $ruState = Get-FireTestState @{ State = 'clean'; Why = '' } $true $false
  $ruState.Ru = $ruViews['need']
  $ruStep = Get-TestStep $ruState 'client'
  Check 'step 7, everything else done, Russian chat off: done (green), client_ru_need with the button a_ru' (($ruStep.Status -eq 'done') -and (@($ruStep.Lines)[-1] -eq 'client_ru_need') -and ((@($ruStep.Actions | ForEach-Object { $_.Label }) -join ',') -eq 'a_ru'))
  $ruState.Ru = $ruViews['patched']
  $ruStep = Get-TestStep $ruState 'client'
  Check 'step 7, Russian chat on: done, client_ru_patched, a_ru_undo (26_client_ru_undo.bat, confirm, q_ru_undo)' (($ruStep.Status -eq 'done') -and (@($ruStep.Lines)[-1] -eq 'client_ru_patched|http://127.0.0.1:8787/ai.html') -and ($ruStep.Actions.Count -eq 1) -and ($ruStep.Actions[0].Label -eq 'a_ru_undo') -and ("$($ruStep.Actions[0].File)" -like '*\setup\26_client_ru_undo.bat') -and ($ruStep.Actions[0].Kind -eq 'confirm') -and ($ruStep.Actions[0].Question -eq 'q_ru_undo'))
  $ruState.Voice = @{ PageUrl = 'http://127.0.0.1:9191/ai.html' }
  $ruStep = Get-TestStep $ruState 'client'
  Check 'step 7, another MapPort: the address of the page in the line is the one of step 6 (Voice.PageUrl)' (@($ruStep.Lines)[-1] -ceq 'client_ru_patched|http://127.0.0.1:9191/ai.html')
  # A game of another folder: step 26 refuses, step 22 does not - the Fire.dll button stays, the ones of Russian chat go.
  $ruState.Fire = $needFire
  $ruState.RuGame = $true
  $ruStep = Get-TestStep $ruState 'client'
  Check 'step 7, the game of another client runs: the a_fire button stays, client_ru_game instead of a_ru_undo' ((@($ruStep.Lines)[-1] -eq 'client_ru_game') -and ((@($ruStep.Actions | ForEach-Object { $_.Label }) -join ',') -eq 'a_fire'))
  $ruState.RuGame = $false
  $ruState.Ru = $ruViews['partial']
  $ruStep = Get-TestStep $ruState 'client'
  Check 'step 7, Russian chat half done with good originals: a_fire, a_ru, a_ru_undo' (((@($ruStep.Actions | ForEach-Object { $_.Label }) -join ',') -eq 'a_fire,a_ru,a_ru_undo'))
  $partLine = '$lines += $ruPart.Lines; $acts += $ruPart.Acts'
  Check 'spoil: the line of step 7 that adds Russian chat is there' $stepsText.Contains($partLine)
  Set-Item function:Get-SpoiledRuSteps (New-SpoiledBlock $stepsText $partLine ($partLine + '; if ($st.Ru -and ($st.Ru.State -eq ''need'')) { $status = ''fix'' }'))
  Check 'spoil caught: Russian chat that is off makes the step "fix"' (@(Find-WrongRuSteps 'Get-SpoiledRuSteps').Count -gt 0)
  $gamePart = '-GameRunning $st.RuGame'
  Set-Item function:Get-SpoiledRuSteps (New-SpoiledBlock $stepsText $gamePart '-GameRunning $st.GameRunning')
  $gameWrong = @(Find-WrongRuSteps 'Get-SpoiledRuSteps')
  Check "spoil caught: the game of another client not seen - the button step 26 would refuse ($($gameWrong.Count) cases)" ($stepsText.Contains($gamePart) -and ($gameWrong.Count -gt 0) -and (-not ($gameWrong | Where-Object { $_ -notmatch 'game another, client True' })))
  Set-Item function:Get-SpoiledRuSteps (New-SpoiledBlock $stepsText $partLine '$lines = @($ruPart.Lines) + $lines; $acts = @($ruPart.Acts) + $acts')
  Check 'spoil caught: Russian chat before the hosts and Fire.dll' (@(Find-WrongRuSteps 'Get-SpoiledRuSteps').Count -gt 0)
  # The log of step 7: the newest of the logs of steps 03, 22 and 26 (each of them the newest once; only 26 there; none).
  $clientLogs = @('03_client.log', '22_client_fire_dll.log', '26_client_ru.log')
  function Find-WrongLogs {
    param($stepsFn)
    $wrong = @()
    foreach ($logName in $clientLogs) { Remove-Item -LiteralPath (Join-Path $Logs $logName) -Force -ErrorAction SilentlyContinue }
    if ((Get-TestStep $needHosts 'client' $stepsFn).Log -ne '03_client.log') { $wrong += 'none' }
    [IO.File]::WriteAllText((Join-Path $Logs '26_client_ru.log'), "26`r`n", $Utf8)
    if ((Get-TestStep $needHosts 'client' $stepsFn).Log -ne '26_client_ru.log') { $wrong += 'only 26' }
    foreach ($logName in $clientLogs) { [IO.File]::WriteAllText((Join-Path $Logs $logName), "$logName`r`n", $Utf8) }
    foreach ($newest in $clientLogs) {
      $back = 10
      foreach ($logName in $clientLogs) { $back += 5; [IO.File]::SetLastWriteTimeUtc((Join-Path $Logs $logName), [DateTime]::UtcNow.AddMinutes($(if ($logName -eq $newest) { -1 } else { -$back }))) }
      if ((Get-TestStep $needHosts 'client' $stepsFn).Log -ne $newest) { $wrong += "newest $newest" }
    }
    foreach ($logName in $clientLogs) { Remove-Item -LiteralPath (Join-Path $Logs $logName) -Force -ErrorAction SilentlyContinue }
    return @($wrong)
  }
  $wrongLogs = @(Find-WrongLogs 'Get-L2Steps')
  Check "step 7 log: the newest of 03 / 22 / 26, only 26 - 26, none - 03$(if ($wrongLogs) { ': ' + ($wrongLogs -join '; ') })" ($wrongLogs.Count -eq 0)
  $logPart = "(Get-L2NewerLog (Get-L2NewerLog '03_client.log' '22_client_fire_dll.log') '26_client_ru.log')"
  Set-Item function:Get-SpoiledRuSteps (New-SpoiledBlock $stepsText $logPart "(Get-L2NewerLog '03_client.log' '22_client_fire_dll.log')")
  Check 'spoil caught: the log of step 26 never shown' ($stepsText.Contains($logPart) -and ((@(Find-WrongLogs 'Get-SpoiledRuSteps') -join ',') -eq 'only 26,newest 26_client_ru.log'))

  "== 10.12 (owner's quiz): step 4 - the quest help of l2db.ru and Python (made-up states; the real Get-L2L2dbCount, Get-L2PyView, Get-L2PythonState)"
  $PyFindScript = Join-Path $Setup '27_python_find.ps1'
  $pyCases = [ordered]@{
    ok = @{ Seen = [pscustomobject]@{ State = 'ok'; Version = '3.12.1'; Path = 'C:\Py312\python.exe' }; Line = 'bots_py_yes|3.12.1'; Kind = 'run' }
    old = @{ Seen = [pscustomobject]@{ State = 'old'; Version = '3.8.10'; Path = 'C:\Py38\python.exe' }; Line = 'bots_py_old|3.8.10'; Kind = 'run' }
    store = @{ Seen = [pscustomobject]@{ State = 'store'; Version = ''; Path = 'C:\Users\u\AppData\Local\Microsoft\WindowsApps\python.exe' }; Line = 'bots_py_no'; Kind = 'confirm' }
    none = @{ Seen = [pscustomobject]@{ State = 'none'; Version = ''; Path = '' }; Line = 'bots_py_no'; Kind = 'confirm' }
  }
  $sameBuild = @{ State = 'same'; Changed = @(); Why = '' }
  $changedBuild = @{ State = 'changed'; Changed = $five; Why = '' }
  $botsBases = [ordered]@{
    'done' = @{ Build = $sameBuild; Running = $false; Zip = $true; Status = 'done' }
    'ready (files changed)' = @{ Build = $changedBuild; Running = $false; Zip = $true; Status = 'ready' }
    'blocked (the server runs)' = @{ Build = $changedBuild; Running = $true; Zip = $true; Status = 'blocked' }
    'blocked (no build of step 1)' = @{ Build = $sameBuild; Running = $false; Zip = $false; Status = 'blocked' }
  }
  # Every status of step 4 x Py ok / old / store / none x L2db 111 / 343 / 0 (no file): 'status: ...', 'button: ...', 'line: ...'.
  function Get-BotsProblems {
    param($stepsFn)
    $found = @()
    foreach ($baseName in $botsBases.Keys) {
      $base = $botsBases[$baseName]
      foreach ($pyName in $pyCases.Keys) {
        $want = $pyCases[$pyName]
        foreach ($questCount in 111, 343, 0) {
          $made = Get-TestState $base.Build
          $made.ServerRunning = $base.Running; $made.Zip = $base.Zip; $made.Py = $want.Seen; $made.L2db = $questCount
          $step = Get-TestStep $made 'bots' $stepsFn
          $where = "$baseName, Py $pyName, L2db $questCount"
          if ($step.Status -ne $base.Status) { $found += "status: $($step.Status) ($where)" }
          $labels = @($step.Actions | ForEach-Object { $_.Label })
          $wantLabels = $(if ($base.Status -eq 'ready') { 'a_bots,a_l2db' } else { 'a_l2db' })
          if (($labels -join ',') -ne $wantLabels) { $found += "button: $($labels -join ',') ($where)" }
          $l2dbAct = @($step.Actions | Where-Object { $_.Label -eq 'a_l2db' }) | Select-Object -First 1
          if ($l2dbAct) {
            $wantQuestion = $(if ($want.Kind -eq 'confirm') { 'q_l2db_python' } else { '' })
            if (($l2dbAct.Kind -ne $want.Kind) -or ("$($l2dbAct.Question)" -ne $wantQuestion) -or ("$($l2dbAct.File)" -notlike '*\setup\12_l2db_import.bat') -or ("$($l2dbAct.Args)" -ne '')) { $found += "button: a_l2db $($l2dbAct.Kind) '$($l2dbAct.Question)' $($l2dbAct.File) ($where)" }
          }
          $pyLines = @(@($step.Lines) | Where-Object { "$_" -like 'bots_py_*' })
          $questLines = @(@($step.Lines) | Where-Object { "$_" -like 'bots_l2db*' })
          if ((($pyLines -join ',') -ne $want.Line) -or (($questLines -join ',') -ne "bots_l2db|$questCount")) { $found += "line: $($questLines -join ',') / $($pyLines -join ',') ($where)" }
        }
      }
    }
    return $found
  }
  $botsProblems = @(Get-BotsProblems 'Get-L2Steps')
  $botsCount = $botsBases.Count * $pyCases.Count * 3
  foreach ($kindName in 'status', 'button', 'line') {
    $kindProblems = @($botsProblems | Where-Object { $_.StartsWith("${kindName}:") })
    $kindTitle = switch ($kindName) {
      'status' { 'the status of step 4 is the same at any Py and L2db (done / ready / blocked x 2)' }
      'button' { 'a_l2db in every status (12_l2db_import.bat; run at ok / old, confirm with q_l2db_python at store / none), a_bots only when ready, before it' }
      'line' { 'bots_l2db with the count (0 - no file) and one bots_py_* line: yes / old with the version, no for store / none' }
    }
    Check "step 4, $botsCount made-up states: $kindTitle$(if ($kindProblems) { ': ' + (@($kindProblems | Select-Object -First 4) -join '; ') })" ($kindProblems.Count -eq 0)
  }
  $bareBots = $null; $threw = $false
  try { $bareBots = Get-TestStep (Get-TestState $sameBuild) 'bots' } catch { $threw = $true }
  $bareAct = @($bareBots.Actions | Where-Object { $_.Label -eq 'a_l2db' }) | Select-Object -First 1
  Check 'step 4, a state without Py and L2db: no error, bots_l2db|0, bots_py_no, a_l2db asks (confirm)' ((-not $threw) -and (@($bareBots.Lines) -contains 'bots_l2db|0') -and (@($bareBots.Lines) -contains 'bots_py_no') -and $bareAct -and ($bareAct.Kind -eq 'confirm'))
  # Spoiled copies: the status by Python, the button always run, the old Python called good, the help line not in a blocked step.
  $botsStepLine = '$steps += (New-L2Step ''bots'' $status $lines $acts'
  $askLine = '''confirm'' (T ''q_l2db_python'')'
  $oldLine = 'elseif ($pyState -eq ''old'') { $lines += (T ''bots_py_old'''
  $questLine = '$lines += (T ''bots_l2db'' ([int]$st.L2db))'
  Check 'spoil: the lines of the l2db.ru help in step 4 are there' ($stepsText.Contains($botsStepLine) -and $stepsText.Contains($askLine) -and $stepsText.Contains($oldLine) -and $stepsText.Contains($questLine))
  $botsSpoils = [ordered]@{
    'the status of step 4 from Python (fix without one)' = @($botsStepLine, '$steps += (New-L2Step ''bots'' $(if ($pyState -in ''ok'', ''old'') { $status } else { ''fix'' }) $lines $acts', 'status')
    'the button always run (no question before Python is installed)' = @($askLine, '''run''', 'button')
    'an old Python called good (bots_py_yes)' = @($oldLine, 'elseif ($pyState -eq ''old'') { $lines += (T ''bots_py_yes''', 'line')
    'the help line only when not blocked' = @($questLine, 'if ($status -ne ''blocked'') { $lines += (T ''bots_l2db'' ([int]$st.L2db)) }', 'line')
  }
  foreach ($spoilName in $botsSpoils.Keys) {
    $spoil = $botsSpoils[$spoilName]
    Set-Item function:Get-SpoiledBotsSteps (New-SpoiledBlock $stepsText $spoil[0] $spoil[1])
    $spoiledProblems = @(Get-BotsProblems 'Get-SpoiledBotsSteps' | Where-Object { $_.StartsWith("$($spoil[2]):") })
    Check "spoil caught ($spoilName): $($spoiledProblems.Count) of $botsCount states named by the $($spoil[2]) check" ($spoiledProblems.Count -gt 0)
  }
  # The log of step 4: the newer of 09_build_bots.log and 12_l2db_import.log.
  $logState = Get-TestState $sameBuild
  foreach ($logName in '09_build_bots.log', '12_l2db_import.log') { Remove-Item -LiteralPath (Join-Path $Logs $logName) -Force -ErrorAction SilentlyContinue }
  $noBotsLogs = (Get-TestStep $logState 'bots').Log
  [IO.File]::WriteAllText((Join-Path $Logs '12_l2db_import.log'), "12 only`r`n", $Utf8)
  $only12 = (Get-TestStep $logState 'bots').Log
  [IO.File]::WriteAllText((Join-Path $Logs '09_build_bots.log'), "09`r`n", $Utf8)
  [IO.File]::SetLastWriteTimeUtc((Join-Path $Logs '09_build_bots.log'), [DateTime]::UtcNow.AddMinutes(-10))
  [IO.File]::SetLastWriteTimeUtc((Join-Path $Logs '12_l2db_import.log'), [DateTime]::UtcNow.AddMinutes(-5))
  $newer12 = (Get-TestStep $logState 'bots').Log
  [IO.File]::SetLastWriteTimeUtc((Join-Path $Logs '09_build_bots.log'), [DateTime]::UtcNow)
  $newer09 = (Get-TestStep $logState 'bots').Log
  Check "step 4 log: no logs - 09_build_bots.log; only 12 - 12; 12 newer - 12; 09 newer - 09 ($noBotsLogs, $only12, $newer12, $newer09)" (($noBotsLogs -eq '09_build_bots.log') -and ($only12 -eq '12_l2db_import.log') -and ($newer12 -eq '12_l2db_import.log') -and ($newer09 -eq '09_build_bots.log'))
  foreach ($logName in '09_build_bots.log', '12_l2db_import.log') { Remove-Item -LiteralPath (Join-Path $Logs $logName) -Force -ErrorAction SilentlyContinue }

  # Get-L2L2dbCount of the wizard on temporary json files: the keys of "quests", 0 without an exception for a missing / broken file.
  Set-Item function:Get-L2L2dbCount (Get-Body $Wizard 'Get-L2L2dbCount')
  $questDir = Join-Path $Work 'l2db'
  New-Item -ItemType Directory -Force -Path $questDir | Out-Null
  function Get-QuestJson { param([int]$count) return ('{"source": "l2db.ru", "quests": {' + (@(1..$count | ForEach-Object { """$_"": {""title"": ""Quest $_"", ""steps"": [""a"", ""b""]}" }) -join ', ') + '}}') }
  $questFiles = [ordered]@{
    '111 quests' = @((Get-QuestJson 111), 111)
    '343 quests' = @((Get-QuestJson 343), 343)
    'BOM + 5 quests' = @(([string][char]0xFEFF + (Get-QuestJson 5)), 5)
    'no quests object' = @('{"source": "l2db.ru"}', 0)
    'quests is a list' = @('{"quests": [1, 2, 3]}', 0)
    'a list at the top' = @('[{"quests": {"1": 1}}]', 0)
    'broken json' = @('{"quests": {"1": {"title": ', 0)
    'empty file' = @('', 0)
    'empty quests' = @('{"quests": {}}', 0)
  }
  $countBad = @()
  $countThrew = $false
  $script:L2dbMemo = @{}
  foreach ($caseName in $questFiles.Keys) {
    $caseFile = Join-Path $questDir (($caseName -replace '[^a-z0-9]+', '_') + '.json')
    [IO.File]::WriteAllText($caseFile, $questFiles[$caseName][0], $Utf8)
    $got = $null
    try { $got = Get-L2L2dbCount $caseFile } catch { $countThrew = $true }
    if ($got -ne $questFiles[$caseName][1]) { $countBad += "$caseName -> $got" }
  }
  $missingCount = $null
  try { $missingCount = Get-L2L2dbCount (Join-Path $questDir 'none.json') } catch { $countThrew = $true }
  Check "Get-L2L2dbCount: 111, 343, BOM 5; no quests object / a list / broken / empty file / empty quests - 0; no file - 0; no exception$(if ($countBad) { ': ' + ($countBad -join '; ') })" (($countBad.Count -eq 0) -and ($missingCount -eq 0) -and (-not $countThrew))
  # The memo: the same file - the kept count (a stand-in value in the memo shows it is used); the file changed - counted again.
  $memoFile = Join-Path $questDir '111_quests.json'
  $memoItem = Get-Item -LiteralPath $memoFile
  $memoKey = "$($memoItem.FullName)|$($memoItem.Length)|$($memoItem.LastWriteTimeUtc.Ticks)"
  $wasKept = $script:L2dbMemo.ContainsKey($memoKey)
  $script:L2dbMemo[$memoKey] = 999
  $fromMemo = Get-L2L2dbCount $memoFile
  [IO.File]::WriteAllText($memoFile, (Get-QuestJson 112), $Utf8)
  $afterChange = Get-L2L2dbCount $memoFile
  Check "Get-L2L2dbCount: kept by the length / time of the file ($fromMemo from the memo), a changed file counted again ($afterChange)" ($wasKept -and ($fromMemo -eq 999) -and ($afterChange -eq 112))
  # A file held by step 12 writing it: 0 now, nothing kept; free again - the count.
  $heldFile = Join-Path $questDir 'held.json'
  [IO.File]::WriteAllText($heldFile, (Get-QuestJson 7), $Utf8)
  $memoBefore = $script:L2dbMemo.Count
  $questHold = New-Object IO.FileStream($heldFile, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  $heldCount = $null; $threw = $false
  try { try { $heldCount = Get-L2L2dbCount $heldFile } catch { $threw = $true } } finally { $questHold.Dispose() }
  $memoHeld = $script:L2dbMemo.Count
  $freeCount = Get-L2L2dbCount $heldFile
  Check "Get-L2L2dbCount: a file held exclusively - 0, no exception, not kept; free - 7 ($heldCount, $freeCount)" ((-not $threw) -and ($heldCount -eq 0) -and ($memoHeld -eq $memoBefore) -and ($freeCount -eq 7))
  $countBody = (Get-FunctionAst $Wizard 'Get-L2L2dbCount').Body.Extent.Text
  $questsCount = '@($parsed.quests.PSObject.Properties).Count'
  Check 'spoil: the count of the keys of quests is there' $countBody.Contains($questsCount)
  Set-Item function:Get-SpoiledCount (New-SpoiledBlock $countBody $questsCount '@($parsed.PSObject.Properties).Count')
  $script:L2dbMemo = @{}
  Check 'spoil caught: the keys of the whole file counted - 343 quests show as 2' ((Get-SpoiledCount (Join-Path $questDir '343_quests.json')) -eq 2)
  $script:L2dbMemo = @{}
  $realKb = Join-Path $Root 'kb\l2db_quests.json'
  $realCount = Get-L2L2dbCount $realKb
  Check "Get-L2L2dbCount on kb\l2db_quests.json of the project: $realCount quests (more than 0 when the file is there)" ((-not (Test-Path -LiteralPath $realKb)) -or ($realCount -gt 0))
  $script:L2dbMemo = @{}

  # Get-L2PyView of the wizard with a stand-in Get-L2PythonState (it counts its calls) in a temporary setup\: kept while the record of
  # step 27 and the logs of steps 27 / 12 are the same, asked again when one changes, after 60 s, after the Check button; a failure -
  # none, not kept.
  Set-Item function:Get-L2PyView (Get-Body $Wizard 'Get-L2PyView')
  Set-Item function:Get-L2PyStatePath (Get-Body $PyFindScript 'Get-L2PyStatePath')
  $viewSetup = Join-Path $Work 'pyview\setup'
  $viewLogs = Join-Path $viewSetup 'logs'
  New-Item -ItemType Directory -Force -Path $viewLogs | Out-Null
  $script:PyStateCalls = 0
  $script:PyStateAnswer = $pyCases['old'].Seen
  Set-Item function:Get-L2PythonState { param() $script:PyStateCalls++; if ($script:PyStateAnswer -eq 'throw') { throw 'probe failed' }; return $script:PyStateAnswer }
  function Get-PyViewRuns {
    param()
    $Setup = $viewSetup
    $Logs = $viewLogs
    $runs = @()
    $script:PyMemo = $null
    $script:PyStateAnswer = $pyCases['old'].Seen
    $firstSeen = Get-L2PyView
    $runs += "$($firstSeen.State):$script:PyStateCalls"
    $runs += "$((Get-L2PyView).State):$script:PyStateCalls"
    [IO.File]::WriteAllText((Join-Path $Logs '12_l2db_import.log'), "12`r`n", $Utf8)
    $script:PyStateAnswer = $pyCases['ok'].Seen
    $runs += "$((Get-L2PyView).State):$script:PyStateCalls"
    [IO.File]::WriteAllText((Join-Path $Logs '27_python_state.json'), '{"format": 1}', $Utf8)
    $runs += "$((Get-L2PyView).State):$script:PyStateCalls"
    [IO.File]::WriteAllText((Join-Path $Logs '27_python.log'), "25`r`n", $Utf8)
    $runs += "$((Get-L2PyView).State):$script:PyStateCalls"
    $runs += "$((Get-L2PyView).State):$script:PyStateCalls"
    $script:PyMemo.At = (Get-Date).AddSeconds(-61)
    $runs += "$((Get-L2PyView).State):$script:PyStateCalls"
    $script:PyMemo = $null
    $runs += "$((Get-L2PyView).State):$script:PyStateCalls"
    [IO.File]::AppendAllText((Join-Path $Logs '12_l2db_import.log'), "12 again`r`n", $Utf8)
    $script:PyStateAnswer = 'throw'
    $threwHere = $false
    try { $runs += "$((Get-L2PyView).State):$script:PyStateCalls" } catch { $threwHere = $true }
    $script:PyStateAnswer = $pyCases['store'].Seen
    $runs += "$((Get-L2PyView).State):$script:PyStateCalls"
    Remove-Item -LiteralPath (Join-Path $Logs '12_l2db_import.log'), (Join-Path $Logs '27_python_state.json'), (Join-Path $Logs '27_python.log') -Force
    $script:PyMemo = $null
    return @{ Runs = ($runs -join ' '); Threw = $threwHere }
  }
  $viewRuns = Get-PyViewRuns
  $wantRuns = 'old:1 old:1 ok:2 ok:3 ok:4 ok:4 ok:5 ok:6 none:7 store:8'
  Check "Get-L2PyView: kept, asked again on the log of 12, the record and the log of 27, after 60 s, after the Check button; a failure - none, not kept ($($viewRuns.Runs))" (($viewRuns.Runs -ceq $wantRuns) -and (-not $viewRuns.Threw))
  $viewBody = (Get-FunctionAst $Wizard 'Get-L2PyView').Body.Extent.Text
  $stampLine = '$memoKey = $stamps -join ''|'''
  Check 'spoil: the stamp line of Get-L2PyView is there' $viewBody.Contains($stampLine)
  Set-Item function:Get-L2PyView (New-SpoiledBlock $viewBody $stampLine '$memoKey = ''''')
  $spoiledRuns = Get-PyViewRuns
  Set-Item function:Get-L2PyView (Get-Body $Wizard 'Get-L2PyView')
  Check "spoil caught: a memo without the stamp - a run of step 12 or 27 is not seen ($($spoiledRuns.Runs))" ($spoiledRuns.Runs -cne $wantRuns)
  $wizardNow = [IO.File]::ReadAllText($Wizard)
  # 12.12 (ADR-0064): and the answers of the probed git.exe files (28_git_find.ps1, $script:L2GitMemo); 14.12: and whether a new window
  # finds a Git of its own ($script:NewWindowGitMemo of Add-L2GitLost).
  $checkButton = { param($wizardText) $wizardText -match '(?m)^\$btnRefresh\.Add_Click\(\{[^\r\n]*\$script:PyMemo = \$null; \$script:L2PyMemo = \$null; \$script:L2GitMemo = \$null; \$script:NewWindowGitMemo = \$null; Update-L2View \}\)' }
  Check 'the Check button drops the memo of Python, the answers of the probed Python and git.exe files and the Git of a new window before the view' (& $checkButton $wizardNow)
  Check 'spoil caught: the Check button without the memo of git.exe' (-not (& $checkButton $wizardNow.Replace(' $script:L2GitMemo = $null;', '')))
  Check 'spoil caught: the Check button without the memo of the Git of a new window' (-not (& $checkButton $wizardNow.Replace(' $script:NewWindowGitMemo = $null;', '')))
  $stateText = (Get-FunctionAst $Steps 'Get-L2State').Body.Extent.Text
  Check 'Get-L2State asks Use-L2GitInPath of 28_git_find.ps1 for Git and keeps what it found (GitUse; a Git outside PATH puts its cmd folder in front of PATH of the window)' ($stateText -match '(?m)^  \$st\.GitUse = Use-L2GitInPath\r?\n  \$st\.Git = \[bool\]\$st\.GitUse\r?$')
  Check 'Get-L2State asks Add-L2GitLost with the source of that Git right after Get-L2UpdateState (14.12)' ($stateText -match '\$st\.Upd = Get-L2UpdateState \$Root \$script:RemoteHeads\r?\n(    #[^\r\n]*\r?\n)?    Add-L2GitLost \$Root \$st\.Upd "\$\(\$st\.GitUse\.Source\)"\r?\n')
  Check 'Get-L2State asks Add-L2DbLost with the database of the folder after that, still only with Git (30.12)' ($stateText -match '    Add-L2GitLost [^\r\n]+\r?\n(    #[^\r\n]*\r?\n)?    Add-L2DbLost \$Root \$st\.Upd \$st\.LocalDb\r?\n  \}')
  Check 'the window starts with an empty memo of the tips (TipGitMemo) and no answer about the Git of a new window' (($wizardNow -match '(?m)^\$script:TipGitMemo = @\{\}\r?$') -and ($wizardNow -match '(?m)^\$script:NewWindowGitMemo = \$null\r?$'))
  Check 'Get-L2State asks Get-L2PyView and Get-L2L2dbCount of kb\l2db_quests.json' ((Get-FunctionAst $Steps 'Get-L2State').Body.Extent.Text -match "\`$st\.Py = Get-L2PyView\r?\n  \`$st\.L2db = Get-L2L2dbCount \(Join-Path \`$Root 'kb\\l2db_quests\.json'\)")
  Remove-Item -LiteralPath function:Get-L2PythonState

  # The real Get-L2PythonState (setup\27_python_find.ps1) on stand-ins - its parameters: a fake python in a PATH folder, the same in a
  # Store folder (\WindowsApps\), in a venv; no launcher, no record of step 27, no registry - and step 4 on what it says.
  $fakePySource = @'
using System;
using System.Diagnostics;
using System.IO;
using System.Text;
public static class L2WizardFakePython {
  public static int Main(string[] args) {
    string self = Process.GetCurrentProcess().MainModule.FileName;
    string cfg = self + ".cfg";
    if (!File.Exists(cfg)) return 9;
    byte[] b = new UTF8Encoding(false).GetBytes(File.ReadAllText(cfg).Trim() + "\n" + self + "\n");
    Stream o = Console.OpenStandardOutput();
    o.Write(b, 0, b.Length);
    o.Flush();
    return 0;
  }
}
'@
  $pyRoot = Join-Path $Work 'pyfind'
  New-Item -ItemType Directory -Force -Path $pyRoot | Out-Null
  $fakePyExe = Join-Path $pyRoot 'l2wizard_fake_python.exe'
  Add-Type -TypeDefinition $fakePySource -OutputAssembly $fakePyExe -OutputType ConsoleApplication
  function Set-WizardFakePython {
    param($folder, $exeName, $versionText)
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
    $exeAt = Join-Path $folder $exeName
    Copy-Item -LiteralPath $fakePyExe -Destination $exeAt -Force
    [IO.File]::WriteAllText($exeAt + '.cfg', $versionText, $Utf8)
    return $exeAt
  }
  $okDir = Join-Path $pyRoot 'path_ok'
  $storeDir = Join-Path $pyRoot 'Local\Microsoft\WindowsApps'
  $oldVenv = Join-Path $pyRoot 'venv_old'
  $emptyVenv = Join-Path $pyRoot 'venv_none'
  $okExe = Set-WizardFakePython $okDir 'l2wizpy.exe' '3 12 1'
  [void](Set-WizardFakePython $storeDir 'l2wizpy.exe' '3 12 1')
  $oldExe = Set-WizardFakePython (Join-Path $oldVenv 'Scripts') 'python.exe' '3 8 10'
  $noRecord = Join-Path $pyRoot 'logs\27_python_state.json'
  $pathKeep = $env:PATH
  $realSeen = & {
    . $PyFindScript
    $seenNow = [ordered]@{}
    try {
      $env:PATH = "$okDir;$pathKeep"
      $seenNow.ok = Get-L2PythonState -PythonCommand 'l2wizpy' -LauncherCommand 'l2wizpy_launcher' -StateFile $noRecord -VenvDir $emptyVenv -RegistryRoots 'none'
      $env:PATH = $pathKeep
      $seenNow.old = Get-L2PythonState -PythonCommand 'l2wizpy' -LauncherCommand 'l2wizpy_launcher' -StateFile $noRecord -VenvDir $oldVenv -RegistryRoots 'none'
      $env:PATH = "$storeDir;$pathKeep"
      $seenNow.store = Get-L2PythonState -PythonCommand 'l2wizpy' -LauncherCommand 'l2wizpy_launcher' -StateFile $noRecord -VenvDir $emptyVenv -RegistryRoots 'none'
      $env:PATH = $pathKeep
      $seenNow.none = Get-L2PythonState -PythonCommand 'l2wizpy' -LauncherCommand 'l2wizpy_launcher' -StateFile $noRecord -VenvDir $emptyVenv -RegistryRoots 'none'
    } finally { $env:PATH = $pathKeep }
    $seenNow
  }
  $realWant = [ordered]@{ ok = @('ok', '3.12.1', $okExe); old = @('old', '3.8.10', $oldExe); store = @('store', '', (Join-Path $storeDir 'l2wizpy.exe')); none = @('none', '', '') }
  $realBad = @()
  foreach ($pyName in $realWant.Keys) {
    $seenOne = $realSeen[$pyName]
    $wantOne = $realWant[$pyName]
    if (("$($seenOne.State)" -ne $wantOne[0]) -or ("$($seenOne.Version)" -ne $wantOne[1]) -or ("$($seenOne.Path)" -ine $wantOne[2])) { $realBad += "$pyName -> $($seenOne.State) $($seenOne.Version) $($seenOne.Path)"; continue }
    $made = Get-TestState $sameBuild
    $made.Py = $seenOne; $made.L2db = 111
    $realStep = Get-TestStep $made 'bots'
    $realAct = @($realStep.Actions | Where-Object { $_.Label -eq 'a_l2db' }) | Select-Object -First 1
    if ((@(@($realStep.Lines) | Where-Object { "$_" -like 'bots_py_*' }) -join ',') -ne $pyCases[$pyName].Line) { $realBad += "$pyName : the line" }
    if ((-not $realAct) -or ($realAct.Kind -ne $pyCases[$pyName].Kind)) { $realBad += "$pyName : the button" }
  }
  Check "the real Get-L2PythonState on stand-ins (PATH, the Store alias, a venv; no launcher, record, registry): ok 3.12.1 / old 3.8.10 / store / none, step 4 - bots_py_yes / old / no, run / run / confirm / confirm$(if ($realBad) { ': ' + ($realBad -join '; ') })" ($realBad.Count -eq 0)

  # setup\27_python_find.ps1 in the wizard: only functions, dot-sourced, in the print; no function name in two files loaded together.
  $pyFindAst = [System.Management.Automation.Language.Parser]::ParseFile($PyFindScript, [ref]$null, [ref]$null)
  $pyFindLoose = @($pyFindAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  $wizardPrintNames = Get-PrintNames (Get-L2WizardPrint $Setup)
  Check '27_python_find.ps1: only functions; 00_wizard.ps1 dot-sources it and keeps it in the print of its files' (($pyFindLoose.Count -eq 0) -and (-not $pyFindAst.ParamBlock) -and ($wizardNow -match "(?m)^\. \(Join-Path \`$Setup '27_python_find\.ps1'\)") -and ($wizardPrintNames -contains '27_python_find.ps1'))
  # 12.12 (ADR-0064): setup\28_git_find.ps1 the same way.
  $gitFindAst = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $Setup '28_git_find.ps1'), [ref]$null, [ref]$null)
  $gitFindLoose = @($gitFindAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  Check '28_git_find.ps1: only functions; 00_wizard.ps1 dot-sources it and keeps it in the print of its files' (($gitFindLoose.Count -eq 0) -and (-not $gitFindAst.ParamBlock) -and ($wizardNow -match "(?m)^\. \(Join-Path \`$Setup '28_git_find\.ps1'\)") -and ($wizardPrintNames -contains '28_git_find.ps1'))
  # 24.12 (step 32): setup\32_local_db_lib.ps1 the same way (Get-L2State reads the mark and the process of the local database with it).
  $ldLibAst = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $Setup '32_local_db_lib.ps1'), [ref]$null, [ref]$null)
  $ldLibLoose = @($ldLibAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  $ldDot = ". (Join-Path `$Setup '32_local_db_lib.ps1')"
  Check '32_local_db_lib.ps1: only functions; 00_wizard.ps1 dot-sources it, loads it at its start and keeps it in the print of its files' (($ldLibLoose.Count -eq 0) -and (-not $ldLibAst.ParamBlock) -and ($wizardNow -match "(?m)^\. \(Join-Path \`$Setup '32_local_db_lib\.ps1'\)") -and ((Get-WizardLoads $wizardNow) -contains '32_local_db_lib.ps1') -and ($wizardPrintNames -contains '32_local_db_lib.ps1'))
  Check 'spoil caught: a wizard without the dot-source of 32_local_db_lib.ps1 does not load it' ($wizardNow.Contains($ldDot) -and (-not ((Get-WizardLoads $wizardNow.Replace($ldDot, '# no library')) -contains '32_local_db_lib.ps1')))
  $loadedTogether = @('00_wizard.ps1', '00_wizard_steps.ps1', '00_wizard_world.ps1', '00_wizard_voice.ps1', '00_wizard_db.ps1', '23_world.ps1', '19_find_mariadb.ps1', '09_build_record.ps1', '22_client_fire_pe.ps1', '26_client_ru_state.ps1', '27_python_find.ps1', '28_git_find.ps1', '32_local_db_lib.ps1')
  function Get-FunctionClashes {
    param($sources)
    $owners = @{}
    $clashes = @()
    foreach ($sourceName in $sources.Keys) {
      $tree = [System.Management.Automation.Language.Parser]::ParseInput($sources[$sourceName], [ref]$null, [ref]$null)
      foreach ($fnAst in $tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $false)) {
        $low = $fnAst.Name.ToLowerInvariant()
        if ($owners.ContainsKey($low) -and ($owners[$low] -ne $sourceName)) { $clashes += "$($fnAst.Name) ($($owners[$low]), $sourceName)" }
        else { $owners[$low] = $sourceName }
      }
    }
    return @($clashes)
  }
  $togetherSources = [ordered]@{}
  foreach ($name in $loadedTogether) { $togetherSources[$name] = [IO.File]::ReadAllText((Join-Path $Setup $name)) }
  $fnClashes = Get-FunctionClashes $togetherSources
  Check "no function name in two of the $($loadedTogether.Count) files the wizard loads together$(if ($fnClashes) { ': ' + ($fnClashes -join '; ') })" ($fnClashes.Count -eq 0)
  $togetherSources['27_python_find.ps1'] = $togetherSources['27_python_find.ps1'] + "`r`nfunction Read-L2Text {`r`n  param(`$file)`r`n  return ''`r`n}`r`n"
  Check 'spoil caught: a copy of 27_python_find.ps1 with its own Read-L2Text' (@(@(Get-FunctionClashes $togetherSources) | Where-Object { $_ -like 'Read-L2Text (*' }).Count -gt 0)
  $togetherSources['00_wizard_voice.ps1'] = $togetherSources['00_wizard_voice.ps1'] + "`r`nfunction Get-L2NewerLog {`r`n  param(`$FirstName, `$SecondName)`r`n  return `$FirstName`r`n}`r`n"
  Check 'spoil caught (10.12): a copy of 00_wizard_voice.ps1 with its own Get-L2NewerLog' (@(@(Get-FunctionClashes $togetherSources) | Where-Object { $_ -like 'Get-L2NewerLog (*' }).Count -gt 0)
  $togetherSources['28_git_find.ps1'] = $togetherSources['28_git_find.ps1'] + "`r`nfunction Get-L2PyView {`r`n  param()`r`n  return `$null`r`n}`r`n"
  Check 'spoil caught (12.12): a copy of 28_git_find.ps1 with its own Get-L2PyView' (@(@(Get-FunctionClashes $togetherSources) | Where-Object { $_ -like 'Get-L2PyView (*' }).Count -gt 0)

  "== step 8: the branch in the list, the titles, the button of the current branch (03.12, the owner's quiz; made-up states)"
  $UpdateBranches = @('main', 'stage', 'dev')
  $tipHeads = @{ main = ('1' * 40); stage = ('2' * 40); dev = ('3' * 40) }
  $shaNow = 'abc1234' + ('0' * 33)
  function Get-UpdTestStep {
    param($updState, [bool]$serverOn = $false)
    $made = Get-TestState @{ State = 'same'; Changed = @(); Why = '' }
    $made.Git = $true
    $made.ServerRunning = $serverOn
    $made.Upd = $updState
    return (Get-TestStep $made 'update')
  }
  function New-TestUpd { param([hashtable]$extra) $made = @{ Zip = $false; Broken = ''; Owner = $false; Sha = $shaNow; Branch = 'dev'; Heads = $tipHeads; Latest = $false; Newer = $false; Count = -1; NoUpdater = @(); Failed = '' }; foreach ($key in $extra.Keys) { $made[$key] = $extra[$key] }; return $made }
  $stateCases = [ordered]@{
    'up to date (Latest)' = @((New-TestUpd @{ Latest = $true }), 'upd_state|dev|upd_state_latest', 'done')
    'newer by 3 (Newer, Count 3)' = @((New-TestUpd @{ Newer = $true; Count = 3 }), 'upd_state|dev|upd_state_newer_n|3', 'ready')
    'newer, the count unknown' = @((New-TestUpd @{ Newer = $true; Count = -1 }), 'upd_state|dev|upd_state_newer', 'ready')
    'the main repository did not answer (no Heads)' = @((New-TestUpd @{ Heads = $null }), 'dev', 'info')
    'a ZIP install' = @((New-TestUpd @{ Zip = $true; Branch = ''; Sha = '' }), 'upd_state_zip', 'info')
    'a working branch' = @((New-TestUpd @{ Branch = 'feature/launcher' }), 'feature/launcher', 'info')
    'detached HEAD' = @((New-TestUpd @{ Branch = '' }), 'upd_state_detached|abc1234', 'info')
  }
  foreach ($caseName in $stateCases.Keys) {
    $case = $stateCases[$caseName]
    $step8 = Get-UpdTestStep $case[0]
    Check "step 8, $caseName - the list shows '$($case[1])' (got '$(Get-L2StateWord $step8)'), the status stays $($case[2])" (($step8.StateText -ceq $case[1]) -and ((Get-L2StateWord $step8) -ceq $case[1]) -and ($step8.Status -eq $case[2]))
  }
  $step8 = Get-UpdTestStep (New-TestUpd @{ Latest = $true }) $true
  Check "step 8, blocked (the server runs): the branch and the status word ('$($step8.StateText)')" (($step8.Status -eq 'blocked') -and ($step8.StateText -ceq 'upd_state|dev|st_blocked'))
  $step8 = Get-UpdTestStep (New-TestUpd @{ Broken = 'fatal: not a git repository'; Branch = ''; Sha = '' })
  Check "step 8, a broken .git: no state text, the list shows the status word ($(Get-L2StateWord $step8))" ((-not $step8.StateText) -and ((Get-L2StateWord $step8) -eq 'st_blocked'))
  $step8 = Get-UpdTestStep (New-TestUpd @{ Owner = $true; Branch = ''; Sha = '' })
  Check 'step 8, another owner of the folder: no state text' (-not $step8.StateText)
  $noGit = Get-TestState @{ State = 'same'; Changed = @(); Why = '' }
  $step8 = Get-TestStep $noGit 'update'
  Check 'step 8, no git: no state text, the status word (14.12: info - step 23 downloads MinGit itself, nothing blocks it)' ((-not $step8.StateText) -and ((Get-L2StateWord $step8) -eq 'st_info'))

  "== steps 1 and 8 and the Git in use (14.12, owner's quiz: step 28 downloads MinGit into tools\git silently - the button a_git runs it without a question; made-up states)"
  $gitAct = 'a_git:run::28_git.bat:'
  function Get-ActText { param($step) return (@($step.Actions | ForEach-Object { "$($_.Label):$($_.Kind):$($_.Question):$(Split-Path -Leaf "$($_.File)"):$($_.Args)" }) -join ', ') }
  # A made-up state with the Git in use: none (no Git), project (the MinGit of tools\git), path (any other place).
  function Get-GitTestState {
    param([string]$source, [hashtable]$extra = @{})
    $made = Get-TestState @{ State = 'same'; Changed = @(); Why = '' }
    $made.Git = ($source -ne 'none')
    $made.GitUse = $(if ($source -eq 'none') { $null } else { [pscustomobject]@{ Exe = 'x\git.exe'; Version = '2.56.1.windows.2'; Line = 'git version 2.56.1.windows.2'; Source = $source; PathDir = '' } })
    foreach ($key in $extra.Keys) { $made[$key] = $extra[$key] }
    return $made
  }
  function Test-GitSteps {
    param([string]$stepsText)
    $bad = @()
    $stepsFn = 'Get-L2Steps'
    if ($stepsText) {
      $spoiledFile = Join-Path $Work 'git_steps_spoiled.ps1'
      [IO.File]::WriteAllText($spoiledFile, $stepsText, (New-Object System.Text.UTF8Encoding($false)))
      $spoiledFn = Get-Body $spoiledFile 'Get-L2Steps'
      Set-Item function:Get-L2StepsSpoiled $spoiledFn
      $stepsFn = 'Get-L2StepsSpoiled'
    }
    foreach ($gitSource in 'none', 'project', 'path') {
      $gitOn = ($gitSource -ne 'none')
      $wantProject = ($gitSource -eq 'project')
      foreach ($pathBad in $false, $true) {
        $build = Get-TestStep (Get-GitTestState $gitSource @{ PathBad = $pathBad }) 'build' $stepsFn
        $wantStatus = $(if ($pathBad) { 'blocked' } else { 'ready' })
        $wantActs = @()
        if (-not $pathBad) { $wantActs += 'a_build:run::01_setup.bat:' }
        if (-not $gitOn) { $wantActs += $gitAct }
        $hasLine = @($build.Lines) -contains 'build_git'
        $hasProject = @($build.Lines) -contains 'git_project'
        if (($build.Status -ne $wantStatus) -or ($hasLine -eq $gitOn) -or ($hasProject -ne $wantProject) -or ((Get-ActText $build) -cne ($wantActs -join ', '))) { $bad += "build git=$gitSource pathBad=$pathBad -> $($build.Status) [$(Get-ActText $build)] lines $(@($build.Lines) -join ' / ')" }
      }
      $build = Get-TestStep (Get-GitTestState $gitSource @{ Jdk = $true; Ant = $true }) 'build' $stepsFn
      if (($build.Status -ne 'done') -or (@($build.Actions).Count -ne 0) -or ((@($build.Lines) -contains 'git_project') -ne $wantProject)) { $bad += "build done git=$gitSource -> $($build.Status) [$(Get-ActText $build)] lines $(@($build.Lines) -join ' / ')" }
      $build = Get-TestStep (Get-GitTestState $gitSource @{ CoreUnfit = $true }) 'build' $stepsFn
      if (($build.Status -ne 'fix') -or ((Get-ActText $build) -cne 'a_build:run::01_setup.bat:') -or ((@($build.Lines) -contains 'git_project') -ne $wantProject)) { $bad += "build fix git=$gitSource -> $($build.Status) [$(Get-ActText $build)] lines $(@($build.Lines) -join ' / ')" }
      $made = Get-GitTestState $gitSource
      if ($gitOn) { $made.Upd = New-TestUpd @{ Latest = $true } }
      $update = Get-TestStep $made 'update' $stepsFn
      if ($gitOn) {
        if ((@($update.Actions | Where-Object { $_.Label -eq 'a_git' }).Count -ne 0) -or (@($update.Lines) -contains 'build_git') -or (@($update.Lines) -contains 'git_project') -or ($update.Status -ne 'done')) { $bad += "update with git=$gitSource -> $($update.Status) [$(Get-ActText $update)]" }
      }
      elseif (($update.Status -ne 'info') -or ($update.StateText) -or (-not (@($update.Lines) -contains 'build_git')) -or ((Get-ActText $update) -cne $gitAct)) { $bad += "update no git -> $($update.Status) [$(Get-ActText $update)] lines $(@($update.Lines) -join ' / ')" }
    }
    if ($stepsText) { Remove-Item -LiteralPath function:Get-L2StepsSpoiled }
    return @($bad)
  }
  $gitBad = Test-GitSteps ''
  Check "step 1 x Git none / project / path: no Git - ready (blocked only by the path), build_git, a_build then a_git (run, no question, 28_git.bat); MinGit of the project - the line git_project in ready / blocked / done / fix; another Git - neither; done - no button; step 8: no Git - info (not blocked), build_git, only a_git (run); with Git - done, no a_git, no line of Git (3 x (2 + 2) + 3 states)$(if ($gitBad) { ': ' + ($gitBad -join '; ') })" ($gitBad.Count -eq 0)
  $stepsSource = ([IO.File]::ReadAllText($Steps)) -replace '\r?\n', "`r`n"
  $buildGitButton = "; if (-not `$st.Git) { `$acts += (New-L2Action (T 'a_git') (Join-Path `$Setup '28_git.bat') '' 'run') }"
  $updateGitLine = "  if (-not `$st.Git) { `$status = 'info'; `$lines += (T 'build_git'); `$acts += (New-L2Action (T 'a_git') (Join-Path `$Setup '28_git.bat') '' 'run') }"
  $projectLine = "  if (`$st.Git -and (`$st.GitUse.Source -eq 'project')) { `$lines += (T 'git_project') }"
  Check 'spoil: the lines of steps 1 and 8 about Git are there' ($stepsSource.Contains($buildGitButton) -and $stepsSource.Contains($updateGitLine) -and $stepsSource.Contains($projectLine))
  $gitSpoils = [ordered]@{
    'step 1 blocked again without Git' = @("    if (-not `$st.Git) { `$lines += (T 'build_git') }", "    if (-not `$st.Git) { `$status = 'blocked'; `$lines += (T 'build_git') }")
    'step 1 without the button a_git' = @($buildGitButton, '')
    'step 1 asks the question q_git again' = @($buildGitButton, $buildGitButton.Replace("'' 'run')", "'' 'confirm' (T 'q_git'))"))
    'step 8 blocked again without Git' = @($updateGitLine, $updateGitLine.Replace("`$status = 'info'", "`$status = 'blocked'"))
    'step 8 asks the question q_git again' = @($updateGitLine, $updateGitLine.Replace("'' 'run')", "'' 'confirm' (T 'q_git'))"))
    'no line git_project' = @($projectLine, '')
    'git_project for any Git' = @($projectLine, $projectLine.Replace("(`$st.GitUse.Source -eq 'project')", '$true'))
  }
  foreach ($spoilName in $gitSpoils.Keys) {
    $spoil = $gitSpoils[$spoilName]
    $spoiledSteps = $stepsSource.Replace($spoil[0], $spoil[1])
    Check "spoil caught: $spoilName" (($spoiledSteps -ne $stepsSource) -and (@(Test-GitSteps $spoiledSteps).Count -gt 0))
  }
  $step8 = Get-UpdTestStep (New-TestUpd @{ Latest = $true })
  $labels = @($step8.Actions | ForEach-Object { $_.Label })
  Check "step 8, on dev: the dev button is a_upd_update (run), main and stage a_upd_switch ($($labels -join '; '))" (($labels -contains 'a_upd_update|br_dev (dev)') -and ($labels -contains 'a_upd_switch|br_main (main)') -and ($labels -contains 'a_upd_switch|br_stage (stage)') -and (@($step8.Actions | Where-Object { $_.Label -eq 'a_upd_update|br_dev (dev)' })[0].Kind -eq 'run'))
  Check "the title on the right: '<step> - upd_title_now <state text>' ($(Get-L2StepHeading $step8))" ((Get-L2StepHeading $step8) -ceq 's_update - upd_title_now|upd_state|dev|upd_state_latest')
  Check 'the title on the right of a step without a state text: the status word' ((Get-L2StepHeading ([pscustomobject]@{ Title = 's_bots'; Status = 'ready'; StateText = '' })) -ceq 's_bots - st_ready')
  # 03.12 (owner's quiz): a branch whose downloaded tip has no updater gets no button - one line names it (upd_no_switch).
  $step8 = Get-UpdTestStep (New-TestUpd @{ Latest = $true; NoUpdater = @('main') })
  $labels = @($step8.Actions | ForEach-Object { $_.Label })
  $noSwitch = @($step8.Lines | Where-Object { "$_" -like 'upd_no_switch|*' })
  Check "step 8 on dev, main without the updater: buttons only for stage (switch) and dev (update) ($($labels -join '; ')), one line upd_no_switch naming br_main (main) ($($noSwitch -join '; '))" ((($labels -join ';') -ceq 'a_upd_switch|br_stage (stage);a_upd_update|br_dev (dev)') -and ($noSwitch.Count -eq 1) -and ($noSwitch[0] -ceq 'upd_no_switch|br_main (main)'))
  $step8 = Get-UpdTestStep (New-TestUpd @{ Latest = $true; NoUpdater = @('main', 'stage') })
  $labels = @($step8.Actions | ForEach-Object { $_.Label })
  $noSwitch = @($step8.Lines | Where-Object { "$_" -like 'upd_no_switch|*' })
  Check "step 8 on dev, main and stage without the updater: only the dev button ($($labels -join '; ')), one line with both labels ($($noSwitch -join '; '))" ((($labels -join ';') -ceq 'a_upd_update|br_dev (dev)') -and ($noSwitch.Count -eq 1) -and ($noSwitch[0] -ceq 'upd_no_switch|br_main (main), br_stage (stage)'))
  $step8 = Get-UpdTestStep (New-TestUpd @{ Zip = $true; Branch = ''; Sha = '' })
  $labels = @($step8.Actions | ForEach-Object { $_.Label })
  Check "step 8 from a ZIP, nothing downloaded yet (NoUpdater empty): three switch buttons, no upd_no_switch line ($($labels -join '; '))" ((($labels -join ';') -ceq 'a_upd_switch|br_main (main);a_upd_switch|br_stage (stage);a_upd_switch|br_dev (dev)') -and (-not @($step8.Lines | Where-Object { "$_" -like 'upd_no_switch*' })))
  # Review 03.12: the line stands right after the line of the branches (the text box is 196 px high - the end of the step is under the fold).
  $step8 = Get-UpdTestStep (New-TestUpd @{ Latest = $true; NoUpdater = @('main') })
  $lineList = @($step8.Lines | ForEach-Object { "$_" })
  $tipsAt = [array]::FindIndex([string[]]$lineList, [Predicate[string]]{ param($l) $l -like 'upd_tips|*' })
  Check "step 8: upd_no_switch right after upd_tips (upd_tips at $tipsAt of $($lineList.Count))" (($tipsAt -ge 0) -and (($tipsAt + 1) -lt $lineList.Count) -and ($lineList[$tipsAt + 1] -ceq 'upd_no_switch|br_main (main)'))
  $step8 = Get-UpdTestStep (New-TestUpd @{ Latest = $true; NoUpdater = @('main') }) $true
  Check "step 8, the server runs: no buttons, the upd_no_switch line still says why main has none ($(@($step8.Actions).Count) buttons)" ((@($step8.Actions).Count -eq 0) -and (@($step8.Lines | Where-Object { "$_" -ceq 'upd_no_switch|br_main (main)' }).Count -eq 1))
  # Spoiled copy: NoUpdater ignored in the loop of the buttons - the main button comes back.
  $noUpdaterLine = "        if (`$upd.NoUpdater -contains `$branchName) { continue }`r`n"
  $loopBody = (Get-FunctionAst $Steps 'Get-L2Steps').Body.Extent.Text
  Check 'spoil: the NoUpdater line of the loop of the buttons is there' $loopBody.Contains($noUpdaterLine)
  Set-Item function:Get-SpoiledNoUpdaterSteps (New-SpoiledBlock $loopBody $noUpdaterLine '')
  $made = Get-TestState @{ State = 'same'; Changed = @(); Why = '' }
  $made.Git = $true
  $made.Upd = New-TestUpd @{ Latest = $true; NoUpdater = @('main') }
  $spoiledLabels = @((Get-TestStep $made 'update' 'Get-SpoiledNoUpdaterSteps').Actions | ForEach-Object { $_.Label })
  Check "spoil caught: NoUpdater ignored - the main button comes back ($($spoiledLabels -join '; '))" ($spoiledLabels -contains 'a_upd_switch|br_main (main)')
  $titleCases = [ordered]@{
    'a branch of the main repository' = @((New-TestUpd @{ Latest = $true }), 'title_branch|dev|abc1234')
    'a working branch' = @((New-TestUpd @{ Branch = 'feature/launcher' }), 'title_branch|feature/launcher|abc1234')
    'a ZIP install' = @((New-TestUpd @{ Zip = $true; Branch = ''; Sha = '' }), 'title_zip')
    'detached HEAD' = @((New-TestUpd @{ Branch = '' }), 'title_detached|abc1234')
    'a broken .git' = @((New-TestUpd @{ Broken = 'fatal'; Branch = ''; Sha = '' }), '')
    'another owner' = @((New-TestUpd @{ Owner = $true; Branch = ''; Sha = '' }), '')
    'no git (no Upd)' = @($null, '')
  }
  foreach ($caseName in $titleCases.Keys) {
    $tail = Get-L2TitleTail $titleCases[$caseName][0]
    Check "the window title, $caseName : '$tail'" ($tail -ceq $titleCases[$caseName][1])
  }
  Check 'the window: the title adds the tail after a middle dot, the list and the -Check line use Get-L2StateWord, the right title Get-L2StepHeading' (($wizardText -match "\`$titleTail = Get-L2TitleTail \`$pcState\.Upd\r?\n  if \(\`$titleTail\) \{ \`$form\.Text = ""\`$\(T 'title'\) \`$\(\[char\]0x00B7\) \`$titleTail"" \}") -and ($wizardText.Contains('[void]$item.SubItems.Add((Get-L2StateWord $step))')) -and ($wizardText.Contains('"`n[$(Get-L2StateWord $step)] $($step.Title)"')) -and ($wizardText.Contains('$lblTitle.Text = (Get-L2StepHeading $step)')) -and (-not ($wizardText -match 'T "st_\$\(\$step\.Status\)"\)\] ')))
  # Spoiled copy: the state text ignored - the list shows the status word again.
  $wordText = (Get-FunctionAst $Steps 'Get-L2StateWord').Body.Extent.Text
  $wordLine = 'if ($step.StateText) { return $step.StateText }'
  Check 'spoil: the state-text line of Get-L2StateWord is there' $wordText.Contains($wordLine)
  Set-Item function:Get-SpoiledStateWord (New-SpoiledBlock $wordText $wordLine '')
  Check 'spoil caught: without the state text the list of step 8 shows the status word (st_done)' ((Get-SpoiledStateWord (Get-UpdTestStep (New-TestUpd @{ Latest = $true }))) -eq 'st_done')
  # The guards of the freshness: only a branch of the main repository, only when the main repository answered.
  $guardCases = [ordered]@{
    'a working branch, Latest' = @((New-TestUpd @{ Branch = 'feature/x'; Latest = $true }), 'feature/x')
    'a working branch, Newer by 3' = @((New-TestUpd @{ Branch = 'feature/x'; Newer = $true; Count = 3 }), 'feature/x')
    'dev, no Heads, Latest' = @((New-TestUpd @{ Heads = $null; Latest = $true }), 'dev')
  }
  foreach ($caseName in $guardCases.Keys) {
    $guardText = Get-L2UpdStateText $guardCases[$caseName][0] 'done'
    Check "the state text, $caseName : only the label, no freshness ('$guardText')" ($guardText -ceq $guardCases[$caseName][1])
  }
  $updTextBody = (Get-FunctionAst $Steps 'Get-L2UpdStateText').Body.Extent.Text
  $guardLine = 'if (($upd.Branch -cin $UpdateBranches) -and $upd.Heads) {'
  Check 'spoil: the guard line of Get-L2UpdStateText is there' $updTextBody.Contains($guardLine)
  Set-Item function:Get-SpoiledNoBranchGuard (New-SpoiledBlock $updTextBody $guardLine 'if ($upd.Heads) {')
  Set-Item function:Get-SpoiledNoHeadsGuard (New-SpoiledBlock $updTextBody $guardLine 'if ($upd.Branch -cin $UpdateBranches) {')
  $spoiledWork = Get-SpoiledNoBranchGuard $guardCases['a working branch, Latest'][0] 'done'
  $spoiledWorkNewer = Get-SpoiledNoBranchGuard $guardCases['a working branch, Newer by 3'][0] 'done'
  Check "spoil caught: without the -cin guard a working branch gets a freshness ('$spoiledWork', '$spoiledWorkNewer')" (($spoiledWork -ceq 'upd_state|feature/x|upd_state_latest') -and ($spoiledWorkNewer -ceq 'upd_state|feature/x|upd_state_newer_n|3'))
  $spoiledNoHeads = Get-SpoiledNoHeadsGuard $guardCases['dev, no Heads, Latest'][0] 'done'
  Check "spoil caught: without the Heads guard dev gets a freshness the main repository did not confirm ('$spoiledNoHeads')" ($spoiledNoHeads -ceq 'upd_state|dev|upd_state_latest')
  # The title on the right of a blocked step or one to fix: the state text carries the status word - no "now".
  $step8 = Get-UpdTestStep (New-TestUpd @{ Latest = $true }) $true
  Check "the title on the right, step 8 blocked: '<step> - <state text>' without upd_title_now ($(Get-L2StepHeading $step8))" ((Get-L2StepHeading $step8) -ceq 's_update - upd_state|dev|st_blocked')
  $fixStep = New-L2Step 'update' 'fix' @() @() '' (Get-L2UpdStateText (New-TestUpd @{ Latest = $true }) 'fix')
  Check "the title on the right, step 8 to fix: without upd_title_now ($(Get-L2StepHeading $fixStep))" ((Get-L2StepHeading $fixStep) -ceq 's_update - upd_state|dev|st_fix')
  $step8 = Get-UpdTestStep (New-TestUpd @{ Newer = $true; Count = 3 })
  Check "the title on the right, step 8 ready: with upd_title_now ($(Get-L2StepHeading $step8))" ((Get-L2StepHeading $step8) -ceq 's_update - upd_title_now|upd_state|dev|upd_state_newer_n|3')

  "== the bots' world in step 8: an older branch, the copy made when leaving it, the return of the bots' data (03.12, the owner's quiz)"
  # Age on the temporary repositories: on stage (its tip is ahead of main) main is older by 1 commit; on main v2 stage is forward; a tip
  # not downloaded and a ZIP install - not known (no entry).
  Invoke-TestGit $proj @('checkout', '-q', '-B', 'stage', $stageSha) | Out-Null
  $upd = Get-L2UpdateState $proj $heads
  Check "Age on stage: main older, 1 commit of stage not in it ($($upd.Age['main']), $($upd.Behind['main'])); none for stage itself and for dev (no updater)" (($upd.Age['main'] -eq 'older') -and ($upd.Behind['main'] -eq 1) -and (-not $upd.Age.ContainsKey('stage')) -and (-not $upd.Age.ContainsKey('dev')))
  $ageBody = (Get-FunctionAst $WorldUi 'Get-L2BranchAge').Body.Extent.Text
  $ancestorCall = "@('merge-base', '--is-ancestor', `$HeadSha, `$Tip)"
  Check 'spoil: the is-ancestor call of Get-L2BranchAge is there' $ageBody.Contains($ancestorCall)
  Set-Item function:Get-L2BranchAge (New-SpoiledBlock $ageBody $ancestorCall "@('merge-base', '--is-ancestor', `$Tip, `$HeadSha)")
  $spoiledAge = (Get-L2UpdateState $proj $heads).Age['main']
  Set-Item function:Get-L2BranchAge (Get-Body $WorldUi 'Get-L2BranchAge')
  Check "spoil caught: the arguments of is-ancestor swapped - main shows as forward on stage ($spoiledAge)" ($spoiledAge -eq 'forward')
  # Review 03.12: git gets the SHA itself (not HEAD - the memo is by SHA); an answer without the count is not kept (asked again).
  $script:GitSeen = @()
  $script:CountCode = 128
  Set-Item function:Invoke-L2Git { param($Dir, [string[]]$GitArgs, [int]$TimeoutMs = 0, [hashtable]$ExtraEnv = $null) $script:GitSeen += ($GitArgs -join ' '); if ($GitArgs[0] -eq 'merge-base') { return @{ Code = 1; Out = ''; Err = '' } }; return @{ Code = $script:CountCode; Out = '4'; Err = '' } }
  $script:AgeMemo = @{}
  $firstAge = Get-L2BranchAge $proj ('5' * 40) ('6' * 40)
  $noCountKept = $script:AgeMemo.Count
  $script:CountCode = 0
  $secondAge = Get-L2BranchAge $proj ('5' * 40) ('6' * 40)
  $thirdAge = Get-L2BranchAge $proj ('5' * 40) ('6' * 40)
  $gitSeen = @($script:GitSeen)
  $script:AgeMemo = $null
  Set-Item function:Invoke-L2Git (Get-Body $Steps 'Invoke-L2Git')
  Check "Get-L2BranchAge: git gets the SHA ($($gitSeen[0])); rev-list failed - older, Behind -1, not kept; next look asks again (4), then the memo (git calls $($gitSeen.Count))" (($gitSeen[0] -ceq "merge-base --is-ancestor $('5' * 40) $('6' * 40)") -and ($gitSeen[1] -ceq "rev-list --count $('6' * 40)..$('5' * 40)") -and (-not ($gitSeen -match '\bHEAD\b')) -and ($firstAge.Age -eq 'older') -and ($firstAge.Behind -eq -1) -and ($noCountKept -eq 0) -and ($secondAge.Behind -eq 4) -and ($thirdAge.Behind -eq 4) -and ($gitSeen.Count -eq 4))
  $keepLine = '$settled = ($seenAge.Age -eq ''forward'') -or (($seenAge.Age -eq ''older'') -and ($seenAge.Behind -ge 0))'
  Check 'spoil: the "settled" line of Get-L2BranchAge is there' $ageBody.Contains($keepLine)
  Set-Item function:Get-SpoiledKeep (New-SpoiledBlock $ageBody $keepLine '$settled = [bool]$seenAge.Age')
  Set-Item function:Invoke-L2Git { param($Dir, [string[]]$GitArgs, [int]$TimeoutMs = 0, [hashtable]$ExtraEnv = $null) if ($GitArgs[0] -eq 'merge-base') { return @{ Code = 1; Out = ''; Err = '' } }; return @{ Code = 128; Out = ''; Err = '' } }
  $script:AgeMemo = @{}
  $null = Get-SpoiledKeep $proj ('5' * 40) ('6' * 40)
  $spoiledKept = $script:AgeMemo.Count
  $script:AgeMemo = $null
  Set-Item function:Invoke-L2Git (Get-Body $Steps 'Invoke-L2Git')
  Check "spoil caught: an answer without the count kept in the memo ($spoiledKept)" ($spoiledKept -eq 1)
  Invoke-TestGit $proj @('checkout', '-q', '-B', 'main', $v2) | Out-Null
  $upd = Get-L2UpdateState $proj $heads
  Check "Age on main v2: stage forward ($($upd.Age['stage'])), none for main itself" (($upd.Age['stage'] -eq 'forward') -and (-not $upd.Age.ContainsKey('main')))
  $upd = Get-L2UpdateState $proj @{ main = $v2; stage = ('a' * 40); dev = '' }
  Check 'Age: a tip not downloaded - no entry (not known)' (-not $upd.Age.ContainsKey('stage'))
  Check 'Age: a ZIP install (a .git without a commit) - no entry' (@((Get-L2UpdateState $zipDir $heads).Age.Keys).Count -eq 0)
  # The memo of the window: a pair it knows is not asked again (a made-up answer comes back).
  $script:AgeMemo = @{}
  $null = Get-L2UpdateState $proj $heads
  $ageKey = "$v2|$stageSha"
  $keptAge = $script:AgeMemo.ContainsKey($ageKey)
  $script:AgeMemo[$ageKey] = @{ Age = 'older'; Behind = 7 }
  $upd = Get-L2UpdateState $proj $heads
  $script:AgeMemo = $null
  Check "the memo of Age: kept after the first look ($keptAge), the second answer comes from it (older, 7)" ($keptAge -and ($upd.Age['stage'] -eq 'older') -and ($upd.Behind['stage'] -eq 7))

  # The copies of setup\23_world.ps1 (the real functions) on a temporary backup\: two whole copies with a time, one without (not known),
  # one not whole; the copy made when leaving dev.
  . $WorldScript
  $cr = Join-Path $Work 'copies'
  Write-TestFile $cr 'backup/update_20261201_100000/aibots_data/chronicle.json' 'a'
  Write-TestFile $cr 'backup/update_20261201_100000/tx.txt' "format=1`r`nop=update`r`ntime=2026-12-01 10:00:00`r`nhead_ref=refs/heads/dev`r`nhead_sha=$('1' * 40)`r`ntarget_ref=refs/heads/main`r`ntarget_sha=$('2' * 40)`r`nstate=done`r`n"
  Write-TestFile $cr 'backup/world_20261202_100000/aibots_data/chronicle.json' 'b'
  Write-TestFile $cr 'backup/world_20261202_100000/world.txt' "format=1`r`nop=world`r`ntime=2026-12-02 10:00:00`r`nfrom=backup\update_20261201_100000`r`nhead_sha=none`r`ncopied=yes`r`nstate=done`r`n"
  Write-TestFile $cr 'backup/update_20261130_100000/aibots_data/chronicle.json' 'c'
  Write-TestFile $cr 'backup/update_20261130_100000/tx.txt' "op=update`r`n"
  Write-TestFile $cr 'backup/world_20261203_100000/aibots_data/chronicle.json' 'd'
  Write-TestFile $cr 'backup/world_20261203_100000/world.txt' "time=2026-12-03 10:00:00`r`ncopied=no`r`nstate=started`r`n"
  $allCopies = @(Get-L2WorldCopies $cr)
  $realCopies = @($allCopies | Where-Object { $_.Whole })
  $leaveDev = Get-L2LeaveCopy $cr 'dev'
  Check "23_world.ps1: 3 whole copies of 4 ($($realCopies.Count) of $($allCopies.Count)), the copy of leaving dev is the update from dev, none of leaving main" (($allCopies.Count -eq 4) -and ($realCopies.Count -eq 3) -and $leaveDev -and ($leaveDev.Rel -eq 'backup\update_20261201_100000') -and ($null -eq (Get-L2LeaveCopy $cr 'main')))
  $copyTexts = @($realCopies | ForEach-Object { Get-L2CopyText $_ })
  Check "the lines of the list: an update - from / to, the world - from which copy, no time - not known ($($copyTexts -join '; '))" (($copyTexts -contains 'rw_item_update|2026-12-01 10:00|dev 1111111|main 2222222') -and ($copyTexts -contains 'rw_item_world|2026-12-02 10:00|backup\update_20261201_100000') -and (@($copyTexts | Where-Object { $_ -like 'rw_item_unknown|*|backup\update_20261130_100000' }).Count -eq 1))
  Check 'the version of a copy: a ZIP install (none / none), a detached HEAD (none / SHA)' (((Get-L2CopyVersion 'none' 'none') -eq 'upd_from_zip') -and ((Get-L2CopyVersion 'none' ('3' * 40)) -eq '3333333'))

  # Step 8 on made-up states (on dev; T answers with the key and its arguments).
  function Get-WorldTestStep {
    param($updState, $leaveCopies, $worldCopies, [hashtable]$extra = @{})
    $made = Get-TestState @{ State = 'same'; Changed = @(); Why = '' }
    $made.Git = $true
    $made.Upd = $updState
    $made.LeaveCopies = $leaveCopies
    $made.WorldCopies = $worldCopies
    foreach ($key in $extra.Keys) { $made[$key] = $extra[$key] }
    return (Get-TestStep $made 'update')
  }
  function Get-BranchAct { param($step, $branchName) return @($step.Actions | Where-Object { "$($_.Args)" -ceq "-Branch $branchName" })[0] }
  $ageUpd = New-TestUpd @{ Latest = $true; Age = @{ main = 'forward'; stage = 'older' }; Behind = @{ main = -1; stage = 3 } }
  $step8 = Get-WorldTestStep $ageUpd @{} @()
  $mainAct = Get-BranchAct $step8 'main'
  $stageAct = Get-BranchAct $step8 'stage'
  Check "forward (main): the plain question as before (confirm, $($mainAct.Question))" (($mainAct.Kind -eq 'confirm') -and ($mainAct.Question -ceq 'q_upd_switch|br_dev (dev)|br_main (main)'))
  Check "older (stage), no copy: the window (world), the warning with 3 commits ($($stageAct.Question)), no copy offered, the arguments -Branch stage either way" (($stageAct.Kind -eq 'world') -and ($stageAct.Question -ceq 'q_world_older|br_dev (dev)|br_stage (stage)|3') -and (-not $stageAct.CopyRel) -and ($stageAct.KeepText -ceq 'world_keep') -and ((Get-L2SwitchArgs $stageAct $true) -ceq '-Branch stage') -and ((Get-L2SwitchArgs $stageAct $false) -ceq '-Branch stage'))
  $step8 = Get-WorldTestStep $ageUpd @{ main = $leaveDev; stage = $leaveDev; dev = $null } @()
  $mainAct = Get-BranchAct $step8 'main'
  $copyAct = Get-BranchAct $step8 'stage'
  Check "older with the copy of leaving it: the window offers it ($($copyAct.CopyText)); keep - -Branch stage, the copy - -WorldCopy ""backup\update_20261201_100000"" (in quotes)" (($copyAct.Kind -eq 'world') -and ($copyAct.CopyRel -ceq 'backup\update_20261201_100000') -and ($copyAct.CopyText -ceq 'world_copy|2026-12-01 10:00|dev 1111111') -and ((Get-L2SwitchArgs $copyAct $false) -ceq '-Branch stage') -and ((Get-L2SwitchArgs $copyAct $true) -ceq '-Branch stage -WorldCopy "backup\update_20261201_100000"'))
  Check 'forward with a copy of leaving it: still the plain question (confirm)' ($mainAct.Kind -eq 'confirm')
  $unknownUpd = New-TestUpd @{ Latest = $true }
  $step8 = Get-WorldTestStep $unknownUpd @{ main = $leaveDev } @()
  $maybeAct = Get-BranchAct $step8 'main'
  $plainAct = Get-BranchAct $step8 'stage'
  Check "not known with a copy (main): the window with the general warning ($($maybeAct.Question)), the copy offered; not known without a copy (stage): the plain question" (($maybeAct.Kind -eq 'world') -and ($maybeAct.Question -ceq 'q_world_maybe|br_dev (dev)|br_main (main)') -and ($maybeAct.CopyRel -ceq 'backup\update_20261201_100000') -and ($plainAct.Kind -eq 'confirm') -and ($plainAct.Question -ceq 'q_upd_switch|br_dev (dev)|br_stage (stage)'))
  $someAct = Get-BranchAct (Get-WorldTestStep (New-TestUpd @{ Latest = $true; Age = @{ stage = 'older' }; Behind = @{ stage = -1 } }) @{} @()) 'stage'
  Check "older, the count not known: q_world_older_some ($($someAct.Question))" ($someAct.Question -ceq 'q_world_older_some|br_dev (dev)|br_stage (stage)')
  $switchBody = (Get-FunctionAst $WorldUi 'Get-L2SwitchAction').Body.Extent.Text
  $choiceLine = "if ((`$age -eq 'forward') -or ((`$age -ne 'older') -and (-not `$LeaveCopy))) {"
  Check 'spoil: the choice line of Get-L2SwitchAction is there' $switchBody.Contains($choiceLine)
  Set-Item function:Get-SpoiledSwitch (New-SpoiledBlock $switchBody $choiceLine "if (`$age -ne 'older') {")
  Check 'spoil caught: without the copy of leaving, a branch not known asks the plain question' ((Get-SpoiledSwitch 'main' 'br_main (main)' 'br_dev (dev)' 'x.bat' $unknownUpd $leaveDev).Kind -eq 'confirm')
  $argsBody = (Get-FunctionAst $WorldUi 'Get-L2SwitchArgs').Body.Extent.Text
  $useLine = 'if ($UseCopy -and $Act.CopyRel)'
  Check 'spoil: the choice of Get-L2SwitchArgs is there' $argsBody.Contains($useLine)
  Set-Item function:Get-SpoiledSwitchArgs (New-SpoiledBlock $argsBody $useLine 'if ($Act.CopyRel)')
  Check 'spoil caught: "keep the world" sends -WorldCopy when the choice is ignored' ((Get-SpoiledSwitchArgs $copyAct $false) -match '-WorldCopy')

  # 03.12 (owner's quiz): a switch to a less stable branch (main 0, stage 1, dev 2; the current branch not known - a ZIP install, a
  # working branch, a detached HEAD) - the warning q_upd_unstable in every kind of the question: confirm (q_upd_switch), the window
  # (q_world_older / q_world_older_some / q_world_maybe). Never to main, not dev -> stage. T answers with the key and its arguments.
  $unstableCases = [ordered]@{
    'main -> stage' = @('stage', @{ Branch = 'main' }, $true)
    'main -> dev' = @('dev', @{ Branch = 'main' }, $true)
    'stage -> dev' = @('dev', @{ Branch = 'stage' }, $true)
    'ZIP -> dev' = @('dev', @{ Zip = $true; Branch = ''; Sha = '' }, $true)
    'ZIP -> stage' = @('stage', @{ Zip = $true; Branch = ''; Sha = '' }, $true)
    'a working branch -> stage' = @('stage', @{ Branch = 'feature/launcher' }, $true)
    'a detached HEAD -> dev' = @('dev', @{ Branch = '' }, $true)
    'dev -> stage' = @('stage', @{ Branch = 'dev' }, $false)
    'stage -> main' = @('main', @{ Branch = 'stage' }, $false)
    'dev -> main' = @('main', @{ Branch = 'dev' }, $false)
    'ZIP -> main' = @('main', @{ Zip = $true; Branch = ''; Sha = '' }, $false)
    'a working branch -> main' = @('main', @{ Branch = 'feature/launcher' }, $false)
  }
  # Every kind of the question for one case: the kind of the button, the question without the warning, the question got.
  function Get-UnstableKinds {
    param($toBranch, [hashtable]$nowFacts, $switchFn = 'Get-L2SwitchAction')
    $toText = "br_$toBranch ($toBranch)"
    $kinds = [ordered]@{
      'confirm, forward' = @{ Upd = @{ Age = @{ $toBranch = 'forward' } }; Copy = $leaveDev; Kind = 'confirm'; Plain = "q_upd_switch|NOW|$toText" }
      'confirm, not known, no copy' = @{ Upd = @{}; Copy = $null; Kind = 'confirm'; Plain = "q_upd_switch|NOW|$toText" }
      'world, older (3)' = @{ Upd = @{ Age = @{ $toBranch = 'older' }; Behind = @{ $toBranch = 3 } }; Copy = $null; Kind = 'world'; Plain = "q_world_older|NOW|$toText|3" }
      'world, older (count not known), a copy' = @{ Upd = @{ Age = @{ $toBranch = 'older' }; Behind = @{ $toBranch = -1 } }; Copy = $leaveDev; Kind = 'world'; Plain = "q_world_older_some|NOW|$toText" }
      'world, not known, a copy' = @{ Upd = @{}; Copy = $leaveDev; Kind = 'world'; Plain = "q_world_maybe|NOW|$toText" }
    }
    $seenKinds = @()
    foreach ($kindName in $kinds.Keys) {
      $kind = $kinds[$kindName]
      $kindUpd = New-TestUpd ($nowFacts + $kind.Upd)
      $kindAct = & $switchFn $toBranch $toText 'NOW' 'x.bat' $kindUpd $kind.Copy
      $seenKinds += @{ Name = $kindName; Kind = $kind.Kind; Got = $kindAct.Kind; Plain = $kind.Plain; Question = "$($kindAct.Question)"; Note = "q_upd_unstable|$toText" }
    }
    return $seenKinds
  }
  foreach ($caseName in $unstableCases.Keys) {
    $case = $unstableCases[$caseName]
    $badKinds = @()
    foreach ($seenKind in (Get-UnstableKinds $case[0] $case[1])) {
      $wantQuestion = if ($case[2]) { "$($seenKind.Plain)`n`n$($seenKind.Note)" } else { $seenKind.Plain }
      if (($seenKind.Got -ne $seenKind.Kind) -or ($seenKind.Question -cne $wantQuestion)) { $badKinds += "$($seenKind.Name): $($seenKind.Got) '$($seenKind.Question)'" }
    }
    Check "a switch $caseName : the warning in $(if ($case[2]) { 'every' } else { 'no' }) kind of the question (confirm forward / not known, world older / older not known with a copy / not known with a copy)$(if ($badKinds) { ': ' + ($badKinds -join '; ') })" ($badKinds.Count -eq 0)
  }
  $wiredAct = Get-BranchAct (Get-WorldTestStep (New-TestUpd @{ Latest = $true; Branch = 'main' }) @{} @()) 'stage'
  $wiredDev = Get-BranchAct (Get-WorldTestStep (New-TestUpd @{ Latest = $true; Age = @{ stage = 'older' }; Behind = @{ stage = 3 } }) @{} @()) 'stage'
  Check "step 8 on main: the button to stage asks with the warning ($("$($wiredAct.Question)" -replace "`n", '\n')); on dev the button to stage (older) - without it" (($wiredAct.Question -ceq "q_upd_switch|br_main (main)|br_stage (stage)`n`nq_upd_unstable|br_stage (stage)") -and ($wiredDev.Question -ceq 'q_world_older|br_dev (dev)|br_stage (stage)|3'))
  # Spoiled copies of Test-L2LessStable: each rule of the quiz has a case that sees it lost.
  $stableBody = (Get-FunctionAst $WorldUi 'Test-L2LessStable').Body.Extent.Text
  $targetLine = "if (`$BranchName -cnotin 'stage', 'dev') { return `$false }"
  $unknownLine = "if (`$nowBranch -cnotin 'main', 'stage', 'dev') { return `$true }"
  $rankLine = 'return ($stableRank[$nowBranch] -lt $stableRank[$BranchName])'
  Check 'spoil: the lines of Test-L2LessStable are there (only stage / dev, not known - yes, the rank)' ($stableBody.Contains($targetLine) -and $stableBody.Contains($unknownLine) -and $stableBody.Contains($rankLine))
  $stableSpoils = [ordered]@{
    'to main too' = @($targetLine, '', 'ZIP -> main')
    'a branch not known - no warning' = @($unknownLine, "if (`$nowBranch -cnotin 'main', 'stage', 'dev') { return `$false }", 'a detached HEAD -> dev')
    'any known branch other than the target' = @($rankLine, 'return ($nowBranch -cne $BranchName)', 'dev -> stage')
    'the rank turned round' = @($rankLine, 'return ($stableRank[$nowBranch] -gt $stableRank[$BranchName])', 'main -> stage')
  }
  foreach ($spoilName in $stableSpoils.Keys) {
    $spoil = $stableSpoils[$spoilName]
    $case = $unstableCases[$spoil[2]]
    Set-Item function:Test-L2LessStable (New-SpoiledBlock $stableBody $spoil[0] $spoil[1])
    $spoiledNotes = @(Get-UnstableKinds $case[0] $case[1] | Where-Object { $_.Question.Contains($_.Note) }).Count
    Set-Item function:Test-L2LessStable (Get-Body $WorldUi 'Test-L2LessStable')
    Check "spoil caught ($spoilName): the case $($spoil[2]) gets the warning $(if ($case[2]) { 'nowhere' } else { 'anyway' }) ($spoiledNotes of 5 questions)" ($spoiledNotes -eq $(if ($case[2]) { 0 } else { 5 }))
  }

  # 14.12 (owner's quiz): old branches find Git only in PATH - a switch to a branch whose downloaded tip does not look at tools\git,
  # while the Git in use is the MinGit of the project and a new window finds no Git of its own, gets the paragraph q_upd_nogit after the
  # first line of every kind of the question; the switch stays allowed. Stand-ins: Test-L2GitInNewWindow, Test-L2GitTipKnowsProject
  # (their calls counted - the new window once, each tip once while it answers $true / $false; $null - asked again).
  $script:GitProbe = @{ Window = $false; Knows = $null; WindowCalls = 0; TipCalls = 0 }
  function Test-L2GitInNewWindow { param() $script:GitProbe.WindowCalls++; return $script:GitProbe.Window }
  function Test-L2GitTipKnowsProject { param([string]$RepoDir, [string]$Rev) $script:GitProbe.TipCalls++; return $script:GitProbe.Knows }
  # One case: GitLost after two looks (Add-L2GitLost twice, the memo of a fresh window), the calls, every kind of the question dev -> stage.
  function Get-GitLostCase {
    param([string]$source, [bool]$window, $knows, [hashtable]$nowFacts = @{}, $lostFn = 'Add-L2GitLost', $switchFn = 'Get-L2SwitchAction')
    $script:GitProbe = @{ Window = $window; Knows = $knows; WindowCalls = 0; TipCalls = 0 }
    $script:NewWindowGitMemo = $null
    $script:TipGitMemo = @{}
    $caseUpd = New-TestUpd (@{ Latest = $true } + $nowFacts)
    & $lostFn 'R' $caseUpd $source
    & $lostFn 'R' $caseUpd $source
    $toText = 'br_stage (stage)'
    $kinds = [ordered]@{
      'confirm, forward' = @(@{ Age = @{ stage = 'forward' } }, $leaveDev, 'confirm', "q_upd_switch|NOW|$toText")
      'confirm, not known, no copy' = @(@{}, $null, 'confirm', "q_upd_switch|NOW|$toText")
      'world, older (3)' = @(@{ Age = @{ stage = 'older' }; Behind = @{ stage = 3 } }, $null, 'world', "q_world_older|NOW|$toText|3")
      'world, older (count not known), a copy' = @(@{ Age = @{ stage = 'older' }; Behind = @{ stage = -1 } }, $leaveDev, 'world', "q_world_older_some|NOW|$toText")
      'world, not known, a copy' = @(@{}, $leaveDev, 'world', "q_world_maybe|NOW|$toText")
    }
    $questions = @()
    foreach ($kindName in $kinds.Keys) {
      $kind = $kinds[$kindName]
      $kindUpd = @{}
      foreach ($key in $caseUpd.Keys) { $kindUpd[$key] = $caseUpd[$key] }
      foreach ($key in $kind[0].Keys) { $kindUpd[$key] = $kind[0][$key] }
      $kindAct = & $switchFn 'stage' $toText 'NOW' 'x.bat' $kindUpd $kind[1]
      $questions += @{ Name = $kindName; Kind = $kind[2]; Got = $kindAct.Kind; Plain = $kind[3]; Question = "$($kindAct.Question)"; Note = "q_upd_nogit|$toText" }
    }
    return @{ Lost = @($caseUpd.GitLost); WindowCalls = $script:GitProbe.WindowCalls; TipCalls = $script:GitProbe.TipCalls; Questions = $questions }
  }
  function Get-GitLostBad {
    param($lostFn = 'Add-L2GitLost', $switchFn = 'Get-L2SwitchAction')
    $bad = @()
    foreach ($source in 'project', 'path') {
      foreach ($window in $true, $false) {
        foreach ($knows in $true, $false, $null) {
          $seen = Get-GitLostCase $source $window $knows @{} $lostFn $switchFn
          $lost = ($source -eq 'project') -and (-not $window) -and ($knows -is [bool]) -and (-not $knows)
          $wantLost = $(if ($lost) { 'main,stage' } else { '' })
          # The new window is asked once in two looks (only for the project's MinGit); each of the 2 tips once while it answers.
          $wantWindow = $(if ($source -eq 'project') { 1 } else { 0 })
          $wantTips = $(if (($source -ne 'project') -or $window) { 0 } elseif ($knows -is [bool]) { 2 } else { 4 })
          $caseName = "$source, new window $window, tip knows $(if ($null -eq $knows) { 'null' } else { $knows })"
          if ((($seen.Lost -join ',') -cne $wantLost) -or ($seen.WindowCalls -ne $wantWindow) -or ($seen.TipCalls -ne $wantTips)) { $bad += "${caseName}: lost '$($seen.Lost -join ',')', window $($seen.WindowCalls), tips $($seen.TipCalls)" }
          foreach ($asked in $seen.Questions) {
            $want = if ($lost) { "$($asked.Plain)`n`n$($asked.Note)" } else { $asked.Plain }
            if (($asked.Got -ne $asked.Kind) -or ($asked.Question -cne $want)) { $bad += "${caseName}, $($asked.Name): $($asked.Got) '$($asked.Question -replace "`n", '\n')'" }
          }
        }
      }
    }
    # Never listed: the current branch, a branch without the updater; nothing asked for a ZIP install, a broken .git, no tips.
    $seen = Get-GitLostCase 'project' $false $false @{ NoUpdater = @('main') } $lostFn $switchFn
    if (($seen.Lost -join ',') -cne 'stage') { $bad += "the current branch dev / main without the updater listed: '$($seen.Lost -join ',')'" }
    foreach ($noTips in @(@{ Zip = $true; Branch = ''; Sha = '' }, @{ Broken = 'fatal: x'; Branch = ''; Sha = '' }, @{ Heads = $null })) {
      $seen = Get-GitLostCase 'project' $false $false $noTips $lostFn $switchFn
      if ($seen.Lost.Count -or $seen.WindowCalls -or $seen.TipCalls) { $bad += "no tips ($(@($noTips.Keys) -join ',')): lost '$($seen.Lost -join ',')', window $($seen.WindowCalls), tips $($seen.TipCalls)" }
    }
    return @($bad)
  }
  $lostBad = Get-GitLostBad
  Check "the paragraph of an old branch: Git of the project / of PATH x a Git in a new window yes / no x the tip knows tools\git yes / no / not known x 5 kinds of the question (dev -> stage) - only project + no new window + no: the paragraph after the first line, the kind kept; the new window asked once, each tip once (not known - again); never the current branch, a branch without the updater, a ZIP / broken .git / no tips (12 x 5 + 4 cases)$(if ($lostBad) { ': ' + ($lostBad -join '; ') })" ($lostBad.Count -eq 0)
  $lostBody = (Get-FunctionAst $WorldUi 'Add-L2GitLost').Body.Extent.Text
  $knowsBody = (Get-FunctionAst $WorldUi 'Get-L2TipKnowsGit').Body.Extent.Text
  $switchBody = (Get-FunctionAst $WorldUi 'Get-L2SwitchAction').Body.Extent.Text
  $lostSpoils = [ordered]@{
    'any Git, not only the MinGit of the project' = @('lost', "(`$GitSource -ne 'project') -or ", '')
    'a Git in a new window ignored' = @('lost', 'if ($script:NewWindowGitMemo) { return }', '')
    'a tip not known taken for one that does not know tools\git' = @('lost', 'if (($knows -is [bool]) -and (-not $knows))', 'if (-not $knows)')
    'the new window asked at every look' = @('lost', 'if ($null -eq $script:NewWindowGitMemo) { $script:NewWindowGitMemo', '$script:NewWindowGitMemo = $null; if ($null -eq $script:NewWindowGitMemo) { $script:NewWindowGitMemo')
    'the current branch listed too' = @('lost', " -or (`$Upd.Branch -ceq `$branchName)", '')
    'the answer of a tip not kept' = @('knows', '$script:TipGitMemo["$Tip"] = $knows', '$null = $knows')
    'the window kinds without the paragraph' = @('switch', 'Add-L2UnstableNote (Add-L2GitNote $act.Question $BranchName $ToLabel $Upd)', 'Add-L2UnstableNote $act.Question')
    'the confirm kinds without the paragraph' = @('switch', "(Add-L2GitNote (T 'q_upd_switch' `$NowLabel `$ToLabel) `$BranchName `$ToLabel `$Upd)", "(T 'q_upd_switch' `$NowLabel `$ToLabel)")
  }
  foreach ($spoilName in $lostSpoils.Keys) {
    $spoil = $lostSpoils[$spoilName]
    $spoilBody = switch ($spoil[0]) { 'lost' { $lostBody } 'knows' { $knowsBody } default { $switchBody } }
    $there = $spoilBody.Contains($spoil[1])
    if ($spoil[0] -eq 'lost') { Set-Item function:Add-L2GitLostSpoiled (New-SpoiledBlock $lostBody $spoil[1] $spoil[2]) } else { Set-Item function:Add-L2GitLostSpoiled (Get-Body $WorldUi 'Add-L2GitLost') }
    if ($spoil[0] -eq 'knows') { Set-Item function:Get-L2TipKnowsGit (New-SpoiledBlock $knowsBody $spoil[1] $spoil[2]) }
    if ($spoil[0] -eq 'switch') { Set-Item function:Get-L2SwitchActionSpoiled (New-SpoiledBlock $switchBody $spoil[1] $spoil[2]) } else { Set-Item function:Get-L2SwitchActionSpoiled (Get-Body $WorldUi 'Get-L2SwitchAction') }
    $spoiledBad = @(Get-GitLostBad 'Add-L2GitLostSpoiled' 'Get-L2SwitchActionSpoiled')
    Set-Item function:Get-L2TipKnowsGit (Get-Body $WorldUi 'Get-L2TipKnowsGit')
    Check "spoil caught ($spoilName): $($spoiledBad.Count) case(s) wrong" ($there -and ($spoiledBad.Count -gt 0))
  }
  Remove-Item -LiteralPath function:Add-L2GitLostSpoiled, function:Get-L2SwitchActionSpoiled, function:Test-L2GitInNewWindow, function:Test-L2GitTipKnowsProject
  $script:NewWindowGitMemo = $null
  $script:TipGitMemo = $null

  # 30.12 (owner's word): the database in the game folder and a branch whose downloaded tip has no setup\32_local_db_run.ps1 - the
  # paragraph q_upd_nodb after the first line, before the other warnings; the switch stays allowed. The stand-in of Invoke-L2Git counts.
  $script:DbProbe = @{ Code = 0; Out = ''; Calls = 0; Args = '' }
  function Invoke-L2Git { param($RepoDir, [string[]]$GitArgs) $script:DbProbe.Calls++; $script:DbProbe.Args = $GitArgs -join ' '; return @{ Code = $script:DbProbe.Code; Out = $script:DbProbe.Out; Err = '' } }
  function Get-DbLostBad {
    param($lostFn = 'Add-L2DbLost', $switchFn = 'Get-L2SwitchAction')
    $bad = @()
    foreach ($localDb in $null, [pscustomobject]@{ State = 'ready' }, [pscustomobject]@{ State = '' }) {
      foreach ($answer in @(@{ Code = 0; Out = '' }, @{ Code = 0; Out = "setup/32_local_db_run.ps1`n" }, @{ Code = 128; Out = '' })) {
        $script:DbProbe = @{ Code = $answer.Code; Out = $answer.Out; Calls = 0; Args = '' }
        $script:TipDbMemo = $null
        $dbUpd = New-TestUpd @{ Latest = $true; GitLost = @('stage') }
        & $lostFn 'R' $dbUpd $localDb
        & $lostFn 'R' $dbUpd $localDb
        $lost = $localDb -and ($answer.Code -eq 0) -and (-not $answer.Out)
        $wantLost = $(if ($lost) { 'main,stage' } else { '' })
        # Each of the 2 tips once while git answers, again when it did not.
        $wantCalls = $(if (-not $localDb) { 0 } elseif ($answer.Code -eq 0) { 2 } else { 4 })
        $caseName = "database $(if ($localDb) { "'$($localDb.State)'" } else { 'none' }), git $($answer.Code) '$("$($answer.Out)".Trim())'"
        if ((($dbUpd.DbLost -join ',') -cne $wantLost) -or ($script:DbProbe.Calls -ne $wantCalls)) { $bad += "${caseName}: lost '$($dbUpd.DbLost -join ',')', asked $($script:DbProbe.Calls)" }
        foreach ($kindFacts in @{ Age = @{ stage = 'forward' } }, @{ Age = @{ stage = 'older' }; Behind = @{ stage = 3 } }) {
          $kindUpd = @{}
          foreach ($key in $dbUpd.Keys) { $kindUpd[$key] = $dbUpd[$key] }
          $kindUpd.Branch = 'main'
          foreach ($key in $kindFacts.Keys) { $kindUpd[$key] = $kindFacts[$key] }
          $dbAct = & $switchFn 'stage' 'TO' 'NOW' 'x.bat' $kindUpd $null
          $wantText = "$(if ($kindFacts.Age.stage -eq 'older') { 'q_world_older|NOW|TO|3' } else { 'q_upd_switch|NOW|TO' })$(if ($lost) { "`n`nq_upd_nodb|TO" })`n`nq_upd_unstable|TO`n`nq_upd_nogit|TO"
          if ("$($dbAct.Question)" -cne $wantText) { $bad += "${caseName}, $($dbAct.Kind): '$("$($dbAct.Question)" -replace "`n", '\n')'" }
        }
      }
    }
    $ready = [pscustomobject]@{ State = 'ready' }
    foreach ($noTips in @(@{ Zip = $true; Branch = ''; Sha = '' }, @{ Broken = 'fatal: x'; Branch = ''; Sha = '' }, @{ Heads = $null }, @{ NoUpdater = @('main', 'stage') })) {
      $script:DbProbe = @{ Code = 0; Out = ''; Calls = 0; Args = '' }
      $script:TipDbMemo = @{}
      $dbUpd = New-TestUpd $noTips
      & $lostFn 'R' $dbUpd $ready
      if (@($dbUpd.DbLost).Count -or $script:DbProbe.Calls) { $bad += "no tips ($(@($noTips.Keys) -join ',')): lost '$($dbUpd.DbLost -join ',')', asked $($script:DbProbe.Calls)" }
    }
    return @($bad)
  }
  $dbBad = @(Get-DbLostBad)
  Check "the paragraph of a branch without the database of the folder: no database / one / one with an unreadable mark x the tip has the start of it no / yes / not known x confirm and window (main -> stage) - only a database + no: the paragraph first, before the two other warnings; each tip once (not known - again), nothing asked without a database, tips, or for the current branch and one without the updater (9 x 3 + 4 cases)$(if ($dbBad) { ': ' + ($dbBad -join '; ') })" ($dbBad.Count -eq 0)
  $dbLostBody = (Get-FunctionAst $WorldUi 'Add-L2DbLost').Body.Extent.Text
  $dbSwitchBody = (Get-FunctionAst $WorldUi 'Get-L2SwitchAction').Body.Extent.Text
  $dbSpoils = [ordered]@{
    'said without a database in the folder' = @('lost', '(-not $LocalDb) -or ', '')
    'a tip not known taken for one without the database' = @('lost', 'if (($knows -is [bool]) -and (-not $knows))', 'if (-not $knows)')
    'the window kinds without the paragraph' = @('switch', '  $act.Question = Add-L2DbNote $act.Question $BranchName $ToLabel $Upd', '')
  }
  foreach ($spoilName in $dbSpoils.Keys) {
    $spoil = $dbSpoils[$spoilName]
    $spoilBody = $(if ($spoil[0] -eq 'lost') { $dbLostBody } else { $dbSwitchBody })
    Set-Item function:DbSpoiled (New-SpoiledBlock $spoilBody $spoil[1] $spoil[2])
    $spoiledBad = @($(if ($spoil[0] -eq 'lost') { Get-DbLostBad 'DbSpoiled' } else { Get-DbLostBad 'Add-L2DbLost' 'DbSpoiled' }))
    Check "spoil caught ($spoilName): $($spoiledBad.Count) case(s) wrong" ($spoilBody.Contains($spoil[1]) -and ($spoiledBad.Count -gt 0))
  }
  Remove-Item -LiteralPath function:DbSpoiled
  Set-Item function:Invoke-L2Git (Get-Body (Find-WizardFile 'Invoke-L2Git') 'Invoke-L2Git')
  $script:TipDbMemo = $null

  # The button of the return: there with a whole copy, not while step 23 runs, not when the step is blocked or to fix.
  $restoreActs = @((Get-WorldTestStep $unknownUpd @{} $realCopies).Actions | Where-Object { $_.Kind -eq 'restore' })
  Check "the return button: one (a_world_restore, 23_update.bat, the 3 copies), the last button" (($restoreActs.Count -eq 1) -and ($restoreActs[0].Label -ceq 'a_world_restore') -and ("$($restoreActs[0].File)" -like '*\setup\23_update.bat') -and (@($restoreActs[0].Copies).Count -eq 3) -and (@((Get-WorldTestStep $unknownUpd @{} $realCopies).Actions)[-1].Kind -eq 'restore'))
  $notWhole = @($allCopies | Where-Object { -not $_.Whole })
  $noButton = [ordered]@{
    'no copy' = (Get-WorldTestStep $unknownUpd @{} @())
    'a state without WorldCopies' = (Get-WorldTestStep $unknownUpd $null $null)
    'only a copy that is not whole' = (Get-WorldTestStep $unknownUpd @{} $notWhole)
    'the server runs (blocked)' = (Get-WorldTestStep $unknownUpd @{} $realCopies @{ ServerRunning = $true })
    'step 23 runs' = (Get-WorldTestStep $unknownUpd @{} $realCopies @{ UpdRunning = $true })
    'a broken .git (blocked)' = (Get-WorldTestStep (New-TestUpd @{ Broken = 'fatal'; Branch = ''; Sha = '' }) @{} $realCopies)
    'a stopped run with a broken .git (fix)' = (Get-WorldTestStep (New-TestUpd @{ Broken = 'fatal'; Branch = ''; Sha = '' }) @{} $realCopies @{ UpdPending = $true; UpdRestored = $false })
  }
  foreach ($caseName in $noButton.Keys) { Check "no return button: $caseName" (-not @($noButton[$caseName].Actions | Where-Object { $_.Kind -eq 'restore' })) }
  $restoreActsBody = (Get-FunctionAst $WorldUi 'Get-L2RestoreActs').Body.Extent.Text
  $runLine = 'if ((-not $St.UpdRunning) -and ($wholeCopies.Count -gt 0))'
  $wholeLine = 'Where-Object { $_ -and $_.Whole -and (Test-L2CopyName $_.Rel) }'
  Check 'spoil: the guard and the filter of the return button (Get-L2RestoreActs) are there' ($restoreActsBody.Contains($runLine) -and $restoreActsBody.Contains($wholeLine))
  $runState = Get-TestState @{ State = 'same'; Changed = @(); Why = '' }
  $runState.Git = $true; $runState.Upd = $unknownUpd; $runState.WorldCopies = $realCopies; $runState.UpdRunning = $true
  $cutState = Get-TestState @{ State = 'same'; Changed = @(); Why = '' }
  $cutState.Git = $true; $cutState.Upd = $unknownUpd; $cutState.WorldCopies = $notWhole
  Set-Item function:Get-L2RestoreActs (New-SpoiledBlock $restoreActsBody $runLine 'if ($wholeCopies.Count -gt 0)')
  $spoiledRun = @((Get-TestStep $runState 'update').Actions | Where-Object { $_.Kind -eq 'restore' }).Count
  Set-Item function:Get-L2RestoreActs (New-SpoiledBlock $restoreActsBody $wholeLine 'Where-Object { $_ }')
  $spoiledWhole = @((Get-TestStep $cutState 'update').Actions | Where-Object { $_.Kind -eq 'restore' }).Count
  Set-Item function:Get-L2RestoreActs (Get-Body $WorldUi 'Get-L2RestoreActs')
  Check "spoil caught: without the guard the return button is there while step 23 runs ($spoiledRun); without the filter - for a copy that is not whole ($spoiledWhole)" (($spoiledRun -eq 1) -and ($spoiledWhole -eq 1))
  # Review 03.12: a copy whose name has % or " is not offered (cmd expands % even in quotes, " ends them).
  $percentCopy = [pscustomobject]@{ Rel = 'backup\update_50%x'; Kind = 'update'; Time = '2026-12-04 10:00:00'; FromRef = 'refs/heads/dev'; FromSha = ('1' * 40); ToRef = 'refs/heads/main'; ToSha = ('2' * 40); Done = $true; Known = $true; Whole = $true }
  $quoteCopy = [pscustomobject]@{ Rel = 'backup\update_a"b'; Kind = 'update'; Time = '2026-12-04 10:00:00'; FromRef = 'refs/heads/dev'; FromSha = ('1' * 40); ToRef = 'refs/heads/main'; ToSha = ('2' * 40); Done = $true; Known = $true; Whole = $true }
  $badOnly = @((Get-WorldTestStep $unknownUpd @{} @($percentCopy, $quoteCopy)).Actions | Where-Object { $_.Kind -eq 'restore' })
  $mixedActs = @((Get-WorldTestStep $unknownUpd @{} (@($percentCopy) + $realCopies)).Actions | Where-Object { $_.Kind -eq 'restore' })
  $percentLeave = Get-BranchAct (Get-WorldTestStep $unknownUpd @{ main = $percentCopy } @()) 'main'
  Check "a copy with % or "" in its name: no return button for only such copies; not in the list beside others ($(@($mixedActs[0].Copies).Count) of 4); a copy of leaving with % is not offered (the plain question)" (($badOnly.Count -eq 0) -and ($mixedActs.Count -eq 1) -and (@($mixedActs[0].Copies).Count -eq 3) -and (-not (@($mixedActs[0].Copies) | Where-Object { $_.Rel -match '%' })) -and ($percentLeave.Kind -eq 'confirm') -and (-not (Test-L2CopyName 'backup\update_a"b')) -and (Test-L2CopyName 'backup\update_a)&b'))
  # Get-L2WorldState on a temporary backup\ (the real 23_world.ps1): a copy named with ( ) & is listed, one with % is not.
  $nameRoot = Join-Path $Work 'names'
  foreach ($folder in 'update_20261204_100000 (a)&b', 'update_20261204_110000%x') {
    Write-TestFile $nameRoot "backup/$folder/aibots_data/chronicle.json" 'n'
    Write-TestFile $nameRoot "backup/$folder/tx.txt" "time=2026-12-04 10:00:00`r`nhead_ref=refs/heads/dev`r`ntarget_ref=refs/heads/main`r`nstate=done`r`n"
  }
  $nameState = Get-L2WorldState $nameRoot
  $nameRels = @($nameState.Copies | ForEach-Object { $_.Rel })
  Check "Get-L2WorldState: the copy with ( ) & listed, the one with % not ($($nameRels -join '; ')); its argument in quotes; the copy of leaving dev is it - the newer one with % does not hide it" (($nameRels.Count -eq 1) -and ($nameRels[0] -ceq 'backup\update_20261204_100000 (a)&b') -and ((Get-L2RestoreArgs $nameRels[0] $false) -ceq '-RestoreWorld "backup\update_20261204_100000 (a)&b"') -and ($nameState.Leave['dev'].Rel -ceq 'backup\update_20261204_100000 (a)&b'))
  Check 'the arguments of the return: -RestoreWorld "<copy>" (always in quotes - a name with ) and & stays one argument), with the box -Ledger' (((Get-L2RestoreArgs 'backup\update_1' $false) -ceq '-RestoreWorld "backup\update_1"') -and ((Get-L2RestoreArgs 'backup\update_1' $true) -ceq '-RestoreWorld "backup\update_1" -Ledger') -and ((Get-L2RestoreArgs 'backup\update_a)&b' $false) -ceq '-RestoreWorld "backup\update_a)&b"'))
  $restoreArgsBody = (Get-FunctionAst $WorldUi 'Get-L2RestoreArgs').Body.Extent.Text
  $ledgerLine = "if (`$WithLedger) { `$made += ' -Ledger' }"
  Check 'spoil: the -Ledger line of Get-L2RestoreArgs is there' $restoreArgsBody.Contains($ledgerLine)
  Set-Item function:Get-SpoiledRestoreArgs (New-SpoiledBlock $restoreArgsBody $ledgerLine '')
  Check 'spoil caught: the box of the ledger lost' ((Get-SpoiledRestoreArgs 'backup\update_1' $true) -ceq '-RestoreWorld "backup\update_1"')

  # The windows, built but not shown: what is chosen gives the arguments.
  Add-Type -AssemblyName System.Windows.Forms
  Add-Type -AssemblyName System.Drawing
  $restoreAct = New-L2RestoreAction (Join-Path $Setup '23_update.bat') $realCopies
  $restoreBox = New-L2RestoreDialog $restoreAct
  try {
    $noPick = Read-L2RestoreDialog $restoreBox
    $okBefore = $restoreBox.Ok.Enabled
    $restoreBox.List.SelectedIndex = 1
    $okAfter = $restoreBox.Ok.Enabled
    $plainPick = Read-L2RestoreDialog $restoreBox
    $ledgerFirst = $restoreBox.Ledger.Checked
    $restoreBox.Ledger.Checked = $true
    $ledgerPick = Read-L2RestoreDialog $restoreBox
    $listed = @($restoreBox.List.Items | ForEach-Object { "$_" })
  } finally { $restoreBox.Form.Dispose() }
  $pickRel = $realCopies[1].Rel
  Check "the return window: the copies listed newest first as Get-L2CopyText, nothing chosen - no arguments and the button off; copy 2 - -RestoreWorld `"$pickRel`"; the box (off at first) - -Ledger" (($null -eq $noPick) -and (-not $okBefore) -and $okAfter -and ($plainPick -ceq "-RestoreWorld `"$pickRel`"") -and (-not $ledgerFirst) -and ($ledgerPick -ceq "-RestoreWorld `"$pickRel`" -Ledger") -and (($listed -join '|') -ceq ((@($realCopies | ForEach-Object { Get-L2CopyText $_ })) -join '|')))
  $readBody = (Get-FunctionAst $WorldUi 'Read-L2RestoreDialog').Body.Extent.Text
  $pickLine = 'if ($at -lt 0) { return $null }'
  Check 'spoil: the empty-choice line of Read-L2RestoreDialog is there' $readBody.Contains($pickLine)
  Set-Item function:Read-SpoiledRestore (New-SpoiledBlock $readBody $pickLine '')
  $emptyBox = New-L2RestoreDialog $restoreAct
  try { $spoiledPick = Read-SpoiledRestore $emptyBox } finally { $emptyBox.Form.Dispose() }
  Check "spoil caught: nothing chosen still gives arguments ($spoiledPick)" ($null -ne $spoiledPick)
  $switchBox = New-L2SwitchDialog $copyAct
  try {
    $keepFirst = $switchBox.Keep.Checked
    $keepArgs = Read-L2SwitchDialog $switchBox
    $switchBox.Copy.Checked = $true
    $copyArgs = Read-L2SwitchDialog $switchBox
    $keepAfter = $switchBox.Keep.Checked
  } finally { $switchBox.Form.Dispose() }
  Check "the switch window with a copy: keep the world (the default) - $keepArgs; the copy - $copyArgs, keep unchecked" ($keepFirst -and ($keepArgs -ceq '-Branch stage') -and ($copyArgs -ceq '-Branch stage -WorldCopy "backup\update_20261201_100000"') -and (-not $keepAfter))
  $bareBox = New-L2SwitchDialog $stageAct
  try { $bareArgs = Read-L2SwitchDialog $bareBox; $bareTexts = @($bareBox.Stack | ForEach-Object { "$($_.Part.Text)" }); $bareCopy = $bareBox.Copy } finally { $bareBox.Form.Dispose() }
  Check "the switch window without a copy: only keep the world, the line world_nocopy, -Branch stage ($($bareTexts -join ' / '))" (($null -eq $bareCopy) -and ($bareArgs -ceq '-Branch stage') -and ($bareTexts -contains 'world_nocopy') -and ($bareTexts -contains 'world_keep') -and (-not ($bareTexts -like 'world_copy*')))
  # Review 03.12: a 1366 x 768 screen at 125 % leaves about 575 px of height - both windows start at most 520 high (client) and shrink to 480.
  $sizeBoxes = @((New-L2SwitchDialog $copyAct), (New-L2RestoreDialog $restoreAct))
  $sizeText = @($sizeBoxes | ForEach-Object { "$($_.Form.ClientSize.Width)x$($_.Form.ClientSize.Height), min $($_.Form.MinimumSize.Width)x$($_.Form.MinimumSize.Height)" })
  $sizeBad = @($sizeBoxes | Where-Object { ($_.Form.ClientSize.Height -gt 520) -or ($_.Form.MinimumSize.Height -gt 480) -or ($_.Form.ClientSize.Width -gt 760) }).Count
  foreach ($sizeBox in $sizeBoxes) { $sizeBox.Form.Dispose() }
  Check "the windows of the world fit a low screen: at first at most 520 high, the smallest at most 480 ($($sizeText -join '; '))" ($sizeBad -eq 0)
  Check 'the window of the wizard: world and restore open their windows, the arguments of the choice go to the step' ($wizardText.Contains("Show-L2WorldDialog (New-L2SwitchDialog `$act) 'Read-L2SwitchDialog'") -and $wizardText.Contains("Show-L2WorldDialog (New-L2RestoreDialog `$act) 'Read-L2RestoreDialog'") -and $wizardText.Contains('if ($launchArgs) { $launch.ArgumentList = $launchArgs }'))
  # Review 03.12: the hint h_world_stopped only for a return that stopped in the middle (a backup of the world was made), not for a refusal.
  $worldLogs = [ordered]@{
    'a switch, the return stopped (a backup made)' = @("SETUP 23 FAILED: the update is done and built, but returning the bots' data stopped: x is held (the world from before it is in backup\world_1\aibots_data) - run setup\23_update.bat -RestoreWorld ""backup\update_1"" (the server stopped) to finish it.", $true)
    '-RestoreWorld stopped in the middle' = @("SETUP 23 FAILED: returning the bots' data from backup\update_1 stopped in the middle: x is held. The world from before it is in backup\world_1\aibots_data; run the same command again to finish it (or -RestoreWorld ""backup\world_1"" to go back).", $true)
    '-RestoreWorld from a copy with a space, ( ) and & stopped in the middle' = @("SETUP 23 FAILED: returning the bots' data from backup\update_20261204_100000 (a)&b stopped in the middle: x is held. The world from before it is in backup\world_1\aibots_data; run the same command again to finish it (or -RestoreWorld ""backup\world_1"" -Ledger to go back).", $true)
    'a switch, the return refused before any change' = @("SETUP 23 FAILED: the update is done, but the bots' data was not returned: server\game\data\aibots\memory\linked is a link (a junction or a symbolic link) - the world cannot be copied safely. Make it a plain folder or file and run again. The bots' data was not changed.", $false)
    'a return that went through (its title line names the copy)' = @("`r`n== Returning the bots' data from backup\update_20261204_100000 (a)&b (the memory of the bots, the chronicle and the legacy) ==`r`n  < memory\a.json`r`nSETUP 23 FAILED: x is held.", $false)
  }
  foreach ($caseName in $worldLogs.Keys) {
    [IO.File]::WriteAllText((Join-Path $Logs '23_update.log'), "23_update`r`n  stopped: x`r`n`r`n$($worldLogs[$caseName][0])`r`n", $Utf8)
    $logHints = @((Get-L2LogView '23_update.log').Hints)
    Check "the log view, $caseName : h_world_stopped $(if ($worldLogs[$caseName][1]) { 'there' } else { 'not there' }) ($($logHints -join '; '))" ((($logHints -contains 'h_world_stopped') -eq $worldLogs[$caseName][1]) -and (@($logHints | Where-Object { "$_" -like 'h_failed|*' }).Count -eq 1))
  }
  # Spoiled copies of the pattern: the old \S+ misses a copy named with a space; a pattern without the colon after "stopped" also
  # takes the title line of a return that went through ... "stopped" written in the name of its copy.
  $viewBody = (Get-FunctionAst $Steps 'Get-L2LogView').Body.Extent.Text
  $stopPattern = """returning the bots' data (from [^\r\n]+? )?stopped( in the middle)?:"" = 'h_world_stopped'"
  Check 'spoil: the pattern of h_world_stopped is there' $viewBody.Contains($stopPattern)
  $spaceLog = "SETUP 23 FAILED: returning the bots' data from backup\update_20261204_100000 (a)&b stopped in the middle: x is held."
  $titleLog = "== Returning the bots' data from backup\update_1 stopped now (the memory of the bots) ==`r`nSETUP 23 FAILED: x is held."
  $stopSpoils = [ordered]@{
    'the old \S+ - a copy with a space' = @("""returning the bots' data (from \S+ )?stopped"" = 'h_world_stopped'", $spaceLog, $false)
    'no colon - the title of a return whose copy has stopped in its name' = @("""returning the bots' data (from [^\r\n]+? )?stopped"" = 'h_world_stopped'", $titleLog, $true)
  }
  $titleHints = @()
  foreach ($spoilName in $stopSpoils.Keys) {
    $spoil = $stopSpoils[$spoilName]
    [IO.File]::WriteAllText((Join-Path $Logs '23_update.log'), "23_update`r`n$($spoil[1])`r`n", $Utf8)
    $titleHints += [bool](@((Get-L2LogView '23_update.log').Hints) -contains 'h_world_stopped')
    Set-Item function:Get-L2LogView (New-SpoiledBlock $viewBody $stopPattern $spoil[0])
    $spoiledHint = @((Get-L2LogView '23_update.log').Hints) -contains 'h_world_stopped'
    Set-Item function:Get-L2LogView (Get-Body $Steps 'Get-L2LogView')
    Check "spoil caught ($spoilName): h_world_stopped $(if ($spoil[2]) { 'there' } else { 'not there' })" ($spoiledHint -eq $spoil[2])
  }
  Check "the real pattern on the same logs: the copy with a space - the hint; the title of a return - none ($($titleHints -join ', '))" (($titleHints[0] -eq $true) -and ($titleHints[1] -eq $false))
  # 24.12 (step 32): h_local_db for SETUP 32 FAILED and SETUP 32 UNDO FAILED (the step, its undo, the keeper of start_server.bat), not for FINISHED.
  $ldLogs = [ordered]@{ 'SETUP 32 FAILED' = $true; 'SETUP 32 UNDO FAILED' = $true; 'SETUP 32 FINISHED' = $false }
  $ldHintBad = @()
  foreach ($ldEnd in $ldLogs.Keys) {
    [IO.File]::WriteAllText((Join-Path $Logs '32_local_db.log'), "32_local_db`r`n`r`n${ldEnd}: x`r`n", $Utf8)
    if ((@((Get-L2LogView '32_local_db.log').Hints) -contains 'h_local_db') -ne $ldLogs[$ldEnd]) { $ldHintBad += $ldEnd }
  }
  Check "the log view of step 32: h_local_db for SETUP 32 FAILED and SETUP 32 UNDO FAILED, not for FINISHED$(if ($ldHintBad) { ' - wrong: ' + ($ldHintBad -join ', ') })" ($ldHintBad.Count -eq 0)
  $ldHintLine = "if (`$content -match 'SETUP 32( UNDO)? FAILED') { `$hints += (T 'h_local_db') }"
  Set-Item function:Get-L2LogView (New-SpoiledBlock $viewBody $ldHintLine "if (`$content -match 'SETUP 32 FAILED') { `$hints += (T 'h_local_db') }")
  [IO.File]::WriteAllText((Join-Path $Logs '32_local_db.log'), "32_local_db`r`n`r`nSETUP 32 UNDO FAILED: x`r`n", $Utf8)
  $ldSpoiledHint = @((Get-L2LogView '32_local_db.log').Hints) -contains 'h_local_db'
  Set-Item function:Get-L2LogView (Get-Body $Steps 'Get-L2LogView')
  Check 'spoil caught: h_local_db without the undo' ($viewBody.Contains($ldHintLine) -and (-not $ldSpoiledHint))
  Remove-Item -LiteralPath (Join-Path $Logs '32_local_db.log') -Force

  "== 10.12 (owner's quiz, ADR-0072): step 9 'Voice and companions' (setup\00_wizard_voice.ps1)"
  # Test-L2DbPort of setup\19_find_mariadb.ps1 (the probe of the page) - its own text only: the whole file sets $ErrorActionPreference.
  . ([scriptblock]::Create((Get-FunctionAst (Join-Path $Setup '19_find_mariadb.ps1') 'Test-L2DbPort').Extent.Text))
  $voiceRoot = Join-Path $Work 'voiceproj'
  New-Item -ItemType Directory -Force -Path $voiceRoot | Out-Null
  $engineRels = @('voice/whisper/Release/whisper-server.exe', 'voice/whisper/ggml-small.bin', 'voice/piper/piper.exe', 'voice/voices/ru_RU-irina-medium.onnx',
    'voice/voices/ru_RU-irina-medium.onnx.json', 'voice/voices/ru_RU-ruslan-medium.onnx', 'voice/voices/ru_RU-ruslan-medium.onnx.json')
  $batText = [IO.File]::ReadAllText((Join-Path $Root 'start_voice.bat'))
  $batFiles = @([regex]::Matches($batText, '"(voice\\[^"]+)"') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -notmatch '\\helper$' })
  Check "the 7 engine files of the harness are the ones start_voice.bat checks ($($batFiles.Count))" ((($batFiles | Sort-Object) -join '|') -ceq ((@($engineRels | ForEach-Object { $_.Replace('/', '\') }) | Sort-Object) -join '|'))
  $seenNone = Get-L2VoiceState $voiceRoot $false
  Check 'no voice\: none, 7 missing, no .part, nothing to remove, the helper not running, MapPort 8787 (no life.ini), the page not answering' (($seenNone.Engines -eq 'none') -and (@($seenNone.Missing).Count -eq 7) -and (-not $seenNone.Part) -and (-not $seenNone.Any) -and (-not $seenNone.HelperRunning) -and ($seenNone.MapPort -eq 8787) -and ($seenNone.PageUrl -ceq 'http://127.0.0.1:8787/ai.html') -and (-not $seenNone.PageAnswers) -and (-not $seenNone.Guide) -and (-not $seenNone.StartVoice))
  Write-TestFile $voiceRoot 'voice/voice.ini' "Key = MButton`r`n"
  $seenIni = Get-L2VoiceState $voiceRoot $false
  Check 'only voice\voice.ini (the player''s settings, kept by the undo): none, nothing to remove' (($seenIni.Engines -eq 'none') -and (-not $seenIni.Any))
  foreach ($rel in $engineRels[0..2]) { Write-TestFile $voiceRoot $rel 'x' }
  $seenThree = Get-L2VoiceState $voiceRoot $false
  Check "3 of 7 engine files: partial, missing $(@($seenThree.Missing).Count) (the paths of start_voice.bat), something to remove, no .part" (($seenThree.Engines -eq 'partial') -and (@($seenThree.Missing).Count -eq 4) -and ((@($seenThree.Missing) -join '|') -ceq ((@($engineRels[3..6] | ForEach-Object { $_.Replace('/', '\') })) -join '|')) -and $seenThree.Any -and (-not $seenThree.Part))
  Write-TestFile $voiceRoot 'voice/voices/ru_RU-irina-medium.onnx.part' 'x'
  $seenPart = Get-L2VoiceState $voiceRoot $false
  Check 'a stopped download (*.part deep under voice\): Part, partial' ($seenPart.Part -and ($seenPart.Engines -eq 'partial'))
  $partRoot = Join-Path $Work 'voicepart'
  Write-TestFile $partRoot 'voice/whisper/ggml-small.bin.part' 'x'
  $seenOnlyPart = Get-L2VoiceState $partRoot $false
  Check 'only a .part, no engine file: Part, partial (not none), 7 missing' ($seenOnlyPart.Part -and ($seenOnlyPart.Engines -eq 'partial') -and (@($seenOnlyPart.Missing).Count -eq 7))
  Remove-Item -LiteralPath (Join-Path $voiceRoot 'voice\voices\ru_RU-irina-medium.onnx.part')
  foreach ($rel in $engineRels[3..6]) { Write-TestFile $voiceRoot $rel 'x' }
  Write-TestFile $voiceRoot 'docs/companion_guide.pdf' '%PDF'
  Write-TestFile $voiceRoot 'start_voice.bat' '@echo off'
  $seenOk = Get-L2VoiceState $voiceRoot $false
  Check 'all 7 engine files: ok, none missing, no .part; the guide and start_voice.bat seen' (($seenOk.Engines -eq 'ok') -and (@($seenOk.Missing).Count -eq 0) -and (-not $seenOk.Part) -and $seenOk.Any -and $seenOk.Guide -and $seenOk.StartVoice)
  # The lock of the helper (src\voice\VoiceDiag.java: FileChannel open for writing, shared): a real handle open - running; closed - not.
  New-Item -ItemType Directory -Force -Path (Join-Path $voiceRoot 'voice\tmp') | Out-Null
  $helperHold = New-Object IO.FileStream((Join-Path $voiceRoot 'voice\tmp\helper.lock'), [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::ReadWrite)
  try { $seenHelper = Get-L2VoiceState $voiceRoot $false } finally { $helperHold.Dispose() }
  $seenFree = Get-L2VoiceState $voiceRoot $false
  Check 'voice\tmp\helper.lock held open by the helper: HelperRunning; the handle closed (the file stays): not' ($seenHelper.HelperRunning -and (-not $seenFree.HelperRunning) -and (Test-Path -LiteralPath (Join-Path $voiceRoot 'voice\tmp\helper.lock')))
  # A process named piper (a stand-in console program that waits while its flag file is there, 60 s at most) - EngineBusy by the name only.
  $busyBefore = [bool](Get-Process -Name 'whisper-server', 'piper' -ErrorAction SilentlyContinue | Select-Object -First 1)
  $sleeperDir = Join-Path $Work 'sleeper'
  New-Item -ItemType Directory -Force -Path $sleeperDir | Out-Null
  $sleeperExe = Join-Path $sleeperDir 'piper.exe'
  $sleeperFlag = Join-Path $sleeperDir 'run.flag'
  [IO.File]::WriteAllText($sleeperFlag, 'run')
  Add-Type -TypeDefinition 'public static class L2VoiceSleeper { public static void Main(string[] args) { for (int i = 0; (i < 600) && System.IO.File.Exists(args[0]); i++) { System.Threading.Thread.Sleep(100); } } }' -OutputAssembly $sleeperExe -OutputType ConsoleApplication
  $sleeperInfo = New-Object Diagnostics.ProcessStartInfo($sleeperExe, "`"$sleeperFlag`"")
  $sleeperInfo.UseShellExecute = $false
  $sleeperInfo.CreateNoWindow = $true
  $sleeper = [Diagnostics.Process]::Start($sleeperInfo)
  try {
    $seenBusy = Get-L2VoiceState $voiceRoot $false
  } finally { Remove-Item -LiteralPath $sleeperFlag; [void]$sleeper.WaitForExit(10000); $sleeper.Dispose() }
  $seenIdle = Get-L2VoiceState $voiceRoot $false
  Check "a process named piper running: EngineBusy; ended: as before it ($busyBefore)" ($seenBusy.EngineBusy -and ($seenIdle.EngineBusy -eq $busyBefore))
  # MapPort of server\game\data\aibots\life.ini - the rules of the server (src\aibots\AiLife.java: lines trimmed, "#", no "=" or "="
  # first skipped, the key any case, the last line counts, (int) of a double, 0..65535, 8787 when no number).
  $lifeRel = 'server/game/data/aibots/life.ini'
  $portCases = [ordered]@{
    'MapPort = 9000' = @("ChatLaneJobs = true`r`nMapPort = 9000`r`nPanelWidth = 950`r`n", 9000)
    'mapport = 9000 (any case)' = @("mapport = 9000`r`n", 9000)
    'MAPPORT=9003 (any case, no spaces)' = @("MAPPORT=9003`r`n", 9003)
    'MapPort = 0 (off)' = @("MapPort = 0`r`n", 0)
    '  MapPort  =  9001   (spaces and tabs around, LF)' = @("  MapPort `t=  9001 `t `n", 9001)
    'MapPort = abc' = @("MapPort = abc`r`n", 8787)
    'MapPort = (empty)' = @("MapPort =`r`n", 8787)
    'the last line no number after a good one - 8787' = @("MapPort = 9000`r`nMapPort = abc`r`n", 8787)
    'MapPort = 70000 - 65535' = @("MapPort = 70000`r`n", 65535)
    'MapPort = 99999999999 - 65535' = @("MapPort = 99999999999`r`n", 65535)
    'MapPort = -1 - 0' = @("MapPort = -1`r`n", 0)
    'MapPort = 9000.7 - 9000 (cut, not rounded)' = @("MapPort = 9000.7`r`n", 9000)
    'MapPort = 9000,5 - 9000 (a comma is a point)' = @("MapPort = 9000,5`r`n", 9000)
    'MapPort = 9.0005e3 - 9000' = @("MapPort = 9.0005e3`r`n", 9000)
    'MapPort = NaN - 8787 (ours)' = @("MapPort = NaN`r`n", 8787)
    '# MapPort = 1 (a comment) after a good line' = @("MapPort = 9004`r`n# MapPort = 1`r`n", 9004)
    'MapPort 9000 (no "=") - not a MapPort line' = @("MapPort = 9005`r`nMapPort 9000`r`n", 9005)
    '=9000 ("=" first) - not a line' = @("MapPort = 9006`r`n=9000`r`n", 9006)
    'MapPortX = 9000 (another key)' = @("MapPortX = 9000`r`n", 8787)
    'no MapPort line, a comment' = @("# MapPort = 1`r`nPanelWidth = 950`r`n", 8787)
    'two lines - the last counts (as the server)' = @("MapPort = 9000`r`nMapPort = 9002`r`n", 9002)
    'a lone CR between lines (Java splits there too)' = @("MapPort = 9000`rMapPort = 9007`r`n", 9007)
  }
  $portBad = @()
  foreach ($caseName in $portCases.Keys) {
    Write-TestFile $voiceRoot $lifeRel $portCases[$caseName][0]
    $seenPort = Get-L2VoiceState $voiceRoot $false
    if (($seenPort.MapPort -ne $portCases[$caseName][1]) -or ($seenPort.PageUrl -cne "http://127.0.0.1:$($portCases[$caseName][1])/ai.html")) { $portBad += "$caseName -> $($seenPort.MapPort)" }
  }
  $noFileRoot = Join-Path $Work 'voice_nolife'
  New-Item -ItemType Directory -Force -Path $noFileRoot | Out-Null
  $noFilePort = (Get-L2VoiceState $noFileRoot $false).MapPort
  Check "MapPort of life.ini as the server reads it, $($portCases.Count) cases (any case, spaces, 0, no number, the last line, limits, cut, comma, comment, no '=', '=' first, CR) and no file - 8787$(if ($portBad) { ': ' + ($portBad -join '; ') })" (($portBad.Count -eq 0) -and ($noFilePort -eq 8787))
  $voiceStateBody = (Get-FunctionAst $VoiceUi 'Get-L2VoiceState').Body.Extent.Text
  $portLimit = '[math]::Max([double]0, [math]::Min([double]65535, [math]::Truncate($portReal)))'
  $portKey = "-ieq 'mapport'"
  Check 'spoil: the port limit and the case-blind key of Get-L2VoiceState are there' ($voiceStateBody.Contains($portLimit) -and $voiceStateBody.Contains($portKey))
  Set-Item function:Get-SpoiledVoiceState (New-SpoiledBlock $voiceStateBody $portLimit '[math]::Truncate($portReal)')
  Write-TestFile $voiceRoot $lifeRel "MapPort = 70000`r`n"
  $spoiledLimit = (Get-SpoiledVoiceState $voiceRoot $false).MapPort
  Set-Item function:Get-SpoiledVoiceState (New-SpoiledBlock $voiceStateBody $portKey "-ceq 'MapPort'")
  Write-TestFile $voiceRoot $lifeRel "mapport = 9000`r`n"
  $spoiledCase = (Get-SpoiledVoiceState $voiceRoot $false).MapPort
  Check "spoil caught: without the limit MapPort = 70000 is taken ($spoiledLimit); a key of this case only misses mapport = 9000 ($spoiledCase)" (($spoiledLimit -eq 70000) -and ($spoiledCase -eq 8787))
  # The page: probed only while the server runs - a real TcpListener on a free port of 127.0.0.1.
  $pageListener = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Loopback, 0)
  $pageListener.Start()
  try {
    $pagePort = $pageListener.LocalEndpoint.Port
    Write-TestFile $voiceRoot $lifeRel "MapPort = $pagePort`r`n"
    $pageNoServer = Get-L2VoiceState $voiceRoot $false
    $pageServer = Get-L2VoiceState $voiceRoot $true
    Set-Item function:Get-SpoiledVoiceState (New-SpoiledBlock $voiceStateBody 'if ([bool]$ServerRunning -and ($seen.MapPort -gt 0)) {' 'if ($seen.MapPort -gt 0) {')
    $pageSpoiled = Get-SpoiledVoiceState $voiceRoot $false
  } finally { $pageListener.Stop() }
  $pageGone = Get-L2VoiceState $voiceRoot $true
  Write-TestFile $voiceRoot $lifeRel "MapPort = 0`r`n"
  $pageOff = Get-L2VoiceState $voiceRoot $true
  Check "the page on port ${pagePort}: the server runs and the port answers - PageAnswers, its address; no server - not (not probed); the port closed - not; MapPort 0 - not" ((-not $pageNoServer.PageAnswers) -and $pageServer.PageAnswers -and ($pageServer.PageUrl -ceq "http://127.0.0.1:$pagePort/ai.html") -and (-not $pageGone.PageAnswers) -and (-not $pageOff.PageAnswers))
  Check 'spoil: the server guard of the page is there; spoil caught: without it the page answers with no server' ($voiceStateBody.Contains('if ([bool]$ServerRunning -and ($seen.MapPort -gt 0)) {') -and $pageSpoiled.PageAnswers)
  # The undo keeps voice.ini: Any looks past it; spoiled - voice.ini alone is something to remove.
  $iniRoot = Join-Path $Work 'voiceini'
  Write-TestFile $iniRoot 'voice/voice.ini' "Key = MButton`r`n"
  $anyFilter = "Where-Object { `$_.Name -ne 'voice.ini' }"
  Check 'spoil: the voice.ini filter of Get-L2VoiceState is there' $voiceStateBody.Contains($anyFilter)
  Set-Item function:Get-SpoiledVoiceState (New-SpoiledBlock $voiceStateBody $anyFilter 'Where-Object { $_ }')
  Check 'spoil caught: without the filter voice.ini alone is something to remove' ((Get-SpoiledVoiceState $iniRoot $false).Any -and (-not (Get-L2VoiceState $iniRoot $false).Any))
  $partOr = ' -or $seen.Part)'
  Check 'spoil: the .part case of Engines is there' $voiceStateBody.Contains($partOr)
  Set-Item function:Get-SpoiledVoiceState (New-SpoiledBlock $voiceStateBody $partOr ')')
  Check 'spoil caught: without it only a .part is none' ((Get-SpoiledVoiceState $partRoot $false).Engines -eq 'none')
  $threw = $false
  try { $seenNull = Get-L2VoiceState $null $true; $seenMissing = Get-L2VoiceState (Join-Path $Work 'no_such_project') $true } catch { $threw = $true }
  Check 'Get-L2VoiceState never throws: no root, a root that is not there - none, 8787, the page not answering' ((-not $threw) -and ($seenNull.Engines -eq 'none') -and ($seenMissing.Engines -eq 'none') -and ($seenMissing.MapPort -eq 8787) -and (-not $seenMissing.PageAnswers))

  # Get-L2VoiceStep on made-up states (T answers with the key and its arguments): every combination of Engines x Part x HelperRunning x
  # EngineBusy x Jdk x PageAnswers x MapPort 0 x Guide x Any (the page answering with MapPort 0 cannot be) - the rules of the quiz.
  function New-VoiceTestState {
    param([hashtable]$extra)
    $made = @{ Missing = @(); Engines = 'ok'; Part = $false; Any = $true; HelperRunning = $false; EngineBusy = $false; Guide = $true; StartVoice = $true; MapPort = 8787; PageUrl = 'http://127.0.0.1:8787/ai.html'; PageAnswers = $false }
    foreach ($key in $extra.Keys) { $made[$key] = $extra[$key] }
    return $made
  }
  function Get-VoiceProblems {
    param($stepFn)
    $found = @(); $cases = 0
    $installBat = Join-Path $Setup '25_voice.bat'
    foreach ($engines in 'ok', 'partial', 'none') {
      for ($mask = 0; $mask -lt 256; $mask++) {
        $bit = foreach ($bitAt in 0..7) { [bool]($mask -band (1 -shl $bitAt)) }
        $part = $bit[0]; $helper = $bit[1]; $busy = $bit[2]; $jdk = $bit[3]; $page = $bit[4]; $portOff = $bit[5]; $guide = $bit[6]; $any = $bit[7]
        if ($page -and $portOff) { continue }
        $cases++
        $port = if ($portOff) { 0 } else { 9000 }
        $url = "http://127.0.0.1:$port/ai.html"
        $missingSet = switch ($engines) { 'ok' { @() } 'partial' { @('a', 'b', 'c') } default { @('a', 'b', 'c', 'd', 'e', 'f', 'g') } }
        $voice = New-VoiceTestState @{ Engines = $engines; Missing = $missingSet; Part = $part; HelperRunning = $helper; EngineBusy = $busy; PageAnswers = $page; MapPort = $port; PageUrl = $url; Guide = $guide; Any = $any }
        $step = & $stepFn @{ Jdk = $jdk; Voice = $voice }
        $wantStatus = if ($engines -eq 'ok') { 'done' } else { 'ready' }
        $wantLines = @('voice_intro')
        $wantLines += $(if ($engines -eq 'ok') { 'voice_engines_ok' } elseif ($part) { 'voice_engines_part' } elseif ($engines -eq 'partial') { 'voice_engines_partial|3' } else { 'voice_engines_none' })
        if (-not $jdk) { $wantLines += 'voice_need_jdk' }
        $wantLines += $(if ($helper) { 'voice_helper_on' } else { 'voice_helper_off' })
        $wantLines += 'voice_admin'
        if ($busy -and (-not $helper)) { $wantLines += 'voice_engines_busy' }
        $wantLines += $(if ($page) { "voice_page_on|$url" } elseif ($portOff) { 'voice_page_off' } else { "voice_page_wait|$url" })
        if (-not $guide) { $wantLines += 'voice_no_guide' }
        $wantActs = @()
        if ($engines -ne 'ok') {
          if ($part) { $wantActs += "a_voice_resume|run|$installBat|" } else { $wantActs += "a_voice_install|confirm|$installBat|q_voice_install" }
        }
        elseif ($jdk -and (-not $helper)) { $wantActs += "a_voice_start|run|$(Join-Path $Root 'start_voice.bat')|" }
        if ($page) { $wantActs += "a_voice_page|open|$url|" }
        if ($guide) { $wantActs += "a_voice_guide|open|$(Join-Path $Root 'docs\companion_guide.pdf')|" }
        if ($any -and (-not $helper) -and (-not $busy)) { $wantActs += "a_voice_undo|confirm|$(Join-Path $Setup '25_voice_undo.bat')|q_voice_undo" }
        $gotActs = @($step.Actions | ForEach-Object { "$($_.Label)|$($_.Kind)|$($_.File)|$($_.Question)" })
        $label = "$engines part=$part helper=$helper busy=$busy jdk=$jdk page=$page port0=$portOff guide=$guide any=$any"
        if (($step.Id -ne 'voice') -or ($step.Title -ne 's_voice') -or ($step.Status -ne $wantStatus)) { $found += "$label : id / title / status $($step.Id) / $($step.Status)" }
        if ((@($step.Lines) -join '~') -cne ($wantLines -join '~')) { $found += "$label : lines $(@($step.Lines) -join ', ')" }
        if (($gotActs -join '~') -cne ($wantActs -join '~')) { $found += "$label : buttons $($gotActs -join ', ')" }
        if ($step.Log -notin '25_voice.log', '25_voice_undo.log') { $found += "$label : log $($step.Log)" }
      }
    }
    return @{ Problems = $found; Cases = $cases }
  }
  $voiceRun = Get-VoiceProblems 'Get-L2VoiceStep'
  Check "step 9 on $($voiceRun.Cases) made-up states: status (done only with the engines), lines, buttons and their kinds by the rules of the quiz$(if ($voiceRun.Problems) { ': ' + (@($voiceRun.Problems | Select-Object -First 3) -join '; ') })" (($voiceRun.Cases -eq 576) -and ($voiceRun.Problems.Count -eq 0))
  $freshPc = Get-L2VoiceStep @{ Jdk = $true; Voice = (New-VoiceTestState @{ Engines = 'none'; Missing = @(1..7); Any = $false; Guide = $true }) }
  $installAct = @($freshPc.Actions)[0]
  Check 'a fresh PC: ready, the first button installs with the question q_voice_install (confirm), the guide opens, no undo' (($freshPc.Status -eq 'ready') -and ($installAct.Label -eq 'a_voice_install') -and ($installAct.Kind -eq 'confirm') -and ($installAct.Question -eq 'q_voice_install') -and ("$($installAct.File)" -like '*\setup\25_voice.bat') -and ((@($freshPc.Actions | ForEach-Object { $_.Label }) -join ',') -eq 'a_voice_install,a_voice_guide'))
  $runningPc = Get-L2VoiceStep @{ Jdk = $true; Voice = (New-VoiceTestState @{ HelperRunning = $true; PageAnswers = $true }) }
  Check 'the helper running with the page up: done, no start and no undo, the page and the guide open' (($runningPc.Status -eq 'done') -and ((@($runningPc.Actions | ForEach-Object { "$($_.Label)/$($_.Kind)" }) -join ',') -eq 'a_voice_page/open,a_voice_guide/open'))
  $voiceStepBody = (Get-FunctionAst $VoiceUi 'Get-L2VoiceStep').Body.Extent.Text
  $voiceSpoils = [ordered]@{
    'the undo while the helper runs' = @('if ($voice.Any -and (-not $voice.HelperRunning) -and (-not $voice.EngineBusy)) {', 'if ($voice.Any -and (-not $voice.EngineBusy)) {')
    'the install without its question' = @("(New-L2Action (T 'a_voice_install') `$installBat '' 'confirm' (T 'q_voice_install'))", "(New-L2Action (T 'a_voice_install') `$installBat '' 'run')")
    'the start without JDK' = @('elseif ($st.Jdk -and $voice.StartVoice', 'elseif ($voice.StartVoice')
    'the page button without an answer' = @("if (`$voice.PageAnswers) { `$acts += (New-L2Action (T 'a_voice_page')", "if (`$voice.MapPort -gt 0) { `$acts += (New-L2Action (T 'a_voice_page')")
    'the page opened as a step (run)' = @("`$voice.PageUrl '' 'open')", "`$voice.PageUrl '' 'run')")
  }
  foreach ($spoilName in $voiceSpoils.Keys) {
    $spoil = $voiceSpoils[$spoilName]
    $present = $voiceStepBody.Contains($spoil[0])
    Set-Item function:Get-SpoiledVoiceStep (New-SpoiledBlock $voiceStepBody $spoil[0] $spoil[1])
    $spoiledRun = Get-VoiceProblems 'Get-SpoiledVoiceStep'
    Check "spoil caught ($spoilName): the line is there, $($spoiledRun.Problems.Count) of $($spoiledRun.Cases) states differ" ($present -and ($spoiledRun.Problems.Count -gt 0))
  }
  # The log of step 9: the newer of 25_voice.log and 25_voice_undo.log of setup\logs.
  $voiceLogs = @{}
  $logBase = [DateTime]::UtcNow.AddMinutes(-10)
  foreach ($logCase in 'none', 'undo only', 'undo newer', 'install newer') {
    foreach ($logName in '25_voice.log', '25_voice_undo.log') { Remove-Item -LiteralPath (Join-Path $Logs $logName) -ErrorAction SilentlyContinue }
    if ($logCase -ne 'none') { [IO.File]::WriteAllText((Join-Path $Logs '25_voice_undo.log'), "SETUP 25 UNDO FINISHED`r`n", $Utf8); [IO.File]::SetLastWriteTimeUtc((Join-Path $Logs '25_voice_undo.log'), $logBase.AddMinutes(2)) }
    if ($logCase -in 'undo newer', 'install newer') { [IO.File]::WriteAllText((Join-Path $Logs '25_voice.log'), "SETUP 25 FINISHED`r`n", $Utf8); [IO.File]::SetLastWriteTimeUtc((Join-Path $Logs '25_voice.log'), $(if ($logCase -eq 'install newer') { $logBase.AddMinutes(4) } else { $logBase })) }
    $voiceLogs[$logCase] = (Get-L2VoiceStep @{ Jdk = $true; Voice = (New-VoiceTestState @{}) }).Log
  }
  Check "the log of step 9: no log - 25_voice.log; the undo only or newer - 25_voice_undo.log; the install newer - 25_voice.log ($(@('none', 'undo only', 'undo newer', 'install newer' | ForEach-Object { $voiceLogs[$_] }) -join ', '))" (($voiceLogs['none'] -eq '25_voice.log') -and ($voiceLogs['undo only'] -eq '25_voice_undo.log') -and ($voiceLogs['undo newer'] -eq '25_voice_undo.log') -and ($voiceLogs['install newer'] -eq '25_voice.log'))

  # Step 6 in Get-L2Steps (14.12, owner's quiz; 10.12 - the last): right after the language model, before the client; a stale window -
  # no button, wizard_stale first, as every step.
  $voicePc = Get-TestState @{ State = 'same'; Changed = @(); Why = '' }
  $voicePc.Git = $true
  $voicePc.Jdk = $true
  $voicePc.Upd = @{ Zip = $false; Broken = ''; Sha = $v2; Branch = 'main'; Heads = $heads; Latest = $true; Newer = $false; Count = 0; NoUpdater = @() }
  $voicePc.Voice = New-VoiceTestState @{ PageAnswers = $true }
  $voiceSteps = @(Get-L2Steps $voicePc)
  $voiceIds = @($voiceSteps | ForEach-Object { $_.Id })
  Check "Get-L2Steps: 9 steps, voice 6th right under the language model - build, db, geo, bots, llm, voice, client, play, update ($($voiceIds -join ', ')); with its buttons" (($voiceSteps.Count -eq 9) -and (($voiceIds -join ',') -ceq 'build,db,geo,bots,llm,voice,client,play,update') -and ($voiceSteps[5].Actions.Count -eq 4))
  # 14.12: the number in a step's title is its place in the list (ru and en) - moving a step renumbers the titles too.
  $orderTexts = ConvertFrom-Json ([IO.File]::ReadAllText($TextFile, [Text.Encoding]::UTF8))
  $titleOrder = {
    param($TextSet, [string[]]$Keys)
    $bad = @()
    for ($at = 0; $at -lt $Keys.Count; $at++) {
      foreach ($lang in 'ru', 'en') {
        $title = [string]$TextSet.$lang.($Keys[$at])
        if (-not $title.StartsWith("$($at + 1). ")) { $bad += "$lang $($Keys[$at]) '$title'" }
      }
    }
    return $bad
  }
  $titleKeys = @($voiceSteps | ForEach-Object { [string]$_.Title })
  $badTitles = @(& $titleOrder $orderTexts $titleKeys)
  Check "the titles of the steps are numbered 1-9 in the order of the list, ru and en ($($titleKeys -join ', '))$(if ($badTitles.Count) { ': ' + ($badTitles -join '; ') })" (($titleKeys.Count -eq 9) -and ($badTitles.Count -eq 0))
  $oldVoiceTexts = ConvertFrom-Json ([IO.File]::ReadAllText($TextFile, [Text.Encoding]::UTF8).Replace('"s_voice": "6. ', '"s_voice": "9. '))
  Check 'spoil caught: s_voice numbered 9 again (its place before 14.12)' (@(& $titleOrder $oldVoiceTexts $titleKeys).Count -eq 2)
  $voicePc.WizardStale = $true
  $staleVoice = @(Get-L2Steps $voicePc)[5]
  Check 'a stale window: step 6 (voice) without buttons, wizard_stale first, its lines after it' (($staleVoice.Id -eq 'voice') -and ($staleVoice.Actions.Count -eq 0) -and (@($staleVoice.Lines)[0] -eq $staleWant) -and (((@($staleVoice.Lines) | Select-Object -Skip 1) -join '~') -ceq (@($voiceSteps[5].Lines) -join '~')))
  $voiceAdd = '$steps += (Get-L2VoiceStep $st)'
  $stepsReturn = 'return $steps'
  Check 'spoil: the line that adds the voice step and the return of Get-L2Steps are there' ($stepsBodyText.Contains($voiceAdd) -and $stepsBodyText.Contains($stepsReturn))
  Set-Item function:Get-SpoiledSteps (New-SpoiledBlock $stepsBodyText.Replace($voiceAdd, '') $stepsReturn "$voiceAdd; $stepsReturn")
  Check 'spoil caught: the voice step added after the stale view (the last then) keeps its buttons' (@(Get-SpoiledSteps $voicePc)[8].Actions.Count -gt 0)
  Check 'Get-L2State asks Get-L2VoiceState after ServerRunning (the page is probed only while the server runs)' ($stepsSource -match "(?m)^  \`$st\.ServerRunning = [^\r\n]+\r?\n  \`$st\.Voice = Get-L2VoiceState \`$Root \`$st\.ServerRunning\r?$")

  # Kind open never waits: not while step 23 / 09 holds its lock, not while a step of setup\ runs from the window.
  $openLogs = Join-Path $Work 'openlogs'
  New-Item -ItemType Directory -Force -Path $openLogs | Out-Null
  $pageAct = @{ Label = 'a_voice_page'; File = 'http://127.0.0.1:8787/ai.html'; Kind = 'open' }
  $guideAct = @{ Label = 'a_voice_guide'; File = (Join-Path $Root 'docs\companion_guide.pdf'); Kind = 'open' }
  $voiceRunAct = @{ Label = 'a_voice_install'; File = (Join-Path $Setup '25_voice.bat'); Kind = 'confirm' }
  $hold23 = Enter-L2StepLock (Join-Path $openLogs '23_update.lock') 'x'
  $hold09 = Enter-L2StepLock (Join-Path $openLogs '09_build_bots.lock') ''
  try {
    $openHeld = @(Get-L2HeldLocks $openLogs)
    $openWaits = @((Test-L2ClickBlocked $pageAct $null $false $Setup $openHeld), (Test-L2ClickBlocked $guideAct $null $false $Setup $openHeld), (Test-L2ClickBlocked $pageAct $voiceRunAct $true $Setup $openHeld))
    $runWaits = Test-L2ClickBlocked $voiceRunAct $null $false $Setup $openHeld
    $clickBody = (Get-FunctionAst $Wizard 'Test-L2ClickBlocked').Body.Extent.Text
    $openLine = "if (`$ClickAct.Kind -in 'folder', 'open') { return `$false }"
    Set-Item function:Test-SpoiledClick (New-SpoiledBlock $clickBody $openLine "if (`$ClickAct.Kind -eq 'folder') { return `$false }")
    $spoiledWaits = Test-SpoiledClick $pageAct $null $false $Setup $openHeld
  } finally { $hold23.Dispose(); $hold09.Dispose() }
  $freeWaits = Test-L2ClickBlocked $pageAct $voiceRunAct $true $Setup @()
  Check "kind open does not wait: the locks of 23 and 09 held ($($openHeld -join ', ')), a step of setup\ running; the install button waits under the locks" ((@($openWaits | Where-Object { $_ }).Count -eq 0) -and (-not $freeWaits) -and $runWaits -and ($openHeld.Count -eq 2))
  Check 'spoil: the open line of Test-L2ClickBlocked is there; spoil caught: without it the page waits for step 23' ($clickBody.Contains($openLine) -and $spoiledWaits)
  # Start-L2Action: kind open goes to Start-L2OpenAction first - no question, no Test-Path of a step file, no Start-Process of its own.
  $startTree = [System.Management.Automation.Language.Parser]::ParseInput($wizardSource, [ref]$null, [ref]$null)
  $startFnAst = @($startTree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'Start-L2Action') }, $true))[0]
  $firstStatement = @($startFnAst.Body.EndBlock.Statements)[0]
  $openFirst = "if (`$act.Kind -eq 'open') { if (-not (Start-L2OpenAction `$act)) { `$lblStatus.Text = (T 'open_failed' `$act.Label) }; return `$null }"
  Check 'Start-L2Action: its first statement sends kind open to Start-L2OpenAction, writes open_failed when it started nothing and returns $null (no process to wait for)' ($firstStatement.Extent.Text -ceq $openFirst)
  # The same statement run: a stand-in Start-L2OpenAction ($true / $false), T and the status line; no window, no step file.
  Set-Item function:Start-TestAction $startFnAst.Body.GetScriptBlock()
  $openStatus = foreach ($openWorks in $true, $false) {
    & {
      function Start-L2OpenAction { param($act) return $openWorks }
      function T { param($key) return "$key|$($args -join '|')" }
      $lblStatus = [pscustomobject]@{ Text = 'before' }
      $openBack = Start-TestAction @{ Kind = 'open'; Label = 'Companion guide'; File = 'x.pdf' }
      "$($null -eq $openBack):$($lblStatus.Text)"
    }
  }
  Check "Start-L2Action, kind open: started - the status line as it was; not started - open_failed with the label; `$null both times ($($openStatus -join ', '))" ((@($openStatus)[0] -ceq 'True:before') -and (@($openStatus)[1] -ceq 'True:open_failed|Companion guide'))
  Set-Item function:Start-SpoiledAction (New-SpoiledBlock $startFnAst.Body.Extent.Text $openFirst "if (`$act.Kind -eq 'open') { [void](Start-L2OpenAction `$act); return `$null }")
  $spoiledStatus = & {
    function Start-L2OpenAction { param($act) return $false }
    function T { param($key) return "$key|$($args -join '|')" }
    $lblStatus = [pscustomobject]@{ Text = 'before' }
    [void](Start-SpoiledAction @{ Kind = 'open'; Label = 'Companion guide'; File = 'x.pdf' })
    $lblStatus.Text
  }
  Check "spoil caught: the old open line leaves the status line silent ($spoiledStatus)" ($spoiledStatus -ceq 'before')
  $failTexts = ConvertFrom-Json ([IO.File]::ReadAllText($TextFile, [Text.Encoding]::UTF8))
  Check 'open_failed: in ru and en, each with {0} (the label of the button) and no other place' ((@('ru', 'en') | Where-Object { $phrase = "$($failTexts.$_.open_failed)"; $phrase.Contains('{0}') -and (-not $phrase.Contains('{1}')) }).Count -eq 2)

  # Start-L2OpenAction with a stand-in Start-Process (no browser, no PDF program): only a local address or a file that is there.
  $script:OpenStarted = @()
  $script:OpenFail = $false
  function Start-Process { param([string]$FilePath, $ErrorAction) if ($script:OpenFail) { throw 'no program for it' }; $script:OpenStarted += $FilePath }
  $openFile = Join-Path $Work 'open\guide.pdf'
  foreach ($openRel in 'guide.pdf', 'GUIDE2.PDF', 'page.Html', 'run.bat', 'tool.exe', 'step.ps1', 'step.cmd', 'noext', 'guide.pdf.bat', 'notes.txt') { Write-TestFile $Work "open/$openRel" '%PDF' }
  New-Item -ItemType Directory -Force -Path (Join-Path $Work 'open\folder.pdf') | Out-Null
  $openCases = [ordered]@{
    'http://127.0.0.1:8787/ai.html' = $true
    'http://127.0.0.1:9000/' = $true
    $openFile = $true
    (Join-Path $Work 'open\GUIDE2.PDF') = $true
    (Join-Path $Work 'open\page.Html') = $true
    (Join-Path $Work 'open\run.bat') = $false
    (Join-Path $Work 'open\tool.exe') = $false
    (Join-Path $Work 'open\step.ps1') = $false
    (Join-Path $Work 'open\step.cmd') = $false
    (Join-Path $Work 'open\noext') = $false
    (Join-Path $Work 'open\guide.pdf.bat') = $false
    (Join-Path $Work 'open\notes.txt') = $false
    'http://example.com/ai.html' = $false
    'https://127.0.0.1:8787/ai.html' = $false
    'http://127.0.0.1:8787/ai.html?key=1' = $false
    'http://127.0.0.1.example.com:8787/ai.html' = $false
    "http://127.0.0.1:8787/ai.html`n" = $false
    (Join-Path $Work 'open\no_such.pdf') = $false
    (Join-Path $Work 'open') = $false
    (Join-Path $Work 'open\folder.pdf') = $false
    '' = $false
  }
  $openBad = @()
  foreach ($openTarget in $openCases.Keys) {
    $script:OpenStarted = @()
    $openAnswer = Start-L2OpenAction @{ File = $openTarget; Kind = 'open' }
    $wantStart = $openCases[$openTarget]
    if (($openAnswer -ne $wantStart) -or ($script:OpenStarted.Count -ne $(if ($wantStart) { 1 } else { 0 })) -or ($wantStart -and ($script:OpenStarted[0] -cne $openTarget))) { $openBad += "'$($openTarget.Trim())' -> $openAnswer" }
  }
  $script:OpenFail = $true
  $failedOpen = Start-L2OpenAction @{ File = 'http://127.0.0.1:8787/ai.html'; Kind = 'open' }
  $script:OpenFail = $false
  Check "Start-L2OpenAction: a local address and a .pdf / .html file that is there (any case) start, $(@($openCases.Values | Where-Object { -not $_ }).Count) others (another host, https, a query, a newline, .bat, .exe, .ps1, .cmd, no extension, .pdf.bat, .txt, no file, a folder, a folder named .pdf, nothing) do not; Windows failing - `$false$(if ($openBad) { ': ' + ($openBad -join '; ') })" (($openBad.Count -eq 0) -and ($failedOpen -eq $false))
  $openBody = (Get-FunctionAst $VoiceUi 'Start-L2OpenAction').Body.Extent.Text
  $openPattern = "'^http://127\.0\.0\.1:\d{1,5}/[A-Za-z0-9._/-]*\z'"
  $leafTest = 'Test-Path -LiteralPath $target -PathType Leaf'
  $extTest = "([IO.Path]::GetExtension(`$target) -in '.pdf', '.html') -and "
  Check 'spoil: the address pattern, the extension test and the file test of Start-L2OpenAction are there' ($openBody.Contains($openPattern) -and $openBody.Contains($leafTest) -and $openBody.Contains($extTest))
  Set-Item function:Start-SpoiledOpen (New-SpoiledBlock $openBody $openPattern "'^https?://'")
  $script:OpenStarted = @()
  $spoiledHost = Start-SpoiledOpen @{ File = 'http://example.com/ai.html'; Kind = 'open' }
  Set-Item function:Start-SpoiledOpen (New-SpoiledBlock $openBody $leafTest 'Test-Path -LiteralPath $target')
  $spoiledFolder = Start-SpoiledOpen @{ File = (Join-Path $Work 'open\folder.pdf'); Kind = 'open' }
  Set-Item function:Start-SpoiledOpen (New-SpoiledBlock $openBody $extTest '')
  $spoiledBat = Start-SpoiledOpen @{ File = (Join-Path $Work 'open\run.bat'); Kind = 'open' }
  Remove-Item -LiteralPath function:Start-Process
  Check 'spoil caught: any http(s) address opens another host; a folder named .pdf passes the test without -PathType Leaf; a .bat starts without the extension test' ($spoiledHost -and $spoiledFolder -and $spoiledBat)

  # The texts of step 9: every key asked for in ru and en (the general check below), {0} where an address / a count goes, the
  # questions name the size, the undo file (it is there) and voice.ini.
  $voiceTexts = ConvertFrom-Json ([IO.File]::ReadAllText($TextFile, [Text.Encoding]::UTF8))
  $voiceKeys = @('s_voice', 'voice_intro', 'voice_engines_ok', 'voice_engines_none', 'voice_engines_part', 'voice_engines_partial', 'voice_need_jdk', 'voice_helper_on', 'voice_helper_off', 'voice_admin',
    'voice_engines_busy', 'voice_page_on', 'voice_page_wait', 'voice_page_off', 'voice_no_guide', 'a_voice_install', 'a_voice_resume', 'a_voice_start', 'a_voice_page', 'a_voice_guide', 'a_voice_undo', 'q_voice_install', 'q_voice_undo')
  $voiceAsked = @($voiceKeys | Where-Object { [IO.File]::ReadAllText($VoiceUi).Contains("'$($_.Substring($(if ($_ -eq 's_voice') { 2 } else { 0 })))'") })
  $voiceArgs = @(@('ru', 'en') | Where-Object { $set = $voiceTexts.$_; ("$($set.voice_engines_partial)" -match '\{0\}') -and ("$($set.voice_page_on)" -match '\{0\}') -and ("$($set.voice_page_wait)" -match '\{0\}') -and ("$($set.q_voice_install)" -match '640') -and ("$($set.q_voice_install)".Contains('setup\25_voice_undo.bat')) -and ("$($set.q_voice_undo)".Contains('voice\voice.ini')) -and (-not ("$($set.a_voice_install)$($set.a_voice_page)$($set.a_voice_guide)$($set.a_voice_undo)$($set.voice_engines_none)" -match '[{}]')) })
  Check "the texts of step 9: the $($voiceKeys.Count) keys asked for by 00_wizard_voice.ps1 ($($voiceAsked.Count)), {0} where the address / the count go, the questions name 640 MB, setup\25_voice_undo.bat (there) and voice\voice.ini - ru and en" (($voiceAsked.Count -eq $voiceKeys.Count) -and ($voiceArgs.Count -eq 2) -and (Test-Path -LiteralPath (Join-Path $Setup '25_voice_undo.bat')) -and (Test-Path -LiteralPath (Join-Path $Setup '25_voice.bat')))

  "== names of variables: no two spellings of one name across the files dot-sourced together (section 9)"
  foreach ($group in @(@('00_wizard.ps1', '00_wizard_steps.ps1', '00_wizard_world.ps1', '00_wizard_voice.ps1', '00_wizard_db.ps1', '23_world.ps1', '19_find_mariadb.ps1', '09_build_record.ps1', '22_client_fire_pe.ps1', '26_client_ru_state.ps1', '27_python_find.ps1', '28_git_find.ps1', '32_local_db_lib.ps1'), @('23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1', '28_git_find.ps1'))) {
    $clashes = @(Get-NameClashes @($group | ForEach-Object { Join-Path $Setup $_ }))
    Check "$($group -join ' + '): no script-scope name with another case anywhere, no two spellings inside one function$(if ($clashes) { ': ' + ($clashes -join '; ') })" ($clashes.Count -eq 0)
  }

  "== the texts"
  $texts = ConvertFrom-Json ([IO.File]::ReadAllText($TextFile, [Text.Encoding]::UTF8))
  $ruKeys = @($texts.ru.PSObject.Properties | ForEach-Object { $_.Name } | Sort-Object)
  $enKeys = @($texts.en.PSObject.Properties | ForEach-Object { $_.Name } | Sort-Object)
  Check "ru and en have the same keys ($($ruKeys.Count))" (($ruKeys -join '|') -ceq ($enKeys -join '|'))
  $asked = New-Object 'System.Collections.Generic.HashSet[string]'
  foreach ($m in [regex]::Matches($wizardText, "\bT\s+['""]([A-Za-z0-9_]+)['""]")) { [void]$asked.Add($m.Groups[1].Value) }
  foreach ($m in [regex]::Matches($wizardText, "New-L2Step '([a-z]+)'")) { [void]$asked.Add("s_$($m.Groups[1].Value)") }
  foreach ($m in [regex]::Matches($wizardText, "= '(h_[a-z0-9_]+)'")) { [void]$asked.Add($m.Groups[1].Value) }
  foreach ($code in 'main', 'stage', 'dev') { [void]$asked.Add("br_$code") }
  foreach ($code in 'done', 'ready', 'blocked', 'fix', 'info') { [void]$asked.Add("st_$code") }
  $missing = @($asked | Where-Object { ($ruKeys -cnotcontains $_) -or ($enKeys -cnotcontains $_) })
  Check "every key the wizard asks for ($($asked.Count)) is in ru and en$(if ($missing) { ': missing ' + ($missing -join ', ') })" ($missing.Count -eq 0)
  Check '03.12: the keys of the build record are asked for (bots_norecord, bots_badrecord, bots_changed, play_stale), bots_stale is gone from ru and en' ((-not (@('bots_norecord', 'bots_badrecord', 'bots_changed', 'play_stale') | Where-Object { -not $asked.Contains($_) })) -and ($ruKeys -cnotcontains 'bots_stale') -and ($enKeys -cnotcontains 'bots_stale') -and (-not $asked.Contains('bots_stale')))
  Check '03.12: bots_badrecord takes the reason ({0}), bots_changed the count and the files ({0}, {1}) in both languages' ((@('ru', 'en') | Where-Object { ("$($texts.$_.bots_badrecord)" -match '\{0\}') -and ("$($texts.$_.bots_changed)" -match '\{0\}') -and ("$($texts.$_.bots_changed)" -match '\{1\}') }).Count -eq 2)
  Check 'the new keys are asked for: wizard_stale, wizard_stale_status, wait_lock_23 / 09, upd_broken, upd_pending, h_upd_held_undo, h_upd_putback' (-not (@('wizard_stale', 'wizard_stale_status', 'wait_lock_23', 'wait_lock_09', 'upd_broken', 'upd_pending', 'q_upd_pending', 'a_upd_pending', 'upd_broken_pending', 'h_upd_cannot_move', 'h_upd_git_broken', 'h_upd_zip_nogit', 'h_upd_worktree', 'h_upd_link', 'h_upd_held_undo', 'h_upd_putback', 'h_upd_rollback_only', 'upd_running', 'upd_broken_pending_files', 'h_upd_tx_broken', 'upd_pending_git', 'h_upd_git_set') | Where-Object { -not $asked.Contains($_) }))
  # 04.12 (owner's quiz): wizard_stale names setup\{0} in both languages; wizard_updated and wizard_moved are gone - no file of setup\ asks for them.
  function Test-StaleText { param($set) return ((@('ru', 'en') | Where-Object { "$($set.$_.wizard_stale)" -match 'setup\\\{0\}' }).Count -eq 2) }
  Check 'wizard_stale names setup\{0} in both languages' (Test-StaleText $texts)
  # 10.12 (owner's quiz): the keys of the l2db.ru help in step 4 are asked for; the count / the version as {0}; the question names
  # Python 3.15.3, python.org, PATH and the undo setup\27_python_undo.bat (the file is there) in both languages.
  $helpKeys = @('bots_l2db', 'bots_py_yes', 'bots_py_old', 'bots_py_no', 'a_l2db', 'q_l2db_python')
  $helpMissing = @($helpKeys | Where-Object { -not $asked.Contains($_) })
  $helpArgs = @(@('ru', 'en') | Where-Object { ("$($texts.$_.bots_l2db)" -match '\{0\}') -and ("$($texts.$_.bots_l2db)" -match '343') -and ("$($texts.$_.bots_py_yes)" -match '\{0\}') -and ("$($texts.$_.bots_py_old)" -match '\{0\}') -and ("$($texts.$_.bots_py_old)" -match '3\.10') -and (-not ("$($texts.$_.bots_py_no)$($texts.$_.q_l2db_python)$($texts.$_.a_l2db)" -match '[{}]')) })
  $helpQuestion = @(@('ru', 'en') | Where-Object { $q = "$($texts.$_.q_l2db_python)"; $q.Contains('3.15.3') -and $q.Contains('python.org') -and $q.Contains('PATH') -and $q.Contains('setup\27_python_undo.bat') })
  Check "the l2db.ru help: the keys asked for, {0} where a number goes, the question in ru and en names 3.15.3 / python.org / PATH / the undo$(if ($helpMissing) { ': not asked ' + ($helpMissing -join ', ') })" (($helpMissing.Count -eq 0) -and ($helpArgs.Count -eq 2) -and ($helpQuestion.Count -eq 2) -and (Test-Path -LiteralPath (Join-Path $Setup '27_python_undo.bat')))
  # 14.12 (owner's quiz): step 28 downloads MinGit into tools\git silently - no question any more (q_git is gone from ru and en and is
  # asked for nowhere); build_git names step 28, MinGit and tools\git; h_nogit names setup\28_git.bat and its log; git_project names
  # tools\git; q_upd_nogit takes the branch ({0}) and names tools\git and git-scm.com; a_git fits bigbutton3 of the strip (15 letters at
  # most) - in both languages.
  $gitKeys = @('a_git', 'build_git', 'h_nogit', 'git_project', 'q_upd_nogit')
  $gitMissing = @($gitKeys | Where-Object { -not $asked.Contains($_) })
  function Test-GitTexts {
    param($set)
    return @(@('ru', 'en') | Where-Object {
      $hint = "$($set.$_.h_nogit)"; $line = "$($set.$_.build_git)"; $label = "$($set.$_.a_git)"; $project = "$($set.$_.git_project)"; $back = "$($set.$_.q_upd_nogit)"
      $hint.Contains('setup\28_git.bat') -and $hint.Contains('setup\logs\28_git.log') -and $line.Contains('28') -and $line.Contains('MinGit') -and $line.Contains('tools\git') -and $project.Contains('tools\git') -and $back.Contains('{0}') -and $back.Contains('tools\git') -and $back.Contains('git-scm.com') -and $label -and ($label.Length -le 15) -and ($null -eq $set.$_.q_git) -and (-not ("$hint$line$label$project" -match '[{}]|git-scm|2\.56|75'))
    }).Count
  }
  Check "step 28 in the texts: the keys asked for, no q_git, build_git names step 28 / MinGit / tools\git, h_nogit names setup\28_git.bat and its log, git_project and q_upd_nogit ({0}) name tools\git, a_git <= 15 letters - ru and en$(if ($gitMissing) { ': not asked ' + ($gitMissing -join ', ') })" (($gitMissing.Count -eq 0) -and ((Test-GitTexts $texts) -eq 2) -and (-not $asked.Contains('q_git')) -and (Test-Path -LiteralPath (Join-Path $Setup '28_git.bat')))
  $rawTexts = [IO.File]::ReadAllText($TextFile, [Text.Encoding]::UTF8)
  $enProject = '"git_project": "Git: in the project folder (tools\\git).",'
  Check 'spoil caught: the question q_git back in en' (((Test-GitTexts (ConvertFrom-Json $rawTexts.Replace($enProject, $enProject + ' "q_git": "Go on?",'))) -lt 2) -and $rawTexts.Contains($enProject))
  Check 'spoil caught: build_git of en without tools\git' ((Test-GitTexts (ConvertFrom-Json $rawTexts.Replace('MinGit (about 50 MB) into the project folder tools\\git', 'MinGit (about 50 MB)'))) -lt 2)
  # 12.12 (owner's quiz, ADR-0065): the keys of step 29 are asked for; a_mariadb is "Install MariaDB" / "Ustanovit MariaDB"; q_mariadb
  # names 12.3.4, about 91 MB, mariadb.org, SHA-256, the port 3306, the undo setup\29_mariadb_undo.bat (the file is there) and that the
  # data folder stays; db_none, db_only_old and db_old name the button instead of the site - in both languages.
  $mariaMissing = @('a_mariadb', 'q_mariadb', 'db_none', 'db_only_old', 'db_old' | Where-Object { -not $asked.Contains($_) })
  $ruInstall = -join @([char]0x0423, [char]0x0441, [char]0x0442, [char]0x0430, [char]0x043D, [char]0x043E, [char]0x0432, [char]0x0438, [char]0x0442, [char]0x044C)
  function Test-MariaTexts {
    param($set)
    $goodLangs = 0
    foreach ($langCode in 'ru', 'en') {
      $part = $set.$langCode
      $question = "$($part.q_mariadb)"
      $label = "$($part.a_mariadb)"
      $wantLabel = if ($langCode -eq 'ru') { "$ruInstall MariaDB" } else { 'Install MariaDB' }
      $questionOk = $question.Contains('12.3.4') -and $question.Contains('91') -and $question.Contains('mariadb.org') -and $question.Contains('SHA-256') -and $question.Contains('3306') -and $question.Contains('setup\29_mariadb_undo.bat') -and (-not ($question -match '[{}]'))
      $linesOk = $true
      foreach ($lineKey in 'db_none', 'db_only_old', 'db_old') {
        $lineText = "$($part.$lineKey)"
        if ((-not $lineText.Contains($wantLabel)) -or $lineText.Contains('mariadb.org') -or $lineText.Contains('Install as service')) { $linesOk = $false }
      }
      if (($label -ceq $wantLabel) -and $questionOk -and $linesOk) { $goodLangs++ }
    }
    return $goodLangs
  }
  Check "step 29 in the texts: a_mariadb, q_mariadb and the db lines asked for; the label, the question (12.3.4 / 91 MB / mariadb.org / SHA-256 / 3306 / the undo) and the button named instead of the site - ru and en$(if ($mariaMissing) { ': not asked ' + ($mariaMissing -join ', ') })" (($mariaMissing.Count -eq 0) -and ((Test-MariaTexts $texts) -eq 2) -and (Test-Path -LiteralPath (Join-Path $Setup '29_mariadb_undo.bat')) -and (Test-Path -LiteralPath (Join-Path $Setup '29_mariadb.bat')))
  Check 'spoil caught: q_mariadb of en without the undo' (((Test-MariaTexts (ConvertFrom-Json $rawTexts.Replace('Undo - setup\\29_mariadb_undo.bat', 'Undo - the undo'))) -lt 2) -and $rawTexts.Contains('Undo - setup\\29_mariadb_undo.bat'))
  $enNoneNow = "The button 'Install MariaDB' installs MariaDB 12.3 as a Windows service (step 29)"
  Check 'spoil caught: db_none of en with the site again' ($rawTexts.Contains($enNoneNow) -and ((Test-MariaTexts (ConvertFrom-Json $rawTexts.Replace($enNoneNow, 'Download MariaDB 12 (mariadb.org -> Download -> MSI, x64)'))) -lt 2))
  # 24.12 (step 32): the keys of the local database are asked for by the wizard (00_wizard_db.ps1, h_local_db by the log view);
  # {0} {1} {2} where the version, the port and the word go, {0} where a reason goes, none elsewhere; q_local_db names 12.3.4, about 102 MB, archive.mariadb.org, SHA-256,
  # tools\mariadb, 3316-3325, 127.0.0.1 and the undo setup\32_local_db_undo.bat (the file is there) - in both languages.
  $ldKeys = @('db_local', 'db_local_on', 'db_local_off', 'db_local_unknown', 'db_local_ready', 'db_local_port_bad', 'db_local_creating', 'db_local_bad', 'db_choice', 'a_local_db', 'a_local_db_fix', 'h_local_db', 'q_local_db')
  $ldNotAsked = @($ldKeys | Where-Object { -not $asked.Contains($_) })
  function Test-LdTexts {
    param($set)
    $goodLangs = 0
    foreach ($langCode in 'ru', 'en') {
      $part = $set.$langCode
      $okLang = $true
      foreach ($ldKey in $ldKeys) {
        $ldText = "$($part.$ldKey)"
        $wantMarks = switch ($ldKey) { 'db_local' { '{0}{1}{2}' } 'db_local_port_bad' { '{0}{1}' } 'db_local_bad' { '{0}' } default { '' } }
        if ((-not $ldText) -or ((-join ([regex]::Matches($ldText, '\{\d\}') | ForEach-Object { $_.Value })) -ne $wantMarks) -or (($ldText -replace '\{\d\}', '') -match '[{}]')) { $okLang = $false }
      }
      $question = "$($part.q_local_db)"
      if (-not ($question.Contains('12.3.4') -and $question.Contains('102') -and $question.Contains('archive.mariadb.org') -and $question.Contains('SHA-256') -and $question.Contains('tools\mariadb') -and $question.Contains('3316') -and $question.Contains('3325') -and $question.Contains('127.0.0.1') -and $question.Contains('setup\32_local_db_undo.bat'))) { $okLang = $false }
      if ($okLang) { $goodLangs++ }
    }
    return $goodLangs
  }
  Check "step 32 in the texts: the $($ldKeys.Count) keys asked for by the wizard, {0}-{2} only where they go, the question (12.3.4 / 102 MB / archive.mariadb.org / SHA-256 / tools\mariadb / 3316-3325 / 127.0.0.1 / the undo) - ru and en$(if ($ldNotAsked) { ': not asked ' + ($ldNotAsked -join ', ') })" (($ldNotAsked.Count -eq 0) -and ((Test-LdTexts $texts) -eq 2) -and (Test-Path -LiteralPath (Join-Path $Setup '32_local_db_undo.bat')) -and (Test-Path -LiteralPath (Join-Path $Setup '32_local_db.bat')))
  $enLdUndo = 'setup\\32_local_db_undo.bat'
  Check 'spoil caught: q_local_db without the undo' ($rawTexts.Contains($enLdUndo) -and ((Test-LdTexts (ConvertFrom-Json $rawTexts.Replace($enLdUndo, 'the undo'))) -lt 2))
  Check 'spoil caught: db_local of en without the port' ($rawTexts.Contains('MariaDB {0}, port {1}, {2}.') -and ((Test-LdTexts (ConvertFrom-Json $rawTexts.Replace('MariaDB {0}, port {1}, {2}.', 'MariaDB {0}, {2}.'))) -lt 2))
  # 16.12 (owner's decision): Russian chat - every key asked for; {0} where a reason, a file or the address of the page goes and nowhere
  # else; the lines name the exact places (the originals, both places of the font file), the question - the ini that loses its changes.
  $chatKeys = @('client_ru_need', 'client_ru_partial', 'client_ru_patched', 'client_ru_nocopies', 'client_ru_notex', 'client_ru_badcopy', 'client_ru_readonly', 'client_ru_bad', 'client_ru_unread', 'client_ru_game', 'a_ru', 'a_ru_undo', 'q_ru_undo')
  $chatArgs = @('client_ru_patched', 'client_ru_badcopy', 'client_ru_readonly', 'client_ru_bad', 'client_ru_unread')
  $chatMissing = @($chatKeys | Where-Object { -not $asked.Contains($_) })
  function Test-ChatTexts {
    param($set)
    return @(@('ru', 'en') | Where-Object {
      $part = $set.$_
      $badArgs = @($chatKeys | Where-Object { $chatText = "$($part.$_)"; (-not $chatText) -or ($(if ($chatArgs -contains $_) { ($chatText -replace '^([^{}]*)\{0\}([^{}]*)$', '$1$2') -eq $chatText } else { $chatText -match '[{}]' })) })
      ($badArgs.Count -eq 0) -and "$($part.client_ru_need)".Contains('client\backups\ru_font') -and "$($part.client_ru_nocopies)".Contains('client\backups\ru_font') -and "$($part.client_ru_notex)".Contains('l2font-r.utx') -and "$($part.client_ru_notex)".Contains('client\systextures') -and "$($part.client_ru_notex)".Contains('client_ru_patch\systextures') -and "$($part.client_ru_patched)".Contains('ChatTranslitToLatin') -and "$($part.q_ru_undo)".Contains('Localization.ini') -and ("$($part.client_ru_bad)" -cne "$($part.client_ru_unread)") -and ("$($part.a_ru)" -cne "$($part.a_ru_undo)")
    }).Count
  }
  Check "Russian chat in the texts: the $($chatKeys.Count) keys asked for, {0} once in $($chatArgs.Count) of them and in no other, the folders, the files and the key named - ru and en$(if ($chatMissing) { ': not asked ' + ($chatMissing -join ', ') })" (($chatMissing.Count -eq 0) -and ((Test-ChatTexts $texts) -eq 2))
  Check 'spoil caught: client_ru_bad of en without the reason' ($rawTexts.Contains('Russian chat cannot be turned on: {0}.') -and ((Test-ChatTexts (ConvertFrom-Json $rawTexts.Replace('Russian chat cannot be turned on: {0}.', 'Russian chat cannot be turned on.'))) -eq 1))
  Check 'spoil caught: client_ru_patched of en with a fixed port' ($rawTexts.Contains('open the AI settings page ({0})') -and ((Test-ChatTexts (ConvertFrom-Json $rawTexts.Replace('open the AI settings page ({0})', 'open the AI settings page (http://127.0.0.1:8787/ai.html)'))) -eq 1))
  Check 'spoil caught: q_ru_undo of en without the changes of the ini that are lost' ($rawTexts.Contains('changes made to Localization.ini later will be lost') -and ((Test-ChatTexts (ConvertFrom-Json $rawTexts.Replace('changes made to Localization.ini later will be lost', 'changes made later will be lost'))) -eq 1))
  $enStaleEnd = 'open the wizard again: setup\\{0}.'
  Check 'spoil: the end of the English wizard_stale is there' $rawTexts.Contains($enStaleEnd)
  Check 'spoil caught: the English wizard_stale without setup\{0}' (-not (Test-StaleText (ConvertFrom-Json $rawTexts.Replace($enStaleEnd, 'open the wizard again.'))))
  # 04.12 (review): when the new wizard does not open (a run stopped with the files mixed) - the way out without the hidden buttons:
  # setup\23_update_undo.bat (it is in setup\ and in main / stage / dev), named in both languages; the English says the step buttons.
  function Test-StaleUndo { param($set) return (((@('ru', 'en') | Where-Object { "$($set.$_.wizard_stale)".Contains('setup\23_update_undo.bat') }).Count -eq 2) -and ("$($set.en.wizard_stale)".Contains('the step buttons are hidden'))) }
  Check 'wizard_stale names setup\23_update_undo.bat in both languages (the file is there), the English - the step buttons are hidden' ((Test-StaleUndo $texts) -and (Test-Path -LiteralPath (Join-Path $Setup '23_update_undo.bat')))
  $enUndoPart = 'If the wizard does not open, run setup\\23_update_undo.bat'
  Check 'spoil: the undo sentence of the English wizard_stale is there' $rawTexts.Contains($enUndoPart)
  Check 'spoil caught: the English wizard_stale without the undo' (-not (Test-StaleUndo (ConvertFrom-Json $rawTexts.Replace($enUndoPart, 'If the wizard does not open, ask for help'))))
  # The status line of a stale window: Get-L2StaleStatus with the real T is wizard_stale_status of that language, one sentence without
  # arguments (its width: the smoke test).
  $statusTexts = foreach ($code in 'ru', 'en') {
    & {
      New-Item -Path function:local:T -Value (Get-Body $Steps 'T') | Out-Null
      $AllText = $texts
      $script:Lang = $code
      [pscustomobject]@{ Code = $code; Got = (Get-L2StaleStatus); Want = "$($texts.$code.wizard_stale_status)" }
    }
  }
  $statusGood = @($statusTexts | Where-Object { ($_.Want -ne '') -and ($_.Got -ceq $_.Want) -and (-not $_.Got.Contains('{')) -and ($_.Got.Length -lt "$($texts.($_.Code).wizard_stale)".Length) })
  Check "Get-L2StaleStatus: wizard_stale_status in ru and en, no {0}, shorter than wizard_stale ($(($statusTexts | ForEach-Object { $_.Got.Length }) -join ' / ') letters)" ($statusGood.Count -eq 2)
  function Find-OldWizardKeys {
    param($dir)
    return @(Get-ChildItem -LiteralPath $dir -File | Where-Object { $_.Extension -in '.bat', '.ps1', '.json' } | Where-Object { [IO.File]::ReadAllText($_.FullName) -match 'wizard_(updated|moved)' } | ForEach-Object { $_.Name })
  }
  $oldKeyFiles = Find-OldWizardKeys $Setup
  Check "wizard_updated and wizard_moved: not in ru / en, no file of setup\ names them$(if ($oldKeyFiles) { ': ' + ($oldKeyFiles -join ', ') })" (($oldKeyFiles.Count -eq 0) -and (-not (@($ruKeys + $enKeys) | Where-Object { $_ -in 'wizard_updated', 'wizard_moved' })))
  $oldKeyDir = Join-Path $Work 'oldkeys'
  Write-TestFile $oldKeyDir 'x_wizard.ps1' "`$lblStatus.Text = (T 'wizard_updated')"
  Check 'spoil caught: a setup file that still asks for wizard_updated is named' ((Find-OldWizardKeys $oldKeyDir) -contains 'x_wizard.ps1')
  $commitWord = [string][char]0x043A + [char]0x043E + [char]0x043C + [char]0x043C + [char]0x0438 + [char]0x0442
  $undoKeys = @('h_upd_held_undo', 'h_upd_local_undo', 'h_upd_09_undo', 'h_upd_rollback_only', 'h_upd_putback', 'q_upd_pending')
  $advises = @($undoKeys | Where-Object { ("$($texts.en.$_)" -match '(?i)commit') -or ("$($texts.ru.$_)" -match "(?i)commit|$commitWord") })
  Check "finding 4: the hints of the undo never advise to commit$(if ($advises) { ': ' + ($advises -join ', ') })" ($advises.Count -eq 0)
  Check 'the held-file hints differ for the update and the undo' (($texts.en.h_upd_held -ne $texts.en.h_upd_held_undo) -and ($texts.en.h_upd_held -match 'run the update again') -and ($texts.en.h_upd_held_undo -match 'run the undo again') -and (-not ($texts.en.h_upd_held_undo -match 'run the update')))
  Check 'round 5: the held-file hint no longer promises to deliver only those files' (-not ($texts.en.h_upd_held -match 'delivers only'))
  Check 'the update step is there: s_update, its log 23_update.log' ($wizardText -match "New-L2Step 'update' \`$status \`$lines \`$acts '23_update\.log'")
  Check 'the corner button reads Check / Proverit' (($texts.en.refresh -eq 'Check') -and ($texts.ru.refresh -eq ([string][char]0x041F + [char]0x0440 + [char]0x043E + [char]0x0432 + [char]0x0435 + [char]0x0440 + [char]0x0438 + [char]0x0442 + [char]0x044C)))

  "== the files of the wizard and of step 23"
  foreach ($old in '20_wizard.bat', '20_wizard.ps1', '20_wizard_text.json') { Check "setup\$old is gone" (-not (Test-Path -LiteralPath (Join-Path $Setup $old))) }
  $callers = @(Get-ChildItem -LiteralPath $Setup -File | Where-Object { $_.Extension -in '.bat', '.ps1', '.json' } | Where-Object { [IO.File]::ReadAllText($_.FullName) -match '20_wizard(\.bat|\.ps1|_text)' } | ForEach-Object { $_.Name })
  Check "no file of setup\ calls the old 20_wizard$(if ($callers) { ': ' + ($callers -join ', ') })" ($callers.Count -eq 0)
  foreach ($name in '00_wizard.ps1', '00_wizard_steps.ps1', '00_wizard_world.ps1', '00_wizard_voice.ps1', '00_wizard_db.ps1', '23_world.ps1', '09_build_record.ps1', '22_client_fire_pe.ps1', '22_client_fire_dll.ps1', '26_client_ru_state.ps1', '27_python_find.ps1', '28_git_find.ps1', '28_git.ps1', '28_git.bat', '28_git_undo.bat', '32_local_db_lib.ps1', '23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1', '09_build_bots.ps1', '10_server_rules.ps1', '10_rules_keep.ps1', '00_wizard.bat', '23_update.bat', '23_update_undo.bat') {
    $bytes = [IO.File]::ReadAllBytes((Join-Path $Setup $name))
    Check "$name is ASCII only" (-not ($bytes | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  }
  foreach ($name in '00_wizard.bat', '23_update.bat', '23_update_undo.bat') {
    $raw = [IO.File]::ReadAllText((Join-Path $Setup $name))
    Check "$name : CRLF line ends only" (($raw -replace "`r`n", '') -notmatch "[`r`n]")
    $rows = @($raw -split "`r?`n" | ForEach-Object { $_.Trim() })
    Check "$name : no labels and no goto" (-not ($rows | Where-Object { ($_ -match '^:') -or ($_ -match '(?i)(^|[\s&(])goto\b') }))
    $open = [array]::LastIndexOf($rows, '(')
    $close = [array]::LastIndexOf($rows, ')')
    $call = -1
    for ($i = 0; $i -lt $rows.Count; $i++) { if ($rows[$i] -match '^powershell ') { $call = $i } }
    Check "$name : the powershell call is inside the last ( ... ) block, exit /b right before the closing )" (($open -ge 0) -and ($open -lt $call) -and ($call -lt $close) -and ($rows[$close - 1] -eq 'exit /b'))
    Check "$name : nothing but empty lines after the block" (-not ($rows[($close + 1)..($rows.Count - 1)] | Where-Object { $_ }))
  }
  Check '00_wizard.bat starts 00_wizard.ps1; 23_update.bat passes the arguments; 23_update_undo.bat passes -Undo' (([IO.File]::ReadAllText((Join-Path $Setup '00_wizard.bat')) -match '"%~dp000_wizard\.ps1" %\*') -and ([IO.File]::ReadAllText((Join-Path $Setup '23_update.bat')) -match '23_update\.ps1" %\*') -and ([IO.File]::ReadAllText((Join-Path $Setup '23_update_undo.bat')) -match '23_update\.ps1" -Undo'))
  Check 'the wizard reads its texts from 00_wizard_text.json' ($wizardText -match "Join-Path \`$Setup '00_wizard_text\.json'")

  "== the window: setup\00_wizard.ps1 -SmokeTest in its own powershell (03.12, the owner's finding 2: every button visible, two sizes, no network)"
  function Invoke-Smoke {
    param($wizardFile)
    $keepPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $said = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $wizardFile -SmokeTest 2>&1 | Out-String
    $exitCode = $LASTEXITCODE
    $ErrorActionPreference = $keepPref
    return @{ Out = $said; Code = $exitCode }
  }
  $smoke = Invoke-Smoke $Wizard
  $smokeLine = (("$($smoke.Out)" -split "`r?`n") | Where-Object { $_ -match '^SMOKE TEST' } | Select-Object -Last 1)
  "        $smokeLine"
  Check 'the smoke test of the real wizard: SMOKE TEST OK (9 steps - 10.12: + step 9 voice, ru + en, the buttons checked, 20 world windows: 5 x 2 sizes x 2 languages - 03.12: + the switch to dev with the warning; 04.12: 36 stale steps = 9 x 2 sizes x 2 languages), exit code 0' (($smoke.Code -eq 0) -and ($smokeLine -match '^SMOKE TEST OK: 9 steps, languages ru \+ en, [1-9]\d* buttons checked at two sizes of the window, 20 world windows \([1-9]\d* parts\), 36 stale steps without buttons$'))
  Check 'the smoke test does not ask the main repository: RemoteAt is set before the first Update-L2View' ($wizardText -match "if \(\`$SmokeTest\) \{ \`$script:RemoteAt = Get-Date \}\r?\n  Update-L2View")
  # Spoiled copy: the strip of buttons keeps its old fixed height - the smoke test must name the cut buttons and exit 1.
  $smokeSetup = Join-Path $Work 'smoke\setup'
  New-Item -ItemType Directory -Force -Path $smokeSetup | Out-Null
  foreach ($name in '00_wizard_steps.ps1', '00_wizard_world.ps1', '00_wizard_voice.ps1', '00_wizard_db.ps1', '23_world.ps1', '09_build_record.ps1', '22_client_fire_pe.ps1', '26_client_ru_state.ps1', '27_python_find.ps1', '28_git_find.ps1', '32_local_db_lib.ps1', '19_find_mariadb.ps1', '00_wizard_text.json') { Copy-Item -LiteralPath (Join-Path $Setup $name) -Destination $smokeSetup }
  $rowsLine = '$panel.Height = [math]::Max(42, $wanted.Height)'
  $wizardBody = [IO.File]::ReadAllText($Wizard)
  Check 'spoil: the height line of Set-L2ButtonRows is there' $wizardBody.Contains($rowsLine)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard.ps1'), $wizardBody.Replace($rowsLine, '$panel.Height = 42'), $Utf8)
  $spoiledSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  # The worst set of step 8 ends with the longer of the undo and the put-back labels (never both in the window).
  $undoLabel = "$($texts.en.a_upd_undo)"
  if ("$($texts.en.a_upd_pending)".Length -gt $undoLabel.Length) { $undoLabel = "$($texts.en.a_upd_pending)" }
  Check "spoil caught: a fixed strip of 42 px - SMOKE TEST FAILED: hidden button '$undoLabel' (en, <size>) and ru lines, exit code 1" (($spoiledSmoke.Code -eq 1) -and ("$($spoiledSmoke.Out)" -match ("(?m)^SMOKE TEST FAILED: hidden button '" + [regex]::Escape($undoLabel) + "' \(en, \d+x\d+\)")) -and ("$($spoiledSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: hidden button '[^']+' \(ru, \d+x\d+\)") -and (-not ("$($spoiledSmoke.Out)" -match 'SMOKE TEST OK')))
  # 03.12: the worst set of step 8 - Get-L2WorstButtons of the wizard with the real texts (T of the wizard, both languages): per branch
  # "Update ... - current" (longer than "Switch" in ru and en), then the longer of the undo / the put-back.
  Set-Item function:Get-L2WorstButtons (Get-Body $Wizard 'Get-L2WorstButtons')
  $realT = Get-Body $Steps 'T'
  foreach ($code in 'ru', 'en') {
    $worstLabels = & {
      New-Item -Path function:local:T -Value $realT | Out-Null
      $AllText = $texts
      $script:Lang = $code
      $updateLabels = @(@(Get-L2WorstButtons | Where-Object { $_.Name -eq 'update' })[0].Acts | ForEach-Object { $_.Label })
      $wantLabels = @()
      foreach ($branchName in $UpdateBranches) { $wantLabels += (T 'a_upd_update' "$(T "br_$branchName") ($branchName)") }
      $undoText = T 'a_upd_undo'
      $pendingText = T 'a_upd_pending'
      $wantLabels += $(if ($pendingText.Length -gt $undoText.Length) { $pendingText } else { $undoText })
      $wantLabels += (T 'a_world_restore')
      @{ Got = $updateLabels; Want = $wantLabels }
    }
    Check "the worst set of step 8 ($code): '$($worstLabels.Got -join "' | '")'" ((($worstLabels.Got -join '|') -ceq ($worstLabels.Want -join '|')) -and ($worstLabels.Got.Count -eq 5))
    # 10.12 (owner's quiz): the worst set of step 4 - the build and the l2db.ru help (the smoke test checks it at two sizes).
    $botsLabels = & {
      New-Item -Path function:local:T -Value $realT | Out-Null
      $AllText = $texts
      $script:Lang = $code
      @{ Got = @(@(Get-L2WorstButtons | Where-Object { $_.Name -eq 'bots' })[0].Acts | ForEach-Object { $_.Label }); Want = @((T 'a_bots'), (T 'a_l2db')) }
    }
    Check "the worst set of step 4 ($code): '$($botsLabels.Got -join "' | '")'" ((($botsLabels.Got -join '|') -ceq ($botsLabels.Want -join '|')) -and ($botsLabels.Got.Count -eq 2) -and (-not ($botsLabels.Got -match '^a_')))
    # 12.12 (ADR-0064): the worst set of step 1 - the build and Download Git (no Git, the path fine); 14.12: both run, no question.
    $buildLabels = & {
      New-Item -Path function:local:T -Value $realT | Out-Null
      $AllText = $texts
      $script:Lang = $code
      $buildSet = @(@(Get-L2WorstButtons | Where-Object { $_.Name -eq 'build' })[0].Acts)
      @{ Got = @($buildSet | ForEach-Object { $_.Label }); Want = @((T 'a_build'), (T 'a_git')); Kinds = @($buildSet | ForEach-Object { $_.Kind }) -join ',' }
    }
    Check "the worst set of step 1 ($code): '$($buildLabels.Got -join "' | '")' (run, run)" ((($buildLabels.Got -join '|') -ceq ($buildLabels.Want -join '|')) -and ($buildLabels.Got.Count -eq 2) -and ($buildLabels.Kinds -eq 'run,run') -and (-not ($buildLabels.Got -match '^a_')))
    # 12.12 (ADR-0065): the worst set of step 2 - Install MariaDB and the list of servers (no usable server).
    $dbLabels = & {
      New-Item -Path function:local:T -Value $realT | Out-Null
      $AllText = $texts
      $script:Lang = $code
      $dbWorst = @(@(Get-L2WorstButtons | Where-Object { $_.Name -eq 'db' }) | ForEach-Object { $_.Acts })
      @{ Got = @($dbWorst | ForEach-Object { $_.Label }); Want = @((T 'a_local_db'), (T 'a_mariadb'), (T 'a_find_db')); Kinds = @($dbWorst | ForEach-Object { $_.Kind }) -join ',' }
    }
    Check "the worst set of step 2 ($code; 24.12: + the local database of a new folder): '$($dbLabels.Got -join "' | '")' (confirm, confirm, run)" ((($dbLabels.Got -join '|') -ceq ($dbLabels.Want -join '|')) -and ($dbLabels.Got.Count -eq 3) -and ($dbLabels.Kinds -eq 'confirm,confirm,run') -and (-not ($dbLabels.Got -match '^a_')))
    # 16.12 (owner's decision): the worst set of step 7 - hosts, the longer of the two Fire.dll buttons, both of Russian chat (half done).
    $clientLabels = & {
      New-Item -Path function:local:T -Value $realT | Out-Null
      $AllText = $texts
      $script:Lang = $code
      $longer = { param($oneKey, $otherKey) $one = T $oneKey; $other = T $otherKey; if ($other.Length -gt $one.Length) { $other } else { $one } }
      @{ Got = @(@(Get-L2WorstButtons | Where-Object { $_.Name -eq 'client' })[0].Acts | ForEach-Object { $_.Label }); Want = @((T 'a_client'), (& $longer 'a_fire' 'a_fire_undo'), (T 'a_ru'), (T 'a_ru_undo')) }
    }
    Check "the worst set of step 7 ($code): '$($clientLabels.Got -join "' | '")'" ((($clientLabels.Got -join '|') -ceq ($clientLabels.Want -join '|')) -and ($clientLabels.Got.Count -eq 4) -and (-not ($clientLabels.Got -match '^a_')))
    # 10.12 (owner's quiz): the worst set of step 9 - the longest of install / resume / start (one at a time), the page, the guide, the undo.
    $voiceLabels = & {
      New-Item -Path function:local:T -Value $realT | Out-Null
      $AllText = $texts
      $script:Lang = $code
      $longest = @((T 'a_voice_install'), (T 'a_voice_resume'), (T 'a_voice_start')) | Sort-Object { $_.Length } -Descending | Select-Object -First 1
      $voiceSet = @(@(Get-L2WorstButtons | Where-Object { $_.Name -eq 'voice' })[0].Acts)
      @{ Got = @($voiceSet | ForEach-Object { $_.Label }); Want = @($longest, (T 'a_voice_page'), (T 'a_voice_guide'), (T 'a_voice_undo')); Open = @($voiceSet | Where-Object { $_.Kind -eq 'open' }).Count }
    }
    Check "the worst set of step 9 ($code): '$($voiceLabels.Got -join "' | '")'" ((($voiceLabels.Got -join '|') -ceq ($voiceLabels.Want -join '|')) -and ($voiceLabels.Got.Count -eq 4) -and ($voiceLabels.Open -eq 2) -and (-not ($voiceLabels.Got -match '^a_')))
  }
  $worstText = (Get-FunctionAst $Wizard 'Get-L2WorstButtons').Body.Extent.Text
  $dbSetPart = "@{ Name = 'db'; Acts = `$dbSet }, "
  Check 'spoil: the set of step 2 is in Get-L2WorstButtons' $worstText.Contains($dbSetPart)
  Set-Item function:Get-L2WorstButtons (New-SpoiledBlock $worstText $dbSetPart '')
  $spoiledDb = & {
    New-Item -Path function:local:T -Value $realT | Out-Null
    $AllText = $texts
    $script:Lang = 'en'
    @(@(Get-L2WorstButtons | Where-Object { $_.Name -eq 'db' }) | ForEach-Object { $_.Acts } | ForEach-Object { $_.Label })
  }
  Check 'spoil caught: Get-L2WorstButtons without the set of step 2 - no Install MariaDB in the worst sets' (@($spoiledDb).Count -eq 0)
  Set-Item function:Get-L2WorstButtons (Get-Body $Wizard 'Get-L2WorstButtons')
  # 03.12 (owner's quiz): the warning of a less stable branch with the real texts - its own paragraph right after the first line of every
  # kind of the question (main -> dev), the label of the target in it; the worst window of the smoke test is the switch to dev with it.
  $noteBody = (Get-FunctionAst $WorldUi 'Add-L2UnstableNote').Body.Extent.Text
  $insertLine = 'return "$($Question.Substring(0, $firstEnd))`n`n$note$($Question.Substring($firstEnd))"'
  Check 'spoil: the line of Add-L2UnstableNote that puts the warning after the first line is there' $noteBody.Contains($insertLine)
  foreach ($spoiledNote in $false, $true) {
    if ($spoiledNote) { Set-Item function:Add-L2UnstableNote (New-SpoiledBlock $noteBody $insertLine 'return "$Question`n`n$note"') }
    foreach ($code in 'ru', 'en') {
      $placed = & {
        New-Item -Path function:local:T -Value $realT | Out-Null
        $AllText = $texts
        $script:Lang = $code
        $toText = "$(T 'br_dev') (dev)"
        $nowText = "$(T 'br_main') (main)"
        $note = T 'q_upd_unstable' $toText
        $mainUpd = @{ Branch = 'main' }
        $olderUpd = @{ Branch = 'main'; Age = @{ dev = 'older' }; Behind = @{ dev = 3 } }
        $someUpd = @{ Branch = 'main'; Age = @{ dev = 'older' }; Behind = @{ dev = -1 } }
        $pairs = @(
          @((Get-L2SwitchAction 'dev' $toText $nowText 'x.bat' (New-TestUpd $mainUpd) $null), (T 'q_upd_switch' $nowText $toText)),
          @((Get-L2SwitchAction 'dev' $toText $nowText 'x.bat' (New-TestUpd $olderUpd) $null), (T 'q_world_older' $nowText $toText 3)),
          @((Get-L2SwitchAction 'dev' $toText $nowText 'x.bat' (New-TestUpd $someUpd) $leaveDev), (T 'q_world_older_some' $nowText $toText)),
          @((Get-L2SwitchAction 'dev' $toText $nowText 'x.bat' (New-TestUpd $mainUpd) $leaveDev), (T 'q_world_maybe' $nowText $toText)))
        $misplaced = @()
        foreach ($pair in $pairs) {
          $firstLine = "$($pair[1])".Split("`n")[0]
          $wantText = "$firstLine`n`n$note$("$($pair[1])".Substring($firstLine.Length))"
          if ("$($pair[0].Question)" -cne $wantText) { $misplaced += "$($pair[0].Kind): $firstLine" }
        }
        $worstNote = ''
        if (-not $spoiledNote) {
          $notePattern = [regex]::Escape("$($texts.$code.q_upd_unstable)").Replace('\{0}', '.+')
          foreach ($worstWindow in @(Get-L2WorstDialogs)) {
            if ($worstWindow.Name -like 'switch to dev*') { $worstNote = @("$($worstWindow.Dialog.Act.Question)".Split("`n"))[4] -match "^$notePattern$" }
            $worstWindow.Dialog.Form.Dispose()
          }
        }
        @{ Bad = $misplaced; Count = $pairs.Count; NoteOk = (($note.Contains($toText)) -and (-not $note.Contains('{'))); Worst = $worstNote }
      }
      if ($spoiledNote) { Check "spoil caught ($code): the warning at the end of the question - misplaced in $($placed.Bad.Count) of $($placed.Count)" ($placed.Bad.Count -eq $placed.Count) }
      else { Check "the warning ($code): its own paragraph after the first line in $($placed.Count) kinds of the question (main -> dev), the label in it; the worst switch window of the smoke test has it as its 5th line (after the paragraph of the database)$(if ($placed.Bad) { ': ' + ($placed.Bad -join '; ') })" (($placed.Bad.Count -eq 0) -and $placed.NoteOk -and ($placed.Worst -eq $true)) }
    }
  }
  Set-Item function:Add-L2UnstableNote (Get-Body $WorldUi 'Add-L2UnstableNote')
  # 14.12 (owner's quiz): the paragraph of an old branch (q_upd_nogit) with the real texts - its own paragraph after the first line in every
  # kind of the question; with the warning of a less stable branch (main -> dev) both are there: the first line, the warning, then it.
  # The worst switch window of the smoke test has it as its 7th line (30.12: the paragraph of the database is the 3rd).
  $gitNoteBody = (Get-FunctionAst $WorldUi 'Add-L2GitNote').Body.Extent.Text
  Check 'spoil: the line of Add-L2GitNote that puts the paragraph after the first line is there' $gitNoteBody.Contains($insertLine)
  foreach ($spoiledNote in $false, $true) {
    if ($spoiledNote) { Set-Item function:Add-L2GitNote (New-SpoiledBlock $gitNoteBody $insertLine 'return "$Question`n`n$note"') }
    foreach ($code in 'ru', 'en') {
      $placed = & {
        New-Item -Path function:local:T -Value $realT | Out-Null
        $AllText = $texts
        $script:Lang = $code
        $devText = "$(T 'br_dev') (dev)"
        $stageText = "$(T 'br_stage') (stage)"
        $mainText = "$(T 'br_main') (main)"
        $misplaced = @()
        $cases = @(
          @('dev', $devText, $mainText, @{ Branch = 'main'; GitLost = @('dev') }, $null, (T 'q_upd_switch' $mainText $devText), $true),
          @('dev', $devText, $mainText, @{ Branch = 'main'; GitLost = @('dev'); Age = @{ dev = 'older' }; Behind = @{ dev = 3 } }, $null, (T 'q_world_older' $mainText $devText 3), $true),
          @('dev', $devText, $mainText, @{ Branch = 'main'; GitLost = @('dev'); Age = @{ dev = 'older' }; Behind = @{ dev = -1 } }, $leaveDev, (T 'q_world_older_some' $mainText $devText), $true),
          @('dev', $devText, $mainText, @{ Branch = 'main'; GitLost = @('dev') }, $leaveDev, (T 'q_world_maybe' $mainText $devText), $true),
          @('stage', $stageText, $devText, @{ GitLost = @('stage'); Age = @{ stage = 'older' }; Behind = @{ stage = 3 } }, $null, (T 'q_world_older' $devText $stageText 3), $false),
          @('stage', $stageText, $devText, @{ GitLost = @('stage') }, $null, (T 'q_upd_switch' $devText $stageText), $false))
        foreach ($case in $cases) {
          $act = Get-L2SwitchAction $case[0] $case[1] $case[2] 'x.bat' (New-TestUpd $case[3]) $case[4]
          $firstLine = "$($case[5])".Split("`n")[0]
          $notes = "`n`n$(T 'q_upd_nogit' $case[1])"
          if ($case[6]) { $notes = "`n`n$(T 'q_upd_unstable' $case[1])$notes" }
          if ("$($act.Question)" -cne "$firstLine$notes$("$($case[5])".Substring($firstLine.Length))") { $misplaced += "$($act.Kind): $firstLine" }
        }
        $noteText = T 'q_upd_nogit' $devText
        $worstNote = $false
        if (-not $spoiledNote) {
          $gitPattern = [regex]::Escape("$($texts.$code.q_upd_nogit)").Replace('\{0}', '.+')
          foreach ($worstWindow in @(Get-L2WorstDialogs)) {
            if ($worstWindow.Name -like 'switch to dev*') { $worstNote = @("$($worstWindow.Dialog.Act.Question)".Split("`n"))[6] -match "^$gitPattern$" }
            $worstWindow.Dialog.Form.Dispose()
          }
        }
        @{ Bad = $misplaced; Count = $cases.Count; NoteOk = (($noteText.Contains($devText)) -and (-not $noteText.Contains('{'))); Worst = $worstNote }
      }
      if ($spoiledNote) { Check "spoil caught ($code): the paragraph of an old branch at the end of the question - misplaced in $($placed.Bad.Count) of $($placed.Count)" ($placed.Bad.Count -eq $placed.Count) }
      else { Check "the paragraph of an old branch ($code): after the first line (after the warning of a less stable branch when both) in $($placed.Count) questions of every kind, the label in it; the worst switch window of the smoke test has it as its 7th line$(if ($placed.Bad) { ': ' + ($placed.Bad -join '; ') })" (($placed.Bad.Count -eq 0) -and $placed.NoteOk -and ($placed.Worst -eq $true)) }
    }
  }
  Set-Item function:Add-L2GitNote (Get-Body $WorldUi 'Add-L2GitNote')
  # Spoiled copy: the old columns 170 / 168 - "stage . Needs you" in Russian does not fit, the smoke test must say so.
  $columnLines = "[void]`$list.Columns.Add('', 140)`r`n[void]`$list.Columns.Add('', 198)"
  Check 'spoil: the column widths 140 / 198 are there' $wizardBody.Contains($columnLines)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard.ps1'), $wizardBody.Replace($columnLines, "[void]`$list.Columns.Add('', 170)`r`n[void]`$list.Columns.Add('', 168)"), $Utf8)
  $narrowSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Check 'spoil caught: the old state column (168 px) - SMOKE TEST FAILED: cut list text ... column 1 168 px; ru ..., exit code 1' (($narrowSmoke.Code -eq 1) -and ("$($narrowSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut list text '.+' \(\d+ px, column 1 168 px; ru, \d+x\d+\)") -and (-not ("$($narrowSmoke.Out)" -match 'SMOKE TEST OK')))
  # Spoiled copies: the smallest window 860 x 600 (review 03.12: a 1366 x 768 screen at 125 %) holds the five buttons of step 8 in
  # Russian only because the text of the step gives up height - without that line, or with a still smaller window, the strip reaches the log.
  $minLine = '$form.MinimumSize = New-Object System.Drawing.Size(860, 600)'
  $infoLine = '$txtInfo.Height = [math]::Max(80, [math]::Min(196, $infoRoom))'
  Check 'spoil: the smallest window 860 x 600 and the line that shrinks the text of the step are there' ($wizardBody.Contains($minLine) -and $wizardBody.Contains($infoLine))
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard.ps1'), $wizardBody.Replace($infoLine, ''), $Utf8)
  $lowSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Check 'spoil caught: the text of the step never shrinks - SMOKE TEST FAILED: ... (ru, 860x600), exit code 1' (($lowSmoke.Code -eq 1) -and ("$($lowSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: (the buttons reach the log|hidden button '[^']+') \(ru, 860x600\)") -and (-not ("$($lowSmoke.Out)" -match 'SMOKE TEST OK')))
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard.ps1'), $wizardBody.Replace($minLine, '$form.MinimumSize = New-Object System.Drawing.Size(860, 480)'), $Utf8)
  $lowerSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Check 'spoil caught: the smallest window 860 x 480 - SMOKE TEST FAILED: ... (ru, 860x480), exit code 1' (($lowerSmoke.Code -eq 1) -and ("$($lowerSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: (the buttons reach the log|hidden button '[^']+') \(ru, 860x480\)") -and (-not ("$($lowerSmoke.Out)" -match 'SMOKE TEST OK')))
  # Spoiled copy: the title on the right always with "now" - a blocked "stage . Needs you" in Russian is cut at the smallest window.
  $stepsBody = [IO.File]::ReadAllText($Steps)
  $headLine = "  if (`$step.StateText -and (`$step.Status -in 'blocked', 'fix')) { return ""`$(`$step.Title) - `$(`$step.StateText)"" }`r`n"
  Check 'spoil: the blocked / fix line of Get-L2StepHeading is there' $stepsBody.Contains($headLine)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard.ps1'), $wizardBody, $Utf8)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard_steps.ps1'), $stepsBody.Replace($headLine, ''), $Utf8)
  $nowSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Copy-Item -LiteralPath $Steps -Destination $smokeSetup -Force
  Check 'spoil caught: the title on the right always with upd_title_now - SMOKE TEST FAILED: cut title ... (ru, 860x600), exit code 1' (($nowSmoke.Code -eq 1) -and ("$($nowSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut title '.+' \(\d+ px, the title \d+ px; ru, 860x600\)") -and (-not ("$($nowSmoke.Out)" -match 'SMOKE TEST OK')))
  # Spoiled copy (04.12, owner's quiz): the stale view keeps the buttons of the steps - the smoke test must name them in both languages.
  $keepActs = '$step.Actions = @(); '
  Check 'spoil: the line that hides the buttons of a stale view is there' $stepsBody.Contains($keepActs)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard_steps.ps1'), $stepsBody.Replace($keepActs, ''), $Utf8)
  $staleSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Copy-Item -LiteralPath $Steps -Destination $smokeSetup -Force
  Check 'spoil caught: a stale view with buttons - SMOKE TEST FAILED: a button in the stale view of ... (en and ru, two sizes), exit code 1' (($staleSmoke.Code -eq 1) -and ("$($staleSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: a button in the stale view of '.+' \(en, \d+x\d+\)") -and ("$($staleSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: a button in the stale view of '.+' \(ru, \d+x\d+\)") -and (-not ("$($staleSmoke.Out)" -match 'SMOKE TEST OK')))
  # Spoiled copy (04.12): the whole wizard_stale in the status line - it does not fit the label in either language.
  $shortStatus = "  return (T 'wizard_stale_status')"
  Check 'spoil: the short status line of Get-L2StaleStatus is there' $wizardBody.Contains($shortStatus)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard.ps1'), $wizardBody.Replace($shortStatus, "  return (T 'wizard_stale' (Get-L2WizardName `$Setup))"), $Utf8)
  $longSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard.ps1'), $wizardBody, $Utf8)
  Check 'spoil caught: the long wizard_stale in the status line - SMOKE TEST FAILED: cut stale status ... (en and ru, 860x600), exit code 1' (($longSmoke.Code -eq 1) -and ("$($longSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut stale status '.+' \(\d+ px, the status line \d+ px; en, 860x600\)") -and ("$($longSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut stale status '.+' \(\d+ px, the status line \d+ px; ru, 860x600\)") -and (-not ("$($longSmoke.Out)" -match 'SMOKE TEST OK')))
  # Spoiled copy (04.12, review): an English wizard_stale far longer than the text of the step - the smoke test must say it is cut.
  $smokeTexts = [IO.File]::ReadAllText($TextFile, [Text.Encoding]::UTF8)
  $staleTail = 'open the wizard again: setup\\{0}.'
  Check 'spoil: the end of the English wizard_stale is there (smoke)' $smokeTexts.Contains($staleTail)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard_text.json'), $smokeTexts.Replace($staleTail, ((@($staleTail) * 120) -join ' ')), $Utf8)
  $tallSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Copy-Item -LiteralPath $TextFile -Destination $smokeSetup -Force
  Check 'spoil caught: wizard_stale longer than the text of the step - SMOKE TEST FAILED: cut stale line (... en, <size>), exit code 1' (($tallSmoke.Code -eq 1) -and ("$($tallSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut stale line \(\d+ px, the text of the step \d+ px; en, \d+x\d+\)") -and (-not ("$($tallSmoke.Out)" -match 'SMOKE TEST OK')))
  # Spoiled copy (10.12): the English label of the l2db.ru button far too long for the strip - the smoke test must name it hidden.
  $helpLabel = '"a_l2db": "Quest help from l2db.ru",'
  Check 'spoil: the English a_l2db is there (smoke)' $smokeTexts.Contains($helpLabel)
  $wideLabel = (@('Quest help from l2db.ru') * 12) -join ' '
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard_text.json'), $smokeTexts.Replace($helpLabel, """a_l2db"": ""$wideLabel"","), $Utf8)
  $wideSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Copy-Item -LiteralPath $TextFile -Destination $smokeSetup -Force
  Check 'spoil caught: a_l2db wider than the strip - SMOKE TEST FAILED: hidden button ''Quest help from l2db.ru ...'' (en, <size>), exit code 1' (($wideSmoke.Code -eq 1) -and ("$($wideSmoke.Out)" -match ("(?m)^SMOKE TEST FAILED: hidden button '" + [regex]::Escape($wideLabel) + "' \(en, \d+x\d+\)")) -and (-not ("$($wideSmoke.Out)" -match 'SMOKE TEST OK')))
  # Spoiled copy (03.12): the return window may shrink to 660 x 300 - its parts do not fit over the buttons at the smallest size.
  $worldUiBody = [IO.File]::ReadAllText($WorldUi)
  $restoreSizeLine = "New-L2Dialog (T 'b_restore') 720 500 660 480"
  Check 'spoil: the sizes of the return window are there' $worldUiBody.Contains($restoreSizeLine)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard_world.ps1'), $worldUiBody.Replace($restoreSizeLine, "New-L2Dialog (T 'b_restore') 720 500 660 300"), $Utf8)
  $windowSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Copy-Item -LiteralPath $WorldUi -Destination $smokeSetup -Force
  Check 'spoil caught: the return window at 660 x 300 - SMOKE TEST FAILED: cut window part ... in ''return'' (en and ru, 660x300), exit code 1' (($windowSmoke.Code -eq 1) -and ("$($windowSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut window part '.*' in 'return' \(.*; en, 660x300\)") -and ("$($windowSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut window part '.*' in 'return' \(.*; ru, 660x300\)") -and (-not ("$($windowSmoke.Out)" -match 'SMOKE TEST OK')))
  # Spoiled copy (03.12): the question of a switch never scrolls (not the part that takes the room left) - with the warning of a less
  # stable branch the switch window does not fit at its smallest size (620 x 440) in both languages; its sizes stay as they are.
  $switchSizeLine = "New-L2Dialog (T 'b_go') 680 460 620 440"
  $scrollLine = '$dialog.Fill = $questionText'
  Check 'spoil: the sizes of the switch window and the scrolling question are there' ($worldUiBody.Contains($switchSizeLine) -and $worldUiBody.Contains($scrollLine))
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard_world.ps1'), $worldUiBody.Replace($scrollLine, '$dialog.Fill = $null'), $Utf8)
  $scrollSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Copy-Item -LiteralPath $WorldUi -Destination $smokeSetup -Force
  Check 'spoil caught: the question does not scroll - SMOKE TEST FAILED: cut window part ... in ''switch to dev ... the warning'' (en and ru, 620x440), exit code 1' (($scrollSmoke.Code -eq 1) -and ("$($scrollSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut window part '.*' in 'switch to dev[^']*the warning' \(.*; en, 620x440\)") -and ("$($scrollSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut window part '.*' in 'switch to dev[^']*the warning' \(.*; ru, 620x440\)") -and (-not ("$($scrollSmoke.Out)" -match 'SMOKE TEST OK')))
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -eq 0) { "ALL OK, $($script:Checks)" } else { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
