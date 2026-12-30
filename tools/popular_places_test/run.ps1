# Popular hunting places harness (ADR-0109): kb\popular_places.json, the pull and the numbers 25-30 on the real kb\*.json, a bot no gatekeeper
# takes, the shared zone ban by the text of AiHunt.java, the mountain road to Execution Grounds on the real geodata (only read).
# Compiles the module and PopularPlacesTest.java with JDK 27 into tools\popular_places_test\build; writes nothing outside it.
#  -DepsRoot <folder>  where tools\jdk-27*, server\libs and server\game\data\geodata are (a git worktree has none); the project by default.
# The last line: "POPULAR PLACES TEST ALL OK (N)" or "POPULAR PLACES TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$depsDir = (Resolve-Path $DepsRoot).Path
$jdkDir = Get-ChildItem (Join-Path $depsDir 'tools') -Directory -Filter 'jdk-27*' | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('POPULAR PLACES TEST FAILED: no tools\jdk-27* in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir.FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
$libDir = Join-Path $depsDir 'server\libs'
if (-not (Test-Path (Join-Path $libDir 'GameServer.jar'))) { Write-Output ('POPULAR PLACES TEST FAILED: no server\libs\GameServer.jar in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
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
# Owner 27.12: the list of places is not a part of kb\ yet (no server reads it) - the harness keeps it beside itself.
Copy-Item (Join-Path $PSScriptRoot 'popular_places.json') $kbCopy
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'PopularPlacesTest.java')

Write-Output ('compile: module + PopularPlacesTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'POPULAR PLACES TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- PopularPlacesTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.PopularPlacesTest `"$srcDir`" `"$depsDir\server\game\data\geodata`" `"$workDir`" 2>&1"
$javaCode = $LASTEXITCODE
if ($javaCode -eq 0) { exit 0 }
Write-Output ('POPULAR PLACES TEST FAILED: code ' + $javaCode)
exit 1
