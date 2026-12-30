## 18zz. Core 04.12: проклятое оружие, красные у стражи и сброс кармы, бои за место раундами со сбором своих, пет, SoE не под мобом, бег, закрытые квесты профы (2026-12-04, разбор прогона 03.12 → 04.12 и квиз, 5 раундов)

Повод: разбор прогона 03.12 → 04.12 (проект `claude/run_2026-12-04.md`) и квиз владельца 04.12 («Журнал решений»). Было: долг возврата другу снимался в начале
встречи; 14 из 22 квестов 2-й профы закрыты для всех (`stalledToAll`), их всё равно брали; 306 из 837 паник стояли до смерти; Akamanah «удалён» дропом с ПК через
30 мин; красный без дороги к мобам (остров, дороги в обход городов) — часами; бой за место: 1 смерть — уход на час, голосование о мести.

**Проклятое оружие** (`AiCursed`, тело: `CursedWeaponsManager` / `CursedWeapon` — геттеры, `World`, `Item`, `Player#doPickupItem`; бой — `AiCombat.engage`, путь —
`AiMove` / `AiJourney`). `tick` из `AiBot.tick` после бега от мобов (не в своём бою): раз в 30 с `dispatch`; держатель — `holderTick`; иначе `pickupTick`, `hunterTick`.
- Держатель: ближайший игрок в `HOLDER_RANGE` 3 000 (не мёртв, не в мирной зоне, не олимпиада, не невидимый ГМ, не `AiCombat.own`, не `isFriendOf`) — `engage`; никого —
  охота как обычно. `AiCombat.white(me, foe)` = false у держателя (ядро: `onKillUpdatePvPKarma` → `increaseKills`, кармы нет) — `whiteStop` его не останавливает.
  Карма держателя — оружия: `AiBot.karmaClock` и `AiHunt.guardTick` его не трогают.
- Волна (`wave`): держатель — бот или живой; подходящие — боты в игре, свободные (`free`: не держатель, не SoE, не осада / РБ / фестиваль / встреча / олимпиада / ивент),
  не его сторона, `strongEnough` (уровень ≥ держателя − `HUNTER_LEVEL_GAP` 5), без заказа. `waveSize` = ⌈25 %⌉ (≥ 1); группы — пати целиком или одиночка, желание
  группы — максимум `wish` (0,4 смелость + 0,4 агрессия + 0,2 жадность) + случайное до 0,2; берутся по убыванию, пока не набрано. Заказ `Order(weaponId, holder, until)`,
  `huntMs` 15–30 мин случайно на группу. `waveDue`: следующая волна — через `WAVE_GAP_MS` 45 мин, новый держатель — через 15.
- Охотник (`hunterTick`): держатель мёртв / не в игре / сменился на своего / время вышло — заказ снят, `getMove().reset()`; в `FIGHT_RANGE` 2 000 — `engage`; до 6 000 —
  `bot.go`; дальше — `AiJourney.toPoint` (ГК, SoE), путь не найден — заказ снят. `hunting(bot)` — для чужих проверок занятости (`AiFeudMuster.free`).
- Меч на земле (`pickupTick`): `isDropped && !isActivated`, бот в `PICKUP_RANGE` 2 500 и ближайший свободный бот к предмету (`nearestFree`) — идёт и `doPickupItem`; ядро
  активирует (`addItem` → `activate`), бот — держатель. `AiPkDrop` проклятое не пишет в учёт и не удаляет (`scan`, `sweep`).

**Красные** (`AiKarma` — `washReachable(found, walkCost, straight)`: зона найдена, у неё есть дорога, не дальше `WASH_FAR` 20 000; `guardsDue(noWaySince, now)` —
`GUARD_AFTER_MS` 5 мин; `resetDue(since, now, cursedHolder)` — `KARMA_RESET_MS` 30 мин). `AiHunt.karmaHunt`: нет пути — часы `_noWashSince`; `guardTick` (до охоты):
бег к страже — `_guardRun`, `AiMove.setRedTownOk(true)` (город не запрещён, стража не обходится, дорога через города), паника выключена, ближайший `Guard` в
`GUARD_SEARCH` (иначе — к точке ближайшего города) → `go` / `setIntentionAttack`. Карма ушла (`karmaCleared`) — всё назад. `AiBot.karmaClock` (каждый тик): красный с
`_karmaSince`; `resetDue` — `Player#setKarma(0)`, событие, java0.

