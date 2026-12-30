# ADR-0117 harness (owner report 25.12, a bot off the map): the edge of the world and the monsters' chase range - pure rules and the
# places of the source that ask them. Compiles the module (src\aibots) and EdgeTest.java with JDK 27 against server\libs into
# tools\edge_test\build and runs it. No game, no database. The last line: "EDGE TEST ALL OK (N)" or "EDGE TEST FAILED (...)".
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$classDir = Join-Path $projectDir 'tools\edge_test\build\classes'
$libs = Join-Path $projectDir 'server\libs\*'

if (Test-Path $classDir) { Remove-Item -Recurse -Force $classDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'EdgeTest.java')

Write-Output ('compile: module + EdgeTest (' + $sources.Count + ' files)')
& (Join-Path $jdkBin 'javac.exe') -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'EDGE TEST FAILED: does not compile'; exit 1 }

& (Join-Path $jdkBin 'java.exe') '-Dstdout.encoding=UTF-8' -cp "$classDir;$libs" org.l2jmobius.gameserver.aibots.EdgeTest $projectDir
exit $LASTEXITCODE
