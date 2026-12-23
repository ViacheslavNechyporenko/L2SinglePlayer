## 18zzzi. Модель у каждого бота, полное управление (21.12, ADR-0092)

| Что | Куда идёт у облачного бота |
|---|---|
| разговор с живым игроком | `AiLlm.cloudLane` (`AiModels.cloud`); облако молчит — локальная модель |
| решения `STRATEGY`, `OUTFIT`, `QUEST RESCUE` | `AiLlm.requestDecision` → `AiTutor.ask(DECISION)`; отказ — локальная модель |
| смерти, квест, подземелье, рейд | `AiTutor.consider` / `AiRaidReview.ask` — только `AiModels.tutored` (облачный бот либо `CloudTutorAll`) |

`AiBotManager.heard` → `AiModels.heard` (раньше кодовых фраз спутницы) → `AiTutorDrive.lead / leave` либо `AiModels.set`. Полное управление — та же
`AiTutorDrive.Session` с `full`: без предела шагов и времени, `waits` вместо конца, `nextAsk` — пауза до следующего вопроса, вопросы — тема `FULL`
(быстрая модель), каждый десятый — `DRIVE` (сильная). Кончились вопросы часа — `RESUME`, бот живёт сам.

Бережливость `AiTutor`: `worth` (очевидное — код), `CASE_GAP_MS`, `ANSWERS` (готовый ответ). Ворота подземелья — `AiCoach.dungeonReady` в
`AiSignsDungeon.pick`. Ключ `life.ini` `CloudTutorAll` = `false`. Страница: POST `/api/ai/bots` (все боты и их расход; поиск и
фильтр — в `ai.js`), POST `/api/ai/bots/set` `{name, cloud | lead}` либо `{all: false}`. Рубильник страницы — ключи `CloudEnabled` + `CloudTutorAll`.
**Дверь к деньгам** — `AiCloud.ask`: разговор — `AiModels.cloud(бот)`, наставник — `AiModels.tutored(бот)`, иначе отказ до запроса; мимо — только проверка
связи со страницы. Расход по ботам — `cloud_usage.json`, `hours[].bots` = `{имя: [запросы, токены, $]}` → `AiCloud.spentBy`. Флаг `cloud` файла
`companion.json` больше не выключатель: `AiCompanion.cloudBefore` читает его один раз, пока нет `cloud_bots.json`; фразы — `AiCompanion.setCloud` → `AiModels.set`.
Лимиты ведения наставником теперь: 10 шагов, 2 бота в час. Проверка: `tools\tutor_test`, `cloud_test`, `console_test`.
