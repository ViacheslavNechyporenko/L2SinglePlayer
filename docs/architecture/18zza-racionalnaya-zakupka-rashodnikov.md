## 18zza. Core 05.12: рациональная закупка расходников — запас по своему расходу и доходу, всё платно, точка решения для модели (2026-12-05, квиз владельца, 3 раунда)

**Повод.** Владелец: научить некров покупать Cursed Bone и пополнять. Навыками ИИ так нельзя (выученный навык — по просьбе, без условий и класса). Разбор: заряды, стрелы,
кристаллы, заряды петов, банки GHP / CP, Gemstone C ботам давали бесплатно, руду — за 1 адену; реагенты умений (кости, камни, вода) не покупались вовсе; поход — по
фиксированным порогам (`SHOT_STOCK`, `ORE_STOCK`…). Решения — STATUS «Журнал решений» 05.12.

**Кто решает.** Код — для всех ботов (арифметика, без видеокарты); каждое «идти / не идти» оформлено как `AiSupply.Decision` (тема, варианты, выбор кода, факты строкой) и
проходит через `AiSupply.decide`: поле `static volatile ToIntFunction<Decision> director` (null — выбор кода; ответ вне меню или исключение — выбор кода и предупреждение).
Сюда позже встаёт модель («Директор ИИ», STATUS «Следующая сессия») — модуль её не ждёт.

**AiSupply** (новый, логика: геттеры Player, `AiBrain.Snapshot`, цены `AiKb` / `AiData`; сделки — `AiSocial.giveItem / giveAdena / say`, `AiBazaar.take`):
- **Каталог** (`catalogue(Snapshot)`): банка HP уровня (`potionFor`), Greater CP с 40, заряды оружия (`shotFor`), стрелы лука, реагенты умений (`Snapshot.reagents` ←
  `AiSocial.reagents(Player)`: активные не-тогл умения с `getItemConsumeId` — продолжительные → группа BUFF, атака / призыв → FIGHT; `skillUse(count, buff, reuse)` =
  атака 60 кастов / ч или не чаще ¼ отката, баф 6 / ч; плюс `AiPet.stock` — кристаллы призыва и заряды пета → PET). Группы: HP, MAIN (заряды, стрелы), PET, FIGHT — могут
  начать поход; HP / MAIN / PET — первый час со склада; CP, BUFF — только заодно.
- **Расход и доход** (`Meter`, по одному на бота — `AiBot.getSupply()`): `mark` в конце похода (сумка, адена), `observe` из тика похода: окно ≥ 30 мин → расход в час
  на предмет (падение счёта; рост — лут / покупка — окно для предмета пропускается) и доход в час (рост адены); сглаживание ½ новое + ½ старое (`ALPHA`). `Rates` —
  снимок для решения; нет замера — медианы прогона 03.12–04.12 (`SOULSHOTS_PER_HOUR` 1 350, `SPIRITSHOTS_PER_HOUR` 800, `ARROWS_PER_HOUR` 6 000, банки HP 10, CP 26;
  пет — `AiPet` 85 / 40 / 10 кристаллов D / C / прочие, заряды 1 000 / 400).
- **Запас** (`lines`): цена расходников в час = Σ расход × цена; часы `hours(cost, income)` = `SupplyHoursBase` (4) × доход / цена, в пределах `SupplyHoursMin` (2) –
  `SupplyHoursMax` (12), дохода нет — база; запас предмета = `nice(расход × часы)` (круглые числа); `topUpBelow` = запас / 3, `tripBelow` = max(запас / 8, 10 мин),
  `urgentBelow` = 10 мин. Числа владельца по костям некра (Death Spike 300 / ч, расходы 117 000 / ч): доход ¼ расходов (x1) — запас 600, поход < 75; вдвое (x25) — 2 400
  / < 300; ×10 (x100+) — 3 600 / < 450 (харнесс P3).
- **План** (`plan(s, rates, cash, bank, prep)`): проход 1 — недостающее до первого часа групп HP / MAIN / PET (из сумки, нехватку — со склада); проход 2 — до запаса
  все, кто ниже трети (prep — ниже 75 %: перед РБ / осадой / Фестивалем), из доли сумки `SupplySharePercent` (50) % за вычетом прохода 1, по порядку групп; не хватает —
  сколько хватит, не меньше 10 мин. `need` / `needed` — строка «<имя> осталось N (~M мин)» для похода (только группы с trip, только если хватит денег на 10 мин), `urgent` —
  меньше 10 мин (мимо часового лимита походов), `reserve` — 4 ч расхода (`AiShots` продаёт игроку только сверх).
