# Core 12.12 (owner quiz 12.12): harness of core hook H20 (the cursed weapon level told to the clients - no aura of the sword: a client
# fell in FNCursedWeaponEffect::Init drawing it) and of the setting behind it (life.ini CursedAura).
#  1. CursedAuraTest rule - the default (no aura), true / false / garbage / a missing key, the level told at every core level,
#     the "tell the holders again" decision.
#  2. H20a-c - the three Apply-Hook calls are taken out of setup\09_build_bots.ps1 by its syntax tree (the same pattern and replacement
#     the build uses) and applied like Apply-Hook to copies of CursedWeaponsManager.java / CharInfo.java / UserInfo.java (git HEAD of
#     L2J_Mobius, and the working tree's copy - already hooked there after a build): each anchor found exactly once, a second run
#     changes nothing, no module class named; the three copies compile together against server\libs; CursedAuraTest patched - the
#     module plugs its function into the hooked socket; CursedAuraTest stock - on the server's own core the plug answers whether the
#     field is there.
# Compiles the module (src\aibots) with JDK 27 against server\libs into tools\cursed_aura_test\build. Writes nothing outside it.
# Run with the game server stopped (a compile of the module). The last line: "CURSED AURA TEST ALL OK, N" or "CURSED AURA TEST FAILED: ...".
# Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\cursed_aura_test\build'
$modDir = Join-Path $buildDir 'mod'
$testDir = Join-Path $buildDir 'test'
$hookSrcDir = Join-Path $buildDir 'hooksrc'
$hookOutDir = Join-Path $buildDir 'hookout'
if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
foreach ($dir in @($modDir, $testDir, $hookSrcDir, $hookOutDir))
{
	New-Item -ItemType Directory -Force $dir | Out-Null
}
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$psChecks = 0
$psFails = 0
function Test-L2Check
{
	param([bool]$Ok, [string]$What)
	$script:psChecks++
	if (-not $Ok)
	{
		$script:psFails++
		Write-Output ('FAIL: ' + $What)
	}
}

# Runs CursedAuraTest in its own empty folder (it writes data\aibots\life.ini there); returns the exit code and counts its checks.
$javaChecks = 0
function Invoke-L2AuraTest
{
	param([string]$Mode, [string]$ClassPath, [string]$Name)
	$runDir = Join-Path $script:buildDir ('run_' + $Name)
	New-Item -ItemType Directory -Force $runDir | Out-Null
	$outLog = Join-Path $script:buildDir ('out_' + $Name + '.log')
	Push-Location $runDir
	try
	{
		# stderr of java (the module's log lines) is merged into the file inside cmd - nothing is swallowed.
		cmd /c "`"$script:javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$ClassPath`" org.l2jmobius.gameserver.aibots.CursedAuraTest $Mode > `"$outLog`" 2>&1"
		$code = $LASTEXITCODE
	}
	finally
	{
		Pop-Location
	}
	$lines = @(Get-Content -LiteralPath $outLog -Encoding UTF8)
	$lines | Where-Object { $_ -like 'FAIL*' } | ForEach-Object { Write-Host ("[$Name] " + $_) }
	$tail = $lines | Where-Object { $_ -match '^CursedAuraTest \(.*\): checks (\d+), failed (\d+)$' } | Select-Object -Last 1
	if ($tail -and ($tail -match 'checks (\d+), failed (\d+)$'))
	{
		$script:javaChecks += [int]$Matches[1]
		Write-Host ("[$Name] " + $tail)
	}
	else
	{
		Write-Host ("[$Name] no result line, code $code, output: $outLog")
		if ($code -eq 0) { $code = 3 }
	}
	return $code
}

