# L2_Bot_Build - Core 08.12: checks of the aggression rule overlay (src\datapack\scripts\handlers\skill\effects) without the game.
#  1. compiles the scripts as the game server does (ScriptExecutor: -sourcepath data/scripts, -g:source,lines,vars, UTF-8, the server's
#     jars on the class path): a copy of the stock dist\game\data\scripts\handlers with the overlay over it, EffectMasterHandler.java as
#     the root; the compiled GetAgro / TargetMe / TargetMeProbability must be the overlay ones (they reference AggroRule);
#  2. AggroRuleTest: the truth table of AggroRule.allowed, the version guard of the three stock files, the overlay texts.
# The copy lives in a temporary folder outside the project (-WorkDir, default: the system temp folder) and is removed at the end
# (-Keep leaves it). Nothing in the project, server\ or L2J_Mobius\ is written.
# Usage: powershell -NoProfile -ExecutionPolicy Bypass -File tools\aggro_test\run.ps1 [-WorkDir <folder>] [-Keep]
# Exit code: 0 - all green, 1 - a check failed, 2 - the environment is missing (JDK, server\libs, the core tree).
param(
  [string]$WorkDir = '',
  [switch]$Keep
)

$ErrorActionPreference = 'Stop'

function Write-AggroLine {
  param([string]$Text)
  Write-Output $Text
}

function Invoke-AggroTool {
  # Runs a native tool, returns @{ Code; Lines } (stderr lines are taken as text, not as errors).
  param([string]$Exe, [string[]]$ToolArgs)
  $prevPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  try {
    $raw = & $Exe @ToolArgs 2>&1
    $code = $LASTEXITCODE
  } finally {
    $ErrorActionPreference = $prevPref
  }
  $textLines = @()
  foreach ($item in @($raw)) { $textLines += ("" + $item) }
  return @{ Code = $code; Lines = $textLines }
}

function Test-AggroClassRefs {
  # True if the class file mentions the internal name (constant pool, UTF-8).
  param([string]$ClassFile, [string]$InternalName)
  $bytes = [IO.File]::ReadAllBytes($ClassFile)
  $latin = [Text.Encoding]::GetEncoding(28591).GetString($bytes)
  return $latin.Contains($InternalName)
}

$projRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projRoot 'tools\jdk-27+35\bin'
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$libDir = Join-Path $projRoot 'server\libs'
$stockScripts = Join-Path $projRoot 'L2J_Mobius\L2J_Mobius_CT_0_Interlude\dist\game\data\scripts'
$overlayHandlers = Join-Path $projRoot 'src\datapack\scripts\handlers'
$testSource = Join-Path $PSScriptRoot 'AggroRuleTest.java'

Write-AggroLine "== aggro_test (Core 08.12) =="
Write-AggroLine "project: $projRoot"
$missing = @()
foreach ($need in @($javacExe, $javaExe, (Join-Path $libDir 'GameServer.jar'), (Join-Path $stockScripts 'handlers\EffectMasterHandler.java'), $overlayHandlers, $testSource)) {
  if (-not (Test-Path -LiteralPath $need)) { $missing += $need }
}
if ($missing.Count -gt 0) {
  foreach ($m in $missing) { Write-AggroLine "MISSING: $m" }
  Write-AggroLine "AGGRO TEST: NOT RUN (environment missing)"
  exit 2
}

if (-not $WorkDir) { $WorkDir = [IO.Path]::GetTempPath() }
$scratch = Join-Path $WorkDir ('aggro_test_' + [guid]::NewGuid().ToString('N'))
$scriptsCopy = Join-Path $scratch 'scripts'
$classesDir = Join-Path $scratch 'classes'
$testDir = Join-Path $scratch 'test'
$libCp = $libDir + '\*'
$failCount = 0

