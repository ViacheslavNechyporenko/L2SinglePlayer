# CLAUDE.md — L2 Interlude AI Bots

Проект: живые ИИ-боты (10–15 шт.) для оффлайн-сервера Lineage 2 Interlude.
Боты — настоящие персонажи (объекты `Player`), играют по правилам сервера с 1 уровня.
Никаких выдач предметов/опыта/адены. Чат и «характер» — локальная LLM.

Общение с пользователем — на русском. Код, идентификаторы и комментарии в коде — на английском.

---

## 1. Порядок старта КАЖДОЙ сессии (обязательно)

0. Один диалог = одна задача из `docs/STATUS.md` (номер вида `0.5`, `1.2`). Контекст прошлых диалогов недоступен —
   источник правды только файлы проекта. Если пользователь не назвал задачу — взять первую невыполненную из STATUS.
1. Прочитать `docs/STATUS.md` — текущий этап, задача, проверенные API, решения.
2. Прочитать в `docs/ARCHITECTURE.md` только раздел(ы), относящиеся к задаче.
3. Открывать только те исходники, что нужны для задачи. Не читать дерево сервера целиком.
4. Если задача из STATUS неясна — спросить пользователя, а не придумывать.

## 2. Правила против галлюцинаций

1. **Ни одного вызова API ядра Mobius «по памяти».** Перед использованием класса/метода
   найти его в исходниках (grep по имени), открыть сигнатуру и записать в
   `docs/STATUS.md → Проверенные API` в формате `Класс#метод(параметры) — путь/к/файлу.java`.
   Метод, которого нет в этом списке, использовать нельзя.
2. **Ни одного ID «по памяти»** (предметы, NPC, скиллы, квесты, координаты зон).
   ID берутся grep'ом из datapack (`dist/game/data/...`) и записываются в `data/aibots/*.json`.
