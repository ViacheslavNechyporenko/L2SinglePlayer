# Money order harness (ADR-0074, owner quiz 16.12: "the weapon first", "the 3rd profession when the gear is C or better", the craft goal by
# "use and the queue"). Checks without the game, on the real kb\*.json: which recipes are hard to get and the best weapon a bot can get, the
# trips of the bots of 45 / 55 (the weapon bought at once, from the bank too, the saving for it), the hours of stock and the CP potions, the
# special ability / the re-roll / the jewels that wait, the saving for the 3rd profession at 78, the order of the craft goals, the crowd, 300
# bots of one role (the distribution is printed). Then spoiled copies of the sources (a rule taken out): the same checks must fail on each.
# Compiles the module (src\aibots) and MoneyOrderTest.java into tools\money_order_test\build\classes and runs it in
# tools\money_order_test\build\work (copies of kb\*.json). Writes nothing outside tools\money_order_test\build.
# -DepsRoot: the folder with tools\jdk-27* and server\libs (a worktree has none) - the project by default.
# -Snapshot: the module of the last commit (git archive HEAD) with the files of ADR-0074 from the working tree on top - unfinished edits of
# others do not get in the way.
# The last line: "MONEY ORDER TEST ALL OK (N)" or "MONEY ORDER TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '', [switch]$Snapshot)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('MONEY ORDER TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('MONEY ORDER TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy
# The Mammon / priest multisells (AiSignsTrade: the Sealed A / S pieces and their recipes) - read from the server, copied into the run folder.
$multiCopy = Join-Path $workDir 'data\multisell'
New-Item -ItemType Directory -Force $multiCopy | Out-Null
foreach ($multiId in @('311262504', '311262505', '311262506', '311262507', '311262510', '311262511', '311132501', '500')) {
	$multiFile = Join-Path $DepsRoot ('server\game\data\multisell\' + $multiId + '.xml')
	if (Test-Path $multiFile) { Copy-Item $multiFile $multiCopy }
	else { Write-Output ('note: no ' + $multiFile + ' (the A / S goals need it)') }
}

if ($Snapshot) {
	$zipFile = Join-Path $buildDir 'head.zip'
	& git -C $projectDir archive --format=zip -o $zipFile HEAD src/aibots
	if ($LASTEXITCODE -ne 0) { Write-Output 'MONEY ORDER TEST FAILED: git archive'; exit 1 }
	Expand-Archive -LiteralPath $zipFile -DestinationPath (Join-Path $buildDir 'head')
	$headDir = Join-Path $buildDir 'head\src\aibots'
	foreach ($own in @('AiBrain', 'AiCraft', 'AiCraftGrade', 'AiGearDeal', 'AiTrip', 'AiTripGear', 'AiSupply', 'AiSocial', 'AiBazaarBot')) {
		Copy-Item -Force (Join-Path $srcDir ($own + '.java')) $headDir
	}
	$srcDir = $headDir
}
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'MoneyOrderTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + MoneyOrderTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'MONEY ORDER TEST FAILED: does not compile'; exit 1 }

# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
function Invoke-Harness([string]$ClassPath) {
	$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$ClassPath`" org.l2jmobius.gameserver.aibots.MoneyOrderTest `"$srcDir`" 2>&1")
	return @{ Code = $LASTEXITCODE; Lines = $lines }
}

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$result = Invoke-Harness "$classDir;$libs"
$result.Lines | ForEach-Object { Write-Output $_ }
$okCount = @($result.Lines | Where-Object { $_ -like '  ok   *' }).Count
$badCount = @($result.Lines | Where-Object { $_ -like '  FAIL *' }).Count
if (($result.Code -ne 0) -and ($badCount -eq 0)) { $badCount = 1 }

# The spoiled copies: one rule taken out of one file - the harness must fail.
$spoils = @(
	@('the weapon before the armor before the jewels', 'AiCraft', 'if (slotA != slotB)', 'if ((slotA != slotB) && (slotA > 9))'),
	@('the old order: the blockers before the crowd', 'AiCraft', 'final boolean manyA = crowd.many(a.item());', 'if (a.blockers().size() != b.blockers().size()) { return a.blockers().size() < b.blockers().size(); } final boolean manyA = crowd.many(a.item());'),
	@('the steps of the crowd', 'AiCraft', 'return count.getOrDefault(item, 0) / CROWD_STEP;', 'return 0;'),
	@('the pieces left to the others take no goal away', 'AiCraft', 'PASSED.put(bot, rivals(best, open));', 'PASSED.remove(bot);'),
	@('no jewel goal while the weapon is behind', 'AiCraft', 'return out.isEmpty() ? all : out;', 'return all;'),
	@('a crowded piece after a free one', 'AiCraft', 'final boolean manyA = crowd.many(a.item());', 'final boolean manyA = crowd.many(b.item());'),
	@('a recipe below 0.05% is hard', 'AiCraft', 'HARD_CHANCE = 0.05;', 'HARD_CHANCE = 0.0;'),
	@('no special ability while the weapon is behind', 'AiCraft', '(sa != null) && !AiGearDeal.weaponBehind(s)', 'sa != null'),
	@('2 hours of stock while the weapon is behind', 'AiSupply', 'return behind ? Math.min', 'return behind && (h < 0) ? Math.min'),
	@('20 CP potions at most', 'AiSupply', 'BEHIND_CP = 20;', 'BEHIND_CP = 2_000;'),
	@('the 3rd profession waits for the C set', 'AiBrain', '(tier == 2) && (setGrade < ', '(tier == 9) && (setGrade < '),
	@('the price of the weapon kept from the consumables', 'AiBrain', 'AiGearDeal.weaponHold(s));', '0L);'),
	@('10 minutes between the trips for the weapon', 'AiGearDeal', 'WEAPON_TRIP_MS = 10 *', 'WEAPON_TRIP_MS = 60 *'),
	@('the saving for the weapon without a limit', 'AiGearDeal', 'if (town && ((planned[slotIndex]', 'if (town && (hold < 0) && ((planned[slotIndex]'),
	@('the Market: a small part of the weapon price a deal', 'AiGearDeal', 'Math.min(funds, v.price() / SAVING_PART)', 'funds'),
	@('no weapon in between while the bot saves for C', 'AiGearDeal', 'if (town && (planned[slotIndex] > 0) && (price > stepLimit', 'if (town && (planned[slotIndex] < 0) && (price > stepLimit'),
	@('a hard D / C piece does not shut its slot', 'AiGearDeal', 'gradeForLevel(s.level())) && !t.hard() && ', 'gradeForLevel(s.level())) && '),
	@('the CP potions before a siege', 'AiSupply', 'behind && !prep && (id == AiBrain.CP_POTION)', 'behind && (id == AiBrain.CP_POTION)'),
	@('a weapon nobody sold does not hold the consumables', 'AiBrain', 'final int hold = weaponUnsold ? 0 : ', 'final int hold = weaponUnsold && (money < 0) ? 0 : '),
	@('the jewels wait for the weapon', 'AiGearDeal', 'AiBrain.isJewel(g.slot()) && weaponBehind(s)', 'AiBrain.isJewel(g.slot()) && (cost < 0)')
)
Write-Output 'Spoiled copies: each must fail'
$spoilNo = 0
foreach ($spoil in $spoils) {
	$spoilNo++
	$text = [System.IO.File]::ReadAllText((Join-Path $srcDir ($spoil[1] + '.java')))
	$at = $text.IndexOf($spoil[2])
	if (($at -lt 0) -or ($text.IndexOf($spoil[2], $at + 1) -ge 0)) {
		Write-Output ('  FAIL spoil "' + $spoil[0] + '": the text to spoil is not once in ' + $spoil[1] + '.java')
		$badCount++
		continue
	}
	$spoilDir = Join-Path $buildDir ('spoil' + $spoilNo)
	New-Item -ItemType Directory -Force (Join-Path $spoilDir 'classes') | Out-Null
	$spoilFile = Join-Path $spoilDir ($spoil[1] + '.java')
	[System.IO.File]::WriteAllText($spoilFile, $text.Replace($spoil[2], $spoil[3]))
	& $javacExe -proc:none -nowarn -encoding UTF-8 -d (Join-Path $spoilDir 'classes') -cp "$classDir;$libs" $spoilFile
	if ($LASTEXITCODE -ne 0) { Write-Output ('  FAIL spoil "' + $spoil[0] + '": does not compile'); $badCount++; continue }
	$spoiled = Invoke-Harness ((Join-Path $spoilDir 'classes') + ";$classDir;$libs")
	$caught = @($spoiled.Lines | Where-Object { $_ -like '  FAIL *' })
	if (($spoiled.Code -eq 1) -and ($caught.Count -gt 0)) {
		Write-Output ('  ok   spoil "' + $spoil[0] + '" is caught by ' + $caught.Count + ' check(s):' + $caught[0].Substring(6))
		$okCount++
	}
	else { Write-Output ('  FAIL spoil "' + $spoil[0] + '" is not caught (code ' + $spoiled.Code + ')'); $badCount++ }
}

if (($badCount -eq 0) -and ($okCount -gt 0)) {
	Write-Output ('MONEY ORDER TEST ALL OK (' + $okCount + ')')
	exit 0
}
Write-Output ('MONEY ORDER TEST FAILED ' + $badCount + ' of ' + ($okCount + $badCount))
exit 1