- **В пати** (`askShare`, `spareOf`, `partyInDanger`): излишек донора — сверх 3 ч его расхода; самый богатый бот пати и клана продаёт по справочной (просящий платит,
  если у него вдвое больше суммы) или дарит; иначе — просьба в чат. Опасность — кого-то бьют или у кого-то < 50 % HP в 3 000.
- **Рынок** (`buyOnMarket`): лоты SELL поштучно за адену дешевле лучшей цены города, от дешёвых, в пределах бюджета; `AiBazaar.take`.

**Вызовы.** `AiTrip.tick`: `observe` → `rates` → `AiBrain.planTrip(s, save, rates)` / `tripNeed(s, rates)` / `tripUrgent(s, rates)`; если причина похода — расходник
(`need` = `words(needed)`), точка решения «supply trip» («в город сейчас» / «дотянуть», код — 0); конец похода — `mark`. `AiTrip.shopStep`: один раз за поход Рынок
(`_marketTried`), потом на каждый предмет — самый дешёвый продавец города (`cheapestMerchant` по `AiKb.shopPrice` против `AiBrain.gmBotPrice`), всё за адену.
`AiGroup.urgentAffairs`: `needed` → `askShare` (не чаще 10 мин) → точка «party short» (код: 1 = остаться, если `partyInDanger`) → «сбегаю в город», `leave` с билетом
30 мин, `AiGoals.forceTrip`; с живым игроком в пати — только `askSupplies` (просьба). `AiRevive.prep` / `prepSupplies` — `plan(…, prep = true)`, поручения по предмету.
`AiSiegeWar.buyForSiege` — доля сумки, недостающее — казна клана (`AiClanCore.transferOut`); тестовая осада ГМа — машины бесплатно (`prepEnginesHere`).

**AiBrain.** `GM_CONSUMABLES` (одна цена для всех = справочная `AiSupply.price`), `gmBotPrice`, `isGmShopItem`, `botPrice` = цена торговца, `isShot`, `isArrow`;
`BOT_PROFESSION_FEE_2` 500 000, `_3` 50 000 000; `Snapshot` + `reagents` (16 аргументов — `Map.of()`); `planTrip` / `tripNeed` / `tripUrgent` с `Rates` (старые
сигнатуры — `Rates.NONE`). Убраны: `isGmFree`, `isFreeShot`, `isFreeArrow`, `BOT_ORE_PRICE`, `SHOT_STOCK`, `ORE_STOCK` и бесплатные ветки.
**ГМ-шоп** (`kb\tools\gen_gmshop.py`): `PRICE_FACTOR` 1.0; мультиселлы 9100401 «Shots/Arrows», 9100404 «Ore/Potions», «Crystals D-S» (1458–1462); Mana Potion — 3 000
(`FIXED_PRICE`). `AiData.Gear.GM_PRICE_FACTOR` 1.0. `life.ini`: `SupplyHoursMin / Base / Max`, `SupplySharePercent`, `BotProfessionFee2 / 3`, `BotCraftFeePercent` 100
(шаг 10, `$rulesWas` — прежние 100000 / 5000000 / 25).

**Лог.** debug (TRIP): «goes to town (Cursed Bone осталось 299 (~59 мин))», в плане «[supplies 8.0 h, 117000 adena/h, income 234000/h]», «SUPPLY DECISION supply trip:
*1) в город сейчас: … 2) дотянуть до следующего похода (code) - <факты>» (звёздочка — выбор); java0: «AiBot: X got … from Y for N adena / as a gift», «AiBot: X bought … xN at P in the GM shop.» / «… on the Market.»

**Файлы.** Новые: AiSupply (логика), `tools\supply_test\SupplyTest.java` (ALL OK, 58). Изменены: AiBrain, AiTrip (`shopStep`, `bestPrice`, `cheapestMerchant`, `sellerOf`,
`marketSupplies`, тик), AiGroup (`urgentAffairs`, `askSupplies`, `leave`), AiRevive (`prep`, `prepSupplies`, `supplyList`, `siegeScrolls` — удалён 06.12, 18zzb), AiSiegeWar (`buyForSiege`,
`prepEngines`), AiSiege, AiClan, AiFestival, AiSocial (`reagents`), AiPet (`stock`, `isPetSkill`), AiBot (`getSupply`), AiGoals (`forceTrip`), AiLife, AiShots, AiBuffs,
AiKarma, AiRaid, AiErrand, AiBazaar, AiBazaarBot, AiMarket, AiData; `kb\tools\gen_gmshop.py`, `gen_economy.py`, `kb\supplies.json`, мультиселлы и html ГМ-шопа;
`setup\10_server_rules.ps1`, `tools\setup_test\RulesKeepTest.ps1` (S17: 8), `CraftLabTest` (T13), `Core2711fTest`.
