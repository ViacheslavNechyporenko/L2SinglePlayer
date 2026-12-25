# Healer hand harness (ADR-0117, user 25.12: "Aeldor stands, a Breka Orc Warrior hits it, it only heals itself"): a healer whose only
# attack skill works on the undead hits every other monster by hand. The real skills of server\game\data (only read), players without
# the database, the wiring by the text of the sources.
# Compiles the module (src\aibots) and HealerHandTest.java with JDK 27 against server\libs into tools\healer_hand_test\build. Writes
# nothing outside that folder.
#  -DepsRoot <folder>  where tools\jdk-27* and server\ are (a git worktree has none of its own); the project root by default.
# The last line: "HEALER HAND TEST ALL OK (N)" or "HEALER HAND TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$depsDir = (Resolve-Path $DepsRoot).Path
$jdkDir = Get-ChildItem (Join-Path $depsDir 'tools') -Directory -Filter 'jdk-27*' | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('HEALER HAND TEST FAILED: no tools\jdk-27* in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir.FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
$libDir = Join-Path $depsDir 'server\libs'
if (-not (Test-Path (Join-Path $libDir 'GameServer.jar'))) { Write-Output ('HEALER HAND TEST FAILED: no server\libs\GameServer.jar in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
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
$sources += (Join-Path $PSScriptRoot 'HealerHandTest.java')

Write-Output ('compile: module + HealerHandTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'HEALER HAND TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- HealerHandTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.HealerHandTest `"$workDir`" `"$srcDir`" 2>&1"
$javaCode = $LASTEXITCODE
if ($javaCode -eq 0) { exit 0 }
Write-Output ('HEALER HAND TEST FAILED: code ' + $javaCode)
exit 1
