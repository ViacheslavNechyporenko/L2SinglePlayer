# Harness of step 24 (setup\24_litany.ps1, ADR-0029): real runs of the step on temporary project copies, never on this project.
# Every case is a folder <TempRoot>\<case> with a copy of setup\24_litany.ps1 and setup\litany\** of this tree, a skeleton the layer
# checks need (src\aibots\AiDummy.java - tools\litany\module_map.py --check is green only with at least one module file) and, when
# the case says so, git init. The step runs as the .bat starts it (powershell -NoProfile -ExecutionPolicy Bypass -File ...); checked:
# the exit code, the last end line of setup\logs\24_litany.log, the files on disk, .claude\litany-install.json, .git\info\exclude and
# the hook of session start (python .claude\hooks\session_start.py of the case with CLAUDE_PROJECT_DIR = the case).
# A "new build" is made here: a payload file of the copy edited, its sha256 and "built" in MANIFEST.json rewritten (the hash of
# session_start.py: SHA-256 of the bytes with CRLF turned into LF).
#  1 fresh install          2 the same run again        3 an edit + the same build (keep)   4 an edit + a new build (merged)
#  5 crossing edits (conflict, nothing installed)       6 the same with -Force               7 -Propose (modified, new, deleted state + rules)
#  8 a file from before (-Force, -Undo returns it)      9 the layer owner's source tree      10 a spoiled payload
#  11 no Python, the Store alias                        12 no .git; no git + edit + new build   13 -Undo; -Undo again
#  14 files dropped from the build                      static: ASCII, CRLF of the .bat files, the arguments, name casing
#  15 a linked worktree (git worktree add): no exclude; its main tree as the source tree   16 -Undo and exclude_added false
#  17-19 backups[]: leave drops the record, the earliest stays, -Undo never writes over the author   20 a locked target / exclude
#  21 a break in the middle of the writes, -Undo after it   22 an installed file deleted by the author   23 a bad -TempRoot
#  The review of 10.12 ("review N"): 1 - the text scan of -Propose finds nothing in setup\litany\** and the installed layer (6);
#  7 - secrets in the text, a new .ps1, diff.external + textconv (5, 6, 8); 8 - the settings.local.json advice (9);
#  10 - payload files that are no installable text (8, 1)   24 a damaged litany-install.json in every mode (3)
#  25 links on the way of a removed file, the folders an undo leaves, links in .claude\litany-base (3, 4)
#  26 -Propose: templates are no secrets, a modified file with a token (5, 6, 8)   27 a closed stdin of child processes (7)
#  30 Codex: .codex\ installed and updated from a build without it, the commands of hooks.json run as Codex runs them, an own hooks.json
#  and config.toml, -Propose with its own placeholder, -Undo with the records of the start hook, a path with a space, brackets and "&"
#  28 layer files tracked by git: a WARNING (10)   29 a link on the way of what an install writes: .claude\litany-base, .claude
#  (the review of the invariants, finding 4)   11 (step 27 a-g): a stand-in setup\27_python.ps1 in the case (the real step 27
#  downloads Python from python.org - never run here): it fails; it puts a python; it puts none; the Store alias; -Undo and -Propose
#  do not run it; nor a spoiled payload or the source tree; no environment variable or registry write in the step. A fix is proven by a "mutant": a step copy with that fix taken back
#  (Set-Mutant) - the check that passes on the step must fail on it ("proof").
#  Case 1 takes the payload with CRLF (as git hands it out), the others as it is in this tree.
# -Generator <clone_build.py of the layer owner>: case 7 also runs "python <Generator> proposals --out <case>"; without it those
# checks are SKIPPED (not OK); so are the two checks of the root as a user profile path when -TempRoot is not under X:\Users\.
# Result: ALL OK, N (exit 0); FAILED k of N (exit 1); SKIPPED s (exit 2) when nothing failed. Needs python and git.
# A case root with a model or vendor word (a team_check.py of the payload without without_root() rejects it) turns the check "exit 0, FINISHED"
# of an install into SKIPPED when team_check.py is the only failure - the step itself still runs and every other check counts.
# -TempRoot must be absent or empty and outside any project tree (no CLAUDE.md in it or above); when nothing failed only what
# this run made is removed, otherwise everything is kept for a look.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\LitanyStepTest.ps1 -TempRoot <folder> [-Generator <path>]
param([Parameter(Mandatory)][string]$TempRoot, [string]$Generator)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$StepFile = Join-Path $Root 'setup\24_litany.ps1'
$PayloadSrc = Join-Path $Root 'setup\litany'
$Placeholder = '{{PROJECT_ROOT}}'
$Utf8 = New-Object System.Text.UTF8Encoding($false)
$Latin = [Text.Encoding]::GetEncoding(28591)
$script:Checks = 0
$script:Failed = 0
$script:Skipped = 0
$script:Built = 0
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
# The temporary folder: not inside a project (no CLAUDE.md in it or above it, not under this tree), absent or empty - checked
# before any action; at the end only what this run made is removed.
$refusal = $null
$probe = $TempRoot
while ($probe -and (-not $refusal)) {
  if ([IO.File]::Exists((Join-Path $probe 'CLAUDE.md'))) { $refusal = "it is inside a project tree ($probe has CLAUDE.md)" }
  $probe = Split-Path -Parent $probe
}
if ((-not $refusal) -and (($TempRoot -ieq $Root) -or $TempRoot.StartsWith($Root + '\', [StringComparison]::OrdinalIgnoreCase))) { $refusal = "it is inside this project ($Root)" }
if ((-not $refusal) -and [IO.File]::Exists($TempRoot)) { $refusal = 'it is a file' }
if ((-not $refusal) -and [IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0)) { $refusal = 'it is not empty' }
if ($refusal) { "REFUSED: -TempRoot $TempRoot - $refusal; give a new or empty folder outside the project. Nothing was done."; exit 1 }
# The highest folder of the path this run creates (removed at the end when it is empty again); $null when -TempRoot exists.
$CreatedTop = $null
$probe = $TempRoot
while ($probe -and (-not [IO.Directory]::Exists($probe))) { $CreatedTop = $probe; $probe = Split-Path -Parent $probe }
# The words team_check.py rejects in a profile (MODEL_WORDS without ALLOWED_MENTIONS) - a case root with one of them is in every profile.
$RootWord = $null
$wordHit = [regex]::Match(([regex]::Replace($TempRoot, '(?i)CLAUDE\.md|\.claude\b', '')), '(?i)\b(fable|opus|sonnet|haiku|claude|anthropic|gpt|gemini)\b')
if ($wordHit.Success) { $RootWord = $wordHit.Groups[1].Value.ToLowerInvariant() }

function Check {
  param([string]$Title, [bool]$Ok)
  $script:Checks++
  if ($Ok) { "  ok    $Title" } else { $script:Failed++; "  FAIL  $Title" }
}
function Skip {
  param([string]$Title, [string]$SkipReason)
  $script:Skipped++
  "  SKIP  $Title - $SkipReason"
}
function Get-LfBytes { param([byte[]]$Bytes) return ,$Latin.GetBytes($Latin.GetString($Bytes).Replace("`r`n", "`n")) }
function Get-RawHash {
  param([byte[]]$Bytes)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { $digest = $hasher.ComputeHash($Bytes) } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}
function Get-LfHash {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return $null }
  return (Get-RawHash (Get-LfBytes ([IO.File]::ReadAllBytes($FilePath))))
}
function Get-TextLf {
  param([string]$FilePath)
  $text = $Utf8.GetString([IO.File]::ReadAllBytes($FilePath))
  if (($text.Length -gt 0) -and ($text[0] -eq [char]0xFEFF)) { $text = $text.Substring(1) }
  return $text.Replace("`r`n", "`n")
}
function Set-TextCrlf {
  param([string]$FilePath, [string]$CrlfText)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($FilePath))
  [IO.File]::WriteAllBytes($FilePath, $Utf8.GetBytes($CrlfText.Replace("`r`n", "`n").Replace("`n", "`r`n")))
}
function Get-Disk { param([string]$CaseDir, [string]$RelPath) return (Join-Path $CaseDir $RelPath.Replace('/', '\')) }
function Test-SameBytes {
  param([string]$Left, [string]$Right)
  if (-not ([IO.File]::Exists($Left) -and [IO.File]::Exists($Right))) { return $false }
  return ((Get-RawHash ([IO.File]::ReadAllBytes($Left))) -eq (Get-RawHash ([IO.File]::ReadAllBytes($Right))))
}
function Read-Json { param([string]$FilePath) return (ConvertFrom-Json ($Utf8.GetString([IO.File]::ReadAllBytes($FilePath)).TrimStart([char]0xFEFF))) }
function Read-Manifest { param([string]$CaseDir) return (Read-Json (Join-Path $CaseDir 'setup\litany\MANIFEST.json')) }
function Read-Install {
  param([string]$CaseDir)
  $stateFile = Join-Path $CaseDir '.claude\litany-install.json'
  if (-not [IO.File]::Exists($stateFile)) { return $null }
  return (Read-Json $stateFile)
}
function Get-Entry { param($StateData, [string]$TargetRel) return (@($StateData.files | Where-Object { $_.target -eq $TargetRel }) | Select-Object -First 1) }
# payload_digest of session_start.py: "<path> <sha256>\n" for every file of the manifest, sorted by path (ordinal), UTF-8, SHA-256.
function Get-Digest {
  param($ManifestData)
  $items = [object[]]@($ManifestData.files)
  $keys = [string[]]@($items | ForEach-Object { [string]$_.path })
  [Array]::Sort($keys, $items, [StringComparer]::Ordinal)
  return (Get-RawHash $Utf8.GetBytes((-join @($items | ForEach-Object { "$($_.path) $($_.sha256)`n" }))))
}
# The installed text of a payload file as the step must write it (LF here): the placeholder replaced by the case root.
function Get-Expected {
  param([string]$CaseDir, $PayloadItem)
  $text = Get-TextLf (Get-Disk (Join-Path $CaseDir 'setup\litany') $PayloadItem.path)
  if ($PayloadItem.placeholder) { $text = $text.Replace($Placeholder, $CaseDir).Replace('{{PROJECT_ROOT_SLASH}}', $CaseDir.Replace('\', '/')) }
  return $text
}
# Every file of a case: relative path -> SHA-256 of the raw bytes; paths starting with one of $SkipDirs left out.
function Get-Snapshot {
  param([string]$CaseDir, [string[]]$SkipDirs)
  $snap = @{}
  foreach ($file in @(Get-ChildItem -LiteralPath $CaseDir -Recurse -File -Force)) {
    $rel = $file.FullName.Substring($CaseDir.Length + 1).Replace('\', '/')
    if (@($SkipDirs | Where-Object { $rel.StartsWith($_, [StringComparison]::OrdinalIgnoreCase) }).Count -gt 0) { continue }
    $snap[$rel] = Get-RawHash ([IO.File]::ReadAllBytes($file.FullName))
  }
  return $snap
}
function Compare-Snapshot {
  param($Earlier, $Later)
  $diff = @()
  foreach ($key in $Earlier.Keys) { if (-not $Later.ContainsKey($key)) { $diff += "gone $key" } elseif ($Later[$key] -ne $Earlier[$key]) { $diff += "changed $key" } }
  foreach ($key in $Later.Keys) { if (-not $Earlier.ContainsKey($key)) { $diff += "new $key" } }
  return ,@($diff | Sort-Object)
}
# The files of a case project: the step, the payload (optionally turned into CRLF, as git hands it out), the skeleton.
function Add-CaseFiles {
  param([string]$CaseDir, [bool]$Crlf)
  [void][IO.Directory]::CreateDirectory((Join-Path $CaseDir 'setup'))
  Copy-Item -LiteralPath $StepFile -Destination (Join-Path $CaseDir 'setup\24_litany.ps1')
  Copy-Item -LiteralPath $PayloadSrc -Destination (Join-Path $CaseDir 'setup\litany') -Recurse
  $stale = Join-Path $CaseDir 'setup\litany\proposals'
  if ([IO.Directory]::Exists($stale)) { [IO.Directory]::Delete($stale, $true) }
  if ($Crlf) {
    foreach ($payloadFile in @(Get-ChildItem -LiteralPath (Join-Path $CaseDir 'setup\litany') -Recurse -File)) {
      $raw = [IO.File]::ReadAllBytes($payloadFile.FullName)
      [IO.File]::WriteAllBytes($payloadFile.FullName, $Latin.GetBytes($Latin.GetString($raw).Replace("`r`n", "`n").Replace("`n", "`r`n")))
    }
  }
  Set-TextCrlf (Join-Path $CaseDir 'src\aibots\AiDummy.java') "/**`n * A module file of the skeleton (module_map.py --check needs one).`n */`npublic class AiDummy`n{`n}`n"
}
function Invoke-Git {
  param([string[]]$GitArgs)
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $null = & git @GitArgs 2>&1
  $gitCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  return $gitCode
}
function New-Case {
  param([string]$Name, [bool]$WithGit, [bool]$Crlf)
  $newCaseDir = Join-Path $TempRoot $Name
  if ([IO.Directory]::Exists($newCaseDir)) { [IO.Directory]::Delete($newCaseDir, $true) }
  Add-CaseFiles $newCaseDir $Crlf
  if ($WithGit) { [void](Invoke-Git @('-C', $newCaseDir, 'init', '-q')) }
  return $newCaseDir
}
# A file held open by a reader that denies writers (an editor that locks it); Dispose() releases it.
function Lock-File { param([string]$FilePath) return [IO.File]::Open($FilePath, 'Open', 'Read', 'Read') }
# Runs the step copy of a case; the exit code, the last end line of its log and the log text.
function Invoke-Step {
  param([string]$CaseDir, [string[]]$StepArgs)
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $stepOut = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $CaseDir 'setup\24_litany.ps1') @StepArgs 2>&1 | Out-String
  $stepCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  $stepLog = Join-Path $CaseDir 'setup\logs\24_litany.log'
  $logText = if ([IO.File]::Exists($stepLog)) { (Get-TextLf $stepLog) } else { '' }
  $endLine = @($logText.Split("`n") | Where-Object { $_ -match '^SETUP 24 ' }) | Select-Object -Last 1
  return @{ Code = $stepCode; End = "$endLine"; Log = $logText; Out = $stepOut }
}
# The output of the hook of session start of a case (the hook installed by the step).
function Invoke-Hook {
  param([string]$CaseDir)
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $env:CLAUDE_PROJECT_DIR = $CaseDir
  $hookOut = & python (Join-Path $CaseDir '.claude\hooks\session_start.py') 2>&1 | Out-String
  Remove-Item Env:\CLAUDE_PROJECT_DIR
  $ErrorActionPreference = $keepPref
  return $hookOut.Replace("`r`n", "`n")
}
function Get-CloneLines { param([string]$HookText) return ,@($HookText.Split("`n") | Where-Object { $_ -match '^\[litany\] clone:' }) }
# A new build in the payload copy of a case: new texts (payload path -> LF text), dropped payload paths, a new "built".
function Update-Build {
  param([string]$CaseDir, [hashtable]$Texts, [string[]]$Drop)
  $payloadDir = Join-Path $CaseDir 'setup\litany'
  $manifest = Read-Manifest $CaseDir
  foreach ($key in $Texts.Keys) {
    $payloadFile = Get-Disk $payloadDir $key
    [IO.File]::WriteAllBytes($payloadFile, $Utf8.GetBytes($Texts[$key]))
    $item = @($manifest.files | Where-Object { $_.path -eq $key })[0]
    $item.sha256 = Get-LfHash $payloadFile
  }
  foreach ($key in @($Drop | Where-Object { $_ })) { [IO.File]::Delete((Get-Disk $payloadDir $key)) }
  if ($Drop) { $manifest.files = @($manifest.files | Where-Object { $Drop -notcontains $_.path }) }
  $script:Built++
  $manifest.built = '2099-01-01T00:00:{0:D2}Z' -f $script:Built
  [IO.File]::WriteAllBytes((Join-Path $payloadDir 'MANIFEST.json'), $Utf8.GetBytes((ConvertTo-Json -InputObject $manifest -Depth 8)))
}
# "exit 0, SETUP 24 FINISHED" of an install; SKIPPED only when team_check.py alone failed on a case root with a model word.
function Test-Installed {
  param($Result, [string]$What)
  $titleLine = "${What}: exit 0, SETUP 24 FINISHED (code $($Result.Code), end '$($Result.End)')"
  if (($Result.Code -eq 0) -and ($Result.End -like 'SETUP 24 FINISHED*')) { Check $titleLine $true; return }
  if ($RootWord -and ($Result.Code -eq 1) -and ($Result.End -eq 'SETUP 24 FAILED: installed, but tools\litany\team_check.py failed - run setup\24_litany_undo.bat')) {
    $teamPart = [regex]::Match($Result.Log, '(?s)Check: python tools\\litany\\team_check\.py\n(.*?)\n\nCheck: ').Groups[1].Value
    $problems = @($teamPart.Split("`n") | Where-Object { $_ -match '^\s+\|\s+- ' })
    $others = @($problems | Where-Object { $_ -notmatch ('a model or vendor is named in the text: ' + [regex]::Escape($RootWord) + '$') })
    if (($problems.Count -gt 0) -and ($others.Count -eq 0)) { Skip $titleLine "only team_check.py failed: the case root has '$RootWord' and the profiles carry the root (a blocker of the payload, not of the step)"; return }
  }
  Check $titleLine $false
}
function Test-NothingWritten {
  param([string]$CaseDir, $Earlier, [string]$What, [string[]]$SkipDirs)
  $diff = Compare-Snapshot $Earlier (Get-Snapshot $CaseDir $SkipDirs)
  Check "${What}: the tree did not change$(if ($diff.Count) { ' - ' + ($diff[0..([Math]::Min(4, $diff.Count - 1))] -join ', ') })" ($diff.Count -eq 0)
}
# A step copy of a case with fixes taken back: $Pairs - old text, new text, ...; every old text must be in the step exactly once
# (else the harness is out of date - a FAIL). A check that passes on the step must fail on such a copy: the proof it catches the break.
function Set-Mutant {
  param([string]$CaseDir, [string]$Title, [string[]]$Pairs)
  $mutantText = [IO.File]::ReadAllText($StepFile)
  $notFound = @()
  for ($i = 0; $i -lt $Pairs.Count; $i += 2) {
    if ($mutantText.Split([string[]]@($Pairs[$i]), 'None').Count -ne 2) { $notFound += $Pairs[$i] } else { $mutantText = $mutantText.Replace($Pairs[$i], $Pairs[$i + 1]) }
  }
  [IO.File]::WriteAllBytes((Join-Path $CaseDir 'setup\24_litany.ps1'), $Utf8.GetBytes($mutantText))
  Check "mutant '$Title': the fix is taken back in the step copy$(if ($notFound) { '; not found: ' + ($notFound -join ' | ') })" ($notFound.Count -eq 0)
}
function Restore-Step { param([string]$CaseDir) Copy-Item -LiteralPath $StepFile -Destination (Join-Path $CaseDir 'setup\24_litany.ps1') -Force }
# A junction made by the harness (removed as a link before the cleanup at the end).
$script:Links = New-Object 'System.Collections.Generic.List[string]'
function New-Link {
  param([string]$LinkPath, [string]$TargetDir)
  [void][IO.Directory]::CreateDirectory($TargetDir)
  [void][IO.Directory]::CreateDirectory((Split-Path $LinkPath))
  $null = New-Item -ItemType Junction -Path $LinkPath -Value $TargetDir
  $script:Links.Add($LinkPath)
}
function Test-Link { param([string]$LinkPath) return ([IO.Directory]::Exists($LinkPath) -and (([IO.File]::GetAttributes($LinkPath) -band [IO.FileAttributes]::ReparsePoint) -ne 0)) }
function Remove-Link { param([string]$LinkPath) if (Test-Link $LinkPath) { [IO.Directory]::Delete($LinkPath) } }
# The install file of a case rewritten from a saved JSON text by a change ($Change gets the parsed state).
function Set-State {
  param([string]$CaseDir, [string]$JsonText, [scriptblock]$Change)
  $parsedState = ConvertFrom-Json $JsonText
  & $Change $parsedState
  [IO.File]::WriteAllBytes((Join-Path $CaseDir '.claude\litany-install.json'), $Utf8.GetBytes((ConvertTo-Json -InputObject $parsedState -Depth 8)))
}
function New-StateEntry {
  param([string]$TargetRel, $PayloadPath, [string]$Kind, $InstalledSha, $BaseRel)
  return [pscustomobject][ordered]@{ target = $TargetRel; path = $PayloadPath; kind = $Kind; payload_sha256 = $InstalledSha; installed_sha256 = $InstalledSha; proposed_sha256 = $null; base = $BaseRel }
}
# The step run with a stdin pipe that stays open for $Seconds (a console nobody types into): Hung when it did not end by then;
# then the pipe is closed (a child waiting for input gets EOF) and the run is waited for.
function Invoke-StepOpenStdin {
  param([string]$CaseDir, [string[]]$StepArgs, [int]$Seconds)
  $startInfo = New-Object System.Diagnostics.ProcessStartInfo
  $startInfo.FileName = 'powershell.exe'
  $startInfo.Arguments = ((@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $CaseDir 'setup\24_litany.ps1')) + $StepArgs) | ForEach-Object { '"' + $_ + '"' }) -join ' '
  $startInfo.UseShellExecute = $false
  $startInfo.RedirectStandardInput = $true
  $startInfo.RedirectStandardOutput = $true
  $startInfo.RedirectStandardError = $true
  $startInfo.CreateNoWindow = $true
  $stepProc = [Diagnostics.Process]::Start($startInfo)
  $null = $stepProc.StandardOutput.ReadToEndAsync()
  $null = $stepProc.StandardError.ReadToEndAsync()
  $hung = -not $stepProc.WaitForExit($Seconds * 1000)
  $stepProc.StandardInput.Close()
  if (-not $stepProc.WaitForExit(60000)) { $stepProc.Kill() }
  $stepProc.WaitForExit()
  $stepLog = Join-Path $CaseDir 'setup\logs\24_litany.log'
  $logText = if ([IO.File]::Exists($stepLog)) { (Get-TextLf $stepLog) } else { '' }
  $endLine = @($logText.Split("`n") | Where-Object { $_ -match '^SETUP 24 ' }) | Select-Object -Last 1
  return @{ Hung = $hung; Code = $stepProc.ExitCode; End = "$endLine" }
}

if (-not [IO.File]::Exists($StepFile)) { throw "No $StepFile" }
[void][IO.Directory]::CreateDirectory($TempRoot)
"LitanyStepTest: step $StepFile, payload $PayloadSrc, temporary folder $TempRoot"
if ($RootWord) { "NOTE: the temporary folder has the word '$RootWord' - tools\litany\team_check.py without without_root() rejects it in the profiles (see the header)" }

"== Static: the step and its .bat files"
$stepBytes = [IO.File]::ReadAllBytes($StepFile)
Check '24_litany.ps1: ASCII only' (-not ($stepBytes | Where-Object { $_ -gt 127 } | Select-Object -First 1))
$parseErrors = $null
[void][System.Management.Automation.Language.Parser]::ParseFile($StepFile, [ref]$null, [ref]$parseErrors)
Check "24_litany.ps1 parses ($($parseErrors.Count) errors)" ($parseErrors.Count -eq 0)
foreach ($scriptFile in @($StepFile, $PSCommandPath)) {
  $groups = @{}
  foreach ($hit in [regex]::Matches([IO.File]::ReadAllText($scriptFile), '\$(?:script:|env:)?([A-Za-z_][A-Za-z0-9_]*)')) {
    $low = $hit.Groups[1].Value.ToLowerInvariant()
    if (-not $groups.ContainsKey($low)) { $groups[$low] = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::Ordinal) }
    [void]$groups[$low].Add($hit.Groups[1].Value)
  }
  # get_Keys(): $groups.Keys would be the entry of the name "keys" (a script with $keys) - the check would see nothing.
  $twice = @($groups.get_Keys() | Where-Object { $groups[$_].Count -gt 1 } | ForEach-Object { ($groups[$_] | Sort-Object) -join '/' })
  Check "$(Split-Path -Leaf $scriptFile): no variable name in two spellings ($($groups.get_Count()) names)$(if ($twice) { ': ' + ($twice -join ', ') })" (($groups.get_Count() -gt 0) -and ($twice.Count -eq 0))
}
foreach ($batName in '24_litany.bat', '24_litany_undo.bat') {
  $batFile = Join-Path $Root "setup\$batName"
  $batOk = [IO.File]::Exists($batFile)
  if ($batOk) {
    $batBytes = [IO.File]::ReadAllBytes($batFile)
    $batText = $Latin.GetString($batBytes)
    $batOk = (-not ($batBytes | Where-Object { $_ -gt 127 } | Select-Object -First 1)) -and (($batText -replace "`r`n", '') -notmatch "[`r`n]")
  }
  Check "${batName}: there, ASCII only, CRLF line ends only" $batOk
}
Check '24_litany.bat passes its arguments (%*); 24_litany_undo.bat passes -Undo' (([IO.File]::ReadAllText((Join-Path $Root 'setup\24_litany.bat')) -match '24_litany\.ps1" %\*') -and ([IO.File]::ReadAllText((Join-Path $Root 'setup\24_litany_undo.bat')) -match '24_litany\.ps1" -Undo'))

$litanyMd = 'claude/rules/litany.md'
$litanyTarget = '.claude/rules/litany.md'

"== 1. Fresh install (git repository)"
$caseA = New-Case 'case01_main' $true $true
$excludeFile = Join-Path $caseA '.git\info\exclude'
$excludeBefore = if ([IO.File]::Exists($excludeFile)) { [IO.File]::ReadAllBytes($excludeFile) } else { [byte[]]@() }
$run = Invoke-Step $caseA @()
Test-Installed $run '1'
Check '1 (review 10): git tracks nothing in the layer folders - no WARNING: git tracks line' ($run.Log -notmatch 'WARNING: git tracks')
$manifest = Read-Manifest $caseA
$state = Read-Install $caseA
$installable = @($manifest.files | Where-Object { $null -ne $_.target })
$wrong = @($installable | Where-Object { (-not [IO.File]::Exists((Get-Disk $caseA $_.target))) -or ((Get-TextLf (Get-Disk $caseA $_.target)) -cne (Get-Expected $caseA $_)) } | ForEach-Object { $_.target })
Check "1: every target of the manifest ($($installable.Count)) is there with the payload text, the root instead of the placeholder$(if ($wrong) { '; wrong: ' + ($wrong -join ', ') })" (($installable.Count -gt 0) -and ($wrong.Count -eq 0))
$withRoot = @($installable | Where-Object { $_.placeholder })
$leftToken = @($installable | Where-Object { (Get-TextLf (Get-Disk $caseA $_.target)).Contains($Placeholder) })
Check "1: placeholder files ($($withRoot.Count)) carry the case root, no file keeps $Placeholder" (($withRoot.Count -gt 0) -and ($leftToken.Count -eq 0) -and (Get-TextLf (Get-Disk $caseA $litanyTarget)).Contains($caseA))
$litanyBytes = [IO.File]::ReadAllBytes((Get-Disk $caseA $litanyTarget))
$litanyLatin = $Latin.GetString($litanyBytes)
Check '1: written with CRLF only and without BOM' ((($litanyLatin -replace "`r`n", '') -notmatch "`n") -and ($litanyLatin.Contains("`r`n")) -and (-not (($litanyBytes[0] -eq 0xEF) -and ($litanyBytes[1] -eq 0xBB))))
Check '1: README.md of the payload (kind doc, no target) is not installed' ($state -and (@($state.files | Where-Object { $_.path -eq 'README.md' }).Count -eq 0))
if ($state) {
  $rulesEntries = @($state.files | Where-Object { $_.kind -ne 'generated' })
  $badEntry = @($rulesEntries | Where-Object {
      $one = $_
      $source = @($manifest.files | Where-Object { $_.path -eq $one.path })[0]
      (-not $source) -or ($one.target -ne $source.target) -or ($one.kind -ne $source.kind) -or ($one.payload_sha256 -ne $source.sha256) -or
      ($one.installed_sha256 -ne (Get-LfHash (Get-Disk $caseA $one.target))) -or ($null -ne $one.proposed_sha256) -or
      ($one.base -ne ".claude/litany-base/$($one.path).base") -or (-not (Test-SameBytes (Get-Disk $caseA $one.base) (Get-Disk $caseA $one.target)))
    } | ForEach-Object { $_.target })
  Check "1: litany-install.json - an entry for every installed file ($($rulesEntries.Count)) with payload / installed sha256, proposed null, base = the installed bytes$(if ($badEntry) { '; wrong: ' + ($badEntry -join ', ') })" (($rulesEntries.Count -eq $installable.Count) -and ($badEntry.Count -eq 0))
  $mapEntry = Get-Entry $state 'docs/litany/module-map.md'
  Check '1: litany-install.json - docs/litany/module-map.md kind generated, path / base null, installed_sha256 of the file' ($mapEntry -and ($mapEntry.kind -eq 'generated') -and ($null -eq $mapEntry.path) -and ($null -eq $mapEntry.base) -and ($mapEntry.installed_sha256 -eq (Get-LfHash (Get-Disk $caseA 'docs/litany/module-map.md'))))
  Check '1: litany-install.json - format 1, root, built / commit / digest of the payload, exclude_added true, backups empty' (($state.format -eq 1) -and ($state.root -eq $caseA) -and ($state.payload_built -eq $manifest.built) -and ($state.payload_commit -eq $manifest.source_commit) -and ($state.payload_digest -eq (Get-Digest $manifest)) -and ($state.exclude_added -eq $true) -and (@($state.backups | Where-Object { $_ }).Count -eq 0) -and ($state.installed -match '^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$'))
} else { Check '1: .claude\litany-install.json is written' $false }
$excludeText = if ([IO.File]::Exists($excludeFile)) { Get-TextLf $excludeFile } else { '' }
$blockText = "# >>> litany layer (setup 24) >>>`n/.claude/`n/.codex/`n/docs/litany/`n/tools/litany/`n# <<< litany layer (setup 24) <<<`n"
Check '1: .git\info\exclude has the block once, after what git wrote' (($excludeText.Split([string[]]@('# >>> litany layer'), 'None').Count -eq 2) -and $excludeText.EndsWith($blockText) -and $excludeText.StartsWith($Utf8.GetString($excludeBefore).Replace("`r`n", "`n")))
Check '1: the log has the guard self-test (failed 0) and the module map check (up to date)' (($run.Log -match 'guard self-test: \d+ cases checked .*failed 0') -and ($run.Log -match 'module map: \d+ module files checked - up to date'))
$hook = Invoke-Hook $caseA
Check "1: the hook prints [litany] and no clone line after a fresh install$(if ((Get-CloneLines $hook).Count) { ': ' + ((Get-CloneLines $hook) -join ' | ') })" (($hook -match '\[litany\] L2SinglePlayer') -and ((Get-CloneLines $hook).Count -eq 0))
# The build itself with a neutral root: team_check.py of the payload on its profiles and team map rendered with X:\Project.
$neutral = Join-Path $TempRoot 'neutral_team'
foreach ($one in @($manifest.files | Where-Object { ($_.target -like '.claude/agents/*') -or ($_.target -eq 'docs/litany/TEAM.md') })) {
  $text = Get-TextLf (Get-Disk (Join-Path $caseA 'setup\litany') $one.path)
  if ($one.placeholder) { $text = $text.Replace($Placeholder, 'X:\Project') }
  Set-TextCrlf (Get-Disk $neutral $one.target) $text
}
$keepPref = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$teamOut = & python (Join-Path $caseA 'setup\litany\tools\team_check.py') --root $neutral 2>&1 | Out-String
$teamCode = $LASTEXITCODE
$ErrorActionPreference = $keepPref
Check "1: team_check.py of the payload is green on its profiles with the root X:\Project (exit $teamCode`: $($teamOut.Trim().Split("`n")[-1].Trim()))" ($teamCode -eq 0)
# Review 6: Find-LitSecret of the step (taken by parsing) on every file of the build and on the installed layer with the root put back.
$secretAst = [System.Management.Automation.Language.Parser]::ParseFile($StepFile, [ref]$null, [ref]$null)
$secretFn = $secretAst.Find({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'Find-LitSecret') }, $true)
Check '1 (review 6): the step has Find-LitSecret' ($null -ne $secretFn)
if ($secretFn) { . ([scriptblock]::Create($secretFn.Extent.Text)) }
# The assignment rule on made-up texts (the forms are glued at run time): a value on the line of its name is a secret, the next line is not.
$assignValue = 'Sword' + 'fish42xyz'
$assignForms = [ordered]@{
  'password = x' = "pass" + "word = $assignValue`n"
  'token: x' = "to" + "ken: $assignValue`n"
  'password=x' = "pass" + "word=$assignValue`n"
  'tabs around =' = "sec" + "ret`t=`t$assignValue`n"
  'quoted JSON' = "`"pass" + "word`" : `"$assignValue`",`n"
  'the last line, no line end' = "# a`napi" + "_key: '$assignValue'"
}
$assignClean = [ordered]@{
  'code: in token: and the next line' = "if `"{`" in to" + "ken:`n    variants = brace_variants(x)`n"
  'code, CRLF' = "for to" + "ken:`r`n    variants = brace_variants(x)`r`n"
  'a heading and the text under it' = "Pass" + "word:`n`nDescription-of-the-step`n"
}
# The titles of the forms the rule judges wrong.
function Get-AssignWrong {
  $missedForms = @($assignForms.Keys | Where-Object { (Find-LitSecret $assignForms[$_] 'x.md') -notlike 'a secret in the text: a key, token or password assignment, line *' })
  $falseForms = @($assignClean.Keys | Where-Object { Find-LitSecret $assignClean[$_] 'x.md' })
  return @{ Missed = $missedForms; False = $falseForms }
}
if ($secretFn) {
  $assignWrong = Get-AssignWrong
  Check "1 (secret rule): a value on the line of its name is found, $($assignForms.Count) forms$(if ($assignWrong.Missed) { '; missed: ' + ($assignWrong.Missed -join ', ') })" ($assignWrong.Missed.Count -eq 0)
  Check "1 (secret rule): a name at the end of a line and the text under it are no secret, $($assignClean.Count) forms$(if ($assignWrong.False) { '; found: ' + ($assignWrong.False -join ', ') })" ($assignWrong.False.Count -eq 0)
  $oneLine = '[ \t]*[:=][ \t]*'
  $stepSecretText = $secretFn.Extent.Text
  . ([scriptblock]::Create($stepSecretText.Replace($oneLine, '\s*[:=]\s*')))
  $assignWrong = Get-AssignWrong
  Check '1 (secret rule, proof): with \s* the rule crosses the line end - all the clean forms are found' ($stepSecretText.Contains($oneLine) -and ($assignWrong.False.Count -eq $assignClean.Count))
  . ([scriptblock]::Create($stepSecretText.Replace($oneLine, '[:=]')))
  $assignWrong = Get-AssignWrong
  Check '1 (secret rule, proof): without the blanks around the sign real assignments are missed' ($assignWrong.Missed.Count -ge 4)
  . ([scriptblock]::Create($stepSecretText))
}
$scanHits = @()
$scanCount = 0
foreach ($one in @(Get-ChildItem -LiteralPath $PayloadSrc -Recurse -File -Force)) {
  $scanCount++
  $finding = Find-LitSecret (Get-TextLf $one.FullName) $one.Name
  if ($finding) { $scanHits += "setup/litany/$($one.FullName.Substring($PayloadSrc.Length + 1).Replace('\', '/')): $finding" }
}
$rootForms = @($caseA.Replace('\', '\\'), $caseA, $caseA.Replace('\', '/'))
foreach ($one in @(@($installable | ForEach-Object { $_.target }) + @('docs/litany/module-map.md'))) {
  $scanCount++
  $text = Get-TextLf (Get-Disk $caseA $one)
  foreach ($form in $rootForms) { $text = [regex]::Replace($text, [regex]::Escape($form), $Placeholder.Replace('$', '$$'), 'IgnoreCase') }
  $finding = Find-LitSecret $text $one
  if ($finding) { $scanHits += "$($one): $finding" }
}
Check "1 (review 6): no secret found in $scanCount files - setup\litany\** of this tree and the installed layer, the root put back$(if ($scanHits) { '; found: ' + ($scanHits -join '; ') })" (($scanCount -gt 20) -and ($scanHits.Count -eq 0))
if ($caseA -match '^[A-Za-z]:\\Users\\') {
  Check "1 (review 6): with the root still in it (under X:\Users) .claude/rules/litany.md is a finding - the scan must run after the root is put back" ((Find-LitSecret (Get-TextLf (Get-Disk $caseA $litanyTarget)) $litanyTarget) -like 'a secret in the text: a user profile path*')
} else { Skip '1 (review 6): the root in the text is a finding before it is put back' 'the -TempRoot is not under X:\Users' }

"== 2. The same run again"
$before = Get-Snapshot $caseA @('setup/logs/', '.claude/litany-install.json')
$stateBefore = $state
$run = Invoke-Step $caseA @()
Test-Installed $run '2'
Test-NothingWritten $caseA $before '2 (but litany-install.json)' @('setup/logs/', '.claude/litany-install.json')
$state = Read-Install $caseA
$sameEntries = ((@($stateBefore.files | ForEach-Object { "$($_.target)|$($_.installed_sha256)|$($_.base)" }) -join ';') -eq (@($state.files | ForEach-Object { "$($_.target)|$($_.installed_sha256)|$($_.base)" }) -join ';'))
Check '2: litany-install.json - the same files and hashes, the same digest' ($sameEntries -and ($state.payload_digest -eq $stateBefore.payload_digest))
Check '2: the plan says replace for every file, no install / merge' (($run.Log -match '\.claude/rules/litany\.md -> replace') -and ($run.Log -notmatch '-> (install|merged|keep|blocked|conflict)'))
"   -Propose with nothing edited (an old proposals folder there)"
$oldProposal = Join-Path $caseA 'setup\litany\proposals\PROPOSAL.json'
Set-TextCrlf $oldProposal "{`"format`": 1, `"files`": []}`n"
$oldProposalHash = Get-LfHash $oldProposal
$run = Invoke-Step $caseA @('-Propose')
Check "2: -Propose with nothing edited - exit 0, FINISHED, 'Nothing to propose', the old proposals folder untouched (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 FINISHED*') -and ($run.Log -match 'Nothing to propose') -and ((Get-LfHash $oldProposal) -eq $oldProposalHash) -and (@(Get-ChildItem -LiteralPath (Split-Path $oldProposal) -Recurse -File).Count -eq 1))
[IO.Directory]::Delete((Split-Path $oldProposal), $true)

"== 3. An edit of the author + the same build"
$litanyFile = Get-Disk $caseA $litanyTarget
$authorText = (Get-TextLf $litanyFile) + "AUTHOR EDIT ONE`n"
Set-TextCrlf $litanyFile $authorText
$hook = Invoke-Hook $caseA
Check "3: the hook says 'you edited 1' after the edit" (@((Get-CloneLines $hook) -match 'you edited 1 installed rule file').Count -eq 1)
$installedBefore = (Get-Entry (Read-Install $caseA) $litanyTarget).installed_sha256
$run = Invoke-Step $caseA @()
Test-Installed $run '3'
Check '3: the plan says keep for the edited file, the edit is intact' (($run.Log -match '\.claude/rules/litany\.md -> keep') -and ((Get-TextLf $litanyFile) -ceq $authorText))
Check '3: installed_sha256 of the edited file did not change' ((Get-Entry (Read-Install $caseA) $litanyTarget).installed_sha256 -eq $installedBefore)

"== 4. The edit + a new build, the edits do not cross"
$payloadText = Get-TextLf (Get-Disk (Join-Path $caseA 'setup\litany') $litanyMd)
$cut = $payloadText.IndexOf("`n")
$newPayloadText = $payloadText.Substring(0, $cut + 1) + "BUILD EDIT ONE`n" + $payloadText.Substring($cut + 1)
Update-Build $caseA @{ $litanyMd = $newPayloadText } @()
$hook = Invoke-Hook $caseA
Check "4: the hook says 'newer build' after the new build came" (@((Get-CloneLines $hook) -match 'setup/litany has a newer build').Count -eq 1)
$run = Invoke-Step $caseA @()
Test-Installed $run '4'
$merged = Get-TextLf $litanyFile
Check '4: the plan says merged; the file has both edits (BUILD EDIT ONE as line 2, AUTHOR EDIT ONE at the end)' (($run.Log -match '\.claude/rules/litany\.md -> merged') -and ($merged.Split("`n")[1] -ceq 'BUILD EDIT ONE') -and $merged.EndsWith("AUTHOR EDIT ONE`n"))
$latin4 = $Latin.GetString([IO.File]::ReadAllBytes($litanyFile))
Check '4: the merged file is CRLF' (($latin4 -replace "`r`n", '') -notmatch "`n")
$state = Read-Install $caseA
$entry4 = Get-Entry $state $litanyTarget
$newRendered = $newPayloadText.Replace($Placeholder, $caseA)
Check '4: installed_sha256 and the base are the new build version (not the merged text), proposed null' (($entry4.installed_sha256 -eq (Get-RawHash $Utf8.GetBytes($newRendered))) -and ((Get-TextLf (Get-Disk $caseA $entry4.base)) -ceq $newRendered) -and ($null -eq $entry4.proposed_sha256))
Check '4: litany-install.json has the digest and built of the new build' (($state.payload_digest -eq (Get-Digest (Read-Manifest $caseA))) -and ($state.payload_built -eq (Read-Manifest $caseA).built))
$hook = Invoke-Hook $caseA
Check "4: the hook - no 'newer build', still 'you edited 1'" ((@((Get-CloneLines $hook) -match 'newer build').Count -eq 0) -and (@((Get-CloneLines $hook) -match 'you edited 1 installed rule file').Count -eq 1))

"== 13. -Undo (the edited file, an own settings.local.json of the author), -Undo again"
$localSettings = Join-Path $caseA '.claude\settings.local.json'
Set-TextCrlf $localSettings "{`"permissions`": {}}`n"
$localHash = Get-LfHash $localSettings
$payloadBefore = Get-Snapshot (Join-Path $caseA 'setup\litany') @()
$run = Invoke-Step $caseA @('-Undo')
Check "13: exit 0, SETUP 24 UNDO FINISHED (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*'))
$undoDirs = @(Get-ChildItem -LiteralPath (Join-Path $caseA 'backup\litany') -Directory -Filter 'undo_*' -ErrorAction SilentlyContinue)
$undoCopy = if ($undoDirs.Count -eq 1) { Get-Disk $undoDirs[0].FullName $litanyTarget } else { '' }
Check '13: the edited file is in backup\litany\undo_*\.claude\rules\litany.md with its text, not in .claude' (($undoDirs.Count -eq 1) -and [IO.File]::Exists($undoCopy) -and ((Get-TextLf $undoCopy) -ceq $merged) -and (-not [IO.File]::Exists($litanyFile)))
$leftFiles = @($installable | Where-Object { [IO.File]::Exists((Get-Disk $caseA $_.target)) } | ForEach-Object { $_.target })
Check "13: every other installed file and the module map are removed$(if ($leftFiles) { '; left: ' + ($leftFiles -join ', ') })" (($leftFiles.Count -eq 0) -and (-not [IO.File]::Exists((Get-Disk $caseA 'docs/litany/module-map.md'))))
Check '13: .claude\litany-base and litany-install.json are gone; tools\litany and docs\litany removed (empty)' ((-not [IO.Directory]::Exists((Join-Path $caseA '.claude\litany-base'))) -and (-not [IO.File]::Exists((Join-Path $caseA '.claude\litany-install.json'))) -and (-not [IO.Directory]::Exists((Join-Path $caseA 'tools\litany'))) -and (-not [IO.Directory]::Exists((Join-Path $caseA 'docs\litany'))))
Check '13: the own .claude\settings.local.json of the author is intact, .claude stays for it' ((Get-LfHash $localSettings) -eq $localHash)
$excludeAfter = if ([IO.File]::Exists($excludeFile)) { [IO.File]::ReadAllBytes($excludeFile) } else { [byte[]]@() }
Check '13: .git\info\exclude is byte for byte as before the install' ((Get-RawHash $excludeAfter) -eq (Get-RawHash $excludeBefore))
$payloadDiff = Compare-Snapshot $payloadBefore (Get-Snapshot (Join-Path $caseA 'setup\litany') @())
Check '13: setup\litany is not touched' ($payloadDiff.Count -eq 0)
$run = Invoke-Step $caseA @('-Undo')
Check "13: -Undo again - exit 1, SETUP 24 UNDO FAILED: nothing to undo (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 UNDO FAILED: nothing to undo*'))

"== 5. Crossing edits: a conflict, nothing installed"
$caseB = New-Case 'case05_conflict' $true
$run = Invoke-Step $caseB @()
Test-Installed $run '5 (install)'
$litanyB = Get-Disk $caseB $litanyTarget
$linesB = (Get-TextLf $litanyB).Split("`n")
$linesB[0] = '# AUTHOR TITLE'
$authorB = $linesB -join "`n"
Set-TextCrlf $litanyB $authorB
$payloadB = (Get-TextLf (Get-Disk (Join-Path $caseB 'setup\litany') $litanyMd)).Split("`n")
$payloadB[0] = '# BUILD TITLE'
Update-Build $caseB @{ $litanyMd = ($payloadB -join "`n") } @()
$before = Get-Snapshot $caseB @('setup/logs/', 'backup/')
$run = Invoke-Step $caseB @()
Check "5: exit 1, SETUP 24 FAILED: nothing installed, names the file (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed*') -and $run.End.Contains('.claude/rules/litany.md (conflict)'))
$mergeDirs = @(Get-ChildItem -LiteralPath (Join-Path $caseB 'backup\litany') -Directory -Filter 'merge_*' -ErrorAction SilentlyContinue)
$marked = if ($mergeDirs.Count -eq 1) { Get-Disk $mergeDirs[0].FullName $litanyTarget } else { '' }
$markedText = if ($marked -and [IO.File]::Exists($marked)) { Get-TextLf $marked } else { '' }
Check '5: backup\litany\merge_*\.claude\rules\litany.md has the marks <<<<<<< mine / ======= / >>>>>>> new and both titles' (($markedText -match '(?m)^<<<<<<< mine$') -and ($markedText -match '(?m)^=======$') -and ($markedText -match '(?m)^>>>>>>> new$') -and $markedText.Contains('# AUTHOR TITLE') -and $markedText.Contains('# BUILD TITLE'))
Check '5: the log has the plan line conflict and the path of the marked file' (($run.Log -match '\.claude/rules/litany\.md -> conflict') -and ($run.Log -match 'Conflict: \.claude/rules/litany\.md - the file with the marks'))
Test-NothingWritten $caseB $before '5 (but backup and logs)' @('setup/logs/', 'backup/')

"== 6. The same with -Force"
$run = Invoke-Step $caseB @('-Force')
Test-Installed $run '6'
$newB = (($payloadB -join "`n").Replace($Placeholder, $caseB))
Check '6: the file is the new build version' ((Get-TextLf $litanyB) -ceq $newB)
$forceDirs = @(Get-ChildItem -LiteralPath (Join-Path $caseB 'backup\litany') -Directory | Where-Object { $_.Name -match '^\d{8}_\d{6}(_\d+)?$' })
$savedB = if ($forceDirs.Count -eq 1) { Get-Disk $forceDirs[0].FullName $litanyTarget } else { '' }
Check '6: the author version is in backup\litany\<time>\.claude\rules\litany.md' (($forceDirs.Count -eq 1) -and [IO.File]::Exists($savedB) -and ((Get-TextLf $savedB) -ceq $authorB))
$stateB = Read-Install $caseB
Check '6: backups[] stays empty (an edited version is not a file from before); installed_sha256 = the new version' ((@($stateB.backups | Where-Object { $_ }).Count -eq 0) -and ((Get-Entry $stateB $litanyTarget).installed_sha256 -eq (Get-RawHash $Utf8.GetBytes($newB))))

"== 7. -Propose: modified, new, deleted"
$caseC = New-Case 'case07_propose' $true
$run = Invoke-Step $caseC @()
Test-Installed $run '7 (install)'
$litanyC = Get-Disk $caseC $litanyTarget
Set-TextCrlf $litanyC ((Get-TextLf $litanyC) + "AUTHOR RULE: see $caseC\docs\STATUS.md`n")
Set-TextCrlf (Get-Disk $caseC '.claude/rules/extra.md') "# Extra rule`n`nThe root is $caseC; also $($caseC.Replace('\', '/')).`n"
[IO.File]::Delete((Get-Disk $caseC 'docs/litany/README.md'))
$agentMd = 'claude/agents/run-analyst.md'
$agentTarget = '.claude/agents/run-analyst.md'
[IO.File]::Delete((Get-Disk $caseC $agentTarget))
Set-TextCrlf (Get-Disk $caseC '.claude/settings.local.json') "{}`n"
Set-TextCrlf (Get-Disk $caseC 'docs/litany/HANDOFF.md') "handoff`n"
Set-TextCrlf (Get-Disk $caseC '.claude/hooks/__pycache__/guard.cpython-312.pyc') "x`n"
Set-TextCrlf (Get-Disk $caseC 'tools/litany/x.pyc') "x`n"
# Item 8: the root in another letter case and JSON-escaped; item 6: files never proposed; item 7: an old proposal in the way.
$upperRoot = $caseC.ToUpperInvariant()
$jsonRoot = $caseC.Replace('\', '\\')
Set-TextCrlf $litanyC ((Get-TextLf $litanyC) + "UPPER: $upperRoot\docs`nJSON: `"$jsonRoot\\docs`"`n")
$neverProposed = @('.claude/Database.ini', '.claude/hexid.txt', '.claude/agent.ini', '.claude/.env', '.claude/.env.local', 'docs/litany/db.cnf',
  'docs/litany/id.key', 'docs/litany/cert.pem', '.claude/worktrees/w1/notes.md', '.claude/projects/p1/notes.md')
foreach ($rel in $neverProposed) { Set-TextCrlf (Get-Disk $caseC $rel) "secret or local`n" }
Set-TextCrlf (Get-Disk $caseC 'docs/litany/big.md') ('a' * 300000)
[IO.File]::WriteAllBytes((Get-Disk $caseC 'tools/litany/blob.dat'), [byte[]](80, 0, 255, 254))
Set-TextCrlf (Join-Path $caseC 'setup\litany\proposals\OLD.txt') "an older proposal`n"
# Review 6: secrets in the text of new files (each on line 3; the forms are glued at run time - none stands in this file);
# review 8: a new file of another type; review 5: git diff with an external diff program and textconv configured in the repo.
$fakeSecrets = [ordered]@{
  '.claude/rules/s_profile.md' = @('a user profile path', ('see C:' + '\Users\someone\notes'), 'someone\notes')
  '.claude/rules/s_mail.md' = @('an e-mail address', ('write to someone' + '@' + 'example.org'), ('someone' + '@'))
  '.claude/rules/s_sk.md' = @('a key of the form sk-', ('s' + 'k-' + ('Ab3' * 8)), ('Ab3' * 8))
  '.claude/rules/s_github.md' = @('a GitHub token', ('gh' + 'p_' + ('Cd4' * 8)), ('Cd4' * 8))
  '.claude/rules/s_pat.md' = @('a GitHub token', ('github' + '_pat_' + ('Ef5' * 8)), ('Ef5' * 8))
  '.claude/rules/s_slack.md' = @('a Slack token', ('xo' + 'xb-' + '1234567890-ghijk'), '1234567890-ghijk')
  '.claude/rules/s_aws.md' = @('an AWS access key', ('AK' + 'IA' + ('QRST6789' * 2)), ('QRST6789' * 2))
  '.claude/rules/s_pem.md' = @('a private key', ('-----BEGIN ' + 'RSA PRIVATE KEY-----'), 'RSA PRIVATE')
  '.claude/rules/s_pass.md' = @('a key, token or password assignment', ('pass' + 'word = "' + 'Hunter2Hunter2' + '"'), 'Hunter2Hunter2')
  'tools/litany/s_env.json' = @('a non-empty env object', ('"env": {"API_HOST": "' + 'h.example' + '"}'), 'API_HOST')
}
foreach ($rel in $fakeSecrets.Keys) {
  if ($rel.EndsWith('.json')) { Set-TextCrlf (Get-Disk $caseC $rel) ("{`n  `"x`": 1,`n  " + $fakeSecrets[$rel][1] + "`n}`n") }
  else { Set-TextCrlf (Get-Disk $caseC $rel) ("# a note`n`n" + $fakeSecrets[$rel][1] + "`n") }
}
Set-TextCrlf (Get-Disk $caseC '.claude/rules/run.ps1') "Write-Host 'a script'`n"
$spyAttributes = Join-Path $TempRoot 'spy_attributes'
Set-TextCrlf $spyAttributes "* diff=spy`n"
$spyConfig = @(@('diff.external', 'echo EXTERNAL-DIFF-SPY'), @('core.attributesFile', $spyAttributes.Replace('\', '/')), @('diff.spy.textconv', 'echo TEXTCONV-SPY'))
foreach ($spySet in $spyConfig) { [void](Invoke-Git @('-C', $caseC, 'config', $spySet[0], $spySet[1])) }
$hook = Invoke-Hook $caseC
Check "7: before -Propose the hook says 'you edited 2' (litany.md modified, run-analyst.md deleted; the state file README.md is not counted)" (@((Get-CloneLines $hook) -match 'you edited 2 installed rule file').Count -eq 1)
$run = Invoke-Step $caseC @('-Propose')
Check "7: exit 0, SETUP 24 FINISHED (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 FINISHED*'))
$propDir = Join-Path $caseC 'setup\litany\proposals'
$proposal = if ([IO.File]::Exists((Join-Path $propDir 'PROPOSAL.json'))) { Read-Json (Join-Path $propDir 'PROPOSAL.json') } else { $null }
$stateC = Read-Install $caseC
$manifestC = Read-Manifest $caseC
$byStatus = @{}
foreach ($record in @($proposal.files | Where-Object { $_ })) { $byStatus["$($record.status)|$($record.path)"] = $record }
Check "7: PROPOSAL.json lists exactly modified claude/rules/litany.md, new claude/rules/extra.md, deleted docs/README.md and claude/agents/run-analyst.md ($(@($proposal.files | Where-Object { $_ }).Count) entries)" ($proposal -and (@($proposal.files).Count -eq 4) -and $byStatus.ContainsKey('modified|claude/rules/litany.md') -and $byStatus.ContainsKey('new|claude/rules/extra.md') -and $byStatus.ContainsKey('deleted|docs/README.md') -and $byStatus.ContainsKey("deleted|$agentMd"))
Check '7: PROPOSAL.json - format 1, built / commit / digest of the installed build, the placeholder' ($proposal -and ($proposal.format -eq 1) -and ($proposal.payload_built -eq $stateC.payload_built) -and ($proposal.payload_commit -eq $stateC.payload_commit) -and ($proposal.payload_digest -eq $stateC.payload_digest) -and ($proposal.placeholder -eq $Placeholder) -and ($proposal.created -match 'Z$'))
$modRec = $byStatus['modified|claude/rules/litany.md']
$newRec = $byStatus['new|claude/rules/extra.md']
$delRec = $byStatus['deleted|docs/README.md']
$delAgent = $byStatus["deleted|$agentMd"]
$sourceAgent = @($manifestC.files | Where-Object { $_.path -eq $agentMd })[0]
Check '7: the deleted profile - target, kind rules, base_sha256 of the payload, sha256 null, no file' ($delAgent -and ($delAgent.target -eq $agentTarget) -and ($delAgent.kind -eq 'rules') -and ($delAgent.base_sha256 -eq $sourceAgent.sha256) -and ($null -eq $delAgent.sha256) -and (-not [IO.File]::Exists((Join-Path $propDir 'files\claude\agents\run-analyst.md'))))
$sourceLit = @($manifestC.files | Where-Object { $_.path -eq $litanyMd })[0]
$sourceIdx = @($manifestC.files | Where-Object { $_.path -eq 'docs/README.md' })[0]
Check '7: base_sha256 - the payload sha256 for modified and deleted, null for new; targets and kinds' ($modRec -and $newRec -and $delRec -and ($modRec.base_sha256 -eq $sourceLit.sha256) -and ($delRec.base_sha256 -eq $sourceIdx.sha256) -and ($null -eq $newRec.base_sha256) -and ($modRec.target -eq $litanyTarget) -and ($newRec.target -eq '.claude/rules/extra.md') -and ($delRec.target -eq 'docs/litany/README.md') -and ($delRec.kind -eq 'state') -and ($modRec.kind -eq 'rules'))
$modFile = Join-Path $propDir 'files\claude\rules\litany.md'
$newFile = Join-Path $propDir 'files\claude\rules\extra.md'
Check '7: sha256 = the LF hash of files\<path> (modified, new); deleted - null and no file' ($modRec -and $newRec -and $delRec -and ($modRec.sha256 -eq (Get-LfHash $modFile)) -and ($newRec.sha256 -eq (Get-LfHash $newFile)) -and ($null -eq $delRec.sha256) -and (-not [IO.File]::Exists((Join-Path $propDir 'files\docs\README.md'))))
$modText = if ([IO.File]::Exists($modFile)) { Get-TextLf $modFile } else { '' }
$newText = if ([IO.File]::Exists($newFile)) { Get-TextLf $newFile } else { '' }
Check '7: the root is back to the placeholder in both forms, nowhere the case root' ($modText.Contains("AUTHOR RULE: see $Placeholder\docs\STATUS.md") -and $newText.Contains("The root is $Placeholder; also $Placeholder.") -and (-not $modText.Contains($caseC)) -and (-not $newText.Contains($caseC)) -and (-not $newText.Contains($caseC.Replace('\', '/'))))
Check '7: the modified file is the payload text plus the edit (the placeholder kept where the build had it)' ($modText -ceq ((Get-TextLf (Get-Disk (Join-Path $caseC 'setup\litany') $litanyMd)) + "AUTHOR RULE: see $Placeholder\docs\STATUS.md`nUPPER: $Placeholder\docs`nJSON: `"$Placeholder\\docs`"`n"))
$modLatin = if ([IO.File]::Exists($modFile)) { $Latin.GetString([IO.File]::ReadAllBytes($modFile)) } else { '' }
Check '7: files\ are CRLF without BOM' ($modLatin.Contains("`r`n") -and (($modLatin -replace "`r`n", '') -notmatch "`n") -and (-not $modLatin.StartsWith([string][char]0xEF)))
$listed = @(Get-ChildItem -LiteralPath (Join-Path $propDir 'files') -Recurse -File -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName.Substring($propDir.Length + 7).Replace('\', '/') } | Sort-Object)
Check "7: files\ holds only the two texts (settings.local.json, HANDOFF.md, .pyc, __pycache__ not proposed; got: $($listed -join ', '))" (($listed -join ',') -eq 'claude/rules/extra.md,claude/rules/litany.md')
$missingSkip = @(($neverProposed + @('docs/litany/big.md', 'tools/litany/blob.dat')) | Where-Object { $run.Log -notmatch ('(?m)^not proposed: ' + [regex]::Escape($_) + ' \(') })
Check "7 (item 6): never proposed and named in the log 'not proposed: <path> (<reason>)' - guard names, *.key, *.pem, .claude/worktrees, .claude/projects, > 256 KB, binary$(if ($missingSkip) { '; not named: ' + ($missingSkip -join ', ') })" ($missingSkip.Count -eq 0)
Check '7 (item 6): the reasons - larger than 256 KB, not UTF-8 text, a secret name, a local folder' (($run.Log -match 'not proposed: docs/litany/big\.md \(larger than 256 KB\)') -and ($run.Log -match 'not proposed: tools/litany/blob\.dat \(not UTF-8 text') -and ($run.Log -match 'not proposed: \.claude/Database\.ini \(a secret name') -and ($run.Log -match 'not proposed: \.claude/projects/p1/notes\.md \(a local folder'))
$secretMissing = @($fakeSecrets.Keys | Where-Object { $run.Log -notmatch ('(?m)^not proposed: ' + [regex]::Escape($_) + ' \(a secret in the text: ' + [regex]::Escape($fakeSecrets[$_][0]) + ', line 3\)$') })
Check "7 (review 6): $($fakeSecrets.Count) new files with a secret in the text are not proposed, the log says what and 'line 3'$(if ($secretMissing) { '; not named: ' + ($secretMissing -join ', ') })" ($secretMissing.Count -eq 0)
$secretShown = @($fakeSecrets.Keys | Where-Object { $run.Log.Contains($fakeSecrets[$_][2]) -or $run.Out.Contains($fakeSecrets[$_][2]) })
Check "7 (review 6): no secret value in the log or the output$(if ($secretShown) { '; shown: ' + ($secretShown -join ', ') })" ($secretShown.Count -eq 0)
Check '7 (review 8): a new .ps1 file is not proposed - not a .md, .py, .json file (log)' ($run.Log -match '(?m)^not proposed: \.claude/rules/run\.ps1 \(not a \.md, \.py, \.json file')
foreach ($spySet in $spyConfig) { [void](Invoke-Git @('-C', $caseC, 'config', '--unset', $spySet[0])) }
$oldMoved = @(Get-ChildItem -LiteralPath (Join-Path $caseC 'backup\litany') -Directory -Filter 'proposals_*' -ErrorAction SilentlyContinue)
Check '7 (item 7): the old proposals folder moved to backup\litany\proposals_*\ (OLD.txt there, not in the new proposals)' (($oldMoved.Count -eq 1) -and [IO.File]::Exists((Join-Path $oldMoved[0].FullName 'OLD.txt')) -and (-not [IO.File]::Exists((Join-Path $propDir 'OLD.txt'))))
Check '7 (item 8): the root in upper case and JSON-escaped (\\) is the placeholder too; no form of the root left in any letter case' ($modText.Contains("UPPER: $Placeholder\docs") -and $modText.Contains("JSON: `"$Placeholder\\docs`"") -and ($modText.IndexOf($caseC, [StringComparison]::OrdinalIgnoreCase) -lt 0) -and ($modText.IndexOf($jsonRoot, [StringComparison]::OrdinalIgnoreCase) -lt 0) -and ($modText.IndexOf($caseC.Replace('\', '/'), [StringComparison]::OrdinalIgnoreCase) -lt 0))
$diffText = if ([IO.File]::Exists((Join-Path $propDir 'changes.diff'))) { Get-TextLf (Join-Path $propDir 'changes.diff') } else { '' }
Check '7: changes.diff names the four paths, the added line, the placeholder and not the case root' (($diffText -match 'claude/rules/litany\.md') -and ($diffText -match 'claude/rules/extra\.md') -and ($diffText -match 'docs/README\.md') -and ($diffText -match 'claude/agents/run-analyst\.md') -and ($diffText -match ('(?m)^\+AUTHOR RULE: see ' + [regex]::Escape($Placeholder))) -and (-not $diffText.Contains($caseC)) -and (-not ($diffText -match "(?m)^[-+].*`r$")))
Check '7 (review 5): diff.external and a textconv set in the repo - changes.diff is the plain diff (no EXTERNAL-DIFF-SPY, no TEXTCONV-SPY)' (($diffText -match '(?m)^\+AUTHOR RULE') -and ($diffText -notmatch 'EXTERNAL-DIFF-SPY|TEXTCONV-SPY'))
$entryC = Get-Entry $stateC $litanyTarget
Check '7: litany-install.json - proposed_sha256: litany.md = its current LF hash, run-analyst.md and README.md = deleted, the other entries null' (($entryC.proposed_sha256 -eq (Get-LfHash $litanyC)) -and ((Get-Entry $stateC $agentTarget).proposed_sha256 -eq 'deleted') -and ((Get-Entry $stateC 'docs/litany/README.md').proposed_sha256 -eq 'deleted') -and (@($stateC.files | Where-Object { ($_.target -notin @($litanyTarget, $agentTarget, 'docs/litany/README.md')) -and ($null -ne $_.proposed_sha256) }).Count -eq 0))
$hook = Invoke-Hook $caseC
Check "7: the hook has no 'edited' line after -Propose$(if ((Get-CloneLines $hook).Count) { ': ' + ((Get-CloneLines $hook) -join ' | ') })" (@((Get-CloneLines $hook) -match 'edited').Count -eq 0)
if ($Generator) {
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $genOut = & python $Generator proposals --out $caseC 2>&1 | Out-String
  $genCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  Check "7: python <Generator> proposals --out <case> - exit 0, the four paths in its output (exit $genCode)" (($genCode -eq 0) -and ($genOut -match '== claude/rules/litany\.md \[modified\]') -and ($genOut -match '== claude/rules/extra\.md \[new\]') -and ($genOut -match '== docs/README\.md \[deleted\]') -and ($genOut -match '== claude/agents/run-analyst\.md \[deleted\]') -and ($genOut -match '4 file\(s\): 4 based on the current build'))
  [IO.File]::AppendAllText($newFile, 'x')
  $ErrorActionPreference = 'Continue'
  $genOut = & python $Generator proposals --out $caseC 2>&1 | Out-String
  $genCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  Check "7: a spoiled proposals\files\claude\rules\extra.md - the generator exits 1 (exit $genCode)" (($genCode -eq 1) -and ($genOut -match 'extra\.md does not match its sha256'))
} else {
  Skip '7: python <Generator> proposals --out <case> - exit 0, the four paths in its output' 'no -Generator'
  Skip '7: a spoiled proposals\files\... - the generator exits 1' 'no -Generator'
}

"== 8. A file from before the install"
$caseD = New-Case 'case08_foreign' $true
$foreignFile = Get-Disk $caseD '.claude/settings.json'
[void][IO.Directory]::CreateDirectory((Split-Path $foreignFile))
$foreignBytes = $Utf8.GetBytes("{ `"foreign`": true }`r`n// the author's own`r`n")
[IO.File]::WriteAllBytes($foreignFile, $foreignBytes)
$before = Get-Snapshot $caseD @('setup/logs/')
$run = Invoke-Step $caseD @()
Check "8: without -Force - exit 1, SETUP 24 FAILED: nothing installed, names .claude/settings.json (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed*') -and $run.End.Contains('.claude/settings.json (blocked)'))
Test-NothingWritten $caseD $before '8 without -Force' @('setup/logs/')
$adviceText = 'move your own settings to .claude\settings.local.json - Claude Code merges the hooks and the permission lists of both files, step 24 does not touch that file'
Check '8 (review 9): the refusal says to move the own settings to .claude\settings.local.json (merged by Claude Code, not touched by step 24)' $run.End.Contains(".claude/settings.json: $adviceText.")
$run = Invoke-Step $caseD @('-Force')
Test-Installed $run '8 with -Force'
$stateD = Read-Install $caseD
$backupD = @($stateD.backups | Where-Object { $_ })
$savedD = if ($backupD.Count -eq 1) { Get-Disk $caseD $backupD[0].backup } else { '' }
Check '8 (review 9): -Force logs the same advice with the path of the copy' (($backupD.Count -eq 1) -and $run.Log.Contains("your settings.json is replaced whole - its copy is $($backupD[0].backup); $adviceText"))
Check '8: backups[] has the file from before; its copy in backup\litany\<time>\ is byte for byte' (($backupD.Count -eq 1) -and ($backupD[0].target -eq '.claude/settings.json') -and ($backupD[0].backup -match '^backup/litany/\d{8}_\d{6}(_\d+)?/\.claude/settings\.json$') -and [IO.File]::Exists($savedD) -and ((Get-RawHash ([IO.File]::ReadAllBytes($savedD))) -eq (Get-RawHash $foreignBytes)))
Check '8: the payload settings.json is installed' ((Get-LfHash $foreignFile) -eq (@((Read-Manifest $caseD).files | Where-Object { $_.path -eq 'claude/settings.json' })[0]).sha256)
$run = Invoke-Step $caseD @('-Undo')
Check "8: -Undo - exit 0, UNDO FINISHED, the file from before is back byte for byte (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*') -and [IO.File]::Exists($foreignFile) -and ((Get-RawHash ([IO.File]::ReadAllBytes($foreignFile))) -eq (Get-RawHash $foreignBytes)))
$caseDm = New-Case 'case08m_settings' $false
[void][IO.Directory]::CreateDirectory((Split-Path (Get-Disk $caseDm '.claude/settings.json')))
[IO.File]::WriteAllBytes((Get-Disk $caseDm '.claude/settings.json'), $foreignBytes)
Set-Mutant $caseDm 'the settings.local.json advice' @('    if (@($stuck | Where-Object { $_.Target -eq $SettingsTarget }).Count -gt 0) { $hint += " .claude/settings.json: $SettingsAdvice." }', '    # no advice',
  '    if ($row.Target -eq $SettingsTarget) { Log "  your settings.json is replaced whole - its copy is $(Get-LitRelative $saved); $SettingsAdvice" }', '    # no advice')
$run = Invoke-Step $caseDm @()
Check "8 (review 9, proof): without the advice the refusal does not name settings.local.json (code $($run.Code))" (($run.Code -eq 1) -and (-not $run.End.Contains(".claude/settings.json: $adviceText.")))
$run = Invoke-Step $caseDm @('-Force')
Check "8 (review 9, proof): without the advice -Force logs no line about the copy (code $($run.Code))" (-not $run.Log.Contains('your settings.json is replaced whole'))

"== 9. The layer owner's source tree"
$caseE = New-Case 'case09_source' $true
Set-TextCrlf (Get-Disk $caseE 'tools/litany/clone_build.py') "print('generator')`n"
$before = Get-Snapshot $caseE @('setup/logs/')
foreach ($argSet in @(@('-Force'), @('-Propose'))) {
  $run = Invoke-Step $caseE $argSet
  Check "9: $($argSet -join ' ') - exit 1, SETUP 24 FAILED: ... source tree (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 24 FAILED: this is the layer owner's source tree*"))
}
Test-NothingWritten $caseE $before '9' @('setup/logs/')

"== 10. A spoiled payload"
$caseF = New-Case 'case10_payload' $false
$teamPayload = Get-Disk $caseF 'setup/litany/docs/TEAM.md'
$teamBytes = [IO.File]::ReadAllBytes($teamPayload)
[IO.File]::WriteAllBytes($teamPayload, [byte[]]($teamBytes + [byte]32))
$before = Get-Snapshot $caseF @('setup/logs/')
$beforeOut = Get-Snapshot $caseF @('setup/logs/', 'setup/litany/')
$run = Invoke-Step $caseF @()
Check "10: one byte more in docs/TEAM.md - exit 1, SETUP 24 FAILED: payload ... does not match MANIFEST (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: payload setup\litany does not match MANIFEST*') -and $run.Log.Contains('docs/TEAM.md (differs from its sha256)'))
Test-NothingWritten $caseF $before '10 (a spoiled file)' @('setup/logs/')
[IO.File]::WriteAllBytes($teamPayload, $teamBytes)
Set-TextCrlf (Get-Disk $caseF 'setup/litany/claude/rules/stray.md') "stray`n"
$run = Invoke-Step $caseF @()
Check "10: a file not in MANIFEST.json - exit 1, payload ... does not match MANIFEST (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: payload setup\litany does not match MANIFEST*') -and $run.Log.Contains('claude/rules/stray.md (not in MANIFEST.json)'))
[IO.File]::Delete((Get-Disk $caseF 'setup/litany/claude/rules/stray.md'))
[IO.File]::Delete((Get-Disk $caseF 'setup/litany/docs/TEAM.md'))
$run = Invoke-Step $caseF @()
Check "10: a payload file missing - exit 1, payload ... does not match MANIFEST (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: payload setup\litany does not match MANIFEST*') -and $run.Log.Contains('docs/TEAM.md (missing)'))
Test-NothingWritten $caseF $beforeOut '10 (all three)' @('setup/logs/', 'setup/litany/')
"   Review 8 and 1: payload files that are not installable text"
[IO.File]::WriteAllBytes($teamPayload, $teamBytes)
$manifestFileF = Join-Path $caseF 'setup\litany\MANIFEST.json'
$manifestBytesF = [IO.File]::ReadAllBytes($manifestFileF)
# A payload file added with a right manifest entry (sha256 of its bytes), on top of the saved MANIFEST.json bytes.
function Add-PayloadFile {
  param([string]$CaseDir, [hashtable]$Spec, [byte[]]$ManifestBase)
  $payloadFile = Get-Disk (Join-Path $CaseDir 'setup\litany') $Spec.Path
  [void][IO.Directory]::CreateDirectory((Split-Path $payloadFile))
  [IO.File]::WriteAllBytes($payloadFile, $Spec.Bytes)
  $manifest = ConvertFrom-Json ($Utf8.GetString($ManifestBase).TrimStart([char]0xFEFF))
  $manifest.files = @($manifest.files) + @([pscustomobject][ordered]@{ path = $Spec.Path; target = $Spec.Target; kind = 'rules'; sha256 = (Get-RawHash (Get-LfBytes $Spec.Bytes)); placeholder = $Spec.Fill })
  [IO.File]::WriteAllBytes((Join-Path $CaseDir 'setup\litany\MANIFEST.json'), $Utf8.GetBytes((ConvertTo-Json -InputObject $manifest -Depth 8)))
  return $payloadFile
}
$rootJson = @{ Path = 'claude/hooks/root.json'; Target = '.claude/hooks/root.json'; Bytes = $Utf8.GetBytes("{`"root`": `"$Placeholder`"}`r`n"); Fill = $true; Reason = 'claude/hooks/root.json (placeholder true in a .json file' }
$badPayloads = @(
  @{ Path = 'claude/rules/x.txt'; Target = '.claude/rules/x.txt'; Bytes = $Utf8.GetBytes("text`r`n"); Fill = $false; Reason = "claude/rules/x.txt (extension '.txt'" },
  @{ Path = 'claude/rules/nul.md'; Target = '.claude/rules/nul.md'; Bytes = [byte[]](65, 0, 66, 13, 10); Fill = $false; Reason = 'claude/rules/nul.md (a NUL byte' },
  @{ Path = 'claude/rules/bad.md'; Target = '.claude/rules/bad.md'; Bytes = [byte[]](65, 0xC3, 0x28, 13, 10); Fill = $false; Reason = 'claude/rules/bad.md (not strict UTF-8' },
  $rootJson
)
foreach ($badFile in $badPayloads) {
  $addedFile = Add-PayloadFile $caseF $badFile $manifestBytesF
  $before = Get-Snapshot $caseF @('setup/logs/')
  $run = Invoke-Step $caseF @()
  Check "10 (review 8): $($badFile.Path) - exit 1, payload ... does not match MANIFEST, the log says '$($badFile.Reason)...' (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: payload setup\litany does not match MANIFEST*') -and $run.Log.Contains($badFile.Reason))
  Test-NothingWritten $caseF $before "10 (review 8, $($badFile.Path))" @('setup/logs/')
  [IO.File]::Delete($addedFile)
  [IO.File]::WriteAllBytes($manifestFileF, $manifestBytesF)
}
Set-Mutant $caseF 'payload text checks' @('    $why = Get-LitPayloadFileProblem $rel ([IO.File]::ReadAllBytes($file)) ([bool]$item.placeholder)', '    $why = $null')
$null = Add-PayloadFile $caseF $rootJson $manifestBytesF
$run = Invoke-Step $caseF @()
Check "10 (review 8, proof): without the checks the placeholder in a .json is not refused (code $($run.Code))" (-not $run.Log.Contains($rootJson.Reason))
$rootInstalled = Get-Disk $caseF $rootJson.Target
$keepPref = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$null = & python -c "import json, sys; json.load(open(sys.argv[1], encoding='utf-8'))" $rootInstalled 2>&1
$jsonCode = $LASTEXITCODE
$ErrorActionPreference = $keepPref
Check "10 (review 1, proof): and the installed .claude\hooks\root.json with the raw root is not JSON (python json.load exit $jsonCode)" ([IO.File]::Exists($rootInstalled) -and ($jsonCode -ne 0))

"== 11. No Python; the Microsoft Store alias"
$caseG = New-Case 'case11_python' $false
$storeExe = Join-Path $TempRoot 'store\WindowsApps\python.exe'
[void][IO.Directory]::CreateDirectory((Split-Path $storeExe))
[IO.File]::WriteAllBytes($storeExe, [byte[]](77, 90, 0, 0))
$before = Get-Snapshot $caseG @('setup/logs/')
$run = Invoke-Step $caseG @('-PythonExe', (Join-Path $TempRoot 'nope\python.exe'))
Check "11: no Python - exit 1, SETUP 24 FAILED: Python 3.10+ not found (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: Python 3.10+ not found*'))
$run = Invoke-Step $caseG @('-PythonExe', $storeExe)
Check "11: the Store alias - exit 1, SETUP 24 FAILED: ... Microsoft Store alias (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED:*Microsoft Store alias*'))
Test-NothingWritten $caseG $before '11' @('setup/logs/')

"== 11 (step 27). No Python and setup\27_python.ps1 next to the step: it runs step 27 (a stand-in) and checks again"
$realPython = (Get-Command python -CommandType Application | Select-Object -First 1).Source
# A stand-in of step 27 in a case: appends a line to setup\logs\27_stub_ran.txt of the case (the proof it ran), puts the python
# stand-in $MakePython when given (a .cmd that runs the real python with the arguments), exits with $ExitCode.
function Set-Step27Stub {
  param([string]$CaseDir, [int]$ExitCode, [string]$MakePython)
  $stubText = "Add-Content -LiteralPath (Join-Path `$PSScriptRoot 'logs\27_stub_ran.txt') -Value 'ran'`n"
  if ($MakePython) {
    $quotedPy = $MakePython.Replace("'", "''")
    $stubText += "[void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName('$quotedPy'))`n"
    $stubText += "[IO.File]::WriteAllText('$quotedPy', ('@`"$($realPython.Replace("'", "''"))`" %*' + [char]13 + [char]10))`n"
  }
  $stubText += "exit $ExitCode`n"
  Set-TextCrlf (Join-Path $CaseDir 'setup\27_python.ps1') $stubText
}
function Get-Step27Runs {
  param([string]$CaseDir)
  $markerFile = Join-Path $CaseDir 'setup\logs\27_stub_ran.txt'
  if (-not [IO.File]::Exists($markerFile)) { return 0 }
  return @((Get-TextLf $markerFile).Split("`n") | Where-Object { $_ -eq 'ran' }).Count
}
function Clear-Step27Runs { param([string]$CaseDir) [IO.File]::Delete((Join-Path $CaseDir 'setup\logs\27_stub_ran.txt')) }
$nopePython = Join-Path $TempRoot 'nope\python.exe'
$caseY = New-Case 'case11_step27' $false
Set-Step27Stub $caseY 1 ''
$before = Get-Snapshot $caseY @('setup/logs/')
$watch27 = [Diagnostics.Stopwatch]::StartNew()
$run = Invoke-Step $caseY @('-PythonExe', $nopePython)
Check "11 (step 27 a): no Python, step 27 exits 1 - exit 1, SETUP 24 FAILED: ...; step 27 did not install ..., step 27 ran once (code $($run.Code), runs $(Get-Step27Runs $caseY), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 24 FAILED: command '*' not found; step 27 did not install Python 3.10+ - see setup\logs\27_python.log, or install Python 3.10+ from python.org yourself*") -and ((Get-Step27Runs $caseY) -eq 1))
Check '11 (step 27 a): the log says Python 3.10+ not found (<reason>) - running step 27 (setup\27_python.ps1, its log setup\logs\27_python.log)' ($run.Log -match "(?m)^Python 3\.10\+ not found \(command '.*' not found\) - running step 27 \(setup\\27_python\.ps1, its log setup\\logs\\27_python\.log\)$")
Test-NothingWritten $caseY $before '11 (step 27 a)' @('setup/logs/')
Clear-Step27Runs $caseY
Set-Step27Stub $caseY 0 ''
$before = Get-Snapshot $caseY @('setup/logs/')
$run = Invoke-Step $caseY @('-PythonExe', $nopePython)
Check "11 (step 27 c): step 27 exits 0 but puts no python - exit 1, SETUP 24 FAILED: step 27 finished, but ... (code $($run.Code), runs $(Get-Step27Runs $caseY), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 24 FAILED: step 27 finished, but the command python of a new window is still not Python 3.10+ (command '*' not found) - see setup\logs\27_python.log") -and ((Get-Step27Runs $caseY) -eq 1))
Test-NothingWritten $caseY $before '11 (step 27 c)' @('setup/logs/')
Clear-Step27Runs $caseY
Set-Step27Stub $caseY 1 ''
$before = Get-Snapshot $caseY @('setup/logs/')
$run = Invoke-Step $caseY @('-PythonExe', $storeExe)
Check "11 (step 27 d): the Store alias - step 27 ran, exit 1, the end names the alias and step 27 (code $($run.Code), runs $(Get-Step27Runs $caseY), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED:*Microsoft Store alias*; step 27 did not install*') -and ((Get-Step27Runs $caseY) -eq 1))
Test-NothingWritten $caseY $before '11 (step 27 d)' @('setup/logs/')
Clear-Step27Runs $caseY
# (f) a spoiled MANIFEST.json, then the layer owner's source tree: the refusal comes first, step 27 never runs.
$manifestY = Join-Path $caseY 'setup\litany\MANIFEST.json'
$manifestBytesY = [IO.File]::ReadAllBytes($manifestY)
[IO.File]::WriteAllBytes($manifestY, $Utf8.GetBytes('{'))
$run = Invoke-Step $caseY @('-PythonExe', $nopePython)
Check "11 (step 27 f): a spoiled MANIFEST.json, no Python - FAILED: payload ..., step 27 did not run (code $($run.Code), runs $(Get-Step27Runs $caseY), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: payload setup\litany does not match MANIFEST*') -and ((Get-Step27Runs $caseY) -eq 0))
[IO.File]::WriteAllBytes($manifestY, $manifestBytesY)
$ownerGenY = Get-Disk $caseY 'tools/litany/clone_build.py'
Set-TextCrlf $ownerGenY "print('generator')`n"
$run = Invoke-Step $caseY @('-PythonExe', $nopePython)
Check "11 (step 27 f): the layer owner's source tree, no Python - FAILED: ... source tree, step 27 did not run (code $($run.Code), runs $(Get-Step27Runs $caseY), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 24 FAILED: this is the layer owner's source tree*") -and ((Get-Step27Runs $caseY) -eq 0))
[IO.File]::Delete($ownerGenY)
# (b) step 27 puts a python where -PythonExe points (a full path: Get-Command does not depend on PATH) and exits 0.
$caseZ = New-Case 'case11_step27_ok' $false
$py27 = Join-Path $TempRoot 'py27\python.cmd'
Set-Step27Stub $caseZ 0 $py27
$run = Invoke-Step $caseZ @('-PythonExe', $py27)
Test-Installed $run '11 (step 27 b): no Python, step 27 puts one'
Check "11 (step 27 b): step 27 ran once, the log has 'running step 27', 'Python X.Y - <the new python>' and 'close every VS Code window' (runs $(Get-Step27Runs $caseZ))" (((Get-Step27Runs $caseZ) -eq 1) -and ($run.Log -match '(?m)^Python 3\.10\+ not found \(.*\) - running step 27 ') -and ($run.Log -match ('(?m)^Python \d+\.\d+ - ' + [regex]::Escape($py27) + '$')) -and ($run.Log -match '(?m)^Python 3\.10\+ is found in PATH of a new window after step 27: close every VS Code window and open VS Code again - the hooks start python with the PATH VS Code got at its start$'))
$stateZ = Read-Install $caseZ
Check '11 (step 27 b): litany-install.json written, the layer installed (.claude\rules\litany.md there)' ($stateZ -and [IO.File]::Exists((Get-Disk $caseZ $litanyTarget)))
# (e) -Propose and -Undo need no Python: step 27 never runs (the stand-in would exit 1).
Clear-Step27Runs $caseZ
Set-Step27Stub $caseZ 1 ''
$run = Invoke-Step $caseZ @('-Propose', '-PythonExe', $nopePython)
Check "11 (step 27 e): -Propose without Python - exit 0, FINISHED, step 27 did not run (code $($run.Code), runs $(Get-Step27Runs $caseZ), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 FINISHED*') -and ((Get-Step27Runs $caseZ) -eq 0))
$run = Invoke-Step $caseZ @('-Undo', '-PythonExe', $nopePython)
Check "11 (step 27 e): -Undo without Python - exit 0, UNDO FINISHED, step 27 did not run (code $($run.Code), runs $(Get-Step27Runs $caseZ), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*') -and ((Get-Step27Runs $caseZ) -eq 0))
# (g) the step never writes an environment variable or the registry (it only reads PATH of the machine and the user).
$stepTextY = [IO.File]::ReadAllText($StepFile)
$writesY = @('SetEnvironmentVariable', 'Set-ItemProperty', 'New-ItemProperty', 'Remove-ItemProperty', 'reg add', 'reg.exe add', 'Registry]::', 'OpenSubKey', 'CreateSubKey', 'HKCU:', 'HKLM:', 'setx') | Where-Object { $stepTextY.IndexOf($_, [StringComparison]::OrdinalIgnoreCase) -ge 0 }
Check "11 (step 27 g): 24_litany.ps1 has no SetEnvironmentVariable, Set-ItemProperty, New-ItemProperty, reg add, setx, registry key$(if ($writesY) { ': ' + ($writesY -join ', ') })" (@($writesY).Count -eq 0)
Check '11 (step 27 g): 24_litany.ps1 reads PATH of the machine and the user into $env:Path of its process' ($stepTextY.Contains("`$env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' + [Environment]::GetEnvironmentVariable('Path', 'User')"))
# (h-j) the review of the invariants, finding 3: Python is looked for (and step 27 run) after every refusal that does not need it -
# a damaged install file, a file that needs a decision, links - and before the check that every file opens for writing.
$caseS27h = New-Case 'case11_step27_state' $false
Set-Step27Stub $caseS27h 0 (Join-Path $TempRoot 'py27h\python.cmd')
Set-TextCrlf (Join-Path $caseS27h '.claude\litany-install.json') "{`"format`": 2, `"files`": [], `"backups`": []}`n"
$before = Get-Snapshot $caseS27h @('setup/logs/')
$run = Invoke-Step $caseS27h @('-PythonExe', (Join-Path $TempRoot 'py27h\python.cmd'))
Check "11 (step 27 h): a damaged litany-install.json, no Python - FAILED: ... is damaged, step 27 did not run (code $($run.Code), runs $(Get-Step27Runs $caseS27h), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: .claude\litany-install.json is damaged*') -and ((Get-Step27Runs $caseS27h) -eq 0) -and ($run.Log -notmatch 'running step 27'))
Test-NothingWritten $caseS27h $before '11 (step 27 h)' @('setup/logs/')
$caseS27i = New-Case 'case11_step27_foreign' $false
Set-Step27Stub $caseS27i 0 (Join-Path $TempRoot 'py27i\python.cmd')
Set-TextCrlf (Get-Disk $caseS27i $litanyTarget) "MY OWN RULES I`n"
$before = Get-Snapshot $caseS27i @('setup/logs/')
$run = Invoke-Step $caseS27i @('-PythonExe', (Join-Path $TempRoot 'py27i\python.cmd'))
Check "11 (step 27 i): a file not put by the step on a layer place, no -Force, no Python - FAILED: nothing installed - ... need a decision, step 27 did not run (code $($run.Code), runs $(Get-Step27Runs $caseS27i), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed - 1 file(s) need a decision*') -and $run.End.Contains('.claude/rules/litany.md (blocked)') -and ((Get-Step27Runs $caseS27i) -eq 0))
Test-NothingWritten $caseS27i $before '11 (step 27 i)' @('setup/logs/')
$caseS27j = New-Case 'case11_step27_locked' $false
$run = Invoke-Step $caseS27j @()
Test-Installed $run '11 (step 27 j) (install with the python of this PC)'
$py27j = Join-Path $TempRoot 'py27j\python.cmd'
Set-Step27Stub $caseS27j 0 $py27j
$before = Get-Snapshot $caseS27j @('setup/logs/')
$held = Lock-File (Get-Disk $caseS27j 'tools/litany/team_check.py')
try { $run = Invoke-Step $caseS27j @('-PythonExe', $py27j) } finally { $held.Dispose() }
Check "11 (step 27 j): no Python, step 27 puts one, a target held - step 27 ran, then FAILED: nothing installed - 1 file(s) cannot be written (code $($run.Code), runs $(Get-Step27Runs $caseS27j), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed - 1 file(s) cannot be written*') -and $run.End.Contains('tools/litany/team_check.py') -and ((Get-Step27Runs $caseS27j) -eq 1) -and ($run.Log -match ('(?m)^Python \d+\.\d+ - ' + [regex]::Escape($py27j) + '$')))
Test-NothingWritten $caseS27j $before '11 (step 27 j)' @('setup/logs/')
Set-Mutant $caseS27h 'Python before the install file and the plan' @('  $manifest = Read-LitManifest', '  $manifest = Read-LitManifest; Find-LitPython', '  Find-LitPython', '  # Find-LitPython moved up')
$run = Invoke-Step $caseS27h @('-PythonExe', (Join-Path $TempRoot 'py27h\python.cmd'))
Check "11 (step 27 h, proof): with Python looked for right after the payload check step 27 runs before the damaged install file is refused (runs $(Get-Step27Runs $caseS27h))" ((Get-Step27Runs $caseS27h) -ge 1)
"   step 27 cases: $([int]$watch27.Elapsed.TotalSeconds) s"

"== 12. No .git; no git + an edit + a new build"
$caseH = New-Case 'case12_nogit' $false
$run = Invoke-Step $caseH @()
Test-Installed $run '12 without .git'
$stateH = Read-Install $caseH
Check '12: exclude_added false, the log says the exclude is skipped, no .git made' ($stateH -and ($stateH.exclude_added -eq $false) -and ($run.Log -match 'Exclude: skipped') -and (-not (Test-Path -LiteralPath (Join-Path $caseH '.git'))))
$litanyH = Get-Disk $caseH $litanyTarget
Set-TextCrlf $litanyH ((Get-TextLf $litanyH) + "AUTHOR EDIT H`n")
$payloadH = Get-TextLf (Get-Disk (Join-Path $caseH 'setup\litany') $litanyMd)
Update-Build $caseH @{ $litanyMd = ("BUILD EDIT H`n" + $payloadH) } @()
$before = Get-Snapshot $caseH @('setup/logs/')
$run = Invoke-Step $caseH @('-GitExe', (Join-Path $TempRoot 'nope\git.exe'))
Check "12: no git, an edit, a new build - exit 1, nothing installed, litany.md blocked (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed*') -and $run.End.Contains('.claude/rules/litany.md (blocked)') -and ($run.Log -match 'git not found - nothing to merge with'))
Test-NothingWritten $caseH $before '12 (no git)' @('setup/logs/')

"== 14. Files dropped from the build"
$caseI = New-Case 'case14_dropped' $true
$run = Invoke-Step $caseI @()
Test-Installed $run '14 (install)'
$editedI = Get-Disk $caseI 'docs/litany/ADR-0005-agent-team.md'
$editedText = (Get-TextLf $editedI) + "AUTHOR NOTE I`n"
Set-TextCrlf $editedI $editedText
Update-Build $caseI @{} @('docs/prestart-litany.md', 'docs/ADR-0005-agent-team.md')
$run = Invoke-Step $caseI @()
Test-Installed $run '14'
$stateI = Read-Install $caseI
Check '14: the unedited dropped file is removed with its base' ((-not [IO.File]::Exists((Get-Disk $caseI 'docs/litany/prestart-litany.md'))) -and (-not [IO.File]::Exists((Get-Disk $caseI '.claude/litany-base/docs/prestart-litany.md.base'))) -and ($run.Log -match 'docs/litany/prestart-litany\.md -> delete'))
Check '14: the edited dropped file is left with the edit, its base removed, a log line' (((Get-TextLf $editedI) -ceq $editedText) -and (-not [IO.File]::Exists((Get-Disk $caseI '.claude/litany-base/docs/ADR-0005-agent-team.md.base'))) -and ($run.Log -match 'docs/litany/ADR-0005-agent-team\.md -> leave') -and ($run.Log -match 'Left in place .*docs/litany/ADR-0005-agent-team\.md'))
Check '14: litany-install.json no longer lists either of them' ($stateI -and (-not (Get-Entry $stateI 'docs/litany/prestart-litany.md')) -and (-not (Get-Entry $stateI 'docs/litany/ADR-0005-agent-team.md')) -and (@($stateI.files).Count -eq (@((Read-Manifest $caseI).files | Where-Object { $null -ne $_.target }).Count + 1)))


# A payload file put back with its manifest entry (a later build lists it again), a new "built".
function Restore-Build {
  param([string]$CaseDir, [string]$PayloadPath, [byte[]]$PayloadBytes, $ManifestItem)
  $payloadDir = Join-Path $CaseDir 'setup\litany'
  [IO.File]::WriteAllBytes((Get-Disk $payloadDir $PayloadPath), $PayloadBytes)
  $manifest = Read-Manifest $CaseDir
  $manifest.files = @($manifest.files) + @($ManifestItem)
  $script:Built++
  $manifest.built = '2099-01-01T00:00:{0:D2}Z' -f $script:Built
  [IO.File]::WriteAllBytes((Join-Path $payloadDir 'MANIFEST.json'), $Utf8.GetBytes((ConvertTo-Json -InputObject $manifest -Depth 8)))
}
function Get-Backups { param([string]$CaseDir, [string]$TargetRel) return ,@((Read-Install $CaseDir).backups | Where-Object { $_ -and ($_.target -eq $TargetRel) }) }
$prestartTarget = 'docs/litany/prestart-litany.md'
$prestartMd = 'docs/prestart-litany.md'

"== 15. A linked worktree (git worktree add): the shared exclude is not written; its main tree as the source tree"
$mainW = Join-Path $TempRoot 'case15_main'
[void][IO.Directory]::CreateDirectory($mainW)
[void](Invoke-Git @('-C', $mainW, 'init', '-q'))
[void](Invoke-Git @('-C', $mainW, '-c', 'user.name=litany-test', '-c', 'user.email=litany-test@example.invalid', 'commit', '-q', '--allow-empty', '-m', 'init'))
$caseW = Join-Path $TempRoot 'case15_worktree'
$wtCode = Invoke-Git @('-C', $mainW, 'worktree', 'add', '-q', '-b', 'litany-wt', $caseW)
Check "15: git worktree add made a linked worktree (exit $wtCode, .git of the worktree is a file)" (($wtCode -eq 0) -and [IO.File]::Exists((Join-Path $caseW '.git')))
Add-CaseFiles $caseW $false
$mainExclude = Join-Path $mainW '.git\info\exclude'
$mainExcludeHash = if ([IO.File]::Exists($mainExclude)) { Get-RawHash ([IO.File]::ReadAllBytes($mainExclude)) } else { 'none' }
$run = Invoke-Step $caseW @()
Test-Installed $run '15 (item 1, in the worktree)'
$excludeNow = if ([IO.File]::Exists($mainExclude)) { Get-RawHash ([IO.File]::ReadAllBytes($mainExclude)) } else { 'none' }
Check '15 (item 1): the shared .git\info\exclude of the main repo is byte for byte as before' ($excludeNow -eq $mainExcludeHash)
Check '15 (item 1): the log says linked worktree ... not written ...; exclude_added false' ($run.Log.Contains('linked worktree: .git/info/exclude is shared by all worktrees - not written; keep .claude/, .codex/, docs/litany/, tools/litany/ out of commits by hand') -and ((Read-Install $caseW).exclude_added -eq $false))
$run = Invoke-Step $caseW @('-Undo')
$excludeNow = if ([IO.File]::Exists($mainExclude)) { Get-RawHash ([IO.File]::ReadAllBytes($mainExclude)) } else { 'none' }
Check "15: -Undo in the worktree - UNDO FINISHED, the shared exclude untouched (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*') -and ($excludeNow -eq $mainExcludeHash))
Set-TextCrlf (Join-Path $mainW 'tools\litany\clone_build.py') "print('generator')`n"
$before = Get-Snapshot $caseW @('setup/logs/')
$run = Invoke-Step $caseW @('-Force')
Check "15 (item 1): the main tree has tools\litany\clone_build.py - exit 1, FAILED: a worktree of the layer owner's source tree, also with -Force (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 24 FAILED: this is a worktree of the layer owner's source tree*"))
Test-NothingWritten $caseW $before '15 (the main tree is the source)' @('setup/logs/')

"== 16. -Undo leaves .git\info\exclude alone when this install did not write the block"
$caseX = New-Case 'case16_noblock' $true
$run = Invoke-Step $caseX @('-GitExe', (Join-Path $TempRoot 'nope\git.exe'))
Test-Installed $run '16 (install without git)'
$excludeX = Join-Path $caseX '.git\info\exclude'
[IO.File]::AppendAllText($excludeX, "# >>> litany layer (setup 24) >>>`n/.claude/`n/.codex/`n/docs/litany/`n/tools/litany/`n# <<< litany layer (setup 24) <<<`n")
$excludeXHash = Get-RawHash ([IO.File]::ReadAllBytes($excludeX))
$run = Invoke-Step $caseX @('-Undo')
Check "16 (item 1): exclude_added false - -Undo FINISHED, a block of that name in .git\info\exclude stays (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*') -and ((Get-RawHash ([IO.File]::ReadAllBytes($excludeX))) -eq $excludeXHash) -and ($run.Log -match 'exclude_added false'))

"== 17. A file from before, edited, then dropped from the build: its backup record goes, -Undo keeps the edit"
$caseL = New-Case 'case17_leave' $true
Set-TextCrlf (Get-Disk $caseL $prestartTarget) "FOREIGN BEFORE`n"
$run = Invoke-Step $caseL @('-Force')
Test-Installed $run '17 (install with -Force)'
Check '17: backups[] has the file from before' ((Get-Backups $caseL $prestartTarget).Count -eq 1)
$editedL = (Get-TextLf (Get-Disk $caseL $prestartTarget)) + "AUTHOR EDIT L`n"
Set-TextCrlf (Get-Disk $caseL $prestartTarget) $editedL
Update-Build $caseL @{} @($prestartMd)
$run = Invoke-Step $caseL @()
Test-Installed $run '17 (dropped, edited - leave)'
Check '17 (item 3): leave drops the backup record of that file (a log line), the file keeps the edit' (((Get-Backups $caseL $prestartTarget).Count -eq 0) -and ($run.Log -match 'Backup record dropped .*docs/litany/prestart-litany\.md') -and ((Get-TextLf (Get-Disk $caseL $prestartTarget)) -ceq $editedL))
$run = Invoke-Step $caseL @('-Undo')
Check "17 (item 3): -Undo does not put the old file over the edited one (code $($run.Code))" (($run.Code -eq 0) -and ((Get-TextLf (Get-Disk $caseL $prestartTarget)) -ceq $editedL))

"== 18. Two files from before on the same place: only the earliest is recorded"
$caseJ = New-Case 'case18_earliest' $true
$origItem = @((Read-Manifest $caseJ).files | Where-Object { $_.path -eq $prestartMd })[0]
$origPayload = [IO.File]::ReadAllBytes((Get-Disk (Join-Path $caseJ 'setup\litany') $prestartMd))
$firstBytes = $Utf8.GetBytes("FOREIGN ONE`r`n")
[void][IO.Directory]::CreateDirectory((Split-Path (Get-Disk $caseJ $prestartTarget)))
[IO.File]::WriteAllBytes((Get-Disk $caseJ $prestartTarget), $firstBytes)
$run = Invoke-Step $caseJ @('-Force')
Test-Installed $run '18 (install with -Force)'
$firstRecord = @(Get-Backups $caseJ $prestartTarget)
$firstBackup = if ($firstRecord.Count -eq 1) { $firstRecord[0].backup } else { '' }
Update-Build $caseJ @{} @($prestartMd)
$run = Invoke-Step $caseJ @()
Test-Installed $run '18 (dropped, unedited - delete)'
Check '18: the dropped file is deleted, its backup record stays' ((-not [IO.File]::Exists((Get-Disk $caseJ $prestartTarget))) -and ((Get-Backups $caseJ $prestartTarget).Count -eq 1))
Set-TextCrlf (Get-Disk $caseJ $prestartTarget) "AUTHOR TWO`n"
Restore-Build $caseJ $prestartMd $origPayload $origItem
$run = Invoke-Step $caseJ @('-Force')
Test-Installed $run '18 (listed again, -Force over the second file)'
$records = @(Get-Backups $caseJ $prestartTarget)
Check '18 (item 3): no second record for the same place - one record, the earliest; a log line' (($records.Count -eq 1) -and $firstBackup -and ($records[0].backup -eq $firstBackup) -and ($run.Log -match 'an earlier copy of docs/litany/prestart-litany\.md is recorded'))
$run = Invoke-Step $caseJ @('-Undo')
Check "18: -Undo returns the earliest file byte for byte (code $($run.Code))" (($run.Code -eq 0) -and ((Get-RawHash ([IO.File]::ReadAllBytes((Get-Disk $caseJ $prestartTarget)))) -eq (Get-RawHash $firstBytes)))

"== 19. -Undo never writes a backup over a file of the author"
$caseK = New-Case 'case19_undo_over' $true
$foreignK = $Utf8.GetBytes("FOREIGN K`r`n")
[void][IO.Directory]::CreateDirectory((Split-Path (Get-Disk $caseK $prestartTarget)))
[IO.File]::WriteAllBytes((Get-Disk $caseK $prestartTarget), $foreignK)
$run = Invoke-Step $caseK @('-Force')
Test-Installed $run '19 (install with -Force)'
Update-Build $caseK @{} @($prestartMd)
$run = Invoke-Step $caseK @()
Test-Installed $run '19 (dropped - delete)'
Set-TextCrlf (Get-Disk $caseK $prestartTarget) "AUTHOR K`n"
$run = Invoke-Step $caseK @('-Undo')
$undoK = @(Get-ChildItem -LiteralPath (Join-Path $caseK 'backup\litany') -Directory -Filter 'undo_*' -ErrorAction SilentlyContinue)
$movedK = if ($undoK.Count -eq 1) { Get-Disk $undoK[0].FullName $prestartTarget } else { '' }
Check "19 (item 3): -Undo moves the author's file on that place to backup\litany\undo_* first, then returns the old file (code $($run.Code))" (($run.Code -eq 0) -and ((Get-RawHash ([IO.File]::ReadAllBytes((Get-Disk $caseK $prestartTarget)))) -eq (Get-RawHash $foreignK)) -and $movedK -and [IO.File]::Exists($movedK) -and ((Get-TextLf $movedK) -ceq "AUTHOR K`n"))

"== 20. A target or .git\info\exclude that cannot be written: nothing written"
$caseM = New-Case 'case20_locked' $true
$run = Invoke-Step $caseM @()
Test-Installed $run '20 (install)'
$payM = Get-TextLf (Get-Disk (Join-Path $caseM 'setup\litany') $litanyMd)
Update-Build $caseM @{ $litanyMd = ("LOCK TEST`n" + $payM) } @()
$before = Get-Snapshot $caseM @('setup/logs/')
$held = Lock-File (Get-Disk $caseM 'tools/litany/team_check.py')
try { $run = Invoke-Step $caseM @() } finally { $held.Dispose() }
Check "20 (item 4): a target held by another program - exit 1, nothing installed, cannot be written, names it (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed - 1 file(s) cannot be written*') -and $run.End.Contains('tools/litany/team_check.py'))
Test-NothingWritten $caseM $before '20 (a target held)' @('setup/logs/')
$held = Lock-File (Join-Path $caseM '.git\info\exclude')
try { $run = Invoke-Step $caseM @() } finally { $held.Dispose() }
Check "20 (item 4): .git\info\exclude held - exit 1, nothing installed, names it (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed*') -and $run.End.Contains('.git/info/exclude'))
Test-NothingWritten $caseM $before '20 (exclude held)' @('setup/logs/')
$run = Invoke-Step $caseM @()
Test-Installed $run '20 (released)'
Check '20: after the release the new build is in' ((Get-TextLf (Get-Disk $caseM $litanyTarget)).StartsWith('LOCK TEST'))

"== 21. A break in the middle of the writes: the install file is already there, -Undo works"
$caseN = New-Case 'case21_break' $true
$foreignN = $Utf8.GetBytes("FOREIGN TEAM CHECK`r`n")
[void][IO.Directory]::CreateDirectory((Split-Path (Get-Disk $caseN 'tools/litany/team_check.py')))
[IO.File]::WriteAllBytes((Get-Disk $caseN 'tools/litany/team_check.py'), $foreignN)
Set-TextCrlf (Join-Path $caseN 'docs\litany') "a file where the folder docs\litany has to be`n"
$run = Invoke-Step $caseN @('-Force')
$stateN = Read-Install $caseN
$teamSha = @((Read-Manifest $caseN).files | Where-Object { $_.path -eq 'tools/team_check.py' })[0].sha256
Check "21 (item 4): docs\litany is a file - exit 1, FAILED in the middle; the .claude files are written (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED:*') -and [IO.File]::Exists((Get-Disk $caseN $litanyTarget)))
Check '21 (item 4): litany-install.json was written before the files - planned hashes, the record of the file from before' ($stateN -and ((Get-Entry $stateN 'tools/litany/team_check.py').installed_sha256 -eq $teamSha) -and ((Get-Backups $caseN 'tools/litany/team_check.py').Count -eq 1) -and ((Get-Entry $stateN $litanyTarget).installed_sha256 -eq (Get-LfHash (Get-Disk $caseN $litanyTarget))))
$run = Invoke-Step $caseN @('-Undo')
$undoN = @(Get-ChildItem -LiteralPath (Join-Path $caseN 'backup\litany') -Directory -Filter 'undo_*' -ErrorAction SilentlyContinue)
$movedN = if ($undoN.Count -eq 1) { Get-Disk $undoN[0].FullName 'tools/litany/team_check.py' } else { '' }
Check "21 (item 4): -Undo after the break - FINISHED, the written files removed, the unwritten target (foreign text) to undo_*, the file from before back byte for byte (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*') -and (-not [IO.File]::Exists((Get-Disk $caseN $litanyTarget))) -and ((Get-RawHash ([IO.File]::ReadAllBytes((Get-Disk $caseN 'tools/litany/team_check.py')))) -eq (Get-RawHash $foreignN)) -and $movedN -and [IO.File]::Exists($movedN) -and [IO.File]::Exists((Join-Path $caseN 'docs\litany')))

"== 22. An installed file deleted by the author: an edit for the three-way decision"
$caseO = New-Case 'case22_deleted' $true
$run = Invoke-Step $caseO @()
Test-Installed $run '22 (install)'
$litO = Get-Disk $caseO $litanyTarget
[IO.File]::Delete($litO)
$installedO = (Get-Entry (Read-Install $caseO) $litanyTarget).installed_sha256
$prestartText = Get-TextLf (Get-Disk (Join-Path $caseO 'setup\litany') $prestartMd)
Update-Build $caseO @{ $prestartMd = ($prestartText + "BUILD CHANGE O`n") } @()
$run = Invoke-Step $caseO @()
Test-Installed $run '22 (a new build, the deleted file unchanged in it)'
$entryO = Get-Entry (Read-Install $caseO) $litanyTarget
Check '22 (item 5): deleted here, unchanged in the new build - keep: not put back, the entry stays with its installed_sha256' ((-not [IO.File]::Exists($litO)) -and ($run.Log -match '\.claude/rules/litany\.md -> keep \(deleted here') -and $entryO -and ($entryO.installed_sha256 -eq $installedO))
$payO = (Get-TextLf (Get-Disk (Join-Path $caseO 'setup\litany') $litanyMd)) + "BUILD CHANGE O2`n"
Update-Build $caseO @{ $litanyMd = $payO } @()
$before = Get-Snapshot $caseO @('setup/logs/')
$run = Invoke-Step $caseO @()
Check "22 (item 5): deleted here, changed in the new build - exit 1, nothing installed, named as a conflict (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed*') -and $run.End.Contains('.claude/rules/litany.md (conflict, deleted here)') -and ($run.Log -match 'deleted here, changed in the new build'))
Test-NothingWritten $caseO $before '22 (deleted, changed)' @('setup/logs/')
$run = Invoke-Step $caseO @('-Force')
Test-Installed $run '22 (-Force)'
Check '22 (item 5): with -Force the new version is put' ((Get-TextLf $litO) -ceq $payO.Replace($Placeholder, $caseO))

"== 24. A damaged .claude\litany-install.json (review 3): refused in every mode, nothing changed, a file outside stays"
$caseS = New-Case 'case24_state' $false
$run = Invoke-Step $caseS @()
Test-Installed $run '24 (install)'
$litanyS = Get-Disk $caseS $litanyTarget
Set-TextCrlf $litanyS ((Get-TextLf $litanyS) + "AUTHOR EDIT S`n")
$editedS = Get-TextLf $litanyS
$stateFileS = Join-Path $caseS '.claude\litany-install.json'
$stateJsonS = $Utf8.GetString([IO.File]::ReadAllBytes($stateFileS)).TrimStart([char]0xFEFF)
$outsideS = Join-Path $TempRoot 'case24_outside.txt'
Set-TextCrlf $outsideS "OUTSIDE THE PROJECT`n"
$outsideSha = Get-LfHash $outsideS
$addOutside = { param($st) $st.files = @($st.files) + @(New-StateEntry '../case24_outside.txt' 'claude/rules/outside.md' 'rules' $outsideSha $null) }
$litanyGenerated = { param($st) foreach ($one in @($st.files)) { if ($one.target -eq '.claude/rules/litany.md') { $one.kind = 'generated'; $one.path = $null; $one.base = $null } } }
$damagedStates = @(
  @{ Name = 'a target ../case24_outside.txt'; Modes = @('', '-Propose', '-Undo'); Problem = "files: target '../case24_outside.txt' is not a path inside"; Change = $addOutside },
  @{ Name = 'a backup copy outside backup/litany/'; Modes = @('', '-Propose', '-Undo'); Problem = "backups: .claude/rules/litany.md has a copy 'setup/litany/README.md' outside backup/litany/"
    Change = { param($st) $st.backups = @([pscustomobject][ordered]@{ target = '.claude/rules/litany.md'; backup = 'setup/litany/README.md' }) } },
  @{ Name = 'kind generated on another target'; Modes = @('-Undo'); Problem = "files: .claude/rules/litany.md has kind 'generated' (only docs/litany/module-map.md is generated"; Change = $litanyGenerated },
  @{ Name = 'the module map not generated'; Modes = @('-Undo'); Problem = "files: docs/litany/module-map.md has kind 'rules' (only docs/litany/module-map.md is generated"
    Change = { param($st) foreach ($one in @($st.files)) { if ($one.target -eq 'docs/litany/module-map.md') { $one.kind = 'rules'; $one.path = 'docs/module-map.md' } } } },
  @{ Name = 'format 2'; Modes = @('-Undo'); Problem = "format '2', 1 expected"; Change = { param($st) $st.format = 2 } },
  @{ Name = 'a target twice'; Modes = @('-Undo'); Problem = 'is listed twice'; Change = { param($st) $st.files = @($st.files) + @(@($st.files)[0]) } },
  @{ Name = 'a target outside the four folders'; Modes = @('-Undo'); Problem = "files: target 'setup/24_litany.ps1' is not a path inside"
    Change = { param($st) foreach ($one in @($st.files)) { if ($one.target -eq '.claude/rules/litany.md') { $one.target = 'setup/24_litany.ps1' } } } },
  @{ Name = 'a payload path ../x.md'; Modes = @('-Undo'); Problem = "files: .claude/rules/litany.md has a payload path '../x.md'"
    Change = { param($st) foreach ($one in @($st.files)) { if ($one.target -eq '.claude/rules/litany.md') { $one.path = '../x.md' } } } },
  @{ Name = 'a base outside .claude/litany-base/'; Modes = @('-Undo'); Problem = "files: .claude/rules/litany.md has a base 'backup/litany/x.base' outside .claude/litany-base/"
    Change = { param($st) foreach ($one in @($st.files)) { if ($one.target -eq '.claude/rules/litany.md') { $one.base = 'backup/litany/x.base' } } } },
  @{ Name = 'a backup target outside'; Modes = @('-Undo'); Problem = "backups: target '../case24_outside.txt' is not a path inside"
    Change = { param($st) $st.backups = @([pscustomobject][ordered]@{ target = '../case24_outside.txt'; backup = 'backup/litany/1/x.txt' }) } },
  @{ Name = 'not a JSON object'; Modes = @('-Undo'); Problem = 'not a JSON object'; Change = $null }
)
foreach ($bad in $damagedStates) {
  if ($bad.Change) { Set-State $caseS $stateJsonS $bad.Change } else { [IO.File]::WriteAllBytes($stateFileS, $Utf8.GetBytes("[]`r`n")) }
  foreach ($mode in $bad.Modes) {
    $before = Get-Snapshot $caseS @('setup/logs/')
    $run = Invoke-Step $caseS @($mode | Where-Object { $_ })
    $modeName = if ($mode) { $mode } else { 'install' }
    Check "24 (review 3): $($bad.Name), $modeName - exit 1, FAILED: .claude\litany-install.json is damaged: $($bad.Problem)... - nothing was changed (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24*FAILED: .claude\litany-install.json is damaged: *nothing was changed*') -and $run.End.Contains($bad.Problem))
    Test-NothingWritten $caseS $before "24 ($($bad.Name), $modeName)" @('setup/logs/')
  }
}
Check '24 (review 3): the file outside the project is intact' ((Get-LfHash $outsideS) -eq $outsideSha)
Set-Mutant $caseS 'state checks' @('  $problems = Get-LitStateProblems $data', '  $problems = @()')
Set-State $caseS $stateJsonS { param($st) & $addOutside $st; & $litanyGenerated $st }
$run = Invoke-Step $caseS @('-Undo')
Check "24 (review 3, proof): without the checks -Undo deletes the file outside the project (code $($run.Code))" (-not [IO.File]::Exists($outsideS))
$undoS = @(Get-ChildItem -LiteralPath (Join-Path $caseS 'backup\litany') -Directory -Filter 'undo_*' -ErrorAction SilentlyContinue)
Check '24 (review 3): even then the edited file marked generated is moved to undo_*, not deleted unchecked (only the module map is)' (($undoS.Count -eq 1) -and ((Get-TextLf (Get-Disk $undoS[0].FullName $litanyTarget)) -ceq $editedS))

"== 25. Links on the way (review 3), the folders an undo leaves (review 4)"
# Junctions in .claude and in .claude\litany-base, empty folders of the author: what the step must leave alone.
function Add-LinkFixture {
  param([string]$CaseDir, [string]$Tag)
  $fixture = @{ MineClaude = (Join-Path $CaseDir '.claude\mine_empty'); MineTools = (Join-Path $CaseDir 'tools\litany\mine_empty')
    Out2 = (Join-Path $TempRoot "${Tag}_out2"); Out3 = (Join-Path $TempRoot "${Tag}_out3"); Out5 = (Join-Path $TempRoot "${Tag}_out5")
    Link2 = (Join-Path $CaseDir '.claude\lnk'); Link3 = (Join-Path $CaseDir '.claude\litany-base\lnk'); Link5 = (Join-Path $CaseDir '.claude\litany-base\elink') }
  [void][IO.Directory]::CreateDirectory($fixture.MineClaude)
  [void][IO.Directory]::CreateDirectory($fixture.MineTools)
  Set-TextCrlf (Join-Path $fixture.Out2 'keep.txt') "keep`n"
  [void][IO.Directory]::CreateDirectory((Join-Path $fixture.Out2 'sub'))
  Set-TextCrlf (Join-Path $fixture.Out3 'keep.md.base') "keep`n"
  [void][IO.Directory]::CreateDirectory((Join-Path $fixture.Out3 'sub'))
  New-Link $fixture.Link2 $fixture.Out2
  New-Link $fixture.Link3 $fixture.Out3
  New-Link $fixture.Link5 $fixture.Out5
  return $fixture
}
$caseQ = New-Case 'case25_links' $false
$run = Invoke-Step $caseQ @()
Test-Installed $run '25 (install)'
$docsQ = Join-Path $caseQ 'docs\litany'
$outDocs = Join-Path $TempRoot 'case25_docs_outside'
[IO.Directory]::Move($docsQ, $outDocs)
New-Link $docsQ $outDocs
$outBefore = Get-Snapshot $outDocs @()
$before = Get-Snapshot $caseQ @('setup/logs/')
$run = Invoke-Step $caseQ @('-Undo')
Check "25 (review 3): docs\litany is a junction - -Undo exit 1, UNDO FAILED: nothing was undone, nothing was changed - docs/litany named as a link (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 UNDO FAILED: nothing was undone, nothing was changed - the folder docs/litany on the way to docs/litany/* is a junction or a symbolic link*'))
Test-NothingWritten $caseQ $before '25 (-Undo through a link)' @('setup/logs/')
Check "25 (review 3): the files behind the link are all there ($($outBefore.Count))" (($outBefore.Count -gt 0) -and ((Compare-Snapshot $outBefore (Get-Snapshot $outDocs @())).Count -eq 0))
Update-Build $caseQ @{} @($prestartMd)
$before = Get-Snapshot $caseQ @('setup/logs/')
$run = Invoke-Step $caseQ @()
Check "25 (review 3): a dropped file behind the link - install exit 1, FAILED: nothing installed - docs/litany named as a link (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed - the folder docs/litany on the way to docs/litany/* is a junction or a symbolic link*'))
Test-NothingWritten $caseQ $before '25 (install through a link)' @('setup/logs/')
Check '25 (review 3): the dropped file behind the link is still there' ((Compare-Snapshot $outBefore (Get-Snapshot $outDocs @())).Count -eq 0)
Remove-Link $docsQ
[IO.Directory]::Move($outDocs, $docsQ)
$run = Invoke-Step $caseQ @()
Test-Installed $run '25 (a plain folder again, the dropped file removed)'
$fixQ = Add-LinkFixture $caseQ 'case25'
$run = Invoke-Step $caseQ @()
Test-Installed $run '25 (install with links in .claude\litany-base)'
Check '25 (review 4): the install leaves the links in .claude\litany-base and what is behind them (a file, an empty folder; a link to an empty folder)' ((Test-Link $fixQ.Link3) -and (Test-Link $fixQ.Link5) -and [IO.File]::Exists((Join-Path $fixQ.Out3 'keep.md.base')) -and [IO.Directory]::Exists((Join-Path $fixQ.Out3 'sub')) -and [IO.Directory]::Exists($fixQ.Out5))
$run = Invoke-Step $caseQ @('-Undo')
Check "25 (review 4): -Undo with links - exit 0, UNDO FINISHED (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*'))
Check '25 (review 4): .claude\litany-base is gone, behind its links all stays (keep.md.base, sub, the empty folder)' ((-not [IO.Directory]::Exists((Join-Path $caseQ '.claude\litany-base'))) -and [IO.File]::Exists((Join-Path $fixQ.Out3 'keep.md.base')) -and [IO.Directory]::Exists((Join-Path $fixQ.Out3 'sub')) -and [IO.Directory]::Exists($fixQ.Out5))
Check '25 (review 4): the junction .claude\lnk stays, behind it keep.txt and the empty sub stay' ((Test-Link $fixQ.Link2) -and [IO.File]::Exists((Join-Path $fixQ.Out2 'keep.txt')) -and [IO.Directory]::Exists((Join-Path $fixQ.Out2 'sub')))
Check '25 (review 4): empty folders the undo did not empty stay (.claude\mine_empty, tools\litany\mine_empty)' ([IO.Directory]::Exists($fixQ.MineClaude) -and [IO.Directory]::Exists($fixQ.MineTools))
Check '25 (review 4): docs\litany (emptied by the undo) is removed up to the layer root, docs above it stays' ((-not [IO.Directory]::Exists($docsQ)) -and [IO.Directory]::Exists((Join-Path $caseQ 'docs')))
"   The proofs on a step copy with the fix taken back"
$caseR = New-Case 'case25m_links' $false
$run = Invoke-Step $caseR @()
Test-Installed $run '25m (install)'
$docsR = Join-Path $caseR 'docs\litany'
$outDocsR = Join-Path $TempRoot 'case25m_docs_outside'
[IO.Directory]::Move($docsR, $outDocsR)
New-Link $docsR $outDocsR
$outBeforeR = Get-Snapshot $outDocsR @()
Set-Mutant $caseR 'links on the way' @('    $link = Get-LitLinkFolder $rel', '    $link = $null')
$run = Invoke-Step $caseR @('-Undo')
Check "25 (review 3, proof): without the link check -Undo deletes the files behind the link (code $($run.Code))" ((Compare-Snapshot $outBeforeR (Get-Snapshot $outDocsR @())).Count -gt 0)
Remove-Link $docsR
Restore-Step $caseR
$run = Invoke-Step $caseR @()
Test-Installed $run '25m (installed again)'
$fixR = Add-LinkFixture $caseR 'case25m'
Set-Mutant $caseR 'Remove-LitEmptyDirs enters links' @('  if ((-not [IO.Directory]::Exists($Folder)) -or (Test-LitLink $Folder)) { return }', '  if (-not [IO.Directory]::Exists($Folder)) { return }')
$run = Invoke-Step $caseR @()
Check '25 (review 4, proof): Remove-LitEmptyDirs entering links - the install removes the empty folder behind a link or the link to an empty folder' ((-not [IO.Directory]::Exists((Join-Path $fixR.Out3 'sub'))) -or (-not (Test-Link $fixR.Link5)))
[void][IO.Directory]::CreateDirectory((Join-Path $fixR.Out3 'sub'))
if (-not (Test-Link $fixR.Link5)) { New-Link $fixR.Link5 $fixR.Out5 }
Set-Mutant $caseR 'whole delete of .claude\litany-base' @('  Remove-LitTree $BaseRoot', '  if ([IO.Directory]::Exists($BaseRoot)) { [IO.Directory]::Delete($BaseRoot, $true) }')
$run = Invoke-Step $caseR @('-Undo')
Check "25 (review 4, proof): [IO.Directory]::Delete(.claude\litany-base, true) with a junction inside - the undo fails (code $($run.Code), end '$($run.End)')" (-not (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 UNDO FINISHED*')))
Check '25 (review 4): that delete removed the links, not what is behind them' ([IO.File]::Exists((Join-Path $fixR.Out3 'keep.md.base')) -and [IO.Directory]::Exists($fixR.Out5))
Set-Mutant $caseR 'the undo cleans the whole layer folders' @('  Remove-LitCleared $cleared.ToArray()', '  foreach ($layer in $LayerRoots) { Remove-LitEmptyDirs (Get-LitDisk $layer) }', '  if ((-not [IO.Directory]::Exists($Folder)) -or (Test-LitLink $Folder)) { return }', '  if (-not [IO.Directory]::Exists($Folder)) { return }')
$run = Invoke-Step $caseR @('-Undo')
Check "25 (review 4, proof): the old cleanup removes the empty folders of the author and the empty folder behind .claude\lnk (code $($run.Code))" ((-not [IO.Directory]::Exists($fixR.MineClaude)) -and (-not [IO.Directory]::Exists($fixR.MineTools)) -and (-not [IO.Directory]::Exists((Join-Path $fixR.Out2 'sub'))))

"== 26. -Propose: the proofs for the text scan, the root put back first, the file types, changes.diff (reviews 5, 6, 8)"
$caseP = New-Case 'case26_propose' $true
$run = Invoke-Step $caseP @()
Test-Installed $run '26 (install)'
$litanyP = Get-Disk $caseP $litanyTarget
Set-TextCrlf $litanyP ((Get-TextLf $litanyP) + "AUTHOR P: $caseP\docs`n")
$secretP = '.claude/rules/p_secret.md'
Set-TextCrlf (Get-Disk $caseP $secretP) ("# p`n`n" + 'pass' + 'word: ' + 'Swordfish42xyz' + "`n")
$templateP = '.claude/rules/p_template.md'
Set-TextCrlf (Get-Disk $caseP $templateP) ((@('# templates are not secrets', '', 'token: <your-token-here>', 'password: {{PASSWORD}}', 'api_key = ${API_KEY_VALUE}', 'secret: %SECRET_VALUE%', 'items.sort(key=str.lower)', 'token = self.next_token') -join "`n") + "`n")
$ownP = @('.claude/rules/memory.md', '.claude/private_words.txt', 'docs/litany/BACKLOG.md', 'docs/litany/HANDOFF.md', 'docs/litany/memory/fact.md')
foreach ($rel in $ownP) { Set-TextCrlf (Get-Disk $caseP $rel) "of this copy only`n" }
$teamP = Get-Disk $caseP 'docs/litany/TEAM.md'
Set-TextCrlf $teamP ((Get-TextLf $teamP) + 'gh' + 'p_' + ('Gh7' * 8) + "`n")
$teamLine = (Get-TextLf $teamP).TrimEnd("`n").Split("`n").Count
$runP = '.claude/rules/p_run.cmd'
Set-TextCrlf (Get-Disk $caseP $runP) "@echo a script`n"
foreach ($spySet in $spyConfig) { [void](Invoke-Git @('-C', $caseP, 'config', $spySet[0], $spySet[1])) }
$propP = Join-Path $caseP 'setup\litany\proposals'
# The properties of a -Propose run of case 26: $true when each holds.
function Get-ProposeFacts {
  param($StepRun)
  $diffFile = Join-Path $propP 'changes.diff'
  $diffBody = if ([IO.File]::Exists($diffFile)) { Get-TextLf $diffFile } else { '' }
  return @{
    SecretKept = (-not [IO.File]::Exists((Join-Path $propP 'files\claude\rules\p_secret.md'))) -and ($StepRun.Log -match '(?m)^not proposed: \.claude/rules/p_secret\.md \(a secret in the text: a key, token or password assignment, line 3\)$')
    TeamKept = (-not [IO.File]::Exists((Join-Path $propP 'files\docs\TEAM.md'))) -and ($StepRun.Log -match ('(?m)^not proposed: docs/litany/TEAM\.md \(a secret in the text: a GitHub token, line ' + $teamLine + '\)$'))
    TemplateIn = [IO.File]::Exists((Join-Path $propP 'files\claude\rules\p_template.md'))
    LitanyIn = [IO.File]::Exists((Join-Path $propP 'files\claude\rules\litany.md'))
    OwnKept = (@($ownP | Where-Object { $StepRun.Log.Contains($_) -or [IO.File]::Exists((Join-Path $propP ('files\' + $_.Replace('.claude/', 'claude/').Replace('docs/litany/', 'docs/').Replace('/', '\')))) }).Count -eq 0)
    TypeKept = (-not [IO.File]::Exists((Join-Path $propP 'files\claude\rules\p_run.cmd'))) -and ($StepRun.Log -match '(?m)^not proposed: \.claude/rules/p_run\.cmd \(not a \.md, \.py, \.json file')
    PlainDiff = ($diffBody -match '(?m)^\+AUTHOR P: ') -and ($diffBody -notmatch 'EXTERNAL-DIFF-SPY|TEXTCONV-SPY')
  }
}
$run = Invoke-Step $caseP @('-Propose')
$facts = Get-ProposeFacts $run
Check "26: -Propose exit 0, FINISHED (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -like 'SETUP 24 FINISHED*'))
Check '26 (review 6): a new file with password: <value> is not proposed (line 3); a modified TEAM.md with a token is not proposed (its line)' ($facts.SecretKept -and $facts.TeamKept)
Check '26 (review 6): templates and code are not secrets - p_template.md is proposed; litany.md with the root under the temporary folder is proposed' ($facts.TemplateIn -and $facts.LitanyIn)
Check '26 (review 8): a new .cmd file is not proposed' $facts.TypeKept
Check '26 (review 5): changes.diff is the plain diff with diff.external and textconv set' $facts.PlainDiff
Check '26: the memory, the backlog, the hand-over and the personal words of this copy are not proposed and not named' $facts.OwnKept
Set-Mutant $caseP 'text scan, file types, plain diff' @('  $secret = Find-LitSecret (ConvertFrom-LitBytes (Get-LitProposed $content $RelPath)) $RelPath', '  $secret = $null',
  "'diff', '--no-index', '--no-ext-diff', '--no-textconv', '--no-color'", "'diff', '--no-index', '--no-color'",
  '      if ((-not $why) -and ($PayloadExtensions -notcontains', '      if ($false -and ($PayloadExtensions -notcontains',
  "  '.claude/rules/memory.md', '.claude/private_words.txt', 'docs/litany/BACKLOG.md', 'docs/litany/memory/**',", '  # nothing of one copy skipped')
$run = Invoke-Step $caseP @('-Propose')
$facts = Get-ProposeFacts $run
Check '26 (review 6, proof): without the text scan the secrets are proposed' ((-not $facts.SecretKept) -and (-not $facts.TeamKept))
Check '26 (proof): without the skip list the files of this copy are proposed' (-not $facts.OwnKept)
Check '26 (review 8, proof): without the type check the .cmd file is proposed' (-not $facts.TypeKept)
Check '26 (review 5, proof): without --no-ext-diff --no-textconv changes.diff is not the plain diff' (-not $facts.PlainDiff)
if ($caseP -match '^[A-Za-z]:\\Users\\') {
  Set-Mutant $caseP 'the scan before the root is put back' @('(ConvertFrom-LitBytes (Get-LitProposed $content $RelPath))', '(ConvertFrom-LitBytes $content)')
  $run = Invoke-Step $caseP @('-Propose')
  $facts = Get-ProposeFacts $run
  Check '26 (review 6, proof): a scan before the root is put back drops litany.md (the root under X:\Users is a profile path)' ((-not $facts.LitanyIn) -and ($run.Log -match '(?m)^not proposed: \.claude/rules/litany\.md \(a secret in the text: a user profile path'))
} else { Skip '26 (review 6, proof): a scan before the root is put back drops litany.md' 'the -TempRoot is not under X:\Users' }

"== 27. Child processes get a closed stdin (review 7)"
# Python is looked for after every refusal that does not need it (review of the invariants, finding 3): a clean case reaches it;
# the stand-in answers 3.9 after reading stdin - the step stops on 'too old' (no step 27 in the case).
$caseT = New-Case 'case27_stdin' $false
$realPython = (Get-Command python -CommandType Application | Select-Object -First 1).Source
$stdinPython = Join-Path $TempRoot 'stdin_python\python.cmd'
Set-TextCrlf $stdinPython ("@`"$realPython`" -c `"import sys; sys.stdin.read(); print('3.9')`"`n")
$run = Invoke-StepOpenStdin $caseT @('-PythonExe', $stdinPython) 40
Check "27 (review 7): a python that reads stdin, the stdin of the run open - the step does not wait, it stops on Python 3.9 too old (hung $($run.Hung), code $($run.Code), end '$($run.End)')" ((-not $run.Hung) -and ($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: Python 3.9 at * is too old*'))
Set-Mutant $caseT 'stdin of child processes' @('  $info.RedirectStandardInput = $true', '  # stdin not redirected', '  $proc.StandardInput.Close()', '  # stdin not closed')
$run = Invoke-StepOpenStdin $caseT @('-PythonExe', $stdinPython) 15
Check "27 (review 7, proof): without the closed stdin the run waits for input (hung $($run.Hung), then code $($run.Code))" $run.Hung

"== 28. Layer files tracked by git: a WARNING, not a refusal (review 10)"
$caseU = New-Case 'case28_tracked' $true
Set-TextCrlf (Get-Disk $caseU '.claude/notes.md') "my notes`n"
[void](Invoke-Git @('-C', $caseU, 'add', '--', '.claude/notes.md'))
$run = Invoke-Step $caseU @()
Test-Installed $run '28 (a tracked file in .claude)'
Check "28 (review 10): WARNING: git tracks 1 file(s) ... (the first: .claude/notes.md) ... .git\info\exclude does not hide tracked files" ($run.Log -match '(?m)^WARNING: git tracks 1 file\(s\) in \.claude, \.codex, docs\\litany, tools\\litany \(the first: \.claude/notes\.md\) - .*\.git\\info\\exclude does not hide tracked files$')
Set-Mutant $caseU 'tracked files warning' @('  Write-LitTrackedWarning $repo', '  # no warning')
$run = Invoke-Step $caseU @()
Check '28 (review 10, proof): without the warning call the log has no WARNING line' ($run.Log -notmatch 'WARNING: git tracks')

"== 29. A link on the way of what an install writes: .claude\litany-base, .claude (the review of the invariants, finding 4)"
# The install writes the copies into .claude\litany-base and removes every other file there as stale: through a junction it would
# remove the files of someone else. A folder outside the case with a stranger's file and an empty folder stands behind the link.
$caseV = New-Case 'case29_write_links' $false
$run = Invoke-Step $caseV @()
Test-Installed $run '29 (install)'
$baseV = Join-Path $caseV '.claude\litany-base'
$keptBaseV = Join-Path $TempRoot 'case29_base_kept'
$outBaseV = Join-Path $TempRoot 'case29_base_outside'
Set-TextCrlf (Join-Path $outBaseV 'stranger.md.base') "a file of someone else`n"
[void][IO.Directory]::CreateDirectory((Join-Path $outBaseV 'sub'))
[IO.Directory]::Move($baseV, $keptBaseV)
New-Link $baseV $outBaseV
$outBeforeV = Get-Snapshot $outBaseV @()
$before = Get-Snapshot $caseV @('setup/logs/')
$run = Invoke-Step $caseV @()
Check "29 (a): .claude\litany-base is a junction - install exit 1, FAILED: nothing installed - .claude/litany-base named as a link (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed - the folder .claude/litany-base on the way to .claude/litany-base/* is a junction or a symbolic link*'))
Test-NothingWritten $caseV $before '29 (a) (install with .claude\litany-base a link)' @('setup/logs/')
Check "29 (a): behind the link stranger.md.base and the empty sub are as they were ($($outBeforeV.Count) file)" (($outBeforeV.Count -eq 1) -and ((Compare-Snapshot $outBeforeV (Get-Snapshot $outBaseV @())).Count -eq 0) -and [IO.Directory]::Exists((Join-Path $outBaseV 'sub')))
Remove-Link $baseV
[IO.Directory]::Move($keptBaseV, $baseV)
# (b) .claude itself a junction to the layer moved out of the case, a stranger's file and an empty folder in its litany-base.
$claudeV = Join-Path $caseV '.claude'
$outClaudeV = Join-Path $TempRoot 'case29_claude_outside'
[IO.Directory]::Move($claudeV, $outClaudeV)
Set-TextCrlf (Join-Path $outClaudeV 'litany-base\stranger.md.base') "a file of someone else`n"
[void][IO.Directory]::CreateDirectory((Join-Path $outClaudeV 'litany-base\sub'))
New-Link $claudeV $outClaudeV
$outClaudeBefore = Get-Snapshot $outClaudeV @()
$before = Get-Snapshot $caseV @('setup/logs/')
$run = Invoke-Step $caseV @()
Check "29 (b): .claude is a junction - install exit 1, FAILED: nothing installed - .claude named as a link (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: nothing installed - the folder .claude on the way to .claude/* is a junction or a symbolic link*'))
Test-NothingWritten $caseV $before '29 (b) (install with .claude a link)' @('setup/logs/')
Check "29 (b): behind the link the layer, stranger.md.base and the empty sub are as they were ($($outClaudeBefore.Count) files)" (($outClaudeBefore.Count -gt 1) -and ((Compare-Snapshot $outClaudeBefore (Get-Snapshot $outClaudeV @())).Count -eq 0) -and [IO.Directory]::Exists((Join-Path $outClaudeV 'litany-base\sub')))
Remove-Link $claudeV
[IO.Directory]::Move($outClaudeV, $claudeV)
[IO.File]::Delete((Join-Path $claudeV 'litany-base\stranger.md.base'))
[IO.Directory]::Delete((Join-Path $claudeV 'litany-base\sub'))
# (c) the proof: the old check (only the files the install deletes) on the setup of (a).
$keptBaseV2 = Join-Path $TempRoot 'case29_base_kept2'
[IO.Directory]::Move($baseV, $keptBaseV2)
New-Link $baseV $outBaseV
Set-Mutant $caseV 'links on the way of the writes of an install' @('  Assert-LitNoLink ($installWays + @($MapTarget, ''.claude/litany-install.json'', ''.claude/litany-base/-'')) ''nothing installed''', '  Assert-LitNoLink @($rows | Where-Object { $_.Action -eq ''delete'' } | ForEach-Object { $_.Target }) ''nothing installed''')
$run = Invoke-Step $caseV @()
$diffV = Compare-Snapshot $outBeforeV (Get-Snapshot $outBaseV @())
Check "29 (proof): with the old check the install writes and deletes behind the link .claude\litany-base (code $($run.Code); $($diffV.Count) change(s), stranger.md.base $(if ([IO.File]::Exists((Join-Path $outBaseV 'stranger.md.base'))) { 'still there' } else { 'deleted' }))" ($diffV.Count -gt 0)
Restore-Step $caseV

"== 30. Codex: .codex\ of the layer - install, update, an own hooks.json, -Propose, -Undo; a path with a space and brackets"
$SlashMark = '{{PROJECT_ROOT_SLASH}}'
$codexTargets = @('.codex/hooks.json', '.codex/hooks/codex_guard.py', '.codex/hooks/codex_session_start.py', '.codex/hooks/test_codex_guard.py', 'tools/litany/rules_text.py', 'tools/litany/agents_check.py')
$confirmLine = '(?m)^Codex \(ChatGPT; .*open a new chat in the project root and confirm the two hooks of this project, SessionStart and PreToolUse - .* /hooks\.'
$sameHooksLine = '(?m)^Codex: \.codex\\hooks\.json is the same as before'
# A hook of Codex run as Codex runs it: the command line of hooks.json as it is, the event on stdin; exit code, stdout, stderr.
function Invoke-CodexHook {
  param([string]$CaseDir, [string]$EventName, [string]$EventJson)
  $hookData = Read-Json (Join-Path $CaseDir '.codex\hooks.json')
  $commandLine = [string]$hookData.hooks.$EventName[0].hooks[0].command
  $cut = $commandLine.IndexOf(' ')
  $startInfo = New-Object System.Diagnostics.ProcessStartInfo
  $startInfo.FileName = $commandLine.Substring(0, $cut)
  $startInfo.Arguments = $commandLine.Substring($cut + 1)
  $startInfo.UseShellExecute = $false
  $startInfo.RedirectStandardInput = $true
  $startInfo.RedirectStandardOutput = $true
  $startInfo.RedirectStandardError = $true
  $startInfo.StandardOutputEncoding = $Utf8
  $startInfo.CreateNoWindow = $true
  $startInfo.EnvironmentVariables['PYTHONDONTWRITEBYTECODE'] = '1'
  $hookProc = [Diagnostics.Process]::Start($startInfo)
  $errTask = $hookProc.StandardError.ReadToEndAsync()
  $hookProc.StandardInput.Write($EventJson)
  $hookProc.StandardInput.Close()
  $replyText = $hookProc.StandardOutput.ReadToEnd()
  $hookProc.WaitForExit()
  return @{ Code = $hookProc.ExitCode; Out = $replyText.Trim(); Err = $errTask.Result.Trim() }
}
$gitStatusEvent = '{"tool_name":"Bash","tool_input":{"command":"git status"}}'
$gitPushEvent = '{"tool_name":"Bash","tool_input":{"command":"git push origin x"}}'

$caseCx = New-Case 'case30 codex (1)' $true
$run = Invoke-Step $caseCx @()
Test-Installed $run '30 (a path with a space and brackets)'
$goneCx = @($codexTargets | Where-Object { -not [IO.File]::Exists((Get-Disk $caseCx $_)) })
Check "30: the files of .codex and the two tools are installed$(if ($goneCx) { '; not there: ' + ($goneCx -join ', ') })" ($goneCx.Count -eq 0)
$hooksText = Get-TextLf (Get-Disk $caseCx '.codex/hooks.json')
$slashRoot = $caseCx.Replace('\', '/')
Check '30: .codex\hooks.json - both commands with the case root written with /, no placeholder left' (($hooksText.Split([string[]]@("$slashRoot/.codex/hooks"), 'None').Count -eq 3) -and (-not $hooksText.Contains('{{')))
Check '30: the log has the self-test of the Codex guard (ALL OK) and tells to confirm the two hooks (new chat, hooks window, /hooks) before the end line' (($run.Log -match 'CODEX GUARD TEST ALL OK \(\d+ cases') -and ($run.Log -match "$confirmLine(.|\n)*\nSETUP 24 FINISHED"))
$hookRun = Invoke-CodexHook $caseCx 'PreToolUse' $gitStatusEvent
Check "30: the guard command of hooks.json lets git status through - exit 0, no answer (exit $($hookRun.Code) $($hookRun.Err))" (($hookRun.Code -eq 0) -and (-not $hookRun.Out))
$hookRun = Invoke-CodexHook $caseCx 'PreToolUse' $gitPushEvent
Check "30: and denies git push (exit $($hookRun.Code))" (($hookRun.Code -eq 0) -and ($hookRun.Out -match '"permissionDecision":\s*"deny"'))
Check '30: no record of the start hook before the first Codex session (the self-tests write theirs elsewhere)' (-not [IO.Directory]::Exists((Get-Disk $caseCx '.codex/local')))
Set-TextCrlf (Join-Path $caseCx 'CLAUDE.md') "# Rules`n`n## 1. First`n`nRULE OF THE PROJECT`n"
$hookRun = Invoke-CodexHook $caseCx 'SessionStart' '{}'
$startText = try { [string](ConvertFrom-Json $hookRun.Out).hookSpecificOutput.additionalContext } catch { '' }
Check "30: the start command - one JSON with [litany], [codex], the text of CLAUDE.md and of the layer rules (exit $($hookRun.Code), $($startText.Length) characters)" (($hookRun.Code -eq 0) -and $startText.StartsWith('[litany] L2SinglePlayer') -and $startText.Contains('[codex] guard:') -and $startText.Contains('RULE OF THE PROJECT') -and $startText.Contains('===== end of .claude/rules/litany.md ====='))
Check "30: no remote origin - one line about dev, no network" ($startText.Contains("[litany] dev: not checked - this git copy has no remote 'origin'"))
Check '30: the record of the seen rules is in .codex\local' ([IO.File]::Exists((Get-Disk $caseCx '.codex/local/rules_seen.json')))
$run = Invoke-Step $caseCx @()
Test-Installed $run '30 (again)'
Check '30: the same build again - the log says the hooks stay confirmed' (($run.Log -match $sameHooksLine) -and ($run.Log -notmatch $confirmLine))

"   Edits, a new build (merged), -Propose"
$guardFileCx = Get-Disk $caseCx '.codex/hooks/codex_guard.py'
$guardLf = Get-TextLf $guardFileCx
Set-TextCrlf $guardFileCx ($guardLf + "# AUTHOR LINE`n")
Set-TextCrlf (Get-Disk $caseCx '.codex/hooks.json') $hooksText.Replace('"timeout": 20', '"timeout": 25')
Set-TextCrlf (Get-Disk $caseCx '.codex/config.toml') "model = `"mine`"`n"
Set-TextCrlf (Get-Disk $caseCx '.codex/notes.md') "My root is $slashRoot.`n"
$guardPayload = Get-TextLf (Get-Disk (Join-Path $caseCx 'setup\litany') 'codex/hooks/codex_guard.py')
Update-Build $caseCx @{ 'codex/hooks/codex_guard.py' = ("# NEW BUILD LINE`n" + $guardPayload) }
$run = Invoke-Step $caseCx @()
Test-Installed $run '30 (an edited guard, a new build)'
$guardLf = Get-TextLf $guardFileCx
Check '30: codex_guard.py merged - the line of the new build and the own line; the edited hooks.json is kept, no new confirmation asked' ($guardLf.StartsWith('# NEW BUILD LINE') -and $guardLf.EndsWith("# AUTHOR LINE`n") -and (Get-TextLf (Get-Disk $caseCx '.codex/hooks.json')).Contains('"timeout": 25') -and ($run.Log -match $sameHooksLine))
$run = Invoke-Step $caseCx @('-Propose')
$propCx = Join-Path $caseCx 'setup\litany\proposals'
$listCx = if ([IO.File]::Exists((Join-Path $propCx 'PROPOSAL.json'))) { @((Read-Json (Join-Path $propCx 'PROPOSAL.json')).files | ForEach-Object { "$($_.status)|$($_.path)|$($_.target)" }) } else { @() }
$wantCx = @('modified|codex/hooks.json|.codex/hooks.json', 'modified|codex/hooks/codex_guard.py|.codex/hooks/codex_guard.py', 'new|codex/notes.md|.codex/notes.md')
Check "30: -Propose - exactly hooks.json, codex_guard.py and notes.md; config.toml and .codex\local are not in it ($($listCx -join ', '))" (($run.Code -eq 0) -and ((@($listCx | Sort-Object) -join ' ') -eq ($wantCx -join ' ')))
$propHooks = if ([IO.File]::Exists((Join-Path $propCx 'files\codex\hooks.json'))) { Get-TextLf (Join-Path $propCx 'files\codex\hooks.json') } else { '' }
$sourceHooks = (Get-TextLf (Get-Disk (Join-Path $caseCx 'setup\litany') 'codex/hooks.json')).Replace('"timeout": 20', '"timeout": 25')
Check "30: the proposed hooks.json is the text of the build plus the edit, the root back to $SlashMark" ($propHooks -ceq $sourceHooks)
Check "30: in the proposed notes.md the root is back to $Placeholder" ([IO.File]::Exists((Join-Path $propCx 'files\codex\notes.md')) -and ((Get-TextLf (Join-Path $propCx 'files\codex\notes.md')) -ceq "My root is $Placeholder.`n"))
if ($Generator) {
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $genOut = & python $Generator proposals --out $caseCx 2>&1 | Out-String
  $genCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  Check "30: python <Generator> proposals reads them (exit $genCode)" (($genCode -eq 0) -and ($genOut -match '== codex/hooks\.json \[modified\]') -and ($genOut -match 'our source: \.codex/hooks\.json') -and ($genOut -match '3 file\(s\): 3 based on the current build'))
} else { Skip '30: python <Generator> proposals reads them' 'no -Generator' }
Set-Mutant $caseCx 'the placeholder of a .json file' @('    $mark = if (($form -eq $RootSlash) -and ([IO.Path]::GetExtension($RelPath) -ieq ''.json'')) { $SlashMark } else { $Placeholder }', '    $mark = $Placeholder',
  '  "$CodexLocal/**", ''.codex/config.toml'',', '  # nothing of .codex skipped')
$run = Invoke-Step $caseCx @('-Propose')
Check '30 (proof): without them the proposed hooks.json gets the raw placeholder and the log talks about config.toml' (((Get-TextLf (Join-Path $propCx 'files\codex\hooks.json')).Contains("$Placeholder/.codex")) -and ($run.Log -match '(?m)^not proposed: \.codex/config\.toml'))
Restore-Step $caseCx

"   -Undo"
$run = Invoke-Step $caseCx @('-Undo')
$leftCx = @(Get-ChildItem -LiteralPath (Join-Path $caseCx '.codex') -Recurse -File -Force | ForEach-Object { $_.Name } | Sort-Object)
Check "30: -Undo - exit 0; of .codex only the own config.toml and notes.md stay (code $($run.Code), left: $($leftCx -join ', '))" (($run.Code -eq 0) -and (($leftCx -join ',') -eq 'config.toml,notes.md') -and (-not [IO.Directory]::Exists((Get-Disk $caseCx '.codex/local'))))
Check '30: the edited hooks.json and codex_guard.py are moved to backup\litany\undo_*' (@(Get-ChildItem -LiteralPath (Join-Path $caseCx 'backup\litany') -Recurse -File -Force | Where-Object { $_.FullName -match '\\undo_[^\\]+\\\.codex\\(hooks\.json|hooks\\codex_guard\.py)$' }).Count -eq 2)

"   An update from an install made before the layer had .codex; a clean -Undo"
$caseCo = New-Case 'case30_old' $true
$dropCx = @('codex/hooks.json', 'codex/hooks/codex_guard.py', 'codex/hooks/codex_session_start.py', 'codex/hooks/test_codex_guard.py', 'tools/rules_text.py', 'tools/agents_check.py')
Update-Build $caseCo @{} $dropCx
$run = Invoke-Step $caseCo @()
Test-Installed $run '30 (an old build without .codex)'
Check '30: the old build - no .codex, no word about Codex hooks' ((-not [IO.Directory]::Exists((Join-Path $caseCo '.codex'))) -and ($run.Log -notmatch '(?m)^Codex'))
$excludeCo = Join-Path $caseCo '.git\info\exclude'
[IO.File]::WriteAllBytes($excludeCo, $Utf8.GetBytes([IO.File]::ReadAllText($excludeCo).Replace("/.codex/`r`n", '').Replace("/.codex/`n", '')))
[IO.Directory]::Delete((Join-Path $caseCo 'setup\litany'), $true)
Copy-Item -LiteralPath $PayloadSrc -Destination (Join-Path $caseCo 'setup\litany') -Recurse
$run = Invoke-Step $caseCo @()
Test-Installed $run '30 (updated)'
$goneCx = @($codexTargets | Where-Object { -not [IO.File]::Exists((Get-Disk $caseCo $_)) })
Check "30: the update adds the files of .codex and asks to confirm the hooks$(if ($goneCx) { '; not there: ' + ($goneCx -join ', ') })" (($goneCx.Count -eq 0) -and ($run.Log -match $confirmLine))
Check '30: the block of .git\info\exclude is there once, with /.codex/' ((Get-TextLf $excludeCo).EndsWith($blockText) -and ((Get-TextLf $excludeCo).Split([string[]]@('# >>> litany layer'), 'None').Count -eq 2))
$hookRun = Invoke-CodexHook $caseCo 'SessionStart' '{}'
Set-TextCrlf (Get-Disk $caseCo '.codex/local/rules_seen.json.77.tmp') "left by a killed hook`n"
$run = Invoke-Step $caseCo @('-Undo')
Check "30: -Undo without edits leaves no .codex at all (code $($run.Code))" (($run.Code -eq 0) -and (-not [IO.Directory]::Exists((Join-Path $caseCo '.codex'))))
$run = Invoke-Step $caseCo @()
$hookRun = Invoke-CodexHook $caseCo 'SessionStart' '{}'
Set-Mutant $caseCo 'the records of the start hook' @('  if ([IO.Directory]::Exists($localDir)) {', '  if ($false) {')
$run = Invoke-Step $caseCo @('-Undo')
Check '30 (proof): without the cleaning -Undo leaves .codex\local\rules_seen.json' ([IO.File]::Exists((Get-Disk $caseCo '.codex/local/rules_seen.json')))

"   Own .codex\hooks.json and config.toml from before the install"
$caseCf = New-Case 'case30_foreign' $false
$ownHooks = $Utf8.GetBytes("{`"hooks`": {}}`r`n")
$ownConfig = $Utf8.GetBytes("model = `"mine`"`r`n")
[void][IO.Directory]::CreateDirectory((Join-Path $caseCf '.codex'))
[IO.File]::WriteAllBytes((Get-Disk $caseCf '.codex/hooks.json'), $ownHooks)
[IO.File]::WriteAllBytes((Get-Disk $caseCf '.codex/config.toml'), $ownConfig)
$before = Get-Snapshot $caseCf @('setup/logs/')
$run = Invoke-Step $caseCf @()
Check "30: without -Force - nothing installed, .codex/hooks.json (blocked), what to do with the own hooks (code $($run.Code))" (($run.Code -eq 1) -and $run.End.Contains('.codex/hooks.json (blocked)') -and $run.End.Contains('add your own hooks to the new .codex\hooks.json by hand') -and (-not $run.End.Contains('config.toml (blocked)')))
Test-NothingWritten $caseCf $before '30 (own hooks.json)' @('setup/logs/')
$run = Invoke-Step $caseCf @('-Force')
Test-Installed $run '30 (own hooks.json, -Force)'
$keptCf = @((Read-Install $caseCf).backups | Where-Object { $_ })
Check '30: -Force - the copy of the own hooks.json is recorded and named in the log, config.toml is not touched' (($keptCf.Count -eq 1) -and ($keptCf[0].target -eq '.codex/hooks.json') -and $run.Log.Contains("your hooks.json is replaced whole - its copy is $($keptCf[0].backup)") -and ((Get-RawHash ([IO.File]::ReadAllBytes((Get-Disk $caseCf '.codex/config.toml')))) -eq (Get-RawHash $ownConfig)))
$run = Invoke-Step $caseCf @('-Undo')
$leftCf = @(Get-ChildItem -LiteralPath (Join-Path $caseCf '.codex') -Recurse -File -Force | ForEach-Object { $_.Name } | Sort-Object) -join ','
Check "30: -Undo returns the own hooks.json byte for byte, config.toml stays (left: $leftCf)" (($run.Code -eq 0) -and ($leftCf -eq 'config.toml,hooks.json') -and ((Get-RawHash ([IO.File]::ReadAllBytes((Get-Disk $caseCf '.codex/hooks.json')))) -eq (Get-RawHash $ownHooks)))

"   A spoiled build: the placeholders of a .json, a place that is not for the layer, a guard that guards nothing"
$caseCb = New-Case 'case30_payload' $false
$manifestFileCb = Join-Path $caseCb 'setup\litany\MANIFEST.json'
$manifestBytesCb = [IO.File]::ReadAllBytes($manifestFileCb)
foreach ($badFile in @(
    @{ Path = 'codex/broken.json'; Target = '.codex/broken.json'; Bytes = $Utf8.GetBytes("{`"root`": $SlashMark}`r`n"); Fill = $true; Reason = 'codex/broken.json (not JSON once the project root is filled in' },
    @{ Path = 'codex/both.json'; Target = '.codex/both.json'; Bytes = $Utf8.GetBytes("{`"a`": `"$SlashMark`", `"b`": `"$Placeholder`"}`r`n"); Fill = $true; Reason = 'codex/both.json (placeholder true in a .json file' },
    @{ Path = 'codex/hook.py'; Target = '.codex/hooks/hook.py'; Bytes = $Utf8.GetBytes("ROOT = `"$SlashMark`"`r`n"); Fill = $true; Reason = 'codex/hook.py (placeholder true in a .py file' },
    @{ Path = 'codex/seen.json'; Target = '.codex/local/rules_seen.json'; Bytes = $Utf8.GetBytes("{}`r`n"); Fill = $false; Reason = "codex/seen.json -> '.codex/local/rules_seen.json' (not a place for a layer file)" },
    @{ Path = 'codex/config.md'; Target = '.codex/config.toml'; Bytes = $Utf8.GetBytes("x`r`n"); Fill = $false; Reason = "codex/config.md -> '.codex/config.toml' (not a place for a layer file)" })) {
  $addedFile = Add-PayloadFile $caseCb $badFile $manifestBytesCb
  $run = Invoke-Step $caseCb @()
  Check "30: $($badFile.Path) - refused, the log says '$($badFile.Reason)...' (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 24 FAILED: payload setup\litany does not match MANIFEST*') -and $run.Log.Contains($badFile.Reason) -and (-not [IO.Directory]::Exists((Join-Path $caseCb '.codex'))))
  [IO.File]::Delete($addedFile)
  [IO.File]::WriteAllBytes($manifestFileCb, $manifestBytesCb)
}
Update-Build $caseCb @{ 'codex/hooks/codex_guard.py' = "import sys`nsys.exit(0)`n" }
$run = Invoke-Step $caseCb @()
Check "30: a guard of Codex that lets everything through - exit 1, installed, but test_codex_guard.py failed (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and $run.End.Contains('.codex\hooks\test_codex_guard.py') -and ($run.End -like 'SETUP 24 FAILED: installed, but *'))
Set-Mutant $caseCb 'the self-test of the Codex guard' @('{ $checkList = @(, @($CodexTest)) + $checkList }', '{ }')
$run = Invoke-Step $caseCb @()
Check "30 (proof): without that self-test the empty guard passes unseen (end '$($run.End)')" (-not $run.End.Contains('test_codex_guard.py'))

"   The developer deleted .codex\hooks.json (the build there still has the empty guard, so its self-test would fail)"
Restore-Step $caseCb
[IO.File]::Delete((Get-Disk $caseCb '.codex/hooks.json'))
$run = Invoke-Step $caseCb @()
Check "30: no .codex\hooks.json - exit 0, a NOTE, the file is not put back, the self-test of the Codex guard is not run (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.Log -match '(?m)^NOTE: \.codex\\hooks\.json was deleted here and is not put back') -and ($run.Log -notmatch 'Check: python \.codex\\hooks\\test_codex_guard\.py') -and (-not [IO.File]::Exists((Get-Disk $caseCb '.codex/hooks.json'))))
Set-Mutant $caseCb 'no look at hooks.json' @('  $codexOff = -not [IO.File]::Exists((Get-LitDisk $CodexHooks))', '  $codexOff = $false')
$run = Invoke-Step $caseCb @()
Check "30 (proof): without that look the step fails on hooks nobody uses (end '$($run.End)')" (($run.Code -eq 1) -and $run.End.Contains('test_codex_guard.py'))

"   A path with a character cmd reads as its own"
$caseCa = New-Case 'case30 a & b' $false
$run = Invoke-Step $caseCa @()
Test-Installed $run '30 (a path with &)'
Check '30: a WARNING says that Codex is blocked there and Claude Code is not' ($run.Log -match '(?m)^WARNING: the path of the project has a character cmd reads as its own .* the guard of Codex blocks every command here; Claude Code is not affected')
$hookRun = Invoke-CodexHook $caseCa 'PreToolUse' $gitStatusEvent
Check "30: and the guard there blocks instead of letting through (exit $($hookRun.Code))" (($hookRun.Code -eq 2) -and $hookRun.Err)

"== 23. The harness refuses a bad -TempRoot (item 2)"
$guardNonEmpty = Join-Path $TempRoot 'guard_nonempty'
Set-TextCrlf (Join-Path $guardNonEmpty 'keep.txt') "keep`n"
$guardProject = Join-Path $TempRoot 'guard_project'
Set-TextCrlf (Join-Path $guardProject 'CLAUDE.md') "# a project`n"
$guardInside = Join-Path $guardProject 'sub\run'
$guardHere = Join-Path $Root 'litany_harness_tmp'
foreach ($guardCase in @(@($guardNonEmpty, 'it is not empty'), @($guardInside, 'it is inside a project tree'), @($guardHere, 'it is inside'))) {
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $guardOut = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $PSCommandPath -TempRoot $guardCase[0] 2>&1 | Out-String
  $guardCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  Check "23 (item 2): -TempRoot $($guardCase[0]) - REFUSED before any action, '$($guardCase[1])' (exit $guardCode)" (($guardCode -eq 1) -and $guardOut.Contains('REFUSED') -and $guardOut.Contains($guardCase[1]) -and (-not $guardOut.Contains('== Static')))
}
Check '23: after the refusals keep.txt is alone in its folder; sub\run and the folder in this tree were not made' ((@([IO.Directory]::GetFileSystemEntries($guardNonEmpty)).Count -eq 1) -and (-not (Test-Path -LiteralPath (Join-Path $guardProject 'sub'))) -and (-not (Test-Path -LiteralPath $guardHere)))

""
if ($script:Failed -eq 0) {
  # Only what this run made: everything inside -TempRoot (it was absent or empty), then the folders of the path it created;
  # the junctions of the cases are removed as links first.
  foreach ($madeLink in $script:Links) { Remove-Link $madeLink }
  foreach ($made in @([IO.Directory]::GetFileSystemEntries($TempRoot))) { Remove-Item -LiteralPath $made -Recurse -Force }
  if ($CreatedTop) {
    $probe = $TempRoot
    while ($probe -and [IO.Directory]::Exists($probe) -and (@([IO.Directory]::GetFileSystemEntries($probe)).Count -eq 0)) {
      [IO.Directory]::Delete($probe)
      if ($probe -ieq $CreatedTop) { break }
      $probe = Split-Path -Parent $probe
    }
  }
  if ($script:Skipped -gt 0) { "ALL OK, $($script:Checks); SKIPPED $($script:Skipped)"; exit 2 }
  "ALL OK, $($script:Checks)"
  exit 0
}
"FAILED $($script:Failed) of $($script:Checks)$(if ($script:Skipped) { "; SKIPPED $($script:Skipped)" }) - the cases are kept in $TempRoot"
exit 1
