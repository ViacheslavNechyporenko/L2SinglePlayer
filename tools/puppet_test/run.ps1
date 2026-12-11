# Animated NPCs (ADR-0037, section 9): harness of AiPuppet / AiPuppetTalk - the commands by word roots, the names by consonants,
# the limit per owner, the watch rules, the ready lines by kind, the prompt, the status JSON; the guard of the core version by the
# text of the core sources (the parents of the brains, the places where the core goes round the AI); the text of AiPuppet.java.
# Compiles the module (src\aibots) with JDK 27 against server\libs into a temp folder, then the test, and runs it.
# -Exclude: file names of src\aibots left out of the compile (a file of another work in progress that does not compile yet).
# Reads the core sources (L2J_Mobius tree), writes nothing into the project: everything goes to %TEMP%\l2bot_puppet_test.
# Exit code 0 = ALL OK.
param([string[]]$Exclude = @())
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_puppet_test'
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
$coreDir = Join-Path $projectDir 'L2J_Mobius\L2J_Mobius_CT_0_Interlude\java\org\l2jmobius\gameserver'
$sources = Get-ChildItem (Join-Path $srcDir '*.java') | Where-Object { $Exclude -notcontains $_.Name } | ForEach-Object { $_.FullName }
if ($Exclude.Count -gt 0) { Write-Output ('compile: left out ' + ($Exclude -join ', ')) }
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'

Write-Output 'compile: module'
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'PUPPET TEST FAILED: module does not compile'; exit 1 }
Write-Output 'compile: test'
$testSources = Get-ChildItem (Join-Path $PSScriptRoot '*.java') | ForEach-Object { $_.FullName }
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" $testSources
if ($LASTEXITCODE -ne 0) { Write-Output 'PUPPET TEST FAILED: test does not compile'; exit 1 }

$classPath = "$testDir;$modDir;$libs"
Write-Output '--- PuppetTest'
Push-Location $runDir
try
{
	$errLog = Join-Path $tempDir 'puppet_stderr.log'
	cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.PuppetTest `"$srcDir`" `"$coreDir`" 2>`"$errLog`""
	$testCode = $LASTEXITCODE
	if ($testCode -ne 0) { Write-Output ('stderr of PuppetTest: ' + $errLog) }
}
finally
{
	Pop-Location
}
if ($testCode -eq 0)
{
	Write-Output 'PUPPET TEST: ALL OK'
	exit 0
}
Write-Output ('PUPPET TEST FAILED: code ' + $testCode)
exit 1