Write-Output ('compile: module (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'CURSED AURA TEST FAILED: module does not compile'; exit 1 }
Write-Output 'compile: test'
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" (Join-Path $PSScriptRoot 'CursedAuraTest.java')
if ($LASTEXITCODE -ne 0) { Write-Output 'CURSED AURA TEST FAILED: test does not compile'; exit 1 }

# From here on a line on stderr of java / git is not an error of the script.
$ErrorActionPreference = 'Continue'
Write-Output '--- CursedAuraTest rule'
$ruleCode = Invoke-L2AuraTest 'rule' "$testDir;$modDir;$libs" 'rule'
Test-L2Check ($ruleCode -eq 0) ('CursedAuraTest rule: code ' + $ruleCode)

Write-Output '--- H20 (setup\09_build_bots.ps1 on copies of the core files)'
$stepFile = Join-Path $projectDir 'setup\09_build_bots.ps1'
$parseTokens = $null
$parseErrors = $null
$stepAst = [System.Management.Automation.Language.Parser]::ParseFile($stepFile, [ref]$parseTokens, [ref]$parseErrors)
Test-L2Check ($parseErrors.Count -eq 0) 'setup\09_build_bots.ps1 parses'
$hookCalls = $stepAst.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Apply-Hook') }, $true)
$hookList = @()
foreach ($callAst in $hookCalls)
{
	$elements = $callAst.CommandElements
	if (($elements.Count -ne 5) -or -not ($elements[2] -is [System.Management.Automation.Language.StringConstantExpressionAst])) { continue }
	$hookId = $elements[2].Value
	if ($hookId -notlike 'H20*') { continue }
	$replAst = $elements[4]
	$replOk = ($replAst -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or (($replAst -is [System.Management.Automation.Language.ExpandableStringExpressionAst]) -and ($replAst.NestedExpressions.Count -eq 0))
	Test-L2Check $replOk ("[$hookId] the replacement is a plain string (no expansion)")
	$hookList += [pscustomobject]@{ Id = $hookId; FileVar = $elements[1].VariablePath.UserPath; Pattern = $elements[3].Value; Replacement = $replAst.Value }
}
$hookIds = (($hookList | ForEach-Object { $_.Id }) -join ',')
Test-L2Check ($hookIds -eq 'H20a,H20b,H20c') ('three hooks H20a,H20b,H20c in this order: ' + $hookIds)
$stepText = [IO.File]::ReadAllText($stepFile)
Test-L2Check ($stepText -match "\`$cwm = Join-Path \`$Chron 'java\\org\\l2jmobius\\gameserver\\managers\\CursedWeaponsManager\.java'") '$cwm is CursedWeaponsManager.java'
Test-L2Check ($stepText -match "\`$cinf = Join-Path \`$Chron 'java\\org\\l2jmobius\\gameserver\\network\\serverpackets\\CharInfo\.java'") '$cinf is CharInfo.java'
Test-L2Check ($stepText -match "\`$uinf = Join-Path \`$Chron 'java\\org\\l2jmobius\\gameserver\\network\\serverpackets\\UserInfo\.java'") '$uinf is UserInfo.java'
$expectVars = @{ H20a = 'cwm'; H20b = 'cinf'; H20c = 'uinf' }
foreach ($hookItem in $hookList)
{
	Test-L2Check ($hookItem.FileVar -eq $expectVars[$hookItem.Id]) ("[$($hookItem.Id)] goes into `$$($expectVars[$hookItem.Id])")
	Test-L2Check (-not ($hookItem.Replacement -cmatch 'gameserver\.aibots|AiBot|AiLife|AiCursed')) ("[$($hookItem.Id)] names no module class (CLAUDE.md 4.5)")
	Test-L2Check ($hookItem.Replacement -match ('AIBOTS-HOOK ' + $hookItem.Id)) ("[$($hookItem.Id)] the replacement carries its marker")
	Test-L2Check (([regex]::Matches($hookItem.Replacement, "`n").Count + 1) -le 4) ("[$($hookItem.Id)] at most 3 lines of code (and an empty one)")
}
# The names of the step's variables do not differ only by case from another one (PowerShell: $f and $F are one variable).
$assigned = @($stepAst.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left -is [System.Management.Automation.Language.VariableExpressionAst]) }, $true) | ForEach-Object { $_.Left.VariablePath.UserPath })
foreach ($varName in @('cwm', 'cinf', 'uinf'))
{
	$spellings = @($assigned | Where-Object { $_ -ieq $varName } | Sort-Object -Unique -CaseSensitive)
	Test-L2Check ($spellings.Count -eq 1) ("`$$varName has one spelling in the step: " + ($spellings -join ','))
	Test-L2Check (@($assigned | Where-Object { $_ -ieq $varName }).Count -eq 1) ("`$$varName is assigned once in the step")
}
$stepAsciiOk = -not ([IO.File]::ReadAllBytes($stepFile) | Where-Object { $_ -gt 127 } | Select-Object -First 1)
Test-L2Check $stepAsciiOk 'setup\09_build_bots.ps1 is ASCII'
# The marker text "AIBOTS-HOOK H2" is what Apply-Hook looks for with H2 / H2b: no H20 hook may go into their file.
Test-L2Check (-not (@($hookList | Where-Object { $_.FileVar -eq 'rjp' }).Count)) 'no H20 hook goes into RequestJoinParty.java (the H2 marker would read it as present)'

