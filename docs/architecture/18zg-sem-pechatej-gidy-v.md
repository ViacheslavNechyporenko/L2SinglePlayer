## 18zg. Core 19.11b: Семь Печатей, гиды в подземелья, Mammon в Гиране, Ancient Adena, Фестиваль Тьмы, манор (2026-11-19, квиз)

Новые: **AiSignsRules** (public, логика: 14 подземелий — имя, некрополь / катакомба, точка внутри из `teleporters/dungeon/311xx.xml`, уровни, файл спавна;
`whyNot` / `canEnter` — проверка ГК Зиккурата: соревнование — все записанные, печати — победитель с печатью места, ничья — все; `periodLine`; общая для
скрипта датапака и ботов), **AiSigns** (тело: городские дела и выходы в подземелья, смена периода ГМом), **AiSignsTrade** (тело: план трат AA, Рынок),
**AiMultisell** (тело: мультиселл бота как MultiSellChoose), **AiFestival** (тело: команды фестиваля), **AiManor** (тело: манор замков и ботов; ADR-0058 — дело города вынесено в тело **AiManorTown**, раздел 18zzs).
Датапак (`src\datapack`, ставит setup 10): `stats\npcs\custom\LiveServer.xml` + 50130 Necropolis Guide / 50131 Catacomb Guide (вид 31095, Folk),
`scripts\custom\SevenSignsGuides\SevenSignsGuides.java` (спавн 2 гидов у жреца Рассвета 11 городов и 31113 / 31126 / 31092 у жреца Гирана — точки
по геодате как LiveServer; окно-список; `go N` — проверка `AiSignsRules.whyNot`, `teleToLocation`, `setIn7sDungeon(true)`). Хук ядра **H9** (09, мягкий):
в `SevenSigns.java` оба `ThreadPool.schedule(...)` смены периода пишут `_aibotsPeriodTask`, метод `aibotsForcePeriodChange()` отменяет запланированную
смену и выполняет её сразу (она ставит следующую сама — одна цепочка). Изменены: AiData (зона → подземелье по `src` hunting_zones.json, `dungeonOf`,
`dungeonZones`; `AiSignsTrade.load`), AiRoutes (`chooseZone` / `easierZone` пропускают зоны подземелий), AiHunt (`dungeonAt` / `leaveDungeon` /
`dungeonUntil`; фолбэк-таймер не сбрасывает зону подземелья), AiGoals (режим охоты: `AiSigns.tick` перед квестом и охотой), AiBot (`AiFestival.tick`
после клановых дел, слоу-тик: `AiSignsTrade.marketTick`, `AiGroup.slowTick` не во время фестиваля; `onKill` → `AiManor.onKill`), AiReflex
(`AiManor.sowReflex` после тактики, до спойла), AiBrain (AA, Blank Scroll, камни, подношения — в сумке), AiBotManager (`AiFestival.init`, `AiManor.init`;
`//aibot ssq [next]`, `//aibot signs <бот>`), AiSiegeDebug (строка Seven Signs + Next SS period, строка фестиваля; страница сторон — строки таблицами).

