## 10. База знаний (KB)

**Цифры и ID — только из datapack сервера** (`dist\game\data`): XML предметов, скиллов, NPC, дропа/спойла, спавнов,
магазинов, мультиселлов, рецептов, манора, деревьев скиллов, регионов, телепортов, скрипты и html квестов.
Так KB всегда совпадает с тем, что реально работает на сервере. Тексты и сленг — из клиента и словаря (раздел 10a);
вики (l2db.ru, linedia.ru) — только как подсказка для сленга и названий полезных квестов, их страницы не копируются.

Конвейер:
1. `setup\04_kb_export.bat` (пользователь) — пакует `game\data` в `kb\source\datapack.zip`.
2. Claude в облаке запускает генератор `python kb\tools\build_kb.py` (Python 3.8+, только стандартная библиотека; можно запустить и на ПК)
   → `kb\*.json` + `kb\build_kb.log` (счётчики, сводка нерешённого по квестам). ~7 секунд, ~22 МБ JSON.
3. Деплой: копия `kb\*.json` → `server\game\data\aibots\kb\`. Читает `AiData.java` (скрипт деплоя — этап 1).
4. При обновлении Mobius — повторить шаги 1–3. Руками `kb\*.json` не правятся: исправления — в генераторе или в `data/aibots/quests.json`.

Генератор (лимит ~800 строк на файл, деление по домену):

| Файл | Что делает |
|---|---|
| `kb/tools/build_kb.py` | точка входа; сборка 10 выходных файлов, кластеризация зон охоты |
| `kb/tools/kb_load.py` | чтение datapack.zip: items, skills, деревья, NPC, спавны, регионы, телепорты, магазины, рецепты, манор |
| `kb/tools/kb_quests.py` | эвристический разбор Java-скриптов квестов |
| `kb/tools/kb_common.py` | константы (проверены по исходникам Mobius), таблица классов `PlayerClass`, утилиты, запись JSON |

Формат каждого файла: `{"_meta": {...}, "<ключ>": [ запись на строку ]}`. В `_meta`: время сборки, sha1 архива, число записей,
`note` — смысл полей. Каждая запись несёт `src` — путь в datapack.

| Файл | Ключ | Содержимое |
|---|---|---|
| `items.json` | `items` | id, name, type, sub (тип оружия/брони/etc), grade, price (референс), sell (= price/2, цена продажи NPC), shop_price (дешевле всего у NPC, без налога замка), weight, stack, quest, trade, roles (soulshot, spiritshot, blessed_spiritshot, potion, arrow, crystal, gemstone, recipe, skill_book, material, scroll, enchant_scroll, seed, crop, herb, quest_item, weapon, armor, jewelry…), teaches (для книг), stats, skills, desc |
| `skills.json` | `skills` | только изучаемые скиллы: id, name, cat (phys_attack, magic_attack, buff, debuff, heal, passive, toggle, summon, spoil, sweep, resurrect, utility — эвристика), op, target, magic, effects, levels[] (mp, range, reuse, cast, power, mlvl, item) |
| `skill_learn.json` | `classes` | для каждого класса: race, tier (0–3), parent, inherits (цепочка родителей), trainers (NPC из SkillLearn.xml), skills — **только своё дерево**; полное дерево = своё + деревья из `inherits` (так делает `SkillTreeData`). items = требуемые книги. Плюс особые деревья (fishing, pledge, noble, hero) |
| `npcs.json` | `npcs` | все NPC: тип, уровень, HP/MP/атака/защита, exp, sp, aggro, sowable, drop (eff = шанс группы × шанс предмета / 100, x1), spoil, spawns (точки; r — радиус территории), region, teleports (для ГК) |
| `shops.json` | `lists` | buylist (эффективная цена) и multisell (in → out); `usable: false` — список без NPC (GM-шоп, комьюнити), боты игнорируют |
| `item_sources.json` | `items` | обратный индекс: item → shop / multisell / craft / quest / manor_reward / harvest / spoil / drop (с шансом, уровнем моба, spawned) |
| `quests.json` | `quests` | id, name, start/talk/kill NPC (с координатами), min/max level, races, classes, repeatable, rewards (adena, exp, sp, items — все возможные варианты), collect (предмет, количество, с каких мобов), cond_max, description (html-предложение квеста), **unresolved** — что не извлеклось |
| `recipes.json` | `recipes` | результат, ингредиенты, шанс, craft_level, kind (dwarven/common), MP, предмет-рецепт |
| `manor.json` | `crops` | замок, семя/урожай/зрелый урожай, награды 1/2, уровень, лимиты, цена семени, mobs — sowable-мобы в регионах замка с уровнем семя±5 |
| `hunting_zones.json` | `zones` | кластеры спавнов мобов: центр, радиус, уровни (min/max/median/avg), мобы, плотность, exp/sp/adena/дроп/спойл **на убийство**, доля агро, регион и замок, ближайший ГК и ближайшая точка телепорта |

Как считаются зоны: территории спавна обычных мобов (тип Monster/FeedableBeast, exp > 0, не custom) жадно сливаются,
начиная с ближайших, пока зона не шире ~16k (радиус ≤ 8000), разброс уровней мобов ≤ 8, перепад высот ≤ 1200;
зоны меньше 5 мобов отбрасываются. Опыт **в час** не хранится: он зависит от скорости убийства конкретного бота — считает AiBrain
(exp_per_kill × убийств в час). Значения на убийство — верхняя оценка при x1 (без лимита `DropMaxOccurrences=2` и штрафа за разницу уровней).

Нерешённое по квестам (`unresolved`, сводка в `kb\build_kb.log`): `multi_step_order` (порядок шагов при cond > 2),
`spawns_npcs` (квест спавнит своих NPC), `no_rewards_found`, `kill_without_item` (убийства двигают cond напрямую — число не извлечь),
`kill_to_item_mapping`, `class_eq_check` / `race_eq_check` / `mage_or_fighter_check` (условие в виде ==, смысл неясен), `unresolved_args`,
`no_min_level`, `no_start_npc`, `repeatability_unknown`. Это дополняется руками в `data/aibots/quests.json` при работе над этапом 6 —
только для квестов, которые реально нужны ботам (сначала профессии).
