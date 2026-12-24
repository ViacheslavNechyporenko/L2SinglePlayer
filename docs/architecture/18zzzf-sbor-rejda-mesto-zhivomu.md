## 18zzzf. Правки по прогону 20.12: сбор рейда, место живому игроку, имена в чате, ассист по слову, Ultimate Defense, спутница с чистого листа (20.12, ADR-0089)

Шесть пунктов владельца по прогону 20.12 и квиз в два круга. Причины, альтернативы и допущения — ADR-0089. Новые файлы модуля —
`AiAssist.java`, `AiNameMatch.java`, `AiRaidGather.java` (логика, ядро не вызывают), `AiCompanionKit.java` (тело). Крючков ядра,
шагов установки и новых файлов состояния нет; формат `companion.json` не менялся; в файле памяти спутницы — новый ключ карты
`career` (`companion.kit`).

**1. Сбор рейда клана** (`AiRaidGather`; фазу `GATHER` ведёт `AiRaid`, карты рейда `roles` / `Squad.roles` заменяются целиком).

| Функция | Правило |
|---|---|
| `need(full, squads)` | сколько нужно для выхода: состав − `ABSENT_PER_SQUAD` (2) на пачку, не меньше 1 (7 из 9, 14 из 18) |
| `rule(here, full, squads, waitedMs, epic, epicStart, tank, healer)` | `WAIT` — пришли не все и ждали не дольше `GATHER_MS` (6 мин); затем `GO` — на месте ≥ `need`, есть танк и лекарь; иначе `FAIL`. Эпик: `WAIT` до своего часа либо `EPIC_LATE_MS` (30 мин) |
| `failWhy(...)` | причина отмены словами (мало людей, нет танка, нет лекаря) |
| `drop(r, name, why)` | бот вне рейда до боя: роли, пачка, лидер пачки, метка участника `AiRaid.MEMBER`, событие персоны, строка `RAID … OUT` |
| `tick(r, clan, now)` | каждый взгляд сбора: ушедшие и вышедшие из игры — `drop`; первые `REFILL_MS` (2 мин) — `refill` (свободный бот клана на освободившееся место, сначала танк / лекарь); `party` |
| `party(r, present)` | пришедшие (в `AT_RALLY` 700 от точки) — в пати своей пачки сразу; живым помощникам — `inviteLive` |
| `go(r, present)` | выход: не пришедшие — `drop`; ждавшие места живые игроки получают освободившиеся |
| `prepTime(waitedMs)` | покупки перед рейдом — только первые `PREP_MS` (3 мин); затем `AiRevive.prepStop(bot)` |

Дорога к сбору — `AiClanDuty.travel`: выбранная ходьба держится `WALK_HOLD_MS` (90 с) и продлевается, пока бот стал ближе на
`WALK_GAIN` (1 500); чистое правило `AiClanDuty.keep(walk, x, y, z, dist, now)` → `PLAN / WALK / RENEW`. Нет дороги — `drop`.

**2. Живой игрок и рейд.**

| Где | Что |
|---|---|
| `AiRaidGather.joinAsk(text)` / `raidWord(text)` | слова просьбы («можно с вами», «дайте пати», «возьмите меня», invite me…) и слово о рейде («рб», «рейд», «босс», raid) целым словом; разбор — по исходной строке |
| `AiRaid.liveAsk(named, listeners, sender, text)` (`AiBotManager.heard`: общий чат и личка) | отвечает названный бот (или бот в цели игрока), если он в рейде до боя; без имени — ближайший бот рейда, только при слове о рейде |
| `AiRaid.liveInvite(bot, player)` (`AiBotManager.onPartyInvite`, раньше `AiCompanion.partyAnswer`) | приглашение живого игрока боту рейда отклоняется; дальше — тот же `liveJoin` |
| `AiRaidGather.liveJoin(bot, player, hisInvite)` | `levelRefusal` (ниже «босс − 10» или выше порога проклятия `AiRaid.CURSE_GAP`), война кланов — отказ словами; есть место (`freeSeats`) — игрок в `Raid.live`, `inviteLive`; мест нет — `Raid.liveWait` до выхода; игрок на сборе, а бот дальше `FAR` (3 000) после 2 минут — место отдаётся игроку |
| `inviteLive(r)` | лидер пачки рядом с игроком (`LIVE_NEAR` 1 500) шлёт окно пати (`AiSocial.invite`), не чаще `LIVE_INVITE_GAP_MS` (45 с) |
| `AiRaid.promptLine(bot)` → `AiBot.stateForPrompt` | рейд в состоянии бота для модели: босс, роль, сбор «N из M», свободные места, кто кидает пати |

**3. Имена в чате** (`AiNameMatch`, только JDK).

