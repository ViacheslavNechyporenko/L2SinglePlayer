# ADR-0117 harness (owner 25.12): the vulnerable supports - who they are, when one leaves a fight, the stopping skill, the run from the
# monsters' spawn, the relog, the fighters of a party down, the wait for a resurrection, the scrolls - pure rules and the places of the
# source that ask them. Compiles the module (src\aibots) and FrailTest.java with JDK 27 against server\libs into
# tools\frail_test\build and runs it. No game, no database. The last line: "FRAIL TEST ALL OK (N)" or "FRAIL TEST FAILED (...)".
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$classDir = Join-Path $projectDir 'tools\frail_test\build\classes'
$libs = Join-Path $projectDir 'server\libs\*'

if (Test-Path $classDir) { Remove-Item -Recurse -Force $classDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'FrailTest.java')

Write-Output ('compile: module + FrailTest (' + $sources.Count + ' files)')
& (Join-Path $jdkBin 'javac.exe') -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'FRAIL TEST FAILED: does not compile'; exit 1 }

& (Join-Path $jdkBin 'java.exe') '-Dstdout.encoding=UTF-8' -cp "$classDir;$libs" org.l2jmobius.gameserver.aibots.FrailTest $projectDir
exit $LASTEXITCODE
