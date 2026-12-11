# GM shop price harness (owner report 11.12, quiz 11.12): the bots sell strictly cheaper than the GM shop, by the GM shop's live price.
# Checks the pure parts: the cap (AiBazaar.gmCap / underGm / worthUnderGm - greed 0 / 0.5 / 1, a lower price stays, -1 = not in the
# GM shop, always under gm for gm > 1, gm = 1, enchant) and the price index from multisell lines (AiMultisell.gmPriceIndex - one adena
# ingredient and one product, a pack rounded up, the minimum of several lists, skipped lines, a list "for all"). No game, no database,
# no KB, no datapack.
# Compiles the module (src\aibots) and GmPriceTest.java with JDK 27 against server\libs into tools\gm_price_test\build\classes and runs
# it from tools\gm_price_test\build\work (an empty folder: the module's relative data paths point there). Writes nothing outside
# tools\gm_price_test\build. The last line: "GM PRICE TEST ALL OK, N" or "GM PRICE TEST FAILED: ...".
# Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\gm_price_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'GmPriceTest.java')

Write-Output ('compile: module + GmPriceTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'GM PRICE TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- GmPriceTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.GmPriceTest 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('GM PRICE TEST FAILED: code ' + $runCode)
exit 1
