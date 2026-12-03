# Step 14 (Core 26.11b, user quiz 26.11 "the craft lab, compressed time"): rates for the bots of the craft lab ONLY.
#  The core's Premium status multiplies the server rates for one character; the lab (//aibot craftlab start) gives it to its own bots,
#  nobody else has it (no account_premium rows) - the main bots and the player keep the normal rates.
#  1. backs up server\game\config\Custom\PremiumSystem.ini and Rates.ini to server\backup\craftlab (once - the originals);
#  2. PremiumSystem.ini: EnablePremiumSystem = True; drop / spoil chance x100, amount x200, adena x50, exp / sp x1, quest exp x1;
#  3. Rates.ini: DropMaxOccurrencesNormal = 5 (the core keeps at most 2 items of a monster's drop - with x100 the materials lost to the
#     recipes and parts; the main bots with x3 rarely reach 2).
#  -Undo: puts both files back from the backup and deletes it.
#  The server reads them at start: run this with the server stopped (or restart it after).
param([switch]$Undo)
$ErrorActionPreference = 'Stop'
$Root    = Split-Path -Parent $PSScriptRoot
$Config  = Join-Path $Root 'server\game\config'
$Backup  = Join-Path $Root 'server\backup\craftlab'
$LogFile = Join-Path $PSScriptRoot 'logs\14_craftlab_rates.log'
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "14_craftlab_rates $(Get-Date) Undo=$Undo" -Encoding UTF8
$files = @((Join-Path $Config 'Custom\PremiumSystem.ini'), (Join-Path $Config 'Rates.ini'))
try {
  $running = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match 'GameServer\.jar' }
  if ($running) { Log "WARNING: the Game server is running - the new values work after its restart." }

  if ($Undo) {
    if (-not (Test-Path $Backup)) { Log "No backup in $Backup - nothing to put back."; Log "`nSETUP 14 UNDO FINISHED - nothing to put back."; return }
    foreach ($f in $files) {
      $b = Join-Path $Backup (Split-Path $f -Leaf)
      if (Test-Path $b) { Copy-Item $b $f -Force; Log "  restored $(Split-Path $f -Leaf)" } else { Log "  no backup of $(Split-Path $f -Leaf)" }
    }
    Remove-Item $Backup -Recurse -Force
    Log "Done: the normal rates are back (Premium off)."
    Log "`nSETUP 14 UNDO FINISHED - start the server."
    return
  }

  # 1. Backup (only the first time - a second run keeps the originals)
  New-Item -ItemType Directory -Force -Path $Backup | Out-Null
  foreach ($f in $files) {
    if (-not (Test-Path $f)) { throw "Not found: $f" }
    $b = Join-Path $Backup (Split-Path $f -Leaf)
    if (Test-Path $b) { Log "  backup kept: $b" } else { Copy-Item $f $b; Log "  backup: $b" }
  }

  function Set-Ini($ini, $key, $value) {
    $c = [IO.File]::ReadAllText($ini)
    if ($c -notmatch "(?m)^$key\s*=") { throw "$key not found in $ini (Mobius changed?) - tell Claude." }
    $c2 = [regex]::Replace($c, "(?m)^$key\s*=.*$", "$key = $value")
    [IO.File]::WriteAllText($ini, $c2, $Utf8NoBom)
    Log "  $key = $value"
  }
  # 2. Premium (the lab's bots only)
  $p = $files[0]
  Log "PremiumSystem.ini:"
  Set-Ini $p 'EnablePremiumSystem' 'True'
  Set-Ini $p 'PremiumRateXp' '1'
  Set-Ini $p 'PremiumRateSp' '1'
  Set-Ini $p 'PremiumRateDropChance' '100'
  Set-Ini $p 'PremiumRateDropAmount' '200'
  Set-Ini $p 'PremiumRateSpoilChance' '100'
  Set-Ini $p 'PremiumRateSpoilAmount' '200'
  Set-Ini $p 'PremiumRateQuestXp' '1'
  Set-Ini $p 'PremiumRateQuestSp' '1'
  Set-Ini $p 'PremiumRateDropChanceByItemId' '57,1;6656,1;6657,1;6658,1;6659,1;6660,1;6661,1;6662,1;8191,1'
  Set-Ini $p 'PremiumRateDropAmountByItemId' '57,50;6656,1;6657,1;6658,1;6659,1;6660,1;6661,1;6662,1;8191,1'
  # 3. Items per monster
  Log "Rates.ini:"
  Set-Ini $files[1] 'DropMaxOccurrencesNormal' '5'
  Log ""
  Log "Done. Start the server, then in the game: //aibot craftlab start (or Alt+B -> Lab -> Start lab)."
  Log "After the test: //aibot craftlab end confirm, stop the server, setup\14_craftlab_rates_undo.bat."
  Log "`nSETUP 14 FINISHED - start the server."
}
catch {
  Log "ERROR: $($_.Exception.Message)"
  # 02.12 (quiz): the end line the wizard reads, after the old ERROR line.
  if ($Undo) { Log "`nSETUP 14 UNDO FAILED: $($_.Exception.Message)" } else { Log "`nSETUP 14 FAILED: $($_.Exception.Message)" }
  exit 1
}
