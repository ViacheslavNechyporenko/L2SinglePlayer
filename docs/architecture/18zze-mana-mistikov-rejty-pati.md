## 18zze. Core 07.12b: мана мистиков, рейты пати и петов, петля SoE в городе, квест 344, цены профессий, суммонеры

**Повод.** Шесть жалоб игроков (владелец 07.12); разведка по коду и логам 03–05.12. Квиз 07.12 (3 захода) — STATUS «Журнал решений»; решение, альтернативы и допущения —
`docs\adr\ADR-0033-players-report-0712.md`. Новых крючков ядра и файлов состояния нет. Социальный агр мобов не менялся (решение владельца).

| Файл | Что делает | Ядро |
|---|---|---|
| `AiMana.java` (новый) | Мана мистиков (`AiGroup.isMystic`, орки-шаманы тоже; не на Олимпиаде). Чистые правила: `hand` (можно ли бить рукой), `out` («мана кончилась»: MP ≤ `REST_AT` 0.15 или не хватает ни на один атакующий авто-скилл), `rested` (MP ≥ порога подъёма и хватает на скилл), `step` → `HUNT / CAST / PET / SIT / POTION / HAND`, `mustFight(List<Hit>)`, `rechargeTarget`, `standPick` (0.50–0.70). Состояние бота (`AiBot.getMana()`, только память): порог подъёма этого отдыха, счётчик банок за бой (`POTIONS_PER_FIGHT` 3), флаг «крайний случай». `standAt(Player)` — для чужого чтения (не бот — 0.7) | нет (геттеры Player / Party / Skill, `AiBot.victimOf`) |
| `AiPetBuffs.java` (новый) | Бафы бафающего саммона и смена «боец ↔ баффер». Чистые правила: `choose` (какой баф из пары), `useful`, `due`, `refusal(Gate)` (проверка до отзыва бойца), `next(Phase, Facts)`, `shotOrders`, `soulPerHour / spiritPerHour`. Машина `IDLE → DISMISS → CALL → APPEAR → CAST → LAND → RELEASE` (пределы возраста фаз 5 / 5 / 25 / 10 / 15 / 30 с; бой, смерть хозяина, 10 с без шага — сброс; перед призывом баффера гейт проверяется заново). `startSelf` (свой заход), `deal` (заход «сделка» → `WORKING / LANDED / FAILED`), `offered` (скилл баффера для `AiBuffs.bestOfIds`), `shots` (заряды по типу живого саммона), `supplies` (линии зарядов и кристаллов) | да: `Summon#useMagic / unSummon / setTarget`, `NpcTemplate#getParameters / getSoulShot / getSpiritShot / getSkills`, `StatSet#getSkillHolder`, `SkillHolder#getSkill`, `Player#addAutoSoulShot / removeAutoSoulShot` |

**Рука мистика — два шлюза, одно правило `AiMana.hand`.** (а) `AiHunt.syncHand` приводит набор действий автоплея к правилу: без действия «авто-атака» ядро считает игрока
магом (`AutoPlayTaskManager.isMageCaster`) — подводит на дальность и рукой не бьёт; зовётся в `startHunting` и на каждом `setHunting(true)` (`manaFight`). (б) `AiBot.attack`:
мистик под автоплеем ставит мобу только цель, без `setIntentionAttack`. Без автоплея (команда игрока, `AiAct`) и против игрока — как раньше; PvP-ветки `AiCombat` не менялись.

**Умение «только по нежити» (25.12, ADR-0117).** `AiMana.cheapestCast / armed` считают умение, только если оно действует на расу цели
(`AiTactics.fitsRace` — условие `<target race>` умения; без цели такое не считается). Лекарь с одним Disrupt Undead / Might of Heaven по нежити
кастует, остальных бьёт рукой и не отходит от моба на нём (`AiTacticsFight.pveTick`). Проверка — `tools\healer_hand_test`.

**Лестница (`AiMana.step`).** Мана есть — `HUNT`; кончилась: хватает на скилл — `CAST`; живой пет суммонера — `PET`; можно сесть (`AiHunt.canSit`: нет `mustFight`, не осада,
не пауза «отдых не лечит», нет агрессивного моба в 500) — `SIT`; иначе банка (`AiRaid.drinkMana`, ≤ 3 за бой; счётчик сбрасывается по концу боя) — `POTION`; иначе `HAND`.
Мистик без атакующих авто-скиллов рукой бить может.

**Отдых.** `AiHunt.rest` (поле) и `AiGoals.assistRest`: посадка — `AiMana.lowOnMana`, подъём — `AiMana.manaRested`; «встать / нельзя сесть» — `AiHunt.mustFight` вместо
`pressed` (моб на нём или его пете; на хилере / мистике, которого не держит стоящий боец; на бойце с HP < 0.4 без помощи). Дорожный отдых — без изменений. `AiPull`: пулл к
сидящим не начинается только при `isUnderAttack() || mustFight` (было `pressed`). Ветка «в чужой пати» `AiHunt.tick`: мистик без маны отдыхает через `rest()` до
`setHunting(true)`; `defendPets` — мистик без маны чужого пета не защищает.

