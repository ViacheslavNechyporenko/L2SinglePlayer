## 18zzzk. Один разум облачного бота (21.12, ADR-0094)

Реплика живого игрока боту на облаке (`mind` в `AiBotManager.ask`) → код слышит только точный приказ (`AiGoals.instant(…, exact)`), ответ на названную цену
(`AiBuffs.playerBuffLine(…, mind)`), кодовые фразы → остальное `AiLlm.agent`; беседа (`converse`) — только вопрос о прошлом (`AiDossier.topic`).

| Часть | Где | Что делает |
|---|---|---|
| Правило | `AiLlm.MIND_RULE` | смысл просьбы, поправка всегда права, `lesson` |
| Рычаги | поле `mind` → `AiModels.mind` / `act` | `lead`, `leave`, `local` — те же, что у готовых слов; `obeyed` — только хозяин |
| Старшая | `mind = strong` или план с ошибками → `callSenior` | та же реплика с приказом `SENIOR`, `AiCloud.setStrong` до ответа или конца плана; 20 в час (`seniorTurn`); у `AiHands` — первые 4 шага |
| Уроки | `AiPersona.addLesson` | 12 у облачного, 5 у локального; видны в `persona`, `AiHands.question`, `besideUser` |
| Место в просьбе | `AiHands.instead` | план из одних `STAND` / `EMOTE` / `STAY` / `SIT` при слове места → руки |
| Рядом с хозяином | `AiTutorDrive`, `Session.beside` | вопрос `BESIDE` + `eyes`, ответ — грамматика `AiHands.schema(false)`, шаг `AiHands.step`; отдых — `ASSIST` хозяина 2 минуты; `heard` — слово хозяина, пауза 20 с, `mine = false` |

Проверка: `tools\hands_test\run.ps1`. В игре не проверено — за владельцем.
