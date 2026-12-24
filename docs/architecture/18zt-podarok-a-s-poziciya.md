## 18zt. Core 27.11j: подарок A / S, позиция дальников, волна атаки, бафы по нужде (2026-11-27, квиз, раунд 10)

**Подарок** (`AiGearGift.init(getBots())` в `AiBotManager.init` после подарка банок; `spawned` в `AiBot.spawn`): нет `data\aibots\gear_gift.json` — все
боты сервера в `pending`; очередь бота — он в мире: снимается с `pending`, в `given`; ниже `MIN_LEVEL` (61) — без подарка. `dress(me)`: грейд 4 (A) до 75,
5 (S) с 76; роль — первая из `AiSocial.gearChain` с `AiData.roleOfClass`; `AiData.gearPlan(role, grade)`: слоты `SLOTS` (оружие, левая рука, грудь, ноги,
голова, перчатки, ботинки, бижа) — `unEquipItemInSlot` и `transferItem` на склад (`getWarehouse`, пока меньше `getWareHouseLimit`), затем
`addItem` + `equipItem`: `weapons[0]`, все части `set1`, щит `shields[0]` для роли со щитом, бижа — первая не-эпическая шея / ухо / палец из `jewels`
(`EPIC`: 6656–6662, 8191; по `BodyPart`), уши и кольца по две. Расходники: 5 000 Soulshot A / S (1466 / 1467) или Blessed Spiritshot A / S (3951 / 3952) для
`RoleSpec.mage`; лучнику (роль ARCHER или лук в руке) 2 000 Mithril / Shining Arrow (1344 / 1345); всем 500 Greater CP Potion (5592). `bot.manualGear()`
(30 мин своя логика снаряжения не трогает). Лог сервера: «AiGearGift: <бот> (<ур>, <класс>): …; load …».

**Позиция дальников** (`AiTacticsPos.place(bot, me, role, enemy, group)`, шаг 6b `AiTacticsFight.fight` после кайта; роли ARCHER, NUKER, SUMMONER; враг —
игрок; группа или дежурство осады). Хорошее место: цель видна (`sees`: `canSeeTarget(x, y, z+40, цель+40)` и нет закрытой двери —
`DoorData.checkIfDoorsBetween`), дистанция от 72 % до досягаемости − 20 (`AiTacticsKite.reach`), `safe` (врага в 300 нет, вражеского ближника не
под контролем в 500 нет) — стоит, пятно в `SPOTS`. Иначе раз в 1,5 с `search`: кольца 90 / 80 / 70 % досягаемости вокруг цели, углы 0, ±20 … ±80° от
стороны своих (середина союзников в 1200); точка — тот же этаж (± 250), `safe`, прямой ход от бота (`canMoveToTarget`), цель видна; цена — путь + 2 × угол
+ 600 за чужое пятно в 150 + 200 за дальника без пятна в 220 + 400, если своих ближников в 220 двое и больше; хорошая точка (< 900) на внешнем кольце —
дальше не ищет. Найдена — `moveTo`, пятно на 4 с («позиция: N от X, видит цель»). Нет и цель не видна — `SWITCH` на видимого врага по `killOrder`.
`AiSiegeWar.doorFace`: дальники у створки — `reach − 80` (400–800) от двери, 110 между полосами. `AiSiegeDefence.pick` (RANGED): невидимый с поста враг —
цель с +1500 к счёту.

**Волна** (`AiSiegePlan.Gate.broken` — створка уничтожена; `Plan.nextUnbroken / nextWallUnbroken / breached` — открытая ключником не пролом).
`AiSiegeWar.wave` (такт войны): последняя сломанная по порядку створка пути (или последняя ворот обхода, когда обход пробит раньше) — новый ключ →
`War.waveAt = out` створки, `wavePush = false`, лог «волна: … пали - атака собирается у пролома …»; дальше — атакующие живые в зоне (без гномов с
машиной) и в 700 от точки: ≥ 70 % или 40 с → `wavePush`, лог «волна: у пролома … N из M - заходят разом». `gathering` (из `seal` до открытого пути и
`breach`): не гном у машины → враг в 500 (не хил) или кольцо 230 (хилы 330) у точки. `sealRun` и `open` в `seal` — `breached() && wavePush` (или ≤ 400 от
печати). `breach` бьёт `nextUnbroken`. `machineTarget` — `broken`. Подъём на флаге (`regroup`): атакующий ждёт 4 (было 3) до 30 с.
**Отряд сопровождения** (`tasks`: у клана атаки — другой отряд с большим числом живых, ≥ 2, `War.escortSquad`): при пробитом пути и бегущем главе
(`escortStep` в `breach`) — бьющий главу / стоящий на пути в 600, иначе кольцо 280 (хилы 200) вокруг главы; `escortLost` — и для него.

**Бафы** (`AiBuffs.nextPartyBuff`): члены пати — `buffRank` (0: бафов < 4, 1 HEALER, 2 урон, 3 TANK, 4 BUFFER), затем живой игрок раньше бота;
союзники осады — после пати, тем же порядком. `AiCombat.partyBuff`: на осаде раз в `SIEGE_BUFF_GAP_MS` (1,5 с); в бою на осаде ребаф и у танцоров
(`AiBuffs.isDancer`: SWS, BD). `AiTacticsFight`: `PURE_SUPPORT` (Prophet, Hierophant, EE, Eva's Saint, SE, Shillien Saint) на осаде против игрока — если
`support` ничего не сделал, `MOVED` (без ударов; старая атака снимается — `abortAttack`, `setIntentionActive`). `AiCombat.freshBuffs` — из
`AiSiege.placeDuty` (TP-старт): ребаф сразу, блоки «не легло» сброшены.

**Баги.** `sealCast`: обычный ход (`go`) к подножию лестницы (`p.sealFoot`), пока дальше 250 от него и 260 от артефакта; по этажам — только оттуда;
«нет пути» — снова к подножию. `War.runStarted` чистится, пока путь закрыт. `AiChronicle.close(null)` — выход.

**Файлы.** Новые: AiGearGift, AiTacticsPos. Изменены: AiSiegeWar, AiSiegePlan, AiSiegeDefence, AiSiege, AiCombat, AiBuffs, AiTacticsFight, AiBot,
AiBotManager, AiChronicle.
