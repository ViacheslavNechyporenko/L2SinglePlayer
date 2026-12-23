## 18x. Core 16.11: кристаллы суммонера бесплатно, ресурсы и куски не в NPC, карма отмывается, вождь по приказу, общее смертельное место (2026-11-16, прогон после вайпа и пользователь)

**Почему.** Прогон 16.11 00:13–02:00 (100 ботов с 1 ур., `claude/run_2026-11-16.md` в проекте): #105 Skirmish with the Orcs 0 из 23 — засчитывается только вождь по приказу из сумки; PK Dimeth — 130 /unstuck
подряд (ГК не пускает красное имя, unstuck — хаотичная точка за городом, оттуда «ни одной зоны»); #106 — 29 из 75 смертей у одного места; 6 суммонеров без кристаллов 30–45 мин; Power Shot с мечом
316 раз. Пользователь 02:19: ресурсы, куски и рецепты (особенно A+) — не продавать NPC, если лот не продался; карма должна отмываться; кристаллы — пара тысяч, бесплатно.

**Кристаллы (`AiPet`, `AiBrain`, `AiTrip`).** `CRYSTAL_STOCK` 2 000, `CRYSTAL_REFILL_AT` 300. Цена для бота 0 (планировщик берёт весь недостающий запас без бюджета, SHOP покупает за 0 — как бесплатные
заряды ГМ-шопа; игроку цена прежняя). `petSuppliesLow` (кристаллов < 300 или Beast Soulshot / Blessed Beast Spiritshot < `SHOT_REFILL_AT`) входит в `tripUrgent` — поход без 30-минутной паузы.

**Что не идёт NPC (`AiBrain.use`, `AiSocial.sortBag`, `AiBazaarBot.list`).** part / recipe: топ → TRADE, иначе STORE (было: ниже B → SELL). Шмот грейда ≥ `NO_MERCHANT_GRADE` (A) → TRADE;
на Рынке не топ / не Sealed A+ идёт поштучно по `fair` (как выросший шмот). Клапан `whFull` (на складе < `WH_FREE_SLOTS` 10 свободных ячеек): STORE-вещь, которой нет на складе и которая `cheapGood`
(часть / рецепт не топ, все продукты ниже B), → SELL. Материалы, кристаллы, самоцветы, руда — всегда STORE.

**Карма (`AiHunt.karmaHunt`, `AiBot`, `AiQuest`).** `startTownReplan` и `townReplan` при карме → `karmaHunt`: зоны с медианой ≤ ур. + 1 и максимумом ≥ ур. − 8, споты ≤ `KARMA_RADIUS` 25 000 по прямой,
не из `_karmaTried` (20 мин); цена — `Field.cost` (по графу) или прямая × 2; выбранный спот — `_manualZone` (id −1, r 1500) без 8-минутного срока (пустой — `emptyZone` → снова выбор); нет спота —
`setSpotHere`. Выбор зоны и путь — с аденой 0; `escapeArrival` = null; `blockedZone` при карме не зовёт `AiLearned.ban`; `flee`: мобы отстали и карма — отдых на месте; WATCHDOG 2 — без SoE / unstuck;
`AiQuest`: квест ждёт, новый не берётся. Настоящая ловушка (`escapeTrap`) — побег остаётся.
Core 01.12b (лог 01.12: красные воскресали в городе, через 20 с шли по делам, стража `Patrol` / `Kosmos` убивала снова — вещи с кармой на площади): `AiBot.reviveAt` при карме
и воскрешении в город — без `checkTripSoon`, `AiHunt.revivedWithKarma` → в ближайшем тике `karmaHunt`; спот, к которому прямая проходит ближе к ближайшему городу, чем бот сейчас
(с потолком `KARMA_TOWN_CLEAR` 4000), получает штраф `KARMA_TOWN_PENALTY` и берётся, только если другого нет. Debug: `DEATH revived with karma <k> at <pos> - no town business,
to monsters away from the guards first`. Путь дальше 9000 идёт по дорогам и может пройти через город — круги стражи в `AiMove.dangers` не добавлены (STATUS, отложено).

