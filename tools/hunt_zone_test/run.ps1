# Hunt zone harness (ADR-0075, owner quiz 16.12: a zone by level is at most 8 levels below the bot; the same zone is not chosen again
# every tick; a zone with no exp for 8 minutes of hunting is not chosen for 2 hours). Checks without the game: the pure rules of AiHunt
# (zoneFloor, boundedWork, choosesZone, NoExp) on numbers and their own clock; AiRoutes.chooseZone / easierZone with the floor on the
# real kb\*.json from every town for Lv 20-78; the wiring by the text of AiHunt.java / AiRoutes.java; and spoiled rules / copies of the
# sources that the checks must catch.
# Compiles the module (src\aibots) and HuntZoneTest.java with JDK 27 against server\libs into tools\hunt_zone_test\build\classes and runs
# it in tools\hunt_zone_test\build\work (copies of kb\*.json in data\aibots\kb). Writes nothing outside tools\hunt_zone_test\build.
#  -DepsRoot <folder>  where tools\jdk-27* and server\libs are (a git worktree has none of its own); the project root by default.
#  -FromHead           the module from git HEAD with AiHunt.java, AiHuntPick.java, AiLife.java and AiRoutes.java of the working tree on top.
# The last line: "HUNT ZONE TEST ALL OK (N)" or "HUNT ZONE TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '', [switch]$FromHead)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$depsDir = (Resolve-Path $DepsRoot).Path
$jdkDir = Get-ChildItem (Join-Path $depsDir 'tools') -Directory -Filter 'jdk-27*' | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('HUNT ZONE TEST FAILED: no tools\jdk-27* in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir.FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
$libDir = Join-Path $depsDir 'server\libs'
if (-not (Test-Path (Join-Path $libDir 'GameServer.jar'))) { Write-Output ('HUNT ZONE TEST FAILED: no server\libs\GameServer.jar in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$libs = Join-Path $libDir '*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy
if ($FromHead)
{
	$headZip = Join-Path $buildDir 'head.zip'
	$headDir = Join-Path $buildDir 'head'
	& git -C $projectDir archive --format=zip -o $headZip HEAD src/aibots
	if ($LASTEXITCODE -ne 0) { Write-Output 'HUNT ZONE TEST FAILED: git archive'; exit 1 }
	Expand-Archive -LiteralPath $headZip -DestinationPath $headDir
	# ADR-0108: AiHunt.java needs AiHuntPick.java and the two keys of AiLife.java (the latter of the same change; if it needs more, run without -FromHead).
	foreach ($ownName in @('AiHunt.java', 'AiHuntPick.java', 'AiLife.java', 'AiRoutes.java')) { Copy-Item (Join-Path $srcDir $ownName) (Join-Path $headDir 'src\aibots') -Force }
	$srcDir = Join-Path $headDir 'src\aibots'
	Write-Output 'the module: git HEAD + AiHunt.java, AiHuntPick.java, AiLife.java, AiRoutes.java of the working tree'
}
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'HuntZoneTest.java')

Write-Output ('compile: module + HuntZoneTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'HUNT ZONE TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- HuntZoneTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.HuntZoneTest `"$srcDir`" 2>&1"
$javaCode = $LASTEXITCODE
if ($javaCode -eq 0) { exit 0 }
Write-Output ('HUNT ZONE TEST FAILED: code ' + $javaCode)
exit 1
