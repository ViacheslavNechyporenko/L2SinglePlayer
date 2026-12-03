# Checks the wizard side of step 23 (setup\00_wizard.ps1, its texts setup\00_wizard_text.json) and the .bat files of the wizard and of
# step 23 - without the window and without the real main repository:
#  - the functions of step 8 "Update" (parsed out of the wizard): the tips of a bare "main repository" in a temporary folder, the state
#    of a folder (branch, SHA, newer / up to date, a ZIP install, a broken .git - finding 13), the record of the last update;
#  - the locks of steps 23 / 09 on real file handles: Get-L2HeldLocks, Test-L2ClickBlocked (a running step blocks the server button
#    too - finding 14), the last end line of a log (Test-L2LogEnd), the wizard's name after an update (Get-L2WizardName);
#  - the copies: Invoke-L2Git of the engine and of the wizard, Enter-L2StepLock / Test-L2StepLock of 23, 09 and the wizard - equal
#    character by character (line ends aside); every function of the wizard declares its parameters with param() (finding 16);
#  - the texts: "ru" and "en" have the same keys, every key the wizard asks for is there, the undo hints never advise to commit;
#  - the .bat files (00_wizard, 23_update, 23_update_undo): ASCII, CRLF, the powershell call inside the last ( ... ) block that ends with
#    exit /b; no setup\20_wizard.* is left and no setup file calls it;
#  - 03.12: the record of a build (setup\09_build_record.ps1) on a temporary project - same / changed / none / bad, the hash only when the
#    time differs and once (the memo), a held file; step 4 and step 7 of the wizard on made-up states; the real wizard -SmokeTest in its
#    own powershell (every button visible at two sizes) and a spoiled copy of it in a temporary setup\. Spoiled copies of the key
#    checks (the hash, step 4 "done", the height of the strip) must fail.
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
# A function of the wizard: the window (00_wizard.ps1) or the steps (00_wizard_steps.ps1) - round 6 split them.
function Find-WizardFile { param($functionName) foreach ($file in $Wizard, $Steps) { $errs = $null; $tokens = $null; $ast = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$tokens, [ref]$errs); if ($ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1) { return $file } }; throw "No function $functionName in the wizard" }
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