**Городские дела** (`AiSigns.tick` из AiGoals, режим охоты без плана; в мирной зоне, вне боя, 20+, раз в 15–20 мин): `Job` = дорога (AiErrand GO_TO,
напр. «Clarissa» — Гиран) + очередь `Stop` (NPC по предикату в 4000, подход `goNpc` на 120, `AiAct.click` — окно NPC как у игрока, `lastFolkNPC`,
действие, `closeDialog`); таймауты 5 мин на NPC, 15 мин на дорогу; итог — событие «signs». Core 01.12: стоп с признаком `window` (действие жмёт кнопку
окна — гид подземелий) после клика ждёт окно этого NPC на следующих тиках (`AiAct.dialogSince`, `windowStep`: до `WINDOW_WAIT_MS` 6 с, затем второй клик,
затем «не ответил») — окно скрипта first-talk приходит из другого потока (`NpcClick` → `notifyEventAsync`), в тике клика его ещё нет; харнесс
`tools\signs_test\SignsWindowTest.java`. Порядок `pick`: 1) запись (соревнование, жрецы в городе):
`chooseSide` — λ = ((жадность + честь) − (агрессия + смелость))·1,2 + свой сдвиг по имени ±0,3, ±0,35 против прошлого победителя (`_previousWinner`
ядра отражением; в неделю печатей — `getCabalHighestScore`), P(Рассвет) = σ(3λ); `chooseSeal` — max(жадность, любопытство, (агрессия+смелость)/2) + шум;
`setPlayerInfo` (то, что пишет кнопка жреца, без взноса и правила замка); 2) награда победителя — `onBypassFeedback("SevenSigns 9")`; 3) камни за сторону
(соревнование): доля = 0,5·clamp(0,35 + 0,5·честь + 0,3·общительность − 0,6·жадность), красные первыми, в пределах `ALT_MAXIMUM_PLAYER_CONTRIB`, ≥ 30
очков — `destroyItemByItemId` + `addPlayerStoneContrib` (как кнопка «сдать», но частями); 4) выход в подземелье — `AiSignsDungeon.pick` (соло, без кармы, раз
в 40 мин бросок 1 из 3 или отложенный баф): зона подземелья по **рабочему уровню охоты** `AiHunt.workLevel` (Core 01.12b: lvlMin ≤ раб.+3, ур. ≤ min(lvlMax зоны, макс.
подземелья)+3, ближе к раб.+1 — `dungeonFit`), доступ `canEnter`, гид нужного вида в городе → баф перед выходом → кнопка гида (`AiAct.choose` по подписи, стоп `window`) →
`AiHunt.dungeonAt` с зоной «точка входа + споты зоны» на 40–80 мин; 5) `AiSignsTrade.pick`; 6) `AiManor.pick`.
**Выход** (`AiSignsDungeon.outingTick`, Core 01.12b): дальше 15 000 от точки входа — уже вне → `endOuting(OTHER)`; время / перерос (> min(макс.)+3) / доступ закрыт /
«пусто везде» → в тихий момент (не в бою, на боте нет мобов в 900) SoE, иначе /unstuck. Внутри (`AiHunt`): зона держится до срока; 90 с без добычи — места в 1500 от бота
считаются пустыми, бот идёт к ближайшему оставшемуся месту только по геодате (`AiMove.go`, без дорог и `AiJourney`; BLOCKED — место провалено), все пусты → «пусто везде»;
TOWN REPLAN, `replan`, сброс по перерасту и запасного места при выходе не срабатывают; квесты и лестница помощи ждут (`AiSigns.tick` → `AiSignsDungeon.tick` → `huntTick`,
`true`), поход за припасами — можно. **Конец выхода — одна точка** `AiSignsDungeon.endOuting(bot, me, OutingEnd, detail)`: зона снята, `setIn7sDungeon(false)`, следующий
бросок не раньше 40 мин, debug `SIGNS OUTING END <причина> (<деталь>): <подземелье>, N min inside`, `java0.log` `AiSigns: <бот> left <подземелье> after N min (<причина>).`;
зовут `outingTick`, `AiBot.onDeath` (смерть) и `AiBot.teleportToTownNow` (SoE / unstuck: паника, поход, иное — `endOf(why)`). Причины `OutingEnd`: time is over, outgrew,
closed for the side, empty everywhere, death, panic, trip for supplies, other.
**Баф перед выходом** (Core 01.12b): `AiBuffs.shop(p, now, outing)` — тело прежнего `slowTick` (обычный рынок бот–бот не меняется); режим выхода — без порога ценности,
≥ 1 скилл, сонги и денсы (временная пати продавца), без `askPlayers`; `shopNow`, `boughtCount`. `AiSignsDungeon.prepStep`: сделка идёт / начата → ждать; набор есть или
что-то куплено → идти; иначе отложить (15 мин, `buffsDue` — без броска); 10 мин или ушёл из мирной зоны — решение сразу. `busy` = внутри или подготовка — `AiFestival` такого
бота не берёт. Debug: `OUTING BUFFS before …`, `OUTING BUFFS ready: …`, `OUTING POSTPONED - no buffs: …`.
**Core 01.12b: выходы в подземелья — свой файл.** `AiSigns` перерос лимит (816 строк), выходы вынесены в **AiSignsDungeon** (тело, ядро разрешено: `Player#setIn7sDungeon`,
`World.getVisibleObjectsInRange`; кнопка гида — `AiAct.choose`). В нём: `pick`, `enter`, баф перед выходом, `tick` (ветка `AiSigns.tick`, пока `busy`: `outingTick`, затем
`AiBot.huntTick`), `outingEnd` / `endOf` / `endOuting`, `OutingEnd`. Состояние выхода на бота (подземелье, время входа, верх зоны, следующий бросок, подготовка бафа) — в
`AiSignsDungeon`, только в памяти. В `AiSigns` остались движок дел (`Job` / `Stop` / `windowStep` / `jobTick`), жрец, порядок `pick`, `describe`, смена периода. Отладка —
прежняя категория `SIGNS` и прежние строки; строки `AiSigns: <бот> … entered / left …` в логе сервера прежние (колонка логгера — `AiSignsDungeon`). Харнесс
`tools\signs_test\SignsWindowTest.java` проверяет чистые функции обоих файлов. Откат после сборки: шаг 09 не чистит дерево ядра — `AiSignsDungeon.java` удалить оттуда руками.
**11.12 (ADR-0049): гости подземелий.** `AiSignsDungeon` — исполнитель ENTER-ног `AiJourney` (раздел 17c «11.12 — NPC-входы»): статический блок ставит
условие `seven_signs` (`AiSignsRules.canEnter`) и `plugDoorman(AiSignsDungeon::guestEnter)`; `guestEnter` — окно гида по образцу оконных остановок
(`AiSigns.windowStep`, подход 180→120, повторный клик после 60 с тишины), вход без outing — «гость» (`GUESTS`, только память); `guestWatch` первой
строкой `riftTick`: гость снаружи — `setIn7sDungeon(false)`; подземелье закрылось его стороне — в спокойный момент SoE / unstuck. Охота «выходами» и
ENTER-ноги гостей сосуществуют (ADR-0049, компромисс 2).