3. Вызывать ядро Mobius разрешено **только** из файлов «тела»: `AiBot.java` (жизненный цикл, примитивы),
   `AiMove.java` (ходьба, геодата, pathfinding), `AiHunt.java` (охота, автобой), `AiReflex.java` (спойл/свип, баф новичка, левел-ап),
   `AiSocial.java` (пати/трейд/рынок), `AiQuest.java` (диалоги квестов и смена класса через публичный API скриптов) и
   `AiCombat.java` (R4: PvP — Ctrl-атака `onForcedAttack`, касты `useMagic`, свой слушатель урона на объекте бота).
   `AiAct.java` (R5-S: руки игрока — клик по NPC, кнопки окна через крючок H5, надеть/использовать/скилл/атака/подбор/эмоции).
   `AiRouteDebug.java` (U4a: отладчик маршрутов — фейковые SpawnItem/DeleteObject и HTML-панель только для ГМа).
   `AiMap.java` (U4: редактор карты — веб-сервер только на 127.0.0.1, читает мир: ботов, игроков, NPC, двери, геодату; телепорт ГМа) и `AiMapTiles.java` (U4: тайлы из геодаты) — тело, ядро разрешено.
   `AiJourney.java` (R5-W, граф мира) и `AiSkills.java` (R5-S, навыки файлами) ядро не вызывают — только данные и методы AiBot/AiMove.
   `AiLearned.java` (R4-fix) ядро не вызывает — только данные (координаты даёт `AiMove`). `AiCoach.java` (R4-fix2b, разбор смертей) —
   тоже без ядра: факты даёт `AiHunt`, исправления идут через методы `AiHunt`/`AiQuest`/`AiGoals`.
   `AiIntent.java` (Ядро 06.11: одна цель за раз, качели) ядро не вызывает; `AiRescue.java` (Ядро 06.11: лестница помощи квесту) — только геттеры Player,
   действия через `AiMove`/`AiSocial`/`AiBot` (деньги между ботами — `AiSocial.giveAdena`, настоящий трейд).
   `AiPath.java` (Core 06.11b: A* по геодате без лимита ядра, закрытые двери; 06.11e: круги агра — мягкая цена) и `AiPanel.java` (Core 06.11b: окно ГМа `//aibot panel` — инвентарь, эффекты,
   квесты ботов; 06.11e: на Community Board, подписи только английские — у NA-клиента нет кириллицы; 07.11: домашняя страница Alt+B у ГМа — обёртка
   обработчика Home доски через `CommunityBoardHandler.removeHandler/registerHandler`, инвентарь иконками как Alt+V; 07.11f: ширина по доске — `life.ini` `PanelWidth`, кнопка Narrow / Wide, ARCHITECTURE 18p) — тело, ядро разрешено.
   `AiMeet.java` (Core 06.11e: встреча двух ботов — идут навстречу, бой и помощь по дороге, трейд вне боя) ядро не вызывает — геттеры Player, ходьба `AiMove`, бой `AiBot.fightBack`/`AiCombat.engage`,
   трейд `AiSocial.giveAdena`. «Моб бьёт X» — только `AiBot.victimOf/onMe` (у моба ближнего боя `getTarget()` пуст, жертва — `getAI().getAttackTarget()`).
   `AiBehavior.java` (Core 06.11b: навыки ИИ — программа из действий игрока) ядро не вызывает — геттеры Player/Creature, действия через `AiAct`/`AiMove`/`AiSocial`/`AiBot`.
   `AiGroup.java` (Фаза 2: группы ботов, доска LFG, контракт и торг) и `AiBuffs.java` (Фаза 2: рынок бафов, сделки с игроками) ядро не вызывают — геттеры Player/Party/Skill/BuffInfo
   (Core 02.12: замер эффектов `watchEffects` — только чтение `World.getVisibleObjectsInRange` и геттеры Creature, строки debug `EFFECT`);
   пати через `AiSocial` (`acceptPartyInvite`, `leaveParty`, `setLeader`, `giveAdena`, `giveItem`), касты через `AiCombat.castBuff`, дорога через `AiErrand`. Цены, торг, подбор — только код (модель — слова).
   Бафы 2 ч — `EnableModifySkillDuration`/`SkillDurationList` в Player.ini (`10_server_rules` шаг 7), XML скиллов не править; Core 15.11f — и сонги / денсы, пророчества, Victory / Magnus (125 скиллов); Core 07.12b — и бафы саммонов 4699 / 4700 / 4702 / 4703 (129).
   Живой игрок — баффер идёт к нему сам (`AiBuffs.freeForPlayer` / `wayTo` / `PlayerDeal.comeTo`), спот-офферов нет.
   Core 16.11e: живой игрок платит после бафа (PAY), неотработанные деньги сделки — долги `data/aibots/debts.json` (`AiBuffs.Debt`, `close` → `settle`); вопрос «1) верну 2) набафаю»
   при входе — из слушателя `AiBazaar.onLogin`; выплата при вайпе — `AiSocial.payOut` (`Player#transferItem`). Слова игрока о деньгах в сделке — код (`moneyWord`), не модель.
   `AiPvp.java` (Фаза 2b: дуэли, PvP по флагу) ядро не вызывает — дуэль через `AiSocial` (`askDuel`, `startDuel`, `declineDuel`, `duelOpponent`), бой через `AiCombat` (`engage`, `duel`).
   Вызов игрока на дуэль боту — крючок H6 (RequestDuelStart → `AiBotManager.onDuelRequest`). H7 (`TeleportHolder.calculateFee`) — без скидки пн/вт, плата ровно по датапаку. H9 (`SevenSigns`, мягкий: без якорей 09 пишет предупреждение) — `_aibotsPeriodTask` + `aibotsForcePeriodChange()` для кнопки ГМа «Next SS period».
   `AiShots.java` (Core 15.11: заряды игроку у ботов) ядро не вызывает — геттеры Player/инвентаря, трейд через `AiSocial.sellTrade`; приглашение в пати игрока ботом — `AiSocial.invite`
   (окно `AskJoinParty`), исключение — `AiSocial.expel`.
   Core 15.11e: `AiPet.java` (пет суммонера: призыв, хил, бафы, кубики, соски — поля хэндлеров датапака `Summon`/`SummonCubic` читаются рефлексией), `AiBazaar.java` (Рынок: лоты, сделки
   `ItemContainer#transferItem` под одним замком, оффлайн-сторона `OfflineBox` — строки БД, крючок H8 `loginGate`) и `AiBazaarBoard.java` (страницы Рынка на доске, `_bbsmarket`) — тело, ядро разрешено.
   `AiBazaarBot.java` (бот на Рынке, чат WTS/WTB/WTT, торг о лоте) ядро не вызывает — только `AiBazaar`, `AiSocial`, геттеры Player.
   `AiMemory.java`, `AiCareer.java`, `AiLife.java` только читают состояние Player (геттеры). Остальные файлы работают только через их методы.
   Core 28.11b: `AiBag.java` (что держит сумка: лайфстоуны, свитки, спеллбуки, старые заряды, незнакомое; Core 01.12c — ячейки сумки: `roomFor` / `roomToTake` перед
   выдачей, срочная разгрузка) — логика, только геттеры Player / Item / ItemTemplate и справочник `ItemData#getTemplate` (только чтение, как в `AiBazaarBot`);
   `AiEnchant.java` (заточка надетого до +6 как `RequestEnchantItem`, лайфстоун в оружие у кузнеца как `RequestRefine` / `RequestRefineCancel`) — тело, ядро разрешено.
   ARCHITECTURE 18zv.
   Core 30.11: `AiConflict.java` (стоит ли продолжать конфликт: журнал сторон, 2 смерти за 30 мин или 20 мин вражды — уступить и уйти на час, перемирие, перевес в варе;
   свободны только 70+ с оружием A / S) — логика, ядро не вызывает: геттеры Player, `World.getPlayer`, действия через `AiHunt` (`avoidPlace`, `endRevenge`) и `AiRival`
   (Core 04.12: `dropRevenge` убран — только `AiHunt.endRevenge`). Смерть от игрока в `AiCoach` не идёт (`AiHunt.onDeath`). ARCHITECTURE 18zw.
   Core 03.12: `AiKarma.java` (жизнь красного: уровень и зона отмыва, «не в город», банки / заряды приносят свои через `AiMeet.startBring`) — логика, ядро не вызывает:
   геттеры Player, `World.getPlayer`; `AiPkDrop.java` (дроп со смерти игрока: учёт, 30 мин на земле, кто поднимает и кому возвращает) — тело, ядро разрешено (`World`,
   `Item` — `setDropTime` / `decayMe` / `_dropperObjectId` рефлексией, инвентарь, `ThreadPool`). ARCHITECTURE 18zx.
   Core 04.12: `AiCursed.java` (проклятое оружие: держатель бьёт всех рядом, волны охотников, подбор меча с земли) — тело, ядро разрешено (`CursedWeaponsManager` /
   `CursedWeapon` — геттеры, `World`, `Item`, `Player#doPickupItem`); `AiFeud.java` (бой за место раундами: начало по смерти в поле, раунды, ничья, конец, кто уходит) и
   `AiFeudMuster.java` (павший собирает пати и сокланов, бафы, путь назад) — логика, ядро не вызывают: геттеры, `World.getPlayer`, методы ботов (`AiClanDuty.travel`,
   `AiBuffs.shopForFight`, `AiRival.fightWhenFree`, `AiConflict.giveWay / truce`). ARCHITECTURE 18zz.
   Core 04.12b: крючки H16 (`CursedWeapon#activate`: вспышка левел-апа `SocialAction.LEVEL_UP` вместо 17 — эффект подъёма меча ронял клиент без него) и H17a–b
   (`AutoPlayTaskManager`, новая цель автоплея; Core 04.12c — «розетка»: поле ядра `AIBOTS_TARGET`, модуль вставляет `AiBotManager.autoPlayTarget` рефлексией в
   `AiBotManager.init` → `AiHunt.autoPlayTarget` — у бота сначала мобы, бьющие его, его пета и пати). Выбор цели ботом — `AiHunt.pressing / pressTarget` (тело);
   выбор цели автоплея ядра без H17 не менять. ARCHITECTURE 7, 18zz «Core 04.12b», «Core 04.12c».
   Core 05.12: `AiSupply.java` (расходники: каталог, счётчик расхода и дохода на бота, запас 2–12 ч, пороги «заодно» 1/3 и «поход» 1/8, бюджет ≤ 50 % сумки, просьба в
   пати / клане, лоты Рынка, точка решения `Decision` с полем `director` для модели) — логика, ядро не вызывает: геттеры Player, `Snapshot`, цены `AiKb` / `AiData`;
   сделки — `AiSocial.giveItem / giveAdena / say`, `AiBazaar.take`. Бесплатных расходников ботам нет (квиз 05.12) — новое «даром» только по слову владельца. ARCHITECTURE 18zza.
   Core 06.12: `AiSupplyShare.java` (расходники между ботами: просьба в пати / клане, излишек донора, опасность пати, лоты Рынка — вынесено из `AiSupply` по лимиту
   строк) — логика, ядро не вызывает: геттеры Player; сделки — `AiSocial`, `AiBazaar.take`. Счётчик `AiSupply.Meter` считает только часы боя (тик из `AiBot`). ARCHITECTURE 18zzb.
   Core 06.12c: `AiCraftChain.java` (цепочка Ресурсного крафтера до базовых: состав, крафты похода, излишек по счёту плана, источники и цены листьев) — логика, ядро не
   вызывает: только KB (`AiData`, `AiQuestPlan`), `AiMarket.offered`, `AiSocial.botCraftFee`. Разлом между мирами для ботов закрыт **временно** (`TEMPORARY (owner quiz 06.12)`
   в `AiSignsRules`, `AiAct`, `AiTools`, `AiSignsDungeon.riftTick`) — снять при реализации Разлома. ARCHITECTURE 18zzc.
   Core 07.12: `AiWorldHealth.java` («болен ли мир»: дедлок потоков JVM — `ThreadMXBean` раз в 30 с своим потоком-демоном, застыли ≥ 20 % ботов в мире и ≥ 10 за
   5 мин, выключение сервера — shutdown hook JVM и поставщик от `AiBotManager`, который рефлексией читает `Shutdown._shutdownMode`) и `AiDisputed.java` (спорные
   ловушки и тупики `data\aibots\route_disputed.json`: записи больного мира, боты их не учитывают; редактор карты подтверждает и удаляет) — логика, ядро не
   вызывают (только JDK и методы модуля). `AiLearned.addTrap / reportProblem` в больном мире пишут в спорные; настоящими запись делает только
   `AiLearned.confirmTrap / confirmProblem` (редактор карты). Крючки H16a (`CursedWeapon#activate`: параметр `player` вместо поля `_player`) и H18
   (`WorldRegion#setActive`: `switchAI` вне замка региона, по очереди на мониторе `_visibleObjects`) — модуль их не зовёт. Банки HP — одна линия запаса
   (`AiSupply.HP_POTIONS`, замена `hpStandIn`); за предметом, которого нет в городе, бот летит к продавцу (`AiTrip.travelForSupplies`), некупленное 2 ч не
   поднимает свою поездку (`AiSupply.Meter.unsold`); обмен расходниками — случайные 10–30 % запаса донора, пауза 30 мин (`AiSupplyShare`). ARCHITECTURE 18zzd.
   Core 07.12b: `AiMana.java` (мана мистиков: рука только в крайнем случае, сесть при 15 % или когда не хватает на скилл, встать на случайных 50–70 %, банка маны,
   кого заливать Recharge) — логика, ядро не вызывает: геттеры Player / Party / Skill, `AiBot.victimOf`; действия — `AiBot.sit / stand`, `AiRaid.drinkMana`,
   `AiCombat.recharge` (→ `castBuff`), набор действий автоплея — `AiHunt.syncHand`. «Мистик» — только `AiGroup.isMystic`; на Олимпиаде правило не действует.
   `AiPetBuffs.java` (бафы бафающего саммона — Feline Queen / Unicorn Seraphim, смена «боец → баффер → баф → боец», заряды пета по типу саммона) — тело, ядро
   разрешено (`Summon#useMagic / unSummon`, параметры шаблона NPC, авто-заряды); `AiBuffs` бафы саммона кастует только через `AiPet.buffs().deal`. Основной
   саммон — всегда боец (`AiPet.mainOrder`). Рейты: `RatePartyXp / RatePartySp / PetXpRate` в ядре — множители ПОВЕРХ `RateXp / RateSp`; шаг 10 ставит 1, шаг 16
   спрашивает итоговый рейт и пишет отношение. Квест 344 закрыт ботам **временно** (`TEMPORARY (owner quiz 07.12)` в `kb_quest_plan.py`). ARCHITECTURE 18zze.
   Core 30.11c: `AiNames.java` (имена ботов по народу и полу: слоги, срединный слог вместо цифр, пол вместе с именем) — данные и логика, ядро не вызывает; свободно ли имя,
   проверяет `AiBotManager.randomName(baseClassId)`. Харнесс `tools\names_test\NamesTest.java` (хватает классов модуля; 30.11: ALL OK, 77).
   Core 18.11: `AiDossier.java` (досье — прошлое бота из `kb\bio_library.json`, родня, память по кускам) ядро не вызывает — только данные персон;
   библиотеку правят в `kb\tools\bio_lib_races.py` / `bio_lib_common.py` и собирают `python kb\tools\gen_bio_library.py` (проверяет разметку).
   Core 18.11c (кланы): тело, ядро разрешено — `AiClanCore.java` (все вызовы клановой системы: создание, члены, ранги, склад клана, уровни, клан-скиллы,
   титулы, гербы, вары, альянсы, объявления, ожидающие приглашения живых игроков), `AiRaid.java` (РБ, умения, предметы), `AiSiege.java` (замки, осады,
   двери, артефакт, стража, наёмники), `AiClanHall.java` (холлы, аукцион), `AiClanBoard.java` (страницы доски `_bbsclans`, вкладка Clans).
   Ядро не вызывают (решения и слова): `AiClan` (состояние, рост, главы, цели казны, офицеры, голосования, перевороты; `data\aibots\clans.json`),
   `AiClanLife` (взносы, шмот и займы, поручение главы в городе, титулы, скидки), `AiClanTalk` (клан- и альянс-чат, команды живого главы),
   `AiClanRecruit` (вступление, вербовка, давление, месть), `AiClanWar` (вары, переговоры, альянсы), `AiClanDuty` (поход к человеку и бой — только геттеры
   и `World.getPlayer`), `AiClanNames`, `AiCrest` (данные). Спека — `docs\clans_spec_2026-11-18.md`.
   Core 18.11d: `AiCrest` — данные и свой файл `data\aibots\crest_format.json` (формат герба, снятый с клиента; тест-BMP — `tools\crest_test`);
   `AiRaid` держит и пачки / CC, помощников, жребий, эпики всеми кланами и вылазки варовцев (ARCHITECTURE 18zd).
   Core 18.11e: `AiSiegeDebug.java` (отладка осады ГМом, вкладка Siege, лог `log\aibots\siege_<замок>.log`) — тело, ядро разрешено; `AiPull.java`
   (пулл к отдыхающим в пати) — логика, только `World` / геттеры и примитивы `AiBot` (ARCHITECTURE 18ze). Сборка 09 шагом 9 проверяет окно Alt+B клиента.
   Core 26.11 (осады): тела, ядро разрешено — `AiSiegePlan.java` (план замка: двери, зоны, геодата, Mass Gatekeeper) и `AiSiegeWar.java` (пачки, задачи,
   рес / подъём / эскорт, голем, Mass Gatekeeper, ворота владельца). Крючки H10 (`ClanMember.isOnline` — бот в сети) и H11 (`ItemManaTaskManager` — мана
   Shadow у ботов). ARCHITECTURE 18zj.
   Core 26.11b (лаборатория крафта): `AiCraftLab.java` — тело только для теста, ядро разрешено (персонажи, уровень, класс, шмот, адена, Premium-статус, клан
   CraftLab); крючок H12 (`Quest.java`: квестовые предметы × `AiBotManager.questItemBonus`). ARCHITECTURE 18zk.
   Core 26.11c / 27.11: `AiLimits.java` (слив под лимиты — логика), `AiSiegeSmith.java` (Варсмит 76 в каждом клане — тело, ядро разрешено). ARCHITECTURE
   18zl, 18zm. Core 27.11c: логика — `AiSiegeDefence.java` (посты, линии, цели защиты), `AiSiegeDoors.java` (ключник: открыть / закрыть ворота между
   залами — `Door.openMe / closeMe`), `AiSiegePosts.java` (посты вручную, `data\aibots\siege_posts.json`). ARCHITECTURE 18zn. Core 27.11d: логика —
   `AiSiegeClimb.java` (путь по этажам к печати, подножие лестницы), `AiDoorPacket.java` (пакет двери для клиента: DoorInfo 0x4C или StaticObjectInfo;
   крючок H13 в `Door.java`); setup 15 — каст осадных машин 30 с (тесты), откат 15_undo. ARCHITECTURE 18zo. Core 27.11e: логика — `AiSiegeSeal.java`
   (места печати и подножие лестницы по геодате); крючок H14 (`ConditionPlayerCanResurrect`: рес на осаде по правилам Interlude). ARCHITECTURE 18zp.
   Core 03.12b: крючок H15 (`Player#onDieDropItem`: аугментированное не падает со смерти); эффект `DispelRandom` — скрипт оверлея
   (`src\datapack\scripts\handlers\skill\effects`), регистрация и правка скиллов 4094 / 4177 / 1056 / 342 — шаг 10 раздел 13; Варсмиты — только на тестовых
   осадах, `AiBotManager.deleteBot` (персонаж из БД — необратимо); «дорогие» предметы — `data\aibots\keep_items.json` (вкладка карты). ARCHITECTURE 18zy.
   Core 27.11j: логика — `AiGearGift.java` (разовый подарок A / S-грейда, сосок, стрел, банок CP ботам 61+, `data\aibots\gear_gift.json`); тело —
   `AiTacticsPos.java` (позиция дальников: дальность, видимость, врозь). ARCHITECTURE 18zt.
   Core 19.11 (бой v2): тело, ядро разрешено — `AiTactics.java` (профили классов из `kb\class_combat.json`, правило силы, ротация автоплея, шаги по
   геодате, пет, тогглы), `AiTacticsFight.java` (решение боя, фокус пати, тик охоты), `AiRevive.java` (ожидание реса, рес союзников, свитки и заряды перед
   осадой / РБ; Core 27.11f — банки маны перед настоящей осадой и разовый подарок 500, `data\aibots\mana_gift.json`, ARCHITECTURE 18zq). `kb\class_combat.json` пишет `python kb\tools\gen_class_combat.py` из датапака; правки руками — без сборки (`//aibot reload`). ARCHITECTURE 18zf.
   Core 19.11c (бой по гайдам): тела, ядро разрешено — `AiTacticsOdds.java` (шанс дебафа / нюка как в ядре, попытки, сон, сила сторон),
   `AiTacticsPlan.java` (планы классов из `kb\class_tactics.json`), `AiTacticsKite.java` (дистанция, кайт, укрытие), `AiTacticsSupport.java` (хилы,
   бафферы, нырок Овера). `kb\class_tactics.json` пишет `python kb\tools\gen_class_tactics.py kb`; правки руками — без сборки. ARCHITECTURE 18zh.
   Core 19.11b (Семь Печатей, манор): `AiSignsRules.java` — public, только логика (правила доступа в подземелья, список подземелий; им пользуется скрипт
   датапака `src\datapack\scripts\custom\SevenSignsGuides`); тела, ядро разрешено — `AiSigns.java` (городские дела, смена периода ГМом через хук H9),
   `AiSignsDungeon.java` (Core 01.12b: выходы в подземелья — выбор по рабочему уровню, баф перед выходом, вход через гида, единый конец выхода `endOuting`;
   `Player#setIn7sDungeon`), `AiSignsTrade.java` (AA: Mammon, жрец, Рынок), `AiMultisell.java` (мультиселл бота как MultiSellChoose),
   `AiFestival.java` (Фестиваль Тьмы), `AiManor.java` (манор замков, посев / сбор, Manor Manager). Гиды 50130 / 50131 и спавны Mammon — оверлей
   датапака (setup 10). ARCHITECTURE 18zg.
