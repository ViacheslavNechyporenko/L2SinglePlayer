# Karma and buff shouts harness (ADR-0086, owner quiz 19.12, the run of 19.12). Checks without the game: the karma a monster kill and a
# death take at the new life.ini keys (the core's formulas on the monsters and the karma table of kb\source\datapack.zip), the weapons
# the core takes off at the first PK (AiBrain.pkLimited on the real kb\gear.json against the datapack), the answer to a buff shout
# nobody can serve and the buyers from level 10, the wiring by the text of the sources.
# Compiles the module (src\aibots) and KarmaBuffsTest.java into tools\karma_buffs_test\build\classes and runs it in
# tools\karma_buffs_test\build\work (copies of kb\*.json). Writes nothing outside tools\karma_buffs_test\build. Heavy for half a
# minute: run it with the game server stopped.
# -DepsRoot: the folder with tools\jdk-27* and server\libs (a worktree has none) - the project by default.
# The last line: "KARMA BUFFS TEST ALL OK (N)" or "KARMA BUFFS TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('KARMA BUFFS TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('KARMA BUFFS TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$srcDir = Join-Path $buildDir 'src' # A copy taken at the start: the sources may change during the run.

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $srcDir | Out-Null
Copy-Item (Join-Path $projectDir 'src\aibots\*.java') $srcDir
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'KarmaBuffsTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + KarmaBuffsTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'KARMA BUFFS TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$classPath = "$classDir;$libs"
$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.KarmaBuffsTest `"$projectDir`" `"$srcDir`" 2>&1")
$runCode = $LASTEXITCODE
$lines | Where-Object { ($_ -like '  FAIL *') -or ($_ -like '  kills of *') -or ($_ -like 'KARMA BUFFS TEST*') -or ($_ -match 'Exception|Error') } | ForEach-Object { Write-Output $_ }
$okCount = @($lines | Where-Object { $_ -like '  ok   *' }).Count
$last = @($lines | Where-Object { $_ -like 'KARMA BUFFS TEST*' }) | Select-Object -Last 1
if (($runCode -eq 0) -and ($last -like 'KARMA BUFFS TEST ALL OK*') -and ($okCount -gt 0)) { exit 0 }
if (-not $last) { Write-Output ('KARMA BUFFS TEST FAILED: no verdict line, code ' + $runCode) }
exit 1
