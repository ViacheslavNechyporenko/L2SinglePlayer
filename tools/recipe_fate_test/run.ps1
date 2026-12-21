# Recipe fate harness (ADR-0078, owner quiz 17.12: "the recipes nobody needs - to a merchant; the shots, C and above, top - as before; the
# warehouse too - on the way"). Checks without the game, on the real kb\*.json: the kinds of every recipe of trade.json with their numbers,
# "nobody needs it" (the own goal, a BUY lot, another bot's goal, a lab bot not counted, the cache and its minute), AiBrain.use / AiBag.unloadTo
# for every kind, a recipe of the bot's own live lot, the wiring by the text (the junk with the wish, the surplus, the warehouse of the trip
# only on its own visits, no new step); the shot recipes that stood a term on the Market (the records "stood" of market.json: which lots and
# lines, the cap, a repeat, forget, the file, the rule with the owner, the wiring of sweep / sortBag / recipesOut / surplusOf).
# Then spoiled copies of the sources (a rule taken out): the same checks must fail on each.
# Compiles the module (src\aibots) and RecipeFateTest.java into tools\recipe_fate_test\build\classes and runs it in
# tools\recipe_fate_test\build\work (copies of kb\*.json). Writes nothing outside tools\recipe_fate_test\build. Up to 6 java processes at a time.
# -DepsRoot: the folder with tools\jdk-27* and server\libs (a worktree has none) - the project by default.
# The last line: "RECIPE FATE TEST ALL OK (N)" or "RECIPE FATE TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$startedAt = Get-Date
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('RECIPE FATE TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('RECIPE FATE TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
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
$sources += (Join-Path $PSScriptRoot 'RecipeFateTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + RecipeFateTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'RECIPE FATE TEST FAILED: does not compile'; exit 1 }

# $SpoilDir: the text checks read the spoiled copy there instead of the source.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
function Invoke-Harness([string]$ClassPath, [string]$SpoilDir) {
	$extraArg = if ($SpoilDir) { '"' + $SpoilDir + '"' } else { '' }
	$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$ClassPath`" org.l2jmobius.gameserver.aibots.RecipeFateTest `"$srcDir`" $extraArg 2>&1")
	return @{ Code = $LASTEXITCODE; Lines = $lines }
}

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$result = Invoke-Harness "$classDir;$libs"
$result.Lines | ForEach-Object { Write-Output $_ }
$okCount = @($result.Lines | Where-Object { $_ -like '  ok   *' }).Count
$badCount = @($result.Lines | Where-Object { $_ -like '  FAIL *' }).Count
if (($result.Code -ne 0) -and ($badCount -eq 0)) { $badCount = 1 }

# The spoiled copies: one rule taken out of one file - the harness must fail. A fifth element 'text': only the text checks read it (the copy is not compiled -
# a new TripStep would not compile without its case in every switch; the text check must see it first).
$spoils = @(
	@('the compressed packages are no shots', 'AiMarket', 'if (AiBrain.isShot(product) || ((item != null) && shotName(item.name())))', 'if (AiBrain.isShot(product))'),
	@('the shots go to the merchant', 'AiMarket', 'return RecipeFate.SHOTS;', 'return RecipeFate.LOW;'),
	@('C goes to the merchant', 'AiMarket', 'if (grade >= RECIPE_KEPT_GRADE)', 'if (grade > RECIPE_KEPT_GRADE)'),
	@('the top goes to the merchant', 'AiMarket', 'return RecipeFate.TOP;', 'return RecipeFate.LOW;'),
	@('an unknown product is LOW', 'AiMarket', 'return RecipeFate.UNKNOWN;', 'return RecipeFate.LOW;'),
	@('the own wish is not asked', 'AiMarket', 'if (wish.contains(itemId))', 'if (false)'),
	@('the demand of the others is not asked', 'AiMarket', '((fate == RecipeFate.LOW) && !demand().contains(itemId))', '(fate == RecipeFate.LOW)'),
	@('No grade gear waits for the demand', 'AiMarket', 'return (fate == RecipeFate.NONE_GEAR) || ((fate == RecipeFate.LOW) && !demand().contains(itemId));', 'return ((fate == RecipeFate.NONE_GEAR) || (fate == RecipeFate.LOW)) && !demand().contains(itemId);'),
	@('the BUY lots are not asked', 'AiMarket', 'if ((l.kind == AiBazaar.Kind.BUY) && (l.expires >= now) && !lab.test(l.owner))', 'if (false)'),
	@('a BUY lot of a lab bot counts', 'AiMarket', '(l.expires >= now) && !lab.test(l.owner)', '(l.expires >= now)'),
	@('a dear recipe goes to the merchant', 'AiMarket', 'if (AiBag.expensive(itemId))', 'if (false)'),
	@('an expired BUY lot counts', 'AiMarket', '(l.kind == AiBazaar.Kind.BUY) && (l.expires >= now)', '(l.kind == AiBazaar.Kind.BUY)'),
	@('a lab bot counts', 'AiMarket', 'if (!lab.test(e.getKey()))', 'if (true)'),
	@('the live demand takes the lab bots', 'AiMarket', 'AiCraftLab::isLab, now);', 'name -> false, now);'),
	@('the stock of the next grade is no need', 'AiMarket', 'out.addAll(wish.stock().keySet());', ''),
	@('the plan of the other places is no need', 'AiMarket', 'out.addAll(wish.plan().keySet());', ''),
	@('no cache', 'AiMarket', 'if ((now - _demandAt) > SURPLUS_MS)', 'if ((now - _demandAt) >= 0)'),
	@('another owner''s lot holds the recipe', 'AiMarket', '(l.ownerId == ownerId) && ', ''),
	@('the surplus of the bag lists a recipe for the merchant', 'AiMarket', '&& !toMerchant(p.getObjectId(), it.getId(), keep)) // Core 05.12', ') // Core 05.12'),
	@('AiBrain.use without the rule', 'AiBrain', 'if (AiMarket.toMerchant(itemId, wish))', 'if (false)'),
	@('a shot recipe is cheap for a full warehouse', 'AiBrain', 'if ((fate == AiMarket.RecipeFate.SHOTS) || (fate == AiMarket.RecipeFate.UNKNOWN))', 'if (fate == AiMarket.RecipeFate.UNKNOWN)'),
	@('a recipe of an unknown fate is cheap for a full warehouse', 'AiBrain', 'if ((fate == AiMarket.RecipeFate.SHOTS) || (fate == AiMarket.RecipeFate.UNKNOWN))', 'if (fate == AiMarket.RecipeFate.SHOTS)'),
	@('the bag does not hold a recipe of its own lot', 'AiSocial', 'final boolean lotHeld = (use == AiBrain.Use.SELL) && AiMarket.inOwnLot(player.getObjectId(), item.getId());', 'final boolean lotHeld = false;'),
	@('a held recipe goes for a full warehouse', 'AiSocial', '!inLot && AiBag.npcWhenFull', 'AiBag.npcWhenFull'),
	@('a STORE recipe of an own lot goes for a full warehouse', 'AiSocial', 'final boolean inLot = lotHeld || ((AiMarket.recipeFate(item.getId()) != null) && AiMarket.inOwnLot(player.getObjectId(), item.getId()));', 'final boolean inLot = lotHeld;'),
	@('the junk of SHOP with an empty wish', 'AiTrip', 'AiSocial.junk(me, AiSocial.profile(me), _wish.items())) // ADR-0078', 'AiSocial.junk(me, AiSocial.profile(me), Set.of())) // ADR-0078'),
	@('a step of its own for the recipes', 'AiTrip', "`tWAREHOUSE_IN,", "`tRECIPES_OUT,`r`n`t`tWAREHOUSE_IN,", 'text'),
	@('the warehouse gives them as spent at once', 'AiTrip', 'AiSocial.withdraw(me, it.getId(), it.getCount(), keeper)', 'AiSocial.withdraw(me, it.getId(), it.getCount(), keeper, true)'),
	@('the recipes of the own lots come out too', 'AiTrip', ' && !AiMarket.inOwnLot(me.getObjectId(), it.getId())', ''),
	@('the recipes come out at WAREHOUSE_IN too (after SHOP)', 'AiTrip', 'saveAdena(me, keeper);', "saveAdena(me, keeper);`r`n`t`t`t`t`t`trecipesOut(me, keeper);"),
	@('the warehouse gives out a recipe of the bot''s plan', 'AiTrip', 'AiMarket.toMerchant(me.getObjectId(), it.getId(), needs)', 'AiMarket.toMerchant(me.getObjectId(), it.getId(), _wish.items())'),
	@('SHOP sells a recipe of the bot''s plan', 'AiTrip', 'if ((AiMarket.recipeFate(item.getId()) != null) && needs.contains(item.getId()))', 'if (false)'),
	@('a lot of a live player stands for the bot', 'AiBazaar', '(l.expires >= now) || !l.bot || ', '(l.expires >= now) || '),
	@('a private lot of 15 min stands a term', 'AiBazaar', ' || (l.reservedFor != null) || lab.test(l.owner)', ' || lab.test(l.owner)'),
	@('a lab bot''s lot stands a term (the sweep)', 'AiBazaar', 'stoodItems(l, now, AiCraftLab::labSide)', 'stoodItems(l, now, name -> false)'),
	@('a LOW recipe is recorded', 'AiBazaar', '(AiMarket.recipeFate(x.itemId) == AiMarket.RecipeFate.SHOTS)', '((AiMarket.recipeFate(x.itemId) == AiMarket.RecipeFate.SHOTS) || (AiMarket.recipeFate(x.itemId) == AiMarket.RecipeFate.LOW))'),
	@('a line sold out is recorded', 'AiBazaar', '(x.count > 0) && ', ''),
	@('no cap on the records', 'AiBazaar', 'while (map.size() > STOOD_MAX)', 'while (map.size() < 0)'),
	@('a repeat does not renew the time', 'AiBazaar', 'map.put(stoodKey(charId, itemId), time);', 'map.putIfAbsent(stoodKey(charId, itemId), time);'),
	@('the records are read under the lock', 'AiBazaar', 'return STOOD.containsKey(stoodKey(charId, itemId));', "synchronized (LOCK)`r`n`t`t{`r`n`t`t`treturn STOOD.containsKey(stoodKey(charId, itemId));`r`n`t`t}"),
	@('forget keeps the records', 'AiBazaar', 'forgetStood(STOOD, ids); // ADR-0078', '// ADR-0078'),
	@('the records are not saved', 'AiBazaar', 'root.put("stood", stoodJson(STOOD)); // ADR-0078', '// ADR-0078'),
	@('the record is not for the owner id given again', 'AiBazaar', '!stood.isEmpty() && !ownerChanged(l)', '!stood.isEmpty()'),
	@('a record without the recipe goes on', 'AiBazaar', '(p != null) && (countFree(p, key.intValue()) == 0)', '(p != null) && (countFree(p, key.intValue()) < 0)'),
	@('a stood shot recipe ignores the demand', 'AiMarket', '&& stood.test(ownerId, itemId) && !demand().contains(itemId);', '&& stood.test(ownerId, itemId);'),
	@('a stood shot recipe ignores the own wish', 'AiMarket', '&& !wish.contains(itemId) && stood.test(ownerId, itemId)', '&& stood.test(ownerId, itemId)'),
	@('a stood dear shot recipe goes', 'AiMarket', '(recipeFate(itemId) == RecipeFate.SHOTS) && !AiBag.expensive(itemId) && ', '(recipeFate(itemId) == RecipeFate.SHOTS) && '),
	@('a shot recipe goes with no record', 'AiMarket', '&& stood.test(ownerId, itemId) && !demand()', '&& !demand()'),
	@('the bag never turns a stood recipe to SELL', 'AiSocial', 'use = (use == AiBrain.Use.STORE) && AiMarket.toMerchant(player.getObjectId(), item.getId(), wish) ? AiBrain.Use.SELL : use;', ''),
	@('the warehouse keeps a stood recipe', 'AiTrip', 'AiMarket.toMerchant(me.getObjectId(), it.getId(), needs)', 'AiMarket.toMerchant(it.getId(), needs)'),
	@('the surplus posts a stood recipe again', 'AiMarket', 'if (tradable(it.getId()) && !keep.contains(it.getId()) && !AiBrain.isBagSupply(it.getId()) && !toMerchant(p.getObjectId(), it.getId(), keep))', 'if (tradable(it.getId()) && !keep.contains(it.getId()) && !AiBrain.isBagSupply(it.getId()) && !toMerchant(it.getId(), keep))')
)
if ($badCount -gt 0) { Write-Output ('RECIPE FATE TEST FAILED ' + $badCount + ' (the sources as they are; the spoiled copies were not run)'); exit 1 }
Write-Output 'Spoiled copies: each must fail'
$spoilNo = 0
$caughtNo = 0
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
	$copyDir = Join-Path $buildDir ('spoil' + $spoilNo)
	New-Item -ItemType Directory -Force (Join-Path $copyDir 'classes') | Out-Null
	$spoilFile = Join-Path $copyDir ($spoil[1] + '.java')
	[System.IO.File]::WriteAllText($spoilFile, $text.Replace($spoil[2], $spoil[3]))
	if ($spoil.Count -lt 5) { & $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d (Join-Path $copyDir 'classes') -cp "$classDir;$libs" $spoilFile }
	if (($spoil.Count -lt 5) -and ($LASTEXITCODE -ne 0)) { Write-Output ('  FAIL spoil "' + $spoil[0] + '": does not compile'); $badCount++; continue }
	# Up to 6 copies at a time (each is its own JVM; the work folder is only read).
	while (@($running | Where-Object { -not $_.Proc.HasExited }).Count -ge 6) { Start-Sleep -Milliseconds 200 }
	$outFile = Join-Path $copyDir 'out.txt'
	$spoilPath = (Join-Path $copyDir 'classes') + ";$classDir;$libs"
	$spoilArgs = "-Xmx1g -Dstdout.encoding=UTF-8 -cp `"$spoilPath`" org.l2jmobius.gameserver.aibots.RecipeFateTest `"$srcDir`" `"$copyDir`""
	$proc = Start-Process -FilePath $javaExe -ArgumentList $spoilArgs -WorkingDirectory $workDir -PassThru -WindowStyle Hidden -RedirectStandardOutput $outFile -RedirectStandardError (Join-Path $copyDir 'err.txt')
	$null = $proc.Handle # Keeps the exit code readable.
	$running += @{ Name = $spoil[0]; Proc = $proc; Out = $outFile }
}
foreach ($item in $running) {
	$item.Proc.WaitForExit()
	$caught = @(Get-Content $item.Out -Encoding UTF8 | Where-Object { ($_ -like '  FAIL *') -and ($_ -notlike '  FAIL exception*') })
	if (($item.Proc.ExitCode -eq 1) -and ($caught.Count -gt 0)) {
		Write-Output ('  ok   spoil "' + $item.Name + '" is caught by ' + $caught.Count + ' check(s):' + $caught[0].Substring(6))
		$okCount++
		$caughtNo++
	}
	else { Write-Output ('  FAIL spoil "' + $item.Name + '" is not caught (code ' + $item.Proc.ExitCode + ')'); $badCount++ }
}
Write-Output ('spoiled copies caught: ' + $caughtNo + ' of ' + $spoils.Count + '; time ' + [int]((Get-Date) - $startedAt).TotalSeconds + ' s')

if (($badCount -eq 0) -and ($okCount -gt 0)) {
	Write-Output ('RECIPE FATE TEST ALL OK (' + $okCount + ')')
	exit 0
}
Write-Output ('RECIPE FATE TEST FAILED ' + $badCount + ' of ' + ($okCount + $badCount))
exit 1
