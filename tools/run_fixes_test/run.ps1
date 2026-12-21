# Fixes of the run of 16.12 (ADR-0075): the legends go in turn and in portions, the summon of a player is its owner's kill, the random
# weight of a clan speaker is drawn once before the sorting.
# Checks the pure rules on their own clock (a round of 433 bots with one that always fails, the pause of a failed request, the portion of
# chapters under the limit of characters, only the pressed chapters leave, the sorting of 200 bots thousands of times, who is named as
# the killer) and the wiring by the source text, with spoiled copies that must fail. No game, no database, no KB, no model.
# Compiles the module and RunFixesTest.java with JDK 27 into tools\run_fixes_test\build and runs it from build\work (an empty folder).
# Writes nothing outside tools\run_fixes_test\build.
#   -DepsRoot <folder>  where tools\jdk-27* and server\libs are (default: this project; a git worktree has neither).
#   -Snapshot           compile the module of the HEAD commit with the working copies of the four files of these fixes laid over it
#                       (the other files of the working tree may be half-edited by somebody else). Only reads git.
# The last line: "RUN FIXES TEST ALL OK (N)" or "RUN FIXES TEST FAILED n of N". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '', [switch]$Snapshot)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($DepsRoot -eq '') { $DepsRoot = $projectDir }
$DepsRoot = (Resolve-Path -LiteralPath $DepsRoot).Path
$jdkDir = Get-ChildItem -Path (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Sort-Object Name | Select-Object -Last 1
if ($null -eq $jdkDir) { Write-Output ('RUN FIXES TEST FAILED: no tools\jdk-27* in ' + $DepsRoot); exit 1 }
$javacExe = Join-Path $jdkDir.FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir.FullName 'bin\java.exe'
$libDir = Join-Path $DepsRoot 'server\libs'
if (-not (Test-Path -LiteralPath $libDir)) { Write-Output ('RUN FIXES TEST FAILED: no ' + $libDir); exit 1 }
$libs = Join-Path $libDir '*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path -LiteralPath $buildDir) { Remove-Item -LiteralPath $buildDir -Recurse -Force }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
if ($Snapshot)
{
	$snapZip = Join-Path $buildDir 'head.zip'
	$snapDir = Join-Path $buildDir 'head'
	& git -C $projectDir archive --format=zip -o $snapZip HEAD src/aibots
	if ($LASTEXITCODE -ne 0) { Write-Output 'RUN FIXES TEST FAILED: git archive'; exit 1 }
	Expand-Archive -LiteralPath $snapZip -DestinationPath $snapDir
	foreach ($ownFile in @('AiBotManager.java', 'AiLife.java', 'AiChronicle.java', 'AiPersona.java', 'AiClanTalk.java'))
	{
		Copy-Item -LiteralPath (Join-Path $srcDir $ownFile) -Destination (Join-Path $snapDir 'src\aibots') -Force
	}
	$srcDir = Join-Path $snapDir 'src\aibots'
}
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'RunFixesTest.java')

Write-Output ('compile: module + RunFixesTest (' + $sources.Count + ' files' + $(if ($Snapshot) { ', HEAD + 4 working copies' } else { '' }) + ')')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'RUN FIXES TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Push-Location $workDir
try
{
	# stderr of java (the module's log warnings) is merged into stdout inside cmd - nothing is swallowed.
	cmd /c "`"$javaExe`" -Xmx512m -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.RunFixesTest `"$srcDir`" 2>&1"
	$runCode = $LASTEXITCODE
}
finally
{
	Pop-Location
}
if ($runCode -eq 0) { exit 0 }
if ($runCode -ne 1) { Write-Output ('RUN FIXES TEST FAILED: code ' + $runCode) }
exit 1
