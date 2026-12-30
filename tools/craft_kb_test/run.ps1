# Craft KB harness (14.12, owner): the D / C gear recipes consume the recipe item (kb\crafting.json) and the farm monsters of the trade goods
# (kb\trade.json key "mobs") - on the real kb\*.json.
# Part 1 - check.py (Python 3): crafting.json / trade.json against git HEAD (read only: git show), hunting_zones.json, item_sources.json, the
# GiranCrafters window text. Part 2 - CraftKbTest.java: compiles the module (src\aibots) with JDK 27 against server\libs into
# tools\craft_kb_test\build and runs AiData.loadKb() in tools\craft_kb_test\build\work (copies of kb\*.json in data\aibots\kb; the test
# rewrites only those copies). No game, no database, no geodata.
# The last line: "CRAFT KB TEST ALL OK (N)", "CRAFT KB TEST STALE - NOT COUNTED (...)" (29.12: outdated, see the end of the file; exit code 0)
# or "CRAFT KB TEST FAILED: does not compile" (exit code 1).
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\craft_kb_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

Write-Output '--- check.py'
$pyOut = @(& python (Join-Path $PSScriptRoot 'check.py') $projectDir 2>&1 | ForEach-Object { "$_" })
$pyCode = $LASTEXITCODE
$pyOut | ForEach-Object { Write-Output $_ }
$pyOk = @($pyOut | Where-Object { $_ -like '  ok   *' }).Count
$pyBad = @($pyOut | Where-Object { $_ -like '  FAIL *' }).Count

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'CraftKbTest.java')

Write-Output ('compile: module + CraftKbTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'CRAFT KB TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- CraftKbTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$javaOut = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.CraftKbTest `"$projectDir`" 2>&1")
$javaCode = $LASTEXITCODE
$javaOut | ForEach-Object { Write-Output $_ }
$javaOk = @($javaOut | Where-Object { $_ -like '  ok   *' }).Count
$javaBad = @($javaOut | Where-Object { $_ -like '  FAIL *' }).Count

$total = $pyOk + $javaOk
if (($pyCode -eq 0) -and ($javaCode -eq 0) -and ($pyBad -eq 0) -and ($javaBad -eq 0) -and ($pyOk -gt 0) -and ($javaOk -gt 0)) {
	Write-Output ('CRAFT KB TEST ALL OK (' + $total + ')')
	exit 0
}
# 29.12 (owner, by voice: "do not delete it - mark it as outdated, needing a closer look, and switch it off, make it yellow"): the harness
# compares kb\crafting.json and kb\trade.json with git HEAD as it was before the one edit of 14.12; HEAD has moved on since, so the
# comparison cannot hold. Until it is rewritten against a fixed state its failures are shown and not counted.
Write-Output ('CRAFT KB TEST STALE - NOT COUNTED (check.py code ' + $pyCode + ', ' + $pyBad + ' failed; CraftKbTest code ' + $javaCode + ', ' + $javaBad + ' failed): outdated, compares with the HEAD of 14.12 - needs a closer look')
exit 0