**Приказ квеста (`kb_quest_plan.py` → `quest_plan.json`, `AiQuestPlan.Pick`).** `kill_picks`: в onKill каждое `hasQuestItems(player, npc.getId() - N)` даёт метки case перед ним (после прошлого
`break;`) → моб → предмет = моб − N (константы скрипта). Шаг hunt, все мобы которого есть в карте, а предметы — квестовые, получает `picks` [{have, mobs [моб], spots}]. `AiQuest.huntFor` — `step.pickFor`
(предмет в сумке) → зона квеста с мобом и спотами приказа; нет предмета — все.

**Общее смертельное место (`AiCoach`).** `noteDeadly` из `onFailure`: смерть (не побег) на месте охоты квеста (`questOf`: id −1001…−99 999 → квест), убийца ≥ `DEADLY_LEVELS` 3 выше; 3 разных бота
(`DEADLY_BOTS`) за `DEADLY_WINDOW_MS` 2 ч → `until` = +6 ч, уровень = сильнейший убийца − 2. `deadlyLevel(quest)` — выбор квеста пропускает, `huntFor` ставит `pause(until, level)`.

**Скилл без условий (`AiCombat`).** `usable(me, target, s)`: не на паузе отказа и `Skill#checkCondition(me, target, false)` — для дебаффа и урона в бою; `cast`: отказ ядра → `_refused` (счётчик, пауза
15 с × 2^(n−1), ≤ 10 мин), успех — сброс.

**Дороги (`route_edits.json`, 16.11 через API редактора U4).** 4 правки road (Gludin → Allana → Girl's Request; Kaboo → Thalia; Skeleton Hunter → Shilen's Tears) — путь `/api/fix` (AiPath), `/api/check` без красных.
Проверка в облаке: харнесс `QuestReach2` (`AiRoutes.bestWay(field, zone, MAX, SoE)` по каждому шагу от прошлого места, `route_edits.json` в `data/aibots`) — стартовых квестов без пути 0 из 106.

**16.11b (пользователь 07:21).** `AiBrain.keptGear(gear)` — TRADE вместо SELL: грейд ≥ `NO_MERCHANT_GRADE` (A); грейд ≥ `KEPT_GEAR_GRADE` (C) и (slot weapon, `isJewel` — finger / ear / neck, `AiData.isTopGear`,
`AiData.isTopSetPiece`, Sealed при B+). `AiData.loadTopSets` (после gear.json): для грейдов без метки top в gear.json (C) — сеты armor_sets.json (+ куски брони того же грейда с началом имени сета,
имя сета без последнего слова), вид — поле kind или по именам (Tunic / Robe / Stockings → robe, Leather → light, иначе heavy), цена — сумма `Gear.price`; `TOP_SETS_PER_KIND` = 2 самых дорогих
в виде → `_topSetPieces`. `AiBazaarBot.list`: сумка — `AiSocial.tradeGear` (TRADE по решению `sortBag`, со «спаром» и «дорастает»), цена TRADE-шмота — `premium` = value × (1,1 + 0,3 × жадность) ×
(1 + 0,12 × заточка); fair — только выросший SELL-шмот. `AiBazaar.MAX_LOTS` удалён (post без проверки числа лотов), `list` без `room`; доска: My lots постранично (`View.minePage`, `MINE_PER_PAGE` 7, `minepg`).

**16.11c (пользователь 08:09 — цены x25).** Данные: `kb/tools/gen_market_prices.py` → `kb/market_prices.json` `{"_meta", "items": {id: [low, mid, high]}}` (вещи C+ по gear.json — reference × K[грейд][вид] ×
слот (броня B+) × СА × Sealed × «C не из ГМ-шопа»; эпик-бижа — абсолютные mid; куски / рецепты trade.json — value × множитель самого дорогого продукта; low / high = mid × (1 ∓ 0,15); округление до
3 значащих цифр). `AiData.loadMarketPrices` (в конце загрузки KB, нет файла — WARNING и старые цены) → `getMarketPrice(id)`. `AiBazaar.marketRange(id)` — таблица только для B+ шмота, `AiBrain.keptGear`
и не-шмота (куски / рецепты); C / D / No grade вне keptGear — цена ГМ-шопа / NPC как была. Потребители: `AiBazaar.fair` (mid × заточка), `AiBazaarBot.value` (mid — все множители покупки / WTB / fill
остаются относительными), `AiBazaarBot.premium(id, ench, greed)` = low + (high − low) × greed (без таблицы — value × (1,1 + 0,3 × greed)), листинг стопок, `buyGear` B+ — limit = `fair`.