4. Если факт не подтверждён кодом или данными — пометить в ответе как **не проверено**.
5. Не выдумывать содержимое файла, который не открывался в этой сессии.

## 3. Правила против раздувания контекста

1. Datapack XML не открывать целиком — только grep с выводом нескольких строк контекста.
2. Логи сервера: просить у пользователя только фрагмент с ошибкой (стектрейс + 20 строк до).
3. Лимит файла модуля — ~800 строк. При превышении — делить по домену
   (например `AiGoals.java` → `AiGoalsCombat.java` + `AiGoalsEconomy.java`) и обновить ARCHITECTURE.
4. Новые файлы создаются только если это записано в ARCHITECTURE. Новые .md-файлы не плодить:
   документация живёт в трёх файлах — `CLAUDE.md`, `docs/ARCHITECTURE.md`, `docs/STATUS.md`.
5. Одна сессия = одна задача из STATUS. Не начинать следующий этап, пока текущий не проверен.

## 4. Правила изменений в ядре сервера

1. Правки ядра — только «крючки» (hooks) в 1–3 строки, каждый помечен комментарием `// AIBOTS-HOOK`.
2. Каждый крючок записывается в таблицу `ARCHITECTURE.md → Крючки в ядре`.
3. Стиль кода — как в соседних файлах Mobius (табы, расстановка скобок, именование).
4. Реализации полные, без заглушек и `TODO` вместо логики. Если часть не делается сейчас —
   её нет в коде, а она записана в STATUS как следующая задача.
5. **Новый крючок не называет классы модуля** (с H17; решение владельца 05.12, Core 04.12c). Шаг 09 крючки только добавляет и не убирает (долг #17, общий фикс —
   задача в STATUS): после сборки `dev` и перехода на `main` / `stage` в ядре остаётся крючок новой версии, а модуль — старый; крючок, который зовёт метод модуля,
   ломает сборку ядра. Поэтому крючок — «розетка»: в классе ядра `public static volatile` поле функционального типа JDK (`java.util.function.*`) с типами ядра,
   вызов — только когда поле не `null` (иначе поведение ядра); модуль заполняет поле при старте рефлексией (`getField(...).set(null, ...)`, как `AiSigns` с H9), без
   поля — предупреждение в java0 и работа без крючка. Сменился текст крючка — новый номер (`H17` → `H17a–b`) и в шаге 09 вынуть старую строку перед вставкой.
   H1–H15 не трогать: они зовут методы модуля, которые есть во всех ветках. H16 заменён H16a (Core 07.12: шаг 09 возвращает строку H16 к строке
   ядра и ставит H16a; номер начинается с «H16» — шаг 09 старой ветки читает его как «already present»); H16a и H18 модуль не зовёт.

## 4а. Секреты и аккаунты

1. **Никогда не открывать (stage/read) файлы с паролями:** `server\login\config\Database.ini`,
   `server\game\config\Database.ini`. Править их только скриптами, которые пользователь запускает сам.
2. Пароль root MariaDB вводит пользователь в окне скрипта; он нигде не сохраняется.
3. Никаких публичных репозиториев, push'ей, ключей и паролей в облаке.
4. Git: глобальный конфиг не трогать. Локально — только домашний аккаунт (личный аккаунт владельца).
   Рабочий аккаунт не использовать никогда.

## 4б. HTML для клиента Interlude (доска Alt+B, окна NPC)

1. Таблицы — не глубже 2 уровней; ни одной пустой ячейки (`&nbsp;`); нет таблиц без строк и строк без ячеек; у `<button>` непустой `value` (иконка — `value=" "`).
   Нарушение — вылет клиента (GPF в `NCHtmlTable::Align`, Core 07.11f). Длинная страница режется только по целой строке с закрытием тегов (`AiPanel.finish`).
3. Core 30.11b: `bgcolor` у таблиц не использовать нигде (клиент рисует светло-серую полупрозрачную полосу любого цвета) — блоки делит линия `<img src="L2UI.SquareGray" width=W height=1>`
   (`AiPanel.line`). Кнопка объявляется в **родном размере текстуры** — клиент её не растягивает: `smallbutton1` 49 × 23, `smallbutton2` 66 × 21, `bigbutton` 96 × 23,
   `bigbutton3` 136 × 23 (измерено по `client\systextures\L2UI_CH3.utx`); текстура выбирается по длине подписи — `AiPanel.face(label)` (≤ 3 / ≤ 10 / ≤ 15 / длиннее), в скриптах
   датапака — своя копия `face`. Ячейка с кнопкой не уже кнопки. Проверка без игры: `python tools\html_layout_test\check_layout.py` (30.11: 105 файлов, 209 проверок, 0 проблем;
   на дереве до правки — 113).
