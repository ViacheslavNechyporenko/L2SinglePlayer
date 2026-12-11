# Companion tempers (09.12, ADR-0038 sections 3 and 5): harness of AiTemper on the real kb\tempers.json (the library, the epic temper,
# the swearing switch, pick / forget / forgetOwner, the prompt block, broken and missing files). No server, no network, no model.
# Compiles the module (src\aibots) with JDK 27 against server\libs into a temp folder, then the test, and runs it.
# -Exclude: file names of src\aibots left out of the compile (a file of another work in progress that does not compile yet).
# -OwnOnly: compile only AiTemper.java against server\libs (the rest of the module - the classes of the last build in GameServer.jar),
# when the whole module does not compile because of another work in progress.
# Writes nothing into the project: everything goes to %TEMP%\l2bot_temper_test. Exit code 0 = ALL OK.
param([string[]]$Exclude = @(), [switch]$OwnOnly)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_temper_test'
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
	Write-Output 'compile: AiTemper only (the rest from server\libs)'
	$ownSources = @((Join-Path $srcDir 'AiTemper.java'))
	& $javacExe -proc:none -nowarn -implicit:none -encoding UTF-8 -d $modDir -cp $libs $ownSources
}
else
{
	Write-Output 'compile: module'
	& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $sources
}
if ($LASTEXITCODE -ne 0) { Write-Output 'TEMPER TEST FAILED: module does not compile'; exit 1 }
Write-Output 'compile: test'
$testSources = Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName }
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" $testSources
if ($LASTEXITCODE -ne 0) { Write-Output 'TEMPER TEST FAILED: test does not compile'; exit 1 }

$classPath = "$testDir;$modDir;$libs"
Write-Output '--- TemperTest'
Push-Location $runDir
try
{
	$errLog = Join-Path $tempDir 'temper_stderr.log'
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.TemperTest `"$projectDir`" 2>`"$errLog`""
	$testCode = $LASTEXITCODE
	if ($testCode -ne 0) { Write-Output ('stderr of TemperTest: ' + $errLog) }
}
finally
{
	Pop-Location
}
if ($testCode -eq 0)
{
	Write-Output 'TEMPER TEST: ALL OK'
	exit 0
}
Write-Output ('TEMPER TEST FAILED: code ' + $testCode)
exit 1
