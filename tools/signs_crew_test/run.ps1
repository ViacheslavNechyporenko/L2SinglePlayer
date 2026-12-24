# Seven Signs crew harness (ADR-0101, owner 23.12: "the bots gather a pack for the catacombs themselves - from 5, a healer and a tank,
# buffed before the entrance, pulling 1-2 monsters, never into the crowd of a room"). Checks without the game: the readiness of a crew on
# numbers, the seat kept for the missing roles, one dungeon for the spread of levels (the rule of dungeonFit), the reason handed to AiGroup,
# the buffs before the order, the pull rule, the sign-up filters, the clock of a sign, the wiring by the text of the sources and spoiled
# copies of them. No database, no KB, no datapack.
# Compiles the module (src\aibots) and SignsCrewTest.java into tools\signs_crew_test\build\classes and runs it in
# tools\signs_crew_test\build\work. Writes nothing outside tools\signs_crew_test\build. Heavy for half a minute: run it with the
# game server stopped.
# -DepsRoot: the folder with tools\jdk-27* and server\libs (a worktree has none) - the project by default.
# The last line: "SIGNS CREW TEST ALL OK (N)" or "SIGNS CREW TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('SIGNS CREW TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('SIGNS CREW TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$srcDir = Join-Path $buildDir 'src' # A copy taken at the start: the sources may change during the run.

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $srcDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
Copy-Item (Join-Path $projectDir 'src\aibots\*.java') $srcDir

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'SignsCrewTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + SignsCrewTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'SIGNS CREW TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$classPath = "$classDir;$libs"
$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.SignsCrewTest `"$srcDir`" 2>&1")
$runCode = $LASTEXITCODE
$lines | Where-Object { ($_ -like '  FAIL *') -or ($_ -like 'SIGNS CREW TEST*') -or ($_ -match 'Exception|Error') } | ForEach-Object { Write-Output $_ }
$okCount = @($lines | Where-Object { $_ -like '  ok   *' }).Count
$last = @($lines | Where-Object { $_ -like 'SIGNS CREW TEST*' }) | Select-Object -Last 1
if (($runCode -eq 0) -and ($last -like 'SIGNS CREW TEST ALL OK*') -and ($okCount -gt 0)) { exit 0 }
if (-not $last) { Write-Output ('SIGNS CREW TEST FAILED: no verdict line, code ' + $runCode) }
exit 1