# Apply-Hook of the step, on a text: the marker present - nothing; else the anchor must be there (counted), replaced like the step does.
function Invoke-L2HookCopy
{
	param([string]$FileText, $HookSpec)
	if ($FileText -match ('AIBOTS-HOOK ' + $HookSpec.Id)) { return [pscustomobject]@{ Text = $FileText; Status = 'present'; Found = 0 } }
	$found = [regex]::Matches($FileText, $HookSpec.Pattern).Count
	if ($found -eq 0) { return [pscustomobject]@{ Text = $FileText; Status = 'missing'; Found = 0 } }
	$newText = [regex]::Replace($FileText, $HookSpec.Pattern, $HookSpec.Replacement, 1)
	return [pscustomobject]@{ Text = $newText; Status = 'inserted'; Found = $found }
}

$coreRepo = Join-Path $projectDir 'L2J_Mobius'
$coreBase = 'L2J_Mobius_CT_0_Interlude/java/org/l2jmobius/gameserver'
$coreFiles = @{ cwm = 'managers/CursedWeaponsManager.java'; cinf = 'network/serverpackets/CharInfo.java'; uinf = 'network/serverpackets/UserInfo.java' }
$coreLine = 'buffer.writeInt(_player.isCursedWeaponEquipped() ? CursedWeaponsManager.getInstance().getLevel(_player.getCursedWeaponEquippedId()) : 0);'
$utf8Plain = New-Object System.Text.UTF8Encoding($false)
$socketCodes = @{}
foreach ($variant in @('head', 'tree'))
{
	$variantDir = Join-Path $hookSrcDir $variant
	New-Item -ItemType Directory -Force $variantDir | Out-Null
	$texts = @{}
	$paths = @{}
	foreach ($fileKey in @('cwm', 'cinf', 'uinf'))
	{
		$leaf = Split-Path $coreFiles[$fileKey] -Leaf
		$copyFile = Join-Path $variantDir $leaf
		if ($variant -eq 'head')
		{
			cmd /c "git -C `"$coreRepo`" show HEAD:$coreBase/$($coreFiles[$fileKey]) > `"$copyFile`""
		}
		else
		{
			Copy-Item -LiteralPath (Join-Path $coreRepo (($coreBase + '/' + $coreFiles[$fileKey]) -replace '/', '\')) -Destination $copyFile
		}
		Test-L2Check ((Test-Path $copyFile) -and ((Get-Item $copyFile).Length -gt 1000)) "[$variant] $leaf taken"
		$texts[$fileKey] = [IO.File]::ReadAllText($copyFile)
		$paths[$fileKey] = $copyFile
	}
	$hookedBefore = @($hookList | Where-Object { $texts[$_.FileVar] -match ('AIBOTS-HOOK ' + $_.Id) }).Count
	if ($variant -eq 'head')
	{
		Test-L2Check ($hookedBefore -eq 0) '[head] no H20 in the core of git HEAD'
		Test-L2Check ($texts.cinf.Contains($coreLine) -and $texts.uinf.Contains($coreLine)) '[head] both packets carry the core line the hook rewrites'
	}
	else
	{
		# The working tree carries H20 after a build (step 09 hooks it in place): all three or none.
		Test-L2Check (($hookedBefore -eq 0) -or ($hookedBefore -eq 3)) "[tree] H20 is in the working tree whole or not at all: $hookedBefore of 3"
	}
	foreach ($hookItem in $hookList)
	{
		$applied = Invoke-L2HookCopy $texts[$hookItem.FileVar] $hookItem
		if ($hookedBefore -eq 3)
		{
			Test-L2Check ($applied.Status -eq 'present') "[$variant][$($hookItem.Id)] already hooked by a build: $($applied.Status)"
		}
		else
		{
			Test-L2Check (($applied.Status -eq 'inserted') -and ($applied.Found -eq 1)) "[$variant][$($hookItem.Id)] the anchor found exactly once: $($applied.Status) $($applied.Found)"
		}
		$texts[$hookItem.FileVar] = $applied.Text
	}
	$firstTexts = @{ cwm = $texts.cwm; cinf = $texts.cinf; uinf = $texts.uinf }
	foreach ($hookItem in $hookList)
	{
		$again = Invoke-L2HookCopy $texts[$hookItem.FileVar] $hookItem
		Test-L2Check ($again.Status -eq 'present') "[$variant][$($hookItem.Id)] a second run: already present"
		# H20a adds its lines after its anchor (the anchor stays, once); H20b / H20c rewrite theirs (gone - no double insert even without the marker).
		$anchorLeft = if ($hookItem.Id -eq 'H20a') { 1 } else { 0 }
		Test-L2Check ([regex]::Matches($texts[$hookItem.FileVar], $hookItem.Pattern).Count -eq $anchorLeft) "[$variant][$($hookItem.Id)] the anchor after the hook: $anchorLeft"
		Test-L2Check ([regex]::Matches($texts[$hookItem.FileVar], ('AIBOTS-HOOK ' + $hookItem.Id + '\b')).Count -eq 1) "[$variant][$($hookItem.Id)] one marker"
		$texts[$hookItem.FileVar] = $again.Text
	}
	Test-L2Check (($texts.cwm -ceq $firstTexts.cwm) -and ($texts.cinf -ceq $firstTexts.cinf) -and ($texts.uinf -ceq $firstTexts.uinf)) "[$variant] a second run changes nothing"
	Test-L2Check ($texts.cwm.Contains('public static volatile java.util.function.IntUnaryOperator AIBOTS_CURSED_AURA;')) "[$variant] CursedWeaponsManager: the socket field"
	foreach ($fileKey in @('cinf', 'uinf'))
	{
		$leaf = Split-Path $coreFiles[$fileKey] -Leaf
		Test-L2Check (-not $texts[$fileKey].Contains($coreLine)) "[$variant] ${leaf}: the core line is rewritten"
		Test-L2Check ($texts[$fileKey].Contains('final int aibotsCursedLevel = _player.isCursedWeaponEquipped() ? CursedWeaponsManager.getInstance().getLevel(_player.getCursedWeaponEquippedId()) : 0;')) "[$variant] ${leaf}: the core's level is still computed as before"
		Test-L2Check ($texts[$fileKey].Contains('buffer.writeInt((aibotsAura == null) ? aibotsCursedLevel : aibotsAura.applyAsInt(aibotsCursedLevel));')) "[$variant] ${leaf}: the core's level when the socket is empty"
		Test-L2Check ([regex]::Matches($texts[$fileKey], 'buffer\.writeInt\(').Count -eq [regex]::Matches([IO.File]::ReadAllText($paths[$fileKey]), 'buffer\.writeInt\(').Count) "[$variant] ${leaf}: the packet writes as many ints as before"
	}
	foreach ($fileKey in @('cwm', 'cinf', 'uinf'))
	{
		[IO.File]::WriteAllText($paths[$fileKey], $texts[$fileKey], $utf8Plain)
	}
	$variantOut = Join-Path $hookOutDir $variant
	New-Item -ItemType Directory -Force $variantOut | Out-Null
	# One javac for the three: the packets must see the manager with the field, not the one of the jar.
	& $javacExe -proc:none -nowarn -encoding UTF-8 -d $variantOut -cp "$modDir;$libs" $paths.cwm $paths.cinf $paths.uinf
	Test-L2Check ($LASTEXITCODE -eq 0) "[$variant] the hooked CursedWeaponsManager / CharInfo / UserInfo compile against server\libs"
	Write-Output ("--- CursedAuraTest patched ($variant)")
	$socketCodes[$variant] = Invoke-L2AuraTest 'patched' "$variantOut;$testDir;$modDir;$libs" ('patched_' + $variant)
	Test-L2Check ($socketCodes[$variant] -eq 0) "[$variant] the module plugs its function into the hooked socket: code $($socketCodes[$variant])"
}
Write-Output '--- CursedAuraTest stock (server\libs)'
$stockCode = Invoke-L2AuraTest 'stock' "$testDir;$modDir;$libs" 'stock'
Test-L2Check ($stockCode -eq 0) ('[stock] the plug answers whether the core has the socket: code ' + $stockCode)

# The settings page: its white list must name the key, and the key must be in the defaults (AiLife.setValue refuses other keys).
$consoleText = [IO.File]::ReadAllText((Join-Path $srcDir 'AiConsole.java'))
$lifeText = [IO.File]::ReadAllText((Join-Path $srcDir 'AiLife.java'))
Test-L2Check ($consoleText.Contains('m.put("CursedAura", Kind.BOOL);')) 'AiConsole: CursedAura is a BOOL key of the settings page'
Test-L2Check ($lifeText.Contains('"CursedAura = false", //')) 'AiLife.DEFAULT_CONFIG: CursedAura = false'
Test-L2Check ($lifeText -match 'case "cursedaura" -> _cursedAura = value\.equalsIgnoreCase\("true"\);') 'AiLife.readConfig: only "true" turns the aura on'
$managerText = [IO.File]::ReadAllText((Join-Path $srcDir 'AiBotManager.java'))
Test-L2Check ([regex]::Matches($managerText, '(?m)^\t\tplugCursedAura\(\);').Count -eq 1) 'AiBotManager.init plugs the socket once'
Test-L2Check ($managerText -match 'AiLife\.init\(\);\r?\n\t+AiCursed\.auraSync\(\);') '//aibot reload tells the holders after life.ini is read'
$cursedText = [IO.File]::ReadAllText((Join-Path $srcDir 'AiCursed.java'))
Test-L2Check ($cursedText -match 'private static synchronized void dispatch\(long now\)\r?\n\t\{\r?\n\t\tauraSync\(\);') 'AiCursed.dispatch tells the holders (the settings page writes life.ini by itself)'

$total = $psChecks + $javaChecks
Write-Output ('script checks ' + $psChecks + ', failed ' + $psFails + '; java checks ' + $javaChecks)
if ($psFails -eq 0)
{
	Write-Output ('CURSED AURA TEST ALL OK, ' + $total)
	exit 0
}
Write-Output ('CURSED AURA TEST FAILED: ' + $psFails + ' of ' + $total)
exit 1
