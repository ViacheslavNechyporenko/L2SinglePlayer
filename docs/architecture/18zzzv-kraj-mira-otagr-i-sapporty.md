## 18zzzv. Край мира, отагр монстра и уязвимые саппорты (25.12, ADR-0117)

**Край мира.** Геодата плоских тайлов проходима до самого края мира и дальше; ядро за краем бросает ошибку на любом движении.
- `AiMove.edgeDistance / edgeSafe` — чистые правила; новый код, который сам выбирает точку «прочь от кого-то», спрашивает
  `edgeSafe` (запас `EDGE_STEP` 2000).
- `AiBot.edgeRescue` (насос): ближе `EDGE_RESCUE` (1500) к краю — в город; за краем координата сначала пишется в `Location`.

**Отагр монстра.** `life.ini` `MobChaseRange` (10 000; 0 — как в `NPC.ini` ядра; 1 000–50 000) → `AiLife.mobChaseRange()` →
`AiMobInfo.plugChase`: поля ядра `NpcConfig.AGGRO_DISTANCE_CHECK_ENABLED / _RANGE / _RESTORE_LIFE` («ключ либо значение
ядра», первое значение ядра запоминается). Сброс агра, лечение и дорогу на спавн делает ядро (`AttackableAI.thinkAttack`).
Рейд-боссы и спавны со своим `chaseRange` не затронуты. Крючка нет.

**Уязвимый саппорт** — `AiFrail.java` (тело: мир, геодата, спавн и агр монстра, касты). Классы — `AiFrail.CLASSES`
(15, 16, 97, 17, 98, 29, 30, 105, 42, 43, 112); «один» — `AiFrail.alone` (вне пати).

| Что | Где |
|---|---|
| Когда уходит: HP < 50 %, при 2+ монстрах < 70 % | `AiFrail.losing` ← `AiHunt.panicDue / panic` |
| Сразу к свитку, без круга бегства; красный — по-старому | `AiHunt.panic` |
| Тик «монстры на мне перед чтением»: `SAFE / CAST / RUN / RELOG` | `AiFrail.step / decide` ← `AiHunt.clearChasers` ← `AiBot.clearTick` |
| Умение остановки с шансом ≥ 50 % | `AiFrail.stop` (`AiTacticsPlan.pick`, `AiTacticsOdds.landChance`) |
| Монстр остановлен | `AiFrail.stopped` (спит / стан / паралич; рут и дальше удара + 150) |
| Точка бега: от спавнов, мимо кругов агра | `AiFrail.runPoint / choose` ← `AiHunt.runFrom` (`frailPoint`) |
| Релог через 90 с, вне игры 10 с, затем свиток | `AiBot.relog`, конец `AiBot.spawn` |
| В пати: кайт при любой скорости и без дальней атаки | `AiTacticsKite.kite`, `AiTacticsFight.pveTick` |
| В пати: все бойцы мертвы — рес бойца под ударом | `AiFrail.fightersDown` ← `AiRevive.resTick` |

**Воскрешение в пати** (`AiRevive`): ждать ли — чистое `waits` (воскрешающий рядом; в пати — живой участник в 2500; свои
свитки и живой союзник рядом), срок `RES_WAIT_MS` 2 минуты; `handOver` (из `AiBot.resWait`) — павший бот отдаёт до 5
свитков живому боту пати / клана, подошедшему к телу (`AiSocial.giveFromDead` — тот же трейд, что `giveItem`, с мёртвым
дарителем); живой без умения и свитка сам идёт к такому телу (`resTick`). Запас свитков — `RES_CARRY` 20, докупка в
`AiBrain.planTrip` с уровня `AiGroup.MIN_LEVEL`, не больше половины денег похода; поход из-за свитков не начинается.

Правила для новых путей: удар или каст лекаря / баффера «в одиночку под монстрами» ставится за `AiFrail.alone`; новая точка
бега — через `AiFrail.runPoint` либо `AiMove.edgeSafe`; новый путь, которым мёртвый бот что-то отдаёт, не пишется — только
`AiRevive.handOver`.

Проверка без игры: `tools\frail_test\run.ps1`, `tools\edge_test\run.ps1`; ключ — `tools\console_test`.
