# ADR-0143 (owner quiz 25.12, "a rules file and code replacement"): replaces the bodies of the methods of the named module classes in
# the RUNNING game server, without a restart. Compiles the module (src\aibots) with JDK 27 against server\libs into
# tools\hotswap\build\classes, attaches to the server's JVM (the same Windows user) and loads a small agent that swaps the classes.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\hotswap\run.ps1 -Classes "AiDungeonLabDrive,AiHunt"
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\hotswap\run.ps1 -Classes ALL        (every loaded class of the module)
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\hotswap\run.ps1 -SelfTest           (no server: a probe JVM of its own)
#
# What the JVM allows: only method BODIES. A class with a new, removed or changed method, field, constant used by other classes, or
# a new class - "REFUSED ... needs a rebuild": then setup\09_build_bots and a restart. A swap lives until the server stops: the jar
# on the disk is not changed, so every swapped change must also go through the usual build before the next start.
# The compile takes about a minute of the processor while the server runs.
# The last line: "HOTSWAP DONE swapped=N refused=N notLoaded=N" (exit 0 only without refusals) or "HOTSWAP FAILED: ...";
# the self-test: "HOTSWAP SELFTEST ALL OK (N)".
param(
    [string]$Classes = '',
    [string]$Server = 'GameServer',
    [switch]$SelfTest,
    [switch]$NoCompile
)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$buildDir = Join-Path $PSScriptRoot 'build'
$classDir = Join-Path $buildDir 'classes'
$toolDir = Join-Path $buildDir 'tool'
# A running server keeps the agent jar of an earlier swap open: every run writes its own file, the old ones go when they can.
$agentJar = Join-Path $buildDir ('hotswap-agent-' + $PID + '.jar')
$libs = Join-Path $projectDir 'server\libs\*'
$javac = Join-Path $jdkBin 'javac.exe'
$java = Join-Path $jdkBin 'java.exe'
$jar = Join-Path $jdkBin 'jar.exe'

function Build-Tool {
    if (Test-Path $toolDir) { Remove-Item -Recurse -Force $toolDir }
    New-Item -ItemType Directory -Force $toolDir | Out-Null
    & $javac -proc:none -nowarn -encoding UTF-8 -d $toolDir (Join-Path $PSScriptRoot 'HotSwapAgent.java') (Join-Path $PSScriptRoot 'HotSwap.java')
    if ($LASTEXITCODE -ne 0) { throw 'the hot swap tool does not compile' }
    $manifest = Join-Path $buildDir 'agent.mf'
    [IO.File]::WriteAllText($manifest, "Agent-Class: HotSwapAgent`r`nCan-Redefine-Classes: true`r`n")
    & $jar --create --file $agentJar --manifest $manifest -C $toolDir 'HotSwapAgent.class'
    if ($LASTEXITCODE -ne 0) { throw 'the agent jar is not built' }
}

New-Item -ItemType Directory -Force $buildDir | Out-Null
Get-ChildItem -LiteralPath $buildDir -Filter 'hotswap-agent*.jar' -ErrorAction SilentlyContinue | ForEach-Object { try { Remove-Item -LiteralPath $_.FullName -Force -ErrorAction Stop } catch { } }

