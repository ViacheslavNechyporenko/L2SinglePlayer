# ADR-0095: the cloud agent - guides of quests and tactics of raids (AiAgentGuides), the reading of the sources (AiAgentFiles), the rules of the raid commander
# (AiAgentRaid), the rights of the commands, the wiring by the texts of the sources. No game, no database, no cloud: nothing here opens a connection.
# Compiles the module (src\aibots) and AgentTest.java with JDK 27 into tools\agent_test\build; writes nothing outside it.
# The last line: "AGENT TEST ALL OK, N" or "AGENT TEST FAILED: ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\agent_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$kbWork = Join-Path $workDir 'data\aibots\kb'
New-Item -ItemType Directory -Force $kbWork | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbWork
New-Item -ItemType Directory -Force (Join-Path $workDir 'data\scripts\quests') | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'AgentTest.java')

Write-Output ('compile: module + AgentTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'AGENT TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- AgentTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.AgentTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('AGENT TEST FAILED: code ' + $runCode)
exit 1
