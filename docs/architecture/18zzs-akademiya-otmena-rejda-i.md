## 18zzs. Итерация 1 плана 12.12e: академия, отмена рейда и «другой РБ», семена и лоты, квесты не закрываются (2026-12-13, квиз, ADR-0058)

Крючков ядра нет, файлов состояния и ключей настроек нет, формат `market.json` и `clans.json` не менялся. Новый файл модуля —
`AiManorTown.java` (тело; деление `AiManor` по лимиту строк, решение архитектора). Чёрного списка боссов нет (отказ владельца; вместо
него задача E10 «пробивка дорог до каждой цели» в STATUS).

**Академия** (`AiClanCore`, `AiClan`, `AiClanLife`, `AiClanRecruit`). Бот вступает в подразделение, названное в приглашении живого
игрока: `AiClanCore.answerClanInvite` читает `RequestJoinPledge#getPledgeType` у запроса приглашающего, проверяет
`Clan#checkClanJoinCondition(inviter, bot, type)` и зовёт `join(clan, bot, type)` — повтор `RequestAnswerJoinPledge`: `setPledgeType`,
ранг `gradeFor(type)` (академия 9, иначе 5), академику `setLvlJoinedAcademy(уровень)` до `addClanMember`, лимит — по подразделению
(`getSubPledgeMembersCount(type)` против `getMaxNrOfMembers(type)`), подразделения нет — отказ. `join(clan, p)` = тип 0 (старые вызовы).
Боты-главы академий не создают и в академию не зовут.

- Ученик — одна таблица `AiClanCore.partOpen(pledgeType, ClanPart)`: академику открыты только `CHAT` и `HELP`; `SHARE`, `LOAN`, `RAID`,
  `SIEGE`, `WAR`, `VOTE`, `OFFICER`, `ERRAND`, `DUTY` закрыты. Обёртки: `may(Player, ClanPart)`, `isAcademy(Player)`,
  `isAcademy(Clan, name)`, `academyCount` / `academyNames` (для вкладки Clans).
- `AiClan.bots(clan)` — только полноправные члены (через него идут рейд, осада, вар, поручения, голоса, выбор офицеров);
  `AiClan.everyBot(clan)` — вместе с учениками (клан-чат: фоновые реплики и ответ живому игроку в `AiClanTalk`). Новый перебор членов
  клана выбирает один из двух осознанно. `AiClan.mayLead` — ученик не офицер и не глава (`promote`, команда живого главы отвечает
  «в академии — офицером быть не может»); `AiClanCore.setGrade` ранг ученика не меняет.
- `AiClanLife.tick`: приглашения → `academyWatch` → у ученика выход до `AiSiege` / `AiRaid` / `AiClanWar` / `AiClanRecruit.botTick`.
  Взносы (`share`), займ (`loan`), поручения (`AiClanDuty.give`), переманивание и давление (`AiClanRecruit.poach / press`) ученика
  не касаются.
- Вар как в ядре: `AiClanCore.warFoes(a, b)` = взаимный вар кланов и ни один из двоих не ученик. Им пользуются `AiCombat.white`,
  `AiClanWar.scan / huntTick / onWarKill`, `AiFeud`, `AiClanTrial.onKill`, `AiRaid` (цель-варовец, драка за дроп; счёт варовцев у
  босса — без учеников). Новый выбор цели «по вару» — только через `warFoes`, не через `mutualWar(кланы)`.
- Выпуск: ядро само исключает ученика в `Player#setPlayerClass` на 2-й профессии. `AiClanLife.academyWatch` помнит ученика в карте
  `ACADEMY` (память: имя → клан; после перезапуска восстанавливается первым тиком), чистая `academyExit(wasPupil, inClan, classLevel)`
  → `GRADUATED` (класс ≥ 2) / `EXPELLED` / `NONE`. Выпуск: журнал клана, событие и память бота, клановый титул снят, метка «не берёт
  обратно» не ставится, `AiClanRecruit.askBack`: глава / офицер — бот → `askToJoin`; живой глава / офицер в сети → шёпот-просьба и
  `ASKED` (следующее приглашение бот примет); мест нет / некого спросить — событие, бот свободен.