**Место смерти и возврат** (`AiPkDrop`). Хозяин после воскрешения идёт к месту смерти с любой дальности: ближе `OWN_JOURNEY_RANGE` 6 000 или красный — пешком,
дальше — `travelOwn` через `AiJourney` (ГК); `placeChecked` — в `PLACE_CHECKED` 350: поднял, что лежит, или запомнил «подобрали / исчезло». Возврат другу: `Debt.meetingSince`
— встреча RETURN идёт, долг держится; `AiMeet.end` → `onReturnEnd(finder, owner, success)`: успех — долг закрыт, провал — повтор через `RETRY_MS` 2 мин;
`stillOwed`: боту `RETURN_BOT_MS` 20 мин, живому `RETURN_PLAYER_MS` 60 мин, потом себе; встреча без итога `MEETING_LOST_MS` 15 мин — как провал.

**Бой за место раундами** (`AiFeud` — раунды и конец, `AiFeudMuster` — сбор своих; логика: геттеры, `World.getPlayer`; действия — методы ботов).
- Вражда — `AiRival.Feud` (поля Core 04.12: `newcomer` 1 / 2, `maxMs`, `roundStart` (0 — между раундами), `roundDeathsA / B`, `drawSince`, `streakSide / streak`, `rounds`,
  `aloneSince`, `fallen` — павшие боты, ещё не вернувшиеся, `musterA / musterB`). Реестр — `AiRival.FEUDS` (`register`, `enlist` — соклановец на сторону, `close`).
- Начало: спор за мобов (`AiRival.attack`: пришедший — сторона забравшего, `maxMs = feudMs(обе 70+ A / S)`) или `AiFeud.onBotKilled` (слушатель смерти
  `AiBotManager`, до мести клана и `AiConflict`): бот убит игроком в поле — сторона a = `sideOf(жертва)`, b = пати убийцы в `OFFENDER_RANGE` 1 500 + бившие жертву там же;
  пришедший — убийцы. Нет: уже во вражде (жертва или убийца), своя сторона, осада / РБ / фестиваль / олимпиада / ивент / дуэль, PvP- или осадная зона, вар в обе стороны,
  держатель меча (любой из двух), красная жертва, лаборатория, пати живого, `AiConflict.yields`. Два охотника за мечом (25.12, ADR-0111: `AiCursed.huntDeath` в слушателе
  смерти `AiBotManager`; охота считается ещё `HUNT_AFTER_MS` 3 мин после конца, `endHunt` / `HUNT_ENDED`) — нет ни вражды, ни мести клана, ни
  `AiConflict`; взаимный вар считается. Перемирие — `AiCursed.truce` (спрашивают `AiCombat`: `engage`, `onDamage`, `petAttackedBy`, `helpFriend`, `fightTick`,
  `SWITCH`), `holderAlone` — друзья бота-держателя в стороне. Сбор — `AiCursed.charging` (раз в секунду на меч): ждут в `WAIT_RANGE` 3 800, атака от
  `gatherNeed` (15 или 60 % живых), через `GATHER_MS` 90 с или когда держатель напал сам; меньше трети — снова сбор. Пати жертвы у места — сразу в бой (`rally` обеих сторон).
- `watch` (из `AiRival.tick` любого бойца, не чаще раза в секунду, и после каждой смерти): `maxMs` вышло — `finish(0)`. Между раундами: обе стороны стоят у места
  (`standing`: жив, не в мирной зоне, в `FEUD_RANGE` 3 000) — `startRound` (`rally` обеих); одна стоит, другая не идёт (`coming`: нет сбора и павших) `LEFT_MS` 3 мин —
  `finish(ушедшая)`. В раунде — `roundLoser(стоятA, стоятB, смертиA, смертиB, ≥ ROUND_MS 5 мин)`: никого у одной — она; обе пусты — по смертям, поровну `GONE` (раунд ждёт);
  время — больше смертей, поровну `DRAW` (не в счёт, новый раунд). Решён — `streakAfter`; `LOST_IN_A_ROW` 2 — `finish(проигравшая)`; иначе обе стоят — сразу следующий,
  нет — пауза. `drawOver` (`NO_WINNER_MS` 10 мин боя с `drawSince`) — `finish(0)`.
