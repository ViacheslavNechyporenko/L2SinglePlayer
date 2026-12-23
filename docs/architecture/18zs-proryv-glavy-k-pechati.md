## 18zs. Core 27.11i: прорыв главы к печати, зов у артефакта, порядок целей, карма и SoE после осады (2026-11-27, квиз, раунд 9)

**Прорыв** (`AiSiegeWar.sealRun(bot, me)`: глава клана атаки, отряд SEAL, план готов, `p.open()` или ≤ 400 от `p.seal`). Проверяется в `AiCombat.engage`
(отказ «прорыв к печати»), `decide` (только `callForHelp`, без ответа и бегства), `protectFriend` / `helpFriend` (не помогает), тике поддержки (ни лечения
других, ни ресов, ни бафов), `AiSiegeWar.inFight` (`dropFight`). `seal()` для свиты при открытом пути и непрочитанной печати: `leaderThreat(leader, me, s, 0)`
(только бьющий главу) или `wayBlocker(leader, p.seal, me, s)` (враг в 250 от линии, от −50 до min(700, длина + 150) вперёд) в `ESCORT_LEASH` (600) от бота →
бой; иначе `ring(leader, 180)`. `escortLost` (из `inFight`): глава в `sealRun`, не читает, бот дальше 600 и враг не на главе → `dropFight`. Лог старта
прорыва — `War.runStarted`. `runner(me, c, s)` — главы в `sealRun` по `byBot` (свой клан −2000 к дистанции); `breach` при открытом пути: бьющий бегущего,
`nearestFoeTo(run, 700)`, `nearestFoeTo(p.seal, 900)`, `nearestFoe(700)`, стража, зал.

**Зов у артефакта** (`artHelp(w, c, s, now)` после `tasks`): `countNear(art, s, side, HALL_RANGE 900)`; печать — глава атаки `isLeaderSealing` в 400;
`losing` — атака ≥ 3 и ≥ 1,5 × защиты; `halfDead` — у отряда ARTIFACT живых ≤ половины. Нужно 1 (2 — печать или ≥ 2,5 ×); кандидаты — GATE, не
`reinforcing`, живых ≥ 2, по `squadDist` до артефакта; `Squad.helping / helpAt`; `gate()` при `helping` → `artifact()`. Конец — `War.hallCleanSince`
≥ `HELP_CLEAN_MS` (30 с) без атакующих в зале. `AiSiegeDefence.hold`: подтягивание к центру группы для поста артефакта — только если центр в 900 от
артефакта. `AiCombat.helpFriend` на дежурстве: не своя пати и друг дальше `SIEGE_HELP_RANGE` (600) — нет.

**Порядок целей** (`AiTactics.killOrder(me, o)`: дестр 6, тиран / даггер 4 в `CLOSE_MELEE` 500, иначе 5; HEALER 0, NUKER / SUMMONER 1, BUFFER 2, ARCHER 3,
TANK 7, прочие 5; `destroyer` = 45 / 46 / 113, `tyrant` = 47 / 48 / 114). `AiTacticsFight.focus` / `better` / `awake` и `AiSiegeDefence.pick` — по нему
вместо `AiTactics.priority` (class_tactics «focus» для фокуса больше не читается). Осада: `AiSiegeWar.killScore(me, o, dist)` = `killOrder × KILL_WEIGHT`
(400) + дистанция (читающий печать −100 000) в `nearestFoe`, `nearestFoeTo`, `leaderThreat`, `AiSiege.nearestEnemy` (+ `doorBetween`). Пил: все роли,
кроме HEALER, — враг, бьющий хила своей пати / клана / альянса (`AiCombat.own`), в 900 → цель и `FOCUS` пати.

**Дестры** (`AiTacticsFight.destroyerControl`, шаг 1b `fight`, не HEALER): ближайший дестр стороны врага в 600 (не спит, не наш); не держится и
`st.lastAdd` старше 1,5 с → `AiTacticsPlan.pick` из `plan.control`, затем `profile.list("weaken")` (без эффекта на нём, по `AiTacticsOdds.allowed`, в
дальности) → `Step.cast` на дестра; kite-роль, дестр в 350, не держится, не текущий враг, `st.lastKite` старше 1,5 с → `away(…, 350)`.
**Хил** (`AiTacticsSupport.support`, до лечения пати): ближник бьёт хила в 350, не держится → `behind(me, guardian 900, enemy)` или `away(…, 350)` раз в
`HEALER_KITE_MS` (2,5 с).

**Карма и конец** (`AiSiege.clearKarma(c)`: боты `DUTY` замка + онлайн-члены кланов атаки, защиты, владельца; `setKarma(0)` + `broadcastUserInfo`) —
из `AiSiegeDebug.tick` при старте прогона и при его конце (до того, как `fastTick` чистит `DUTY`). `AiSiege.fastTick` при конце любой осады: боты
`DUTY` замка → `AiBot.afterSiege` (через 0,5–4,5 с вразброс): `dropFight`, `_move.reset`, `_hunt.replan`; мёртвый — `AiRevive.stillWaiting(this, null)`
(следующий `resWait` встаёт в городе); живой вне мирной зоны — `useEscapeScroll`, иначе `teleportToTown`.

**Баги по логу.** `AiBuffs.nextPartyBuff`: для не-пати скиллы `castOnSelf` пропускаются (PARTY_CLAN — если тот же клан). `AiCombat.huntRedOrPk` — не на
дежурстве; `protectFriend` — пропуск бьющих, для которых `fightBlock` ≠ null. `AiMove` (CAUGHT): на дежурстве осады — без ловушки и /unstuck.
`AiBot.progressWatch`: дежурство не наблюдается. `AiSiegePlan.start`: путь стены `w` — `outline(doors, outer ∪ все стены ≠ w)`; `advance`: ворота стены —
тот `Gate` пути, где есть `w`, в `walls` — по разу на стену. `machineTarget`: стоящие ворота пути, потом стена.

**Файлы.** Изменены: AiSiegeWar, AiSiege, AiSiegeDebug, AiSiegeDefence, AiSiegePlan, AiCombat, AiBuffs, AiMove, AiBot, AiTactics, AiTacticsFight,
AiTacticsSupport. Харнесс `MachineSpreadTest` (+3 проверки: внешние ворота пали).
