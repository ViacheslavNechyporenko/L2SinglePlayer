## 18r. Core 14.11: крафт своими руками — сет и оружие роли, SA, квесты на ресурсы, рынок ботов (2026-11-14, ответ пользователя)

**Цель (`AiCraft.wish`).** Роль бота (`class_gear.json` plan) → по слотам `weapon, chest, legs, head, gloves, feet, shield`: грейд = надетый + 1, не ниже B (`AiCraft.MIN_GRADE` 3) и не выше
`gradeForLevel`; кандидаты — оружие роли и части set1/set2 (до 4 на слот), лучше надетого и не лежащие в сумке/складе. Нет рецепта у вещи → `AiData.unsealTo` (Sealed-перчатки/сапоги
мультиселла 1002) — крафтится Sealed. Вариант рецепта: меньше «без источника», потом меньше `missingValue + fee`. Источник (`AiCraft.source`; Core 06.12c — `AiCraftChain.source`,
только для листьев цепочки, 18zzc): магазин / ГМ-шоп (`supplies.json`),
`AiBrain.resourceRecipe` (до 06.12c), квест из `craft_quests.json` в окне уровня, зона уровня (−10…+3) со счётом спойла/дропа ≥ 1, запас ботов (`AiMarket.offered`). Цель липкая (`STICKY` по имени бота).
`Wish(missing, targets, recipe, item, keep)`: `keep` — все ингредиенты цели (не продаются, не идут на рынок); `wishZones` — только по недостающему.

**Поход.** `AiTrip`: `AiCraft.readyCost` (Core 06.12c — `AiCraftChain.readyCost`, по листьям цепочки) ≥ 0 (недостаёт только покупаемого, хватает сумки + банка) / `AiCraft.smithJobs` / `AiMarket.anyOffer` → причина похода и `TripPlan.withCraft`
(Гиран, склад). Шаги: … TRAVEL → MARKET_BUY → **BOT_MARKET** → WAREHOUSE_OUT (комиссия из банка) → **CRAFT_BUY** (материалы цели со склада, докупка кристаллов/гемов, рецепт цели в `_toCraft`)
→ CRYSTALLIZE → CRAFT → **SMITH** → MARKET_SELL → WAREHOUSE_IN. Комиссия ботов — `AiSocial.craftFee` = `BotCraftFeePercent` (life.ini, 25 %) от `Recipes`-комиссии; NPC-крафтеры для игроков — 100 %.

**Кузнец (`AiCraft.smithJobs`, `AiSocial.smithExchange`).** `kb\special_abilities.json` (`kb\tools\gen_sa.py`): bestow — мультиселл 1005 (C/B, 14 кузнецов городов) и 311262510/501 (A/S,
Blacksmith of Mammon, `mammon` — боты не берут); unseal — 1002; crystals — 42 кристалла душ с ценой ГМ-шопа. SA роли — `saScore` (маг / лук / ближний бой, кинжал); работа, если
банк + сумка ≥ кристалл + гемы + плата + 300 к + дорога. Обмен как MultiSellChoose с maintainEnchantment: оружие снимается, ингредиенты и адена забираются, продукт — с той же заточкой;
`AiBrain.rawScore` + 20 000 оружию с SA (`SA_BONUS`). ГМ-шоп (`gen_gmshop.py`): страницы «Soul Crystals» (9100402) и «Crystals D/C/B» (9100403); те же цены в `supplies.json` (продавец 50100).

**Квесты на ресурсы (`kb\craft_quests.json`, `kb\tools\kb_craft_quests.py`; `AiQuest`).** Режимы: choice (631, 627 — одна награда за сдачу), exchange (640 — сколько угодно обменов,
пока хватает клыков), random (647 — случайный рецепт B-оружия). `value` квеста = лучшая награда по цели (недостающее ×3, прочее ×0,5), random — среднее; exchange: время + 0,4 мин за клык.
`craftLink` выбирает награду по цели среди доступных (по числу квестовых предметов), не нажимает «I'm done»; награды exchange можно нажимать повторно; открытая охота 640 копит клыки до цены
нужного обмена (`openTarget`) и сдаёт, пока хватает на самый дешёвый.

**Рынок ботов (`AiMarket`, `AiMeet` sale).** Запас = `tradable` (material / part / recipe / crystal) в сумке и на складе минус `keep` цели (кэш 60 с на всех ботов). Части и рецепты B+
не-ТОП → STORE (раньше SELL NPC). `BOT_MARKET`: `wanted` (недостающее, что не продают NPC) → `bestOffer` (свободный бот, больше ценности, ETA к ГК города ≤ 480 с) → адена со склада →
`haggle` (4 шёпота, цена = середина ask/offer ≤ 1,6× ценности) → `AiMeet.startSale`: продавец — `AiErrand` GO_TO (ГК города встречи, если дальше 3000) и WITHDRAW недостающего в сумке,
потом идёт к покупателю; покупатель стоит; трейд-окно `AiSocial.tradeGoods` (товар ↔ адена, ядро проверяет обе стороны); 15 мин на сделку, шаг похода держится (`holding`).
