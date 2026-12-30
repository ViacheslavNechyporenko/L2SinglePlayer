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
#  - owner's quiz 03.12 (the bots' world): the copy of the data without kb\ / map\ / map_cache\ / agent.ini / reports\, -RestoreWorld (refusals,
#    a run killed in the middle, -Ledger), -Branch X -WorldCopy (back after a switch, untouched after a failed or rolled back one),
#    the line of a return to an older version, the world formats in tx.txt and the warning, the old datapack overlay moved away
#    (with its original back; not by a ZIP switch, not by -Undo); spoiled copies of the step (setup\23_spoil.ps1) for each.
#  - the review of 03.12: a return that stops in the middle (the end line, the same command finishes it, the backup goes back), a
#    failed return with -WorldCopy (step 09 still runs, then FAILED), the overlay finished by the next run (killed after the switch,
#    .tmp of the original, ls-tree failing, left files of both kinds), links in the world, copies that are not whole, paths outside
#    backup\, -Undo with -WorldCopy. Review 2: an unfinished overlay of the last update stops the run, a build owed by tx.txt
#    (build=pending) runs later, the .tmp of a failed move goes at once (or is named), HEAD moved away - the overlay not touched.
#  - owner's word 29.12: a git that fails the download without a word (a stand-in git.exe in front of PATH: every call goes to the real
#    git, only fetch ends with the given code and text) - the log names the exit code; the text of git, when there is one, stays as it is.
# The functions of setup\23_world.ps1 on temporary folders: tools\setup_test\WorldTest.ps1. The overlay and the build owed
# (setup\23_update_overlay.ps1) run here inside the step; New-SpoiledStepText spoils that file too.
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
$World = Join-Path $Root 'setup\23_world.ps1'
$Overlay = Join-Path $Root 'setup\23_update_overlay.ps1'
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
  [switch]$AutoCrlf, [switch]$NoAutoCrlf, [int]$ExtraMax = 0, [switch]$Plain, [string]$WorldCopy = '', [string]$RestoreWorld = '', [switch]$Ledger)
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
if ($WorldCopy) { $splat.WorldCopy = $WorldCopy }
if ($RestoreWorld) { $splat.RestoreWorld = $RestoreWorld }
if ($Ledger) { $splat.Ledger = $true }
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
# A stand-in git.exe (its folder is returned): every call goes to the real git (L2TEST_GIT); fetch writes L2TEST_FETCH_SAYS to the error
# output ('|' - a new line; nothing when empty) and ends with the code L2TEST_FETCH_CODE.
function New-FetchFailGit {
  param()
  $folder = Join-Path $Work 'mute_git'
  [void][IO.Directory]::CreateDirectory($folder)
  Add-Type -OutputType ConsoleApplication -OutputAssembly (Join-Path $folder 'git.exe') -TypeDefinition @'
using System;
using System.Diagnostics;
public static class L2FetchFailGit {
  public static int Main(string[] args) {
    if (Array.IndexOf(args, "fetch") >= 0) {
      string says = Environment.GetEnvironmentVariable("L2TEST_FETCH_SAYS");
      if (!string.IsNullOrEmpty(says)) Console.Error.Write(says.Replace("|", "\n") + "\n");
      return int.Parse(Environment.GetEnvironmentVariable("L2TEST_FETCH_CODE"));
    }
    string line = Environment.CommandLine;
    int end = line.StartsWith("\"") ? line.IndexOf('"', 1) + 1 : line.IndexOf(' ');
    ProcessStartInfo info = new ProcessStartInfo(Environment.GetEnvironmentVariable("L2TEST_GIT"), end > 0 ? line.Substring(end).TrimStart() : "");
    info.UseShellExecute = false;
    Process p = Process.Start(info);
    p.WaitForExit();
    return p.ExitCode;
  }
}
'@
  return $folder
}
# Step 23 (-Branch main) with that git first in PATH of its process only; returns the text of its log.
function Invoke-FetchFail {
  param($gitFolder, $proj, $code, $says, $StepFile = '')
  $pathKeep = $env:PATH
  $env:L2TEST_GIT = (Get-Command git -CommandType Application | Select-Object -First 1).Source
  $env:L2TEST_FETCH_CODE = $code
  $env:L2TEST_FETCH_SAYS = $says
  $env:PATH = "$gitFolder;$pathKeep"
  try { return (Invoke-Step23 $proj @('-Branch', 'main') -StepFile $StepFile) }
  finally {
    $env:PATH = $pathKeep
    foreach ($name in 'L2TEST_GIT', 'L2TEST_FETCH_CODE', 'L2TEST_FETCH_SAYS') { Remove-Item -LiteralPath "Env:\$name" -ErrorAction SilentlyContinue }
  }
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
# A spoiled copy of the step itself (its engine and 23_world.ps1 the real ones): setup\23_spoil.ps1 = the step text with $old replaced
# by $new; when $old is in setup\23_update_overlay.ps1 instead - setup\23_spoil_overlay.ps1 = that text spoiled, and setup\23_spoil.ps1
# = the step dot-sourcing it. $null when $old is in neither.
function New-SpoiledStepText {
  param($proj, $old, $new)
  $stepText = [IO.File]::ReadAllText($Step23)
  $spoiledStep = Join-Path $proj 'setup\23_spoil.ps1'
  if ($stepText.Contains($old)) {
    [IO.File]::WriteAllText($spoiledStep, $stepText.Replace($old, $new), $Utf8)
    return $spoiledStep
  }
  $overlayText = [IO.File]::ReadAllText($Overlay)
  $anchor = "Join-Path `$PSScriptRoot '23_update_overlay.ps1'"
  if ((-not $overlayText.Contains($old)) -or (-not $stepText.Contains($anchor))) { return $null }
  [IO.File]::WriteAllText((Join-Path $proj 'setup\23_spoil_overlay.ps1'), $overlayText.Replace($old, $new), $Utf8)
  [IO.File]::WriteAllText($spoiledStep, $stepText.Replace($anchor, "Join-Path `$PSScriptRoot '23_spoil_overlay.ps1'"), $Utf8)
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
  foreach ($partFile in $Step23, $Engine, $Restore, $World, $Overlay) { Copy-Item -LiteralPath $partFile -Destination (Join-Path $seed "setup\$(Split-Path -Leaf $partFile)") }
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
  $txP1 = @([IO.File]::ReadAllLines((Join-Path $bk.FullName 'tx.txt')))
  Check '03.12 world: v1 -> v2 (no world_format.txt in either) - tx.txt world_format_from=1, world_format_to=1, the log says so; no warning, no "return" line (v1 is in v2)' (($txP1 -contains 'world_format_from=1') -and ($txP1 -contains 'world_format_to=1') -and ($log -match 'World format \(setup\\world_format\.txt\): the current version 1, the target 1\.') -and (-not ($log -match 'WARNING: the world format')) -and (-not ($log -match 'return to an older')))
  Check '03.12 overlay: v1 -> v2 without src\datapack - the log says no file of the old overlay is gone' ($log -match 'Datapack overlay: no file of the old src\\datapack is gone from the new version\.')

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
  Check '03.12 world: the undo names the button of step 8 and 23_update.bat -RestoreWorld <the backup of the update>; the data itself as it was' (($log -match "use the button 'Return the bots' data from a copy' of step 8 of the wizard, or run setup\\23_update\.bat -RestoreWorld `"backup\\update_\S+`" \(the server stopped\)") -and (Test-TestFile $p1 'server\game\data\aibots\memory\bot.json') -and (-not (Test-Path -Path (Join-Path $p1 'backup\world_*'))))
  Check 'undo: finding 11 for the undo snapshot' (Test-Manifest $ubk.FullName $log)
  $log = Invoke-Step23 $p1 @('-Undo')
  Check 'undo without a record: SETUP 23 UNDO FAILED: Nothing to undo' ((Get-LastLine $log) -match '^SETUP 23 UNDO FAILED: Nothing to undo')
  $hintLogs = @{ h_upd_nothing = $log }

  "== switch to another branch and back"
  $log = Invoke-Step23 $p1 @('-Branch', 'stage')
  Check 'switch to stage: FINISHED, on stage at its tip, stage.txt there; the log says main -> stage' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Branch $p1) -eq 'stage') -and ((Get-Head $p1) -eq $stageSha) -and ((Read-TestFile $p1 'stage.txt') -eq 'stage') -and ($log -match "Updated: main $($v1.Substring(0, 7)) -> stage $($stageSha.Substring(0, 7))"))
  $noDbLine = 'WARNING: branch stage does not know the database in the game folder (database\) - with it the server does not start until the way back (setup\23_update_undo.bat).'
  Check '30.12 the switch says nothing of a database: this folder has none of its own' (-not $log.Contains('does not know the database in the game folder'))
  $log = Invoke-Step23 $p1 @('-Undo')
  Check 'undo of the switch: back on main at v1' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ((Get-Branch $p1) -eq 'main') -and ((Get-Head $p1) -eq $v1))
  # 30.12 (owner's word): the same with a database in the folder - the branches here have no setup\32_local_db_run.ps1 and do not name
  # /database/ in .gitignore, as main and stage of December 2026: said before the switch, and the database stays there and back.
  Write-TestFile $p1 'database/local_db.json' '{"format": 1, "state": "ready"}'
  Write-TestFile $p1 'database/data/ibdata1' 'the characters'
  $dbHash = Get-TreeHash (Join-Path $p1 'database')
  $log = Invoke-Step23 $p1 @('-Branch', 'stage')
  Check '30.12 a switch with a database in the folder to a branch that does not know it: the WARNING after the line of the branch and before the switch, FINISHED, the database as it was' ($log.Contains($noDbLine) -and ($log.IndexOf($noDbLine) -gt $log.IndexOf('Branch stage of the main repository: ')) -and ($log.IndexOf($noDbLine) -lt $log.IndexOf('Updated: main')) -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Branch $p1) -eq 'stage') -and ((Get-TreeHash (Join-Path $p1 'database')) -eq $dbHash))
  $log = Invoke-Step23 $p1 @('-Undo')
  Check '30.12 the way back from it: UNDO FINISHED, on main at v1, the database as it was' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ((Get-Branch $p1) -eq 'main') -and ((Get-Head $p1) -eq $v1) -and ((Get-TreeHash (Join-Path $p1 'database')) -eq $dbHash))
  $dbNotes = & {
    $said = New-Object Collections.Generic.List[string]
    function Log { param($line) $said.Add($line) }
    function Invoke-L2Git { param($RepoDir, [string[]]$GitArgs) return $dbAnswer }
    Set-Item function:Write-L2DbBranchNote (Get-Body $Step23 'Write-L2DbBranchNote')
    foreach ($dbAnswer in @{ Code = 0; Out = '' }, @{ Code = 0; Out = "setup/32_local_db_run.ps1`n" }, @{ Code = 128; Out = '' }) { $before = $said.Count; Write-L2DbBranchNote $p1 'dev' 'tip'; $said.Count - $before }
  }
  Check "30.12 the note of the database: a branch without its start - said, with it - not, git without an answer - not ($($dbNotes -join ', '))" (($dbNotes -join ',') -eq '1,0,0')
  Remove-Item -LiteralPath (Join-Path $p1 'database') -Recurse -Force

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
  Check 'a failed download: FAILED: Download failed: <what git said>, HEAD the same' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Download failed: .*no_such_repo') -and (-not $log.Contains('gave no reason')) -and ((Get-Head $p4) -eq $v1))
  $hintLogs.h_download = $log
  $muteGit = New-FetchFailGit
  $log = Invoke-FetchFail $muteGit $p4 '-1073741819' ''
  Check "29.12: git fails the download without a word - FAILED names it and the exit code, HEAD the same ($(Get-LastLine $log))" (((Get-LastLine $log) -ceq 'SETUP 23 FAILED: Download failed: git gave no reason (exit code -1073741819). The project files are not changed (.git may keep the downloaded branch).') -and ((Get-Head $p4) -eq $v1))
  $log = Invoke-FetchFail $muteGit $p4 '7' '   |'
  Check "29.12: git writes only empty lines - the same words, exit code 7 ($(Get-LastLine $log))" ((Get-LastLine $log).StartsWith('SETUP 23 FAILED: Download failed: git gave no reason (exit code 7). ', [StringComparison]::Ordinal))
  $log = Invoke-FetchFail $muteGit $p4 '128' 'fatal: line one|  line two'
  Check "29.12: git says why - its text as it is, no word about a missing reason ($(Get-LastLine $log))" ((Get-LastLine $log).StartsWith('SETUP 23 FAILED: Download failed: fatal: line one / line two The project files are not changed', [StringComparison]::Ordinal) -and (-not $log.Contains('gave no reason')))
  $spoiledStep = New-SpoiledStepText $p4 '    if (-not $said) { $said = "git gave no reason (exit code $($fetch.Code))." }' ''
  $log = if ($spoiledStep) { Invoke-FetchFail $muteGit $p4 '-1073741819' '' $spoiledStep } else { '' }
  Check "29.12 spoil caught (the line taken out): the reason is empty again ($(Get-LastLine $log))" ($spoiledStep -and (Get-LastLine $log).StartsWith('SETUP 23 FAILED: Download failed: The project files are not changed', [StringComparison]::Ordinal))
  Remove-Item -LiteralPath (Join-Path $p4 'setup\23_spoil.ps1') -Force -ErrorAction SilentlyContinue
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
  Write-TestFile $z1 'setup/tmp/l2cnf_left.cnf' 'left by a closed window of step 02'
  # 05.12: the folder of a run (setup\tmp\<step>_<PID>_<start>) left by a closed window - inside it too.
  Write-TestFile $z1 'setup/tmp/02_4242_20261205101010123/l2cnf_run.cnf' 'left by a closed window of step 02 in its run folder'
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
  # 04.12 (owner's quiz): setup\tmp is not a leftover of the install (the .gitignore of the branch does not name it) - the control is
  # notes\mine.txt of the check above, a leftover outside src that IS moved.
  Check '04.12: setup\tmp (the temporary files of steps 02 / 02a / 05) stays in place, not moved to files\' ((Test-TestFile $z1 'setup\tmp\l2cnf_left.cnf') -and (-not (Test-TestFile $bk.FullName 'files\setup\tmp\l2cnf_left.cnf')) -and (-not ($log -match 'setup/tmp/l2cnf_left\.cnf')))
  Check '05.12: the run folder setup\tmp\02_<PID>_<start> stays in place with its file, not moved to files\' ((Test-TestFile $z1 'setup\tmp\02_4242_20261205101010123\l2cnf_run.cnf') -and (-not (Test-TestFile $bk.FullName 'files\setup\tmp\02_4242_20261205101010123\l2cnf_run.cnf')) -and (-not ($log -match 'setup/tmp/02_4242_')))
  Check 'findings 2 and 7 (ZIP): the things in the way are in files\, the version in place' (((Read-TestFile $bk.FullName 'files\foo') -eq 'zip foo') -and ((Read-TestFile $bk.FullName 'files\baz\x.tmp') -eq 'zip tmp') -and ((Read-TestFile $bk.FullName 'files\ign') -eq 'zip ign') -and ((Read-TestFile $z1 'foo/bar.txt') -eq 'bar of the branch') -and ((Read-TestFile $z1 'baz') -eq 'baz of the branch'))
  $before = Get-Before $z1
  Check '03.12 overlay: a ZIP install - the overlay is not checked (the old version is not known), the log says so' ($log -match 'Datapack overlay: not checked - the old version is not known \(the first switch of a ZIP install\)\.')
  Check 'ZIP: the record says branch none, commit none, after v2; the data copy; finding 11'($before -and ($before.branch -eq 'none') -and ($before.commit -eq 'none') -and ($before.after -eq $v2) -and ((Read-TestFile $bk.FullName 'aibots_data\life.ini') -eq 'x=1') -and (Test-Manifest $bk.FullName $log))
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

  # Spoil of the two setup\tmp checks above: the engine without the exclusion of setup/tmp - both files go to files\ as leftovers.
  $z1t = New-ZipProject 'z1t'
  Write-TestFile $z1t 'setup/tmp/l2cnf_left.cnf' 'left by a closed window of step 02'
  Write-TestFile $z1t 'setup/tmp/02_4242_20261205101010123/l2cnf_run.cnf' 'left by a closed window of step 02 in its run folder'
  $spoiledStep = New-SpoiledStep $z1t ", ':(exclude)setup/tmp'" ''
  $log = Invoke-Step23 $z1t @('-Branch', 'main') -StepFile "$spoiledStep"
  $bkT = Get-Backup $z1t
  Check "04.12 / 05.12 spoil caught (no exclusion of setup/tmp): setup\tmp\l2cnf_left.cnf and the run folder's file moved to files\ ($(Get-LastLine $log))" ($spoiledStep -and $bkT -and (-not (Test-TestFile $z1t 'setup\tmp\l2cnf_left.cnf')) -and (-not (Test-TestFile $z1t 'setup\tmp\02_4242_20261205101010123\l2cnf_run.cnf')) -and (Test-TestFile $bkT.FullName 'files\setup\tmp\l2cnf_left.cnf') -and (Test-TestFile $bkT.FullName 'files\setup\tmp\02_4242_20261205101010123\l2cnf_run.cnf'))

  # 14.12 (owner's quiz): tools\git (MinGit of step 28) is not a leftover - not of a ZIP install, not of a git copy - even when the
  # .gitignore of the branch does not name it (every branch before 14.12; v2 here); the git in use may run from it.
  $zg = New-ZipProject 'zg'
  Write-TestFile $zg 'tools/git/cmd/git.exe' 'MinGit of step 28'
  Write-TestFile $zg 'tools/git/etc/gitconfig' '[core]'
  $log = Invoke-Step23 $zg @('-Branch', 'main')
  $bkG = Get-Backup $zg
  Check "14.12: ZIP -> git copy (the .gitignore of v2 has no tools/git): tools\git stays in place, not moved to files\, not in the log ($(Get-LastLine $log))" (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $zg) -eq $v2) -and ((Read-TestFile $zg 'tools/git/cmd/git.exe') -eq 'MinGit of step 28') -and (Test-TestFile $zg 'tools\git\etc\gitconfig') -and $bkG -and (-not (Test-TestFile $bkG.FullName 'files\tools\git\cmd\git.exe')) -and (-not ($log -match 'tools/git/')))
  $gg = New-Project 'gg' $v1
  Write-TestFile $gg 'tools/git/cmd/git.exe' 'MinGit of step 28'
  $log = Invoke-Step23 $gg @('-Branch', 'main')
  $bkGg = Get-Backup $gg
  Check "14.12: git copy v1 -> v2: tools\git stays in place, not moved, not in the log ($(Get-LastLine $log))" (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $gg) -eq $v2) -and ((Read-TestFile $gg 'tools/git/cmd/git.exe') -eq 'MinGit of step 28') -and (-not ($bkGg -and (Test-TestFile $bkGg.FullName 'files\tools\git\cmd\git.exe'))) -and (-not ($log -match 'tools/git/')))
  # Spoil of the ZIP check above: the engine without the exclusion of tools/git - tools\git\cmd\git.exe goes to files\ as a leftover.
  $zgs = New-ZipProject 'zgs'
  Write-TestFile $zgs 'tools/git/cmd/git.exe' 'MinGit of step 28'
  $spoiledStep = New-SpoiledStep $zgs " + @(':(exclude)tools/git')" ''
  $log = Invoke-Step23 $zgs @('-Branch', 'main') -StepFile "$spoiledStep"
  $bkGs = Get-Backup $zgs
  Check "14.12 spoil caught (no exclusion of tools/git): tools\git\cmd\git.exe moved to files\ ($(Get-LastLine $log))" ($spoiledStep -and $bkGs -and (-not (Test-TestFile $zgs 'tools\git\cmd\git.exe')) -and (Test-TestFile $bkGs.FullName 'files\tools\git\cmd\git.exe'))
  # 24.12 (owner's quiz "Launcher, local database"; step 32): database\ (the world of the local database) and tools\mariadb (its program)
  # are not leftovers of a ZIP install either - the .gitignore of an older target (v2 here) does not name them.
  $zl = New-ZipProject 'zl'
  Write-TestFile $zl 'database/local_db.json' '{"format":1,"state":"ready"}'
  Write-TestFile $zl 'database/data/l2jmobiusinterlude/characters.ibd' 'the world'
  Write-TestFile $zl 'tools/mariadb/bin/mariadbd.exe' 'MariaDB of step 32'
  $log = Invoke-Step23 $zl @('-Branch', 'main')
  $bkL = Get-Backup $zl
  Check "24.12: ZIP -> git copy (the .gitignore of v2 has no database/ and tools/mariadb/): database\ and tools\mariadb stay in place, not moved to files\, not in the log ($(Get-LastLine $log))" (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $zl) -eq $v2) -and ((Read-TestFile $zl 'database/data/l2jmobiusinterlude/characters.ibd') -eq 'the world') -and (Test-TestFile $zl 'database\local_db.json') -and ((Read-TestFile $zl 'tools/mariadb/bin/mariadbd.exe') -eq 'MariaDB of step 32') -and $bkL -and (-not (Test-TestFile $bkL.FullName 'files\database\local_db.json')) -and (-not (Test-TestFile $bkL.FullName 'files\tools\mariadb\bin\mariadbd.exe')) -and (-not ($log -match 'database/|tools/mariadb/')))
  # Spoils of the check above: the engine without the exclusion of database / of tools/mariadb - that part goes to files\ as a leftover.
  foreach ($localPart in @(@{ N = 'zls1'; Old = " + @(':(exclude)database')"; File = 'database\local_db.json' }, @{ N = 'zls2'; Old = " + @(':(exclude)tools/mariadb')"; File = 'tools\mariadb\bin\mariadbd.exe' })) {
    $zls = New-ZipProject $localPart.N
    Write-TestFile $zls 'database/local_db.json' '{"format":1,"state":"ready"}'
    Write-TestFile $zls 'tools/mariadb/bin/mariadbd.exe' 'MariaDB of step 32'
    $spoiledStep = New-SpoiledStep $zls $localPart.Old ''
    $log = Invoke-Step23 $zls @('-Branch', 'main') -StepFile "$spoiledStep"
    $bkLs = Get-Backup $zls
    Check "24.12 spoil caught (no$($localPart.Old)): $($localPart.File) moved to files\ ($(Get-LastLine $log))" ($spoiledStep -and $bkLs -and (-not (Test-TestFile $zls $localPart.File)) -and (Test-TestFile $bkLs.FullName ('files\' + $localPart.File)))
  }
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
  "== 03.12 the bots' world: the copy of an update has no kb\, map\, map_cache\, agent.ini"
  $worldNow = [ordered]@{ 'memory\a.json' = 'a now'; 'memory\c.json' = 'c now'; 'chronicle.json' = 'chron now'; 'learned_routes.json' = 'routes now'; 'active.txt' = 'active now'
    'life.ini' = 'life now'; 'agent.ini' = 'agent now'; 'kb\npcs.json' = 'kb now'; 'map\index.html' = 'map now'; 'map_cache\v2\t.png' = 'tile now'; 'archive\s1\memory\z.json' = 'archive now' }
  $worldCopyFiles = [ordered]@{ 'memory\a.json' = 'a copy'; 'memory\b.json' = 'b copy'; 'chronicle.json' = 'chron copy'; 'learned_routes.json' = 'routes copy'; 'active.txt' = 'active copy'
    'life.ini' = 'life copy'; 'agent.ini' = 'agent copy'; 'kb\npcs.json' = 'kb copy' }
  function Add-TestWorld {
    param($proj, $copyRel)
    foreach ($rel in $worldNow.Keys) { Write-TestFile $proj "server\game\data\aibots\$rel" $worldNow[$rel] }
    if ($copyRel) {
      foreach ($rel in $worldCopyFiles.Keys) { Write-TestFile $proj "$copyRel\aibots_data\$rel" $worldCopyFiles[$rel] }
      Write-TestFile $proj "$copyRel\tx.txt" 'time=2000-01-01 00:00:00'
    }
  }
  function Get-WorldHash { param($proj) return (Get-TreeHash (Join-Path $proj 'server\game\data\aibots')) }
  function Get-WorldBackups { param($proj) return @(Get-ChildItem -LiteralPath (Join-Path $proj 'backup') -Directory -Filter 'world_*' -ErrorAction SilentlyContinue | Sort-Object Name) }
  function Get-WorldValue { param($proj, $rel) return (Read-TestFile $proj "server\game\data\aibots\$rel") }
  function Test-WorldFrom {
    param($proj, [string[]]$fromCopy, [string[]]$asItWas)
    $wrong = @($fromCopy | Where-Object { (Get-WorldValue $proj $_) -ne $worldCopyFiles[$_] }) + @($asItWas | Where-Object { (Get-WorldValue $proj $_) -ne $worldNow[$_] })
    return ($wrong.Count -eq 0)
  }
  $soulAndRoads = @('memory\a.json', 'memory\b.json', 'chronicle.json', 'learned_routes.json')
  $notTouched = @('memory\c.json', 'active.txt', 'life.ini', 'agent.ini', 'kb\npcs.json', 'map\index.html', 'map_cache\v2\t.png', 'archive\s1\memory\z.json')
  $wd = New-Project 'wd' $v1
  Add-TestWorld $wd ''
  $log = Invoke-Step23 $wd @('-Branch', 'main')
  $bk = Get-Backup $wd
  Check '03.12 world: an update copies the data without kb\, map\, map_cache\, agent.ini; memory\, archive\, life.ini byte for byte; the log says so' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and (-not (@('kb', 'map', 'map_cache', 'agent.ini') | Where-Object { Test-Path -LiteralPath (Join-Path $bk.FullName "aibots_data\$_") })) -and ((Read-TestFile $bk.FullName 'aibots_data\memory\a.json') -eq 'a now') -and ((Read-TestFile $bk.FullName 'aibots_data\archive\s1\memory\z.json') -eq 'archive now') -and ((Read-TestFile $bk.FullName 'aibots_data\life.ini') -eq 'life now') -and ($log -match 'without kb, map, map_cache, agent\.ini and reports\) is copied to backup\\update_'))
  Check '03.12 world: the data itself as it was after the update' (Test-WorldFrom $wd @() (@($notTouched) + 'memory\a.json', 'chronicle.json'))
  $wd2 = New-Project 'wd2' $v1
  Add-TestWorld $wd2 ''
  $spoiledStep = New-SpoiledStep $wd2 '$copied = Copy-L2WorldData $data (Join-Path $backupDir ''aibots_data'')' 'Copy-Item -LiteralPath $data -Destination (Join-Path $backupDir ''aibots_data'') -Recurse -Force -ErrorAction Stop'
  $log = Invoke-Step23 $wd2 @('-Branch', 'main') -StepFile "$spoiledStep"
  Check '03.12 world spoil caught (the whole folder copied, as before 03.12): kb\ in the copy' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and (Test-Path -LiteralPath (Join-Path (Get-Backup $wd2).FullName 'aibots_data\kb')))

  "== 03.12 the bots' world: -RestoreWorld <copy> [-Ledger] (no git, no build)"
  $rw = New-Project 'rw' $v2
  Add-TestWorld $rw 'backup\update_20000101_000000'
  New-Item -ItemType Directory -Force -Path (Join-Path $rw 'setup\logs') | Out-Null
  $worldHash = Get-WorldHash $rw
  $log = Invoke-Step23 $rw @('-RestoreWorld', 'backup\update_20000101_000000', '-ServerUp')
  Check 'RestoreWorld with a running Game server: FAILED: Server is running, the data as it was, no backup\world_*' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Server is running') -and ((Get-WorldHash $rw) -eq $worldHash) -and ((Get-WorldBackups $rw).Count -eq 0))
  $rwLogServer = $log
  $rw2 = New-Project 'rw2' $v2
  Add-TestWorld $rw2 'backup\update_20000101_000000'
  $worldHash2 = Get-WorldHash $rw2
  $spoiledStep = New-SpoiledStepText $rw2 'if ($running) { throw' 'if ($false) { throw'
  $log = Invoke-Step23 $rw2 @('-RestoreWorld', 'backup\update_20000101_000000', '-ServerUp') -StepFile "$spoiledStep"
  Check 'RestoreWorld spoil caught (the running server not checked): the data changed' ($spoiledStep -and ((Get-WorldHash $rw2) -ne $worldHash2))
  $lock23 = Enter-L2StepLock (Join-Path $rw 'setup\logs\23_update.lock') 'x'
  try { $log = Invoke-Step23 $rw @('-RestoreWorld', 'backup\update_20000101_000000') } finally { $lock23.Dispose() }
  Check 'RestoreWorld with the 23 lock held: FAILED: Another update is running, the data as it was' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Another update is running') -and ((Get-WorldHash $rw) -eq $worldHash) -and ((Get-WorldBackups $rw).Count -eq 0))
  $lock09 = Enter-L2StepLock (Join-Path $rw 'setup\logs\09_build_bots.lock') ''
  try { $log = Invoke-Step23 $rw @('-RestoreWorld', 'backup\update_20000101_000000') } finally { $lock09.Dispose() }
  Check 'RestoreWorld with the 09 lock held: FAILED: Step 09 (build) is running, the data as it was' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Step 09 \(build\) is running') -and ((Get-WorldHash $rw) -eq $worldHash) -and ((Get-WorldBackups $rw).Count -eq 0))
  # 28.12 (ADR-2011): an unfinished step 35 - every mode is refused before any change, the log of the last run is kept.
  $halfMark = Join-Path $rw 'setup\logs\35_world_reset_pending.txt'
  [IO.File]::WriteAllText($halfMark, "format=1`r`nop=reset`r`ncopy=backup\reset_20261228_101010`r`nstate=out`r`n", $Utf8)
  $halfHash = Get-TreeHash $rw
  $halfRuns = [ordered]@{ '-RestoreWorld' = @('-RestoreWorld', 'backup\update_20000101_000000'); '-Branch' = @('-Branch', 'main'); '-Branch -WorldCopy' = @('-Branch', 'main', '-WorldCopy', 'backup\update_20000101_000000'); '-Undo' = @('-Undo') }
  foreach ($halfMode in $halfRuns.Keys) {
    [IO.File]::WriteAllText((Join-Path $rw 'setup\logs\23_update.log'), "23_update of an earlier run`r`n", $Utf8)
    $log = Invoke-Step23 $rw $halfRuns[$halfMode] -KeepLog
    Check "$halfMode with an unfinished step 35: FAILED: Finish the change of the world first, the log kept, nothing changed" (((Get-LastLine $log) -match '^SETUP 23 (UNDO )?FAILED: Finish the change of the world first .*Nothing was changed\.$') -and ($log -match 'of an earlier run') -and ((Get-TreeHash $rw) -eq $halfHash) -and ((Get-Head $rw) -eq $v2) -and ((Get-WorldBackups $rw).Count -eq 0))
  }
  $rw35 = New-Project 'rw35' $v2
  Add-TestWorld $rw35 'backup\update_20000101_000000'
  New-Item -ItemType Directory -Force -Path (Join-Path $rw35 'setup\logs') | Out-Null
  [IO.File]::Copy($halfMark, (Join-Path $rw35 'setup\logs\35_world_reset_pending.txt'))
  $worldHash35 = Get-WorldHash $rw35
  $spoiledStep = New-SpoiledStepText $rw35 '} elseif (Test-Path -LiteralPath $HalfWorldFile) {' '} elseif ($false) {'
  $log = Invoke-Step23 $rw35 @('-RestoreWorld', 'backup\update_20000101_000000') -StepFile "$spoiledStep"
  Check 'spoil caught (the mark of step 35 not looked at): the data changed' ($spoiledStep -and ((Get-WorldHash $rw35) -ne $worldHash35))
  [IO.File]::Delete($halfMark)
  $log = Invoke-Step23 $rw @('-RestoreWorld', 'backup\nope')
  Check 'RestoreWorld of a missing copy: FAILED: No copy of the bots'' data at backup\nope ... Nothing was changed' (((Get-LastLine $log) -match '^SETUP 23 FAILED: No copy of the bots'' data at backup\\nope .*Nothing was changed\.$') -and ((Get-WorldHash $rw) -eq $worldHash) -and ((Get-WorldBackups $rw).Count -eq 0))
  $log = Invoke-Step23 $rw @('-RestoreWorld', 'backup\update_20000101_000000', '-Branch', 'main')
  $logLedger = Invoke-Step23 $rw @('-Branch', 'main', '-Ledger')
  $logUndo = Invoke-Step23 $rw @('-Undo', '-WorldCopy', 'backup\update_20000101_000000')
  $logUndoBranch = Invoke-Step23 $rw @('-Undo', '-Branch', 'main', '-WorldCopy', 'backup\update_20000101_000000')
  $logCopyOnly = Invoke-Step23 $rw @('-WorldCopy', 'backup\update_20000101_000000')
  Check 'wrong combinations: -RestoreWorld with -Branch, -Ledger without -RestoreWorld, -WorldCopy with -Undo (with -Branch or without), -WorldCopy alone - FAILED each, HEAD and the data as they were' (((Get-LastLine $log) -match '^SETUP 23 FAILED: -RestoreWorld goes alone') -and ((Get-LastLine $logLedger) -match '^SETUP 23 FAILED: -Ledger goes with -RestoreWorld only') -and ((Get-LastLine $logUndo) -match '^SETUP 23 UNDO FAILED: -WorldCopy does not go with -Undo') -and ((Get-LastLine $logUndoBranch) -match '^SETUP 23 UNDO FAILED: -WorldCopy does not go with -Undo') -and ((Get-LastLine $logCopyOnly) -match '^SETUP 23 FAILED: -WorldCopy goes with -Branch only') -and ((Get-Head $rw) -eq $v2) -and ((Get-WorldHash $rw) -eq $worldHash))
  $spoiledStep = New-SpoiledStepText $rw 'if ($Undo -and $WorldCopy) { throw' 'if ($false) { throw'
  $log = Invoke-Step23 $rw @('-Undo', '-Branch', 'main', '-WorldCopy', 'backup\update_20000101_000000') -StepFile "$spoiledStep"
  Check 'spoil caught (-Undo with -WorldCopy not refused): no refusal of -WorldCopy with -Undo' ($spoiledStep -and (-not ((Get-LastLine $log) -match '-WorldCopy does not go with -Undo')))
  Remove-Item -LiteralPath $spoiledStep
  $logA = Invoke-Step23 $rw @('-RestoreWorld', 'backup\update_20000101_000000') -Rules @("^  < `t2`tdie")
  $wb = @(Get-WorldBackups $rw)
  Check 'RestoreWorld killed at the 2nd "< <path>": no end line, one backup\world_* with world.txt state=started, copied=yes' ((-not ($logA -match 'SETUP 23 (FINISHED|FAILED)')) -and ($wb.Count -eq 1) -and (@([IO.File]::ReadAllLines((Join-Path $wb[0].FullName 'world.txt'))) -contains 'state=started') -and (@([IO.File]::ReadAllLines((Join-Path $wb[0].FullName 'world.txt'))) -contains 'copied=yes'))
  $log = Invoke-Step23 $rw @('-RestoreWorld', 'backup\update_20000101_000000')
  $wb = @(Get-WorldBackups $rw)
  Check 'RestoreWorld again: SETUP 23 FINISHED - the bots'' data is back from backup\update_20000101_000000 (the world from before it: backup\world_*\aibots_data); the same backup finished' (((Get-LastLine $log) -match "^SETUP 23 FINISHED - the bots' data is back from backup\\update_20000101_000000 \(the world from before it: backup\\world_\S+\\aibots_data\)\. Start the server") -and ($wb.Count -eq 1) -and ($log -match 'stopped in the middle - it is finished now') -and (@([IO.File]::ReadAllLines((Join-Path $wb[0].FullName 'world.txt'))) -contains 'state=done'))
  Check 'RestoreWorld: the soul and the roads of the copy (a, b, chronicle, learned_routes), memory c, the ledger, the settings, kb, map as they were; the backup holds the world from before' ((Test-WorldFrom $rw $soulAndRoads $notTouched) -and ((Read-TestFile $wb[0].FullName 'aibots_data\chronicle.json') -eq 'chron now') -and (-not (Test-Path -LiteralPath (Join-Path $wb[0].FullName 'aibots_data\kb'))))
  $rwLogOk = $log
  $log = Invoke-Step23 $rw @('-RestoreWorld', 'backup\update_20000101_000000', '-Ledger')
  $wb = @(Get-WorldBackups $rw)
  Check 'RestoreWorld -Ledger: FINISHED, active.txt of the copy, a second backup\world_* (ledger=yes); life.ini, agent.ini, kb as they were' (((Get-LastLine $log) -match '^SETUP 23 FINISHED - the bots'' data is back') -and ((Get-WorldValue $rw 'active.txt') -eq 'active copy') -and ($wb.Count -eq 2) -and (@([IO.File]::ReadAllLines((Join-Path $wb[1].FullName 'world.txt'))) -contains 'ledger=yes') -and (Test-WorldFrom $rw @() @('life.ini', 'agent.ini', 'kb\npcs.json')))
  Check 'RestoreWorld: no git and no build - HEAD v2, tracked files clean, no backup\update_* but the copy' (((Get-Head $rw) -eq $v2) -and (Test-Clean $rw) -and (@(Get-ChildItem -LiteralPath (Join-Path $rw 'backup') -Directory -Filter 'update_*').Count -eq 1))
  [IO.File]::WriteAllText((Join-Path $Logs 'step.log'), $rwLogOk, $Utf8)
  $view = Get-L2LogView 'step.log'
  Check 'the wizard reads the log of -RestoreWorld: h_finished (SETUP 23 FINISHED - ...), no h_failed' ((@($view.Hints) -contains 'h_finished') -and (-not (@($view.Hints) -contains 'h_failed')))
  [IO.File]::WriteAllText((Join-Path $Logs 'step.log'), $rwLogServer, $Utf8)
  $view = Get-L2LogView 'step.log'
  Check 'the wizard reads a refused -RestoreWorld: h_failed and h_running' ((@($view.Hints) -contains 'h_failed') -and (@($view.Hints) -contains 'h_running'))

  "== 03.12 the bots' world: -Branch main -WorldCopy <copy>"
  $wc = New-Project 'wc' $v1
  Add-TestWorld $wc 'backup\update_20000102_000000'
  $log = Invoke-Step23 $wc @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000')
  $wb = @(Get-WorldBackups $wc)
  $bk = Get-Backup $wc
  $wcKeys = if ($wb.Count -gt 0) { @([IO.File]::ReadAllLines((Join-Path $wb[0].FullName 'world.txt'))) } else { @() }
  Check 'WorldCopy: FINISHED at v2; the log says the copy is used; backup\world_* with from=backup\update_20000102_000000, ledger=no, state=done' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $wc) -eq $v2) -and ($log -match 'After the switch the bots'' memory and roads come back from backup\\update_20000102_000000') -and ($wb.Count -eq 1) -and ($wcKeys -contains 'from=backup\update_20000102_000000') -and ($wcKeys -contains 'ledger=no') -and ($wcKeys -contains 'state=done'))
  Check 'WorldCopy: the soul and the roads of the copy; memory c, the ledger (active.txt), the settings, kb, map as they were' (Test-WorldFrom $wc $soulAndRoads $notTouched)
  Check 'WorldCopy: after the switch - the update backup and the world backup hold the world from before; "== Returning" after "== Commit =="' (((Read-TestFile $bk.FullName 'aibots_data\memory\a.json') -eq 'a now') -and ((Read-TestFile $wb[0].FullName 'aibots_data\memory\a.json') -eq 'a now') -and ($log.IndexOf('== Commit ==') -ge 0) -and ($log.IndexOf('== Returning the bots') -gt $log.IndexOf('== Commit ==')))
  $wf = New-Project 'wf' $v1
  Add-TestWorld $wf 'backup\update_20000102_000000'
  Write-TestFile $wf 'README.txt' 'my edit'
  $worldHash = Get-WorldHash $wf
  $log = Invoke-Step23 $wf @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000')
  Check 'WorldCopy, a switch that stops before any change (Local changes): FAILED, the data as it was, no backup\world_*' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes in tracked files') -and ((Get-WorldHash $wf) -eq $worldHash) -and ((Get-WorldBackups $wf).Count -eq 0))
  $wr = New-Project 'wr' $v1
  Add-TestWorld $wr 'backup\update_20000102_000000'
  $worldHash = Get-WorldHash $wr
  $held = Lock-TestRead (Join-Path $wr 'README.txt')
  try { $log = Invoke-Step23 $wr @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000') } finally { $held.Dispose() }
  Check 'WorldCopy, a switch rolled back (a held file): FAILED ... back as they were, HEAD v1, the data as it was, no backup\world_*' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Files held by a program: README\.txt.*The project files are back as they were') -and ((Get-Head $wr) -eq $v1) -and ((Get-WorldHash $wr) -eq $worldHash) -and ((Get-WorldBackups $wr).Count -eq 0))
  $wr2 = New-Project 'wr2' $v1
  Add-TestWorld $wr2 'backup\update_20000102_000000'
  $worldHash = Get-WorldHash $wr2
  $spoiledStep = New-SpoiledStepText $wr2 '$result = Update-L2Project $Root $Branch $RepoUrl $StepWritten $Limits' 'if ($worldSource) { $null = Restore-L2World -RootDir $Root -CopyDir $worldSource -Log ${function:Log} }; $result = Update-L2Project $Root $Branch $RepoUrl $StepWritten $Limits'
  $held = Lock-TestRead (Join-Path $wr2 'README.txt')
  try { $log = Invoke-Step23 $wr2 @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000') -StepFile "$spoiledStep" } finally { $held.Dispose() }
  Check 'WorldCopy spoil caught (the data returned before the switch): a rolled back switch leaves the data changed' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FAILED') -and ((Get-WorldHash $wr2) -ne $worldHash))
  $wl = New-Project 'wl' $v1
  Add-TestWorld $wl 'backup\update_20000102_000000'
  $spoiledStep = New-SpoiledStepText $wl '$null = Restore-L2World -RootDir $Root -CopyDir $worldSource -Log ${function:Log}' '$null = Restore-L2World -RootDir $Root -CopyDir $worldSource -Ledger -Log ${function:Log}'
  $log = Invoke-Step23 $wl @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000') -StepFile "$spoiledStep"
  Check 'WorldCopy spoil caught (the ledger put back too): active.txt of the copy' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-WorldValue $wl 'active.txt') -eq 'active copy'))
  $wn = New-Project 'wn' $v1
  Add-TestWorld $wn ''
  $worldHash = Get-WorldHash $wn
  $log = Invoke-Step23 $wn @('-Branch', 'main', '-WorldCopy', 'backup\nope')
  Check 'WorldCopy of a missing copy: FAILED before any change (-WorldCopy: No copy ... Nothing was changed), HEAD v1, the data as it was, no backup\world_*, no snapshot' (((Get-LastLine $log) -match '^SETUP 23 FAILED: -WorldCopy: No copy of the bots'' data at backup\\nope .*Nothing was changed\.$') -and ((Get-Head $wn) -eq $v1) -and ((Get-WorldHash $wn) -eq $worldHash) -and ((Get-WorldBackups $wn).Count -eq 0) -and (-not (Get-Backup $wn)))
  $log = Invoke-Step23 $wc @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000')
  Check 'WorldCopy when already up to date: FINISHED, no new version - the data not touched, no second backup\world_*' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($log -match 'No new version was put in place - the bots'' data is not touched') -and ((Get-WorldBackups $wc).Count -eq 1))

  "== 03.12 review: a return of the bots' data that stops in the middle"
  $rf = New-Project 'rf' $v2
  Add-TestWorld $rf 'backup\update_20000101_000000'
  $held = Lock-TestRead (Join-Path $rf 'server\game\data\aibots\learned_routes.json')
  try { $log = Invoke-Step23 $rf @('-RestoreWorld', 'backup\update_20000101_000000') } finally { $held.Dispose() }
  $stopLine = [regex]::Match((Get-LastLine $log), "^SETUP 23 FAILED: returning the bots' data from backup\\update_20000101_000000 stopped in the middle: [^\r\n]+\. The world from before it is in (backup\\world_\S+)\\aibots_data; run the same command again to finish it \(or -RestoreWorld `"(backup\\world_[^`"\s]+)`" to go back\)\.$")
  $wb = @(Get-WorldBackups $rf)
  Check 'RestoreWorld stopped in the middle (learned_routes.json held): FAILED names the copy, the reason, the world backup, the same command, -RestoreWorld <that backup>; chronicle back, learned_routes not' ($stopLine.Success -and ($stopLine.Groups[1].Value -eq $stopLine.Groups[2].Value) -and ($wb.Count -eq 1) -and ($stopLine.Groups[1].Value -eq "backup\$($wb[0].Name)") -and ((Get-WorldValue $rf 'chronicle.json') -eq 'chron copy') -and ((Get-WorldValue $rf 'learned_routes.json') -eq 'routes now'))
  $log = Invoke-Step23 $rf @('-RestoreWorld', 'backup\update_20000101_000000')
  $wb = @(Get-WorldBackups $rf)
  Check 'the same command again finishes it: FINISHED, "it is finished now", the same backup\world_*, the soul and the roads of the copy' (((Get-LastLine $log) -match '^SETUP 23 FINISHED - the bots'' data is back from backup\\update_20000101_000000') -and ($log -match 'stopped in the middle - it is finished now') -and ($wb.Count -eq 1) -and (Test-WorldFrom $rf $soulAndRoads $notTouched))
  $log = Invoke-Step23 $rf @('-RestoreWorld', $stopLine.Groups[1].Value)
  Check 'and -RestoreWorld <the world backup> goes back: chronicle, learned_routes, memory a as before the return' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-WorldValue $rf 'chronicle.json') -eq 'chron now') -and ((Get-WorldValue $rf 'learned_routes.json') -eq 'routes now') -and ((Get-WorldValue $rf 'memory\a.json') -eq 'a now'))
  $rf2 = New-Project 'rf2' $v2
  Add-TestWorld $rf2 'backup\update_20000101_000000'
  $spoiledStep = New-SpoiledStepText $rf2 'if (-not $worldBackup) { throw }' 'throw'
  $held = Lock-TestRead (Join-Path $rf2 'server\game\data\aibots\learned_routes.json')
  try { $log = Invoke-Step23 $rf2 @('-RestoreWorld', 'backup\update_20000101_000000') -StepFile "$spoiledStep" } finally { $held.Dispose() }
  Check 'spoil caught (the raw reason only): no "stopped in the middle ... run the same command again"' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FAILED') -and (-not ((Get-LastLine $log) -match 'run the same command again')))

  "== 03.12 review: -WorldCopy whose return of the bots' data fails - step 09 still runs, then FAILED"
  $wbf = New-Project 'wbf' $v1
  Add-TestWorld $wbf 'backup\update_20000102_000000'
  Write-TestFile $wbf 'server\game\config\server.ini' 'x=1'
  $held = Lock-TestRead (Join-Path $wbf 'server\game\data\aibots\learned_routes.json')
  try { $log = Invoke-Step23 $wbf @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000', '-Build') } finally { $held.Dispose() }
  Check 'the switch done (HEAD v2), step 09 ran (Step 09 finished) before the end line' (((Get-Head $wbf) -eq $v2) -and ($log -match 'Step 09 finished\.') -and ($log.IndexOf('Step 09 finished.') -lt $log.IndexOf('SETUP 23 FAILED')) -and ($log.IndexOf('== Returning the bots') -lt $log.IndexOf('Step 09 finished.')))
  Check 'FAILED: the update is done and built, but returning the bots'' data stopped: <why> (the world from before it is in backup\world_*) - run setup\23_update.bat -RestoreWorld <the copy> (the server stopped) to finish it.' ((Get-LastLine $log) -match "^SETUP 23 FAILED: the update is done and built, but returning the bots' data stopped: [^\r\n]+ \(the world from before it is in backup\\world_\S+\\aibots_data\) - run setup\\23_update\.bat -RestoreWorld `"backup\\update_20000102_000000`" \(the server stopped\) to finish it\.$")
  $log = Invoke-Step23 $wbf @('-RestoreWorld', 'backup\update_20000102_000000')
  Check 'the named command finishes it: FINISHED, the same backup\world_*, the soul and the roads of the copy' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($log -match 'it is finished now') -and (@(Get-WorldBackups $wbf).Count -eq 1) -and (Test-WorldFrom $wbf $soulAndRoads $notTouched))
  $wbf2 = New-Project 'wbf2' $v1
  Add-TestWorld $wbf2 'backup\update_20000102_000000'
  Write-TestFile $wbf2 'server\game\config\server.ini' 'x=1'
  $spoiledStep = New-SpoiledStepText $wbf2 'Log "  ${worldWord}: $worldWhy"' 'throw $_'
  $held = Lock-TestRead (Join-Path $wbf2 'server\game\data\aibots\learned_routes.json')
  try { $log = Invoke-Step23 $wbf2 @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000', '-Build') -StepFile "$spoiledStep" } finally { $held.Dispose() }
  Check 'spoil caught (the failure of the return stops the run at once): no step 09' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FAILED') -and (-not ($log -match 'Step 09 finished')))
  # Review 03.12 of the wizard: a return refused before any change (a link in the world - no backup\world_*) is not "stopped": nothing
  # to finish, the end line says the bots' data was not returned and not changed.
  $wlkOutside = Join-Path $Work 'outside_wlk'
  Write-TestFile $wlkOutside 'x.json' 'outside'
  $wlk = New-Project 'wlk' $v1
  Add-TestWorld $wlk 'backup\update_20000102_000000'
  New-Item -ItemType Junction -Path (Join-Path $wlk 'server\game\data\aibots\memory\linked') -Target $wlkOutside | Out-Null
  $wlkHash = Get-WorldHash $wlk
  $log = Invoke-Step23 $wlk @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000')
  $notReturned = "^SETUP 23 FAILED: the update is done, but the bots' data was not returned: server\\game\\data\\aibots\\memory\\linked is a link \(a junction or a symbolic link\) - the world cannot be copied safely[^\r\n]* The bots' data was not changed\.$"
  Check 'WorldCopy refused before any change (a junction in the world): FAILED: the update is done, but the bots'' data was not returned: <why>. The bots'' data was not changed. - not "stopped", no -RestoreWorld to finish; HEAD v2, the data as it was, no backup\world_*' (((Get-LastLine $log) -match $notReturned) -and (-not ($log -match "returning the bots' data (from [^\r\n]+? )?stopped( in the middle)?:")) -and ((Get-Head $wlk) -eq $v2) -and ((Get-WorldHash $wlk) -eq $wlkHash) -and ((Get-WorldBackups $wlk).Count -eq 0))
  Check 'WorldCopy refused before any change: the log line of the refusal says "not returned", not "stopped" (review 03.12)' (($log -match '(?m)^  not returned: ') -and (-not ($log -match '(?m)^  stopped: ')))
  $wlk2 = New-Project 'wlk2' $v1
  Add-TestWorld $wlk2 'backup\update_20000102_000000'
  New-Item -ItemType Junction -Path (Join-Path $wlk2 'server\game\data\aibots\memory\linked') -Target $wlkOutside | Out-Null
  $spoiledStep = New-SpoiledStepText $wlk2 'if ($worldBackup) { $worldError = "returning' 'if ($true) { $worldError = "returning'
  $log = Invoke-Step23 $wlk2 @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000') -StepFile "$spoiledStep"
  Check 'spoil caught (no backup told as "stopped"): the refusal reads as a return to finish' ($spoiledStep -and (-not ((Get-LastLine $log) -match $notReturned)) -and ((Get-LastLine $log) -match "returning the bots' data stopped"))

  "== 03.12 review: links in the world, copies that are not whole, paths outside backup\"
  $outsideDir = Join-Path $Work 'outside_world'
  Write-TestFile $outsideDir 'x.json' 'outside'
  $lk = New-Project 'lk' $v1
  Add-TestWorld $lk ''
  New-Item -ItemType Junction -Path (Join-Path $lk 'server\game\data\aibots\memory\linked') -Target $outsideDir | Out-Null
  $log = Invoke-Step23 $lk @('-Branch', 'main')
  $bk = Get-Backup $lk
  Check 'the copy of step 23 with a junction in the world: FINISHED, the line names it, it is not in the copy, no aibots_data.part' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($log -match '(?m)^  not in the copy - a link \(a junction or a symbolic link\), what is behind it is not copied: server\\game\\data\\aibots\\memory\\linked\r?$') -and (-not (Test-Path -LiteralPath (Join-Path $bk.FullName 'aibots_data\memory\linked'))) -and ((Read-TestFile $bk.FullName 'aibots_data\memory\a.json') -eq 'a now') -and (-not (Test-Path -LiteralPath (Join-Path $bk.FullName 'aibots_data.part'))))
  $lkHash = Get-WorldHash $lk
  $log = Invoke-Step23 $lk @('-RestoreWorld', "backup\$($bk.Name)")
  Check 'RestoreWorld with a junction in the world: FAILED: Nothing was changed: server\game\data\aibots\memory\linked is a link - the world cannot be copied safely; no backup\world_*' (((Get-LastLine $log) -match '^SETUP 23 FAILED: Nothing was changed: server\\game\\data\\aibots\\memory\\linked is a link \(a junction or a symbolic link\) - the world cannot be copied safely') -and ((Get-WorldHash $lk) -eq $lkHash) -and ((Get-WorldBackups $lk).Count -eq 0))
  $lk2 = New-Project 'lk2' $v1
  Add-TestWorld $lk2 ''
  New-Item -ItemType Junction -Path (Join-Path $lk2 'server\game\data\aibots\memory\linked') -Target $outsideDir | Out-Null
  $spoiledStep = New-SpoiledStep $lk2 'foreach ($link in @($copied.Links)) {' 'foreach ($link in @()) {'
  $log = Invoke-Step23 $lk2 @('-Branch', 'main') -StepFile "$spoiledStep"
  Check 'spoil caught (the links not named): no line for memory\linked' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and (-not ($log -match 'what is behind it is not copied')))
  [IO.Directory]::Delete((Join-Path $lk 'server\game\data\aibots\memory\linked'), $false)
  [IO.Directory]::Delete((Join-Path $lk2 'server\game\data\aibots\memory\linked'), $false)
  $pt = New-Project 'pt' $v1
  Add-TestWorld $pt 'backup\update_20000103_000000'
  Remove-Item -LiteralPath (Join-Path $pt 'backup\update_20000103_000000\tx.txt')
  Write-TestFile $pt 'backup\world_20000104_000000\aibots_data\chronicle.json' 'cut'
  [IO.File]::WriteAllLines((Join-Path $pt 'backup\world_20000104_000000\world.txt'), [string[]]@('format=1', 'op=world', 'time=2000-01-04 00:00:00', 'copied=no', 'state=dropped'), $Utf8)
  Write-TestFile $pt 'backup\update_20000105_000000\tx.txt' 'time=2000-01-05 00:00:00'
  New-Item -ItemType Junction -Path (Join-Path $pt 'backup\update_20000105_000000\aibots_data') -Target (Join-Path $pt 'server\game\data\aibots') | Out-Null
  $ptHash = Get-WorldHash $pt
  $refusals = [ordered]@{
    'backup\update_20000103_000000' = 'The copy backup\\update_20000103_000000 is not whole \(no tx\.txt beside aibots_data\)\. Nothing was changed\.$'
    'backup\world_20000104_000000' = 'The copy backup\\world_20000104_000000 is not whole \(world\.txt does not say copied=yes\)\. Nothing was changed\.$'
    'backup\update_20000105_000000' = 'The copy backup\\update_20000105_000000 cannot be used: backup\\update_20000105_000000\\aibots_data is a link .*Nothing was changed\.$'
    'backup\..\server\game\data\aibots' = 'No copy of the bots'' data at .*Nothing was changed\.$'
    'server\game\data\aibots' = 'No copy of the bots'' data at server\\game\\data\\aibots .*Nothing was changed\.$'
  }
  foreach ($copyArg in $refusals.Keys) {
    $log = Invoke-Step23 $pt @('-RestoreWorld', $copyArg)
    Check "RestoreWorld $copyArg : FAILED $($refusals[$copyArg] -replace '\\(.)', '$1'), the world as it was, no backup\world_* made" (((Get-LastLine $log) -match "^SETUP 23 FAILED: $($refusals[$copyArg])") -and ((Get-WorldHash $pt) -eq $ptHash) -and ((Get-WorldBackups $pt).Count -eq 1))
  }
  $log = Invoke-Step23 $pt @('-Branch', 'main', '-WorldCopy', 'backup\update_20000103_000000')
  Check 'WorldCopy of a copy that is not whole: FAILED -WorldCopy: The copy ... is not whole ... Nothing was changed, HEAD v1, no snapshot' (((Get-LastLine $log) -match '^SETUP 23 FAILED: -WorldCopy: The copy backup\\update_20000103_000000 is not whole .*Nothing was changed\.$') -and ((Get-Head $pt) -eq $v1) -and (@(Get-ChildItem -LiteralPath (Join-Path $pt 'backup') -Directory -Filter 'update_*' | Where-Object { $_.Name -notlike 'update_2000*' }).Count -eq 0) -and ((Get-WorldHash $pt) -eq $ptHash))
  [IO.Directory]::Delete((Join-Path $pt 'backup\update_20000105_000000\aibots_data'), $false)
  $spoiledStep = New-SpoiledStepText $pt '$found = Find-L2WorldCopy $Root $RestoreWorld' '$found = @{ Dir = (Join-Path $Root "$RestoreWorld\aibots_data"); Problem = '''' }'
  $log = Invoke-Step23 $pt @('-RestoreWorld', 'backup\update_20000103_000000') -StepFile "$spoiledStep"
  Check 'spoil caught (the problem of the copy not checked): the copy that is not whole is returned' ($spoiledStep -and ((Get-WorldHash $pt) -ne $ptHash))

  "== 03.12: a return to an older (or another) version"
  $rt = New-Project 'rt' $v1
  Invoke-TestGit $rt @('checkout', '-q', '-B', 'stage', $stageSha) | Out-Null
  $log = Invoke-Step23 $rt @('-Branch', 'main')
  Check 'stage -> main (a stage commit is not in main): FINISHED; before the switch the line "Note: return to an older (or another) version: 1 commit(s) of the current version are not in the target."' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $rt) -eq $v2) -and ($log -match 'Note: return to an older \(or another\) version: 1 commit\(s\) of the current version are not in the target\.') -and ($log.IndexOf('return to an older') -lt $log.IndexOf('== Snapshot and switch')) -and ($log -match 'commits of the old version not in the new one: 1'))
  $rt2 = New-Project 'rt2' $v1
  Invoke-TestGit $rt2 @('checkout', '-q', '-B', 'stage', $stageSha) | Out-Null
  $spoiledStep = New-SpoiledStepText $rt2 "'--is-ancestor', `$old.Sha, `$tip" "'--is-ancestor', `$tip, `$old.Sha"
  $log = Invoke-Step23 $rt2 @('-Branch', 'main') -StepFile "$spoiledStep"
  Check 'spoil caught (the ancestor test turned round): no "return" line on stage -> main' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and (-not ($log -match 'return to an older')))

  "== 03.12: the old datapack overlay, the world formats (setup\world_format.txt)"
  # The commits are made in a clone of their own (the seed folder is left on the branch of the "eternal M" above).
  $seedOv = New-Project 'seed_ov' $v2
  foreach ($name in 'Gone', 'Stock', 'Kept', 'Absent') { Write-TestFile $seedOv "src/datapack/scripts/ov/$name.java" "class $name { }" }
  Write-TestFile $seedOv 'setup/world_format.txt' "2`r`n"
  $ov1 = Save-TestCommit $seedOv 'overlay v1, world format 2'
  foreach ($name in 'Gone', 'Stock', 'Absent') { Remove-Item -LiteralPath (Join-Path $seedOv "src\datapack\scripts\ov\$name.java") }
  Write-TestFile $seedOv 'src/datapack/scripts/ov/New.java' 'class New { }'
  Write-TestFile $seedOv 'setup/world_format.txt' "1`r`n"
  $ov2 = Save-TestCommit $seedOv 'overlay v2, world format 1'
  Remove-Item -LiteralPath (Join-Path $seedOv 'setup\world_format.txt')
  $ov3 = Save-TestCommit $seedOv 'no world_format.txt'
  $BareOv = Join-Path $Work 'overlay.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $Bare, $BareOv) | Out-Null
  Invoke-TestGit $seedOv @('push', '-q', '--force', $BareOv, "${ov2}:refs/heads/main") | Out-Null
  $BareOv3 = Join-Path $Work 'overlay3.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $Bare, $BareOv3) | Out-Null
  Invoke-TestGit $seedOv @('push', '-q', '--force', $BareOv3, "${ov3}:refs/heads/main") | Out-Null
  function Add-TestOverlay {
    param($proj)
    foreach ($name in 'Gone', 'Stock', 'Kept') { Write-TestFile $proj "server\game\data\scripts\ov\$name.java" "overlay $name" }
    Write-TestFile $proj 'server\game\data_backup_l2bot\scripts\ov\Stock.java' 'original Stock'
    Write-TestFile $proj 'server\game\data\aibots\memory\a.json' 'a now'
  }
  function Test-OverlayDone {
    param($proj, $logText)
    $snap = Get-Backup $proj
    if (-not $snap) { return $false }
    $aside = Join-Path $snap.FullName 'overlay_removed'
    return (((Get-LastLine $logText) -match '^SETUP 23 FINISHED') -and (-not (Test-TestFile $proj 'server\game\data\scripts\ov\Gone.java')) -and ((Read-TestFile $aside 'scripts\ov\Gone.java') -eq 'overlay Gone') -and ((Read-TestFile $proj 'server\game\data\scripts\ov\Stock.java') -eq 'original Stock') -and ((Read-TestFile $aside 'scripts\ov\Stock.java') -eq 'overlay Stock') -and ((Read-TestFile $proj 'server\game\data_backup_l2bot\scripts\ov\Stock.java') -eq 'original Stock') -and ((Read-TestFile $proj 'server\game\data\scripts\ov\Kept.java') -eq 'overlay Kept') -and (-not (Test-TestFile $aside 'scripts\ov\Kept.java')) -and (@([IO.File]::ReadAllLines((Join-Path $snap.FullName 'tx.txt'))) -contains 'overlay=done') -and (@(Get-ChildItem -LiteralPath (Join-Path $proj 'server\game\data') -Recurse -Filter '*.l2stock.tmp').Count -eq 0))
  }
  $o1 = New-Project 'o1' $ov1 $BareOv
  Add-TestOverlay $o1
  $log = Invoke-Step23 $o1 @('-Branch', 'main') $BareOv
  $bk = Get-Backup $o1
  $txO1 = @([IO.File]::ReadAllLines((Join-Path $bk.FullName 'tx.txt')))
  Check 'overlay: FINISHED at ov2; Gone.java -> backup\update_*\overlay_removed; Stock.java -> overlay_removed and its original from data_backup_l2bot in place; Kept.java untouched' ((Test-OverlayDone $o1 $log) -and ((Get-Head $o1) -eq $ov2))
  Check 'overlay: a line for each path (Gone, Stock with its original, Absent not on the server), none for Kept; after the switch' (($log -match '(?m)^  moved to backup\\update_\S+\\overlay_removed: game\\data\\scripts\\ov\\Gone\.java') -and ($log -match '(?m)^  moved to backup\\update_\S+\\overlay_removed, the original put back from game\\data_backup_l2bot: game\\data\\scripts\\ov\\Stock\.java') -and ($log -match '(?m)^  not on the server: game\\data\\scripts\\ov\\Absent\.java') -and (-not ($log -match 'ov\\Kept\.java')) -and ($log -match '== Datapack overlay: 3 file\(s\) of the old src\\datapack are not in the new version ==') -and ($log.IndexOf('== Datapack overlay') -gt $log.IndexOf('== Commit ==')))
  Check 'format: tx.txt world_format_from=2, world_format_to=1; the WARNING line names the copy of the world; the step went on (FINISHED)' (($txO1 -contains 'world_format_from=2') -and ($txO1 -contains 'world_format_to=1') -and ($log -match 'World format \(setup\\world_format\.txt\): the current version 2, the target 1\.') -and ($log -match "WARNING: the world format of the target \(1\) is older than the one of the current version \(2\) - an older version may lose what a newer one wrote; the copy of the world - backup\\update_\S+\\aibots_data") -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED'))
  $overlaySpoils = @(
    @('no original put back', '$hasStock = [IO.File]::Exists($stock)', '$hasStock = $false'),
    @('a file the new version keeps moved too', '(-not $kept.Contains($_))', '$true'),
    @('the warning turned round', 'if ($formatTo -lt $formatFrom) {', 'if ($formatTo -gt $formatFrom) {'),
    @('no world formats in tx.txt', 'TxExtra = @(', 'NoTxExtra = @(')
  )
  $spoilNo = 0
  foreach ($spoil in $overlaySpoils) {
    $spoilNo++
    $proj = New-Project "os$spoilNo" $ov1 $BareOv
    Add-TestOverlay $proj
    $spoiledStep = New-SpoiledStepText $proj $spoil[1] $spoil[2]
    $log = Invoke-Step23 $proj @('-Branch', 'main') $BareOv -StepFile "$spoiledStep"
    $txLines = if (Get-Backup $proj) { @([IO.File]::ReadAllLines((Join-Path (Get-Backup $proj).FullName 'tx.txt'))) } else { @() }
    $wholeOk = (Test-OverlayDone $proj $log) -and ($log -match 'WARNING: the world format') -and ($txLines -contains 'world_format_from=2') -and ($txLines -contains 'world_format_to=1')
    Check "overlay / format spoil caught ($($spoil[0])): the checks above fail on it" ($spoiledStep -and (-not $wholeOk))
  }
  $o3 = New-Project 'o3' $ov1 $BareOv3
  Add-TestOverlay $o3
  $log = Invoke-Step23 $o3 @('-Branch', 'main') $BareOv3
  $txO3 = @([IO.File]::ReadAllLines((Join-Path (Get-Backup $o3).FullName 'tx.txt')))
  Check 'format: a target without setup\world_format.txt is 1 - tx.txt world_format_from=2, world_format_to=1, the warning' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ($txO3 -contains 'world_format_from=2') -and ($txO3 -contains 'world_format_to=1') -and ($log -match 'WARNING: the world format of the target \(1\)'))
  Write-TestFile $o1 'server\game\data\scripts\ov\New.java' 'overlay New'
  $log = Invoke-Step23 $o1 @('-Undo') $BareOv
  $ubk = Get-Backup $o1 'undo'
  Check 'overlay: -Undo (ov2 -> ov1) does not touch it - New.java (not in ov1) stays, no overlay_removed in the undo backup, no overlay lines' (((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and ((Get-Head $o1) -eq $ov1) -and ((Read-TestFile $o1 'server\game\data\scripts\ov\New.java') -eq 'overlay New') -and (-not (Test-Path -LiteralPath (Join-Path $ubk.FullName 'overlay_removed'))) -and (-not ($log -match 'Datapack overlay')))
  $o4 = New-Project 'o4' $ov1 $BareOv
  Add-TestOverlay $o4
  $null = Invoke-Step23 $o4 @('-Branch', 'main') $BareOv
  Write-TestFile $o4 'server\game\data\scripts\ov\New.java' 'overlay New'
  $spoiledStep = New-SpoiledStepText $o4 "    Write-L2Summary `$switch.BackupDir `$switch.BackupRel `$StepMap 'undo'" "    Write-L2Summary `$switch.BackupDir `$switch.BackupRel `$StepMap 'undo'; `$null = Move-L2OverlayGone `$RootDir `$now.Sha `$before.commit `$switch.BackupDir `$switch.BackupRel"
  $log = Invoke-Step23 $o4 @('-Undo') $BareOv -StepFile "$spoiledStep"
  Check 'overlay spoil caught (the undo moves the overlay too): New.java gone' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 UNDO FINISHED') -and (-not (Test-TestFile $o4 'server\game\data\scripts\ov\New.java')))
  $zs = New-ZipProject 'zs'
  $spoiledStep = New-SpoiledStepText $zs 'if ($old.Sha) { $outcome.Overlay' 'if ($true) { $outcome.Overlay'
  $log = Invoke-Step23 $zs @('-Branch', 'main') -StepFile "$spoiledStep"
  Check 'overlay spoil caught (a ZIP switch checks the overlay with no old version): not FINISHED, no "not checked" line' ($spoiledStep -and (-not ((Get-LastLine $log) -match '^SETUP 23 FINISHED')) -and (-not ($log -match 'not checked - the old version is not known')))

  "== 03.12 review: the overlay is finished by the next run (tx.txt overlay=pending / left:<N>)"
  function Get-TxLines { param($proj) $snap = Get-Backup $proj; if (-not $snap) { return @() }; return @([IO.File]::ReadAllLines((Join-Path $snap.FullName 'tx.txt'))) }
  function Set-TxLine { param($proj, $key, $value) $file = Join-Path (Get-Backup $proj).FullName 'tx.txt'; $kept = @([IO.File]::ReadAllLines($file) | Where-Object { $_ -notmatch "^$key=" }); [IO.File]::WriteAllLines($file, [string[]]($kept + "$key=$value"), $Utf8) }
  $dieAtOverlay = @("== Datapack overlay: \d+ file\(s\)`t1`tdie")
  $ovDir = 'server\game\data\scripts\ov'
  $or1 = New-Project 'or1' $ov1 $BareOv
  Add-TestOverlay $or1
  Write-TestFile $or1 'server\game\config\server.ini' 'x=1'
  $log = Invoke-Step23 $or1 @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  $tx = Get-TxLines $or1
  Check 'killed at the overlay header after the switch closed: no end line, HEAD ov2, tx.txt state=done and overlay=pending, Gone.java still on the server' ((-not ($log -match 'SETUP 23 (FINISHED|FAILED)')) -and ((Get-Head $or1) -eq $ov2) -and ($tx -contains 'state=done') -and ($tx -contains 'overlay=pending') -and (Test-TestFile $or1 "$ovDir\Gone.java"))
  Write-TestFile $or1 "$ovDir\Stock.java.l2stock.tmp" 'stale tmp'
  $log = Invoke-Step23 $or1 @('-Branch', 'main', '-Build') $BareOv
  Check 'the next run (up to date) finishes it first: the line names the snapshot and overlay=pending; Gone moved, Stock = the original (not the stale .tmp), no .tmp left, overlay=done' ((Test-OverlayDone $or1 $log) -and ($log -match 'The datapack overlay of the last update \(backup\\update_\S+, overlay=pending\) was not finished - it is done now\.') -and ($log -match 'Already up to date') -and ($log.IndexOf('was not finished') -lt $log.IndexOf('Already up to date')))
  Check 'an overlay finished by an up-to-date run: step 09 runs (the update was never built: tx.txt build=pending), then build=done' (($log -match 'The last update \(backup\\update_\S+\) was not built yet \(tx\.txt build=pending\) - step 09 runs now\.') -and ($log -match 'Step 09 finished\.') -and (@(Get-TxLines $or1) -contains 'build=done'))
  $log = Invoke-Step23 $or1 @('-Branch', 'main') $BareOv
  Check 'the run after it: nothing to finish, FINISHED' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and (-not ($log -match 'was not finished')))
  $or1s = New-Project 'or1s' $ov1 $BareOv
  Add-TestOverlay $or1s
  $null = Invoke-Step23 $or1s @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  $spoiledStep = New-SpoiledStepText $or1s '$resumed = Resume-L2Overlay $Root' '$resumed = $null'
  $log = Invoke-Step23 $or1s @('-Branch', 'main') $BareOv -StepFile "$spoiledStep"
  Check 'spoil caught (no resume): Gone.java stays on the server' ($spoiledStep -and (-not (Test-OverlayDone $or1s $log)) -and (Test-TestFile $or1s "$ovDir\Gone.java"))
  # Killed between the move of Stock.java and the rename of its .tmp: the overlay file in overlay_removed, the original in the .tmp.
  $or2 = New-Project 'or2' $ov1 $BareOv
  Add-TestOverlay $or2
  $null = Invoke-Step23 $or2 @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  $aside2 = Join-Path (Get-Backup $or2).FullName 'overlay_removed\scripts\ov'
  [void][IO.Directory]::CreateDirectory($aside2)
  [IO.File]::Move((Join-Path $or2 "$ovDir\Stock.java"), (Join-Path $aside2 'Stock.java'))
  Write-TestFile $or2 "$ovDir\Stock.java.l2stock.tmp" 'original Stock'
  Write-TestFile $or2 "$ovDir\Gone.java.l2stock.tmp" 'stale'
  $log = Invoke-Step23 $or2 @('-Branch', 'main') $BareOv
  Check 'killed between the move and the rename: the next run puts the .tmp in place (Stock = the original, the overlay one in overlay_removed), a stale .tmp of Gone removed' (Test-OverlayDone $or2 $log)
  # Killed after the rename, before its line: the original in place and the overlay file in overlay_removed - nothing moved twice.
  $or3 = New-Project 'or3' $ov1 $BareOv
  Add-TestOverlay $or3
  $null = Invoke-Step23 $or3 @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  $aside3 = Join-Path (Get-Backup $or3).FullName 'overlay_removed\scripts\ov'
  [void][IO.Directory]::CreateDirectory($aside3)
  [IO.File]::Move((Join-Path $or3 "$ovDir\Stock.java"), (Join-Path $aside3 'Stock.java'))
  Write-TestFile $or3 "$ovDir\Stock.java" 'original Stock'
  $log = Invoke-Step23 $or3 @('-Branch', 'main') $BareOv
  Check 'killed after the rename: the next run says the original is in place already, FINISHED, nothing moved twice' ((Test-OverlayDone $or3 $log) -and ($log -match '(?m)^  moved to backup\\update_\S+\\overlay_removed earlier, the original from game\\data_backup_l2bot is in place: game\\data\\scripts\\ov\\Stock\.java'))
  # git ls-tree fails on the snapshot (its head_sha is not in git): not checked - overlay=pending kept, FAILED, no step 09; fixed - done.
  $or4 = New-Project 'or4' $ov1 $BareOv
  Add-TestOverlay $or4
  Write-TestFile $or4 'server\game\config\server.ini' 'x=1'
  $null = Invoke-Step23 $or4 @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  $realHead = (@(Get-TxLines $or4) | Where-Object { $_ -match '^head_sha=' } | Select-Object -First 1).Substring(9)
  Set-TxLine $or4 'head_sha' '0123456789abcdef0123456789abcdef01234567'
  $log = Invoke-Step23 $or4 @('-Branch', 'main', '-Build') $BareOv
  Check 'ls-tree fails on the resume: "Datapack overlay: not checked - ...", FAILED ... could not be checked ... step 09 is not run, no step 09, overlay=pending, Gone.java on the server' (($log -match 'Datapack overlay: not checked - the datapack overlay of 0123456 could not be listed') -and ((Get-LastLine $log) -match '^SETUP 23 FAILED: the update is done, but the datapack overlay could not be checked \(backup\\update_\S+: .*\) - step 09 is not run; then run the same command again') -and (-not ($log -match 'Step 09 finished')) -and (@(Get-TxLines $or4) -contains 'overlay=pending') -and (Test-TestFile $or4 "$ovDir\Gone.java"))
  Set-TxLine $or4 'head_sha' $realHead
  $log = Invoke-Step23 $or4 @('-Branch', 'main', '-Build') $BareOv
  Check 'the snapshot fixed: the next run finishes the overlay and runs step 09' ((Test-OverlayDone $or4 $log) -and ($log -match 'Step 09 finished\.'))
  # git ls-tree fails on a fresh switch with -WorldCopy (fault injected by a copy of the step): the bots' data still comes back.
  $or5 = New-Project 'or5' $ov1 $BareOv
  Add-TestOverlay $or5
  Add-TestWorld $or5 'backup\update_20000102_000000'
  Write-TestFile $or5 'server\game\config\server.ini' 'x=1'
  $faultStep = New-SpoiledStepText $or5 "@('ls-tree', '-r', '-z', '--name-only'" "@('ls-tree', '--no-such-option', '-r', '-z', '--name-only'"
  $log = Invoke-Step23 $or5 @('-Branch', 'main', '-WorldCopy', 'backup\update_20000102_000000', '-Build') $BareOv -StepFile "$faultStep"
  Check 'ls-tree fails after a switch with -WorldCopy: the bots'' data comes back anyway, no step 09, FAILED ... could not be checked, overlay=pending' ($faultStep -and ((Get-Head $or5) -eq $ov2) -and ((Get-WorldValue $or5 'memory\a.json') -eq 'a copy') -and (-not ($log -match 'Step 09 finished')) -and ((Get-LastLine $log) -match '^SETUP 23 FAILED: the update is done, but the datapack overlay could not be checked') -and (@(Get-TxLines $or5) -contains 'overlay=pending'))
  Remove-Item -LiteralPath $faultStep
  # Left: Gone.java held (cannot move), Stock.java moved earlier and its original held (does not come back) - both named, no step 09.
  $or6 = New-Project 'or6' $ov1 $BareOv
  Add-TestOverlay $or6
  Write-TestFile $or6 'server\game\config\server.ini' 'x=1'
  $null = Invoke-Step23 $or6 @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  $aside6 = Join-Path (Get-Backup $or6).FullName 'overlay_removed\scripts\ov'
  [void][IO.Directory]::CreateDirectory($aside6)
  [IO.File]::Move((Join-Path $or6 "$ovDir\Stock.java"), (Join-Path $aside6 'Stock.java'))
  $heldGone = Lock-TestRead (Join-Path $or6 "$ovDir\Gone.java")
  $heldStock = Lock-TestFile (Join-Path $or6 'server\game\data_backup_l2bot\scripts\ov\Stock.java')
  try { $log = Invoke-Step23 $or6 @('-Branch', 'main', '-Build') $BareOv } finally { $heldGone.Dispose(); $heldStock.Dispose() }
  $leftLine = Get-LastLine $log
  Check 'left: FAILED names both kinds - could not be moved away (remove from server\game\data by hand: Gone) and moved away without the original (copy it from server\game\data_backup_l2bot: Stock); nothing else was done' (($leftLine -match '^SETUP 23 FAILED: the datapack overlay of the last update \(backup\\update_\S+\) is not finished: 1 file\(s\) of the old datapack overlay could not be moved away - remove them from server\\game\\data by hand: game\\data\\scripts\\ov\\Gone\.java; 1 file\(s\) of the old datapack overlay were moved away, but the original did not come back - copy it from server\\game\\data_backup_l2bot\\<path> to server\\game\\data\\<path>: scripts\\ov\\Stock\.java - nothing else was done; fix it and run the same command again\.$') -and (-not ($log -match 'Downloading branch')))
  Check 'left: both lists in the log (server\game\data\...Gone.java; data_backup_l2bot\...Stock.java -> data\...Stock.java), overlay=left:2, no step 09' (($log -match '(?m)^  server\\game\\data\\scripts\\ov\\Gone\.java\r?$') -and ($log -match '(?m)^  server\\game\\data_backup_l2bot\\scripts\\ov\\Stock\.java -> server\\game\\data\\scripts\\ov\\Stock\.java\r?$') -and (@(Get-TxLines $or6) -contains 'overlay=left:2') -and (-not ($log -match 'Step 09 finished')))
  $log = Invoke-Step23 $or6 @('-Branch', 'main', '-Build') $BareOv
  Check 'released: the next run finishes it (overlay=left:2 named), the original of Stock back, Gone moved, step 09 runs, FINISHED' ((Test-OverlayDone $or6 $log) -and ($log -match 'overlay=left:2\) was not finished') -and ($log -match 'Step 09 finished\.'))
  $or7 = New-Project 'or7' $ov1 $BareOv
  Add-TestOverlay $or7
  $null = Invoke-Step23 $or7 @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  $aside7 = Join-Path (Get-Backup $or7).FullName 'overlay_removed\scripts\ov'
  [void][IO.Directory]::CreateDirectory($aside7)
  [IO.File]::Move((Join-Path $or7 "$ovDir\Stock.java"), (Join-Path $aside7 'Stock.java'))
  $spoiledStep = New-SpoiledStepText $or7 "`$moved.NoStock += (`$rel -replace '/', '\')" '$moved.Stuck += $shown'
  $heldStock = Lock-TestFile (Join-Path $or7 'server\game\data_backup_l2bot\scripts\ov\Stock.java')
  try { $log = Invoke-Step23 $or7 @('-Branch', 'main') $BareOv -StepFile "$spoiledStep" } finally { $heldStock.Dispose() }
  Check 'spoil caught (a moved file without its original counted as not moved): no "the original did not come back"' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FAILED') -and (-not ((Get-LastLine $log) -match 'the original did not come back')))

  "== 03.12 review 2: an unfinished overlay stops the run, a build owed by tx.txt, the .tmp of a failed move, HEAD moved away"
  Invoke-TestGit $seedOv @('checkout', '-q', '-B', 'ov4', $ov2) | Out-Null
  Write-TestFile $seedOv 'extra.txt' 'a commit after ov2'
  $ov4 = Save-TestCommit $seedOv 'ov2 + one commit'
  $BareOv4 = Join-Path $Work 'overlay4.git'
  Invoke-TestGit $null @('clone', '-q', '--bare', $BareOv, $BareOv4) | Out-Null
  Invoke-TestGit $seedOv @('push', '-q', '--force', $BareOv4, "${ov4}:refs/heads/main") | Out-Null
  function Get-UpdateDirs { param($proj) return @(Get-ChildItem -LiteralPath (Join-Path $proj 'backup') -Directory -Filter 'update_*' | Sort-Object Name) }
  # N1: the overlay of U1 still cannot be moved away - the next run (a new commit in the branch) does not switch.
  $n1 = New-Project 'n1' $ov1 $BareOv
  Add-TestOverlay $n1
  $null = Invoke-Step23 $n1 @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  $held = Lock-TestRead (Join-Path $n1 "$ovDir\Gone.java")
  try { $log = Invoke-Step23 $n1 @('-Branch', 'main') $BareOv4 } finally { $held.Dispose() }
  $u1 = @(Get-UpdateDirs $n1)
  Check 'N1: the overlay of the last update still left - FAILED: the datapack overlay of the last update (<rel>) is not finished: <Gone> - nothing else was done; no download, HEAD ov2, U1 the only (last finished) update, overlay=left:1' (((Get-LastLine $log) -match '^SETUP 23 FAILED: the datapack overlay of the last update \(backup\\update_\S+\) is not finished: 1 file\(s\) of the old datapack overlay could not be moved away - remove them from server\\game\\data by hand: game\\data\\scripts\\ov\\Gone\.java - nothing else was done; fix it and run the same command again\.$') -and (-not ($log -match 'Downloading branch')) -and ((Get-Head $n1) -eq $ov2) -and ($u1.Count -eq 1) -and (@([IO.File]::ReadAllLines((Join-Path $u1[0].FullName 'tx.txt'))) -contains 'overlay=left:1'))
  $log = Invoke-Step23 $n1 @('-Branch', 'main') $BareOv4
  Check 'N1: released - the same command finishes U1, then switches to the new commit: FINISHED, HEAD ov4, U1 overlay=done' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $n1) -eq $ov4) -and (@([IO.File]::ReadAllLines((Join-Path $u1[0].FullName 'tx.txt'))) -contains 'overlay=done') -and (-not (Test-TestFile $n1 "$ovDir\Gone.java")))
  $n1s = New-Project 'n1s' $ov1 $BareOv
  Add-TestOverlay $n1s
  $null = Invoke-Step23 $n1s @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  $spoiledStep = New-SpoiledStepText $n1s 'if (($resumed.Stuck.Count + $resumed.NoStock.Count) -gt 0) {' 'if ($false) {'
  $held = Lock-TestRead (Join-Path $n1s "$ovDir\Gone.java")
  try { $log = Invoke-Step23 $n1s @('-Branch', 'main') $BareOv4 -StepFile "$spoiledStep" } finally { $held.Dispose() }
  Check 'N1 spoil caught (left files of the last update do not stop the run): the switch to ov4 happens' ($spoiledStep -and ((Get-Head $n1s) -eq $ov4))
  # N2: U1 failed before its build; the next run finishes the overlay but stops (a local change); the third (up to date) builds.
  function New-BuildProject {
    param($name)
    $proj = New-Project $name $ov1 $BareOv
    Add-TestOverlay $proj
    Write-TestFile $proj 'server\game\config\server.ini' 'x=1'
    Write-TestFile $proj 'setup\logs\09_build_bots.log' 'SETUP 09 FINISHED'
    $held = Lock-TestRead (Join-Path $proj "$ovDir\Gone.java")
    try { $first = Invoke-Step23 $proj @('-Branch', 'main', '-Build') $BareOv } finally { $held.Dispose() }
    return @{ Proj = $proj; Log = $first }
  }
  $n2 = New-BuildProject 'n2'
  $tx = Get-TxLines $n2.Proj
  Check 'N2 run 1: the overlay left (Gone held) - FAILED, no step 09, tx.txt build=pending, overlay=left:1' (((Get-LastLine $n2.Log) -match '^SETUP 23 FAILED: the update is done, but 1 file\(s\)') -and (-not ($n2.Log -match 'Step 09 finished')) -and ($tx -contains 'build=pending') -and ($tx -contains 'overlay=left:1'))
  Write-TestFile $n2.Proj 'README.txt' 'my edit'
  $log = Invoke-Step23 $n2.Proj @('-Branch', 'main', '-Build') $BareOv
  Check 'N2 run 2: the overlay finished, then the update stops (Local changes) - FAILED, no step 09, build=pending still' (($log -match 'was not finished - it is done now') -and ((Get-LastLine $log) -match '^SETUP 23 FAILED: Local changes') -and (-not ($log -match 'Step 09 finished')) -and (-not (Test-TestFile $n2.Proj "$ovDir\Gone.java")) -and (@(Get-TxLines $n2.Proj) -contains 'build=pending'))
  Write-TestFile $n2.Proj 'README.txt' 'v2'
  $log = Invoke-Step23 $n2.Proj @('-Branch', 'main', '-Build') $BareOv
  Check 'N2 run 3 (up to date, the last 09 log FINISHED): step 09 runs for U1 - the line, Step 09 finished, FINISHED, build=done' (($log -match 'Already up to date') -and ($log -match 'The last update \(backup\\update_\S+\) was not built yet \(tx\.txt build=pending\) - step 09 runs now\.') -and ($log -match 'Step 09 finished\.') -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and (@(Get-TxLines $n2.Proj) -contains 'build=done'))
  $log = Invoke-Step23 $n2.Proj @('-Branch', 'main', '-Build') $BareOv
  Check 'N2 run 4: nothing owed - no step 09' (((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and (-not ($log -match 'Step 09 finished')) -and (-not ($log -match 'was not built yet')))
  $n2s = New-BuildProject 'n2s'
  $log = Invoke-Step23 $n2s.Proj @('-Branch', 'main') $BareOv
  $spoiledStep = New-SpoiledStepText $n2s.Proj '$buildDue = Get-L2BuildDue $Root' '$buildDue = $null'
  $log = Invoke-Step23 $n2s.Proj @('-Branch', 'main', '-Build') $BareOv -StepFile "$spoiledStep"
  Check 'N2 spoil caught (the owed build not looked at): the up-to-date run does not run step 09' ($spoiledStep -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and (-not ($log -match 'Step 09 finished')))
  $n3 = New-BuildProject 'n3'
  Write-TestFile $n3.Proj 'server\setup_state\bots_built.txt' "format`t1`r`n"
  $log = Invoke-Step23 $n3.Proj @('-Branch', 'main', '-Build') $BareOv
  Check 'N2: a build record newer than U1 (step 09 run by the wizard) counts as its build - "built already", no step 09, build=done' (($log -match 'The last update \(backup\\update_\S+\) is built already') -and (-not ($log -match 'Step 09 finished')) -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and (@(Get-TxLines $n3.Proj) -contains 'build=done'))
  # N3: the move of the overlay file fails after the copy of its original - the .tmp goes in the same run, or is named.
  $n4 = New-Project 'n4' $ov1 $BareOv
  Add-TestOverlay $n4
  $held = Lock-TestRead (Join-Path $n4 "$ovDir\Stock.java")
  try { $log = Invoke-Step23 $n4 @('-Branch', 'main') $BareOv } finally { $held.Dispose() }
  Check 'N3: Stock.java held (the move fails after the original was copied): no Stock.java.l2stock.tmp left, FAILED names Stock.java (could not be moved away)' (((Get-LastLine $log) -match '^SETUP 23 FAILED: the update is done, but 1 file\(s\) of the old datapack overlay could not be moved away - remove them from server\\game\\data by hand: game\\data\\scripts\\ov\\Stock\.java - ') -and (-not (Test-TestFile $n4 "$ovDir\Stock.java.l2stock.tmp")) -and ((Read-TestFile $n4 "$ovDir\Stock.java") -eq 'overlay Stock'))
  $n4s = New-Project 'n4s' $ov1 $BareOv
  Add-TestOverlay $n4s
  $spoiledStep = New-SpoiledStepText $n4s 'try { [IO.File]::Delete($stockTmp) }' 'try { }'
  $held = Lock-TestRead (Join-Path $n4s "$ovDir\Stock.java")
  try { $log = Invoke-Step23 $n4s @('-Branch', 'main') $BareOv -StepFile "$spoiledStep" } finally { $held.Dispose() }
  Check 'N3 spoil caught (the .tmp not removed): Stock.java.l2stock.tmp left' ($spoiledStep -and (Test-TestFile $n4s "$ovDir\Stock.java.l2stock.tmp"))
  $n5 = New-Project 'n5' $ov1 $BareOv
  Add-TestOverlay $n5
  Write-TestFile $n5 "$ovDir\Stock.java.l2stock.tmp" 'stale'
  $held = Lock-TestRead (Join-Path $n5 "$ovDir\Stock.java.l2stock.tmp")
  try { $log = Invoke-Step23 $n5 @('-Branch', 'main') $BareOv } finally { $held.Dispose() }
  Check 'N3: a .tmp that cannot be removed (held) - named in "remove them from server\game\data by hand" and in the log' (((Get-LastLine $log) -match 'remove them from server\\game\\data by hand: [^\r\n]*game\\data\\scripts\\ov\\Stock\.java\.l2stock\.tmp') -and ($log -match '(?m)^  cannot remove game\\data\\scripts\\ov\\Stock\.java\.l2stock\.tmp: '))
  # N4: the project left the version of U1 (HEAD moved) - its unfinished overlay is not touched, overlay=skipped.
  $n6 = New-Project 'n6' $ov1 $BareOv
  Add-TestOverlay $n6
  $null = Invoke-Step23 $n6 @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  $u1 = @(Get-UpdateDirs $n6)[0]
  Invoke-TestGit $n6 @('checkout', '-q', '-B', 'main', $ov1) | Out-Null
  $log = Invoke-Step23 $n6 @('-Branch', 'main') $BareOv
  Check 'N4: HEAD moved back to ov1 - "the datapack overlay of <U1> is not finished, but the project is now at <ov1>, not <ov2> - not touched", U1 overlay=skipped; the run goes on (a new switch to ov2, its own overlay), FINISHED' (($log -match "The datapack overlay of backup\\$($u1.Name) is not finished, but the project is now at $($ov1.Substring(0, 7)), not $($ov2.Substring(0, 7)) - not touched\.") -and (@([IO.File]::ReadAllLines((Join-Path $u1.FullName 'tx.txt'))) -contains 'overlay=skipped') -and (-not ($log -match 'was not finished - it is done now')) -and ((Get-LastLine $log) -match '^SETUP 23 FINISHED') -and ((Get-Head $n6) -eq $ov2) -and (-not (Test-TestFile $n6 "$ovDir\Gone.java")))
  $n6s = New-Project 'n6s' $ov1 $BareOv
  Add-TestOverlay $n6s
  $null = Invoke-Step23 $n6s @('-Branch', 'main') $BareOv -Rules $dieAtOverlay
  Invoke-TestGit $n6s @('checkout', '-q', '-B', 'main', $ov1) | Out-Null
  $spoiledStep = New-SpoiledStepText $n6s 'if ($headSha -ne "$($last.Tx.target_sha)") {' 'if ($false) {'
  $log = Invoke-Step23 $n6s @('-Branch', 'main') $BareOv -StepFile "$spoiledStep"
  Check 'N4 spoil caught (HEAD not compared): the overlay of U1 is done on a project that left its version' ($spoiledStep -and ($log -match 'was not finished - it is done now'))

  "== the git commands of the step (ADR-0010 section 3), param() everywhere"
  foreach ($scriptFile in $Step23, $Engine, $Restore, $World, $Overlay) {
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
