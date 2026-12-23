## 18zv. Core 28.11b: сумка не забивается, заточка до +6, лайфстоуны в оружие, замена сгоревшего (2026-11-28, разбор лаборатории и квиз пользователя)

**Почему.** Прогон 28.11 13:51–18:22 и лаборатория 11:48–18:04 (STATUS «Разбор лаборатории 28.11»): ни одной B / A / S вещи; сумки 200–640 ячеек при лимите 250
(`AutoLootSlotLimit = True` — сверх лимита ядро не даёт добавить и в стопку); 3 376 сделок Рынка «Your bag is full», 753 покупки у NPC «no inventory slot», 911 выемок
со склада «took 0/». В сумке навсегда (`AiBrain.use` → KEEP) лежало всё, чего нет в KB, а лайфстоуны, свитки заточки и спеллбуки не стопкуются.

**Сумка** (`AiBag`, логика: геттеры Player / Item / ItemTemplate; Core 01.12c — ещё `ItemData#getTemplate`, как логический `AiBazaarBot`). `AiSocial.sortBag` строит `AiBag.context` (грейд и наличие оружия, лук, маг, глава клана,
склад полон; какие экземпляры лайфстоунов оставить себе — `KEEP_STONES` 2 лучших по грейду и уровню, пока `AiEnchant.wantsStone`; какие на Рынок — `MARKET_STONES` 20
дорогих с учётом склада; какие свитки бот читает — `AiEnchant.usableScroll`; какие на Рынок — `MARKET_SCROLLS` 20) и для KEEP-решений `AiBrain.use` по не-шмоту вне
цели вызывает `AiBag.refine(context, item, AiBrain.isBagSupply(id))`: квестовое — KEEP; лайфстоун — KEEP / TRADE / SELL; свиток — KEEP / STORE (Рынок выставляет
свитки склада, `AiBazaarBot.scrolls`) / SELL; клан-яйцо (`AiClanCore.EGGS`) — главе KEEP, иначе TRADE; Lunargent ≤ 5 — KEEP, больше — TRADE; Moonstone Shard — TRADE;
спеллбук (префиксы Spellbook / Amulet / Blueprint / Ancient …) — SELL; заряд / стрела ниже грейда оружия (`obsolete`; без надетого оружия — никогда) — SELL; прочий
запас — KEEP; прочее незнакомое — STORE, при полном складе или не на склад — SELL, иначе KEEP. Дальше — прежние правила sortBag (не продаётся → склад / KEEP).
Выросший шмот ждёт лот в сумке (`holdForMarket`) только при ≥ `ROOM_HOLD` 40 свободных (выставленный — всегда). `AiBag.trash` — устаревшее, что не продаётся и не
кладётся (новичковые заряды), `AiSocial.trash` уничтожает в WAREHOUSE_IN. `AiBag.freeSlots` = `getInventoryLimit() − getNonQuestSize()`.

**Рынок** (`AiBazaarBot`): `buy` — при < `ROOM_BUY` 3 свободных не покупает (лог раз в 10 мин); `list` — блок `AiBag.marketGoods` (лайфстоуны на Рынок, клан-яйца не главы,
Lunargent сверх 5, Moonstone Shard; сумка + склад) по `premium` (не в market_prices → `value` = цена предмета ядра `getReferencePrice`, `AiBag.marketGood`);
`scrolls` — без свитков сумки, которые бот читает.

**Поход** (`AiTrip`). CRAFT_BUY у кладовщика: `AiSocial.makeRoom(keeper, ROOM_CRAFT 10, wish, ингредиенты)` — STORE / TRADE сумки на склад; не хватило — цель ждёт.
SMITH: выемка адены не удалась — работа снимается (раньше — повтор каждые 3 с, `_stepStarted` сбрасывался). WAREHOUSE_IN: `trash` → депозит → `takeUseful`
(лучшая вещь слота со склада — `warehouseGear`, свитки, которые берёт надетая вещь, ≤ 6) → EQUIP. Проверка похода: `warehouseGear` не пуст → `TripPlan.withWarehouse`;
нужда «сгорело X — на складе есть Y» при пустом слоте оружия / груди (`AiSocial.bareSlot`) или 15 мин после сгорания; срочно (без часового интервала) — сгорело / пустой
слот и есть замена (склад или ГМ-шоп `gearNeed`). Работа аугмента (`AiEnchant.augmentJob`) идёт в список работ кузнеца (поход «к кузнецу», шаг SMITH).

