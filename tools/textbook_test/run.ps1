# ADR-1005 harness (owner's quiz 28.12): the textbook - the draft of the labs, the copy released to the live bots, the button - and
# the rules the live bots take from the dungeon lab (the pack, the level, the rest, who goes alone, the day's minutes), the starting
# plans of the raids, the places of the source that must ask it. Compiles the module (src\aibots) and TextbookTest.java with JDK 27
# against server\libs into tools\textbook_test\build and runs it from an empty folder of its own. No game, no database.
# The last line: "TEXTBOOK TEST ALL OK (N)" or "TEXTBOOK TEST FAILED (...)". Then the page's pure part under Node, when Node is
# installed: "TEXTBOOK CHECK ALL OK (N)".
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$classDir = Join-Path $projectDir 'tools\textbook_test\build\classes'
$runDir = Join-Path $projectDir 'tools\textbook_test\build\run'
$libs = Join-Path $projectDir 'server\libs\*'

foreach ($d in @($classDir, $runDir)) { if (Test-Path $d) { Remove-Item -Recurse -Force $d }; New-Item -ItemType Directory -Force $d | Out-Null }
$sources = @(Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'TextbookTest.java')

Write-Output ('compile: module + TextbookTest (' + $sources.Count + ' files)')
& (Join-Path $jdkBin 'javac.exe') -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'TEXTBOOK TEST FAILED: does not compile'; exit 1 }

Push-Location $runDir
try {
    & (Join-Path $jdkBin 'java.exe') '-Dstdout.encoding=UTF-8' -cp "$classDir;$libs" org.l2jmobius.gameserver.aibots.TextbookTest $projectDir | Where-Object { $_ -notlike 'ok   *' }
    $javaExit = $LASTEXITCODE
}
finally { Pop-Location }
if ($javaExit -ne 0) { exit $javaExit }

$node = Get-Command node -ErrorAction SilentlyContinue
if ($node) {
    & $node.Source (Join-Path $projectDir 'tools\map_page_test\textbook_check.js')
    exit $LASTEXITCODE
}
Write-Output 'TEXTBOOK CHECK SKIPPED: Node is not installed'
exit 0
