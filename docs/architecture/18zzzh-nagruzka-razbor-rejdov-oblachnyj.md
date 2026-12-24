## 18zzzh. Нагрузка, разбор рейдов, облачный наставник (21.12, ADR-0091)

**Разбор рейда.** `AiRaid.fight / inFight` → `retreat` → `AiRaidReview.look` (раз в 1,5 с; возвращает причину отступления) → `AiRaid.end` →
`AiRaidReview.finish`: числа (`Facts`) → причины (`Cause`) → правки (`Fix`) → план (`Plan`) → модель → обсуждение.

| План | Где работает | Границы |
|---|---|---|
| хилы, танки | `AiRaid.compose` | 1–3, 1–2 |
| ожидание урона после танка | `AiRaid.fight` | 4–13 с |
| мана хилов к началу | `phaseTick`, BUFF → FIGHT | 0–90 %, ждёт до 90 с |
| отступить при N погибших | `look` | 0 — половина; не при ≤ 25 % HP владыки |
| на сколько подрасти | `candidates` (штраф к счёту, не запрет) | 0–4 уровня |
| владыка первым | `firstTarget` | да / нет |

**Наставник.** `AiTutor.ask(тема, бот, задание, факты, схема, …)` → `AiCloud.tutor` (свой поток, свои лимиты). Вызывают: `AiRaidReview.ask`,
`AiCoach.ask` (смерти), `AiQuest.rescueOrDrop` (застрявший шаг), `AiSignsDungeon.endOuting` (смерть или бегство). `false` — вызвавший идёт прежним путём.
Меры — `AiTutor.Fix` → методы `AiHunt`, `AiQuest`, `AiGoals`. `AiTutorDrive`: вопрос → один шаг через `AiTools.fromPlan` →
`AiGoals.command` → исход → следующий вопрос.

| Ключ `life.ini` | По умолчанию | Смысл |
|---|---|---|
| `CloudTutorUsdPerHour` | 1 | $ в час; 0 — наставник выключен |
| `CloudTutorUsdPerDay` | 10 | $ за 24 часа; 0 — без лимита |
| `CloudTutorDrives` | 1 | скольких ботов ведёт сразу, 0–5 |

`cloud_usage.json`: поля `tutorTokens`, `tutorUsd` — часть общих чисел часа, общие лимиты её не считают. Страница — `/api/ai/state`, часть `tutor`.
Проверка: `tools\tutor_test`, `closed_place_test`, `minion_hook_test`, `cloud_test`.
