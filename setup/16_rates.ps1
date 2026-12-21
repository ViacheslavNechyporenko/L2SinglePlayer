# Step 16 (2026-11-28, user): rates by hand - the whole server, the craft lab bots only, prices. Enter keeps a value, a number replaces it.
#  1. SERVER - server\game\config\Rates.ini (all players and bots).
#  2. CRAFT LAB - server\game\config\Custom\PremiumSystem.ini: multipliers ON TOP of the server rates for the lab bots only (the core's
#     Premium; //aibot craftlab start gives it to them). E.g. exp 5 = the lab levels 5x faster, drop 1 = drop like everyone. Works only
#     after setup\14_craftlab_rates.bat (it turns Premium on and sets x100 / x200 - run this script AFTER it to put your values).
#  3. PRICES - server\game\data\aibots\life.ini: Class Manager fees, the bots' share of the Giran crafters' fee (//aibot reload, no restart).
#     Market / GM shop prices of the bots are code (B = 2x C, A / S anchors x25) - not here.
#  Backups: server\backup\rates\. Rates.ini changes also go into the lab backup (14 undo keeps them). Restart the server for 1 and 2.
#  02.12 (ADR-0011): steps 09 / 10 do not touch these values - a value set here stays after a build or an update (setup\10_rules_keep.ps1).
#  Core 07.12b (user quiz 07.12): RatePartyXp / RatePartySp / PetXpRate are multipliers ON TOP of RateXp / RateSp in the core (Party.java:
#     a party of 2+, Pet.java: the owner's share that already has RateXp). They are shown and typed as the TOTAL rate - "5" = exactly x5
#     in a party, not 5 x the main rate; the ini gets total / base (the base typed in this same run counts). Enter keeps the total.
#     Review 07.12b: a base of 0 (legal - in the ini or typed in this run) - its total items are shown as "0 (main rate 0)" and skipped,
#     their multipliers stay; a base typed over a 0 of the ini - the totals over the new base (the base items come first in the list).
#  ADR-0083 (owner quiz 19.12: "parity with experience"): before the four drop / spoil multipliers the step offers the parity with the
#     experience rate (typed in this run, else the ini's) - chance x amount = RateXp, so a level brings as many drops and spoils as on
#     the retail x1 server. "y" puts the four values (Get-L2ParityRates), Enter asks each of them by hand as before.
$ErrorActionPreference = 'Stop'
$Root    = Split-Path -Parent $PSScriptRoot
$Ini     = Join-Path $Root 'server\game\config\Rates.ini'
$Prem    = Join-Path $Root 'server\game\config\Custom\PremiumSystem.ini'
$Life    = Join-Path $Root 'server\game\data\aibots\life.ini'
$LabBak  = Join-Path $Root 'server\backup\craftlab\Rates.ini'
$BakDir  = Join-Path $Root 'server\backup\rates'
$LogFile = Join-Path $PSScriptRoot 'logs\16_rates.log'
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "16_rates $(Get-Date)" -Encoding UTF8