**16.11d (пользователь 10:24 — бартер, квесты на рецепты).** `AiBazaar.Offer {id, lotId, fromId, from, bot, qty[], items: Want[], adena, created, expires, note}` в `OFFERS` (market.json `offers`,
`nextOffer`). `offer(from, lotId, qty, items, adena, note)` — под LOCK: SELL-лот не свой и не личный, qty как у take (связка — всё), ≤ `MAX_WANTS` вещей, `countFree(id, minEnchant)` и адена есть сейчас;
одно на (персонаж, лот), ≤ `MAX_OFFERS_LOT` 5, игроку от ботов ≤ `BOT_OFFERS_HOUR` 6/ч; история игроку-владельцу; после LOCK — владелец-бот `getBazaar().onOffer(id)`, игрок онлайн — сообщение + экран.
`acceptOffer(owner, id)` — предлагающий онлайн → `take0(taker, lotId, offer.qty, offer, words)`: цена = `offer.items` + `offer.adena` вместо цены лота (видимость лота не проверяется — владелец согласен),
поштучный лот, у которого стало меньше, чем в предложении, — отказ; после сделки — предложение убирается, лот ушёл — все его предложения (`dropOffers`, история предлагавшим-игрокам); «Not enough means» —
предложение пропадает. `declineOffer(who, id, why)` — владелец лота или сам предлагавший (Take back). `sweep` / `forget` / `remove` чистят предложения. `wantsOf(charId)` — WTB-строки + бартер его
SELL-лотов; `askFor(lot, qty, value)` — цена части лота (вещи цены — по `value`). `post`: строка без objectId разрешена и для нестопкуемых EtcItem (свитки заточки).
`AiBazaarBot`: `propose` (после `order` в тике) — кандидаты: SELL-лоты, где нужное цели (`needs(wish)`) или шмот с `gearGain` > 0 (вынесено из `buyGear`), `ask` ≤ 1,6 × ценность вещей, полезное ≥ ½ ask,
не «простая покупка по ценности, на которую есть адена»; до 3 лучших по полезному: `compose(target = ask × r, cap = ask × 1,12, ownerWants, stock(p, wish, exclude = вещи лота), budget)`,
r = 0,86 + 0,14 × (1 − жадность) ± 0,04 в [0,82; 1,06]. `stock`: `AiMarket.surplusOf` (prio 1 — part / recipe, 2 — прочее), `scrolls(p)` (prio 1), шмот `tradeGear` + `marketGear` + склад TRADE/SELL
(`fair` с заточкой). `compose`: сначала хотелки владельца по убыванию цены (не больше нужного количества), потом prio / цена до target, адена — разница; null, если < 0,95 target, > cap или вещей < 25 %.
`judge(offerId)` через 15–90 с (занят — повтор раз в минуту, до 5): `perceived` (нужное ×1,15, шмот лучше надетого ×1,15, ликвидное ×0,95, прочее ×0,8) против `askFor` × (0,86 + 0,12 жадность ± 0,03 − 0,05 другу).
`onOfferAnswer` — отказ: пауза лота 6 ч. Доска: `oacc` / `odec`, `offersHtml` в `lotPage`, счётчики в табе / главной / My lots.
Квесты: `kb_craft_quests.py` q358 / q617 / q619 / q623 (random; event "" — награда при разговоре); `kb_quest_plan.py script_fixes`: беззнаковые счётчики журнала (−N → N, квест craft_quests — 1, открытая
охота), квест craft_quests только с разговорами + `giveItemRandomly` в onKill → один шаг охоты по `addKillId` (циклы и списки) с мобами со спавном; `SKIP_SCRIPTS` + AGameOfCards.
`AiQuest`: `openTarget` random / choice = `need`; сдача открытой охоты, пока ≥ need; минуты выбора + need × 0,4; `craftLink` random с непустым event — жмёт его при have ≥ need; `optionValue` — `AiBazaarBot.value`
(рыночная цена) вместо `AiCraft.unitValue`; `DECLINE` + «stop collecting|want to stop».
