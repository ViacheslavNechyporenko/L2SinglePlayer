# Crystallization harness (ADR-0101, owner quiz 23.12: the bots break into crystals only the Low gear of its grade; orders to a
# crystallizer bot - by the bots and by a live player in two trades with a record). Checks without the game: the generator
# kb\tools\gen_gear_tier.py on the real knowledge base (Low / Mid / Top of every grade, the class table never Low, the hand corrections),
# the one rule of AiCrystal (Top / Mid / enchanted / never / always_low), the owner's config data\aibots\crystals.json, the words of an
# order and the lines that are not one, the record data\aibots\crystal_orders.json through a restart, the wiring by the text of the
# sources with spoils.
# Runs the generator (Python 3) into tools/crystal_test/build/gen, compiles the module (src/aibots) and CrystalTest.java into
# tools/crystal_test/build/classes and runs it in tools/crystal_test/build/work. Writes nothing outside tools/crystal_test/build.
# Heavy for half a minute: run it with the game server stopped.
# -DepsRoot: the folder with tools/jdk-27* and server/libs (a worktree has none) - the project by default.
# The last line: "CRYSTAL TEST ALL OK (N)" or "CRYSTAL TEST FAILED ...". Exit code 0 = all ok, 1 = a failure.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkDir = @(Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') })
if ($jdkDir.Count -eq 0) { Write-Output ('CRYSTAL TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$javacExe = Join-Path $jdkDir[0].FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkDir[0].FullName 'bin\java.exe'
if (-not (Test-Path (Join-Path $DepsRoot 'server\libs\GameServer.jar'))) { Write-Output ('CRYSTAL TEST FAILED: no server\libs\GameServer.jar in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
$pythonCmd = Get-Command python -ErrorAction SilentlyContinue
if (-not $pythonCmd) { Write-Output 'CRYSTAL TEST FAILED: no python in PATH (the generator kb\tools\gen_gear_tier.py)'; exit 1 }
$libs = Join-Path $DepsRoot 'server\libs\*'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$genDir = Join-Path $buildDir 'gen'
$srcDir = Join-Path $buildDir 'src' # A copy taken at the start: the sources may change during the run.

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $srcDir | Out-Null
New-Item -ItemType Directory -Force $workDir | Out-Null
New-Item -ItemType Directory -Force (Join-Path $genDir 'plain') | Out-Null
New-Item -ItemType Directory -Force (Join-Path $genDir 'over') | Out-Null
Copy-Item (Join-Path $projectDir 'src\aibots\*.java') $srcDir

# The generator twice: with the project's corrections (the result must equal kb\gear_tier.json) and with a test file of corrections.
$generator = Join-Path $projectDir 'kb\tools\gen_gear_tier.py'
$kbDir = Join-Path $projectDir 'kb'
$overrideFile = Join-Path $genDir 'overrides_test.txt'
$overrideLines = @(
  '# the corrections of the harness',
  'Saber = Top',
  "Dark Legion's Edge = low",
  'No Such Thing Anywhere = Low',
  'Saber Low',
  'Saber = Great'
)
[System.IO.File]::WriteAllLines($overrideFile, [string[]]$overrideLines)
$genPlain = @(& $pythonCmd.Source $generator --kb $kbDir --out (Join-Path $genDir 'plain') --overrides (Join-Path $projectDir 'kb\tools\gear_tier_overrides.txt') 2>&1)
if ($LASTEXITCODE -ne 0) { $genPlain | ForEach-Object { Write-Output $_ }; Write-Output 'CRYSTAL TEST FAILED: the generator failed'; exit 1 }
$genOver = @(& $pythonCmd.Source $generator --kb $kbDir --out (Join-Path $genDir 'over') --overrides $overrideFile 2>&1)
if ($LASTEXITCODE -ne 0) { $genOver | ForEach-Object { Write-Output $_ }; Write-Output 'CRYSTAL TEST FAILED: the generator failed on the test corrections'; exit 1 }
$genPlain | Where-Object { $_ -like 'GEAR TIER DONE*' } | ForEach-Object { Write-Output ('generator: ' + $_) }

$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'CrystalTest.java')
$sourceList = Join-Path $buildDir 'sources.txt'
[System.IO.File]::WriteAllLines($sourceList, [string[]]@($sources | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }))

Write-Output ('compile: module + CrystalTest (' + $sources.Count + ' files)')
& $javacExe -J-Xmx2g -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs "@$sourceList"
if ($LASTEXITCODE -ne 0) { Write-Output 'CRYSTAL TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
# The harness in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$classPath = "$classDir;$libs"
$lines = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx1g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.CrystalTest `"$projectDir`" `"$srcDir`" `"$genDir`" 2>&1")
$runCode = $LASTEXITCODE
$lines | Where-Object { ($_ -like '  FAIL *') -or ($_ -like 'CRYSTAL TEST*') -or ($_ -match 'Exception|Error') } | ForEach-Object { Write-Output $_ }
$okCount = @($lines | Where-Object { $_ -like '  ok   *' }).Count
$last = @($lines | Where-Object { $_ -like 'CRYSTAL TEST*' }) | Select-Object -Last 1
if (($runCode -eq 0) -and ($last -like 'CRYSTAL TEST ALL OK*') -and ($okCount -gt 0)) { exit 0 }
if (-not $last) { Write-Output ('CRYSTAL TEST FAILED: no verdict line, code ' + $runCode) }
exit 1