# An item: @(key, name) or, Core 07.12b (user quiz 07.12), @(key, name, base key) - a total rate (shown and typed as ini x base).
$groups = @(
  @{ Title = '1. СЕРВЕР - все игроки и боты (Rates.ini, нужен перезапуск)'; File = $Ini; List = @(
    @('RateXp', 'Опыт с мобов'), @('RateSp', 'SP с мобов'),
    @('RatePartyXp', 'Опыт в группе', 'RateXp'), @('RatePartySp', 'SP в группе', 'RateSp'), @('PetXpRate', 'Опыт питомца', 'RateXp'),
    @('ADENA', 'Адена: количество с моба'),
    @('DeathDropChanceMultiplier', 'Дроп: шанс'), @('DeathDropAmountMultiplier', 'Дроп: количество'),
    @('SpoilDropChanceMultiplier', 'Спойл: шанс'), @('SpoilDropAmountMultiplier', 'Спойл: количество'),
    @('DropMaxOccurrencesNormal', 'Предметов с одного моба, максимум'),
    @('QuestItemDropAmountMultiplier', 'Квесты: квестовые предметы (и с мобов, и из рук NPC; больше 1 ломает квесты с точным счётом)'),
    @('RateQuestRewardXP', 'Квесты: награда опытом'), @('RateQuestRewardSP', 'Квесты: награда SP'),
    @('RateQuestRewardAdena', 'Квесты: награда аденой'), @('RateQuestReward', 'Квесты: награда предметами'),
    @('RaidDropChanceMultiplier', 'РБ: шанс дропа'), @('RaidDropAmountMultiplier', 'РБ: количество дропа'),
    @('RateDropManor', 'Манор: урожай')) },
  @{ Title = '2. ЛАБОРАТОРИЯ КРАФТА - только её боты, множитель ПОВЕРХ серверных (PremiumSystem.ini, перезапуск; после setup\14)'; File = $Prem; List = @(
    @('PremiumRateXp', 'Лаб: опыт (5 = в 5 раз быстрее остальных)'), @('PremiumRateSp', 'Лаб: SP'),
    @('PremiumRateDropChance', 'Лаб: дроп шанс (1 = как у всех)'), @('PremiumRateDropAmount', 'Лаб: дроп количество'),
    @('PremiumRateSpoilChance', 'Лаб: спойл шанс'), @('PremiumRateSpoilAmount', 'Лаб: спойл количество'),
    @('PremiumRateQuestXp', 'Лаб: квесты опыт'), @('PremiumRateQuestSp', 'Лаб: квесты SP')) },
  @{ Title = '3. ЦЕНЫ (life.ini, применить: //aibot reload, без перезапуска)'; File = $Life; List = @(
    @('BotCraftFeePercent', 'Боты платят % от цены крафтеров Гирана'),
    @('ProfessionFee1', 'Профа 1 - игрок'), @('ProfessionFee2', 'Профа 2 - игрок'), @('ProfessionFee3', 'Профа 3 - игрок'),
    @('BotProfessionFee1', 'Профа 1 - бот'), @('BotProfessionFee2', 'Профа 2 - бот'), @('BotProfessionFee3', 'Профа 3 - бот')) }
)

function Get-Val {
  param($text, $key)
  if ($key -eq 'ADENA') { $m = [regex]::Match($text, '(?m)^\s*DropAmountMultiplierByItemId\s*=.*?(?:^|[=;\s])57,([0-9.]+)') }
  else { $m = [regex]::Match($text, '(?m)^\s*' + [regex]::Escape($key) + '\s*=\s*([^\r\n]*)') }
  if ($m.Success) { return $m.Groups[1].Value.Trim() } else { return $null }
}
function Set-Val {
  param($text, $key, $val)
  if ($key -eq 'ADENA') { return [regex]::Replace($text, '(?m)^(\s*DropAmountMultiplierByItemId\s*=(?:.*?[=;\s])?)57,[0-9.]+', ('${1}57,' + $val)) }
  return [regex]::Replace($text, '(?m)^(\s*' + [regex]::Escape($key) + '\s*=\s*)[^\r\n]*', ('${1}' + $val))
}

