## 18zw. Core 30.11: стоит ли продолжать конфликт — PvP-смерть не провал места, выход из затяжной вражды (2026-11-30, баг-репорт 29.11 п. 5 и квиз)

Повод: «после последнего обновления боты чаще воюют и меньше развиваются» (автор), «драки за локацию тянутся часами» (репорт 29.11, п. 5). Разбор по коду (логов прогона
не было): бой за место без победителя (10 мин) ничего не решал; месть — без числа кругов; вар — бой при каждой встрече без паузы; убийство в драке за место давало +6 обиды
(порог вара 16–18); смерть от игрока шла в `AiCoach` как смерть от моба — «мобы не выше уровня» 30 мин, «мобы на 2 уровня слабее» 25 мин, уход с места на час, разбор моделью.

**Кого касается** (`AiConflict.free / freeSide`). Свободен от ограничений бот 70+ ур. с надетым оружием A / S (`AiSocial.weaponGrade` ≥ 4); пати — по слабейшему. Свободные
воюют, как раньше. Осада и РБ (`AiSiege.busy`, `AiRaid.busy`) в счёт не идут.

**Журнал сторон** (`AiConflict`, логика: геттеры Player и `World.getPlayer`). У бота — запись на каждую сторону, с которой он в конфликте; сторона игрока — его клан
(`c<id>`) и его пати (`p<имя лидера или своё>`), пишутся обе. `Track`: начало конфликта, последний контакт, смерти за 30 мин, перемирие до. Контакт — начало боя за место
(`AiRival.attack` → `feudStarted`), смерть от игрока (`AiBotManager.onCreatureDeath` → `onKilled`), атака врага по вару (`warEngaged`). 30 мин без контактов — конфликт забыт.
`tired` — 2 смерти от стороны за 30 мин **или** конфликт дольше 20 мин.

**Уступить** (`giveWay`, для пати — `giveWaySide`: каждый бот пати). Перемирие со стороной на 60 мин (`yields` — первым не трогает; на удар отвечает, это `AiCombat`), месть
снята (`AiRival.dropRevenge`, `AiHunt.endRevenge`), зона охоты закрыта на час (`AiHunt.avoidPlace`; ручная точка и место квеста — id < 0 — не закрываются). `truce` — то же
без ухода. `wearOut` (конфликт затянулся без смерти на этом шаге): сторона с потерями уступает, без потерь — остаётся и только перестаёт задирать. В пати живого игрока
бот по смерти не уступает — где охотиться, решает игрок.

**Где проверяется.**
- `AiBotManager.onCreatureDeath` → `AiConflict.onKilled` (после `AiClanRecruit.onMemberKilled`): смерть в журнал; `tired` и сторона не свободна — уступает.
- `AiHunt.onDeath`: убийца — игрок (`World.getPlayer(killer) != null`) и это смерть, а не побег — отчёт в `AiCoach` не строится (нет `levelCap`, `retreat`, ухода с места
  «погиб там 2 раза», DEATH ANALYSIS). Лог DEATH «killed by the player … - not a failure of the place».
- `AiRival.onSteal`: `yields` — спора нет; не свободен и `tired` — `wearOut`. `onWarned`: уступивший этой стороне уходит без боя. Месть (`tick`): `yields` — снята.
- `AiRival.Feud`: `deathsA / deathsB` (считает `onPlayerKilled`), `revenge` (бой начат местью). Лимит 10 мин (`end` → `true`) → `AiConflict.feudTimedOut`: у несвободной стороны
  больше смертей — уступает; поровну — перемирие обеих, никто не уходит.
- `AiRival.afterLoss`: не свободен и (проигран бой мести **или** `done` — кто-то из пати уже уступил / `tired`) — без голосования: место боя закрыто на час, `giveWaySide`.
  Итог: месть — не больше одного круга (проигравший бой мести своего круга не получает).
- `AiClanWar.scan`: враг, которому бот уступил, не цель; не свободный бот бьёт «на вид» только с перевесом (`superior`: нас с ботом больше, чем врагов, либо враг один и
  на 5+ ур. ниже) и не чаще раза в 15 мин на одного врага (`warReady / warEngaged`).
- `AiClanRecruit.onMemberKilled`: обида за убийство в бою за место (`AiRival.enemies`) — 3 вместо 6; клан, где свободных не больше половины онлайна (`weakClan`), шлёт отряд
  мести не чаще раза в час (ключ состояния клана `squadAt`, мс); в отряд не идут уступившие убийце.
- `AiClanDuty.tick`: бот уступил цели долга — долг снят.

Числа — константы `AiConflict` (Core 03.12, 18zx: `DEATHS` 1, `MAX_CONFLICT_MS` 10 мин) (`FREE_LEVEL` 70, `FREE_WEAPON_GRADE` 4, `DEATHS` 2, `DEATHS_WINDOW_MS` 30 мин, `MAX_CONFLICT_MS` 20 мин, `QUIET_MS` 30 мин, `AWAY_MS` 60 мин,
`WAR_ENGAGE_GAP_MS` 15 мин, `SQUAD_GAP_MS` 60 мин, `EASY_LEVELS` 5). Журнал — в памяти, после перезапуска сервера пуст (кроме `squadAt` в `clans.json`).

**Лог** (debug.log, категория PVP): «GIVES WAY to the side of X, leaves <зона>: …», «TRUCE with the side of X for 60 min: …», «FIGHT OVER THE PLACE timed out: deaths N (…)
vs M (…)», «LOST the fight over … - not worth going on (…): no vote, leaves for an hour»; DEATH: «killed by the player X - not a failure of the place».

**Харнесс** `tools\conflict_test\ConflictTest.java` (пакет модуля; без игры, БД и KB): `Track` на своих часах (2 смерти, окно 30 мин, 20 мин, тишина, перемирие),
`free(уровень, грейд)`, `superior`, числа квиза. Хватает классов модуля и ядра в classpath. 30.11: ALL OK, 38.

**Файлы.** Новые: AiConflict (логика), `tools\conflict_test\ConflictTest.java`. Изменены: AiRival (`Feud.deathsA / deathsB / revenge`, `attack` с признаком мести, `end` →
boolean, `afterLoss`, `onSteal`, `onWarned`, `dropRevenge`), AiHunt (`onDeath`, `endRevenge`), AiClanWar (`scan`), AiClanRecruit (`onMemberKilled`, `SQUAD_AT`), AiClanDuty
(`tick`), AiBotManager (`onCreatureDeath`).

### Devil's Isle (26.12, ADR-0138)

`AiConflict.leaveIsle` закрывает на час (`AWAY_MS`) все зоны острова (`onIsle`: круг `ISLE`) и через `AiQuest.leaveIsle` — его квесты, кроме квестов на
профессию. Зовут `giveWay`, `warDeath` и `isleParty` (две смерти пати за `ISLE_WINDOW_MS`). Запрет личный, в памяти.