2. Ширина: родная доска клиента — HTML-область 633 px (страницы 620–630), большая доска `setup\13_board_window` — 987 px (панель 950). Текстуры — только те, что есть в клиенте
   (имена проверяются по `client\systextures\*.utx`, см. STATUS «Проверенные факты»).

## 5. Цикл работы (как мы тестируем)

0. **Любая фича и любой фикс — сначала квиз с пользователем** (AskUserQuestion: вопросы с вариантами, рекомендуемый первым), реализация — сразу следом
   в том же диалоге. Ответы квиза записываются в `docs/STATUS.md` (правило пользователя 17.11).
1. Claude читает/правит файлы в папке проекта.
2. Пользователь запускает подготовленный Claude скрипт из `setup\` (сборка/установка) или `start_server.bat`, проверяет в игре.
   Скрипты пишут логи в `setup\logs\` — Claude читает их сам.
3. Пользователь присылает результат: «работает» / ошибка компиляции / стектрейс / описание поведения.
4. Claude фиксирует итог в `docs/STATUS.md`: что сделано, что проверено, следующий шаг.
5. Задача считается выполненной **только после проверки пользователем в игре**.

## 6. Конец сессии (обязательно)

1. `docs/STATUS.md`:
   - отметить выполненное (`[x]` — проверено в игре или по логу, `[~]` — сделано, не проверено);
   - дописать новые проверенные API, ID и факты;
   - записать решения в «Журнал решений» (1 строка: дата — решение — причина);
   - добавить новые задачи, найденные по ходу работы, в нужный этап;
   - обновить «Следующая сессия» так, чтобы новый диалог мог начать без этого чата.
2. `docs/ARCHITECTURE.md` — если изменились файлы модуля, данные, крючки, контракт LLM, структура папок или этапы.
3. `CLAUDE.md` — если изменились правила, окружение, пути или способ работы.
4. Запись файлов на ПК (`device_commit_files`): повторный коммит из того же staged-пути может записать СТАРУЮ версию.
   Всегда коммитить из нового уникального пути (например `outputs/rN/имя`) и сверять размер файла через `device_list_dir`.
5. Новые скрипты установки — только в `setup\` с номером `NN_имя.bat/.ps1`; лог — в `setup\logs\NN_имя.log`.
   PowerShell не различает регистр имён: `$f` и `$F` — одна переменная (07.11f: скрипт 13 упал). Перед записью скрипта проверять имена переменных на совпадение без учёта регистра.
   Окно консоли с выделением мышью (QuickEdit, «Выделить» в заголовке) останавливает скрипт на следующем выводе — пользователю: Esc.
6. Вливание в `dev` — только через PR (решение 04.12), по разделу 8: `VERSION` руками не трогать (номер поднимает GitHub).

## 7. Окружение

- ОС: Windows 10 Pro. Ноутбук Acer Aspire A715-42G, Ryzen 5 5500U (6 ядер / 12 потоков), 32 ГБ RAM, NVIDIA RTX 3050 Ti Laptop 4 ГБ VRAM.
- Сервер: L2J Mobius `L2J_Mobius_CT_0_Interlude` (sparse-клон в `L2J_Mobius\`), JDK 27 и Ant 1.10.15 — переносные в `tools\`.
  Сборка: `setup\01_setup.bat`. Рабочий сервер: `server\`. Запуск: `start_server.bat`.
- БД: MariaDB 12.0 (служба, порт 3306), база `l2jmobiusinterlude`, пользователь `l2bot` (права только на эту базу).
  Порт 3306 занят другим сервером баз — MariaDB встаёт на 3307, и серверы падают с `auth_gssapi_client`: `setup\18_db_port.bat` (правит только порт в `URL`
  обоих `Database.ini`; откат `18_db_port_undo.bat`), STATUS «Проверенные факты».
- LLM: llama.cpp b11972 (`llama-server`) с CUDA, `-c 8192 -np 1 -fa on -ctk q8_0 -ctv q8_0` (`llm\start_llm.bat`). Режим размышлений выключен (`/no_think`).
  R4-fix: **две модели** — чат Qwen3-4B целиком на GPU (`:8080`, слои `llm\ngl_4b.txt`, по умолчанию 99), фон (биографии, память, хроника,
  легенды, разбор смертей) Qwen3-8B на CPU (`:8081`, `--device none`, потоки `llm\threads_8b.txt`, по умолчанию 3, `--prio -1` — «ниже среднего»;
  качает `setup\11_llm_8b.bat`). Core 20.11: 4B — 2 потока ЦП (`llm\threads_4b.txt`), `--cache-ram 2048`, обычный приоритет; стратегия идёт на 4B.
  Core 28.11: разбор смертей и воспоминания о разговорах — тоже на 4B (`life.ini` `ChatLaneJobs`), только когда чат свободен, не раньше
  `ChatJobQuietSeconds` (60) после реплики игрока, не чаще `ChatJobsPerMinute` (3), по одному; реплика игрока обрывает (ARCHITECTURE 18zu).
  `start_llm.bat` — запускатель: открывает **два видимых окна** `run_4b.bat` (чат :8080) и `run_8b.bat` (фон :8081), уже занятый порт
  не запускает второй раз, ждёт до 3 мин и пишет `OK`/`NOT READY` по `/health`. Логи моделей: `llm\logs\llm_4b.log`, `llm_8b.log`
  (`--log-file`; Claude читает их сам). `start_server.bat` вызывает запускатель, если порт 8080 свободен. Без файла 8B — только чат,
  фон делит его и прерывается репликой игрока. Адреса и таймауты — `life.ini` (фон 1200 с).
  Ответы модели читаются потоком (SSE) — так реплика игрока обрывает фоновую генерацию (ARCHITECTURE 18a).
  Жизнь ботов (R4, ARCHITECTURE 18): канон мира `kb\world_lore.json` (пишет Claude), на сервере — `data\aibots\life.ini`, `chronicle.json`,
  `memory\<бот>.json` (личность, биография, отношения, память, карьера; создаёт сервер).
  R4-fix: выученные дороги `data\aibots\learned_routes.json` и тупики `route_problems.json` (сервер; редактор карты U4 их показывает и удаляет).
  U4: редактор карты дорог — `http://127.0.0.1:8787/` в браузере на ПК пользователя (`life.ini` `MapPort`), страница `src\aibots\web` → `server\game\data\aibots\map` (setup\09 шаг 7b),
  правки дорог — `data\aibots\route_edits.json` поверх `kb\routes.json` (ARCHITECTURE 18o). Проверка редактора в облаке: харнесс `MapTest` (KB + геодата, `PATHFIND_BUFFERS`; двери в харнессе
  не грузятся — без БД и зон) + Chrome `/usr/bin/google-chrome` через Playwright (`/opt/npm-tools/node_modules/playwright`, `--no-proxy-server`), живые слои — подменёнными ответами `page.route`.
  Чат — агент с инструментами (ARCHITECTURE 16): база знаний `AiKb` из `kb\*.json`, веб-поиск `AiWeb` (DuckDuckGo из Java на ПК пользователя; из облака сайты недоступны).
  Настройки агента: `server\game\data\aibots\agent.ini`, сленг: `synonyms.txt` (создаются сервером при первом старте).