- `finish(f, leaver, why)`: `AiRival.close`; 0 — `leaver(потериA, потериB, newcomer)`; уходящие — `AiConflict.giveWay(bot, стоящий, f.zone, why)` (перемирие + зона вражды на
  час), остающиеся — `AiConflict.truce`, глава биографии; хроника; java0. `AiRival.noAnswer` (белый не ответил) — `finish(молчащая)`.
- Павший (`AiFeudMuster.tick` из `AiBot.tick` после фестиваля, до встреч): воскрешён у места — снова в бою; вдали и белый — `call`: враги у места (нет — в игре), `revengeAlone`
  (один и не выше на `SOLO_LEVEL_GAP`+1) — сбор из одного; иначе боты его стороны не у места (вдали или в городе, `free`) + сокланы (`clanHelpers`: врагов + 1 − своих, до
  `CLAN_HELP_MAX` 4; без пати, не долг клана / встреча / другая вражда, уровень ≥ сильнейший враг − 5, не уступил врагу), сокланы — `enlist`. Один против группы —
  `finish(своя)`. Сбор `Muster` (точка — где павший, имя места): `nextPhase` GATHER (все в `GATHER_NEAR` 700 или `GATHER_MS` 5 мин) → BUFF (`BUFF_MIN_MS` 20 с без сделок
  или `BUFF_MAX_MS` 90 с; каждый у точки — `AiBuffs.shopForFight` один раз; баферы пати бафают сами — `AiCombat.partyBuff`) → GO (все сразу, `AiClanDuty.travel`).
  У места (`ARRIVE` 900) — `arrived`: из сбора и павших, `AiHunt.revengeAt(зона, точка, до конца вражды)`, `fightWhenFree` ближайшего врага. Красный, осада, РБ,
  фестиваль, олимпиада — выходит из сбора; бой — сбор ждёт. Слова — чат пати / клана.
- `AiConflict.onKilled`: смерть во вражде (`AiRival.enemies`) — в журнал, но не уход; `AiClanRecruit.onMemberKilled` — отряд мести клана не шлётся. Убраны:
  `AiRival.FEUD_MAX_MS`, `REVENGE_MS`, `Loss`, `afterLoss` (голосование), `revengeWill`, `goRevenge`, `leavePlace`, `dropRevenge`, `end`; `AiConflict.feudTimedOut / settle /
  done`. `AiBuffs.shopForFight(p)` — `shop(p, now, true)` при `freeToSell` (член управляемой пати тоже; пати с бафером `shop` пропускает сам).

**Пет** (`AiHunt`): `defendPets` (в охоте, до выбора моба) — моб на пете своём / пати в `PET_GUARD_RANGE` 1 500 (`petThreat`, `hitsPet`) — бой с ним; `watchPetAttackers`
(каждый тик, любой режим) — игрок (или его пет), бьющий пета, → `AiCombat.petAttackedBy` (свой / лимиты — нет; персона, `decide`); `AiBot.findThreat` (пати в ASSIST) —
`petThreat` первым.

**SoE / unstuck не под мобом** (`AiBot.startEscape`): мобы на боте — `_clearing` вместо чтения, `clearTick` → `AiHunt.clearChasers(player, runOut)`: `killFirst(сколько,
HP бота, HP слабейшего, на сколько выше)` — бой; нет — `runFrom`; никого — `beginReading`; после `CLEAR_RUN_MS` 60 с бега бьётся с тем, что на нём, читает — когда никого. `isReadingEscape()` — только само чтение
(`AiCombat.onDamage`, `AiPet`); свой бой отменяет очистку (`breakEscape`).

**Бег** (`AiHunt.runFrom`): `newFleePoint(есть, до неё, движется, с установки)` — новая точка только если нет, достигнута (< 200) или `FLEE_PATH_WAIT_MS` 3 с без
движения; тогда `straightPoint` — прямой бег ядром на `STRAIGHT_RUN` 900 / 600 / 350 (`canMoveToTarget`), нет — новая точка. `AiCombat.support` — без хила, пока бежит.

**Квесты профы** (`AiQuest`): `choose` — квест, закрытый для всех ботов (`stalledToAll`), как брошенный: пропуск; `proofPick` — тоже (не держит бота вне пати через
`professionFocus`); все закрыты — `_profByQuest = false`, покупка. ADR-0058 (13.12): «закрыт для всех» убран — квест профы выпадает
только по собственному отказу бота (`_banned`); покупка — когда бот сам отказался от каждого.

