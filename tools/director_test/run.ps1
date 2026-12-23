# ADR-0097: harness of the director - the door words (AiDirector.door), the one "yes" of a scene (begin / needYes / heard / approved),
# the quick orders of the run of 22.12 on the real kb\powers.json (a buff asked by "nakolduy", the words heard by the voice, the pet), the
# power "signs", the wiring by the text of the sources with corruptions. No server, no network, no model.
# Compiles the module with JDK 27 against server\libs into %TEMP%\l2bot_director_test. Exit code 0 = ALL OK.
param([string[]]$Exclude = @())
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_director_test'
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
$sources = Get-ChildItem (Join-Path $srcDir '*.java') | Where-Object { $Exclude -notcontains $_.Name } | ForEach-Object { $_.FullName }
if ($Exclude.Count -gt 0) { Write-Output ('compile: left out ' + ($Exclude -join ', ')) }
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'

Write-Output ('compile: the module, ' + $sources.Count + ' files')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'DIRECTOR TEST FAILED: the module does not compile'; exit 1 }
Write-Output 'compile: test'
$testSources = Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName }
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" $testSources
if ($LASTEXITCODE -ne 0) { Write-Output 'DIRECTOR TEST FAILED: the test does not compile'; exit 1 }

Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy -Force
$classPath = "$testDir;$modDir;$libs"
Write-Output '--- DirectorTest'
Push-Location $runDir
try
{
	# The KB loader and the catalog messages go to stderr - kept in a file.
	$errLog = Join-Path $tempDir 'director_stderr.log'
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.DirectorTest `"$projectDir`" 2>`"$errLog`""
	$testCode = $LASTEXITCODE
	if ($testCode -ne 0) { Write-Output ('stderr of DirectorTest: ' + $errLog) }
}
finally
{
	Pop-Location
}
if ($testCode -eq 0)
{
	Write-Output 'DIRECTOR TEST: ALL OK'
	exit 0
}
Write-Output ('DIRECTOR TEST FAILED: code ' + $testCode)
exit 1
