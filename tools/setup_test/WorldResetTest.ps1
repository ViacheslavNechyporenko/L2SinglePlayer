# Harness of step 35 (setup\35_world_reset.ps1 - a new world without losing the old one, 28.12, ADR-2011) and of the key -NewWorld of
# step 32: real runs of copies of the steps in temporary game folders - never on this project, never with the MariaDB of this PC, never a
# network. (The key -Fresh of step 01 - tools\setup_test\CorePinTest.ps1.)
#  - A game folder here is made of small files, each with a text of its own: so every file of a world can be looked for by its SHA-256
#    wherever a run has put it.
#  - A killed run: in the copies of 35_world_reset.ps1 and 23_world.ps1 a call Step-Die stands after every change on the disk (a rename,
#    a key file - also between its .tmp and its replace -, a folder made or deleted). The variable L2WR_DIE=N kills the process of the step
#    at the N-th of them. For every N of -Reset, -Return and -Seal: nothing of a world is lost, the mark is there as soon as something has
#    moved, the same key again gives the tree of a run that was not killed; after a killed -Reset also -Return gives the old world back.
#  - Step 02 is not run here (it asks the real database): its result is made by hand - the database of the game, new bots' files, its log.
#  - Step 32 -NewWorld runs for real on the fake MariaDB of LocalDbStepTest.ps1 (its source is taken from that file).
#  - Spoils: a copy of the step with one change must fail the check it is made for.
# Four workers (this file again with -Worker 1..4), each in its own folder under -TempRoot, share the kills and the other cases.
# -TempRoot must be absent or empty, without spaces and non-English letters (none given - a new folder in TEMP). Deleted when all is well.
# Result: WORLD RESET TEST ALL OK (N) (exit 0); WORLD RESET TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\WorldResetTest.ps1 [-TempRoot <folder>]
param([string]$TempRoot = '', [int]$Worker = 0)
$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false) } catch { }
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$SetupSrc = Join-Path $ProjectRoot 'setup'
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Utf8 = New-Object System.Text.UTF8Encoding($false)
$WorkerCount = 4

