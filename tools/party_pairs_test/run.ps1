# Party pairs harness (ADR-0108, owner quiz 24.12, round 3: a party of bots splits into pairs, every pair with its own monster near the
# leader). Checks without the game: the pure rules of AiPartyPairs (the pairs, when the party splits, a tough monster, the plan, the board on
# its own clock), the wiring by the text of AiHunt.java / AiBot.java / AiGoals.java, and spoiled copies of the sources the checks must catch.
# Compiles the module (src\aibots) and PartyPairsTest.java with JDK 27 against server\libs into tools\party_pairs_test\build\classes and
# runs it in tools\party_pairs_test\build\work. Writes nothing outside tools\party_pairs_test\build.
#  -DepsRoot <folder>  where tools\jdk-27* and server\libs are (a git worktree has none of its own); the project root by default.
# The last line: "PARTY PAIRS TEST ALL OK (N)" or "PARTY PAIRS TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$depsDir = (Resolve-Path $DepsRoot).Path
$jdkDir = Get-ChildItem (Join-Path $depsDir 'tools') -Directory -Filter 'jdk-27*' | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('PARTY PAIRS TEST FAILED: no tools\jdk-27* in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir.FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
$libDir = Join-Path $depsDir 'server\libs'
if (-not (Test-Path (Join-Path $libDir 'GameServer.jar'))) { Write-Output ('PARTY PAIRS TEST FAILED: no server\libs\GameServer.jar in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$libs = Join-Path $libDir '*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'PartyPairsTest.java')

Write-Output ('compile: module + PartyPairsTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'PARTY PAIRS TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- PartyPairsTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.PartyPairsTest `"$srcDir`" 2>&1"
$javaCode = $LASTEXITCODE
if ($javaCode -eq 0) { exit 0 }
Write-Output ('PARTY PAIRS TEST FAILED: code ' + $javaCode)
exit 1
