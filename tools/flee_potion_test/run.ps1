# ADR-0121 harness: a bot drinks an HP potion with the autoplay off (AiReflex.potionOnFoot) - the rule, the wiring, a real AiBot with a real Player.
# Compiles the module and the core's effect / item handlers (server\game\data\scripts, only read) with JDK 27 into
# tools\flee_potion_test\build and runs there; no game, no database. Last line: "FLEE POTION TEST ALL OK (N)".
# -DepsRoot <folder>: where tools\jdk-27* and server\ are (a git worktree has none); without it - this project.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$jdkDir = Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('FLEE POTION TEST: NOT EVALUATED - no tools\jdk-27* in ' + $DepsRoot); exit 1 }
$gameDir = Join-Path $DepsRoot 'server\game'
$handlers = Join-Path $gameDir 'data\scripts\handlers'
if (-not (Test-Path $handlers)) { Write-Output ('FLEE POTION TEST: NOT EVALUATED - no ' + $handlers); exit 1 }
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir, $workDir | Out-Null
# The core reads some files from the current folder: the player tables and the schemas are copied (items and skills are read in place).
$statsDir = Join-Path $workDir 'data\stats'
New-Item -ItemType Directory -Force $statsDir | Out-Null
Copy-Item (Join-Path $gameDir 'data\stats\*.xml') $statsDir
Copy-Item -Recurse (Join-Path $gameDir 'data\stats\players') $statsDir
Copy-Item -Recurse (Join-Path $gameDir 'data\xsd') (Join-Path $workDir 'data')
$libs = Join-Path $DepsRoot 'server\libs\*'
$sources = @(Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName }) + (Join-Path $PSScriptRoot 'FleePotionTest.java')
$sources += @(Get-ChildItem (Join-Path $handlers 'skill\effects\*.java') | ForEach-Object { $_.FullName })
$sources += @('EffectMasterHandler.java', 'skill\targets\Self.java', 'items\ItemSkills.java', 'items\ItemSkillsTemplate.java') | ForEach-Object { Join-Path $handlers $_ }
# The list of the sources goes by a file: with the module's new files the command line is longer than Windows takes.
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))
& (Join-Path $jdkDir.FullName 'bin\javac.exe') -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'FLEE POTION TEST FAILED: does not compile'; exit 1 }
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classDir;$libs`" org.l2jmobius.gameserver.aibots.FleePotionTest `"$projectDir`" `"$gameDir`" 2>stderr.log"
$runCode = $LASTEXITCODE
# The core's own noise without a database goes to stderr - kept in a file.
if ($runCode -ne 0) { Write-Output ('stderr: ' + (Join-Path $workDir 'stderr.log')) }
exit $runCode
