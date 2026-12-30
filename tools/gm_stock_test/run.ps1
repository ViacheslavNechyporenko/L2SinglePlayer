# ADR-1002 harness (owner quiz 28.12): the owner's stock of the GM shop - the categories and where an item belongs (over the real
# kb\items.json), the first stock made of the datapack's GM shop, a save of the page, what is sold and to whom, the file, the multisell
# lists and the NPC windows, the places of the source that must ask the stock. Compiles the module (src\aibots) and GmStockTest.java
# with JDK 27 against server\libs into tools\gm_stock_test\build and runs it from an empty folder of its own. No game, no database.
# The last line: "GM STOCK TEST ALL OK (N)" or "GM STOCK TEST FAILED (...)". Then the page's pure part under Node, when Node is
# installed: "GMSHOP CHECK ALL OK (N)".
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$classDir = Join-Path $projectDir 'tools\gm_stock_test\build\classes'
$runDir = Join-Path $projectDir 'tools\gm_stock_test\build\run'
$libs = Join-Path $projectDir 'server\libs\*'

foreach ($d in @($classDir, $runDir)) { if (Test-Path $d) { Remove-Item -Recurse -Force $d }; New-Item -ItemType Directory -Force $d | Out-Null }
$sources = @(Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'GmStockTest.java')

Write-Output ('compile: module + GmStockTest (' + $sources.Count + ' files)')
& (Join-Path $jdkBin 'javac.exe') -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'GM STOCK TEST FAILED: does not compile'; exit 1 }

Push-Location $runDir
try {
    & (Join-Path $jdkBin 'java.exe') '-Dstdout.encoding=UTF-8' -cp "$classDir;$libs" org.l2jmobius.gameserver.aibots.GmStockTest $projectDir
    $javaExit = $LASTEXITCODE
}
finally { Pop-Location }
if ($javaExit -ne 0) { exit $javaExit }

$node = Get-Command node -ErrorAction SilentlyContinue
if ($node) {
    & $node.Source (Join-Path $projectDir 'tools\map_page_test\gmshop_check.js')
    exit $LASTEXITCODE
}
Write-Output 'GMSHOP CHECK SKIPPED: Node is not installed'
exit 0