$Setup = Join-Path $Root 'setup'
$Wizard = Join-Path $Setup '00_wizard.ps1'
$Steps = Join-Path $Setup '00_wizard_steps.ps1'
$Step23 = Join-Path $Setup '23_update.ps1'
$Engine = Join-Path $Setup '23_update_tree.ps1'
$Step09 = Join-Path $Setup '09_build_bots.ps1'
$RecordScript = Join-Path $Setup '09_build_record.ps1'
$FirePeScript = Join-Path $Setup '22_client_fire_pe.ps1'
$TextFile = Join-Path $Setup '00_wizard_text.json'
$Utf8 = New-Object Text.UTF8Encoding($false)
foreach ($fn in 'Invoke-L2Git', 'Read-L2Text', 'Get-L2RemoteHeads', 'Get-L2UpdateState', 'Read-L2UpdateBefore', 'Get-L2ShortSha', 'Test-L2LogEnd',
  'Enter-L2StepLock', 'Test-L2StepLock', 'Get-L2HeldLocks', 'Test-L2ClickBlocked', 'Get-L2WizardName', 'New-L2Action', 'New-L2Step', 'Get-L2Steps', 'Test-L2PendingRestored', 'Get-L2NewerLog',
  'Get-L2StateWord', 'Get-L2StepHeading', 'Get-L2UpdStateText', 'Get-L2TitleTail') {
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
  $wizardText = [IO.File]::ReadAllText($Wizard) + [IO.File]::ReadAllText($Steps)
  $wizardUrl = [regex]::Match($wizardText, "(?m)^\`$UpdateRepo = '([^']+)'").Groups[1].Value
  $stepUrl = [regex]::Match([IO.File]::ReadAllText($Step23), "\[string\]\`$RepoUrl = '([^']+)'").Groups[1].Value
  Check 'the wizard asks the same main repository as the default of step 23' (($wizardUrl -ne '') -and ($wizardUrl -eq $stepUrl))
  foreach ($file in $Wizard, $Steps, $RecordScript, $FirePeScript) {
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
  foreach ($file in $Wizard, $Steps) { Check "round 6: $(Split-Path -Leaf $file) is well under 800 lines" (@([IO.File]::ReadAllLines($file)).Count -lt 700) }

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
  Check 'the window names the moved wizard (wizard_moved) when its own file is gone' ($wizardText -match "\(-not \(Test-Path -LiteralPath \`$WizardFile\)\)\) \{ \`$lblStatus\.Text = \(T 'wizard_moved' \(Get-L2WizardName \`$Setup\)\) \}")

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
  Check 'step 4, the record same: done (bots_done), no button' (($step4.Status -eq 'done') -and (@($step4.Lines) -contains 'bots_done') -and ($step4.Actions.Count -eq 0))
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
  Check 'step 4, files changed while the server runs: blocked, server_running, no button' (($step4.Status -eq 'blocked') -and (@($step4.Lines) -contains 'server_running') -and ($step4.Actions.Count -eq 0))
  $step7 = Get-TestStep (Get-TestState @{ State = 'same'; Changed = @(); Why = '' }) 'play'
  Check 'step 7, the record same: no play_stale' (($step7.Status -eq 'info') -and (-not (@($step7.Lines) -contains 'play_stale')))
  $step7 = Get-TestStep $changedState 'play'
  $hintAt = [array]::IndexOf([object[]]@($step7.Lines), 'play_hint')
  Check 'step 7, an out-of-date build: play_stale right after play_hint, the status info, the server button stays' (($step7.Status -eq 'info') -and ($hintAt -ge 0) -and (@($step7.Lines)[$hintAt + 1] -eq 'play_stale') -and (@($step7.Actions | Where-Object { $_.Label -eq 'a_server' }).Count -eq 1))
  $step7 = Get-TestStep (Get-TestState $null) 'play'
  Check 'step 7, a state without Build: play_stale, no error' (@($step7.Lines) -contains 'play_stale')
  # Spoiled copy: step 4 "done" without the record - the "files changed" state must then fail its check.
  $stepsText = (Get-FunctionAst $Steps 'Get-L2Steps').Body.Extent.Text
  $doneLine = 'elseif ($st.BotsLogOk -and $st.Kb -and $buildSame)'
  Check 'spoil: the line of "done" of step 4 is there' $stepsText.Contains($doneLine)
  Set-Item function:Get-SpoiledSteps (New-SpoiledBlock $stepsText $doneLine 'elseif ($st.BotsLogOk -and $st.Kb)')
  Check 'spoil caught: step 4 done without looking at the record - files changed show as done' ((Get-TestStep $changedState 'bots' 'Get-SpoiledSteps').Status -eq 'done')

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
  Check 'step 8, no git: no state text, the status word' ((-not $step8.StateText) -and ((Get-L2StateWord $step8) -eq 'st_blocked'))
  $step8 = Get-UpdTestStep (New-TestUpd @{ Latest = $true })
  $labels = @($step8.Actions | ForEach-Object { $_.Label })
  Check "step 8, on dev: the dev button is a_upd_update (run), main and stage a_upd_switch ($($labels -join '; '))" (($labels -contains 'a_upd_update|br_dev (dev)') -and ($labels -contains 'a_upd_switch|br_main (main)') -and ($labels -contains 'a_upd_switch|br_stage (stage)') -and (@($step8.Actions | Where-Object { $_.Label -eq 'a_upd_update|br_dev (dev)' })[0].Kind -eq 'run'))
  Check "the title on the right: '<step> - upd_title_now <state text>' ($(Get-L2StepHeading $step8))" ((Get-L2StepHeading $step8) -ceq 's_update - upd_title_now|upd_state|dev|upd_state_latest')
  Check 'the title on the right of a step without a state text: the status word' ((Get-L2StepHeading ([pscustomobject]@{ Title = 's_bots'; Status = 'ready'; StateText = '' })) -ceq 's_bots - st_ready')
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

  "== names of variables: no two spellings of one name across the files dot-sourced together (section 9)"
  foreach ($group in @(@('00_wizard.ps1', '00_wizard_steps.ps1', '19_find_mariadb.ps1', '09_build_record.ps1', '22_client_fire_pe.ps1'), @('23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1'))) {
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
  Check 'the new keys are asked for: wizard_moved, wait_lock_23 / 09, upd_broken, upd_pending, h_upd_held_undo, h_upd_putback' (-not (@('wizard_moved', 'wait_lock_23', 'wait_lock_09', 'upd_broken', 'upd_pending', 'q_upd_pending', 'a_upd_pending', 'upd_broken_pending', 'h_upd_cannot_move', 'h_upd_git_broken', 'h_upd_zip_nogit', 'h_upd_worktree', 'h_upd_link', 'h_upd_held_undo', 'h_upd_putback', 'h_upd_rollback_only', 'upd_running', 'upd_broken_pending_files', 'h_upd_tx_broken', 'upd_pending_git', 'h_upd_git_set') | Where-Object { -not $asked.Contains($_) }))
  Check 'wizard_moved names setup\{0} in both languages' (("$($texts.ru.wizard_moved)" -match 'setup\\\{0\}') -and ("$($texts.en.wizard_moved)" -match 'setup\\\{0\}'))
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
  foreach ($name in '00_wizard.ps1', '00_wizard_steps.ps1', '09_build_record.ps1', '22_client_fire_pe.ps1', '22_client_fire_dll.ps1', '23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1', '09_build_bots.ps1', '10_server_rules.ps1', '10_rules_keep.ps1', '00_wizard.bat', '23_update.bat', '23_update_undo.bat') {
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
  Check 'the smoke test of the real wizard: SMOKE TEST OK (8 steps, ru + en, the buttons checked), exit code 0' (($smoke.Code -eq 0) -and ($smokeLine -match '^SMOKE TEST OK: 8 steps, languages ru \+ en, [1-9]\d* buttons checked at two sizes of the window$'))
  Check 'the smoke test does not ask the main repository: RemoteAt is set before the first Update-L2View' ($wizardText -match "if \(\`$SmokeTest\) \{ \`$script:RemoteAt = Get-Date \}\r?\n  Update-L2View")
  # Spoiled copy: the strip of buttons keeps its old fixed height - the smoke test must name the cut buttons and exit 1.
  $smokeSetup = Join-Path $Work 'smoke\setup'
  New-Item -ItemType Directory -Force -Path $smokeSetup | Out-Null
  foreach ($name in '00_wizard_steps.ps1', '09_build_record.ps1', '22_client_fire_pe.ps1', '19_find_mariadb.ps1', '00_wizard_text.json') { Copy-Item -LiteralPath (Join-Path $Setup $name) -Destination $smokeSetup }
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
      @{ Got = $updateLabels; Want = $wantLabels }
    }
    Check "the worst set of step 8 ($code): '$($worstLabels.Got -join "' | '")'" ((($worstLabels.Got -join '|') -ceq ($worstLabels.Want -join '|')) -and ($worstLabels.Got.Count -eq 4))
  }
  # Spoiled copy: the old columns 170 / 168 - "stage . Needs you" in Russian does not fit, the smoke test must say so.
  $columnLines = "[void]`$list.Columns.Add('', 140)`r`n[void]`$list.Columns.Add('', 198)"
  Check 'spoil: the column widths 140 / 198 are there' $wizardBody.Contains($columnLines)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard.ps1'), $wizardBody.Replace($columnLines, "[void]`$list.Columns.Add('', 170)`r`n[void]`$list.Columns.Add('', 168)"), $Utf8)
  $narrowSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Check 'spoil caught: the old state column (168 px) - SMOKE TEST FAILED: cut list text ... column 1 168 px; ru ..., exit code 1' (($narrowSmoke.Code -eq 1) -and ("$($narrowSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut list text '.+' \(\d+ px, column 1 168 px; ru, \d+x\d+\)") -and (-not ("$($narrowSmoke.Out)" -match 'SMOKE TEST OK')))
  # Spoiled copy: the old smallest window 860 x 560 - the worst set of step 8 in Russian (4 rows) reaches the log.
  $minLine = '$form.MinimumSize = New-Object System.Drawing.Size(860, 600)'
  Check 'spoil: the smallest window 860 x 600 is there' $wizardBody.Contains($minLine)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard.ps1'), $wizardBody.Replace($minLine, '$form.MinimumSize = New-Object System.Drawing.Size(860, 560)'), $Utf8)
  $lowSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Check 'spoil caught: the smallest window 860 x 560 - SMOKE TEST FAILED: ... (ru, 860x560), exit code 1' (($lowSmoke.Code -eq 1) -and ("$($lowSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: (the buttons reach the log|hidden button '[^']+') \(ru, 860x560\)") -and (-not ("$($lowSmoke.Out)" -match 'SMOKE TEST OK')))
  # Spoiled copy: the title on the right always with "now" - a blocked "stage . Needs you" in Russian is cut at the smallest window.
  $stepsBody = [IO.File]::ReadAllText($Steps)
  $headLine = "  if (`$step.StateText -and (`$step.Status -in 'blocked', 'fix')) { return ""`$(`$step.Title) - `$(`$step.StateText)"" }`r`n"
  Check 'spoil: the blocked / fix line of Get-L2StepHeading is there' $stepsBody.Contains($headLine)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard.ps1'), $wizardBody, $Utf8)
  [IO.File]::WriteAllText((Join-Path $smokeSetup '00_wizard_steps.ps1'), $stepsBody.Replace($headLine, ''), $Utf8)
  $nowSmoke = Invoke-Smoke (Join-Path $smokeSetup '00_wizard.ps1')
  Copy-Item -LiteralPath $Steps -Destination $smokeSetup -Force
  Check 'spoil caught: the title on the right always with upd_title_now - SMOKE TEST FAILED: cut title ... (ru, 860x600), exit code 1' (($nowSmoke.Code -eq 1) -and ("$($nowSmoke.Out)" -match "(?m)^SMOKE TEST FAILED: cut title '.+' \(\d+ px, the title \d+ px; ru, 860x600\)") -and (-not ("$($nowSmoke.Out)" -match 'SMOKE TEST OK')))
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -eq 0) { "ALL OK, $($script:Checks)" } else { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
