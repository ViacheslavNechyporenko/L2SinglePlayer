# ADR-0037 wave A3: harness of the storyteller powers (kb\powers.json, AiPowers, AiPowersCheck; AiPowersBody, AiPowersWorld - compile only).
# Compiles with JDK 27 the whole module (src\aibots\*.java: the service powers of wave B4 call AiPuppet and the current AiCompanion, which
# the built GameServer.jar does not have) against server\libs, then PowersTest, and runs it from a temp
# folder whose data\aibots\kb is a copy of kb\ (the new powers.json included). The journal goes to the temp folder.
# Writes nothing into the project: everything goes to %TEMP%\l2bot_powers_test. Exit code 0 = ALL OK.
param()
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_powers_test'
$modDir = Join-Path $tempDir 'mod'
$testDir = Join-Path $tempDir 'test'
$runDir = Join-Path $tempDir 'run'
$kbCopy = Join-Path $runDir 'data\aibots\kb'
foreach ($dir in @($modDir, $testDir, $runDir))
{
	if (Test-Path $dir) { Remove-Item -Recurse -Force $dir }
}
foreach ($dir in @($modDir, $testDir, $kbCopy))
{
	New-Item -ItemType Directory -Force $dir | Out-Null
}
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$sources = Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName }
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'

Write-Output ('compile: the module, ' + $sources.Count + ' files')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'POWERS TEST FAILED: the module does not compile'; exit 1 }
Write-Output 'compile: test'
$testSources = Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName }
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" $testSources
if ($LASTEXITCODE -ne 0) { Write-Output 'POWERS TEST FAILED: the test does not compile'; exit 1 }

Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy -Force
$classPath = "$testDir;$modDir;$libs"
Write-Output '--- PowersTest'
Push-Location $runDir
try
{
	# The KB loader and the catalog warnings (missing / broken / newer file) go to stderr - kept in a file.
	$errLog = Join-Path $tempDir 'powers_stderr.log'
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.PowersTest `"$projectDir`" 2>`"$errLog`""
	$testCode = $LASTEXITCODE
	if ($testCode -ne 0) { Write-Output ('stderr of PowersTest: ' + $errLog) }
}
finally
{
	Pop-Location
}
if ($testCode -eq 0)
{
	Write-Output 'POWERS TEST: ALL OK'
	exit 0
}
Write-Output ('POWERS TEST FAILED: code ' + $testCode)
exit 1
