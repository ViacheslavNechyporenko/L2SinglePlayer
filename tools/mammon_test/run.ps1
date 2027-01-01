# Mammon / Luxury harness (ADR-0101, owner quiz 23.12: the gemstones D - S in the Luxury Shop, "no source" of the crystals C, the whole range of
# the Merchant of Mammon, the Black Marketeer when it pays). Checks without the game, on the real kb\*.json and the datapack multisells:
# AiCraftChain.source sees the Luxury Shop and the Mineral Trader, the defaults of traders.json filled once (format 1), the Merchant of Mammon
# on snapshots, the Black Marketeer, the wiring by the text. Then spoiled copies of the sources (a rule taken out): the checks must fail on each.
# Compiles the module (src\aibots) and MammonTest.java into tools\mammon_test\build\classes and runs it in tools\mammon_test\build\work
# (copies of kb\*.json and of the multisells). Writes nothing outside tools\mammon_test\build. One java process at a time per copy.
# -DepsRoot: the folder with tools\jdk-27* and server\libs, server\game\data\multisell (a worktree has none) - the project by default.
# The last line: "MAMMON TEST ALL OK (N)" or "MAMMON TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('MAMMON TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('MAMMON TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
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
# The Mammon / priest multisells (AiSignsTrade.load) and the Black Marketeer's lists - read from the server, copied into the run folder.
$multiCopy = Join-Path $workDir 'data\multisell'
New-Item -ItemType Directory -Force $multiCopy | Out-Null
foreach ($multiId in @('311262504', '311262505', '311262506', '311262507', '311262510', '311262511', '311132501', '500', '310922001', '310922002')) {
	$multiFile = Join-Path $DepsRoot ('server\game\data\multisell\' + $multiId + '.xml')
	if (Test-Path $multiFile) { Copy-Item $multiFile $multiCopy }
	else { Write-Output ('MAMMON TEST FAILED: no ' + $multiFile); exit 1 }
}

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'MammonTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + MammonTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'MAMMON TEST FAILED: does not compile'; exit 1 }

# One run in its own copy of the work folder (traders.json is written there); stderr of java is merged into stdout inside cmd.
function Invoke-Harness([string]$ClassPath, [string]$SpoilDir, [string]$RunDir) {
	$extraArg = if ($SpoilDir) { '"' + $SpoilDir + '"' } else { '' }
	$lines = @(cmd /c "cd /d `"$RunDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$ClassPath`" org.l2jmobius.gameserver.aibots.MammonTest `"$srcDir`" $extraArg 2>&1")
	return @{ Code = $LASTEXITCODE; Lines = $lines }
}

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$result = Invoke-Harness "$classDir;$libs" '' $workDir
$result.Lines | ForEach-Object { Write-Output $_ }
$okCount = @($result.Lines | Where-Object { $_ -like '  ok   *' }).Count
$badCount = @($result.Lines | Where-Object { $_ -like '  FAIL *' }).Count
if (($result.Code -ne 0) -and ($badCount -eq 0)) { $badCount = 1 }

# The spoiled copies: one rule taken out of one file - the harness must fail.
$spoils = @(
	@('source sees the Luxury Shop', 'AiCraftChain', 'return "luxury";', 'return null;'),
	@('a default once offered is not added again', 'AiTraders', 'if (offered.contains(DEFAULT_IDS[i]))', 'if (false)'),
	@('an old file has been offered the first seven', 'AiTraders', 'for (int i = 0; i < LEGACY_DEFAULTS; i++)', 'for (int i = 0; i < 0; i++)'),
	@('the unknown keys of the file are kept', 'AiTraders', 'extra.put(String.valueOf(e.getKey()), e.getValue());', 'extra.size();'),
	@('the adena way cheaper - no AA', 'AiSignsMammon', 'if (!gem && (adena >= 0) && (aaEach > adena))', 'if (false)'),
	@('the scrolls of the worn grade only', 'AiSignsMammon', '(grade != (weapon ? b.weaponGrade() : b.armorGrade()))', 'false'),
	@('the Blank Scrolls are shared', 'AiSignsMammon', 'left.merge(ing.getKey(), -(times * ing.getValue()), Integer::sum);', 'left.size();'),
	@('no resurrection scroll while it carries one', 'AiSignsMammon', '(b.resScrolls() <= 0)', 'true'),
	@('the idle AA only when the Market does not take it', 'AiSignsMammon', '(oldestLotMs >= STALE_LOT_MS) && ', ''),
	@('an ability unknown to both kinds stays (ADR-0101, lead)', 'AiSignsMammon', ' || !otherKind)', ')'),
	@('the Black Marketeer in the job (the text)', 'AiSignsTrade', 'if (sellAa > 0)', 'if (false)'),
	@('the idle clock goes on over the lots (review 23.12)', 'AiSignsTrade', 'final Long since = lotUp ? AA_IDLE_SINCE.computeIfAbsent(k, x -> now) : AA_IDLE_SINCE.get(k);', 'final Long since = lotUp ? Long.valueOf(now) : null;')
)
if ($badCount -gt 0) { Write-Output ('MAMMON TEST FAILED ' + $badCount + ' (the sources as they are; the spoiled copies were not run)'); exit 1 }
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
	# Each copy runs in its own work folder (it writes traders.json); up to 4 at a time.
	$runDir = Join-Path $spoilDir 'work'
	Copy-Item -Recurse $workDir $runDir
	Remove-Item -Force -ErrorAction SilentlyContinue (Join-Path $runDir 'data\aibots\traders.json')
	while (@($running | Where-Object { -not $_.Proc.HasExited }).Count -ge 4) { Start-Sleep -Milliseconds 200 }
	$outFile = Join-Path $spoilDir 'out.txt'
	$spoilPath = (Join-Path $spoilDir 'classes') + ";$classDir;$libs"
	$spoilArgs = "-Xmx1g -Dstdout.encoding=UTF-8 -cp `"$spoilPath`" org.l2jmobius.gameserver.aibots.MammonTest `"$srcDir`" `"$spoilDir`""
	$proc = Start-Process -FilePath $javaExe -ArgumentList $spoilArgs -WorkingDirectory $runDir -PassThru -WindowStyle Hidden -RedirectStandardOutput $outFile -RedirectStandardError (Join-Path $spoilDir 'err.txt')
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
	Write-Output ('MAMMON TEST ALL OK (' + $okCount + ')')
	exit 0
}
Write-Output ('MAMMON TEST FAILED ' + $badCount + ' of ' + ($okCount + $badCount))
exit 1
