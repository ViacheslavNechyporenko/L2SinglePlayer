# Step 09: build the server WITH the AI bot module and deploy it.
#  1. refuses to run while Login/Game server is running (jars would be locked);
#  2. mirrors src\aibots\*.java into the Mobius tree (package org.l2jmobius.gameserver.aibots): copies them and removes the .java there
#     that src\aibots no longer has (a stale file of an older install broke the build);
#  3. inserts hooks H1 (GameServer start), H2 (party invite), H3 (whisper, datapack), H4 (trade), H5 (NPC windows of bots), H6 (duel challenge to a bot),
#     H7 (teleport fees exact: no Monday/Tuesday evening half price), H8 (Core 15.11e: login waits for a Market deal on the character's
#     database rows), H9 (Core 19.11b: the GM's "next Seven Signs period" - one scheduled chain; soft: a warning, not a stop),
#     H10 (Core 26.11: a bot counts as an online clan member - siege flags, the leader's siege skills, clan skills, registration),
#     H11 (Core 26.11: a bot's Shadow weapon loses its mana like a player's), H12a-c (Core 26.11b: quest items x20 for the bots of the
#     craft lab only - AiBotManager.questItemBonus), H13a-b (Core 27.11d: doors go to the client as gates - DoorInfo 0x4C, AiDoorPacket;
#     //aibot doorpacket mobius switches back), H14 (Core 27.11e: siege resurrection by the Interlude rule - a defender while a control tower
#     stands, an attacker while his flag stands), H15 (Core 03.12: an augmented item never drops at a player's death, whatever
#     AltAllowAugmentTrade says - user quiz 03.12) - marked // AIBOTS-HOOK Hn, idempotent;
#  4. configs (repo dist + server): EnableAutoPlay/AssistLeader = True, GlobalChat/TradeChat = GLOBAL; 02.12 (ADR-0011, setup\10_rules_keep.ps1):
#     a value the user changed on the server is kept (a log line); setup\10_server_rules.bat -ResetRules sets them again at the next build;
#  5. builds with Ant (portable JDK 27);
#  6. replaces ONLY server\libs\GameServer.jar and LoginServer.jar (old ones backed up);
#  7. copies kb\*.json to the server; 7b. copies the route map editor page (src\aibots\web -> server\game\data\aibots\map, U4);
#     a file the user changed is saved to server\backup\user_edits_<time> before it is replaced;
#  8. runs setup\10_server_rules.ps1 (rates, auto-learn, town NPCs, events). DB is not touched; SETUP 10 FAILED fails this step too;
#  9. Core 18.11e: checks the client's Alt+B window (client\system\interface.xdat) - the client's own 646 x 530 again -> setup 13 puts
#     the wide one back (the GM panel is drawn for life.ini PanelWidth = 950);
#  10. 03.12: writes the record of the build server\setup_state\bots_built.txt (setup\09_build_record.ps1; removed at the start).
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Repo    = Join-Path $Root 'L2J_Mobius'
$Chron   = Join-Path $Repo 'L2J_Mobius_CT_0_Interlude'
$Server  = Join-Path $Root 'server'
$LogFile = Join-Path $PSScriptRoot 'logs\09_build_bots.log'
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log {
  param($m)
  Write-Host $m; Add-Content -LiteralPath $LogFile -Value $m -Encoding UTF8
}

# 02.12 (ADR-0010): steps 09 and 23 never run at the same time. This step holds setup\logs\09_build_bots.lock for its whole run; while
# step 23 holds setup\logs\23_update.lock, only the step 09 that step 23 starts itself runs (it passes the token of its lock in
# $env:L2SP_UPDATE_TOKEN). A refusal adds its line to the log - the log of a running build is not truncated.
# The same two functions are in setup\23_update.ps1, setup\09_build_bots.ps1 and setup\00_wizard.ps1 (the harness compares them).
function Enter-L2StepLock {
  param($LockPath, [string]$Token)
  $stream = $null
  try { $stream = New-Object IO.FileStream($LockPath, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read) }
  catch { return $null }
  try {
    $bytes = [Text.Encoding]::ASCII.GetBytes("$Token")
    $stream.SetLength(0)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
  } catch { $stream.Dispose(); return $null }
  return $stream
}

function Test-L2StepLock {
  param($LockPath)
  $state = @{ Held = $false; Token = '' }
  $probe = $null
  try { $probe = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None) }
  catch [IO.FileNotFoundException] { return $state }
  catch [IO.DirectoryNotFoundException] { return $state }
  catch [IO.IOException] { $state.Held = $true }
  catch { return $state }
  finally { if ($probe) { $probe.Dispose() } }
  if (-not $state.Held) { return $state }
  try {
    $reader = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try {
      $buffer = New-Object byte[] 256
      $count = $reader.Read($buffer, 0, $buffer.Length)
      $state.Token = [Text.Encoding]::ASCII.GetString($buffer, 0, $count).Trim()
    } finally { $reader.Dispose() }
  } catch { }
  return $state
}

