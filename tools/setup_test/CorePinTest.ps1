# Checks the pinned Mobius core (13.12, owner quiz 13.12): setup\01_core_pin.ps1 with the real steps 01 and 09 in temporary projects.
#  "Mobius" is a local bare repository (file:// address - a bare path makes git ignore --depth / --filter) with the folders
#  L2J_Mobius_CT_0_Interlude and L2J_Mobius_Classic_Interlude and two commits: A (the pinned one, not the tip) and B (the tip; the anchor
#  of hook H2 in RequestJoinParty.java changed). JDK and Ant are fakes (tools\jdk-27-test, tools\apache-ant-1.10.15 - its ant.bat puts a
#  prepared build zip in place and fails, as Ant does, on a leftover zip*.tmp or a broken zip). The copy of the pin file names A.
#  Each step runs in its own powershell through a wrapper that answers the steps' question to Windows about running java servers.
#  Scenarios 1-24 run the steps (14-17: the mark with a deleted L2J_Mobius or a tree at the pinned commit, a running server - faked by
#  the wrapper with -FakeServer; 18: a broken first checkout; 19-20: a running server in the switch and at a tree at the pinned commit;
#  21: a finished step 09 takes the mark away; 22: the database mark there already; 23: L2J_Mobius with files and no .git; 24: the mark
#  with reason ant - commit C on a side branch, the fake Ant fails while tools\apache-ant-1.10.15\bin\fail_ant.txt is there),
#  25 reads the sources, 26 spoils copies of the pin file - each spoil must fail its scenario. 27-30 (28.12, ADR-2011): the key -Fresh of
#  step 01 - a damaged tree taken anew; a failure (no answer, Ant, a held file) puts the old tree back; the run killed at four points and
#  run again; -Fresh with the mark of step 09. 31-33 (28.12): a stopped -Fresh, then a plain run that has built the core - the old
#  tree goes and a later -Fresh without an answer keeps the whole one; a failure before section 3 moves nothing; -Fresh over a core that
#  is not the pinned one names both. Spoils of step 01 for each.
#  No network; the real setup\, server\ and L2J_Mobius\ of the project are only read. Needs git (none: SKIPPED, exit code 2).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\CorePinTest.ps1
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$SetupDir = Join-Path $Root 'setup'
$PinFile = Join-Path $SetupDir '01_core_pin.ps1'
$Step01 = Join-Path $SetupDir '01_setup.ps1'
$Step02 = Join-Path $SetupDir '02_database.ps1'
$Step09 = Join-Path $SetupDir '09_build_bots.ps1'
$RecordFile = Join-Path $SetupDir '09_build_record.ps1'
$Step10 = Join-Path $SetupDir '10_server_rules.ps1'
$KeepFile = Join-Path $SetupDir '10_rules_keep.ps1'
$Step14 = Join-Path $SetupDir '14_craftlab_rates.ps1'
$WizSteps = Join-Path $SetupDir '00_wizard_steps.ps1'
$WizText = Join-Path $SetupDir '00_wizard_text.json'
$AiLifeJava = Join-Path $Root 'src\aibots\AiLife.java'
$Utf8 = New-Object Text.UTF8Encoding($false)

cmd /c "git --version >nul 2>&1"
if ($LASTEXITCODE -ne 0) { 'CORE PIN TEST SKIPPED (no git)'; exit 2 }

