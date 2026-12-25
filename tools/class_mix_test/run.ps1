# Class mix and spoil rule harness (ADR-0108, owner quiz 24.12). Checks without the game:
# ClassMixTest - the shares of the ten class groups (life.ini Mix*), the choice of the next bots by the deficit, the lines of //aibot mix,
# the wiring in AiBotManager by the text of the sources, with spoiled copies that must fail;
# SpoilRuleTest - "Spoil and Sweeper only for the dwarves": the pure decision (all 16 cases) and the wiring by the text of the sources.
# Compiles the module (src\aibots) and both tests into tools\class_mix_test\build\classes and runs them in tools\class_mix_test\build\work.
# Writes nothing outside tools\class_mix_test\build. Heavy for half a minute: run it with the game server stopped.
# -DepsRoot: the folder with tools\jdk-27* and server\libs (a worktree has none) - the project by default.
# The last lines: "CLASS MIX TEST ALL OK (N)" and "SPOIL RULE TEST ALL OK (N)", or "... FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('CLASS MIX TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('CLASS MIX TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$srcDir = Join-Path $buildDir 'src' # A copy taken at the start: the sources may change during the run.

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $srcDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
Copy-Item (Join-Path $projectDir 'src\aibots\*.java') $srcDir

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'ClassMixTest.java')
$sources += (Join-Path $PSScriptRoot 'SpoilRuleTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + ClassMixTest + SpoilRuleTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'CLASS MIX TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
# Each test in the empty working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$classPath = "$classDir;$libs"
$failedTests = 0
foreach ($test in @(@('ClassMixTest', 'CLASS MIX TEST'), @('SpoilRuleTest', 'SPOIL RULE TEST')))
{
	$verdict = $test[1]
	$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx512m -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.$($test[0]) `"$srcDir`" 2>&1")
	$runCode = $LASTEXITCODE
	$lines | Where-Object { ($_ -like '  FAIL *') -or ($_ -like '     *') -or ($_ -like "$verdict*") -or ($_ -match 'Exception|Error') } | ForEach-Object { Write-Output $_ }
	$okCount = @($lines | Where-Object { $_ -like '  ok   *' }).Count
	$last = @($lines | Where-Object { $_ -like "$verdict*" }) | Select-Object -Last 1
	if (($runCode -ne 0) -or ($last -notlike "$verdict ALL OK*") -or ($okCount -eq 0))
	{
		$failedTests++
		if (-not $last) { Write-Output ("$verdict FAILED: no verdict line, code " + $runCode) }
	}
}
if ($failedTests -eq 0) { exit 0 }
exit 1
