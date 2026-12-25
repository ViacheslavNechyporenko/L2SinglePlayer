# Core 08.12: harness of AiOutfitFit / AiOutfit (whole sets, no armor type soup, the bot's own variant, the model's answer) and of the
# wiring of wave 2 (the bot's choice in its profile, the scores, the plans of the consumers, the locks of the worn set).
# Compiles the module (src\aibots) with JDK 27 against server\libs into a temp folder, then the tests, and runs them:
#   OutfitFitTest  - pure functions on the fixture;
#   OutfitPickTest - from server\game (reads data\aibots\kb for the role plans), plus a smoke run on kb\class_gear.json
#                    when it already has "class_plan";
#   OutfitWireTest - from a temp run folder whose data\aibots\kb is a copy of kb\ (the class table lives in kb\class_gear.json;
#                    server\game keeps an older copy until the next build);
#   OutfitAskTest  - the model's question about a kit on the real path, against tools\llm_lane_test\fake_llm.py started here on two
#                    free ports (never 8080 / 8081) and stopped by its PID; no python / no free port - NOT EVALUATED, exit code 1;
#   ScoreDump      - the scores of profiles without a choice, by the module of HEAD (git archive, read only) and by the working
#                    tree, on the same KB: the two dumps must be equal (the regression "the same numbers as before").
#   DevotionTest   - ADR-0077: the No grade set the D row of the mages names, from the same temp run folder (the class_gear.json of HEAD
#                    beside it), then four spoiled copies of the sources - each must fail there.
# -DepsRoot <folder>: where tools\jdk-27* and server\ are (a git worktree has none); without it - this project.
# Writes nothing into the project: everything goes to %TEMP%\l2bot_outfit_test. Exit code 0 = all ALL OK.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$jdkDir = Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('OUTFIT TEST: NOT EVALUATED - no tools\jdk-27* in ' + $DepsRoot); exit 1 }
$jdkBin = Join-Path $jdkDir.FullName 'bin'
$tempDir = Join-Path $env:TEMP 'l2bot_outfit_test'
$modDir = Join-Path $tempDir 'mod'
$testDir = Join-Path $tempDir 'test'
$runDir = Join-Path $tempDir 'run'
$kbCopy = Join-Path $runDir 'data\aibots\kb'
$headSrc = Join-Path $tempDir 'head_src'
$headMod = Join-Path $tempDir 'head_mod'
$dumpSrc = Join-Path $tempDir 'dump_src'
$dumpNew = Join-Path $tempDir 'dump_new'
$dumpOld = Join-Path $tempDir 'dump_old'
foreach ($dir in @($modDir, $testDir, $kbCopy, $headMod, $dumpSrc, $dumpNew, $dumpOld))
{
	New-Item -ItemType Directory -Force $dir | Out-Null
}
$libs = Join-Path $DepsRoot 'server\libs\*'
$sources = Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName }
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'

Write-Output 'compile: module'
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'OUTFIT TEST FAILED: module does not compile'; exit 1 }
Write-Output 'compile: tests'
$testSources = Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName }
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" $testSources
if ($LASTEXITCODE -ne 0) { Write-Output 'OUTFIT TEST FAILED: tests do not compile'; exit 1 }

$classPath = "$testDir;$modDir;$libs"
$fixture = Join-Path $PSScriptRoot 'fixture_class_gear.json'
$realKb = Join-Path $projectDir 'kb\class_gear.json'

Write-Output '--- OutfitFitTest'
cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.OutfitFitTest `"$fixture`""
$fitCode = $LASTEXITCODE

Write-Output '--- OutfitPickTest'
Push-Location (Join-Path $DepsRoot 'server\game')
try
{
	# The KB loader logs to stderr - kept in a file, shown only on a failure.
	$errLog = Join-Path $tempDir 'pick_stderr.log'
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.OutfitPickTest `"$fixture`" `"$realKb`" 2>`"$errLog`""
	$pickCode = $LASTEXITCODE
	if ($pickCode -ne 0) { Write-Output ('stderr of OutfitPickTest: ' + $errLog) }
}
finally
{
	Pop-Location
}

