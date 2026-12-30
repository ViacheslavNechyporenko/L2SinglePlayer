# Crystallization harness (ADR-0101, ADR-0103; owner quiz 24.12: the bots break into crystals by themselves only the pieces of the
# owner's list of the page crystals.html; the rest - only by the order of a live player, in two trades with a record). Checks without
# the game: the one rule of AiCrystal, the list file data\aibots\crystals.json, the rows and the save of the page on the real
# knowledge base, the icons of the project, the question about a live player's last piece, the words of an order, the record
# data\aibots\crystal_orders.json through a restart, the wiring by the text of the sources with spoils.
# Compiles the module (src/aibots) and CrystalTest.java into tools/crystal_test/build/classes and runs it in
# tools/crystal_test/build/work (a copy of kb\*.json in its data\aibots\kb). Writes nothing outside tools/crystal_test/build.
# Heavy for half a minute: run it with the game server stopped.
# -DepsRoot: the folder with tools/jdk-27* and server/libs (a worktree has none) - the project by default.
# The last line: "CRYSTAL TEST ALL OK (N)" or "CRYSTAL TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('CRYSTAL TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('CRYSTAL TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$srcDir = Join-Path $buildDir 'src' # A copy taken at the start: the sources may change during the run.

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $srcDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy
Copy-Item (Join-Path $projectDir 'src\aibots\*.java') $srcDir

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'CrystalTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + CrystalTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'CRYSTAL TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$classPath = "$classDir;$libs"
$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.CrystalTest `"$projectDir`" `"$srcDir`" 2>&1")
$runCode = $LASTEXITCODE
$lines | Where-Object { ($_ -like '  FAIL *') -or ($_ -like 'CRYSTAL TEST*') -or ($_ -match 'Exception|Error') } | ForEach-Object { Write-Output $_ }
$okCount = @($lines | Where-Object { $_ -like '  ok   *' }).Count
$last = @($lines | Where-Object { $_ -like 'CRYSTAL TEST*' }) | Select-Object -Last 1
if (-not $last) { Write-Output ('CRYSTAL TEST FAILED: no verdict line, code ' + $runCode) }
$javaOk = ($runCode -eq 0) -and ($last -like 'CRYSTAL TEST ALL OK*') -and ($okCount -gt 0)

# ADR-0103: the page crystals.html under Node - the syntax and the pure part of crystals.js (tools\map_page_test\crystals_check.js).
# No Node in PATH - said in the output, the Java part decides alone.
$nodeOk = $true
$nodeCmd = Get-Command node -ErrorAction SilentlyContinue
if ($null -eq $nodeCmd)
{
	Write-Output 'node: not found in PATH - crystals.js NOT checked under Node'
}
else
{
	& $nodeCmd.Source (Join-Path $projectDir 'tools\map_page_test\crystals_check.js')
	$nodeOk = $LASTEXITCODE -eq 0
}
if ($javaOk -and $nodeOk) { exit 0 }
exit 1