**Рейд: отмена и «другой РБ»** (`AiRaid`, `AiClanTalk`, `AiClanBoard`, `AiBotManager`). Результат приказа —
`AiRaid.OrderResult(code, boss, level, phase)`, `OrderCode` = OK / NO_RAID / TOO_LATE / EPIC / NO_OTHER / NO_SUCH_BOSS; текст —
у вызывающего: `AiClanTalk.raidAnswer` (по-русски, живому главе), `AiRaid.orderText` (по-английски, ГМ и доска).

- `AiRaid.cancel(clanId, who)`: чистая `mayCancel(phase)` (GATHER / BUFF / FIGHT; LOOT / SHARE — TOO_LATE) → `end(r, false, "отменён",
  cancelledBy)`. `end` теперь возвращает boolean и начинается с `RAIDS_OF.remove(clanId, r)` (уже снятый или заменённый рейд —
  ничего не делает); чистка участника вынесена в `release` (MEMBER, PREP, NURSE_DUTY, добыча для склада клана, заслуги, событие).
  При отмене вместо `teleportToTown` — `disperse`: бой с боссом рейда бросается (`AiCombat.dropFight`), рейдовая пати покидается
  (`raidParty` — лидер пати участник, живой помощник или созвавший), дальше бота ведут обычные `AiHunt` / `AiGoals`. Телепорт в
  город остался только у настоящей неудачи.
- `AiRaid.switchBoss(clanId, wish, who)`: чистая `maySwitch(phase, epic)` (GATHER / BUFF, не эпик). Кандидаты: слово — как в `call`
  (`bosses(false)`, имя содержит слово, не текущий; нет — NO_SUCH_BOSS); без слова — `candidates(участники, уровень клана)` и
  чистая `nextBoss(ids, currentId, skipped)` по кругу. Для кандидата — новый `Raid` (поля босса final) с точкой `rally(boss)`,
  `plan(nu, boss, те же боты, clan, allowHelp=false)`; `carry` переносит `help`, `live`, `before`, `refused` (+ старый босс), при
  тех же отрядах (`sameSquads`) — `partyLeader` и `ccDone`; затем `RAIDS_OF.replace(clanId, old, nu)` и `adopt`: не взятые в новый
  состав — `release` + `disperse`, остальным — событие с новой ролью, пати с чужим теперь отрядом покидается (новый GATHER
  соберёт `party`), объявление в клан-чат, шёпот живым помощникам с новой точкой. Нет плана ни для кого — NO_OTHER, рейд прежний.
- `Raid.refused` — «от кого отказались в этом рейде»; живёт только в объекте рейда. Постоянного запрета босса нет.
- Потоки: `cancel` и `switchBoss` — под замком `ORDERS`; тик, `onBossDeath`, `botTick` замок не берут. `phaseTick` начинается с
  `RAIDS_OF.get(r.clanId) != r → return`. `switchBoss` перечитывает фазу прямо перед `replace` (рейд успел уйти в бой — TOO_LATE).
- Помощник рейда из чужого клана — никогда не ученик академии (`AiRaid.free`: `!AiClanCore.isAcademy(p)`).
- Слова: `AiClanTalk.raidOrder(text)` → `RaidOrder(kind, wish)`, `RaidOrderKind` = NONE / CANCEL / CANCEL_SOFT / OTHER / OTHER_SOFT;
  наборы слов (русский, транслит, английский) — константы `RAID_WORDS`, `CANCEL_WORDS`, `SOFT_CANCEL`, `OTHER_WORDS`, `CHANGE_WORDS`,
  `BOSS_WORDS`, `WEAK_BOSS_WORDS` («цель», «target», «cel», «tsel» — слова обычной речи), `NEGATIONS`, заполнители `SOFT_FILLER` /
  `WISH_FILLER`; разбор целыми словами без регэкспа `\b`; «?» и отрицание перед приказом — NONE. В `command(...)` стоит перед
  `RAID.matcher`; `CANCEL_SOFT` и `OTHER_SOFT` действуют только при `AiRaid.hasRaid(clanId)`, иначе строка идёт обычным путём.
