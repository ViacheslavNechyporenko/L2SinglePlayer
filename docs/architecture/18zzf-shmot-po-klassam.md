## 18zzf. Core 08.12: шмот по классам — таблица владельца, сеты целиком, альтернативы, выбор нейронки; агр-скиллы по игрокам (2026-12-08, квиз, ADR-0034)

**Данные.** `kb\tools\class_gear_table.txt` — таблица владельца (источник; 31 класс 2-й / 3-й профы, разделы 32–40 — базовые и 1-е профы, раздел 00 — бижутерия
и эпик). `kb\tools\kb_class_gear.py` остаётся единственным писателем `kb\class_gear.json`; парсер, алиасы имён, сеты датапака и «типизированные» вещи —
`kb\tools\kb_class_gear_table.py` (нужен `--datapack`: zip или папка `dist\game\data`; без него файл пишется по-старому, модуль работает по ролям). Нераспознанная
броня разделов 01–31 — выход с кодом 1; остальное нераспознанное — в `_meta.table_problems`. Новые ключи (старые не менялись):

| Ключ | Содержимое |
|---|---|
| `sets` | `{id сета датапака → name, grade, type HEAVY / LIGHT / MAGIC, parts {chest, legs, head, gloves, feet}, shield}` — `stats\armorsets\*.xml` |
| `piece_type` | `{itemId → тип}` — вещь слотов gloves / feet / head / legs, входящая в сеты только одного типа, если в семействе (один грейд, общая часть или общий корень имени) есть сет другого типа со своей вещью в том же слоте |
| `class_plan` | `{classId 2-й профы → name, grades {ГРЕЙД → armor [{name, set, parts, type, grade, off}], weapons [{ids, sa}]}, pre {NONE, D}, sa [], ls [{name, skill}]}` — порядок таблицы; `off` — «нежелательно» |
| `jewels_common`, `epic_order` | группы бижутерии по грейдам и порядок эпика (раздел 00) |
| `_meta.table`, `_meta.table_problems` | файл и sha256 таблицы; нераспознанные имена |

**Файлы модуля (все три — логика, ядро не вызывают).**

| Файл | Роль |
|---|---|
| `AiOutfit.java` (новый) | Данные таблицы (`load(root)` из `AiData.loadClassGear`, `reset`), ключ класса `classKey(chain)` (первый класс цепочки, который есть в `class_plan`; ниже 2-й профы NG / D берутся из `pre`), выбор бота `pick` и его хранение в `career` (`outfit.<ГРЕЙД>` = `a=…;w=…;sa=…;by=code\|model;asked=0\|1`), `reachable` (ГМ-шоп, торговец, рецепт, купон, рецепт Sealed-версии), `plan(...)` → `AiData.GearPlan` (set1 — выбор, set2 — следующий добываемый), варианты и текст вопроса модели (`options`, `question`, `schema`, `applyAnswer`, `committed`), `lsOrder`, `epicRank` |
| `AiOutfitFit.java` (новый) | Чистые функции на id: `completeSets`, `target` (целевой полный сет, запертые слоты), `mayWear`, `changes` / `upgrade` (что снять и надеть за вызов), `Choice` (выборы бота по грейдам, планы, ранги оружия, тип брони грейда, `saBestow`), `Have` (имущество: всё, носимое, сумка, надетое), `weaponBonus`, `foreign`, `jewelBonus`, `raiseByBag`; жребий `roll` (SplitMix64 от имени бота, класса, грейда) и разбор новых ключей kb |
| `AiOutfitAsk.java` (новый) | Вопрос OUTFIT модели: `ask(llm, bots)` из `AiLife.decide` (после рескью, перед стратегией), `due` (нужен ли вопрос), применение ответа на потоке ЛЛМ по свежему снимку сумки, строки `OUTFIT asked the model`, `OUTFIT DECISION` |

**Проводка.** `AiBrain.Profile` — шестое поле `AiOutfitFit.Choice outfit` (`null` — живой игрок и бот без персоны: поведение по роли, числа `score` прежние);
методы `plan(grade)`, `armorFor(grade)`, `locked(slot)`. Заполняет одна точка — `AiSocial.profile(Player)`; `Choice` кэшируется на бота (подпись сумки и
надетого, уровень, цепочка классов; 5 с; `AiSocial.forgetChoice`). `AiData.gearPlan(role, grade)` у потребителей заменён на `p.plan(grade)` (`AiBrain`, `AiCraft`,
`AiBazaarBot`, `AiGearGift`); `AiCraftLab.kitItems` — по роли. `AiBrain.rawScore` (только при `outfit != null`): оружие из списка класса — `900M − ранг × 10M`
(+1M за выбранную СА), любого вида и без штрафа «оружие кастера»; вещь `piece_type` чужого типа — 0; бижутерия — шаг 10M по группам раздела 00; эпик —
`200M + (8 − ранг) × 10M` (< 300M: `wornSet` не путает с сетом). `AiBrain.slotOpen(profile, gear)` — можно ли брать вещь в слот: в слот надетого полного сета —
только часть планового сета, и только если в сумке ещё нет вещи на этот слот; его зовут `planTrip`, `pickCrafts`, `AiSocial.warehouseGear`, `AiBazaarBot.gearGain`,
`AiClanLife`, `AiClanRecruit`, `AiTrip`.

