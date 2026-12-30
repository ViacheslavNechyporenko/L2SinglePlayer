## 18zzzo. Кристаллы и гемы, Маммоны, катакомбы пачкой, бижа, свита боссов (23.12, ADR-0101)

Пять новых файлов, одна база знаний, два файла состояния. Решения и квиз — ADR-0101.

**24.12 (ADR-0103, раздел 18zzzp):** уровни Low / Mid / Top, `kb\gear_tier.json`, его генератор и ключи `grades` / `never` /
`always_low` убраны — что бот бьёт сам, решает список владельца со страницы `crystals.html`. Ниже строки о них — история.

| Файл | Вид | Что делает |
|---|---|---|
| `AiCrystal.java` | логика, фасад семьи | правило «бить ли» (`refusal`: только Low), кандидаты сумки (`candidates` — только SELL / TRADE `AiSocial.sortBag`), уровни из `kb\gear_tier.json`, конфиг `data\aibots\crystals.json` (`reloadFromPage`), покой неразбитого (`notBroken`, 6 ч), должное гнома (`owedBy` / `owes`), часть `crystals` страницы настроек |
| `AiCrystalDeal.java` | логика, семья `AiCrystal` | гном бьёт своё (`breakOwn`, раз в 10 мин), заказ бота гному рядом (`orderNear`, 10 % кристаллов), заказ живого игрока двумя трейдами (`onWord` → `onTradeRequest` → `received` → `settle` → `paid`), файл `data\aibots\crystal_orders.json`, напоминания, вайп |
| `AiSignsMammon.java` | логика | план Merchant of Mammon (`merchant`: свитки заточки грейда, кристаллы и гемы A / S под цель или заряды, Blessed SoR; цена AA против дешёвого пути за адену), Black Marketeer (`blackMarket`, `saSwap`) |
| `AiSignsCrew.java` | логика | своя пачка в катакомбы: сбор до 5 и до 12 мин, малый состав от 2 (без лекаря и танка — после 3 мин ожидания ролей; память составов — `AiCrewMemory`), уровни подземелья, бафы до 5 мин; правило пулла — учебник (`AiPull.crewCrowded` → `AiSignsTactic.crowded`), своего `crowded` у файла больше нет (29.12) |
| `AiRaidGuards.java` | тело, ядро разрешено | роль и опасность свиты по шаблону NPC (`NpcTemplate#getAISkills`, базовые атаки), порядок цели (`pick`), «стоит без удара» (`stuck`, 6 с / 20 с), разворот (`turn`), пульс респавна 600 мс (`watch` → `AiRaid.guardsUp`); зовёт только `AiRaid` |

Вне семьи `AiCrystal` зовётся только `AiCrystal.*` (`AiCrystalDeal` — изнутри и из харнесса `tools\crystal_test`).

### Данные

| Файл | Кто пишет | Что в нём |
|---|---|---|
| `kb\gear_tier.json` | `kb\tools\gen_gear_tier.py` (после `kb_class_gear.py`), правки — `kb\tools\gear_tier_overrides.txt` | уровень Low / Mid / Top на каждую вещь D–S (1 572); загрузка — `AiData.loadKb` → `AiCrystal.load` |
| `data\aibots\crystals.json` | сервер (по умолчанию), руками — владелец | включено, грейды, `never` / `always_low` (id или имя); перечитать — кнопка страницы настроек |
| `data\aibots\crystal_orders.json` | только `AiCrystalDeal.save` (через `.tmp`) | долги гномов живым игрокам (`format` 1): вещи, кристаллы, вещи назад; файл с ошибками копируется в `.broken` до записи |

`setup\23_world.ps1`: `crystal_orders.json` — «учёт», `crystals.json` — «настройки».

### Кристаллизация: путь

