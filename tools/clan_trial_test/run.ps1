# Core 10.12 (owner quiz 10.12): harness of the clan trial (AiClanTrial) and of core hook H19 (the trade distance x2).
#  1. ClanTrialTest - the words, the war-kill count, clans.json round trip (from an empty folder), the fight trial's state machine,
#     the siege / raid / festival refusal, the wiring by the text of the sources.
#  2. H19a-c - the three Apply-Hook calls are taken out of setup\09_build_bots.ps1 by its syntax tree (the same pattern and replacement
#     the build uses), applied like Apply-Hook to copies of TradeRequest.java / TradeDone.java (git HEAD of L2J_Mobius, and the working
#     tree's copy with the other hooks): each anchor found exactly once, a second run changes nothing; the copies compile against
#     server\libs; TradeSocketTest - the module plugs 300 into the patched socket, the stock core is left at its 150.
# Compiles the module (src\aibots) with JDK 27 against server\libs into %TEMP%\l2bot_clan_trial_test. Writes nothing into the project.
# Exit code 0 = ALL OK.
param([string[]]$Exclude = @())
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_clan_trial_test'
$modDir = Join-Path $tempDir 'mod'
$testDir = Join-Path $tempDir 'test'
$runDir = Join-Path $tempDir 'run'
$hookSrcDir = Join-Path $tempDir 'hooksrc'
$hookOutDir = Join-Path $tempDir 'hookout'
foreach ($dir in @($modDir, $testDir, $runDir, $hookSrcDir, $hookOutDir))
{
	if (Test-Path $dir) { Remove-Item -Recurse -Force $dir }
	New-Item -ItemType Directory -Force $dir | Out-Null
}
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$sources = Get-ChildItem (Join-Path $srcDir '*.java') | Where-Object { $Exclude -notcontains $_.Name } | ForEach-Object { $_.FullName }
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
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

Write-Output 'compile: module'
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'CLAN TRIAL TEST FAILED: module does not compile'; exit 1 }
Write-Output 'compile: test'
$testSources = Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName }
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" $testSources
if ($LASTEXITCODE -ne 0) { Write-Output 'CLAN TRIAL TEST FAILED: test does not compile'; exit 1 }

