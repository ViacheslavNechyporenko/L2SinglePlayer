## 18zk. Core 26.11b: лаборатория крафта, сет целиком, один сет плана, A / S через Маммона, копилка S с 70, старое — соклановцу (2026-11-26, квиз пользователя, 3 раунда)

**Цель крафта (AiCraft, логика).** `setGrade` — самый низкий надетый грейд по слотам сета (weapon, chest, legs, head, gloves, feet, shield у роли со щитом;
пусто = 0). `craftGrade` = clamp(setGrade + 1, B, грейд уровня) — сет доводится целиком перед следующим грейдом (бот 61 с недособранным B — B; 76 с половиной A —
A). `chosenSet(plan, s, grade)` — сет 1 (по гайдам, первый в `class_gear.json`), сет 2 — если его вещей надето (`AiBrain.wornSet`: бонус плана внутри грейда в
`score`) или лежит больше; кандидаты брони — только из выбранного сета, второй — лишь для слота, который выбранный скрафтить не может; полная броня / роба
закрывает ноги (`fullChest`). `sealedOf(id)` — Sealed-вещь, из которой кузнец делает предмет: B перчатки / сапоги — `AiData.unsealTo` (мультиселл 1002, кузнец
города, `smithJobs`), A / S броня и A бижа — `AiSignsTrade.sealedOf` (Blacksmith of Mammon за Ancient Adena: 311262506 A, **311262504 S** — новый в загрузке и
в шаге «распечатать» `AiSignsTrade.plan`). Без этого A / S броня целью не становилась (у неё нет своего рецепта).
**Копилка S** (`stock(s, keepOut)`): с `STOCK_LEVEL` 70, пока `craftGrade` < S — рецепты и куски (Good cls part / recipe) S-сета и лучшего крафтового S-оружия плана,
которых нет (рецепт — самый дешёвый вариант по недостающему); все ингредиенты этих вещей — в `keepOut`. `AiBrain.Wish` получил поле `stock` (конструкторы на 2 и 5
полей — без него): `keep` ∪ ингредиенты копилки → `use()` = STORE (склад, не NPC, не Рынок, не другим ботам — `AiMarket.surplusOf`); `AiQuest.optionValue` считает
награду из копилки «нужной» (×3); `AiBazaarBot.needs(wish, p)` — при 3 кк+ (сумка + склад) покупает и копилку.
**Журнал** (`journal`): `LAST` бот → {грейд, вещь, сет, слова}; при смене вещи или грейда — строка `PRIORITY Lv N: было -> стало [set …] - почему` в debug-лог
(CRAFT) и `AiCraftLab.onPriority`.

**Старое после апгрейда** (`AiBazaarBot.clanFirst`, перед выставлением шмота на Рынок): B+ не надетая вещь, бот в клане → соклановец онлайн (бот или живой), для
которого она лучший апгрейд (`AiBrain.score` против его `lastingScores`) → лот `reservedFor` (15 мин, `AiBazaar.post`) за цену × (1 − скидка), скидка
0,30 + 0,10 × честь − 0,20 × жадность, в пределах 15–40 %; бот-покупатель с деньгами — `AiBazaar.take` сразу; живому — строка в клан-чате (`AiClanCore.say`).
Никому — вопрос «кому надо?» в клан-чат (не чаще раза в 2 мин) и обычный Рынок. Одна вещь — раз в 6 ч (`CLAN_ASKED`). `AiClanLife.gear` (подарок / заём в склад
клана) — теперь только D–C.

