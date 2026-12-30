## 18zx. Core 03.12: цепочки PvP короче, белых не добивают, красные моются на своих мобах и не ходят в город, дроп со смерти игрока поднимают и возвращают (2026-12-03, разбор прогона 01.12–02.12 и квиз)

Повод: разбор прогона 01.12–02.12 (`Надейнные баги\2026-12-02 разбор прогона …`, STATUS): 56 % смертей — от игроков, ~1 025 в час, тысячи коротких цепочек «удар →
помощь → месть»; 1 632 смерти с кармой, 10 159 выпавших вещей; красные моются на мобах до уровня −8 часами; 96 из 123 смертей от стражи — в 5 мин после воскрешения с
кармой (Eastan — тип Guard, в обходе не было ни одного стражника); экипировку с ПК не поднимал никто, даже хозяин. Квиз владельца 03.12 — 3 раунда, «Журнал решений».

**Помощь** (`AiCombat`). Зов на помощь — `callForHelpOnce`: только когда бот проигрывает (`losing`: HP < `LOSING_HP_PCT` 50 % или игроков, бьющих его / его пати и клан в
`LOSING_RANGE` 900, больше, чем его пати и клана там же), и не чаще раза на врага за `HELP_CALL_GAP_MS` (= `MAX_FIGHT_MS`, 3 мин); было — на каждый удар раз в 2,5 с. Зов клана
(`AiClanRecruit.callClan` из `decide`) — тоже по `losing`, а не «HP < 70 %». `helpFriend`: вне осады / РБ (`AiSiege.busy`, `AiRaid.busy` — там правила как раньше) помогают
только пати и клан (`helpSide`; знакомые с симпатией — нет) и только пока союзник проигрывает; бой за место своей пати — вся пати, как раньше.

**Белые** (`AiCombat.white`, как `Player#onKillUpdatePvPKarma`: без флага, без кармы, не вар в обе стороны, не PvP-зона и не оба в зоне осады). `fightTick` → `whiteStop`: враг
был флагнут / красный и стал белым — бой окончен сразу; белый с начала боя — `WHITE_GRACE_MS` 8 с на ответ, белый ниже `WHITE_LOW_HP_PCT` 25 % — бой окончен (добивание дало бы
карму). Белый, не ответивший, — в `_whiteLeft` на `WHITE_LEFT_MS` 30 мин: `engage` не бьёт его первым снова (если он не бьёт бота), `AiClanDuty.tick` снимает долг
(`leftWhite`). Исключения: ПК хищника (`engage(…, pk = true)` из `huntRedOrPk`), вар в обе стороны, дуэль, олимпиада, ивент. Бой за место (`_feud`): белый не ответил —
`AiRival.noAnswer`: никого из его стороны у места не флагнуто — бой окончен, `AiConflict.feudTimedOut` с одной «смертью» у молчащей стороны (она уступает: уходит на час).

**Красные на виду** (`huntRedOrPk`): DEFENSIVE / PREDATOR (PEACEFUL — нет), красный один (`redAlone`: никого его пати / клана в `RED_ALONE_RANGE` 1 500), не выше уровня бота,
не чаще раза в `RED_HUNT_GAP_MS` 30 мин на бота (шанс 25 % на проверку остался); было — 25 % на каждую проверку, красный до +3 / +6 уровней.

**Длина** (квиз «5 мин и 1 смерть»): `AiRival.FEUD_MAX_MS` 5 мин (было 10), `AiCombat.FEUD_FIGHT_MS` 5 мин; `AiConflict.DEATHS` 1 (было 2), `MAX_CONFLICT_MS` 10 мин (было 20).
70+ с оружием A / S — свободны, как раньше.

