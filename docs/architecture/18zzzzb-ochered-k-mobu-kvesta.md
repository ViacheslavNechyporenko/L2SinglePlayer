## 18zzzzb. Очередь к единственному мобу квеста (26.12, ADR-0131)

| Файл | Вид | Что делает |
|---|---|---|
| `AiQuestQueue.java` | логика | очереди по id моба (`LINES`): порядок `Line`, чей моб `handsOff`, перемирие `together`, места шеренги `slots` |
| `AiHunt.java` | тело | `queuePlace` (место в очереди, каждый тик на месте квеста), `queue` (ждать, бить в свой ход, встать на место), `inQueue` |

- Очередь есть только у шага, мобов которого в мире не больше `FEW` (2); она в памяти, на диск не пишется.
- `handsOff` зовёт `AiQuestMates.handsOff`, `together` — `AiCursed.truce`, `AiRival.quarrel` и `onSteal`.
- Отметка о присутствии действует 10 с (`ACTIVE_MS`), место хранится 3 минуты (`AWAY_MS`).
- Сторож застоя (`AiBot.progressWatch`), таймеры квеста (`AiQuest`) и шаг из толпы (`huntSpread`) спрашивают `AiHunt.inQueue`.

### Шаг `meet` (26.12, ADR-0137)

NPC, которого скрипт ставит на месте убитого моба (Raldo, #211 cond 7 и 10). Вид шага пишет генератор (`kb_quest_plan.py`, `meet_steps`), ведёт
`AiQuest.meet`: NPC рядом — разговор, нет — `huntFor` тех же мобов в той же очереди. `talkTo` для такого NPC не годится: закроет квест как
«NPC не поставлен».

### Проверка без игры

`tools\quest_queue_test\run.ps1`; вместе с ним — `quest_mates_test`, `quest_work_test`, `cursed_hunt_test`, `hunt_pick_test`.
