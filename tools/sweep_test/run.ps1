# Sweep harness (owner report 11.12, quiz 11.12): "sweep until the result" - the pure decision of one sweep step (AiReflex.sweepStep):
# walk / order / wait / later / drop / done on numbers, the 40% HP rule with a monster on the bot, the order pause and limit, no order
# while another cast is on, the hard ceiling, an unreachable corpse dropped within a few seconds, three timelines. No game, no database,
# no KB, no datapack.
# Compiles the module (src\aibots) and SweepTest.java with JDK 27 against server\libs into tools\sweep_test\build\classes and runs it
# from tools\sweep_test\build\work (an empty folder: the module's relative data paths point there). Writes nothing outside
# tools\sweep_test\build. The last line: "SWEEP TEST ALL OK, N" or "SWEEP TEST FAILED: ...".
# Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\sweep_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'SweepTest.java')

Write-Output ('compile: module + SweepTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'SWEEP TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- SweepTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.SweepTest 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('SWEEP TEST FAILED: code ' + $runCode)
exit 1