**Лаборатория** (`AiCraftLab`, тело только для теста: персонажи, уровень, класс, шмот, адена, Premium, клан — вызовы ядра разрешены). Команды `//aibot craftlab
start | status | report | level <бот> <ур> | end confirm`; Alt+B → кнопка **Lab** (`panel craftlab [start|report]`, страница: кнопки, сводка проверок, строка на бота:
`+` / `x` / `.`, без bgcolor и вложенных таблиц). Старт: проверка `PremiumSystemConfig.PREMIUM_SYSTEM_ENABLED`; по `AiCareer.ROSTER` (31) — уровни по кругу 51 / 60 / 69 / 75,
имя `Lb<ур><класс>` (≤ 16); раз в 3 с: `spawnBot(имя, база, null, профа)` → `setPlayerClass` / `setBaseClass` (профа до опыта — `onLevelUp` не покупает профу) →
`addExpAndSp(до уровня)` → `giveAvailableSkills` → набор: оружие и сет 1 плана грейда `kitGrade` (C / B / B / A; каждый второй 75 — A только оружие и грудь,
остальное из B-сета), щит, бижа (2 серьги, 2 кольца) + адена (1,5 / 4 / 8 / 15 кк) → `setPremiumStatus(true)` → Гиран (`AiTrip.SQUARE_*`) → клан `CraftLab`
(`AiClanCore.create` первым ботом, `Clan#changeLevel(4)`, остальные `AiClanCore.join`). Тик 60 с: Premium снова (вход сбрасывает), проверки, отчёт на 60 и 120 мин,
`data\aibots\craftlab.json` (свой плоский формат; после рестарта — `init` из `AiBotManager.init`).
Проверки: GOAL — цель живого `Wish` того грейда, что правило (3 тика подряд не так — FAIL); STEP — через 4 мин после порога 52 / 61 / 70 / 76 цель по правилу (70 —
копилка не пуста); FARM — рецепт / кусок цели или копилки прибавился без покупки в эту минуту; STOCK — прибавилось в копилке или взят квест 617 / 619 / 623;
BUY / SELL — `onTrade` (AiBazaar после сделки, вне блокировки — только очередь), `onBotSale` (AiTrip BOT_MARKET), `onCraftBuy` (CRAFT_BUY); CRAFT — `onCraft`
(AiTrip, крафт вещи у крафтера Гирана); WEAR — надет продукт крафта (или его распечатанный вид: 1002 / Маммон); CLAN — `onClanSale`; QUEST — квесты 358, 617,
619, 623, 627, 631, 640, 647 (`QuestState`). Скорость: `speed(name)` = 4 у лаборатории — тик Рынка (`AiBazaarBot._next`), повтор рынка ботов (`AiMarket.mayTry`),
вопрос клану; квестовые предметы ×`QUEST_ITEM_BONUS` 20 — крючок H12 → `AiBotManager.questItemBonus`. Конец: отчёт, `ClanTable#destroyClan`, `despawnBot`,
`GameClient.deleteCharByObjId`, `AiBazaar.forget`, файл памяти, craftlab.json удалён. Лог — `log\aibots\craftlab.log`, отчёт — `craftlab_report.txt`.
Рейты — `setup\14_craftlab_rates` (+ `_undo`): Premium ×100 / ×200, адена ×50, опыт ×1, `DropMaxOccurrencesNormal` 5; бэкап — `server\backup\craftlab`.

**Данные.** `kb\tools\kb_class_gear.py` (+ `kb\class_gear.json`): HEALER A — Tallum Tunic первым (было Majestic Robe).

**Файлы.** Новые: `AiCraftLab` (тело, тест), `tools\craftlab_test\CraftLabTest.java` (харнесс, не в сборке), `setup\14_craftlab_rates.ps1 / .bat / _undo.bat`.
Изменены: AiCraft, AiBrain (`Wish.stock`, `wornSet`), AiQuest, AiBazaarBot (`clanFirst`, `needs(wish, p)`, скорость), AiBazaar (`onTrade`), AiClanLife (D–C),
AiMarket (скорость), AiTrip (`SQUARE_*` в пакете, `onCraft`, `onBotSale`, `onCraftBuy`), AiSignsTrade (S-распечатка, `sealedOf`, `unsealedFrom`), AiBotManager
(`craftlab`, `questItemBonus`, `AiCraftLab.init`), AiPanel (кнопка Lab, вкладка), `setup\09_build_bots.ps1` (H12a–c).

**Правки после первого запуска (26.11 20:51).** `AiBot.placeAt(Location)` — перенос и точка дома без «охоться здесь» (`relocate` ставит место игрока,
`AiHunt.setSpotHere(..., true)`, оно держится и пустым) — лаборатория ставит ботов на площадь Гирана им. Стрелы: `AiBrain.isFreeArrow` (17 / 1341–1345) в
`isGmFree` — бесплатно ботам в ГМ-шопе (шаг SHOP идёт к NPC 50100), `planTrip` пополняет до `ARROW_STOCK` 3 000 ниже половины без денег, `tripNeed` — ниже 15 %
без проверки денег. `AiGroup.askParty` — пати могла распасться (null).