**Красные** (`AiKarma`, логика: геттеры Player, `World.getPlayer`; встреча — `AiMeet`).
- Отмыв (`AiHunt.karmaHunt`): уровень `washLevel(уровень, workLevel, мало банок / зарядов)` — рабочий уровень, не ниже уровня −6 и не выше +2; кончаются банки / заряды
  (`lacking` по снимку `AiSocial.snapshot`) — не выше уровня −4 и не ниже −7. Зона — `washZone` (как `AiRoutes.fits` для этого уровня и медиана выше уровня −10: серых нет),
  места не в городе (`inTown`); радиус 25 000, нет — 60 000 (`KARMA_RADIUS_FAR`), нет и там — мобы вокруг, как раньше. Ядро снимает карму по опыту убийства.
- Город (`AiKarma.inTown`: в `TOWN_RADIUS` 3 500 от точки города `AiData.Town`): `AiMove.go` красного в город не ведёт (BLOCKED, строка MOVE раз в минуту), если он сам не в
  городе; дорога красного (`AiRoutes.plan(…, avoidTowns)`) не входит, не выходит и не проходит через узлы городов (`townNodes`, кэш на граф); стража — круги в обходе
  (`AiMove.threats` / `guards`: все `Guard` в 3 500, радиус max(800, агр) + 300, вес 100) на любой ходьбе красного, в том числе к мобу и по месту охоты.
- Правила сервера (setup 10, раздел 12): `AltKarmaPlayerCanUseGK` / `CanShop` / `CanUseWareHouse` = False (SoE и трейд с игроками — можно).
- Банки и заряды (`askSupplies`, из `AiTrip` при карме, не чаще раза в `ASK_GAP_MS` 15 мин): `lacking` — банки уровня, заряды оружия, стрелы лука; спрашиваются пати / клан /
  друзья (`isFriendOf`) не красные, не в бою / встрече / осаде / РБ, в `ASK_RANGE` 30 000; донор даёт из сумки (`spare`: своё — половину, чужое — всё; меньше 10 — не даёт),
  берётся тот, кто закроет больше позиций, затем ближний; пати / клан идут всегда, друг — по характеру (`willing`). Цена — цена бота (`botPrice`, ГМ-шоп `gmBotPrice`,
  бесплатное ботам — 0), не больше адены красного. Слова — в чат пати / клана или шёпотом. Встреча — `AiMeet.startBring(…, SUPPLY, …)`.

**Встреча с доставкой** (`AiMeet.Bring` RETURN / SUPPLY, `startBring`): продажа с городом −1; донор несёт то, что в сумке (`prepare`: товар урезается до сумки, ни склада, ни
города); спрашивающий живёт как обычно (охотится, моется), пока донор дальше `BRING_HOLD` 1 500, ближе — ждёт; срок `BRING_MS` 20 мин; трейд `AiSocial.tradeGoods` (цена 0 —
подарок); слова, память, симпатия +15 (возврат) — `afterBring`.

**Дроп со смерти игрока** (`AiPkDrop`, тело: `World`, `Item`, инвентарь, `ThreadPool`).
- Учёт: `AiBotManager.onCreatureDeath` → `onPlayerDeath` (любой игрок, бот или живой) → через 1,5 с вещи в 300 от тела, выроненные им (`Item._dropperObjectId` рефлексией;
  нет — время выпадения ± 2,5 с): владелец, убийца, место, время. `setDropTime(0)` — таймер ядра (`ItemsAutoDestroyTaskManager`) отпускает вещь; `sweep` (раз в минуту)
  удаляет её через `KEEP_MS` 30 мин (`decayMe`), поднятые — забывает. Работает при любых `DestroyPlayerDroppedItem` / `DestroyEquipableItem`. Дроп мобов — по таймеру ядра.
- Подбор (`free`): владелец 0 / сам бот / его пати-лутер и `DropProtection#tryPickUp` — вместо прежнего `!isProtected() || owner == я` (флаг «не удалять» ставился на всю
  экипировку игрока — её не поднимал никто). `AiHunt.loot`, `AiAct.pickup`, путь к вещам здесь → `onPicked`.