**Core 01.12c: вещи не падают на землю** (баг-репорт автора 01.12 №1, STATUS). Ядро `Player#addItem` кладёт новый стак / нестакаемое под ноги, если стаков больше
лимита (`validateCapacity(0, …)` при `AutoLootSlotLimit = True`); `transferItem`, `Inventory#addItem`, `Quest.giveItems` лимит не проверяют и переполняют молча. Модуль:
`AiBag.roomFor(p, id[, count, freed, what])` / `roomForAll` — стакаемое, уже лежащее в сумке, проходит всегда, новый стак — только при stacks + новые − freed ≤ limit, без места
— строка `BAG no slot for <item> (<what>) - postponed, bag N/limit` и выдача откладывается; стоит перед каждой выдачей модулем (`AiSocial` craft / crystallize / smithExchange /
buyFromNpc / exchangeCoupon, `AiManorTown` (до ADR-0058 — `AiManor`) урожай и семена, `AiRevive` свитки / заряды / мана, `AiSiege`, `AiSiegeWar`, `AiReflex` купоны профессии, `AiGearGift`, `AiPanel` выдача
ГМом — «The bag is full (N/limit) - not given.»). Склад → сумка (`AiSocial.withdraw`) — `AiBag.roomToTake`: новый стак — настоящая ячейка, а если не тратится в этом
походе (`spendNow`: материалы крафта, адена) — сумка остаётся ниже 80 %. Разгрузка: `AiBag.mustUnload` — ≥ `UNLOAD_PCT` 80 % ячеек → поход срочный (`AiTrip` `bagUrgent`,
без часового интервала; защита от петли — прежняя `FULL_RETRY_MS` 30 мин); `sortBag` по правилу `AiBag.unloadTo`: мусор — NPC, STORE — склад пока есть ячейки (дешёвое при
полном складе — NPC), TRADE — склад или в сумке под Рынок, при ≥ 80 % шмот под лот не держится; что никто не берёт — остаётся (`BAG kept, nobody takes it …`); `deposit`
при полном складе идёт дальше; склад до магазина, если покупкам не хватает ячеек; отложенные подарки повторяются в конце похода. Замер (категория WH): `BAG N/limit` раз
в 10 мин, `BAG OVER LIMIT`, `BAG unloaded: N -> M stacks (sold A, stored B, market C, kept D)`. Харнесс `tools\bag_test\BagRoomTest.java`.

**Заточка** (`AiEnchant`, тело; поле `AiBot._enchant`, тик в медленном блоке рядом с Рынком). Не в бою, не под атакой, не каст / телепорт / лавка / трейд, не осада / РБ;
раз в `GAP_MS` 6 с: первый свиток сумки, у которого есть цель `target` (надетая вещь, `EnchantScroll.isValid`, заточка < `MAX_ENCHANT` 6, не Shadow / герой / временная;
оружие первым, затем наименьшая заточка). Шаги `RequestEnchantItem`: свиток уничтожается, `calculateSuccess`; успех — +1 (если шанс > 0), +4 брони — скилл
`getEnchant4Skill`; провал: safe — без изменений, blessed — +0 и надеть снова, обычный — снять, уничтожить, кристаллы `getCrystalCount() − (шаблон + 1) / 2` (≥ 1) в
сумку, `equipBestNow`, `_burntAt` (15 мин — срочный поход). Лог ENCHANT, событие «заточил / сжёг», на +6 и при сгорании — строка в общий чат.

**Аугмент** (`AiEnchant`, у кузнеца города — `AiData.townSmiths()`: NPC не-маммоновых SA из special_abilities.json, у них «Augment Item»). `augmentable` — проверки
`AbstractRefinePacket.isValid` (оружие C+, не NONE / удочка, не Shadow / герой / common / временное / PvP). `wantsStone` — нет аугмента или нет полезного скилла.
`augmentJob` → `SmithJob(false, лучший камень, {гем: число}, плата снятия, AUGMENT −1, кузнецы, …)`; переброс — только если в сумке ≥ плата + `REROLL_RESERVE` 1 кк.
SMITH покупает гемы общим кодом работ (Gemstone D у бакалейщиков, C — у торговцев), у кузнеца `augment`: ≤ `ROLLS_PER_VISIT` 2 — нет полезного → снять (плата, как
`RequestRefineCancel`), снять с себя, камень и гемы уничтожить, `generateRandomAugmentation(уровень, грейд камня, bodyPart, id, вещь)`, `setAugmentation`, надеть;
`usefulSkill` — пассив / шанс / активный бафф на себя (`AiReflex.lastingSelfBuff`) своего рода (магу без Might / Focus / крит / Guidance / Duel / Agility / Bleed / Stun /
Vampiric Rage / Weight Limit, воину без Empower / Acumen / mana / magic / Prayer / Clarity / Recharge / Weight Limit / Wild Magic) → `refreshAutoBuffs`, «LS <скилл>!».
Замер (харнесс, Player.ini пользователя, RetailLikeAugmentation): скилл ~10 % бросков, полезный ~5 %, от грейда камня почти не зависит.

**Проверка в облаке.** `tools\enchant_test\BagEnchantTest.java` (пакет модуля; запуск из `dist/game` датапака a4c31517 с `config/Player.ini` пользователя, `data/stats`
целиком и `data/*.xml`; `ServerConfig.DATAPACK_ROOT = .`; модуль и GameServer.jar с major 71 → 65 запускаются на JDK 21): ALL OK 58 — `refine` на шаблонах (спеллбук,
краска, ключ, лайфстоуны трёх видов, свитки трёх видов, клан-яйцо члена / главы, Lunargent 3 / 50, Moonstone, заряды NG / C / B, BSpS C, стрелы без лука / с луком B,
GHP, квестовое, новичковые, без оружия, полный склад), таблица камней, свитки A (валидность, blessed / safe), шансы по уровням, `augmentable`, гемы, плата снятия,
доля полезных скиллов на 4 оружиях × 4 грейда камня.

**Файлы.** Новые: AiBag (логика), AiEnchant (тело), `tools\enchant_test\BagEnchantTest.java`. Изменены: AiSocial (`sortBag`, `makeRoom`, `trash`, `warehouseGear`,
`bareSlot`, `takeUseful`), AiTrip, AiBazaarBot, AiBot (`getEnchant`), AiBrain (`isBagSupply`, `TripPlan.withWarehouse`), AiData (`townSmiths`), AiCraft (doc `SmithJob`).
