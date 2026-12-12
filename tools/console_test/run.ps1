# ADR-0037: harness of the settings page "AI and companions" - AiConsole (the paths /api/ai/*, "GET - only the state", the key never in
# the state, the white list of life.ini keys) and the page files (ai.html, ai.js, ai.css, the link in index.html) by their text.
# Compiles the module (src\aibots) with JDK 27 against server\libs into a temp folder, then the test, and runs it in an empty temp folder
# (data\aibots and log\aibots are written there) with -Daibots.vault=<temp folder> (real DPAPI, never the owner's key).
# -Exclude: file names of src\aibots left out of the compile (a file of another work in progress that does not compile yet).
# Writes nothing into the project: everything goes to %TEMP%\l2bot_console_test. Exit code 0 = ALL OK, 1 = failed.
param([string[]]$Exclude = @())
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_console_test'
$modDir = Join-Path $tempDir 'mod'
$testDir = Join-Path $tempDir 'test'
$runDir = Join-Path $tempDir 'run'
$vaultDir = Join-Path $tempDir 'vault'
foreach ($dir in @($modDir, $testDir, $runDir, $vaultDir))
{
	if (Test-Path $dir) { Remove-Item -Recurse -Force $dir }
}
foreach ($dir in @($modDir, $testDir, $runDir, $vaultDir))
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
if ($LASTEXITCODE -ne 0) { Write-Output 'CONSOLE TEST FAILED: module does not compile'; exit 1 }
Write-Output 'compile: test'
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" (Join-Path $PSScriptRoot 'ConsoleTest.java')
if ($LASTEXITCODE -ne 0) { Write-Output 'CONSOLE TEST FAILED: test does not compile'; exit 1 }

$classPath = "$testDir;$modDir;$libs"
Write-Output '--- ConsoleTest'
$errLog = Join-Path $tempDir 'console_stderr.log'
Push-Location $runDir
try
{
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 `"-Daibots.vault=$vaultDir`" -cp `"$classPath`" org.l2jmobius.gameserver.aibots.ConsoleTest `"$srcDir`" 2>`"$errLog`""
	$testCode = $LASTEXITCODE
	if ($testCode -ne 0) { Write-Output ('stderr of ConsoleTest: ' + $errLog) }
}
finally
{
	Pop-Location
}
if ($testCode -eq 0)
{
	Write-Output 'CONSOLE TEST: ALL OK'
	exit 0
}
Write-Output ('CONSOLE TEST FAILED: code ' + $testCode)
exit 1
