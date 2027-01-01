# Group, clan and dwarves harness (ADR-1008, ADR-1009, owner quizzes 30.12). Checks without the game: the packs for an item (size, roles, who
# comes, when they part - AiFarmPack), the exchange inside a party (AiFarmShare), the clan's tasks and the treasury's help (AiClanWork), the
# work of the dwarves (AiDwarfWork), the weight of the ordinary quests; by the text of the sources - the hooks.
# Compiles the module (src\aibots) and FarmPackTest.java with JDK 27 against server\libs into tools\farm_pack_test\build and runs it there.
# Writes nothing outside that folder. The last line: "FARM PACK TEST ALL OK (N)" or "FARM PACK TEST FAILED ...". Exit code 0 / 1.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\farm_pack_test\build'
$classDir = Join-Path $buildDir 'classes'
$workDir = Join-Path $buildDir 'work'
$kbCopy = Join-Path $workDir 'data\aibots\kb'
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'

if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force $classDir | Out-Null
New-Item -ItemType Directory -Force $kbCopy | Out-Null
Copy-Item (Join-Path $projectDir 'kb\*.json') $kbCopy
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$sources += (Join-Path $PSScriptRoot 'FarmPackTest.java')

Write-Output ('compile: module + FarmPackTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'FARM PACK TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- FarmPackTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$javaOut = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.FarmPackTest `"$projectDir`" 2>&1")
$javaCode = $LASTEXITCODE
$javaOut | ForEach-Object { Write-Output $_ }
$javaOk = @($javaOut | Where-Object { $_ -like '  ok   *' }).Count
$javaBad = @($javaOut | Where-Object { $_ -like '  FAIL *' }).Count
if (($javaCode -eq 0) -and ($javaBad -eq 0) -and ($javaOk -gt 0)) {
	Write-Output ('FARM PACK TEST ALL OK (' + $javaOk + ')')
	exit 0
}
Write-Output ('FARM PACK TEST FAILED (code ' + $javaCode + ', ' + $javaBad + ' failed, ' + $javaOk + ' ok)')
exit 1
