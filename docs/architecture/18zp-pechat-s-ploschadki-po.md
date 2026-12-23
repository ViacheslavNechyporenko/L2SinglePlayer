## 18zp. Core 27.11e: печать с площадки по геодате, никто не стоит на старте, рес по правилам Interlude (H14), флаги, машины по стенам, ребаф, не кучей, альянс на одной стороне (2026-11-27, разбор теста 11:38 и квиз пользователя, раунд 6)

**Места печати** (`AiSiegeSeal`, логика; интерфейс `Geo`: `has / nearestZ / can (NSWE) / geoX / geoY / worldX / worldY`, `SERVER` — GeoEngine ядра). `find(g,
art, from, box)`: обход в ширину по состояниям (клетка, высота ближайшего слоя), ход N/S/E/W, если флаг NSWE текущей клетки разрешает, высота соседа —
`nearestZ` от текущей, подъём ≤ 40, спуск ≤ 400, в квадрате `box` вокруг артефакта (до 200 000 состояний). Годные клетки: z ≥ z артефакта, z − z_арт ≤ 42,
3D ≤ 185 (ядро: 200 с радиусами). Оценка: 3D + 20 за каждого соседа этого этажа (±16), которого обход не достал (перила, обрыв); точки через ≥ 28, до 8.
Подножие: путь (родители обхода) от лучшей точки назад; z_min по первым 48 клеткам; если точка выше z_min на 60+, подножие — первая клетка с z ≤ z_min + 8.
`startOn(line, art)`: с конца линии плана — первая точка в 250–800 от артефакта. `AiSiegePlan.searchSeal(p, from)` (из `advance` после маршрута; `from`
null — 400 от артефакта в сторону лагеря): `box` = расстояние старта + 400 (900–2400); найдено — `sealSpots`, `sealFoot`, `seal` = лучшая; строка в лог
сервера. `AiSiegeWar.sealSpots(c, p, me)`: пусто — один поиск от главы в 1500 (раз в 30 с на замок, в лог осады). `sealCast`: точка
`spots[(leaderSlot + SEAL_TRY) % n]` (`leaderSlot` — номер клана среди атакующих); хил главы наверху — `topSpotNear` (ближайшая к главе точка в ≥ 24);
`guardsStairs` — сначала `p.sealFoot`. `AiSiegeClimb.ends`: 60 по плоскости, 40 по высоте. JSON плана: `sealFoot`, `sealSpots`.
Глудио (19_21): лестница 3 клетки, проходы в 1 клетку на y 108368 и 108272, круглая площадка -2448 (y 108064–108160), полоска артефакта -2480/-2464 за
перилами (у клеток площадки на севере нет флага N) — недостижима; лучшая точка (-18120,108088,-2448), подножие (-18120,108360,-2576).

**Шаг 1 `act`** («далеко»): `art.dist > 6500 && hq.dist > 1200 && !s.checkIfInZone(me)`; HQ ближе `AiPath.MAX_SPAN − 500` — `AiSiegeClimb.walk(hq)`
(путь AiPath, точки по одной), NO_WAY — `AiClanDuty.travel` (AiJourney). `AiSiege.botTick`: сидящий на дежурстве встаёт (`AiBot.stand`).

**Рес.** Крючок H14 (09_build_bots): в `ConditionPlayerCanResurrect` последняя ветка `else { canResurrect = false; IT_IS_NOT_POSSIBLE... }` →
`else { canResurrect = true; }` — остаются ветки ядра «без клана», «защитник и башен 0», «атакующий и флагов 0». `AiSiegeWar.raisable(s, dead)` — то же
правило в модуле: `rescues` пропускает (рескьюер снят, eta MAX), `getUp` — встаёт сразу (раньше ожидания главы у артефакта). `sameSide(a, b)`: один клан —
да; в идущей осаде (по месту `a`) оба записаны — одна сторона; иначе альянс. `AiRevive.siegeScrolls` (из `AiSiege.assign` при новом дежурстве): Blessed
3936 до 50 бесплатно (`addItem BUY`).