# From here on a line on stderr of java / git (the logs of the module) is not an error of the script.
$ErrorActionPreference = 'Continue'
Write-Output '--- ClanTrialTest'
$classPath = "$testDir;$modDir;$libs"
$errLog = Join-Path $tempDir 'clan_trial_stderr.log'
Push-Location $runDir
try
{
	& $javaExe '-Dstdout.encoding=UTF-8' -cp $classPath org.l2jmobius.gameserver.aibots.ClanTrialTest $srcDir 2>$errLog
	$trialCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($trialCode -ne 0) { Write-Output ('ClanTrialTest code ' + $trialCode + ', stderr: ' + $errLog) }

Write-Output '--- H19 (setup\09_build_bots.ps1 on copies of the core files)'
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
	if ($hookId -notlike 'H19*') { continue }
	$replAst = $elements[4]
	$replOk = ($replAst -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or (($replAst -is [System.Management.Automation.Language.ExpandableStringExpressionAst]) -and ($replAst.NestedExpressions.Count -eq 0))
	Test-L2Check $replOk ("[$hookId] the replacement is a plain string (no expansion)")
	$hookList += [pscustomobject]@{ Id = $hookId; FileVar = $elements[1].VariablePath.UserPath; Pattern = $elements[3].Value; Replacement = $replAst.Value }
}
$hookIds = (($hookList | ForEach-Object { $_.Id }) -join ',')
Test-L2Check ($hookIds -eq 'H19a,H19b,H19c') ('three hooks H19a,H19b,H19c in this order: ' + $hookIds)
$stepText = [IO.File]::ReadAllText($stepFile)
Test-L2Check ($stepText -match "\`$trq = Join-Path \`$Chron 'java\\org\\l2jmobius\\gameserver\\network\\clientpackets\\TradeRequest\.java'") '$trq is TradeRequest.java'
Test-L2Check ($stepText -match "\`$tdn = Join-Path \`$Chron 'java\\org\\l2jmobius\\gameserver\\network\\clientpackets\\TradeDone\.java'") '$tdn is TradeDone.java'
foreach ($hookItem in $hookList)
{
	$expectVar = if ($hookItem.Id -eq 'H19c') { 'tdn' } else { 'trq' }
	Test-L2Check ($hookItem.FileVar -eq $expectVar) ("[$($hookItem.Id)] goes into `$$expectVar")
	Test-L2Check (-not ($hookItem.Replacement -cmatch 'gameserver\.aibots|AiBot|AiSocial|AiClan')) ("[$($hookItem.Id)] names no module class (CLAUDE.md 4.5)")
	Test-L2Check ($hookItem.Replacement -match ('AIBOTS-HOOK ' + $hookItem.Id)) ("[$($hookItem.Id)] the replacement carries its marker")
}
$stepAsciiOk = -not ([IO.File]::ReadAllBytes($stepFile) | Where-Object { $_ -gt 127 } | Select-Object -First 1)
Test-L2Check $stepAsciiOk 'setup\09_build_bots.ps1 is ASCII'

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
$corePath = 'L2J_Mobius_CT_0_Interlude/java/org/l2jmobius/gameserver/network/clientpackets'
$utf8Plain = New-Object System.Text.UTF8Encoding($false)
$variants = @('head', 'tree')
foreach ($variant in $variants)
{
	$variantDir = Join-Path $hookSrcDir $variant
	New-Item -ItemType Directory -Force $variantDir | Out-Null
	$requestFile = Join-Path $variantDir 'TradeRequest.java'
	$doneFile = Join-Path $variantDir 'TradeDone.java'
	if ($variant -eq 'head')
	{
		cmd /c "git -C `"$coreRepo`" show HEAD:$corePath/TradeRequest.java > `"$requestFile`""
		cmd /c "git -C `"$coreRepo`" show HEAD:$corePath/TradeDone.java > `"$doneFile`""
	}
	else
	{
		$treeDir = Join-Path $coreRepo 'L2J_Mobius_CT_0_Interlude\java\org\l2jmobius\gameserver\network\clientpackets'
		Copy-Item -LiteralPath (Join-Path $treeDir 'TradeRequest.java') -Destination $requestFile
		Copy-Item -LiteralPath (Join-Path $treeDir 'TradeDone.java') -Destination $doneFile
	}
	Test-L2Check ((Test-Path $requestFile) -and ((Get-Item $requestFile).Length -gt 1000)) "[$variant] TradeRequest.java taken"
	Test-L2Check ((Test-Path $doneFile) -and ((Get-Item $doneFile).Length -gt 1000)) "[$variant] TradeDone.java taken"
	$texts = @{ trq = [IO.File]::ReadAllText($requestFile); tdn = [IO.File]::ReadAllText($doneFile) }
	# 29.12 (owner): the working tree of a machine where setup 09 has run carries the hooks already - that is its normal state, not a failure.
	$treeHooked = ($variant -eq 'tree') -and ($texts.trq -match 'AIBOTS-HOOK H19')
	Test-L2Check ($treeHooked -or -not ($texts.trq -match 'AIBOTS-HOOK H19')) "[$variant] no H19 before$(if ($treeHooked) { ' (the tree is hooked by setup 09 already)' })"
	foreach ($hookItem in $hookList)
	{
		$applied = Invoke-L2HookCopy $texts[$hookItem.FileVar] $hookItem
		Test-L2Check ((($applied.Status -eq 'inserted') -and ($applied.Found -eq 1)) -or ($treeHooked -and ($applied.Status -eq 'present'))) "[$variant][$($hookItem.Id)] the anchor found exactly once: $($applied.Status) $($applied.Found)"
		$texts[$hookItem.FileVar] = $applied.Text
	}
	$firstRequest = $texts.trq
	$firstDone = $texts.tdn
	foreach ($hookItem in $hookList)
	{
		$again = Invoke-L2HookCopy $texts[$hookItem.FileVar] $hookItem
		Test-L2Check ($again.Status -eq 'present') "[$variant][$($hookItem.Id)] a second run: already present"
		# H19a adds its lines after its anchor (the anchor stays, once); H19b / H19c rewrite theirs (gone - no double insert even without the marker).
		$anchorLeft = if ($hookItem.Id -eq 'H19a') { 1 } else { 0 }
		Test-L2Check ([regex]::Matches($texts[$hookItem.FileVar], $hookItem.Pattern).Count -eq $anchorLeft) "[$variant][$($hookItem.Id)] the anchor after the hook: $anchorLeft"
		Test-L2Check ([regex]::Matches($texts[$hookItem.FileVar], ('AIBOTS-HOOK ' + $hookItem.Id + '\b')).Count -eq 1) "[$variant][$($hookItem.Id)] one marker"
	}
	Test-L2Check (($texts.trq -ceq $firstRequest) -and ($texts.tdn -ceq $firstDone)) "[$variant] a second run changes nothing"
	Test-L2Check (-not ($texts.trq -match 'calculateDistance3D\(partner\) > 150\)')) "[$variant] TradeRequest: no fixed 150 left"
	Test-L2Check (-not ($texts.tdn -match 'calculateDistance3D\(trade\.getPartner\(\)\) > 150\)')) "[$variant] TradeDone: no fixed 150 left"
	Test-L2Check ($texts.trq.Contains('(aibotsRange == null) ? 150 : aibotsRange.getAsInt()')) "[$variant] TradeRequest: the core's 150 when the socket is empty"
	if ($variant -eq 'tree') { Test-L2Check ($texts.trq -match 'AIBOTS-HOOK H4') '[tree] H4 kept next to H19' }
	[IO.File]::WriteAllText($requestFile, $texts.trq, $utf8Plain)
	[IO.File]::WriteAllText($doneFile, $texts.tdn, $utf8Plain)
	$variantOut = Join-Path $hookOutDir $variant
	New-Item -ItemType Directory -Force $variantOut | Out-Null
	& $javacExe -proc:none -nowarn -encoding UTF-8 -d $variantOut -cp "$modDir;$libs" $requestFile $doneFile
	Test-L2Check ($LASTEXITCODE -eq 0) "[$variant] the hooked TradeRequest / TradeDone compile against server\libs"
	Write-Output ("--- TradeSocketTest ($variant)")
	& $javaExe '-Dstdout.encoding=UTF-8' -cp "$variantOut;$testDir;$modDir;$libs" org.l2jmobius.gameserver.aibots.TradeSocketTest patched 2>>$errLog
	Test-L2Check ($LASTEXITCODE -eq 0) "[$variant] the module plugs 300 into the hooked socket"
}
Write-Output '--- TradeSocketTest (stock server\libs)'
& $javaExe '-Dstdout.encoding=UTF-8' -cp "$testDir;$modDir;$libs" org.l2jmobius.gameserver.aibots.TradeSocketTest stock 2>>$errLog
Test-L2Check ($LASTEXITCODE -eq 0) '[stock] the plug answers whether the core has the socket'

Write-Output ('H19 checks ' + $psChecks + ', failed ' + $psFails)
if (($trialCode -eq 0) -and ($psFails -eq 0))
{
	Write-Output 'CLAN TRIAL TEST: ALL OK'
	exit 0
}
Write-Output ('CLAN TRIAL TEST FAILED: ClanTrialTest code ' + $trialCode + ', H19 failed ' + $psFails)
exit 1
