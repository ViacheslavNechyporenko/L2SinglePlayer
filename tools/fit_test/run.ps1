# ADR-0090 harness (owner report and quiz 20.12, round 2). Checks without the game: who the companion Claude is for her owner (the
# complement of his role, his word, when a rebirth is due), the name said aloud, the gathering counted from the call, a beaten raid,
# a young boss, a trip waiting in a party, the wiring by the text of the sources.
# Compiles the module (a copy of src/aibots) and FitTest.java into tools/fit_test/build/classes and runs it in
# tools/fit_test/build/work (data/aibots/kb there is a copy of kb/*.json). Writes nothing outside tools/fit_test/build.
# Heavy for half a minute: run it with the game server stopped.
# -DepsRoot: the folder with tools/jdk-27*, server/libs and server/game/data/stats/items (a worktree has none) - the project by default.
# The last line: "FIT TEST ALL OK (N)" or "FIT TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('FIT TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('FIT TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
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
$sources += (Join-Path $PSScriptRoot 'FitTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + FitTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'FIT TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$classPath = "$classDir;$libs"
$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.FitTest `"$projectDir`" `"$srcDir`" `"$itemsDir`" 2>&1")
$runCode = $LASTEXITCODE
$lines | Where-Object { ($_ -like '  FAIL *') -or ($_ -like 'FIT TEST*') -or ($_ -match 'Exception|Error|^\s+at ') } | ForEach-Object { Write-Output $_ }
$last = @($lines | Where-Object { $_ -like 'FIT TEST*' }) | Select-Object -Last 1
# The number of checks stands in the verdict line (FitTest prints only the failures); none checked = a failure.
$okCount = if ($last -match 'ALL OK \((\d+)\)') { [int]$Matches[1] } else { 0 }
if (($runCode -eq 0) -and ($last -like 'FIT TEST ALL OK*') -and ($okCount -gt 0)) { exit 0 }
if (-not $last) { Write-Output ('FIT TEST FAILED: no verdict line, code ' + $runCode) }
exit 1
