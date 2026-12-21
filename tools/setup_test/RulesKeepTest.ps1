# Checks setup\10_rules_keep.ps1 (ADR-0011: steps 09 and 10 keep the user's settings) on temporary folders:
#  A - its functions on temporary files: values of keys (continued lines, the last line of a key, comments, CRLF / LF), the record
#      (format, sort, a cut or unreadable file), Set-L2Rule (the record, the core copy, -Was, -Must, reset), Install-L2File (every row
#      of the table of ADR-0011 section 6, a copy that fails), Protect-L2Edit / Set-L2Mark;
#  B - the real setup\10_server_rules.ps1 with 10_rules_keep.ps1 and 14_craftlab_rates.ps1 in a temporary project folder, each run in
#      its own powershell through a wrapper that answers the step's question to Windows about running java servers. The sample configs
#      carry the keys the step sets (found by parsing the step), the datapack the files of steps 3 / 4 / 5 / 6 / 11, life.ini the
#      values of AiLife.DEFAULT_CONFIG; a change of a value by the project is an edit of the copied step.
#  The scenarios 1-17 of ADR-0011 "Proverka" are marked "S<n>", the findings of the review (ADR-0011 section 9) "review <n>".
#  The chain 09 -> 10: the real step 09 in a test project, Ant replaced by a fake tools\apache-ant-test\bin\ant.bat that puts a prepared
#  build zip (two dummy jars) in place; GameServer.java has hook H1 already, the other hook files are missing (09 logs "file not found").
#  03.12: the record of the build (setup\09_build_record.ps1) - written by a finished 09 (same right after it, changed after an edit of
#  src\aibots), none after a 09 that failed; its removal stands before the sources are copied, its save right before SETUP 09 FINISHED.
#  The real server folder, the Mobius tree and the real step logs are not touched.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\RulesKeepTest.ps1
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$SetupDir = Join-Path $Root 'setup'
$KeepFile = Join-Path $SetupDir '10_rules_keep.ps1'
$Step09 = Join-Path $SetupDir '09_build_bots.ps1'
$RecordFile = Join-Path $SetupDir '09_build_record.ps1'
$Step10 = Join-Path $SetupDir '10_server_rules.ps1'
$Step14 = Join-Path $SetupDir '14_craftlab_rates.ps1'
$Step16 = Join-Path $SetupDir '16_rates.ps1'
$AiLifeJava = Join-Path $Root 'src\aibots\AiLife.java'
$Work = Join-Path $env:TEMP ("l2rulestest_" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$Utf8 = New-Object Text.UTF8Encoding($false)
$DistRel = 'L2J_Mobius\L2J_Mobius_CT_0_Interlude\dist'
$script:Checks = 0
$script:Failed = 0
$script:Said = New-Object 'System.Collections.Generic.List[string]'
function Check {
  param($title, [bool]$ok)
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}
# The step's Log: the functions of 10_rules_keep.ps1 call it.
function Log { param($m) $script:Said.Add("$m") }
function Test-Said { param($pattern) return [bool]($script:Said | Where-Object { $_ -match $pattern }) }
function Get-Ast {
  param($scriptFile)
  $errs = $null; $tokens = $null
  $tree = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }
  return $tree
}
# The body of a function of a script file as a script block (the function must declare its parameters with param()).
function Get-Body {
  param($scriptFile, $functionName)
  $fn = (Get-Ast $scriptFile).FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1
  if (-not $fn) { throw "No function $functionName in $scriptFile" }
  return $fn.Body.GetScriptBlock()
}
function Write-TestFile {
  param($file, $body)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($file))
  [IO.File]::WriteAllText($file, $body, $Utf8)
}
function Read-TestFile {
  param($file)
  if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { return $null }
  return [IO.File]::ReadAllText($file)
}
function Get-TestBytes { param($file) return [Convert]::ToBase64String([IO.File]::ReadAllBytes($file)) }
function Remove-TestDir { param($dir) if (Test-Path -LiteralPath $dir) { Remove-Item -LiteralPath $dir -Recurse -Force } }
function Get-TreeHash {
  param($dir)
  $full = (Resolve-Path -LiteralPath $dir).ProviderPath.TrimEnd('\')
  $rows = foreach ($item in @(Get-ChildItem -LiteralPath $full -Recurse -Force -File)) { "$($item.FullName.Substring($full.Length + 1))|$((Get-FileHash -LiteralPath $item.FullName -Algorithm SHA256).Hash)" }
  return ((@($rows) | Sort-Object) -join "`n")
}

. $KeepFile
. $RecordFile
Set-Item function:Set-Val (Get-Body $Step16 'Set-Val')

# ---------------------------------------------------------------- the keys the steps set (parsed), AiLife's defaults
function Get-ConstText {
  param($node)
  $first = $node.Find({ param($inner) ($inner -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or ($inner -is [System.Management.Automation.Language.ExpandableStringExpressionAst]) -or ($inner -is [System.Management.Automation.Language.VariableExpressionAst]) }, $true)
  if ($first -is [System.Management.Automation.Language.StringConstantExpressionAst]) { return $first.Value }
  return $null
}
function Get-StepRules {
  param($scriptFile)
  $tree = Get-Ast $scriptFile
  $tables = @{}
  foreach ($asg in $tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.AssignmentStatementAst] }, $true)) {
    if ($asg.Left -isnot [System.Management.Automation.Language.VariableExpressionAst]) { continue }
    $table = $asg.Right.Find({ param($node) $node -is [System.Management.Automation.Language.HashtableAst] }, $true)
    if ($table) { $tables[$asg.Left.VariablePath.UserPath] = $table }
  }
  $rules = @()
  foreach ($cmd in $tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Set-L2Rule') }, $true)) {
    $elems = $cmd.CommandElements
    $flags = @($elems | Where-Object { $_ -is [System.Management.Automation.Language.CommandParameterAst] } | ForEach-Object { $_.ParameterName })
    if ($elems[2] -is [System.Management.Automation.Language.StringConstantExpressionAst]) {
      $rules += [pscustomobject]@{ Rel = $elems[1].Value; Key = $elems[2].Value; Value = (Get-ConstText $elems[3]); Flags = $flags }
      continue
    }
    $loop = $cmd.Parent
    while ($loop -and ($loop -isnot [System.Management.Automation.Language.ForEachStatementAst])) { $loop = $loop.Parent }
    $tableName = $loop.Condition.Find({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true).VariablePath.UserPath
    foreach ($pair in $tables[$tableName].KeyValuePairs) { $rules += [pscustomobject]@{ Rel = $elems[1].Value; Key = $pair.Item1.Value; Value = (Get-ConstText $pair.Item2); Flags = $flags } }
  }
  return $rules
}
$Rules10 = @(Get-StepRules $Step10)
$Rules09 = @(Get-StepRules $Step09)
$LifeDefaults = [ordered]@{}
foreach ($m in [regex]::Matches([IO.File]::ReadAllText($AiLifeJava), '(?m)^\s*"([A-Za-z0-9]+) = ([^"]*)", //')) { $LifeDefaults[$m.Groups[1].Value] = $m.Groups[2].Value }
$Keys14 = @((Get-Ast $Step14).FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Set-Ini') }, $true) | ForEach-Object { $_.CommandElements[2].Value })
$Durations = (Get-Ast $Step10).FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$durations') }, $true)[0].Right.Extent.Text.Trim("'")

# ---------------------------------------------------------------- a project folder for step 10
$StockDurations = "SkillDurationList = 264,3600;\`r`n`t265,3600;\`r`n`t266,3600`r`n"
$StockTvT = "class TvT`r`n{`r`n`tprivate static final int MINIMUM_PARTICIPANT_LEVEL = 76;`r`n}`r`n"
$StockNpcs = "<list>`r`n`t<npc id=`"29001`" level=`"40`" type=`"GrandBoss`">`r`n`t</npc>`r`n</list>`r`n"
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
function Get-Stock {
  param($keyName, $projectValue)
  if ($keyName -like 'Drop*MultiplierByItemId') { return '57,1' }
  if ($projectValue -eq '1') { return '2' }
  if ($projectValue -eq 'True') { return 'False' }
  return '1'
}
function Get-IniSample {
  param($relName, [string]$durationBlock = $StockDurations)
  $body = "# $relName of the test`r`n"
  $n = 0
  $cfgRules = @($Rules10 + $Rules09 | Where-Object { $_.Rel -eq $relName })
  $seen = @{}
  foreach ($rule in $cfgRules) {
    if ($seen.ContainsKey($rule.Key)) { continue }
    $seen[$rule.Key] = 1
    if ($rule.Key -eq 'SkillDurationList') {
      $body += "# SkillDurationList = 1,1;\`r`n#`t2,2`r`n" + $durationBlock + "NextKey = 1`r`n"
      continue
    }
    $n++
    $eol = "`r`n"
    if (($relName -eq 'game\config\Rates.ini') -and ($n % 3 -eq 0)) { $eol = "`n" }
    $body += "$($rule.Key) = $(Get-Stock $rule.Key $rule.Value)$eol"
  }
  if ($relName -eq 'game\config\Rates.ini') { $body += "DropMaxOccurrencesNormal = 2`r`nTestNewKey = 1`r`n" }
  if ($relName -eq 'game\config\Custom\PremiumSystem.ini') { foreach ($k14 in $Keys14) { if ($k14 -ne 'DropMaxOccurrencesNormal') { $body += "$k14 = 0`r`n" } } }
  return $body
}
# The datapack file of a test project: on the server and the same in the core tree (the stock - steps 09 / 10 never write it).
function Write-DataFile {
  param($proj, $dataRel, $body)
  Write-TestFile (Join-Path $proj "server\game\data\$dataRel") $body
  Write-TestFile (Join-Path $proj "$DistRel\game\data\$dataRel") $body
}
function New-RulesProject {
  param($name, [string]$lifeBody = '*', [string]$durationBlock = $StockDurations, [switch]$With09)
  $proj = Join-Path $Work $name
  $stepFiles = @($Step10, $KeepFile, $Step14)
  if ($With09) { $stepFiles += @($Step09, $RecordFile) }
  foreach ($stepFile in $stepFiles) { Write-TestFile (Join-Path $proj "setup\$([IO.Path]::GetFileName($stepFile))") ([IO.File]::ReadAllText($stepFile)) }
  [void][IO.Directory]::CreateDirectory((Join-Path $proj 'setup\logs'))
  $cfgNames = @($Rules10 + $Rules09 | Where-Object { $_.Rel -like 'game\config\*' } | ForEach-Object { $_.Rel } | Sort-Object -Unique) + 'game\config\Custom\PremiumSystem.ini'
  foreach ($cfg in $cfgNames) {
    $body = Get-IniSample $cfg
    Write-TestFile (Join-Path $proj "$DistRel\$cfg") $body
    if ($cfg -eq 'game\config\Player.ini') { $body = Get-IniSample $cfg $durationBlock }
    Write-TestFile (Join-Path $proj "server\$cfg") $body
  }
  $admin = "<?xml version=`"1.0`"?>`r`n<list>`r`n`t<admin command=`"admin_test`" accessLevel=`"100`" />`r`n</list>`r`n"
  Write-TestFile (Join-Path $proj 'server\game\config\AdminCommands.xml') $admin
  Write-TestFile (Join-Path $proj "$DistRel\game\config\AdminCommands.xml") $admin
  for ($c = 0; $c -lt 9; $c++) { Write-DataFile $proj "stats\players\skillTrees\StartingClass\Class$c.xml" "<list>`r`n`t<skillTree classId=`"$c`">`r`n`t`t<skill skillName=`"Test`" skillId=`"1`" skillLevel=`"1`" getLevel=`"1`" />`r`n`t</skillTree>`r`n</list>`r`n" }
  Write-DataFile $proj 'scripts\custom\events\TeamVsTeam\TvT.java' $StockTvT
  Write-DataFile $proj 'stats\skills\02000-02099.xml' "<list>`r`n`t<skill id=`"2013`" levels=`"1`" name=`"Scroll of Escape`">`r`n`t`t<hitTime>20000</hitTime>`r`n`t</skill>`r`n</list>`r`n"
  Write-DataFile $proj 'stats\npcs\29000-29099.xml' $StockNpcs
  Write-DataFile $proj 'scripts\custom\events\TeamVsTeam\config.xml' '<event original="1" />'
  Write-DataFile $proj 'multisell\100.xml' '<list original="1" />'
  Write-TestFile (Join-Path $proj 'src\datapack\scripts\custom\events\TeamVsTeam\config.xml') '<event project="1" />'
  Write-TestFile (Join-Path $proj 'src\datapack\multisell\100.xml') '<list project="1" />'
  Write-TestFile (Join-Path $proj 'src\datapack\teleporters\t1.xml') '<teleports project="1" />'
  Write-TestFile (Join-Path $proj 'kb\a.json') '{"a": 1}'
  Write-TestFile (Join-Path $proj 'kb\b.json') '{"b": 1}'
  if ($lifeBody -eq '*') { $lifeBody = (($LifeDefaults.Keys | ForEach-Object { "$_ = $($LifeDefaults[$_])" }) -join "`r`n") + "`r`n" }
  if ($lifeBody) { Write-TestFile (Join-Path $proj 'server\game\data\aibots\life.ini') $lifeBody }
  if ($With09) {
    # Step 09 without Ant: a fake ant.bat in tools\apache-ant-test\bin puts a prepared build zip (two jars) where Ant would; the module
    # source, GameServer.java with hook H1 already in (the other hook files are missing - 09 logs "file not found"), a map page.
    Write-TestFile (Join-Path $proj 'src\aibots\AiTest.java') 'class AiTest { }'
    Write-TestFile (Join-Path $proj 'src\aibots\web\index.html') '<html>map</html>'
    Write-TestFile (Join-Path $proj 'L2J_Mobius\L2J_Mobius_CT_0_Interlude\java\org\l2jmobius\gameserver\GameServer.java') "class GameServer`r`n{`r`n`t// org.l2jmobius.gameserver.aibots.AiBotManager.getInstance().init(); // AIBOTS-HOOK H1`r`n}`r`n"
    [void][IO.Directory]::CreateDirectory((Join-Path $proj 'tools\jdk-27-test\bin'))
    $antBin = Join-Path $proj 'tools\apache-ant-test\bin'
    Write-TestFile (Join-Path $antBin 'ant.bat') "@echo off`r`nif not exist `"%~dp0..\..\..\L2J_Mobius\build`" mkdir `"%~dp0..\..\..\L2J_Mobius\build`"`r`ncopy /y `"%~dp0prepared.zip`" `"%~dp0..\..\..\L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip`" >nul`r`necho BUILD SUCCESSFUL`r`nexit /b 0`r`n"
    $zipFile = [IO.Compression.ZipFile]::Open((Join-Path $antBin 'prepared.zip'), [IO.Compression.ZipArchiveMode]::Create)
    try {
      foreach ($jar in 'libs/GameServer.jar', 'libs/LoginServer.jar') {
        $writer = New-Object IO.StreamWriter($zipFile.CreateEntry($jar).Open())
        $writer.Write("jar $jar")
        $writer.Dispose()
      }
    } finally { $zipFile.Dispose() }
  }
  return $proj
}
$Wrapper = Join-Path $Work 'run.ps1'
[IO.File]::WriteAllText($Wrapper, @'
param([string]$StepFile, [switch]$ResetRules, [switch]$Undo)
function global:Get-CimInstance { }
if ($Undo) { & $StepFile -Undo } elseif ($ResetRules) { & $StepFile -ResetRules } else { & $StepFile }
'@, $Utf8)
function Invoke-Step {
  param($proj, $stepName = '10_server_rules', [switch]$ResetRules, [switch]$Undo)
  $logPath = Join-Path $proj "setup\logs\$stepName.log"
  Remove-Item -LiteralPath $logPath -Force -ErrorAction SilentlyContinue
  $extra = @()
  if ($ResetRules) { $extra += '-ResetRules' }
  if ($Undo) { $extra += '-Undo' }
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $null = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $Wrapper -StepFile (Join-Path $proj "setup\$stepName.ps1") @extra 2>&1 | Out-String
  $ErrorActionPreference = $keepPref
  if (-not (Test-Path -LiteralPath $logPath)) { return '' }
  return [IO.File]::ReadAllText($logPath)
}
function Get-LastLine { param($logText) return (("$logText" -split "`r?`n") | Where-Object { $_.Trim() } | Select-Object -Last 1) }
function Test-Finished { param($logText) return ((Get-LastLine $logText) -match '^SETUP 10 FINISHED') }
function Get-SrvValue { param($proj, $relName, $keyName) return (Get-L2IniValue (Read-TestFile (Join-Path $proj "server\$relName")) $keyName) }
function Get-DistValue { param($proj, $relName, $keyName) return (Get-L2IniValue (Read-TestFile (Join-Path $proj "$DistRel\$relName")) $keyName) }
function Edit-ProjectStep {
  param($proj, $old, $new)
  $file = Join-Path $proj 'setup\10_server_rules.ps1'
  $body = [IO.File]::ReadAllText($file)
  if (-not $body.Contains($old)) { throw "the copied step has no '$old'" }
  [IO.File]::WriteAllText($file, $body.Replace($old, $new), $Utf8)
}
function Get-Memory { param($proj) return (Read-TestFile (Join-Path $proj 'server\setup_state\rules_written.txt')) }
function Remove-Memory { param($proj) Remove-Item -LiteralPath (Join-Path $proj 'server\setup_state\rules_written.txt') -Force }
function Get-EditDirs { param($proj) return @(Get-ChildItem -LiteralPath (Join-Path $proj 'server\backup') -Directory -Filter 'user_edits_*' -ErrorAction SilentlyContinue) }
function Find-EditCopy {
  param($proj, $relName)
  # the newest run first (user_edits_<yyyyMMdd_HHmmss>)
  foreach ($dir in @(Get-EditDirs $proj | Sort-Object Name -Descending)) { $candidate = Join-Path $dir.FullName $relName; if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate } }
  return $null
}
# The names of variables of the files that differ only in case ($f / $F) - one name for PowerShell.
function Get-NameClash {
  param([string[]]$files)
  $spell = @{}
  foreach ($file in $files) {
    foreach ($var in (Get-Ast $file).FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true)) {
      $name = $var.VariablePath.UserPath -replace '^(script|global|local|private):', ''
      if ($name.Contains(':')) { continue }
      $low = $name.ToLowerInvariant()
      if (-not $spell.ContainsKey($low)) { $spell[$low] = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::Ordinal) }
      [void]$spell[$low].Add($name)
    }
  }
  return @($spell.Keys | Where-Object { $spell[$_].Count -gt 1 } | ForEach-Object { ($spell[$_] | Sort-Object) -join '/' })
}

# 03.12: in the text of step 09 the old build record is removed (Remove-Item $buildRecord) after the inputs are taken and before the
# call of Sync-L2BotSources; Save-L2BuildRecord is the last command before the Log of SETUP 09 FINISHED (only Log lines between).
function Test-BuildRecordOrder {
  param($stepText)
  $errs = $null; $tokens = $null
  $tree = [System.Management.Automation.Language.Parser]::ParseInput($stepText, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { return $false }
  $calls = @($tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.CommandAst] }, $true) | Sort-Object { $_.Extent.StartOffset })
  $snapAt = @($calls | Where-Object { $_.GetCommandName() -eq 'New-L2BuildRecord' } | ForEach-Object { $_.Extent.StartOffset })
  $removeAt = @($calls | Where-Object { ($_.GetCommandName() -eq 'Remove-Item') -and ($_.Extent.Text -match '\$buildRecord\b') } | ForEach-Object { $_.Extent.StartOffset })
  $syncAt = @($calls | Where-Object { ($_.GetCommandName() -eq 'Sync-L2BotSources') -and ($_.Parent -isnot [System.Management.Automation.Language.FunctionDefinitionAst]) } | ForEach-Object { $_.Extent.StartOffset })
  $saveAt = @($calls | Where-Object { $_.GetCommandName() -eq 'Save-L2BuildRecord' } | ForEach-Object { $_.Extent.StartOffset })
  $finishAt = @($calls | Where-Object { ($_.GetCommandName() -eq 'Log') -and ($_.Extent.Text -match 'SETUP 09 FINISHED') } | ForEach-Object { $_.Extent.StartOffset })
  if (($snapAt.Count -ne 1) -or ($removeAt.Count -ne 1) -or ($syncAt.Count -ne 1) -or ($saveAt.Count -ne 1) -or ($finishAt.Count -ne 1)) { return $false }
  if (-not (($snapAt[0] -lt $removeAt[0]) -and ($removeAt[0] -lt $syncAt[0]) -and ($saveAt[0] -lt $finishAt[0]))) { return $false }
  $between = @($calls | Where-Object { ($_.Extent.StartOffset -gt $saveAt[0]) -and ($_.Extent.StartOffset -lt $finishAt[0]) -and ($_.GetCommandName() -ne 'Log') })
  $after = @($calls | Where-Object { ($_.Extent.StartOffset -gt $syncAt[0]) -and ($_.Extent.StartOffset -lt $saveAt[0]) })
  return (($between.Count -eq 0) -and ($after.Count -gt 0))
}

try {
  # ================================================================ A. the functions
  "== A. values of keys"
  $sample = "# head`r`nA = 1`r`nB = x\`r`n`t y\`r`n  z`r`nC = 3`r`n# B = no`r`nB2 = 4`r`n"
  Check 'a continued value: "\" + line break + indent joined' ((Get-L2IniValue $sample 'B') -ceq 'xyz')
  Check 'B2 is not B, A is read, no key = $null' (((Get-L2IniValue $sample 'B2') -eq '4') -and ((Get-L2IniValue $sample 'A') -eq '1') -and ($null -eq (Get-L2IniValue $sample 'D')))
  Check 'the last line of a key counts (as Properties)' ((Get-L2IniValue "K = 1`r`nK = 2`r`n" 'K') -eq '2')
  Check 'an indented key without spaces around =' ((Get-L2IniValue "  K=5`r`n" 'K') -eq '5')
  Check 'write: one line, "$" literal, the next key and the comment kept' ((Set-L2IniValue $sample 'B' 'n$1') -ceq "# head`r`nA = 1`r`nB = n`$1`r`nC = 3`r`n# B = no`r`nB2 = 4`r`n")
  Check 'write: LF and CRLF lines keep their ends' ((Set-L2IniValue "A = 1`nB = 2`r`nC = 3`n" 'B' '9') -ceq "A = 1`nB = 9`r`nC = 3`n")

  "== A. the record"
  $srvA = Join-Path $Work 'a\server'
  $distA = Join-Path $Work 'a\dist'
  $memA = Join-Path $srvA 'setup_state\rules_written.txt'
  $script:Said.Clear()
  Open-L2Keep -Server $srvA -DistDir $distA -Step '10'
  Check 'no record: the header in the log, no "cannot be used"' ((Test-Said 'No record of earlier runs \(server\\setup_state\\rules_written\.txt\): a value that differs from the core tree') -and -not (Test-Said 'cannot be used'))
  $sha64 = 'A' * 64
  $script:L2Keep.Rows['ini|game\config\x.ini|K'] = @('ini', 'game\config\x.ini', 'K', '5')
  $script:L2Keep.Rows['file|game\data\f.xml'] = @('file', 'game\data\f.xml', '3', $sha64)
  Save-L2Keep
  $memBytes = [IO.File]::ReadAllBytes($memA)
  Check 'saved: format first, rows sorted, TAB, CRLF, no BOM' (([IO.File]::ReadAllText($memA) -ceq "format`t1`r`nfile`tgame\data\f.xml`t3`t$sha64`r`nini`tgame\config\x.ini`tK`t5`r`n") -and ($memBytes[0] -ne 0xEF))
  Check 'saved through a temporary file: no .tmp left' (-not (Test-Path -LiteralPath ($memA + '.tmp')))
  $script:Said.Clear()
  Open-L2Keep -Server $srvA -DistDir $distA -Step '10'
  Check 'read back: 2 rows, found without regard to case, no header' (($script:L2Keep.Rows.Count -eq 2) -and ($script:L2Keep.Rows['ini|GAME\Config\X.ini|k'][3] -eq '5') -and -not (Test-Said 'No record'))
  $badCases = @(
    @('unreadable bytes', [byte[]](0xFF, 0xFE, 0x00, 0x41, 0x0A), 'cannot be read'),
    @('a cut last line', $Utf8.GetBytes("format`t1`r`nini`tx`tK`t5"), 'last line is cut'),
    @('another format', $Utf8.GetBytes("format`t2`r`n"), 'another format'),
    @('a line that is not a record', $Utf8.GetBytes("format`t1`r`nnonsense`r`n"), 'line 2 is not a record'))
  foreach ($bad in $badCases) {
    [IO.File]::WriteAllBytes($memA, $bad[1])
    $script:Said.Clear()
    $threw = $false
    try { Open-L2Keep -Server $srvA -DistDir $distA -Step '10' } catch { $threw = $true }
    Check "S15 record: $($bad[0]) - no record, a log line, no exception" ((-not $threw) -and ($script:L2Keep.Rows.Count -eq 0) -and (Test-Said $bad[2]) -and (Test-Said 'No record of earlier runs'))
  }

  "== A. Set-L2Rule"
  $relT = 'game\config\T.ini'
  function Reset-KeepA {
    param([string]$srvBody, [string]$distBody, [switch]$Again)
    Remove-TestDir (Join-Path $Work 'a')
    if ($srvBody) { Write-TestFile (Join-Path $srvA $relT) $srvBody }
    if ($distBody) { Write-TestFile (Join-Path $distA $relT) $distBody }
    $script:Said.Clear()
    Open-L2Keep -Server $srvA -DistDir $distA -Step '10' -Reset:$Again
  }
  function Get-MemA { param($keyName) $rowKey = "ini|$relT|$keyName"; if ($script:L2Keep.Rows.ContainsKey($rowKey)) { return $script:L2Keep.Rows[$rowKey][3] } return $null }
  Reset-KeepA "K = 25`r`n" "K = 1`r`n"
  Check 'server = project: same, the record gets it, the core copy gets it' (((Set-L2Rule $relT 'K' '25') -eq 'same') -and ((Get-MemA 'K') -eq '25') -and ((Get-L2IniValue (Read-TestFile (Join-Path $distA $relT)) 'K') -eq '25'))
  Reset-KeepA "K = 1`r`nL = 1`r`n" "K = 1`r`nL = 1`r`n"
  $r1 = Set-L2Rule $relT 'K' '25'
  $r2 = Set-L2Rule $relT 'L' '26'
  Check 'no record, server = the core copy: written' (($r1 -eq 'written') -and ($r2 -eq 'written') -and ((Get-L2IniValue (Read-TestFile (Join-Path $srvA $relT)) 'K') -eq '25') -and ((Get-MemA 'K') -eq '25'))
  Check 'no record of the key, server = the core copy: no copy of the ini (a first run, a clean install)' ((-not (Test-Path -LiteralPath (Join-Path $script:L2Keep.EditDir $relT))) -and ($script:L2Keep.Saved -eq 0))
  Reset-KeepA "K = 1`r`n" "K = 1`r`n"
  $script:L2Keep.Rows["ini|$relT|K"] = @('ini', $relT, 'K', 'True')
  Check 'review 3: the record differs, server = the core copy - written, the ini saved first' (((Set-L2Rule $relT 'K' '25') -eq 'written') -and ((Read-TestFile (Join-Path $script:L2Keep.EditDir $relT)) -ceq "K = 1`r`n"))
  Reset-KeepA "K = 7`r`n" "K = 1`r`n"
  $script:L2Keep.Rows["ini|$relT|K"] = @('ini', $relT, 'K', '7')
  Check 'server = the record: written, no copy' (((Set-L2Rule $relT 'K' '25') -eq 'written') -and ($script:L2Keep.Saved -eq 0))
  Remove-TestDir (Join-Path $Work 'a')
  [void][IO.Directory]::CreateDirectory((Join-Path $srvA 'game\config'))
  [IO.File]::WriteAllText((Join-Path $srvA $relT), "K = 1`r`nM = 2`r`n", (New-Object Text.UTF8Encoding($true)))
  $script:Said.Clear()
  Open-L2Keep -Server $srvA -DistDir $distA -Step '10'
  $script:L2Keep.Rows["ini|$relT|K"] = @('ini', $relT, 'K', '1')
  $null = Set-L2Rule $relT 'K' '25'
  $bomBytes = [IO.File]::ReadAllBytes((Join-Path $srvA $relT))
  Check 'BOM: a file with a BOM keeps it after a write, the rest the same' (($bomBytes[0] -eq 0xEF) -and ($bomBytes[1] -eq 0xBB) -and ($bomBytes[2] -eq 0xBF) -and ($Utf8.GetString($bomBytes, 3, $bomBytes.Length - 3) -ceq "K = 25`r`nM = 2`r`n"))
  Reset-KeepA "K = 5`r`nL = 1`r`n" "K = 1`r`nL = 1`r`n"
  $before = Read-TestFile (Join-Path $srvA $relT)
  Check 'no record, server differs from the core copy: kept' ((Set-L2Rule $relT 'K' '25') -eq 'kept')
  Check 'kept: the server file not touched, the core copy has the project value, the record = the core copy' (((Read-TestFile (Join-Path $srvA $relT)) -ceq $before) -and ((Get-L2IniValue (Read-TestFile (Join-Path $distA $relT)) 'K') -eq '25') -and ((Get-MemA 'K') -eq '1'))
  Check "kept: the log line `"K: your value 5 is kept (the project's is 25)`"" (Test-Said "^  K: your value 5 is kept \(the project's is 25\)$")
  Reset-KeepA "K = 5`r`n" "K = 25`r`n"
  $script:L2Keep.Rows["ini|$relT|K"] = @('ini', $relT, 'K', '25')
  Check 'a record that differs from the server: kept, the record not changed' (((Set-L2Rule $relT 'K' '30') -eq 'kept') -and ((Get-MemA 'K') -eq '25'))
  Reset-KeepA "K = 5`r`n" ''
  Check 'no record, no core copy: kept, "nothing to compare with"' (((Set-L2Rule $relT 'K' '25') -eq 'kept') -and (Test-Said "K: your value 5 is kept \(nothing to compare with; the project's is 25\)") -and ($null -eq (Get-MemA 'K')))
  Reset-KeepA "K = 3`r`n" ''
  Check '-Was: no record, the server has an earlier value of the project: written' ((Set-L2Rule $relT 'K' '25' -Was @('2', '3')) -eq 'written')
  Reset-KeepA "K = 3`r`n" ''
  $script:L2Keep.Rows["ini|$relT|K"] = @('ini', $relT, 'K', '9')
  Check '-Was is not used when there is a record' ((Set-L2Rule $relT 'K' '25' -Was @('3')) -eq 'kept')
  Reset-KeepA "Q = 1`r`n" "Q = 1`r`n"
  $mustText = ''
  try { $null = Set-L2Rule $relT 'K' '25' -Must } catch { $mustText = $_.Exception.Message }
  Check '-Must, no key: the old error text' ($mustText -like 'key K not found in * (Mobius changed?) - tell Claude.')
  Reset-KeepA "Q = 1`r`n" "Q = 1`r`n"
  Check 'no key without -Must: absent, nothing in the record' (((Set-L2Rule $relT 'K' '25') -eq 'absent') -and ($null -eq (Get-MemA 'K')))
  Check 'no server file: nofile' ((Set-L2Rule 'game\config\None.ini' 'K' '25') -eq 'nofile')
  Reset-KeepA "K = 5`r`nL = 6`r`n" "K = 1`r`nL = 1`r`n" -Again
  $r1 = Set-L2Rule $relT 'K' '25'
  $r2 = Set-L2Rule $relT 'L' '26' -Show 'twenty-six'
  $resetCopy = Join-Path $script:L2Keep.EditDir $relT
  Check 'reset: both written, one copy of the file before the first write' (($r1 -eq 'written') -and ($r2 -eq 'written') -and ((Read-TestFile $resetCopy) -ceq "K = 5`r`nL = 6`r`n") -and ($script:L2Keep.Saved -eq 1))
  Check '-Show: the log says it instead of the value' (Test-Said '^  L = twenty-six$')
  Reset-KeepA "K = a,\`r`n`tb`r`n" ''
  Check '-Show on a kept value: "your value is kept (the project''s is <Show>)"' (((Set-L2Rule $relT 'K' 'c' -Show 'the list') -eq 'kept') -and (Test-Said "^  K: your value is kept \(nothing to compare with; the project's is the list\)$"))

  "== A. Install-L2File"
  Remove-TestDir (Join-Path $Work 'a')
  $script:Said.Clear()
  Open-L2Keep -Server $srvA -DistDir $distA -Step '10'
  $srcI = Join-Path $Work 'a\src\f.xml'
  $dstI = Join-Path $srvA 'game\data\f.xml'
  $firstI = Join-Path $srvA 'game\data_backup_l2bot\f.xml'
  $relI = 'game\data\f.xml'
  Write-TestFile $srcI 'v1'
  Check 'no file on the server: new, the mark in the record' (((Install-L2File $srcI $dstI $relI $firstI) -eq 'new') -and ((Read-TestFile $dstI) -eq 'v1') -and $script:L2Keep.Rows.ContainsKey("file|$relI") -and -not (Test-Path -LiteralPath $firstI))
  Check 'the same file: same' ((Install-L2File $srcI $dstI $relI $firstI) -eq 'same')
  Write-TestFile $srcI 'v2 longer'
  Check 'the record = the server file: replaced without a copy' (((Install-L2File $srcI $dstI $relI $firstI) -eq 'replaced') -and ((Read-TestFile $dstI) -eq 'v2 longer') -and ($script:L2Keep.Saved -eq 0))
  Write-TestFile $dstI 'mine'
  Write-TestFile $srcI 'v3'
  $installed = Install-L2File $srcI $dstI $relI $firstI
  $copyI = Join-Path $script:L2Keep.EditDir $relI
  Check 'the server file differs from the record: the copy in user_edits = the edit, the project file in place' (($installed -eq 'saved') -and ((Read-TestFile $copyI) -eq 'mine') -and ((Read-TestFile $dstI) -eq 'v3') -and (Test-Said 'your edited file is saved to'))
  [void]$script:L2Keep.Rows.Remove("file|$relI")
  Write-TestFile $dstI 'mine 2'
  Write-TestFile $firstI 'original'
  Check 'no record, data_backup_l2bot has the file: a copy, replaced' (((Install-L2File $srcI $dstI $relI $firstI) -eq 'saved') -and (Test-Said 'no record of what was installed - your edited file is saved to'))
  [void]$script:L2Keep.Rows.Remove("file|$relI")
  Write-TestFile $dstI 'mine 3'
  Check 'no record, no first copy given (kb, map): a copy' ((Install-L2File $srcI $dstI $relI) -eq 'saved')
  $stockI = Join-Path $distA $relI
  Write-TestFile $stockI "stock`r`nline"
  [void]$script:L2Keep.Rows.Remove("file|$relI")
  Remove-Item -LiteralPath $firstI -Force
  Write-TestFile $dstI "stock`nline"
  $savedBefore = $script:L2Keep.Saved
  Check 'no record, not installed yet, the file = the stock (CRLF / LF aside): the original to data_backup_l2bot, no copy' (((Install-L2File $srcI $dstI $relI $firstI) -eq 'replaced') -and ((Read-TestFile $firstI) -eq "stock`nline") -and ($script:L2Keep.Saved -eq $savedBefore))
  [void]$script:L2Keep.Rows.Remove("file|$relI")
  Remove-Item -LiteralPath $firstI -Force
  Write-TestFile $dstI 'mine 5'
  $script:Said.Clear()
  $installed = Install-L2File $srcI $dstI $relI $firstI
  Check 'review 4: no record, not installed yet, the file differs from the stock: a copy in user_edits and data_backup_l2bot, "your edited file is saved"' (($installed -eq 'saved') -and ((Read-TestFile (Join-Path $script:L2Keep.EditDir $relI)) -eq 'mine 5') -and ((Read-TestFile $firstI) -eq 'mine 5') -and (Test-Said 'your edited file is saved to'))
  [void]$script:L2Keep.Rows.Remove("file|$relI")
  Remove-Item -LiteralPath $firstI -Force
  Remove-Item -LiteralPath $stockI -Force
  Write-TestFile $dstI 'mine 6'
  Check 'review 4: no record, no stock at all: a copy in user_edits and data_backup_l2bot' (((Install-L2File $srcI $dstI $relI $firstI) -eq 'saved') -and ((Read-TestFile (Join-Path $script:L2Keep.EditDir $relI)) -eq 'mine 6') -and ((Read-TestFile $firstI) -eq 'mine 6'))
  Write-TestFile $dstI 'v3 held'
  $held = New-Object IO.FileStream($dstI, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  $heldText = ''
  $markText = ''
  try {
    try { $null = Install-L2File $srcI $dstI $relI $firstI } catch { $heldText = $_.Exception.Message }
    try { $null = Get-L2FileMark $dstI } catch { $markText = $_.Exception.Message }
  } finally { $held.Dispose() }
  Check 'review 2: a file held by a program - "the file is held by a program" (Install-L2File, Get-L2FileMark), not taken for an edit' (($heldText -like '*the file is held by a program*') -and ($markText -like '*the file is held by a program*') -and ((Read-TestFile $dstI) -eq 'v3 held'))
  Check 'Get-L2Sha = Get-FileHash (upper-case hex)' ((Get-L2Sha $srcI) -ceq (Get-FileHash -LiteralPath $srcI -Algorithm SHA256).Hash)
  # Section 10: no right to read - the real cause, not "held by a program".
  $deniedFile = Join-Path $Work 'a\denied.txt'
  Write-TestFile $deniedFile 'secret'
  $me = [Security.Principal.WindowsIdentity]::GetCurrent().Name
  $denyRule = New-Object Security.AccessControl.FileSystemAccessRule($me, [Security.AccessControl.FileSystemRights]::ReadData, [Security.AccessControl.AccessControlType]::Deny)
  $acl = Get-Acl -LiteralPath $deniedFile
  $acl.AddAccessRule($denyRule)
  Set-Acl -LiteralPath $deniedFile -AclObject $acl
  $deniedText = ''
  try { $null = Get-L2Sha $deniedFile } catch { $deniedText = $_.Exception.Message }
  $acl = Get-Acl -LiteralPath $deniedFile
  [void]$acl.RemoveAccessRule($denyRule)
  Set-Acl -LiteralPath $deniedFile -AclObject $acl
  Check "section 10: no right to read - `"Cannot read ... <the cause>`", not `"held by a program`" ($deniedText)" (($deniedText -like 'Cannot read *') -and ($deniedText -notlike '*held by a program*') -and ($deniedText.Length -gt ('Cannot read ' + $deniedFile + ' - ').Length))
  Remove-TestDir (Join-Path $srvA 'backup')
  Write-TestFile (Join-Path $srvA 'backup') 'a file where the folder comes'
  Write-TestFile $dstI 'mine 4'
  $failText = ''
  try { $null = Install-L2File $srcI $dstI $relI $firstI } catch { $failText = $_.Exception.Message }
  Check 'the copy cannot be made: an error, the user''s file not replaced' (($failText -like 'Cannot save a copy of *') -and ((Read-TestFile $dstI) -eq 'mine 4'))
  Remove-Item -LiteralPath (Join-Path $srvA 'backup') -Force

  "== A. Protect-L2Edit / Set-L2Mark"
  $editFile = Join-Path $srvA 'game\data\x.java'
  $editRow = 'file|game\data\x.java'
  $stockX = Join-Path $distA 'game\data\x.java'
  $edit40 = { param($Text) return ($Text -replace 'LEVEL = \d+', 'LEVEL = 40') }
  $edit45 = { param($Text) return ($Text -replace 'LEVEL = \d+', 'LEVEL = 45') }
  Write-TestFile $stockX "A`r`nLEVEL = 76"
  Write-TestFile $editFile "A`nLEVEL = 76"
  $plan = Protect-L2Edit $editFile 'level 40' $edit40
  Check 'no mark, the file = the stock (CRLF / LF aside): edit, the new text from the edit block' (($plan.State -eq 'edit') -and ($plan.Text -ceq "A`nLEVEL = 40"))
  Write-TestFile $editFile 'LEVEL = 40'
  Check 'the edit changes nothing: same, the file marked (also "the edit done, the record not saved")' (((Protect-L2Edit $editFile 'level 40' $edit40).State -eq 'same') -and $script:L2Keep.Rows.ContainsKey($editRow))
  Check 'the file as the mark says, the project changed its edit: edit' ((Protect-L2Edit $editFile 'level 45' $edit45).State -eq 'edit')
  Write-TestFile $editFile 'LEVEL = 60'
  $script:Said.Clear()
  $keptBefore = $script:L2Keep.Kept
  Check 'changed by the user after the mark: kept, the log line, counted' ((((Protect-L2Edit $editFile 'level 40' $edit40).State) -eq 'kept') -and (Test-Said '^  game\\data\\x\.java: your edited version is kept \(the project would set level 40\)$') -and ($script:L2Keep.Kept -eq $keptBefore + 1))
  [void]$script:L2Keep.Rows.Remove($editRow)
  Check 'review 1: no mark, the file differs from the stock and from the stock with the edit (an old install, 60 by hand): kept' (((Protect-L2Edit $editFile 'level 40' $edit40).State) -eq 'kept')
  Remove-Item -LiteralPath $stockX -Force
  Check 'no mark and no stock: kept (nothing proves it is the project''s)' (((Protect-L2Edit $editFile 'level 40' $edit40).State) -eq 'kept')
  $script:Said.Clear()
  Write-L2KeepSummary
  Check 'the summary line' (Test-Said "^Your values kept: $($script:L2Keep.Kept)\. Your edited files saved: $($script:L2Keep.Saved) -> server\\backup\\user_edits_\d{8}_\d{6}\.$")
  $script:L2Keep.Reset = $true
  $plan = Protect-L2Edit $editFile 'level 40' $edit40
  Check 'review 1: reset without a mark - a copy of the file, then edit' (($plan.State -eq 'edit') -and ((Read-TestFile (Join-Path $script:L2Keep.EditDir 'game\data\x.java')) -eq 'LEVEL = 60'))
  $script:L2Keep.Reset = $false
  $held = New-Object IO.FileStream($editFile, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  $heldText = ''
  try { $null = Protect-L2Edit $editFile 'level 40' $edit40 } catch { $heldText = $_.Exception.Message } finally { $held.Dispose() }
  Check 'review 2: an in-place file held by a program - "the file is held by a program", not "your edited version"' ($heldText -like '*the file is held by a program*')

  # ================================================================ B. step 10 on a project folder
  "== B. S1 clean install"
  $p1 = New-RulesProject 'p1'
  $origConfig = Read-TestFile (Join-Path $p1 'server\game\data\scripts\custom\events\TeamVsTeam\config.xml')
  $log = Invoke-Step $p1
  Check 'S1: SETUP 10 FINISHED' (Test-Finished $log)
  $cfgRules10 = @($Rules10 | Where-Object { $_.Rel -like 'game\config\*' })
  $wrong = @($cfgRules10 | Where-Object { ((Get-SrvValue $p1 $_.Rel $_.Key) -ne (Get-DistValue $p1 $_.Rel $_.Key)) -or (($null -ne $_.Value) -and ((Get-SrvValue $p1 $_.Rel $_.Key) -ne $_.Value)) })
  Check "S1: all $($cfgRules10.Count) config keys set on the server and in the core copy ($($wrong.Count) wrong: $(($wrong | ForEach-Object { $_.Key }) -join ', '))" ($wrong.Count -eq 0)
  Check 'S1: DropAmountMultiplierByItemId and SkillDurationList = the project' (((Get-SrvValue $p1 'game\config\Rates.ini' 'DropAmountMultiplierByItemId') -like '57,25;6656,1;*') -and ((Get-SrvValue $p1 'game\config\Player.ini' 'SkillDurationList') -ceq $Durations))
  $mem1 = Get-Memory $p1
  Check 'S1: the record has the keys, life.ini and the files' (($mem1 -match "(?m)^ini`tgame\\config\\rates\.ini`tRateXp`t25`r$") -and ($mem1 -match "(?m)^ini`tgame\\data\\aibots\\life\.ini`tPkPlayers`tany`r$") -and ($mem1 -match "(?m)^file`tgame\\data\\scripts\\custom\\events\\teamvsteam\\config\.xml`t") -and ($mem1 -match "(?m)^file`tgame\\data\\scripts\\custom\\events\\teamvsteam\\tvt\.java`t"))
  Check 'S1: no "kept", no user_edits, the summary 0 / 0 without a path' ((-not ($log -match 'is kept')) -and ((Get-EditDirs $p1).Count -eq 0) -and ($log -match 'Your values kept: 0\. Your edited files saved: 0\.\r?\n'))
  Check 'S1: the original config.xml in data_backup_l2bot, the project one on the server' (((Read-TestFile (Join-Path $p1 'server\game\data_backup_l2bot\scripts\custom\events\TeamVsTeam\config.xml')) -ceq $origConfig) -and ((Read-TestFile (Join-Path $p1 'server\game\data\scripts\custom\events\TeamVsTeam\config.xml')) -ceq '<event project="1" />'))
  Check 'S1: in-place edits done (TvT 40, SoE 10000, epics 80, C1)' (((Read-TestFile (Join-Path $p1 'server\game\data\scripts\custom\events\TeamVsTeam\TvT.java')) -match 'LEVEL = 40;') -and ((Read-TestFile (Join-Path $p1 'server\game\data\stats\skills\02000-02099.xml')) -match '<hitTime>10000<') -and ((Read-TestFile (Join-Path $p1 'server\game\data\stats\npcs\29000-29099.xml')) -match 'level="80"') -and ((Read-TestFile (Join-Path $p1 'server\game\data\stats\players\skillTrees\StartingClass\Class0.xml')) -match 'AIBOTS C1'))
  $ratesText = Read-TestFile (Join-Path $p1 'server\game\config\Rates.ini')
  $ratesStock = Get-IniSample 'game\config\Rates.ini'
  Check 'S1: Rates.ini keeps its mixed CRLF / LF line ends' ((([regex]::Matches($ratesText, "`r`n")).Count -eq ([regex]::Matches($ratesStock, "`r`n")).Count) -and (([regex]::Matches($ratesText, "(?<!`r)`n")).Count -eq ([regex]::Matches($ratesStock, "(?<!`r)`n")).Count))
  $playerText = Read-TestFile (Join-Path $p1 'server\game\config\Player.ini')
  Check 'S8: SkillDurationList - 3 stock lines -> one, no tails, NextKey and the commented example kept' (($playerText.Contains("SkillDurationList = $Durations`r`nNextKey = 1`r`n")) -and (-not $playerText.Contains('265,3600')) -and $playerText.Contains("# SkillDurationList = 1,1;\`r`n#`t2,2`r`n"))
  Check 'S8: Player.ini - every line ends with CRLF' (-not ($playerText -match "(?<!`r)`n"))
  Check 'S7: life.ini of the defaults - "already", the record has them' (($log -match 'PkPlayers already any') -and ($mem1 -match "(?m)^ini`tgame\\data\\aibots\\life\.ini`tProfessionFee3`t500000000`r$"))

  "== B. S2 second run"
  $hashServer = Get-TreeHash (Join-Path $p1 'server')
  $hashDist = Get-TreeHash (Join-Path $p1 'L2J_Mobius')
  $log = Invoke-Step $p1
  Check 'S2: FINISHED, the server folder (with the record) and the core copy byte for byte the same' ((Test-Finished $log) -and ((Get-TreeHash (Join-Path $p1 'server')) -ceq $hashServer) -and ((Get-TreeHash (Join-Path $p1 'L2J_Mobius')) -ceq $hashDist))

  "== B. S3 x25 -> x5 by step 16, a Player.ini key by hand"
  $ratesFile = Join-Path $p1 'server\game\config\Rates.ini'
  $playerFile = Join-Path $p1 'server\game\config\Player.ini'
  [IO.File]::WriteAllText($ratesFile, (Set-Val ([IO.File]::ReadAllText($ratesFile)) 'RateXp' '5'), $Utf8)
  [IO.File]::WriteAllText($playerFile, ([IO.File]::ReadAllText($playerFile)).Replace('AutoLearnSkills = True', 'AutoLearnSkills = False'), $Utf8)
  $ratesBefore = [IO.File]::ReadAllText($ratesFile)
  $playerBytes = Get-TestBytes $playerFile
  $log = Invoke-Step $p1
  Check 'S3: FINISHED; RateXp 5 and AutoLearnSkills False stay' ((Test-Finished $log) -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'RateXp') -eq '5') -and ((Get-SrvValue $p1 'game\config\Player.ini' 'AutoLearnSkills') -eq 'False'))
  Check "S3: the log lines `"RateXp: your value 5 is kept (the project's is 25)`" and the Player.ini one" (($log -match "  RateXp: your value 5 is kept \(the project's is 25\)") -and ($log -match "  AutoLearnSkills: your value False is kept \(the project's is True\)") -and ($log -match 'Your values kept: 2\.'))
  Check 'S3: the core copy has the project value' (((Get-DistValue $p1 'game\config\Rates.ini' 'RateXp') -eq '25') -and ((Get-DistValue $p1 'game\config\Player.ini' 'AutoLearnSkills') -eq 'True'))
  # ADR-0083 (owner quiz 19.12, "parity with experience"): the four drop / spoil multipliers follow the user's RateXp 5 - the parity
  # 2.5 x 2 (drop) and 1 x 5 (spoil); the rest of Rates.ini and the whole Player.ini stay as they were.
  $ratesWant = $ratesBefore
  foreach ($parityPair in @(@('DeathDropChanceMultiplier', '2.5'), @('DeathDropAmountMultiplier', '2'), @('SpoilDropChanceMultiplier', '1'), @('SpoilDropAmountMultiplier', '5'))) { $ratesWant = Set-L2IniValue $ratesWant $parityPair[0] $parityPair[1] }
  Check 'S3 (ADR-0083): the four drop / spoil keys follow the user''s RateXp 5 (2.5 x 2 and 1 x 5), the log line says so' (($ratesWant -cne $ratesBefore) -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'DeathDropChanceMultiplier') -eq '2.5') -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'SpoilDropAmountMultiplier') -eq '5') -and ($log -match 'drop and spoil follow the experience rate x5 of this server \(ADR-0083\): drop chance x2\.5 amount x2, spoil chance x1 amount x5'))
  Check 'S3: nothing else in the two files changed (Rates.ini but the four keys, Player.ini byte for byte)' ((([IO.File]::ReadAllText($ratesFile)) -ceq $ratesWant) -and ((Get-TestBytes $playerFile) -ceq $playerBytes))

  "== B. S11 adena 57,5 by step 16"
  [IO.File]::WriteAllText($ratesFile, (Set-Val ([IO.File]::ReadAllText($ratesFile)) 'ADENA' '5'), $Utf8)
  $adena = Get-SrvValue $p1 'game\config\Rates.ini' 'DropAmountMultiplierByItemId'
  $log = Invoke-Step $p1
  Check 'S11: the whole key DropAmountMultiplierByItemId kept (57,5;...), the log line' ((Test-Finished $log) -and ($adena -like '57,5;6656,1;*') -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'DropAmountMultiplierByItemId') -ceq $adena) -and ($log -match '  DropAmountMultiplierByItemId: your value 57,5;'))

  "== B. S4 the project changes a value"
  Edit-ProjectStep $p1 "'RateSp' = '25'" "'RateSp' = '30'"
  $log = Invoke-Step $p1
  Check 'S4: the untouched RateSp set to 30, RateXp 5 stays' ((Test-Finished $log) -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'RateSp') -eq '30') -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'RateXp') -eq '5') -and ($log -match '(?m)^  RateSp = 30\r?$'))

  "== B. S5 the record deleted"
  Remove-Memory $p1
  # Core 07.12b: the project's RatePartyXp / PetXpRate are 1 (multipliers on top of RateXp); the edit changes one, the other gets a new key.
  Edit-ProjectStep $p1 "'RatePartyXp' = '1'" "'RatePartyXp' = '40'"
  Edit-ProjectStep $p1 "'PetXpRate' = '1'" "'PetXpRate' = '1'; 'TestNewKey' = '7'"
  $log = Invoke-Step $p1
  Check 'S5: FINISHED, the header in the log' ((Test-Finished $log) -and ($log -match 'No record of earlier runs \(server\\setup_state\\rules_written\.txt\): a value that differs from the core tree''s copy is taken as yours\.'))
  Check 'S5: the edit kept (RateXp 5, AutoLearnSkills False), the changed RatePartyXp 40 and the new stock key TestNewKey 7 set' (((Get-SrvValue $p1 'game\config\Rates.ini' 'RateXp') -eq '5') -and ((Get-SrvValue $p1 'game\config\Player.ini' 'AutoLearnSkills') -eq 'False') -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'RatePartyXp') -eq '40') -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'TestNewKey') -eq '7'))

  "== B. S6 no record and the core tree cloned again"
  Remove-Memory $p1
  Write-TestFile (Join-Path $p1 "$DistRel\game\config\Rates.ini") (Get-IniSample 'game\config\Rates.ini')
  Edit-ProjectStep $p1 "'RateSp' = '30'" "'RateSp' = '35'"
  $log = Invoke-Step $p1
  Check 'S6: RateSp 30 of the project kept (the known false "yours"), the log line' ((Test-Finished $log) -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'RateSp') -eq '30') -and ($log -match "  RateSp: your value 30 is kept \(the project's is 35\)"))
  Remove-Memory $p1
  Write-TestFile (Join-Path $p1 "$DistRel\game\config\Rates.ini") (Get-IniSample 'game\config\Rates.ini')
  Edit-ProjectStep $p1 '$rulesWas = @{}' "`$rulesWas = @{ 'RateSp' = @('25', '30') }"
  $log = Invoke-Step $p1
  Check 'S6: with -Was 30 - RateSp set to 35, RateXp 5 still kept' ((Test-Finished $log) -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'RateSp') -eq '35') -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'RateXp') -eq '5'))

  "== B. S14 TvT.java edited by hand after the build"
  $tvt = Join-Path $p1 'server\game\data\scripts\custom\events\TeamVsTeam\TvT.java'
  [IO.File]::WriteAllText($tvt, ([IO.File]::ReadAllText($tvt)).Replace('LEVEL = 40;', 'LEVEL = 60;'), $Utf8)
  $log = Invoke-Step $p1
  Check 'S14: 60 stays, "your edited version is kept"' ((Test-Finished $log) -and ((Read-TestFile $tvt) -match 'LEVEL = 60;') -and ($log -match 'game\\data\\scripts\\custom\\events\\TeamVsTeam\\TvT\.java: your edited version is kept \(the project would set min level 40\)'))
  $log = Invoke-Step $p1
  Check 'S14: the second run - the same' ((Test-Finished $log) -and ((Read-TestFile $tvt) -match 'LEVEL = 60;') -and ($log -match 'TvT\.java: your edited version is kept'))

  "== B. S16 / S14 -ResetRules"
  $log = Invoke-Step $p1 -ResetRules
  Check 'S16: FINISHED, the project values back (RateXp 25, AutoLearnSkills True, adena x25, RateSp 35)' ((Test-Finished $log) -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'RateXp') -eq '25') -and ((Get-SrvValue $p1 'game\config\Player.ini' 'AutoLearnSkills') -eq 'True') -and ((Get-SrvValue $p1 'game\config\Rates.ini' 'DropAmountMultiplierByItemId') -like '57,25;*') -and -not ($log -match 'is kept'))
  $ratesCopy = Find-EditCopy $p1 'game\config\Rates.ini'
  $playerCopy = Find-EditCopy $p1 'game\config\Player.ini'
  Check 'S16: copies of Rates.ini and Player.ini with the user values in user_edits' ($ratesCopy -and $playerCopy -and ((Get-L2IniValue (Read-TestFile $ratesCopy) 'RateXp') -eq '5') -and ((Get-L2IniValue (Read-TestFile $playerCopy) 'AutoLearnSkills') -eq 'False'))
  $tvtCopy = Find-EditCopy $p1 'game\data\scripts\custom\events\TeamVsTeam\TvT.java'
  Check 'S14: -ResetRules - the copy with 60 in user_edits, the server has 40' ($tvtCopy -and ((Read-TestFile $tvtCopy) -match 'LEVEL = 60;') -and ((Read-TestFile $tvt) -match 'LEVEL = 40;'))
  Check 'S16: the record has "flag reset09 1"' ((Get-Memory $p1) -match "(?m)^flag`treset09`t1`r$")
  $autoPlay = Join-Path $p1 'server\game\config\Custom\AutoPlay.ini'
  [IO.File]::WriteAllText($autoPlay, ([IO.File]::ReadAllText($autoPlay)).Replace('EnableAutoPlay = False', 'EnableAutoPlay = Maybe'), $Utf8)
  $script:Said.Clear()
  Open-L2Keep -Server (Join-Path $p1 'server') -DistDir (Join-Path $p1 $DistRel) -Step '09'
  Check 'S16: Open-L2Keep -Step 09 with the flag - reset, the flag taken off' ($script:L2Keep.Reset -and -not $script:L2Keep.Rows.ContainsKey('flag|reset09') -and (Test-Said 'Reset asked by setup\\10_server_rules\.bat -ResetRules'))
  $r09 = Set-L2Rule 'game\config\Custom\AutoPlay.ini' 'EnableAutoPlay' 'True'
  Check 'S16: step 09 key of the user in the reset - written, a copy of AutoPlay.ini' (($r09 -eq 'written') -and ((Get-SrvValue $p1 'game\config\Custom\AutoPlay.ini' 'EnableAutoPlay') -eq 'True') -and ((Get-L2IniValue (Read-TestFile (Find-EditCopy $p1 'game\config\Custom\AutoPlay.ini')) 'EnableAutoPlay') -eq 'Maybe'))
  Save-L2Keep
  Open-L2Keep -Server (Join-Path $p1 'server') -DistDir (Join-Path $p1 $DistRel) -Step '09'
  Check 'S16: saved without the flag - the next step 09 is not a reset' ((-not ((Get-Memory $p1) -match 'reset09')) -and -not $script:L2Keep.Reset)

  "== B. P2: an old install (no record), the user's own values"
  $ownList = "SkillDurationList = 1204,7200;\`r`n`t1040,7200`r`n"
  $p2 = New-RulesProject 'p2' "# life`r`nPkPlayers = grudge`r`n" $ownList
  $lifeFile = Join-Path $p2 'server\game\data\aibots\life.ini'
  $lifeBytes = Get-TestBytes $lifeFile
  # Review 1 / 4 on an old install: TvT.java 60 by hand, the epics already 80 by an older build, a datapack file the user made himself
  # that the overlay brings too (no stock in the core tree).
  $tvt2 = Join-Path $p2 'server\game\data\scripts\custom\events\TeamVsTeam\TvT.java'
  Write-TestFile $tvt2 $StockTvT.Replace('LEVEL = 76;', 'LEVEL = 60;')
  Write-TestFile (Join-Path $p2 'server\game\data\stats\npcs\29000-29099.xml') $StockNpcs.Replace('level="40"', 'level="80"')
  Write-TestFile (Join-Path $p2 'server\game\data\multisell\200.xml') '<list mine="200" />'
  Write-TestFile (Join-Path $p2 'src\datapack\multisell\200.xml') '<list project="200" />'
  $log = Invoke-Step $p2
  Check 'review 1: first run, TvT.java 60 by hand without a record - kept, "your edited version is kept"' ((Test-Finished $log) -and ((Read-TestFile $tvt2) -match 'LEVEL = 60;') -and ($log -match 'TvT\.java: your edited version is kept \(the project would set min level 40\)'))
  Check 'review 1: first run, the epics already edited by an older build - "already level 80", not "yours"; SoE (= stock) edited' (($log -match 'minor epics already level 80') -and -not ($log -match '29000-29099\.xml: your edited version') -and ((Read-TestFile (Join-Path $p2 'server\game\data\stats\skills\02000-02099.xml')) -match '<hitTime>10000<'))
  $ms200 = Find-EditCopy $p2 'game\data\multisell\200.xml'
  Check 'review 4: an overlay file of the user without a stock - a copy in user_edits, data_backup_l2bot, "your edited file is saved", the project file in place' ($ms200 -and ((Read-TestFile $ms200) -ceq '<list mine="200" />') -and ((Read-TestFile (Join-Path $p2 'server\game\data_backup_l2bot\multisell\200.xml')) -ceq '<list mine="200" />') -and ($log -match 'multisell\\200\.xml: no record of what was installed - your edited file is saved to') -and ((Read-TestFile (Join-Path $p2 'server\game\data\multisell\200.xml')) -ceq '<list project="200" />'))
  Check 'S7: life.ini PkPlayers grudge without a record - kept, "nothing to compare with"' ((Test-Finished $log) -and ($log -match "  PkPlayers: your value grudge is kept \(nothing to compare with; the project's is any\)"))
  Check 'S7: no fee keys in life.ini - the file byte for byte untouched, nothing in the record for them' (((Get-TestBytes $lifeFile) -ceq $lifeBytes) -and -not ((Get-Memory $p2) -match 'ProfessionFee'))
  $p2Player = Read-TestFile (Join-Path $p2 'server\game\config\Player.ini')
  Check 'S8: the user''s own multi-line SkillDurationList kept as it is' ($p2Player.Contains($ownList + 'NextKey = 1') -and ($log -match "  SkillDurationList: your value is kept \(the project's is 129 buffs, songs and dances x 7200 s\)"))
  Check 'P2: the stock keys set (server = core copy before)' ((Get-SrvValue $p2 'game\config\Rates.ini' 'RateXp') -eq '25')

  "== B. S9 a changed overlay file and a kb file"
  $cfgXml = Join-Path $p2 'server\game\data\scripts\custom\events\TeamVsTeam\config.xml'
  $kbA = Join-Path $p2 'server\game\data\aibots\kb\a.json'
  Write-TestFile $cfgXml '<event mine="1" />'
  Write-TestFile $kbA '{"a": "mine"}'
  Write-TestFile (Join-Path $p2 'src\datapack\multisell\100.xml') '<list project="2" />'
  $log = Invoke-Step $p2
  $cfgCopy = Find-EditCopy $p2 'game\data\scripts\custom\events\TeamVsTeam\config.xml'
  $kbCopy = Find-EditCopy $p2 'game\data\aibots\kb\a.json'
  Check 'S9: the copies in user_edits = the edits, the project files on the server' ((Test-Finished $log) -and $cfgCopy -and $kbCopy -and ((Read-TestFile $cfgCopy) -ceq '<event mine="1" />') -and ((Read-TestFile $kbCopy) -ceq '{"a": "mine"}') -and ((Read-TestFile $cfgXml) -ceq '<event project="1" />') -and ((Read-TestFile $kbA) -ceq '{"a": 1}'))
  Check 'S9: the log lines for both' (($log -match 'scripts\\custom\\events\\TeamVsTeam\\config\.xml: your edited file is saved to') -and ($log -match 'aibots\\kb\\a\.json: your edited file is saved to'))
  Check 'S9: the untouched multisell of a new version replaced without a copy' (((Read-TestFile (Join-Path $p2 'server\game\data\multisell\100.xml')) -ceq '<list project="2" />') -and ($null -eq (Find-EditCopy $p2 'game\data\multisell\100.xml')))
  foreach ($dir in (Get-EditDirs $p2)) { Remove-TestDir $dir.FullName }
  Remove-Memory $p2
  Write-TestFile $cfgXml '<event mine="2" />'
  $log = Invoke-Step $p2
  $cfgCopy = Find-EditCopy $p2 'game\data\scripts\custom\events\TeamVsTeam\config.xml'
  Check 'S9: no record, the file is in data_backup_l2bot - a copy ("no record of what was installed"), the untouched kb b.json - no copy' ((Test-Finished $log) -and $cfgCopy -and ((Read-TestFile $cfgCopy) -ceq '<event mine="2" />') -and ($log -match 'config\.xml: no record of what was installed - your edited file is saved') -and ($null -eq (Find-EditCopy $p2 'game\data\aibots\kb\b.json')))

  "== B. S12 step 14, the project changes RateXp, step 10, step 14 undo, step 10"
  $log14 = Invoke-Step $p2 '14_craftlab_rates'
  Check 'S12: step 14 done' ($log14 -match 'Done\. Start the server')
  Edit-ProjectStep $p2 "'RateXp' = '25'" "'RateXp' = '30'"
  $log = Invoke-Step $p2
  $labFile = Join-Path $p2 'server\backup\craftlab\Rates.ini'
  Check 'S12: RateXp 30 on the server and in the lab backup' ((Test-Finished $log) -and ((Get-SrvValue $p2 'game\config\Rates.ini' 'RateXp') -eq '30') -and ((Get-L2IniValue (Read-TestFile $labFile) 'RateXp') -eq '30'))
  $labCopy = Find-EditCopy $p2 'backup\craftlab\Rates.ini'
  Check 'review 6: the lab backup saved to user_edits before its first change (RateXp 25 in the copy)' ($labCopy -and ((Get-L2IniValue (Read-TestFile $labCopy) 'RateXp') -eq '25') -and ($log -match 'a copy of the lab backup is saved to'))
  # The user's x9 by step 16 (it mirrors its values into the lab backup), then -ResetRules.
  $ratesFile2 = Join-Path $p2 'server\game\config\Rates.ini'
  [IO.File]::WriteAllText($ratesFile2, (Set-Val ([IO.File]::ReadAllText($ratesFile2)) 'RateSp' '9'), $Utf8)
  [IO.File]::WriteAllText($labFile, (Set-Val ([IO.File]::ReadAllText($labFile)) 'RateSp' '9'), $Utf8)
  $log = Invoke-Step $p2 -ResetRules
  $labCopy = Find-EditCopy $p2 'backup\craftlab\Rates.ini'
  Check 'review 6: -ResetRules with the lab backup - RateSp 25 on the server and in the lab backup, the lab copy with 9 in user_edits' ((Test-Finished $log) -and ((Get-SrvValue $p2 'game\config\Rates.ini' 'RateSp') -eq '25') -and ((Get-L2IniValue (Read-TestFile $labFile) 'RateSp') -eq '25') -and $labCopy -and ((Get-L2IniValue (Read-TestFile $labCopy) 'RateSp') -eq '9'))
  $log14 = Invoke-Step $p2 '14_craftlab_rates' -Undo
  $log = Invoke-Step $p2
  Check 'S12: after 14 undo and step 10 - RateXp 30, no "kept" line for it' ((Test-Finished $log) -and ((Get-SrvValue $p2 'game\config\Rates.ini' 'RateXp') -eq '30') -and -not ($log -match 'RateXp: your value'))

  "== B. P3: no life.ini; stale record; a broken record; a copy that cannot be made"
  $p3 = New-RulesProject 'p3' ''
  $log = Invoke-Step $p3
  Check 'S7: no life.ini - the old log line' ((Test-Finished $log) -and ($log -match 'life\.ini not there yet - the server writes it'))
  $memFile3 = Join-Path $p3 'server\setup_state\rules_written.txt'
  [IO.File]::WriteAllText($memFile3, ([IO.File]::ReadAllText($memFile3)).Replace("`tRateXp`t25`r`n", "`tRateXp`t99`r`n"), $Utf8)
  Edit-ProjectStep $p3 "'RateXp' = '25'" "'RateXp' = '30'"
  $log = Invoke-Step $p3
  $ratesCopy3 = Find-EditCopy $p3 'game\config\Rates.ini'
  Check 'S13: a stale record, server = core copy - set' ((Test-Finished $log) -and ((Get-SrvValue $p3 'game\config\Rates.ini' 'RateXp') -eq '30') -and -not ($log -match 'is kept'))
  Check 'S13 / review 3: decided by the core copy alone - the Rates.ini before the write in user_edits (RateXp 25)' ($ratesCopy3 -and ((Get-L2IniValue (Read-TestFile $ratesCopy3) 'RateXp') -eq '25'))
  # Review 5: the edit was made but the record was not saved - the record still has the stock TvT.java.
  $tvtStock3 = Join-Path $p3 "$DistRel\game\data\scripts\custom\events\TeamVsTeam\TvT.java"
  $stockRow = "file`tgame\data\scripts\custom\events\teamvsteam\tvt.java`t$((Get-Item -LiteralPath $tvtStock3).Length)`t$((Get-FileHash -LiteralPath $tvtStock3 -Algorithm SHA256).Hash)"
  $memRows = [regex]::Replace([IO.File]::ReadAllText($memFile3), "(?m)^file`tgame\\data\\scripts\\custom\\events\\teamvsteam\\tvt\.java`t[^\r\n]*", $stockRow.Replace('$', '$$'))
  [IO.File]::WriteAllText($memFile3, $memRows, $Utf8)
  $log = Invoke-Step $p3
  $tvt3 = Join-Path $p3 'server\game\data\scripts\custom\events\TeamVsTeam\TvT.java'
  Check 'review 5: the edit done, the record not saved - no false "yours", the record now has the file as it is' ((Test-Finished $log) -and ($memRows.Contains($stockRow)) -and -not ($log -match 'TvT\.java: your edited version') -and ((Get-Memory $p3).Contains("`t$((Get-Item -LiteralPath $tvt3).Length)`t$((Get-FileHash -LiteralPath $tvt3 -Algorithm SHA256).Hash)")))
  [IO.File]::WriteAllBytes($memFile3, [byte[]](0x00, 0xFF, 0xC3, 0x28, 0x0D))
  $log = Invoke-Step $p3
  Check 'S15: a garbage record - FINISHED, "cannot be used", the header, a good record after' ((Test-Finished $log) -and ($log -match 'cannot be used') -and ($log -match 'No record of earlier runs') -and ((Get-Memory $p3) -match "^format`t1`r`n"))
  $memText = [IO.File]::ReadAllText($memFile3)
  [IO.File]::WriteAllText($memFile3, $memText.Substring(0, $memText.Length - 7), $Utf8)
  $log = Invoke-Step $p3
  Check 'S15: a cut last line - FINISHED, "its last line is cut", the header' ((Test-Finished $log) -and ($log -match 'its last line is cut') -and ($log -match 'No record of earlier runs'))
  $cfgXml3 = Join-Path $p3 'server\game\data\scripts\custom\events\TeamVsTeam\config.xml'
  Write-TestFile $cfgXml3 '<event mine="3" />'
  Remove-TestDir (Join-Path $p3 'server\backup')
  Write-TestFile (Join-Path $p3 'server\backup') 'a file where the folder comes'
  $log = Invoke-Step $p3
  Check 'S10: the copy cannot be made - SETUP 10 FAILED, the user''s file not replaced' (((Get-LastLine $log) -match '^SETUP 10 FAILED: Cannot save a copy of ') -and ((Read-TestFile $cfgXml3) -ceq '<event mine="3" />'))
  Remove-Item -LiteralPath (Join-Path $p3 'server\backup') -Force

  "== B. the chain 09 -> 10 (the real step 09, a fake ant.bat instead of Ant)"
  $p4 = New-RulesProject 'p4' -With09
  $log9 = Invoke-Step $p4 '09_build_bots'
  $mem4 = Get-Memory $p4
  $built4 = Join-Path $p4 'server\setup_state\bots_built.txt'
  $inputs4 = @(Get-ChildItem -LiteralPath (Join-Path $p4 'src') -Recurse -File).Count + @(Get-ChildItem -LiteralPath (Join-Path $p4 'kb') -Filter *.json -File).Count + @('09_build_bots.ps1', '09_build_record.ps1', '10_server_rules.ps1', '10_rules_keep.ps1' | Where-Object { Test-Path -LiteralPath (Join-Path $p4 "setup\$_") }).Count
  $verdict4 = Compare-L2BuildRecord $p4 $built4 @{}
  Check "03.12: a finished 09 writes the build record ($inputs4 inputs; its log line), the project against it: same" ((Test-Path -LiteralPath $built4 -PathType Leaf) -and ($log9 -match "(?m)^  build record: $inputs4 files -> server\\setup_state\\bots_built\.txt\r?$") -and ($verdict4.State -eq 'same'))
  Write-TestFile (Join-Path $p4 'src\aibots\AiTest.java') 'class AiTest { int changed; }'
  $verdict4 = Compare-L2BuildRecord $p4 $built4 @{}
  Check '03.12: src\aibots\AiTest.java edited after the build: changed (that file)' (($verdict4.State -eq 'changed') -and ((@($verdict4.Changed) -join '|') -eq 'src\aibots\AiTest.java'))
  Check 'chain: SETUP 09 FINISHED, the jars of the build zip deployed, step 10 ran inside (its FINISHED in the 09 log)' (((Get-LastLine $log9) -match '^SETUP 09 FINISHED') -and ((Read-TestFile (Join-Path $p4 'server\libs\GameServer.jar')) -ceq 'jar libs/GameServer.jar') -and ($log9 -match '(?m)^SETUP 10 FINISHED'))
  Check 'chain: the rows of step 09 survive the save of step 10 (AutoPlay.ini key, the map page, kb) next to the rows of step 10' (($mem4 -match "(?m)^ini`tgame\\config\\custom\\autoplay\.ini`tEnableAutoPlay`tTrue`r$") -and ($mem4 -match "(?m)^file`tgame\\data\\aibots\\map\\index\.html`t") -and ($mem4 -match "(?m)^file`tgame\\data\\aibots\\kb\\a\.json`t") -and ($mem4 -match "(?m)^ini`tgame\\config\\rates\.ini`tRateXp`t25`r$"))
  $held10 = New-Object IO.FileStream((Join-Path $p4 'setup\logs\10_server_rules.log'), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
  try { $log9 = Invoke-Step $p4 '09_build_bots' } finally { $held10.Dispose() }
  Check 'section 10: the log of step 10 cannot be written anew (its old FINISHED stays) - SETUP 09 FAILED: step 10 failed, "not written by this run"' (((Get-LastLine $log9) -match '^SETUP 09 FAILED: step 10 failed - see 10_server_rules\.log$') -and ($log9 -match 'logs\\10_server_rules\.log was not written by this run \(step 10 exit code 1\)') -and ((Read-TestFile (Join-Path $p4 'setup\logs\10_server_rules.log')) -match '(?m)^SETUP 10 FINISHED'))
  Check '03.12: a 09 that failed (after the sources) leaves no build record - the wizard asks for a rebuild' ((-not (Test-Path -LiteralPath $built4)) -and ((Compare-L2BuildRecord $p4 $built4 @{}).State -eq 'none'))
  Remove-Item -LiteralPath (Join-Path $p4 'server\game\data\stats\players\skillTrees\StartingClass\Class8.xml') -Force
  $log9 = Invoke-Step $p4 '09_build_bots'
  Check 'review 2: step 10 failed inside 09 - SETUP 09 FAILED: step 10 failed - see 10_server_rules.log' (((Get-LastLine $log9) -match '^SETUP 09 FAILED: step 10 failed - see 10_server_rules\.log$') -and ($log9 -match '(?m)^SETUP 10 FAILED: expected 9 starting class skill trees'))
  Check '03.12: the second failed 09 - still no build record' (-not (Test-Path -LiteralPath $built4))
  $p5 = New-RulesProject 'p5' -With09
  Remove-Item -LiteralPath (Join-Path $p5 'setup\09_build_record.ps1') -Force
  $log9 = Invoke-Step $p5 '09_build_bots'
  Check '03.12: setup\09_build_record.ps1 missing - SETUP 09 FAILED before any change (no sources copied, no jars)' (((Get-LastLine $log9) -match '^SETUP 09 FAILED: setup\\09_build_record\.ps1 not found') -and (-not (Test-Path -LiteralPath (Join-Path $p5 'L2J_Mobius\L2J_Mobius_CT_0_Interlude\java\org\l2jmobius\gameserver\aibots'))) -and (-not (Test-Path -LiteralPath (Join-Path $p5 'server\libs\GameServer.jar'))))

  # ================================================================ S17 static
  "== S17 static checks"
  foreach ($stepFile in $Step09, $Step10) {
    $stepText = [IO.File]::ReadAllText($stepFile)
    $leaf = [IO.Path]::GetFileName($stepFile)
    Check "${leaf}: no function Set-Ini, no Copy-Item `$f.FullName" ((-not ($stepText -match 'function\s+Set-Ini')) -and (-not $stepText.Contains('Copy-Item $f.FullName')))
    $logFn = (Get-Ast $stepFile).FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'Log') }, $true) | Select-Object -First 1
    Check "${leaf}: Log declares param()" ($logFn -and $logFn.Body.ParamBlock -and -not $logFn.Parameters)
  }
  $text09 = [IO.File]::ReadAllText($Step09)
  Check '09: Log writes with Add-Content -LiteralPath' ($text09 -match 'function Log \{\r?\n  param\(\$m\)\r?\n  Write-Host \$m; Add-Content -LiteralPath \$LogFile')
  $posCheck = $text09.IndexOf('server\ is not unpacked yet')
  $posDot = $text09.IndexOf('. $keepScript')
  Check '09: 10_rules_keep.ps1 is dot-sourced after the "not unpacked yet" check, a throw when it is missing' (($posCheck -gt 0) -and ($posDot -gt $posCheck) -and ($text09 -match "if \(-not \(Test-Path -LiteralPath \`$keepScript -PathType Leaf\)\) \{ throw "))
  Check "09: 10 calls of Set-L2Rule, none with -Must ($($Rules09.Count))" (($Rules09.Count -eq 10) -and -not ($Rules09 | Where-Object { $_.Flags -contains 'Must' }))
  Check '09: judges step 10 by its exit code and the last SETUP 10 line of a log of this run' ($text09.Contains("(?m)^SETUP 10 (FINISHED|FAILED)") -and $text09.Contains("throw 'step 10 failed - see 10_server_rules.log'") -and $text09.Contains('$code10 = $LASTEXITCODE') -and $text09.Contains('$Started09.AddMilliseconds(-1)'))
  Check '09: every write of its log with -LiteralPath (no Add-Content / Set-Content -Path $LogFile)' (-not ($text09 -match '(Add|Set)-Content -Path \$LogFile'))
  $setLog10 = @((Get-Ast $Step10).FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Set-Content') }, $true))
  $insideTry = @($setLog10 | Where-Object { $up = $_.Parent; while ($up -and ($up -isnot [System.Management.Automation.Language.TryStatementAst])) { $up = $up.Parent }; $null -ne $up })
  Check '10: the log is written anew inside try (one Set-Content), then exit 1 when it cannot be' (($setLog10.Count -eq 1) -and ($insideTry.Count -eq 1) -and ($setLog10[0].Extent.Text -match '-LiteralPath \$LogFile .*-ErrorAction Stop'))
  $text10 = [IO.File]::ReadAllText($Step10)
  # 04.12: Core 03.12b added section 13 (DispelRandom registered in EffectMasterHandler, the cancel skills) - two more protected edits.
  Check '10: steps 4 / 5 / 6 / 11 / 13 call Protect-L2Edit with an edit block (6 calls), no edit without it' (([regex]::Matches($text10, 'Protect-L2Edit \$\S+ [^\r\n]* \$edit(C1|Event|Soe|Epics|Emh|Cancel)').Count -eq 6) -and (@((Get-Ast $Step10).FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Protect-L2Edit') }, $true)).Count -eq 6))
  Check '03.12: 09 - the old build record removed before the sources are copied, the new one saved right before SETUP 09 FINISHED' (Test-BuildRecordOrder $text09)
  $removeLine = "try { Remove-Item -LiteralPath `$buildRecord -Force -ErrorAction Stop }"
  $syncLine = "  Sync-L2BotSources (Join-Path `$Root 'src\aibots')"
  $saveLine = "  try { Save-L2BuildRecord `$buildRecord `$buildSnapshot.Text }"
  $finishLine = "  Log ""``nSETUP 09 FINISHED"
  Check '03.12 spoil: the lines the spoiled copies move are in 09' ($text09.Contains($removeLine) -and $text09.Contains('  # 3. Hooks') -and $text09.Contains('  # 9. Core 18.11e') -and $text09.Contains($syncLine) -and $text09.Contains($saveLine) -and $text09.Contains($finishLine))
  $lateRemove = $text09.Replace('  # 3. Hooks', "  Remove-Item -LiteralPath `$buildRecord -Force -ErrorAction Stop`r`n  # 3. Hooks").Replace($removeLine, 'try { $null = 1 }')
  $lateSave = $text09.Replace($saveLine, '  try { $null = 1 }').Replace('  # 9. Core 18.11e', "  Save-L2BuildRecord `$buildRecord `$buildSnapshot.Text`r`n  # 9. Core 18.11e")
  Check '03.12 spoil caught: the removal after the copy of the sources - the order check fails' (-not (Test-BuildRecordOrder $lateRemove))
  Check '03.12 spoil caught: the save before another command (not right before SETUP 09 FINISHED) - the order check fails' (-not (Test-BuildRecordOrder $lateSave))
  Check '09: the record saved once, before step 8' (([regex]::Matches($text09, '(?m)^\s*Save-L2Keep\s*$').Count -eq 1) -and ($text09.IndexOf('Save-L2Keep') -lt $text09.IndexOf('# 8. Server rules')))
  Check '10: every config key with -Must, life.ini with -ServerOnly' ((-not ($Rules10 | Where-Object { ($_.Rel -like 'game\config\*') -and ($_.Flags -notcontains 'Must') })) -and (-not ($Rules10 | Where-Object { ($_.Rel -like '*life.ini') -and ($_.Flags -notcontains 'ServerOnly') })))
  $keepTree = Get-Ast $KeepFile
  $topLevel = @($keepTree.EndBlock.Statements)
  $keepFns = @($keepTree.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true))
  Check "10_rules_keep.ps1: only functions at the top level ($($topLevel.Count)), each with param()" ((-not $keepTree.ParamBlock) -and (-not $keepTree.BeginBlock) -and (-not $keepTree.ProcessBlock) -and (-not ($topLevel | Where-Object { $_ -isnot [System.Management.Automation.Language.FunctionDefinitionAst] })) -and (-not ($keepFns | Where-Object { (-not $_.Body.ParamBlock) -or $_.Parameters })))
  $adrFns = @('Open-L2Keep', 'Save-L2Keep', 'Get-L2IniValue', 'Set-L2IniValue', 'Set-L2Rule', 'Get-L2FileMark', 'Save-L2UserEdit', 'Install-L2File', 'Protect-L2Edit', 'Set-L2Mark', 'Write-L2KeepSummary')
  $noFns = @($adrFns | Where-Object { $fnName = $_; -not ($keepFns | Where-Object { $_.Name -eq $fnName }) })
  Check "10_rules_keep.ps1: the 11 functions of ADR-0011 are there ($($noFns -join ', '))" ($noFns.Count -eq 0)
  $parseFiles = @($Step09, $Step10, $KeepFile, $RecordFile, $Step14, $Step16, $PSCommandPath)
  $parseBad = @($parseFiles | Where-Object { $errs = $null; $tokens = $null; [void][System.Management.Automation.Language.Parser]::ParseFile($_, [ref]$tokens, [ref]$errs); $errs.Count -gt 0 })
  Check "parse without errors: 09, 10, 10_rules_keep, 14, 16, this harness ($($parseBad.Count) bad)" ($parseBad.Count -eq 0)
  $asciiFiles = @($Step09, $Step10, $KeepFile, $RecordFile, (Join-Path $SetupDir '10_server_rules.bat'), $PSCommandPath)
  $nonAscii = @($asciiFiles | Where-Object { [Text.Encoding]::GetEncoding(28591).GetString([IO.File]::ReadAllBytes($_)) -match '[^\x00-\x7F]' })
  Check "ASCII only: 09, 10, 10_rules_keep, 09_build_record, 10_server_rules.bat, this harness ($($nonAscii.Count) not)" ($nonAscii.Count -eq 0)
  $text16 = [IO.File]::ReadAllText($Step16)
  Check '16: the head line "steps 09 / 10 do not touch these values", Get-Val / Set-Val with param()' (($text16 -match 'steps 09 / 10 do not touch these values') -and ($text16 -match 'function Get-Val \{\r?\n  param\(') -and ($text16 -match 'function Set-Val \{\r?\n  param\('))
  Check '10_server_rules.bat passes its arguments (%*)' (([IO.File]::ReadAllText((Join-Path $SetupDir '10_server_rules.bat'))) -match '10_server_rules\.ps1" %\*')
  $lifeRules = @($Rules10 | Where-Object { $_.Rel -eq 'game\data\aibots\life.ini' })
  $lifeWrong = @($lifeRules | Where-Object { ($null -eq $_.Value) -or ($LifeDefaults[$_.Key] -cne $_.Value) })
  Check "S17: the $($lifeRules.Count) life.ini values of step 10 = AiLife.DEFAULT_CONFIG ($(($lifeWrong | ForEach-Object { $_.Key }) -join ', '))" (($lifeRules.Count -eq 8) -and ($lifeWrong.Count -eq 0))
  foreach ($pair in @(@($Step09, $KeepFile), @($Step10, $KeepFile), @($PSCommandPath, $KeepFile), @($Step09, $RecordFile), @($PSCommandPath, $RecordFile))) {
    $clash = @(Get-NameClash $pair)
    Check "variable names differ in more than case: $([IO.Path]::GetFileName($pair[0])) + $([IO.Path]::GetFileName($pair[1])) ($($clash -join ', '))" ($clash.Count -eq 0)
  }
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -eq 0) { "ALL OK, $($script:Checks)" } else { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