1. `sortBag` (все защиты сумки) → `AiCrystal.candidates` (SELL + TRADE, не в лоте, `refusal == null`, не в покое).
2. Гном: `breakOwn` → `AiSocial.crystallizeOwn`. Не гном: поход ставит Гиран (`AiTrip`, `toGiran`), шаг `CRYSTALLIZE` — гном рядом
   (`orderNear` → `AiSocial.crystallizeFor`: трейд вещи, разбивка, трейд кристаллов), остальное — Supply Crafter (`AiSocial.crystallize`);
   оставшееся — `notBroken`. Шаг `SHOP` в Гиране кандидатов торговцу не продаёт.
3. Тело (`AiSocial`): `crystallizeOwn` / `crystallizeFor` сами спрашивают `keptFromBreak` (запасная, вещь под купоном, вещь клана, несомая,
   комплект, «Дорогие»); вещь заказа (`AiCrystal.held`) — по правилам хозяина.
4. Заказ живого игрока: вещь отмечается (`HELD`) при подтверждении первого трейда; разбивка только после записи файла; должные кристаллы —
   KEEP в `sortBag`, вычет в `missingForCraft` и `AiMarket.surplusOf`; второй трейд отдаёт, остаток — долг.

### Гемы, Luxury, источник

`AiTraders`: гемы 2130–2134 (12 товаров по умолчанию, ключ `offered`); `AiCraftChain.source` — источник `luxury`.

### Маммоны

`AiSignsTrade` строит дело «потратить Ancient Adena»: `AiSignsMammon.merchant` (что купить и почему — строка `MAMMON buy … because …`),
`fitTimes` (сколько раз хватает AA), Black Marketeer — `blackMarket(adena, aa, план, в лотах, простой)`, простой — `AiSignsTrade.aaIdleAge`
(с первого лота AA, пока лишние AA не ушли; поверх перевыставленных лотов). Снятие SA — `saSwap`: только способность чужого вида, неизвестная
`AiCraft.saScore` способность остаётся.

### Катакомбы

`AiSignsParty.tick` → `AiSignsCrew.tick` (сбор, бафы, вход); `AiGroup.crewTick` — приём в пачку; `AiSignsDungeon.pick` / `takes` — выход
пачкой; `AiPull.crewCrowded`, `AiHunt.findTarget` / `autoPlayTarget` — цель только «не больше одного свободного агрессивного соседа в 600».
`AiSignsDungeon.restUntil` — отдых лидера (раньше читал `nextOuting` и отказывал себе).

### Бижа

`AiSocial.jewelWatch` — строка `EQUIP` о лучшей биже в сумке и причине; `AiBot.gearWatch` — `equipBestNow` не чаще 30 с после изменения сумки.

### Свита

`AiRaid.firstTarget` → `AiRaidGuards.pick`; `AiRaid.inFight` / `keepTarget` — `turn` / `stuck`; `AiRaid.guardsUp` — пульс. Свита на 9+ уровней
ниже бойца не берётся (проклятие рейда, `Creature#giveRaidCurse`). Эпики и план «сначала босс» (`AiRaidReview.plan(...).bossFirst()`) правило
не трогает.

**Проклятие и начало боя (25.12, ADR-0118).** `Raid.curseLevel` — низший уровень босса и его свиты по шаблону (`AiRaidGuards.curseLevel`,
список `Privates`; у эпика — сам босс): `AiRaid.fits` и приём живого игрока считают +8 от него, а не от босса. Кого бьёт босс, рейд
спрашивает только у `AiBot.victimOf` — `getTarget()` моба ближнего боя пуст. Фаза `BUFF` ждёт `AiRaidReview.START_MANA` (90 %) маны
лекарей, не дольше `MANA_WAIT_MS` сверх бафов; лекарь сидит, пока `AiRaidReview.rests`, и встаёт в `fight`.

### Харнессы

`tools\crystal_test`, `tools\mammon_test`, `tools\raid_guards_test`, `tools\signs_crew_test` (каждый — `run.ps1`, `-DepsRoot`); вместе с ними —
`traders_test`, `luxury_test`, `recipe_fate_test`, `run1220_test`, `console_test`, `signs_test`, `group_clan_test`, `raid_orders_test`, `WorldTest`.
