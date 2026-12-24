# ADR-0091 (owner quiz 21.12): harness of core hook H22a-c - an idle minion whose leader is behind a wall does not search ten paths to him
# on every think. Takes the three Apply-Hook calls out of setup\09_build_bots.ps1 by its syntax tree, runs the step's own Apply-Hook on
# copies of Creature.java (HEAD of the L2J_Mobius clone and the working tree's file, which a build may have hooked already), checks the
# text around each anchor, a second run without a change, and compiles the hooked file against server\libs (JDK 27).
# Writes only into tools\minion_hook_test\build. The core tree is only read. Monsters in the world - only in the game.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\minion_hook_test\run.ps1
# The last line: "MINION HOOK TEST ALL OK (N)" or "MINION HOOK TEST FAILED (k of N)". Exit code 0 / 1.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$buildDir = Join-Path $PSScriptRoot 'build'
if (Test-Path -LiteralPath $buildDir) { Remove-Item -LiteralPath $buildDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $buildDir | Out-Null
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$script:checkCount = 0
$script:failCount = 0
function Test-L2Check([bool]$Ok, [string]$What)
{
	$script:checkCount++
	if ($Ok) { Write-Output ('  ok    ' + $What) } else { $script:failCount++; Write-Output ('FAIL: ' + $What) }
}
function Log($m) { $script:hookLog += [string]$m }
$errorList = $null
$tokenList = $null
$stepAst = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $projectDir 'setup\09_build_bots.ps1'), [ref]$tokenList, [ref]$errorList)
Test-L2Check (@($errorList).Count -eq 0) 'setup\09_build_bots.ps1 parses'
$applyFn = $stepAst.Find({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'Apply-Hook') }, $true)
. ([scriptblock]::Create($applyFn.Extent.Text))
$hooks = @($stepAst.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Apply-Hook') -and ($node.CommandElements.Count -eq 5) -and ($node.CommandElements[2].Extent.Text -like "'H22*") }, $true))
Test-L2Check ($hooks.Count -eq 3) ('three Apply-Hook H22 calls: ' + $hooks.Count)
Test-L2Check (@($hooks | Where-Object { $_.CommandElements[1].Extent.Text -ne '$cre' }).Count -eq 0) 'all of them into $cre'
Test-L2Check (@($hooks | Where-Object { $_.Extent.Text -match 'aibots\.' }).Count -eq 0) 'the hook names no module class'
$rel = 'L2J_Mobius_CT_0_Interlude/java/org/l2jmobius/gameserver/entity/actor/Creature.java'
$coreRepo = Join-Path $projectDir 'L2J_Mobius'
$headFile = Join-Path $buildDir 'head\Creature.java'
$treeFile = Join-Path $buildDir 'tree\Creature.java'
New-Item -ItemType Directory -Force -Path (Split-Path $headFile), (Split-Path $treeFile) | Out-Null
$headText = (& git -C $coreRepo show ('HEAD:' + $rel)) -join "`r`n"
[IO.File]::WriteAllText($headFile, $headText + "`r`n", $Utf8NoBom)
Copy-Item -LiteralPath (Join-Path $coreRepo ($rel -replace '/', '\')) $treeFile
foreach ($pair in @(@('HEAD', $headFile), @('tree', $treeFile)))
{
	$name = $pair[0]
	$cre = $pair[1]
	$script:hookLog = @()
	foreach ($hook in $hooks) { . ([scriptblock]::Create($hook.Extent.Text)) }
	$text = [IO.File]::ReadAllText($cre)
	foreach ($id in 'H22a', 'H22b', 'H22c')
	{
		Test-L2Check ([regex]::Matches($text, 'AIBOTS-HOOK ' + $id + '\b').Count -eq 1) ($name + ': one mark ' + $id)
	}
	Test-L2Check ($text -match 'private long _aibotsNextSearch; // AIBOTS-HOOK H22a') ($name + ': the field')
	Test-L2Check ($text -match '(?s)getIntention\(\) == Intention\.ACTIVE\) && \(System\.currentTimeMillis\(\) < _aibotsNextSearch\)\) // AIBOTS-HOOK H22b\s+\{\s+return;\s+\}\s+// Movement checks\.\s+if \(\(GeoEngineConfig\.PATHFINDING > 0\)') ($name + ': the pause stands before the movement checks')
	Test-L2Check ($text -match '(?s)if \(!found && isAttackable\(\)\)\s+\{\s+_aibotsNextSearch = System\.currentTimeMillis\(\) \+ 10_000; // AIBOTS-HOOK H22c\s+int xMin') ($name + ': the pause starts with the wide search')
	foreach ($hook in $hooks) { . ([scriptblock]::Create($hook.Extent.Text)) }
	Test-L2Check ([IO.File]::ReadAllText($cre) -ceq $text) ($name + ': a second run changes nothing')
	$javac = Join-Path $projectDir 'tools\jdk-27+35\bin\javac.exe'
	$classOut = Join-Path $buildDir ('classes_' + $name)
	New-Item -ItemType Directory -Force -Path $classOut | Out-Null
	$out = cmd /c "`"$javac`" -proc:none -nowarn -encoding UTF-8 -d `"$classOut`" -cp `"$projectDir\server\libs\*`" `"$cre`" 2>&1"
	Test-L2Check ($LASTEXITCODE -eq 0) ($name + ': the hooked Creature.java compiles')
	if ($LASTEXITCODE -ne 0) { $out | Select-Object -First 12 | Write-Output }
}
if ($script:failCount -gt 0) { Write-Output ('MINION HOOK TEST FAILED (' + $script:failCount + ' of ' + $script:checkCount + ')'); exit 1 }
Write-Output ('MINION HOOK TEST ALL OK (' + $script:checkCount + ')')
exit 0
