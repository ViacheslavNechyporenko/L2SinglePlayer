# ECONOMY line harness (ADR-0085, owner quiz 19.12, package P6 of docs\craft_spec_2026-12-19.md). Checks without the game, on the real
# kb\*.json: the level bands of the grades, the share of the dressed bots, the items most bots lack, the whole line by the letter, the counters
# of the gear made, the row of a bot by the rules of the craft goals, the pieces "to grow into", the wiring by the text of the sources. Then
# spoiled copies of the sources (a rule taken out): the same checks must fail on each.
# Compiles the module (src\aibots) and EconomyTest.java into tools\economy_test\build\classes and runs it in tools\economy_test\build\work
# (copies of kb\*.json). Writes nothing outside tools\economy_test\build. Heavy for a minute: run it with the game server stopped.
# -DepsRoot: the folder with tools\jdk-27* and server\libs (a worktree has none) - the project by default.
# The last line: "ECONOMY TEST ALL OK (N)" or "ECONOMY TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('ECONOMY TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('ECONOMY TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$srcDir = Join-Path $buildDir 'src' # A copy taken at the start: the sources may change during the run.

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $srcDir | Out-Null
Copy-Item (Join-Path $projectDir 'src\aibots\*.java') $srcDir
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'EconomyTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + EconomyTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'ECONOMY TEST FAILED: does not compile'; exit 1 }

# $SpoilDir: the text checks read the spoiled copy there instead of the source.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
function Invoke-Harness([string]$ClassPath, [string]$SpoilDir) {
	$extraArg = if ($SpoilDir) { '"' + $SpoilDir + '"' } else { '' }
	$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$ClassPath`" org.l2jmobius.gameserver.aibots.EconomyTest `"$srcDir`" $extraArg 2>&1")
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
	@('a bot of a laboratory is not counted', 'AiEconomy', ' || (count <= 0) || AiCraftLab.isLab(bot))', ' || (count <= 0))'),
	@('two pieces of a lot are two', 'AiEconomy', 'g.grade())), count);', 'g.grade())), 1);'),
	@('a grade above counts as dressed', 'AiEconomy', 'weapon += r.weapon() >= grade ? 1 : 0;', 'weapon += r.weapon() == grade ? 1 : 0;'),
	@('the set is counted apart from the weapon', 'AiEconomy', 'set += r.armor() >= grade ? 1 : 0;', 'set += r.weapon() >= grade ? 1 : 0;'),
	@('the mark of T5 inside its band', 'AiEconomy', '(DRESSED_FROM[grade] > band[0]) && ', ''),
	@('the needs by the bots first', 'AiEconomy', 'comparingLong(e -> -e.getValue()[0]).thenComparingLong(e -> -e.getValue()[1])', 'comparingLong(e -> -e.getValue()[1]).thenComparingLong(e -> -e.getValue()[0])'),
	@('adena is no need', 'AiEconomy', '(e.getKey() != ADENA) && ', ''),
	@('ahead of the level only', 'AiEconomy', '&& (AiBrain.gradeForLevel(level) < grade))', '&& (AiBrain.gradeForLevel(level) <= grade))'),
	@('a goal of the planned grade', 'AiEconomy', 'goal += r.goal() >= grade ? 1 : 0;', 'goal += r.goal() > 0 ? 1 : 0;'),
	@('the next grade only', 'AiEconomy', '(g.grade() == next)', '(g.grade() <= next)'),
	@('jewels are no pieces ahead', 'AiEconomy', ' && !AiBrain.isJewel(g.slot())', ''),
	@('a piece of the class only', 'AiEconomy', ' && (AiBrain.score(g, s.profile(), 99) > 0))', ')'),
	@('the set by the slots of the table (ADR-0084)', 'AiCraftGrade', 'wornGrade(s, setSlots(s, g)) < g', 'wornGrade(s, ARMOR) < g'),
	@('the line every 10 minutes (the text)', 'AiLife', '(_tickNo % AiEconomy.EVERY_TICKS) == 0', '(_tickNo % PERF_EVERY) == 0'),
	@('the craft is counted (the text)', 'AiTrip', 'AiEconomy.made(AiEconomy.Way.CRAFT, r.product(), 1, _bot.getName()); // ADR-0085: the ECONOMY line.', ''),
	@('the Luxury Shop is counted (the text)', 'AiTripGear', 'AiEconomy.made(AiEconomy.Way.LUXURY, itemId, 1, _bot.getName()); // ADR-0085: the ECONOMY line.', ''),
	@('the Market deal of the clan is counted (the text)', 'AiBazaarBot', 'AiEconomy.made(AiEconomy.Way.MARKET, it.getId(), 1, best.getName()); // ADR-0085: the ECONOMY line.', ''),
	@('no planner snapshot for every bot (the text)', 'AiEconomy', 'final AiBrain.Profile profile = AiSocial.profile(player);', 'final AiBrain.Profile profile = AiSocial.snapshot(player, 0, java.util.Set.of()).profile();')
)
if ($badCount -gt 0) { Write-Output ('ECONOMY TEST FAILED ' + $badCount + ' (the sources as they are; the spoiled copies were not run)'); exit 1 }
Write-Output 'Spoiled copies: each must fail'
$spoilNo = 0
$running = @()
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
	& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d (Join-Path $spoilDir 'classes') -cp "$classDir;$libs" $spoilFile
	if ($LASTEXITCODE -ne 0) { Write-Output ('  FAIL spoil "' + $spoil[0] + '": does not compile'); $badCount++; continue }
	# Up to 6 copies at a time (each is its own JVM; the work folder is only read).
	while (@($running | Where-Object { -not $_.Proc.HasExited }).Count -ge 6) { Start-Sleep -Milliseconds 200 }
	$outFile = Join-Path $spoilDir 'out.txt'
	$spoilPath = (Join-Path $spoilDir 'classes') + ";$classDir;$libs"
	$spoilArgs = "-Xmx1g -Dstdout.encoding=UTF-8 -cp `"$spoilPath`" org.l2jmobius.gameserver.aibots.EconomyTest `"$srcDir`" `"$spoilDir`""
	$proc = Start-Process -FilePath $javaExe -ArgumentList $spoilArgs -WorkingDirectory $workDir -PassThru -WindowStyle Hidden -RedirectStandardOutput $outFile -RedirectStandardError (Join-Path $spoilDir 'err.txt')
	$null = $proc.Handle # Keeps the exit code readable.
	$running += @{ Name = $spoil[0]; Proc = $proc; Out = $outFile }
}
foreach ($item in $running) {
	$item.Proc.WaitForExit()
	$caught = @(Get-Content $item.Out -Encoding UTF8 | Where-Object { ($_ -like '  FAIL *') -and ($_ -notlike '  FAIL exception*') })
	if (($item.Proc.ExitCode -eq 1) -and ($caught.Count -gt 0)) {
		Write-Output ('  ok   spoil "' + $item.Name + '" is caught by ' + $caught.Count + ' check(s):' + $caught[0].Substring(6))
		$okCount++
	}
	else { Write-Output ('  FAIL spoil "' + $item.Name + '" is not caught (code ' + $item.Proc.ExitCode + ')'); $badCount++ }
}

if (($badCount -eq 0) -and ($okCount -gt 0)) {
	Write-Output ('ECONOMY TEST ALL OK (' + $okCount + ')')
	exit 0
}
Write-Output ('ECONOMY TEST FAILED ' + $badCount + ' of ' + ($okCount + $badCount))
exit 1
