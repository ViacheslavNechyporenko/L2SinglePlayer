# ADR-0112 harness: the Devotion set of every mage before a D set (AiFirstSet, AiGearDeal.pickBuys, AiBrain.gearNeed) on the real kb\*.json.
# Compiles the module with JDK 27 into tools\first_set_test\build and runs there. Last line: "FIRST SET TEST ALL OK (N)".
# -DepsRoot <folder>: where tools\jdk-27* and server\ are (a git worktree has none); without it - this project.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$jdkDir = Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('FIRST SET TEST: NOT EVALUATED - no tools\jdk-27* in ' + $DepsRoot); exit 1 }
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir, $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy
$libs = Join-Path $DepsRoot 'server\libs\*'
$sources = @(Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName }) + (Join-Path $PSScriptRoot 'FirstSetTest.java')
& (Join-Path $jdkDir.FullName 'bin\javac.exe') -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'FIRST SET TEST FAILED: does not compile'; exit 1 }
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classDir;$libs`" org.l2jmobius.gameserver.aibots.FirstSetTest `"$projectDir`" 2>&1"
exit $LASTEXITCODE
