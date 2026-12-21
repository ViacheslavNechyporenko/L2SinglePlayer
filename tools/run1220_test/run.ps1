# ADR-0089 harness (owner report and quizzes 20.12). Checks without the game: the assist mode (the words of the switch, the rule about
# a player in the leader's target, the verdict), the names of a chat line (Cyrillic, case endings, one wrong letter), the gathering of a
# clan raid (6 minutes, from 7 of 9, the preparation window, the request of a live player), the walk kept by AiClanDuty.travel, the
# situational emergency skills, the kit of the companion on the real knowledge base, her record at a release and a wipe, the wiring by
# the text of the sources with spoils.
# Compiles the module (a copy of src/aibots) and Run1220Test.java into tools/run1220_test/build/classes and runs it in
# tools/run1220_test/build/work (data/aibots/kb there is a copy of kb/*.json). Writes nothing outside tools/run1220_test/build.
# Heavy for half a minute: run it with the game server stopped.
# -DepsRoot: the folder with tools/jdk-27*, server/libs and server/game/data/stats/items (a worktree has none) - the project by default.
# The last line: "RUN 1220 TEST ALL OK (N)" or "RUN 1220 TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('RUN 1220 TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('RUN 1220 TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
# The item table of the datapack (which gear is not for a player's hands): the kit of the companion is checked against it.
$itemsDir = Join-Path $DepsRoot 'server\game\data\stats\items'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$srcDir = Join-Path $buildDir 'src' # A copy taken at the start: the sources may change during the run.

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $srcDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'src\aibots\*.java') $srcDir
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'Run1220Test.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + Run1220Test (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'RUN 1220 TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$classPath = "$classDir;$libs"
$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.Run1220Test `"$projectDir`" `"$srcDir`" `"$itemsDir`" 2>&1")
$runCode = $LASTEXITCODE
$lines | Where-Object { ($_ -like '  FAIL *') -or ($_ -like 'RUN 1220 TEST*') -or ($_ -match 'Exception|Error|^\s+at ') } | ForEach-Object { Write-Output $_ }
$okCount = @($lines | Where-Object { $_ -like '  ok   *' }).Count
$last = @($lines | Where-Object { $_ -like 'RUN 1220 TEST*' }) | Select-Object -Last 1
if (($runCode -eq 0) -and ($last -like 'RUN 1220 TEST ALL OK*') -and ($okCount -gt 0)) { exit 0 }
if (-not $last) { Write-Output ('RUN 1220 TEST FAILED: no verdict line, code ' + $runCode) }
exit 1
