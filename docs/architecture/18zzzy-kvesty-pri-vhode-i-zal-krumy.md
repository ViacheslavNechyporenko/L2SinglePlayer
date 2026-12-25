## 18zzzy. Квесты при входе бота и зал Cruma Tower (25.12, ADR-0127)

| Файл | Вид | Что делает |
|---|---|---|
| `AiBot.java` | тело | `spawn`: `Quest.playerEnter(player)` между `Player.load` и `spawnMe` — квесты бота из базы |
| `AiJourney.java` | логика | `reach`: `sameHall`, `onFoot` — цепочка телепортов в зал, до которого ближе дойти, заменяется ходьбой |

- Бот входит в мир только через `AiBot.spawn` (вход, `relog`, `relogin`, перезапуск сервера); второй `Player.load` в модуле обязан грузить
  квесты так же.
- `Arrival` с пустым `legs` и ценой больше нуля — «дойти пешком через этот зал»; у плана без телепортов `firstWalk` и `lastWalk` — весь путь.
- Кэш залов (`_halls`) живёт, пока не сменился список телепортистов.

### Проверка без игры

`tools\quest_login_test\run.ps1`; вместе с ним — `route_links_test`, `run1225_test`, `popular_places_test`, `goal_roads_plan_test`.