**AA** (`AiSignsTrade`): мультиселлы датапака `data\multisell\{311262506, 311262507, 311132501, 500, 311262510, 311262511}.xml` разбираются при загрузке
(для плана без NPC). `plan`: 1) распечатка того, что в сумке (перчатки / сапоги — вариант robe / light / heavy по профилю); 2) свитки заточки грейда
уровня (Blank Scroll в сумке), предметы цели крафта; 3) GHP у жреца — победители в неделю печатей, 40+, до 40 шт.; 4) SA A-оружия
(`AiData.bestowFor` с `mammon`, кристалл и гемы в сумке, `AiCraft.saScore` > 0), обмен оружия (`LIST_UPGRADE`: тот же вид профиля, грейд ≤ уровня,
дороже). `pick`: доступное по AA + стоимости запасных камней (`spareStoneValue` = камни − резерв фестиваля), стоп у жреца своей стороны — обмен камней
(`SevenSigns 18 <камень> <шт>`, красные первыми), затем NPC по порядку; Mammon вне Гирана — дорога (раз в 3 ч); адены < 20 000 и AA ≥ 1000 — Black
Marketeer (`SevenSigns 7 <сумма>` до 50 000 адены). Покупка: `AiMultisell.open` (`separateAndSend` как bypass multisell / exc_multisell, проверка NPC
списка и objectId), строка с тем же продуктом и ингредиентами, `choose` (оружие для SA / обмена снимается до, новое надевается после). **Рынок**
(`marketTick`, раз в 10 мин): лоты AA (бандл) — старше суток дороже ×1,5 → `reprice` на ×1,5; излишек = AA − выставлено − (план + 20 000) ≥ 10 000 →
лот до 50 000 AA за ×3, не больше 2 лотов.

