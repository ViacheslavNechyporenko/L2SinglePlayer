# L2_Bot_Build - ADR-0108: checks of the NPC window overlay (Shift + click on a mob, Show Drop / Show Spoil) without the game.
#  1. compiles the handlers as the game server does (ScriptExecutor: -sourcepath, -g:source,lines,vars, UTF-8, the server's jars on the
#     class path, MasterHandler.java as the root): a copy of the stock dist\game\data\scripts\handlers with src\datapack\scripts\handlers
#     over it; the stock scripts folder is the second source path (AdminGrandBoss imports ai.bosses). The compiled NpcViewMod must be the
#     overlay one;
#  2. NpcViewTest: the guard of the stock file, the blocks that must stay as in the stock, the layout rules, the placeholders.
# The copy lives in a temporary folder outside the project (-WorkDir, default: the system temp folder) and is removed at the end
# (-Keep leaves it). Nothing in the project, server\ or L2J_Mobius\ is written.
# Usage: powershell -NoProfile -ExecutionPolicy Bypass -File tools\npc_view_test\run.ps1 [-DepsRoot <folder with tools\jdk-27*, server\
#        and L2J_Mobius\>] [-WorkDir <folder>] [-Keep]
# Last line: NPC VIEW TEST ALL OK (N). Exit code: 0 - all green, 1 - a check failed, 2 - the environment is missing.
param(
  [string]$DepsRoot = '',
  [string]$WorkDir = '',
  [switch]$Keep
)

$ErrorActionPreference = 'Stop'

function Invoke-ViewTool {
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
  foreach ($entry in @($raw)) { $textLines += ("" + $entry) }
  return @{ Code = $code; Lines = $textLines }
}

function Test-ViewClassText {
  # True if the class file holds the text (constant pool, UTF-8).
  param([string]$ClassFile, [string]$Needle)
  $bytes = [IO.File]::ReadAllBytes($ClassFile)
  $latin = [Text.Encoding]::GetEncoding(28591).GetString($bytes)
  return $latin.Contains($Needle)
}

$projRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projRoot }
$jdkDir = Get-ChildItem -Path (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Select-Object -First 1
$jdkBin = if ($jdkDir) { Join-Path $jdkDir.FullName 'bin' } else { Join-Path $DepsRoot 'tools\jdk-27\bin' }
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'
$libDir = Join-Path $DepsRoot 'server\libs'
$coreRoot = Join-Path $DepsRoot 'L2J_Mobius\L2J_Mobius_CT_0_Interlude'
$stockScripts = Join-Path $coreRoot 'dist\game\data\scripts'
$overlayHandlers = Join-Path $projRoot 'src\datapack\scripts\handlers'
$testSource = Join-Path $PSScriptRoot 'NpcViewTest.java'

Write-Output '== npc_view_test (ADR-0108) =='
Write-Output "project: $projRoot"
$missing = @()
foreach ($need in @($javacExe, $javaExe, (Join-Path $libDir 'GameServer.jar'), (Join-Path $stockScripts 'handlers\MasterHandler.java'), (Join-Path $overlayHandlers 'bypass\npc\NpcViewMod.java'), $testSource)) {
  if (-not (Test-Path -LiteralPath $need)) { $missing += $need }
}
if ($missing.Count -gt 0) {
  foreach ($lost in $missing) { Write-Output "MISSING: $lost" }
  Write-Output 'NPC VIEW TEST: NOT RUN (environment missing)'
  exit 2
}

if (-not $WorkDir) { $WorkDir = [IO.Path]::GetTempPath() }
$scratch = Join-Path $WorkDir ('npc_view_test_' + [guid]::NewGuid().ToString('N'))
$scriptsCopy = Join-Path $scratch 'scripts'
$classesDir = Join-Path $scratch 'classes'
$testDir = Join-Path $scratch 'test'
$libCp = $libDir + '\*'
$failCount = 0
$lastLine = ''

try {
  [void][IO.Directory]::CreateDirectory($scriptsCopy)
  [void][IO.Directory]::CreateDirectory($classesDir)
  [void][IO.Directory]::CreateDirectory($testDir)

  # 1. The stock handlers, then the overlay over them (as setup\10_server_rules puts src\datapack over server\game\data).
  Copy-Item -LiteralPath (Join-Path $stockScripts 'handlers') -Destination $scriptsCopy -Recurse -Force
  $overlayFiles = @(Get-ChildItem -LiteralPath $overlayHandlers -Recurse -File)
  foreach ($overlayFile in $overlayFiles) {
    $relPath = $overlayFile.FullName.Substring($overlayHandlers.Length + 1)
    $destFile = Join-Path (Join-Path $scriptsCopy 'handlers') $relPath
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($destFile))
    Copy-Item -LiteralPath $overlayFile.FullName -Destination $destFile -Force
  }
  Write-Output "step 1: stock handlers + $($overlayFiles.Count) overlay files in $scriptsCopy"

  $rootSource = Join-Path $scriptsCopy 'handlers\MasterHandler.java'
  $compiled = Invoke-ViewTool $javacExe @('-encoding', 'UTF-8', '-sourcepath', ($scriptsCopy + ';' + $stockScripts), '-g:source,lines,vars', '-cp', $libCp, '-d', $classesDir, $rootSource)
  foreach ($outLine in $compiled.Lines) { Write-Output "  javac: $outLine" }
  $viewClass = Join-Path $classesDir 'handlers\bypass\npc\NpcViewMod.class'
  if ($compiled.Code -ne 0) {
    Write-Output "step 1: FAIL - javac exit code $($compiled.Code)"
    $failCount++
  } elseif (-not (Test-Path -LiteralPath $viewClass)) {
    Write-Output 'step 1: FAIL - NpcViewMod.class not compiled'
    $failCount++
  } elseif (-not (Test-ViewClassText $viewClass 'L2UI_ch3.smallbutton1_over')) {
    Write-Output 'step 1: FAIL - NpcViewMod.class is not the overlay one'
    $failCount++
  } else {
    $classCount = @(Get-ChildItem -LiteralPath $classesDir -Recurse -File -Filter *.class).Count
    Write-Output "step 1: OK - MasterHandler compiled as the server does, $classCount classes, NpcViewMod is the overlay one"
  }

  # 2. The harness.
  if ($failCount -eq 0) {
    $testBuild = Invoke-ViewTool $javacExe @('-encoding', 'UTF-8', '-cp', ($classesDir + ';' + $libCp), '-d', $testDir, $testSource)
    foreach ($outLine in $testBuild.Lines) { Write-Output "  javac: $outLine" }
    if ($testBuild.Code -ne 0) {
      Write-Output "step 2: FAIL - NpcViewTest does not compile (exit code $($testBuild.Code))"
      $failCount++
    } else {
      $testRun = Invoke-ViewTool $javaExe @('-cp', ($testDir + ';' + $classesDir + ';' + $libCp), 'handlers.bypass.npc.NpcViewTest', $projRoot, $coreRoot)
      foreach ($outLine in $testRun.Lines) {
        if ($outLine -like 'NPC VIEW TEST ALL OK*') { $lastLine = $outLine } else { Write-Output "  $outLine" }
      }
      if (($testRun.Code -ne 0) -or -not $lastLine) {
        Write-Output "step 2: FAIL - NpcViewTest exit code $($testRun.Code)"
        $failCount++
      } else {
        Write-Output 'step 2: OK'
      }
    }
  } else {
    Write-Output 'step 2: NOT RUN (step 1 failed)'
  }
} catch {
  Write-Output "ERROR: $($_.Exception.Message)"
  $failCount++
} finally {
  if ($Keep) { Write-Output "work folder kept: $scratch" }
  elseif (Test-Path -LiteralPath $scratch) { Remove-Item -LiteralPath $scratch -Recurse -Force -ErrorAction SilentlyContinue }
}

if ($failCount -eq 0) {
  Write-Output $lastLine
  exit 0
}
Write-Output "NPC VIEW TEST FAILED ($failCount)"
exit 1
