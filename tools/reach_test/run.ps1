# Reachability verifier (offline): can bots walk every step of every quest plan and reach every hunting zone, on the real geodata
# (server\game\data\geodata) and the KB with the road edits (server\game\data\aibots). Near pairs - AiPath searches; far pairs and
# failed searches - the road graph (AiRoutes.bestWay); zones - the way from every town (as chooseZone picks them), the nearest road node and the last mile to the nearest zone spot.
# Compiles the module (src\aibots) and ReachTest.java with JDK 27 against server\libs into tools\reach_test\build, runs it from
# server\game (java -Xmx5g). Report: tools\reach_test\out\reach_report.json (or -OutFile; a relative path is taken from the project root).
# The last line of the output: "REACH DONE pairs=N ok=N fail=N". Exit code 0 = the run finished (fails are in the report), 1 = compile
# error or the run failed. Without -Prune writes nothing outside tools\reach_test (and -OutFile); the server files are only read.
# With -Prune it also rewrites server\game\data\aibots\route_problems.json and learned_routes.json (only those with stale records)
# after copying both into server\game\data\aibots\backup_reach\<yyyyMMdd_HHmmss>.
# Phase 3 reviews the bots' history (dead ends, traps, learned routes in server\game\data\aibots): tools\reach_test\out\history_review.json
# (next to the report). -Prune removes the stale records from route_problems.json and learned_routes.json (backup in
# server\game\data\aibots\backup_reach\<time>; route_disputed.json is never touched) - only with the server stopped: a listener on 127.0.0.1:7777
# makes ReachTest refuse (code 2, nothing written), this script then exits 1. The undo of -Prune: tools\reach_test\run_prune_undo.ps1
# (the newest backup folder, or -Backup <folder name>; also only with the server stopped).
param([string]$OutFile = '', [switch]$Prune)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\reach_test\build'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$gameDir = Join-Path $projectDir 'server\game'
$geoDir = Join-Path $gameDir 'data\geodata'
if ($OutFile -eq '')
{
	$reportPath = Join-Path $projectDir 'tools\reach_test\out\reach_report.json'
}
elseif ([System.IO.Path]::IsPathRooted($OutFile))
{
	$reportPath = $OutFile
}
else
{
	$reportPath = Join-Path $projectDir $OutFile
}

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $buildDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'ReachTest.java')

Write-Output ('compile: module + ReachTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $buildDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'REACH TEST FAILED: does not compile'; exit 1 }

$pruneArg = ''
if ($Prune) { $pruneArg = ' --prune' }
$classPath = "$buildDir;$libs"
Write-Output ('--- ReachTest (from ' + $gameDir + ')')
Push-Location $gameDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx5g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.ReachTest `"$geoDir`" `"$reportPath`"$pruneArg 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0)
{
	Write-Output ('REACH TEST: finished, report ' + $reportPath)
	exit 0
}
Write-Output ('REACH TEST FAILED: code ' + $runCode)
exit 1
