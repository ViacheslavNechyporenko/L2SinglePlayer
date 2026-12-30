# Goals lock harness (11.12, ADR-0050): the deadlock of 11.12 - two bots, each in AiGoals.tick under its own goals monitor, read
# the other bot's AiGoals.hasStep(). Checks that the reads called for ANOTHER bot (hasStep, stepPlayer, getMode, getModePlayer,
# isOnTrip) take no monitor: the cross of two monitors, reads under a foreign monitor, meaning, modifiers by reflection, and a plan
# replaced under a lock-free reader. No game, no database, no KB, no datapack.
# Compiles the module (src\aibots) and GoalsLockTest.java with JDK 27 against server\libs into tools\goals_lock_test\build\classes
# and runs it from tools\goals_lock_test\build\work (an empty folder: the module's relative data paths point there). Writes nothing
# outside tools\goals_lock_test\build. The last line: "GOALS LOCK TEST ALL OK, N" or "GOALS LOCK TEST FAILED: ...".
# Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\goals_lock_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'GoalsLockTest.java')

Write-Output ('compile: module + GoalsLockTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'GOALS LOCK TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- GoalsLockTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.GoalsLockTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('GOALS LOCK TEST FAILED: code ' + $runCode)
exit 1
