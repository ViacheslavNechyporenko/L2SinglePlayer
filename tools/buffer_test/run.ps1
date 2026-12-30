# ADR-1004 harness (owner quiz 28.12): the owner's stock of the NPC buffer - the catalog over the server's skill files, the default
# set (everything but the hero buffs), a save of the page, what is given and to whom, the file, the core's XML, the place beside the
# GM shop, the places of the source that must ask the stock. Compiles the module (src\aibots) and BufferTest.java with JDK 27 against
# server\libs into tools\buffer_test\build and runs it from an empty folder of its own. No game, no database.
# The last line: "BUFFER TEST ALL OK (N)" or "BUFFER TEST FAILED (...)". Then the page's pure part under Node, when Node is
# installed: "BUFFER CHECK ALL OK (N)".
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$classDir = Join-Path $projectDir 'tools\buffer_test\build\classes'
$runDir = Join-Path $projectDir 'tools\buffer_test\build\run'
$libs = Join-Path $projectDir 'server\libs\*'

foreach ($d in @($classDir, $runDir)) { if (Test-Path $d) { Remove-Item -Recurse -Force $d }; New-Item -ItemType Directory -Force $d | Out-Null }
$sources = @(Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'BufferTest.java')

Write-Output ('compile: module + BufferTest (' + $sources.Count + ' files)')
& (Join-Path $jdkBin 'javac.exe') -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'BUFFER TEST FAILED: does not compile'; exit 1 }

Push-Location $runDir
try {
    & (Join-Path $jdkBin 'java.exe') '-Dstdout.encoding=UTF-8' -cp "$classDir;$libs" org.l2jmobius.gameserver.aibots.BufferTest $projectDir | Where-Object { $_ -notlike 'ok   *' }
    $javaExit = $LASTEXITCODE
}
finally { Pop-Location }
if ($javaExit -ne 0) { exit $javaExit }

$node = Get-Command node -ErrorAction SilentlyContinue
if ($node) {
    & $node.Source (Join-Path $projectDir 'tools\map_page_test\buffer_check.js')
    exit $LASTEXITCODE
}
Write-Output 'BUFFER CHECK SKIPPED: Node is not installed'
exit 0
