# ADR-0101 harness (owner quiz 23.12): the guards of a raid boss - the healers first, then the most dangerous by damage, a respawned
# guard at once - and "target held, no hit" (run 22.12 at Breka Warlock Pastu). The pure order on synthetic roles, the raid curse, the
# respawn diff, the "no hit" rule, the roles of real raid guards from the datapack (server\game\data\stats npcs + skills, the effect
# handlers), the wiring by the text of src\aibots with corruptions.
# Compiles the module (a copy of src\aibots) and RaidGuardsTest.java with JDK 27 against server\libs into tools\raid_guards_test\build
# and runs it; no game, no database. Writes nothing outside tools\raid_guards_test\build. Run it with the game server stopped.
# -DepsRoot: the folder with tools\jdk-27*, server\libs and server\game\data (a worktree has none) - the project by default.
# -Exclude: module file names left out of the copy (a parallel unfinished work that does not compile yet); the verdict line then says so.
# The last line: "RAID GUARDS TEST ALL OK (N)" or "RAID GUARDS TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '', [string[]]$Exclude = @())
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('RAID GUARDS TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('RAID GUARDS TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$statsDir = Join-Path $DepsRoot 'server\game\data\stats'
$effectsDir = Join-Path $DepsRoot 'server\game\data\scripts\handlers\skill\effects'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$srcDir = Join-Path $buildDir 'src' # A copy taken at the start: the sources may change during the run.

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $srcDir | Out-Null
Copy-Item (Join-Path $projectDir 'src\aibots\*.java') $srcDir
# powershell -File passes "a.java,b.java" as one string: split it here.
foreach ($name in @($Exclude | ForEach-Object { $_ -split ',' } | Where-Object { $_ }))
{
	$skipped = Join-Path $srcDir $name
	if (Test-Path $skipped) { Remove-Item -Force $skipped; Write-Output ('NOTE: left out of the build: ' + $name) }
}

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'RaidGuardsTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + RaidGuardsTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'RAID GUARDS TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
# stderr of java (the core's log lines) is merged into stdout inside cmd - nothing is swallowed.
$classPath = "$classDir;$libs"
$lines = @(cmd /c "`"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.RaidGuardsTest `"$projectDir`" `"$srcDir`" `"$statsDir`" `"$effectsDir`" 2>&1")
$runCode = $LASTEXITCODE
$lines | Where-Object { ($_ -like '  FAIL *') -or ($_ -like 'RAID GUARDS TEST*') -or ($_ -match 'Exception|Error|^\s+at ') } | ForEach-Object { Write-Output $_ }
$last = @($lines | Where-Object { $_ -like 'RAID GUARDS TEST*' }) | Select-Object -Last 1
# The number of checks stands in the verdict line (the harness prints only the failures); none checked = a failure.
$okCount = if ($last -match 'ALL OK \((\d+)\)') { [int]$Matches[1] } else { 0 }
if (($runCode -eq 0) -and ($last -like 'RAID GUARDS TEST ALL OK*') -and ($okCount -gt 0)) { exit 0 }
if (-not $last) { Write-Output ('RAID GUARDS TEST FAILED: no verdict line, code ' + $runCode) }
exit 1
