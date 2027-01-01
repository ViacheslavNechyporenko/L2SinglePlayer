# Step 39 (29.12, owner's quizzes, ADR-2015; the launcher runs it hidden, with the input closed): the order "bring bots into the world" for
# the module of the bots, without questions. By hand a GM does the same in the game with //aibot dynamic.
#   -Bots <1-500> -First <0-50> -Wave <1-20> -Pause <1-60>
#                  so many bots of the world in all, with those that are there already; of the missing ones First at once, the others in
#                  waves of 1 to Wave bots, the waves about Pause minutes apart
#   -Cancel        no new bots: an order that waits is cancelled, bots that come already come no more (-Bots 0 is the same)
#   nothing        what is ordered and how far it is; nothing is changed
#  - It only writes server\game\data\aibots\population_order.json (UTF-8 without BOM, a temporary file and a replace):
#      {"format": 1, "id": "20261229T101500Z-4f2a", "bots": 60, "first": 15, "wave": 4, "pause": 7}
#    The id is new in every run. src\aibots\AiPopulation.java takes the order (a running server within 5 s, a sleeping one at its next
#    start), checks the numbers again and answers in population.json beside it - that file is never written here. The server may run.
#  - The last line of the log is SETUP 39 FINISHED or SETUP 39 FAILED: <reason>; exit code 0 / 1. The reason begins with one of the texts
#    of $Why below - the launcher translates them, do not change them on one side only; details may follow after a colon.
#  - One run at a time: setup\logs\39_population.lock is held open for the whole run; a second run says FAILED on the screen only.
# Harness: tools\setup_test\PopulationStepTest.ps1. Log: setup\logs\39_population.log.
[CmdletBinding(PositionalBinding = $false)]
param([string]$Bots, [string]$First, [string]$Wave, [string]$Pause, [switch]$Cancel, [Parameter(ValueFromRemainingArguments = $true)][string[]]$Unknown)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

# The bounds of the numbers: the same are in src\aibots\AiPopulation.java.
$Bounds = [ordered]@{ Bots = @(0, 500); First = @(0, 50); Wave = @(1, 20); Pause = @(1, 60) }
$Why = @{
  NotSetUp  = 'the server is not set up'
  OldBuild  = 'the bots are of an older build'
  Changing  = 'the world is being changed'
  BadNumber = 'the numbers are out of range'
  Runs      = 'step 39 already runs'
}

$Root      = Split-Path -Parent $PSScriptRoot
$LogFile   = Join-Path $PSScriptRoot 'logs\39_population.log'
$LockFile  = Join-Path $PSScriptRoot 'logs\39_population.lock'
$BotsDir   = Join-Path $Root 'server\game\data\aibots'
$OrderFile = Join-Path $BotsDir 'population_order.json'
$StateFile = Join-Path $BotsDir 'population.json'
$ServerJar = Join-Path $Root 'server\libs\GameServer.jar'
$TakerName = 'org/l2jmobius/gameserver/aibots/AiPopulation.class'
foreach ($libName in '36_download_lib.ps1', '32_local_db_lib.ps1') {
  if (-not [IO.File]::Exists((Join-Path $PSScriptRoot $libName))) {
    $noLib = "SETUP 39 FAILED: $($Why.NotSetUp): setup\$libName was not found - the setup folder is not whole, update the project. Nothing was changed.`r`n"
    Write-Host $noLib
    [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LogFile))
    [IO.File]::WriteAllText($LogFile, $noLib)
    exit 1
  }
}
# 36: the log, the lock, the safe writing of a file; 32: is the lock of another step held.
. (Join-Path $PSScriptRoot '36_download_lib.ps1')
. (Join-Path $PSScriptRoot '32_local_db_lib.ps1')

# What the arguments ask for: $null - only to show, else a table Bots, First, Wave, Pause (Bots 0 - no new bots, the others 0 too).
function Read-Order {
  if (@($Unknown | Where-Object { $_ }).Count -gt 0) { throw "$($Why.BadNumber): not understood - $(Get-OneLine ($Unknown -join ' ')); use -Bots, -First, -Wave and -Pause, or -Cancel. Nothing was changed." }
  $given = @($Bounds.Keys | Where-Object { $AskedNames -contains $_ })
  $nothing = @{ Bots = 0; First = 0; Wave = 0; Pause = 0 }
  if ($Cancel) {
    if ($given.Count -gt 0) { throw "$($Why.BadNumber): give either -Cancel or the numbers, not both. Nothing was changed." }
    return $nothing
  }
  if ($given.Count -eq 0) { return $null }
  $texts = @{ Bots = $Bots; First = $First; Wave = $Wave; Pause = $Pause }
  if ($texts.Bots -cmatch '^0{1,3}\z') { return $nothing }
  $numbers = @{}
  foreach ($key in $Bounds.Keys) {
    $low, $high = $Bounds[$key]
    if (($texts[$key] -cnotmatch '^[0-9]{1,3}\z') -or ([int]$texts[$key] -lt $low) -or ([int]$texts[$key] -gt $high)) { throw "$($Why.BadNumber): -$key '$(Get-OneLine $texts[$key])' - a whole number from $low to $high is needed. Nothing was changed." }
    $numbers[$key] = [int]$texts[$key]
  }
  return $numbers
}

