# White foe in a party fight (ADR-0142): who the fight goes on with, and the wiring by the text of the sources with spoiled copies.
# Compiles the module (src\aibots) and WhiteFocusTest.java with JDK 27 against server\libs into tools\white_focus_test\build\classes and runs it in
# tools\white_focus_test\build\work. Writes nothing outside tools\white_focus_test\build.
#  -DepsRoot <folder>  where tools\jdk-27* and server\libs are (a git worktree has none of its own); the project root by default.
# The last line: "WHITE FOCUS TEST ALL OK (N)" or "WHITE FOCUS TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$depsDir = (Resolve-Path $DepsRoot).Path
$jdkDir = Get-ChildItem (Join-Path $depsDir 'tools') -Directory -Filter 'jdk-27*' | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('WHITE FOCUS TEST FAILED: no tools\jdk-27* in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir.FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
$libDir = Join-Path $depsDir 'server\libs'
if (-not (Test-Path (Join-Path $libDir 'GameServer.jar'))) { Write-Output ('WHITE FOCUS TEST FAILED: no server\libs\GameServer.jar in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$libs = Join-Path $libDir '*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'WhiteFocusTest.java')

Write-Output ('compile: module + WhiteFocusTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'WHITE FOCUS TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- WhiteFocusTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.WhiteFocusTest `"$srcDir`" 2>&1"
$javaCode = $LASTEXITCODE
if ($javaCode -eq 0) { exit 0 }
Write-Output ('WHITE FOCUS TEST FAILED: code ' + $javaCode)
exit 1
