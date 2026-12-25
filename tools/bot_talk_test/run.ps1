# ADR-0123 harness: the floor of a lot bargain by greed, the bots talk aloud within 300 of each other.
# Compiles the module with JDK 27 into tools\bot_talk_test\build and runs there; no game, no database. Last line: "BOT TALK TEST ALL OK (N)".
# -DepsRoot <folder>: where tools\jdk-27* and server\ are (a git worktree has none); without it - this project.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$jdkDir = Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('BOT TALK TEST: NOT EVALUATED - no tools\jdk-27* in ' + $DepsRoot); exit 1 }
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$libs = Join-Path $DepsRoot 'server\libs\*'
$sources = @(Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName }) + (Join-Path $PSScriptRoot 'BotTalkTest.java')
& (Join-Path $jdkDir.FullName 'bin\javac.exe') -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'BOT TALK TEST FAILED: does not compile'; exit 1 }
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classDir;$libs`" org.l2jmobius.gameserver.aibots.BotTalkTest `"$projectDir`" 2>&1"
exit $LASTEXITCODE
