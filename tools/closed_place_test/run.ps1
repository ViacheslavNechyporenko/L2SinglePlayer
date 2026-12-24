# ADR-0091: the way out of a closed place (AiClosedPlace) - pure rules on the real kb files: the Oracles' halls, the dungeons, no town and
# no hunting zone of the surface inside one; the memo of the travel reserve equals the count. No game, no database, no geodata.
# Compiles the module (src\aibots) and ClosedPlaceTest.java with JDK 27 into tools\closed_place_test\build; writes nothing outside it.
# The last line: "CLOSED PLACE TEST ALL OK, N" or "CLOSED PLACE TEST FAILED: ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\closed_place_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
$kbWork = Join-Path $workDir 'data\aibots\kb'
New-Item -ItemType Directory -Force $kbWork | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbWork
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'ClosedPlaceTest.java')

Write-Output ('compile: module + ClosedPlaceTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'CLOSED PLACE TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- ClosedPlaceTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.ClosedPlaceTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('CLOSED PLACE TEST FAILED: code ' + $runCode)
exit 1
