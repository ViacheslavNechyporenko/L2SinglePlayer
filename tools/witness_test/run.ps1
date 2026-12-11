# Companion witnesses and elders (09.12, ADR-0037 section 10): harness of AiWitness (who is a witness, the limits on a fake clock, the
# texts of the memory, the rumor and the line) and of the elders in AiWeb (eldersQuery, names out of the query, the 10-minute cache of
# at most 50 answers, the waiting lines). No server, no network, no model.
# Compiles the module (src\aibots) with JDK 27 against server\libs into a temp folder, then the test, and runs it.
# -Exclude: file names of src\aibots left out of the compile (a file of another work in progress that does not compile yet).
# -OwnOnly: compile only AiWitness.java and AiWeb.java against server\libs (the rest of the module - the classes of the last build in
# GameServer.jar), when the whole module does not compile because of another work in progress.
# Writes nothing into the project: everything goes to %TEMP%\l2bot_witness_test. Exit code 0 = ALL OK.
param([string[]]$Exclude = @(), [switch]$OwnOnly)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_witness_test'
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

if ($OwnOnly)
{
	Write-Output 'compile: AiWitness and AiWeb only (the rest from server\libs)'
	$ownSources = @((Join-Path $srcDir 'AiWitness.java'), (Join-Path $srcDir 'AiWeb.java'))
	& $javacExe -proc:none -nowarn -implicit:none -encoding UTF-8 -d $modDir -cp $libs $ownSources
}
else
{
	Write-Output 'compile: module'
	& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $sources
}
if ($LASTEXITCODE -ne 0) { Write-Output 'WITNESS TEST FAILED: module does not compile'; exit 1 }
Write-Output 'compile: test'
$testSources = Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName }
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" $testSources
if ($LASTEXITCODE -ne 0) { Write-Output 'WITNESS TEST FAILED: test does not compile'; exit 1 }

$classPath = "$testDir;$modDir;$libs"
Write-Output '--- WitnessTest'
Push-Location $runDir
try
{
	$errLog = Join-Path $tempDir 'witness_stderr.log'
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.WitnessTest 2>`"$errLog`""
	$testCode = $LASTEXITCODE
	if ($testCode -ne 0) { Write-Output ('stderr of WitnessTest: ' + $errLog) }
}
finally
{
	Pop-Location
}
if ($testCode -eq 0)
{
	Write-Output 'WITNESS TEST: ALL OK'
	exit 0
}
Write-Output ('WITNESS TEST FAILED: code ' + $testCode)
exit 1
