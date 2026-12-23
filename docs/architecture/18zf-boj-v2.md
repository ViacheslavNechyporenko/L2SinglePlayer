## 18zf. Core 19.11: бой v2 — скиллы класса по назначению, дистанция и кайт, удар в спину, пет главный, фокус пати, ожидание реса, подготовка к осаде / РБ (2026-11-19, квиз)

Новые: **AiTactics** (тело: профили классов, правило силы, ротация автоплея, геодата-шаги, пет, тогглы), **AiTacticsFight** (тело: решение боя, фокус пати,
тик охоты), **AiRevive** (тело: ожидание реса, рес союзников, свитки и заряды перед осадой / РБ) — разделены по правилу ~800 строк. Данные:
`kb\class_combat.json` (скрипт `kb\tools\gen_class_combat.py`), `kb\supplies.json` + 737 Scroll of Resurrection. Изменены: AiData, AiReflex, AiHunt, AiCombat,
AiBot, AiBotManager, AiSiege, AiRaid, AiBrain, AiBuffs, AiShots.

**Профили** (`AiTactics.load` из `AiData.loadKb`, т. е. и `//aibot reload`): `roles` — `RoleInfo(kite, keep, near, priority)` для WARRIOR / TANK / DAGGER /
ARCHER / NUKER / SUMMONER / HEALER / BUFFER (кайтят ARCHER, NUKER, SUMMONER, HEALER, BUFFER); `classes[classId]` — `Profile(name, role, buffer, pet,
ownNukes, lists, never)`. Скрипт: скиллы датапака (`stats\skills`, эффекты / цель / сила / откат / hitTime) × деревья классов (`skillTrees`, наследование от
родителя) → категории: `close` (AURA / маг. урон, hitTime ≤ 1,5 с), `nuke`, `slow`, `stun`, `root`, `weaken`, `vortex`, `dot`, `fear`, `sleep`, `silence`,
`paralyze`, `cancel`, `aoe`, `aoe_control`, `behind` (Backstab), `bluff`, `taunt`, `burst`, `gap`, `charge`, `fightToggles` (некр 1262); `never` — урон-скиллы
одиночной цели < 45 % (магия) / 30 % (физика) силы лучшего своего вида на макс. уровнях класса (АоЕ не трогаются). Нет записи — роль по `AiGroup` (разбойник:
лук → ARCHER, иначе DAGGER) и правило силы.

**Правило силы** (`weak`): урон-скилл в `never` (если бот уже знает не-`never` урон-скилл того же вида не слабее — `outranked`; список собран на
макс. уровнях класса, а Сорку 40 без Prominence Blaze ещё нужен) или с силой < `WEAK_MAGIC` 0,45 / `WEAK_PHYSICAL` 0,30 от `bestPower` (сильнейший известный боту скилл того же
вида на его уровнях, откат ≤ 10 / 30 с). **Ротация автоплея** (`autoSkills` → `AiReflex.refreshAutoSkills` заменяет список + `resetSkillOrder`): заряды →
сильные атаки и замедляющие по силе; саммонер (`ownNukes` = false) — без своих атак; скиллы пета (атаки / дебафы) в конце (`AutoUseTaskManager` отдаёт
незнакомый владельцу id пету); у саммонера список обновляется раз в 15 с (пет пришёл / сменился).

**Бой** (`AiCombat.fightTick` шаг 2 → `AiTacticsFight.fight(bot, me, enemy, ok, group)`, `group` = вражда / осада / РБ / союзники рядом; `ok` — проверки
AiCombat: откат своих повторов, дебаф не чаще 8 с, `usable`). Ответ `Step(kind, skill, target, why)`: CAST / MOVED / SWITCH (новая цель) / GIVE_UP (`endFight`).
Порядок: тогглы (`toggles`, не чаще 3 с) → `petAttack` (`doSummonAttack` раз в 4 с, случайный атакующий скилл пета) → фокус пати (против игрока в группе) →
кайтер: ≤ `CLOSE_RANGE` 220 — `close` или быстрая аура (`closeAura`); ближник идёт на него (`onMe` / цель — я) ближе 700 — `slow` / `root` / `stun` (по врагу
раз в 8 с); ближе `near` роли — шаг `away` (`KITE_STEP` 330, точки по кругу от врага, `GeoEngine.canMoveToTarget`, ближе к своему бойцу в 900), паузы 1,6 с
(лучник) / 2,5 с (маг), лучник или HP < 60 % — `gap` (Dash) с шансом 1/3, нет пути — `fear` (маг); ближник: > 250 — таймер погони `CHASE_MS` 10 с (дальше —
SWITCH на ближнего врага или GIVE_UP), `gap` при > 400, `slow` / `stun` / `root` с дальностью > 200; даггер (`dagger`): со спины (`Position.BACK`, ≤ 120) —
`behind`, иначе `bluff` или обход за спину (раз в 2,5 с, ≤ 300), если цель оглушена или бьёт не его; `charge` до 2 зарядов. Затем `skill`: снятие бафов (≥ 8 бафов, раз в 2 мин),
`weaken`, `vortex`, агро (танк, если цель врага — не он), саммонер с живым петом — только дебафы («пет бьёт»), `dot`, `burst`, `nuke` (без `weak`), `stun`, `slow`.
`AiCombat`: кастер (NUKER / HEALER / BUFFER / SUMMONER) с MP > 15 % (саммонер — с живым петом) в ближний бой не идёт; `endFight` → `fightOver` (тогглы
выкл., погоня забыта).