**Банки маны.** `AiSupply.catalogue`: линия 728 у мистиков (`Group.CP`: своего похода не начинает, банк не платит; `MANA_POTIONS_PER_HOUR` 2 до замера счётчиком). Блок
`AiBrain.planTrip` «до 20 штук» и константы `MANA_STOCK` / `MANA_SHARE_PCT` удалены. Осадный запас (`AiRevive`, `manaSiegeStock`), подарок и казна клана — как были.

**Recharge.** `AiCombat.recharge(me, pool, raid)` — скилл 1013 через `getKnownSkill`, каст `castBuff`; зовётся в `AiCombat.support()` (задача бота по таймеру — работает на
охоте) и в `AiRaid.heal`, когда лечить некого. Цель — `AiMana.rechargeTarget` (MP < 0.40, свой MP > 0.50, не себе, не класс с Recharge; РБ: хилер → нюкеры → прочие).

**Рейты.** В ядре `RatePartyXp / RatePartySp` и `PetXpRate` — множители поверх `RateXp / RateSp` (`Party.java:971 / 976`, `Pet.java:1218`, база — `Npc.java:1102`). Шаг 10
ставит все три = 1 (прежние 25 / 25 / 10 — `$rulesWas`). Шаг 16: «Опыт в группе», «SP в группе», «Опыт питомца» — итоговые рейты (`Get-L2RateShown` = ini × база,
`Get-L2RateStored` = итог / база, `Format-L2Rate` — инвариантная культура, 4 знака; база 0 — пункт пропускается, `Get-L2TotalItem`).

**Петля в городе.** `AiHunt.townReplan`: «в городе» — 900 от гейткипера **или** мирная зона; свиток / unstuck — один на перепланирование (`_townReplanFrom`,
`_townReplanEscaped`: ушёл на 2 500 от места старта — дальше пешком).

**Квест 344** — `NOT_FOR_BOTS` в `kb\tools\kb_quest_plan.py` (пометка `TEMPORARY (owner quiz 07.12)`), в `kb\quest_plan.json` 240 квестов.

**Цены профессий.** `ProfessionFee2 / 3` 250 000 / 500 000 000, `BotProfessionFee2 / 3` 250 000 / 25 000 000: `AiLife.DEFAULT_CONFIG` = `AiBrain.PROFESSION_FEE_*` = шаг 10.

**Суммонеры.** `AiPet.Type` (`FIGHTER / MAGE / BUFFER`) в `AiPet.Info`: BUFFER — у шаблона есть параметр `Buff1` (Feline Queen 14251–14260, Unicorn Seraphim 14435–14444),
MAGE — активный магический скилл урона (в т. ч. Magnus 14837, Spectral Lord 14838), иначе FIGHTER. `AiPet.mainOrder` — основной призыв без BUFFER, по прежней оценке.
`AiPet.tick`: идёт смена — только её шаг (с признаком боя); оставшийся баффер отзывается вне боя; `AiPetBuffs.shots`; в поле после кубиков — `startSelf`. `AiPet.stock` →
`AiPetBuffs.supplies`. Бафы 4699 / 4700 (`BUFF_QUEEN_OF_CAT`) и 4702 / 4703 (`BUFF_UNICORN_SERAPHIM`) — PARTY, пара замещает друг друга; 2 часа — `SkillDurationList` шага 10
(129 скиллов). `AiBuffs`: 4 записи `CATALOG`, слоты `QUEEN_CRIT / QUEEN_ATK / SERAPHIM_MP / SERAPHIM_REUSE` (порядок в профилях покупателя выбирает один из пары),
`bestOfIds` → `AiPetBuffs.offered`, `sellsBuffs` → `sellsSummonBuffs`, фаза CAST обеих сделок → `buffs().deal` (пока `WORKING`, попытки не тратятся), `petSlots(pet)` по типу
(бафферу бафы не покупаются), объявление в `advertise`.

**Харнессы.** `tools\mana_rest_test\ManaRestTest.java` (запуск из `server\game`), `tools\pet_buffs_test\PetBuffsTest.java` (из `server\game`; правила на поддельных входах,
живой Player и шаблоны NPC не грузятся), `tools\setup_test\RatesTest.ps1` (функции шага 16 разбором AST, текст шага 10); обновлены `tools\mana_test\Core2711fTest.java`,
`tools\supply_test\SupplyTest.java`, `tools\setup_test\RulesKeepTest.ps1`.