New-Item -ItemType Directory -Force -Path (Split-Path $LogFile) | Out-Null
$StepLock = Enter-L2StepLock (Join-Path $PSScriptRoot 'logs\09_build_bots.lock') ''
if (-not $StepLock) {
  $refusal = "`nSETUP 09 FAILED: Another build is running (setup\logs\09_build_bots.lock is held) - wait until its window says FINISHED, then run again."
  Write-Host $refusal
  try { Add-Content -LiteralPath $LogFile -Value $refusal -Encoding UTF8 -ErrorAction Stop } catch { }
  exit 1
}
$UpdateLock = Test-L2StepLock (Join-Path $PSScriptRoot 'logs\23_update.lock')
if ($UpdateLock.Held -and ((-not $UpdateLock.Token) -or ($UpdateLock.Token -ne "$env:L2SP_UPDATE_TOKEN"))) {
  $refusal = "`nSETUP 09 FAILED: Step 23 (update) is running (setup\logs\23_update.lock is held) - it runs step 09 itself at its end; wait until its window says FINISHED."
  Write-Host $refusal
  try { Add-Content -LiteralPath $LogFile -Value $refusal -Encoding UTF8 -ErrorAction Stop } catch { }
  $StepLock.Dispose()
  exit 1
}
$Started09 = Get-Date
Set-Content -LiteralPath $LogFile -Value "09_build_bots $(Get-Date)" -Encoding UTF8
try {
  # 1. Server must be stopped
  $running = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match 'GameServer\.jar|LoginServer\.jar' }
  if ($running) { throw "Server is running (java pid $($running.ProcessId -join ', ')). Close the Login and Game server windows and run again." }
  # 30.11 (install from scratch on a second PC): without server\ step 6 below created server\libs and server\game\data\aibots, and
  # setup\02_database then found "server\game" and did not unpack the real server. Nothing is touched before the server is there.
  if (-not (Test-Path (Join-Path $Server 'game\config'))) { throw "server\ is not unpacked yet - run setup\02_database.bat first (it unpacks the server and creates the database), then this step." }
  # 03.12 (owner's finding: a ZIP gives the files the time of the commit, the wizard took an old build for a fresh one): the record of
  # the build (setup\09_build_record.ps1). The inputs are taken now, before anything is built; the old record goes before any change -
  # a build that stops half-way leaves none. The record is written at the very end.
  $recordScript = Join-Path $PSScriptRoot '09_build_record.ps1'
  if (-not (Test-Path -LiteralPath $recordScript -PathType Leaf)) { throw "setup\09_build_record.ps1 not found - the setup folder is incomplete; update the project again (setup\23_update.bat) or take the whole folder." }
  . $recordScript
  $buildRecord = Join-Path $Server 'setup_state\bots_built.txt'
  $buildSnapshot = New-L2BuildRecord $Root
  if (Test-Path -LiteralPath $buildRecord -PathType Leaf) {
    try { Remove-Item -LiteralPath $buildRecord -Force -ErrorAction Stop }
    catch { throw "Cannot remove the old build record server\setup_state\bots_built.txt - $($_.Exception.Message)" }
  }
  if (Test-Path -LiteralPath $buildRecord) { throw "The old build record server\setup_state\bots_built.txt is still there - remove it by hand, then run again." }

  # 2. Sources
  Log "`n== 2. Copy bot sources =="
  # 02.12 (second PC, update "ZIP over the folder"): a .java left in the Mobius tree from an older install broke the build even after
  # src\aibots was cleaned - the module folder of the tree now mirrors src\aibots (a .java that is not in src\aibots is removed).
  # Nothing is removed before the sources are found: an empty src\aibots never empties the module.
  function Sync-L2BotSources {
    param($SrcDir, $DstDir)
    $srcFiles = @(Get-ChildItem -LiteralPath $SrcDir -Filter *.java -File -ErrorAction SilentlyContinue | Where-Object { $_.Extension -eq '.java' })
    if ($srcFiles.Count -eq 0) { throw "No sources in src\aibots" }
    New-Item -ItemType Directory -Force -Path $DstDir | Out-Null
    # Exact names: a tree file that differs only in case (aifoo.java vs AiFoo.java) is replaced too - Copy-Item over it keeps the old case on NTFS,
    # and javac wants the file of a public class named exactly like the class.
    $srcNames = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::Ordinal)
    foreach ($srcFile in $srcFiles) { [void]$srcNames.Add($srcFile.Name) }
    $dstFiles = @(Get-ChildItem -LiteralPath $DstDir -Filter *.java -File | Where-Object { $_.Extension -eq '.java' })
    foreach ($staleFile in $dstFiles) {
      if ($srcNames.Contains($staleFile.Name)) { continue }
      try { Remove-Item -LiteralPath $staleFile.FullName -Force -ErrorAction Stop }
      catch { throw "Cannot remove the stale $($staleFile.Name) from $DstDir - $($_.Exception.Message)" }
      Log "  removed stale $($staleFile.Name)"
    }
    # A failed copy stops the step: the line "<name> (<N> bytes)" is written only for a file that is really in the tree.
    foreach ($srcFile in $srcFiles) {
      try { Copy-Item -LiteralPath $srcFile.FullName -Destination $DstDir -Force -ErrorAction Stop }
      catch { throw "Cannot copy $($srcFile.Name) to $DstDir - $($_.Exception.Message)" }
      Log "  $($srcFile.Name) ($($srcFile.Length) bytes)"
    }
  }
  Sync-L2BotSources (Join-Path $Root 'src\aibots') (Join-Path $Chron 'java\org\l2jmobius\gameserver\aibots')

  # 3. Hooks (each marked // AIBOTS-HOOK; applied once, idempotent)
  Log "`n== 3. Hooks =="
  function Apply-Hook($file, $id, $pattern, $replacement) {
    if (-not (Test-Path $file)) { Log "  [$id] file not found: $file"; return }
    $t = [IO.File]::ReadAllText($file)
    if ($t -match "AIBOTS-HOOK $id") { Log "  [$id] already present in $(Split-Path $file -Leaf)"; return }
    if ($t -notmatch $pattern) { throw "[$id] anchor not found in $file (Mobius changed?) - tell Claude." }
    $t = [regex]::Replace($t, $pattern, $replacement, 1)
    [IO.File]::WriteAllText($file, $t, $Utf8NoBom)
    Log "  [$id] inserted into $(Split-Path $file -Leaf)"
  }
  # H1: start the bot system after offline players are restored.
  $gs = Join-Path $Chron 'java\org\l2jmobius\gameserver\GameServer.java'
  $t0 = [IO.File]::ReadAllText($gs)
  if ($t0 -match 'AIBOTS-HOOK\r?\n' -and $t0 -notmatch 'AIBOTS-HOOK H1') {
    $t0 = $t0.Replace('AiBotManager.getInstance().init(); // AIBOTS-HOOK', 'AiBotManager.getInstance().init(); // AIBOTS-HOOK H1')
    [IO.File]::WriteAllText($gs, $t0, $Utf8NoBom); Log "  [H1] marker renamed"
  }
  Apply-Hook $gs 'H1' '(OfflinePlayTable\.getInstance\(\)\.restoreOfflinePlayers\(\);\r?\n\t\t\})' "`$1`r`n`t`t`r`n`t`torg.l2jmobius.gameserver.aibots.AiBotManager.getInstance().init(); // AIBOTS-HOOK H1"
  # H2: party invitation to a bot is answered by the bot (it has no client to show the dialog).
  $rjp = Join-Path $Chron 'java\org\l2jmobius\gameserver\network\clientpackets\RequestJoinParty.java'
  Apply-Hook $rjp 'H2' '(\t\tif \(\(target\.getClient\(\) == null\) \|\| target\.getClient\(\)\.isDetached\(\)\)\r?\n\t\t\{\r?\n\t\t\trequestor\.sendMessage\("Player is in offline mode\."\);)' "`t`tif (org.l2jmobius.gameserver.aibots.AiBotManager.getInstance().onPartyInvite(requestor, target)) // AIBOTS-HOOK H2`r`n`t`t{`r`n`t`t`treturn;`r`n`t`t}`r`n`t`t`r`n`$1"
  # H2b (Core 17.11, user: the live player decides the loot of a party with him): the loot type he chose in the invitation is kept
  # for his new party with a bot (hook H2 answers before createNewParty, which set it).
  Apply-Hook $rjp 'H2b' '(\t\tif \(org\.l2jmobius\.gameserver\.aibots\.AiBotManager\.getInstance\(\)\.onPartyInvite\(requestor, target\)\) // AIBOTS-HOOK H2)' "`t`tif (!requestor.isInParty() && (PartyDistributionType.findById(_partyDistributionTypeId) != null)) // AIBOTS-HOOK H2b`r`n`t`t{`r`n`t`t`trequestor.setPartyDistributionType(PartyDistributionType.findById(_partyDistributionTypeId));`r`n`t`t}`r`n`$1"
  # H4 (R4-fix U6): a trade request to a bot is answered by the bot (it accepts gifts: money for a teleport...).
  $trq = Join-Path $Chron 'java\org\l2jmobius\gameserver\network\clientpackets\TradeRequest.java'
  Apply-Hook $trq 'H4' '(\t\tplayer\.onTransactionRequest\(partner\);)' "`t`tif (org.l2jmobius.gameserver.aibots.AiBotManager.getInstance().onTradeRequest(player, partner)) // AIBOTS-HOOK H4`r`n`t`t{`r`n`t`t`treturn;`r`n`t`t}`r`n`t`t`r`n`$1"
  # H5 (R5-S): an NPC window (NpcHtmlMessage) sent to a client-less player goes to the bot module - a bot reads the dialog and presses its buttons.
  $pl = Join-Path $Chron 'java\org\l2jmobius\gameserver\entity\actor\Player.java'
  Apply-Hook $pl 'H5' '(\tpublic void sendPacket\(ServerPacket packet\)\r?\n\t\{\r?\n\t\tif \(_client != null\)\r?\n\t\t\{\r?\n\t\t\t_client\.sendPacket\(packet\);\r?\n\t\t\})' "`$1`r`n`t`telse if (packet instanceof org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage html) // AIBOTS-HOOK H5`r`n`t`t{`r`n`t`t`torg.l2jmobius.gameserver.aibots.AiBotManager.getInstance().onHtml(this, html);`r`n`t`t}"
  # H6 (Phase 2b): a duel challenge to a bot is answered by the bot (by character; it has no client to show the window).
  $rds = Join-Path $Chron 'java\org\l2jmobius\gameserver\network\clientpackets\RequestDuelStart.java'
  Apply-Hook $rds 'H6' '(\t\t\tif \(!targetChar\.isProcessingRequest\(\)\)\r?\n\t\t\t\{\r?\n\t\t\t\tplayer\.onTransactionRequest\(targetChar\);)' "`t`t`tif (org.l2jmobius.gameserver.aibots.AiBotManager.getInstance().onDuelRequest(player, targetChar)) // AIBOTS-HOOK H6`r`n`t`t`t{`r`n`t`t`t`treturn;`r`n`t`t`t}`r`n`t`t`t`r`n`$1"
  # H7 (Core 07.11b, user 07.11): teleport fees are exact (towns free, other places 1000) - the core halved them on Monday/Tuesday after 20:00.
  $tph = Join-Path $Chron 'java\org\l2jmobius\gameserver\entity\teleporter\TeleportHolder.java'
  Apply-Hook $tph 'H7' 'if \(\(hour >= 20\) && \(\(dayOfWeek >= Calendar\.MONDAY\) && \(dayOfWeek <= Calendar\.TUESDAY\)\)\)' 'if (false && (hour >= 20) && ((dayOfWeek >= Calendar.MONDAY) && (dayOfWeek <= Calendar.TUESDAY))) // AIBOTS-HOOK H7 (exact teleport fees, no Mon/Tue evening half price)'
  # H8 (Core 15.11e): the Market sells an offline player's lots from his database rows - his login waits for a running deal (AiBazaar.loginGate).
  $csel = Join-Path $Chron 'java\org\l2jmobius\gameserver\network\clientpackets\CharacterSelect.java'
  Apply-Hook $csel 'H8' '(\t+)(final Player cha = client\.load\(_charSlot\);)' "`$1org.l2jmobius.gameserver.aibots.AiBazaar.loginGate(info.getObjectId()); // AIBOTS-HOOK H8`r`n`$1`$2"
  # H9 (Core 19.11b, user 19.11: "a GM button to switch the Seven Signs period"): the core schedules each period change itself and keeps
  # no handle - a change run by hand would leave a second chain. The scheduled change is remembered and the GM's button (AiSigns,
  # Alt+B -> Siege -> Next SS period, //aibot ssq next) cancels it and runs it now; it schedules the next one as always. Soft: without
  # its anchors the build goes on (the button says the hook is missing).
  $ss7 = Join-Path $Chron 'java\org\l2jmobius\gameserver\mechanics\sevensigns\SevenSigns.java'
  if (Test-Path $ss7) {
    $t9 = [IO.File]::ReadAllText($ss7)
    if ($t9 -match 'AIBOTS-HOOK H9') { Log "  [H9] already present in SevenSigns.java" }
    elseif (($t9 -match '(?m)^public class SevenSigns\r?\n\{\r?\n') -and ([regex]::Matches($t9, '(?m)^\t+ThreadPool\.schedule\(').Count -eq 2)) {
      $t9 = [regex]::Replace($t9, '(?m)^(\t+)ThreadPool\.schedule\(([^;\r\n]*)\);', '${1}_aibotsPeriodTask = ThreadPool.schedule(${2}); // AIBOTS-HOOK H9')
      $h9 = "`t/** AIBOTS-HOOK H9: the scheduled period change (one chain) - the GM may run it now. */`r`n`tpublic static java.util.concurrent.ScheduledFuture<?> _aibotsPeriodTask;`r`n`t`r`n`t/** AIBOTS-HOOK H9: the GM's next period now (AiSigns) - the scheduled change is cancelled and run at once; it schedules the next one itself. */`r`n`tpublic synchronized void aibotsForcePeriodChange()`r`n`t{`r`n`t`tif ((_aibotsPeriodTask != null) && !_aibotsPeriodTask.cancel(false))`r`n`t`t{`r`n`t`t`treturn;`r`n`t`t}`r`n`t`tnew SevenSignsPeriodChange().run();`r`n`t}`r`n`t`r`n"
      $t9 = ([regex]'(?m)^public class SevenSigns\r?\n\{\r?\n').Replace($t9, [System.Text.RegularExpressions.MatchEvaluator]{ param($m) $m.Value + $h9 }, 1)
      [IO.File]::WriteAllText($ss7, $t9, $Utf8NoBom)
      Log "  [H9] inserted into SevenSigns.java"
    } else { Log "  [H9] WARNING: anchors not found in SevenSigns.java - the GM 'Next SS period' button will say so (tell Claude)." }
  } else { Log "  [H9] WARNING: SevenSigns.java not found: $ss7" }
  # H10 (Core 26.11, user 26.11: "online 0 in the bot clans - must not be"): a client-less bot is an online clan member for the core
  # (Clan.getOnlineMembers: siege flags at the start, siege skills of a leader on a level change, clan skills, announcements).
  $cm = Join-Path $Chron 'java\org\l2jmobius\gameserver\entity\clan\ClanMember.java'
  Apply-Hook $cm 'H10' 'return \(_player != null\) && _player\.isOnline\(\) && !_player\.isInOfflineMode\(\);' 'return (_player != null) && _player.isOnline() && (!_player.isInOfflineMode() || org.l2jmobius.gameserver.aibots.AiBotManager.getInstance().isBot(_player)); // AIBOTS-HOOK H10'
  # H11 (Core 26.11, user quiz 26.11): a bot's Shadow weapon spends its mana like a player's (the core skipped players without a client).
  $imt = Join-Path $Chron 'java\org\l2jmobius\gameserver\taskmanagers\ItemManaTaskManager.java'
  Apply-Hook $imt 'H11' 'if \(\(player == null\) \|\| player\.isInOfflineMode\(\)\)' 'if ((player == null) || (player.isInOfflineMode() && !org.l2jmobius.gameserver.aibots.AiBotManager.getInstance().isBot(player))) // AIBOTS-HOOK H11'
  # H12a-c (Core 26.11b, user quiz 26.11 "the craft lab, compressed time"): quest items of a lab bot x AiBotManager.questItemBonus (20; 1 for
  # everyone else) on top of QuestItemDropAmountMultiplier - Quest.giveItems (the count) and Quest.giveItemRandomly (min / max amounts).
  $qj = Join-Path $Chron 'java\org\l2jmobius\gameserver\mechanics\script\Quest.java'
  Apply-Hook $qj 'H12a' 'finalCount = \(int\) \(count \* RatesConfig\.QUEST_ITEM_DROP_AMOUNT_MULTIPLIER\);' 'finalCount = (int) (count * RatesConfig.QUEST_ITEM_DROP_AMOUNT_MULTIPLIER * org.l2jmobius.gameserver.aibots.AiBotManager.questItemBonus(player)); // AIBOTS-HOOK H12a'
  Apply-Hook $qj 'H12b' 'int minAmountWithBonus = \(int\) \(minAmount \* RatesConfig\.QUEST_ITEM_DROP_AMOUNT_MULTIPLIER\);' 'int minAmountWithBonus = (int) (minAmount * RatesConfig.QUEST_ITEM_DROP_AMOUNT_MULTIPLIER * org.l2jmobius.gameserver.aibots.AiBotManager.questItemBonus(player)); // AIBOTS-HOOK H12b'
  Apply-Hook $qj 'H12c' 'int maxAmountWithBonus = \(int\) \(maxAmount \* RatesConfig\.QUEST_ITEM_DROP_AMOUNT_MULTIPLIER\);' 'int maxAmountWithBonus = (int) (maxAmount * RatesConfig.QUEST_ITEM_DROP_AMOUNT_MULTIPLIER * org.l2jmobius.gameserver.aibots.AiBotManager.questItemBonus(player)); // AIBOTS-HOOK H12c'
  # H13a-b (Core 27.11d, user 27.11: "no attack animation on the gates - people, bots, machines"; quiz: "the core hook H13"): a door goes to
  # the client as a gate (DoorInfo 0x4C, as the classic Interlude cores send it) and not as a static object (StaticObjectInfo 0x99) -
  # AiDoorPacket.info; the GM switches back with //aibot doorpacket mobius (no rebuild).
  $door = Join-Path $Chron 'java\org\l2jmobius\gameserver\entity\actor\instance\Door.java'
  Apply-Hook $door 'H13a' 'final StaticObjectInfo su = new StaticObjectInfo\(this\);' 'final org.l2jmobius.gameserver.network.serverpackets.ServerPacket su = org.l2jmobius.gameserver.aibots.AiDoorPacket.info(this); // AIBOTS-HOOK H13a'
  Apply-Hook $door 'H13b' 'player\.sendPacket\(new StaticObjectInfo\(this\)\);' 'player.sendPacket(org.l2jmobius.gameserver.aibots.AiDoorPacket.info(this)); // AIBOTS-HOOK H13b'
  # H14 (Core 27.11e, user quiz 27.11 12:11: "the Interlude rule"): resurrection in a running siege. Mobius CT0 refused every one but
  # skill 2393 (a later chronicle's Blessed Scroll of Battlefield Resurrection, not in Interlude); Interlude: a defender while a control
  # tower stands, an attacker while his clan's flag stands (the two checks above it stay; no clan - still no).
  $cres = Join-Path $Chron 'java\org\l2jmobius\gameserver\mechanics\conditions\ConditionPlayerCanResurrect.java'
  Apply-Hook $cres 'H14' 'else\r?\n(\t+)\{\r?\n\t+canResurrect = false;\r?\n\t+if \(effector\.isPlayer\(\)\)\r?\n\t+\{\r?\n\t+effector\.sendPacket\(SystemMessageId\.IT_IS_NOT_POSSIBLE_TO_RESURRECT_IN_BATTLEFIELDS_WHERE_A_SIEGE_WAR_IS_TAKING_PLACE\);\r?\n\t+\}\r?\n\t+\}' "else // AIBOTS-HOOK H14 (Interlude: a defender while a control tower stands, an attacker while his flag stands)`r`n`${1}{`r`n`${1}`tcanResurrect = true;`r`n`${1}}"
  # H15 (Core 03.12, user 03.12: "an augmented weapon must not drop from a PK, bot or human"): Player#onDieDropItem skips an augmented item
  # (Item#isDropable lets it drop when AltAllowAugmentTrade = True - the Market's setting; the death drop does not depend on it any more).
  Apply-Hook $pl 'H15' '(\t+)(itemDrop\.isTimeLimitedItem\(\) \|\| // do not drop Time Limited Items)' "`${1}`$2`r`n`${1}itemDrop.isAugmented() || // AIBOTS-HOOK H15 (no augmented item at a death)"
  # H3: private messages to bots are delivered (datapack script; repo copy + running server copy).
  foreach ($cw in (Join-Path $Chron 'dist\game\data\scripts\handlers\chat\channels\ChatWhisper.java'), (Join-Path $Server 'game\data\scripts\handlers\chat\channels\ChatWhisper.java')) {
    Apply-Hook $cw 'H3' 'if \(\(receiver\.getClient\(\) == null\) \|\| receiver\.getClient\(\)\.isDetached\(\)\)' 'if (((receiver.getClient() == null) || receiver.getClient().isDetached()) && !org.l2jmobius.gameserver.aibots.AiBotManager.getInstance().isBot(receiver)) // AIBOTS-HOOK H3'
  }

  # 4. Configs (02.12, ADR-0011): the core tree's copy always gets the project's value; the server's only when it is still the one the
  #    project wrote (record server\setup_state\rules_written.txt, the core copy) - a value the user changed is kept (a log line).
  Log "`n== 4. Configs =="
  $keepScript = Join-Path $PSScriptRoot '10_rules_keep.ps1'
  if (-not (Test-Path -LiteralPath $keepScript -PathType Leaf)) { throw "setup\10_rules_keep.ps1 not found - the setup folder is incomplete; update the project again (setup\23_update.bat) or take the whole folder." }
  . $keepScript
  Open-L2Keep -Server $Server -DistDir (Join-Path $Chron 'dist') -Step '09'
  $null = Set-L2Rule 'game\config\Custom\AutoPlay.ini' 'EnableAutoPlay' 'True'
  $null = Set-L2Rule 'game\config\Custom\AutoPlay.ini' 'AssistLeader' 'True'     # bot in a party follows/assists the leader
  $null = Set-L2Rule 'game\config\General.ini' 'GlobalChat' 'GLOBAL'            # "!" shout heard by everyone
  $null = Set-L2Rule 'game\config\General.ini' 'TradeChat' 'GLOBAL'             # "+" trade heard by everyone
  $null = Set-L2Rule 'game\config\Player.ini' 'UnstuckInterval' '20'            # /unstuck: 20 s instead of 5 min (user, 06.11)
  $null = Set-L2Rule 'game\config\Player.ini' 'AltWeightLimit' '10000'          # Core 17.11 (user: "weight off completely"): x10000 - the load stays ~0 %, no penalty ever (was x100, 15.11)
  $null = Set-L2Rule 'game\config\Player.ini' 'MaximumSlotsForNoDwarf' '250'    # Core 17.11 (user): 250 bag slots for everyone
  $null = Set-L2Rule 'game\config\Player.ini' 'MaximumSlotsForDwarf' '250'
  $null = Set-L2Rule 'game\config\Custom\OfflineTrade.ini' 'OfflineDisconnectFinished' 'False' # Core 15.11e: a sold-out store never takes a client-less character (a bot) out of the world
  # 02.12 (owner quiz, ADR-0014): retail like Mobius - augmented items neither drop on PK death nor trade / sell / go on the Market
  # (one core flag for all four); was True since Core 15.11e. A user's own value is kept (Set-L2Rule, ADR-0011); a launcher setting later.
  $null = Set-L2Rule 'game\config\Player.ini' 'AltAllowAugmentTrade' 'False' -Was 'True'

  # 5. Build
  Log "`n== 5. Ant build =="
  $jdk = (Get-ChildItem (Join-Path $Root 'tools') -Directory -Filter 'jdk-27*' | Select-Object -First 1).FullName
  $ant = (Get-ChildItem (Join-Path $Root 'tools') -Directory -Filter 'apache-ant-*' | Select-Object -First 1).FullName
  $env:JAVA_HOME = $jdk; $env:ANT_HOME = $ant; $env:PATH = "$jdk\bin;$ant\bin;$env:PATH"
  # Core 15.11g: a build stopped half-way (the window closed while Ant zips) leaves a broken build\*.zip and zip*.tmp - the next Ant run builds the jars, then
  # fails "Problem reading ...L2J_Mobius_CT_0_Interlude.zip" and nothing is deployed (15.11 23:41). They are removed first.
  foreach ($old in @(Get-ChildItem (Join-Path $Repo 'build') -File -ErrorAction SilentlyContinue | Where-Object { ($_.Name -like '*.zip') -or ($_.Name -like 'zip*.tmp') })) {
    try { Remove-Item $old.FullName -Force -ErrorAction Stop; Log "  removed old $($old.Name)" }
    catch { throw "Cannot delete $($old.FullName) (open in another program?) - close it or delete it by hand, then run again." }
  }
  Push-Location $Chron
  $out = cmd /c "ant -f build.xml 2>&1"; $rc = $LASTEXITCODE
  Pop-Location
  $out | Where-Object { $_ -match 'error|warning: \[|BUILD|aibots|Total time' } | Select-Object -First 60 | ForEach-Object { Log "  $_" }
  if ($rc -ne 0) { $out | Select-Object -Last 40 | ForEach-Object { Log "  $_" }; throw "Ant build failed ($rc)" }

  # 6. Deploy jars
  Log "`n== 6. Deploy jars =="
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  $zipPath = Join-Path $Repo 'build\L2J_Mobius_CT_0_Interlude.zip'
  $libs = Join-Path $Server 'libs'
  $bak = Join-Path $libs ("backup_" + (Get-Date -Format 'yyyyMMdd_HHmmss'))
  New-Item -ItemType Directory -Force -Path $bak | Out-Null
  $zip = [IO.Compression.ZipFile]::OpenRead($zipPath)
  try {
    foreach ($name in 'libs/GameServer.jar', 'libs/LoginServer.jar') {
      $entry = $zip.GetEntry($name)
      if (-not $entry) { throw "$name not in build zip" }
      $target = Join-Path $Server ($name -replace '/', '\')
      if (Test-Path $target) { Copy-Item $target $bak -Force }
      [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target, $true)
      Log "  $name -> $target ($([math]::Round($entry.Length/1MB,2)) MB)"
    }
  } finally { $zip.Dispose() }
  Log "  old jars backed up to $bak"
  New-Item -ItemType Directory -Force -Path (Join-Path $Server 'game\data\aibots') | Out-Null

  # 7. Knowledge base for the bots (zones, items, skills...) -> server\game\data\aibots\kb
  Log "`n== 7. Deploy KB =="
  $kbDst = Join-Path $Server 'game\data\aibots\kb'
  New-Item -ItemType Directory -Force -Path $kbDst | Out-Null
  # 02.12 (ADR-0011): a file the user changed is saved to server\backup\user_edits_<time> before it is replaced (setup\10_rules_keep.ps1).
  $kbFiles = @(Get-ChildItem -LiteralPath (Join-Path $Root 'kb') -Filter *.json -File)
  foreach ($f in $kbFiles) { $null = Install-L2File $f.FullName (Join-Path $kbDst $f.Name) ('game\data\aibots\kb\' + $f.Name) }
  Log "  copied $($kbFiles.Count) KB files to $kbDst"

  # 7b. U4: the route map editor page (Leaflet, local - no internet) -> server\game\data\aibots\map; opened at http://127.0.0.1:<MapPort>/
  $webSrc = Join-Path $Root 'src\aibots\web'
  if (Test-Path -LiteralPath $webSrc) {
    $webDst = Join-Path $Server 'game\data\aibots\map'
    New-Item -ItemType Directory -Force -Path $webDst | Out-Null
    $webCount = 0
    foreach ($f in Get-ChildItem -LiteralPath $webSrc -Recurse -File) {
      $webRel = $f.FullName.Substring($webSrc.Length).TrimStart('\')
      $null = Install-L2File $f.FullName (Join-Path $webDst $webRel) ('game\data\aibots\map\' + $webRel)
      $webCount++
    }
    Log "  map editor page: $webCount files to $webDst"
  } else {
    Log "  WARNING: no $webSrc - the map editor page is missing"
  }
  # The record of steps 4 and 7 (step 10 below reads it and keeps its own).
  Save-L2Keep
  Write-L2KeepSummary

  # 8. Server rules (rates, auto-learn, rule C1, town NPCs, events) - separate script, also runnable alone.
  Log "`n== 8. Server rules (setup\10_server_rules.ps1, own log logs\10_server_rules.log) =="
  # 02.12 (ADR-0011 sections 9, 10): a failed step 10 fails the build (step 23 and the wizard read SETUP 09 only). Step 10 is judged by
  # its exit code and by the last "SETUP 10 FINISHED / FAILED" line of a log written by this run (its header time not older than the start
  # of this step) - an old log that step 10 could not write anew never counts.
  $global:LASTEXITCODE = 0
  & (Join-Path $PSScriptRoot '10_server_rules.ps1')
  $code10 = $LASTEXITCODE
  $log10 = Join-Path $PSScriptRoot 'logs\10_server_rules.log'
  $text10 = ''
  if (Test-Path -LiteralPath $log10 -PathType Leaf) { $text10 = [IO.File]::ReadAllText($log10) }
  $head10 = [regex]::Match($text10, '^10_server_rules (\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})')
  $fresh10 = $false
  if ($head10.Success) {
    $time10 = [DateTime]::ParseExact($head10.Groups[1].Value, 'yyyy-MM-dd HH:mm:ss.fff', [Globalization.CultureInfo]::InvariantCulture)
    $fresh10 = ($time10 -ge $Started09.AddMilliseconds(-1))
  }
  if ($fresh10) { Add-Content -LiteralPath $LogFile -Value $text10 -Encoding UTF8 }
  else { Log "  logs\10_server_rules.log was not written by this run (step 10 exit code $code10)" }
  $ends10 = [regex]::Matches($text10, '(?m)^SETUP 10 (FINISHED|FAILED)')
  if ((-not $fresh10) -or ($code10 -ne 0) -or ($ends10.Count -eq 0) -or ($ends10[$ends10.Count - 1].Groups[1].Value -ne 'FINISHED')) { throw 'step 10 failed - see 10_server_rules.log' }

  # 9. Core 18.11e (user 18.11: "the game panel is small again, nothing fits"): the client's interface.xdat was found as the original
  # (646 x 530, byte for byte the backup) after setup 13 had made it 1000 x 760 - checked at every build, setup 13 puts it back.
  Log "`n== 9. Client Alt+B window (client\system\interface.xdat) =="
  $xdat = Join-Path $Root 'client\system\interface.xdat'
  if (Test-Path $xdat) {
    $xb = [IO.File]::ReadAllBytes($xdat)
    $ww = if ($xb.Length -gt 4300) { [BitConverter]::ToInt32($xb, 4289) } else { 0 }
    $wh = if ($xb.Length -gt 4300) { [BitConverter]::ToInt32($xb, 4293) } else { 0 }
    if ($ww -gt 646) {
      Log "  the window is $ww x $wh - OK"
    } elseif ($ww -eq 646) {
      Log "  the window is the client's own 646 x 530 again - setup 13 makes it wide (own log logs\13_board_window.log)"
      & (Join-Path $PSScriptRoot '13_board_window.ps1')
      $l13 = Get-Content (Join-Path $PSScriptRoot 'logs\13_board_window.log') -Raw
      Add-Content -LiteralPath $LogFile -Value $l13 -Encoding UTF8
      if ($l13 -match 'SETUP 13 FAILED') { Log "  WARNING: the window was NOT changed - close the game and run setup\13_board_window.bat" }
    } else {
      Log "  WARNING: interface.xdat has an unknown Alt+B window ($ww x $wh) - not changed; setup\13_board_window.bat tells more"
    }
  } else {
    Log "  no $xdat - skipped"
  }

  # 10. 03.12: the record of this build - the inputs as they were at its start (a file changed during the build shows as changed).
  Log "`n== 10. Build record =="
  try { Save-L2BuildRecord $buildRecord $buildSnapshot.Text }
  catch { throw "Cannot write the build record server\setup_state\bots_built.txt - $($_.Exception.Message)" }
  Log "  build record: $($buildSnapshot.Count) files -> server\setup_state\bots_built.txt"

  Log "`nSETUP 09 FINISHED - start the server (start_server.bat); log must contain 'AiBotManager: initialized'."
} catch {
  Log "`nSETUP 09 FAILED: $($_.Exception.Message)"
  # 02.12 (quiz): a failed step exits with code 1 (step 23 and the .bat read it); the lock is let go first.
  $StepLock.Dispose()
  exit 1
}
$StepLock.Dispose()
