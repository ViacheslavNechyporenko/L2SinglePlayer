## 18zzzp. Список кристаллизации страницей, иконки вещей (24.12, ADR-0103)

Заменяет в разделе 18zzzo уровни Low / Mid / Top: что бот бьёт на кристаллы сам, решает список владельца. Остальное в 18zzzo
(гном, заказы, два трейда, запись долга, «вещь отдыхает 6 часов») — в силе.

| Файл | Вид | Что делает |
|---|---|---|
| `AiCrystal.java` | логика, фасад семьи | правило `refusal(baseId, grade, config)`: D–S и база вещи в списке; `baseOf` (оружие с SA → база); файл списка (`load`, `reloadConfig`, `parseConfig`, `text`); строки страницы (`rows`, `listed`, `category`); ручки страницы (`listForPage`, `saveFromPage`, `fromPage`, `reloadFromPage`, `state`) |
| `AiCrystalAsk.java` | логика, семья `AiCrystal` | вопрос живому игроку о последней вещи места: `lastOne` (чистое правило и по сумке игрока), память вопроса и «да» на 5 минут (`doubt`, `question`, `answer`, `sure`, `forget`) |
| `AiCrystalDeal.java` | логика, семья `AiCrystal` | как в 18zzzo; первый трейд заказа не берёт последнюю вещь без «да» (`onTradeRequest`), «да» разбирает `onWord` раньше слов заказа |
| `src\aibots\web\crystals.html`, `crystals.js` | страница | вкладки грейдов, три категории, группы, плитки с иконками, поиск, сохранение одним запросом |
| `src\aibots\web\icons\*.png`, `index.json` | данные страницы | иконки клиента 32 × 32 и карта «id вещи → имя файла» |
| `kb\tools\gen_item_icons.py` | генератор | `Icon.utx` клиента → PNG и `index.json` |

### Правило

- Бот сам бьёт вещь, только если: кристаллизация включена, грейд D–S, база вещи есть в `list`, вещь — кандидат
  (`AiCrystal.candidates`: SELL / TRADE `AiSocial.sortBag`, не «отдыхает»), её не держат `AiCompanion.keeps`, `AiCrystalDeal.held`,
  `AiBag.expensive`, и игра её бьёт (`AiSocial.mayBreak`, `keptFromBreak`).
- Вариант оружия с SA — та же строка, что база: в списке хранятся только id баз.
- Вне списка — только по заказу живого игрока (18zzzo): на заказ список не действует.
- Последняя вещь места у живого игрока (нет другой не хуже: грейд выше, либо тот же грейд и справочная цена не ниже; цельная
  броня закрывает верх и низ) — первый трейд отменяется, гном спрашивает шёпотом; после «да» следующий трейд её берёт.

### Файл `data\aibots\crystals.json`

Формат 2: `{"format": 2, "comment": "…", "enabled": true, "list": [id, …]}`. Пишут `AiCrystal.reloadConfig` (нет файла — список по
умолчанию `kb\crystals_default.json`, выбор владельца 24.12; нет и его — пустой список) и `saveFromPage` (страница; через `.tmp`). Формат 1 (ADR-0101) читается: только `enabled`, список пуст. Битый файл —
пустой список и текст ошибки в состоянии. Чужие id в теле сохранения пропускаются и считаются в ответе.
Список по умолчанию читается при каждой загрузке (`readDefaults` → `_defaults`), уходит странице полем `defaults` ответа
`/api/ai/crystals/list` и ставится кнопкой «По умолчанию» (`defaultsOf` в `crystals.js` — только строки страницы; на сервер —
после «Сохранить»). Существующий `crystals.json` он не перезаписывает.

### Ручки (`AiConsole`, все — POST с `X-AiMap`)

| Путь | Что |
|---|---|
| `/api/ai/crystals/list` | `{ok, crystals: состояние, items: [{id, name, grade, cat, slot, kind, on}]}` |
| `/api/ai/crystals/save` | тело `{enabled, list}` → `{ok, error, crystals}`; применяется сразу |
| `/api/ai/crystals/reload` | файл прочитан заново (после правки руками) |

Часть `crystals` в `GET /api/ai/state`: `file`, `enabled`, `listed`, `error`, `read`, `orders`.

### Иконки

`python kb\tools\gen_item_icons.py --kb kb --datapack kb\source\datapack.zip --client client --out src\aibots\web\icons` —
последняя строка `ITEM ICONS DONE items=N with_icon=N files=N problems=0` (24.12: 1572 / 1572 / 1961 / 0; с ADR-0110 файлы — для всех предметов, `index.json` — D–S). Имя иконки вещи берётся
из датапака (`icon`), текстура — из `client\systextures\Icon.utx`: заголовок 28 байт, дальше XOR ключом `байт[28] ^ 0xC1`, таблицы
имён и экспортов UE2, после свойств текстуры — 4 байта L2, число мипов, смещение, размер, данные; DXT1 / 3 / 5. Запускать только при
смене клиента или появлении новых вещей в `kb\gear.json`; шаг 09 кладёт папку на сервер вместе со страницами (7b), клиент ему не
нужен. Страница без иконки показывает серый квадрат.

### Проверка без игры

`powershell -NoProfile -ExecutionPolicy Bypass -File tools\crystal_test\run.ps1` (сам собирает модуль; под Node — ещё
`tools\map_page_test\crystals_check.js`): 24.12 — CRYSTAL TEST ALL OK (215), CRYSTALS CHECK ALL OK (43).