Write-Output '--- OutfitWireTest'
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy -Force
Push-Location $runDir
try
{
	$wireLog = Join-Path $tempDir 'wire_stderr.log'
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.OutfitWireTest 2>`"$wireLog`""
	$wireCode = $LASTEXITCODE
	if ($wireCode -ne 0) { Write-Output ('stderr of OutfitWireTest: ' + $wireLog) }
}
finally
{
	Pop-Location
}

Write-Output '--- DevotionTest (ADR-0077)'
# The Mammon multisells (the A / S pieces of AiCraft) - read from the server.
$multiCopy = Join-Path $runDir 'data\multisell'
New-Item -ItemType Directory -Force $multiCopy | Out-Null
foreach ($multiId in @('311262504', '311262505', '311262506', '311262507'))
{
	$multiFile = Join-Path $DepsRoot ('server\game\data\multisell\' + $multiId + '.xml')
	if (Test-Path $multiFile) { Copy-Item $multiFile $multiCopy -Force }
}
$headGear = Join-Path $kbCopy 'head_class_gear.json'
if (Test-Path $headGear) { Remove-Item -Force $headGear }
cmd /c "git -C `"$projectDir`" show HEAD:kb/class_gear.json > `"$headGear`" 2>nul"
if ($LASTEXITCODE -ne 0) { Remove-Item -Force $headGear -ErrorAction SilentlyContinue }
$srcCopy = Join-Path $tempDir 'src'
if (Test-Path $srcCopy) { Remove-Item -Recurse -Force $srcCopy }
New-Item -ItemType Directory -Force $srcCopy | Out-Null
Copy-Item $sources $srcCopy
function Invoke-Devotion([string]$JavaPath, [string]$TextDir)
{
	$devoLog = Join-Path $tempDir 'devotion_stderr.log'
	$lines = @(cmd /c "cd /d `"$runDir`" && `"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$JavaPath`" org.l2jmobius.gameserver.aibots.DevotionTest `"$TextDir`" `"$headGear`" 2>`"$devoLog`"")
	return @{ Code = $LASTEXITCODE; Lines = $lines }
}
$devo = Invoke-Devotion $classPath $srcCopy
$devo.Lines | ForEach-Object { Write-Output $_ }
$devoCode = $devo.Code
# One rule taken out of one file each: the test must fail by a check, not by an exception.
$spoils = @(
	@('a No grade piece of the D row counts as D', 'AiBrain', '(d.set1().contains(g.id()) || d.set2().contains(g.id())) ? 1 : 0', '(d.set1().contains(g.id()) || d.set2().contains(g.id())) ? 0 : 0'),
	@('the armor type of the grade it counts as', 'AiBrain', 'if ((!g.atype().isEmpty() && !g.atype().equals(type))', 'if ((!g.atype().isEmpty() && !g.atype().equals(p.armorFor(g.grade())))'),
	# ADR-0112: the spoil 'the set of the plan by the level' is gone - Devotion is set 1 of both rows of a battle mage now, nothing differs.
	@('the whole set stands among the D sets', 'AiOutfitFit', 'planD.containsAll(s.parts().values()) ? 1', 'planD.containsAll(s.parts().values()) ? 0'),
	@('the gear lag of the hunt (the text)', 'AiHunt', 'AiBrain.planGrade(AiSocial.profile(player), cg, player.getLevel())', '0')
)
$spoilNo = 0
foreach ($spoil in $spoils)
{
	if ($devoCode -ne 0) { break }
	$spoilNo++
	$text = [System.IO.File]::ReadAllText((Join-Path $srcCopy ($spoil[1] + '.java')))
	$at = $text.IndexOf($spoil[2])
	if (($at -lt 0) -or ($text.IndexOf($spoil[2], $at + 1) -ge 0))
	{
		Write-Output ('FAIL spoil "' + $spoil[0] + '": the text to spoil is not once in ' + $spoil[1] + '.java')
		$devoCode = 1
		break
	}
	$spoilDir = Join-Path $tempDir ('spoil' + $spoilNo)
	if (Test-Path $spoilDir) { Remove-Item -Recurse -Force $spoilDir }
	New-Item -ItemType Directory -Force (Join-Path $spoilDir 'classes') | Out-Null
	Copy-Item (Join-Path $srcCopy 'AiHunt.java') $spoilDir
	$spoilFile = Join-Path $spoilDir ($spoil[1] + '.java')
	[System.IO.File]::WriteAllText($spoilFile, $text.Replace($spoil[2], $spoil[3]))
	& $javacExe -proc:none -nowarn -encoding UTF-8 -d (Join-Path $spoilDir 'classes') -cp "$modDir;$libs" $spoilFile
	if ($LASTEXITCODE -ne 0) { Write-Output ('FAIL spoil "' + $spoil[0] + '": does not compile'); $devoCode = 1; break }
	$spoiled = Invoke-Devotion ((Join-Path $spoilDir 'classes') + ';' + $classPath) $spoilDir
	$caught = @($spoiled.Lines | Where-Object { $_ -match '^FAIL \d+: ' })
	if (($spoiled.Code -eq 1) -and ($caught.Count -gt 0)) { Write-Output ('ok   spoil "' + $spoil[0] + '" is caught by ' + $caught.Count + ': ' + $caught[0].Substring(5)) }
	else { Write-Output ('FAIL spoil "' + $spoil[0] + '" is not caught (code ' + $spoiled.Code + ')'); $devoCode = 1 }
}
if ($devoCode -eq 0) { Write-Output ('DevotionTest: ALL OK with ' + $spoilNo + ' spoils') }

Write-Output '--- OutfitAskTest (fake llama-server on free ports)'
# The model's question on the real path (AiOutfitAsk -> AiLlm -> tools\llm_lane_test\fake_llm.py). Two free ports of our own (never
# 8080 / 8081 - the owner's models); the fake is stopped by its own PID. No python or no free port - NOT EVALUATED (exit code 2).
$askCode = 2
$pyExe = $null
$pyCmd = Get-Command python -ErrorAction SilentlyContinue
if ($pyCmd)
{
	try
	{
		$pyOut = & $pyCmd.Source -c "print(1)"
		if (($LASTEXITCODE -eq 0) -and ("$pyOut".Trim() -eq '1')) { $pyExe = $pyCmd.Source }
	}
	catch
	{
		$pyExe = $null
	}
}
$portA = 0
$portB = 0
try
{
	$listenA = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback, 0)
	$listenB = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback, 0)
	$listenA.Start()
	$listenB.Start()
	$portA = $listenA.LocalEndpoint.Port
	$portB = $listenB.LocalEndpoint.Port
	$listenA.Stop()
	$listenB.Stop()
}
catch
{
	$portA = 0
}
if ($null -eq $pyExe)
{
	Write-Output 'OutfitAskTest: NOT EVALUATED - python not found'
}
elseif (($portA -le 0) -or ($portB -le 0) -or (@(8080, 8081) -contains $portA) -or (@(8080, 8081) -contains $portB))
{
	Write-Output ('OutfitAskTest: NOT EVALUATED - no free ports of our own (' + $portA + ', ' + $portB + ')')
}
else
{
	$fakeScript = Join-Path $projectDir 'tools\llm_lane_test\fake_llm.py'
	$fakeOut = Join-Path $tempDir 'fake_llm_out.log'
	$fakeErr = Join-Path $tempDir 'fake_llm_err.log'
	$fakeProc = $null
	try
	{
		$fakeProc = Start-Process -FilePath $pyExe -ArgumentList @("`"$fakeScript`"", $portA, $portB) -PassThru -NoNewWindow -RedirectStandardOutput $fakeOut -RedirectStandardError $fakeErr
		$fakeUp = $false
		for ($i = 0; ($i -lt 50) -and (-not $fakeUp) -and (-not $fakeProc.HasExited); $i++)
		{
			Start-Sleep -Milliseconds 200
			try
			{
				$health = Invoke-WebRequest -UseBasicParsing -Uri ('http://127.0.0.1:' + $portA + '/health') -TimeoutSec 2
				$fakeUp = $health.StatusCode -eq 200
			}
			catch
			{
				$fakeUp = $false
			}
		}
		if (-not $fakeUp)
		{
			Write-Output ('OutfitAskTest: NOT EVALUATED - the fake llama-server did not start (' + $fakeErr + ')')
		}
		else
		{
			Write-Output ('fake llama-server pid ' + $fakeProc.Id + ' on ' + $portA + ' / ' + $portB)
			Push-Location $runDir
			try
			{
				$askLog = Join-Path $tempDir 'ask_stderr.log'
				cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.OutfitAskTest $portA $portB 2>`"$askLog`""
				$askCode = $LASTEXITCODE
				if ($askCode -ne 0) { Write-Output ('stderr of OutfitAskTest: ' + $askLog) }
			}
			finally
			{
				Pop-Location
			}
		}
	}
	finally
	{
		if (($null -ne $fakeProc) -and (-not $fakeProc.HasExited))
		{
			Stop-Process -Id $fakeProc.Id -Force
			Write-Output ('fake llama-server pid ' + $fakeProc.Id + ' stopped')
		}
	}
}