- Кто идёт: хозяин после воскрешения (`OWN_RANGE` 25 000 по прямой, до `KEEP_MS`); друзья (`isFriendOf`) в `FRIEND_RANGE` 2 000 от смерти — `FRIEND_MS` 5 мин; никто — пока
  убийца стоит в `KILLER_NEAR` 2 000 от вещей (если он не свой). `tick` из `AiBot.tick` после встречи; не в бою, побеге, встрече, осаде, РБ.
- Что с поднятым (`onPicked`): своё — радуется; друга — живому игроку всегда, боту — по `returns` (честь − жадность, +0,3 пати / клан, + симпатия / 200 ≥ 0,2), иначе себе (и
  память об этом); чужое — себе. Долг (`Debt`, один хозяин за раз) — `manualGear` (не надеть чужое 30 мин); боту — `AiMeet.startBring(…, RETURN, …)` (надетое снимается
  `unEquipItemInSlot`), живому — шёпот, ходьба к нему (дальше 20 000 — ждёт), `AiSocial.giveItem`; час не вышло — себе.

**Лог.** COMBAT: «HELP CALL vs X: losing …», «FIGHT END vs X: WHITE: … - a kill would give karma …», «ENGAGE REFUSED X - he did not answer the first hit and is white …»,
«RED HUNT X …»; PVP: «FIGHT OVER THE PLACE - no answer: … they give way»; ZONE: «KARMA K (…): wash level W (Lv L, work N[, potions / shots run out]) …»; MOVE: «…: the goal
… is in a town - a red name (karma K) does not go there»; TRIP: «KARMA SUPPLIES: needs … - X brings … for N»; LOOT: «PK DROP: …»; MEET: «BRING START (RETURN|SUPPLY)
…», «BRING: … in the bag - goes to X»; java0.log: «AiPkDrop: N item(s) fell out of X (killed by Y) at …», «AiPkDrop: N item(s) of players' deaths lay 30 min - removed.»,
«AiBot: X returned … to Y», «AiBot: X brought … to the red name Y for N adena.».

**Харнесс** `tools\pvp_karma_test\PvpKarmaTest.java` (пакет модуля; без игры, БД и KB): `losing`, `white`, числа квиза, `washLevel`, `washZone`, `spare`, `returns`, `expired`.
03.12: ALL OK, 43. `ConflictTest` — под новые числа (1 смерть, 10 мин): ALL OK, 38.

**Файлы.** Новые: AiKarma (логика), AiPkDrop (тело), `tools\pvp_karma_test\PvpKarmaTest.java`. Изменены: AiCombat (помощь, белые, красные, `engage(…, pk)`), AiRival
(`FEUD_MAX_MS`, `noAnswer`), AiConflict (`DEATHS`, `MAX_CONFLICT_MS`), AiClanDuty (`leftWhite`), AiHunt (`karmaHunt`, `loot`), AiAct (`pickup`), AiMove (`threats`, `guards`,
город красного, дорога без городов), AiRoutes (`plan(…, avoidTowns)`, `townNodes`, `dijkstra` с запретными узлами), AiMeet (`Bring`, `startBring`, `afterBring`, `prepare`),
AiTrip (`askSupplies`), AiBot (`AiPkDrop.tick`), AiBotManager (`AiPkDrop.onPlayerDeath`), `setup\10_server_rules.ps1` (раздел 12), `tools\conflict_test\ConflictTest.java`.

### Белый враг и остальные (26.12, ADR-0142)

- Белый не цель ни для одной смены цели в бою: `AiTacticsFight.barred` (своя сторона или `AiCombat.white`) — в `focus`, `better`, `awake`,
  `nearestEnemy` и `AiTacticsPos.visibleOther`. Свой первый удар по белому (`engage`) по-прежнему разрешён: бот держит выбранную цель.
- `AiCombat.whiteStop`: враг побелел — `AiTacticsFight.nextFighting` ищет ближайшего, кто бьёт бота либо, будучи на стороне белого, бьёт наших;
  нашёлся — `goOnWith` меняет цель без `endFight`, охота не включается. Нет такого — конец боя, как раньше.
- Проверка без игры: `tools\white_focus_test\run.ps1`.