$Work = Join-Path $env:TEMP ("l2corepin_" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$script:Checks = 0
$script:Failed = 0
$script:Projects = New-Object 'System.Collections.Generic.List[string]'
function Check {
  param($title, [bool]$ok)
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}
# A scenario gives results (Add-Result); Check counts them (a spoil run only looks whether one of them fails).
function Add-Result { param($title, [bool]$ok) return [pscustomobject]@{ CheckTitle = "$title"; CheckOk = $ok } }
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
function Read-Normal { param($file) return ([IO.File]::ReadAllText($file) -replace '\r?\n', "`r`n") }
function Invoke-TestGit {
  param($dir, [string]$gitArgs)
  $gitLines = @(cmd /c "git -C `"$dir`" $gitArgs 2>&1")
  if ($LASTEXITCODE -ne 0) { throw "git $gitArgs failed in ${dir}: $($gitLines -join ' | ')" }
  return $gitLines
}
function Get-Ast {
  param($scriptFile)
  $errs = $null; $tokens = $null
  $tree = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }
  return $tree
}

try {
  # ---------------------------------------------------------------- the fake Mobius: commits A and B, a bare repository
  $Src = Join-Path $Work 'mobius_src'
  $Chr = 'L2J_Mobius_CT_0_Interlude'
  $GsRel = "$Chr\java\org\l2jmobius\gameserver\GameServer.java"
  $RjpRel = "$Chr\java\org\l2jmobius\gameserver\network\clientpackets\RequestJoinParty.java"
  $RjpA = "public class RequestJoinParty`r`n{`r`n`tpublic void run()`r`n`t{`r`n`t`tif ((target.getClient() == null) || target.getClient().isDetached())`r`n`t`t{`r`n`t`t`trequestor.sendMessage(`"Player is in offline mode.`");`r`n`t`t}`r`n`t}`r`n}`r`n"
  $RjpB = "public class RequestJoinParty`r`n{`r`n`tpublic void run()`r`n`t{`r`n`t`tif (target.isInOfflineMode())`r`n`t`t{`r`n`t`t`trequestor.sendPacket(SystemMessageId.THAT_PLAYER_IS_IN_OFFLINE_MODE);`r`n`t`t}`r`n`t}`r`n}`r`n"
  $GsText = "public class GameServer`r`n{`r`n`tpublic GameServer()`r`n`t{`r`n`t`tif (true)`r`n`t`t{`r`n`t`t`tOfflinePlayTable.getInstance().restoreOfflinePlayers();`r`n`t`t}`r`n`t}`r`n}`r`n"
  Write-TestFile (Join-Path $Src 'README.md') "Mobius test`r`n"
  Write-TestFile (Join-Path $Src "$Chr\build.xml") "<project name=`"test`" />`r`n"
  Write-TestFile (Join-Path $Src $GsRel) $GsText
  Write-TestFile (Join-Path $Src $RjpRel) $RjpA
  Write-TestFile (Join-Path $Src 'L2J_Mobius_Classic_Interlude\build.xml') "<project name=`"classic`" />`r`n"
  $null = Invoke-TestGit $Src 'init -q'
  $null = Invoke-TestGit $Src 'add -A'
  $null = Invoke-TestGit $Src '-c user.name=t -c user.email=t@example.com -c core.autocrlf=false commit -q -m A'
  $ShaA = "$(@(Invoke-TestGit $Src 'rev-parse HEAD')[0])".Trim()
  Write-TestFile (Join-Path $Src $RjpRel) $RjpB
  $null = Invoke-TestGit $Src '-c user.name=t -c user.email=t@example.com -c core.autocrlf=false commit -q -a -m B'
  $ShaB = "$(@(Invoke-TestGit $Src 'rev-parse HEAD')[0])".Trim()
  # C: A plus an unrelated edit (the anchors are intact) on a side branch - the tip stays B.
  $null = Invoke-TestGit $Src "-c core.autocrlf=false checkout -q -b side $ShaA"
  Write-TestFile (Join-Path $Src 'README.md') "Mobius test C`r`n"
  $null = Invoke-TestGit $Src '-c user.name=t -c user.email=t@example.com -c core.autocrlf=false commit -q -a -m C'
  $ShaC = "$(@(Invoke-TestGit $Src 'rev-parse HEAD')[0])".Trim()
  $null = Invoke-TestGit $Src '-c core.autocrlf=false checkout -q -'
  $Bare = Join-Path $Work 'mobius.git'
  $cloneOut = @(cmd /c "git clone -q --bare `"$Src`" `"$Bare`" 2>&1")
  if ($LASTEXITCODE -ne 0) { throw "git clone --bare failed: $($cloneOut -join ' | ')" }
  $null = Invoke-TestGit $Bare 'config uploadpack.allowFilter true'
  $null = Invoke-TestGit $Bare 'config uploadpack.allowAnySHA1InWant true'
  $BareUrl = 'file:///' + ($Bare -replace '\\', '/')
  $NoUrl = 'file:///' + ((Join-Path $Work 'no_such_repo.git') -replace '\\', '/')
  $ShaGone = 'd' * 40
  "Fake Mobius: A $($ShaA.Substring(0, 8)) (pinned), B $($ShaB.Substring(0, 8)) (tip), $BareUrl"

  # ---------------------------------------------------------------- the pin file of the tests (names A), the steps' texts
  $RealPinText = [IO.File]::ReadAllText($PinFile)
  $RealSha = [regex]::Match($RealPinText, "(?m)^\`$L2CoreCommit = '([0-9a-f]{40})'").Groups[1].Value
  if (-not $RealSha) { throw "no `$L2CoreCommit = '<40 hex>' in $PinFile" }
  $TestPin = $RealPinText.Replace("'$RealSha'", "'$ShaA'")
  $SchemaFirst = [regex]::Match((Read-TestFile $Step02), '\$markText = "([a-z_]+)`r').Groups[1].Value

  # ---------------------------------------------------------------- the rules project of RulesKeepTest (steps 09 + 10 run to FINISHED)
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
      if ($elems[2] -is [System.Management.Automation.Language.StringConstantExpressionAst]) {
        $rules += [pscustomobject]@{ Rel = $elems[1].Value; Key = $elems[2].Value; Value = (Get-ConstText $elems[3]) }
        continue
      }
      $loop = $cmd.Parent
      while ($loop -and ($loop -isnot [System.Management.Automation.Language.ForEachStatementAst])) { $loop = $loop.Parent }
      $tableName = $loop.Condition.Find({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true).VariablePath.UserPath
      foreach ($pair in $tables[$tableName].KeyValuePairs) { $rules += [pscustomobject]@{ Rel = $elems[1].Value; Key = $pair.Item1.Value; Value = (Get-ConstText $pair.Item2) } }
    }
    return $rules
  }
  $Rules10 = @(Get-StepRules $Step10)
  $Rules09 = @(Get-StepRules $Step09)
  $LifeDefaults = [ordered]@{}
  foreach ($m in [regex]::Matches([IO.File]::ReadAllText($AiLifeJava), '(?m)^\s*"([A-Za-z0-9]+) = ([^"]*)", //')) { $LifeDefaults[$m.Groups[1].Value] = $m.Groups[2].Value }
  $Keys14 = @((Get-Ast $Step14).FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Set-Ini') }, $true) | ForEach-Object { $_.CommandElements[2].Value })
  $StockDurations = "SkillDurationList = 264,3600;\`r`n`t265,3600;\`r`n`t266,3600`r`n"
  $DistRel = "L2J_Mobius\$Chr\dist"
  function Get-Stock {
    param($keyName, $projectValue)
    if ($keyName -like 'Drop*MultiplierByItemId') { return '57,1' }
    if ($projectValue -eq '1') { return '2' }
    if ($projectValue -eq 'True') { return 'False' }
    return '1'
  }
  function Get-IniSample {
    param($relName)
    $body = "# $relName of the test`r`n"
    $seen = @{}
    foreach ($rule in @($Rules10 + $Rules09 | Where-Object { $_.Rel -eq $relName })) {
      if ($seen.ContainsKey($rule.Key)) { continue }
      $seen[$rule.Key] = 1
      if ($rule.Key -eq 'SkillDurationList') { $body += $StockDurations + "NextKey = 1`r`n"; continue }
      $body += "$($rule.Key) = $(Get-Stock $rule.Key $rule.Value)`r`n"
    }
    if ($relName -eq 'game\config\Rates.ini') { $body += "DropMaxOccurrencesNormal = 2`r`nTestNewKey = 1`r`n" }
    if ($relName -eq 'game\config\Custom\PremiumSystem.ini') { foreach ($k14 in $Keys14) { if ($k14 -ne 'DropMaxOccurrencesNormal') { $body += "$k14 = 0`r`n" } } }
    return $body
  }
  function Write-DataFile {
    param($proj, $dataRel, $body)
    Write-TestFile (Join-Path $proj "server\game\data\$dataRel") $body
    Write-TestFile (Join-Path $proj "$DistRel\game\data\$dataRel") $body
  }
  function Add-RulesFiles {
    param($proj, [switch]$WithLife)
    foreach ($stepFile in $Step09, $RecordFile, $Step10, $KeepFile, $Step14) { Write-TestFile (Join-Path $proj "setup\$([IO.Path]::GetFileName($stepFile))") ([IO.File]::ReadAllText($stepFile)) }
    $cfgNames = @($Rules10 + $Rules09 | Where-Object { $_.Rel -like 'game\config\*' } | ForEach-Object { $_.Rel } | Sort-Object -Unique) + 'game\config\Custom\PremiumSystem.ini'
    foreach ($cfg in $cfgNames) {
      $iniBody = Get-IniSample $cfg
      Write-TestFile (Join-Path $proj "$DistRel\$cfg") $iniBody
      Write-TestFile (Join-Path $proj "server\$cfg") $iniBody
    }
    $admin = "<?xml version=`"1.0`"?>`r`n<list>`r`n`t<admin command=`"admin_test`" accessLevel=`"100`" />`r`n</list>`r`n"
    Write-TestFile (Join-Path $proj 'server\game\config\AdminCommands.xml') $admin
    Write-TestFile (Join-Path $proj "$DistRel\game\config\AdminCommands.xml") $admin
    for ($c = 0; $c -lt 9; $c++) { Write-DataFile $proj "stats\players\skillTrees\StartingClass\Class$c.xml" "<list>`r`n`t<skillTree classId=`"$c`">`r`n`t`t<skill skillName=`"Test`" skillId=`"1`" skillLevel=`"1`" getLevel=`"1`" />`r`n`t</skillTree>`r`n</list>`r`n" }
    Write-DataFile $proj 'scripts\custom\events\TeamVsTeam\TvT.java' "class TvT`r`n{`r`n`tprivate static final int MINIMUM_PARTICIPANT_LEVEL = 76;`r`n}`r`n"
    Write-DataFile $proj 'stats\skills\02000-02099.xml' "<list>`r`n`t<skill id=`"2013`" levels=`"1`" name=`"Scroll of Escape`">`r`n`t`t<hitTime>20000</hitTime>`r`n`t</skill>`r`n</list>`r`n"
    Write-DataFile $proj 'stats\npcs\29000-29099.xml' "<list>`r`n`t<npc id=`"29001`" level=`"40`" type=`"GrandBoss`">`r`n`t</npc>`r`n</list>`r`n"
    Write-DataFile $proj 'scripts\custom\events\TeamVsTeam\config.xml' '<event original="1" />'
    Write-DataFile $proj 'multisell\100.xml' '<list original="1" />'
    Write-TestFile (Join-Path $proj 'src\datapack\scripts\custom\events\TeamVsTeam\config.xml') '<event project="1" />'
    Write-TestFile (Join-Path $proj 'src\datapack\multisell\100.xml') '<list project="1" />'
    Write-TestFile (Join-Path $proj 'src\datapack\teleporters\t1.xml') '<teleports project="1" />'
    Write-TestFile (Join-Path $proj 'kb\a.json') '{"a": 1}'
    Write-TestFile (Join-Path $proj 'src\aibots\AiTest.java') 'class AiTest { }'
    Write-TestFile (Join-Path $proj 'src\aibots\web\index.html') '<html>map</html>'
    if ($WithLife) { Write-TestFile (Join-Path $proj 'server\game\data\aibots\life.ini') ((($LifeDefaults.Keys | ForEach-Object { "$_ = $($LifeDefaults[$_])" }) -join "`r`n") + "`r`n") }
  }

  # ---------------------------------------------------------------- a project: steps 01 + pin, fake JDK and Ant
  Add-Type -AssemblyName System.IO.Compression
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  $Prepared = Join-Path $Work 'prepared.zip'
  $zipFile = [IO.Compression.ZipFile]::Open($Prepared, [IO.Compression.ZipArchiveMode]::Create)
  try {
    foreach ($jar in 'libs/GameServer.jar', 'libs/LoginServer.jar') {
      $writer = New-Object IO.StreamWriter($zipFile.CreateEntry($jar).Open())
      $writer.Write("jar $jar")
      $writer.Dispose()
    }
  } finally { $zipFile.Dispose() }
  $AntBat = "@echo off`r`nif `"%1`"==`"-version`" (echo Apache Ant test & exit /b 0)`r`nif exist `"%~dp0fail_ant.txt`" (echo BUILD FAILED & exit /b 1)`r`nif not exist `"%~dp0..\..\..\L2J_Mobius\build`" mkdir `"%~dp0..\..\..\L2J_Mobius\build`"`r`nif exist `"%~dp0..\..\..\L2J_Mobius\build\zip*.tmp`" (echo Problem reading a leftover zip tmp file & exit /b 1)`r`nif exist `"%~dp0..\..\..\L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip`" findstr /m BROKENZIP `"%~dp0..\..\..\L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip`" >nul && (echo Problem reading L2J_Mobius_CT_0_Interlude.zip & exit /b 1)`r`ncopy /y `"%~dp0prepared.zip`" `"%~dp0..\..\..\L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip`" >nul`r`npowershell -NoProfile -Command `"(Get-Item -LiteralPath '%~dp0..\..\..\L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip').LastWriteTime = Get-Date`"`r`necho BUILD SUCCESSFUL`r`nexit /b 0`r`n"
  # The text of step 01 for the projects: the real one; a spoil of step 01 puts its own here for the time of its scenario.
  $script:Text01 = Read-Normal $Step01
  function New-CoreProject {
    param($name, [string]$pinText = $TestPin, [switch]$Rules, [switch]$WithLife)
    $proj = Join-Path $Work $name
    $script:Projects.Add($proj)
    Write-TestFile (Join-Path $proj 'setup\01_setup.ps1') $script:Text01
    Write-TestFile (Join-Path $proj 'setup\01_core_pin.ps1') $pinText
    [void][IO.Directory]::CreateDirectory((Join-Path $proj 'setup\logs'))
    Write-TestFile (Join-Path $proj 'tools\jdk-27-test\bin\java.bat') "@echo off`r`necho openjdk version 27-test`r`nexit /b 0`r`n"
    $antDir = Join-Path $proj 'tools\apache-ant-1.10.15\bin'
    Write-TestFile (Join-Path $antDir 'ant.bat') $AntBat
    Copy-Item -LiteralPath $Prepared -Destination (Join-Path $antDir 'prepared.zip')
    if ($Rules) { Add-RulesFiles $proj -WithLife:$WithLife }
    return $proj
  }
  $Wrapper = Join-Path $Work 'run.ps1'
  [IO.File]::WriteAllText($Wrapper, @'
param([string]$StepFile, [string]$CoreUrl = '', [string]$CoreCommit = '', [switch]$FakeServer, [switch]$Fresh)
if ($FakeServer) { function global:Get-CimInstance { [pscustomobject]@{ ProcessId = 4242; CommandLine = 'java.exe -jar ..\libs\GameServer.jar' } } }
else { function global:Get-CimInstance { } }
$global:LASTEXITCODE = 0
if ($Fresh) { & $StepFile -CoreUrl $CoreUrl -CoreCommit $CoreCommit -Fresh } elseif ($CoreCommit) { & $StepFile -CoreUrl $CoreUrl -CoreCommit $CoreCommit } else { & $StepFile }
exit $LASTEXITCODE
'@, $Utf8)
  function Invoke-Step01 {
    param($proj, [string]$url = $BareUrl, [string]$commit = $ShaA, [switch]$FakeServer, [switch]$Fresh)
    $fakeArgs = @()
    if ($Fresh) { $fakeArgs += '-Fresh' }
    if ($FakeServer) { $fakeArgs += '-FakeServer' }
    $keepPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $runText = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $Wrapper -StepFile (Join-Path $proj 'setup\01_setup.ps1') -CoreUrl $url -CoreCommit $commit @fakeArgs 2>&1 | Out-String
    $runCode = $LASTEXITCODE
    $ErrorActionPreference = $keepPref
    [IO.File]::AppendAllText((Join-Path $proj 'setup\logs\01_runs.log'), "==== 01 $commit $url (exit $runCode)`r`n$runText`r`n", $Utf8)
    return [pscustomobject]@{ Code = $runCode; Text = "$runText" }
  }
  function Invoke-Step09 {
    param($proj)
    $logPath = Join-Path $proj 'setup\logs\09_build_bots.log'
    Remove-Item -LiteralPath $logPath -Force -ErrorAction SilentlyContinue
    $keepPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $null = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $Wrapper -StepFile (Join-Path $proj 'setup\09_build_bots.ps1') 2>&1 | Out-String
    $runCode = $LASTEXITCODE
    $ErrorActionPreference = $keepPref
    $logText = "$(Read-TestFile $logPath)"
    [IO.File]::AppendAllText((Join-Path $proj 'setup\logs\09_runs.log'), "==== 09 (exit $runCode)`r`n$logText`r`n", $Utf8)
    return [pscustomobject]@{ Code = $runCode; Text = $logText }
  }
  function Get-LastLine { param($logText) return (("$logText" -split "`r?`n") | Where-Object { $_.Trim() } | Select-Object -Last 1) }
  function Test-Done01 { param($run) return (($run.Code -eq 0) -and ($run.Text -match '(?m)^SETUP 01 FINISHED')) }
  function Test-Failed01 { param($run) return (($run.Code -ne 0) -and ($run.Text -match '(?m)^SETUP 01 FAILED')) }
  function Get-TestHead {
    param($proj)
    $gitDir = Join-Path $proj 'L2J_Mobius\.git'
    if (-not (Test-Path -LiteralPath $gitDir)) { return '' }
    $headLines = @(cmd /c "git --git-dir=`"$gitDir`" rev-parse HEAD 2>&1")
    return "$($headLines | Select-Object -First 1)".Trim()
  }
  function Get-MarkPath { param($proj) return (Join-Path $proj 'setup\logs\09_core_unfit.txt') }
  function Get-SchemaMarkPath { param($proj) return (Join-Path $proj 'server\setup_state\db_schema_incomplete.txt') }
  function Get-Aside { param($proj) return @(Get-ChildItem -LiteralPath (Join-Path $proj 'backup') -Directory -Filter 'server_other_core_*' -ErrorAction SilentlyContinue) }
  function Get-ZipPath { param($proj) return (Join-Path $proj 'L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip') }
  function Get-ModuleCopy { param($proj) return (Join-Path $proj "L2J_Mobius\$Chr\java\org\l2jmobius\gameserver\aibots") }
  # The mark as step 09 writes it - through the pin file of the test (dot-sourced in a child scope).
  $PinForMarks = Join-Path $Work 'pin_for_marks.ps1'
  [IO.File]::WriteAllText($PinForMarks, $TestPin, $Utf8)
  function Save-TestMark {
    param($proj, $headSha)
    & { param($pinPath, $logsDir, $markHead, $markPinned) . $pinPath; Save-L2CoreUnfit -LogsDir $logsDir -Head $markHead -Pinned $markPinned -Reason 'anchor' } $PinForMarks (Join-Path $proj 'setup\logs') $headSha $ShaA
  }

  # ---------------------------------------------------------------- scenarios (each gives R results; $tag keeps the folders of spoil runs apart)
  $Scenario1 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s1$tag" $pinText
    $run = Invoke-Step01 $proj
    Add-Result 's1: fresh install - SETUP 01 FINISHED, exit code 0' (Test-Done01 $run)
    Add-Result 's1: HEAD is the pinned commit A, not the tip B' ((Get-TestHead $proj) -eq $ShaA)
    Add-Result 's1: only the Interlude chronicle is on the disk (CT_0 there, Classic not)' ((Test-Path -LiteralPath (Join-Path $proj "L2J_Mobius\$Chr\build.xml")) -and (-not (Test-Path -LiteralPath (Join-Path $proj 'L2J_Mobius\L2J_Mobius_Classic_Interlude'))))
    Add-Result 's1: the build zip is there; the log has "HEAD commit: "' ((Test-Path -LiteralPath (Get-ZipPath $proj)) -and ($run.Text -match '(?m)^HEAD commit: \w+_'))
    $run = Invoke-Step01 $proj $NoUrl $ShaA
    Add-Result 's2: step 01 again on tree A with an address that does not answer - FINISHED, HEAD A, "the one this project is built for"' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and ($run.Text -match 'the one this project is built for'))
  }
  $Scenario3 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s3$tag" $pinText
    $null = Invoke-Step01 $proj $BareUrl $ShaB
    Write-TestFile (Join-Path $proj 'server\game\witness.txt') 'witness'
    $run = Invoke-Step01 $proj
    Add-Result 's3: tree on B, no mark - FINISHED, HEAD stays B, the line "kept"' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaB) -and ($run.Text -match 'is not the pinned \w+ - kept'))
    Add-Result 's3: server\ not touched, nothing set aside' (((Read-TestFile (Join-Path $proj 'server\game\witness.txt')) -eq 'witness') -and ((Get-Aside $proj).Count -eq 0))
  }
  $Scenario45 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s45$tag" $pinText -Rules
    $null = Invoke-Step01 $proj $BareUrl $ShaB
    $run9 = Invoke-Step09 $proj
    $mark = $null
    if (Test-Path -LiteralPath (Get-MarkPath $proj)) { $mark = Read-TestFile (Get-MarkPath $proj) }
    $lines9 = @("$($run9.Text)" -split "`r?`n" | Where-Object { $_.Trim() })
    $adviceAt = -1
    for ($i = 0; $i -lt $lines9.Count; $i++) { if ($lines9[$i] -match 'another version of the Mobius core') { $adviceAt = $i } }
    Add-Result 's4: step 09 on tree B - the log ends "SETUP 09 FAILED: [H2] anchor not found", exit code 1' (((Get-LastLine $run9.Text) -match '^SETUP 09 FAILED: \[H2\] anchor not found') -and ($run9.Code -eq 1))
    Add-Result 's4: the advice "another version of the Mobius core" stands before the end line; the NOTE about the core was written' (($adviceAt -ge 0) -and ($adviceAt -lt ($lines9.Count - 1)) -and ($run9.Text -match 'NOTE: the server core is \w{8}, this project is built for \w{8}'))
    Add-Result 's4: the mark: head B, pinned A, reason anchor' (($null -ne $mark) -and ($mark -match "(?m)^core_unfit\r?$") -and ($mark -match "(?m)^head`t$ShaB\r?$") -and ($mark -match "(?m)^pinned`t$ShaA\r?$") -and ($mark -match "(?m)^reason`tanchor\r?$"))
    Add-Result 's4: hook H1 was inserted into GameServer.java before the stop' ("$(Read-TestFile (Join-Path $proj "L2J_Mobius\$GsRel"))" -match 'AIBOTS-HOOK H1')
    # 5. The switch: server\game there, no server\game\data\aibots; an old broken zip and a zip*.tmp left over.
    Write-TestFile (Join-Path $proj 'server\witness.txt') 'witness'
    Write-TestFile (Get-ZipPath $proj) 'BROKENZIP'
    Write-TestFile (Join-Path $proj 'L2J_Mobius\build\zip0.tmp') 'tmp'
    $run = Invoke-Step01 $proj
    $aside = @(Get-Aside $proj)
    $schema = Read-TestFile (Get-SchemaMarkPath $proj)
    Add-Result 's5: step 01 after the failed 09 - FINISHED, HEAD A' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA))
    Add-Result 's5: the log line "the core before the switch:" names the full 40-character commit B' ($run.Text -match "the core before the switch: $ShaB")
    Add-Result 's5: hook H1 of step 4 is gone from GameServer.java (checkout --force)' (-not ("$(Read-TestFile (Join-Path $proj "L2J_Mobius\$GsRel"))" -match 'AIBOTS-HOOK'))
    Add-Result 's5: server\ set aside to backup\server_other_core_* with its content' ((-not (Test-Path -LiteralPath (Join-Path $proj 'server\game'))) -and ($aside.Count -eq 1) -and ((Read-TestFile (Join-Path $aside[0].FullName 'witness.txt')) -eq 'witness'))
    Add-Result 's5: server\setup_state\db_schema_incomplete.txt - its first line is the first line of Save-L2SchemaMark of step 02' (($null -ne $schema) -and ($SchemaFirst -ne '') -and ((($schema -split "`r?`n")[0]) -eq $SchemaFirst))
    Add-Result 's5: the old broken zip replaced by a new one, zip*.tmp gone' (((Read-TestFile (Get-ZipPath $proj)) -ne 'BROKENZIP') -and (-not (Test-Path -LiteralPath (Join-Path $proj 'L2J_Mobius\build\zip0.tmp'))))
    Add-Result 's5: the module copy in the core tree is gone; the mark is removed' ((-not (Test-Path -LiteralPath (Get-ModuleCopy $proj))) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
  }
  $Scenario6 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s6$tag" $pinText
    $null = Invoke-Step01 $proj $BareUrl $ShaB
    Write-TestFile (Join-Path $proj 'server\game\data\aibots\life.ini') 'X = 1'
    Write-TestFile (Join-Path $proj 'server\witness.txt') 'witness'
    Save-TestMark $proj $ShaB
    $run = Invoke-Step01 $proj
    Add-Result 's6: bots were built on server\ - FINISHED, HEAD A, the mark removed' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
    Add-Result 's6: server\ not touched (witness there), nothing in backup\, no mark of the database' (((Read-TestFile (Join-Path $proj 'server\witness.txt')) -eq 'witness') -and ((Get-Aside $proj).Count -eq 0) -and (-not (Test-Path -LiteralPath (Get-SchemaMarkPath $proj))))
  }
  $Scenario7 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s7$tag" $pinText
    $null = Invoke-Step01 $proj $BareUrl $ShaB
    Write-TestFile (Join-Path $proj 'server\game\config\a.ini') 'A = 1'
    Write-TestFile (Join-Path $proj 'server\game\held.bin') 'held'
    Save-TestMark $proj $ShaB
    $held = New-Object IO.FileStream((Join-Path $proj 'server\game\held.bin'), [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
    try { $run = Invoke-Step01 $proj } finally { $held.Dispose() }
    Add-Result 's7: a file in server\ is held - SETUP 01 FAILED with "close the programs that hold files in server\"' ((Test-Failed01 $run) -and ($run.Text -match 'close the programs that hold files in server'))
    Add-Result 's7: after the refusal HEAD is B, the mark and server\ are in place' (((Get-TestHead $proj) -eq $ShaB) -and (Test-Path -LiteralPath (Get-MarkPath $proj)) -and (Test-Path -LiteralPath (Join-Path $proj 'server\game\config\a.ini')))
    $run = Invoke-Step01 $proj
    Add-Result 's7: the file let go - step 01 again finishes the switch (HEAD A, server\ set aside, the mark removed)' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and ((Get-Aside $proj).Count -eq 1) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
  }
  $Scenario8 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s8a$tag" $pinText
    $null = Invoke-Step01 $proj $BareUrl $ShaB
    Write-TestFile (Join-Path $proj 'backup\server_other_core_20261213_000000\game\witness.txt') 'witness'
    Save-TestMark $proj $ShaB
    $run = Invoke-Step01 $proj
    Add-Result 's8: a break after server\ was set aside (HEAD still B, mark there) - step 01 finishes: HEAD A, mark of the database, mark removed' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and (Test-Path -LiteralPath (Get-SchemaMarkPath $proj)) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))) -and (-not (Test-Path -LiteralPath (Join-Path $proj 'server\game'))))
    $proj = New-CoreProject "s8b$tag" $pinText
    $null = Invoke-Step01 $proj
    Save-TestMark $proj $ShaB
    $run = Invoke-Step01 $proj
    $schema = Read-TestFile (Get-SchemaMarkPath $proj)
    Add-Result 's8: a break after the checkout (HEAD A, mark there, no server\game) - mark of the database written, the mark removed' ((Test-Done01 $run) -and ($null -ne $schema) -and ((($schema -split "`r?`n")[0]) -eq $SchemaFirst) -and ($schema -match "reason`tschema imported from another Mobius core $($ShaB.Substring(0, 8))") -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
  }
  $Scenario9 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s9$tag" $pinText
    $null = Invoke-Step01 $proj $BareUrl $ShaB
    Save-TestMark $proj ('c' * 40)
    $run = Invoke-Step01 $proj
    Add-Result 's9: a mark of another tree - removed, HEAD stays B, FINISHED' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaB) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
    Write-TestFile (Get-MarkPath $proj) "garbage`r`n\x00 not a mark"
    $run = Invoke-Step01 $proj
    Add-Result 's9: a broken mark - no failure (FINISHED), HEAD stays B, the mark removed' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaB) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
  }
  $Scenario10 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s10$tag" $pinText
    $run = Invoke-Step01 $proj $BareUrl $ShaGone
    Add-Result 's10: the server refuses the commit - SETUP 01 FAILED "the server core dddddddd could not be downloaded ... (git exit code N)"' ((Test-Failed01 $run) -and ($run.Text -match 'SETUP 01 FAILED: the server core dddddddd could not be downloaded from file:///\S+ \(git exit code \d+\) - check the internet connection'))
    $run = Invoke-Step01 $proj
    Add-Result 's10: step 01 again with the right commit - the broken try does not stop the fresh path (FINISHED, HEAD A)' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA))
  }
  $Scenario11 = {
    param($pinText, $tag)
    $proj = Join-Path $Work "s11$tag"
    Write-TestFile (Join-Path $proj 'readme.txt') 'project'
    Write-TestFile (Join-Path $proj 'L2J_Mobius\note.txt') 'no git here'
    $null = Invoke-TestGit $proj 'init -q'
    $null = Invoke-TestGit $proj 'add -A'
    $null = Invoke-TestGit $proj '-c user.name=t -c user.email=t@example.com commit -q -m project'
    $pinCopy = Join-Path $Work "pin_s11$tag.ps1"
    [IO.File]::WriteAllText($pinCopy, $pinText, $Utf8)
    $headInside = & { param($pinPath, $repoDir) . $pinPath; Get-L2CoreHead -RepoDir $repoDir } $pinCopy (Join-Path $proj 'L2J_Mobius')
    $headSrc = & { param($pinPath, $repoDir) . $pinPath; Get-L2CoreHead -RepoDir $repoDir } $pinCopy $Src
    Add-Result "s11: L2J_Mobius without .git inside a git project - Get-L2CoreHead gives '' (not the project's commit)" ("$headInside" -eq '')
    Add-Result 's11: a real core tree - Get-L2CoreHead gives its 40-character commit' ("$headSrc" -eq $ShaB)
  }
  $Scenario1213 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s12$tag" $pinText -Rules -WithLife
    $null = Invoke-Step01 $proj
    $run9 = Invoke-Step09 $proj
    Add-Result 's12: step 09 on tree A - SETUP 09 FINISHED, hooks H1 and H2 inserted' (((Get-LastLine $run9.Text) -match '^SETUP 09 FINISHED') -and ("$(Read-TestFile (Join-Path $proj "L2J_Mobius\$GsRel"))" -match 'AIBOTS-HOOK H1') -and ("$(Read-TestFile (Join-Path $proj "L2J_Mobius\$RjpRel"))" -match 'AIBOTS-HOOK H2'))
    Add-Result 's12: no mark, no NOTE about the core, no "missing" line' ((-not (Test-Path -LiteralPath (Get-MarkPath $proj))) -and ($run9.Text -notmatch 'NOTE: the server core') -and ($run9.Text -notmatch 'core pin file'))
    $pinCopy = Join-Path $proj 'setup\01_core_pin.ps1'
    Remove-Item -LiteralPath $pinCopy -Force
    $run9 = Invoke-Step09 $proj
    Add-Result 's12: step 09 without the pin file - FINISHED, the line "core pin file setup\01_core_pin.ps1 is missing"' (((Get-LastLine $run9.Text) -match '^SETUP 09 FINISHED') -and ($run9.Text -match 'core pin file setup\\01_core_pin\.ps1 is missing - the core version is not checked'))
    Write-TestFile $pinCopy $pinText
    Write-TestFile (Join-Path $proj "L2J_Mobius\$RjpRel") $RjpB
    $run9 = Invoke-Step09 $proj
    Add-Result 's13: step 09 on the pinned core with an anchor not found - FAILED, no mark, no advice' (((Get-LastLine $run9.Text) -match '^SETUP 09 FAILED: \[H2\] anchor not found') -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))) -and ($run9.Text -notmatch 'another version of the Mobius core'))
  }
  # 14-17 (acceptance K1): the mark with a tree whose HEAD cannot be read (L2J_Mobius deleted by hand) or a tree at the pinned commit -
  # one rule: server\game without server\game\data\aibots is the server of another core and is set aside.
  $Scenario14 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s14$tag" $pinText
    Write-TestFile (Join-Path $proj 'server\game\witness.txt') 'witness'
    Save-TestMark $proj $ShaB
    $run = Invoke-Step01 $proj
    $aside = @(Get-Aside $proj)
    Add-Result 's14: mark there, L2J_Mobius deleted, server\game without aibots - FINISHED, HEAD A, the mark removed' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
    Add-Result 's14: server\ set aside to backup\server_other_core_* with its content; the mark of the database written' ((-not (Test-Path -LiteralPath (Join-Path $proj 'server\game'))) -and ($aside.Count -eq 1) -and ((Read-TestFile (Join-Path $aside[0].FullName 'game\witness.txt')) -eq 'witness') -and (Test-Path -LiteralPath (Get-SchemaMarkPath $proj)))
  }
  $Scenario15 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s15$tag" $pinText
    Write-TestFile (Join-Path $proj 'server\game\witness.txt') 'witness'
    Save-TestMark $proj $ShaB
    $run = Invoke-Step01 $proj -FakeServer
    Add-Result 's15: the same with the server running - SETUP 01 FAILED "Server is running"' ((Test-Failed01 $run) -and ($run.Text -match 'SETUP 01 FAILED: Server is running'))
    Add-Result 's15: after the refusal L2J_Mobius is not created, the mark and server\ are in place' ((-not (Test-Path -LiteralPath (Join-Path $proj 'L2J_Mobius'))) -and (Test-Path -LiteralPath (Get-MarkPath $proj)) -and ((Read-TestFile (Join-Path $proj 'server\game\witness.txt')) -eq 'witness') -and ((Get-Aside $proj).Count -eq 0))
  }
  $Scenario16 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s16$tag" $pinText
    Write-TestFile (Join-Path $proj 'server\game\data\aibots\life.ini') 'X = 1'
    Write-TestFile (Join-Path $proj 'server\witness.txt') 'witness'
    Save-TestMark $proj $ShaB
    $run = Invoke-Step01 $proj
    Add-Result 's16: mark there, L2J_Mobius deleted, bots built on server\ - FINISHED, HEAD A, the mark removed' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
    Add-Result 's16: server\ not touched, nothing in backup\, no mark of the database' (((Read-TestFile (Join-Path $proj 'server\witness.txt')) -eq 'witness') -and ((Get-Aside $proj).Count -eq 0) -and (-not (Test-Path -LiteralPath (Get-SchemaMarkPath $proj))))
  }
  $Scenario17 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s17$tag" $pinText
    $null = Invoke-Step01 $proj
    Write-TestFile (Join-Path $proj 'server\game\witness.txt') 'witness'
    Save-TestMark $proj $ShaB
    $run = Invoke-Step01 $proj
    $aside = @(Get-Aside $proj)
    Add-Result 's17: HEAD A, mark there, server\game without aibots - FINISHED, server\ set aside with its content' ((Test-Done01 $run) -and (-not (Test-Path -LiteralPath (Join-Path $proj 'server\game'))) -and ($aside.Count -eq 1) -and ((Read-TestFile (Join-Path $aside[0].FullName 'game\witness.txt')) -eq 'witness'))
    Add-Result 's17: the mark of the database written, the mark removed' ((Test-Path -LiteralPath (Get-SchemaMarkPath $proj)) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
  }
  # 18 (acceptance K2): the first checkout broken - HEAD unborn, a file of the commit half-written on the disk. A regression only: git
  # writes the file anew with or without --force (it warns "already present ... not updated", yet updates), so no spoil stands on it.
  $Scenario18 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s18$tag" $pinText
    $coreTree = Join-Path $proj 'L2J_Mobius'
    $halfFile = Join-Path $coreTree "$Chr\build.xml"
    Write-TestFile $halfFile '<project na'
    $null = Invoke-TestGit $coreTree 'init -q'
    $null = Invoke-TestGit $coreTree "remote add origin `"$BareUrl`""
    $null = Invoke-TestGit $coreTree 'config --local remote.origin.promisor true'
    $null = Invoke-TestGit $coreTree 'config --local remote.origin.partialclonefilter blob:none'
    $null = Invoke-TestGit $coreTree "-c protocol.version=2 fetch --depth 1 --filter=blob:none origin $ShaA"
    $null = Invoke-TestGit $coreTree "sparse-checkout set $Chr"
    $headBefore = Get-TestHead $proj
    $run = Invoke-Step01 $proj
    $wantText = ("<project name=`"test`" />`r`n" -replace '\r?\n', "`n").Trim()
    $gotText = ("$(Read-TestFile $halfFile)" -replace '\r?\n', "`n").Trim()
    Add-Result 's18: a broken first checkout (HEAD unborn, build.xml half-written) - FINISHED, HEAD A' (($headBefore -notmatch '^[0-9a-f]{40}$') -and (Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA))
    Add-Result "s18: build.xml is written anew - the text of commit A (got: '$gotText')" ($gotText -eq $wantText)
  }
  # 19-24 (review, round 3).
  $Scenario19 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s19$tag" $pinText
    $null = Invoke-Step01 $proj $BareUrl $ShaB
    Write-TestFile (Join-Path $proj 'server\game\witness.txt') 'witness'
    Save-TestMark $proj $ShaB
    $run = Invoke-Step01 $proj -FakeServer
    Add-Result 's19: the switch (tree B, its mark, server\game without aibots) with the server running - SETUP 01 FAILED "Server is running"' ((Test-Failed01 $run) -and ($run.Text -match 'SETUP 01 FAILED: Server is running'))
    Add-Result 's19: after the refusal HEAD is B, the mark and server\ are in place, nothing in backup\' (((Get-TestHead $proj) -eq $ShaB) -and (Test-Path -LiteralPath (Get-MarkPath $proj)) -and ((Read-TestFile (Join-Path $proj 'server\game\witness.txt')) -eq 'witness') -and ((Get-Aside $proj).Count -eq 0))
  }
  $Scenario20 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s20$tag" $pinText
    $null = Invoke-Step01 $proj
    Write-TestFile (Join-Path $proj 'server\game\witness.txt') 'witness'
    Save-TestMark $proj $ShaB
    $run = Invoke-Step01 $proj -FakeServer
    Add-Result 's20: tree A, mark there, server\game without aibots, the server running - SETUP 01 FAILED "Server is running"' ((Test-Failed01 $run) -and ($run.Text -match 'SETUP 01 FAILED: Server is running'))
    Add-Result 's20: after the refusal HEAD is A, the mark and server\ are in place, nothing in backup\' (((Get-TestHead $proj) -eq $ShaA) -and (Test-Path -LiteralPath (Get-MarkPath $proj)) -and ((Read-TestFile (Join-Path $proj 'server\game\witness.txt')) -eq 'witness') -and ((Get-Aside $proj).Count -eq 0))
  }
  $Scenario21 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s21$tag" $pinText -Rules -WithLife
    $null = Invoke-Step01 $proj
    Save-TestMark $proj $ShaB
    $run9 = Invoke-Step09 $proj
    Add-Result 's21: a finished step 09 on tree A takes away a mark left over (SETUP 09 FINISHED, no mark)' (((Get-LastLine $run9.Text) -match '^SETUP 09 FINISHED') -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
  }
  $Scenario22 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s22$tag" $pinText
    $null = Invoke-Step01 $proj $BareUrl $ShaB
    Save-TestMark $proj $ShaB
    $ownSchema = "db_schema_incomplete`r`ndate`t2026-12-13 10:00:00`r`nfailed_files`t3`r`nreason`tthe own text of step 02`r`n"
    Write-TestFile (Get-SchemaMarkPath $proj) $ownSchema
    $run = Invoke-Step01 $proj
    Add-Result 's22: the database mark is there already (no server\game) - the switch finishes: FINISHED, HEAD A, the mark removed' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))))
    Add-Result 's22: the database mark is not rewritten (the same text), the log says "is there already"' (((Read-TestFile (Get-SchemaMarkPath $proj)) -ceq $ownSchema) -and ($run.Text -match 'is there already'))
  }
  $Scenario23 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s23$tag" $pinText
    Write-TestFile (Join-Path $proj "L2J_Mobius\$Chr\old_file.txt") 'old'
    Write-TestFile (Join-Path $proj 'server\game\data\aibots\life.ini') 'X = 1'
    Write-TestFile (Join-Path $proj 'server\witness.txt') 'witness'
    $run = Invoke-Step01 $proj
    Add-Result 's23: L2J_Mobius with files and no .git, no mark - FINISHED, HEAD A, the log says "git cannot read its commit"' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and ($run.Text -match 'git cannot read its commit'))
    Add-Result 's23: server\ not touched (bots built on it), nothing in backup\' (((Read-TestFile (Join-Path $proj 'server\witness.txt')) -eq 'witness') -and ((Get-Aside $proj).Count -eq 0))
  }
  $Scenario24 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s24$tag" $pinText -Rules
    $null = Invoke-Step01 $proj $BareUrl $ShaC
    $headC = Get-TestHead $proj
    Write-TestFile (Join-Path $proj 'tools\apache-ant-1.10.15\bin\fail_ant.txt') 'fail'
    $run9 = Invoke-Step09 $proj
    $mark = Read-TestFile (Get-MarkPath $proj)
    $lines9 = @("$($run9.Text)" -split "`r?`n" | Where-Object { $_.Trim() })
    $adviceAt = -1
    for ($i = 0; $i -lt $lines9.Count; $i++) { if ($lines9[$i] -match 'another version of the Mobius core') { $adviceAt = $i } }
    Add-Result 's24: step 09 on tree C (hooks fit, Ant fails) - "SETUP 09 FAILED: Ant build failed", the advice before the end line' (($headC -eq $ShaC) -and ((Get-LastLine $run9.Text) -match '^SETUP 09 FAILED: Ant build failed') -and ($adviceAt -ge 0) -and ($adviceAt -lt ($lines9.Count - 1)))
    Add-Result 's24: the mark: head C, pinned A, reason ant' (($null -ne $mark) -and ($mark -match "(?m)^head`t$ShaC\r?$") -and ($mark -match "(?m)^pinned`t$ShaA\r?$") -and ($mark -match "(?m)^reason`tant\r?$"))
  }
  # 27-30: -Fresh (28.12, ADR-2011).
  function Get-CoreTree {
    param($proj)
    $treeDir = Join-Path $proj 'L2J_Mobius'
    if (-not [IO.Directory]::Exists($treeDir)) { return 'none' }
    return ((@([IO.Directory]::GetFiles($treeDir, '*', [IO.SearchOption]::AllDirectories) | ForEach-Object { "$($_.Substring($treeDir.Length))|$((Get-FileHash -LiteralPath $_ -Algorithm SHA256).Hash)" }) | Sort-Object) -join "`n")
  }
  # The names L2J_Mobius* of a project: only L2J_Mobius when nothing is left aside.
  function Get-CoreNames { param($proj) return (@([IO.Directory]::GetDirectories($proj, 'L2J_Mobius*') | ForEach-Object { [IO.Path]::GetFileName($_) } | Sort-Object) -join ',') }
  # A project with a tree at A that is damaged: a source is gone, another is spoiled, a foreign file is there; server\ has a witness.
  function New-DamagedProject {
    param($name, [string]$pinText)
    $proj = New-CoreProject $name $pinText
    $null = Invoke-Step01 $proj
    [IO.File]::Delete((Join-Path $proj "L2J_Mobius\$GsRel"))
    Write-TestFile (Join-Path $proj "L2J_Mobius\$Chr\build.xml") 'spoiled'
    Write-TestFile (Join-Path $proj 'L2J_Mobius\damaged.txt') 'damaged'
    Write-TestFile (Join-Path $proj 'server\witness.txt') 'witness'
    return $proj
  }
  # A finished -Fresh: the tree of A, whole, nothing of the damaged one, nothing aside, server\ as it was.
  function Test-FreshDone {
    param($proj, $run)
    return ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and [IO.File]::Exists((Join-Path $proj "L2J_Mobius\$GsRel")) -and ("$(Read-TestFile (Join-Path $proj "L2J_Mobius\$Chr\build.xml"))" -match '^<project') -and (-not [IO.File]::Exists((Join-Path $proj 'L2J_Mobius\damaged.txt'))) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius') -and [IO.File]::Exists((Get-ZipPath $proj)) -and ((Read-TestFile (Join-Path $proj 'server\witness.txt')) -eq 'witness'))
  }
  $Scenario27 = {
    param($pinText, $tag)
    $proj = New-DamagedProject "s27$tag" $pinText
    $run = Invoke-Step01 $proj
    Add-Result 's27: a damaged tree, step 01 without -Fresh - as before: the foreign file stays, nothing is set aside, no word of -Fresh' ([IO.File]::Exists((Join-Path $proj 'L2J_Mobius\damaged.txt')) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius') -and ($run.Text -notmatch '-Fresh'))
    $run = Invoke-Step01 $proj -Fresh
    Add-Result 's27: with -Fresh - FINISHED, HEAD A, the sources are whole, no L2J_Mobius.old / .gone, server\ not touched' (Test-FreshDone $proj $run)
  }
  $Scenario28 = {
    param($pinText, $tag)
    $proj = New-DamagedProject "s28$tag" $pinText
    $before = Get-CoreTree $proj
    $run = Invoke-Step01 $proj $NoUrl -Fresh
    Add-Result 's28: -Fresh, the address does not answer - FAILED, the old tree is back file for file, nothing aside' ((Test-Failed01 $run) -and ((Get-CoreTree $proj) -eq $before) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius'))
    $antFlag = Join-Path $proj 'tools\apache-ant-1.10.15\bin\fail_ant.txt'
    Write-TestFile $antFlag 'fail'
    $run = Invoke-Step01 $proj -Fresh
    [IO.File]::Delete($antFlag)
    Add-Result 's28: -Fresh, Ant fails - FAILED, the old tree is back file for file, nothing aside' ((Test-Failed01 $run) -and ($run.Text -match 'Ant') -and ((Get-CoreTree $proj) -eq $before) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius'))
    $held = [IO.File]::Open((Join-Path $proj 'L2J_Mobius\damaged.txt'), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try { $run = Invoke-Step01 $proj -Fresh } finally { $held.Dispose() }
    Add-Result 's28: -Fresh, a file of the tree is held - FAILED "could not be renamed", the tree as it was' ((Test-Failed01 $run) -and ($run.Text -match 'could not be renamed') -and ((Get-CoreTree $proj) -eq $before) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius'))
  }
  $Scenario29 = {
    param($pinText, $tag)
    $die = '; [Diagnostics.Process]::GetCurrentProcess().Kill(); Start-Sleep -Seconds 60'
    $plain01 = [IO.File]::ReadAllText($Step01)
    $points = @(
      @{ Name = 'the old tree is set aside'; Text = 'Move-L2CoreFolder $Repo $OldRepo'; Left = 'L2J_Mobius.old'; Back = $true },
      @{ Name = 'the new sources are there'; Text = 'Sync-L2Core -Root $Root -CoreUrl $CoreUrl -CoreCommit $CoreCommit'; Left = 'L2J_Mobius,L2J_Mobius.old'; Back = $true },
      @{ Name = 'the new core is built'; Text = '[IO.File]::WriteAllText($OldDone, "replaced`r`n")'; Left = 'L2J_Mobius,L2J_Mobius.old'; Back = $false },
      @{ Name = 'the old tree is renamed for deletion'; Text = 'Move-L2CoreFolder $FolderPath $gonePath'; Left = 'L2J_Mobius,L2J_Mobius.gone'; Back = $false })
    $pointNo = 0
    foreach ($point in $points) {
      $pointNo++
      $proj = New-DamagedProject "s29$tag$pointNo" $pinText
      $before = Get-CoreTree $proj
      $file01 = Join-Path $proj 'setup\01_setup.ps1'
      $fits = ($plain01.Split([string[]]@($point.Text), 'None').Count -eq 2)
      Write-TestFile $file01 $plain01.Replace($point.Text, $point.Text + $die)
      $run = Invoke-Step01 $proj -Fresh
      Write-TestFile $file01 $plain01
      $names = Get-CoreNames $proj
      Add-Result "s29: killed when $($point.Name) - left: $names" ($fits -and ($run.Text -notmatch 'SETUP 01 (FINISHED|FAILED)') -and ($names -eq $point.Left))
      $run = Invoke-Step01 $proj $NoUrl -Fresh
      if ($point.Back) { Add-Result "s29: -Fresh again without an answer - FAILED, the old tree is back file for file" ((Test-Failed01 $run) -and ((Get-CoreTree $proj) -eq $before) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius')) }
      else { Add-Result "s29: -Fresh again without an answer - FAILED, the new core stays, the damaged one is gone" ((Test-Failed01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and (-not [IO.File]::Exists((Join-Path $proj 'L2J_Mobius\damaged.txt'))) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius')) }
      $run = Invoke-Step01 $proj -Fresh
      Add-Result "s29: -Fresh again with an answer - FINISHED, HEAD A, whole, nothing aside" (Test-FreshDone $proj $run)
    }
  }
  $Scenario30 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s30$tag" $pinText
    $null = Invoke-Step01 $proj $BareUrl $ShaB
    Save-TestMark $proj $ShaB
    $run = Invoke-Step01 $proj -Fresh
    Add-Result 's30: tree B with the mark of step 09, -Fresh - switched to A as without the key: FINISHED, the mark removed, nothing aside' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and (-not (Test-Path -LiteralPath (Get-MarkPath $proj))) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius'))
  }
  $Scenario31 = {
    param($pinText, $tag)
    $proj = New-DamagedProject "s31$tag" $pinText
    $file01 = Join-Path $proj 'setup\01_setup.ps1'
    $syncLine = 'Sync-L2Core -Root $Root -CoreUrl $CoreUrl -CoreCommit $CoreCommit'
    $fits = ($script:Text01.Split([string[]]@($syncLine), 'None').Count -eq 2)
    Write-TestFile $file01 $script:Text01.Replace($syncLine, "$syncLine; [Diagnostics.Process]::GetCurrentProcess().Kill(); Start-Sleep -Seconds 60")
    $null = Invoke-Step01 $proj -Fresh
    Write-TestFile $file01 $script:Text01
    Add-Result 's31: -Fresh killed after the download - the new tree and the old one are there' ($fits -and ((Get-CoreNames $proj) -eq 'L2J_Mobius,L2J_Mobius.old'))
    $run = Invoke-Step01 $proj
    Add-Result 's31: step 01 without the key - FINISHED, whole, no L2J_Mobius.old / .gone' (Test-FreshDone $proj $run)
    $whole = Get-CoreTree $proj
    $run = Invoke-Step01 $proj $NoUrl -Fresh
    Add-Result 's31: -Fresh without an answer after that - FAILED, the whole tree stays file for file' ((Test-Failed01 $run) -and ((Get-CoreTree $proj) -eq $whole) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius'))
  }
  $Scenario32 = {
    param($pinText, $tag)
    # A stopped -Fresh has left L2J_Mobius.old and a new tree; the next -Fresh fails before section 3 (here: no pin file).
    $proj = New-DamagedProject "s32$tag" $pinText
    [IO.Directory]::Move((Join-Path $proj 'L2J_Mobius'), (Join-Path $proj 'L2J_Mobius.old'))
    Write-TestFile (Join-Path $proj 'L2J_Mobius\new.txt') 'new'
    $before = Get-CoreTree $proj
    [IO.File]::Move((Join-Path $proj 'setup\01_core_pin.ps1'), (Join-Path $proj 'setup\01_core_pin.away'))
    $run = Invoke-Step01 $proj -Fresh
    [IO.File]::Move((Join-Path $proj 'setup\01_core_pin.away'), (Join-Path $proj 'setup\01_core_pin.ps1'))
    Add-Result 's32: -Fresh stopped before the work with the core, L2J_Mobius.old there - FAILED, both trees stay where they are' ((Test-Failed01 $run) -and ($run.Text -match '01_core_pin\.ps1 not found') -and ((Get-CoreTree $proj) -eq $before) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius,L2J_Mobius.old') -and [IO.File]::Exists((Join-Path $proj 'L2J_Mobius.old\damaged.txt')))
  }
  $Scenario33 = {
    param($pinText, $tag)
    $proj = New-CoreProject "s33$tag" $pinText
    $null = Invoke-Step01 $proj $BareUrl $ShaB
    $run = Invoke-Step01 $proj -Fresh
    Add-Result 's33: tree B without a mark, -Fresh - FINISHED, HEAD A, a NOTE line names both commits' ((Test-Done01 $run) -and ((Get-TestHead $proj) -eq $ShaA) -and ((Get-CoreNames $proj) -eq 'L2J_Mobius') -and ($run.Text -match "(?m)^  NOTE: -Fresh: the server core was $ShaB, it becomes the pinned $ShaA\r?$"))
    $run = Invoke-Step01 $proj -Fresh
    Add-Result 's33: -Fresh over the pinned core - no such line' ((Test-Done01 $run) -and ($run.Text -notmatch 'NOTE: -Fresh'))
  }
  function Invoke-Scenario {
    param([scriptblock]$body, [string]$pinText, [string]$tag)
    return @(& $body $pinText $tag | Where-Object { ($null -ne $_) -and $_.PSObject.Properties['CheckOk'] })
  }

  $all = [ordered]@{ '1-2' = $Scenario1; '3' = $Scenario3; '4-5' = $Scenario45; '6' = $Scenario6; '7' = $Scenario7; '8' = $Scenario8; '9' = $Scenario9; '10' = $Scenario10; '11' = $Scenario11; '12-13' = $Scenario1213; '14' = $Scenario14; '15' = $Scenario15; '16' = $Scenario16; '17' = $Scenario17; '18' = $Scenario18; '19' = $Scenario19; '20' = $Scenario20; '21' = $Scenario21; '22' = $Scenario22; '23' = $Scenario23; '24' = $Scenario24
    '27' = $Scenario27; '28' = $Scenario28; '29' = $Scenario29; '30' = $Scenario30; '31' = $Scenario31; '32' = $Scenario32; '33' = $Scenario33 }
  foreach ($scName in $all.Keys) {
    "== scenario $scName"
    $projFrom = $script:Projects.Count
    $scRes = @(Invoke-Scenario $all[$scName] $TestPin '')
    foreach ($res in $scRes) { Check $res.CheckTitle $res.CheckOk }
    # A failed check: the end of the step logs of its projects (the temporary folder is removed at the end).
    if (@($scRes | Where-Object { -not $_.CheckOk }).Count -gt 0) {
      for ($pi = $projFrom; $pi -lt $script:Projects.Count; $pi++) {
        foreach ($runLog in '01_runs.log', '09_runs.log') {
          $runLogText = Read-TestFile (Join-Path $script:Projects[$pi] "setup\logs\$runLog")
          if ($runLogText) { "    ---- $($script:Projects[$pi]) $runLog (end)"; ($runLogText -split "`r?`n" | Select-Object -Last 30) | ForEach-Object { "    | $_" } }
        }
      }
    }
  }

  # ---------------------------------------------------------------- 25. the sources
  "== 25. the sources"
  $setupScripts = @(Get-ChildItem -LiteralPath $SetupDir -Filter '*.ps1' -File)
  $withSha = @($setupScripts | Where-Object { [IO.File]::ReadAllText($_.FullName).Contains($RealSha) } | ForEach-Object { $_.Name })
  $withUrl = @($setupScripts | Where-Object { [IO.File]::ReadAllText($_.FullName).Contains('gitlab.com/MobiusDevelopment') } | ForEach-Object { $_.Name })
  Check "the 40-character core commit is named in setup\*.ps1 only by 01_core_pin.ps1 (got: $($withSha -join ', '))" (($withSha -join ',') -eq '01_core_pin.ps1')
  Check "the GitLab address of Mobius is in setup\*.ps1 only in 01_core_pin.ps1 (got: $($withUrl -join ', '))" (($withUrl -join ',') -eq '01_core_pin.ps1')
  $markName = [regex]::Match($RealPinText, "function Get-L2CoreUnfitPath \{[^}]*Join-Path \`$LogsDir '([^']+)'").Groups[1].Value
  $wizStepsText = Read-Normal $WizSteps
  Check "the wizard reads the mark by the name of the pin file ('$markName')" (($markName -eq '09_core_unfit.txt') -and $wizStepsText.Contains("`$st.CoreUnfit = Test-Path -LiteralPath (Join-Path `$Logs '$markName')"))
  $pinTree = Get-Ast $PinFile
  $pinExits = @($pinTree.FindAll({ param($node) $node -is [System.Management.Automation.Language.ExitStatementAst] }, $true))
  $pinTop = @($pinTree.EndBlock.Statements | Where-Object { ($_ -isnot [System.Management.Automation.Language.FunctionDefinitionAst]) })
  $pinTopOk = ($pinTop.Count -eq 2) -and (@($pinTop | Where-Object { ($_ -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($_.Left.Extent.Text -in '$L2CoreCommit', '$L2CoreUrl') }).Count -eq 2)
  Check 'the pin file: no exit, no text SETUP, no param(); only functions and the two constants' (($pinExits.Count -eq 0) -and (-not $RealPinText.Contains('SETUP')) -and ($null -eq $pinTree.ParamBlock) -and $pinTopOk)
  $text01 = Read-Normal $Step01
  $code01 = (($text01 -split "`r`n") | Where-Object { $_ -notmatch '^\s*#' }) -join "`r`n"
  Check 'step 01: no "git clone" in its code (comments aside); it dot-sources 01_core_pin.ps1 and calls Sync-L2Core' ((-not $code01.Contains('git clone')) -and $text01.Contains("Join-Path `$PSScriptRoot '01_core_pin.ps1'") -and $text01.Contains('Sync-L2Core -Root $Root'))
  $wizJson = [IO.File]::ReadAllText($WizText) | ConvertFrom-Json
  $keysOk = $true
  foreach ($lang in 'ru', 'en') { foreach ($keyName in 'build_core_unfit', 'h_core', 'h_anchor') { if (-not "$($wizJson.$lang.$keyName)") { $keysOk = $false } } }
  Check 'wizard texts: build_core_unfit, h_core, h_anchor in ru and in en' $keysOk
  Check 'the card of wizard step 4 points to step 1 while the mark is there (if ($st.CoreUnfit) { $lines += (T ''h_core'') })' $wizStepsText.Contains("if (`$st.CoreUnfit) { `$lines += (T 'h_core') }")
  Check 'the phrase "another version of the Mobius core" - in the advice of step 09 and in the hint rule of the wizard' ((Read-Normal $Step09).Contains('another version of the Mobius core') -and $wizStepsText.Contains("'another version of the Mobius core'"))
  $pinSchemaFirst = [regex]::Match($RealPinText, '\$coreSchemaText = "([a-z_]+)`r').Groups[1].Value
  Check "the first line of the database mark of the pin file = the one of Save-L2SchemaMark in step 02 ('$pinSchemaFirst' / '$SchemaFirst')" (($SchemaFirst -ne '') -and ($pinSchemaFirst -eq $SchemaFirst))

  # ---------------------------------------------------------------- 20. spoils: each must fail its scenario
  "== 26. spoils of the pin file"
  $spoils = @(
    @{ Name = 'the pinned commit dropped (the tip is fetched)'; Body = $Scenario1; Edits = @(, @('fetch --depth 1 --filter=blob:none origin $CoreCommit"', 'fetch --depth 1 --filter=blob:none origin HEAD"')) },
    @{ Name = 'the mark removed before server\ is set aside'; Body = $Scenario7; Edits = @(, @('if ($coreSetAside) { Move-L2CoreServerAside', 'Remove-L2CoreUnfit -LogsDir $coreLogs; if ($coreSetAside) { Move-L2CoreServerAside')) },
    @{ Name = 'the old build zip not removed'; Body = $Scenario45; Edits = @(, @('try { Remove-Item -LiteralPath $coreOldZip.FullName -Force -ErrorAction Stop }', 'try { $null = $coreOldZip }')) },
    @{ Name = 'server\ set aside although bots were built on it'; Body = $Scenario6; Edits = @(, @('$coreSetAside = Test-L2CoreServerOther -ServerDir $coreServer', '$coreSetAside = (Test-Path -LiteralPath (Join-Path $coreServer ''game''))')) },
    @{ Name = 'branch (a) without Complete-L2CoreUnfit'; Body = $Scenario14; Edits = @(, @('      Complete-L2CoreUnfit -Root $Root -ServerDir $coreServer -LogsDir $coreLogs -OtherHead $coreFreshHead', '      $null = $coreFreshHead')) },
    @{ Name = 'branch (a) without the early "server running" check'; Body = $Scenario15; Edits = @(, @('    if ($coreMark -and $coreFreshOther) { Assert-L2CoreServerStopped }', '')) },
    @{ Name = 'branch (f) without the "server running" check'; Body = $Scenario19; Edits = @(, @('if ($coreSetAside) { Assert-L2CoreServerStopped }', '$null = $coreSetAside')) },
    @{ Name = 'Complete-L2CoreUnfit without the "server running" check'; Body = $Scenario20; Edits = @(, @('    Assert-L2CoreServerStopped', '    $null = 0')) },
    @{ Name = 'HEAD read through git -C'; Body = $Scenario11; Edits = @(@("  if (-not (Test-Path -LiteralPath (Join-Path `$RepoDir '.git'))) { return '' }", ''), @("--git-dir=```"`$(Join-Path `$RepoDir '.git')```"", "-C ```"`$RepoDir```"")) }
  )
  $spoilNo = 0
  foreach ($spoil in $spoils) {
    $spoilNo++
    $spoiled = $TestPin
    $applied = $true
    foreach ($edit in $spoil.Edits) {
      if (-not $spoiled.Contains($edit[0])) { $applied = $false; continue }
      $spoiled = $spoiled.Replace($edit[0], $edit[1])
    }
    if (-not $applied) { Check "spoil '$($spoil.Name)': the text to spoil is not in the pin file - the spoil does not apply" $false; continue }
    $spoilRes = @()
    $spoilError = ''
    try { $spoilRes = @(Invoke-Scenario $spoil.Body $spoiled "_spoil$spoilNo") } catch { $spoilError = $_.Exception.Message }
    $fell = @($spoilRes | Where-Object { -not $_.CheckOk } | ForEach-Object { $_.CheckTitle })
    Check "spoil caught: $($spoil.Name)$(if ($fell) { ' - failed: ' + $fell[0] })$(if ($spoilError) { ' - harness error: ' + $spoilError })" (($spoilError -eq '') -and ($fell.Count -gt 0))
  }
  "== 34. spoils of step 01"
  $plain01 = $script:Text01
  $spoils01 = @(
    @{ Name = 'a plain run leaves L2J_Mobius.old'; Body = $Scenario31; Old = 'if ([IO.Directory]::Exists($OldRepo)) {
  # The core'; New = 'if ($freshOn -and [IO.Directory]::Exists($OldRepo)) {
  # The core' },
    @{ Name = 'the old tree comes back on a failure anywhere'; Body = $Scenario32; Old = '$freshOn = $false
'; New = '$freshOn = [bool]$Fresh
' },
    @{ Name = 'no NOTE about another core'; Body = $Scenario33; Old = 'if ($headWas -and ('; New = 'if ($false -and (' })
  foreach ($spoil in $spoils01) {
    $spoilNo++
    $oldText = $spoil.Old -replace '\r?\n', "`r`n"
    $at = $plain01.IndexOf($oldText)
    if ($at -lt 0) { Check "spoil of step 01 '$($spoil.Name)': the text to spoil is not in the step" $false; continue }
    $script:Text01 = $plain01.Substring(0, $at) + ($spoil.New -replace '\r?\n', "`r`n") + $plain01.Substring($at + $oldText.Length)
    $spoilRes = @(); $spoilError = ''
    try { $spoilRes = @(Invoke-Scenario $spoil.Body $TestPin "_spoil$spoilNo") } catch { $spoilError = $_.Exception.Message }
    $script:Text01 = $plain01
    $fell = @($spoilRes | Where-Object { -not $_.CheckOk } | ForEach-Object { $_.CheckTitle })
    Check "spoil of step 01 caught: $($spoil.Name)$(if ($fell) { ' - failed: ' + $fell[0] })$(if ($spoilError) { ' - harness error: ' + $spoilError })" (($spoilError -eq '') -and ($fell.Count -gt 0))
  }
} catch {
  $script:Checks++
  $script:Failed++
  "  FAIL  the harness stopped: $($_.Exception.Message)"
  $_.ScriptStackTrace
} finally {
  Remove-Item -LiteralPath $Work -Recurse -Force -ErrorAction SilentlyContinue
}

if (($script:Failed -eq 0) -and ($script:Checks -gt 0)) { "CORE PIN TEST ALL OK ($($script:Checks))"; exit 0 }
"CORE PIN TEST FAILED ($($script:Failed) of $($script:Checks))"
exit 1
