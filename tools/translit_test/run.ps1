# Translit reader (09.12, ADR-0038 sections 3, 5): harness of AiTranslit (lines of the owner from the log of 09.12, English lines not
# touched, names and capitalized words kept, Cyrillic / empty / null / digits kept, the switch, 40+ round-trip phrases).
# AiTranslit needs the JDK only: compiles src\aibots\AiTranslit.java alone (not the rest of the module - other work in progress does
# not get in the way) and the test with JDK 27, then runs it. No server, no model, no network.
# Writes nothing into the project: everything goes to %TEMP%\l2bot_translit_test. Exit code 0 = ALL OK.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_translit_test'
$classDir = Join-Path $tempDir 'classes'
$runDir = Join-Path $tempDir 'run'
if (Test-Path $classDir) { Remove-Item -Recurse -Force $classDir }
foreach ($dir in @($classDir, $runDir))
{
	New-Item -ItemType Directory -Force $dir | Out-Null
}
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'

Write-Output 'compile: AiTranslit and the test'
$sources = @((Join-Path $projectDir 'src\aibots\AiTranslit.java')) + @(Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName })
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'TRANSLIT TEST FAILED: does not compile'; exit 1 }

Write-Output '--- TranslitTest'
Push-Location $runDir
try
{
	$errLog = Join-Path $tempDir 'translit_stderr.log'
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classDir`" org.l2jmobius.gameserver.aibots.TranslitTest 2>`"$errLog`""
	$testCode = $LASTEXITCODE
	if ($testCode -ne 0) { Write-Output ('stderr of TranslitTest: ' + $errLog) }
}
finally
{
	Pop-Location
}
if ($testCode -eq 0)
{
	Write-Output 'TRANSLIT TEST: ALL OK'
	exit 0
}
Write-Output ('TRANSLIT TEST FAILED: code ' + $testCode)
exit 1
