# ADR-0143 harness (owner quiz 25.12): the dungeon lab - names, the record and its files, the timeline, the paths of the page and of
# Claude, the chat bridge, and the places of the source that must ask the lab. Compiles the module (src\aibots) and DungeonLabTest.java
# with JDK 27 against server\libs into tools\dungeon_lab_test\build and runs it from an empty folder of its own. No game, no database.
# The last line: "DUNGEON LAB TEST ALL OK (N)" or "DUNGEON LAB TEST FAILED (...)". Then the page's pure part under Node, when Node is
# installed: "DLAB CHECK ALL OK (N)".
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$classDir = Join-Path $projectDir 'tools\dungeon_lab_test\build\classes'
$runDir = Join-Path $projectDir 'tools\dungeon_lab_test\build\run'
$libs = Join-Path $projectDir 'server\libs\*'

foreach ($d in @($classDir, $runDir)) { if (Test-Path $d) { Remove-Item -Recurse -Force $d }; New-Item -ItemType Directory -Force $d | Out-Null }
$sources = @(Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'DungeonLabTest.java')

Write-Output ('compile: module + DungeonLabTest (' + $sources.Count + ' files)')
& (Join-Path $jdkBin 'javac.exe') -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'DUNGEON LAB TEST FAILED: does not compile'; exit 1 }

Push-Location $runDir
try {
    & (Join-Path $jdkBin 'java.exe') '-Dstdout.encoding=UTF-8' -cp "$classDir;$libs" org.l2jmobius.gameserver.aibots.DungeonLabTest $projectDir
    $javaExit = $LASTEXITCODE
}
finally { Pop-Location }
if ($javaExit -ne 0) { exit $javaExit }

$node = Get-Command node -ErrorAction SilentlyContinue
if ($node) {
    & $node.Source (Join-Path $projectDir 'tools\map_page_test\dlab_check.js')
    exit $LASTEXITCODE
}
Write-Output 'DLAB CHECK SKIPPED: Node is not installed'
exit 0
