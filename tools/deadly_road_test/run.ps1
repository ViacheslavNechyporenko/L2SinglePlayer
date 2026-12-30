# Deadly road harness (user quiz 25.12: 350 deaths of bots of 39-44 on their way through monsters of 57-60 - "go round carefully, do not run
# through"). Checks without the game: who is deadly and how wide its circle is, a walk into and out of a circle, a path round a circle on the
# real geodata (only read), the road graph (a closed edge, the last edge to a goal, packs, a teleport into a pack), a bot's own closures on
# their own clock, a party member and a monster far above it, the way from Giran to monsters of 33-35 on the real kb\*.json (not by the
# teleport of Antharas' Lair), the wiring by the text of the sources and spoiled copies the checks must catch.
# Compiles the module (src\aibots) and DeadlyRoadTest.java with JDK 27 into tools\deadly_road_test\build; writes nothing outside it.
#  -DepsRoot <folder>  where tools\jdk-27*, server\libs and server\game\data\geodata are (a git worktree has none); the project by default.
# The last line: "DEADLY ROAD TEST ALL OK (N)" or "DEADLY ROAD TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$depsDir = (Resolve-Path $DepsRoot).Path
$jdkDir = Get-ChildItem (Join-Path $depsDir 'tools') -Directory -Filter 'jdk-27*' | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('DEADLY ROAD TEST FAILED: no tools\jdk-27* in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir.FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
$libDir = Join-Path $depsDir 'server\libs'
if (-not (Test-Path (Join-Path $libDir 'GameServer.jar'))) { Write-Output ('DEADLY ROAD TEST FAILED: no server\libs\GameServer.jar in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$libs = Join-Path $libDir '*'
$geoDir = Join-Path $depsDir 'server\game\data\geodata'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$emptyDp = Join-Path $buildDir 'dp'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
New-Item -ItemType Directory -Force $emptyDp | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'DeadlyRoadTest.java')

Write-Output ('compile: module + DeadlyRoadTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'DEADLY ROAD TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- DeadlyRoadTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.DeadlyRoadTest `"$srcDir`" `"$geoDir`" `"$emptyDp`" 2>&1"
$javaCode = $LASTEXITCODE
if ($javaCode -eq 0) { exit 0 }
Write-Output ('DEADLY ROAD TEST FAILED: code ' + $javaCode)
exit 1