| Функция | Правило |
|---|---|
| `exact(lowerText, name)` | имя целым словом |
| `sound(word)` | звучание слова: кириллица и латиница сводятся к одному виду («Берира» = Berira) |
| `close(word, name, typo)` | то же звучание (слово от `SOUND_MIN` 4 букв); кириллическое слово с русским окончанием на основе имени; с `typo` — одна буква мимо (`oneOff`) в имени от `TYPO_MIN` (5) букв с той же первой буквой |
| `named(text, list, nameOf, typo)` | точные имена сильнее; иначе — созвучные |
| `mentions(text, name, typo)` | то же для одного имени |

`AiBotManager.heard` (общий и пати-чат): слушатели рядом — `named(…, true)`; имени нет, а игрок держит в цели бота-слушателя —
строка ему (квиз 20.12); бот вне слышимости — точное имя либо звучание без опечаток (ответ в личку, как раньше).

**4. Ассист по слову** (`AiAssist`).

| Функция | Правило |
|---|---|
| `word(text, names)` → `ON / OFF / OFF_SOFT / NONE` | включение — «ассист», «по цели», «по моему указанию», «бей» / «бейте» и их формы (транслит, assist); выключение — «не бей», «ассист офф», «стоп ассист», «без ассиста»…; `OFF_SOFT` — «стоп», «хватит», «отбой». Перед словом — обращение или имя, после — только указатели («его», «мою цель»); строка длиннее `MAX_WORDS` (6), вопрос, «бей Гоблина», «бей меня» — `NONE` |
| `heard(sender, type, whisperTo, text)` (`AiBotManager.heard`, раньше `AiCompanion.onChat`) | слушают боты пати, которую ведёт игрок, и его служащие спутники (общий чат — в `HEAR` 1 500, пати-чат, личка); имя в строке — только названный; `OFF_SOFT` при выключенном режиме — не переключатель; ближайший отвечает строкой кода |
| `set(bot, leader)` / `on(bot, leader)` / `on(me, leader)` | режим в памяти (`MODE`); без общей пати и не спутник хозяина — режим снимается |
| `monster(me, leader)` | монстр в цели лидера: лидер-бот — как раньше; живой лидер — только при включённом режиме; игрок в цели не возвращается никогда (кроме общего ивента) |
| `strike(bot, me, leader)` (`AiGoals`, тик ASSIST, раньше `findThreat`) | игрок в цели живого лидера при включённом режиме, не дальше `REACH` (2 000): `playerAct` → свой (`AiCombat.own`) — `REFUSE_OWN` (строка раз в `SAY_GAP_MS` 60 с); чужой — `ASK` модели, вердикт держится `VERDICT_MS` (2 мин); `STRIKE` — `AiCombat.engage`. Лидер-бот: игрок, с которым лидер бьётся сам; своих и саппортом (`supportOnly`) — нет |
| `fallback(warFoe, red, hitsUs, friend)` | вердикт кода без ответа модели: друг — нет; враг по вару, красный или бьёт нас — да |
| `refusal(me, foe)` (`AiAct.attack`) | приказ «напади на игрока» на своего не исполняется (кроме общего ивента) |
| `promptLine(bot)` → `AiBot.stateForPrompt` | «ассист включён / выключен» и слова включения — для бота в пати живого лидера и служащего спутника |

**Вопрос модели (контракт `ASSIST`).** `AiLlm.requestPlayerJson(bot, "ASSIST", system, user, SCHEMA, 0.5, 120, …)` — чат-линия
(в облако не идёт). `system` — мир, персона и отношение к лидеру, «ты не обязан, можешь отказаться»; `user` — `AiAssist.facts`:
лидер и отношение к нему, цель (уровень, класс, клан), состояние цели (красный / с флагом / белый — «первый удар повесит флаг
на тебя»), отношение к цели, война кланов, бьёт ли он нас, свой уровень и HP. Ответ — `{"attack": boolean, "say": string}`;
строка `say` уходит лидеру (пати-чат либо личка). Нет очереди или ответа — `fallback`.

**5. Ultimate Defense.** `AiTacticsPlan.situationalOf(plans)` — умения «спасения» планов `kb\class_tactics.json` с условием не
`any` (набор `SITUATIONAL`, пересчитывается в `load`); `AiReflex.lastingSelfBuff` их исключает — автоплей ядра их не кастует.
Условие `pvp` спасения: противник — игрок **или рейд-босс, который бьёт самого бота** (`AiBot.onMe`).

**6. Спутница Claude с чистого листа** (семья спутника; правки к разделу 18zzh).

