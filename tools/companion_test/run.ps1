# Companions (09.12, ADR-0036; ADR-0037 wave 0): harness of AiCompanion / AiCompanionState / AiCompanionService / AiCompanionCall -
# the code phrases (service and modes), the state file format 2 (moving format 1, the copy .v1-, newer format, broken, read error),
# many companions (limit, release one / all, gifted, the hunt order), the modes (powers in memory, cloud in the file), the pure rules
# of coming to the call, "free = neutral" of the hooks, and the static check that the other files of the module call the companion
# files only through the hooks. Owner 10.12: CompanionFollowTest (called by CompanionTest) - the fan behind the owner, a new point only
# when needed, the pace of the owner, the jump spots apart.
# Compiles the module (src\aibots) with JDK 27 against server\libs into a temp folder, then the test, and runs it.
# -Exclude: file names of src\aibots left out of the compile (a file of another work in progress that does not compile yet).
# Writes nothing into the project: everything goes to %TEMP%\l2bot_companion_test. Exit code 0 = ALL OK.
param([string[]]$Exclude = @())
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_companion_test'
$modDir = Join-Path $tempDir 'mod'
$testDir = Join-Path $tempDir 'test'
$runDir = Join-Path $tempDir 'run'
foreach ($dir in @($modDir, $testDir))
{
	if (Test-Path $dir) { Remove-Item -Recurse -Force $dir }
}
foreach ($dir in @($modDir, $testDir, $runDir))
{
	New-Item -ItemType Directory -Force $dir | Out-Null
}
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$sources = Get-ChildItem (Join-Path $srcDir '*.java') | Where-Object { $Exclude -notcontains $_.Name } | ForEach-Object { $_.FullName }
if ($Exclude.Count -gt 0) { Write-Output ('compile: left out ' + ($Exclude -join ', ')) }
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'

Write-Output 'compile: module'
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'COMPANION TEST FAILED: module does not compile'; exit 1 }
Write-Output 'compile: test'
$testSources = Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName }
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" $testSources
if ($LASTEXITCODE -ne 0) { Write-Output 'COMPANION TEST FAILED: test does not compile'; exit 1 }

$classPath = "$testDir;$modDir;$libs"
Write-Output '--- CompanionTest'
Push-Location $runDir
try
{
	# The state file warnings (broken file, newer format) go to stderr - kept in a file.
	$errLog = Join-Path $tempDir 'companion_stderr.log'
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.CompanionTest `"$srcDir`" `"$runDir`" 2>`"$errLog`""
	$testCode = $LASTEXITCODE
	if ($testCode -ne 0) { Write-Output ('stderr of CompanionTest: ' + $errLog) }
}
finally
{
	Pop-Location
}
if ($testCode -eq 0)
{
	Write-Output 'COMPANION TEST: ALL OK'
	exit 0
}
Write-Output ('COMPANION TEST FAILED: code ' + $testCode)
exit 1
