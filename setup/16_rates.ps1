# Step 16 (2026-11-28, user): rates by hand - the whole server, the craft lab bots only, prices. Enter keeps a value, a number replaces it.
#  1. SERVER - server\game\config\Rates.ini (all players and bots).
#  2. CRAFT LAB - server\game\config\Custom\PremiumSystem.ini: multipliers ON TOP of the server rates for the lab bots only (the core's
#     Premium; //aibot craftlab start gives it to them). E.g. exp 5 = the lab levels 5x faster, drop 1 = drop like everyone. Works only
#     after setup\14_craftlab_rates.bat (it turns Premium on and sets x100 / x200 - run this script AFTER it to put your values).
#  3. PRICES - server\game\data\aibots\life.ini: Class Manager fees, the bots' share of the Giran crafters' fee (//aibot reload, no restart).
#     Market / GM shop prices of the bots are code (B = 2x C, A / S anchors x25) - not here.
#  Backups: server\backup\rates\. Rates.ini changes also go into the lab backup (14 undo keeps them). Restart the server for 1 and 2.
#  02.12 (ADR-0011): steps 09 / 10 do not touch these values - a value set here stays after a build or an update (setup\10_rules_keep.ps1).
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

$groups = @(
  @{ Title = '1. СЕРВЕР - все игроки и боты (Rates.ini, нужен перезапуск)'; File = $Ini; List = @(
    @('RateXp', 'Опыт с мобов'), @('RateSp', 'SP с мобов'), @('RatePartyXp', 'Опыт в группе'), @('RatePartySp', 'SP в группе'),
    @('ADENA', 'Адена: количество с моба'),
    @('DeathDropChanceMultiplier', 'Дроп: шанс'), @('DeathDropAmountMultiplier', 'Дроп: количество'),
    @('SpoilDropChanceMultiplier', 'Спойл: шанс'), @('SpoilDropAmountMultiplier', 'Спойл: количество'),
    @('DropMaxOccurrencesNormal', 'Предметов с одного моба, максимум'),
    @('QuestItemDropAmountMultiplier', 'Квесты: квестовые предметы с мобов'),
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

try {
  Write-Host ''
  Write-Host 'Введи число (например 25 или 1.5), Enter - оставить как есть.' -ForegroundColor Cyan
  $plan = @()
  foreach ($g in $groups) {
    Write-Host ''; Write-Host $g.Title -ForegroundColor Cyan
    if (-not (Test-Path $g.File)) { Write-Host "  нет файла $($g.File) - пропуск"; continue }
    $text = [IO.File]::ReadAllText($g.File, $Utf8NoBom)
    if ($g.File -eq $Prem -and (Get-Val $text 'EnablePremiumSystem') -ne 'True') { Write-Host '  Premium выключен: значения лаборатории заработают после setup\14_craftlab_rates.bat (потом снова этот батник).' -ForegroundColor Yellow }
    $changes = @()
    foreach ($r in $g.List) {
      $key = $r[0]; $name = $r[1]; $cur = Get-Val $text $key
      if ($null -eq $cur) { Write-Host ("  {0,-44} нет в файле - пропуск" -f $name); continue }
      while ($true) {
        $in = (Read-Host ("  {0,-44} [{1}]" -f $name, $cur)).Trim().Replace(',', '.')
        if ($in -eq '') { break }
        if ($in -match '^[0-9]+(\.[0-9]+)?$') { if ($in -ne $cur) { $changes += ,@($key, $name, $cur, $in) }; break }
        Write-Host '    нужно число' -ForegroundColor Yellow
      }
    }
    if ($changes.Count -gt 0) { $plan += ,@($g.File, $changes) }
  }
  if ($plan.Count -eq 0) { Log 'Ничего не изменено.'; Log "`nSETUP 16 FINISHED - nothing changed."; return }
  Write-Host ''
  foreach ($p in $plan) { foreach ($c in $p[1]) { Write-Host ("  {0}: {1} -> {2}" -f $c[1], $c[2], $c[3]) } }
  if ((Read-Host 'Записать? (y/n)') -notmatch '^[yYдД]') { Log 'Отменено.'; Log "`nSETUP 16 FINISHED - cancelled, nothing written."; return }
  New-Item -ItemType Directory -Force -Path $BakDir | Out-Null
  $t = Get-Date -Format 'yyyyMMdd_HHmmss'
  foreach ($p in $plan) {
    $file = $p[0]; $text = [IO.File]::ReadAllText($file, $Utf8NoBom)
    $bak = Join-Path $BakDir ([IO.Path]::GetFileNameWithoutExtension($file) + "_$t.ini"); Copy-Item $file $bak; Log "backup: $bak"
    foreach ($c in $p[1]) { $text = Set-Val $text $c[0] $c[3]; Log ("  {0} ({1}): {2} -> {3}" -f $c[1], $c[0], $c[2], $c[3]) }
    [IO.File]::WriteAllText($file, $text, $Utf8NoBom); Log "written: $file"
    if ($file -eq $Ini -and (Test-Path $LabBak)) {
      $lab = [IO.File]::ReadAllText($LabBak, $Utf8NoBom)
      foreach ($c in $p[1]) { if ($c[0] -ne 'DropMaxOccurrencesNormal') { $lab = Set-Val $lab $c[0] $c[3] } }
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
