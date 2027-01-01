# The bots ordered from the launcher (ADR-2015, owner quizzes 29.12): src\aibots\AiPopulation.java and AiDynamic.within. Checks without
# the game: every order in every state of the world, the bounds of the numbers, broken files, "only with a live player", no second plan
# after a break at any place, the stop, population.json letter by letter, the waves on all paces, the wiring by the text of the sources
# with spoiled copies. Then spoiled copies of AiPopulation.java are compiled and run: each must fail.
# Compiles the module (src\aibots) and PopulationTest.java into <build>\classes and runs it in <build>\work.
# -DepsRoot: the folder with tools\jdk-27* and server\libs (a worktree has none) - the project by default.
# -BuildDir: an absent or empty folder, or the one of an earlier run - tools\population_test\build by default.
# -Table: writes tools\population_test\waves_table.txt anew instead of the checks (a line: "<rest> <wave> <waves>"; the launcher checks its
#         own copy of the formula by the same file). A plain run compares the file with the module.
# -Threads: how many spoiled copies are compiled and run at once, each in a folder of its own.
# The last line: "POPULATION TEST ALL OK (N)" or "POPULATION TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '', [string]$BuildDir = '', [ValidateRange(1, 8)][int]$Threads = 3, [switch]$Table)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
if (-not $BuildDir) { $BuildDir = Join-Path $PSScriptRoot 'build' }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('POPULATION TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('POPULATION TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$classDir = Join-Path $BuildDir 'classes'
$workDir = Join-Path $BuildDir 'work'
$srcDir = Join-Path $BuildDir 'src' # A copy taken at the start: the sources may change during the run.
$tableFile = Join-Path $PSScriptRoot 'waves_table.txt'

foreach ($ownDir in $classDir, $workDir, $srcDir)
{
	if (Test-Path $ownDir) { Remove-Item -Recurse -Force $ownDir }
	New-Item -ItemType Directory -Force $ownDir | Out-Null
}
Copy-Item (Join-Path $projectDir 'src\aibots\*.java') $srcDir

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'PopulationTest.java')
$sourceList = Join-Path $BuildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + PopulationTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'POPULATION TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$classPath = "$classDir;$libs"
$tableWord = if ($Table) { 'table' } else { 'check' }
$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.PopulationTest `"$srcDir`" `"$tableFile`" $tableWord 2>&1")
$runCode = $LASTEXITCODE
if ($Table)
{
	$lines | ForEach-Object { Write-Output $_ }
	exit $runCode
}
$lines | Where-Object { ($_ -like '  ok   *') -or ($_ -like '  FAIL *') -or ($_ -like '--- *') -or ($_ -match 'Exception in|^\s+at .*PopulationTest') } | ForEach-Object { Write-Output $_ }

Write-Output '--- spoiled copies of AiPopulation.java'
$moduleText = [System.IO.File]::ReadAllText((Join-Path $srcDir 'AiPopulation.java')).Replace("`r`n", "`n")
$mutants = @(
	@('the same id is taken again', 'else if (!id.equals(_seen))', 'else'),
	@('a refused order is not seen', '_seen = id.isEmpty() ? _seen : id;', ''),
	@('begins without a live player', '((_bots == 0) && !arrived && (SOURCE.live() <= 0))', 'false'),
	@('waits for a live player over bots', '((_bots == 0) && !arrived', '(!arrived'),
	@('the login of a bot counts', 'if (!bot)', 'if (true)'),
	@('all the bots that came do not end the waiting', 'else if (_ready && (_bots >= _waiting.bots()))', 'else if (false)'),
	@('one bot that came ends the waiting', 'else if (_ready && (_bots >= _waiting.bots()))', 'else if (_ready && (_bots > 0))'),
	@('an order for no more than are there', 'else if (order.bots() <= _bots)', 'else if (false)'),
	@('an order for as many as are there', 'else if (order.bots() <= _bots)', 'else if (order.bots() < _bots)'),
	@('no order over bots', 'else if (order.bots() <= _bots)', 'else if (_bots > 0)'),
	@('an order for more takes the plan of a GM', 'else if ((plan != null) && !mine(plan))', 'else if (false)'),
	@('no order over a plan of its own', 'else if ((plan != null) && !mine(plan))', 'else if (plan != null)'),
	@('a plan that could not be stopped for an order is forgotten', 'if (!stopped(plan, id))', 'if (!stopped(plan, id) && false)'),
	@('the bots are not counted after the stop', '_bots = SOURCE.bots(); // The plan may', '// The plan may'),
	@('begins without a bot to bring', ' || (_bots >= _waiting.bots()) || ', ' || '),
	@('the bots that are there are not told', '!written, order.there());', '!written, 0);'),
	@('the bots that are there are forgotten by a restart', 'false), Math.max(0, AiData.getInt(ours, "there"))', 'false), 0'),
	@('a waiting order forgets the bots that are there', 'order.over(Math.max(0, AiData.getInt(waiting, "there")))', 'order'),
	@('bots that came while it waited are ordered again', 'final Order order = _waiting.over(_bots);', 'final Order order = _waiting;'),
	@('bots that came while it waited are not on the disk', 'if (!order.equals(_waiting))', 'if (false)'),
	@('told on after the stop for an order', "_ours = _ours.quiet();`n`t`t`t`t`t_bots", '_bots'),
	@('bots counted before ready()', "if (_ready)`n", "if (true)`n"),
	@('a plan of its own not known after a break', 'if (_waiting.madeOf(plan))', 'if (false)'),
	@('waiting outlives the plan', "WHY_GM);`n`t`t`t}`n`t`t`t_waiting = null;", "WHY_GM);`n`t`t`t}"),
	@('begins from a state that is not on the disk', ' || !write())', ')'),
	@('a cancel stops the plan of a GM', 'if (ours && !stopped(there, id))', 'if ((there != null) && !stopped(there, id))'),
	@('written on every tick', 'if (there && text.equals(_written))', 'if (false)'),
	@('a broken state takes the order again', '? null : AiData.getString(order, "id", null);', '? null : null;'),
	@('a busy state is taken for none', 'if (!_recalled)', 'if (!_recalled && (_recalled = true))'),
	@('a stop beside a broken state is seen', 'whole(order, "bots", 0, 0) == 0 ? null : ', ''),
	@('the order beside a broken state is not waited for', 'json(text(ORDER))', 'json(orderText())'),
	@('a stop that failed is taken', 'if (!cancel(id, plan))', 'if (!cancel(id, plan) && false)'),
	@('a plan that is not on the disk is not told', 'begun.startMs(), begun.written()', 'begun.startMs(), true'),
	@('told for ever', '|| planWritten(_ours.startMs())', '|| false'),
	@('any dynamic.json is the plan', '"startMs") == startMs;', '"startMs") > 0;'),
	@('501 bots', 'MAX_BOTS = 500;', 'MAX_BOTS = 501;'),
	@('a wave of 0', '"wave", 1, MAX_WAVE', '"wave", 0, MAX_WAVE'),
	@('all bots at once', 'Math.min(first, bots - there - 1)', 'Math.min(first, bots - there)'),
	@('a file that lies there is not looked at', '? null : Plan.of(AiDynamic', '? null : true ? null : Plan.of(AiDynamic'),
	@('a lying plan of its own stays', 'return AiDynamic.remove(AiDynamic.FILE) ?', 'return true ?'),
	@('a lying plan is of the waiting order whatever it is', '_waiting.madeOf(plan));', 'true);'),
	@('a lying plan of the waiting order is not known', ' || ((_waiting != null) && _waiting.madeOf(plan))', ''),
	@('a busy plan file is taken for none', "waits`", e);`n`t`t`treturn false;", "waits`", e);`n`t`t`taccept(id, `"`");`n`t`t`treturn true;"),
	@('a stop that waits lets the plan begin', 'if (look(SOURCE.plan()))', 'if (look(SOURCE.plan()) || true)'),
	@('a failed stop is tried on every tick', '(_stopFailed != null) && (', 'false && ('),
	@('a failed stop is never tried again', '- _stopFailed) < STOP_AGAIN_MS', '- _stopFailed) < Long.MAX_VALUE'),
	@('the start in a broken state is not looked at', 'if (start.find())', 'if (false)'),
	@('a cut start in a broken state is taken', '(\\d{1,15})[,}]', '(\\d{1,15})'),
	@('the order beside a broken state is not looked at', ' && order.madeOf(plan) ? new Ours', ' && false ? new Ours'),
	@('any plan beside a broken state is its own', ' && order.madeOf(plan) ? new Ours', ' ? new Ours'),
	@('told after a stop', '_ours = _ours == null ? null : _ours.quiet();', ''),
	@('told after its end', '(!runs && (_runs || (plan != null))) || ', ''),
	@('told no more after a restart that lost it', '(!runs && (_runs || (plan != null)))', '!runs'),
	@('told beside a plan of a GM', '(_runs || (plan != null))', '_runs'),
	@('a stop takes whatever plan is there', "lies.startMs() : -1) != startMs)", "lies.startMs() : -1) == 0)"),
	@('a stop of another plan is taken', 'return stop == Stop.DONE;', 'return stop != Stop.KEPT;'),
	@('a stop removes the older plan of a GM', 'if ((lies != null) && (lies.startMs() != startMs))', 'if (false)'),
	@('an order begins over a lying plan of a GM', 'if ((lies != null) && !ours(lies))', 'if (false)'),
	@('an order is refused for its own lying plan', 'if ((lies != null) && !ours(lies))', 'if (lies != null)'),
	@('an order begins over a file that cannot be read', "final Plan lies = lying(); // Cannot", "Plan lies = null; try { lies = lying(); } catch (IOException e) { } // Cannot"),
	@('a refusal outlives the next order', "_seen = id;`n`t`t_refused = null;", "_seen = id;")
)
$mutantRoot = Join-Path $BuildDir 'mutants'
if (Test-Path $mutantRoot) { Remove-Item -Recurse -Force $mutantRoot }
$runs = @()
foreach ($mutant in $mutants)
{
	$mutantDir = Join-Path $mutantRoot ([string]$runs.Count)
	$mutantWork = Join-Path $mutantDir 'work'
	New-Item -ItemType Directory -Force $mutantWork | Out-Null
	$run = @{ Name = $mutant[0]; Found = $moduleText.Split([string[]]@($mutant[1]), 'None').Count - 1; Out = (Join-Path $mutantDir 'out.txt'); Process = $null }
	if ($run.Found -eq 1)
	{
		$mutantFile = Join-Path $mutantDir 'AiPopulation.java'
		[System.IO.File]::WriteAllText($mutantFile, $moduleText.Replace($mutant[1], $mutant[2]))
		$command = "@cd /d `"$mutantWork`" && `"$javacExe`" -proc:none -nowarn -encoding UTF-8 -d `"$mutantDir`" -cp `"$classPath`" `"$mutantFile`" && `"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$mutantDir;$classPath`" org.l2jmobius.gameserver.aibots.PopulationTest `"$srcDir`" `"$tableFile`" states"
		$commandFile = Join-Path $mutantDir 'run.cmd'
		[System.IO.File]::WriteAllText($commandFile, $command, [System.Text.Encoding]::Default)
		while (@($runs | Where-Object { $_.Process -and -not $_.Process.HasExited }).Count -ge $Threads) { Start-Sleep -Milliseconds 50 }
		$start = New-Object System.Diagnostics.ProcessStartInfo 'cmd.exe', "/c `"`"$commandFile`" > `"$($run.Out)`" 2>&1`"" # Start-Process adds seconds to each.
		$start.UseShellExecute = $false
		$start.CreateNoWindow = $true
		$run.Process = [System.Diagnostics.Process]::Start($start)
	}
	$runs += $run
}
foreach ($run in $runs)
{
	$mutantBad = 0
	if ($run.Process)
	{
		$run.Process.WaitForExit()
		$mutantBad = @([System.IO.File]::ReadAllLines($run.Out) | Where-Object { $_ -like '  FAIL *' }).Count # Nothing there: it did not compile.
	}
	$word = if ($mutantBad -gt 0) { '  ok  ' } else { '  FAIL' }
	$verdictLine = "$word spoiled ($($run.Name)): its place found $($run.Found) time(s), $mutantBad checks fail"
	Write-Output $verdictLine
	$lines += $verdictLine
}
$okCount = @($lines | Where-Object { $_ -like '  ok   *' }).Count
$badCount = @($lines | Where-Object { $_ -like '  FAIL *' }).Count
if (($runCode -eq 0) -and ($badCount -eq 0) -and ($okCount -gt 0)) { Write-Output ('POPULATION TEST ALL OK (' + $okCount + ')'); exit 0 }
Write-Output ('POPULATION TEST FAILED (code ' + $runCode + ', ' + $badCount + ' failed, ' + $okCount + ' ok)')
exit 1