**Мультиселл бота** (`AiMultisell`): `open` — список, как его видит бот у NPC (рядом, NPC разрешён, objectId); `missing` — специальные ингредиенты через
`MultisellData.hasSpecialIngredient`, предметы с `ItemInfo` — с той же заточкой, стопки — `getInventoryItemCount`, штучные — не надетые; `choose` —
место в сумке, забор (`takeSpecialIngredient`, стопки, штуки от простых), заточка основного ингредиента на продукт при `maintainEnchantment`, выдача
(`giveSpecialProduct` / `addItem` BUY).

**Фестиваль** (`AiFestival`): координатор раз в минуту (`ThreadPool`): в соревнование, сигнап открыт, до фестиваля 7–25 мин, раз в цикл — свободные
боты (без пати, не РБ / осада / клан-долг / подземелье / бой, по характеру 0,25 + 0,35·смелость + 0,3·общительность) по (сторона, тип по уровню
`getMaxLevelForFestival`) → команда до 9, лидер — больше камней, сумма камней ≥ взноса (2700 / 4500 / 9000 / 13 500 / 18 000 очков). `tick` бота (AiBot,
сразу после клановых дел): GATHER — жрец своей стороны (нет в городе — дорога в Гиран), `BypassHandler("Script OracleTeleport")` с жрецом; ORACLE —
лидер приглашает своих (`AiSocial.invite`) и живого своей стороны без пати в 1500, при ≥ `ALT_FESTIVAL_MIN_PLAYER` камни от членов (`giveItem`), у гида
своего типа и оракула `festival 1`, `festival 2 <камень>` → SIGNED; остальные сидят в Оракуле; фестиваль идёт и бот участник → ARENA (`setHunting(true)`);
после — SCORE: подношения 5901 лидеру, через 40 с лидер у гида `festival 3`, пати распущена, все — SoE / /unstuck. Сбой (нет гида, не хватило камней,
сигнап закрылся, лидер не дошёл) — команда распущена; 75 мин — предел жизни команды.

**Манор** (`AiManor`): `castleTick` раз в 5 мин (не в обслуживание): замок без владельца — раз в день текущие и следующие списки = стандарт (семена:
лимит / эталонная цена; закупка: лимит / эталонная цена культуры / награда 1) в приватные карты `CastleManorManager` отражением (ядро в `changeMode`
пропускает такие замки, сеттера текущего периода нет); замок клана с лидером-ботом — в период правки раз в день `setNextSeedProduction` /
`setNextCropProcure` по характеру лорда (доля лимита 0,4 + 0,5·общительность, культуры ×(1,1 − жадность); цены в min / max семени; награда 1 при чести
> 0,5, иначе 2; всё ≤ 70 % казны, иначе пропорционально урезано). **Посев** (`sowReflex` в AiReflex): цель — моб без посева, HP ≥ 95 %, свой бой, у бота
Harvester и семя замка этой местности (`MapRegionData.getAreaCastle`) с уровнем ±5 от моба → предмет-семя через `IItemHandler` (скилл посева ядра),
одна попытка на моба. **Сбор** (`onKill`): моб посеян ботом → через 0,9 с цель на труп и Harvester. **Manor Manager** (дело города): культуры, которые
замок сейчас закупает → как `RequestProcureCropList` (культуры забраны, награда семени по типу закупки: price·шт / эталон награды, `decreaseAmount`,
`updateCurrentProcure`), награда — крафтеру клана рядом (бот клана со скиллом 172 в 2000), остальной урожай — на Рынок поштучно ×1,3 эталона; Harvester
(магазин менеджера) и семена земли под уровни мобов, которых бот бил (`FOUGHT`, не альтернативные, меньше 5 в сумке, по 20) — как `RequestBuySeed`
(адена в казну замка, `decreaseAmount`, `updateCurrentProduction`).
**ADR-0058 (13.12):** дело города живёт в `AiManorTown`; правило «меньше 5 в сумке, по 20» заменено — считаются сумка и склад вместе, своё
сначала забирается со склада, семена берутся с Рынка раньше замковых, семя «нужно» по земле боя; Harvester — один, лишние торговцу. Раздел 18zzs.
