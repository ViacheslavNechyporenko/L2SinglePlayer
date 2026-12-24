## 18zzzq. Страница «Рейтинг»: топы, статистика, история (24.12, ADR-0105, ADR-0110)

| Файл | Вид | Что делает |
|---|---|---|
| `AiMapRank.java` | тело, только чтение (пишет один свой файл) | персонажи из базы и мира, кланы, раса и роль по классу, JSON страницы, запись истории |
| `AiMap.java` | тело | пути `/api/rank`, `/api/rank/history`, `/api/rank/items`; `start` запускает поток истории |
| `src\aibots\web\rank.html`, `rank.css`, `rank.js` | страница | вкладки «Уровень», «PvP», «PK», «Кланы», «Адена», фильтры, сортировка; стиль — `ai.css` |
| `src\aibots\web\rank_stat.js` | страница | вкладка «Статистика»: расы, уровни, роли, классы, сравнение, графики истории |
| `src\aibots\web\rank_inv.js` | страница | окно с вещами: последняя колонка — инвентарь персонажа или склад клана (ADR-0110) |

### Данные

- `GET /api/rank` → `{updated, keep, people: [{name, lvl, cls, race, role, clan, pvp, pk, adena, human}], clans: [{name, lvl, leader, members,
  rep, adena, pvp, pk}]}`. Считается не чаще раза в `KEEP_MS` (10 минут), страница сама ждёт `updated + keep`.
- Не идут: ГМы, боты лабораторий, персонажи в очереди на удаление, «недоделанные» боты (`unfinished`: не в игре, 1 уровень, адены нет;
  кроме Claude). Живой — аккаунт без `AiBot.ACCOUNT_PREFIX`.
- Роли: `tank`, `melee`, `rogue`, `dagger`, `archer`, `mage`, `summoner`, `healer`, `support`, `spoiler`, `crafter`, `none` (без профессии). Одна
  таблица — `AiMapRank.role`; подписи — `ROLES` в `rank.js`. Новая роль — в обоих местах.

### Вещи (ADR-0110)

- `GET /api/rank/items?who=<имя>` → `{online, bag: [вещь], wh: [вещь]}`, `?clan=<клан>` → `{clan: [вещь]}`; вещь — `{id, n, ench, mana, worn, name, icon,
  grade, kind, part}`. По нажатию, без хранения: в мире — из памяти, не в игре — таблица `items`. Кого нет в рейтинге — `{"error"}`.
- `mana` — минуты теневой вещи, −1 — не теневая. `kind` — `gear`, `supply`, `res`, `recipe`, `quest`, `other` (`AiMapRank.kind`; подписи — `KINDS` в
  `rank_inv.js`). Новая группа — в обоих местах.
- Картинка — `icons\<icon>.png`: имя даёт сервер (`AiMapRank.icon`), файлы всех предметов пишет `kb\tools\gen_item_icons.py`.
- Открытое окно в адресе страницы не хранится.

### История `data\aibots\rank_history.jsonl`

Строка — день: `{"day": "ГГГГ-ММ-ДД", "all" | "bots" | "live": {"sum": [число, уровни, адена, PvP, PK], "race": {…}, "role": {…}}}`.
Только дозапись, перевод строки идёт первым: обрыв портит одну строку, чтение её пропускает. День без сервера — без строки, на
графике разрыв. Вайп файл не трогает. `GET /api/rank/history` → `{days: [...]}`. Копия мира (шаг 23) файл берёт, назад не кладёт.

### Правила

- Вкладка и фильтры — только в адресе страницы (`#level&race=DWARF&role=spoiler&who=bots`), другого состояния нет.
- Цвета рас в графиках закреплены за расой (`COLORS` в `rank_stat.js`), от порядка и фильтра не зависят.

Проверка без игры — `tools\rank_test\run.ps1`.
