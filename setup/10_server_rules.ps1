# Step 10: server rules of the "living server" (configs + datapack overlay). Safe to run again (idempotent).
#  1. refuses to run while Login/Game server is running;
#  2. configs (server\game\config + repo dist copy): rates x25 (see docs\STATUS.md, server rules), auto-learn skills without books,
#     Core 07.12b (user quiz 07.12): RatePartyXp / RatePartySp / PetXpRate 1 - multipliers on top of RateXp / RateSp, so a party and
#     a pet get the main rate (25 / 25 / 10 made x625 in a party and x250 to a pet);
#     MaxFreeTeleportLevel = 0 (user 07.11: teleports cost the same at every level - towns free, other places 1000, datapack overlay);
#  3. copies src\datapack\* over server\game\data\ (GM Shop / Class / Event managers, 12 Giran crafters, multisells, event schedules,
#     teleporters\** with the fees of user 07.11 - kb\tools\teleport_fees.py)
#     and kb\*.json to server\game\data\aibots\kb (crafting / gear / travel / supplies data for the NPC scripts and bots);
#     originals that get overwritten are saved once to server\game\data_backup_l2bot\;
#  4. rule C1: Spoil + Sweeper for every class (added to the 9 starting class skill trees, grows with level like the dwarf spoiler);
#  5. events (TvT, CtF, Deathmatch): minimum level 76 -> 40;
#  6. Scroll of Escape (skill 2013): 20 s -> 10 s of casting (user 06.11; bots read it 10 s too, /unstuck stays 20 s);
#  7. buffs last 2 hours (user 06.11): Player.ini EnableModifySkillDuration + SkillDurationList = the 86 class buffs of 20 min
#     (generated from the datapack: A2, positive effects, abnormalTime 1200, learned in a class skill tree) -> 7200 s;
#     user 15.11 (evening): songs (Swordsinger) and dances (Bladedancer) too - 27 of them, Dance of Medusa (a debuff) not -, and every
#     other buff cast on others: Prophecy of Water / Fire / Wind, Chant of Victory, Magnus' Chant, Victories / Emblem / Fist of Pa'agrio,
#     Warrior / Wizard / Assassin / Final Servitor (5 min) -> 7200 s; 125 skills. Not: heals over time, seeds, invincibility
#     (Celestial Shield, Flames of Invincibility, Mystic Immunity), Salvation, short self skills (Ultimate Defense, Dash...);
#     Core 07.12b (user quiz 07.12): the summoners' servitor buffs Blessing of Queen 4699, Gift of Queen 4700, Blessing of Seraphim
#     4702, Gift of Seraphim 4703 too - 129 skills;
#  8. bots' life.ini (user 06.11, phase 2b): PkPlayers = any - evil (predator) bots may PK any player, not only the hated ones
#     (DuelPerHour / PvpPerHour are added by the server itself on start); profession prices (user 07.11; Core 07.12b, user quiz
#     07.12 - the 2nd and the 3rd half the price): players 50 000 / 250 000 / 500 000 000, bots 50 000 / 250 000 / 25 000 000
#     (keys a missing file gets from the server with these values);
#  9. admin command //aibot listed in AdminCommands.xml (access 100, no confirmDlg): Mobius auto-adds an unlisted admin command
#     WITH the "Are you sure?" popup - it came after every click in //aibot panel (user 06.11).
# 10. clans (user quizzes 18.11, Core 18.11c): levels 6/7/8 need 15/25/35 members; joining, leaving, creating a clan or an alliance
#     without waiting days; war from 7 members; 2 clans in an alliance at most; reputation x5 (war kill 5, castle defended 3750,
#     ballista 150, hero 5000, academy 950 / 3250, festival 1000, raid ranking x5; a castle taken 5000 - Aden and Goddard 25000 by
#     the bots' code); the clan quests 508 / 509 / 510 x5 come with the datapack overlay (src\datapack\scripts\quests);
# 11. the minor epics (Queen Ant, Core, Orfen, Zaken) and their retinue level 80 (user 18.11: the level only, the strength stays).
# 02.12 (ADR-0011, setup\10_rules_keep.ps1): the user's settings are kept - a value the user changed on the server (setup\16_rates, by
#     hand) stays (a log line), a file of step 3 the user changed is saved to server\backup\user_edits_<time> before it is replaced,
#     a datapack file of steps 4 / 5 / 6 / 11 the user changed is not edited (the witness: the mark of the last run, or the stock file of
#     the core tree's datapack L2J_Mobius\...\dist\game\data - this step edits only server\game\data). -ResetRules: every value and edit of the
#     project again (a copy of each changed file first); step 09 sets its own again at the next build.
# Never touches Database.ini or the DB.
param([switch]$ResetRules)
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Chron   = Join-Path $Root 'L2J_Mobius\L2J_Mobius_CT_0_Interlude'
$Server  = Join-Path $Root 'server'
$Data    = Join-Path $Server 'game\data'
$LogFile = Join-Path $PSScriptRoot 'logs\10_server_rules.log'
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log {
  param($m)
  Write-Host $m; Add-Content -LiteralPath $LogFile -Value $m -Encoding UTF8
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
  # 02.12 (ADR-0011 section 10): the log is written anew first - a log that cannot be written stops the step (exit 1, no FINISHED), so an
  # old "SETUP 10 FINISHED" is never read as this run's. The header carries the time of the run (step 09 compares it with its own start).
  try { Set-Content -LiteralPath $LogFile -Value "10_server_rules $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss.fff')" -Encoding UTF8 -ErrorAction Stop }
  catch {
    Write-Host "`nSETUP 10 FAILED: cannot write the log $LogFile - $($_.Exception.Message)"
    exit 1
  }
  # 1. Server must be stopped
  $running = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match 'GameServer\.jar|LoginServer\.jar' }
  if ($running) { throw "Server is running (java pid $($running.ProcessId -join ', ')). Close the Login and Game server windows and run again." }
  if (-not (Test-Path $Data)) { throw "Server data folder not found: $Data" }
  # 02.12 (ADR-0011): the record of what the project wrote - server\setup_state\rules_written.txt.
  $keepScript = Join-Path $PSScriptRoot '10_rules_keep.ps1'
  if (-not (Test-Path -LiteralPath $keepScript -PathType Leaf)) { throw "setup\10_rules_keep.ps1 not found - the setup folder is incomplete; update the project again (setup\23_update.bat) or take the whole folder." }
  . $keepScript
  Open-L2Keep -Server $Server -DistDir (Join-Path $Chron 'dist') -Step '10' -Reset:$ResetRules

  # 2. Configs: the core tree's copy always gets the project's value; the server's only when it is still the one the project wrote.
  Log "`n== 2. Configs =="
  # The project's earlier values of a key (key -> @('old', ...)): a server value equal to one of them counts as the project's when there
  # is no record (a value changed by the project after the core tree was cloned again). Core 05.12: three life.ini keys below. Used by steps 2, 7, 8 and 10.
  $rulesWas = @{}
  # Core 05.12 (user quiz 05.12: no bot discounts): the project's earlier life.ini values - a server that still has them gets the new ones.
  # Core 07.12b (user quiz 07.12): the 2nd and the 3rd profession half the price for everybody - 500 000 / 1 000 000 000 (players) and
  # 500 000 / 50 000 000 (bots) of Core 05.12 are the project's earlier values too.
  $rulesWas['ProfessionFee2'] = @('500000')
  $rulesWas['ProfessionFee3'] = @('1000000000')
  $rulesWas['BotProfessionFee2'] = @('100000', '500000')
  $rulesWas['BotProfessionFee3'] = @('5000000', '50000000')
  $rulesWas['BotCraftFeePercent'] = @('25')
  # Core 07.12b (user quiz 07.12: "x3 solo and x5 in a party are exactly 3 and 5, not 3 x 5; the pet the same"): RatePartyXp / RatePartySp
  # multiply ON TOP of RateXp / RateSp (Party.java, a party of 2+) and PetXpRate on top of the owner's share that already has RateXp
  # (Pet.java) - the project's 25 / 25 / 10 gave x625 in a party and x250 to a pet. Now 1: the party and the pet get the main rate.
  $rulesWas['RatePartyXp'] = @('25')
  $rulesWas['RatePartySp'] = @('25')
  $rulesWas['PetXpRate'] = @('10')
  # ADR-0083 (owner quiz 19.12, "parity with experience"): the project's drop / spoil chance x3 and amount x2 gave a level 0.24 of the
  # parts, recipes and materials of the retail server at experience x25 (0.3 at x10) - nobody could dress by craft. Now the four
  # multipliers follow the experience rate of THIS server (Get-L2ParityRates below; the user's RateXp when it was kept): chance x amount
  # = RateXp. 3 / 2 / 3 / 2 are the project's earlier values.
  $rulesWas['DeathDropChanceMultiplier'] = @('3')
  $rulesWas['DeathDropAmountMultiplier'] = @('2')
  $rulesWas['SpoilDropChanceMultiplier'] = @('3')
  $rulesWas['SpoilDropAmountMultiplier'] = @('2')
  $labRates = Join-Path $Server 'backup\craftlab\Rates.ini'   # step 14's copy of Rates.ini (its undo puts it back) gets the same value
  $epic = '6656,1;6657,1;6658,1;6659,1;6660,1;6661,1;6662,1;8191,1'   # epic boss jewels stay x1
  $rates = [ordered]@{
    'RateXp' = '25'; 'RateSp' = '25'; 'RatePartyXp' = '1'; 'RatePartySp' = '1'   # Core 07.12b: party = the main rate (multiplier on top of RateXp / RateSp)
    'DeathDropChanceMultiplier' = '5'; 'DeathDropAmountMultiplier' = '5'   # ADR-0083: the parity with RateXp 25; another RateXp of the server - its own parity (the loop below)
    'SpoilDropChanceMultiplier' = '1'; 'SpoilDropAmountMultiplier' = '25'  # ADR-0083: spoil - the whole rate in the amount (a chance above 100 % is lost in the core)
    'RaidDropChanceMultiplier' = '2'; 'RaidDropAmountMultiplier' = '1'
    'HerbDropChanceMultiplier' = '1'; 'HerbDropAmountMultiplier' = '1'
    'DropAmountMultiplierByItemId' = "57,25;$epic"   # adena x25 (user 30.10: bots need money for gear and shots)
    'DropChanceMultiplierByItemId' = "57,1;$epic"
    'RateDropManor' = '3'
    'QuestItemDropAmountMultiplier' = '1'   # ADR-0056 (owner quiz 12.12): x1 as the core default - the multiplier also multiplies what an NPC hands over, quests with an exact count (156, 159, 168, 412) never passed at x3
    'RateQuestRewardXP' = '2'; 'RateQuestRewardSP' = '2'; 'RateQuestRewardAdena' = '2'; 'RateQuestReward' = '1'   # quest rates x2 (user 30.10)
    'PetXpRate' = '1'   # Core 07.12b: pet = the main rate (multiplier on top of the owner's share with RateXp)
  }
  Log " Rates.ini"
  # ADR-0083: the parity of this server - counted once, when the loop reaches the first of the four keys (RateXp is set before them).
  $parityNow = $null
  foreach ($k in $rates.Keys) {
    $ruleValue = $rates[$k]
    if ($rulesWas.ContainsKey($k) -and ($k -match '^(DeathDrop|SpoilDrop)(Chance|Amount)Multiplier$')) {
      if ($null -eq $parityNow) {
        $parityNow = @{}
        $srvRates = Join-Path $Server 'game\config\Rates.ini'
        if (Test-Path -LiteralPath $srvRates -PathType Leaf) {
          $expNow = Get-L2IniValue (Read-L2Text $srvRates).Text 'RateXp'
          $parityFound = Get-L2ParityRates $expNow
          if ($null -ne $parityFound) {
            $parityNow = $parityFound
            Log ("  drop and spoil follow the experience rate x$expNow of this server (ADR-0083): drop chance x{0} amount x{1}, spoil chance x{2} amount x{3}" -f $parityFound['DeathDropChanceMultiplier'], $parityFound['DeathDropAmountMultiplier'], $parityFound['SpoilDropChanceMultiplier'], $parityFound['SpoilDropAmountMultiplier'])
          } else { Log "  RateXp '$expNow' of this server is not a number above 0 - drop and spoil get the parity with the project's RateXp $($rates['RateXp'])" }
        }
      }
      if ($parityNow.Contains($k)) { $ruleValue = $parityNow[$k] }
    }
    $ruleResult = Set-L2Rule 'game\config\Rates.ini' $k $ruleValue -Must -Was $rulesWas[$k]
    if (($ruleResult -eq 'written') -and (Test-Path -LiteralPath $labRates -PathType Leaf)) {
      $labText = [IO.File]::ReadAllText($labRates)
      $labNew = Set-L2IniValue $labText $k $ruleValue
      if ($labNew -cne $labText) {
        $labCopy = Save-L2UserEditOnce $labRates   # 02.12 (review): the lab backup is saved before its first change in a run
        if ($labCopy) { Log "    a copy of the lab backup is saved to $labCopy" }
        [IO.File]::WriteAllText($labRates, $labNew, $Utf8NoBom); Log "    also in the lab backup (step 14 undo puts it back): $labRates"
      }
    }
  }
  Log " Player.ini"
  $null = Set-L2Rule 'game\config\Player.ini' 'AutoLearnSkills' 'True' -Must -Was $rulesWas['AutoLearnSkills']                         # all class skills on level up / login
  $null = Set-L2Rule 'game\config\Player.ini' 'AutoLearnSkillsWithoutItems' 'True' -Must -Was $rulesWas['AutoLearnSkillsWithoutItems'] # spellbooks not needed
  $null = Set-L2Rule 'game\config\Player.ini' 'MaxFreeTeleportLevel' '0' -Must -Was $rulesWas['MaxFreeTeleportLevel']                 # user 07.11: the fees apply at every level (bots pay them too)
  # Core 07.12 (user quiz 07.12; the night of 07.12: two world regions deadlocked at 01:03, the world stood frozen for 7 h until the
  # planned restart): a deadlock the watcher finds restarts the server instead of leaving it frozen. The cause of that one is hook H18.
  Log " Server.ini"
  $null = Set-L2Rule 'game\config\Server.ini' 'RestartOnDeadlock' 'True' -Must -Was $rulesWas['RestartOnDeadlock']

  # 3. Datapack overlay (02.12, ADR-0011: a file the user changed is saved to server\backup\user_edits_<time> before it is replaced;
  #    the original of a file is still saved once to data_backup_l2bot)
  Log "`n== 3. Datapack overlay (src\datapack -> server\game\data) =="
  $srcRoot = Join-Path $Root 'src\datapack'
  $bakRoot = Join-Path $Server 'game\data_backup_l2bot'
  $files = @(Get-ChildItem -LiteralPath $srcRoot -Recurse -File)
  foreach ($f in $files) {
    $overlayRel = $f.FullName.Substring($srcRoot.Length + 1)
    $null = Install-L2File $f.FullName (Join-Path $Data $overlayRel) ('game\data\' + $overlayRel) (Join-Path $bakRoot $overlayRel)
  }
  Log "  copied $($files.Count) files"
  # KB used by the town NPC scripts and the bots (crafting.json, gear.json, travel.json, supplies.json, zones...)
  $kbDst = Join-Path $Data 'aibots\kb'
  New-Item -ItemType Directory -Force -Path $kbDst | Out-Null
  $kbFiles = @(Get-ChildItem -LiteralPath (Join-Path $Root 'kb') -Filter *.json -File)
  foreach ($f in $kbFiles) { $null = Install-L2File $f.FullName (Join-Path $kbDst $f.Name) ('game\data\aibots\kb\' + $f.Name) }
  Log "  copied $($kbFiles.Count) KB files to $kbDst"

  # 4. Rule C1: Spoil (254) 1-11 + Sweeper (42) for everybody, levels as the dwarf spoiler (Scavenger/Bounty Hunter trees).
  Log "`n== 4. Rule C1: Spoil + Sweeper for all classes =="
  $c1 = "`t`t<!-- AIBOTS C1: Spoil + Sweeper for every class, same progression as the dwarf spoiler -->`r`n" +
        "`t`t<skill skillName=`"Sweeper`" skillId=`"42`" skillLevel=`"1`" getLevel=`"1`" autoGet=`"true`" />`r`n"
  $spoil = @(1,20,28,36,43,49,55,60,64,68,72)
  for ($i = 0; $i -lt $spoil.Count; $i++) {
    $c1 += "`t`t<skill skillName=`"Spoil`" skillId=`"254`" skillLevel=`"$($i+1)`" getLevel=`"$($spoil[$i])`" autoGet=`"true`" />`r`n"
  }
  $trees = Get-ChildItem (Join-Path $Data 'stats\players\skillTrees\StartingClass') -Filter *.xml
  if ($trees.Count -ne 9) { throw "expected 9 starting class skill trees, found $($trees.Count)" }
  # 02.12 (ADR-0011): each edit in place is a script block text -> new text; Protect-L2Edit applies it and decides (a file the user changed
  # is not edited), the step writes the new text and Set-L2Mark remembers the file as it is left.
  $editC1 = {
    param($Text)
    if ($Text -match 'AIBOTS C1') { return $Text }
    # Dwarven Fighter already has Spoil 1 / Sweeper at level 10 - replaced by the common block (from level 1).
    $out = [regex]::Replace($Text, '(?m)^[ \t]*<skill [^>]*skillId="(254|42)" skillLevel="1"[^>]*/>[ \t]*\r?\n', '')
    $at = $out.IndexOf('</skillTree>')
    if ($at -lt 0) { throw '</skillTree> not found' }
    return ($out.Substring(0, $at).TrimEnd("`t") + $c1 + "`t" + $out.Substring($at))
  }.GetNewClosure()
  foreach ($t in $trees) {
    $plan = Protect-L2Edit $t.FullName 'Spoil + Sweeper for every class' $editC1
    if ($plan.State -eq 'same') { Log "  $($t.Name): already present" }
    elseif ($plan.State -eq 'edit') { [IO.File]::WriteAllText($t.FullName, $plan.Text, $Utf8NoBom); Set-L2Mark $t.FullName; Log "  $($t.Name): added" }
  }

  # 5. Events: minimum level 76 -> 40 (schedules come from the overlay config.xml files)
  Log "`n== 5. Events =="
  $editEvent = {
    param($Text)
    $out = [regex]::Replace($Text, 'MINIMUM_PARTICIPANT_LEVEL = \d+;', 'MINIMUM_PARTICIPANT_LEVEL = 40; // L2_Bot_Build (was 76)')
    return $out.Replace('// L2_Bot_Build (was 76) // L2_Bot_Build (was 76)', '// L2_Bot_Build (was 76)')
  }
  foreach ($ev in 'TeamVsTeam\TvT.java', 'CaptureTheFlag\CtF.java', 'Deathmatch\Deathmatch.java') {
    $file = Join-Path $Data "scripts\custom\events\$ev"
    if (-not (Test-Path $file)) { Log "  not found: $file"; continue }
    $plan = Protect-L2Edit $file 'min level 40' $editEvent
    if ($plan.State -eq 'same') { Log "  $ev : unchanged" }
    elseif ($plan.State -eq 'edit') { [IO.File]::WriteAllText($file, $plan.Text, $Utf8NoBom); Set-L2Mark $file; Log "  $ev : min level 40" }
  }

  # 6. Scroll of Escape: 10 s instead of 20 s (user 06.11). Only the hitTime of skill 2013 changes.
  Log "`n== 6. Scroll of Escape 10 s =="
  $soe = Join-Path $Data 'stats\skills\02000-02099.xml'
  $editSoe = {
    param($Text)
    return [regex]::Replace($Text, '(<skill id="2013" levels="1" name="Scroll of Escape">(?:(?!</skill>)[\s\S])*?<hitTime>)\d+(</hitTime>)', '${1}10000${2}')
  }
  if (-not (Test-Path $soe)) { Log "  not found: $soe" }
  else {
    $plan = Protect-L2Edit $soe 'skill 2013 hitTime 10000' $editSoe
    if ($plan.State -eq 'same') { Log "  skill 2013 already 10000 (or not found)" }
    elseif ($plan.State -eq 'edit') { [IO.File]::WriteAllText($soe, $plan.Text, $Utf8NoBom); Set-L2Mark $soe; Log "  skill 2013 hitTime = 10000" }
  }

  # 7. Buffs 2 hours (user 06.11; songs / dances / prophecies too - user 15.11): the core's own option - no skill XML is touched. Enchanted buffs: +7200 on top of the enchant.
  Log "`n== 7. Buffs 2 hours =="
  $durations = '72,7200;77,7200;86,7200;91,7200;99,7200;112,7200;123,7200;230,7200;264,7200;265,7200;266,7200;267,7200;268,7200;269,7200;270,7200;271,7200;272,7200;273,7200;274,7200;275,7200;276,7200;277,7200;303,7200;304,7200;305,7200;306,7200;307,7200;308,7200;309,7200;310,7200;311,7200;349,7200;363,7200;364,7200;365,7200;366,7200;415,7200;416,7200;1002,7200;1003,7200;1004,7200;1005,7200;1006,7200;1007,7200;1008,7200;1009,7200;1010,7200;1032,7200;1033,7200;1035,7200;1036,7200;1040,7200;1043,7200;1044,7200;1045,7200;1047,7200;1048,7200;1059,7200;1062,7200;1068,7200;1073,7200;1077,7200;1078,7200;1085,7200;1086,7200;1087,7200;1139,7200;1140,7200;1141,7200;1144,7200;1145,7200;1146,7200;1182,7200;1189,7200;1191,7200;1204,7200;1232,7200;1238,7200;1240,7200;1242,7200;1243,7200;1249,7200;1250,7200;1251,7200;1252,7200;1253,7200;1257,7200;1259,7200;1260,7200;1261,7200;1268,7200;1282,7200;1284,7200;1303,7200;1304,7200;1307,7200;1308,7200;1309,7200;1310,7200;1311,7200;1346,7200;1347,7200;1348,7200;1349,7200;1352,7200;1353,7200;1354,7200;1355,7200;1356,7200;1357,7200;1362,7200;1363,7200;1364,7200;1365,7200;1388,7200;1389,7200;1390,7200;1391,7200;1392,7200;1393,7200;1397,7200;1413,7200;1414,7200;1415,7200;1416,7200;4699,7200;4700,7200;4702,7200;4703,7200'
  # Core 07.12b (user quiz 07.12): the summoners' servitor buffs Blessing of Queen (4699), Gift of Queen (4700), Blessing of Seraphim (4702)
  # and Gift of Seraphim (4703) last 2 hours too - 129 skills. The project's earlier list (125, user 15.11) counts as the project's.
  $rulesWas['SkillDurationList'] = @('72,7200;77,7200;86,7200;91,7200;99,7200;112,7200;123,7200;230,7200;264,7200;265,7200;266,7200;267,7200;268,7200;269,7200;270,7200;271,7200;272,7200;273,7200;274,7200;275,7200;276,7200;277,7200;303,7200;304,7200;305,7200;306,7200;307,7200;308,7200;309,7200;310,7200;311,7200;349,7200;363,7200;364,7200;365,7200;366,7200;415,7200;416,7200;1002,7200;1003,7200;1004,7200;1005,7200;1006,7200;1007,7200;1008,7200;1009,7200;1010,7200;1032,7200;1033,7200;1035,7200;1036,7200;1040,7200;1043,7200;1044,7200;1045,7200;1047,7200;1048,7200;1059,7200;1062,7200;1068,7200;1073,7200;1077,7200;1078,7200;1085,7200;1086,7200;1087,7200;1139,7200;1140,7200;1141,7200;1144,7200;1145,7200;1146,7200;1182,7200;1189,7200;1191,7200;1204,7200;1232,7200;1238,7200;1240,7200;1242,7200;1243,7200;1249,7200;1250,7200;1251,7200;1252,7200;1253,7200;1257,7200;1259,7200;1260,7200;1261,7200;1268,7200;1282,7200;1284,7200;1303,7200;1304,7200;1307,7200;1308,7200;1309,7200;1310,7200;1311,7200;1346,7200;1347,7200;1348,7200;1349,7200;1352,7200;1353,7200;1354,7200;1355,7200;1356,7200;1357,7200;1362,7200;1363,7200;1364,7200;1365,7200;1388,7200;1389,7200;1390,7200;1391,7200;1392,7200;1393,7200;1397,7200;1413,7200;1414,7200;1415,7200;1416,7200')
  # The value may run over several lines ending with a backslash: all of them are replaced by one line (Set-L2IniValue).
  $null = Set-L2Rule 'game\config\Player.ini' 'EnableModifySkillDuration' 'True' -Must -Was $rulesWas['EnableModifySkillDuration']
  $null = Set-L2Rule 'game\config\Player.ini' 'SkillDurationList' $durations -Must -Show '129 buffs, songs and dances x 7200 s' -Was $rulesWas['SkillDurationList']

  # 8. life.ini of the bots: PkPlayers = any (the file is written by the server on its first start; missing = defaults, already "any").
  #    No copy in the core tree; a key the file does not have yet is skipped (the server adds it on start with the same value).
  #    The values here = AiLife.DEFAULT_CONFIG (tools\setup_test\RulesKeepTest.ps1 compares them). Changing one: the old value goes to
  #    $rulesWas and the new one into AiLife.DEFAULT_CONFIG too.
  Log "`n== 8. Bots: PK of players =="
  $life = Join-Path $Data 'aibots\life.ini'
  if (Test-Path $life) {
    $null = Set-L2Rule 'game\data\aibots\life.ini' 'PkPlayers' 'any' -ServerOnly -Was $rulesWas['PkPlayers']
    # Profession prices (user 07.11; Core 05.12 - the bots pay the 1st / 2nd like the players, the 3rd less while they cannot do the Saga
    # quests) and the crafters' fee share of the bots (Core 05.12: 100 - no discount).
    # Core 07.12b (user quiz 07.12): the 2nd and the 3rd half the price for everybody - 250 000 / 500 000 000, bots 250 000 / 25 000 000.
    $fees = [ordered]@{ 'ProfessionFee1' = '50000'; 'ProfessionFee2' = '250000'; 'ProfessionFee3' = '500000000'; 'BotProfessionFee1' = '50000'; 'BotProfessionFee2' = '250000'; 'BotProfessionFee3' = '25000000' }
    foreach ($k in $fees.Keys) { $null = Set-L2Rule 'game\data\aibots\life.ini' $k $fees[$k] -ServerOnly -Was $rulesWas[$k] }
    $null = Set-L2Rule 'game\data\aibots\life.ini' 'BotCraftFeePercent' '100' -ServerOnly -Was $rulesWas['BotCraftFeePercent']
  } else { Log "  life.ini not there yet - the server writes it with PkPlayers = any and the profession prices of Core 07.12b" }
  # Core 07.12 (user quiz 07.12): the bots' debug log keeps 40 files of 50 MB (was 10: 67 minutes of the night of 07.12). The server
  # writes debug.ini once, so the new default of AiDebugLog.DEFAULT_CONFIG never reaches a file that exists - a file that still has
  # the project's old 10 gets 40 here; a value of the user's own stays.
  $rulesWas['MaxFiles'] = @('10')
  $debugIni = Join-Path $Data 'aibots\debug.ini'
  if (Test-Path $debugIni) {
    $null = Set-L2Rule 'game\data\aibots\debug.ini' 'MaxFiles' '40' -ServerOnly -Was $rulesWas['MaxFiles']
  } else { Log "  debug.ini not there yet - the server writes it with MaxFiles = 40" }

  # 9. //aibot without the confirmation popup (user 06.11): an admin command missing from AdminCommands.xml is auto-added by Mobius
  #    (AdminData.hasAccess) with confirmDlg = true - so every button of //aibot panel asked "Are you sure?".
  Log "`n== 9. Admin command aibot (no confirmation popup) =="
  foreach ($base in (Join-Path $Server 'game\config'), (Join-Path $Chron 'dist\game\config')) {
    $xml = Join-Path $base 'AdminCommands.xml'
    if (-not (Test-Path $xml)) { Log "  not found: $xml"; continue }
    $c = [IO.File]::ReadAllText($xml)
    if ($c -match 'command="aibot"') { Log "  $xml : aibot already listed"; continue }
    $idx = $c.LastIndexOf('</list>')
    if ($idx -lt 0) { throw "</list> not found in $xml (Mobius changed?) - tell Claude." }
    $line = "`t<!-- L2_Bot_Build: AI bots (//aibot panel, recall, roster...), no confirmation popup -->`r`n`t<admin command=`"aibot`" description=`"AI bots: GM panel and commands.`" accessLevel=`"100`" />`r`n"
    $c = $c.Substring(0, $idx) + $line + $c.Substring($idx)
    [IO.File]::WriteAllText($xml, $c, $Utf8NoBom)
    Log "  $xml : aibot added (no confirmDlg)"
  }

  # 10. Clans (user quizzes 18.11): member requirements, no waiting, war / alliance limits, reputation x5.
  Log "`n== 10. Clans =="
  $feature = [ordered]@{
    'ClanLevel6Requirement' = '15'; 'ClanLevel7Requirement' = '25'; 'ClanLevel8Requirement' = '35'
    'TakeCastlePoints' = '5000'; 'CastleDefendedPoints' = '3750'; 'KillBallistaPoints' = '150'; 'HeroPoints' = '5000'
    'CompleteAcademyMinPoints' = '950'; 'CompleteAcademyMaxPoints' = '3250'; 'FestivalOfDarknessWin' = '1000'; 'ReputationScorePerKill' = '5'
    '1stRaidRankingPoints' = '6250'; '2ndRaidRankingPoints' = '4500'; '3rdRaidRankingPoints' = '3500'; '4thRaidRankingPoints' = '3000'; '5thRaidRankingPoints' = '2250'
    '6thRaidRankingPoints' = '1750'; '7thRaidRankingPoints' = '1500'; '8thRaidRankingPoints' = '1000'; '9thRaidRankingPoints' = '750'; '10thRaidRankingPoints' = '500'
    'UpTo50thRaidRankingPoints' = '125'; 'UpTo100thRaidRankingPoints' = '60'
  }
  $player = [ordered]@{
    'DaysBeforeJoinAClan' = '0'; 'DaysBeforeCreateAClan' = '0'; 'DaysBeforeJoinAllyWhenLeaved' = '0'; 'DaysBeforeJoinAllyWhenDismissed' = '0'
    'DaysBeforeAcceptNewClanWhenDismissed' = '0'; 'DaysBeforeCreateNewAllyWhenDissolved' = '0'; 'AltMaxNumOfClansInAlly' = '2'; 'AltClanMembersForWar' = '7'
  }
  foreach ($k in $feature.Keys) { $null = Set-L2Rule 'game\config\Feature.ini' $k $feature[$k] -Must -Was $rulesWas[$k] }
  foreach ($k in $player.Keys) { $null = Set-L2Rule 'game\config\Player.ini' $k $player[$k] -Must -Was $rulesWas[$k] }

  # 11. The minor epics and their retinue level 80 (user 18.11: only the level - no raid curse for 70-80, the strength stays).
  Log "`n== 11. Minor epics level 80 =="
  $epicIds = @(29001, 29002, 29003, 29004, 29005, 29006, 29007, 29008, 29009, 29010, 29011, 29012, 29013, 29014, 29015, 29016, 29017, 29018, 29022, 29023, 29024, 29026, 29027)
  $npcXml = Join-Path $Data 'stats\npcs\29000-29099.xml'
  $editEpics = {
    param($Text)
    $out = $Text
    foreach ($id in $epicIds) { $out = [regex]::Replace($out, "(<npc id=`"$id`" level=`")\d+`"", ('${1}' + '80"')) }
    return $out
  }.GetNewClosure()
  if (-not (Test-Path $npcXml)) { Log "  not found: $npcXml" }
  else {
    $plan = Protect-L2Edit $npcXml "$($epicIds.Count) NPC level 80" $editEpics
    if ($plan.State -eq 'same') { Log "  minor epics already level 80" }
    elseif ($plan.State -eq 'edit') {
      $bak = Join-Path $Server 'game\data_backup_l2bot\stats\npcs\29000-29099.xml'
      if (-not (Test-Path $bak)) { New-Item -ItemType Directory -Force -Path (Split-Path $bak) | Out-Null; Copy-Item $npcXml $bak }
      [IO.File]::WriteAllText($npcXml, $plan.Text, $Utf8NoBom); Set-L2Mark $npcXml; Log "  $npcXml : $($epicIds.Count) NPC -> level 80"
    }
  }

  # 12. Red names as in Interlude (user quiz 03.12): no gatekeeper (already), no merchant, no warehouse; SoE and trade with players stay.
  #     The bots with karma do not go to town at all (AiKarma) - their party / clan brings potions and shots.
  Log "`n== 12. Red names (karma) =="
  $karma = [ordered]@{ 'AltKarmaPlayerCanUseGK' = 'False'; 'AltKarmaPlayerCanShop' = 'False'; 'AltKarmaPlayerCanUseWareHouse' = 'False' }
  foreach ($k in $karma.Keys) { $null = Set-L2Rule 'game\config\Player.ini' $k $karma[$k] -Must -Was $rulesWas[$k] }

  # 13. Cancel (user quiz 03.12): a monster's NPC Cancel Magic (4094) takes 1-3 random buffs, a raid boss's BOSS Cancel Magic (4177) 1-5
  #     (both were DispelAll - every buff, songs and dances); Cancellation (1056, Sorcerer / Spellsinger...) lands ~50 % (level gap,
  #     resistance) and takes 1-5 random buffs (was 5 % a buff, 5 at most); Touch of Death (342, Dark Avenger) on its own roll (40 % CON)
  #     1-10 random buffs (was 25 % a buff, 5 at most). The effect DispelRandom comes with the overlay (scripts\handlers\skill\effects) and
  #     is registered in handlers\EffectMasterHandler.java here.
  Log "`n== 13. Cancel: random buffs, limits =="
  $emh = Join-Path $Data 'scripts\handlers\EffectMasterHandler.java'
  $editEmh = {
    param($Text)
    if ($Text -match 'DispelRandom\.class') { return $Text }
    $out = [regex]::Replace($Text, '(\r?\n)(\t+)DispelBySlotProbability\.class,', '$1$2DispelBySlotProbability.class,$1$2DispelRandom.class, // L2_Bot_Build Core 03.12')
    if ($out -ceq $Text) { throw 'DispelBySlotProbability.class not found (Mobius changed?) - tell Claude.' }
    return $out
  }
  if (-not (Test-Path $emh)) { Log "  not found: $emh" }
  else {
    $plan = Protect-L2Edit $emh 'DispelRandom registered' $editEmh
    if ($plan.State -eq 'same') { Log "  EffectMasterHandler: DispelRandom already registered" }
    elseif ($plan.State -eq 'edit') { [IO.File]::WriteAllText($emh, $plan.Text, $Utf8NoBom); Set-L2Mark $emh; Log "  EffectMasterHandler: DispelRandom registered" }
  }
  $cancels = @(
    @{ File = 'stats\skills\04000-04099.xml'; Id = '4094'; Old = '<effect name="DispelAll" />'; New = '<effect name="DispelRandom"><max>3</max></effect> <!-- L2_Bot_Build Core 03.12: 1-3 random buffs (was DispelAll) -->'; Show = 'NPC Cancel Magic 1-3' },
    @{ File = 'stats\skills\04100-04199.xml'; Id = '4177'; Old = '<effect name="DispelAll" />'; New = '<effect name="DispelRandom"><max>5</max></effect> <!-- L2_Bot_Build Core 03.12: 1-5 random buffs (was DispelAll) -->'; Show = 'BOSS Cancel Magic 1-5' },
    @{ File = 'stats\skills\01000-01099.xml'; Id = '1056'; Old = '<effect name="DispelByCategory">(?:(?!</effect>)[\s\S])*?</effect>'; New = '<effect name="DispelRandom"><max>5</max><chance>50</chance></effect> <!-- L2_Bot_Build Core 03.12: lands ~50 % (level gap, resistance), 1-5 random buffs -->'; Show = 'Cancellation ~50 %, 1-5' },
    @{ File = 'stats\skills\00300-00399.xml'; Id = '342'; Old = '<effect name="DispelByCategory">(?:(?!</effect>)[\s\S])*?</effect>'; New = '<effect name="DispelRandom"><max>10</max><skillRate>true</skillRate></effect> <!-- L2_Bot_Build Core 03.12: on the roll of the skill, 1-10 random buffs -->'; Show = 'Touch of Death 1-10' }
  )
  foreach ($cn in $cancels) {
    $file = Join-Path $Data $cn.File
    if (-not (Test-Path $file)) { Log "  not found: $file"; continue }
    $pattern = '(<skill id="' + $cn.Id + '"[^>]*>(?:(?!</skill>)[\s\S])*?)' + $cn.Old
    $newEffect = $cn.New
    $editCancel = {
      param($Text)
      $m = [regex]::Match($Text, $pattern)
      if (-not $m.Success) { return $Text }
      return $Text.Substring(0, $m.Index) + $m.Groups[1].Value + $newEffect + $Text.Substring($m.Index + $m.Length)
    }.GetNewClosure()
    $plan = Protect-L2Edit $file $cn.Show $editCancel
    if ($plan.State -eq 'same') { Log "  skill $($cn.Id): already $($cn.Show)" }
    elseif ($plan.State -eq 'edit') { [IO.File]::WriteAllText($file, $plan.Text, $Utf8NoBom); Set-L2Mark $file; Log "  skill $($cn.Id): $($cn.Show)" }
  }

  Log ""
  Save-L2Keep
  Write-L2KeepSummary
  Log "`nSETUP 10 FINISHED - start the server; GameServer log must contain 'LiveServer: spawned 48 service NPCs' and 'GiranCrafters: spawned 12 crafters'."
} catch {
  $failText = $_.Exception.Message
  if (Get-Command Save-L2Keep -ErrorAction SilentlyContinue) {
    try { Save-L2Keep; Write-L2KeepSummary } catch { Log "  the record of this run is not saved: $($_.Exception.Message)" }
  }
  Log "`nSETUP 10 FAILED: $failText"
  exit 1
}
exit 0