if ($SelfTest) {
    $checks = 0
    $failed = @()
    function Test-That([string]$what, [bool]$ok) {
        $script:checks++
        if (-not $ok) { $script:failed += $what; Write-Output ('  FAIL ' + $what) }
    }
    Build-Tool
    $probeSrc = Join-Path $PSScriptRoot 'SwapProbe.java'
    $v1 = Join-Path $buildDir 'probe_v1'
    $v2 = Join-Path $buildDir 'probe_v2'
    $v3 = Join-Path $buildDir 'probe_v3'
    foreach ($d in @($v1, $v2, $v3)) { if (Test-Path $d) { Remove-Item -Recurse -Force $d }; New-Item -ItemType Directory -Force $d | Out-Null }
    $text = [IO.File]::ReadAllText($probeSrc)
    $src2 = Join-Path $v2 'SwapProbe.java'
    $src3 = Join-Path $v3 'SwapProbe.java'
    [IO.File]::WriteAllText($src2, ($text -replace 'return 1;', 'return 2;'))
    [IO.File]::WriteAllText($src3, ($text -replace 'return 1;', "return extra();`r`n`t}`r`n`r`n`tstatic int extra()`r`n`t{`r`n`t`treturn 3;"))
    & $javac -proc:none -nowarn -encoding UTF-8 -d $v1 $probeSrc
    & $javac -proc:none -nowarn -encoding UTF-8 -d $v2 $src2
    & $javac -proc:none -nowarn -encoding UTF-8 -d $v3 $src3
    Test-That 'the three probes compile' ($LASTEXITCODE -eq 0)
    $answerFile = Join-Path $buildDir 'probe_answer.txt'
    $reportFile = Join-Path $buildDir 'report.txt'
    if (Test-Path $answerFile) { Remove-Item -Force $answerFile }
    $probe = Start-Process -FilePath $java -ArgumentList @('-cp', ('"' + $v1 + '"'), 'probe.SwapProbe', ('"' + $answerFile + '"')) -PassThru -WindowStyle Hidden
    try {
        $waited = 0
        while (-not (Test-Path $answerFile) -and $waited -lt 40) { Start-Sleep -Milliseconds 250; $waited++ }
        Test-That 'the probe answers 1 before the swap' ((Test-Path $answerFile) -and ([IO.File]::ReadAllText($answerFile).Trim() -eq '1'))
        $out = & $java -cp $toolDir HotSwap $agentJar $v2 $reportFile 'probe.' 'SwapProbe' ([string]$probe.Id)
        Test-That 'a changed body is swapped' (($out -join "`n") -match 'SWAPPED SwapProbe' -and ($out -join "`n") -match 'HOTSWAP DONE swapped=1 refused=0')
        Test-That 'exit 0 after a clean swap' ($LASTEXITCODE -eq 0)
        Start-Sleep -Milliseconds 800
        Test-That 'the probe answers 2 after the swap' ([IO.File]::ReadAllText($answerFile).Trim() -eq '2')
        $out = & $java -cp $toolDir HotSwap $agentJar $v3 $reportFile 'probe.' 'SwapProbe' ([string]$probe.Id)
        Test-That 'a new method is refused' (($out -join "`n") -match 'REFUSED SwapProbe' -and ($out -join "`n") -match 'refused=1')
        Test-That 'exit 1 after a refusal' ($LASTEXITCODE -eq 1)
        Start-Sleep -Milliseconds 800
        Test-That 'the refused class works as before (2)' ([IO.File]::ReadAllText($answerFile).Trim() -eq '2')
        $out = & $java -cp $toolDir HotSwap $agentJar $v2 $reportFile 'probe.' 'NoSuchClass' ([string]$probe.Id)
        Test-That 'a class that is not loaded is named' (($out -join "`n") -match 'NOT LOADED NoSuchClass')
        $out = & $java -cp $toolDir HotSwap $agentJar $v1 $reportFile 'probe.' 'ALL' ([string]$probe.Id)
        Test-That 'ALL swaps every loaded class of the package' (($out -join "`n") -match 'SWAPPED SwapProbe')
        Start-Sleep -Milliseconds 800
        Test-That 'the probe answers 1 again' ([IO.File]::ReadAllText($answerFile).Trim() -eq '1')
        $out = & $java -cp $toolDir HotSwap $agentJar $v1 $reportFile 'probe.' 'SwapProbe' 'NoSuchServerWord'
        Test-That 'no JVM of that name - a plain failure' (($out -join "`n") -match 'HOTSWAP FAILED: no running JVM' -and $LASTEXITCODE -eq 1)
    }
    finally {
        if (-not $probe.HasExited) { Stop-Process -Id $probe.Id -Force }
    }
    if ($failed.Count -eq 0) { Write-Output ('HOTSWAP SELFTEST ALL OK (' + $checks + ')'); exit 0 }
    Write-Output ('HOTSWAP SELFTEST FAILED (' + $failed.Count + ' of ' + $checks + ')')
    exit 1
}

if (-not $Classes) { Write-Output 'HOTSWAP FAILED: name the classes: -Classes "AiDungeonLabDrive,AiHunt" (or ALL)'; exit 2 }
if ($Classes -ne 'ALL' -and $Classes -notmatch '^[A-Za-z0-9_]+(,[A-Za-z0-9_]+)*$') { Write-Output 'HOTSWAP FAILED: -Classes is simple class names divided by commas'; exit 2 }
try {
    Build-Tool
    if (-not $NoCompile) {
        if (Test-Path $classDir) { Remove-Item -Recurse -Force $classDir }
        New-Item -ItemType Directory -Force $classDir | Out-Null
        $sources = @(Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName })
        Write-Output ('compile: module (' + $sources.Count + ' files)')
        & $javac -proc:none -nowarn -encoding UTF-8 -d $classDir -cp $libs $sources
        if ($LASTEXITCODE -ne 0) { Write-Output 'HOTSWAP FAILED: the module does not compile - nothing was replaced'; exit 1 }
    }
    & $java -cp $toolDir HotSwap $agentJar $classDir (Join-Path $buildDir 'report.txt') 'org.l2jmobius.gameserver.aibots.' $Classes $Server
    exit $LASTEXITCODE
}
catch {
    Write-Output ('HOTSWAP FAILED: ' + $_.Exception.Message)
    exit 1
}
