## 18zzzl. Облачный агент со свободными командами (21.12, ADR-0095)

Дело (`AiAgent.Work`) → `question` (итоги команд, строка о каждом персонаже, `status` дела) → `AiCloud.agent` (сильная модель — по слову дела) → JSON `{think, cmds[{who, cmd}],
notes, say, state, report, lesson}` → `AiAgentRun.order` каждого персонажа. Разговор длиннее предела начинается заново с записной книжки `notes`. Пока команда идёт, `AiBot.tick`
этого бота стоит (`AiAgent.tick`), кроме `engine` и режимов.

| Часть | Где | Что делает |
|---|---|---|
| Команды | `AiAgentRun.begin / other` | глаза и книги, тело, бой, речь, `engine`, движения `AiHands.MOVES`, любое действие `AiGoals`; незнакомое — отказ со словами, чем заменить |
| Права | `AiAgentRun.Right` | `OWNER` (силы, `gm`), `LAB` (`jump`, `slay`, `gm` о себе — `AiAgentGm.LAB_GM`), `HONEST`; проверяются на каждом вопросе и команде; «никогда» — `AiPowersBody.invoke` |
| Исходники | `AiAgentFiles` | только чтение, корни `ROOTS`; ини-файлов и выхода из корней нет |
| Квесты | `AiAgentQuests` | `AiQuestLog.counts` → `AiQuestLab.command` → `AiAgent.work`; лаборатория не закрывает квест, пока `holds`; «пройден» — слово игры (`done`) |
| Гайд | `AiAgentGuides` | `fix <шаг> …` поверх плана: `step`, `button`, `run` (`AiQuest.script`), `equip` (`AiQuest`, снимается `gearAgain`); состояния DRAFT → TRIAL → READY → APPROVED / REJECTED |
| Рейд | `AiAgentRaid` | `begins` (фаза BUFF) … `ended` (`AiRaid.end`); тактика `tactic` = живая командира → одобренная → `byCode`; `stepOut`, `mayRebuff`, `healLine`, `focus`, `penalty` |
| Страница | `ai.html`, `POST /api/ai/agent` | `{act: approve / reject / again, kind, id}`, `{act: quest, id}` — разобрать первым |

`agent_guides.json` (`"format": 1`): `quests` — номер, имя, состояние, правки шагов, кто прошёл; `raids` — босс, тактика, попытки, победы.
Настройки `life.ini`: `CloudAgent` (по умолчанию `true`), `CloudAgentSteps` (100, вопросов на дело). Проверка: `tools\agent_test\run.ps1`. В игре не проверено — за владельцем.