**Лог.** PVP: «CURSED HOLDER (id, kills K) attacks X», «CURSED HUNT: X holds … - goes for him for N min», «CURSED HUNT over: …», «FEUD STARTED by the death of …», «FEUD
ROUND N starts: …», «FEUD ROUND N lost by […] (standing …, deaths …) - K in a row», «FEUD ROUND N - a draw …», «FEUD: fell, N enemies … - comes back alone / calls … to …»,
«FEUD GATHERING at …: all here / time up …», «FEUD GATHERING: sets off …», «FEUD: back at the place …», «FEUD OVER (…): we leave … / the place … is ours …»; ZONE: «GUARD RUN:
karma …», «KARMA CLOCK: red now …», «KARMA RESET by force: …»; TELEPORT: «wants … but N monster(s) on it - kills / runs off first …», «nobody on it after N s - reads …»;
java0.log: «AiCursed: X (Lv) picked up …», «AiCursed: … is held by X … - N of M fitting bot(s) go for him: […]», «AiFeud: the feud over … is over (…): […] leave, […] stay; losses
a:b, rounds N, M min.», «AiBot: X karma K reset by force 30 min after it came».

**Харнесс** `tools\feud_test\FeudTest.java` (пакет модуля; без игры, БД и KB): числа квиза, `roundLoser`, `streakAfter`, `drawOver`, `feudMs`, `leaver`, `revengeAlone`,
`clanHelpers`, `nextPhase`, `AiCursed.waveSize / strongEnough / huntMs / wish / waveDue`, `AiKarma.washReachable / guardsDue / resetDue`, `AiPkDrop.stillOwed /
placeChecked`, `AiHunt.killFirst / newFleePoint`. 04.12: ALL OK, 86. `PvpKarmaTest` — `AiFeud.ROUND_MS` вместо `FEUD_MAX_MS`: ALL OK, 43.

**Файлы.** Новые: AiCursed (тело), AiFeud (логика), AiFeudMuster (логика), `tools\feud_test\FeudTest.java`. Изменены: AiRival (`Feud` — раунды, `register`, `enlist`, `close`,
`rally`; голосование убрано), AiConflict (`giveWay(…, zone, …)`, `onKilled`), AiBuffs (`shopForFight`), AiBotManager (`AiFeud.onBotKilled`), AiClanRecruit (`onMemberKilled`),
AiCombat (`white`, `petAttackedBy`, `support`, `onDamage`), AiBot (`AiCursed.tick`, `AiFeudMuster.tick`, `karmaClock`, очистка перед SoE, `findThreat`), AiHunt (`guardTick`,
`runFrom`, `killFirst`, `clearChasers`, `defendPets`, `watchPetAttackers`), AiKarma, AiMove (`setRedTownOk`), AiPkDrop (место смерти, долг до итога встречи, проклятое),
AiMeet (`end` → `onReturnEnd`), AiPet, AiQuest (`choose`, `proofPick`), `tools\pvp_karma_test\PvpKarmaTest.java`.

### Core 04.12b: вспышка вместо эффекта меча (H16); сначала добить всех, кто бьёт бота, пета и группу (H17, 2026-12-04, квиз 04.12b)

Повод: вылет клиента пользователя проекта при подъёме Akamanah ботом рядом (`APawn::SpawnNTransientEffect` ← `SocialActionPac`) и «боты держат на себе пачку мобов
и идут бить следующего» (владелец 04.12). Ответы — STATUS «Журнал решений» 04.12 (Core 04.12b).

**Вылет** (крючок H16, из модуля ничего). `CursedWeapon#activate` шлёт `SocialAction 17`; клиент Interlude (`engine.dll`: `OnSocialAction` 17 → эффект 20005) грузит
эффект подъёма по оружию пешки — `LineageEffect.it_zariche_levelup` (8190) или `LineageEffect.e_u540_levelup` (8689); клиент без него падает. H16 шлёт 15 (левел-ап,
есть у всех). Аура держателя (`FNCursedWeaponEffect` по уровню меча в CharInfo / UserInfo) не тронута (Core 12.12: выключена
настройкой — раздел 18zzo, крючок H20a–c).

