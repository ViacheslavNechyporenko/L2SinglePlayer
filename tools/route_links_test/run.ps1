# Route links harness (owner quiz 11.12c): the journey planner's NPC entrances (AiJourney Kind.ENTER) - the built-in Seven Signs
# dungeon links, ENTER as the terminal leg, the conditions, kb\route_links.json over the built-in links and its format, an ENTER leg
# without a doorman. No game, no database, no geodata, no KB: a synthetic road graph.
# Compiles the module (src\aibots) and RouteLinksTest.java with JDK 27 against server\libs into tools\route_links_test\build\classes
# and runs it from tools\route_links_test\build\work (an empty folder: the module's relative data paths point there). Writes nothing
# outside tools\route_links_test\build; kb\route_links.json is only read. The last line: "ROUTE LINKS TEST ALL OK, N" or
# "ROUTE LINKS TEST FAILED: ...". Exit code 0 = all ok, 1 = a failure.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\route_links_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'RouteLinksTest.java')

Write-Output ('compile: module + RouteLinksTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'ROUTE LINKS TEST FAILED: does not compile'; exit 1 }

$classPath = "$classDir;$libs"
Write-Output '--- RouteLinksTest'
Push-Location $workDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.RouteLinksTest `"$projectDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
Write-Output ('ROUTE LINKS TEST FAILED: code ' + $runCode)
exit 1