try {
  [void][IO.Directory]::CreateDirectory($scriptsCopy)
  [void][IO.Directory]::CreateDirectory($classesDir)
  [void][IO.Directory]::CreateDirectory($testDir)

  # 1. The stock handlers, then the overlay over them (as setup\10_server_rules section 3 puts src\datapack over server\game\data).
  Copy-Item -LiteralPath (Join-Path $stockScripts 'handlers') -Destination $scriptsCopy -Recurse -Force
  $overlayFiles = @(Get-ChildItem -LiteralPath $overlayHandlers -Recurse -File)
  foreach ($of in $overlayFiles) {
    $rel = $of.FullName.Substring($overlayHandlers.Length + 1)
    $dest = Join-Path (Join-Path $scriptsCopy 'handlers') $rel
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($dest))
    Copy-Item -LiteralPath $of.FullName -Destination $dest -Force
  }
  Write-AggroLine "step 1: stock handlers + $($overlayFiles.Count) overlay files in $scriptsCopy"

  $rootSource = Join-Path $scriptsCopy 'handlers\EffectMasterHandler.java'
  $compile = Invoke-AggroTool $javacExe @('-encoding', 'UTF-8', '-sourcepath', $scriptsCopy, '-g:source,lines,vars', '-cp', $libCp, '-d', $classesDir, $rootSource)
  foreach ($ln in $compile.Lines) { Write-AggroLine "  javac: $ln" }
  if ($compile.Code -ne 0) {
    Write-AggroLine "step 1: FAIL - javac exit code $($compile.Code)"
    $failCount++
  } else {
    $effectsOut = Join-Path $classesDir 'handlers\skill\effects'
    $stepOk = $true
    foreach ($cls in @('AggroRule', 'GetAgro', 'TargetMe', 'TargetMeProbability')) {
      $cf = Join-Path $effectsOut ($cls + '.class')
      if (-not (Test-Path -LiteralPath $cf)) { Write-AggroLine "step 1: FAIL - $cls.class not compiled"; $stepOk = $false; continue }
      if (($cls -ne 'AggroRule') -and -not (Test-AggroClassRefs $cf 'handlers/skill/effects/AggroRule')) {
        Write-AggroLine "step 1: FAIL - $cls.class is not the overlay one (no reference to AggroRule)"
        $stepOk = $false
      }
    }
    $classCount = @(Get-ChildItem -LiteralPath $classesDir -Recurse -File -Filter *.class).Count
    if ($stepOk) { Write-AggroLine "step 1: OK - EffectMasterHandler compiled as the server does, $classCount classes, overlay GetAgro / TargetMe / TargetMeProbability use AggroRule" }
    else { $failCount++ }
  }

  # 2. The harness.
  if ($failCount -eq 0) {
    $tc = Invoke-AggroTool $javacExe @('-encoding', 'UTF-8', '-cp', ($classesDir + ';' + $libCp), '-d', $testDir, $testSource)
    foreach ($ln in $tc.Lines) { Write-AggroLine "  javac: $ln" }
    if ($tc.Code -ne 0) {
      Write-AggroLine "step 2: FAIL - AggroRuleTest does not compile (exit code $($tc.Code))"
      $failCount++
    } else {
      $tr = Invoke-AggroTool $javaExe @('-cp', ($testDir + ';' + $classesDir + ';' + $libCp), 'handlers.skill.effects.AggroRuleTest', $projRoot)
      foreach ($ln in $tr.Lines) { Write-AggroLine "  $ln" }
      if ($tr.Code -ne 0) { Write-AggroLine "step 2: FAIL - AggroRuleTest exit code $($tr.Code)"; $failCount++ }
      else { Write-AggroLine "step 2: OK" }
    }
  } else {
    Write-AggroLine "step 2: NOT RUN (step 1 failed)"
  }
} catch {
  Write-AggroLine "ERROR: $($_.Exception.Message)"
  $failCount++
} finally {
  if ($Keep) { Write-AggroLine "work folder kept: $scratch" }
  elseif (Test-Path -LiteralPath $scratch) { Remove-Item -LiteralPath $scratch -Recurse -Force -ErrorAction SilentlyContinue }
}

if ($failCount -eq 0) {
  Write-AggroLine "AGGRO TEST: ALL OK"
  exit 0
}
Write-AggroLine "AGGRO TEST: FAILED ($failCount)"
exit 1
