# Dressing at x5 harness (ADR-1011, owner quizzes 01.01.2027). Checks without the game, the pure rules on their own numbers and the real KB: the
# thrift of a bot not dressed yet (AiThrift, AiSupply), the crystals for sale (AiCrystalWork), the buffs asked for by name (AiBuffAsk), the D gear
# (AiGearDeal.decideD), the safe farm (AiFarmSafe), the quests for money (AiQuestWork), the raids (AiRaidGather); by the text - the hooks.
# Compiles the module (src\aibots) and DressTest.java with JDK 27 against server\libs into tools\dress_test\build and runs it there.
# Writes nothing outside that folder. The last line: "DRESS TEST ALL OK (N)" or "DRESS TEST FAILED ...". Exit code 0 / 1.
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$buildDir = Join-Path $projectDir 'tools\dress_test\build'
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
$sources += (Join-Path $PSScriptRoot 'DressTest.java')

Write-Output ('compile: module + DressTest (' + $sources.Count + ' files)')
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'DRESS TEST FAILED: does not compile'; exit 1 }

# The module classes go before server\libs: the GameServer.jar there carries an older copy of the module.
$classPath = "$classDir;$libs"
Write-Output '--- DressTest'
# Runs in its own working folder; stderr of java (the log lines) is merged into stdout inside cmd - nothing is swallowed.
$javaOut = @(cmd /c "cd /d `"$workDir`" && `"$javaExe`" -Xmx2g -Dstdout.encoding=UTF-8 -cp `"$classPath`" org.l2jmobius.gameserver.aibots.DressTest `"$projectDir`" 2>&1")
$javaCode = $LASTEXITCODE
$javaOut | ForEach-Object { Write-Output $_ }
$javaOk = @($javaOut | Where-Object { $_ -like '  ok   *' }).Count
$javaBad = @($javaOut | Where-Object { $_ -like '  FAIL *' }).Count
if (($javaCode -eq 0) -and ($javaBad -eq 0) -and ($javaOk -gt 0)) {
	Write-Output ('DRESS TEST ALL OK (' + $javaOk + ')')
	exit 0
}
Write-Output ('DRESS TEST FAILED (code ' + $javaCode + ', ' + $javaBad + ' failed, ' + $javaOk + ' ok)')
exit 1