**Флаг** (`AiSiege.headquarters`): `HQ_TRIED[clan]` — время следующей попытки (сброс при новой дате осады `HQ_SIEGE`); флаг стоит — `HQ_HAD`; пропал —
лог «флаг ... снесли», фраза в клан. Не при печати и не когда `plan.open()` и артефакт в 3000. Скилл — первый не в откате из 247 (30 мин) и 326 (60 мин);
оба в откате — +60 с; нет — +30 мин. Зона HQ не достигнута за 3 мин — +2 мин. Каст не начался (занят) — +5 с; начат — +15 с. `resetHqReuse(c)`
(`AiSiegeDebug` при старте прогона): `removeTimeStamp` + `enableSkill` у глав атаки.

**Машины** (`AiSiegeWar`): `machineTarget(p)` — `route[0]` не пал → он; `p.wall()` (стена маршрута в обход) не пала → она; первые непавшие ворота
маршрута; null. `machineReach`: Wild Hog (14768–14798) 2300, Swoop (14839+) 1800, Golem 450; `walks` — не Hog. `machineSpot(p, g, skill)` =
`behind(g.out, p.hq, 120 / 350 / 600)`. `engine`: машина вышла — цели нет → `MACHINE_ORDER` снят, false (машина в боях хозяина); вне досягаемости → идёт
(`setFollowStatus(false)`, `setIntentionMoveTo` раз в 3 с) или Hog отзывается (`BIG_OUT` снят — не «потерян», `ENGINE_AT` снят); в досягаемости —
`machineHit` или `doSummonAttack`; `guardMachine`: враг в 700 от машины → бой, дверь цели (машина в 900) → бой с ней, иначе к машине. Машины нет:
`machineTarget` null — без вызова; иначе к `machineSpot` (300) и вызов (лог «... на <цель>»). `machineOrdered(me)` — `AiTactics.petAttack` не перебивает
приказ на дверь целью-игроком. `approachDoor` — маршрут и обход (стены).

**Ребаф**: `AiBuffs.nextPartyBuff(me, hasHeal, blocked, allies)` — пати (живые игроки первыми), затем `allies`; `AiCombat.partyBuff` на осаде — и не в
пати, и бафер без договора пати (`AiGroup.isBuffer`); `siegeAllies` — свои по `sameSide` в 700, по числу бафов; `support`: бафер на осаде в бою —
`partyBuff` (зазор `PARTY_BUFF_GAP_MS`). **Поездки**: `AiTrip.drop` (`AiGoals / AiBot.dropTrip`) при новом дежурстве; `reviveAt` не зовёт
`checkTripSoon` на осаде.

**Не кучей**: `AiCombat.spreadOut` (бой на осаде, цель — игрок/пет, раз в 2,5 с, бот не идёт): свой (`sameSide`) в 30 — точки вокруг цели на том же
расстоянии (≥ 45) через 35° (ближе 160) / 15°, ± по очереди до 8; свободна — нет своих в 40, высота ±60 и `canMoveToTarget` → `setIntentionMoveTo`.
`go(..., ring(...), A)` в `AiSiegeWar`: A ≤ 45.

**Альянс** (`AiSiege.registerVotes`): `allyOnSide(siege, clan)` — клан того же альянса среди атакующих / защитников / ждущих; есть → та же сторона без
голосования (защита — `approveAlly`: владелец-бот утверждает); «за атаку» — перед записью ещё раз (союзник в защите → защита). Панель ГМ не меняется.

**Файлы.** Новый: `AiSiegeSeal` (логика). Изменены: AiSiegePlan, AiSiegeWar, AiSiegeClimb, AiSiege, AiSiegeDebug, AiRevive, AiTrip, AiGoals, AiBot,
AiTactics, AiCombat, AiBuffs, setup 09 (H14). Харнесс: `SealGeoTest` (геодата региона 19_21 читается как в GeoEngine; 14 проверок).
