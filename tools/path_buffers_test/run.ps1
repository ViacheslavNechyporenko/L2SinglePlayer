# Path buffers harness (ADR-2020, the memory of a player's server, 30.12). Without the game: what the path search of the core
# (PathFinding / NodeBuffer) keeps in memory - a set of buffers for every thread that ever searched - and what another PathFindBuffers
# line of GeoEngine.ini would change: the same paths or not, how fast, how much memory a thread.
# Compiles PathBuffersTest.java alone (the module is not needed) with JDK 27 against server\libs into tools\path_buffers_test\build and
# runs it on copies of the named geodata regions (build\geo) and on kb\routes.json of this folder. The datapack root is an empty folder
# (no doors, no fences). Writes nothing outside tools\path_buffers_test\build; the geodata is only read. Changes no setting of the
# server: the lines are tried inside the harness only.
# -DepsRoot: the folder with tools\jdk-27* and server\ (a worktree has none) - the project by default.
# -Regions: geodata regions to load; -Searches: path searches behind an obstacle; -Threads: threads that hold their buffers.
# About 3 minutes, one busy core. The last line: "PATH BUFFERS TEST ALL OK (N)" or "PATH BUFFERS TEST FAILED ...". Exit code 0 / 1.
param([string]$DepsRoot = '', [string]$Regions = '18_19,19_21,20_18,21_16,22_19,22_22,23_22,24_18', [int]$Searches = 12000, [int]$Threads = 20)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('PATH BUFFERS TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('PATH BUFFERS TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$geoSource = Join-Path $DepsRoot 'server\game\data\geodata'
$routesFile = Join-Path $projectDir 'kb\routes.json'
if (-not (Test-Path $routesFile)) { Write-Output 'PATH BUFFERS TEST FAILED: no kb\routes.json'; exit 1 }
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$geoDir = Join-Path $buildDir 'geo'
$emptyDp = Join-Path $buildDir 'dp'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $geoDir | Out-Null
New-Item -ItemType Directory -Force $emptyDp | Out-Null
foreach ($region in @($Regions -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ })) {
  $regionFile = Join-Path $geoSource ($region + '.l2j')
  if (-not (Test-Path $regionFile)) { Write-Output ('PATH BUFFERS TEST FAILED: no geodata region ' + $region + ' in ' + $geoSource); exit 1 }
  Copy-Item $regionFile $geoDir
}

Write-Output 'compile: PathBuffersTest'
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs (Join-Path $PSScriptRoot 'PathBuffersTest.java')
if ($LASTEXITCODE -ne 0) { Write-Output 'PATH BUFFERS TEST FAILED: does not compile'; exit 1 }

# The collector of the server (java.cfg of the core). stderr of java (the core's log lines) is merged into stdout inside cmd.
$classPath = "$classDir;$libs"
$lines = @(cmd /c "`"$javaExe`" -XX:+UseZGC -Xmx3g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.geoengine.pathfinding.PathBuffersTest `"$geoDir`" `"$emptyDp`" `"$routesFile`" $Searches $Threads 2>&1")
$runCode = $LASTEXITCODE
$lines | Where-Object { $_ -match '^\s+(ok|FAIL|info)\s|^checks:' } | ForEach-Object { Write-Output $_ }
$okCount = @($lines | Where-Object { $_ -like '  ok   *' }).Count
$badCount = @($lines | Where-Object { $_ -like '  FAIL *' }).Count
if (($runCode -eq 0) -and ($badCount -eq 0) -and ($okCount -gt 0)) { Write-Output ('PATH BUFFERS TEST ALL OK (' + $okCount + ')'); exit 0 }
if ($okCount + $badCount -eq 0) { $lines | Select-Object -Last 20 | ForEach-Object { Write-Output $_ } }
Write-Output ('PATH BUFFERS TEST FAILED (code ' + $runCode + ', ' + $badCount + ' failed, ' + $okCount + ' ok)')
exit 1
