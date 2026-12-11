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
# Writes nothing into the project: everything goes to %TEMP%\l2bot_outfit_test. Exit code 0 = all ALL OK.
param()
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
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
$libs = Join-Path $projectDir 'server\libs\*'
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
Push-Location (Join-Path $projectDir 'server\game')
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
			Write-Output ('ScoreDump: ALL OK - ' + $lineCount + ' scores of profiles without a choice equal (HEAD = working tree)')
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

if (($fitCode -eq 0) -and ($pickCode -eq 0) -and ($wireCode -eq 0) -and ($askCode -eq 0) -and ($dumpCode -eq 0))
{
	Write-Output 'OUTFIT TEST: ALL OK (fit, pick, wire, ask, score dump)'
	exit 0
}
if ($askCode -eq 2)
{
	Write-Output 'OUTFIT TEST: NOT EVALUATED - the model question test did not run (see above)'
}
Write-Output ('OUTFIT TEST FAILED: fit=' + $fitCode + ' pick=' + $pickCode + ' wire=' + $wireCode + ' ask=' + $askCode + ' dump=' + $dumpCode)
exit 1
