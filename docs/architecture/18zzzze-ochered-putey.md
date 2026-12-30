## 18zzzze. Очередь расчёта путей без затора (26.12, ADR-0136)

Два потока `AiPath` считают пути всех ботов по порядку запросов. Новых файлов модуля нет.

| Что | Где |
|---|---|
| Бот перестал ждать / сменил цель → запрос вон из очереди | `AiPath.cancel` ← `AiMove.dropGeo` и ветка «not answered» |
| Сколько ждать: 6 с в очереди, начатый поиск — до 3 с от начала | `AiPath.worthWaiting` (чистая), `Ticket.started`, `SEARCH_WAIT_MS` |
| «Не хватило предела» рядом с мобами помнится 60 с | `keepsDangerFail`, `dangerFailKept`, ключ `…/danger` в `CACHE`; стены и двери — те же |
| Измеритель | `AiPath.stats()` — в строке `PERF` (раз в 5 минут) и в панели ГМа: `queue`, `dropped`, `failures kept` |

Признак затора в debug.log — строки «geodata search not answered in 6 s» сотнями в минуту.
