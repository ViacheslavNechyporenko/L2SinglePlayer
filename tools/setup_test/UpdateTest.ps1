# Checks step 23 (setup\23_update.ps1 + its engine setup\23_update_tree.ps1, ADR-0010 "snapshot -> switch -> check") and the locks of
# steps 23 / 09 on temporary git repositories - the real project folder, its .git and the real main repository are not touched.
#  - a bare "main repository" with main / stage / dev (dev has no setup/23_update.ps1) in a temporary folder; the step (the real files,
#    committed into the temporary branches) runs in its own powershell through a wrapper with -RepoUrl of the bare repository;
#  - the wrapper answers the step's question to Windows about running java servers, makes Start-Sleep instant and acts on lines of the
#    log (Add-Content): release, hold:<path>, write:<path>|<text>, die ([Environment]::Exit(99)) - no test waits for time;
#  - "as it was" = a hash of every file of the folder but .git, backup\ and setup\logs\;
#  - the scenarios of the reviews (ADR-0010 sections 3-10): update, undo, stops, files in the way, ZIP installs, held files, runs killed
#    at every stage, links, renames by case, tx.txt, the locks, Cyrillic names, worktrees, a static check of the step's git commands;
#  - owner's quiz 03.12: a file already of the target or different only in line endings is not a local change (an old git copy with
#    a CRLF ZIP of the target over it, CRLF only, undo, a real edit beside them, missing files, a binary file); each scenario also runs
#    a spoiled copy of the engine (setup\23_spoil.ps1, untracked in the temporary folder) that the check must catch.
# The wizard, its texts and the .bat files: tools\setup_test\UpdateWizardTest.ps1.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\UpdateTest.ps1
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$Work = Join-Path $env:TEMP ("l2updatetest_" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$script:Checks = 0
$script:Failed = 0
function Check { param($title, [bool]$ok) $script:Checks++; if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" } }
# The body of a function of a script file as a script block (the function must declare its parameters with param()).
function Get-Body {
  param($scriptFile, $functionName)
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }
  $fn = $ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1
  if (-not $fn) { throw "No function $functionName in $scriptFile" }
  return $fn.Body.GetScriptBlock()
}

$Step23 = Join-Path $Root 'setup\23_update.ps1'
$Engine = Join-Path $Root 'setup\23_update_tree.ps1'
$Restore = Join-Path $Root 'setup\23_update_restore.ps1'
$Utf8 = New-Object Text.UTF8Encoding($false)
foreach ($fn in 'Invoke-L2Git', 'Split-L2Zero') { Set-Item "function:$fn" (Get-Body $Engine $fn) }
Set-Item function:Read-L2Manifest (Get-Body $Restore 'Read-L2Manifest')
foreach ($fn in 'Enter-L2StepLock', 'Test-L2StepLock') { Set-Item "function:$fn" (Get-Body $Step23 $fn) }

function Invoke-TestGit {
  param($dir, [string[]]$gitArgs)
  $res = Invoke-L2Git $dir $gitArgs; if ($res.Code -ne 0) { throw "git $($gitArgs -join ' ') in $dir failed: $($res.Err)" }; return $res.Out.Trim()
}
function Write-TestFile { param($dir, $rel, $text) $path = Join-Path $dir $rel; [void][IO.Directory]::CreateDirectory((Split-Path -Parent $path)); [IO.File]::WriteAllText($path, $text, $Utf8) }
function Read-TestFile { param($dir, $rel) $path = Join-Path $dir $rel; if (Test-Path -LiteralPath $path -PathType Leaf) { return [IO.File]::ReadAllText($path).Trim() }; return $null }
function Test-TestFile { param($dir, $rel) return (Test-Path -LiteralPath (Join-Path $dir $rel) -PathType Leaf) }
function Save-TestCommit {
  param($dir, $message)
  Invoke-TestGit $dir @('add', '-A') | Out-Null
  Invoke-TestGit $dir @('-c', 'user.name=L2 Test', '-c', 'user.email=test@example.invalid', 'commit', '-q', '-m', $message) | Out-Null; return (Invoke-TestGit $dir @('rev-parse', 'HEAD'))
}
function Get-Head { param($dir) return (Invoke-TestGit $dir @('rev-parse', 'HEAD')) }
function Get-Branch { param($dir) return (Invoke-TestGit $dir @('symbolic-ref', '--short', 'HEAD')) }
function Test-Clean { param($dir) return ('' -eq (Invoke-TestGit $dir @('status', '--porcelain', '--untracked-files=no'))) }
# "As it was": every file of the folder but .git, backup\ and setup\logs\ - its path and SHA-256.
function Get-TreeHash {
  param($dir)
  $full = (Resolve-Path -LiteralPath $dir).ProviderPath.TrimEnd('\')
  $rows = foreach ($file in @(Get-ChildItem -LiteralPath $full -Recurse -Force -File)) {
    $rel = $file.FullName.Substring($full.Length + 1)
    if (($rel -match '^(\.git|backup)(\\|$)') -or ($rel -match '^setup\\logs\\')) { continue }
    "$rel|$((Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash)"
  }
  $joined = (@($rows) | Sort-Object) -join "`n"
  $sha = [Security.Cryptography.SHA256]::Create()
  return [BitConverter]::ToString($sha.ComputeHash($Utf8.GetBytes($joined)))
}

# The wrapper: a run of a step in its own powershell, with the stubs and the log-line actions (rules file: pattern TAB nth TAB action).
$Wrapper = Join-Path $Work 'run23.ps1'
[IO.File]::WriteAllText($Wrapper, @'
param([string]$StepFile, [string]$RepoUrl = '', [string]$Branch = '', [switch]$Undo, [switch]$ServerUp, [switch]$Build, [string]$Rules = '',
  [switch]$AutoCrlf, [switch]$NoAutoCrlf, [int]$ExtraMax = 0, [switch]$Plain)
$global:FakeServer = [bool]$ServerUp
$global:Proj = Split-Path -Parent (Split-Path -Parent $StepFile)
$global:Holds = @()
$global:RuleList = @()
if ($Rules -and (Test-Path -LiteralPath $Rules)) {
  foreach ($row in [IO.File]::ReadAllLines($Rules)) {
    $cells = $row.Split([char]9)
    if ($cells.Count -ge 3) { $global:RuleList += [pscustomobject]@{ Pattern = $cells[0]; Nth = [int]$cells[1]; Action = $cells[2]; Seen = 0 } }
  }
}
if ($AutoCrlf) { $env:GIT_CONFIG_COUNT = '1'; $env:GIT_CONFIG_KEY_0 = 'core.autocrlf'; $env:GIT_CONFIG_VALUE_0 = 'true' }
if ($NoAutoCrlf) { $env:GIT_CONFIG_COUNT = '1'; $env:GIT_CONFIG_KEY_0 = 'core.autocrlf'; $env:GIT_CONFIG_VALUE_0 = 'false' }
function global:Get-CimInstance { if ($global:FakeServer) { [pscustomobject]@{ ProcessId = 4242; CommandLine = 'java -jar ../libs/GameServer.jar' } } }
function global:Start-Sleep { }
function global:Add-Content {
  [CmdletBinding()] param([string[]]$Path, [string[]]$LiteralPath, [object[]]$Value, [string]$Encoding = 'UTF8')
  if ($LiteralPath) { Microsoft.PowerShell.Management\Add-Content -LiteralPath $LiteralPath -Value $Value -Encoding $Encoding }
  else { Microsoft.PowerShell.Management\Add-Content -Path $Path -Value $Value -Encoding $Encoding }
  $said = "$Value"
  foreach ($rule in $global:RuleList) {
    if ($said -notmatch $rule.Pattern) { continue }
    $rule.Seen++
    if ($rule.Seen -ne $rule.Nth) { continue }
    $act = $rule.Action
    if ($act -eq 'die') { [Environment]::Exit(99) }
    elseif ($act -eq 'release') { foreach ($handle in $global:Holds) { $handle.Dispose() }; $global:Holds = @() }
    elseif ($act.StartsWith('hold:')) {
      $target = Join-Path $global:Proj $act.Substring(5)
      if ($target -match '\*') { $target = @(Resolve-Path -Path $target -ErrorAction SilentlyContinue | ForEach-Object { $_.ProviderPath }) | Select-Object -First 1 }
      if ($target -and (Test-Path -LiteralPath $target)) { $global:Holds += New-Object IO.FileStream($target, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read) }
    } elseif ($act.StartsWith('write:')) {
      $pair = $act.Substring(6).Split([char[]]'|', 2)
      [IO.File]::WriteAllText((Join-Path $global:Proj $pair[0]), $pair[1])
    }
  }
}
if ($Plain) { & $StepFile; exit $LASTEXITCODE }
$splat = @{ RepoUrl = $RepoUrl }
if (-not $Build) { $splat.SkipBuild = $true }
if ($ExtraMax -gt 0) { $splat.ExtraMaxFiles = $ExtraMax }
if ($Undo) { $splat.Undo = $true } else { $splat.Branch = $Branch }
& $StepFile @splat
'@, $Utf8)
$script:RuleNo = 0
# Step 23 of a project folder; returns the text of its log. $Rules: strings "pattern`tnth`taction".
function Invoke-Step23 {
  param($proj, [string[]]$stepArgs, $url = $Bare, [switch]$KeepLog, [string[]]$Rules = @(), [switch]$Plain, $StepFile = '', $LogName = '23_update.log')
  $logFile = Join-Path $proj "setup\logs\$LogName"
  if (-not $KeepLog) { Remove-Item -LiteralPath $logFile -Force -ErrorAction SilentlyContinue }
  $script:RuleNo++
  $ruleFile = Join-Path $Work "rules_$($script:RuleNo).txt"
  [IO.File]::WriteAllLines($ruleFile, [string[]]@($Rules), $Utf8)
  if (-not $StepFile) { $StepFile = Join-Path $proj 'setup\23_update.ps1' }
  $extra = @('-Rules', $ruleFile)
  if ($Plain) { $extra += '-Plain' } else { $extra += @('-RepoUrl', $url) }
  $keep = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $null = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $Wrapper -StepFile $StepFile @extra @stepArgs 2>&1 | Out-String
  $ErrorActionPreference = $keep
  if (-not (Test-Path -LiteralPath $logFile)) { return '' }
  return [IO.File]::ReadAllText($logFile)
}
function Get-LastLine { param($text) return (("$text" -split "`r?`n") | Where-Object { $_.Trim() } | Select-Object -Last 1) }
function New-Project {
  param($name, $sha, $from = $Bare)
  $proj = Join-Path $Work $name
  Invoke-TestGit $null @('clone', '-q', $from, $proj) | Out-Null; Invoke-TestGit $proj @('checkout', '-q', '-B', 'main', $sha) | Out-Null; return $proj
}
function New-ZipProject { param($name) $proj = Join-Path $Work $name; Expand-Archive -LiteralPath $ZipFile -DestinationPath $proj; return $proj }
# A git copy with core.autocrlf=false in its own config: the files on the disk are the blobs byte for byte, whatever this PC says.
function New-ProjectLf {
  param($name, $sha, $from = $Bare)
  $proj = Join-Path $Work $name
  Invoke-TestGit $null @('clone', '-q', '-c', 'core.autocrlf=false', $from, $proj) | Out-Null; Invoke-TestGit $proj @('checkout', '-q', '-B', 'main', $sha) | Out-Null; return $proj
}
# A spoiled copy of the step beside the real one, untracked: setup\23_spoil.ps1 with its engine setup\23_spoil_tree.ps1 (the engine
# text with $old replaced by $new). $null when $old (or the engine line of the step) is not there - the spoil did not apply.
function New-SpoiledStep {
  param($proj, $old, $new)
  $engineText = [IO.File]::ReadAllText($Engine)
  $stepText = [IO.File]::ReadAllText($Step23)
  $anchor = "Join-Path `$PSScriptRoot '23_update_tree.ps1'"
  if ((-not $engineText.Contains($old)) -or (-not $stepText.Contains($anchor))) { return $null }
  [IO.File]::WriteAllText((Join-Path $proj 'setup\23_spoil_tree.ps1'), $engineText.Replace($old, $new), $Utf8)
  $spoiledStep = Join-Path $proj 'setup\23_spoil.ps1'
  [IO.File]::WriteAllText($spoiledStep, $stepText.Replace($anchor, "Join-Path `$PSScriptRoot '23_spoil_tree.ps1'"), $Utf8)
  return $spoiledStep
}
function Lock-TestRead { param($path) return (New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)) }
function Lock-TestFile { param($path) [void][IO.Directory]::CreateDirectory((Split-Path -Parent $path)); return (New-Object IO.FileStream($path, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)) }
function Get-Backup {
  param($proj, $kind = 'update')
  return (Get-ChildItem -LiteralPath (Join-Path $proj 'backup') -Directory -Filter "${kind}_*" -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1)
}
function Get-Before {
  param($proj)
  $file = Join-Path $proj 'setup\logs\23_update_before.txt'; if (-not (Test-Path -LiteralPath $file)) { return $null }
  $before = @{}; foreach ($row in [IO.File]::ReadAllLines($file)) { if ($row -match '^([a-z_]+)=(.*)$') { $before[$Matches[1]] = $Matches[2] } }; return $before
}
function Test-Pending { param($proj) return (Test-Path -LiteralPath (Join-Path $proj 'setup\logs\23_update_pending.txt')) }
# Finding 11: every file of files\ has its "moved" line in manifest.txt and its line in the end of the log; the numbers match.
function Test-Manifest {
  param($bkDir, $logText)
  $moved = @(Read-L2Manifest (Join-Path $bkDir 'manifest.txt') | Where-Object { $_.Kind -eq 'moved' })
  $filesDir = Join-Path $bkDir 'files'; $inFiles = @()
  if (Test-Path -LiteralPath $filesDir) { $inFiles = @(Get-ChildItem -LiteralPath $filesDir -Recurse -Force -File | ForEach-Object { $_.FullName.Substring($filesDir.Length + 1) -replace '\\', '/' }) }
  $names = @($moved | ForEach-Object { $_.Path })
  $everyFile = -not ($inFiles | Where-Object { $names -notcontains $_ })
  $everyLine = -not ($moved | Where-Object { -not $logText.Contains("  moved ($($_.Reason)): $($_.Path)") })
  $count = [regex]::Match($logText, 'Moved to backup\\[^\r\n]*\\files: (\d+)')
  return ($everyFile -and $everyLine -and ($inFiles.Count -eq $moved.Count) -and $count.Success -and ([int]$count.Groups[1].Value -eq $moved.Count))
}
function Test-NoNotChanged { param([string[]]$texts) return (-not ($texts | Where-Object { $_ -match 'not changed' })) }

try {
  # ------------------------------------------------------------ the main repository
  $Cyr = [string][char]0x041C + [char]0x043E + [char]0x0439
  $CyrDoc = "docs/$Cyr file.txt"
  $Fake09 = @'
$log = Join-Path $PSScriptRoot 'logs\09_build_bots.log'
New-Item -ItemType Directory -Force -Path (Split-Path $log) | Out-Null
$seen = ''
try { $s = New-Object IO.FileStream((Join-Path $PSScriptRoot 'logs\23_update.lock'), 'Open', 'Read', 'ReadWrite'); $r = New-Object IO.StreamReader($s); $seen = $r.ReadToEnd().Trim(); $r.Dispose() } catch { }
[IO.File]::WriteAllText((Join-Path $PSScriptRoot 'logs\fake09_token.txt'), "$env:L2SP_UPDATE_TOKEN|$seen")
if (Test-Path (Join-Path $PSScriptRoot 'logs\fake09_fail.txt')) { Set-Content -Path $log -Value 'SETUP 09 FAILED: fake build'; exit 1 }
Set-Content -Path $log -Value 'SETUP 09 FINISHED'
'@
  $seed = Join-Path $Work 'seed'
  Invoke-TestGit $null @('init', '-q', $seed) | Out-Null
  Invoke-TestGit $seed @('symbolic-ref', 'HEAD', 'refs/heads/main') | Out-Null
  New-Item -ItemType Directory -Force -Path (Join-Path $seed 'setup') | Out-Null
  foreach ($partFile in $Step23, $Engine, $Restore) { Copy-Item -LiteralPath $partFile -Destination (Join-Path $seed "setup\$(Split-Path -Leaf $partFile)") }
  $seedV1 = [ordered]@{ '.gitignore' = "/backup/`n**/logs/`nserver/`n*.tmp`n/ign`n"; 'README.txt' = 'v1'; 'old.txt' = 'old'; 'src/aibots/AiBot.java' = "class AiBot {`n  int v = 1;`n}`n"
    'kb/l2db_quests.json' = '{"quests": 1}'; $CyrDoc = 'cyr v1'; 'setup/09_build_bots.ps1' = $Fake09 }
  foreach ($rel in $seedV1.Keys) { Write-TestFile $seed $rel $seedV1[$rel] }
  $v1 = Save-TestCommit $seed 'v1'
  Remove-Item -LiteralPath (Join-Path $seed 'old.txt')
  $seedV2 = [ordered]@{ '.gitignore' = "/backup/`n**/logs/`nserver/`n*.tmp`n/ign`nlocal.cfg`n"; 'README.txt' = 'v2'; 'new.txt' = 'new'; 'src/aibots/AiNew.java' = 'class AiNew { }'
    'docs/guide.txt' = 'guide v2'; $CyrDoc = 'cyr v2'; 'foo/bar.txt' = 'bar of the branch'; 'baz' = 'baz of the branch'; 'ign/file.txt' = 'ign of the branch' }
  foreach ($rel in $seedV2.Keys) { Write-TestFile $seed $rel $seedV2[$rel] }
  Invoke-TestGit $seed @('add', '-f', 'ign/file.txt') | Out-Null
  $v2 = Save-TestCommit $seed 'v2'
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'stage') | Out-Null; Write-TestFile $seed 'stage.txt' 'stage'; $stageSha = Save-TestCommit $seed 'stage'
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'dev', $v1) | Out-Null; Remove-Item -LiteralPath (Join-Path $seed 'setup\23_update.ps1')
  Write-TestFile $seed 'dev.txt' 'dev'; $null = Save-TestCommit $seed 'dev'
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'noignore', $v2) | Out-Null; Invoke-TestGit $seed @('rm', '-q', '.gitignore') | Out-Null
  $noIgnore = Save-TestCommit $seed 'no .gitignore'
  $Bare = Join-Path $Work 'main.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $seed, $Bare) | Out-Null
  $BareNoIgnore = Join-Path $Work 'noignore.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $Bare, $BareNoIgnore) | Out-Null
  Invoke-TestGit $seed @('push', '-q', '--force', $BareNoIgnore, "${noIgnore}:refs/heads/main") | Out-Null
  # A version that renames only by case: the file old.txt -> Old.txt and the folder docs -> Docs (the bytes the same).
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'caserename', $v1) | Out-Null
  Invoke-TestGit $seed @('mv', 'old.txt', 'Old.txt') | Out-Null
  Invoke-TestGit $seed @('mv', 'docs', 'docs_tmp') | Out-Null
  Invoke-TestGit $seed @('mv', 'docs_tmp', 'Docs') | Out-Null
  $vCase = Save-TestCommit $seed 'rename by case'
  $BareCase = Join-Path $Work 'case.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $Bare, $BareCase) | Out-Null
  Invoke-TestGit $seed @('push', '-q', '--force', $BareCase, "${vCase}:refs/heads/main") | Out-Null
  # The ZIP of v1 with LF line ends (as GitHub makes it), whatever core.autocrlf of this PC says.
  $ZipFile = Join-Path $Work 'v1.zip'
  Invoke-TestGit $seed @('-c', 'core.autocrlf=false', 'archive', '--format=zip', '-o', $ZipFile, $v1) | Out-Null

  "== git install: update of the own branch (names with Cyrillic letters and spaces, finding 11)"
  $p1 = New-Project 'p 1' $v1
  Write-TestFile $p1 'src/aibots/AiConflict.java' 'class AiConflict { }'
  Write-TestFile $p1 "src/aibots/$Cyr Ai.java" 'class Cyr { }'
  Write-TestFile $p1 'docs/guide.txt' 'my guide'
  Write-TestFile $p1 'server/game/data/aibots/memory/bot.json' '{}'
  $log = Invoke-Step23 $p1 @('-Branch', 'main')
  $bk = Get-Backup $p1
  Check 'update main: SETUP 23 FINISHED is the last line' ((Get-LastLine $log) -match '^SETUP 23 FINISHED')
  Check 'update main: HEAD is the tip of main, on branch main, tracked files clean' (((Get-Head $p1) -eq $v2) -and ((Get-Branch $p1) -eq 'main') -and (Test-Clean $p1))
  Check 'update main: README, new.txt, AiNew.java and the Cyrillic file of the new version' (((Read-TestFile $p1 'README.txt') -eq 'v2') -and ((Read-TestFile $p1 'new.txt') -eq 'new') -and (Test-TestFile $p1 'src\aibots\AiNew.java') -and ((Read-TestFile $p1 $CyrDoc) -eq 'cyr v2'))
  Check 'update main: old.txt (removed by the version) left the folder for files\' ((-not (Test-TestFile $p1 'old.txt')) -and ((Read-TestFile $bk.FullName 'files\old.txt') -eq 'old'))
  Check 'update main: the stray src files (one with a Cyrillic name) are in files\' (((Read-TestFile $bk.FullName 'files\src\aibots\AiConflict.java') -eq 'class AiConflict { }') -and ((Read-TestFile $bk.FullName "files\src\aibots\$Cyr Ai.java") -eq 'class Cyr { }') -and (-not (Test-TestFile $p1 'src\aibots\AiConflict.java')))
  Check 'update main: the untracked docs\guide.txt the version has - in files\, the file of the version in place' (((Read-TestFile $p1 'docs/guide.txt') -eq 'guide v2') -and ((Read-TestFile $bk.FullName 'files\docs\guide.txt') -eq 'my guide'))
  Check 'update main: the bots data copied to aibots_data, the data itself stays' ((Test-TestFile $bk.FullName 'aibots_data\memory\bot.json') -and (Test-TestFile $p1 'server\game\data\aibots\memory\bot.json'))
  $before = Get-Before $p1
  Check 'update main: the record - branch main, commit v1, its backup, target main, after v2' ($before -and ($before.branch -eq 'main') -and ($before.commit -eq $v1) -and ($before.backup -eq "backup\$($bk.Name)") -and ($before.target -eq 'main') -and ($before.after -eq $v2) -and $before.time)
  Check 'update main: no pointer, no new\, no temporary index, tx.txt state=done' ((-not (Test-Pending $p1)) -and (-not (Test-Path -LiteralPath (Join-Path $bk.FullName 'new'))) -and (-not (Test-Path -LiteralPath (Join-Path $p1 '.git\l2sp_update_index'))) -and ((Get-Content -LiteralPath (Join-Path $bk.FullName 'tx.txt')) -contains 'state=done'))
  Check 'finding 11: every file of files\ is in manifest.txt and in the end of the log, the numbers match' (Test-Manifest $bk.FullName $log)
  Check 'update main: the log has the stages and the commit count; the remote origin is untouched' (($log -match '== Snapshot and switch') -and ($log -match '== Check ==') -and ($log -match '== Record ==') -and ($log -match 'commits new to this folder: 1;') -and ((Invoke-TestGit $p1 @('remote')) -eq 'origin'))

  "== up to date"
  Write-TestFile $p1 'kb/l2db_quests.json' '{"quests": 99}'
  $log = Invoke-Step23 $p1 @('-Branch', 'main')
  Check 'up to date with kb\l2db_quests.json rewritten by step 12: FINISHED, Already up to date' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($log -match 'Already up to date'))
  Check 'up to date: kb\l2db_quests.json is not touched, no second backup, the record stays' (((Read-TestFile $p1 'kb/l2db_quests.json') -eq '{"quests": 99}') -and (@(Get-ChildItem -LiteralPath (Join-Path $p1 'backup') -Directory).Count -eq 1) -and ((Get-Before $p1).commit -eq $v1))
  Invoke-TestGit $p1 @('checkout', '-q', '--', 'kb/l2db_quests.json') | Out-Null

  "== undo (git) - finding 1: an untracked old.txt on a path of the old version"
  Write-TestFile $p1 'old.txt' 'mine, made after the update'
  $log = Invoke-Step23 $p1 @('-Undo')
  $ubk = Get-Backup $p1 'undo'
  Check 'undo: SETUP 23 UNDO FINISHED at the first run' ((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED')
  Check 'undo: HEAD v1 on main, tracked files clean, README v1, new.txt gone' (((Get-Head $p1) -eq $v1) -and ((Get-Branch $p1) -eq 'main') -and (Test-Clean $p1) -and ((Read-TestFile $p1 'README.txt') -eq 'v1') -and (-not (Test-TestFile $p1 'new.txt')))
  Check 'finding 1: the untracked old.txt is in backup\undo_*\files, old.txt of v1 in place' ($ubk -and ((Read-TestFile $ubk.FullName 'files\old.txt') -eq 'mine, made after the update') -and ((Read-TestFile $p1 'old.txt') -eq 'old'))
  Check 'undo: the record is removed; the log names the bots data copy and the files the update moved away' ((-not (Get-Before $p1)) -and ($log -match 'NOT put back by itself.*aibots_data') -and ($log -match 'Files moved away by the update are not put back'))
  Check 'undo: finding 11 for the undo snapshot' (Test-Manifest $ubk.FullName $log)
  $log = Invoke-Step23 $p1 @('-Undo')
  Check 'undo without a record: SETUP 23 UNDO FAILED: Nothing to undo' ((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: Nothing to undo')
  $hintLogs = @{ h_upd_nothing = $log }

  "== switch to another branch and back"
  $log = Invoke-Step23 $p1 @('-Branch', 'stage')
  Check 'switch to stage: FINISHED, on stage at its tip, stage.txt there; the log says main -> stage' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Branch $p1) -eq 'stage') -and ((Get-Head $p1) -eq $stageSha) -and ((Read-TestFile $p1 'stage.txt') -eq 'stage') -and ($log -match "Updated: main $($v1.Substring(0, 7)) -> stage $($stageSha.Substring(0, 7))"))
  $log = Invoke-Step23 $p1 @('-Undo')
  Check 'undo of the switch: back on main at v1' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ((Get-Branch $p1) -eq 'main') -and ((Get-Head $p1) -eq $v1))

  "== a setup step rewrote its file, a new version"
  $q3 = New-Project 'q3' $v1
  Write-TestFile $q3 'kb/l2db_quests.json' '{"quests": 77}'
  $log = Invoke-Step23 $q3 @('-Branch', 'main')
  $bk = Get-Backup $q3
  Check 'kb\l2db_quests.json rewritten by step 12: not a stop, its copy in files\, the file of the version, run step 12 again' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Read-TestFile $bk.FullName 'files\kb\l2db_quests.json') -eq '{"quests": 77}') -and ((Read-TestFile $q3 'kb/l2db_quests.json') -eq '{"quests": 1}') -and ($log -match 'kb\\l2db_quests\.json was rewritten by step 12 - its copy is in backup\\update_\S+\\files; run step 12 again after the update\.'))
  Write-TestFile $q3 'README.txt' 'edited after the update'
  $log = Invoke-Step23 $q3 @('-Undo')
  Check 'undo with an edited README: UNDO FAILED: Local changes, no advice to commit, HEAD v2' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: Local changes in tracked files') -and (-not ($log -match '(?i)commit them')) -and ((Get-Head $q3) -eq $v2))
  $hintLogs.h_upd_local_undo = $log

  "== stops that change nothing"
  $p2 = New-Project 'p2' $v1
  Write-TestFile $p2 'README.txt' 'my edit'
  $log = Invoke-Step23 $p2 @('-Branch', 'main')
  Check 'local change: FAILED: Local changes, README.txt listed, HEAD and the edit the same, no record, no backup' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files') -and ($log -match '(?m)^\s+M README\.txt') -and ((Get-Head $p2) -eq $v1) -and ((Read-TestFile $p2 'README.txt') -eq 'my edit') -and (-not (Get-Before $p2)) -and (-not (Test-Path -LiteralPath (Join-Path $p2 'backup'))))
  $hintLogs.h_upd_local = $log
  $p3 = New-Project 'p3' $v2
  Write-TestFile $p3 'mine.txt' 'mine'
  $mine = Save-TestCommit $p3 'my own commit'
  $log = Invoke-Step23 $p3 @('-Branch', 'main')
  Check 'own commits on main: FAILED ... has commits of its own, HEAD the own commit' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local branch main has commits of its own') -and ((Get-Head $p3) -eq $mine))
  $hintLogs.h_upd_own = $log
  $p4 = New-Project 'p4' $v1
  $log = Invoke-Step23 $p4 @('-Branch', 'dev')
  Check 'a branch without setup/23_update.ps1: FAILED, nothing changed' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Branch dev of the main repository has no setup/23_update\.ps1') -and ((Get-Head $p4) -eq $v1) -and (-not (Test-TestFile $p4 'dev.txt')))
  $hintLogs.h_upd_noupd = $log
  $log = Invoke-Step23 $p4 @('-Branch', 'Main')
  Check 'a wrong branch name: FAILED: -Branch must be main, stage or dev' ((Get-LastLine $log) -match '^SETUP 23 FAILED: -Branch must be main, stage or dev')
  $log = Invoke-Step23 $p4 @('-Branch', 'main', '-ServerUp')
  Check 'a running Game server (command line): FAILED: Server is running, nothing downloaded' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Server is running') -and ((Invoke-L2Git $p4 @('rev-parse', '--verify', '-q', 'refs/remotes/l2sp/main')).Code -ne 0))
  $hintLogs.h_running = $log
  $log = Invoke-Step23 $p4 @('-Branch', 'main') (Join-Path $Work 'no_such_repo.git')
  Check 'a failed download: FAILED: Download failed: <what git said>, HEAD the same' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Download failed: .+') -and ((Get-Head $p4) -eq $v1))
  $hintLogs.h_download = $log
  Write-TestFile $p4 'server/libs/LoginServer.jar' 'jar'
  $held = Lock-TestFile (Join-Path $p4 'server\libs\LoginServer.jar')
  try { $log = Invoke-Step23 $p4 @('-Branch', 'main') } finally { $held.Dispose() }
  Check 'a held LoginServer.jar: FAILED: Server is running (server\libs\LoginServer.jar in use)' ((Get-LastLine $log) -match '^SETUP 23 FAILED: Server is running \(server\\libs\\LoginServer\.jar in use')
  $f6 = New-Project 'f6' $v1
  Write-TestFile $f6 'src/aibots/AiStray.java' 'class AiStray { }'
  $hash0 = Get-TreeHash $f6
  [IO.File]::WriteAllText((Join-Path $f6 '.git\index.lock'), '', $Utf8)
  $log = Invoke-Step23 $f6 @('-Branch', 'main')
  Remove-Item -LiteralPath (Join-Path $f6 '.git\index.lock') -Force
  Check 'finding 9: .git\index.lock - FAILED before any change: Another git program ... not changed (legal here)' ((Get-LastLine $log) -match '^SETUP 23 FAILED: Another git program works in the project folder .*The project files are not changed')
  $hintLogs.h_upd_gitlock = $log
  Check 'index.lock: the tree as it was, HEAD v1, no backup, no pointer' (((Get-TreeHash $f6) -eq $hash0) -and ((Get-Head $f6) -eq $v1) -and (-not (Test-Path -LiteralPath (Join-Path $f6 'backup'))) -and (-not (Test-Pending $f6)))
  $log = Invoke-Step23 $f6 @('-Branch', 'main')
  Check 'up to date after the update with a leftover in src: the leftover moves away, the record stays' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $f6) -eq $v2))
  $recordText = [IO.File]::ReadAllText((Join-Path $f6 'setup\logs\23_update_before.txt'))
  Write-TestFile $f6 'src/aibots/AiStray2.java' 'class AiStray2 { }'
  $log = Invoke-Step23 $f6 @('-Branch', 'main')
  Check 'only leftovers: FINISHED, the leftover in files\ of a new backup, no Undo line, the record the same' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($log -match 'Already up to date; the leftovers moved') -and (-not ($log -match 'Undo: setup')) -and (-not (Test-TestFile $f6 'src\aibots\AiStray2.java')) -and ([IO.File]::ReadAllText((Join-Path $f6 'setup\logs\23_update_before.txt')) -eq $recordText))

  $pl = New-Project 'pl' $v1
  Write-TestFile $pl 'setup/logs/23_update_pending.txt' "backup=backup\update_gone`r`nop=rollback`r`n"
  $log = Invoke-Step23 $pl @('-Branch', 'main')
  Check 'a pointer without its backup folder: FAILED ... Delete setup\logs\23_update_pending.txt ...; HEAD v1' (((Get-LastLine $log) -match '^SETUP 23 FAILED: The last run stopped in the middle, but its backup backup\\update_gone is missing.*Delete setup\\logs\\23_update_pending\.txt') -and ((Get-Head $pl) -eq $v1) -and (Test-Pending $pl))
  $hintLogs.h_upd_pending_lost = $log
  $po = New-Project 'po' $v2
  Write-TestFile $po 'setup/logs/23_update_before.txt' "branch=none`r`ncommit=none`r`ntime=2026-12-02 10:00:00`r`nbackup=backup\update_old`r`ntarget=main`r`nafter=$v2`r`n"
  Write-TestFile $po 'backup/update_old/copied.txt' 'README.txt'
  $log = Invoke-Step23 $po @('-Undo')
  Check 'a ZIP record of the older step (no manifest.txt): UNDO FAILED ... has no manifest.txt ... Nothing was changed; HEAD v2' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: The backup of the update \(backup\\update_old\) has no manifest\.txt.*Nothing was changed\.$') -and ((Get-Head $po) -eq $v2) -and (Get-Before $po))
  $hintLogs.h_upd_oldbackup = $log

  "== a rewritten branch, own commits only when no remote has them"
  $Bare2 = Join-Path $Work 'rewrite.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $Bare, $Bare2) | Out-Null
  $r1 = New-Project 'r1' $v1
  $r2 = New-Project 'r2' $v1
  $null = Invoke-Step23 $r1 @('-Branch', 'main') $Bare2
  $null = Invoke-Step23 $r2 @('-Branch', 'main') $Bare2
  Write-TestFile $r2 'mine.txt' 'mine on the old tip'
  $mineOld = Save-TestCommit $r2 'my commit on the old tip'
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'rewrite', $v1) | Out-Null
  Write-TestFile $seed 'rewritten.txt' 'rewritten'
  $v2b = Save-TestCommit $seed 'v2 rewritten'
  Invoke-TestGit $seed @('push', '-q', '--force', $Bare2, "${v2b}:refs/heads/main") | Out-Null
  $log = Invoke-Step23 $r1 @('-Branch', 'main') $Bare2
  Check 'rewritten branch: FINISHED at the new tip; the log says 1 old commits are not in it any more' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $r1) -eq $v2b) -and ($log -match 'was rewritten: 1 old commits are not in it any more'))
  $log = Invoke-Step23 $r2 @('-Branch', 'main') $Bare2
  Check 'rewritten branch + an own commit on the old tip: FAILED ... commits of its own, HEAD the own commit' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local branch main has commits of its own') -and ((Get-Head $r2) -eq $mineOld))
  $Bare3 = Join-Path $Work 'other.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $Bare, $Bare3) | Out-Null
  $q4a = New-Project 'q4a' $v2 $Bare3
  $q4b = New-Project 'q4b' $v2 $Bare3
  Write-TestFile $q4b 'unsent.txt' 'not pushed anywhere'
  $unsent = Save-TestCommit $q4b 'an unsent commit'
  Invoke-TestGit $seed @('push', '-q', '--force', $Bare3, "${v2b}:refs/heads/main") | Out-Null
  $log = Invoke-Step23 $q4a @('-Branch', 'main') $Bare3
  Check 'own commits by --remotes: the old commit is on origin - the update goes, the log says so' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $q4a) -eq $v2b) -and ($log -match 'Local branch main had 1 commits the main repository has not any more \(they are on other remotes\)'))
  $log = Invoke-Step23 $q4b @('-Branch', 'main') $Bare3
  Check 'an unsent own commit: FAILED ... commits of its own, HEAD the same' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local branch main has commits of its own') -and ((Get-Head $q4b) -eq $unsent))

  "== findings 2 and 7 (git): a file where the version has a folder, a folder where it has a file, ignored files in the way"
  $g7 = New-Project 'g7' $v1
  Write-TestFile $g7 'foo' 'my foo file'
  Write-TestFile $g7 'baz/inner.txt' 'my inner'
  Write-TestFile $g7 'baz/x.tmp' 'my ignored tmp'
  Write-TestFile $g7 'ign' 'my ignored ign'
  $log = Invoke-Step23 $g7 @('-Branch', 'main')
  $bk = Get-Backup $g7
  Check 'in the way (git): FINISHED; foo/bar.txt, the file baz, ign/file.txt of the version in place' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Read-TestFile $g7 'foo/bar.txt') -eq 'bar of the branch') -and ((Read-TestFile $g7 'baz') -eq 'baz of the branch') -and ((Read-TestFile $g7 'ign/file.txt') -eq 'ign of the branch') -and (Test-Clean $g7))
  Check 'in the way (git): the originals in files\ byte for byte (foo, baz\inner.txt, ignored baz\x.tmp and ign)' (((Read-TestFile $bk.FullName 'files\foo') -eq 'my foo file') -and ((Read-TestFile $bk.FullName 'files\baz\inner.txt') -eq 'my inner') -and ((Read-TestFile $bk.FullName 'files\baz\x.tmp') -eq 'my ignored tmp') -and ((Read-TestFile $bk.FullName 'files\ign') -eq 'my ignored ign'))
  $log = Invoke-Step23 $g7 @('-Undo')
  Check 'in the way (git), undo: v1 back, the files of the version gone; the originals stay in the files\ of the update' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ((Get-Head $g7) -eq $v1) -and (Test-Clean $g7) -and (-not (Test-TestFile $g7 'foo\bar.txt')) -and (-not (Test-TestFile $g7 'baz')) -and ((Read-TestFile $bk.FullName 'files\foo') -eq 'my foo file'))

  "== findings 3 and 14: held files"
  $h3 = New-Project 'h3' $v1
  $hash0 = Get-TreeHash $h3
  $held = Lock-TestRead (Join-Path $h3 'README.txt')
  try { $log = Invoke-Step23 $h3 @('-Branch', 'main') } finally { $held.Dispose() }
  Check 'finding 3: held for good - FAILED: Files held by a program: README.txt ... run the update again. ... back as they were' ((Get-LastLine $log) -match '^SETUP 23 FAILED: Files held by a program: README\.txt\. Close the program .* and run the update again\. The project files are back as they were \(\d+ put back, backup: backup\\update_')
  $hintLogs.h_upd_held = $log
  Check 'finding 3: three tries in the log, the tree as it was, HEAD v1, no pointer, no record' (($log -match 'held \(try 3 of 3\)') -and ((Get-TreeHash $h3) -eq $hash0) -and ((Get-Head $h3) -eq $v1) -and (Test-Clean $h3) -and (-not (Test-Pending $h3)) -and (-not (Get-Before $h3)))
  Write-TestFile $h3 'README.txt' 'my edit after the stop'
  $log = Invoke-Step23 $h3 @('-Branch', 'main')
  Check 'finding 3: an edit after the stop - the next run stops on Local changes, the edit is whole' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files') -and ((Read-TestFile $h3 'README.txt') -eq 'my edit after the stop'))
  $h14 = New-Project 'h14' $v1
  $log = Invoke-Step23 $h14 @('-Branch', 'main') -Rules @("== Snapshot and switch`t1`thold:README.txt", "held \(try 1 of 3\)`t1`trelease")
  Check 'finding 14: held, released at "held (try 1 of 3)" - FINISHED, README v2' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($log -match 'held \(try 1 of 3\): README\.txt') -and (-not ($log -match 'held \(try 2 of 3\)')) -and ((Read-TestFile $h14 'README.txt') -eq 'v2') -and (Test-Manifest (Get-Backup $h14).FullName $log))

  "== finding 4: a held file during the undo"
  $hash0 = Get-TreeHash $h14
  $held = Lock-TestRead (Join-Path $h14 'new.txt')
  try { $log = Invoke-Step23 $h14 @('-Undo') } finally { $held.Dispose() }
  Check 'finding 4: UNDO FAILED: Files held by a program: new.txt ... run the undo again ... back as they were' ((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: Files held by a program: new\.txt\. .* and run the undo again\. The project files are back as they were')
  Check 'finding 4: the text has neither "run the update" nor "commit"' (-not ((Get-LastLine $log) -match '(?i)run the update|commit'))
  $heldUndoLog = $log
  Check 'finding 4: HEAD v2, the tree as it was, the record stays' (((Get-Head $h14) -eq $v2) -and ((Get-TreeHash $h14) -eq $hash0) -and ((Get-Before $h14).commit -eq $v1))
  $held = $null
  $log = Invoke-Step23 $h14 @('-Undo') -Rules @("Back to:`t1`thold:setup\logs\23_update_before.txt")
  Check 'finding 16: the record held at the end of the undo - UNDO FAILED ... could not be removed; the undo itself is done' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: the undo is done, but setup\\logs\\23_update_before\.txt could not be removed') -and ((Get-Head $h14) -eq $v1) -and (Get-Before $h14))
  $hintLogs.h_upd_record_held = $log

  "== finding 5: a held file outside src that the version removes"
  $h5 = New-Project 'h5' $v1
  $hash0 = Get-TreeHash $h5
  $held = Lock-TestRead (Join-Path $h5 'old.txt')
  try { $log = Invoke-Step23 $h5 @('-Branch', 'main') } finally { $held.Dispose() }
  Check 'finding 5: not FINISHED, the tree as it was, HEAD v1' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Files held by a program: old\.txt') -and ((Get-TreeHash $h5) -eq $hash0) -and ((Get-Head $h5) -eq $v1))
  $log = Invoke-Step23 $h5 @('-Branch', 'main')
  $bk = Get-Backup $h5
  Check 'finding 5: released - FINISHED, old.txt is not in the folder, it is in files\' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and (-not (Test-TestFile $h5 'old.txt')) -and ((Read-TestFile $bk.FullName 'files\old.txt') -eq 'old'))

  "== finding 8: killed at the k-th '-> backup:' line"
  $d8 = New-Project 'd8' $v1
  Write-TestFile $d8 'src/aibots/AiStray.java' 'class AiStray { }'
  $hash0 = Get-TreeHash $d8
  $log8 = Invoke-Step23 $d8 @('-Branch', 'main') -Rules @("-> backup:`t2`tdie")
  Check 'finding 8: killed - no end line, the pointer is there' ((-not ($log8 -match 'SETUP 23 (FINISHED|FAILED)')) -and (Test-Pending $d8))
  $log = Invoke-Step23 $d8 @('-Undo')
  Check 'finding 8: the undo puts it back only - UNDO FINISHED ... nothing else was undone' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED - the unfinished run is put back; nothing else was undone') -and ($log -match 'The last run stopped in the middle - its files are put back first'))
  Check 'finding 8: the tree as it was, HEAD v1, clean, no pointer, no record; no "not changed" in the logs' (((Get-TreeHash $d8) -eq $hash0) -and ((Get-Head $d8) -eq $v1) -and (Test-Clean $d8) -and (-not (Test-Pending $d8)) -and (-not (Get-Before $d8)) -and (Test-NoNotChanged @($log8, $log)))
  $hintLogs.h_upd_rollback_only = $log

  "== finding 9: killed at '+', '== Leftovers', '== Check', '== Record'"
  $d9a = New-Project 'd9a' $v1
  $logA = Invoke-Step23 $d9a @('-Branch', 'main') -Rules @("^  \+ `t1`tdie")
  $log = Invoke-Step23 $d9a @('-Branch', 'main')
  Check 'killed at "+": the next update puts the run back first, then FINISHED at v2; no "not changed"' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($log -match 'stopped in the middle - its files are put back first') -and ((Get-Head $d9a) -eq $v2) -and (Test-Clean $d9a) -and (Test-NoNotChanged @($logA, $log)))
  $d9b = New-Project 'd9b' $v1
  Write-TestFile $d9b 'src/aibots/AiStray.java' 'class AiStray { }'
  $hash0 = Get-TreeHash $d9b
  $logA = Invoke-Step23 $d9b @('-Branch', 'main') -Rules @("== Leftovers`t1`tdie")
  $log = Invoke-Step23 $d9b @('-Undo')
  Check 'killed at "== Leftovers": the undo puts it back, the tree as it was, HEAD v1' (((Get-LastLine $log) -match 'nothing else was undone') -and ((Get-TreeHash $d9b) -eq $hash0) -and ((Get-Head $d9b) -eq $v1) -and (Test-Clean $d9b) -and (Test-NoNotChanged @($logA, $log)))
  $d9c = New-ZipProject 'd9c'
  $hash0 = Get-TreeHash $d9c
  $logA = Invoke-Step23 $d9c @('-Branch', 'main') -Rules @("== Check ==`t1`tdie")
  Check 'killed at "== Check" (ZIP): the pointer is there, .git too' ((Test-Pending $d9c) -and (Test-Path -LiteralPath (Join-Path $d9c '.git')))
  $log = Invoke-Step23 $d9c @('-Undo')
  Check 'killed at "== Check" (ZIP): the undo puts it back - no .git, the tree as it was' (((Get-LastLine $log) -match 'nothing else was undone') -and (-not (Test-Path -LiteralPath (Join-Path $d9c '.git'))) -and ((Get-TreeHash $d9c) -eq $hash0) -and (Test-NoNotChanged @($logA, $log)))
  $d9d = New-Project 'd9d' $v1
  $hash0 = Get-TreeHash $d9d
  $logA = Invoke-Step23 $d9d @('-Branch', 'main') -Rules @("== Record ==`t1`tdie")
  $log = Invoke-Step23 $d9d @('-Undo')
  Check 'killed at "== Record": put back - HEAD v1 on main, clean, the tree as it was, no record' (((Get-LastLine $log) -match 'nothing else was undone') -and ((Get-Head $d9d) -eq $v1) -and ((Get-Branch $d9d) -eq 'main') -and (Test-Clean $d9d) -and ((Get-TreeHash $d9d) -eq $hash0) -and (-not (Get-Before $d9d)) -and (Test-NoNotChanged @($logA, $log)))

  "== finding 10: held while putting back"
  $h10 = New-Project 'h10' $v1
  $hash0 = Get-TreeHash $h10
  $held = Lock-TestRead (Join-Path $h10 'old.txt')
  try { $log = Invoke-Step23 $h10 @('-Branch', 'main') -Rules @("== Putting back ==`t1`twrite:README.txt|v1", "== Putting back ==`t1`thold:README.txt") } finally { $held.Dispose() }
  Check 'finding 10: held with the same content - putting back passes: FAILED ... back as they were, the tree as it was' (((Get-LastLine $log) -match 'The project files are back as they were') -and ((Get-TreeHash $h10) -eq $hash0) -and (-not (Test-Pending $h10)))
  $held = Lock-TestRead (Join-Path $h10 'old.txt')
  try { $log = Invoke-Step23 $h10 @('-Branch', 'main') -Rules @("== Putting back ==`t1`twrite:README.txt|other", "== Putting back ==`t1`thold:README.txt") } finally { $held.Dispose() }
  Check 'finding 10: held with other content - "putting the files back is not finished", the pointer stays' (((Get-LastLine $log) -match '^SETUP 23 FAILED: .*; putting the files back is not finished: .*README\.txt.*run the update or the undo again') -and (Test-Pending $h10))
  $hintLogs.h_upd_putback = $log
  $log = Invoke-Step23 $h10 @('-Undo')
  $bk = Get-Backup $h10
  Check 'finding 10: released - the next run finishes putting back; the tree as it was; the other README in aside\' (((Get-LastLine $log) -match 'nothing else was undone') -and ((Get-TreeHash $h10) -eq $hash0) -and (-not (Test-Pending $h10)) -and ((Read-TestFile $bk.FullName 'aside\README.txt') -eq 'other'))

  "== ZIP install (findings 2, 6, 7; LF files with core.autocrlf=true)"
  $z1 = New-ZipProject 'z1'
  Write-TestFile $z1 'README.txt' 'zip edit'
  Write-TestFile $z1 'src/aibots/AiOld.java' 'class AiOld { }'
  Write-TestFile $z1 'src/aibots/AiOld2.java' 'class AiOld2 { }'
  Write-TestFile $z1 'kb/l2db_quests.json' '{"quests": 5}'
  Write-TestFile $z1 'notes/mine.txt' 'an old file of the install'
  Write-TestFile $z1 'cache.tmp' 'ignored'
  Write-TestFile $z1 'local.cfg' 'ignored only by the .gitignore of the branch'
  Write-TestFile $z1 'backup/old/keep.txt' 'keep'
  Write-TestFile $z1 'setup/logs/keep.log' 'keep'
  Write-TestFile $z1 'server/game/data/aibots/life.ini' 'x=1'
  Write-TestFile $z1 'server/game/config/server.ini' 'x=1'
  Write-TestFile $z1 'foo' 'zip foo'
  Write-TestFile $z1 'baz/inner.txt' 'zip inner'
  Write-TestFile $z1 'baz/x.tmp' 'zip tmp'
  Write-TestFile $z1 'ign' 'zip ign'
  $nested = Join-Path $z1 'tools\other'
  Invoke-TestGit $null @('init', '-q', $nested) | Out-Null
  Write-TestFile $z1 'tools/other/a.txt' 'nested'
  $lfBytes = [IO.File]::ReadAllBytes((Join-Path $z1 'src\aibots\AiBot.java'))
  $hashZip = Get-TreeHash $z1
  $log = Invoke-Step23 $z1 @('-Branch', 'main', '-AutoCrlf')
  $bk = Get-Backup $z1
  Check 'ZIP: FINISHED, a .git, on main at v2, clean, the tracked list is the tree of the branch' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Branch $z1) -eq 'main') -and ((Get-Head $z1) -eq $v2) -and (Test-Clean $z1) -and ((Invoke-TestGit $z1 @('ls-files')) -eq (Invoke-TestGit $z1 @('ls-tree', '-r', '--name-only', 'HEAD'))))
  Check 'ZIP with LF files, core.autocrlf=true: AiBot.java not moved, its bytes the same' ((-not ($log -match 'moved \(\w+\): src/aibots/AiBot\.java')) -and ([Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $z1 'src\aibots\AiBot.java'))) -eq [Convert]::ToBase64String($lfBytes)))
  Check 'ZIP: README of the branch, the edited one in files\, the step-12 note' (((Read-TestFile $z1 'README.txt') -eq 'v2') -and ((Read-TestFile $bk.FullName 'files\README.txt') -eq 'zip edit') -and ($log -match 'kb\\l2db_quests\.json was rewritten by step 12'))
  Check 'finding 6: the leftovers outside src left (notes\mine.txt), src leftovers too' (((Read-TestFile $bk.FullName 'files\notes\mine.txt') -eq 'an old file of the install') -and (-not (Test-TestFile $z1 'notes\mine.txt')) -and ((Read-TestFile $bk.FullName 'files\src\aibots\AiOld.java') -eq 'class AiOld { }'))
  Check 'finding 6: ignored files, backup\, setup\logs, local.cfg (ignored by the branch only) and the nested repository stay' ((Test-TestFile $z1 'cache.tmp') -and (Test-TestFile $z1 'local.cfg') -and (Test-TestFile $z1 'backup\old\keep.txt') -and (Test-TestFile $z1 'setup\logs\keep.log') -and (Test-TestFile $z1 'tools\other\a.txt') -and ($log -match 'not touched \(a repository of its own\): tools/other/') -and (Test-TestFile $z1 'server\game\config\server.ini'))
  Check 'findings 2 and 7 (ZIP): the things in the way are in files\, the version in place' (((Read-TestFile $bk.FullName 'files\foo') -eq 'zip foo') -and ((Read-TestFile $bk.FullName 'files\baz\x.tmp') -eq 'zip tmp') -and ((Read-TestFile $bk.FullName 'files\ign') -eq 'zip ign') -and ((Read-TestFile $z1 'foo/bar.txt') -eq 'bar of the branch') -and ((Read-TestFile $z1 'baz') -eq 'baz of the branch'))
  $before = Get-Before $z1
  Check 'ZIP: the record says branch none, commit none, after v2; the data copy; finding 11' ($before -and ($before.branch -eq 'none') -and ($before.commit -eq 'none') -and ($before.after -eq $v2) -and ((Read-TestFile $bk.FullName 'aibots_data\life.ini') -eq 'x=1') -and (Test-Manifest $bk.FullName $log))
  Write-TestFile $z1 'src/aibots/AiOld2.java' 'mine, made after the update'
  [IO.File]::WriteAllText((Join-Path $z1 'setup\logs\fake09_fail.txt'), 'fail', $Utf8)
  $log = Invoke-Step23 $z1 @('-Undo', '-Build')
  Check 'ZIP undo with a failed step 09: UNDO FAILED: step 09 failed, the record stays with the mark undone=' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: step 09 failed') -and ((Get-Before $z1).commit -eq 'none') -and (Get-Before $z1).undone)
  $undoBuildLog = $log
  Check 'ZIP undo: AiOld2.java made after the update is in aside\, the old one back' (((Read-TestFile $bk.FullName 'aside\src\aibots\AiOld2.java') -eq 'mine, made after the update') -and ((Read-TestFile $z1 'src/aibots/AiOld2.java') -eq 'class AiOld2 { }'))
  Check 'findings 6 and 7: the ZIP install is back byte for byte (tree hash), no .git' (((Get-TreeHash $z1) -eq $hashZip) -and (-not (Test-Path -LiteralPath (Join-Path $z1 '.git'))))
  Remove-Item -LiteralPath (Join-Path $z1 'setup\logs\fake09_fail.txt')
  Write-TestFile $z1 'new.txt' 'put here after the undo'
  $log = Invoke-Step23 $z1 @('-Undo', '-Build')
  Check 'ZIP undo again: only step 09 runs, FINISHED, the record removed, new.txt put by hand stays' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ($log -match 'ZIP install already') -and ($log -match 'Step 09 finished') -and (-not (Get-Before $z1)) -and ((Read-TestFile $z1 'new.txt') -eq 'put here after the undo'))

  "== ZIP install: stops"
  $z2 = New-ZipProject 'z2'
  $hash0 = Get-TreeHash $z2
  $log = Invoke-Step23 $z2 @('-Branch', 'main') $BareNoIgnore
  Check 'finding 6: a branch without .gitignore - FAILED ... has no .gitignore, .git removed, the tree as it was' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Branch main of the main repository has no \.gitignore.*The project files are not changed\.$') -and (-not (Test-Path -LiteralPath (Join-Path $z2 '.git'))) -and ((Get-TreeHash $z2) -eq $hash0))
  $hintLogs.h_upd_noignore = $log
  $log = Invoke-Step23 $z2 @('-Branch', 'dev')
  Check 'ZIP and a branch without the updater: FAILED, .git removed' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Branch dev .*has no setup/23_update\.ps1') -and (-not (Test-Path -LiteralPath (Join-Path $z2 '.git'))))
  foreach ($n in 1..5) { Write-TestFile $z2 "junk/file$n.txt" "junk $n" }
  $hash0 = Get-TreeHash $z2
  $log = Invoke-Step23 $z2 @('-Branch', 'main', '-ExtraMax', '3')
  Check 'finding 6: the fuse (limit 3; 5 junk files + old.txt of v1) - FAILED: Too many leftover files ... back as they were; the biggest folders in the log' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Too many leftover files to move away: 6 files.*The project files are back as they were') -and ($log -match '    junk: 5 files'))
  $hintLogs.h_upd_extra = $log
  Check 'the fuse: no .git, the tree as it was, no pointer, no record' ((-not (Test-Path -LiteralPath (Join-Path $z2 '.git'))) -and ((Get-TreeHash $z2) -eq $hash0) -and (-not (Test-Pending $z2)) -and (-not (Get-Before $z2)))

  "== a linked worktree (.git is a file); the target branch open in another worktree (ADR-0010 section 8)"
  $wtMain = New-Project 'wtmain' $v1
  $wt = Join-Path $Work 'wt linked'
  Invoke-TestGit $wtMain @('worktree', 'add', '-q', '-b', 'wtb', $wt, $v1) | Out-Null
  $hash0 = Get-TreeHash $wt
  $log = Invoke-Step23 $wt @('-Branch', 'main')
  Check 'main open in the main worktree: FAILED before any change, the path of that folder named' ((Get-LastLine $log) -match '^SETUP 23 FAILED: Branch main is open in another folder of this git \(a worktree\): .*wtmain - .*The project files are not changed')
  Check 'main open elsewhere: both worktrees as they were (wtb at v1, main at v1), the tree hash the same' (((Get-Branch $wt) -eq 'wtb') -and ((Get-Head $wt) -eq $v1) -and ((Get-Head $wtMain) -eq $v1) -and ((Get-Branch $wtMain) -eq 'main') -and ((Get-TreeHash $wt) -eq $hash0) -and (-not (Test-Path -LiteralPath (Join-Path $wt 'backup'))))
  $hintLogs.h_upd_worktree = $log
  Invoke-TestGit $wtMain @('checkout', '-q', '-B', 'other', $v1) | Out-Null
  $log = Invoke-Step23 $wt @('-Branch', 'main')
  Check 'linked worktree: FINISHED, its HEAD v2 on main, clean; the main worktree is untouched' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $wt) -eq $v2) -and ((Get-Branch $wt) -eq 'main') -and (Test-Clean $wt) -and ((Get-Branch $wtMain) -eq 'other') -and (Test-Clean $wtMain))
  $log = Invoke-Step23 $wt @('-Undo')
  Check 'linked worktree: undo back to v1' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ((Get-Head $wt) -eq $v1))

  "== ADR-0010 section 8: links, the fuse of a git install, the reason of a failed move"
  $outside = Join-Path $Work 'outside'
  Write-TestFile $outside 'keep.txt' 'outside file'
  $j1 = New-Project 'j1' $v1
  $junction = Join-Path $j1 'src\linked'
  New-Item -ItemType Junction -Path $junction -Target $outside | Out-Null
  $hash0 = Get-TreeHash $j1
  try { $log = Invoke-Step23 $j1 @('-Branch', 'main') } finally { $linkThere = (Test-Path -LiteralPath $junction) -and (([IO.File]::GetAttributes($junction) -band [IO.FileAttributes]::ReparsePoint) -ne 0) }
  Check 'a junction under src to a folder outside: FAILED before any change, the link named' ((Get-LastLine $log) -match '^SETUP 23 FAILED: A link \(a junction or a symbolic link\) is on the way of the update: src/linked .*The project files are not changed')
  Check 'the junction: the outside folder and its file, the link, the tree hash as they were; HEAD v1; no backup' (((Read-TestFile $outside 'keep.txt') -eq 'outside file') -and $linkThere -and ((Get-TreeHash $j1) -eq $hash0) -and ((Get-Head $j1) -eq $v1) -and (-not (Test-Path -LiteralPath (Join-Path $j1 'backup'))))
  $hintLogs.h_upd_link = $log
  [IO.Directory]::Delete($junction, $false)
  $g8 = New-Project 'g8' $v1
  foreach ($n in 1..4) { Write-TestFile $g8 "src/junk/file$n.tmp" "junk $n" }
  $hash0 = Get-TreeHash $g8
  $log = Invoke-Step23 $g8 @('-Branch', 'main', '-ExtraMax', '3')
  Check 'round 6: the fuse of a git install (4 leftovers under src, ignored ones; limit 3) - FAILED, back as they were, HEAD v1' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Too many leftover files to move away: 4 files.*The project files are back as they were') -and ((Get-TreeHash $g8) -eq $hash0) -and ((Get-Head $g8) -eq $v1) -and (Test-Clean $g8))
  $a6 = New-Project 'a6' $v1
  Write-TestFile $a6 'src/acl/Locked.java' 'class Locked { }'
  $aclDir = Join-Path $a6 'src\acl'
  $aclFile = Join-Path $aclDir 'Locked.java'
  $me = [Security.Principal.WindowsIdentity]::GetCurrent().User
  $fileAcl = Get-Acl -LiteralPath $aclFile
  $fileRule = New-Object Security.AccessControl.FileSystemAccessRule($me, 'Delete', 'Deny')
  $fileAcl.AddAccessRule($fileRule); Set-Acl -LiteralPath $aclFile -AclObject $fileAcl
  $dirAcl = Get-Acl -LiteralPath $aclDir
  $dirRule = New-Object Security.AccessControl.FileSystemAccessRule($me, 'DeleteSubdirectoriesAndFiles', 'Deny')
  $dirAcl.AddAccessRule($dirRule); Set-Acl -LiteralPath $aclDir -AclObject $dirAcl
  $hash0 = Get-TreeHash $a6
  try { $log = Invoke-Step23 $a6 @('-Branch', 'main') }
  finally {
    [void]$fileAcl.RemoveAccessRule($fileRule); Set-Acl -LiteralPath $aclFile -AclObject $fileAcl
    [void]$dirAcl.RemoveAccessRule($dirRule); Set-Acl -LiteralPath $aclDir -AclObject $dirAcl
  }
  # Only the step's own part of the message is compared - the reason is the text of Windows in the language of this PC.
  Check 'no right to move (a Delete deny): FAILED: cannot move src/acl/Locked.java: <the reason> ... back as they were, not "held", no retries' (((Get-LastLine $log) -match '^SETUP 23 FAILED: cannot move src/acl/Locked\.java: .+ The project files are back as they were') -and (-not ((Get-LastLine $log) -match 'held by a program')) -and (-not ($log -match 'held \(try')) -and ((Get-TreeHash $a6) -eq $hash0))
  $hintLogs.h_upd_cannot_move = $log

  "== ADR-0010 section 9: a move that did not happen, renames by case, tx.txt, the same version, .git kept, prunable worktrees"
  $e3 = New-Project 'e3' $v1
  $logA = Invoke-Step23 $e3 @('-Branch', 'main') -Rules @("-> backup: README\.txt`t1`tdie")
  Write-TestFile $e3 'README.txt' 'edited after the stop'
  $log = Invoke-Step23 $e3 @('-Undo')
  Check 'E3: killed at "-> backup: README.txt", README edited - the next run puts back, "not moved - left as it is", the edit whole, no pointer' (($log -match 'nothing else was undone') -and ($log -match 'not moved - left as it is: README\.txt') -and ((Read-TestFile $e3 'README.txt') -eq 'edited after the stop') -and (-not (Test-Pending $e3)) -and ((Get-Head $e3) -eq $v1))
  $e2 = New-Project 'e2' $v1
  $log = Invoke-Step23 $e2 @('-Branch', 'main') -Rules @("-> backup: README\.txt`t1`twrite:README.txt|edited in the middle", "-> backup: README\.txt`t1`thold:README.txt")
  Check 'E2: README written and held at its "-> backup:" line - FAILED, back as they were, the edit whole, no pointer' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Files held by a program: README\.txt\. .*The project files are back as they were') -and ((Read-TestFile $e2 'README.txt') -eq 'edited in the middle') -and (-not (Test-Pending $e2)) -and ((Get-Head $e2) -eq $v1))
  $k1 = New-Project 'k1' $v1 $BareCase
  $hash0 = Get-TreeHash $k1
  $log = Invoke-Step23 $k1 @('-Branch', 'main') $BareCase
  $rootNames = @(Get-ChildItem -LiteralPath $k1 -Force | ForEach-Object { $_.Name })
  Check 'renamed only by case (old.txt -> Old.txt, docs -> Docs): FINISHED, the new names on the disk, clean' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $k1) -eq $vCase) -and ($rootNames -ccontains 'Old.txt') -and ($rootNames -ccontains 'Docs') -and (-not ($rootNames -ccontains 'old.txt')) -and (Test-Clean $k1))
  $log = Invoke-Step23 $k1 @('-Undo') $BareCase
  $rootNames = @(Get-ChildItem -LiteralPath $k1 -Force | ForEach-Object { $_.Name })
  Check 'renamed by case, undo: UNDO FINISHED, the old names back, the tree as it was (names with their case)' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ($rootNames -ccontains 'old.txt') -and ($rootNames -ccontains 'docs') -and ((Get-TreeHash $k1) -eq $hash0) -and (Test-Clean $k1))
  $t6 = New-Project 't6' $v1
  $hash0 = Get-TreeHash $t6
  $null = Invoke-Step23 $t6 @('-Branch', 'main') -Rules @("== Check ==`t1`tdie")
  [IO.File]::WriteAllText((Join-Path (Get-Backup $t6).FullName 'tx.txt'), '', $Utf8)
  $log = Invoke-Step23 $t6 @('-Undo')
  Check 'an empty tx.txt at the pointer: UNDO FAILED - the files are back by manifest.txt, git not touched, what to do; the pointer stays' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: The last run stopped in the middle; the files are back by manifest\.txt, but git is not touched: .*tx\.txt is missing, empty or cut\. .*delete setup\\logs\\23_update_pending\.txt\.$') -and ((Get-TreeHash $t6) -eq $hash0) -and (Test-Pending $t6) -and ((Get-Head $t6) -eq $v1) -and (Test-Clean $t6))
  $hintLogs.h_upd_tx_broken = $log
  $t7 = New-Project 't7' $v1; $hash0 = Get-TreeHash $t7
  $null = Invoke-Step23 $t7 @('-Branch', 'main') -Rules @("== Check ==`t1`tdie"); Remove-Item -LiteralPath (Join-Path (Get-Backup $t7).FullName 'tx.txt')
  $log = Invoke-Step23 $t7 @('-Undo')
  Check 'section 10: no tx.txt, the backup folder there - the files go back by the manifest (not "the backup is missing"), git not touched' (((Get-LastLine $log) -match 'the files are back by manifest\.txt, but git is not touched: .*tx\.txt is missing, empty or cut') -and ((Get-TreeHash $t7) -eq $hash0) -and ((Get-Head $t7) -eq $v1))
  $s7 = New-Project 's7' $v2
  Invoke-TestGit $s7 @('update-index', '--assume-unchanged', 'README.txt') | Out-Null
  Write-TestFile $s7 'README.txt' 'hidden edit'
  Invoke-TestGit $s7 @('update-index', '--skip-worktree', 'new.txt') | Out-Null; Remove-Item -LiteralPath (Join-Path $s7 'new.txt')
  $log = Invoke-Step23 $s7 @('-Branch', 'main')
  Check 'the same version, files differ (assume-unchanged, skip-worktree): "Already at main ...; 2 files put in place" (moved and added), no Updated, no record, no Undo line' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($log -match 'Already at main [0-9a-f]{7}; 2 files put in place') -and ((Read-TestFile $s7 'new.txt') -eq 'new') -and (-not ($log -match 'Updated:')) -and (-not ($log -match 'Undo: setup')) -and (-not (Get-Before $s7)) -and ((Read-TestFile $s7 'README.txt') -eq 'v2') -and ((Read-TestFile (Get-Backup $s7).FullName 'files\README.txt') -eq 'hidden edit'))
  $z8 = New-ZipProject 'z8'
  Invoke-TestGit $null @('init', '-q', $z8) | Out-Null
  $hash0 = Get-TreeHash $z8
  $null = Invoke-Step23 $z8 @('-Branch', 'main')
  $log = Invoke-Step23 $z8 @('-Undo')
  Check 'a ZIP install with a .git of its own (no commit): the undo keeps .git and says so, not ".git removed"' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ($log -match '\.git is kept') -and (-not ($log -match '\.git removed')) -and (Test-Path -LiteralPath (Join-Path $z8 '.git')) -and ((Invoke-L2Git $z8 @('rev-parse', '--verify', '-q', 'HEAD')).Code -ne 0) -and ((Get-TreeHash $z8) -eq $hash0))
  $wp = New-Project 'wp' $v1
  Invoke-TestGit $wp @('checkout', '-q', '-B', 'other', $v1) | Out-Null
  $gone = Join-Path $Work 'wt gone'
  Invoke-TestGit $wp @('worktree', 'add', '-q', $gone, 'main') | Out-Null
  Remove-Item -LiteralPath $gone -Recurse -Force
  $log = Invoke-Step23 $wp @('-Branch', 'main')
  Check 'main open in a worktree whose folder is gone (prunable): not a stop, FINISHED' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $wp) -eq $v2))

  "== ADR-0010 section 8: killed after git is set, between the two moves of a file, in the middle of putting back"
  $c1 = New-Project 'c1' $v1
  $hash0 = Get-TreeHash $c1
  $logA = Invoke-Step23 $c1 @('-Branch', 'main') -Rules @("== Commit ==`t1`tdie")
  Check 'killed at "== Commit ==": git is the new version already, the pointer and the record are there' ((Test-Pending $c1) -and ((Get-Head $c1) -eq $v2) -and (Get-Before $c1))
  $log = Invoke-Step23 $c1 @('-Undo')
  Check 'killed at "== Commit ==": the next run puts it back - HEAD v1 on main, clean, no record, the tree as it was' (($log -match 'nothing else was undone') -and ((Get-Head $c1) -eq $v1) -and ((Get-Branch $c1) -eq 'main') -and (Test-Clean $c1) -and (-not (Get-Before $c1)) -and ((Get-TreeHash $c1) -eq $hash0) -and (Test-NoNotChanged @($logA, $log)))
  $c2 = New-Project 'c2' $v1
  $hash0 = Get-TreeHash $c2
  $logA = Invoke-Step23 $c2 @('-Branch', 'main') -Rules @("^  > `t1`tdie")
  $log = Invoke-Step23 $c2 @('-Undo')
  Check 'killed at "> <path>" (the old file in files\, the new one not in place): the next run puts it back, the tree as it was' (($logA -match '(?m)^  > ') -and ($log -match 'nothing else was undone') -and ((Get-TreeHash $c2) -eq $hash0) -and ((Get-Head $c2) -eq $v1) -and (Test-Clean $c2))
  $c3 = New-Project 'c3' $v1
  $hash0 = Get-TreeHash $c3
  $held = Lock-TestRead (Join-Path $c3 'old.txt')
  try { $logA = Invoke-Step23 $c3 @('-Branch', 'main') -Rules @("^  < `t2`tdie") } finally { $held.Dispose() }
  $log = Invoke-Step23 $c3 @('-Undo')
  Check 'killed at the 2nd "< <path>" of putting back: the next run finishes it, the tree as it was' ((Test-Path -LiteralPath (Join-Path (Get-Backup $c3).FullName 'tx.txt')) -and ($log -match 'nothing else was undone') -and ((Get-TreeHash $c3) -eq $hash0) -and ((Get-Head $c3) -eq $v1) -and (Test-Clean $c3))

  "== ADR-0010 section 8: putting back in parts, the index through index.lock, a broken .git"
  $r6 = New-Project 'r6' $v1
  $held = Lock-TestRead (Join-Path $r6 'old.txt')
  try { $logA = Invoke-Step23 $r6 @('-Branch', 'main') -Rules @("== Putting back: git ==`t1`tdie") } finally { $held.Dispose() }
  $txText = [IO.File]::ReadAllText((Join-Path (Get-Backup $r6).FullName 'tx.txt'))
  Check 'killed at "== Putting back: git ==": tx.txt says restored=files, the pointer is there' (($txText -match '(?m)^restored=files') -and (Test-Pending $r6))
  Write-TestFile $r6 'README.txt' 'edited after the files were back'
  $log = Invoke-Step23 $r6 @('-Undo')
  Check 'the next run: only git (the files are not compared again), FINISHED, the edit is whole, HEAD v1' (($log -match 'only git is set now') -and ($log -match 'nothing else was undone') -and ((Read-TestFile $r6 'README.txt') -eq 'edited after the files were back') -and ((Get-Head $r6) -eq $v1) -and (-not (Test-Pending $r6)))
  $x6 = New-Project 'x6' $v1
  $hash0 = Get-TreeHash $x6
  $null = Invoke-Step23 $x6 @('-Branch', 'main') -Rules @("== Check ==`t1`tdie")
  [IO.File]::WriteAllText((Join-Path $x6 '.git\index.lock'), '', $Utf8)
  $log = Invoke-Step23 $x6 @('-Undo')
  Check 'section 10: index.lock taken while putting back - "the files are back; git could not be set: <reason>", not "not finished", no "Close the programs"' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: The last run stopped in the middle; the files are back; git could not be set: the git index cannot be put back: .*index\.lock cannot be made .*Run the update or the undo again') -and (-not ($log -match 'Close the programs|putting the files back is not finished')) -and ((Get-TreeHash $x6) -eq $hash0) -and (Test-Pending $x6))
  $hintLogs.h_upd_git_set = $log
  Remove-Item -LiteralPath (Join-Path $x6 '.git\index.lock') -Force
  $log = Invoke-Step23 $x6 @('-Undo')
  Check 'index.lock gone: the next run sets git only, HEAD v1, clean, no pointer' (($log -match 'only git is set now') -and ($log -match 'nothing else was undone') -and ((Get-Head $x6) -eq $v1) -and (Test-Clean $x6) -and (-not (Test-Pending $x6)))

  "== ADR-0010 section 10: case and a repeated putting back, a link at putting back, state after the commit point"
  $k2 = New-Project 'k2' $v1 $BareCase; $hash0 = Get-TreeHash $k2
  $null = Invoke-Step23 $k2 @('-Branch', 'main') $BareCase -Rules @("== Check ==`t1`tdie")
  $log = Invoke-Step23 $k2 @('-Undo') $BareCase -Rules @("== Putting back ==`t1`thold:Docs/$Cyr file.txt", "held \(try 1 of 3\)`t1`trelease")
  Check 'a rename by case put back with a file held for one try: the old names and bytes back, nothing extra in aside\ (no Old.txt.~2)' (($log -match 'held \(try 1 of 3\)') -and ($log -match 'nothing else was undone') -and ((Get-TreeHash $k2) -eq $hash0) -and ((Read-TestFile $k2 'old.txt') -eq 'old') -and (-not (Test-TestFile (Get-Backup $k2).FullName 'aside\Old.txt.~2')))
  $j2 = New-Project 'j2' $v1; $hash0 = Get-TreeHash $j2
  $null = Invoke-Step23 $j2 @('-Branch', 'main') -Rules @("== Check ==`t1`tdie")
  $outside2 = Join-Path $Work 'outside2'; Write-TestFile $outside2 'keep.txt' 'outside 2'
  Rename-Item -LiteralPath (Join-Path $j2 'docs') -NewName 'docs_away'
  New-Item -ItemType Junction -Path (Join-Path $j2 'docs') -Target $outside2 | Out-Null
  $log = Invoke-Step23 $j2 @('-Undo')
  $outsideNames = @(Get-ChildItem -LiteralPath $outside2 -Force | ForEach-Object { $_.Name })
  Check 'a junction on a "moved" path at putting back: a stop that names it; the folder outside untouched (only keep.txt), the pointer stays' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: .*a link stands at docs - remove the link') -and (($outsideNames -join ',') -eq 'keep.txt') -and ((Read-TestFile $outside2 'keep.txt') -eq 'outside 2') -and (Test-Pending $j2))
  [IO.Directory]::Delete((Join-Path $j2 'docs'), $false); Rename-Item -LiteralPath (Join-Path $j2 'docs_away') -NewName 'docs'
  $log = Invoke-Step23 $j2 @('-Undo')
  Check 'the link removed: the next run puts everything back, the tree as it was' (($log -match 'nothing else was undone') -and ((Get-TreeHash $j2) -eq $hash0) -and ((Get-Head $j2) -eq $v1) -and (Test-Clean $j2))
  $z9 = New-ZipProject 'z9'
  $log = Invoke-Step23 $z9 @('-Branch', 'main') -Rules @("== Commit ==`t1`thold:backup\update_*\tx.txt")
  Check 'state=done cannot be written (tx.txt held): still FINISHED, a line in the log, .git of the ZIP install kept' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($log -match 'state=done could not be written') -and (-not ($log -match 'not changed')) -and ((Get-Head $z9) -eq $v2))
  $c4 = New-Project 'c4' $v1
  $null = Invoke-Step23 $c4 @('-Branch', 'main') -Rules @("== Check ==`t1`tdie")
  $log = Invoke-Step23 $c4 @('-Undo') -Rules @("== Putting back: git ==`t1`thold:backup\update_*\tx.txt")
  Check 'state=back cannot be written: still UNDO FINISHED ... nothing else was undone, a line in the log, no pointer' (($log -match 'nothing else was undone') -and ($log -match 'state=back could not be written') -and (-not (Test-Pending $c4)) -and ((Get-Head $c4) -eq $v1))
  $b6 = New-Project 'b6' $v1
  $hash0 = Get-TreeHash $b6
  $null = Invoke-Step23 $b6 @('-Branch', 'main') -Rules @("== Check ==`t1`tdie")
  Remove-Item -LiteralPath (Join-Path $b6 '.git\HEAD') -Force
  $log = Invoke-Step23 $b6 @('-Branch', 'main')
  Check 'a broken .git and the pointer: FAILED ... the files are back, git metadata cannot be restored ... rename .git ... delete 23_update_pending.txt' ((Get-LastLine $log) -match '^SETUP 23 FAILED: The last run stopped in the middle; the files are back, but git metadata cannot be restored: the \.git folder is broken .* - rename \.git \(the folder becomes a ZIP install\) and delete setup\\logs\\23_update_pending\.txt\.$')
  Check 'a broken .git: the files as they were, the pointer stays' (((Get-TreeHash $b6) -eq $hash0) -and (Test-Pending $b6))
  $hintLogs.h_upd_git_broken = $log
  $z7 = New-ZipProject 'z7'
  $null = Invoke-Step23 $z7 @('-Branch', 'main')
  Remove-Item -LiteralPath (Join-Path $z7 '.git') -Recurse -Force
  $log = Invoke-Step23 $z7 @('-Undo')
  Check '.git gone without the mark undone=: UNDO FAILED ... the undo was not done ... the record is kept' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: \.git is missing, but the undo was not done - the files of the version before the update are in backup\\update_\S+\\files, the record is kept') -and ((Get-Before $z7).commit -eq 'none'))
  $hintLogs.h_upd_zip_nogit = $log

  "== owner's quiz 03.12: a file already of the target or different only in line endings is not a local change"
  # Each scenario also runs a spoiled copy of the engine (setup\23_spoil.ps1, untracked) - the check must tell it from the real one.
  $spNoFilter = @('if ($same) { $sorted.Same += $path } else { $sorted.Real += $entry }', '$sorted.Real += $entry')
  $spNoTarget = @('foreach ($blobs in $headBlobs, $targetBlobs) {', 'foreach ($blobs in @(, $headBlobs)) {')
  $spNoEol = @('foreach ($variant in $lf, $lf.Replace("`n", "`r`n")) {', 'foreach ($variant in @()) {')
  $spNoBinary = @('if ([Array]::IndexOf($bytes, [byte]0, 0, [math]::Min(8000, $bytes.Length)) -ge 0) { return $ids }', '')
  $spGoneAlways = @('$same = ($null -ne $targetPaths) -and (-not $targetPaths.Contains($path)) -and', '$same = $true -and')
  $spGoneNever = @('$same = ($null -ne $targetPaths) -and (-not $targetPaths.Contains($path)) -and', '$same = $false -and')
  Set-Item function:Get-L2BlobId (Get-Body $Engine 'Get-L2BlobId')
  $blobProbe = Join-Path $Work 'blob probe.txt'
  [IO.File]::WriteAllBytes($blobProbe, [byte[]](0x61, 0x0D, 0x0A, 0x00, 0xFF))
  Check 'Get-L2BlobId = git hash-object (bytes with CR, LF, NUL, 0xFF); the empty blob' (((Get-L2BlobId ([IO.File]::ReadAllBytes($blobProbe))) -eq (Invoke-TestGit $null @('hash-object', '--no-filters', $blobProbe))) -and ((Get-L2BlobId ([byte[]]@())) -eq 'e69de29bb2d1d6434b8b29ae775ad8c2e48c5391'))
  # The ZIP of v2 with CRLF line ends: the files the target changed are its blobs with other line ends, the ones it did not change
  # differ from git only in line ends - the case of 03.12 (a ZIP unpacked over a git copy, git says " M" for 215 files).
  $ZipV2 = Join-Path $Work 'v2crlf.zip'
  Invoke-TestGit $seed @('-c', 'core.autocrlf=true', 'archive', '--format=zip', '-o', $ZipV2, $v2) | Out-Null
  $w1 = New-ProjectLf 'w1' $v1
  Expand-Archive -LiteralPath $ZipV2 -DestinationPath $w1 -Force
  Write-TestFile $w1 'README.txt' 'v2'
  Remove-Item -LiteralPath (Join-Path $w1 'old.txt')
  Write-TestFile $w1 'server/game/data/aibots/memory/bot.json' '{}'
  $w1Changes = @((Invoke-TestGit $w1 @('status', '--porcelain', '--untracked-files=no')) -split "`r?`n" | Where-Object { $_ })
  Check '03.12 case: git sees the target files and the CRLF files as changes (README, AiBot.java CRLF, setup files, old.txt gone)' (($w1Changes.Count -ge 8) -and ($w1Changes -match '^ ?M README\.txt$') -and ($w1Changes -match '^ ?M src/aibots/AiBot\.java$') -and ($w1Changes -match '^ ?D old\.txt$') -and ([IO.File]::ReadAllText((Join-Path $w1 'src\aibots\AiBot.java')).Contains("`r`n")))
  foreach ($spoil in @(@('no filter', $spNoFilter), @('no comparison with the target', $spNoTarget))) {
    $spoiledStep = New-SpoiledStep $w1 $spoil[1][0] $spoil[1][1]
    $hash0 = Get-TreeHash $w1
    $log = Invoke-Step23 $w1 @('-Branch', 'main') -StepFile "$spoiledStep"
    Check "03.12 spoil caught ($($spoil[0])): the old copy with the target written over it stops on Local changes, the tree as it was" ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files') -and ((Get-TreeHash $w1) -eq $hash0) -and ((Get-Head $w1) -eq $v1))
  }
  $hash0 = Get-TreeHash $w1
  $log = Invoke-Step23 $w1 @('-Branch', 'main')
  $bk = Get-Backup $w1
  Check '03.12: an old git copy with the files of the target written over it - FINISHED, HEAD v2 on main, clean' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $w1) -eq $v2) -and ((Get-Branch $w1) -eq 'main') -and (Test-Clean $w1))
  Check '03.12: the log names the files not counted as changes (README.txt, AiBot.java, old.txt)' (($log -match '(?m)^\d+ file\(s\) already match branch main, differ only in line endings, or are gone and not in branch main - not counted as changes:') -and ($log -match '(?m)^  README\.txt') -and ($log -match '(?m)^  src/aibots/AiBot\.java') -and ($log -match '(?m)^  old\.txt'))
  Check '03.12: the files already of the target (README.txt, the Cyrillic file) are not moved to the backup; the data copy as usual; finding 11' ((-not ($log -match 'moved \(\w+\): README\.txt')) -and (-not ($log -match "moved \(\w+\): $([regex]::Escape($CyrDoc))")) -and (-not (Test-TestFile $bk.FullName 'files\README.txt')) -and (Test-TestFile $bk.FullName 'aibots_data\memory\bot.json') -and (Test-Manifest $bk.FullName $log))
  Check '03.12: a CRLF file (git sees it changed) is replaced by the version - moved (replace), the blob in place byte for byte' (($log -match 'moved \(replace\): src/aibots/AiBot\.java') -and ([IO.File]::ReadAllText((Join-Path $w1 'src\aibots\AiBot.java')) -ceq "class AiBot {`n  int v = 1;`n}`n"))

  "== 03.12: line endings only (core.autocrlf=false), update and undo"
  $w2 = New-ProjectLf 'w2' $v1
  Write-TestFile $w2 'src/aibots/AiBot.java' "class AiBot {`r`n  int v = 1;`r`n}`r`n"
  Write-TestFile $w2 '.gitignore' ($seedV1['.gitignore'] -replace "`n", "`r`n")
  $spoiledStep = New-SpoiledStep $w2 $spNoEol[0] $spNoEol[1]
  $hash0 = Get-TreeHash $w2
  $log = Invoke-Step23 $w2 @('-Branch', 'main') -StepFile "$spoiledStep"
  Check '03.12 spoil caught (no line endings): CRLF files stop on Local changes (2, ...), the tree as it was' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files \(2,') -and ((Get-TreeHash $w2) -eq $hash0))
  $log = Invoke-Step23 $w2 @('-Branch', 'main')
  Check '03.12: CRLF only (AiBot.java the target did not change, .gitignore it did) - FINISHED, HEAD v2, clean, both named in the log' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $w2) -eq $v2) -and (Test-Clean $w2) -and ($log -match '(?m)^2 file\(s\) already match branch main, differ only in line endings, or are gone and not in branch main - not counted') -and ($log -match '(?m)^  src/aibots/AiBot\.java') -and ($log -match '(?m)^  \.gitignore') -and ((Read-TestFile $w2 '.gitignore') -eq $seedV2['.gitignore'].Trim()))
  Write-TestFile $w2 'src/aibots/AiBot.java' "class AiBot {`r`n  int v = 1;`r`n}`r`n"
  $hash0 = Get-TreeHash $w2
  $log = Invoke-Step23 $w2 @('-Undo') -StepFile "$spoiledStep"
  Check '03.12 spoil caught (no line endings): the undo with a CRLF file stops on Local changes, HEAD v2, the tree as it was' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: Local changes in tracked files \(1,') -and ((Get-Head $w2) -eq $v2) -and ((Get-TreeHash $w2) -eq $hash0))
  $log = Invoke-Step23 $w2 @('-Undo')
  Check '03.12: the undo with a CRLF file - UNDO FINISHED, HEAD v1 on main, clean, the file named "already match the version of the undo"' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ((Get-Head $w2) -eq $v1) -and (Test-Clean $w2) -and ($log -match "(?m)^1 file\(s\) already match the version of the undo \(main $($v1.Substring(0, 7))\), differ only in line endings") -and ($log -match '(?m)^  src/aibots/AiBot\.java'))

  "== 03.12: a real edit beside files already of the target; missing files"
  $w3 = New-ProjectLf 'w3' $v1
  Expand-Archive -LiteralPath $ZipV2 -DestinationPath $w3 -Force
  Write-TestFile $w3 'src/aibots/AiBot.java' 'my real edit'
  $spoiledStep = New-SpoiledStep $w3 $spNoFilter[0] $spNoFilter[1]
  $hash0 = Get-TreeHash $w3
  $log = Invoke-Step23 $w3 @('-Branch', 'main')
  Check '03.12: a real edit beside the target files - FAILED: Local changes in tracked files (1, ...), only it listed' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files \(1, the list is above\)') -and ($log -match '(?m)^\s+M src/aibots/AiBot\.java') -and (-not ($log -match '(?m)^\s+M README\.txt')) -and ($log -match '(?m)^  README\.txt'))
  Check '03.12: the real edit - nothing changed (tree hash, HEAD v1, no backup, no record)' (((Get-TreeHash $w3) -eq $hash0) -and ((Get-Head $w3) -eq $v1) -and (-not (Test-Path -LiteralPath (Join-Path $w3 'backup'))) -and (-not (Get-Before $w3)) -and ((Read-TestFile $w3 'src/aibots/AiBot.java') -eq 'my real edit'))
  $log = Invoke-Step23 $w3 @('-Branch', 'main') -StepFile "$spoiledStep"
  Check '03.12 spoil caught (no filter): the list is not only the real edit' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files') -and (-not ((Get-LastLine $log) -match '\(1, the list is above\)')))
  $w4 = New-ProjectLf 'w4' $v1
  Remove-Item -LiteralPath (Join-Path $w4 'old.txt')
  $spoiledStep = New-SpoiledStep $w4 $spGoneNever[0] $spGoneNever[1]
  $hash0 = Get-TreeHash $w4
  $log = Invoke-Step23 $w4 @('-Branch', 'main') -StepFile "$spoiledStep"
  Check '03.12 spoil caught (a missing file always a change): old.txt gone stops the run, the tree as it was' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files \(1,') -and ((Get-TreeHash $w4) -eq $hash0))
  $log = Invoke-Step23 $w4 @('-Branch', 'main')
  Check '03.12: a missing file the target has not (old.txt) - not a change, FINISHED, HEAD v2, clean' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $w4) -eq $v2) -and (Test-Clean $w4) -and ($log -match '(?m)^  old\.txt'))
  $w5 = New-ProjectLf 'w5' $v1
  Remove-Item -LiteralPath (Join-Path $w5 'README.txt')
  $hash0 = Get-TreeHash $w5
  $log = Invoke-Step23 $w5 @('-Branch', 'main')
  Check '03.12: a missing file the target has (README.txt) - FAILED: Local changes (1, ...), " D README.txt", nothing changed' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files \(1, the list is above\)') -and ($log -match '(?m)^\s+D README\.txt') -and ((Get-TreeHash $w5) -eq $hash0) -and ((Get-Head $w5) -eq $v1) -and (-not (Test-Path -LiteralPath (Join-Path $w5 'backup'))))
  $spoiledStep = New-SpoiledStep $w5 $spGoneAlways[0] $spGoneAlways[1]
  $log = Invoke-Step23 $w5 @('-Branch', 'main') -StepFile "$spoiledStep"
  Check '03.12 spoil caught (a missing file never a change): README.txt gone does not stop the run' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED'))

  "== 03.12: a binary file (NUL in it) that differs only by a CR byte is a change"
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'binary', $v1) | Out-Null
  $binLf = [byte[]](0x00, 0x41, 0x0A, 0x42, 0x0A)
  [IO.File]::WriteAllBytes((Join-Path $seed 'data.bin'), $binLf)
  $vb1 = Save-TestCommit $seed 'v1 with a binary file'
  Write-TestFile $seed 'README.txt' 'vb2'
  $vb2 = Save-TestCommit $seed 'vb2'
  $BareBin = Join-Path $Work 'binary.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $Bare, $BareBin) | Out-Null
  Invoke-TestGit $seed @('push', '-q', '--force', $BareBin, "${vb2}:refs/heads/main") | Out-Null
  $w6 = New-ProjectLf 'w6' $vb1 $BareBin
  [IO.File]::WriteAllBytes((Join-Path $w6 'data.bin'), [byte[]](0x00, 0x41, 0x0D, 0x0A, 0x42, 0x0D, 0x0A))
  $hash0 = Get-TreeHash $w6
  $log = Invoke-Step23 $w6 @('-Branch', 'main') $BareBin
  Check '03.12: a binary file with CR bytes added - FAILED: Local changes (1, ...), " M data.bin", nothing changed' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files \(1, the list is above\)') -and ($log -match '(?m)^\s+M data\.bin') -and ((Get-TreeHash $w6) -eq $hash0) -and ((Get-Head $w6) -eq $vb1))
  $spoiledStep = New-SpoiledStep $w6 $spNoBinary[0] $spNoBinary[1]
  $log = Invoke-Step23 $w6 @('-Branch', 'main') $BareBin -StepFile "$spoiledStep"
  Check '03.12 spoil caught (line endings of a binary file normalised): the run does not stop' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED'))

  "== 03.12 review: the guards of Get-L2RealChanges - a staged change, a mode change (real runs), a link on the path (a direct call)"
  $spNoStaged = @('if (($entry.Code[0] -eq '' '') -and ', 'if (')
  $spNoMode = @('(-not $modeChanged.Contains($path)) -and ', '')
  foreach ($stagedCase in @(@('w7', 'README.txt', 'v1', 'HEAD'), @('w8', 'src/aibots/AiBot.java', "class AiBot {`r`n  int v = 1;`r`n}`r`n", 'HEAD with CRLF'))) {
    $proj = New-ProjectLf $stagedCase[0] $v1
    Write-TestFile $proj $stagedCase[1] 'a staged edit'
    Invoke-TestGit $proj @('add', '--', $stagedCase[1]) | Out-Null
    Write-TestFile $proj $stagedCase[1] $stagedCase[2]
    $hash0 = Get-TreeHash $proj
    $log = Invoke-Step23 $proj @('-Branch', 'main')
    Check "03.12 review: a staged change, the file on the disk = $($stagedCase[3]) - FAILED: Local changes (1, ...), MM listed, the tree, HEAD and the staged change as they were" (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files \(1, the list is above\)') -and ($log -match "(?m)^\s+MM $([regex]::Escape($stagedCase[1]))") -and ((Get-TreeHash $proj) -eq $hash0) -and ((Get-Head $proj) -eq $v1) -and ((Invoke-TestGit $proj @('diff', '--cached', '--name-only')) -eq $stagedCase[1]))
    $spoiledStep = New-SpoiledStep $proj $spNoStaged[0] $spNoStaged[1]
    $log = Invoke-Step23 $proj @('-Branch', 'main') -StepFile "$spoiledStep"
    Check "03.12 review spoil caught (no staged guard, disk = $($stagedCase[3])): the run does not stop on Local changes" ($spoiledStep -and (Get-LastLine $log) -and (-not ((Get-LastLine $log) -match 'FAILED: Local changes')))
  }
  # core.filemode=true on Windows: git takes the worktree file for 100644, the blob is 100755 - " M" by the mode alone, the bytes of HEAD.
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'modes', $v1) | Out-Null
  Write-TestFile $seed 'tool.sh' "echo`n"
  Invoke-TestGit $seed @('add', '--chmod=+x', 'tool.sh') | Out-Null
  $vm1 = Save-TestCommit $seed 'v1 with an executable file'
  Write-TestFile $seed 'README.txt' 'vm2'
  $vm2 = Save-TestCommit $seed 'vm2'
  $BareMode = Join-Path $Work 'modes.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $Bare, $BareMode) | Out-Null
  Invoke-TestGit $seed @('push', '-q', '--force', $BareMode, "${vm2}:refs/heads/main") | Out-Null
  $w10 = New-ProjectLf 'w10' $vm1 $BareMode
  Invoke-TestGit $w10 @('config', 'core.filemode', 'true') | Out-Null
  $hash0 = Get-TreeHash $w10
  $log = Invoke-Step23 $w10 @('-Branch', 'main') $BareMode
  Check '03.12 review: a mode change only (100755 in git, core.filemode=true) - FAILED: Local changes (1, ...), " M tool.sh", nothing changed' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files \(1, the list is above\)') -and ($log -match '(?m)^\s+M tool\.sh') -and ((Get-TreeHash $w10) -eq $hash0) -and ((Get-Head $w10) -eq $vm1))
  $spoiledStep = New-SpoiledStep $w10 $spNoMode[0] $spNoMode[1]
  $log = Invoke-Step23 $w10 @('-Branch', 'main') $BareMode -StepFile "$spoiledStep"
  Check '03.12 review spoil caught (no mode guard): the run does not stop on Local changes' ($spoiledStep -and (Get-LastLine $log) -and (-not ((Get-LastLine $log) -match 'FAILED: Local changes')))
  # Direct calls (no run): the functions of the engine, and a spoiled copy of one of them in place of the real one.
  foreach ($fn in 'Get-L2FirstLine', 'Get-L2Full', 'Get-L2LinkOnPath', 'Get-L2TreeBlobs', 'Get-L2ContentIds', 'Get-L2RealChanges') { Set-Item "function:$fn" (Get-Body $Engine $fn) }
  function Use-Spoiled {
    param($functionName, $old, $new, $action)
    $text = [IO.File]::ReadAllText($Engine)
    if (-not $text.Contains($old)) { return '(the spoil did not apply)' }
    $spoiledFile = Join-Path $Work 'spoiled_engine.ps1'
    [IO.File]::WriteAllText($spoiledFile, $text.Replace($old, $new), $Utf8)
    Set-Item "function:$functionName" (Get-Body $spoiledFile $functionName)
    try { return (& $action) } finally { Set-Item "function:$functionName" (Get-Body $Engine $functionName) }
  }
  $dr = Join-Path $Work 'direct'
  Invoke-TestGit $null @('init', '-q', $dr) | Out-Null
  Invoke-TestGit $dr @('config', 'core.autocrlf', 'false') | Out-Null
  Write-TestFile $dr 'lnk/a.txt' "x`ny`n"
  Write-TestFile $dr 'b.txt' "b1`nb2`n"
  $drHead = Save-TestCommit $dr 'direct'
  $noIndex = @{ GIT_INDEX_FILE = (Join-Path $dr '.git\no_such_index') }
  $outside3 = Join-Path $Work 'outside3'
  Write-TestFile $outside3 'a.txt' "x`r`ny`r`n"
  Remove-Item -LiteralPath (Join-Path $dr 'lnk') -Recurse -Force
  New-Item -ItemType Junction -Path (Join-Path $dr 'lnk') -Target $outside3 | Out-Null
  $linkEntry = @(@{ Code = ' M'; Path = 'lnk/a.txt' })
  $sorted = Get-L2RealChanges $dr $linkEntry $drHead $drHead $noIndex
  Check '03.12 review (direct call): " M" behind a junction, the bytes = HEAD with CRLF - a change (no diff-files records: an empty index)' ((@($sorted.Real).Count -eq 1) -and (@($sorted.Same).Count -eq 0))
  $sorted = Use-Spoiled 'Get-L2RealChanges' ' -and (-not (Get-L2LinkOnPath $RepoDir $path))' '' { Get-L2RealChanges $dr $linkEntry $drHead $drHead $noIndex }
  Check '03.12 review spoil caught (no link guard, direct call): the file behind the junction counted Same' (($sorted -is [hashtable]) -and (@($sorted.Same) -contains 'lnk/a.txt'))
  [IO.Directory]::Delete((Join-Path $dr 'lnk'), $false)

  "== 03.12 review: the check after the switch (HeadSha = TargetSha) - an eternal M, a file that is not the version"
  # A blob committed with CRLF, then .gitattributes "*.txt text": git always takes the checked-out file for modified (it would
  # normalise CRLF to LF on add). Before 03.12 the check after the switch rolled such an update back.
  Invoke-TestGit $seed @('checkout', '-q', '-b', 'eternal', $v1) | Out-Null
  [IO.File]::WriteAllBytes((Join-Path $seed 'eternal.txt'), $Utf8.GetBytes("one`r`ntwo`r`n"))
  Invoke-TestGit $seed @('-c', 'core.autocrlf=false', 'add', 'eternal.txt') | Out-Null
  Invoke-TestGit $seed @('-c', 'user.name=L2 Test', '-c', 'user.email=test@example.invalid', 'commit', '-q', '-m', 'a CRLF blob') | Out-Null
  Write-TestFile $seed '.gitattributes' "*.txt text`n"
  Invoke-TestGit $seed @('-c', 'core.autocrlf=false', 'add', '.gitattributes') | Out-Null
  Invoke-TestGit $seed @('-c', 'user.name=L2 Test', '-c', 'user.email=test@example.invalid', 'commit', '-q', '-m', 'text attribute') | Out-Null
  $ve1 = Get-Head $seed
  Write-TestFile $seed 'README.txt' 've2'
  Invoke-TestGit $seed @('-c', 'core.autocrlf=false', 'add', 'README.txt') | Out-Null
  Invoke-TestGit $seed @('-c', 'user.name=L2 Test', '-c', 'user.email=test@example.invalid', 'commit', '-q', '-m', 've2') | Out-Null
  $ve2 = Get-Head $seed
  $BareEternal = Join-Path $Work 'eternal.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $Bare, $BareEternal) | Out-Null
  Invoke-TestGit $seed @('push', '-q', '--force', $BareEternal, "${ve2}:refs/heads/main") | Out-Null
  $spNoAfterCheck = @('$sorted = Get-L2RealChanges $RootDir $differ $Spec.TargetSha $Spec.TargetSha $indexEnv', '$sorted = @{ Real = $differ; Same = @() }')
  $spNoAfterMeta = @('$sorted = Get-L2RealChanges $RootDir $left $Spec.TargetSha $Spec.TargetSha', '$sorted = @{ Real = $left; Same = @() }')
  $spOldHead = @('$sorted = Get-L2RealChanges $RootDir $differ $Spec.TargetSha $Spec.TargetSha $indexEnv', '$sorted = Get-L2RealChanges $RootDir $differ ((Invoke-L2Git $RootDir @(''rev-parse'', ''HEAD'')).Out.Trim()) $Spec.TargetSha $indexEnv')
  $spAllSame = @('if ($same) { $sorted.Same += $path } else { $sorted.Real += $entry }', '$sorted.Same += $path')
  foreach ($spoil in @(@('w11', 'no relaxation in the check', $spNoAfterCheck, 'The folder does not match the version after the switch: M eternal\.txt'), @('w12', 'no relaxation in git status', $spNoAfterMeta, 'git status is not clean after the switch: +M eternal\.txt'))) {
    $proj = New-ProjectLf $spoil[0] $ve1 $BareEternal
    $spoiledStep = New-SpoiledStep $proj $spoil[2][0] $spoil[2][1]
    $hash0 = Get-TreeHash $proj
    $log = Invoke-Step23 $proj @('-Branch', 'main') $BareEternal -StepFile "$spoiledStep"
    Check "03.12 review spoil caught ($($spoil[1])): the eternal M rolls the update back" ($spoiledStep -and ((Get-LastLine $log) -match "^SETUP 23 FAILED: $($spoil[3]).*The project files are back as they were") -and ((Get-Head $proj) -eq $ve1) -and ((Get-TreeHash $proj) -eq $hash0))
  }
  $w11 = Join-Path $Work 'w11'
  $log = Invoke-Step23 $w11 @('-Branch', 'main') $BareEternal
  Check '03.12 review: the eternal M (a CRLF blob, "*.txt text") - FINISHED, HEAD ve2 on main, README ve2' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $w11) -eq $ve2) -and ((Get-Branch $w11) -eq 'main') -and ((Read-TestFile $w11 'README.txt') -eq 've2'))
  Check '03.12 review: the eternal M - the log says why: in the check and in git status after the switch, eternal.txt named each time' (($log -match '(?m)^  1 file\(s\) match the version \(or differ from it only in line endings\) - left as they are:\r?\n    eternal\.txt') -and ($log -match '(?m)^  git status: 1 file\(s\) match the version \(or differ from it only in line endings\) - left as they are:\r?\n    eternal\.txt'))
  # A file that is not the version after the switch (written at "== Check ==") is still an error.
  $w13 = New-ProjectLf 'w13' $v1
  $hash0 = Get-TreeHash $w13
  $log = Invoke-Step23 $w13 @('-Branch', 'main') -Rules @("== Check ==`t1`twrite:README.txt|v1")
  Check '03.12 review: README of the old version written at "== Check ==" - FAILED: The folder does not match the version after the switch: M README.txt, back as they were' (((Get-LastLine $log) -match '^SETUP 23 FAILED: The folder does not match the version after the switch: M README\.txt.*The project files are back as they were') -and ((Get-Head $w13) -eq $v1) -and ((Get-TreeHash $w13) -eq $hash0))
  $spoiledStep = New-SpoiledStep $w13 $spOldHead[0] $spOldHead[1]
  $log = Invoke-Step23 $w13 @('-Branch', 'main') -Rules @("== Check ==`t1`twrite:README.txt|v1") -StepFile "$spoiledStep"
  Check '03.12 review spoil caught (the check compares with the old HEAD too): not "The folder does not match ... M README.txt"' ($spoiledStep -and (Get-LastLine $log) -and (-not ((Get-LastLine $log) -match 'The folder does not match the version after the switch: M README\.txt')))
  $spoiledStep = New-SpoiledStep $w13 $spAllSame[0] $spAllSame[1]
  $log = Invoke-Step23 $w13 @('-Branch', 'main') -Rules @("== Check ==`t1`twrite:README.txt|other text") -StepFile "$spoiledStep"
  Check '03.12 review spoil caught (every file counted Same): a README that is neither version passes the check' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED'))
  # Direct calls with HeadSha = TargetSha (the rule of the check after the switch).
  Write-TestFile $dr 'b.txt' "b1`r`nb2`r`n"
  $sorted = Get-L2RealChanges $dr @(@{ Code = ' M'; Path = 'b.txt' }) $drHead $drHead
  Check '03.12 review (direct, HeadSha = TargetSha): line endings only vs the target - Same' (@($sorted.Same) -contains 'b.txt')
  Write-TestFile $dr 'b.txt' 'b3'
  $sorted = Get-L2RealChanges $dr @(@{ Code = ' M'; Path = 'b.txt' }) $drHead $drHead
  Check '03.12 review (direct, HeadSha = TargetSha): other content - Real' ((@($sorted.Real).Count -eq 1) -and (@($sorted.Same).Count -eq 0))
  Remove-Item -LiteralPath (Join-Path $dr 'b.txt')
  $sorted = Get-L2RealChanges $dr @(@{ Code = ' D'; Path = 'b.txt' }) $drHead $drHead
  Check '03.12 review (direct, HeadSha = TargetSha): " D" of a path the target has - Real' ((@($sorted.Real).Count -eq 1) -and (@($sorted.Same).Count -eq 0))

  "== 03.12 review: big files are not normalised; the undo of a ZIP install with a CRLF file"
  $bigFile = Join-Path $Work 'big crlf.txt'
  [IO.File]::WriteAllBytes($bigFile, $Utf8.GetBytes("line one`r`nline two`r`n"))
  $gitId = Invoke-TestGit $null @('hash-object', '--no-filters', $bigFile)
  $idsSmall = @(Get-L2ContentIds $bigFile)
  $idsBig = @(Get-L2ContentIds $bigFile 8)
  Check '03.12 review: a file over the limit (8 bytes here, 256 MB in the step) - one id, its bytes as they are hashed as a stream = git hash-object; under the limit - the LF variant too' (($idsBig.Count -eq 1) -and ($idsBig[0] -eq $gitId) -and ($idsSmall.Count -eq 2) -and ($idsSmall[0] -eq $gitId))
  $idsSpoiled = Use-Spoiled 'Get-L2ContentIds' 'if ($length -gt $MaxBytes) {' 'if ($false) {' { @(Get-L2ContentIds $bigFile 8) }
  Check '03.12 review spoil caught (the limit ignored): more than one id over the limit' (@($idsSpoiled).Count -gt 1)
  $z10 = New-ZipProject 'z10'
  $log = Invoke-Step23 $z10 @('-Branch', 'main', '-NoAutoCrlf')
  $bk = Get-Backup $z10
  Write-TestFile $z10 '.gitignore' ($seedV2['.gitignore'] -replace "`n", "`r`n")
  $spoiledStep = New-SpoiledStep $z10 $spNoEol[0] $spNoEol[1]
  $log = Invoke-Step23 $z10 @('-Undo', '-NoAutoCrlf') -StepFile "$spoiledStep"
  Check '03.12 review spoil caught (no line endings): the undo of a ZIP install with a CRLF .gitignore stops on Local changes' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: Local changes in tracked files \(1,') -and (Test-Path -LiteralPath (Join-Path $z10 '.git')))
  $log = Invoke-Step23 $z10 @('-Undo', '-NoAutoCrlf')
  Check '03.12 review: the undo of a ZIP install with a CRLF .gitignore - UNDO FINISHED, the file named, no .git, the CRLF file in aside\, .gitignore of v1 back' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ($log -match '(?m)^1 file\(s\) differ only in line endings - not counted as changes:\r?\n  \.gitignore') -and (-not (Test-Path -LiteralPath (Join-Path $z10 '.git'))) -and ([IO.File]::ReadAllText((Join-Path $bk.FullName 'aside\.gitignore')) -ceq ($seedV2['.gitignore'] -replace "`n", "`r`n")) -and ((Read-TestFile $z10 '.gitignore') -eq $seedV1['.gitignore'].Trim()))

  "== finding 12: the locks"
  $l12 = New-Project 'l12' $v1
  $logFile = Join-Path $l12 'setup\logs\23_update.log'
  New-Item -ItemType Directory -Force -Path (Split-Path $logFile) | Out-Null
  [IO.File]::WriteAllText($logFile, "23_update of an earlier run`r`n", $Utf8)
  $lock09 = Enter-L2StepLock (Join-Path $l12 'setup\logs\09_build_bots.lock') ''
  try { $log = Invoke-Step23 $l12 @('-Branch', 'main') -KeepLog } finally { $lock09.Dispose() }
  Check 'a held 09 lock: FAILED: Step 09 (build) is running; the log is not truncated; nothing changed' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Step 09 \(build\) is running') -and ($log -match 'of an earlier run') -and ((Get-Head $l12) -eq $v1))
  $hintLogs.h_upd_09_busy = $log
  $lock23 = Enter-L2StepLock (Join-Path $l12 'setup\logs\23_update.lock') 'x'
  try { $log = Invoke-Step23 $l12 @('-Undo') -KeepLog } finally { $lock23.Dispose() }
  Check 'a held 23 lock: UNDO FAILED: Another update is running; the log kept' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: Another update is running') -and ($log -match 'of an earlier run'))
  $hintLogs.h_upd_busy = $log
  Write-TestFile $l12 'server/game/config/server.ini' 'x=1'
  $log = Invoke-Step23 $l12 @('-Branch', 'main', '-Build')
  $seen = "$(Read-TestFile $l12 'setup\logs\fake09_token.txt')" -split '\|'
  Check 'the fake 09 started by 23 sees $env:L2SP_UPDATE_TOKEN equal to the token in 23_update.lock' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($seen.Count -eq 2) -and ($seen[0].Length -ge 16) -and ($seen[0] -eq $seen[1]))
  $failFlag = Join-Path $l12 'setup\logs\fake09_fail.txt'
  [IO.File]::WriteAllText((Join-Path $l12 'setup\logs\09_build_bots.log'), "SETUP 09 FAILED: an earlier build`r`n", $Utf8)
  [IO.File]::WriteAllText($failFlag, 'fail', $Utf8)
  $log = Invoke-Step23 $l12 @('-Branch', 'main', '-Build')
  Check 'up to date, the last 09 failed: step 09 runs again (it fails again here) - FAILED: step 09 failed' (($log -match 'Already up to date') -and ($log -match 'The last step 09 did not finish - it runs again') -and ((Get-LastLine $log) -match '^SETUP 23 FAILED: step 09 failed'))
  $hintLogs.h_upd_09 = $log
  Remove-Item -LiteralPath $failFlag
  $log = Invoke-Step23 $l12 @('-Branch', 'main', '-Build')
  Check 'up to date, the last 09 failed, the build fixed: step 09 runs again, FINISHED' (($log -match 'The last step 09 did not finish - it runs again') -and ($log -match 'Step 09 finished') -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED'))
  [IO.File]::WriteAllText($failFlag, 'fail', $Utf8)
  $log = Invoke-Step23 $l12 @('-Undo', '-Build')
  Check 'git undo with a failed step 09: UNDO FAILED: step 09 failed, HEAD v1, the record stays' (((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: step 09 failed') -and ((Get-Head $l12) -eq $v1) -and ((Get-Before $l12).commit -eq $v1))
  Remove-Item -LiteralPath $failFlag
  $log = Invoke-Step23 $l12 @('-Undo', '-Build')
  Check 'git undo again: HEAD at the record already - only step 09, UNDO FINISHED, the record removed' (($log -match 'only step 09 runs again') -and ($log -match 'Step 09 finished') -and ((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and (-not (Get-Before $l12)) -and ((Get-Head $l12) -eq $v1))
  # The real step 09 of this tree, run alone through the wrapper (no server folder: it stops at "not unpacked yet" after the locks).
  $l9 = Join-Path $Work 'real09'
  New-Item -ItemType Directory -Force -Path (Join-Path $l9 'setup\logs') | Out-Null
  Copy-Item -LiteralPath (Join-Path $Root 'setup\09_build_bots.ps1') -Destination (Join-Path $l9 'setup\09_build_bots.ps1')
  $real09 = Join-Path $l9 'setup\09_build_bots.ps1'
  $lock23 = Enter-L2StepLock (Join-Path $l9 'setup\logs\23_update.lock') 'tok12345678'
  try {
    Remove-Item -LiteralPath 'Env:\L2SP_UPDATE_TOKEN' -ErrorAction SilentlyContinue
    $log = Invoke-Step23 $l9 @() -Plain -StepFile $real09 -LogName '09_build_bots.log'
    Check 'real 09, the 23 lock held, no token: SETUP 09 FAILED: Step 23 (update) is running' ((Get-LastLine $log) -match '^SETUP 09 FAILED: Step 23 \(update\) is running')
    $hintLogs.h_09_upd = $log
    $env:L2SP_UPDATE_TOKEN = 'tok12345678'
    $log = Invoke-Step23 $l9 @() -Plain -StepFile $real09 -LogName '09_build_bots.log'
    Check 'real 09 with the token: passes the locks, stops on "not unpacked yet"' ((Get-LastLine $log) -match '^SETUP 09 FAILED: server\\ is not unpacked yet')
  } finally { $lock23.Dispose(); Remove-Item -LiteralPath 'Env:\L2SP_UPDATE_TOKEN' -ErrorAction SilentlyContinue }
  $lock09 = Enter-L2StepLock (Join-Path $l9 'setup\logs\09_build_bots.lock') ''
  try { $log = Invoke-Step23 $l9 @() -Plain -StepFile $real09 -LogName '09_build_bots.log' -KeepLog } finally { $lock09.Dispose() }
  Check 'real 09, its own lock held: SETUP 09 FAILED: Another build is running, the log of the running build kept' (((Get-LastLine $log) -match '^SETUP 09 FAILED: Another build is running') -and ($log -match 'not unpacked yet'))
  $hintLogs.h_09_busy = $log
  Copy-Item -LiteralPath $Step23 -Destination (Join-Path $l9 'setup\23_update.ps1')
  $log = Invoke-Step23 $l9 @('-Branch', 'main')
  Check 'step 23 without its engine: FAILED: setup\23_update_tree.ps1 is missing' ((Get-LastLine $log) -match '^SETUP 23 FAILED: setup\\23_update_tree\.ps1 is missing')
  $flag = Join-Path $Work 'killed.flag'
  $killedLock = Join-Path $Work 'killed.lock'
  $holder = Start-Process -FilePath 'powershell.exe' -PassThru -WindowStyle Hidden -ArgumentList @('-NoProfile', '-Command', "`$s = New-Object IO.FileStream('$killedLock', 'OpenOrCreate', 'ReadWrite', 'Read'); [IO.File]::WriteAllText('$flag', 'held'); Start-Sleep -Seconds 120")
  for ($wait = 0; ($wait -lt 300) -and (-not (Test-Path -LiteralPath $flag)); $wait++) { Start-Sleep -Milliseconds 100 }
  $heldThen = (Test-L2StepLock $killedLock).Held
  Stop-Process -Id $holder.Id -Force
  $holder.WaitForExit()
  Check 'a killed holder: held while it lives, free after Stop-Process -Force' ($heldThen -and (-not (Test-L2StepLock $killedLock).Held))

  "== the hints of the wizard (setup\00_wizard.ps1, Get-L2LogView) on the real logs of these runs"
  Set-Item function:Read-L2Text (Get-Body (Join-Path $Root 'setup\00_wizard.ps1') 'Read-L2Text')
  Set-Item function:Get-L2LogView (Get-Body (Join-Path $Root 'setup\00_wizard_steps.ps1') 'Get-L2LogView')
  function T { param($key) return $key }
  $Logs = Join-Path $Work 'wizard_logs'
  New-Item -ItemType Directory -Force -Path $Logs | Out-Null
  foreach ($hintKey in ($hintLogs.Keys | Sort-Object)) {
    [IO.File]::WriteAllText((Join-Path $Logs 'step.log'), $hintLogs[$hintKey], $Utf8)
    $view = Get-L2LogView 'step.log'
    $endKey = if ($hintKey -eq 'h_upd_rollback_only') { 'h_finished' } else { 'h_failed' }
    Check "log view: $endKey and $hintKey" ((@($view.Hints) -contains $endKey) -and (@($view.Hints) -contains $hintKey))
  }
  [IO.File]::WriteAllText((Join-Path $Logs 'step.log'), $hintLogs.h_upd_putback, $Utf8)
  $view = Get-L2LogView 'step.log'
  Check 'section 9: a log with "putting the files back is not finished" gets only that hint (no "the folder is as it was" of h_upd_held)' ((@($view.Hints) -contains 'h_upd_putback') -and (@($view.Hints).Count -eq 2) -and ($hintLogs.h_upd_putback -match 'Files held by a program'))
  foreach ($pair in @(@($heldUndoLog, 'h_upd_held_undo', 'h_upd_held'), @($undoBuildLog, 'h_upd_09_undo', 'h_upd_09'), @($hintLogs.h_upd_local_undo, 'h_upd_local_undo', 'h_upd_local'))) {
    [IO.File]::WriteAllText((Join-Path $Logs 'step.log'), $pair[0], $Utf8)
    $view = Get-L2LogView 'step.log'
    Check "finding 4: the log of an undo gives $($pair[1]), not $($pair[2])" ((@($view.Hints) -contains $pair[1]) -and (-not (@($view.Hints) -contains $pair[2])))
  }
  "== the git commands of the step (ADR-0010 section 3), param() everywhere"
  foreach ($scriptFile in $Step23, $Engine, $Restore) {
    $errs = $null; $tokens = $null
    $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs)
    $strings = @($ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or ($node -is [System.Management.Automation.Language.ExpandableStringExpressionAst]) }, $true) | ForEach-Object { "$($_.Value)".Trim() })
    $bad = @($strings | Where-Object { ($_ -cin 'checkout', 'reset', 'clean', 'stash', '-f', '--force', '--hard') -or ($_ -like 'checkout*' -and $_ -ne 'checkout-index') })
    $name = Split-Path -Leaf $scriptFile
    Check "$name : no git checkout / reset / clean / stash, no -f / --force / --hard$(if ($bad) { ': ' + ($bad -join ', ') })" ($bad.Count -eq 0)
    $text = [IO.File]::ReadAllText($scriptFile)
    $indexCalls = [regex]::Matches($text, "'checkout-index'[^)]*").Value
    Check "$name : checkout-index only with --prefix" (-not ($indexCalls | Where-Object { $_ -notmatch '--prefix=' }))
    $recurse = @(($text -split "`r?`n") | Where-Object { ($_ -match 'Remove-Item') -and ($_ -match '-Recurse') })
    Check "$name : Remove-Item -Recurse only on new\ and on a .git made by the step" (-not ($recurse | Where-Object { $_ -notmatch '\$newDir|\$gitDir -Recurse|\$gitPath' }))
    $noParam = @($ast.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true) | Where-Object { $_.Parameters -or (-not $_.Body.ParamBlock) } | ForEach-Object { $_.Name })
    Check "$name : every function declares its parameters with param()$(if ($noParam) { ': ' + ($noParam -join ', ') })" ($noParam.Count -eq 0)
    Check "$name : ASCII only" (-not ([IO.File]::ReadAllBytes($scriptFile) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  }
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -eq 0) { "ALL OK, $($script:Checks)" } else { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