# Core 07.12b (user quiz 07.12): the total rates. A number of the ini or of the user (a comma = a point), the invariant culture;
# $null - not a number.
function ConvertTo-L2RateNumber {
  param([string]$rateText)
  $clean = "$rateText".Trim().Replace(',', '.')
  if ($clean -notmatch '^[0-9]+(\.[0-9]+)?$') { return $null }
  return [double]::Parse($clean, [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture)
}
# A rate as the ini and the screen show it: a point, at most 4 decimals, no trailing zeros ("1", "1.6667").
function Format-L2Rate {
  param([double]$rateValue)
  $rounded = [Math]::Round($rateValue, 4, [MidpointRounding]::AwayFromZero)
  return $rounded.ToString('0.####', [Globalization.CultureInfo]::InvariantCulture)
}
# The base rate (RateXp / RateSp) as a number above 0; otherwise a clear error - the step stops before anything is written.
function Get-L2RateBase {
  param([string]$baseText, [string]$baseName)
  if ("$baseText".Trim() -eq '') { throw "базового рейта $baseName нет в файле - итоговый рейт не посчитать; ничего не записано" }
  $baseNum = ConvertTo-L2RateNumber $baseText
  if ($null -eq $baseNum) { throw "базовый рейт $baseName = '$baseText' - не число; итоговый рейт не посчитать, ничего не записано" }
  if ($baseNum -le 0) { throw "базовый рейт $baseName = $baseText - от нуля итоговый рейт не посчитать (задай $baseName больше 0); ничего не записано" }
  return $baseNum
}
# The total rate shown to the user: the multiplier of the ini x the base.
function Get-L2RateShown {
  param([string]$storedText, [string]$baseText, [string]$rateKey, [string]$baseName)
  $storedNum = ConvertTo-L2RateNumber $storedText
  if ($null -eq $storedNum) { throw "$rateKey = '$storedText' в файле - не число; ничего не записано" }
  return (Format-L2Rate ($storedNum * (Get-L2RateBase $baseText $baseName)))
}
# Review 07.12b: a total item before its question - @{ Skip; Shown }. The base now (typed in this run, else the ini) is 0: shown
# "0 (основной рейт 0)" and skipped, the multiplier of the ini stays. The ini base is 0 and another one was typed: the total over the
# typed one. Otherwise the total over the ini base (an empty / not a number base - the error of Get-L2RateBase).
function Get-L2TotalItem {
  param([string]$storedText, [string]$baseOldText, [string]$baseTypedText, [string]$rateKey, [string]$baseName)
  $baseNow = $baseOldText
  if ("$baseTypedText" -ne '') { $baseNow = $baseTypedText }
  $baseNum = ConvertTo-L2RateNumber $baseNow
  if (($null -ne $baseNum) -and ($baseNum -eq 0)) { return @{ Skip = $true; Shown = '0 (основной рейт 0)' } }
  $baseShow = $baseOldText
  $oldNum = ConvertTo-L2RateNumber $baseOldText
  if (($null -ne $oldNum) -and ($oldNum -eq 0)) { $baseShow = $baseNow }
  return @{ Skip = $false; Shown = (Get-L2RateShown $storedText $baseShow $rateKey $baseName) }
}
# The multiplier written to the ini for a total rate: total / base.
function Get-L2RateStored {
  param([string]$totalText, [string]$baseText, [string]$rateKey, [string]$baseName)
  $totalNum = ConvertTo-L2RateNumber $totalText
  if ($null -eq $totalNum) { throw "итоговый рейт '$totalText' для $rateKey - не число; ничего не записано" }
  return (Format-L2Rate ($totalNum / (Get-L2RateBase $baseText $baseName)))
}
# ADR-0083 (owner quiz 19.12, "parity with experience"): the four drop / spoil multipliers with chance x amount = the experience rate -
# a level then brings as many drops and spoils as on the retail x1 server. The core loses a chance above 100 % (NpcTemplate: Rnd x 100 <
# chance x rate) and the spoil of materials has a high base chance (the median 22 %, a quarter of the rows above 49 %), so:
#  - spoil: the whole rate in the amount (chance 1; a rate that is not whole - the amount is its whole part, the rest is the chance);
#  - drop: half and half - the amount is the square root of the rate rounded (at least 1), the chance is rate / amount.
# The amount is always whole: the core cuts count x amount to an int. $null - the rate is not a number above 0.
# The same function stands in setup\10_server_rules.ps1 and setup\16_rates.ps1 (tools\setup_test\RatesTest.ps1 compares the two).
function Get-L2ParityRates {
  param([string]$expRateText)
  $parityText = "$expRateText".Trim().Replace(',', '.')
  if ($parityText -notmatch '^[0-9]+(\.[0-9]+)?$') { return $null }
  $parityCulture = [Globalization.CultureInfo]::InvariantCulture
  $parityRate = [double]::Parse($parityText, [Globalization.NumberStyles]::Float, $parityCulture)
  if ($parityRate -le 0) { return $null }
  $dropAmount = [Math]::Max(1, [Math]::Round([Math]::Sqrt($parityRate), 0, [MidpointRounding]::AwayFromZero))
  $spoilAmount = [Math]::Max(1, [Math]::Floor($parityRate))
  $parityOut = [ordered]@{}
  $parityOut['DeathDropChanceMultiplier'] = [Math]::Round($parityRate / $dropAmount, 4, [MidpointRounding]::AwayFromZero).ToString('0.####', $parityCulture)
  $parityOut['DeathDropAmountMultiplier'] = ([double]$dropAmount).ToString('0.####', $parityCulture)
  $parityOut['SpoilDropChanceMultiplier'] = [Math]::Round($parityRate / $spoilAmount, 4, [MidpointRounding]::AwayFromZero).ToString('0.####', $parityCulture)
  $parityOut['SpoilDropAmountMultiplier'] = ([double]$spoilAmount).ToString('0.####', $parityCulture)
  return $parityOut
}

try {
  Write-Host ''
  Write-Host 'Введи число (например 25 или 1.5), Enter - оставить как есть.' -ForegroundColor Cyan
  $plan = @()
  foreach ($g in $groups) {
    Write-Host ''; Write-Host $g.Title -ForegroundColor Cyan
    if (-not (Test-Path $g.File)) { Write-Host "  нет файла $($g.File) - пропуск"; continue }
    $text = [IO.File]::ReadAllText($g.File, $Utf8NoBom)
    if ($g.File -eq $Prem -and (Get-Val $text 'EnablePremiumSystem') -ne 'True') { Write-Host '  Premium выключен: значения лаборатории заработают после setup\14_craftlab_rates.bat (потом снова этот батник).' -ForegroundColor Yellow }
    # A change: @(key, name, shown before, shown after, ini before, ini after, base key or ''). Core 07.12b: for a total rate the
    # shown values are totals and the ini ones multipliers; $typed - the values typed in this run (a new base counts for the totals).
    $changes = @()
    $typed = @{}
    $totalsSaid = $false
    # ADR-0083: the parity picked in this run (key -> value); empty - the four multipliers are asked by hand.
    $parityPicked = @{}
    foreach ($r in $g.List) {
      $key = $r[0]; $name = $r[1]; $cur = Get-Val $text $key
      $baseKey = ''
      if ($r.Count -gt 2) { $baseKey = $r[2] }
      $label = $name
      if ($baseKey) { $label = "$name (итоговый рейт)" }
      if ($null -eq $cur) { Write-Host ("  {0,-44} нет в файле - пропуск" -f $label); continue }
      # ADR-0083: one question before the four drop / spoil multipliers - the parity with the experience rate of this run.
      if (($g.File -eq $Ini) -and ($key -eq 'DeathDropChanceMultiplier')) {
        $expNow = Get-Val $text 'RateXp'
        if ($typed.ContainsKey('RateXp')) { $expNow = $typed['RateXp'] }
        $parityOffer = Get-L2ParityRates $expNow
        if ($null -ne $parityOffer) {
          Write-Host ("  Паритет с опытом x{0}: за уровень столько же дропа и спойла, сколько на официальном сервере." -f $expNow) -ForegroundColor Cyan
          Write-Host ("    дроп: шанс x{0}, количество x{1}; спойл: шанс x{2}, количество x{3}" -f $parityOffer['DeathDropChanceMultiplier'], $parityOffer['DeathDropAmountMultiplier'], $parityOffer['SpoilDropChanceMultiplier'], $parityOffer['SpoilDropAmountMultiplier'])
          if ((Read-Host '    Поставить паритет? (y - да, Enter - задать четыре числа вручную)') -match '^[yYдД]') {
            foreach ($parityKey in @($parityOffer.Keys)) { $parityPicked[$parityKey] = $parityOffer[$parityKey] }
          }
        }
      }
      if ($parityPicked.ContainsKey($key)) {
        $parityValue = $parityPicked[$key]
        Write-Host ("  {0,-44} [{1}] -> {2}" -f $label, $cur, $parityValue)
        if ($parityValue -ne $cur) { $changes += ,@($key, $name, $cur, $parityValue, $cur, $parityValue, ''); $typed[$key] = $parityValue }
        continue
      }
      $shown = $cur
      $baseOld = $null
      if ($baseKey) {
        if (-not $totalsSaid) { Write-Host '  Дальше вводится итоговый рейт: 5 = ровно x5 в группе, а не 5 x основной.' -ForegroundColor Cyan; $totalsSaid = $true }
        $baseOld = Get-Val $text $baseKey
        $baseTyped = ''
        if ($typed.ContainsKey($baseKey)) { $baseTyped = $typed[$baseKey] }
        $item = Get-L2TotalItem $cur $baseOld $baseTyped $key $baseKey
        if ($item.Skip) { Write-Host ("  {0,-44} {1} - пропуск" -f $label, $item.Shown); continue }
        $shown = $item.Shown
      }
      $in = ''
      while ($true) {
        $in = (Read-Host ("  {0,-44} [{1}]" -f $label, $shown)).Trim().Replace(',', '.')
        if ($in -eq '') { break }
        if ($in -match '^[0-9]+(\.[0-9]+)?$') { break }
        Write-Host '    нужно число' -ForegroundColor Yellow
      }
      if (-not $baseKey) {
        if (($in -ne '') -and ($in -ne $cur)) { $changes += ,@($key, $name, $cur, $in, $cur, $in, ''); $typed[$key] = $in }
        continue
      }
      $baseNew = $baseOld
      if ($typed.ContainsKey($baseKey)) { $baseNew = $typed[$baseKey] }
      $total = $shown
      if ($in -ne '') { $total = Format-L2Rate (ConvertTo-L2RateNumber $in) }
      # The same total over the same base - nothing to write (no rounding noise in the ini).
      if (($total -eq $shown) -and -not $typed.ContainsKey($baseKey)) { continue }
      $stored = Get-L2RateStored $total $baseNew $key $baseKey
      if ($stored -ne (Format-L2Rate (ConvertTo-L2RateNumber $cur))) { $changes += ,@($key, $name, $shown, $total, $cur, $stored, $baseKey) }
    }
    if ($changes.Count -gt 0) { $plan += ,@($g.File, $changes) }
  }
  if ($plan.Count -eq 0) { Log 'Ничего не изменено.'; Log "`nSETUP 16 FINISHED - nothing changed."; return }
  Write-Host ''
  foreach ($p in $plan) {
    foreach ($c in $p[1]) {
      if ($c[6]) { Write-Host ("  {0}: {1} -> {2} ({3} в ini: {4} -> {5})" -f $c[1], $c[2], $c[3], $c[0], $c[4], $c[5]) }
      else { Write-Host ("  {0}: {1} -> {2}" -f $c[1], $c[2], $c[3]) }
    }
  }
  if ((Read-Host 'Записать? (y/n)') -notmatch '^[yYдД]') { Log 'Отменено.'; Log "`nSETUP 16 FINISHED - cancelled, nothing written."; return }
  New-Item -ItemType Directory -Force -Path $BakDir | Out-Null
  $t = Get-Date -Format 'yyyyMMdd_HHmmss'
  foreach ($p in $plan) {
    $file = $p[0]; $text = [IO.File]::ReadAllText($file, $Utf8NoBom)
    $bak = Join-Path $BakDir ([IO.Path]::GetFileNameWithoutExtension($file) + "_$t.ini"); Copy-Item $file $bak; Log "backup: $bak"
    foreach ($c in $p[1]) {
      $text = Set-Val $text $c[0] $c[5]
      if ($c[6]) { Log ("  {0}: {1} -> {2} ({3} в ini: {4} -> {5})" -f $c[1], $c[2], $c[3], $c[0], $c[4], $c[5]) }
      else { Log ("  {0} ({1}): {2} -> {3}" -f $c[1], $c[0], $c[2], $c[3]) }
    }
    [IO.File]::WriteAllText($file, $text, $Utf8NoBom); Log "written: $file"
    if ($file -eq $Ini -and (Test-Path $LabBak)) {
      $lab = [IO.File]::ReadAllText($LabBak, $Utf8NoBom)
      foreach ($c in $p[1]) { if ($c[0] -ne 'DropMaxOccurrencesNormal') { $lab = Set-Val $lab $c[0] $c[5] } }
      [IO.File]::WriteAllText($LabBak, $lab, $Utf8NoBom); Log "also in the lab backup (14 undo keeps them): $LabBak"
    }
  }
  Log 'Готово. Сервер и лаборатория - после перезапуска сервера; цены - //aibot reload.'
  Log "`nSETUP 16 FINISHED - restart the server for the rates; prices: //aibot reload."
}
catch {
  Log "ERROR: $($_.Exception.Message)"
  # 02.12 (quiz): the end line the wizard reads, after the old ERROR line.
  Log "`nSETUP 16 FAILED: $($_.Exception.Message)"
  exit 1
}