- Клиент: оригинальный Interlude (протокол 746) в `client\`, перенаправление через `hosts` (`setup\03_client`). Окно доски Alt+B увеличивает `setup\13_board_window` (9 чисел BoardWnd в
  `client\system\interface.xdat`, 1000 × 760, проверка смещений, откат `13_board_window_undo`; ARCHITECTURE 18p). Вылет в Forgotten Temple (`Fire.dll` требует отсутствующий
  `nosleep.dll`) лечит `setup\22_client_fire_dll` (убирает этот импорт, бэкап `client\backups\fire_dll`, откат `_undo`, `-Check` — только проверить; ADR-0007).
- У Claude нет терминала на компьютере пользователя: собирать и запускать сервер может только пользователь.
- Сборка в облаке: распаковать исходники ядра из git-паков (см. ниже), `javac --release 21 --enable-preview` против `java/` + `dist/libs/*.jar` (без `*-sources.jar` — иначе javac компилирует их и падает на HikariCP)
  (GameServer.jar собран JDK 27 — class 71, javac 21 его не читает). Логику без игры проверять харнессами (KB на реальных `kb\*.json`, имитация llama-server на :8080).
  Быстрее (Core 18.11): застейджить `server\libs\*.jar` + `src\aibots\*.java`, распаковать GameServer.jar, удалить из него `aibots/`, у всех .class понизить major version
  71 → 65 (байты 6–7; только для проверки компиляции — так собранное не запускать), `javac -proc:none -cp <распакованное>:<остальные libs> src/*.java`.
- Проверка торга и подбора без игры (Фаза 2): `harness/p2/GroupBuffTest` в пакете модуля — `AiBuffs.haggle` (пол/лимит, ≤ 9 реплик), `AiGroup.fitFacts`, `priceOf`, `stance`, триггеры
  (`AiGroup(null)`: `recordKill`, `onFailure`, `struggle(null)` до проверки класса). Компилировать против `build/mod` + ядра, запуск с `-Dstdout.encoding=UTF-8`.
- Проверка путей без игры (Core 06.11b): харнесс в пакете `org.l2jmobius.gameserver.aibots` вызывает `AiPath.request` на парах «откуда → куда» из debug.log («NO WAY from A towards B»)
  по застейдженной геодате (`GeoEngineConfig.GEODATA_PATH`, `PATHFINDING = 2`, `PATHFIND_BUFFERS`) и проверяет, что каждый хоп проходит `canMoveToTarget`. Двери в харнессе не грузятся.
- Проверка обхода агра без игры (Core 06.11e): харнесс `DangerPathTest` в пакете модуля — `AiPath.request` с кругами мобов из debug.log и без них по застейдженной геодате
  (`ServerConfig.DATAPACK_ROOT` — пустая папка, `GeoEngineConfig.GEODATA_PATH`, `PATHFINDING = 2`); считает, сколько кругов пересекает путь и проходит ли каждый хоп `canMoveToTarget`.
- Проверка планировщика и квестов без игры (Core 07.11c): харнесс в пакете модуля грузит `AiData.loadKb()` из `data/aibots/kb` (застейдженные kb\*.json) — `AiRoutes.field` +
  `bestWay(field, zone, adena, soe)` в точках из лога (петля побега у ворот), и `QuestReach`: для каждого шага `quest_plan.json` из точки старта `bestWay(..., Integer.MAX_VALUE)` —
  число недостижимых шагов (07.11c: 75 из 1 118, квестов с таким шагом 23).
- Проверка HTML панели ГМа без игры (Core 07.11f): харнесс `PanelHtmlTest` в пакете модуля строит `AiPanel.inventoryPage` (худший случай: имя 16 знаков, иконки 44, полная сумка; ширины 620 / 950)
  и `AiPanel.finish` длинной страницы, пишет .html; `check_html.py` (в облаке) проверяет правила раздела 4б и длину < 12 270. Предпросмотр — Chrome через Playwright (иконки — квадраты, шрифт приблизительный).
  `interface.xdat` клиента разбирается по схеме xdat_editor ct0 (`github.com/acmi/xdat_editor_schema`, `src/main/groovy/ct0`) — смещения полей до правки сверять разбором до следующего окна.
- Проверка бафов игроку и похода без игры (Core 08.11): харнесс `BuffTalkTest` в пакете модуля — `AiBuffs.buffRequest` / `money` на строках игроков из debug.log (запрос / не запрос,
  кто продаёт, цена); `TripPlanTest` — `AiBrain.planTrip` на снимке сумки и склада из лога (`supplyFromBank`, копилка, `shadowHours`), KB из `data/aibots/kb`.
- Проверка целей крафта без игры (Core 14.11): харнесс `CraftPlanTest` в пакете модуля — `AiCraft.candidates/wish/source/readyCost/smithJobs/chooseSa` на снимках «Warlord 57 в D»,
  «Sorcerer 60», «Paladin со Stormbringer» по реальному kb (`special_abilities.json`, `craft_quests.json`, `class_gear.json`, `trade.json`, `quest_plan.json` в `data/aibots/kb`).
- Проверка Core 15.11 без игры: харнесс `Core1511Test` в пакете модуля — разбор строк игрока (`AiBuffs.buffRequest` / `agrees` / `asksSongs` / `namesConsent` на строках из лога 15.11,
  `AiShots.request`), цены наборов `AiBuffs.setPrice`, `AiBrain.planTrip` / `tripNeed` / `tripUrgent` на снимках (штраф 10 при 300 тыс. на складе, 200 SS C, маг с BSpS и рудой; Core 15.11b — запас руды 500 / 2 000,
  `AiBrain.botPrice`, руда без отдельного похода) по реальному kb.
  Каталог бафов сверяется с датапаком скриптом (id, имя, PARTY-флаг по targetType).
- Проверка Рынка без игры (Core 15.11e): в облаке есть MariaDB — `apt-get update && apt-get install -y mariadb-server`, `mariadb-install-db --datadir=/tmp/mysql`, `mariadbd --user=root --datadir=/tmp/mysql
  --socket=/tmp/mysqld/m.sock --pid-file=/tmp/mysqld/m.pid --port=3307 --skip-grant-tables` (без `--pid-file` падает), схема — все `dist/db_installer/sql/game/*.sql` из git-паков. Игровая папка харнесса: копия
  `dist/game/config` (в `Database.ini` URL `jdbc:mysql://127.0.0.1:3307/l2test`), `data/stats`, `data/xsd`, `data/*.xml`; запуск из неё. Харнесс `BazaarTest` (пакет модуля): `ConfigLoader.init()`,
  `DatabaseFactory.init()`, `ThreadPool.init()`, `IdManager`, `SkillTreeData`, `SkillData`, `ItemData`, `OptionData`, `ClassListData`, `ExperienceData`, `PlayerTemplateData`, `CharInfoTable`; персонажи —
  `Player.create(...)` (строка в БД), онлайн — `World.addObject` + `setOnlineStatus(true, false)`, оффлайн — `flush`, `World.removeObject`, `getInventory/getWarehouse().deleteMe()`; страницы доски —
  `AiBazaarBoard.CAPTURE` (ThreadLocal) вместо отправки клиенту + проверка правил 4б. Core 15.11g: `BoardTest` — все страницы на 950 и 620 (длина < 12 000, глубина ≤ 2, нет пустых td / bgcolor /
  `<a`, у кнопок value, текстуры есть в `L2UI_CH3` / `l2ui` (списки имён из .utx), сумма ширин td ≤ ширины таблицы), стресс (10 продавцов, 10 лотов, лот из 8 вещей с бартером); предпросмотр —
  конвертер L2-HTML → HTML (кнопки, поля, иконки-плашки) + Playwright; `GearMarketTest` — удержание выросшего шмота для Рынка (`sortBag`, `holdForMarket`). Клиент Interlude: `<table bgcolor>` любого
  цвета = светлая полупрозрачная заливка — в доске не использовать. `PetTest`: хэндлеры эффектов — `javac` датапака `scripts/handlers/EffectMasterHandler.java` + `handlers/skill/effects/*.java`
  в отдельную папку и `handlers.EffectMasterHandler.main(null)` до `SkillData` (иначе у скиллов нет эффектов).
- Проверка Core 15.11c без игры (наборы бафов по профессии на настоящих скиллах): харнесс `Core1511cTest` в пакете модуля. Нужен датапак из git-паков: `dist/game/data/stats` целиком,
  `*.xml` корня `dist/game/data` и `dist/game/data/xsd`; запуск из папки `dist/game` (чтение XML идёт от `.`), до загрузки — `PlayerConfig.BUFFS_MAX_AMOUNT = 20`, `DANCES_MAX_AMOUNT = 12`,
  `PLAYER_MAXIMUM_LEVEL = 81`, `ThreadPool.init()`, затем `ExperienceData`, `PlayerTemplateData`, `SkillData`. Игрок без БД — приватный конструктор `Player(int, PlayerTemplate, String,
  PlayerAppearance)` через reflection + поле `_accessLevel = new AccessLevel()` (иначе замена эффекта лезет в `CharInfoTable`); скиллы — `addSkill(skill, false)`, эффекты — `Skill#applyEffects`,
  «старение» бафа — `BuffInfo#setAbnormalTime`; руда/предметы в сумку без БД — `ItemData.getInstance()`, `new Item(id, itemId)` + `setCount`, защищённый `ItemContainer#addItem(Item)` через reflection. Ошибки БД ContactList/BlockList в логе — норма. `main` оборачивать в try → `System.exit` (иначе потоки ThreadPool держат JVM). Ядро для сборки модуля в облаке: `javac` всего `java/` один раз в папку классов (~1 мин), модуль — против неё (5 с).
- Проверка движения без игры: в облаке `GeoSim` (тест-харнесс вне модуля) гоняет `AiMove.planHop` по реальной геодате
  (застейджить нужные `server\game\data\geodata\X_Y.l2j`, регион = (x>>15)+20 _ (y>>15)+18) и симулирует ходьбу ядра.
- Исходники ядра (`java\org\l2jmobius\gameserver\...`) глубже 7 папок и не стейджатся напрямую. Читать их так: застейджить
  `L2J_Mobius\.git\objects\pack\*` и `refs\heads\master`, в облаке `git init` → скопировать паки → `git update-ref` → `git checkout`
  нужного пути во временную папку. Это тот же коммит, что собран (`a4c31517`). История неполная (`git log`/`update-ref` на родителя падают) — работает
  `git --work-tree=<папка> checkout a4c31517 -- L2J_Mobius_CT_0_Interlude/java L2J_Mobius_CT_0_Interlude/dist/libs`.
- База знаний: `kb\*.json` генерирует Claude в облаке, по порядку: `build_kb.py --src <datapack.zip> --out kb` → `kb_client.py --client client --kb kb --out kb`
  (справка и .dat клиента; застейджить `client\l2text\**` и `client\system\*-e.dat`) → `kb_glossary.py --src kb\tools\glossary_src.txt --kb kb --out kb` →
  `kb_guides.py --profiles kb\tools\class_profiles.txt --kb kb --out kb`. Сленг и профили классов правятся только в этих двух .txt. См. ARCHITECTURE 10, 10a.
- Дороги `kb\routes.json` (ARCHITECTURE 17a, ~40 мин в облаке на 2 ядрах): застейджить всю геодату `server\game\data\geodata\*.l2j` (139 файлов, ~600 МБ,
  3 вызова по ≤47 файлов) → `kb_routes.py prepare --kb kb --datapack kb\source\datapack.zip --out work` → `javac` `kb\tools\routegen\RouteGen.java`
  против собранного ядра → `java -Xmx5g --enable-preview -cp <ядро>:. RouteGen <geodata> work\nodes.txt work\pairs.txt work\edges.txt 2 work\water.txt` →
  `kb_routes.py assemble --kb kb --work work --out kb`. Пересобирать при смене геодаты, `hunting_zones.json` или `travel.json`.
- Телепорты `kb\teleports.json` (R5-W, ARCHITECTURE 17c): `python kb\tools\kb_teleports.py --datapack kb\source\datapack.zip --kb kb --out kb` (нужны npcs.json, travel.json).
  Затем цены (Core 07.11b: города 0, остальное 1000): `python kb\tools\teleport_fees.py` — переписывает `kb\teleports.json`, `kb\travel.json` и кладёт изменённые файлы телепортистов
  в `src\datapack\teleporters\**` (ставит `setup\10`). Агрессия мобов в KB — как в ядре: нет `isAggressive` = агрессивный, нужен `aggroRange` > 0 (`kb_load.py`).
  Навыки `kb\actions.json` (R5-S, 18e) пишет Claude руками: действие должно быть в `AiGoals.Action`, иначе карточка не грузится.
- План шмота по классу `kb\class_gear.json` (Core 07.11, ARCHITECTURE 18l): `python kb\tools\kb_class_gear.py --kb kb --out kb --datapack kb\source\datapack.zip` (07.11d: купоны и их вещи, 18n) — после `gen_economy.py` (переписывает gear.json:
  убирает вещи петов/мобов, добавляет статы). Таблица ролей и сетов — в самом скрипте (правит Claude). Цены проф — `life.ini` `ProfessionFee1/2/3` (игроки) и `BotProfessionFee1/2/3` (боты), без пересборки, `//aibot reload`.
- Кузнец и ресурсные квесты (Core 14.11, ARCHITECTURE 18r): `python kb\tools\gen_sa.py <datapack> kb` → `kb\special_abilities.json` (SA мультиселлов 1005 / Маммона, распечатка 1002,
  кристаллы душ с ценой ГМ-шопа); `python kb\tools\kb_craft_quests.py <datapack> kb` → `kb\craft_quests.json` (награды 631 / 627 / 640 / 647 из скриптов). `gen_gmshop.py` и `gen_economy.py`
  импортируют `gen_sa.py` (страницы «Soul Crystals» 9100402 и «Crystals D/C/B» 9100403, те же цены в `supplies.json`). Полный `gen_economy.py` перезаписывает gear.json/travel.json — после него
  обязательно `kb_class_gear.py` и `teleport_fees.py`; для одной правки цен брать из его вывода только `supplies.json`.
- Прохождения l2db.ru `kb\l2db_quests.json` (R5-K, 10b): только на ПК пользователя — `setup\12_l2db_import.bat` (Python 3, кэш страниц в `kb\source\l2db`).
- План квестов `kb\quest_plan.json` (R3, ARCHITECTURE 17b; 07.11c `NOT_FOR_BOTS`, 07.11d `probe`): `python kb\tools\kb_quest_plan.py --kb kb --src kb\source\datapack.zip --out kb`
  (нужны quests.json, quest_journal.json, npcs.json, items.json). Пересобирать после пересборки KB или клиента.
- Метрика релиза: `python kb\tools\scorecard.py --log server\game\log\aibots\debug.log --kb kb` (застейджить debug.log и kb\npcs.json); цифры — в STATUS.
- Проверка Core 16.11 без игры: харнесс `Core1611Test` в пакете модуля (KB из `data/aibots/kb`): `AiBrain.tripNeed / tripUrgent / planTrip` суммонера (кристаллы 2 000 за 0), `AiBrain.use` / `cheapGood` по всему
  trade.json и gear.json (ни одна часть / рецепт / A+ не SELL), `AiQuestPlan.Step.pickFor` (#105), `AiCoach.noteDeadly / deadlyLevel`. Достижимость квестов — харнесс `QuestReach2`: для каждого шага
  `AiRoutes.bestWay(field, zone, Integer.MAX_VALUE, SoE в ближайший город)` от прошлого места; правки дорог — застейджить `server\game\data\aibots\route_edits.json` в `data/aibots/` папки запуска.
- Проверка Core 16.11e без игры: харнесс `Core1611eTest` в пакете модуля — `AiBuffs.moneyWord` / `debtChoice` / `money` на строках игрока из лога 15.11 23:20–23:24, `fitIndices` / `sharePrice`
  (набор на сумму), долги `owe` / `settle` / `botsGone` с файлом `data/aibots/debts.json` в папке запуска (сброс статики `DEBTS` / `_debtsLoaded` рефлексией = перезапуск), арифметика
  `PlayerDeal` (`earnedNow`, `askRefund`, `refundOrFinish`, `noMoney`; `new AiBuffs(null)`, `buffs.new PlayerDeal(...)`) и запись долга в `close()` с настоящим `new AiBot("Orard")` —
  `AiBot.findPlayer` → `World.getPlayer(String)` → CharInfoTable: нужна БД. Хватает MariaDB (как Core 15.11e) с одной таблицей из `dist/db_installer/sql/game/characters.sql`;
  config — `dist/game/config` из git-паков (`git --work-tree=... checkout a4c31517 -- L2J_Mobius_CT_0_Interlude/dist/game/config ...`), URL в Database.ini на 127.0.0.1:3307/l2test;
  в харнессе `ConfigLoader.init()` + `DatabaseFactory.init()`. Classpath — абсолютные пути к `dist/libs/*.jar` (запуск из папки харнесса).
- Дороги на живом сервере (U4): встроенный браузер Claude на ПК пользователя → `http://127.0.0.1:8787/`, `fetch` POST с заголовком `X-AiMap: 1`: `/api/fix` {a, b} (путь AiPath ≤ 14 000),
  `/api/check` {pts}, `/api/edits/add` {type: road, pts, note}, `/api/plan` {a, b, level, adena} — правки применяются сразу, без пересборки.
- Проверка плана осады без игры (Core 26.11): харнесс `tools\siege_plan_test\SiegePlanTest.java` (пакет модуля) — `AiSiegePlan.geometry / gatesOn / sealSpot /
  outline` и `AiPath.requestPlan` на всех 9 замках: Doors.xml и `zones/castle_siege.xml`, `castle_hq.xml` из `kb\source\datapack.zip`, геодата регионов 19_21, 20_16,
  20_22, 20_23, 22_13, 22_18, 22_19, 23_22, 23_25, 24_16, 24_17, 24_18 (`GeoEngineConfig.GEODATA_PATH`, `PATHFINDING = 2`, `PATHFIND_BUFFERS`,
  `ServerConfig.DATAPACK_ROOT` — пустая папка: дверей нет, закрытые двери — avoid-точки по контуру). Ядро + модуль одной командой javac (~16 с).
- Проверка целей крафта и лаборатории без игры (Core 26.11b): харнесс `tools\craftlab_test\CraftLabTest.java` (пакет модуля) — `AiCraft.craftGrade / setGrade / chosenSet /
  candidates / stock / wish` и журнал на снимках (NUKER 56 в C, 61 с недособранным B, 61 в B, HEALER 61, 69 / 70 копилка, 76 с половиной A, 76 в A, 65 в сете 2,
  все 8 ролей), имена лаборатории, лучник без стрел (бесплатные стрелы). KB — `data/aibots/kb` (застейджить kb\*.json), мультиселлы Маммона — `data/multisell` (`git checkout` датапака
  `dist/game/data/multisell` из паков: 311262504 / 311262506 / 311262507). Запуск из папки с `data/`. 26.11: ALL OK, 42 проверки.
- Проверка банок маны без игры (Core 27.11f): харнесс `tools\mana_test\Core2711fTest.java` (пакет модуля) — `AiBrain.planTrip / tripNeed / tripUrgent / gmBotPrice /
  manaSiegeStock / use` на снимках (богатый маг 5 банок, 20, 500, 100 тыс. наличных, 0 наличных и 50 кк в банке) по реальному kb (`data/aibots/kb`), модуль —
  против распакованного GameServer.jar (major 71 → 65). 27.11: ALL OK, 18.
- Проверка петли ворот и машин без игры (Core 27.11h): `tools\siege_hinge_test\HingeGeoTest.java` (аргумент — путь к `19_21.l2j`; читает регион классом
  ядра `Region`, LITTLE_ENDIAN) и `MachineSpreadTest.java` (аргумент — папка с `19_21.l2j`, ставится в `GeoEngineConfig.GEODATA_PATH`). 27.11: ALL OK 10 / 8; Core 27.11i — `MachineSpreadTest` ALL OK 11 (+ гном ворот после падения внешних).
- Проверка сумки, заточки и аугмента без игры (Core 28.11b): харнесс `tools\enchant_test\BagEnchantTest.java` (пакет модуля). Датапак из git-паков: `dist/game/data/stats`
  целиком, `*.xml` корня `dist/game/data`, `dist/game/config` + `Player.ini` пользователя (настройки аугмента); запуск из `dist/game`, в харнессе `PlayerConfig.load()`,
  `ServerConfig.DATAPACK_ROOT = new File(".")`, `ThreadPool.init()`, затем ItemData, SkillData, EnchantItemGroupsData, EnchantItemData, OptionData, AugmentationData. Модуль и
  распакованный GameServer.jar с major 71 → 65 **запускаются** на JDK 21 (`--enable-preview`) — для харнессов без БД этого хватает. Предметы — `new Item(objId, itemId)` +
  `setItemLocation(INVENTORY, 0, false)`; `AiBag.Context` — напрямую (Player = null). 28.11: ALL OK, 58.
- Проверка пати до 9, вражды народов и профессии без игры (Core 03.12b): харнесс `tools\party_prof_test\PartyProfTest.java` (пакет модуля) — `AiGroup.fitFacts`,
  `AiChronicle.feud / FEUD_REFUSAL / FEUD_RULE`, `AiQuest.PROF_QUEST_BEFORE`, `AiHunt.PROF_LATE_LEVELS`, `AiBrain.professionFund`. 03.12: ALL OK, 20.
- Проверка правил 04.12 без игры: харнесс `tools\feud_test\FeudTest.java` (пакет модуля) — раунды и конец вражды (`AiFeud`), сбор своих (`AiFeudMuster`), проклятое
  оружие (`AiCursed`), стража и сброс кармы (`AiKarma`), возврат и место смерти (`AiPkDrop`), бег и «добить или бежать» (`AiHunt`). Классы модуля и ядра в classpath. 04.12: ALL OK, 86.
- Проверка «сначала бьющие» без игры (Core 04.12b): харнесс `tools\press_test\PressTest.java` (пакет модуля) — `AiHunt.choosePress` (лидер, одиночка, член пати, ряды),
  `AiHunt.pressStuck`, числа квиза; запуск как у `FeudTest`. 04.12: ALL OK, 22. Крючки ядра проверять так: застейджить `L2J_Mobius\.git\objects\pack\*`, достать
  исходник коммита a4c31517, наложить регэксп шага 09 (в Python `${1}` → `\g<1>`) и собрать файл вместе с модулем против GameServer.jar (71 → 65).
- Клиент без игры (04.12b): `client\system\engine.dll` — экспорты (`pefile`) и код (`capstone`, x86-32) для разбора вылетов по «History» клиента; пакеты `*.u`
  (`Lineage2Ver111`) — XOR 0xAC после 28 байт заголовка, имена классов видны строками.
- Проверка правил PvP, красных и дропа с ПК без игры (Core 03.12): харнесс `tools\pvp_karma_test\PvpKarmaTest.java` (пакет модуля) — `AiCombat.losing / white`,
  `AiKarma.washLevel / washZone / spare`, `AiPkDrop.returns / expired`, числа квиза 03.12. Классы модуля и ядра в classpath (как `ConflictTest`). 03.12: ALL OK, 43.
- Проверка правил конфликта без игры (Core 30.11): харнесс `tools\conflict_test\ConflictTest.java` (пакет модуля) — `AiConflict.Track` на своих часах (2 смерти за 30 мин,
  20 мин вражды, тишина 30 мин, перемирие 60 мин), `AiConflict.free(уровень, грейд оружия)`, `superior`, числа квиза; без БД, KB и датапака — хватает классов модуля.
  Запуск: `javac -d <out> -cp <классы модуля>;L2J_Mobius\build\bin tools\conflict_test\ConflictTest.java`, `java -cp <out>;<то же> ...aibots.ConflictTest`. 30.11: ALL OK, 38.
- Проверка скриптов установки без их запуска (01.12): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\SetupFilesTest.ps1` — функции `Read-L2Text`
  (`setup\00_wizard.ps1`, до 02.12 — `20_wizard`; чтение файла, в который пишут) и `Update-L2HostsFile` (`setup\03_client.ps1`, правка hosts байтами) берутся из скриптов разбором (функция должна
  объявлять параметры через `param()`) и гоняются на временных файлах; настоящий hosts не трогается. 01.12: ALL OK, 19. Вечер 01.12: + `Get-L2DbUrl`
  (`setup\05_admin.ps1`, адрес базы только из строки `URL =`, как у шагов 02, 18 и мастера) на выдуманном тексте конфига — ALL OK, 24. 02.12: + `Sync-L2BotSources`
  (`setup\09_build_bots.ps1`, шаг 2 — зеркало папки модуля в дереве ядра: лишние `.java` удаляются, сбой копирования — остановка) на временных папках — ALL OK, 43.
  02.12 (пакет И1, ADR-0013): + разбор всех `catch` в `setup\[0-9]*.ps1` в обе стороны (`SETUP NN … FAILED` → последний оператор `exit 1`; `exit 1` →
  строка итога, у 23 — через `$Tag`), строки итога 14–16 и
  проверка кода Ant шага 01; все `.bat` шагов (сразу после запуска — `if errorlevel 1` с FAILED и именем лога, FINISHED только в `else`, ASCII / CRLF, без
  скобок в `echo` внутри блоков); шаги 06 и 12 настоящими запусками копий во временном корне (12 — с заглушкой `l2db_import.py`, нужен Python 3,
  иначе `SKIPPED`; и «загрузчик упал до записи json» — старый json на сервер не идёт) — ALL OK, 225.
  03.12 (защита шага 02, ADR-0015): + функции `setup\02_database.ps1` на временных файлах (состояние базы, решение `-Reimport`, проверка
  `Database.ini` на запись — права NTFS и чужая блокировка, метка), порядок операторов и проводка решений разбором AST, блоки шага на
  временных папках, секреты не в выводе, файл пароля root не на диске во время вопроса и заливки; у каждой проверки — порча — ALL OK, 361.
- Проверка обновления из git без его запуска (02.12, ADR-0010): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\UpdateTest.ps1` — шаг
  `setup\23_update.ps1` + движок `23_update_tree.ps1` настоящими запусками на временных git-репо (bare «основной репо», `-RepoUrl`, `-SkipBuild`; запущенный сервер —
  подменой `Get-CimInstance`, занятый jar — `FileShare.None`): ветка `main` / `stage` / `dev`, ZIP → git-копия, снимок и возврат, столкновения «файл ↔ папка», занятые
  файлы, обрывы (`die` по строке лога), откат, замки 09 / 23, статическая проверка (нет `checkout` / `reset` / `-f` / `--hard`). Детерминированно: обёртка шага подменяет
  `Start-Sleep` и `Add-Content` (действие по строке лога: `release`, `hold:`, `write:`, `die`), «как было» — хэш дерева. Нужен git. 02.12: ALL OK, 171.
  03.12 (ADR-0020): + «не правки» — ZIP цели поверх git-копии, только концы строк, откат git / ZIP с CRLF, «вечное M» (`.gitattributes` + CRLF-блоб) после переключения;
  остаются правками — настоящая правка рядом, правка в индексе, смена режима, ссылка, двоичный файл, удалённый файл цели; файл > 256 МБ без нормализации (лимит
  параметром) — ALL OK, 214.
  `tools\setup_test\UpdateWizardTest.ps1` — функции мастера `setup\00_wizard.ps1` + `00_wizard_steps.ps1` (до 02.12 — один `20_wizard.ps1`) разбором, копии
  `Invoke-L2Git` и функций замка, тексты ru = en, `.bat` блоком в скобках, ASCII шагов, совпадения имён через подключение точкой: ALL OK, 91.
  03.12 (ADR-0016, ADR-0017): + запись сборки `setup\09_build_record.ps1` на временных проектах (случай ZIP: время старше, другое содержимое), шаги 4 / 6 / 7
  на поддельных состояниях, состояние `Fire.dll` с мемо, запуск `00_wizard.ps1 -SmokeTest` (каждая кнопка видна на двух размерах окна; порча — полоса 42 px) — ALL OK, 162.
  03.12 (ADR-0018): + текущая ветка — текст состояния шага 8 и заголовки на поддельных состояниях, худший набор кнопок вызовом; `-SmokeTest` меряет тексты
  списка и заголовки шагов (шаг 8 — поддельные состояния с кодом `stage`); порчи — колонки 170 / 168, окно 860 × 560, заголовок всегда с «сейчас» — ALL OK, 203.
- Проверка номера версии (04.12, ADR-0025): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\VersionTest.ps1` — функции
  `setup\00_version.ps1` разбором (номер, сравнение четвёркой, следующий номер, номер из коммита) с порчами; помощник GitHub `tools\version_bump.ps1`
  настоящими запусками на временных git-репо (bare «origin»): первый номер, `.2`, следующий день, номер до push выше нынешнего, битый номер,
  «уже под подъёмом», отказ push (серверный крючок) и повтор, сухой прогон; действие `.github\workflows\version.yml` — по тексту с порчами;
  проект — ветка не меняет `VERSION`. Не зависит от концов строк — ALL OK, 99.
- Проверка защиты настроек пользователя без игры (02.12, ADR-0011): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\RulesKeepTest.ps1` — функции
  `setup\10_rules_keep.ps1` на временных файлах и настоящий шаг 10 (с шагом 14) на временных проектах (образцы ini — ключи разбором AST шага): x5 оставлен, смена
  значения проектом, первый запуск без памяти (свидетель — копия ядра), `life.ini`, `SkillDurationList`, правки оверлея / kb — копия в `user_edits`, правка ивентов
  оставлена, откат 14, `-ResetRules`, значения `life.ini` = `AiLife.DEFAULT_CONFIG`. Цепочка 09 → 10 — настоящий 09 с подменой Ant (готовый zip с фиктивными jar). 02.12: ALL OK, 136. 03.12: + запись сборки
  `server\setup_state\bots_built.txt` после удачного 09, нет её после неудачного, порядок «удалить — записать» разбором AST — ALL OK, 147.
- Проверка шага 22 без игры (01.12): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\client_fire_test\ClientFireTest.ps1 [-FireDll <client>\system\Fire.dll]` —
  функции PE разбором (параметры через `param()`; с 03.12 — из общего `setup\22_client_fire_pe.ps1`, его подключают шаг 22 и мастер), отказы, сквозной прогон шага на
  временной копии клиента (`-ClientDir`, `-LogFile`), загрузка `Fire.dll` в 32-битном PowerShell (`SysWOW64`, `LoadLibraryEx`: оригинал — 126, после шага — загружен).
  Настоящий клиент только читается; пропуск 32-битной проверки — код 2. 01.12: ALL OK, 47. 03.12 (ADR-0017): + `Get-L2FireState` во всех состояниях = `-Check` настоящего
  шага, шаг без общего файла — ALL OK, 62.
- Проверка ожидания окна NPC без игры (Core 01.12): харнесс `tools\signs_test\SignsWindowTest.java` (пакет модуля) — `AiSigns.windowStep` (клик → ожидание окна до 6 с →
  второй клик → отказ) и конструкторы `AiSigns.Stop`; без БД, KB и датапака. Запуск как у `ConflictTest`: `javac -d <out> -cp <классы модуля>;L2J_Mobius\build\bin
  tools\signs_test\SignsWindowTest.java`, `java -cp <out>;<то же> ...aibots.SignsWindowTest`. 01.12: ALL OK, 16. Окно NPC со скриптом first-talk приходит боту из другого
  потока (`NpcClick` → `notifyEventAsync`): нажимать кнопку в тике клика нельзя — ждать `AiAct.dialogSince` (STATUS «Core 01.12»). Core 01.12b — тот же харнесс проверяет и
  `AiSignsDungeon` (`dungeonFit`, места подземелья, `outingEnd` / `endOf`, `prepStep`, путь красного имени мимо города): ALL OK, 69. Classpath: классы модуля раньше
  `L2J_Mobius\build\bin` (иначе старые `AiHunt` / `AiBag` из сборки перекрывают новые).
- Проверка ячеек сумки без игры (Core 01.12c): харнесс `tools\bag_test\BagRoomTest.java` (пакет модуля) — `AiBag.newSlots / roomFor / roomToTake / mustUnload / unloadNow /
  mayHold / unloadTo` на числах (стак в сумке, новый стак, нестакаемое; 199 / 250 / 300 из 250; склад полон / нет; трата в походе); без БД, KB и датапака, запуск как у
  `ConflictTest`. 01.12: ALL OK, 70. Ядро роняет новый стак под ноги при стаках > лимита (`Player#addItem`, `AutoLootSlotLimit = True`) — ARCHITECTURE 18zv «Core 01.12c».
- Проверка замера эффектов без игры (Core 02.12): харнесс `tools\effect_watch_test\EffectWatchTest.java` (пакет модуля) — чистые `AiBuffs.stripped` /
  `newMobDebuffs` на снимках `AiBuffs.Fx` (истёк сам / снят / тоггл / замена тем же слотом / дебаф моба и игрока); без БД, KB и датапака, запуск как у `ConflictTest`.
  02.12: ALL OK, 28.
- Проверка цепочки ресурсов и бижи без игры (Core 06.12c): харнесс `tools\craft_chain_test\CraftChainTest.java` (пакет модуля) — `AiCraftChain.expand / make / afterCrafts /
  crafts / tripBudget / readyCost / unitCost / source / surplus`, `AiCraft.jewelTarget / candidates / wish`, эпики в `AiBrain.score`, `AiSignsTrade.sealedOf` S-бижи. KB — `data\aibots\kb`,
  мультиселлы Маммоны — `data\multisell` папки запуска (обе есть в `server\game` — запуск оттуда); модуль — против `server\libs\*` (JDK 27). 06.12: ALL OK, 100.
  Разлом между мирами (Core 06.12c, временно): `tools\rift_test\RiftTest.java` — короб и зал, команды входа как их режет `AiAct.choose`, id NPC; без БД и KB. 06.12: ALL OK, 99.
- Проверка обменов на Рынке с настоящей БД (Core 16.11d): харнесс `Core1611dTest` в пакете модуля. MariaDB как в Core 15.11e (порт 3307, `--skip-grant-tables`, база `l2test`); `git archive` по
  частичным пакам падает (нет объектов чужих хроник) — нужные поддеревья (`dist/db_installer/sql/game`, `dist/game/config`, `dist/game/data/stats`, `data/xsd`, `data/*.xml`) достаются
  `git ls-tree -r HEAD <путь>` + `git cat-file blob`; в `config/Database.ini` URL на 127.0.0.1:3307/l2test; KB — `data/aibots/kb`; запуск из `dist/game`. Персонажи — `Player.create` +
  `World.addObject` + `setOnlineStatus(true, false)`; вещи — `getInventory()/getWarehouse().addItem(ItemProcessType.NONE, ...)`. Проверяет: offer / acceptOffer / declineOffer (вещи в обе стороны,
  суммы предметов до и после равны, заточка сохраняется, свитки по id), пустое предложение, поштучный лот, `AiBazaarBot.compose`, страницы Alt+B с предложениями (правила 4б, 620 и 950),
  квесты на рецепты в KB (craft_quests 358 / 617 / 619 / 623, план 617 / 619).
- Проверка Core 07.12b без игры: `tools\mana_rest_test\ManaRestTest.java` (запуск из `server\game`; `AiMana.hand / out / rested / step / mustFight / rechargeTarget`,
  линия банок маны — ALL OK, 82), `tools\pet_buffs_test\PetBuffsTest.java` (из `server\game`; тип саммона, основной призыв, проверка до отзыва бойца, выбор бафа из
  пары, машина смены на поддельных фазах, заряды — ALL OK, 106; живой Player и шаблоны NPC не грузятся), `powershell -NoProfile -ExecutionPolicy Bypass -File
  tools\setup_test\RatesTest.ps1` (итоговые рейты шага 16 разбором AST, текст шага 10 — ALL OK, 60). Java в PowerShell запускать через `cmd /c`: аргумент
  `-Dstdout.encoding=UTF-8` при прямом вызове уезжает в имя класса.
- Проверка Core 07.12 без игры: `tools\supply_test\SupplyTest.java` (запуск из `server\game` — KB; банки HP одной линией, замена, пауза 2 ч, обмен 10–30 % — ALL OK, 147), `tools\trip_seller_test\TripSellerTest.java` (`AiTrip.sellerTown`, `flightItems` — ALL OK, 19), `tools\world_health_test\WorldHealthTest.java` (запуск из ПУСТОЙ папки — пишет `data\aibots`; пороги «больного мира», настоящий дедлок двух потоков, `AiBotManager.coreStopping` на классе `Shutdown` из `server\libs`, хранилище спорных — ALL OK, 74). Компилировать только JDK 27 (`tools\jdk-27+35`; в `tools` есть и более старый JDK — им `GameServer.jar` не читается). Крючки без сборки ядра: блок шага 09 (`Apply-Hook` + строки H16a / H18) выполнить на копиях файлов из `git -C L2J_Mobius show HEAD:<путь>` и собрать их против `server\libs\*`.

## 8. Версии и концы строк (обязательно; 04.12, ADR-0024, ADR-0025)

Правила для каждого, кто вливает в `dev`, — человека и агента; работают и без терминала у агента: номер поднимает GitHub. Ветки: работа → `dev` →
`stage` → `main`. **В `dev` — только через PR** (решение 04.12, для всех): работа в своей ветке, PR, слияние кнопкой на GitHub; прямой push в
`dev` не делать.

1. **`VERSION`** в корне — номер выпуска `ГГГГ.ММ.ДД` или `ГГГГ.ММ.ДД.N` (N ≥ 2). **Поднимает его сам GitHub**: действие
   `.github\workflows\version.yml` после каждого push в `dev` — прямого или слиянием PR — коммитит следующий номер (`version: <номер>`, автор
   `github-actions[bot]`): сегодня по UTC, если сегодня позже даты номера, иначе та же дата со следующим `.N`. Людям и агентам `VERSION` **не
   создавать, не править и не набирать при слиянии**, помощник `tools\version_bump.ps1` локально не запускать — он для GitHub. Пока файла нет,
   его создаст первый push в `dev`.
2. После каждого вливания в `dev` там появляется служебный коммит номера. Перед PR влить свежий `dev` в свою ветку (`git pull origin dev`) —
   `VERSION` не конфликтует, его меняет только GitHub; `--force` в `dev` — никогда (его запрещает правило ветки). Свежий ZIP `dev` для проверки качать, когда последним коммитом `dev`
   стал `version: …` от `github-actions[bot]` (около 1–2 мин после вливания; у самого служебного коммита проверок нет), иначе в архиве прежний
   номер. Серый «cancelled» у запуска `version` — норма (несколько push подряд, номер поднял следующий запуск). Действие упало (красный крестик
   у коммита в `dev`) — сказать пользователю; номер чинит перезапуск (Actions → Re-run jobs), а не правка руками; исключение — в логе «fix it by
   hand» (в `dev` битый `VERSION`, его правили руками): номер ставит владелец по указанию лога.
3. Конфликт в `VERSION` при слиянии (бывает, только если номер правили руками) — взять сторону `dev`.
4. `main` и `stage` правятся **только через `dev`** — никаких фиксов мимо `dev`. Выпуск `dev` → `stage` / `main` номер не меняет.
5. **Концы строк** задаёт `.gitattributes`: в репо LF, на диске и в ZIP — CRLF (`* text=auto eol=crlf`, бинарные — `binary`). Не править
   `.gitattributes` и `core.autocrlf` без решения владельца. Скрипт, харнесс или генератор не должен зависеть от концов строк файла: читать
   текст и приводить к одному виду (`-replace '\r?\n', "`r`n"`) или искать `\r?\n`. `sed -i` по файлам проекта не использовать.
6. Номер формата внутри файлов `data\aibots` и `kb` (ADR-0025 п. 3) вводится этапами; пока его нет в коде — правила для него нет. С этапа 1
   изменение устройства файла без нового номера ловит обязательная проверка PR на GitHub по слепку устройства: с красной проверкой PR не
   вливается (правило ветки «только через PR» включает владелец репо).