# Somebody makes the world or the server anew now: an order would be lost or would go into the wrong world.
function Assert-WorldStands {
  foreach ($stepLock in '09_build_bots.lock', '23_update.lock', '35_world_reset.lock') {
    if ((Test-L2LocalDbLock (Join-Path $PSScriptRoot "logs\$stepLock")).Held) { throw "$($Why.Changing): step $($stepLock.Substring(0, 2)) runs now (setup\logs\$stepLock is held). Nothing was changed." }
  }
  if ([IO.File]::Exists((Join-Path $PSScriptRoot 'logs\35_world_reset_pending.txt'))) { throw "$($Why.Changing): a new world is not finished (setup\logs\35_world_reset_pending.txt). Nothing was changed." }
}

# The module of the server takes orders: its class is in the jar. A running server holds the jar - it is opened for reading only and shared.
function Assert-Taker {
  if (-not [IO.File]::Exists($ServerJar)) { throw "$($Why.NotSetUp): there is no server\libs\GameServer.jar. Nothing was changed." }
  Add-Type -AssemblyName System.IO.Compression
  $jarStream = $null
  $jarZip = $null
  $hasTaker = $false
  try {
    $jarStream = New-Object IO.FileStream($ServerJar, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
    $jarZip = New-Object IO.Compression.ZipArchive($jarStream, [IO.Compression.ZipArchiveMode]::Read)
    $hasTaker = $null -ne $jarZip.GetEntry($TakerName)
  } catch {
    throw "$($Why.OldBuild): server\libs\GameServer.jar cannot be read: $(Get-OneLine $_.Exception.GetBaseException().Message) Nothing was changed."
  } finally {
    if ($jarZip) { $jarZip.Dispose() }
    if ($jarStream) { $jarStream.Dispose() }
  }
  if (-not $hasTaker) { throw "$($Why.OldBuild): the module in server\libs\GameServer.jar takes no orders yet - build it: setup\09_build_bots.bat. Nothing was changed." }
}

# What is ordered and how far it is, as the two files say.
function Show-State {
  Log "39_population.bat -Bots 60 -First 15 -Wave 4 -Pause 7   - order bots; -Cancel - no new bots."
  foreach ($shownFile in $OrderFile, $StateFile) {
    $shownText = 'not there'
    if ([IO.File]::Exists($shownFile)) {
      try { $shownText = Get-OneLine ([IO.File]::ReadAllText($shownFile)) } catch { $shownText = "cannot be read now: $(Get-OneLine $_.Exception.GetBaseException().Message)" }
    }
    Log "$([IO.Path]::GetFileName($shownFile)): $shownText"
  }
  Log 'Nothing was changed.'
}

function Invoke-Step39 {
  $wanted = Read-Order
  if ($null -eq $wanted) { Show-State; return }
  if (-not [IO.Directory]::Exists($BotsDir)) { throw "$($Why.NotSetUp): there is no server\game\data\aibots - step 09 makes it. Nothing was changed." }
  Assert-WorldStands
  Assert-Taker
  $orderId = "$([DateTime]::UtcNow.ToString('yyyyMMdd\THHmmss\Z', [Globalization.CultureInfo]::InvariantCulture))-$([Guid]::NewGuid().ToString('N').Substring(0, 4))"
  Write-SafeText $OrderFile "{`"format`": 1, `"id`": `"$orderId`", `"bots`": $($wanted.Bots), `"first`": $($wanted.First), `"wave`": $($wanted.Wave), `"pause`": $($wanted.Pause)}"
  if ($wanted.Bots -eq 0) { Log "The order ${orderId}: no new bots." }
  else { Log "The order ${orderId}: $($wanted.Bots) bots, up to $($wanted.First) at once, then waves of 1-$($wanted.Wave), about $($wanted.Pause) min apart. They come with the first live player." }
}

$AskedNames = @($PSBoundParameters.Keys)
$lockState = Enter-StepLock
if ($lockState -eq 'busy') {
  Write-Host "`nSETUP 39 FAILED: $($Why.Runs): setup\logs\39_population.lock is held - wait until it ends, then run it again. Nothing was changed."
  exit 1
}
Start-Log
if ($lockState) {
  Write-EndLine "`nSETUP 39 FAILED: the lock file setup\logs\39_population.lock cannot be opened: $lockState Nothing was changed."
  exit 1
}
try {
  [void](Invoke-Step39)
  Write-EndLine "`nSETUP 39 FINISHED"
} catch {
  Write-EndLine "`nSETUP 39 FAILED: $(Get-OneLine $_.Exception.Message)"
  exit 1
} finally { Exit-StepLock }