**Фокус** (`focus`): танк / воин — игрок в 700, бьющий (`AiBot.victimOf`) хила своей пати → он (peel); иначе общая цель пати (`FOCUS` по id лидера, на
`FOCUS_MS` 4 с): по `priority` роли (HEALER 0, NUKER / SUMMONER 1, ARCHER / DAGGER 2, BUFFER 3, WARRIOR 4, TANK 5 — из `roles`), при равенстве — меньше HP %; только та же
сторона, что враг (`sameSide`: пати / клан / альянс), не в мирной зоне.

**Охота** (`AiTacticsFight.pveTick` из `AiReflex.spoilReflex`, каждые 300 мс): тогглы по `isInCombat`; моб на кайтере — `close`, замедление на 200–650, шаг
назад; хил / баффер в пати — отходит от чужой свалки (моб на союзнике ближе 280); даггер — со спины моба, которого держат другие (HP > 25 %). `AiHunt`:
саммонер с петом — без действия автоатаки (2), `noSpells` его не считает «без заклинаний».

**Воскрешение** (`AiRevive`): `awaitRes` при смерти — не в мирной зоне / олимпиаде, есть `reviverNear` (пати / клан в 1500 со скиллом RESURRECTION или
свитком 737 / 3936) или РБ / осада → `WAITING`; `AiBot.onDeath` не шлёт в город, `resWait` каждые 3 с: `reviveAnswer(1)` на запрос; ожил — режим заново;
осада и > 30 с — `reviveAt(AiSiege.reviveWhere)` (атакующий — SIEGEFLAG, защитник — CASTLE); `stillWaiting` ложно (> `RES_WAIT_MS` 3 мин или никого) —
`reviveAt(TOWN)`. `AiBotManager.init`: `OfflinePlayConfig.OFFLINE_PLAY_LOGOUT_ON_DEATH = false` (иначе ядро выкидывает мёртвого бота через 10 с). `resTick`
(из `AiCombat.support`, после лечения): без монстров на нём в 600; в бою — только хил; мёртвый союзник в 900 → скилл RESURRECTION (`PC_BODY`) или Blessed / обычный свиток в 400, иначе
подход.

**Подготовка** (`AiRevive.prep(bot, me, why)` — `AiRaid.prep` и `AiSiege.botTick` за > 10 мин до осады; раз в 30 мин): свитки < `RES_MIN` 20 → сокланы в
1500 с лишними (> 25) дают свитки, иначе скидываются аденой (`chipIn`) → поручение `AiErrand` BUY 737 до `RES_BEFORE` 25; `topUpShots` — в мирной зоне
заряды своего грейда (SS, SpS / BSpS по роли) до `AiBrain.SHOT_STOCK` (10 000) `addItem` бесплатно. Обычно: `AiBrain` хочет 5 свитков с 20 ур.
(`BAG_SUPPLIES` + 737, 3936).

**Петы и бафы** (`AiBuffs`): `magicPet(pet)` — есть активный магический урон-скилл; набор слотов — `PET_MAGIC_SLOTS` (Acumen, Empower, Wind Walk, Blessed Soul,
Concentration, Clarity, Body, Shield, Barrier, Mental Shield) или `PET_SLOTS` (Might, Haste, Wind Walk, Focus, Death Whisper, Guidance, Vampiric, Body,
Shield, Barrier, Mental Shield). **Заряды игроку** (`AiShots.unitPrice`): цена × (`PRICE_X` 3 + 1,5 × жадность).

**ГМ**: `//aibot tactics <бот>` (или цель-игрок) — `AiTactics.describe`: роль и известные скиллы по спискам, «(слабый - нет)».
