# Path queue harness (ADR-0136): the queue of the geodata paths does not jam - a request nobody waits for is never searched, a search that
# has begun is waited for, a failed way round monsters is remembered for a minute. The real AiPath on one region of
# server\game\data\geodata (only read), a jam on numbers, the wiring by the text of the sources with spoiled copies. No game, no database.
# Compiles the module (src\aibots) and PathQueueTest.java with JDK 27 against server\libs into tools\path_queue_test\build. Writes nothing
# outside that folder.
#  -DepsRoot <folder>  where tools\jdk-27* and server\ are (a git worktree has none of its own); the project root by default.
# The last line: "PATH QUEUE TEST ALL OK (N)" or "PATH QUEUE TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '', [string]$Region = '22_22')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$depsDir = (Resolve-Path $DepsRoot).Path
$jdkDir = Get-ChildItem (Join-Path $depsDir 'tools') -Directory -Filter 'jdk-27*' | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if ($null -eq $jdkDir) { Write-Output ('PATH QUEUE TEST FAILED: no tools\jdk-27* in ' + $depsDir + ' (give -DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir.FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
$libs = Join-Path $depsDir 'server\libs\*'
$geoDir = Join-Path $depsDir 'server\game\data\geodata'
if (-not (Test-Path (Join-Path $geoDir ($Region + '.l2j')))) { Write-Output ('PATH QUEUE TEST FAILED: no geodata ' + $Region + '.l2j in ' + $geoDir); exit 1 }
$srcDir = Join-Path $projectDir 'src\aibots'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$emptyDp = Join-Path $buildDir 'dp'
if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $emptyDp | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'PathQueueTest.java')
Write-Output ('compile: module + PathQueueTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'PATH QUEUE TEST FAILED: does not compile'; exit 1 }
# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
cmd /c "`"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classDir;$libs`" org.l2jmobius.gameserver.aibots.PathQueueTest `"$geoDir`" `"$emptyDp`" $Region `"$srcDir`" 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -eq 0) { exit 0 }
Write-Output ('PATH QUEUE TEST FAILED: code ' + $runCode)
exit 1