**Бьющие** (`AiHunt`, тело). `pressing(me)`: `Monster` в `PRESS_RANGE` 1 500, жив, не `isRaid` / `isRaidMinion`, `isTargetable`, не в мирной зоне, `isAutoAttackable(me)`, не в
`_pressIgnore`, и `pressTier(me, victimOf(m), ownOnly) ≥ 0`: `TIER_ME` 0 — бот, `TIER_MY_PET` 1 — его пет, `TIER_SUPPORT` 2 — хил / баффер / маг пати, `TIER_MATE` 3 — другой
член пати, `TIER_MATE_PET` 4 — пет члена пати; член и его пет — в `PRESS_MATE_RANGE` 1 500 от бота; `ownOnly` (`AiGroup.supportOnly` — хил / баффер управляемой пати
ботов) — только 0 и 1. `pressTarget(me, press, keep)`: вид `Press(id, доля HP, ряд, дистанция)` → `choosePress(press, keepId, leaderTargetId, member)` (чистая): член пати —
цель лидера пати, если она из бьющих; затем `keep`, если из бьющих; затем `pressBefore` (член — по ряду, потом меньше доля HP; лидер / одиночка — меньше доля HP;
поровну — ближе). Слежение: `_pressFocusId / Since / Hp`; `pressStuck(since, now, hpStart, hpNow)` — та же цель `PRESS_STUCK_MS` 30 с и HP не ниже, чем при выборе —
в `_pressIgnore` на `PRESS_IGNORE_MS` 2 мин, выбор заново без неё.
- Автоплей ядра — H17a–b (розетка `AutoPlayTaskManager.AIBOTS_TARGET`, Core 04.12c) → `AiBotManager.autoPlayTarget(player, creature)` (static; не бот — `creature`; исключение — `creature`) → `AiHunt.autoPlayTarget(me, picked)`:
  мёртв, держатель меча, `picked` не моб — `picked`; бьющих нет — `picked`; иначе `pressTarget(me, press, me.getTarget())`. Зовётся в потоке автоплея (700 мс), только когда
  у бота нет годной цели или цель бьёт другого (`creature.getTarget()` не он и не пусто).
- Тик: `focusAttacker(player)` = `focusPress(player, pressing(player))` — цель не та — `setTarget`, пет на неё (`petsAt`), `getMove().reset()`; `hunt` — бьющие есть →
  `focusPress` и выход (ни `findTarget`, ни `engage`, ни брожения, ни смены слабой / квестовой цели); член пати в HUNT (`tick`, ветка «assists the leader») —
  `focusAttacker`; `AiBot.findThreat` (ASSIST) — после `peelTarget` и `petThreat`: `pressTarget`, потом цель лидера; `rest` — не садится, сидящий встаёт при `pressed`;
  `travel`, `townReplan`, `dungeonWalk` — `isUnderAttack() || pressed`; `AiPull.tick` — пулл не начинается при `bot.getHunt().pressed(me)`. `attackers()` убран.
- Лог (debug COMBAT / HUNT): «PRESS: the autoplay picked X - takes Y on <имя> (N on me / the party)» (не чаще 5 с), «PRESS: N monster(s) on me / the party - no new target …»
  (не чаще 10 с), «fights the attacker first: X on <имя> (was …; N on me / the party)», «PRESS: X on <имя> lost no HP in 30 s (out of reach?) - not counted for 2 min».
- Харнесс `tools\press_test\PressTest.java` (пакет модуля; без игры, БД и KB): числа квиза, `choosePress`, `pressStuck`. 04.12: ALL OK, 22.
- Файлы: AiHunt (`pressing`, `pressTier`, `pressTarget`, `choosePress`, `pressStuck`, `autoPlayTarget`, `focusAttacker`, `hunt`, `rest`, `travel`, `townReplan`, `dungeonWalk`,
  `tick`), AiBot (`findThreat`), AiBotManager (`autoPlayTarget`), AiPull (`tick`), `setup\09_build_bots.ps1` (H16, H17), `tools\press_test\PressTest.java` (новый).

### Core 04.12c: крючок H17 — «розетка» ядра, а не вызов модуля (2026-12-05, проверка PR коллегой, квиз владельца 05.12)

