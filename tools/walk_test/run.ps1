# Walk harness (owner quiz 11.12, "human walking"): corner cuts, lanes, the fan behind a party leader, the step aside - the pure
# rules of AiMove on the real geodata (server\game\data\geodata), no game, no database, no KB.
# Compiles the module (src\aibots) and WalkTest.java with JDK 27 against server\libs into tools\walk_test\build and runs it.
# The datapack root is an empty folder tools\walk_test\build\dp (no doors, no fences). Writes nothing outside tools\walk_test\build;
# the geodata is only read. The project root goes as the 4th argument: the review sentinels read src\aibots\AiMove.java, AiHunt.java
# and the core's AutoPlayTaskManager.java (L2J_Mobius tree) from it, whatever the current folder. The last line: "WALK TEST ALL OK (N)" or "WALK TEST FAILED (...)". Exit code 0 = all ok, 1 = a failure.
param([string]$Region = '22_22')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\walk_test\build'
$classDir = Join-Path $buildDir 'classes'
$emptyDp = Join-Path $buildDir 'dp'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$geoDir = Join-Path $projectDir 'server\game\data\geodata'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $emptyDp | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'WalkTest.java')

Write-Output ('compile: module + WalkTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'WALK TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output ('--- WalkTest (region ' + $Region + ')')
# stderr of java (the core's log lines) is merged into stdout inside cmd - nothing is swallowed.
cmd /c "`"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.WalkTest `"$geoDir`" `"$emptyDp`" $Region `"$projectDir`" 2>&1"
$runCode = $LASTEXITCODE
if ($runCode -eq 0) { exit 0 }
Write-Output ('WALK TEST FAILED: code ' + $runCode)
exit 1