- ГМ: `//aibot raid` (список `AiRaid.raids()` → `RaidRow`, текст `rowText`), `raid cancel <clan>`, `raid other <clan> [boss]`
  (`AiRaid.clanIdOf` — имя без учёта регистра или id). Доска: `AiClanBoard.admin` — команды `raidcancel <id>` / `raidother <id>`;
  строка рейда — `raidRowHtml(w, text, clanId, cancel, other)`: одна таблица, ячейки `w − 170 / 80 / 80`, кнопки `abtn` (66 × 21)
  либо `&nbsp;`; вылазки и эпики — строками `AiRaid.sideText()`.
- Команды главы в `AiClanTalk` (RAID, COLLECT, WAR, PEACE, SIEGE, OFFICER, KICK, REPORT) — флаг `(?iuU)`: с JDK 19 `\b` у
  кириллицы работает только с `UNICODE_CHARACTER_CLASS`. Новый шаблон с `\b` рядом с русскими словами — только с флагом `U`.
  Тот же флаг `(?U)` — в двух шаблонах `AiBazaarBot` (слово покупателя «лот» / «трейд»).
- Вкладка Clans: список — `AiClanBoard.people(c)`: «полноправные+ученики» («12+3»; `Clan#getMembersCount` считает всех, ученики —
  `AiClanCore.academyCount`); страница клана — строка «Academy» (`AiClanCore.academyNames`).

**Семена и Harvester** (`AiManor`, `AiManorTown`, `AiBag`, `AiBazaarBot`). Петля «купил у Manor Manager → сдал на склад как
незнакомое → купил снова» закрыта правилом «инструмент манора».

- `AiManor.isManorItem(id)` — семя или урожай семян замков (`CastleManorManager#getSeedIds / getCropIds`), Harvester 5125.
  `AiBag.refine` для такого предмета отдаёт решение `AiManor.bagUse(player, item)` — раньше правил «незнакомое → склад».
- «Нужное» семя: `onKill` запоминает в `FOUGHT` вид моба → замок земли боя (`MapRegionData#getAreaCastle`); `seedFits(seedCastle,
  seedLevel, fightCastle, mobLevel)` — тот же замок и уровень ±5. Пустая память боёв (перезапуск) — всё семя «нужно»
  (`seedNeeded(fightsKnown, fits)`), но забор со склада и покупка требуют запомненного боя.
- Числа (константы `AiManor`): резерв `SEEDS_KEEP` 5, покупка `SEEDS_BUY` 20, норма `SEEDS_NORM` 25, цена лишнего на Рынке
  `SEED_ASK_PERCENT` 70 % эталонной. Чистые правила: `seedSurplus`, `seedsTakeCount`, `seedsBuyCount`, `harvesterToBuy`,
  `harvestersExtra`, `seedAskFor`, `marketFirst`, `seedUse` (нужное KEEP, лишнее TRADE), `harvesterUse` (один KEEP, лишние SELL).
- Лишние семена — на Рынок: `AiBazaarBot.list` берёт `AiManor.marketSeeds(player)` (вид → штук) по цене `AiManor.seedAsk(id)`.
- Дело города `AiManorTown.pick` → `managerVisit`: остановка у Warehouse Keeper (`toTake` / `takeOut` → `AiSocial.withdraw`: нужные
  семена, урожай на сдачу, Harvester со склада) → Manor Manager: сдача урожая, как раньше; лишние Harvester — `AiSocial.sellToNpc`;
  семена — сначала с лотов Рынка (`seedsFromMarket` → `AiBazaar.take`: штука не дороже замковой, бюджет — четверть адены), затем
  у замка (`seedsToBuy`: только когда сумка + склад меньше резерва).