Write-Output '--- ScoreDump (HEAD module vs working tree, profiles without a choice)'
$dumpCode = 1
$dumpJava = @'
package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Scores and plan sets of profiles without a choice (AiBrain.profile of a class chain) for every gear of the KB at six levels. */
public class ScoreDump
{
	public static void main(String[] args) throws Exception
	{
		AiData.loadKb();
		final int[][] chains = { { 12, 11, 10 }, { 3, 1, 0 }, { 9, 7, 0 }, { 5, 4, 0 }, { 16, 15, 10 }, { 51, 50, 49 }, { 55, 54, 53 }, { 0 }, { 14, 11, 10 }, { 2, 1, 0 }, { 8, 7, 0 }, { 46, 45, 44 } };
		final int[] levels = { 15, 30, 45, 55, 70, 80 };
		final List<AiData.Gear> all = new ArrayList<>(AiData.getAllGear());
		all.sort(Comparator.comparingInt(AiData.Gear::id));
		final StringBuilder sb = new StringBuilder();
		int lines = 0;
		for (int[] chain : chains)
		{
			final List<Integer> c = new ArrayList<>();
			for (int id : chain)
			{
				c.add(id);
			}
			final AiBrain.Profile p = AiBrain.profile(c);
			for (int level : levels)
			{
				for (AiData.Gear g : all)
				{
					sb.append(chain[0]).append(' ').append(level).append(' ').append(g.id()).append(' ').append(AiBrain.score(g, p, level)).append(' ').append(AiBrain.planSet(p, g)).append('\n');
					lines++;
				}
			}
		}
		// ADR-0077: with a choice of the class table - the four mages below 20, the other classes at every level.
		final int[][] chosen = { { 12, 11, 10 }, { 13, 11, 10 }, { 27, 26, 25 }, { 40, 39, 38 }, { 14, 11, 10 }, { 28, 26, 25 }, { 41, 39, 38 }, { 16, 15, 10 }, { 17, 15, 10 }, { 30, 29, 25 }, { 51, 50, 49 }, { 52, 50, 49 }, { 2, 1, 0 }, { 9, 7, 0 }, { 5, 4, 0 } };
		for (int n = 0; n < chosen.length; n++)
		{
			final List<Integer> c = new ArrayList<>();
			for (int id : chosen[n])
			{
				c.add(id);
			}
			final AiBrain.Profile p = AiBrain.profile(c);
			for (int level : n < 4 ? new int[] { 1, 10, 19 } : new int[] { 10, 19, 20, 30, 45, 55, 70, 80 })
			{
				final java.util.Map<String, String> career = new java.util.HashMap<>();
				final AiBrain.Profile q = p.withOutfit(AiOutfitFit.Choice.of(c.get(0), false, p.role(), p.armor(), "Dump" + n, 0.5, level, AiOutfitFit.Have.of(List.of(), java.util.Map.of()), career::get, career::put));
				for (AiData.Gear g : all)
				{
					sb.append("choice ").append(c.get(0)).append(' ').append(level).append(' ').append(g.id()).append(' ').append(AiBrain.score(g, q, level)).append('\n');
					lines++;
				}
			}
		}
		Files.writeString(Path.of(args[0]), sb.toString());
		System.out.println("dump " + lines + " lines");
		System.exit(0);
	}
}
'@
$dumpFile = Join-Path $dumpSrc 'ScoreDump.java'
[System.IO.File]::WriteAllText($dumpFile, $dumpJava, (New-Object System.Text.UTF8Encoding($false)))
# A zip unpacked by PowerShell: no tar of the PATH (the GNU tar of Git reads "C:" as a host name). Git is only read.
$headZip = Join-Path $tempDir 'head_src.zip'
if (Test-Path $headSrc) { Remove-Item -Recurse -Force $headSrc }
if (Test-Path $headZip) { Remove-Item -Force $headZip }
New-Item -ItemType Directory -Force $headSrc | Out-Null
& git -C $projectDir archive --format=zip -o $headZip HEAD src/aibots
if (($LASTEXITCODE -eq 0) -and (Test-Path $headZip))
{
	try
	{
		Expand-Archive -Path $headZip -DestinationPath $headSrc -Force
	}
	catch
	{
		Write-Output ('ScoreDump: unpacking the HEAD zip failed - ' + $_.Exception.Message)
	}
}
$headSources = @(Get-ChildItem (Join-Path $headSrc 'src\aibots\*.java') -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName })
if ($headSources.Count -eq 0)
{
	Write-Output 'ScoreDump: NOT EVALUATED - no HEAD sources (git archive failed)'
}
else
{
	& $javacExe -proc:none -nowarn -encoding UTF-8 -d $headMod -cp $libs $headSources
	$oldOk = $LASTEXITCODE -eq 0
	& $javacExe -proc:none -nowarn -encoding UTF-8 -d $dumpOld -cp "$headMod;$libs" $dumpFile
	$oldOk = $oldOk -and ($LASTEXITCODE -eq 0)
	& $javacExe -proc:none -nowarn -encoding UTF-8 -d $dumpNew -cp "$modDir;$libs" $dumpFile
	$newOk = $LASTEXITCODE -eq 0
	if (-not ($oldOk -and $newOk))
	{
		Write-Output 'ScoreDump: FAILED - does not compile'
	}
	else
	{
		$oldOut = Join-Path $tempDir 'scores_head.txt'
		$newOut = Join-Path $tempDir 'scores_tree.txt'
		Push-Location $runDir
		try
		{
			cmd /c "`"$javaExe`" -cp `"$dumpOld;$headMod;$libs`" org.l2jmobius.gameserver.aibots.ScoreDump `"$oldOut`" 2>nul"
			cmd /c "`"$javaExe`" -cp `"$dumpNew;$modDir;$libs`" org.l2jmobius.gameserver.aibots.ScoreDump `"$newOut`" 2>nul"
		}
		finally
		{
			Pop-Location
		}
		$oldText = [System.IO.File]::ReadAllText($oldOut)
		$newText = [System.IO.File]::ReadAllText($newOut)
		$lineCount = ($newText -split "`n").Count - 1
		if (($lineCount -gt 0) -and ($oldText -ceq $newText))
		{
			Write-Output ('ScoreDump: ALL OK - ' + $lineCount + ' scores equal (HEAD = working tree): profiles without a choice; with one - the mages below 20, 11 other classes')
			$dumpCode = 0
		}
		else
		{
			$oldLines = $oldText -split "`n"
			$newLines = $newText -split "`n"
			$shown = 0
			for ($i = 0; ($i -lt $oldLines.Count) -and ($shown -lt 10); $i++)
			{
				if (($i -ge $newLines.Count) -or ($oldLines[$i] -cne $newLines[$i]))
				{
					Write-Output ('  HEAD ' + $oldLines[$i] + ' | tree ' + $(if ($i -lt $newLines.Count) { $newLines[$i] } else { '-' }))
					$shown++
				}
			}
			Write-Output ('ScoreDump: FAILED - HEAD ' + $oldLines.Count + ' lines, tree ' + $newLines.Count + ' lines')
		}
	}
}

if (($fitCode -eq 0) -and ($pickCode -eq 0) -and ($wireCode -eq 0) -and ($devoCode -eq 0) -and ($askCode -eq 0) -and ($dumpCode -eq 0))
{
	Write-Output 'OUTFIT TEST: ALL OK (fit, pick, wire, devotion, ask, score dump)'
	exit 0
}
if ($askCode -eq 2)
{
	Write-Output 'OUTFIT TEST: NOT EVALUATED - the model question test did not run (see above)'
}
Write-Output ('OUTFIT TEST FAILED: fit=' + $fitCode + ' pick=' + $pickCode + ' wire=' + $wireCode + ' devotion=' + $devoCode + ' ask=' + $askCode + ' dump=' + $dumpCode)
exit 1