Повод: коллега 04.12 — после обновления на `dev` (крючки H16, H17 вставлены, сборка зелёная) переход в мастере на `main` / `stage` падает: модуль заменяется версией
без `AiBotManager.autoPlayTarget`, а H17 в ядре остаётся (шаг 09 крючки только добавляет — долг #17, записан 03.12 «до первого нового крючка», ADR-0008 «Последствия»);
компиляция ядра в шаге 09 падает, шаг 23 — FAILED, повтор тоже; назад — `23_update_undo.bat`. Касается любого, кто собрал `dev` и переключается на старую ветку.
- **H17a** (после `private static final Integer AUTO_ATTACK_ACTION = 2;`): `public static volatile java.util.function.BiFunction<Player, Creature, Creature> AIBOTS_TARGET;` —
  только типы ядра и JDK. **H17b** (перед `// New target was assigned.`): копия поля в локальную переменную, `creature = (копия == null) ? creature : копия.apply(player, creature);`.
- Модуль: `AiBotManager.plugAutoPlayTarget()` (из `init` после `AiData.loadKb`) — `AutoPlayTaskManager.class.getField("AIBOTS_TARGET").set(null, AiBotManager::autoPlayTarget)`;
  поля нет (ядро без крючка) — предупреждение в java0, боты без «сначала бьющие» в автоплее (тик охоты `focusAttacker` работает и так). Модуль `main` / `stage` поле не
  трогает — оно `null`, автоплей ядра как в Mobius.
- Шаг 09: перед H17a–b вынимает строку первого H17 (`creature = org.l2jmobius.gameserver.aibots.AiBotManager.autoPlayTarget(player, creature); // AIBOTS-HOOK H17` и пустую
  строку за ней; лог `[H17] the first H17 … taken out`) — у тех, кто уже собрал `dev` с первым H17. Повторный запуск — `[H17a] / [H17b] already present`, файл не меняется.
- Кто уже стоит на `main` / `stage` с упавшей сборкой (первый H17 в ядре, а шаг 09 этой ветки его не знает): назад на `dev` (`23_update_undo.bat` или мастер), обновить
  `dev` с этим фиксом (шаг 09 вынет первый H17), потом снова переход. Или руками: `git -C L2J_Mobius checkout -- L2J_Mobius_CT_0_Interlude/java/org/l2jmobius/gameserver/taskmanagers/AutoPlayTaskManager.java`
  и шаг 09 этой ветки.
- Правило для новых крючков — CLAUDE.md 4.5. Общий фикс долга #17 (шаг 09 / 23 возвращает файлы ядра к чистому виду перед вставкой крючков своей версии) — задача
  в STATUS, с коллегой.
- Проверка: регэкспы шага 09 на исходнике a4c31517 — чистое ядро (H17a, H17b вставлены), ядро с первым H17 (вынут, итог = чистое + H17a–b), повтор (без изменений);
  `AutoPlayTaskManager.java` с H17a–b и `CursedWeapon.java` с H16 собраны **без классов модуля** (как на `main` / `stage`) — 0 ошибок; модуль + ядро — 0 ошибок;
  `PressTest` + розетка (поле static volatile, тип `BiFunction`, пусто до старта, `plugAutoPlayTarget`, не бот — выбор ядра) — ALL OK, 28; без крючка в ядре харнесс
  пишет «the core has no AutoPlayTaskManager.AIBOTS_TARGET»; `FeudTest` — ALL OK, 86.
- Файлы: `setup\09_build_bots.ps1` (H17 → вынуть первый, H17a, H17b), AiBotManager (`plugAutoPlayTarget`, `init`), `tools\press_test\PressTest.java`, CLAUDE.md (4.5).

### Банка HP при выключенном автобое (25.12, ADR-0121)

`AiReflex.potionOnFoot` зовёт `AiBot.pump` (0,6 с) раньше своих выходов. Условия: автобой выключен, бот бежит / отрывается от мобов / читает
свиток / идёт, не мирная зона, HP ниже `AiLimits.potionPercent`, `AiAct.canUseItems`. Выбор банки общий с автобоем — `AiReflex.hpPotion`. Где
правило молчит — `AiReflex.ownPotionRules`. Перезарядка — отметки ядра (предмет и скилл), поэтому с автобоем банка не удваивается.
Лог — `POTION`. Проверка без игры — `tools\flee_potion_test\run.ps1`.