- Деление: `AiManor` (615 строк) — замки, посев и сбор, правила, сумка, Рынок, фасад (`pick` — делегат); `AiManorTown` (470) — дело
  города. `FOUGHT` закрыта, сосед читает её через `AiManor.fightsKnown / fitsFight`. Следующий шов (при ~750 строках): замки →
  `AiManorCastle`, затем чистые правила → `AiManorRules` вместе с правкой харнесса.

**Один лот на предмет** (`AiBazaar`, `AiBazaarBot`). `AiBazaarBot.list`: `AiBazaar.mergeStacks(p)` — свои поштучные SELL-лоты из
одних стаков (не комплект, не бартер, не личный, без открытых предложений, не истёкший) отдают каждый предмет в его строку в самом
раннем таком лоте (цена того лота остаётся), опустевшие лоты удаляются; план — чистая `planMerge(List<MergeRow>)` →
`MergePlan(moves, emptied)`. Затем `homeLots` (предмет → его лот) и `placeStack`: предмет уже в лоте бота — `AiBazaar.topUp(owner,
lotId, itemId, add)` (лот сохраняет номер, цену, предложения и срок; свободное = `countFree` − уже выставленное), иначе — строка
нового лота (до 8 строк). Порога цены и потолка числа лотов нет (решение 16.11 в силе).

**Квесты для всех не закрываются** (`AiQuest`, `AiQuestWork`). Стоп-лист Core 18.11 (18za) убран целиком: нет `STALLED*`,
`noteStalled`, `stalledToAll`, `stalledAt`, массового сброса и запрета выбора. `rescueOrDrop(CONFUSED)` → `noteStuck(plan, cond)` (только
журнал) → лестница `AiRescue` → `drop` и свой `_banned`. `AiQuestWork.noteStuck(questId, cond, bot, now)` копит застрявших по паре
«квест + шаг»; `troubleSignal(stuckBots, passed, lastSignalAt, now)` — `TROUBLE_BOTS` 3 за `TROUBLE_WINDOW_MS` 6 ч, шаг никто не
прошёл (`passedLately`), не чаще раза в 6 ч на квест → строка java-лога и debug `QUEST #id … TROUBLE at cond N: … (check the plan)`.
Квест профы выпадает только по собственному `_banned`; `REFUSED` и `CROWDED` не тронуты.

**Харнессы** (каждый `run.ps1` сам собирает модуль JDK 27 в свою `build`; числа — на 13.12):

| Харнесс | Что проверяет | Итог |
|---|---|---|
| `tools\clan_academy_test` | подразделения и ранги, таблица ученика `partOpen`, исходы выпуска `academyExit`, врезки по тексту (вар, рейд, мир, шмот клана, вкладка Clans) | CLAN ACADEMY TEST ALL OK (146) |
| `tools\raid_orders_test` | слова приказов (русский, транслит, английский, мягкие виды, «не приказы»), восемь старых команд главы кириллицей и латиницей, фазы отмены и смены, `nextBoss`, ответы, HTML строки рейда на 620 и 950, врезки | RAID ORDERS TEST ALL OK (552) |
| `tools\manor_seed_test` | правила семян и Harvester на числах, врезки по тексту `AiManor` + `AiManorTown` + `AiBag` | MANOR SEED TEST ALL OK (123) |
| `tools\lot_merge_test` | план склейки `planMerge`, долив, врезки в `AiBazaarBot`, слова покупателя «лот» / «трейд» кириллицей и латиницей | LOT MERGE TEST ALL OK (75) |
| `tools\quest_work_test` | + сигнал `TROUBLE`, «общего запрета нет» по тексту | QUEST WORK TEST ALL OK (140), THRESHOLD TEST ALL OK (36) |

В игре не проверено ничего из раздела: вступление окном клиента, выпуск, отмена и смена босса в мире, кнопки доски, склейка на
живом Рынке — за владельцем.