if ($Worker -eq 0) {
  # ---------------------------------------------------------------- the parent: refusals, four workers, the sum
  $watch = [Diagnostics.Stopwatch]::StartNew()
  if (-not $TempRoot) { $TempRoot = Join-Path (Get-Item -LiteralPath $env:TEMP).FullName ("l2worldreset_" + [guid]::NewGuid().ToString('N').Substring(0, 8)) }
  $TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
  $refusal = ''
  $probe = $TempRoot
  while ($probe) { if ([IO.File]::Exists((Join-Path $probe 'CLAUDE.md'))) { $refusal = "it is inside the project tree $probe" }; $probe = Split-Path -Parent $probe }
  if ([IO.File]::Exists($TempRoot)) { $refusal = 'it is a file' }
  if ([IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0)) { $refusal = 'it is not empty' }
  if (($TempRoot -match '\s') -or ($TempRoot -match '[^\x00-\x7F]')) { $refusal = 'it has a space or non-English letters (step 32 refuses such a game folder)' }
  if ($refusal) { "REFUSED: -TempRoot $TempRoot - $refusal. Nothing was done."; exit 1 }
  $made = -not [IO.Directory]::Exists($TempRoot)
  [void][IO.Directory]::CreateDirectory($TempRoot)
  $crew = @()
  for ($w = 1; $w -le $WorkerCount; $w++) {
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = $PsExe
    $info.Arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`" -TempRoot $TempRoot\w$w -Worker $w"
    $info.UseShellExecute = $false; $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true; $info.RedirectStandardError = $true; $info.RedirectStandardInput = $true
    $info.StandardOutputEncoding = $Utf8
    $workerProc = [Diagnostics.Process]::Start($info)
    $workerProc.StandardInput.Close()
    $crew += [pscustomobject]@{ No = $w; Proc = $workerProc; Out = $workerProc.StandardOutput.ReadToEndAsync(); Err = $workerProc.StandardError.ReadToEndAsync() }
  }
  $checks = 0; $failed = 0
  foreach ($member in $crew) {
    if (-not $member.Proc.WaitForExit(600000)) { try { $member.Proc.Kill() } catch { } }
    $member.Proc.WaitForExit()
    $outText = $member.Out.Result
    "---- worker $($member.No)"
    $outText.TrimEnd()
    if ($member.Err.Result.Trim()) { $member.Err.Result.Trim() }
    if ($outText -match 'WORKER DONE (\d+) checks, (\d+) failed') { $checks += [int]$Matches[1]; $failed += [int]$Matches[2] } else { $checks++; $failed++; "  FAIL  worker $($member.No) did not come to its end" }
  }
  if ($failed -eq 0) {
    if ($made) { [IO.Directory]::Delete($TempRoot, $true) } else { foreach ($leftDir in [IO.Directory]::GetDirectories($TempRoot)) { [IO.Directory]::Delete($leftDir, $true) } }
  } else { "The folders are kept: $TempRoot" }
  "Time: $([Math]::Round($watch.Elapsed.TotalSeconds)) s"
  if ($failed -eq 0) { "WORLD RESET TEST ALL OK ($checks)"; exit 0 }
  "WORLD RESET TEST FAILED ($failed of $checks)"
  exit 1
}

# ---------------------------------------------------------------- a worker
$script:Checks = 0
$script:Failed = 0
[void][IO.Directory]::CreateDirectory($TempRoot)
$SecretWord = 'QwSecret77Zx'
$ShaProject = '1' * 40
$ShaCore = 'a' * 40
$Bots = 'server\game\data\aibots'
$ConfRel = 'server\game\config\Database.ini'
$MarkRel = 'setup\logs\35_world_reset_pending.txt'
$SchemaRel = 'server\setup_state\db_schema_incomplete.txt'
$ReadyJson = '{ "format": 1, "state": "ready", "version": "12.3.4", "time": "2026-12-01T00:00:00Z" }'
function Check { param([string]$Title, [bool]$Ok) $script:Checks++; if ($Ok) { "  ok    $Title" } else { $script:Failed++; "  FAIL  $Title" } }
function Write-Text { param([string]$FilePath, [string]$Text) [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($FilePath)); [IO.File]::WriteAllText($FilePath, $Text, $Utf8) }
function Read-Text {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return '' }
  $stream = New-Object IO.FileStream($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
  try { return ((New-Object IO.StreamReader($stream, $Utf8)).ReadToEnd() -replace "`r`n", "`n") } finally { $stream.Dispose() }
}
function Read-Keys { param([string]$FilePath) $map = @{}; foreach ($row in (Read-Text $FilePath).Split("`n")) { if ($row -match '^([a-z_]+)=(.*)$') { $map[$Matches[1]] = $Matches[2] } }; return $map }
$Hasher = [Security.Cryptography.SHA256]::Create()
function Get-Sha {
  param([string]$FilePath)
  $stream = New-Object IO.FileStream($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
  try { return [BitConverter]::ToString($Hasher.ComputeHash($stream)).Replace('-', '').ToLowerInvariant() } finally { $stream.Dispose() }
}
# The text of a step with the pairs old -> new put in; an old text that is not there exactly once stops the harness.
function Edit-Text {
  param([string]$Body, [string[]]$Pairs)
  for ($i = 0; $i -lt $Pairs.Count; $i += 2) {
    if ($Body.Split([string[]]@($Pairs[$i]), 'None').Count -ne 2) { throw "the text to change is not in the step exactly once: $($Pairs[$i])" }
    $Body = $Body.Replace($Pairs[$i], $Pairs[$i + 1])
  }
  return $Body
}
function Read-Step { param([string]$StepName) return ([IO.File]::ReadAllText((Join-Path $SetupSrc $StepName)) -replace '\r?\n', "`r`n") }
$TextWorld = Read-Step '23_world.ps1'
$Text32 = Read-Step '32_local_db.ps1'
$TextLib = Read-Step '32_local_db_lib.ps1'
$TextDownload = Read-Step '36_download_lib.ps1'
# A held file is waited for 10 s in the step - 1 s here.
$Text35 = Edit-Text (Read-Step '35_world_reset.ps1') @('[int]$WaitSec = 10', '[int]$WaitSec = 1')
$DieFn = "function Step-Die { `$script:dieNo++; if (`$env:L2WR_DIE -and (`$script:dieNo -eq [int]`$env:L2WR_DIE)) { [Diagnostics.Process]::GetCurrentProcess().Kill(); Start-Sleep -Seconds 60 } }`r`n"
$Die35 = Edit-Text $Text35 @(
  "`$ErrorActionPreference = 'Stop'`r`n", "`$ErrorActionPreference = 'Stop'`r`n$DieFn",
  "else { [IO.File]::Move(`$FromPath, `$ToPath) }`r`n      break", "else { [IO.File]::Move(`$FromPath, `$ToPath) }`r`n      Step-Die`r`n      break",
  '[IO.Directory]::Delete($CopyDir, $true)', '[IO.Directory]::Delete($CopyDir, $true); Step-Die',
  '[IO.Directory]::Delete($goneDir, $true)', '[IO.Directory]::Delete($goneDir, $true); Step-Die',
  "CreateDirectory((Join-Path `$copyPart 'aibots'))", "CreateDirectory((Join-Path `$copyPart 'aibots')); Step-Die",
  "CreateDirectory((Join-Path `$outDir 'aibots'))", "CreateDirectory((Join-Path `$outDir 'aibots')); Step-Die",
  "`r`n  [IO.File]::Delete(`$ResetMarkFile)`r`n", "`r`n  [IO.File]::Delete(`$ResetMarkFile); Step-Die`r`n")
$DieWorld = Edit-Text $TextWorld @(
  '$keyStream.Flush($true) } finally { $keyStream.Dispose() }', '$keyStream.Flush($true) } finally { $keyStream.Dispose() }; if (Test-Path function:Step-Die) { Step-Die }',
  "  else { [IO.File]::Move(`$temporary, `$FilePath) }`r`n", "  else { [IO.File]::Move(`$temporary, `$FilePath) }`r`n  if (Test-Path function:Step-Die) { Step-Die }`r`n")

# The parts of the world - the real list; what this harness expects of every name of it is written here by hand (a new name must be added).
. (Join-Path $SetupSrc '23_world.ps1')
$PartNames = Get-L2WorldParts
$GoesDirs = @('memory', 'archive')
$GoesFiles = @('chronicle.json', 'legacy.json', 'quest_log.json', 'active.txt', 'retired.txt', 'companion.json', 'debts.json', 'clans.json', 'market.json', 'gear_gift.json', 'mana_gift.json',
  'siege_smiths.json', 'dungeon_lab.json', 'population_order.json', 'population.json', 'craftlab.json', 'questlab.json', 'dynamic.json', 'raid_lessons.json', 'cloud_bots.json', 'crystal_orders.json', 'buffer_schemes.json', 'route_disputed.json.bad', 'rank_history.jsonl', 'party_stats.jsonl', 'party_stats.jsonl.1')
$StaysDirs = @('kb', 'map', 'map_cache', 'reports')
$StaysFiles = @('learned_routes.json', 'route_problems.json', 'route_edits.json', 'siege_posts.json', 'learned_skills.json', 'route_disputed.json', 'dungeon_rooms.json', 'raid_lab.json', 'crew_mix.txt', 'hotspots.json', 'goal_roads_found.json', 'agent_guides.json', 'textbook.json',
  'life.ini', 'debug.ini', 'agent.ini', 'synonyms.txt', 'door_packet.txt', 'crest_format.json', 'keep_items.json', 'cloud_usage.json', 'traders.json', 'crystals.json', 'gmshop.json', 'buffer.json', 'web_cache.txt')

function Set-Db {
  param([string]$Proj, [string]$Word)
  foreach ($dbRel in 'ibdata1', 'mysql\db.opt', 'mysql\global_priv.MAD', 'l2jmobiusinterlude\characters.ibd') { Write-Text (Join-Path $Proj "database\data\$dbRel") "$Word db $dbRel" }
}
# A finished step 02: the mark of an incomplete import is gone, the log is a little later than anything before it.
function Set-Step02 { param([string]$Proj, [string]$Word) Start-Sleep -Milliseconds 30; if ([IO.File]::Exists((Join-Path $Proj $SchemaRel))) { [IO.File]::Delete((Join-Path $Proj $SchemaRel)) }; Write-Text (Join-Path $Proj 'setup\logs\02_database.log') "02_database $Word`r`n`r`nSETUP 02 FINISHED`r`nThe local database is stopped again`r`n" }
# A game folder with a living world. $Small - a few bots' files only (the kills go through each of them); $Texts - other texts of the steps.
function New-World {
  param([string]$Name, [bool]$Small = $false, [hashtable]$Texts = @{})
  $proj = Join-Path $TempRoot $Name
  $stepTexts = @{ '35_world_reset.ps1' = $Text35; '23_world.ps1' = $TextWorld; '32_local_db.ps1' = $Text32; '32_local_db_lib.ps1' = $TextLib; '36_download_lib.ps1' = $TextDownload; 'world_format.txt' = "1`r`n" }
  foreach ($stepKey in $stepTexts.Keys) { Write-Text (Join-Path $proj "setup\$stepKey") $(if ($Texts.ContainsKey($stepKey)) { $Texts[$stepKey] } else { $stepTexts[$stepKey] }) }
  [void][IO.Directory]::CreateDirectory((Join-Path $proj 'setup\logs'))
  Write-Text (Join-Path $proj 'VERSION') "2026.12.28`r`n"
  Write-Text (Join-Path $proj '.git\HEAD') "ref: refs/heads/dev`n"
  Write-Text (Join-Path $proj '.git\refs\heads\dev') "$ShaProject`n"
  Write-Text (Join-Path $proj 'L2J_Mobius\.git\HEAD') "$ShaCore`n"
  Write-Text (Join-Path $proj $ConfRel) "URL = jdbc:mysql://127.0.0.1:47421/l2jmobiusinterlude`r`nLogin = l2bot`r`nPassword = $SecretWord`r`n"
  Write-Text (Join-Path $proj 'server\setup_state\bots_built.txt') 'built'
  foreach ($sqlRel in 'login\accounts.sql', 'game\characters.sql') { Write-Text (Join-Path $proj "server\db_installer\sql\$sqlRel") "schema $sqlRel" }
  Write-Text (Join-Path $proj 'database\local_db.json') $ReadyJson
  Write-Text (Join-Path $proj 'database\my.ini') "[mysqld]`r`ndatadir=$("$proj\database\data".Replace('\', '/'))`r`nport=47421`r`nbind-address=127.0.0.1`r`n[client]`r`nport=47421`r`n"
  Set-Db $proj 'old'
  $dirs = if ($Small) { @('memory', 'kb') } else { $GoesDirs + $StaysDirs }
  $names = if ($Small) { @('active.txt', 'life.ini', 'learned_routes.json', 'unknown.xyz') } else { $GoesFiles + $StaysFiles + @('unknown.xyz', 'learned_routes.json.bad') }
  foreach ($dirName in $dirs) { Write-Text (Join-Path $proj "$Bots\$dirName\one.json") "old $dirName one"; if (-not $Small) { Write-Text (Join-Path $proj "$Bots\$dirName\deep\two.json") "old $dirName two" } }
  foreach ($fileName in $names) { Write-Text (Join-Path $proj "$Bots\$fileName") "old $fileName" }
  Set-Step02 $proj 'old'
  return $proj
}
# What steps 32 and 02 and the first start leave: a new database, new bots' files (one the old world has too, two it has not).
function Set-NewWorld {
  param([string]$Proj)
  Set-Db $Proj 'new'
  Write-Text (Join-Path $Proj "$Bots\active.txt") 'new active.txt'
  Write-Text (Join-Path $Proj "$Bots\memory\new.json") 'new memory'
  Write-Text (Join-Path $Proj "$Bots\debts.json") 'new debts.json'
  Set-Step02 $Proj 'new'
}
function Invoke-Script {
  param([string]$ScriptPath, [string[]]$ScriptArgs, [int]$DieAt = 0)
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $PsExe
  $info.Arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$ScriptPath`" $($ScriptArgs -join ' ')"
  $info.UseShellExecute = $false; $info.CreateNoWindow = $true
  $info.RedirectStandardOutput = $true; $info.RedirectStandardError = $true; $info.RedirectStandardInput = $true
  if ($DieAt -gt 0) { $info.EnvironmentVariables['L2WR_DIE'] = "$DieAt" }
  $stepProc = [Diagnostics.Process]::Start($info)
  $stepProc.StandardInput.Close()
  $outTask = $stepProc.StandardOutput.ReadToEndAsync(); $errTask = $stepProc.StandardError.ReadToEndAsync()
  if (-not $stepProc.WaitForExit(120000)) { try { $stepProc.Kill() } catch { }; return @{ Code = -9; Out = 'TIMEOUT' } }
  # Not WaitForExit() without a time: a database started by the step may keep the pipes open.
  [void][Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]@($outTask, $errTask), 5000)
  $allOut = "$(if ($outTask.IsCompleted) { $outTask.Result })$(if ($errTask.IsCompleted) { $errTask.Result })"
  return @{ Code = $stepProc.ExitCode; Out = $allOut -replace "`r`n", "`n" }
}
# Step 35 in a folder: @{ Code; Out; Log; End = the last line of the log }.
function Invoke-35 {
  param([string]$Proj, [string]$Mode, [int]$DieAt = 0)
  for ($try = 1; $try -le 5; $try++) {
    $run = Invoke-Script (Join-Path $Proj 'setup\35_world_reset.ps1') @($Mode -split ' ') $DieAt
    $run.Log = Read-Text (Join-Path $Proj 'setup\logs\35_world_reset.log')
    # The fake java of worker 4 (or of another harness) that has just started or ends: its path cannot be read for a moment, the step
    # rightly refuses before any change - asked again.
    if ($run.Log -notmatch 'SETUP 35 FAILED: java PID \d+ may be the server of this folder') { break }
    Start-Sleep -Milliseconds 700
  }
  $run.End = "$(@($run.Log.Split("`n") | Where-Object { $_ }) | Select-Object -Last 1)"
  return $run
}
function Test-Good { param($Run) return (($Run.Code -eq 0) -and ($Run.End -like 'SETUP 35 FINISHED*')) }
function Test-Bad { param($Run, [string]$Words) return (($Run.Code -eq 1) -and ($Run.End -like 'SETUP 35 FAILED: *') -and ($Run.End -match $Words)) }
# Every file of a folder: "<path>|<SHA-256>", the times and the names of copies made equal; logs, locks and the steps left out; the folders
# right in backup\ are rows too.
function Get-Print {
  param([string]$Proj)
  $rows = @(foreach ($file in [IO.Directory]::GetFiles($Proj, '*', [IO.SearchOption]::AllDirectories)) {
    $rel = $file.Substring($Proj.Length + 1)
    if (($rel -match '^setup\\logs\\.*\.(log|lock)$') -or ($rel -like 'setup\*.ps1')) { continue }
    $shownRel = $rel -replace 'reset_\d{8}_\d{6}', 'reset_#'
    if (($rel -match '\\copy\.txt$') -or ($rel -like '*_pending.txt')) { "$shownRel|" + ((@((Read-Text $file).Split("`n") | Where-Object { $_ -and ($_ -notmatch '^(time|out_name|out_state)=') } | Sort-Object) -join ',') -replace 'reset_\d{8}_\d{6}', 'reset_#') }
    elseif ($rel -eq 'database\local_db.json') { $json = ConvertFrom-Json (Read-Text $file); "$shownRel|$($json.format) $($json.state) $($json.version)" }
    else { "$shownRel|$(Get-Sha $file)" }
  })
  if ([IO.Directory]::Exists("$Proj\backup")) { foreach ($dir in [IO.Directory]::GetDirectories("$Proj\backup")) { $rows += 'dir ' + ($dir.Substring($Proj.Length + 1) -replace 'reset_\d{8}_\d{6}', 'reset_#') } }
  return ((@($rows) | Sort-Object) -join "`n")
}
# Only the world in its place: the database folder, the server folder with the bots' files and the mark of an incomplete import.
function Select-World { param([string]$Print) return (@($Print.Split("`n") | Where-Object { $_ -match '^(database\\|server\\)' }) -join "`n") }
function Get-WorldPrint { param([string]$Proj) return (Select-World (Get-Print $Proj)) }
# A print without my.ini: it names the full path of its folder.
function Remove-IniRow { param([string]$Print) return (@($Print.Split("`n") | Where-Object { $_ -notlike 'database\my.ini|*' }) -join "`n") }
# The SHA-256 of every file of a world, wherever it lies now.
function Get-Contents {
  param([string]$Proj)
  $set = New-Object 'System.Collections.Generic.HashSet[string]'
  foreach ($part in 'database\data', $Bots, 'backup', 'server\setup_state') {
    if (-not [IO.Directory]::Exists("$Proj\$part")) { continue }
    foreach ($file in [IO.Directory]::GetFiles("$Proj\$part", '*', [IO.SearchOption]::AllDirectories)) { if ($file -notmatch 'copy\.txt(\.tmp)?$') { [void]$set.Add((Get-Sha $file)) } }
  }
  return , $set
}
function Copy-Tree {
  param([string]$FromDir, [string]$ToDir)
  [void][IO.Directory]::CreateDirectory($ToDir)
  foreach ($dir in [IO.Directory]::GetDirectories($FromDir, '*', [IO.SearchOption]::AllDirectories)) { [void][IO.Directory]::CreateDirectory($ToDir + $dir.Substring($FromDir.Length)) }
  foreach ($file in [IO.Directory]::GetFiles($FromDir, '*', [IO.SearchOption]::AllDirectories)) { [IO.File]::Copy($file, ($ToDir + $file.Substring($FromDir.Length)), $true) }
  $iniFile = "$ToDir\database\my.ini"
  if ([IO.File]::Exists($iniFile)) { Write-Text $iniFile ([IO.File]::ReadAllText($iniFile).Replace($FromDir.Replace('\', '/'), $ToDir.Replace('\', '/'))) }
}
function Get-Copies { param([string]$Proj) if ([IO.Directory]::Exists("$Proj\backup")) { [IO.Directory]::GetDirectories("$Proj\backup", 'reset_*') | ForEach-Object { [IO.Path]::GetFileName($_) } | Sort-Object } }
function Get-Difference {
  param([string]$Want, [string]$Have)
  $rows = @(Compare-Object $Want.Split("`n") $Have.Split("`n") | Select-Object -First 4 | ForEach-Object { "$($_.SideIndicator) $($_.InputObject)" })
  if ($rows.Count -gt 0) { return " [$($rows -join '; ')]" }
  return ''
}

# $Kind - the name of the folders; $FromDir - what is copied and killed; the tree and the world after the same key is run again.
# The points $First, $First + $Stride, ... until a run comes to its end; at least $Least of them.
function Test-Kills {
  param([string]$Kind, [string]$FromDir, [string]$Mode, [string]$WantTree, [string]$WantWorld, [int]$First, [int]$Stride, [int]$Least)
  $contents = Get-Contents $FromDir
  $points = 0
  for ($n = $First; $n -le 400; $n += $Stride) {
    $caseDir = Join-Path $TempRoot "$Kind$n"
    Copy-Tree $FromDir $caseDir
    $startWorld = Get-WorldPrint $caseDir
    $killed = Invoke-35 $caseDir $Mode $n
    if ($killed.Code -eq 0) { [IO.Directory]::Delete($caseDir, $true); break }
    $points++
    $problems = @()
    if ($killed.Code -ne -1) { $problems += "the killed run ended with $($killed.Code): $($killed.End)" }
    $have = Get-Contents $caseDir
    $lost = @($contents | Where-Object { -not $have.Contains($_) }).Count
    if ($lost -gt 0) { $problems += "$lost file(s) of a world are gone after the kill" }
    if ((-not [IO.File]::Exists("$caseDir\$MarkRel")) -and ((Get-WorldPrint $caseDir) -ne $startWorld)) { $problems += 'something has moved and there is no mark' }
    $backDir = ''
    if (@('kr', 'ko') -contains $Kind) { $backDir = Join-Path $TempRoot "$Kind${n}b"; Copy-Tree $caseDir $backDir }
    $again = Invoke-35 $caseDir $Mode
    if (-not (Test-Good $again)) { $problems += "again: $($again.End)" }
    $tree = Remove-IniRow (Get-Print $caseDir)
    if ($tree -ne $WantTree) { $problems += "again: another tree$(Get-Difference $WantTree $tree)" }
    if ($WantWorld -and ((Remove-IniRow (Get-WorldPrint $caseDir)) -ne $WantWorld)) { $problems += 'again: another world in its place' }
    if ($backDir) {
      # -Return after a killed -Reset: the old world, then step 02 and -Seal leave no mark and no empty folder. After a kill before the
      # mark (nothing has moved, there is no copy) it is refused.
      $hadMark = [IO.File]::Exists("$backDir\$MarkRel")
      $beforeBack = Get-Print $backDir
      $back = Invoke-35 $backDir '-Return'
      $backWorld = Remove-IniRow (Get-WorldPrint $backDir)
      if ($Kind -eq 'ko') {
        # The world was itself not filled to the end: step 02 would stop at its mark - refused before any change.
        if (-not (Test-Bad $back $(if ($hadMark) { 'not filled to the end.*Nothing was changed' } else { 'no whole copy' }))) { $problems += "-Return of a world with the mark of step 02: $($back.End)" }
        $diff = Get-Difference $beforeBack (Get-Print $backDir)
        if ($diff) { $problems += "-Return refused, but changed$diff" }
        $backWorld = $oldWorld
      } elseif ($hadMark) {
        if (-not (Test-Good $back)) { $problems += "-Return: $($back.End)" }
        Set-Step02 $backDir 'again'
        $sealed = Invoke-35 $backDir '-Seal'
        if ((-not (Test-Good $sealed)) -or [IO.File]::Exists("$backDir\$MarkRel")) { $problems += "-Return, -Seal: $($sealed.End)" }
        $rest = @(Get-Copies $backDir)
        if ($rest.Count -gt 0) { $problems += "-Return, -Seal: a copy is left: $($rest -join ', ')" }
      } elseif (-not (Test-Bad $back 'no whole copy')) { $problems += "-Return without a mark: $($back.End)" }
      if ($backWorld -ne $oldWorld) { $problems += "-Return: not the old world$(Get-Difference $oldWorld $backWorld)" }
    }
    if ($problems.Count -gt 0) { Check "$Kind, $Mode killed at point ${n}: $($problems -join ' | ')" $false }
    else { foreach ($doneDir in $caseDir, $backDir) { if ($doneDir) { [IO.Directory]::Delete($doneDir, $true) } } }
  }
  Check "${Kind}: $Mode killed at $points points here (1st $First, every $Stride, the end at $n) - nothing lost, the same key again gives the same tree$(if ($Kind -eq 'kr') { '; -Return gives the old world back' } elseif ($Kind -eq 'ko') { '; -Return is refused, the world has the mark of step 02' })" ($points -ge $Least)
}

try {
  # ================================================================ killed runs, shared by all the workers
  $dieTexts = @{ '35_world_reset.ps1' = $Die35; '23_world.ps1' = $DieWorld }
  $base = New-World 'base' $true $dieTexts
  $oldWorld = Remove-IniRow (Get-WorldPrint $base)
  # What a plain -Reset gives; the folder in the middle of a new world; the one after the new world is sealed.
  $refReset = Join-Path $TempRoot 'ref_reset'; Copy-Tree $base $refReset
  $r = Invoke-35 $refReset '-Reset'
  if (-not (Test-Good $r)) { throw "-Reset on the plain folder: $($r.End) $($r.Out)" }
  $wantReset = Remove-IniRow (Get-Print $refReset)
  $midBase = Join-Path $TempRoot 'mid_base'; Copy-Tree $refReset $midBase; Set-NewWorld $midBase
  $sealBase = Join-Path $TempRoot 'seal_base'; Copy-Tree $midBase $sealBase; Set-Step02 $sealBase 'new'
  $r = Invoke-35 $sealBase '-Seal'
  if (-not (Test-Good $r)) { throw "-Seal after a new world: $($r.End) $($r.Out)" }
  # The present world of this folder has the mark of an incomplete import: it goes out with it.
  Write-Text (Join-Path $sealBase $SchemaRel) 'new schema mark'
  # The old world with that mark.
  $markedBase = Join-Path $TempRoot 'marked_base'; Copy-Tree $base $markedBase
  Write-Text (Join-Path $markedBase $SchemaRel) 'old schema mark'
  $refMarked = Join-Path $TempRoot 'ref_marked'; Copy-Tree $markedBase $refMarked
  $r = Invoke-35 $refMarked '-Reset'
  if (-not (Test-Good $r)) { throw "-Reset of a world with the mark of step 02: $($r.End) $($r.Out)" }

  "== Killed at every point: -Reset; -Return (the exchange); -Return in the middle of a new world"
  Test-Kills 'kr' $base '-Reset' $wantReset '' $Worker $WorkerCount 3
  Test-Kills 'ko' $markedBase '-Reset' (Remove-IniRow (Get-Print $refMarked)) '' $Worker $WorkerCount 3
  $refReturn = Join-Path $TempRoot 'ref_return'; Copy-Tree $sealBase $refReturn
  $r = Invoke-35 $refReturn '-Return'
  $diff = Get-Difference $oldWorld (Remove-IniRow (Get-WorldPrint $refReturn))
  Check "-Return after a sealed new world: FINISHED, the old world is in its place$diff ($($r.End))" ((Test-Good $r) -and (-not $diff))
  Test-Kills 'kx' $sealBase '-Return' (Remove-IniRow (Get-Print $refReturn)) $oldWorld $Worker $WorkerCount 3
  $refMid = Join-Path $TempRoot 'ref_mid'; Copy-Tree $midBase $refMid
  $r = Invoke-35 $refMid '-Return'
  $midCopies = @(Get-Copies $refMid)
  $diff = Get-Difference $oldWorld (Remove-IniRow (Get-WorldPrint $refMid))
  Check "-Return in the middle of a new world (state=database): the old world is back, one copy state=unfinished$diff ($($r.End))" ((Test-Good $r) -and (-not $diff) -and ($midCopies.Count -eq 1) -and ((Read-Keys "$refMid\backup\$($midCopies[0])\copy.txt").state -eq 'unfinished'))
  Test-Kills 'km' $midBase '-Return' (Remove-IniRow (Get-Print $refMid)) $oldWorld $Worker $WorkerCount 3

  # ================================================================ the other cases, one share for every worker
  if ($Worker -eq 1) {
    "== The names of the bots' files"
    $allNames = @(@($PartNames.Soul) + @($PartNames.SoulDir) + @($PartNames.Roads) + @($PartNames.Ledger) + @($PartNames.Settings) + @($PartNames.Derived) + @($PartNames.NotCopied) | Sort-Object -Unique)
    $handNames = @($GoesDirs + $GoesFiles + $StaysDirs + $StaysFiles | Sort-Object -Unique)
    $unsaid = @(Compare-Object $allNames $handNames | ForEach-Object { "$($_.SideIndicator) $($_.InputObject)" })
    Check "every name of Get-L2WorldParts ($($allNames.Count)) is said here to go or to stay$(if ($unsaid) { ': ' + ($unsaid -join ', ') })" (($unsaid.Count -eq 0) -and ($allNames.Count -gt 40))

    "== A whole circle: -Reset, a new world, -Seal, -Return twice"
    $p = New-World 'circle'
    $start = Get-WorldPrint $p
    $staying = $StaysDirs + $StaysFiles
    $stayStart = @($start.Split("`n") | Where-Object { $row = $_; @($staying | Where-Object { $row.StartsWith("$Bots\$_\") -or $row.StartsWith("$Bots\$_|") }).Count -gt 0 })
    $r = Invoke-35 $p '-Reset'
    Check "-Reset: FINISHED ($($r.End))" (Test-Good $r)
    foreach ($title in '== 1. Checks ==', '== 2. Stop the database ==', '== 3. Set the database aside ==', "== 4. Set the bots' files aside ==", '== 5. Check the copy ==') { Check "-Reset: the log has $title" ($r.Log.Contains("`n$title`n")) }
    $left = @(@(Get-ChildItem -LiteralPath "$p\$Bots" -Force).Name | Sort-Object)
    Check "-Reset: only the names that stay are left in aibots ($($left.Count))" (($left -join ',') -eq (@($staying | Sort-Object) -join ','))
    $stayNow = @((Get-WorldPrint $p).Split("`n") | Where-Object { $_.StartsWith("$Bots\") })
    Check "the roads, the settings and the derived files are byte for byte in their places ($($stayStart.Count))" (($stayStart.Count -eq ($StaysFiles.Count + 2 * $StaysDirs.Count)) -and (($stayNow -join "`n") -eq ($stayStart -join "`n")))
    $c = @(Get-Copies $p)
    $k = Read-Keys "$p\backup\$($c[0])\copy.txt"
    Check 'the copy: every key of copy.txt, whole, no .part, the counts of the database and of the bots, no schema mark' (($c.Count -eq 1) -and ($c[0] -match '^reset_\d{8}_\d{6}$') -and ($k.format -eq '1') -and ($k.kind -eq 'reset') -and ("reset_$($k.time)" -eq $c[0]) -and ($k.state -eq 'whole') -and ($k.version -eq '2026.12.28') -and ($k.project_sha -eq $ShaProject) -and ($k.core_sha -eq $ShaCore) -and ($k.world_format -eq '1') -and ($k.mariadb -eq '12.3.4') -and ($k.port -eq '47421') -and ($k.db_files -eq '4') -and ([int]$k.db_bytes -gt 40) -and ($k.bots_files -eq "$($GoesFiles.Count + 2 + 4)") -and ($k.schema_mark -eq 'no') -and ($k.clean_stop -eq 'yes'))
    $m = Read-Keys "$p\$MarkRel"
    Check 'the mark: format=1, op=reset, copy=backup\reset_..., state=database' (($m.format -eq '1') -and ($m.op -eq 'reset') -and ($m.copy -eq "backup\$($c[0])") -and ($m.state -eq 'database'))
    $r = Invoke-35 $p '-Reset'
    Check "-Reset again before step 32: FINISHED, still one copy ($($r.End))" ((Test-Good $r) -and (@(Get-Copies $p).Count -eq 1))
    foreach ($early in @(@('no new database', { }), @('no database of the game', { Write-Text "$p\database\data\mysql\db.opt" 'x' }), @('step 02 not run after the move', { Set-Db $p 'new' }))) {
      & $early[1]
      $r = Invoke-35 $p '-Seal'
      Check "-Seal too early ($($early[0])): refused, the copy and the mark stay ($($r.End))" ((Test-Bad $r 'Nothing was changed') -and (@(Get-Copies $p).Count -eq 1) -and [IO.File]::Exists("$p\$MarkRel"))
    }
    Set-NewWorld $p
    Write-Text "$p\$SchemaRel" 'x'
    $r = Invoke-35 $p '-Seal'
    Check "-Seal with an incomplete import: refused ($($r.End))" (Test-Bad $r 'import')
    [IO.File]::Delete("$p\$SchemaRel")
    $r = Invoke-35 $p '-Seal'
    foreach ($title in '== 1. Checks ==', '== 2. The last copy ==') { Check "-Seal: the log has $title" ($r.Log.Contains("`n$title`n")) }
    Check "-Seal: FINISHED, the mark is gone, the copy stays ($($r.End))" ((Test-Good $r) -and (-not [IO.File]::Exists("$p\$MarkRel")) -and (@(Get-Copies $p).Count -eq 1))
    $r = Invoke-35 $p '-Seal'
    Check "-Seal again: FINISHED, nothing to finish ($($r.End))" ((Test-Good $r) -and ($r.End -match 'nothing to finish') -and (@(Get-Copies $p).Count -eq 1))
    $new = Get-Print $p
    $r = Invoke-35 $p '-Return'
    foreach ($title in '== 1. Checks ==', '== 2. Stop the database ==', '== 3. Set the present world aside ==', '== 4. Put the copy back ==', '== 5. Check the world ==') { Check "-Return: the log has $title" ($r.Log.Contains("`n$title`n")) }
    $diff = Get-Difference $start (Get-WorldPrint $p)
    Check "-Return: the old world byte for byte, nothing of the new one in it$diff" ((Test-Good $r) -and (-not $diff))
    $r = Invoke-35 $p '-Return'
    Check "-Return again before step 02: FINISHED, nothing changed ($($r.End))" ((Test-Good $r) -and ((Get-WorldPrint $p) -eq $start))
    Set-Step02 $p 'back'
    $r = Invoke-35 $p '-Seal'
    $r2 = Invoke-35 $p '-Return'
    Set-Step02 $p 'forth'
    $r3 = Invoke-35 $p '-Seal'
    $diff = Get-Difference $new (Get-Print $p)
    Check "the exchange there and back: the whole tree is the one from before both$diff" ((Test-Good $r) -and (Test-Good $r2) -and (Test-Good $r3) -and (-not $diff))
    $hits = @([IO.Directory]::GetFiles($p, '*', [IO.SearchOption]::AllDirectories) | Where-Object { ($_ -ne "$p\$ConfRel") -and (Read-Text $_).Contains($SecretWord) })
    Check "the password of the settings is in no copy and in no log$(if ($hits) { ': ' + ($hits -join ', ') })" ($hits.Count -eq 0)

    "== Spoil: the return as a merge"
    $spoil = Edit-Text $Text35 @('$leaving = @(Select-L2ResetLeaving $AlsoNames)', '$leaving = @(Select-L2ResetLeaving $AlsoNames | Where-Object { ($AlsoNames.Count -eq 0) -or ($AlsoNames -contains $_) })')
    $p = Join-Path $TempRoot 'merge'; Copy-Tree $sealBase $p
    Write-Text "$p\setup\35_world_reset.ps1" $spoil
    Write-Text "$p\setup\23_world.ps1" $TextWorld
    $r = Invoke-35 $p '-Return'
    $diff = Get-Difference $oldWorld (Remove-IniRow (Get-WorldPrint $p))
    Check "caught: a file of the new world alone stays in the old one$diff ($($r.End))" ($diff.Contains('=> ' + "$Bots\debts.json"))
  }

  if ($Worker -eq 2) {
    "== Refusals: nothing is changed"
    # What is wrong, the key, the words of the refusal, how the folder is spoiled, what is undone after the run (it gets what the spoiler gave).
    $script:refuseNo = 0
    function Test-Refusal {
      param([string]$Name, [string]$Mode, [string]$Words, [scriptblock]$Spoiler, [scriptblock]$After = $null)
      $script:refuseNo++
      $dir = Join-Path $TempRoot "no$($script:refuseNo)"
      if ($Mode -eq '-Return') { Copy-Tree $sealBase $dir } else { Copy-Tree $base $dir }
      $kept = & $Spoiler $dir
      $before = Get-Print $dir
      $ran = Invoke-35 $dir $Mode
      $diff = Get-Difference $before (Get-Print $dir)
      if ($After) { & $After $kept }
      Check "$Mode, ${Name}: refused, nothing changed$diff ($($ran.End))" ((Test-Bad $ran $Words) -and (-not $diff))
    }
    function Get-OnlyCopy { param([string]$Proj) return "$Proj\backup\$(@(Get-Copies $Proj)[0])" }
    $letGo = { param($held) $held.Dispose() }
    $unlink = { param($linkPath) [IO.Directory]::Delete($linkPath) }
    foreach ($mode in '-Reset', '-Return') {
      Test-Refusal 'the database of Windows' $mode 'not in the game folder' { param($d) [IO.File]::Delete("$d\database\local_db.json") }
      Test-Refusal 'an update stopped in the middle' $mode '23_update_pending' { param($d) Write-Text "$d\setup\logs\23_update_pending.txt" 'backup=x' }
      Test-Refusal 'a held file in the data folder' $mode 'could not be moved.*Nothing was changed' { param($d) New-Object IO.FileStream("$d\database\data\ibdata1", [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::ReadWrite) } $letGo
      Test-Refusal 'a broken mark' $mode 'cannot be read' { param($d) Write-Text "$d\$MarkRel" "format=1`r`nop=reset`r`ncopy=..\x`r`nstate=out`r`n" }
      Test-Refusal 'the update runs' $mode 'step 23 runs' { param($d) New-Object IO.FileStream("$d\setup\logs\23_update.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read) } $letGo
      foreach ($linkRel in "$Bots\memory", 'backup', 'database') {
        Test-Refusal "a junction $linkRel" $mode 'is a link' {
          param($d)
          $far = "$d.far$([guid]::NewGuid().ToString('N').Substring(0, 4))"
          if ([IO.Directory]::Exists("$d\$linkRel")) { [IO.Directory]::Move("$d\$linkRel", $far) } else { [void][IO.Directory]::CreateDirectory($far) }
          $null = New-Item -ItemType Junction -Path "$d\$linkRel" -Target $far
          return "$d\$linkRel"
        } $unlink
      }
    }
    Test-Refusal 'a junction in the copy' '-Return' 'is a link' { param($d) $linkPath = "$(Get-OnlyCopy $d)\aibots\far"; $null = New-Item -ItemType Junction -Path $linkPath -Target "$base\$Bots"; return $linkPath } $unlink
    Test-Refusal 'a data folder without mysql' '-Reset' 'no system folder mysql' { param($d) [IO.Directory]::Delete("$d\database\data\mysql", $true) }
    Test-Refusal 'no copy' '-Return' 'no whole copy' { param($d) [IO.Directory]::Delete("$d\backup", $true) }
    Test-Refusal 'the copy without db_data\mysql' '-Return' 'no db_data' { param($d) [IO.Directory]::Delete("$(Get-OnlyCopy $d)\db_data\mysql", $true) }
    Test-Refusal 'the copy with a file less' '-Return' 'copy.txt says' { param($d) [IO.File]::Delete("$(Get-OnlyCopy $d)\db_data\ibdata1") }
    Test-Refusal 'the copy with a longer bots file' '-Return' 'copy.txt says' { param($d) [IO.File]::AppendAllText("$(Get-OnlyCopy $d)\aibots\active.txt", 'more') }
    Test-Refusal 'only a .part' '-Return' 'no whole copy' { param($d) $one = Get-OnlyCopy $d; [IO.Directory]::Move($one, "$one.part") }
    Test-Refusal 'only an unfinished copy' '-Return' 'no whole copy' { param($d) Set-L2WorldKey "$(Get-OnlyCopy $d)\copy.txt" 'state' 'unfinished' }
    Test-Refusal 'another server core' '-Return' 'server core' { param($d) Write-Text "$d\L2J_Mobius\.git\HEAD" "$('b' * 40)`n" }
    Test-Refusal 'another MariaDB' '-Return' 'MariaDB' { param($d) Set-L2WorldKey "$(Get-OnlyCopy $d)\copy.txt" 'mariadb' '11.0.1' }
    Test-Refusal 'a newer world format' '-Return' 'world format 2 is newer' { param($d) Set-L2WorldKey "$(Get-OnlyCopy $d)\copy.txt" 'world_format' '2' }
    Test-Refusal 'the return is open' '-Reset' 'return of the earlier world' { param($d) Write-Text "$d\$MarkRel" "format=1`r`nop=return`r`ncopy=backup\reset_20260101_000000`r`nstate=out`r`n" }
    Test-Refusal 'two keys' '-Reset -Seal' 'exactly one' { param($d) }
    Test-Refusal 'a junction deep in the data folder' '-Reset' 'is a link' { param($d) $linkPath = "$d\database\data\mysql\far"; $null = New-Item -ItemType Junction -Path $linkPath -Target "$base\$Bots"; return $linkPath } $unlink

    # A refusal and the same with a spoiled step: the spoil must not refuse with these words any more.
    function Test-RefusalSpoil {
      param([string]$Name, [string]$Mode, [string]$Words, [scriptblock]$Spoiler, [string[]]$Pairs)
      Test-Refusal $Name $Mode $Words $Spoiler
      $dir = Join-Path $TempRoot "sp$($script:refuseNo)"
      if ($Mode -eq '-Return') { Copy-Tree $sealBase $dir } else { Copy-Tree $base $dir }
      $null = & $Spoiler $dir
      Write-Text "$dir\setup\35_world_reset.ps1" (Edit-Text $Text35 $Pairs)
      $ran = Invoke-35 $dir $Mode
      Check "spoil caught: $Mode, $Name - not refused so ($($ran.End))" (-not (Test-Bad $ran $Words))
    }
    # A folder with a stopped return: the mark, the state of the copy and what else is put into its copy.txt.
    $openReturn = { param($d, [string]$StateName, [hashtable]$Keys) $one = Get-OnlyCopy $d; Set-L2WorldKey "$one\copy.txt" 'state' 'returning'; foreach ($keyName in $Keys.Keys) { Set-L2WorldKey "$one\copy.txt" $keyName $Keys[$keyName] }; Write-Text "$d\$MarkRel" "format=1`r`nop=return`r`ncopy=backup\$([IO.Path]::GetFileName($one))`r`nstate=$StateName`r`n" }
    "== What step 02 needs"
    Test-RefusalSpoil 'no *.sql for login' '-Reset' 'sql\\login.*Nothing was changed' { param($d) [IO.File]::Delete("$d\server\db_installer\sql\login\accounts.sql") } @('$needText = Get-L2ResetStep02Need', '$needText = ''''')
    Test-Refusal 'no folder sql\game' '-Reset' 'sql\\game.*Nothing was changed' { param($d) [IO.Directory]::Delete("$d\server\db_installer\sql\game", $true) }
    Test-Refusal 'no server\game' '-Reset' 'no server\\game.*Nothing was changed' { param($d) [IO.Directory]::Delete("$d\server\game", $true) }
    Test-RefusalSpoil 'the copy with the mark of an incomplete import' '-Return' 'not filled to the end.*backup\\reset_\d{8}_\d{6}.*Nothing was changed' { param($d) Write-Text "$(Get-OnlyCopy $d)\setup_state\db_schema_incomplete.txt" 'x' } @('if ((-not $resumed) -and (($schemaAway', 'if ($false -and (($schemaAway')
    "== A broken copy.txt, a strange out_name"
    Test-Refusal 'an empty copy.txt' '-Return' 'no whole copy.*reset_\d{8}_\d{6} \(its copy\.txt is empty' { param($d) Write-Text "$(Get-OnlyCopy $d)\copy.txt" '' }
    Test-Refusal 'a copy.txt of zeros' '-Return' 'no whole copy.*is empty' { param($d) [IO.File]::WriteAllBytes("$(Get-OnlyCopy $d)\copy.txt", (New-Object byte[] 400)) }
    Test-Refusal 'a stopped return, its copy.txt empty, the present world in out\' '-Return' 'cannot be told for sure.*out\\db_data.*Nothing was changed' { param($d) & $openReturn $d 'in' @{}; $one = Get-OnlyCopy $d; [void][IO.Directory]::CreateDirectory("$one\out"); [IO.Directory]::Move("$d\database\data", "$one\out\db_data"); Write-Text "$one\copy.txt" '' }
    Test-RefusalSpoil 'a stopped return before its first move, its copy.txt empty' '-Return' 'cannot be told for sure.*Nothing was changed' { param($d) & $openReturn $d 'out' @{}; Write-Text "$(Get-OnlyCopy $d)\copy.txt" '' } @('$copyWhy = Get-L2ResetKeysWhy $copyDir', '$copyWhy = ''''')
    Test-Refusal 'a stopped return, out\copy.txt empty' '-Return' 'part of the present world is in it' { param($d) & $openReturn $d 'out' @{ out_name = 'reset_20261228_101010'; out_state = 'whole' }; $one = Get-OnlyCopy $d; [void][IO.Directory]::CreateDirectory("$one\out"); [IO.Directory]::Move("$d\database\data", "$one\out\db_data"); Write-Text "$one\out\copy.txt" '' }
    Test-Refusal 'a stopped return without out_name' '-Return' 'out_name=' { param($d) & $openReturn $d 'out' @{} }
    Test-RefusalSpoil 'a stopped return, out_name leads out of backup\' '-Return' 'out_name=.*Nothing was changed' { param($d) & $openReturn $d 'out' @{ out_name = '..\evil_name'; out_state = 'whole' } } @('-cnotmatch ''\Areset_\d{8}_\d{6}\z''', '-cnotmatch ''.''')
    Test-Refusal 'a stopped return, a strange out_state' '-Return' 'out_state=' { param($d) & $openReturn $d 'out' @{ out_name = 'reset_20261228_101010'; out_state = 'moving' } }
    Test-Refusal 'a whole copy with a strange out_name' '-Return' 'out_name=' { param($d) Set-L2WorldKey "$(Get-OnlyCopy $d)\copy.txt" 'out_name' 'reset_20261228_101010\..\x' }
  }

  if ($Worker -eq 3) {
    "== The locks"
    $p = Join-Path $TempRoot 'locks'; Copy-Tree $base $p
    Write-Text "$p\setup\logs\35_world_reset.log" 'the log of the running one'
    $held = New-Object IO.FileStream("$p\setup\logs\35_world_reset.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
    $r = Invoke-35 $p '-Reset'
    $held.Dispose()
    Check "a second run: refused on the screen, the log of the first one is not touched ($($r.Out.Trim()))" (($r.Code -eq 1) -and ($r.Out -match 'SETUP 35 FAILED: ') -and ($r.Log -eq 'the log of the running one'))
    $held = New-Object IO.FileStream("$p\setup\logs\32_local_db.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
    foreach ($mode in '-Reset', '-Return', '-Seal') { $r = Invoke-35 $p $mode; Check "${mode}: the lock of the local database is held - refused ($($r.End))" (Test-Bad $r 'Nothing was changed') }
    $held.Dispose()

    "== A held bots' file: the run stops in the middle and is finished later"
    $p = Join-Path $TempRoot 'heldbot'; Copy-Tree $base $p
    $held = New-Object IO.FileStream("$p\$Bots\memory\one.json", [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::ReadWrite)
    $r = Invoke-35 $p '-Reset'
    $held.Dispose()
    $m = Read-Keys "$p\$MarkRel"
    Check "-Reset: FAILED, the mark says state=out, the database is in the copy ($($r.End))" ((Test-Bad $r 'could not be moved') -and ($m.state -eq 'out') -and [IO.Directory]::Exists("$p\$($m.copy).part\db_data\mysql"))
    $r = Invoke-35 $p '-Seal'
    Check "-Seal now: refused ($($r.End))" (Test-Bad $r 'not finished')
    $r = Invoke-35 $p '-Reset'
    $diff = Get-Difference $wantReset (Remove-IniRow (Get-Print $p))
    Check "-Reset again: the tree of a plain run$diff" ((Test-Good $r) -and (-not $diff))

    "== copy.txt lost in the middle of -Reset"
    $brokenBase = Join-Path $TempRoot 'broken_base'; Copy-Tree $base $brokenBase
    $held = New-Object IO.FileStream("$brokenBase\$Bots\memory\one.json", [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::ReadWrite)
    $null = Invoke-35 $brokenBase '-Reset'
    $held.Dispose()
    $brokenPart = "backup\$(@(Get-Copies $brokenBase)[0])"
    [IO.File]::WriteAllBytes("$brokenBase\$brokenPart\copy.txt", (New-Object byte[] 300))
    $was = Get-Print $brokenBase
    $r = Invoke-35 $brokenBase '-Reset'
    Check "-Reset again: refused, the folders are named, nothing changed ($($r.End))" ((Test-Bad $r 'is empty.*db_data.*35_world_reset_undo\.bat.*Nothing was changed') -and ((Get-Print $brokenBase) -eq $was))
    foreach ($way in 'reset / out', 'return / in') {
      $p = Join-Path $TempRoot "broken_$($way.Substring(0, 5))"; Copy-Tree $brokenBase $p
      if ($way -like 'return*') { Set-L2WorldKey "$p\$MarkRel" 'op' 'return'; Set-L2WorldKey "$p\$MarkRel" 'state' 'in' }
      $r = Invoke-35 $p '-Return'
      $diff = Get-Difference $oldWorld (Remove-IniRow (Get-WorldPrint $p))
      Check "-Return then (the mark $way): there is only one world - it goes back to its place with a WARNING$diff ($($r.End))" ((Test-Good $r) -and (-not $diff) -and ($r.Log -match 'WARNING: .*only put back') -and (@(Get-Copies $p).Count -eq 0))
    }
    $p = Join-Path $TempRoot 'broken_early'; Copy-Tree $base $p
    Write-Text "$p\$MarkRel" "format=1`r`nop=reset`r`ncopy=backup\reset_20260101_000000`r`nstate=out`r`n"
    [void][IO.Directory]::CreateDirectory("$p\backup\reset_20260101_000000.part\aibots"); Write-Text "$p\backup\reset_20260101_000000.part\copy.txt" ''
    $r = Invoke-35 $p '-Reset'
    $diff = Get-Difference $wantReset (Remove-IniRow (Get-Print $p))
    Check "-Reset with an empty copy.txt and nothing moved yet: written anew, the tree of a plain run$diff ($($r.End))" ((Test-Good $r) -and (-not $diff))

    "== A file of the database that goes away while the files are counted"
    $vanish = @('$item = $queue.Pop()', '$item = $queue.Pop(); if ($item -like ''*\vanish.tmp'') { [IO.File]::Delete($item) }')
    foreach ($spoiled in $false, $true) {
      $p = Join-Path $TempRoot "vanish$([int]$spoiled)"; Copy-Tree $base $p
      Write-Text "$p\database\data\vanish.tmp" 'a temporary file'
      Write-Text "$p\setup\35_world_reset.ps1" (Edit-Text $Text35 $(if ($spoiled) { $vanish + @('if (-not (Test-L2ResetThere $item)) { continue }', '') } else { $vanish }))
      $r = Invoke-35 $p '-Reset'
      if ($spoiled) { Check "spoil caught: a file that is gone stops the count ($($r.End))" ($r.Code -eq 1) }
      else { $diff = Get-Difference $wantReset (Remove-IniRow (Get-Print $p)); Check "-Reset: FINISHED, the file is not counted$diff ($($r.End))" ((Test-Good $r) -and (-not $diff)) }
    }

    "== Both the source and the target: a stop, nothing is written over"
    function Test-Both {
      param([string]$Name, [string]$StepText)
      $dir = Join-Path $TempRoot $Name; Copy-Tree $base $dir
      Write-Text "$dir\setup\35_world_reset.ps1" $StepText
      Write-Text "$dir\$MarkRel" "format=1`r`nop=reset`r`ncopy=backup\reset_20260101_000000`r`nstate=out`r`n"
      Write-Text "$dir\backup\reset_20260101_000000.part\db_data\mysql\db.opt" 'the earlier database'
      Write-Text "$dir\backup\reset_20260101_000000.part\copy.txt" "format=1`r`nkind=reset`r`ntime=20260101_000000`r`nstate=moving`r`n"
      $ran = Invoke-35 $dir '-Reset'
      return @{ End = $ran.End; Stopped = (Test-Bad $ran 'nothing is ever written over'); Kept = (((Read-Text "$dir\backup\reset_20260101_000000.part\db_data\mysql\db.opt") -eq 'the earlier database') -and [IO.File]::Exists("$dir\database\data\ibdata1")) }
    }
    $t = Test-Both 'both' $Text35
    Check "-Reset with database\data and db_data both there: FAILED, both stay ($($t.End))" ($t.Stopped -and $t.Kept)
    $spoil = Edit-Text $Text35 @('if ($hasFrom -and $hasTo) { throw', 'if ($hasFrom -and $hasTo) { if ([IO.Directory]::Exists($ToPath)) { [IO.Directory]::Delete($ToPath, $true) } else { [IO.File]::Delete($ToPath) }; $hasTo = $false }; if ($false) { throw')
    $t = Test-Both 'both_spoil' $spoil
    Check "spoil caught: a move that writes over the target ($($t.End))" ((-not $t.Stopped) -and (-not $t.Kept))

    "== The mark before the first move"
    # Killed at the first point where the data folder is gone: is the mark there?
    function Test-MarkFirst {
      param([string]$Name, [string]$StepText)
      for ($n = 1; $n -le 40; $n++) {
        $dir = Join-Path $TempRoot "$Name$n"; Copy-Tree $base $dir
        Write-Text "$dir\setup\35_world_reset.ps1" $StepText
        $ran = Invoke-35 $dir '-Reset' $n
        if (-not [IO.Directory]::Exists("$dir\database\data")) { return @{ Moved = ($ran.Code -eq -1); Marked = [IO.File]::Exists("$dir\$MarkRel") } }
      }
      return @{ Moved = $false; Marked = $false }
    }
    $t = Test-MarkFirst 'marked' $Die35
    Check 'killed right after the first move: the mark is there' ($t.Moved -and $t.Marked)
    $spoil = Edit-Text $Die35 @("  if (-not `$work) { Save-L2ResetMark 'reset' `$copyRel 'out' }`r`n", '', "      Move-L2ResetDbOut `$copyPart `$false`r`n", "      Move-L2ResetDbOut `$copyPart `$false`r`n      if (-not `$work) { Save-L2ResetMark 'reset' `$copyRel 'out' }`r`n")
    $t = Test-MarkFirst 'late' $spoil
    Check 'spoil caught: the mark written after the first move' ($t.Moved -and (-not $t.Marked))

    "== Two copies, -Seal"
    # A folder after a new world with earlier copies: whole, half deleted, unfinished, and a stopped move without a mark.
    function New-TwoCopies {
      param([string]$Name, [string]$StepText)
      $dir = Join-Path $TempRoot $Name; Copy-Tree $midBase $dir
      Write-Text "$dir\setup\35_world_reset.ps1" $StepText
      $now = @(Get-Copies $dir)[0]
      foreach ($earlier in 'reset_20260101_000000', 'reset_20260102_000000.gone', 'reset_20260103_000000', 'reset_20260104_000000.part') { Copy-Tree "$dir\backup\$now" "$dir\backup\$earlier" }
      Set-L2WorldKey "$dir\backup\reset_20260103_000000\copy.txt" 'state' 'unfinished'
      Set-L2WorldKey "$dir\backup\reset_20260104_000000.part\copy.txt" 'state' 'moving'
      Set-Step02 $dir 'new'
      return $dir
    }
    # Set-L2WorldKey of this process comes from the real 23_world.ps1: no Step-Die in it.
    $twoBase = New-TwoCopies 'two_base' $Die35
    $p = Join-Path $TempRoot 'two'; Copy-Tree $twoBase $p
    $nowCopy = @(Get-Copies $p) | Select-Object -Last 1
    $r = Invoke-35 $p '-Seal'
    Check "the earlier copies (whole, unfinished, .gone) are deleted, the new one and a stopped .part of an unknown move stay ($(@(Get-Copies $p) -join ', '))" ((Test-Good $r) -and ((@(Get-Copies $p) -join ',') -eq "reset_20260104_000000.part,$nowCopy") -and ($r.Log -match 'WARNING: backup\\reset_20260104_000000\.part is left'))
    Test-Kills 'ks' $twoBase '-Seal' (Remove-IniRow (Get-Print $p)) '' 1 1 6
    # The world that was set aside was itself never filled to the end: the earlier whole copy is the only one that can come back.
    $halfCopy = { param($d) $dirNow = "$d\backup\$(@(Get-Copies $d) | Select-Object -Last 1)"; Write-Text "$dirNow\setup_state\db_schema_incomplete.txt" 'x'; Set-L2WorldKey "$dirNow\copy.txt" 'schema_mark' 'yes' }
    $p = New-TwoCopies 'two_half' $Text35
    & $halfCopy $p
    Copy-Tree "$p\backup\$(@(Get-Copies $p) | Select-Object -Last 1)" "$p\backup\reset_20260105_000000"
    $earlierSum = Get-Print "$p\backup\reset_20260101_000000"
    $r = Invoke-35 $p '-Seal'
    $nowCopy = @(Get-Copies $p) | Select-Object -Last 1
    Check "-Seal after a world that was never filled: the earlier copy that can come back stays byte for byte, those that cannot are deleted ($(@(Get-Copies $p) -join ', '))" ((Test-Good $r) -and ((@(Get-Copies $p) -join ',') -eq "reset_20260101_000000,reset_20260104_000000.part,$nowCopy") -and ($nowCopy -ne 'reset_20260105_000000') -and ((Get-Print "$p\backup\reset_20260101_000000") -eq $earlierSum) -and ($r.Log -match 'reset_20260101_000000 stays'))
    $r = Invoke-35 $p '-Return'
    Check "-Return then takes the earlier copy that can come back, not the newest ($($r.End))" ((Test-Good $r) -and ($r.Log -match 'the copy: backup\\reset_20260101_000000') -and ((Read-Text "$p\database\data\l2jmobiusinterlude\characters.ibd") -match '^old db'))
    $p = New-TwoCopies 'two_half_only' $Text35
    & $halfCopy $p
    foreach ($goneName in 'reset_20260101_000000', 'reset_20260104_000000.part') { [IO.Directory]::Delete("$p\backup\$goneName", $true) }
    $r2 = Invoke-35 $p '-Seal'
    $r = Invoke-35 $p '-Return'
    Check "-Return with only a copy that cannot come back: refused with the reason ($($r.End))" ((Test-Good $r2) -and (Test-Bad $r 'not filled to the end.*Nothing was changed'))
    $p = New-TwoCopies 'two_half_spoil' (Edit-Text $Text35 @("  `$keepHalf = `$mayDelete -and (Test-L2ResetHalf `$keepDir)`r`n", "  `$keepHalf = `$false`r`n"))
    & $halfCopy $p
    $r = Invoke-35 $p '-Seal'
    Check "spoil caught: -Seal gives the only world that can come back away for one that cannot ($(@(Get-Copies $p) -join ', '))" ((Test-Good $r) -and (@(Get-Copies $p) -notcontains 'reset_20260101_000000'))
    $p = New-TwoCopies 'two_early' $Text35
    [IO.Directory]::Delete("$p\database\data\l2jmobiusinterlude", $true)
    $r = Invoke-35 $p '-Seal'
    Check "-Seal before the new database is ready: refused, every copy stays ($($r.End))" ((Test-Bad $r 'Nothing was changed') -and (@(Get-Copies $p).Count -eq 5))
    $spoil = Edit-Text $Text35 @("  `$keepDir = ''`r`n  `$mayDelete = `$false`r`n", "  `$keepDir = ''`r`n  `$mayDelete = `$false`r`n  foreach (`$tooEarly in @(Get-L2ResetNames `$ResetBackup | Where-Object { `$work -and (`"backup\`$_`" -ne `$work.Copy) })) { Remove-L2ResetCopy (Join-Path `$ResetBackup `$tooEarly) }`r`n")
    $p = New-TwoCopies 'two_spoil' $spoil
    [IO.Directory]::Delete("$p\database\data\l2jmobiusinterlude", $true)
    $r = Invoke-35 $p '-Seal'
    Check "spoil caught: -Seal deletes the earlier copies before it looks at the new database ($(@(Get-Copies $p) -join ', '))" ((Test-Bad $r 'the database of the game') -and (@(Get-Copies $p).Count -lt 5))

    "== Small things"
    $p = Join-Path $TempRoot 'unknowncore'; Copy-Tree $sealBase $p
    Set-L2WorldKey "$p\backup\$(@(Get-Copies $p)[0])\copy.txt" 'core_sha' 'none'
    $r = Invoke-35 $p '-Return'
    Check "a copy that does not know its core: returned with a WARNING ($($r.End))" ((Test-Good $r) -and ($r.Log -match 'WARNING: the copy does not say which server core'))
    $p = Join-Path $TempRoot 'broken_now'; Copy-Tree $sealBase $p
    [IO.Directory]::Delete("$p\database\data\mysql", $true)
    $r = Invoke-35 $p '-Return'
    $states = @(Get-Copies $p | ForEach-Object { (Read-Keys "$p\backup\$_\copy.txt").state })
    $diff = Get-Difference $oldWorld (Remove-IniRow (Get-WorldPrint $p))
    Check "-Return over a database without mysql: the old world is back, the broken one is a copy state=unfinished ($($states -join ', '))$diff" ((Test-Good $r) -and (-not $diff) -and (($states -join ',') -eq 'unfinished'))
    $clashFn = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'UpdateWizardTest.ps1'), [ref]$null, [ref]$null).Find({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'Get-NameClashes') }, $true)
    Set-Item function:Get-NameClashes $clashFn.Body.GetScriptBlock()
    foreach ($group in @(@('35_world_reset.ps1', '32_local_db_lib.ps1', '23_world.ps1'), @('32_local_db.ps1', '32_local_db_lib.ps1'), @('01_setup.ps1', '01_core_pin.ps1'))) {
      $clashes = @(Get-NameClashes @($group | ForEach-Object { Join-Path $SetupSrc $_ }))
      Check "$($group -join ' + '): no variable with two spellings$(if ($clashes) { ': ' + ($clashes -join '; ') })" ($clashes.Count -eq 0)
    }
    $tree35 = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $SetupSrc '35_world_reset.ps1'), [ref]$null, [ref]$null)
    $noParam = @($tree35.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true) | Where-Object { $_.Parameters -or (-not $_.Body.ParamBlock) } | ForEach-Object { $_.Name })
    $code35 = @($Text35 -split "`r`n" | Where-Object { $_ -notmatch '^\s*#' }) -join "`n"
    Check "step 35: every function declares param(), no question, no copying of files$(if ($noParam) { ': ' + ($noParam -join ', ') })" (($noParam.Count -eq 0) -and ($code35 -notmatch 'Read-Host|Move-Item|Copy-Item|::Copy\('))
    # The files of the database are looked at when it does not run any more.
    $dataAfterStop = {
      param([string]$StepText)
      $stepTree = [System.Management.Automation.Language.Parser]::ParseInput($StepText, [ref]$null, [ref]$null)
      $bodyOf = { param([string]$FnName) $stepTree.Find({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $FnName) }, $true).Body.Extent.Text }
      $stopBody = & $bodyOf 'Stop-L2ResetDb'
      return (((& $bodyOf 'Assert-L2ResetGround') -notmatch 'Measure-L2ResetTree') -and ($stopBody.IndexOf('Measure-L2ResetTree') -gt $stopBody.IndexOf('Stop-L2LocalDb')))
    }
    Check 'step 35: the data folder is measured after the database has stopped' (& $dataAfterStop $Text35)
    Check 'spoil caught: the data folder measured in the checks' (-not (& $dataAfterStop (Edit-Text $Text35 @("  try { `$busyText = Get-L2LocalDbServerRefusal `$Root }`r`n", "  `$early = Measure-L2ResetTree @(`$DbPaths.DataDir)`r`n  try { `$busyText = Get-L2LocalDbServerRefusal `$Root }`r`n"))))
    foreach ($newName in '35_world_reset.ps1', '35_world_reset.bat', '35_world_reset_undo.bat') {
      $raw = [IO.File]::ReadAllBytes((Join-Path $SetupSrc $newName)); $rawText = [Text.Encoding]::ASCII.GetString($raw)
      Check "${newName}: ASCII only, CRLF line ends only" ((@($raw | Where-Object { $_ -gt 127 }).Count -eq 0) -and (($rawText -replace "`r`n", '') -notmatch "[`r`n]"))
    }
    $batCalls = { param([string]$BatName) return (@([regex]::Matches([IO.File]::ReadAllText((Join-Path $SetupSrc $BatName)), '-File "%~dp0(\S+?)\.ps1"([^\r\n]*)') | ForEach-Object { ($_.Groups[1].Value + $_.Groups[2].Value).Trim() }) -join ' > ') }
    $byHand = & $batCalls '35_world_reset.bat'; $byUndo = & $batCalls '35_world_reset_undo.bat'
    Check "the order of the .bat files: $byHand; $byUndo" (($byHand -eq '35_world_reset -Reset > 32_local_db -NewWorld > 02_database > 35_world_reset -Seal') -and ($byUndo -eq '35_world_reset -Return > 02_database > 35_world_reset -Seal'))
  }

  if ($Worker -eq 4) {
    "== The real step 32 -NewWorld on the fake MariaDB"
    $localTest = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'LocalDbStepTest.ps1'), [ref]$null, [ref]$null)
    $sourceNode = $localTest.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$fakeSource') }, $true)
    $fakeSource = $sourceNode.Right.Expression.Value
    $Fx = Join-Path $TempRoot 'fx'
    [void][IO.Directory]::CreateDirectory($Fx)
    $env:L2LDT_FX = $Fx
    $FakeExe = Join-Path $Fx 'fake.exe'
    Add-Type -TypeDefinition $fakeSource -OutputAssembly $FakeExe -OutputType ConsoleApplication
    Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
    $FakeNames = @('mariadbd.exe', 'mariadb-install-db.exe', 'mariadb.exe', 'mariadb-admin.exe')
    $zipFn = $localTest.Find({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'New-FakeArchive') }, $true)
    Set-Item function:New-FakeArchive $zipFn.Body.GetScriptBlock()
    $zipPath = New-FakeArchive (Join-Path $Fx 'good.zip')
    $zipArgs = "-ArchiveUrl $zipPath -ArchiveSha256 $(Get-Sha $zipPath) -ArchiveBytes $((New-Object IO.FileInfo($zipPath)).Length) -PortFirst 47430 -PortLast 47439"
    . (Join-Path $SetupSrc '32_local_db_lib.ps1')
    $L2LocalDbNote = { param($noteLine) }
    function Invoke-32 {
      param([string]$Proj, [string]$Extra = '')
      $run = Invoke-Script (Join-Path $Proj 'setup\32_local_db.ps1') @("$zipArgs $Extra")
      $run.Log = Read-Text (Join-Path $Proj 'setup\logs\32_local_db.log')
      $run.End = "$(@($run.Log.Split("`n") | Where-Object { $_ -like 'SETUP 32 *' }) | Select-Object -Last 1)"
      return $run
    }
    function Test-Good32 { param($Run) return (($Run.Code -eq 0) -and ($Run.End -like 'SETUP 32 FINISHED*')) }
    # What step 02 leaves in the data folder: the database of the game and the account l2bot.
    function Add-GameDb {
      param([string]$Proj, [string]$Word)
      Write-Text "$Proj\database\data\l2jmobiusinterlude\characters.ibd" "$Word characters"
      $wordSha = [BitConverter]::ToString($Hasher.ComputeHash($Utf8.GetBytes($SecretWord))).Replace('-', '').ToLowerInvariant()
      [IO.File]::AppendAllText("$Proj\database\data\fake_users.txt", "l2bot@localhost=$wordSha`n")
    }
    $p = New-World 'real'
    [IO.Directory]::Delete("$p\database", $true); [IO.File]::Delete("$p\setup\logs\02_database.log"); [IO.File]::Delete("$p\$ConfRel")
    $r = Invoke-32 $p
    Check "step 32 without the key, a fresh folder: FINISHED ($($r.End))" (Test-Good32 $r)
    $port = (Get-L2LocalDbState $p).Port
    Add-GameDb $p 'old'
    Write-Text "$p\$ConfRel" "URL = jdbc:mysql://127.0.0.1:$port/l2jmobiusinterlude`r`nLogin = l2bot`r`nPassword = $SecretWord`r`n"
    Set-Step02 $p 'old'
    $iniSha = Get-Sha "$p\database\my.ini"

    "== The version of the program that stands in tools\mariadb"
    # An older program stands there while database\local_db.json names the pinned one (what step 32 wrote before 28.12).
    $q = Join-Path $TempRoot 'real_ver'; Copy-Tree $p $q
    $verFile = "$q\tools\mariadb\bin\mariadbd.exe.ver"
    Write-Text $verFile '11.4.2'
    $r = Invoke-35 $q '-Reset'
    $k = Read-Keys "$q\backup\$(@(Get-Copies $q)[0])\copy.txt"
    Check "-Reset: copy.txt has both versions - $($k.mariadb) of local_db.json, $($k.mariadb_program) of the program ($($r.End))" ((Test-Good $r) -and ($k.mariadb -eq '12.3.4') -and ($k.mariadb_program -eq '11.4.2'))
    $r = Invoke-32 $q '-NewWorld'
    Check "-NewWorld: local_db.json names the program that stands there ($((Get-L2LocalDbState $q).Version))" ((Test-Good32 $r) -and ((Get-L2LocalDbState $q).Version -eq '11.4.2'))
    Add-GameDb $q 'new'; Set-Step02 $q 'new'
    $r = Invoke-35 $q '-Seal'
    Write-Text "$q\database\local_db.json" $ReadyJson
    [IO.File]::Delete($verFile)
    $was = Get-WorldPrint $q
    $q2 = Join-Path $TempRoot 'real_ver_spoil'; Copy-Tree $q $q2
    $r2 = Invoke-35 $q '-Return'
    Check "-Return with another program: refused although local_db.json says the same, nothing changed ($($r2.End))" ((Test-Good $r) -and (Test-Bad $r2 'made by MariaDB 11\.4\.2, .* is 12\.3\.4.*Nothing was changed') -and ((Get-WorldPrint $q) -eq $was))
    Write-Text "$q2\setup\35_world_reset.ps1" (Edit-Text $Text35 @('$programNow = Get-L2LocalDbVersion $DbPaths.Program', '$programNow = '''''))
    $r = Invoke-35 $q2 '-Return'
    Check "spoil caught: only local_db.json is compared ($($r.End))" (Test-Good $r)
    Write-Text $verFile '11.4.2'
    $r = Invoke-35 $q '-Return'
    Check "-Return with the program of that world: FINISHED ($($r.End))" ((Test-Good $r) -and ((Read-Text "$q\database\data\l2jmobiusinterlude\characters.ibd") -eq 'old characters'))
    [IO.Directory]::Move("$p\database\data", "$p\data_away")
    foreach ($why in @(@('no mark of step 35', ''), @('the mark says state=out', "format=1`r`nop=reset`r`ncopy=backup\reset_20260101_000000`r`nstate=out`r`n"), @('the mark says op=return', "format=1`r`nop=return`r`ncopy=backup\reset_20260101_000000`r`nstate=database`r`n"))) {
      if ($why[1]) { Write-Text "$p\$MarkRel" $why[1] }
      $r = Invoke-32 $p '-NewWorld'
      Check "-NewWorld, $($why[0]): refused, no new data folder ($($r.End))" (($r.Code -eq 1) -and ($r.End -match 'NewWorld is refused') -and (-not [IO.Directory]::Exists("$p\database\data")))
    }
    $r = Invoke-32 $p '-Undo -NewWorld'
    Check "-NewWorld with -Undo: refused ($($r.End))" (($r.Code -eq 1) -and ($r.End -match 'not for the undo') -and [IO.File]::Exists("$p\database\my.ini"))
    [IO.File]::Delete("$p\$MarkRel")
    $q = Join-Path $TempRoot 'real_spoil'; Copy-Tree $p $q
    Write-Text "$q\setup\32_local_db.ps1" (Edit-Text $Text32 @('$newWhy = Get-L2LocalDbNewWorldRefusal', '$newWhy = '''''))
    $r = Invoke-32 $q '-NewWorld'
    Check "spoil caught: -NewWorld does not look at the mark of step 35 ($($r.End))" ([IO.Directory]::Exists("$q\database\data\mysql"))
    [IO.Directory]::Move("$p\data_away", "$p\database\data")

    $null = Start-L2LocalDb $p 40
    # 32_local_db_run.ps1 -Start has just started the database: the server is on its way.
    $stampFile = "$p\setup\logs\32_local_db_keep.start"
    Write-Text $stampFile "$([DateTime]::UtcNow.Ticks)"
    $r = Invoke-35 $p '-Reset'
    Check "-Reset right after 32_local_db_run.ps1 -Start: refused, the database runs on, no copy ($($r.End))" ((Test-Bad $r 'about to start.*Nothing was changed') -and (@(Find-L2LocalDbProcess $p).Count -eq 1) -and (@(Get-Copies $p).Count -eq 0) -and (-not [IO.File]::Exists("$p\$MarkRel")))
    Write-Text "$p\setup\35_world_reset.ps1" (Edit-Text $Text35 @('if (Test-L2ResetFreshStart) { throw', 'if ($false) { throw', '  Log "  $stopText"', '  throw "the end of the spoil"'))
    Write-Text $stampFile "$([DateTime]::UtcNow.Ticks)"
    $r = Invoke-35 $p '-Reset'
    Check "spoil caught: the stamp of -Start not looked at - the database is stopped ($($r.End))" (@(Find-L2LocalDbProcess $p).Count -eq 0)
    Write-Text "$p\setup\35_world_reset.ps1" $Text35
    # An older stamp is no obstacle (the next check).
    Write-Text $stampFile "$([DateTime]::UtcNow.AddMinutes(-2).Ticks)"
    $null = Start-L2LocalDb $p 40
    $before = Get-WorldPrint $p
    $wasUp = @(Find-L2LocalDbProcess $p).Count
    $r = Invoke-35 $p '-Reset'
    $copy = "$p\backup\$(@(Get-Copies $p)[0])"
    Check "-Reset with the database running: it is stopped by itself, FINISHED, clean_stop=yes ($($r.End))" (($wasUp -eq 1) -and (Test-Good $r) -and (@(Find-L2LocalDbProcess $p).Count -eq 0) -and ((Read-Keys "$copy\copy.txt").clean_stop -eq 'yes') -and ((Read-Text "$copy\db_data\l2jmobiusinterlude\characters.ibd") -eq 'old characters'))
    $r = Invoke-32 $p
    Check "step 32 without the key now: refused, no new data folder ($($r.End))" (($r.Code -eq 1) -and (-not [IO.Directory]::Exists("$p\database\data")))
    Write-Text "$Fx\ctl_mariadb-install-db.txt" 'fail'
    $r = Invoke-32 $p '-NewWorld'
    [IO.File]::Delete("$Fx\ctl_mariadb-install-db.txt")
    Check "-NewWorld stopped in the middle: the mark creating ($($r.End))" (($r.Code -eq 1) -and ((Get-L2LocalDbState $p).State -eq 'creating'))
    $q = Join-Path $TempRoot 'real_back'; Copy-Tree $p $q
    $r = Invoke-35 $q '-Return'
    Check "-Return at the mark creating: the old database, the mark ready ($($r.End))" ((Test-Good $r) -and ((Get-L2LocalDbState $q).State -eq 'ready') -and ((Read-Text "$q\database\data\l2jmobiusinterlude\characters.ibd") -eq 'old characters'))
    $r = Invoke-32 $p '-NewWorld'
    Check "-NewWorld again: FINISHED, a new data folder without the old characters, the same port, my.ini byte for byte ($($r.End))" ((Test-Good32 $r) -and [IO.Directory]::Exists("$p\database\data\mysql") -and (-not [IO.Directory]::Exists("$p\database\data\l2jmobiusinterlude")) -and ((Get-Sha "$p\database\my.ini") -eq $iniSha) -and ((Get-L2LocalDbState $p).State -eq 'ready') -and ((Get-L2LocalDbState $p).Port -eq $port))
    $madeSha = Get-Sha "$p\database\data\fake_users.txt"
    $r = Invoke-32 $p '-NewWorld'
    Check "-NewWorld once more: FINISHED, the new data folder is not made again ($($r.End))" ((Test-Good32 $r) -and ((Get-Sha "$p\database\data\fake_users.txt") -eq $madeSha))
    Add-GameDb $p 'new'
    Set-Step02 $p 'new'
    $r = Invoke-35 $p '-Seal'
    Check "-Seal after the real step 32: FINISHED ($($r.End))" (Test-Good $r)
    $null = Start-L2LocalDb $p 40
    Write-Text "$Fx\ctl_mariadb-admin.txt" 'failshutdown'
    $r = Invoke-35 $p '-Return'
    [IO.File]::Delete("$Fx\ctl_mariadb-admin.txt")
    # The log of the database server is not a part of a world.
    $noErr = { param([string]$Print) return (@($Print.Split("`n") | Where-Object { $_ -notmatch '\.err\|' }) -join "`n") }
    $diff = Get-Difference (& $noErr $before) (& $noErr (Get-WorldPrint $p))
    Check "-Return with a database that has to be stopped hard: the old world, the copy says clean_stop=no$diff ($($r.End))" ((Test-Good $r) -and (-not $diff) -and ((Read-Keys "$p\backup\$(@(Get-Copies $p)[0])\copy.txt").clean_stop -eq 'no'))
    $secretWords = @((Read-Text "$Fx\captured.txt").Split("`n") | Where-Object { $_ } | Sort-Object -Unique) + $SecretWord
    $hits = @(@(foreach ($place in "$p\backup", "$p\setup\logs") { [IO.Directory]::GetFiles($place, '*', [IO.SearchOption]::AllDirectories) }) | Where-Object { $body = Read-Text $_; @($secretWords | Where-Object { $body.Contains($_) }).Count -gt 0 })
    Check "no password (root, l2bot) in the copy or in the logs ($($secretWords.Count) words)$(if ($hits) { ': ' + ($hits -join ', ') })" (($hits.Count -eq 0) -and ($secretWords.Count -ge 2))

    "== The server of the folder runs"
    $p = Join-Path $TempRoot 'server_up'; Copy-Tree $sealBase $p
    [void][IO.Directory]::CreateDirectory("$p\tools\jdk\bin"); [IO.File]::Copy($FakeExe, "$p\tools\jdk\bin\java.exe")
    $serverProc = Start-Process -FilePath "$p\tools\jdk\bin\java.exe" -ArgumentList '-Xmx1g -jar ..\libs\GameServer.jar' -WindowStyle Hidden -PassThru
    try {
      for ($i = 0; ($i -lt 50) -and (@((Get-L2LocalDbServerSet $p).Own).Count -eq 0); $i++) { Start-Sleep -Milliseconds 100 }
      foreach ($mode in '-Reset', '-Return') {
        $was = Get-Print $p
        $r = Invoke-35 $p $mode
        Check "${mode}: refused, nothing changed ($($r.End))" ((Test-Bad $r 'Nothing was changed') -and ($r.End -match 'server') -and ((Get-Print $p) -eq $was))
      }
    } finally { try { $serverProc.Kill(); [void]$serverProc.WaitForExit(10000) } catch { } }
  }
} catch {
  $script:Checks++; $script:Failed++
  "  FAIL  worker $Worker broke: $($_.Exception.Message) (line $($_.InvocationInfo.ScriptLineNumber))"
} finally {
  # Only the programs of this worker's own folder.
  foreach ($leftProc in @(Get-CimInstance Win32_Process -Filter "Name='mariadbd.exe' OR Name='java.exe'")) {
    if ("$($leftProc.ExecutablePath)".StartsWith($TempRoot + '\', [StringComparison]::OrdinalIgnoreCase)) { try { Stop-Process -Id $leftProc.ProcessId -Force -ErrorAction Stop } catch { } }
  }
}
"WORKER DONE $($script:Checks) checks, $($script:Failed) failed"