| Где | Что |
|---|---|
| `AiBotManager.wipe` | `AiCompanion.onWipe()` в начале; она удаляется вместе со всеми (персонаж, сумка, склад, лоты, долги), её клан распускает `AiClanCore.dissolveEmpty`; в предки и в «ушедшие имена» не идёт, файл памяти не архивируется; в конце — `ensureCompanion()` (1 уровень, площадь Гирана) |
| `AiCompanion.onWipe` | `AiCompanionKit.forget` (запись выданного), `AiCompanionService.wiped` (служба в памяти), `AiCompanionState.wiped` (в `companion.json` — только её запись по умолчанию; флаг облака остаётся) |
| `AiCompanionState.release` (Claude) | запись по умолчанию: служит, без хозяина, ждёт на площади; `AiCompanionService.free` — `homePending`, режим `STAY` |
| `AiCompanion.park` (`AiCompanionBody.ensure`) | запись «свободна» старого мира → запись по умолчанию |
| `AiCompanionService.tick` | после `AiCompanionBody.levelTo` — `AiCompanionKit.serve(bot, me, boss)`; вопрос «дай шмот получше» убран (`gearAskDue`, `SAY_GEAR_ASK`) |
| `AiCompanionKit.serve` | только `AiCompanion.gifted`; не в бою, не мёртвая, не на Олимпиаде, не в сабклассе, руки не заперты (`AiSocial.handsLocked`); `want = AiBrain.gradeForLevel(уровень хозяина)`; `step(held, want, lost, wearable)`: нет комплекта — `NEW` (если грейд ей по уровню, иначе `WAIT`); грейд вырос — `NEW`; пропали вещи — `REFILL`; вниз — никогда |
| `AiCompanionKit.items(profile, grade, level, real)` | первое оружие и сет 1 плана таблицы класса (`profile.plan(grade)`), щит роли со щитом, ожерелье, 2 серьги, 2 кольца (не из `AiGearGift.EPIC`); берётся только вещь, которую её класс наденет (`AiBrain.score` > 0) и которая проходит `real`; пустой слот (оружие, щит, бижутерия без настоящей вещи в списке; слоты `ARMOR_SLOTS`, которые сет не закрыл) — лучшая настоящая вещь ровно этого грейда по `AiBrain.score` (без запечатанных, временных, купонных и эпиков; ноги под цельным телом не берутся) |
| `AiCompanionKit.real(itemId)` | вещь для рук обычного игрока: `ItemTemplate#isTradeable()` и `#isDestroyable()` по таблице предметов ядра. Таблица класса ранжирует по числам и называет копии для квестов и NPC (у танка No grade первые — Dream Sword 4219 и Zubei's Shield 1330) — в комплект они не идут |
| выдача | старые вещи комплекта и заряды прежнего грейда — `Player#destroyItem`; новые — `Inventory#addItem`; надевает `AiBot.equipBestNow` (правило рук — `AiSocial.mayChange` внутри) |
| расходники | заряды грейда оружия `SHOTS` 2 000 (ниже `SHOTS_LOW` 500), стрелы при луке `ARROWS` 2 000 / 500, банки HP её уровня `POTIONS` 50 / 15; адена не выдаётся. Считаются после того, как новый комплект надет (`equipBestNow` раньше `supplies`): заряды — грейда оружия в руках, а не снятого |
| запись | `AiPersona.career("companion.kit")` = `<грейд>:<itemId>@<objectId>,…` (`encode` / `decode`); файл памяти пишется сразу после выдачи (`AiPersona.save` в `AiCompanionKit.save`) — комплект, выданный и не записанный, после падения сервера был бы выдан второй раз |
| `AiCompanionState.replace` | замена `companion.json` новым файлом — до `MOVE_TRIES` (5) попыток с паузой `MOVE_PAUSE_MS` (60 мс) при `AccessDeniedException`: на Windows только что записанный файл на миг держит другой процесс; без повтора запись вайпа могла не дойти до диска |
| `AiCompanion.keeps(p, item)` / `keeps(p, itemId)` / `kitObjects(p)` | сторож «выданное — не товар»: `AiSocial.sellTrade`, `giveItem`, `crystallize`, `sellToNpc`, `deposit`, `depositCount`, `sortBag` (всегда `KEEP`), `AiClanCore.putItem`; `AiPkDrop.scan` — упавшее со смерти убирается с земли (`decayMe`), служба выдаёт снова |

**Харнессы**: `tools\run1220_test` (слова и правила ассиста, имена на строках владельца, правило сбора, удержание ходьбы,
ситуативные умения, комплект шести грейдов на настоящей базе знаний, запись спутницы, врезки по тексту с порчами); обновлены
`tools\companion_test` (белый список врезок: `keeps`, `kitObjects`, `onWipe`; файл `AiCompanionKit.java` в семье; освобождение —
«ждёт на площади»; проверки `gearAskDue` убраны) и якоря в `tools\walk_test`, `raid_orders_test`, `clan_academy_test`. Числа —
CHANGELOG, 20.12. В игре не проверено — за владельцем.
