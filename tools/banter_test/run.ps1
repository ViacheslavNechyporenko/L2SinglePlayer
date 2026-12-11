# Banter of the companions (ADR-0038, section 3): harness of AiBanter / AiBanterTalk - the schedule on a fake clock, the silence of the
# owner, who may speak, the third speaker, the strict reading of the answer, the cancel by the owner's line, the quarrel by the tempers,
# the owner's request in words, the memory limit of an ordinary bot, the prompt; the family by the text of the sources (only AiBanter is
# called outside, every file <= 800 lines). No server, no network, no model.
# Compiles the module (src\aibots) with JDK 27 against server\libs into a temp folder, then the test, and runs it.
# -Exclude: file names of src\aibots left out of the compile (a file of another work in progress that does not compile yet).
# Writes nothing into the project: everything goes to %TEMP%\l2bot_banter_test. Exit code 0 = ALL OK.
param([string[]]$Exclude = @())
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_banter_test'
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
if ($LASTEXITCODE -ne 0) { Write-Output 'BANTER TEST FAILED: module does not compile'; exit 1 }
Write-Output 'compile: test'
$testSources = Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName }
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" $testSources
if ($LASTEXITCODE -ne 0) { Write-Output 'BANTER TEST FAILED: test does not compile'; exit 1 }

$classPath = "$testDir;$modDir;$libs"
Write-Output '--- BanterTest'
Push-Location $runDir
try
{
	$errLog = Join-Path $tempDir 'banter_stderr.log'
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.BanterTest `"$srcDir`" 2>`"$errLog`""
	$testCode = $LASTEXITCODE
	if ($testCode -ne 0) { Write-Output ('stderr of BanterTest: ' + $errLog) }
}
finally
{
	Pop-Location
}
if ($testCode -eq 0)
{
	Write-Output 'BANTER TEST: ALL OK'
	exit 0
}
Write-Output ('BANTER TEST FAILED: code ' + $testCode)
exit 1
