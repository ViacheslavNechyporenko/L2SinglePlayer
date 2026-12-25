# Hunt skills harness (ADR-0132, user 26.12: the damage dealers do too many needless actions): fighters only strike, mages cast the main
# nuke, the over-hit blow is kept for the end, one finisher a party. The real skills of server\game\data (only read) and the class lists of
# kb, a Player without the database, the pure rules, a fight on numbers, the wiring by the text of the sources with spoiled copies.
# Compiles the module (src\aibots) and HuntSkillsTest.java with JDK 27 against server\libs into tools\hunt_skills_test\build. Writes
# nothing outside that folder.
#  -DepsRoot <folder>  where tools\jdk-27* and server\ are (a git worktree has none of its own); the project root by default.
# The last line: "HUNT SKILLS TEST ALL OK (N)" or "HUNT SKILLS TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$depsDir = (Resolve-Path $DepsRoot).Path
$jdkDir = Get-ChildItem (Join-Path $depsDir 'tools') -Directory -Filter 'jdk-27*' | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('HUNT SKILLS TEST FAILED: no tools\jdk-27* in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir.FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
$libDir = Join-Path $depsDir 'server\libs'
if (-not (Test-Path (Join-Path $libDir 'GameServer.jar'))) { Write-Output ('HUNT SKILLS TEST FAILED: no server\libs\GameServer.jar in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$libs = Join-Path $libDir '*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$gameDir = Join-Path $depsDir 'server\game'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$statsCopy = Join-Path $workDir 'data\stats'
New-Item -ItemType Directory -Force $statsCopy | Out-Null
# The core reads these from the working folder: copies.
Copy-Item (Join-Path $gameDir 'data\xsd') (Join-Path $workDir 'data') -Recurse
Copy-Item (Join-Path $gameDir 'data\stats\players') $statsCopy -Recurse
Copy-Item (Join-Path $gameDir 'data\stats\skills') $statsCopy -Recurse
Copy-Item (Join-Path $gameDir 'data\stats\*.xml') $statsCopy
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'HuntSkillsTest.java')

Write-Output ('compile: module + HuntSkillsTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'HUNT SKILLS TEST FAILED: does not compile'; exit 1 }

# The effect handlers of the datapack: without them a skill has no effects.
$scriptDir = Join-Path $gameDir 'data\scripts'
$effects = @(Join-Path $scriptDir 'handlers\EffectMasterHandler.java') + @(Get-ChildItem (Join-Path $scriptDir 'handlers\skill\effects\*.java') | ForEach-Object { $_.FullName })
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp "$classDir;$libs" $effects
if ($LASTEXITCODE -ne 0) { Write-Output 'HUNT SKILLS TEST FAILED: the effect handlers do not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- HuntSkillsTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.HuntSkillsTest `"$workDir`" `"$srcDir`" 2>&1"
$javaCode = $LASTEXITCODE
if ($javaCode -eq 0) { exit 0 }
Write-Output ('HUNT SKILLS TEST FAILED: code ' + $javaCode)
exit 1
