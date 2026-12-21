# Luxury Shop harness (ADR-0076, owner quiz 16.12: "the Luxury Shop - yes, and buy the missing crystals"; the craft as it was). Checks without the
# game, on the real kb\*.json: the catalogue of the exchanges (NPCs 30097 / 30098), the price for a bot by the crystals it holds, the rule of the
# ways, the trips of a fighter of 45, one piece a trip, the GM shop closed, a bot the shop failed, the crystals kept from the Market, the wiring
# by the text. Then spoiled copies of the sources (a rule taken out): the same checks must fail on each.
# Compiles the module (src\aibots) and LuxuryTest.java into tools\luxury_test\build\classes and runs it in tools\luxury_test\build\work (copies
# of kb\*.json). Writes nothing outside tools\luxury_test\build. One java process at a time, below the normal priority.
# -DepsRoot: the folder with tools\jdk-27* and server\libs (a worktree has none) - the project by default.
# The last line: "LUXURY TEST ALL OK (N)" or "LUXURY TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('LUXURY TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('LUXURY TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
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
# The Mammon / priest multisells (the A / S goals of AiCraft) - read from the server, copied into the run folder.
$multiCopy = Join-Path $workDir 'data\multisell'
New-Item -ItemType Directory -Force $multiCopy | Out-Null
foreach ($multiId in @('311262504', '311262505', '311262506', '311262507', '311262510', '311262511', '311132501', '500')) {
	$multiFile = Join-Path $DepsRoot ('server\game\data\multisell\' + $multiId + '.xml')
	if (Test-Path $multiFile) { Copy-Item $multiFile $multiCopy }
	else { Write-Output ('note: no ' + $multiFile + ' (the A / S goals need it)') }
}

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'LuxuryTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + LuxuryTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'LUXURY TEST FAILED: does not compile'; exit 1 }

# $SpoilDir: the text checks read the spoiled copy there instead of the source.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
function Invoke-Harness([string]$ClassPath, [string]$SpoilDir) {
	$extraArg = if ($SpoilDir) { '"' + $SpoilDir + '"' } else { '' }
	$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$ClassPath`" org.l2jmobius.gameserver.aibots.LuxuryTest `"$srcDir`" $extraArg 2>&1")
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
	@('the crystals of the pet stay', 'AiMultisell', 'held.applyAsInt(id) - kept.getOrDefault(id, 0)', 'held.applyAsInt(id)'),
	@('a failed shop has no price', 'AiMultisell', 's.luxuryOff() ? null : AiKb.luxury(itemId)', 'AiKb.luxury(itemId)'),
	@('only gear in the catalogue', 'AiKb', 'if (AiData.getGear(g.itemId()) != null)', 'if (g != null)'),
	@('one piece a trip, the crystals pay once', 'AiGearDeal', 'pieces.removeIf(g -> ', 'pieces.removeIf(g -> (g.id() < 0) && '),
	@('a tie: the shops before the Luxury Shop', 'AiGearDeal', '(p.luxury() < best)', '(p.luxury() <= best)'),
	@('nobody saves for the Luxury Shop alone', 'AiGearDeal', '(best < 0) ? (p.luxury() <= money)', '(best < 0) ? (p.luxury() >= 0)'),
	@('the weapon first by the price of the Luxury Shop', 'AiGearDeal', '(weaponPrice(s, townWeaponGrade(s)) <= weaponMoney(s))', '(townWeaponPrice(s.profile(), townWeaponGrade(s)) <= weaponMoney(s))'),
	@('a grade out of the money is not sold in a town', 'AiGearDeal', '(luxury >= 0) && (luxury <= weaponMoney(s))', 'luxury >= 0'),
	@('the crystals are kept up to the C levels', 'AiGearDeal', '(levelGrade < AiCraft.GRADE_B); i++)', '(levelGrade < 9); i++)'),
	@('the trip goes to Giran for the piece', 'AiBrain', 'return giran || (luxury != 0);', 'return giran;'),
	@('the craft plan keeps its crystals', 'AiMultisell', '(weapon ? 0 : craft.getOrDefault(id, 0))', '0'),
	@('not from the weapon', 'AiMultisell', '(weapon ? 0 : craft.getOrDefault(id, 0))', 'craft.getOrDefault(id, 0)'),
	@('the shot kit keeps its crystals', 'AiMultisell', ' + kit.getOrDefault(id, 0)', ''),
	@('the warehouse gives the pet and the kit their part too', 'AiMultisell', '(count + bagKept.getOrDefault(id, 0))', 'count'),
	@('the junk gives a part of the kit', 'AiShotKit', '((long) crafts * ing[1]) - fromJunk', '(long) crafts * ing[1]'),
	@('a trip with a craft takes no piece', 'AiBrain', 'gearOf = crafts.isEmpty() && (', 'gearOf = ('),
	@('the kit of the planned shots does not pay for the piece', 'AiBrain', 's.without(AiShotKit.bagCrystals(s, rates, buy))', 's'),
	@('the rest of the crystals waits for the weapon', 'AiBrain', '(AiGearDeal.weaponToBuy(afterKit) || !AiGearDeal.weaponToBuy(s))', 'true'),
	@('no weapon above the money left', 'AiGearDeal', 'Math.min(weaponHold(s), Math.max(0L, cash))', 'weaponHold(s)'),
	@('while it saves for the weapon - 1/20 of its price', 'AiGearDeal', 'return beside && !weaponNow(s) ? Math.min(money, weaponPrice(s, townWeaponGrade(s)) / 20) : money;', 'return money;'),
	@('the weapon of the next trip keeps its money', 'AiBrain', '- s.professionFund() - waits)', '- s.professionFund())'),
	@('a slot leaves the craft only within its share', 'AiGearDeal', 'if (p.luxury() > slotMoney(g, s))', 'if ((p.luxury() > slotMoney(g, s)) && (g.id() < 0))'),
	@('the crystals of the weapon go into no armor', 'AiGearDeal', '!weaponToBuy(s) || (weaponPrice', '!weaponToBuy(s) || (g.id() > 0) || (weaponPrice'),
	@('the fee of the kit (the text)', 'AiTripGear', '(cost + kitFee) > AiTrip.spendable(me)', 'cost > AiTrip.spendable(me)'),
	@('the Market does not get the crystals (the text)', 'AiMarket', 'luxuryKept(p).forEach((id, n) -> out.computeIfPresent(id, (k, v) -> v > n ? v - n : null));', 'luxuryKept(p);')
)
if ($badCount -gt 0) { Write-Output ('LUXURY TEST FAILED ' + $badCount + ' (the sources as they are; the spoiled copies were not run)'); exit 1 }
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
	$spoilArgs = "-Xmx1g -Dstdout.encoding=UTF-8 -cp `"$spoilPath`" org.l2jmobius.gameserver.aibots.LuxuryTest `"$srcDir`" `"$spoilDir`""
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
	Write-Output ('LUXURY TEST ALL OK (' + $okCount + ')')
	exit 0
}
Write-Output ('LUXURY TEST FAILED ' + $badCount + ' of ' + ($okCount + $badCount))
exit 1