**Одевание** (`AiSocial.equipBest`). Цель — `profile.outfit().target()`: первый полный сет из носимого имущества (грейд сверху вниз, не выше грейда уровня;
внутри грейда — выбор бота, порядок таблицы, надетый). `AiOutfitFit.changes` — снять вещь чужого типа, надеть все части нового полного сета; затем раунды
`upgrade` по свободным слотам (`mayWear`). Вещь, которую правило не пустило в запертый слот, пишется строкой `EQUIP keeps <сет> - <вещь> would break it` один раз
на пару (сет, вещь). Правило колец / серёг N1 и снятие вещей петов сохранены.

**Вопрос модели (контракт OUTFIT).** `AiLlm.requestDecision(bot, "OUTFIT", system, user, schema, …)` — чат-полоса 4B, приоритет бота, по одному, реплика игрока
обрывает. system = персона + `AiOutfit.SYSTEM`; user = класс, уровень, грейд, черты, «N) сет (тип, грейд); оружие [СА]» — 2–4 добываемых варианта, выбор кода
помечен; ответ `{"choice": 1..N}`. Номер вне списка или мусор — остаётся выбор кода (`by=code`, `asked=1`); пустой ответ — `asked=0`, повтор через 10 мин; ответ
после первой купленной части выбора не применяется. Вопрос задаётся на грейд уровня и на следующий за 3 уровня до него. `tools\llm_lane_test\fake_llm.py`:
ответ на OUTFIT `{"choice":2}`, слова `OUTSIDE` / `GARBAGE` / `SILENT` в вопросе — вне списка / мусор / пусто; порты — аргументами.

**СА, LS.** `AiCraft.chooseSa` — сначала СА выбранного варианта (`Choice.saBestow`). `AiEnchant.usefulSkill(aug, mage, ls)` — скилл из `AiOutfit.lsOrder`
(по id либо по имени без «Item Skill:» и уровня) полезен первым условием; порядок списка перекатом не догоняется.

**Агр-скиллы по игрокам (оверлей датапака, крючка ядра нет).** `src\datapack\scripts\handlers\skill\effects\AggroRule.java` (не эффект, не регистрируется —
подтягивается через `-sourcepath`) и копии стока `GetAgro.java`, `TargetMe.java`, `TargetMeProbability.java` с одной вставкой каждая; ставит шаг 10 раздел 3
(`Install-L2File`: сток один раз уходит в `data_backup_l2bot`). Классов модуля в них нет. `AggroRule.pulls(effector, effected)`: кастер или цель не игрок / саммон
игрока — `true` (мобы, РБ, NPC — как раньше); иначе `allowed(...)` по порядку: та же дуэль / игра Олимпиады — да; цель в мирной зоне — нет; пати / командный
канал — нет; клан / альянс / `isSiegeFriend` — нет; арена (оба в PVP, не SIEGE) — да; оба в SIEGE — да; взаимный вар — да; флаг / карма — да; иначе нет.
`GetAgro`: цель не прошла — нет ни её агра, ни волны; сосед в `range` — по тому же правилу. `TargetMe` / `TargetMeProbability`: `checkPvpSkill(...) && pulls(...)`.
Три копии привязаны к стоку коммита `a4c31517` — сторож: SHA-256 стоковых файлов в `tools\aggro_test\AggroRuleTest.java`; при обновлении Mobius сливать руками.
Откат: вернуть три файла из `server\game\data_backup_l2bot\scripts\handlers\skill\effects\`.

**Проверка без игры.** `tools\aggro_test\run.ps1` (сборка `EffectMasterHandler` со стоком + оверлеем «как сервер», таблица истинности, сторож версии, нет
`aibots` — ALL OK, 47); `python tools\class_gear_table_test\check.py` (ALL OK, 9097); `tools\outfit_test\run.ps1` — `OutfitFitTest` (61: Karmian + Avadon Gloves,
сет целиком, шлем Full Plate, чужой тип, повтор без изменений), `OutfitPickTest` (77: доли на 1 000 имён, хранение, недобываемые, 7 440 выборов на настоящем kb),
`OutfitWireTest` (56: `score`, `slotOpen`, планы), `OutfitAskTest` (25: вопрос через заглушку ЛЛМ на своих портах), `ScoreDump` (130 464 значения `score` у
профилей без выбора: HEAD = дерево).
