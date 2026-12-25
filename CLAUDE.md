# CLAUDE.md — L2 Interlude AI Bots

Проект: живые ИИ-боты (10–15 шт.) для оффлайн-сервера Lineage 2 Interlude.
Боты — настоящие персонажи (объекты `Player`), играют по правилам сервера с 1 уровня.
Никаких выдач предметов/опыта/адены (три исключения: уровень и профессии спутника игрока на службе — квиз 09.12, ADR-0036; «силы
рассказчика» по слову хозяина в режиме сил — ADR-0037; комплект и расходники спутницы Claude на службе — слово владельца 20.12,
ADR-0089; все — раздел 2 п. 3). Чат и «характер» — локальная LLM.

Общение с пользователем — на русском. Код, идентификаторы и комментарии в коде — на английском.

---

## 1. Порядок старта КАЖДОЙ сессии (обязательно)

0. Один диалог = одна задача из `docs/STATUS.md` (номер вида `0.5`, `1.2`). Контекст прошлых диалогов недоступен —
   источник правды только файлы проекта. Если пользователь не назвал задачу — взять первую невыполненную из STATUS.
0а. Claude Code в VS Code: нет `.claude\rules\litany.md` и `.claude\litany-install.json`, есть `setup\litany\MANIFEST.json` — до задачи
   предложить поставить слой правил (раздел 7, «11.12 (ADR-0029, дополнение)»: что поставится, команда, итог). Отказ — до конца сессии не повторять.
0б. Участник (23.12, ADR-0102): `git config --local --get l2sp.role` отвечает `participant` либо пользователь говорит, что он новый
   участник, — действует раздел 9 (первая сессия — его п. 1). Ключа нет — машина автора или владельца копии, всё как раньше.
1. Прочитать `docs/STATUS.md` — текущий этап, задача, проверенные API, решения. Записи старше 14 дней — в архиве `docs/status/ГГГГ-ММ.md`
   (21.12, ADR-0099): раздел, названный в правилах (`STATUS «…»`), которого нет в `STATUS.md`, искать там.
2. Найти в оглавлении `docs/ARCHITECTURE.md` раздел(ы), относящиеся к задаче, и прочитать только их файлы `docs/architecture/<номер>-*.md`
   (21.12, ADR-0098); где назван файл модуля — `docs/dev/module-index.md` (поиск по имени файла).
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
   `AiMap.java` (U4: редактор карты — веб-сервер только на 127.0.0.1, читает мир: ботов, игроков, NPC, двери, геодату; телепорт ГМа), `AiMapTiles.java` (U4: тайлы из геодаты) и
   `AiMapZones.java` (11.12, ADR-0048: данные слоёв карты — `kb\zone_names.json` строкой и полигоны мирных зон из ZoneManager, кэш навсегда) — тело, ядро разрешено.
   `AiMapRank.java` (24.12, ADR-0105, ARCHITECTURE 18zzzq: страница «Рейтинг» `rank.html` — персонажи из базы и мира, кланы, история по дням
   `rank_history.jsonl`) — тело, ядро разрешено, только чтение: мир, базу и ботов не меняет; роль по классу — только `AiMapRank.role`. Проверка без
   игры — `tools\rank_test\run.ps1` (24.12: RANK TEST ALL OK (413)). Вещи персонажа и склад клана — `/api/rank/items` (ADR-0110), тоже только чтение.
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
   24.12 (ADR-0108): смерть от врага по взаимному вару перемирия не даёт — только уход с места (`warDeath`), правила — абзац «Охота, ходьба, спойл и состав ботов» ниже.
   Core 03.12: `AiKarma.java` (жизнь красного: уровень и зона отмыва, «не в город», банки / заряды приносят свои через `AiMeet.startBring`) — логика, ядро не вызывает:
   геттеры Player, `World.getPlayer`; `AiPkDrop.java` (дроп со смерти игрока: учёт, 30 мин на земле, кто поднимает и кому возвращает) — тело, ядро разрешено (`World`,
   `Item` — `setDropTime` / `decayMe` / `_dropperObjectId` рефлексией, инвентарь, `ThreadPool`). ARCHITECTURE 18zx.
   Core 04.12: `AiCursed.java` (проклятое оружие: держатель бьёт всех рядом, волны охотников, подбор меча с земли) — тело, ядро разрешено (`CursedWeaponsManager` /
   `CursedWeapon` — геттеры, `World`, `Item`, `Player#doPickupItem`); `AiFeud.java` (бой за место раундами: начало по смерти в поле, раунды, ничья, конец, кто уходит) и
   `AiFeudMuster.java` (павший собирает пати и сокланов, бафы, путь назад) — логика, ядро не вызывают: геттеры, `World.getPlayer`, методы ботов (`AiClanDuty.travel`,
   `AiBuffs.shopForFight`, `AiRival.fightWhenFree`, `AiConflict.giveWay / truce`). ARCHITECTURE 18zz.
   Смерть между двумя охотниками за проклятым мечом (25.12, ADR-0111) — не вражда: новое последствие смерти бота от игрока ставится в `AiBotManager` за
   `AiCursed.huntDeath`; приказ охотника снимает только `AiCursed.endHunt`. Между охотниками перемирие: новый путь к удару
   по игроку спрашивает `AiCursed.truce`; к держателю идут вместе — только за `AiCursed.charging`. Число охотников не уменьшать (слово пользователя участника 25.12). Проверка — `tools\cursed_hunt_test\run.ps1` (25.12: ALL OK, 49); с ним — `feud_test`,
   `conflict_test`.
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
   Умение, которое не действует на расу цели, — не умение (25.12, ADR-0124: лекарь с одним Disrupt Undead стоял под ударами орка): новое место,
   которое спрашивает «есть ли магу чем кастовать», зовёт `AiMana.armed`, а не смотрит, пуст ли список автоумений.
   `AiPetBuffs.java` (бафы бафающего саммона — Feline Queen / Unicorn Seraphim, смена «боец → баффер → баф → боец», заряды пета по типу саммона) — тело, ядро
   разрешено (`Summon#useMagic / unSummon`, параметры шаблона NPC, авто-заряды); `AiBuffs` бафы саммона кастует только через `AiPet.buffs().deal`. Основной
   саммон — всегда боец (`AiPet.mainOrder`). Рейты: `RatePartyXp / RatePartySp / PetXpRate` в ядре — множители ПОВЕРХ `RateXp / RateSp`; шаг 10 ставит 1, шаг 16
   спрашивает итоговый рейт и пишет отношение. Квест 344 закрыт ботам **временно** (`TEMPORARY (owner quiz 07.12)` в `kb_quest_plan.py`). ARCHITECTURE 18zze.
   Core 08.12: `AiOutfit.java` (шмот по классам: таблица владельца из `kb\class_gear.json`, выбор бота на грейд — 30 % × (0,5 + любопытство) альтернатива, хранение в
   `career` персоны), `AiOutfitFit.java` (чистые функции: целевой полный сет, запертые слоты, «чужой тип» `piece_type`, что снять / надеть) и `AiOutfitAsk.java`
   (вопрос OUTFIT модели через `AiLlm.requestDecision`) — логика, ядро не вызывают: данные KB, `AiPersona`, геттеры Player; надевает только `AiSocial.equipBest`.
   Выбор бота попадает в `AiBrain.Profile.outfit` в одной точке — `AiSocial.profile(Player)`; план шмота брать через `profile.plan(grade)`, тип брони — через
   `profile.armorFor(grade)` (не `armor()` роли), право взять вещь в слот — `AiBrain.slotOpen`. Таблицу править в `kb\tools\class_gear_table.txt` и собирать
   `python kb\tools\kb_class_gear.py --kb kb --out kb --datapack kb\source\datapack.zip` (без `--datapack` новые разделы пропадут). Агр-скиллы по игрокам — оверлей
   датапака `src\datapack\scripts\handlers\skill\effects\AggroRule.java` + копии стока `GetAgro` / `TargetMe` / `TargetMeProbability` (шаг 10 раздел 3; классов модуля
   в них нет; крючка ядра нет; при обновлении Mobius три копии сливать руками — сторож в `tools\aggro_test`). ARCHITECTURE 18zzf.
   Спутник игрока (09.12, ADR-0036): `AiCompanion.java` (бот Claude: служит одному живому игроку либо свободна; состояние `data\aibots\companion.json`,
   кодовые фразы, врезки, тик службы) и `AiCompanionCall.java` (приход на зов: пешком до 2 000, дальше сразу прыжок к хозяину на 100–200 — квиз 10.12, ADR-0039) — логика, ядро не
   вызывают: геттеры Player / Party, `AiBot.go / jumpTo`, `AiMove.reach / groundZ`, `AiSocial`; `AiCompanionBody.java` (создание, уровень
   вслед за хозяином, NPC-баффер 50008) — тело, ядро разрешено. Любое отличие от рядового бота — только за `AiCompanion.serving(...)` (по имени, `AiCompanion.is`, —
   только вайп / удаление, закрытое имя, разовые подарки); новая врезка вне трёх файлов — именованный метод `AiCompanion` и строка в белом списке
   `tools\companion_test`. Подъём уровня (`AiCompanionBody.levelTo`) и бесплатная профессия (`AiReflex.grantProfession`) — **первое исключение из «никаких
   выдач»**, только для неё на службе; адена ей не выдаётся (с 20.12 комплект и расходники выдаются — ADR-0089, ниже). ARCHITECTURE 18zzh.
   Спутники, этап 2 (09.12, ADR-0037, ARCHITECTURE 18zzi). Семьи с фасадом — вне своей семьи зовутся только `AiCompanion.*`, `AiCloud.*`, `AiPuppet.*`.
   Логика, ядро не вызывают: `AiCompanionState.java` (`companion.json` формат 2 — несколько спутников, флаг `cloud`), `AiCompanionService.java` (тик службы,
   режим сил в памяти, «да» на опасное), `AiCompanionWords.java` (строки `SAY_*`, корни кодовых фраз), `AiPowers.java` (каталог `kb\powers.json`, список
   «никогда» `NEVER`, журнал `log\aibots\powers.log`), `AiPowersCheck.java` (разбор «что / сколько / над кем» по KB), `AiPuppetTalk.java` (слова и правила
   «оживлённых»), `AiWitness.java` (свидетели в 300, слух в хронику), `AiVoice.java` (очередь реплик на озвучку, вход распознанной строки, `/api/voice/*`),
   `AiConsole.java` (страница «ИИ и спутники», `/api/ai/*`: GET — только состояние, остальное POST; ключ облака не читает и не возвращает);
   только JDK — `AiCloud.java`, `AiCloudSchema.java`, `AiCloudUsage.java`, `AiCloudSettings.java`, `AiCloudKey.java` (облачная модель прямыми HTTP-запросами;
   ключ — DPAPI, `%LOCALAPPDATA%\L2SinglePlayer\cloud_key.bin`, вне проекта: агент его не читает, в логи и ответы он не попадает).
   Тела, ядро разрешено: `AiPowersBody.java` (исполнение силы: команда ГМа обработчиком ядра в своём потоке, проверка результата кодом),
   `AiPowersWorld.java` (встроенные силы: разовый призыв, телепорт, баф, события), `AiPuppet.java` (реестр «оживлённых» NPC / мобов / рейд-боссов, сторож),
   `AiPuppetBrain.java` (свой ИИ «оживлённого» — наследники `AttackableAI` и `CreatureAI`; **единственное место, где модуль наследует классы ядра**; крючка нет).
   Силы (`POWER`, действия `power_<глагол>`) — **второе исключение из «никаких выдач»** и из «адена и предметы только через `AiSocial` / `AiBazaar`»: только
   в режиме сил («Каин — единственный истинный Бог»; после перезапуска сервера выключен), только по слову хозяина служащему спутнику, каждая — строкой
   журнала. Три замка (грамматика, отдельный блок промпта, повторная проверка на исполнении) не ослаблять; новая сила — запись в `kb\powers.json`, команда
   из `AiPowers.NEVER` (бан, кик, тюрьма, уровень доступа, остановка и настройки сервера, `//aibot`, запись в файлы сервера и базу мира, запуск скриптов) не
   добавляется никогда; список — запрет, а не разрешение: новая команда ГМа с записью на диск вносится в него в той же правке. Настоящие эпик-боссы (`GrandBoss`) спутниками не
   становятся, силами не призываются и не убиваются — вместо босса приходит воплощение (ниже). «Убей» — смерть без убийцы (исполнитель не получает опыта и добычи). «Оживлённый» не бьёт живых игроков
   и сторону хозяина (`AiPuppetTalk.side`) — и массовым ударом тоже: его цели собирает код, только чужие (ниже). Приказ через спутницу (`order`) сил получателю не открывает (`AiCompanion.relay`).
   В облако идёт только реплика хозяина служащему спутнику (`AiLlm.playerCall`, три места) — разговоры ботов, фон и панель ГМа туда не идут.
   Голосовой помощник `src\voice\*.java` — отдельная программа, не часть модуля (`start_voice.bat`); движки — `voice\` вне git, ставит `setup\25_voice`
   (откат `25_voice_undo`); голос игрока на диск не пишется.
   Спутники, этап 3 (10.12, ADR-0038, ARCHITECTURE 18zzj). Ещё одна семья с фасадом — вне неё зовётся только `AiBanter.*`.
   Логика, ядро не вызывают: `AiTranslit.java` (только JDK: транслит живого игрока → кириллица перед моделью, у всех ботов), `AiTemper.java` (нравы
   `kb\tempers.json`: случайный всем спутникам, кроме Claude; выбор только в памяти), `AiBanter.java` (болтовня спутников: расписание, выдача, отмена —
   `World.getPlayer` и геттеры), `AiBanterTalk.java` (участники, темы, промпт, разбор ответа и просьбы), `AiPuppetActs.java` (действия «оживлённого»:
   закрытый список, схема `{say, act, target}`, отказ эпика). Тела, ядро разрешено: `AiPuppetChat.java` (вход чата и единое исполнение действия),
   `AiPuppetSkills.java` (умения шаблона NPC: сам — только по одной цели и «на себя»; массовое — только по слову хозяина «ударь масухой», действие `MASS`,
   которое модель выбрать не может: цели собирает код — чужие монстры и чужие боты, за `AiPuppetBrain.stranger` и `realEpic`, — и ядро применяет умение
   через `Skill#activateSkill`; обычный каст по площади не использовать — от NPC он бьёт игроков, а мобов не задевает; самоубийственные и тогглы — никогда),
   `AiPuppetEpic.java` (воплощения эпиков: карта `kb\epic_doubles.json`, появление и исчезновение двойника).
   Переведённая строка идёт только в промпт: всё, что разбирает код (кодовые фразы, команды, «да / нет», реестр переданных приказов, право на силы), получает
   исходную строку игрока — не менять. Воплощение эпика — двойник оверлея `src\datapack\stats\npcs\custom\EpicDoubles.xml` (id 50200–50209, тип `Monster`,
   `displayId` босса; без добычи, опыта и свиты): таблицу править в `kb\tools\epic_doubles_table.txt` и собирать `python kb\tools\gen_epic_doubles.py`, затем
   `python tools\epic_double_test\check.py`; шаблон настоящего эпика не спавнится никогда. Настоящий `GrandBoss` «оживлённому» и воплощению не цель ни на
   одном пути (`GrandBoss extends Monster` — отличать только признаком `AiPuppetBrain.realEpic`, новый путь к удару ставится за него). Отказ эпика (треть
   приказов) решает код, не модель; «свободен / уходи» исполняется всегда. Нрав на послушание не влияет. Болтовня (`BANTER`) и разговор «оживлённых» (`PUPPET TALK`) в облако не идут.
   `start_voice.bat` сам просит права администратора при каждом запуске (клиент игры их требует); журнал помощника `voice\logs\helper.log` — без текста речи.
   Спутники, правки по второму запуску (10.12, ADR-0039, ARCHITECTURE 18zzk). Логика, ядро не вызывают: `AiPowersQuick.java` (быстрый приказ силы: глагол из
   поля `quick` каталога, число, название, «над кем» — разбор кодом, без модели), `AiNpcNames.java` (имя существа по-русски и на слух: словарь
   `kb\npc_aliases.json`, все NPC `kb\npcs.json`, вопрос «кого именно?»), `AiCompanionOrders.java` (семья спутника: приказы хозяина кодом раньше очереди
   модели — быстрая сила, ответ на «кого именно», «бей <имя>»; фразы режимов). Быстрый приказ три замка не обходит: право — по исходной строке
   (`AiCompanion.powersFor`), исполнение — только `AiCompanionService.powerStep` («да» на опасное спрашивается там же); новый корень `quick` не должен ловить
   обычную речь и команды бота («дай», «тп»). Словарь существ правится руками: каждое слово `en` обязано быть в именах `kb\npcs.json`
   (`tools\quick_test`). Голос — два режима: `POST /api/voice/say?mode=general|whisper`; колёсико (`voice.ini` `Key`) — всегда общий чат, никогда шёпот;
   `WhisperKey` (по умолчанию `NumpadAdd`) — личка названному боту или последнему адресату (`AiVoice.whispered` — только память; пишет одна строка в
   `AiBotManager.heard`), иначе отказ «Чтобы шепнуть, укажите имя»; слово кодовой фразы — не имя бота (`AiVoice.phraseWord`).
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
   Core 10.12: `AiClanTrial.java` (клан-испытание живого игрока: 30 убийств варовцев целевого клана либо бой с клан-лидером на арене Гирана; право бессрочно,
   ключи `trial*` в карте `data` записи клана в `clans.json`) — логика, ядро не вызывает: геттеры Player/Clan, `World.getPlayer`, разбор слов по исходной строке
   (слова и фразы — `AiClanTrialWords.java`, только JDK; просьба испытания — два корня «испыт…/trial» И «клан/вступ», иначе отвечает модель);
   дорога КЛ — `AiGoals.setPlan` (GO_TO), телепорт обоих на арену и приглашение — тело `AiClanCore` (`toArena`, `invite`), счёт и исход — врезки в
   `AiBotManager` (`onCreatureDeath`, `heard`); смерть испытательного боя в журналы последствий (AiFeud/AiConflict/AiClanWar/AiClanRecruit) не идёт.
   Дистанция трейда ×2 — крючок-«розетка» H19a–c (`TradeRequest`/`TradeDone`, поле `AIBOTS_TRADE_RANGE`), модуль вставляет `AiSocial.TRADE_RANGE` (300)
   рефлексией (`AiBotManager.plugTradeRange`); лимиты модуля — та же константа. ARCHITECTURE 18zzl.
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
   ADR-0058 (13.12, ARCHITECTURE 18zzs): манор — два тела, ядро разрешено: `AiManor.java` (списки замков, посев / сбор, «нужное семя», сумка и
   излишки на Рынок, чистые правила; фасад — вне семьи зовётся только `AiManor.*`) и `AiManorTown.java` (дело города у Manor Manager: своё со
   склада, сдача урожая, Harvester, семена с Рынка раньше замковых). Константы и чистые правила манора — только в `AiManor`; харнесс
   `tools\manor_seed_test` читает оба файла текстом. Семя, урожай и Harvester — «предметы манора»: о них решает `AiManor.bagUse` (из
   `AiBag.refine`), на склад как «незнакомое» и торговцу семена не идут — лишнее на Рынок (`AiManor.marketSeeds`).
   Core 11.12c (ADR-0052, ARCHITECTURE 18zzn): каждый прямой вызов `IItemHandler#onItemUse` и старт своего каста (SoE, `/unstuck`) — только за
   `AiAct.canUseItems(Player)` (условие пакета `UseItem`: стан, сон, паралич, контроль, смерть) — обработчики предметов состояние не проверяют.
   Свип — только очередь `AiReflex.onSpoiledCorpse` (труп получает споивший, кто бы ни добил); разовый приказ Sweeper мимо очереди не ставить;
   новый «водитель» бота (ходьба, смена цели) обязан уступать `AiHunt.sweeping()`. Цена предмета, который продаёт ГМ-шоп, на Рынке / в лавке / в
   обмене — только через потолок `AiBazaar.gmCapped / gmWorth` (живая цена — `AiMultisell.gmPrice`, загруженные мультиселлы NPC 50100, не KB);
   `AiSocial.bagCounts` считает надетую стакаемую пачку (стрелы лука лежат в левой руке).
   Core 12.12 (ADR-0053, ARCHITECTURE 18zzo): аура проклятого меча выключена — клиент пользователя падал в `FNCursedWeaponEffect::Init`.
   Крючки H20a–c (розетка `CursedWeaponsManager.AIBOTS_CURSED_AURA` в `CharInfo` / `UserInfo`; заполняет `AiBotManager.plugCursedAura`
   функцией `AiLife.cursedAuraLevel` — она работает в потоке записи пакета: только чтение одного флага, без исключений). Выключатель —
   `life.ini` `CursedAura` (`false` по умолчанию; включает только слово `true`); смену на живом сервере рассылает `AiCursed.auraSync`.
   Скилл и убийства меча не трогать; уровень меча клиенту мимо розетки не слать.
   Core 12.12b (ADR-0054, ARCHITECTURE 18zzp): поля ходьбы `AiRoutes` кэшируются со штампом цен. Новое место, которое меняет цену
   ходьбы (граф, ловушки, опасность дорог, города), обязано звать `AiRoutes.costsChanged()` ПОСЛЕ изменения данных; `Field.dist` — только
   для чтения (одно поле отдаётся многим ботам); граф после `AiRoutes.load` не менять (правки дорог — через `AiData.reloadRoutes()`).
   План дороги `AiRoutes.plan` остаётся на очереди `PriorityQueue` (порядок равных выбирает ребро) — на `searchFlat` не переводить.
   Поиск NPC по миру — только `AiSocial.findNpc` (индекс клеток `npcIndex`, перестройка не чаще 3 с); новый перебор
   `World.getVisibleObjects()` на каждый поиск / тик бота не писать. Оптимизация — только после замера (раздел 7, «Замер нагрузки»).
   Core 12.12c (ADR-0055, ARCHITECTURE 18zzq): **руки держателя проклятого оружия заперты** — любой путь модуля, который надевает
   или снимает вещь (`useEquippableItem`, `equipItem`, `unEquipItem…`), сначала спрашивает `AiSocial.mayChange(player, item)`
   (запрет ядра стоит только в пакете клиента `UseItem`); новый файл с такими вызовами вносится в список харнесса
   `tools\hunt_fixes_test`. Держатель любого класса бьёт с руки (`AiMana.hand(…, cursed)`; мана мистика — `AiMana.mysticOnMana`).
   **Сидящий бот читает свиток, только когда встал** (25.12, ADR-0119): ждёт сам `AiBot.startEscape` (`_rising`) — ядро держит сидящего
   «парализованным»; новое место, которое просит побег, считает попытку только по ответу `true`. Пауза «вещь никто не продаёт» —
   только в городе (`AiTrip.inTown`): вывод «здесь не продают», сделанный в поле, ничего не значит.
   **Дорога и застой** (25.12, ADR-0120): сидящего поднимает сам `AiMove.go` — «водителю» вставать не нужно; «бот на месте охоты» —
   только `AiHunt.atSpot` (точка, признанная пустой, местом не считается); группу сторож только распускает (`AiBot.watchStep`), перепланы и
   побег — одиночке. Телепортист скрипта датапака — в `SCRIPT_LISTS` `kb_teleports.py`; «сквозь этаж» к телепортисту не ходить (`AiJourney.otherFloor`).
   Этаж, с которого пешком не выйти (Башня Слоновой Кости), — `AiRoutes.closedFloor`; новый такой этаж — туда же, после проверки геодатой.
   **Побег «в город»** (SoE / `/unstuck` ради города, не аварийный) читается только за `AiBot.escapeLandsInTown()` — ядро возвращает
   по `RespawnZone`, на стартовых полянах — на них же; иначе бот сначала идёт к городу пешком. Автоплей во время чтения не
   стартует (`AiHunt.mayStart` в `setHunting`; `startHunting` мимо `setHunting` не звать). Споры за место — только с
   `AiRival.dividesPlace` (обе стороны от 12 уровня) и `quarrelHere` (обе вне мирной зоны). Согласие живого игрока на предложение
   клана — `AiClanRecruit.onWord` → `AiClanCore.invite(…, true)` → сразу `join`; окно `AskJoinPledge` согласившемуся не слать
   (запрос ядра живёт 15 с). Слово согласия разбирает код по исходной строке; отказ со словом согласия и вопрос — не согласие.
   Шаг из кучи на охоте — `AiTacticsPos.huntSpread` (тело; цель не меняет, только `setIntentionMoveTo`; вне пати).
   Core 12.12d (ADR-0056, ARCHITECTURE 18zzr): `AiQuestWork.java` (правила работы над квестом: прогресс по квестовым предметам,
   проходы шага, толпа, источник предмета по факту убийства, проба мобов скрипта, предел паузы) — логика, ядро не вызывает.
   **Квест для всех ботов не закрывается никогда** (квиз 13.12, ADR-0058; механизм `noteStalled` / `stalledToAll` убран): у каждого
   бота только свои таймаут → лестница `AiRescue` → свой отказ и своя пауза (`_banned`); общий запрет квеста или шага и массовый
   сброс не вводить. Три застрявших на шаге за 6 ч без единого прохода — только строка журнала `TROUBLE` для разработчика
   (`AiQuestWork.noteStuck` / `troubleSignal`), на поведение ботов она не влияет. Отказ стартового NPC (`REFUSED`) и
   переполненный квест (слово журнала `CROWDED`) — отдельные правила, со сломанными не смешивать. «Смертельный уровень»
   `AiCoach.deadlyLevel` (Core 16.11) — в коде закрывает квест всем ботам ниже уровня на 6 ч
   (вопрос владельцу открыт с 14.12); квесты второй профессии — никогда (ADR-0122).
   `QuestItemDropAmountMultiplier` — 1 (шаг 10): множитель ядра умножает и выдачу из рук NPC, значение больше 1 ломает квесты с
   точным счётом. Умение идёт в ротацию только за `AiTactics.fitsWeapon` (условие оружия самого скилла); отход от моба — только
   за `AiTactics.hasRanged`. Мистик с живым боевым петом нового моба берёт через `AiHunt.petFirst` (розетка H17). Односторонний
   порог геодаты (войти можно, выйти нельзя — арка лавки Harmony) бот переходит так же, как вошёл: `AiPath.threshold` +
   `AiMove.crossThreshold`; путь в такое место не обрывать (слово владельца 12.12), другой перестановки бота мимо геодаты не писать. Проклятый меч с земли
   поднимают только боты 21+ (`AiCursed.mayPickup` / `mayLoot`): держателя до 20 уровня ядро не даёт атаковать.
   Итерация 1 плана 12.12e (13.12, ADR-0058, ARCHITECTURE 18zzs). **Академия**: бот вступает в подразделение из приглашения живого
   игрока (`AiClanCore.join(clan, p, pledgeType)`); ученик — «как на офе»: что ему открыто, решает одна таблица
   `AiClanCore.partOpen` (только чат и помощь). `AiClan.bots(clan)` — только полноправные члены, `AiClan.everyBot(clan)` — вместе с
   учениками: новый перебор членов клана выбирает один из двух осознанно. Цель «по вару» и убийство по вару — только через
   `AiClanCore.warFoes(a, b)` (ученик с любой стороны вне вара, как в ядре), не через `mutualWar(кланы)`. Выпуск делает ядро
   (`Player#setPlayerClass`), модуль его только замечает (`AiClanLife.academyWatch`). **Рейд**: отмена — `AiRaid.cancel` (без
   телепорта в город), смена босса — `AiRaid.switchBoss`; оба под замком `ORDERS`, рейд в `RAIDS_OF` снимается и заменяется только
   атомарно (`remove(k, v)` / `replace(k, old, new)`). **Чёрного списка боссов нет** (отказ владельца 13.12): запрет босса дольше
   одного рейда (`Raid.refused`) не вводить — недостижимость лечится дорогой (задача E10). Приказы рейда разбирает код по исходной
   строке (`AiClanTalk.raidOrder`: русский, транслит, английский); слова обычной речи («отбой», «смени цель») — мягкие виды
   `CANCEL_SOFT` / `OTHER_SOFT`: приказ только при идущем рейде (`AiRaid.hasRaid`), иначе строка идёт дальше. Помощник рейда из
   чужого клана — не ученик академии (`AiRaid.free`). **Регэксп с `\b` рядом с русскими словами — только с флагом
   `U`** (`(?iuU)`): с JDK 19 граница слова у кириллицы без него не находится. **Рынок**: один лот на предмет — новая порция
   доливается в свой лот (`AiBazaar.topUp`), дубли склеивает `AiBazaar.mergeStacks`; порога цены и потолка числа лотов нет.
   Итерация 2 плана 12.12e (13.12, ADR-0059, ARCHITECTURE 18zzt). `AiQuestLab.java` (лаборатория квестов: тестовый персонаж нужной
   расы / класса / уровня со шмотом, телепорт в город старта, удаление) — тело только для теста, ядро разрешено; выдачи — только её
   ботам (имя с префиксом лаборатории), множитель квестовых предметов H12 для них — 1. Логика, ядро не вызывают: `AiQuestLabRun.java`
   (матрица, вердикты; состояние и замок — только в нём; фасад для `AiQuestLabFile.java` — файл `questlab.json`, страница, отчёт — и
   `AiQuestLabCast.java` — подбор персонажа; вне трёх файлов зовётся только `AiQuestLabRun.*`), `AiQuestLog.java` (журнал квестов живых ботов, `quest_log.json`), `AiWalls.java` и
   `AiRouteEdits.java` (стены и новые типы правок графа), `AiHotspots.java` (горячие точки, `hotspots.json`), `AiMapApi.java` (ручки
   новых разделов редактора), `AiLearnedJunk.java` (признак «потенциально мусорная» выученной дороги) и `AiLearnedProblems.java`
   (тупики `route_problems.json`) — семья `AiLearned` с фасадом: вне трёх файлов зовётся только `AiLearned.*`.
   Правила итерации 2. **Стена** (правка `wall` в `route_edits.json`, геодата не меняется): новая прямая проверка ходьбы в
   `AiMove` / `AiPath` — только через `AiMove.walkStraight` / `AiWalls.crosses` (голый `canMoveToTarget` стену не видит); в
   `AiRoutes.applyEdits` стены применяются последними; кэш пути сверяет `AiWalls.stamp()`. На бой стена не действует.
   **Выученные дороги**: потолка числа дорог и авто-удаления нет (слово владельца 13.12) — не вводить; «мусор» — только
   признак для фильтра редактора (`AiLearned.junk`), удаляет владелец; годность дороги — одно правило `AiLearned.leadsTo`.
   **Файл состояния, который пишется из ходьбы или растёт без потолка, поток бота не пишет**: признак «грязно» + поток-демон
   и хук остановки (`AiLearned`, `AiHotspots`); неудачная запись признак не снимает. **Горячие точки** — подсказка: на
   поведение бота не влияют, стену по ним ставит только владелец. **Навязанный квест** (`AiQuest.force`): чужой поток ставит
   только заявку, её применяет тик квеста самого бота. **Бот лаборатории квестов** (`AiQuestLab.is`: имя `Ql…`, известное
   лаборатории) отрезан от живых: новый путь, где боты что-то дают друг другу или зовут друг друга (пати, обмен, клан, дуэль,
   рейд, общий запрет места), обязан спросить `AiCraftLab.isLab` либо `AiQuestLab.is`; удаляет такого персонажа только
   `AiQuestLab.removeNow`; имя остаётся «лабораторным» до подтверждённого удаления (список `remove` в `questlab.json`).
   Отчёты оффлайн-харнессов лежат в `server\game\data\aibots\reports` (вне git), сервер отдаёт их по белому списку `AiMapApi`.
   Дороги целей и очередь разборов (14.12, ADR-0061, ADR-0062, ARCHITECTURE 18zzu). Семья с фасадом — вне трёх файлов зовётся
   только `AiGoalRoads.*`; логика, ядро не вызывают: `AiGoalRoads.java` (снимок дорог, индекс по цели, выходы с графа через
   якорь, точки для ходьбы, точка сбора рейда), `AiGoalRoadsFile.java` (чтение `kb\goal_roads.json` и
   `data\aibots\goal_roads_found.json`, отложенная запись второго), `AiGoalRoadsPierce.java` (дозапись дорог потоком-демоном).
   Правила. **`kb\goal_roads.json` руками не править и сервером не писать**: его пишет только полный оффлайн-расчёт
   `tools\goal_roads_test\run.ps1 -Mode build` после зелёной проверки `check`; сервер пишет только `goal_roads_found.json`.
   **Цель с дорогой** (`AiGoalRoads.has`): выход с графа — только узел-якорь, цена — длина дороги; для такой цели выученная
   дорога не берётся и общий запрет места `AiLearned.ban` не ставится — новый «водитель» к NPC, месту квеста или боссу
   сначала спрашивает `AiGoalRoads.has`. Смена состояния дорог целей → `AiRoutes.goalRoadsChanged()`; якоря после правок дорог
   пересчитывает `AiGoalRoads.reanchor` (из `AiData.reloadRoutes`). `AiPath.searchNow` (поиск без предела дальности на
   вызывающем потоке) — только оффлайн-инструмент и поток дозаписи; живая ходьба зовёт `AiPath.request`. Выключатель —
   `life.ini` `GoalRoads` (потребитель — `AiGoalRoads.on()`); `false` — поведение как до ADR-0062. **Разбор смерти моделью** —
   один ждущий на бота (`AiCoach.waitStep`, повтор 15 с, до 10 мин); вторую модель ради разборов не возвращать.
   Крафт D / C и выключатель ГМ-шопа (14.12, ADR-0063, ARCHITECTURE 18zzv). Тело, ядро разрешено: `AiGmShopBody.java` (убрать /
   вернуть NPC 50100, закрыть открытые списки ГМ-шопа у игроков). Логика, ядро не вызывают: `AiGmShop.java` (public-фасад для
   скрипта `LiveServer`: `open()`, что шоп продаёт, места NPC), `AiCraftGrade.java` (грейд цели крафта), `AiGearDeal.java`
   («купить или скрафтить» вещь NG–C), `AiTripGear.java` (шаги шмота в походе; покупка — `AiSocial`), `AiTraders.java`
   (public-фасад для скрипта `LuxuryGoods`: товары NPC 30098, файл `data\aibots\traders.json`, цены, единый путь покупки),
   `AiConsoleTraders.java` (ручка `POST /api/ai/traders`), `AiFarm.java` (целевой фарм куска / рецепта), `AiFarmAsk.java`
   («просьба» — BUY-лот, закреплённый за исполнителем), `AiShotKit.java` (заряды крафтом без ГМ-шопа), `AiSignsParty.java`
   (катакомбы и некрополи пачкой).
   Правила ADR-0063. **ГМ-шоп выключается** ключом `life.ini` `GmShop` (по умолчанию `true`; выключает только слово `false`) —
   для ботов и для живого игрока: новый путь, который покупает в ГМ-шопе, считает его цену или ставит NPC 50100, спрашивает
   `AiGmShop.open()` (список продавцов — через `AiGmShop.sellers`, потолок цены — `AiMultisell.gmPrice`); из мира NPC убирает
   и возвращает только `AiGmShopBody.sync`; крючка ядра ради выключателя нет. **Две константы грейда**: `AiCraft.CRAFT_FROM`
   (1, нижний грейд цели крафта — D) и `AiCraft.GRADE_B` (3, займы клана, `holdsB`) — не смешивать. **Рецепт вещи D / C
   нужен и сгорает** — рецепт-предмет первым ингредиентом в `kb\crafting.json` (пишет `kb\tools\gen_economy.py`; правило
   одно для ботов и игрока — скрипт `GiranCrafters`). **Товары Luxury Shop** продаются только при выключенном ГМ-шопе;
   покупка ботом — только `AiTraders.buy`, цена — `AiTraders.price / counterPrice` (авто-цена = справочная × 1,5 × √рейта
   адены; своя цена ниже справочной не принимается); `traders.json` пишут только методы записи `AiTraders` (вкладка
   «Торговцы»); готовых зарядов в Luxury нет — при выключенном шопе заряды только крафтом (`AiShotKit`; слово владельца
   14.12). **Целевой фарм**: «моб подходит боту» — одно правило `AiFarm.fits` (правило ядра о разнице уровней; три числа
   конфига передаёт `AiBotManager.farmLevelGap`); флага «к предмету не возвращаться» нет — вердикт (`AiFarm.verdict`)
   считается заново при каждой попытке; зону и мобов фарма ставит только `AiHunt.setFarmTarget`; запасной комплект входит в
   план желания (`AiFarm.keepPlan`) — излишком не продаётся. **«Просьба»** берётся только ботом с вердиктом `MOBS`
   (`AiFarmAsk.canServe`); закрепление лота — в памяти, действует на ботов. **Катакомбы пачкой**: входит собранная пати
   по приказу лидера (`AiSignsParty.order / tick`); с 23.12 (ADR-0101, слово владельца) пачку под катакомбы бот собирает и сам —
   только `AiSignsCrew` (правила ниже); Разлом закрыт по-прежнему.
   Страница «Настройки сервера» — `http://127.0.0.1:8787/settings.html`: правило прежнее — GET только состояние, остальное
   POST; у настройки в `AiConsole.SETTINGS` обязательна вкладка (`TABS`). Из ревью 14.12: **цена «−1» — это «NPC этого не
   продаёт», а не «даром»** — `AiSocial.buyFromNpc` отказывает при отрицательной цене (ноль остаётся ценой); **ключ
   `life.ini`, который читают потоки ботов и который меняет поведение при значении не по умолчанию** (`GmShop`,
   `GoalRoads`), `AiLife.readConfig` копит в локальной переменной и пишет в поле один раз, после чтения файла, — иначе
   каждое сохранение страницы на миг возвращает значение по умолчанию всем читателям.
   Итерация А по шести пунктам 14.12 (ADR-0066, ARCHITECTURE 18zzw). Логика, ядро не вызывают: `AiDynamic.java` (план
   `//aibot dynamic`: пачки, круг профессий, догон после перезапуска; файл `data\aibots\dynamic.json` пишет только он, через
   `.tmp` и замену; бота создаёт `AiBotManager.newBotOf`), `AiEnchantLadder.java` (лесенка заточки: оружие +16, броня и
   бижутерия +10, до +3 сразу, выше — только с копией того же уровня), `AiLlmSlots.java` (только JDK: число слотов
   чат-модели из `/props`, правило «фоновое дело во второй слот»). Тело, ядро разрешено: `AiEnchantSpare.java` (запасная:
   что купить, что забрать со склада, что не продавать, обмен надетой и копии).
   Правила итерации А. **Вещь считается шмотом бота только через `AiSocial.countsAsGear`** (надета, не шмот или
   `wearable`) — новый подсчёт «что есть» для плана шмота, склада или Рынка идёт через него; нужная ненадеваемая вещь
   лежит на складе. Снимок (`AiSocial.snapshot`) строят и чужие потоки — решения квеста в нём только читаются
   (`AiQuest.profByQuestNow`), `prefersQuest` оттуда не звать. **Запасная** (одна копия на надетую вещь,
   `AiEnchantSpare.spareObjects`) не продаётся, не выставляется на Рынок, не уходит на склад как лишняя и в подарки / займы
   клана; покупается только на деньги сверх копилки на профессию (поход и Рынок); новый путь, который отдаёт или продаёт
   шмот бота, спрашивает `spareObjects`; заточка выше +3
   без копии того же уровня — никогда; обмен надетой и копии — обе через `AiSocial.mayChange`. **Второй слот** — только
   для дел из `ChatLaneJobs`, при `total_slots` ≥ 2 и `ParallelJobs`; реплика игрока его не обрывает, разом — одно дело;
   слоты задаёт `llm\slots_4b.txt` (1 — прежнее поведение).
   Правки по прогону 16.12 (ADR-0074, ADR-0075, ARCHITECTURE 18zzx). **«Оружие отстаёт»** — одно правило `AiGearDeal.weaponBehind`:
   новый путь, который тратит адену бота (расходники, кузнец, крафт, Рынок), спрашивает его; сделка на Рынке — только в пределе
   `AiGearDeal.marketLimit`. Копилка на профессию — `AiBrain.professionFund` с грейдом оружия и набора (четыре аргумента). **Цель
   крафта** выбирает только `AiCraft.better`, отбирает — только `AiCraft.rival`: порядок и запоминание `PASSED` не менять без
   проверки распределения (`tools\money_order_test`: 432 из 433 ботов собирали одно кольцо). **Зона охоты**: новый штраф рабочего
   уровня — внутрь `AiHunt.boundedWork`, новый вызов `AiRoutes.chooseZone / easierZone` для бота — с пределом `zoneFloor`; общих
   запретов зон нет, память о зоне без опыта личная. **Убийца** в смерти бота — через `AiBotManager.killerOf` (за саммона отвечает
   владелец). **Случайность внутри сравнения при сортировке** запрещена: вес считается до сортировки (`AiClanTalk.sortByWeight`).
   Запрос истории к модели — в пределе `LEGEND_MAX_CHARS`, очередь — по кругу, неудача откладывает бота, а не очередь.
   C-грейд из Luxury Shop за кристаллы (16.12, ADR-0076, ARCHITECTURE 18zzy). Цена вещи Luxury для бота — только
   `AiMultisell.luxuryPrice` (недостающие кристаллы по цене торговца, свои — 0, −1 — пути нет); каталог — `AiKb.luxury` (NPC 30097 и
   30098, `kb\shops.json`); обмен — только `AiMultisell.luxuryExchange`. **Одна вещь Luxury за поход** (`TripPlan.luxury`): свои кристаллы
   платят один раз; списки шагов `GM_SHOP` / `GEAR_SHOP` — `TripPlan.townGear`, не `gmGear`. Новый шаг похода, который тратит кристаллы, ставится
   после `LUXURY`. Кристаллы плана крафта (`Snapshot.craftCrystals`) и набора зарядов — не свои; оружие план крафта не ждёт. Новый путь, который продаёт или меняет кристаллы бота, спрашивает `AiMarket.luxuryKept`. Отказ — личный, 2 часа, в
   памяти (`AiGearDeal.luxuryFailed`); общего запрета не вводить.
   Devotion боевым магам до C (16.12, ADR-0077, ARCHITECTURE 18zzz). **Вещь брони No grade, которую таблица класса называет в строке D, —
   вещь D** на уровнях, где D доступен: одно правило `AiBrain.planGrade`, по нему считают оценка вещи, полный сет (`AiOutfitFit`) и «шмот
   отстаёт» (`AiHunt.gearLag`). Новый подсчёт грейда брони бота идёт через него. Остальные строки таблицы (A в S, C в B / D) правило не трогает.
   Devotion всем магам до D-сета (25.12, ADR-0112, ARCHITECTURE 18zzzs). `AiFirstSet.java` — логика, ядро не вызывает. **Пока маг 20–44 уровня (хилер,
   баффер, нюкер, суммонер) без Devotion (`AiFirstSet.due`)**, верх, низ и шлем не ждут крафта и другой вещью не занимаются: новый путь, который
   покупает боту броню, спрашивает `AiFirstSet.waits`. Проверка — `tools\first_set_test\run.ps1`, вместе с `outfit_test` и `gear_deal_test`.
   Правки по прогону 17.12 (ADR-0078, ARCHITECTURE 18zzza). **Рецепт идёт торговцу только по одному правилу `AiMarket.toMerchant`**
   (класс — `AiMarket.recipeFate` по KB; спрос — `AiMarket.demand`: цели крафта ботов без лабораторий и живые лоты «куплю»): шмот No grade —
   всегда, шмот D, ресурсы, стрелы, зелья No grade / D — если никому не нужен. Рецепт соулшотов и спиритшотов любого грейда сначала
   отстаивает один срок лота на Рынке: запись «отстоял» (`stood` в `market.json`) пишет только `AiBazaar.sweep` по истёкшему публичному лоту
   «продам» бота не из лаборатории, снимают только `AiBazaar.forget`, `sweep` и потолок; торговцу он идёт только через `toMerchant` с
   владельцем (запись, нет спроса, нет живого своего лота), «дешёвым при полном складе» не бывает (`AiBrain.cheapGood`); новый путь, который
   снимает лот по сроку, идёт через тот же отбор. C+, top, части и материалы правило не трогает. Новый путь, который продаёт,
   выставляет или забирает со склада рецепт бота, спрашивает `toMerchant`; хлам шага `SHOP` — только с целью похода (`AiSocial.junk(…, wish)`),
   свой план бот сверяет сам (`AiMarket.needs`), забор рецептов со склада — только на визитах до `SHOP` (`AiTrip.recipesOut`). Рецепт из
   живого своего лота и из «Дорогих» (`AiBag.expensive`) торговцу не идёт (`AiMarket.inOwnLot`, первая проверка `toMerchant`). Крючок H21 (окно сервера) — раздел 4 п. 5.
   Квесты профессии (18.12, ADR-0082): окно открывает только `AiQuest.proofStart` — нижний уровень испытаний перехода по KB, не позже
   профессии −1 (`PROF_QUEST_BEFORE`); каждый квест — со своего `min`; конец окна — профессия +5 (`PROF_QUEST_GRACE`). Новое место, которое
   спрашивает «бот уже в окне квестов профессии», зовёт `proofStart`, а не считает от уровня профессии.
   Экономика сообща (19.12, ADR-0083, спека `docs\craft_spec_2026-12-19.md`: модель «гильдия гномов производит, кланы одевают, Рынок
   сводит остатки», пакеты П0–П13). **Паритет рейтов**: четыре множителя дропа и спойла идут за `RateXp` сервера —
   `Get-L2ParityRates` (одинаковый текст в `setup\10_server_rules.ps1` и `setup\16_rates.ps1`, сторож — `tools\setup_test\RatesTest.ps1`):
   спойл — весь рейт в количество, дроп — округлённый корень рейта в количество, остаток в шанс; количество всегда целое. Шанс выше
   100 % ядро теряет (`NpcTemplate`), поштучный множитель (`Drop…MultiplierByItemId`) на спойл не действует — рейт спойла в шанс не
   класть.
   **Цель на грейд вперёд** (19.12, ADR-0084, ARCHITECTURE 18zzzb): грейд цели крафта — только через `AiCraftGrade.planGrade` (D
   планируется с 10 уровня, C — с 30; B, A, S — со своего) и `floorAt` (с 45 цель брони и оружия не ниже C); вещь плана оценивается
   на `planLevel`, а не на уровне бота. Новый путь, который покупает или берёт боту шмот, спрашивает `AiCraft.dStopped` (с 45 вещь
   ниже C не идёт в слот, где D или лучше; пустой слот и No grade её берут), а для вещи «на вырост» — `AiCraft.nearNext` и
   `aheadHeld` (одна вещь на место слота). «Оружие отстаёт» (`weaponBehind`) и «шмот отстаёт» (`gearLag`) считаются по грейду
   уровня — на плановый грейд не переводить: цель «на вырост» траты не зажимает и слот для покупки не закрывает
   (`AiGearDeal.craftSlots`). **«Сет собран»** (квиз 19.12, третий раунд) — только `AiCraftGrade.armorGrade`: слоты, которые
   называет сет таблицы класса (`setSlots`); перчатки и сапоги вне сета цель следующего грейда не держат; новый подсчёт «бот одет
   в грейд» идёт через него, а не по всем слотам брони (`setGrade` — только копилка на профессию). С 45 цель C не закрывает для
   покупки слот, где пусто или No grade (`overNoGrade`): дешёвый D «на сейчас» покупается; до 45 так же не
   закрывает слот брони и щита цель D (`armorMeanwhile`, ADR-0113; оружие и бижутерия — как были). Гонять после правок:
   `tools\gear_deal_test`, `gear_fix_test`, `outfit_test`, `money_order_test`.
   **Строка `ECONOMY`** (19.12, ADR-0085, ARCHITECTURE 18zzzb): `AiEconomy.java` — логика, ядро не вызывает (геттер
   `Player#getLevel`, читатели `AiSocial`, правила `AiCraftGrade`); мерка экономики раз в 10 минут в debug.log, поведение ботов не
   меняет — решений по ней код не принимает. Новый путь, которым бот получает вещь шмота (крафт, покупка, обмен у NPC, Рынок),
   зовёт `AiEconomy.made(путь, предмет, число, бот)`; движение вещи между ботами (подарок, заём, склад клана) в `made` не идёт.
   На каждого бота — лёгкий снимок `AiEconomy.light`, снимок планировщика `AiSocial.snapshot` в ней не строить. Формат строки
   менять вместе с харнессом `tools\economy_test` (сверяет по букве) и разделом 18zzzb.
   Первый вечер нового мира (19.12, ADR-0086, ARCHITECTURE 18zzzc). Логика, ядро не вызывают: `AiBuffsWhy.java` (ответ игроку,
   почему на крик о бафах никто не пришёл: причина — слова кода, один бот, пауза 90 с) и `AiConsoleSigns.java` (часть `signs`
   страницы настроек и `POST /api/ai/signs/open`; тело `AiSigns` — за швом `SOURCE`). **Оружие за купон новичка** (16 предметов,
   `AiBrain.pkLimited`) ядро снимает при первом ПК навсегда (`Player#checkItemRestriction`, условие `pkCount`): под ним бот
   держит запасное — `AiSocial.pkSpare`; новый путь, который продаёт, выставляет, уносит на склад или отдаёт оружие бота,
   спрашивает его; оверлей этих предметов и сброс числа ПК — только по слову владельца. **Карма**: ключи `life.ini`
   `KarmaWashRate` (60; 1 — как в ядре) и `KarmaDeathLossPercent` (75; 25 — как в ядре) — для ботов и живых игроков; поле ядра
   `RatesConfig.RATE_KARMA_LOST` пишет только `AiPkDrop.plugKarmaWash` (значение = `RateXp` / ключ — в `Rates.ini` шагами
   установки его не класть), смерть досчитывает только `AiPkDrop.karmaAtDeath`; держателя проклятого оружия оба правила не
   трогают. **Нагрузка квеста** — только множитель минут в `AiQuest.choose` (`AiQuestWork.loadFactor`), запретом она не
   становится (общего запрета квеста нет — ADR-0058); **«своя деревня»** до 10 уровня — `AiQuestWork.awayFromHome`, деревня —
   стартовый NPC квеста на соски расы (`AiQuest.raceShotQuest`), не `AiBot.getHome()`; начатый квест и квест с сосками правило не
   трогает. **Бафы**: `AiBuffs.BUYER_MIN_LEVEL` (10) — только покупка у живого игрока; продавцы и рынок бафов между ботами — с
   `MIN_LEVEL` (20). **Запись Семи Печатей** открывает только `AiSigns.openRegistration` (смены периода — крючком H9, путём
   ядра: идущая неделя закрывается, стороны и печати обнуляются); период в базе и полях ядра мимо него не менять; на странице —
   GET только состояние.
   Группы с 12, клан с первой профессии (19–20.12, ADR-0087, ARCHITECTURE 18zzzd; новых файлов нет). **Группы**: с
   `AiGroup.MIN_LEVEL` (12) бот ищет пати всегда — причину даёт `AiGroup.wish`; `struggle` остаётся «настоящей бедой» (её читают
   контракт и ответы) — «вместе быстрее» в неё не класть. **Молодая пати** (есть участник ниже 20) — одно правило
   `AiGroup.young` + `capOf`: пять мест, любой состав, без просьб о ролях; новое правило состава пати ставится за него.
   **Кланы**: потолка числа кланов нет (`MAX_CLANS` убран, не возвращать) — клан основывается, когда ищущим негде сесть
   (`AiClan.seekers / foundNow`), одиночек около 10 % (`ALONE_MIN`); с первой профессии бот просится в любой клан с местом
   (`joinNeed`); клан, где ответить некому, не спрашивают (`AiClanRecruit.answerable`). **Клан без единого персонажа**
   распускает только `AiClanCore.dissolveEmpty` (конец `//aibot wipe` и `AiClan.init`): сначала альянс, замок и холл, последним —
   `ClanTable#destroyClan` (сам он их не освобождает); клан с живым игроком, спутницей или лаборатории не трогается; другого
   пути роспуска пустых кланов не писать. **Предмет на уровень клана** (Blood Mark, Alliance Manifesto, Seal of Aspiration) при
   закрытом ГМ-шопе глава-бот покупает у торговца Luxury в Гиране — только шагом `CLAN_LUXURY` (`AiClanLife.luxuryPart /
   doLuxury`, цена `AiClan.ITEM_PRICE`); это покупка ботов, не товар `traders.json` — живому игроку в окно Luxury не
   добавлять; яйца клан-скиллов и мана — только ГМ-шоп. Новый шаг похода вносится в список `tools\recipe_fate_test` и не
   забирает рецепты со склада.
   Клан одевает своих (20.12, ADR-0088, ARCHITECTURE 18zzze, пакет П2). Логика, ядро не вызывают: `AiClanNeeds.java` (чистые
   правила: очередь одевания, книга нужд, делёж склада, назначение вещей), `AiClanStock.java` (визит к складу клана: куски /
   рецепты / материалы по книге, готовые вещи D–C вниз по линии, строка `CLAN STOCK`), `AiClanFund.java` (закупка из казны
   «средний D вскладчину», взносы на время одевания), `AiClanBring.java` (доставка вещи живому игроку клана трейдом).
   **Очередь** — только `AiClanNeeds.queue` (передняя линия: танки и линия Destroyer; поддержка; остальные; внутри — старший
   по уровню; вклад на место не влияет — квиз 20.12); состав очереди — `AiClanStock.roll` (боты клана с учениками, живые
   игроки в игре, без ботов лабораторий): новый путь, где клан что-то выдаёт по очереди, берёт порядок там, а не считает свой.
   **Вещь клана у бота** — взятая поносить (`State.lent`, владелец — имя, пусто или `AiClanStock.CLAN_OWNER`) и несомая
   живому игроку: новый путь, который продаёт, выставляет, уносит на склад, отдаёт или надевает шмот бота, спрашивает
   `AiClanStock.heldForClan` и `AiClanBring.carried` (несомая вещь — не шмот носильщика: `AiSocial.countsAsGear`).
   **Казна на шмот** тратится только через `AiClanFund.plan` → шаг похода `CLAN_GEAR` → `AiTripGear.clanStep`: казна платит у
   прилавка (`AiSocial.buyFromNpc(…, clan, fromClan)`), адена через руки члена клана не идёт; купленное — вещь клана
   (`AiClanFund.bought`), подарком не становится; одна вещь — не дороже половины казны. **Сдача в общий склад** — только по
   книге (`AiClanNeeds.toGive`): не больше, чем просят; запас «под свой план» — только целям тех, кто в очереди раньше;
   ученик академии только получает (`AiClanCore.may(…, ClanPart.SHARE)`). Вещь B и выше в общий склад не идёт (продажа
   соклановцам со скидкой, решение 26.11). Счёт цели (`AiCraft.bill`) — побочная карта: выбор цели крафта по ней не менять.
   Живому игроку вещь отдаётся только настоящим трейдом в мирной зоне (`AiClanBring.tick`).
   Правки по прогону 20.12 (ADR-0089, ARCHITECTURE 18zzzf). Логика, ядро не вызывают: `AiAssist.java` (ассист по слову живого
   лидера: слова, режим в памяти, игрок в цели лидера, вопрос модели `ASSIST`), `AiNameMatch.java` (только JDK: имя бота в строке
   чата — звучание, падеж, одна неверная буква), `AiRaidGather.java` (сбор рейда клана и место живому игроку; семья рейда — зовут
   только `AiRaid` и, через его фасад, `AiBotManager`). Тело, ядро разрешено: `AiCompanionKit.java` (комплект спутницы на службе;
   семья спутника — вне неё только фасад `AiCompanion.keeps / kitObjects / onWipe`).
   **Ассист**: цель живого лидера бот берёт только через `AiAssist` — монстра при включённом режиме (`AiAssist.monster`; новый
   читатель цели лидера зовёт его, а не `leader.getTarget()`), игрока — только `AiAssist.strike` (свой — отказ; чужой — вердикт
   модели, без ответа — `fallback`); игрок в цели лидера автоплею не отдаётся никогда (кроме общего ивента). Режим включают и
   выключают слова живого лидера, их разбирает код по исходной строке (`AiAssist.word`); новое слово не должно ловить обычную
   речь («бей Гоблина», «бей меня», вопрос — не переключатель); режим — только в памяти. Приказ «напади на игрока» на своего
   (пати, клан, альянс — `AiCombat.own`) не исполняется: новый путь к удару по игроку по чужому слову спрашивает
   `AiAssist.refusal`. «Слив» Destroyer (`AiLimits`) — единственный удар по своему «по просьбе».
   **Имена в чате**: имя бота в строке ищет только `AiNameMatch` (`named` / `mentions`); опечатка (`typo`) — только для
   слушателей рядом, издалека — точное имя или звучание. Строка живого игрока без имени в общем чате — боту в его цели.
   **Сбор рейда клана**: выход решает только `AiRaidGather.rule` (6 минут, от «состав − 2 на пачку», танк и лекарь среди
   пришедших); правило Core 03.12 «только полной пачкой» отменено (квиз 20.12) — не возвращать. Бот вне рейда до боя снимается
   только `AiRaidGather.drop`; карты `Raid.roles` и `Squad.roles` после созыва заменяются целиком, на месте не меняются (их
   читают другие потоки). Покупки перед рейдом — только в окне `AiRaidGather.prepTime` (3 минуты). Строки `RAID` пишет только
   `AiRaid.dbg`. Живой игрок получает место в рейде кодом (`AiRaid.liveAsk` / `liveInvite` → `AiRaidGather.liveJoin`); бот рейда
   в пати живого игрока не уходит. `AiClanDuty.travel` держит выбранную ходьбу (`keep`: 90 с, продление при 1 500 ближе) —
   новый «водитель» к точке через `travel` свой план каждые 15 секунд не пересчитывает.
   **Ситуативное «спасение»** (умение плана `kb\class_tactics.json` с условием не `any`: Ultimate Defense и подобные) —
   не автобаф: `AiReflex.lastingSelfBuff` исключает `AiTacticsPlan.situational`; кастует только план в бою.
   **Спутница Claude с чистого листа**: `//aibot wipe` удаляет её вместе со всеми (персонаж, сумка, склад, лоты, клан) и
   создаёт заново 1 уровнем на площади Гирана; остаются файл памяти и имя (`AiCompanion.onWipe`). Без хозяина — до зова и после
   «свободна» — она стоит на площади (режим `STAY`): «свободна = обычный бот» для неё больше не действует, такой путь не
   возвращать. **Третье исключение из «никаких выдач»** (слово владельца 20.12): на службе ей выдаются комплект таблицы её
   класса грейда **уровня хозяина** (без заточки; новый грейд — новый комплект, старый уничтожается; при том же хозяине вниз
   не идёт, под нового хозяина ниже уровнем — перерождение, ADR-0090), заряды и
   банки HP — только `AiCompanionKit.serve`, только `AiCompanion.gifted`; адена не выдаётся; другим ботам и спутникам — ничего.
   Выданное — не товар: новый путь, который продаёт, передаёт, кристаллизует, уносит на склад или поднимает с земли вещь бота,
   спрашивает `AiCompanion.keeps` (сумка — `kitObjects`); упавшее со смерти убирает `AiPkDrop.scan`. Запись выданного — ключ
   `companion.kit` карты `career` её персоны, пишет только `AiCompanionKit`.
   Второй прогон 20.12 (ADR-0090, ARCHITECTURE 18zzzg). Логика, ядро не вызывает: `AiCompanionFit.java` (семья спутника: кем Claude
   быть для хозяина — класс, дополняющий его роль, либо по его слову; когда перерождаться).
   **Claude под каждого хозяина** (квиз 20.12): уровень, профессия и комплект — как у того, кто её позвал, и вверх, и вниз. Вниз и
   в другой класс — только перерождением `AiCompanionBody.reborn` (персонаж удаляется и создаётся заново; имя, память и служба
   остаются; вещи, адена и клан персонажа пропадают): решает только `AiCompanionFit.round` в круге службы, раньше `levelTo` и
   `AiCompanionKit.serve`. Персонаж спутницы удаляют только вайп и `reborn` — третьего пути не писать. При том же хозяине уровень
   вниз не идёт (смерть хозяина её не перерождает), класс меняет только его слово. Слова класса («стань …», «будь …», «сама выбери
   класс») разбирает код по исходной строке (`AiCompanionFit.wordClass`): нужен глагол и класс либо роль — новое слово не должно
   ловить обычную речь. Ключи `companion.fit` и `companion.class.<хозяин>` карты `career` пишет только `AiCompanionFit`.
   **Имя вслух**: `AiNameMatch.said` («Клод» = Claude) — второе сравнение после звучания, отдельного словаря имён не вводить.
   **Ассист**: в чате пати и шёпотом режим включает слово любого живого участника пати (в общем чате — только лидера); его монстр
   берётся через `AiAssist.giver` раньше цели лидера; игрок в цели не-лидера не берётся никогда.
   **Рейд**: порог сбора — от состава созыва (`Raid.calledSize`), не от оставшихся; у босса меньше половины состава 3 минуты —
   рейд кончен (`AiRaidGather.beaten`); неудачный рейд распускает пачки; поход (`AiTrip`) ждёт в пати не дольше `PARTY_WAIT_MS`
   (2 минуты) — «ждать вечно» не возвращать. Босс до 40 уровня: правила одни — `AiRaidGather.bossFits` (на 5 ниже среднего) и
   `memberFits` (участник на 3 выше босса, оружие D у танка и урона); новый отбор босса или участника идёт через них. Урон сначала
   бьёт свиту босса (`AiRaid.firstTarget`; не на эпике).
   `AiEcho.java` (ADR-0090; логика, только JDK): защита памяти от эха и строка для чата. **Заметка о собеседнике** хранится только
   за `AiEcho.fresh` (`AiPersona.adjust` возвращает, сохранена ли она): заметка с петлёй и повтор имеющейся не пишутся, при чтении
   файла памяти повторы склеивает `AiEcho.distinct`; новый путь, который пишет текст модели в память бота, идёт через него.
   **Исход для чата**: без ответа модели в чат идёт строка `plain` (`AiLlm.requestReport(…, outcome, plain, …)`), а не факт со
   словом для модели; новый исход с указанием модели («Поблагодари…», «Скажи…») даёт свою строку либо `AiEcho.plain(outcome)`.
   `AiKb.sellersOf` отдаёт копию найденного один раз на загрузку базы знаний (`_sellers`) — перебор списков торговцев на каждый
   вызов не возвращать.
   Нагрузка, разбор рейдов, облачный наставник (21.12, ADR-0091, ARCHITECTURE 18zzzh). Тело, ядро разрешено: `AiClosedPlace.java` (выход из
   запертого места). Логика, ядро не вызывают: `AiRaidReview.java` (запись боя рейда, причины, план клана, обсуждение), `AiTutor.java` и
   `AiTutorDrive.java` (облачный наставник; облако — только через фасад `AiCloud`).
   **Запертое место** (зал Оракула, подземелье Семи Печатей): пешего пути наружу нет — новый «водитель» дороги проходит через `AiMove.go`,
   где стоит `AiClosedPlace.leaveFor`; поиск пути на каждом тике не повторять. **Очередь одевания клана** — танки, урон и боевые маги,
   поддержка (`AiClanNeeds`). **Рейд**: план против босса — только `AiRaidReview.plan`; босс не закрывается никогда (штраф к выбору, пока
   отряд не вырос). **Наставник**: меры — только закрытый список `AiTutor.Fix` (временные меры самого бота; ни предметов, ни адены, ни
   уровней), действия ведения — `AiTutorDrive.ALLOWED` (без ударов по игрокам и передачи вещей); имена живых игроков в облако не идут
   (`AiTutor.hide`); новый запрос к облаку о ботах — только через `AiTutor.ask` (свои лимиты `CloudTutor*`). Спутница на службе (кроме полного управления по слову хозяина или со страницы — ADR-0094), боты
   лабораторий, бот в пати или рейде под управление не берутся. Правило «в облако идёт только реплика хозяина» (ADR-0037) — с этим исключением.
   Модель у каждого бота (21.12, ADR-0092, ARCHITECTURE 18zzzi). Логика, ядро не вызывает: `AiModels.java` (кому дана облачная модель,
   `cloud_bots.json`; слова игрока о полном управлении). **Облако тратится только на выбранных ботов**: новый запрос к облаку о боте спрашивает
   `AiModels.cloud` (сам бот) либо `AiModels.tutored` (помощь наставника; `CloudTutorAll` — всем); облачную модель даёт только страница, не слово в
   игре (спутникам — и фраза об облаках: она меняет ту же отметку). Дверь к деньгам одна — `AiCloud.ask` (отметка бота проверяется там): путь к облаку
   мимо неё и второй выключатель не заводить; каждый запрос называет бота и причину. **Очевидное — код, редкое — облако**: новый случай наставника идёт через `AiTutor.consider` (темп, готовые ответы), смерть с понятной
   причиной — через `AiTutor.worth`. Слова «веди / отпусти / локальная» разбирает код по исходной строке (`AiModels.word`): новое слово не должно
   ловить обычную речь. Полное управление (`AiTutorDrive.lead`) — тот же закрытый список действий; приказ живого игрока важнее него. В подземелье
   Семи Печатей один — только за `AiCoach.dungeonReady`.
   Руки облачного бота (21.12, ADR-0093, ARCHITECTURE 18zzzj): `AiHands.java` (цикл просьбы: вопрос, действие, итог) — логика, ядро не вызывает;
   `AiHandsBody.java` (движения шага `BODY`, «глаза») — тело, ядро разрешено. **Действия на каждую просьбу не добавлять**: просьбу облако собирает само из
   простых движений и действий игрока; новое — только ещё одно простое движение в `AiHands.MOVES`. `HANDS` и `BODY` локальной модели не даются, `BODY` в плане
   модели — отказ. «Сделано» говорится только после итога игры, итог движения — по настоящим координатам. Удара по игроку «руками» нет
   (`AiHandsBody.refusal`); силы — `AiCompanion.powersFor` на каждом шаге по исходной строке; деньги — только `AiCloud.hands` → `ask`. Кода на сервере модель не пишет.
   Один разум облачного бота (21.12, ADR-0094, ARCHITECTURE 18zzzk). **Реплику живого игрока боту на облаке разбирает модель, а не корни слов**: новый перехват
   реплики в `AiBotManager.ask` до модели у такого бота (`mind`) не срабатывает по отдельному слову — только точный приказ, ответ на открытую сделку, кодовая
   фраза. Слова о модели и управлении — поле `mind` (`AiModels.mind`), исполняет код, слушая только хозяина. Старшая модель берёт одну реплику
   (`AiLlm.callSenior`, 20 в час) — «навсегда» не включать. Поправка хозяина — урок, а не обида (`AiModels.loyal`). Спутница на службе ведётся только рядом с
   хозяином (`AiTutorDrive`, `beside`): без сил, его слово важнее, «стой» ведущий не отменяет. Жест — самое длинное совпадение (`AiAct.emoteId`).
   Облачный агент (21.12, ADR-0095, ARCHITECTURE 18zzzl; квиз: «команды без кода», «тестовый, потом живой», «после твоего одобрения»). Логика, ядро не вызывают: `AiAgent.java`
   (дела, вопросы, итоги), `AiAgentQuests.java` (безнадёжные квесты), `AiAgentGuides.java` (гайды и тактики, `agent_guides.json`), `AiAgentFiles.java` (чтение исходников).
   Тела, ядро разрешено: `AiAgentRun.java` (команды персонажа), `AiAgentEyes.java`, `AiAgentGm.java`, `AiAgentRaid.java`. **Агент заменяет закрытые списки ADR-0091 / 0093**
   (они — только при `CloudAgent = false`): новую просьбу действием или сценой в код не вписывать — агент собирает её из команд; новая команда — только если без неё
   игроку нечего нажать. Кода модель не пишет. **Права** (`AiAgentRun.Right`) проверяются на каждой команде: `gm` — хозяину в режиме сил и пробному персонажу о себе;
   обычному боту — никогда, и в `run` гайда тоже. **Гайд работает у всех только после кнопки владельца**; до неё — у трёх живых ботов; любая правка снимает одобрение —
   второго пути применить найденное не писать. Новый папочный корень `AiAgentFiles.ROOTS` не должен содержать настроек сервера. Правило боя рейда «дальние — вне
   ауры босса, бафы — когда никто не просел» (`AiAgentRaid`) действует без облака; новый «водитель» бойца рейда уступает `stepOut`.
   Один ответ и характер Claude (21.12, ADR-0096, ARCHITECTURE 18zzzm). **На просьбу живого игрока бот отвечает один раз**: удавшееся дело, которое видно глазами
   (`AiHands.SEEN`), после ответа вслух не докладывается; новый «говорящий» путь спутницы (доклад, ведущий, руки, агент) сначала спрашивает, не сказано ли уже, и просьбу не
   пересказывает. Просьбу, на которую ответил разговор, ведущий (`AiTutorDrive`) второй раз не исполняет. **Характер Claude на службе** — только запись `claude` в
   `kb\tempers.json`; он стоит первым в портрете, и новый промпт с её портретом зовёт `AiLlm.persona` / `brief` (не режет) и `AiLlm.rules`; её реплики через `AiSpeech` не идут
   (`AiTemper.plain`). Паузу «печатает» спутнику с хозяином не возвращать. **Голос**: движок на каждую реплику заново не запускать (`VoiceEngine.Piper`); журнал `piper` на диск не писать.
   Режиссёр сцен (22.12, ADR-0097, ARCHITECTURE 18zzzn; квиз: «одно „да“ на сцену», «кого угодно, и меня тоже», «сильная — только на сцену», «любая просьба в режиме сил»).
   `AiDirector.java` (правило входа, задача агента, одно «да» сцены) — логика, ядро не вызывает; `AiPuppetScene.java` (команда `actor` над «оживлёнными») — тело, семья
   `AiPuppet` (вне семьи — только `AiPuppet.actor`). **Просьбу хозяина в режиме сил, для которой нет одной точной силы, ведёт агент**: новую просьбу силой или действием не
   вписывать; отказ «не умею» модели разговора в режиме сил — ошибка подсказки, а не повод для новой силы. **Цель сцены** (`Puppet.scene`) — единственное исключение из
   «оживлённый не бьёт живых игроков и сторону хозяина»: только цель, названная режиссёром по слову хозяина, только через `AiPuppetScene`; замок `realEpic`, лаборатории и
   не названный хозяином живой игрок остаются; новый путь удара актёра ставится за `AiDirector.needYes`. **Одно «да»** — в памяти, на одну просьбу; «да», сказанное до
   отложенной опасной команды, ничего не одобряет. Агент своих дел не начинает (`CloudTutorDrives = 0`, `CloudTutorAll = false`) — так у владельца, не менять молча.
   Проверка без игры: `powershell -NoProfile -ExecutionPolicy Bypass -File tools\director_test\run.ps1` (22.12: DIRECTOR TEST ALL OK, 68); вместе с ним — `puppet_test`,
   `powers_test`, `quick_test`, `agent_test`, `companion_test`.
   Кристаллы, гемы, Маммоны, катакомбы пачкой, свита (23.12, ADR-0101, ARCHITECTURE 18zzzo). Логика, ядро не вызывают: `AiCrystal.java` (правило «бить
   ли», кандидаты, уровни, конфиг; фасад — вне семьи зовётся только `AiCrystal.*`), `AiCrystalDeal.java` (семья `AiCrystal`: гном, заказы ботов и живого
   игрока, `crystal_orders.json`), `AiSignsMammon.java` (план Merchant of Mammon и Black Marketeer), `AiSignsCrew.java` (своя пачка в катакомбы).
   Тело, ядро разрешено: `AiRaidGuards.java` (свита босса; зовёт только `AiRaid`).
   **Кристаллизация** (24.12, ADR-0103, ARCHITECTURE 18zzzp; квиз 24.12 — заменяет уровни Low / Mid / Top ADR-0101): бот сам бьёт
   **только вещи списка владельца** — одно правило `AiCrystal.refusal` (файл `data\aibots\crystals.json` формата 2, пишет страница
   `crystals.html` через `AiCrystal.saveFromPage`; оружие с SA идёт за своей базой — `AiCrystal.baseOf`, в списке только id баз);
   вне списка — только по заказу живого игрока. Уровни вещей, правило цены «кристаллы дороже вещи» и свой запрет «заточенное / с
   SA бот не бьёт» не вводить (квизы 23.12, 24.12). Кандидаты — только
   `AiCrystal.candidates` (списки SELL / TRADE `AiSocial.sortBag`): новый путь, который ищет, что разбить, мимо него не пишется; тело кристаллизации
   (`crystallizeOwn` / `crystallizeFor`) само спрашивает `AiSocial.keptFromBreak` — новый путь, который уничтожает вещь бота, спрашивает его же.
   `AiCrystalAsk.java` (логика, семья `AiCrystal`, ядро не вызывает): **последнюю вещь места у живого игрока** (нет другой не хуже
   грейдом или ценой — `lastOne`) гном в первом трейде не берёт без его «да» (`sure`; «да» — 5 минут, только названным вещам,
   разбирает код по исходной строке раньше слов заказа); сам у себя гном не спрашивает. Новая строка страницы — только через
   `AiCrystal.listed` (D–S, с названием, не Shadow, не вариант с SA). Иконки вещей — файлы проекта `src\aibots\web\icons`
   (пишет `kb\tools\gen_item_icons.py` из клиента; шаг 09 копирует их со страницами, клиент при сборке не нужен).
   **Заказ живого игрока** — два трейда; долг пишет только `AiCrystalDeal.save` (через `.tmp`), ничего из заказа не бьётся без записи; вещь заказа
   (`AiCrystal.held`) и должные игроку кристаллы (`AiCrystal.owedBy`) — не шмот, не склад, не торговец, не Рынок, не крафт гнома: новый путь, который
   продаёт, сдаёт, тратит или надевает вещь бота, спрашивает оба. Вещь, которую поход не разбил, в Гиран снова не ведёт (`AiCrystal.notBroken`).
   **Black Marketeer** — при нехватке адены и когда лишние AA лежат без дела 48 ч (`AiSignsTrade.aaIdleAge`, поверх перевыставленных лотов);
   снятие SA — только способность чужого вида; неизвестную `AiCraft.saScore` способность не снимать. Продажа гемов / кристаллов за AA не вводится
   (квиз 23.12: AA в датапаке не производится). **Своя пачка в катакомбы** — только `AiSignsCrew`: от 5, лекарь и танк, бафы перед входом; цель
   в подземелье — только за `AiSignsCrew.crowded` (не больше одного свободного агрессивного соседа в 600). **Свита**: цель урона в рейде — только
   `AiRaidGuards.pick` (лекари → самый опасный → меньше HP; свита на 9+ уровней ниже бойца — нет); вернувшаяся свита разворачивает урон с босса
   из пульса (`AiRaid.guardsUp`) — так просил владелец, в тик бота не переносить.
   Уровень бойца рейда — от `Raid.curseLevel` (низший в свите, 25.12, ADR-0118), не от `bossLevel`; кого бьёт босс — только `AiBot.victimOf`; бой
   ждёт `AiRaidReview.START_MANA` (90 %) маны лекарей. Проверка без игры: `tools\crystal_test`, `mammon_test`,
   `raid_guards_test`, `signs_crew_test` (`run.ps1`), вместе с ними — `traders_test`, `luxury_test`, `recipe_fate_test`, `run1220_test`, `console_test`.
   **Список по умолчанию** (24.12, слово владельца) — `kb\crystals_default.json` (выбор владельца, 512 вещей): с него сервер
   пишет `crystals.json`, которого ещё нет, и его ставит кнопка страницы «По умолчанию»; существующий `crystals.json` он не
   перезаписывает никогда. Меняется по слову владельца: список из его `crystals.json` переносится в этот файл.
   Банка HP вне автобоя (25.12, ADR-0121, ARCHITECTURE 18zz; новых файлов нет): пьёт только `AiReflex.potionOnFoot` из `AiBot.pump`; новый побег или
   дорога своей банки не вставляет, `AutoUseTaskManager` на бегу не включает (бафы останавливают). Режим со своими правилами — в `ownPotionRules`.
   Страница списка кристаллизации — `http://127.0.0.1:8787/crystals.html` (ADR-0103): GET ничего не меняет, список и сохранение —
   POST `/api/ai/crystals/list` и `/save`. Проверка без игры: `tools\crystal_test\run.ps1` (24.12: CRYSTAL TEST ALL OK (215); под Node —
   `tools\map_page_test\crystals_check.js`, CRYSTALS CHECK ALL OK (43)); гонять после правок `AiCrystal*`, `AiConsole` (пути
   кристаллов), `crystals.html / crystals.js`, блока «Кристаллизация» в `settings.*`, `kb\gear.json`, папки `icons`.
   Охота, ходьба, спойл и состав ботов (24.12, ADR-0108, ARCHITECTURE 18zzzu; квизы 24.12). Логика, ядро не вызывают:
   `AiHuntPick.java` (выбор моба ботом вне пати: чей моб, можно ли брать, вес, заявки «бегу к мобу», привычка из характера;
   зовёт только `AiHunt`), `AiWalkStyle.java` (только JDK: походка — своя линия, остановки, перебежки, сторона NPC; зовёт только
   `AiMove`), `AiClassMix.java` (доли профессий новых ботов, план пачки), `AiPartyPairs.java` (пати парами: состав пар, план,
   доска лидера; классов ядра нет, пишет доску только `AiHunt`). Тело, ядро разрешено: `AiSpoilRule.java` (Spoil и
   Sweeper только гномам), `AiMobInfo.java` (уровень и значки над именем монстра, окно дропа — три поля `NpcConfig` ядра).
   Оверлей датапака: `src\datapack\scripts\handlers\bypass\npc\NpcViewMod.java` (копия штатного обработчика окна монстра с
   вёрсткой по разделу 4б; классов модуля в ней нет), страницы `src\datapack\html\mods\NpcView\`, окно ГМа
   `src\datapack\html\admin\npcinfo.htm`.
   **Сила пати**: уровень мобов и зону пати считает только `AiHunt.partyWork` / `partyZoneFloor` (средний уровень + бонус
   размера − среднее отставание шмота; не ниже «старший −3»); отставание худшего участника и `AiGroup.levelBonus()` лидеру не
   возвращать (квиз 24.12). **«Свободен ли моб»** — одно понятие: `AiHunt.held` (жертва — только `AiBot.victimOf`, заявки —
   `AiHuntPick.holder`); новый выбор цели охоты спрашивает его, а не `getTarget()` моба. Моба бота лаборатории и моба своей
   стороны не берёт никто (`Held.CLOSED`, `heldBy`); чужого моба — бота (`Held.BOT`) и живого игрока с его стороной: бот из его
   пати, служащая спутница (`Held.PLAYER`, только «наглому» — слово владельца 24.12) — только за `AiRival.dividesPlace` и
   `quarrelHere`. «Тянет ли к занятому мобу» (`AiHuntPick.drawn`) — постоянный ответ пары «бот — моб», не случайность на
   вызов: розетка спрашивает каждые 700 мс. **Удар по одиночке, занявшему моба**, решает одно место — тик охоты
   (`AiHunt.strikesUpstart` → `AiRival.upstart`: оба вне пати, держатель не выше уровнем, все сторожа спора за место);
   выборщик и розетка его не решают; новый путь удара бота по игроку «за моба» мимо `upstart` не писать.
   **Пати парами** (`PartyPairs`): доску пишет только тик охоты лидера-бота (`AiHunt.pairTick`), участники читают её одним
   методом `AiHunt.pairMob` — новый путь, которым участник пати получает цель, зовёт его (сейчас их четыре:
   `AiBot.findThreat`, `AiHunt.assistPick`, `pressTarget`, `AiGoals.idleHunt`); новый «водитель», который сам ставит бойцу
   пати моба (как `AiCombat.peel`), спрашивает `AiHunt.otherPair`. Пати с живым игроком, подземелье Семи Печатей, рейд и
   «пати прижали» — все в одну цель (`AiPartyPairs.whyNot`); доска старше 10 с не действует. Мистик с живым боевым петом и в
   паре берёт нового моба только через розетку (`petLeads`, ADR-0056).
   **Уровень над именем и окно дропа**: поля `NpcConfig.SHOW_NPC_LEVEL / SHOW_NPC_AGGRESSION / ALT_GAME_VIEWNPC` пишет только
   `AiMobInfo.plug` («ключ ИЛИ значение ядра»); `NPC.ini` шагами установки ради этого не править, крючка нет. Копию
   `NpcViewMod` при смене ядра сливать со стоком руками (сторож — хэш стока в `tools\npc_view_test`); её страницы — по
   разделу 4б (сток — таблицы трёх уровней с пустыми ячейками). Кнопки Drop и Spoil окна ГМа стоят у любого NPC: путь списка
   обязан пережить NPC без дропа и без спойла (`sendEmptyDropList`; сток на таком «спойле» бросал исключение).
   **Вар** (квиз 24.12: «живой игрок — враг как любой бот»; правила общие, отдельной ветки для игрока не вводить): цель по
   вару выбирает только `AiClanWar.choose` (первым — варовец, с которым уже дерутся наши: без перевеса, паузы и поверх
   перемирия); смерть от врага по взаимному вару перемирия не подписывает (`AiConflict.warDeath`: уход с места на час,
   `Track.settle`) — правило «одна смерть — час не трогаю сторону» (30.11, 03.12) для вара не возвращать; на смерть по
   взаимному вару (`AiClanCore.warFoes`) клан зовётся на убийцу (`AiClanRecruit.answerWarDeath`, раз в 15 минут на пару);
   дуэль, ивент и Олимпиада — не «драка по вару» (`AiClanWar.fightOn`).
   Выборщик один — тик охоты (`findTarget` → `choosePick`); розетка автоплея (`ownPick`) — только вопросы O(1): обхода мира,
   геодаты и поиска пути в ней не писать. Вес цели считается до сортировки. Свой новый выбор мистик с живым боевым петом целью в `engage` не ставит — его выдаёт
   розетка через `petFirst` (ADR-0056). Широкий поиск (`HuntSearchRange`) — только свой поиск бота (`range >= SEEK_RANGE`);
   поиск «лучшего рядом» остаётся на 1 800. Выбор «как человек» — только у бота вне пати
   (`AiHunt.humanPick`): пати, красный, подземелье Семи Печатей, держатель проклятого оружия выбирают по-прежнему.
   **Походка**: ответы «где идти, когда стоять» — только чистые функции `AiWalkStyle` от зерна бота и зерна похода (на каждом
   тике ответ тот же; случайность в тике не заводить); сдвиг точки сверяет `AiMove.styleShift` через `walkStraight` (стены
   видит), не больше трёх проверок на точку; конец дороги, якорь дороги цели и точная цель не двигаются. Новый повод «боту
   некогда» (бой, побег, служба, приказ) вносится в `AiMove.unhurried` — иначе бот встанет «подумать» посреди дела.
   **Spoil и Sweeper** снимает и возвращает только `AiSpoilRule.apply` (после каждой выдачи умений ядром; снятие —
   `removeSkill(skill, false)`, база мира не пишется); датапак и правило C1 шага 10 ради этого не править. Новый план, который
   рассчитывает на спойл (зона, цель, просьба), спрашивает `AiSpoilRule.canSpoil`; бонус спойла в выборе цели — только знающему
   Spoil. **Класс нового бота** в `roster` и `dynamic` выбирает только `AiClassMix.plan / next` по переписи
   `AiBotManager.callings` (с создающимися, без лабораторий, под `_mixLock`; спутница считается как любой бот); круг `nextRoster` решает только
   равенство, формат `dynamic.json` не менять; вес группы 0 — «не создавать», запасным значением не подменять; `//aibot add` —
   класс по слову ГМа. **Период Семи Печатей** меняет только `AiSigns.change` под `PERIOD_LOCK` (страница, ГМ, хранитель);
   за минуту до смены по календарю модуль период не трогает (`coreChangeDue`); при `SignsAlwaysOpen` кнопка «Следующий
   период» отклоняется и в теле. Ключи `life.ini`: `SignsAlwaysOpen` (false), `SpoilDwarvesOnly` (true), `HumanTargets`
   (true), `HuntSearchRange` (4500; ядро видит не дальше ~4 000), `HumanWalk` (true), десять `Mix…`, `PartyPairs`,
   `ShowMobLevel`, `ShowMobAggro`, `MobDropInfo` (все четыре — true) — все на странице настроек. Не сделано, задачами
   (STATUS): катакомбы для охотничьей пати, гном-спойлер в пати, деление `AiHunt` / `AiMove`.
   Край мира, отагр монстра и уязвимые саппорты (25.12, ADR-0117, ARCHITECTURE 18zzzv; квизы 25.12). Тело, ядро разрешено:
   `AiFrail.java` (уязвимый саппорт: кто, когда уходит, умение остановки, точка бега, бойцы пати). **Край мира**: код, который
   сам выбирает боту точку «прочь от кого-то», спрашивает `AiMove.edgeSafe`; бот у края переносится в город
   (`AiBot.edgeRescue`); за краем штатные пути ядра падают; поводка отхода нет (отклонён владельцем) — не возвращать.
   **Монстр гонится не дальше `MobChaseRange`** (`life.ini`, 10 000 от спавна; 0 — как в ядре): три поля
   `NpcConfig.AGGRO_DISTANCE_CHECK_*` пишет только `AiMobInfo.plugChase`; `NPC.ini` шагами установки ради этого не править,
   крючка нет, своего счётчика расстояния до спавна в модуле не заводить. **Уязвимый саппорт** — только список
   `AiFrail.CLASSES` (слово владельца: Bishop, Prophet, Elven Elder, Shillien Elder, их первые и третьи профессии; Warlock,
   Elemental Summoner, Blade Dancer, Sword Singer, Warcryer, Overlord — не они); вне пати и проигрывая (`AiFrail.losing`) либо
   желая читать свиток под монстрами он не дерётся: `AiFrail.step` (остановить умением, ADR-0126 — бежать от спавна
   монстров — через 90 с релог `AiBot.relog`); новый «водитель», который поворачивает бота на монстров перед чтением
   (`AiHunt.clearChasers`), ставится после ветки `AiFrail.alone`; релог зовёт только она. В пати он кайтит без условий
   скорости и дальней атаки, а при мёртвых бойцах (`AiFrail.fightersDown`) воскрешает под ударом. **Воскрешение**: ждать ли
   лёжа — одно правило `AiRevive.waits`, срок 2 минуты; мёртвый бот отдаёт вещь только в `AiRevive.handOver` (свитки
   воскрешения, `AiSocial.giveFromDead`) — другого пути «мёртвый даёт» не писать; запас свитков — `AiRevive.RES_CARRY` (20),
   докупка только в `AiBrain.planTrip`, поход из-за них не начинается. Проверка без игры: `tools\frail_test\run.ps1`,
   `tools\edge_test\run.ps1`.
   Купоны на оружие (24.12, ADR-0107, ARCHITECTURE 18n; новых файлов нет). **«Нужен ли купон»** — только `AiBrain.couponProduct` (для бота —
   `AiSocial.couponProduct`): новый путь, который уносит на склад, продаёт или меняет купон, спрашивает его. **Теневое оружие** (`Item#isShadowItem`) в
   мирной зоне снято: надевает и снимает его только `AiBot.shadowWatch` и `AiSocial.equipBest`; новое место, которому нужно «оружие бота» (заряды,
   грейд, «оружие отстаёт»), берёт `AiSocial.fightWeapon / weaponGrade`, а не вещь в руке; вещь в руке — `handGrade` (автозаряды). Не точить,
   не аугментировать и не ломать его (слово пользователя участника 24.12). В городе
   у бота всегда целое запасное, тратится начатое (`shadowFirst`); вне города за запасным не ходят — только когда в последнем меньше
   `SHADOW_FRESH_MIN` минут (`couponDue`). Часы «сначала броня» — `AiBrain.shadowCoverHours()` по рейту опыта (6 / 12 / 24), константы не вводить.
   Популярные места охоты (24.12, ADR-0109, ARCHITECTURE 18zzzr): `AiPopular.java` — логика, ядро не вызывает: места `kb\popular_places.json`
   (рукописный: зоны, `from` 25, `to` 30 на `bots` 770 ботов; читать только `AiPopular.from / to` — числа следуют за числом ботов), сдвиг уровней для `AiRoutes.chooseZone`. **«Только пешком» — `AiJourney.NO_TELEPORT`**, не адена 0
   (телепорты между городами бесплатны): дорогу охоты считать с `AiHunt.travelAdena`. **Общий запрет зоны** — только после неудачной ходьбы
   (`blockedZone(…, tried)`); «отсюда дороги нет» — личный запрет. Точка дороги пройдена только по `AiMove.passes`.
   **Предел зоны пати в местах списков** (25.12, ADR-0125, слово пользователя участника): «старший −5» ADR-0108 не действует на популярное место,
   жирную зону и место мобов x2–x4, которое хочет охотник, — там предел одиночки (`AiHunt.chooseZone`: `listFloor`, `AiPopular.listed`,
   аргумент `listMedian` у `AiRoutes.chooseZone`); новый предел зоны для пати спрашивает оба. Свитки воскрешения (ADR-0117) докупаются после
   первого сета мага (`AiFirstSet.due` пуст). Уязвимый саппорт в пати кайтит и без умения по цели (ADR-0117 раньше ADR-0124).
   **Места с жирными мобами** (25.12; HP ×2, `kb\fat_zones.json`, пишет `kb\tools\kb_fat_zones.py`) зовут физа-одиночку и группу, где физов больше
   половины (`AiPopular.Hunter.forFat`); состав группы там — по общей таблице ADR-0114 (ниже). `priority` и `for` («только маги») места ставит человек; зовёт и переросших, слабых — никогда.
   `group: [min, max]` — размер пати места (Cruma Tower 6–9 физов, Sea of Spores до двух магов с заливкой): предел — `AiGroup.placeMax`, сбор заранее —
   `AiPopular.gather`. Занятый профессией бот (`professionFocus`) не зовёт и не вступает: новый путь вступления ставится за эту проверку.
   **Физы без лука и мобы x2–x4** (25.12, ADR-0116): `AiFatMobs.java` — логика, ядро не вызывает; мобы — `kb\fat_mobs.json`. Это вкус бота, а не места: `priority`
   ради него не поднимать (слово пользователя участника). Кто «физы ближнего боя» — только `AiPopular.Hunter.melee`; полное место не тянет (`AiFatMobs.free`).
   Состав пати на спотах (25.12, ADR-0114, ARCHITECTURE 18zzzt): `AiPartyMix.java` (таблица составов) и `AiPartyStats.java` (что пати делает за час,
   `data\aibots\party_stats.jsonl`) — логика, ядро не вызывают. **Вступление бота в пати ботов** решает только `AiGroup.verdictAt`: все 20+ — таблица
   `AiPartyMix.judge` (маги — с заливкой, физы — с хилом), молодые и пачка Семи Печатей — прежний `fit`. Правила — в среднем: новое исключение —
   терпением или удачей внутри `judge`, не путём мимо него. **ШЕ (Shillien Oracle / Elder 20+) одна не качается** — `AiGroup.waitsForParty`; новый
   «водитель» охоты спрашивает его. Припасы — до пати, `AiGroup.affairs`. Prophet — хил только на охоте (`AiGroup.heals`), в
   рейде и осаде — `isHealer`. Рейды, осады, вары и подземелья таблицу не зовут. Данные на поведение не влияют: поправка по ним — отдельное решение.
   Спутники на квест второй профессии (25.12, ADR-0122, ARCHITECTURE 18zzzw): `AiQuestMates.java` — логика, ядро не вызывает. **Квест второй профессии**
   (`AiQuestMates.covers`) смертями не закрывается, не откладывается и не бросается; 3–4 смерти на шаге бот пробует сам, потом до 15 минут зовёт в городе (сторож застоя его пропускает — `waits`; тот же шаг →
   сокланы → прохожие). Квестовый предмет получает добивший: новый путь выбора цели спрашивает `AiQuestMates.handsOff`. Отряд — единственная пати, куда
   занятый профессией бот вступает; таблица составов и `fixLeader` на него не действуют.
   Бот подходит, чтобы ответить (25.12, ADR-0123): `AiApproach.java` — логика, ядро не вызывает. Первая реплика боту — с любого прежнего расстояния, ответ вслух —
   только через `AiApproach.start` (`AiBotManager.TALK_RANGE` 100; на угрозу `AiRival.ANSWER_RANGE` 600): новый диалог бот–бот идёт через него. Дуэли — нет.
   Правки по прогону общей ветки (25.12, ADR-0126, ARCHITECTURE 18zzzx; решения пользователя участника 25.12). Логика, ядро не вызывают:
   `AiPkDropWeigh.java` (взвешивание подбора) и `AiPkDropRally.java` (созыв сокланов за вещью) — семья `AiPkDrop`, вне трёх файлов зовётся только
   `AiPkDrop.*`. **Смертельный моб** (агрессивный, +8 уровней к боту — `AiMove.DEADLY_ABOVE`) — стена, а не цена: новый «водитель» дороги сквозь
   такие круги не ходит и ответ `BLOCKED` не обходит прямой ходьбой; общего запрета места из него не делать (закрытие — личное, 30 минут); мягкая
   цена остаётся только мобам слабее. **К NPC «подойти и сделать»** (телепортист) — `AiMove.goAct`, шага из толпы там нет; новый путь к телепортисту
   идёт через него. **Подбор выпавшего** — только по вердикту `AiPkDropWeigh` (сначала мобы у вещи; звать сокланов — только за дорогим, от 100 000).
   **Уязвимый саппорт** (ADR-0117 в этой части заменён): остановить (root, паралич, оглушение, страх; Sleep — никогда; до 5 попыток: потолок дебафов сервера 25 % не поднимать) → отойти → 15 с без урона →
   релог → `AiBot.lookAround`; релог по-прежнему зовёт только `AiFrail`. **Sleep (1069) нюкерам и суммонерам в планы боя не возвращать** (слово
   пользователя участника; транс саппортов не трогать); `kb\class_combat.json` и `class_tactics.json` правлены вместе с генераторами.
   **Не поднимать под ударом** (слово пользователя участника 25.12): новый путь воскрешения бота спрашивает `AiRevive.underMonsters`.
   **«Дошёл»** — `AiMove.atGoal` (по карте и по высоте, 800): новая проверка прибытия бота одним расстоянием по карте не пишется.
   **Час расходников**: в пати бот идёт с запасом на 60 минут (`AiSupply.shortOf`); заём адены у соклана — только `AiSupplyShare.borrow` (настоящий
   трейд, возврат `repayTick`; ключи `supply.debt` / `supply.lent` карты `career` пишет только он) — бесплатных расходников по-прежнему нет.
   **Часть первого сета мага** — новый путь, который продаёт, выставляет или уносит на склад шмот бота, спрашивает `AiFirstSet.keeps`.
   **После поднятия и память смертей**: `AiAfterRes.java` и `AiDeathMemory.java` — логика, ядро не вызывают. Память смертей — личная (ключ
   `death.memory` карты `career`, пишет только `AiDeathMemory`): общего запрета моба, места или квеста из неё не делать; новый выбор цели охоты
   спрашивает `AiHunt.killedMe` рядом с `tooStrong`; квесты второй профессии память не откладывает (ADR-0122). В город после поднятия — только
   штатным путём (`forceTrip` / `AiErrand`), своего побега `AiAfterRes` не заводит.
   Ключи `life.ini` `SignsDungeons` и `Festival` (оба `true`; страница настроек): новый путь в катакомбы или на Фестиваль спрашивает
   `AiSignsDungeon.on()` / `AiFestival.on()`. Проверка без игры: `tools\deadly_road_test`, `tools\pk_drop_test`, `tools\after_death_test`
   (`run.ps1`; числа — `docs\CHANGELOG.md`, 25.12); вместе с ними — `frail_test`, `supply_test`, `first_set_test`, `signs_test`, `walk_test`.
   Квесты при входе и зал Cruma Tower (25.12, ADR-0127, ARCHITECTURE 18zzzy; новых файлов модуля нет). **Квесты бота** ядро само не загружает
   (`Quest.playerEnter` — только в пакете клиента): после каждого `Player.load` бота их грузит `AiBot.spawn`, до `spawnMe`. **Телепорт в зал, до
   которого ближе дойти** (`AiJourney.sameHall`), планировщик считает ходьбой: новую цепочку «выйти и войти снова» не вводить. Проверка без игры —
   `tools\quest_login_test\run.ps1` (25.12: QUEST LOGIN TEST ALL OK (50)); гонять после правок `AiBot.spawn`, `AiJourney.reach`, `kb\teleports.json`,
   `kb\routes.json`.
   Быстрая охота (25.12, ADR-0129, ARCHITECTURE 18zzzza). `AiLootRules.java` (кто что поднимает, траектория) — только JDK; `AiLoot.java` (сбор
   добычи и подход к мобу по событиям) — тело, ядро разрешено. **Добычу с мобов на охоте и в помощи лидеру поднимает только `AiLoot`** (`minds`), автоплей —
   нет; новый «водитель» охоты уступает `AiHunt.looting().leads()`. Кто в пати берёт предмет — только `AiLootRules.mine`. Периодических проверок ради темпа
   не добавлять: следующее действие ставит предыдущее одним таймером. Следующий моб — через `AiHunt.give` / `takeNext`, не мимо `autoPlayTarget`.
   Ключ — `FastHunt` (`true`). Проверка без игры — `tools\fast_hunt_test\run.ps1` (25.12: FAST HUNT TEST ALL OK (111)); гонять после правок `AiLoot*`,
   `AiHunt` (подбор, `engage`, розетка), `AiMove.pump`, ролей `AiGroup`.
4. Если факт не подтверждён кодом или данными — пометить в ответе как **не проверено**.
5. Не выдумывать содержимое файла, который не открывался в этой сессии.

## 3. Правила против раздувания контекста

1. Datapack XML не открывать целиком — только grep с выводом нескольких строк контекста.
2. Логи сервера: просить у пользователя только фрагмент с ошибкой (стектрейс + 20 строк до).
3. Лимит файла модуля — ~800 строк. При превышении — делить по домену
   (например `AiGoals.java` → `AiGoalsCombat.java` + `AiGoalsEconomy.java`) и обновить ARCHITECTURE.
4. Новые файлы создаются только если это записано в ARCHITECTURE. Новые .md-файлы не плодить:
   документация живёт в `CLAUDE.md`, `docs/ARCHITECTURE.md`, `docs/STATUS.md`, справочнике `docs/GUIDE.md` (раздел 6 п. 2а) и в трёх папках (21.12, ADR-0098, ADR-0099, ADR-0070):
   - `docs/architecture/` — разделы архитектуры, **один раздел — один файл** `<номер>-<тема>.md`; `docs/ARCHITECTURE.md` — вступление
     и оглавление (номер → файл). Номер раздела остаётся адресом («ARCHITECTURE 18zzh» в правилах и коде). Новый раздел — новым
     файлом; раздел, дописанный в `ARCHITECTURE.md` по-старому, выносит в файл `python tools/dev_docs_test/dev_docs.py split`
     (он же пересобирает оглавление и указатель). Правка раздела — в его файле. Оглавление и указатель руками не править;
   - `docs/dev/` — документация для разработчиков (план — ADR-0070); `docs/dev/module-index.md` (файл модуля → разделы, ADR,
     харнессы) собирает `dev_docs.py index`;
   - `docs/status/` — архив `STATUS.md` по месяцам (`ГГГГ-ММ.md`) и список незакрытого из архива `open.md`; переносит туда записи
     журнала и разделы старше 14 дней `python tools/dev_docs_test/dev_docs.py status` (он же пишет блок «Архив» в `STATUS.md`).
     Руками в архиве правят только отметки пунктов: `[ ]` → `[x]` сделано, `[-]` снято, `[>]` возвращено в работу (новая задача —
     в `STATUS.md`); `[~]` → `[x]` — после проверки в игре (раздел 6 п. 1); с датой и словом решившего; `open.md` и блок «Архив»
     руками не править.

   После правки разделов, файлов модуля, ADR или харнессов — `python tools/dev_docs_test/dev_docs.py split`, затем
   `dev_docs.py check` (последняя строка `DEV DOCS CHECK ALL OK (N)`); красный `check` в PR не вливается.
5. Одна сессия = одна задача из STATUS. Не начинать следующий этап, пока текущий не проверен.

## 4. Правила изменений в ядре сервера

1. Правки ядра — только «крючки» (hooks) в 1–3 строки, каждый помечен комментарием `// AIBOTS-HOOK`.
2. Каждый крючок записывается в таблицу «Крючки в ядре» — раздел 7 архитектуры (`docs/architecture/07-*.md`).
3. Стиль кода — как в соседних файлах Mobius (табы, расстановка скобок, именование).
4. Реализации полные, без заглушек и `TODO` вместо логики. Если часть не делается сейчас —
   её нет в коде, а она записана в STATUS как следующая задача.
5. **Новый крючок не называет классы модуля** (с H17; решение владельца 05.12, Core 04.12c). Шаг 09 крючки только добавляет и не убирает (долг #17, общий фикс —
   задача в STATUS): после сборки `dev` и перехода на `main` / `stage` в ядре остаётся крючок новой версии, а модуль — старый; крючок, который зовёт метод модуля,
   ломает сборку ядра. Поэтому крючок — «розетка»: в классе ядра `public static volatile` поле функционального типа JDK (`java.util.function.*`) с типами ядра,
   вызов — только когда поле не `null` (иначе поведение ядра); модуль заполняет поле при старте рефлексией (`getField(...).set(null, ...)`, как `AiSigns` с H9), без
   поля — предупреждение в java0 и работа без крючка. Сменился текст крючка — новый номер (`H17` → `H17a–b`) и в шаге 09 вынуть старую строку перед вставкой.
   H1–H15 не трогать: они зовут методы модуля, которые есть во всех ветках. H16 заменён H16a (Core 07.12: шаг 09 возвращает строку H16 к строке
   ядра и ставит H16a; номер начинается с «H16» — шаг 09 старой ветки читает его как «already present»); H16a и H18 модуль не зовёт. H19a–c (Core 10.12,
   дистанция трейда) — розетка, как H17: модуль заполняет поле в `AiBotManager.plugTradeRange`. H20a–c (Core 12.12, уровень проклятого
   меча для клиента — без ауры) — розетка: поле заполняет `AiBotManager.plugCursedAura`; метку H20 в `RequestJoinParty.java` не ставить
   (`Apply-Hook` ищет там текст «AIBOTS-HOOK H2» и примет её за H2). H22a–c (21.12, ADR-0091; `Creature.java`: свита в покое после широкого
   поиска пути 10 с не ищет новый) — модуль не зовёт. H21 (17.12, ADR-0078; `commons/ui/SplashScreen`: тело таймера
   заставки — в потоке событий AWT, окно сервера висело в дедлоке с консолью) — не розетка: только классы JDK, модуль его не зовёт, как H16a / H18.
6. **Ядро Mobius закреплено** (13.12, квиз владельца, ADR-0060). Коммит и адрес ядра названы в одном месте — `setup\01_core_pin.ps1`
   (`$L2CoreCommit`, `$L2CoreUrl`); в других скриптах `setup\` их не писать (сторож — `tools\setup_test\CorePinTest.ps1`). Шаг 01 ставит
   ровно этот коммит и «последний master» не берёт никогда — запасного пути нет. Установленное другое ядро шаг 01 переключает только
   по метке `setup\logs\09_core_unfit.txt` (её пишет шаг 09, упавший на крючках или на Ant на незакреплённом ядре); `server\`, на
   котором боты уже собирались (`server\game\data\aibots`), и база при этом не трогаются; `server\` чужого ядра без ботов —
   переименованием в `backup\server_other_core_<время>`, не удалением. Переход на новый Mobius — отдельная задача одним разом:
   константа, якоря `Apply-Hook`, «Проверенные API» в STATUS, хэши стока в `tools\aggro_test`, база знаний из датапака.

## 4а. Секреты и аккаунты

1. **Никогда не открывать (stage/read) файлы с паролями:** `server\login\config\Database.ini`,
   `server\game\config\Database.ini`. Править их только скриптами, которые пользователь запускает сам.
2. Пароль root MariaDB вводит пользователь в окне скрипта; он нигде не сохраняется.
3. Ключей и паролей в облаке и в репозитории — никаких. Репозиторий проекта на GitHub — **публичный** (23.12, ADR-0102): перед
   коммитом и PR дифф, текст коммита и PR сверять на личные данные (имя, почта, путь профиля Windows), ключи и пароли; других
   публичных репозиториев и push'ей мимо него нет. Единственный ключ на GitHub — ключ действия `version` (раздел 8 п. 7).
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
   - обновить «Следующая сессия» так, чтобы новый диалог мог начать без этого чата;
   - затем `python tools/dev_docs_test/dev_docs.py status` — старое уходит в архив `docs/status/` (раздел 3 п. 4), и `check`.
2. Архитектура — если изменились файлы модуля, данные, крючки, контракт LLM, структура папок или этапы: правка — в файле раздела
   `docs/architecture/`, новый раздел — новым файлом; затем `dev_docs.py split` и `check` (раздел 3 п. 4).
2а. **Справочник проекта `docs/GUIDE.md`** (24.12, ADR-0104; слово владельца: «должна обновляться после каждого изменения от меня
   или кого-либо из коллабораторов») — если изменилось то, что видит владелец сервера или игрок: команда `//aibot`, фраза или
   слово, которое понимает бот или спутник, ключ настройки или его значение по умолчанию, страница или кнопка, NPC сервера, шаг
   установки, файл данных, правило экономики. Правка справочника — в том же PR, что и код; затем
   `python tools/guide_test/check.py` (последняя строка `GUIDE CHECK ALL OK (N)`; сверяет со справочником ключи `life.ini`,
   команды `//aibot`, страницы и шаги установки); с красной проверкой PR не вливается. Писать коротко и для человека за игрой:
   что сказать или нажать и что будет; «почему» остаётся в ADR, «как внутри» — в разделах архитектуры.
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
  Сборка: `setup\01_setup.bat`. Рабочий сервер: `server\`. Запуск: `start_server.bat`. Ядро — закреплённый коммит `a4c31517`
  (27.10.2026) из `setup\01_core_pin.ps1` (раздел 4 п. 6, ADR-0060); у давно поставивших может стоять другой коммит
  (27.10–12.12) — шаг 09 собирает на нём и пишет в лог строку `NOTE: the server core is …`.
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
  **Core 12.12b (ADR-0054, квиз 12.12): 8B выключена по умолчанию** — запускатель открывает её окно, только если есть `llm\use_8b.txt`
  (любое содержимое) И файл модели; шаг 11 модель качает, метку не создаёт. Без окна 8B истории (биографии, воспоминания, хроника,
  легенды) пишет 4B по одной на свободной линии; `AiLife.storyTurn` — каждый 4-й тик (раз в минуту) при ждущей истории решение бота
  не ставится. Таймаут истории на 4B — `LlmTimeoutSeconds`. Причина: 8B занимала 2,8 ядра 93 % времени ради 21 истории в час.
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
  Исключение — Claude Code в VS Code (05.12, ADR-0029): слой правил ставит `setup\24_litany` из `setup\litany\` (памятка — `setup\litany\README.md`, гайд — `docs\layer_guide.pdf`;
  нет Python 3.10+ — шаг 24 сам зовёт шаг 27, 10.12, ADR-0073;
  откат `24_litany_undo`); на такой машине терминал есть, пункты этого раздела про облако и стейджинг к ней не относятся (`.claude\rules\litany.md`).
  11.12 (ADR-0029, дополнение; триггер — раздел 1, п. 0а): слоя нет (нет `.claude\rules\litany.md` и `.claude\litany-install.json`, есть
  `setup\litany\MANIFEST.json`; у владельца копии правила слоя лежат исходником — условие ложно) — Claude Code в VS Code раз за сессию
  предлагает поставить слой и после «да» запускает `powershell -NoProfile -ExecutionPolicy Bypass -File setup\24_litany.ps1` с закрытым вводом; в вопросе —
  что поставится (слой; без Python 3.10+ — ещё Python 3.15.3 шагом 27); итог — конец `setup\logs\24_litany.log`; после установки — новая сессия.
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
  Области мира для карты — отдельно (11.12, ADR-0048): `python kb\tools\kb_zone_names.py --client client --out kb` → `kb\zone_names.json` (из
  `client\system\zonename-e.dat`; детерминирован, пересборка только при смене клиента; загрузчик — `AiMapZones.regions()`, не AiData).
- Дороги `kb\routes.json` (ARCHITECTURE 17a, ~40 мин в облаке на 2 ядрах): застейджить всю геодату `server\game\data\geodata\*.l2j` (139 файлов, ~600 МБ,
  3 вызова по ≤47 файлов) → `kb_routes.py prepare --kb kb --datapack kb\source\datapack.zip --out work` → `javac` `kb\tools\routegen\RouteGen.java`
  против собранного ядра → `java -Xmx5g --enable-preview -cp <ядро>:. RouteGen <geodata> work\nodes.txt work\pairs.txt work\edges.txt 2 work\water.txt` →
  `kb_routes.py assemble --kb kb --work work --out kb`. Пересобирать при смене геодаты, `hunting_zones.json` или `travel.json`.
- Телепорты `kb\teleports.json` (R5-W, ARCHITECTURE 17c): `python kb\tools\kb_teleports.py --datapack kb\source\datapack.zip --kb kb --out kb` (нужны npcs.json, travel.json).
  Затем цены (Core 07.11b: города 0, остальное 1000): `python kb\tools\teleport_fees.py` — переписывает `kb\teleports.json`, `kb\travel.json` и кладёт изменённые файлы телепортистов
  в `src\datapack\teleporters\**` (ставит `setup\10`). Агрессия мобов в KB — как в ядре: нет `isAggressive` = агрессивный, нужен `aggroRange` > 0 (`kb_load.py`).
  Навыки `kb\actions.json` (R5-S, 18e) пишет Claude руками: действие должно быть в `AiGoals.Action`, иначе карточка не грузится.
  NPC-входы `kb\route_links.json` (11.12, ADR-0049, ARCHITECTURE 17c) — тоже рукописный (`"format": 1`): связи «NPC впускает внутрь» поверх встроенных
  (гиды Семи Печатей из `AiSignsRules.DUNGEONS`); незнакомый type/cond выключает связь, `"off": true` гасит встроенную. Проверка — `tools\route_links_test\run.ps1`.
- План шмота по классу `kb\class_gear.json` (Core 07.11, ARCHITECTURE 18l): `python kb\tools\kb_class_gear.py --kb kb --out kb --datapack kb\source\datapack.zip` (07.11d: купоны и их вещи, 18n) — после `gen_economy.py` (переписывает gear.json:
  убирает вещи петов/мобов, добавляет статы). Таблица ролей и сетов — в самом скрипте (правит Claude). Цены проф — `life.ini` `ProfessionFee1/2/3` (игроки) и `BotProfessionFee1/2/3` (боты), без пересборки, `//aibot reload`.
  Иконки вещей для страниц (24.12, ADR-0103, ARCHITECTURE 18zzzp): `python kb\tools\gen_item_icons.py --kb kb --datapack
  kb\source\datapack.zip --client client --out src\aibots\web\icons` → 1 961 PNG (все предметы, ADR-0110) и `index.json` (вещь D–S → имя файла); нужен клиент
  (`client\systextures\Icon.utx`), запускать только при смене клиента или новых вещах в `kb\gear.json`. Уровней вещей
  `kb\gear_tier.json` (ADR-0101) больше нет.
- Кузнец и ресурсные квесты (Core 14.11, ARCHITECTURE 18r): `python kb\tools\gen_sa.py <datapack> kb` → `kb\special_abilities.json` (SA мультиселлов 1005 / Маммона, распечатка 1002,
  кристаллы душ с ценой ГМ-шопа); `python kb\tools\kb_craft_quests.py <datapack> kb` → `kb\craft_quests.json` (награды 631 / 627 / 640 / 647 из скриптов). `gen_gmshop.py` и `gen_economy.py`
  импортируют `gen_sa.py` (страницы «Soul Crystals» 9100402 и «Crystals D/C/B» 9100403, те же цены в `supplies.json`). Полный `gen_economy.py` перезаписывает gear.json/travel.json — после него
  обязательно `kb_class_gear.py` и `teleport_fees.py`; для одной правки цен брать из его вывода только `supplies.json`.
- Прохождения l2db.ru `kb\l2db_quests.json` (R5-K, 10b): только на ПК пользователя — `setup\12_l2db_import.bat` (Python 3, кэш страниц в `kb\source\l2db`).
  10.12 (ADR-0071): Python нет — шаг 12 сам запускает `setup\27_python` (Python 3.15.3 с python.org для пользователя Windows, закреплённые версия,
  размер и SHA-256, откат `27_python_undo` — только своё); поиск Python — `setup\27_python_find.ps1` (его подключает и мастер, кнопка в шаге «Боты»).
  Проверка без установки: `powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\PythonStepTest.ps1 -TempRoot <пустая папка вне проекта>` —
  поддельные установщик и `python.exe` (`Add-Type`), адрес `http(s)` харнесс не запускает; 10.12: ALL OK, 172 (~2 мин).
- Git (12.12, ADR-0064; 14.12 — дополнение, квиз владельца копии): нет Git — шаги 01 и 23 сами запускают `setup\28_git`: переносной MinGit
  2.56.1 с GitHub (закреплённые адрес, размер и SHA-256) распаковывается в папку проекта `tools\git`, как JDK и Ant; реестр, PATH, переменные
  среды и конфиги git шаг не пишет; ответил любой Git — ничего не качает; откат `28_git_undo` — только своя папка. Поиск Git —
  `setup\28_git_find.ps1` (шаги 01, 23, 28, 07, `00_check` и мастер — кнопка «Скачать Git» без вопроса, строка «Git: в папке проекта»);
  строка `tools\git\cmd\git.exe` в нём — метка «ветка знает `tools\git`»: старые ветки ищут Git только в PATH, переход на ветку без метки
  при MinGit проекта и без Git в новом окне мастер и шаг 23 предупреждают. Проверка без установки и без сети:
  `powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\GitStepTest.ps1 -TempRoot <пустая папка вне проекта>
  [-RealArchive <скачанный MinGit zip>]` — поддельные архивы (хороший, не тот размер / хэш, выход за папку, не та версия) и `git.exe`,
  копии шагов 01 и 23; адреса http(s) харнесс не запускает; 14.12: ALL OK, 146 (с `-RealArchive` — 149, ~1 мин).
- MariaDB (12.12, ADR-0065; временно — до варианта со встроенной базой): нет подходящей MariaDB — кнопка «Установить MariaDB» в шаге мастера
  «База данных» запускает `setup\29_mariadb` (MSI 12.3.4 LTS службой Windows, права только у `msiexec`, пароль root — в окне шага, задаётся
  `ALTER USER` после установки; откат `29_mariadb_undo` — только своё, папка данных остаётся). На ПК с рабочей базой шаг 29 не запускать —
  только в харнессе: `tools\setup_test\MariaDbStepTest.ps1 -TempRoot <пустая папка вне проекта>` (поддельные `msiexec` и MariaDB, порты 47300+,
  пароль ищется во всех файлах); 15.12: ALL OK, 223 (~4 мин). `UpdateWizardTest` при длинном `TEMP` падает «путь длиннее 248» — задавать
  короткую папку.
- План квестов `kb\quest_plan.json` (R3, ARCHITECTURE 17b; 07.11c `NOT_FOR_BOTS`, 07.11d `probe`): `python kb\tools\kb_quest_plan.py --kb kb --src kb\source\datapack.zip --out kb`
  (нужны quests.json, quest_journal.json, npcs.json, items.json). Пересобирать после пересборки KB или клиента.
- Метрика релиза: `python kb\tools\scorecard.py --log server\game\log\aibots\debug.log --kb kb` (застейджить debug.log и kb\npcs.json); цифры — в STATUS.
- Проверка Core 16.11 без игры: харнесс `Core1611Test` в пакете модуля (KB из `data/aibots/kb`): `AiBrain.tripNeed / tripUrgent / planTrip` суммонера (кристаллы 2 000 за 0), `AiBrain.use` / `cheapGood` по всему
  trade.json и gear.json (ни одна часть / рецепт / A+ не SELL — правило до 17.12; с ADR-0078 никому не нужный рецепт D / ресурса — SELL), `AiQuestPlan.Step.pickFor` (#105), `AiCoach.noteDeadly / deadlyLevel`. Достижимость квестов — харнесс `QuestReach2`: для каждого шага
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
  05.12 (ADR-0027): + временные файлы 02 / 02a / 05 в `setup\tmp\<шаг>_<PID>_<старт>` (очистка — только каталоги завершившихся
  `powershell`, имя и время старта процесса, PID 4), версия клиента и `TooOld` ниже 5.5.3 на поддельных exe (`Add-Type`, зависший
  на `--version`), utf8mb4, тексты стопа, порядок разбором AST, имена переменных без учёта регистра — ALL OK, 539.
  05.12 (ADR-0029): + `.bat` шага 24 — 549. 10.12 (ADR-0071): + `.bat` шага 27; шаг 12 — копия с `27_python_find.ps1` и подставным шагом 27
  (настоящий в копию не кладётся), Python копии — тот же — ALL OK, 560; со свежим `dev` (PR #22: `.bat` шага 25 голоса) — 570.
- Проверка обновления из git без его запуска (02.12, ADR-0010): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\UpdateTest.ps1` — шаг
  `setup\23_update.ps1` + движок `23_update_tree.ps1` настоящими запусками на временных git-репо (bare «основной репо», `-RepoUrl`, `-SkipBuild`; запущенный сервер —
  подменой `Get-CimInstance`, занятый jar — `FileShare.None`): ветка `main` / `stage` / `dev`, ZIP → git-копия, снимок и возврат, столкновения «файл ↔ папка», занятые
  файлы, обрывы (`die` по строке лога), откат, замки 09 / 23, статическая проверка (нет `checkout` / `reset` / `-f` / `--hard`). Детерминированно: обёртка шага подменяет
  `Start-Sleep` и `Add-Content` (действие по строке лога: `release`, `hold:`, `write:`, `die`), «как было» — хэш дерева. Нужен git. 02.12: ALL OK, 171.
  03.12 (ADR-0020): + «не правки» — ZIP цели поверх git-копии, только концы строк, откат git / ZIP с CRLF, «вечное M» (`.gitattributes` + CRLF-блоб) после переключения;
  остаются правками — настоящая правка рядом, правка в индексе, смена режима, ссылка, двоичный файл, удалённый файл цели; файл > 256 МБ без нормализации (лимит
  параметром) — ALL OK, 214. 03.12 (ADR-0021): + `-WorldCopy` / `-RestoreWorld` настоящими запусками (возврат, обрыв и повтор, отказ до изменений —
  «not returned», без команды доведения), лишний оверлей и его доделка, долг сборки, номер формата мира — ALL OK, 316.
  05.12 (ADR-0027): + `setup\tmp` в подпапке запуска — не лишние файлы — ALL OK, 319.
  `tools\setup_test\WorldTest.ps1` (03.12, ADR-0021) — мир ботов `setup\23_world.ps1` на временных папках: части мира против всех путей `data\aibots` модуля, копия
  (`.part` → целая, без kb / map / map_cache), список и копия ухода, возврат с объединением памяти, учёт только с `-Ledger`, обрыв и повтор, ссылки, неполные копии,
  пути вне `backup\` — ALL OK, 90. 11.12 (квиз владельца копии): `cloud_usage.json` — «настройки», `companion.json` — «учёт»; пути модуля берутся и из
  `static final String …FILE… = "<имя>"` в классе с голой папкой `Path.of("data", "aibots")` (так задан `companion.json`) — 33 пути, ALL OK, 90.
  14.12 (квиз владельца копии, ADR-0021): `hotspots.json` — «дороги», `quest_log.json` — «душа», `questlab.json` — «учёт», `reports\` — производное, не копируется — 37 путей, ALL OK, 91.
  16.12 (квиз владельца копии, ADR-0021): `goal_roads_found.json` — «дороги», `dynamic.json` — «учёт», `traders.json` — «настройки» — 40 путей, ALL OK, 91.
  `tools\setup_test\UpdateWizardTest.ps1` — функции мастера `setup\00_wizard.ps1` + `00_wizard_steps.ps1` (до 02.12 — один `20_wizard.ps1`) разбором, копии
  `Invoke-L2Git` и функций замка, тексты ru = en, `.bat` блоком в скобках, ASCII шагов, совпадения имён через подключение точкой: ALL OK, 91.
  03.12 (ADR-0016, ADR-0017): + запись сборки `setup\09_build_record.ps1` на временных проектах (случай ZIP: время старше, другое содержимое), шаги 4 / 6 / 7
  на поддельных состояниях, состояние `Fire.dll` с мемо, запуск `00_wizard.ps1 -SmokeTest` (каждая кнопка видна на двух размерах окна; порча — полоса 42 px) — ALL OK, 162.
  03.12 (ADR-0018): + текущая ветка — текст состояния шага 8 и заголовки на поддельных состояниях, худший набор кнопок вызовом; `-SmokeTest` меряет тексты
  списка и заголовки шагов (шаг 8 — поддельные состояния с кодом `stage`); порчи — колонки 170 / 168, окно 860 × 560, заголовок всегда с «сейчас» — ALL OK, 203.
  03.12 (ADR-0021): + `setup\00_wizard_world.ps1` — возраст ветки (SHA, мемо без сбоев), кнопка перехода (вперёд / старее / неизвестно, копия ухода), предупреждение
  при уходе на менее стабильную ветку (12 случаев × 5 видов вопроса, абзац после первой строки), аргументы в кавычках, копии с `"` / `%` не предлагаются,
  кнопка возврата, подсказка `h_world_stopped` только при начатом возврате; `-SmokeTest` — 20 окон мира на двух размерах (клиент ≤ 520, минимум ≤ 480) — ALL OK, 298.
  04.12 (ADR-0021, дополнение): + отпечаток файлов мастера (SHA-256 с LF, повторный снимок только при непрочитанном файле), страж кнопки и
  повторная сверка перед запуском, файлы отпечатка ничего не подключают, совет про `23_update_undo.bat`; `-SmokeTest` — устаревший вид (32 шага
  без кнопок, строка видна целиком) — ALL OK, 370. 05.12 (ADR-0027): + строка «найденные слишком старые» только при всех старых — ALL OK, 380.
  10.12 (ADR-0071): + шаг «Боты» — кнопка шага 12 и строка о Python на 48 поддельных состояниях (статус не зависит от Python, `confirm` при `none` /
  `store`), счёт квестов `kb\l2db_quests.json`, `27_python_find.ps1` в отпечатке, имена функций восьми подключаемых файлов не повторяются — ALL OK, 412.
  10.12 (ADR-0072): + шаг 9 «Голос и спутники» (`setup\00_wizard_voice.ps1`) на 576 поддельных состояниях, его состояние на временных
  проектах (замок помощника, поддельный `piper.exe`, `MapPort` по правилу `AiLife`, `TcpListener`), вид кнопки `open` (только `127.0.0.1`
  и `.pdf` / `.html`; сбой — строка статуса), проба замка `Test-L2StepLock` всех четырёх копий — 200 + 200 вызовов в свежем PowerShell 5.1
  (типизированный `catch` после компиляции функции не ловил обёртку — замок «свободен»); smoke — 9 шагов — ALL OK, 473.
  14.12 (ADR-0072, дополнение): «Голос и спутники» — шестой шаг, под «5. Нейросеть» (до 14.12 — девятый); харнесс сверяет порядок шагов
  целиком и номера заголовков 1–9 по порядку (ru, en) — ALL OK, 529 (вместе с MinGit шага 28, ADR-0064).
  16.12 (ADR-0043, дополнение): + русский чат в шаге 7 (строки и кнопки на поддельных состояниях, статус шага от него не зависит) — ALL OK, 555.
- Проверка номера версии (04.12, ADR-0025): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\VersionTest.ps1` — функции
  `setup\00_version.ps1` разбором (номер, сравнение четвёркой, следующий номер, номер из коммита) с порчами; помощник GitHub `tools\version_bump.ps1`
  настоящими запусками на временных git-репо (bare «origin»): первый номер, `.2`, следующий день, номер до push выше нынешнего, битый номер,
  «уже под подъёмом», отказ push (серверный крючок) и повтор, сухой прогон; действие `.github\workflows\version.yml` — по тексту с порчами;
  проект — ветка не меняет `VERSION`. Не зависит от концов строк — ALL OK, 99. 23.12 (ADR-0102): + «на собственном коммите — ничего»
  (с порчей), в тексте действия — `paths-ignore`, `contents: read`, окружение `version-bump` и ключ — ALL OK, 113. Гонять после правок
  `version.yml` и `version_bump.ps1`; push ключом и правило ветки проверяются только на GitHub.
- Проверка закрепления ядра без сети (13.12, ADR-0060): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\CorePinTest.ps1` —
  настоящие шаги 01 и 09 (копии) на временных проектах против локального bare-«Mobius» с тремя коммитами (закреплённый — не последний;
  у последнего нет якоря H2; боковой — с целыми якорями, для сбоя Ant), JDK и Ant — подмены: установка с нуля, повтор без сети, чужое ядро без метки, упавший шаг 09 → совет и
  метка, переключение (отложенный `server\`, метка базы, старый zip, копия модуля), боты уже собирались, занятый файл, обрывы
  после откладывания и после checkout, метка чужого дерева и битая, сервер не отдал коммит, метка без дерева, «сервер запущен»,
  оборванный первый checkout, «сервер запущен» в ветках переключения, удачный шаг 09 снимает метку, дерево без `.git`, причина
  `ant`, HEAD не через `git -C`; сверка исходников (коммит и адрес
  только в `01_core_pin.ps1`, имя метки в мастере, тексты ru = en); порчи пин-файла. Нужен git. 13.12: CORE PIN TEST ALL OK (74).
  Гонять после правок `setup\01_core_pin.ps1`, секции ядра шага 01, блока «core pin» шага 09, шага 1 мастера. Настоящий GitLab
  харнесс не трогает.
- Наборы `tools\setup_test` сверять на чистой копии коммита (CRLF) с длинным `%TEMP%` (13.12): в рабочем дереве с LF
  `SetupFilesTest` молча пропускает `.bat` (226 проверок вместо 381), `UpdateWizardTest` падает на 8; при `%TEMP%` в виде 8.3
  `UpdateTest` даёт 42 ложных провала. Перед прогоном — `$env:TEMP = (Get-Item -LiteralPath $env:TEMP).FullName`.
  `RulesKeepTest` и `UpdateTest` бывают случайно «красными» (1–4 проверки, на каждом прогоне другие, и на нетронутой ветке
  тоже): шаг теряет строки лога на `Add-Content` (`Stream was not readable`, чужое чтение свежего файла) — дефект шагов, не
  правки (задача в STATUS, ADR-0060 «Нестабильные наборы»); сверка — прогон копии харнесса с дозаписью через
  `[IO.File]::AppendAllText` с повтором в обёртке шага.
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
- Проверка русского чата без игры (16.12, ADR-0043, дополнение): `powershell -NoProfile -ExecutionPolicy Bypass -File
  tools\client_ru_test\ClientRuTest.ps1 [-TempRoot <пустая папка вне проекта>]` — состояние `setup\26_client_ru_state.ps1` на выдуманных
  клиентах против настоящего шага 26 (`-Check`, включение, откат): мастер дал кнопку — шаг обязан дойти до конца. Настоящий клиент и сеть не
  трогает. ALL OK, 108. Гонять после правок `26_client_ru.ps1`, `26_client_ru_state.ps1`: признаки «стоковый / изменён» записаны в обоих.
- Проверка ожидания окна NPC без игры (Core 01.12): харнесс `tools\signs_test\SignsWindowTest.java` (пакет модуля) — `AiSigns.windowStep` (клик → ожидание окна до 6 с →
  второй клик → отказ) и конструкторы `AiSigns.Stop`; без БД, KB и датапака. Запуск как у `ConflictTest`: `javac -d <out> -cp <классы модуля>;L2J_Mobius\build\bin
  tools\signs_test\SignsWindowTest.java`, `java -cp <out>;<то же> ...aibots.SignsWindowTest`. 01.12: ALL OK, 16. Окно NPC со скриптом first-talk приходит боту из другого
  потока (`NpcClick` → `notifyEventAsync`): нажимать кнопку в тике клика нельзя — ждать `AiAct.dialogSince` (STATUS «Core 01.12»). Core 01.12b — тот же харнесс проверяет и
  `AiSignsDungeon` (`dungeonFit`, места подземелья, `outingEnd` / `endOf`, `prepStep`, путь красного имени мимо города): ALL OK, 69 (11.12: 70). Classpath: классы модуля раньше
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
  tools\setup_test\RatesTest.ps1` (итоговые рейты шага 16 разбором AST, текст шага 10 — ALL OK, 60; 19.12, ADR-0083: + паритет
  дропа и спойла с опытом в шагах 10 и 16 — ALL OK, 112). Java в PowerShell запускать через `cmd /c`: аргумент
  `-Dstdout.encoding=UTF-8` при прямом вызове уезжает в имя класса.
- Проверка Core 07.12 без игры: `tools\supply_test\SupplyTest.java` (запуск из `server\game` — KB; банки HP одной линией, замена, пауза 2 ч, обмен 10–30 % — ALL OK, 147), `tools\trip_seller_test\TripSellerTest.java` (`AiTrip.sellerTown`, `flightItems` — ALL OK, 19), `tools\world_health_test\WorldHealthTest.java` (запуск из ПУСТОЙ папки — пишет `data\aibots`; пороги «больного мира», настоящий дедлок двух потоков, `AiBotManager.coreStopping` на классе `Shutdown` из `server\libs`, хранилище спорных — ALL OK, 74). Компилировать только JDK 27 (`tools\jdk-27+35`; в `tools` есть и более старый JDK — им `GameServer.jar` не читается). Крючки без сборки ядра: блок шага 09 (`Apply-Hook` + строки H16a / H18) выполнить на копиях файлов из `git -C L2J_Mobius show HEAD:<путь>` и собрать их против `server\libs\*`.

- Проверка Core 08.12 без игры: `powershell -NoProfile -ExecutionPolicy Bypass -File tools\outfit_test\run.ps1 [-DepsRoot <папка с
  tools\jdk-27* и server\>]` (сам собирает модуль JDK 27; 16.12 — и `DevotionTest`, ADR-0077; `OutfitFitTest` 61,
  `OutfitPickTest` 77, `OutfitWireTest` 56, `OutfitAskTest` 25 — заглушка ЛЛМ на своих свободных портах, нужен Python; `ScoreDump` — оценки профилей без выбора
  равны HEAD, исходники HEAD берутся `git archive --format=zip`), `tools\aggro_test\run.ps1` (скрипты эффектов «как сервер» + `AggroRuleTest` — ALL OK, 47),
  `python tools\class_gear_table_test\check.py` (ALL OK, 9097). Харнессам с KB из `server\game` до шага 09 подкладывать новый `kb\class_gear.json` во временную копию.
- Проверка спутника игрока без игры (09.12, ADR-0036): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\companion_test\run.ps1` (сам собирает
  модуль JDK 27; фразы, файл состояния, правила прихода, выбор точки, «хозяин вышел / вернулся», «свободна = нейтрально», белый список врезок по
  тексту исходников — ALL OK, 230). Java-харнессы запускать `tools\jdk-27+35\bin\java.exe`: `java` из PATH — Java 21 и классы JDK 27 не читает.
  Гайд игроку — `docs\companion_guide.html` → `.pdf` (печать — ARCHITECTURE 18zzh).
- Проверка спутников, этап 2, без игры (09.12, ADR-0037; каждый `run.ps1` сам собирает модуль JDK 27): `tools\companion_test\run.ps1` (фразы и режимы,
  формат 2 и перенос с формата 1, служба, белый список врезок), `tools\cloud_test\run.ps1` (оба вида облака на заглушке `fake_cloud.py` — нужен Python;
  схема, учёт и лимиты, ключ в тестовом хранилище `-Daibots.vault`), `tools\powers_test\run.ps1` (каталог, аргументы, «никогда», «да»),
  `tools\voice_test\run.ps1` (сервер голоса и помощник в режиме `--test-seconds`, без микрофона и звука), `tools\console_test\run.ps1` (пути страницы,
  «только POST», ключ не возвращается), `tools\puppet_test\run.ps1` (команды, имена, пределы, родители «мозгов» по тексту ядра),
  `tools\witness_test\run.ps1`, `tools\wiring_test\run.ps1` (врезки в `AiLlm` / `AiTools` / `AiGoals` по тексту исходников). Числа проверок — STATUS.
  Настоящие облака, веб-поиск, микрофон и звук харнессы не трогают: харнесс, который ходит в сеть или тратит деньги облака, не писать.
  Порт 8791 — распознавание речи голосового помощника (`voice\voice.ini` `WhisperPort`). Страница настроек — `http://127.0.0.1:8787/ai.html`.
- Проверка спутников, этап 3, без игры (10.12, ADR-0038; `run.ps1` сам собирает модуль JDK 27): `tools\translit_test\run.ps1` (признак русского
  транслита и перевод; английское, ники и кириллица не трогаются), `tools\temper_test\run.ps1` (библиотека нравов на настоящем `kb\tempers.json`, выбор,
  мат; `-OwnOnly` — без сборки остального модуля), `tools\banter_test\run.ps1` (расписание на своих часах, участники, темы, разбор ответа и просьбы,
  отмена), `python tools\epic_double_test\check.py` (двойники: json и XML оверлея против `kb\source\datapack.zip`, XSD — `XsdCheck.java`), а также
  дополненные `companion_test` (зов, дом, «перенесли», нрав бота), `puppet_test` (действия, умения, помощь, эпик), `powers_test` (воплощение силой),
  `wiring_test` (транслит только в промпт, право на силы по исходной строке, болтовня в тике и чате), `console_test`, `voice_test` (права, замок, журнал
  без текста речи). Числа проверок — STATUS. Окно прав Windows, кнопка в игре, двойник в мире и болтовня в чате проверяются только в игре.
- Проверка правок по второму запуску без игры (10.12, ADR-0039): `tools\quick_test\run.ps1` (разбор быстрых приказов на строках из лога, словарь
  существ на настоящих `kb\npc_aliases.json` и `kb\npcs.json`, вопрос «кого именно» на своих часах), а также дополненные `companion_test` (ближняя точка
  прыжка, пересчёт дистанции, лимитер), `voice_test` (режимы, `WhisperKey`, память адресата), `puppet_test` (`PuppetStrikeTest`: приказы умений, кого
  бьёт массовый удар), `python tools\epic_double_test\check.py` (пятая колонка массовых умений), `powers_test`, `wiring_test`. Занята ли «+» в клиенте,
  анимация и урон массового удара, прыжок к хозяину проверяются только в игре.
- Проверка достижимости мира без игры (11.12, ADR-0044): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\reach_test\run.ps1` — оффлайн-верификатор:
  геодата + KB, пары шагов quest_plan (AiPath ≤ 9000, дальше граф; hunt/kill — до 4 точек спавна) и зоны (путь от каждого города как `chooseZone`, плотность узлов,
  последняя миля), отчёт `tools\reach_test\out\reach_report.json` + `REACH DONE pairs=N ok=N fail=N`. Гонять после пересборки `routes.json`, правок дорог и смены
  геодаты; цифры — в STATUS. 11.12 (новый граф ADR-0045): pairs 2689, ok 2545, fail 144. Падающий сегмент выученной дороги перепроверяется AiPath
  (обход — не поломка); --prune чистит только вердикты STALE / STALE_ROAD / ESCAPABLE / BROKEN / BROKEN_LAST_MILE, при остановленном сервере.
  11.12 (ADR-0049): зона, чей лучший путь кончается NPC-входом (нога ENTER), — вердикт `VIA_ENTRANCE` (не ok и не провал), счётчик `viaEntrance=N` в `REACH DONE`;
  с этой волны pairs = ok + fail + viaEntrance — старые цифры сравнивать с поправкой.
- Проверка NPC-входов без игры (11.12, ADR-0049): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\route_links_test\run.ps1` — встроенные связи
  гидов Семи Печатей (14 подземелий × 11 городов), терминальность ENTER (нет транзита, телепорта изнутри и петли «SoE и снова войти»), файл
  `kb\route_links.json` поверх встроенных (`"off"`, незнакомые type/cond, отрицательный fee, битый JSON), advance без исполнителя — FAILED без
  исключения, сверка копии `GUIDE_TOWNS` с текстом `src\datapack\...\SevenSignsGuides.java`, `AiSignsDungeon.dungeonOf`; графы дорог синтетические,
  без БД и датапака. 11.12: ROUTE LINKS TEST ALL OK, 73. Гонять после правок `AiJourney` / `AiSignsDungeon` / `route_links.json` / жрецов в
  `SevenSignsGuides.java` (переоформление строк PRIESTS уронит разбор блока 7 — поправить разбор в харнессе).
- Проверка областей карты без игры (11.12, ADR-0048): `python tools\map_zones_test\check.py` — повторный разбор настоящего `client\system\zonename-e.dat`
  (раскладкой записи и функцией генератора), посверка каждого поля `kb\zone_names.json`, sha1 источника, свойства городов/территорий, детерминизм повторного
  прогона байт-в-байт. 11.12: ALL OK, 3861. Гонять после смены клиента и правок `kb_zone_names.py`. `/api/peace` без игры не проверяется (нужен ZoneManager) —
  браузер за владельцем.
- Проверка человечной ходьбы без игры (11.12, ADR-0046): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\walk_test\run.ps1` — срезание
  углов (`AiMove.cutAhead`), свои полосы (`laneSlot`/`laneShift`), веер follow (`AiMove.fanOffset`/`fanPoint`; водитель — `AiHunt.followLeader`), шаг из толпы (`AiMove.sideStep`) на настоящей
  геодате (регион 22_22). 11.12: WALK TEST ALL OK, 72. После правок AiMove / AiHunt / AiGroup гонять также press_test, feud_test, companion_test.
- Проверка чтения целей без замка (11.12, ADR-0050): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\goals_lock_test\run.ps1` — сам собирает модуль
  JDK 27; крест двух мониторов (дедлок 11.12: `hasStep` чужого бота из-под своего монитора целей), чтения для чужого бота (`hasStep` / `stepPlayer` / `getMode` /
  `getModePlayer` / `isOnTrip`) не `synchronized` (рефлексия), гонка замены плана под лок-фри читателем. 11.12: GOALS LOCK TEST ALL OK, 38. Гонять после правок
  `AiGoals`; новый межботовый читатель целей обязан остаться лок-фри (`_current` volatile, `_plan` — ConcurrentLinkedDeque, запись — под монитором).
- Проверка Core 11.12c без игры (ADR-0052; каждый `run.ps1` сам собирает модуль JDK 27): `tools\sweep_test\run.ps1` (решение шага свипа
  `AiReflex.sweepStep` и сценарии по времени), `tools\gm_price_test\run.ps1` (потолок цены ГМ-шопа `AiBazaar.gmCap / underGm / worthUnderGm`,
  сборка индекса `AiMultisell.gmPriceIndex`), `tools\add_cmd_test\run.ps1` (`AiCareer.rosterClass` — профессия по слову ГМа). 11.12: SWEEP TEST
  ALL OK, 46; GM PRICE TEST ALL OK, 41; ADD CMD TEST ALL OK, 175. Очередь свипа, таймер, рефлексия на
  `MultisellData._entries` и запрет предметов в стане проверяются только в игре.
- Проверка Core 12.12 без игры (ADR-0053): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\cursed_aura_test\run.ps1` — сам
  собирает модуль JDK 27 в `tools\cursed_aura_test\build`; правило настройки `CursedAura` (по умолчанию, `true` / `false` / мусор / нет
  ключа, уровни 0–10), три `Apply-Hook` H20 из шага 09 на копиях файлов ядра (git HEAD и рабочее дерево — после сборки там крючок уже
  стоит), компиляция трёх правленых файлов одной командой, розетка на правленом и на стоковом ядре. 12.12: CURSED AURA TEST ALL OK, 177.
  Гонять после правок H20 в шаге 09, `AiLife` (ключ), `AiCursed.auraSync`. Аура в игре и вылет клиента проверяются только в игре.
- Проверка Core 12.12b без игры (ADR-0054): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\perf_test\run.ps1` — сам собирает
  модуль JDK 27 в `tools\perf_test\build`, KB — копия `kb\*.json`, правки дорог и ловушки — копии с сервера (только чтение). Опора —
  поиск «как до ADR-0054», скопированный в харнесс: поля `AiRoutes.bandField / nodeField`, планы `plan`, `offroad`, таблица цен рёбер
  сверяются бит в бит на настоящем графе; кэш (второй запрос, предел 256, штамп после ловушки / перезагрузки дорог / KB / городов,
  читатели против писателя), клетки индекса NPC, ход историй, запускатель моделей по тексту; печатает время поиска. 12.12: PERF TEST
  ALL OK, 525 (старый поиск 16,5 мс на поле, новый 2,7 мс, из кэша ~0,0001 мс; 11 «порч» в копиях исходников пойманы все). Гонять после правок `AiRoutes` (поиск, цены, кэш),
  `AiSocial.findNpc`, `AiLife.storyTurn`, `llm\start_llm.bat`. Около минуты, занимает весь процессор — при остановленном сервере.
- Проверка Core 12.12c без игры (ADR-0055): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\hunt_fixes_test\run.ps1` — сам
  собирает модуль JDK 27 в `tools\hunt_fixes_test\build`; правила рук и маны держателя проклятого оружия, запрет старта автоплея
  при чтении, повтор чтения, точки возврата настоящего датапака (`kb\source\datapack.zip`: `mapregion\*.xml`, `zones\respawn.xml`)
  против городов `kb\travel.json` (радиус `LANDING_TOWN` стоит в измеренном разрыве 5 600–7 200), уровень 12 и мирные зоны,
  геометрия мест вокруг моба, слова согласия, врезки по тексту исходников. 12.12: HUNT FIXES TEST ALL OK, 295 (14 «порч» в копиях
  исходников пойманы все). Гонять после правок `AiTacticsPos.huntSpread`, путей переодевания, побега (`AiBot`, `AiTrip`, `AiHunt`,
  `AiErrand`), `AiRival`, `AiClanRecruit`, а также после смены датапака или `kb\travel.json`. Шаг в игре, чтение на краю поляны и
  вступление в клан по слову проверяются только в игре.
- Проверка Core 12.12d без игры (ADR-0056): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\quest_work_test\run.ps1` — сам
  собирает модуль JDK 27 в `tools\quest_work_test\build`; чистые правила: прогресс и таймауты квеста, проходы против «закрыт для
  всех», толпа, мобы недостающих предметов, точки по спавнам, проба мобов скрипта, предел паузы, трое к проклятому мечу, прибытие
  по этажу, телепорт «туда, где стою», пет первым. 12.12: QUEST WORK TEST ALL OK (94); тот же запуск гоняет `ThresholdTest` (порог лавки Harmony на
  геодате `19_21` с сервера, нет файла — пропуск) — THRESHOLD TEST ALL OK (36). Гонять после правок `AiQuestWork`, `AiQuest`
  (таймер, проба, толпа), `AiPath.threshold`, `AiMove.crossThreshold`, `AiCursed.pickFetchers`, `AiJourney.roundTrip`, `AiHunt.petFirst`. Проба в мире, ротация умений,
  переход порога ботом и подбор меча проверяются только в игре.
- Проверка итерации 1 плана 12.12e без игры (13.12, ADR-0058; каждый `run.ps1` сам собирает модуль JDK 27 в свою `build`,
  запуск — `powershell -NoProfile -ExecutionPolicy Bypass -File tools\<имя>\run.ps1`): `tools\clan_academy_test` (подразделения,
  ранги, таблица ученика `partOpen`, исходы выпуска, врезки по тексту исходников), `tools\raid_orders_test` (слова приказов
  рейда — русский, транслит, английский, «не приказы»; восемь старых команд главы кириллицей и латиницей; фазы отмены и смены,
  следующий босс, ответы, HTML строки рейда на 620 и 950, врезки), `tools\manor_seed_test` (правила семян и Harvester на числах,
  врезки по тексту `AiManor` + `AiManorTown` + `AiBag`), `tools\lot_merge_test` (план склейки лотов, долив, врезки в
  `AiBazaarBot`), `tools\quest_work_test` (+ сигнал `TROUBLE`, «общего запрета нет» по тексту). Числа проверок — STATUS
  «Итерация 1 плана 12.12e». Гонять после правок `AiClanCore` / `AiClan` / `AiClanLife` / `AiClanRecruit` (академия),
  `AiRaid` / `AiClanTalk` / `AiClanBoard` (приказы рейда, слова главы), `AiManor` / `AiManorTown` / `AiBag` (семена),
  `AiBazaar` / `AiBazaarBot` (лоты), `AiQuest` / `AiQuestWork`. Вступление в академию окном клиента, выпуск, отмена и смена
  босса в мире, кнопки доски, склейка на живом Рынке проверяются только в игре. `tools\clan_trial_test`: блок H19 падает на
  4 проверках, если шаг 09 на этой машине уже ставил крючок в дерево ядра (задача в STATUS; `ClanTrialTest` при этом зелёный).
- Проверка итерации 2 плана 12.12e без игры (13.12, ADR-0059; каждый `run.ps1` сам собирает модуль JDK 27 в свою `build`,
  запуск — `powershell -NoProfile -ExecutionPolicy Bypass -File tools\<имя>\run.ps1`): `tools\quest_lab_test` (подбор персонажа
  по плану каждого квеста, набор по уровню, матрица на своих часах, вердикты и коды, файл `questlab.json` с перезапуском и
  списком уборки, изоляция по тексту исходников), `tools\quest_log_test` (журнал квестов: события, счётчики, кольцо, файл,
  JSON страницы, навязанный квест по тексту), `tools\walls_test` (геометрия стены, окно высоты, индекс, правки `move` / `block`
  в одну сторону / срез рёбер, врезки в `AiPath` / `AiMove` / `AiRoutes`), `tools\hotspot_test` (горячие точки и детектор
  разворотов на своих часах, «мусор» выученных дорог, отложенная запись в обоих режимах, сбой записи, дорога сквозь стену),
  `tools\map_api_test` (ручки `AiMapApi`: пути, «только POST», белый список отчётов, слова команды лаборатории). Страницы
  редактора — под Node: `node tools\map_page_test\quests_check.js`, `node tools\map_page_test\map_tools_check.js` и
  `node --check` трёх скриптов `src\aibots\web`. Числа проверок — STATUS «Итерация 2 плана 12.12e». Гонять после правок
  `AiQuestLab*` / `AiQuestLog` / `AiQuest` (навязанный квест, точки событий), `AiWalls` / `AiRouteEdits` / `AiRoutes.applyEdits` /
  `AiPath` / `AiMove` (стены), `AiLearned*` / `AiHotspots`, `AiMapApi` / `AiMap`, файлов `src\aibots\web`. Матрица в мире,
  страницы в браузере, стена на живом сервере и строки `RAID` проверяются только в игре.
- Оффлайн-инструменты итерации 2 (только при остановленном сервере; пишут в `tools\<имя>\out\`, ключ `-Publish` кладёт копию
  отчёта в `server\game\data\aibots\reports\` для страницы редактора): `tools\coverage_test\run.ps1 -Mode coverage | edges | all
  [-Regions "22_22,…"] [-Publish]` — покрытие мира графом и проверка всех рёбер геодатой (последние строки `COVERAGE DONE …` /
  `EDGES DONE …`; `-SelfTest` — проверка самого инструмента на малом мире); `tools\quest_audit_test\run.ps1 [-Publish]` — аудит
  `quest_plan.json` (Python; читает `tools\reach_test\out\reach_report.json` — сначала свежий `reach_test`; последняя строка
  `QUEST AUDIT DONE …`). Гонять после пересборки `routes.json`, правок дорог и стен, смены геодаты, пересборки `quest_plan.json`.
- Проверка дорог целей и очереди разборов без игры (14.12, ADR-0061, ADR-0062; каждый `run.ps1` сам собирает модуль JDK 27 в
  свою `build`, запуск — `powershell -NoProfile -ExecutionPolicy Bypass -File tools\<имя>\run.ps1`): `tools\coach_wait_test`
  (шаг ожидания разбора на своих часах), `tools\move_stuck_test` (эпизоды остановок, порог `REPEATED`, возврат обхода на
  дорогу), `tools\goal_roads_load_test` (чтение обоих файлов, формат, якоря, стены), `tools\goal_roads_plan_test` (цена и
  выходы, план до цели, сбор рейда), `tools\goal_roads_pierce_test` (дозапись на своих часах, сбой записи, перезапуск),
  `tools\goal_roads_test\run.ps1` без ключей (`-Mode selftest` — генератор и `AiPath.searchNow` на малом мире). 14.12: COACH
  WAIT TEST ALL OK (35), MOVE STUCK TEST ALL OK (75), GOAL ROADS LOAD / PLAN / PIERCE TEST ALL OK (95 / 67 / 100), GOAL ROADS
  SELFTEST ALL OK (299). Гонять после правок `AiCoach`, `AiMove` (остановки, обход агра), `AiPath` (кэш отказа, `searchNow`),
  `AiGoalRoads*`, `AiRoutes` / `AiJourney` (выходы с графа), `AiRaid.rally`. Ходьба по дороге цели, сбор рейда и дозапись на
  живом сервере проверяются только в игре.
- Оффлайн-расчёт дорог целей (14.12, ADR-0062; только при остановленном сервере — отказывается, пока слушает порт 7777):
  `tools\goal_roads_test\run.ps1 -Mode build [-Limit N] [-Threads N] [-Cells N] [-HeapGb N] [-Publish]` — без `-Limit` пишет
  `kb\goal_roads.json` (после своей проверки), отчёт — `tools\goal_roads_test\out\goal_roads_report.json`; около 80 минут на
  8 потоках, занимает весь процессор и до 15 ГБ памяти. `-Mode check [-File <путь>]` — проверка готового файла хоп за хопом
  (20 с; 14.12: GOAL ROADS CHECK ALL OK (36387)). Последняя строка расчёта — `GOAL ROADS DONE goals=N road=N none=N (…)
  ongraph=N roads=N hops=N badHops=0 time=Ns` (14.12: goals 1650, road 826, none 152, ongraph 672, roads 1646). Нужен
  Python 3. Пересчитывать после смены геодаты, `kb\routes.json`, `kb\quest_plan.json`, датапака.
- Проверка крафта D / C, выключателя ГМ-шопа и товаров Luxury без игры (14.12, ADR-0063; каждый `run.ps1` сам собирает модуль
  JDK 27 в свою `build`, базу знаний берёт копией `kb\*.json`): `tools\gm_shop_test` (ключ `GmShop`, ворота, места NPC),
  `tools\console_test` (страница настроек: пути, «только POST», вкладки ключей, ручка «Торговцы»; тем же запуском под Node —
  `tools\map_page_test\settings_check.js`), `tools\craft_kb_test` (рецепт-предмет у рецептов D / C, ключ `mobs`; нужен
  Python), `tools\gear_deal_test` («купить или скрафтить», один путь на слот), `tools\farm_test` (правило разницы уровней,
  вердикты, сессия и паузы на своих часах, запас), `tools\farm_ask_test` (просьба: кто берёт, торг, закрепление, срок),
  `tools\traders_test` (файл `traders.json`, авто-цена, отказ своей цены, скрипт и окно по тексту), `tools\shot_kit_test`
  (набор зарядов, цена крафтом, поход бойца 45 при закрытом шопе), `tools\signs_test` (с 14.12 — свой `run.ps1`:
  `SignsWindowTest` + `SignsPartyTest`). 14.12: GM SHOP TEST ALL OK (138), ConsoleTest ALL OK 483 + SETTINGS CHECK ALL OK
  (74), CRAFT KB TEST ALL OK (48), GEAR DEAL TEST ALL OK (97), FARM TEST ALL OK (115), FARM ASK TEST ALL OK (106), TRADERS
  TEST ALL OK (229), SHOT KIT TEST ALL OK (604), SignsWindowTest ALL OK 70 + SIGNS PARTY TEST ALL OK (98). Гонять после
  правок `AiGmShop*`, `AiConsole*` и `src\aibots\web\settings.*`, `gen_economy.py` / `kb\crafting.json` / `kb\trade.json`,
  `AiCraft*` / `AiGearDeal` / `AiTripGear`, `AiFarm*` и врезок фарма в `AiHunt`, `AiTraders` / `LuxuryGoods` / `30098.htm`,
  `AiShotKit` и шагов похода `SHOP` / `CRYSTALLIZE` / `CRAFT_BUY` в `AiTrip`, `AiSigns*`. Харнесс, который строит цену шмота
  при открытом шопе без сервера, подменяет `AiGearDeal.gmLive` (иначе рефлексия в `MultisellData` ядра). Исчезновение NPC
  ГМ-шопа, окно Luxury Shop, фарм и просьба в мире, вход пати в катакомбы проверяются только в игре.
- Проверка итерации А по шести пунктам 14.12 без игры (ADR-0066; каждый `run.ps1` сам собирает модуль JDK 27 в свою
  `build`): `tools\dynamic_test` (план `//aibot dynamic`, круг профессий, файл и перезапуск, догон, команды по тексту
  `AiBotManager`), `tools\gear_fix_test` (баг No Grade на посохе 7825, `countsAsGear` и `weaponFirst`, лесенка заточки,
  запасная, врезки по тексту исходников; 18.12, ADR-0082 — начало окна квестов профессии `AiQuest.proofStart` по всей KB), `tools\llm_lane_test` (с 14.12 — свой `run.ps1`: `/props`, второй слот на
  заглушке `fake_llm.py`, откат на один слот; нужен Python), дополненные `hunt_fixes_test` (`AiEnchantSpare` в списке
  надевающих) и `gear_deal_test`. 14.12: DYNAMIC TEST ALL OK (94), GEAR FIX TEST ALL OK (116), LLM LANE TEST ALL OK (109),
  HUNT FIXES TEST ALL OK (296), GEAR DEAL TEST ALL OK (97). Гонять после правок `AiDynamic` и команды `dynamic`,
  `AiSocial.countsAsGear` / `snapshot` / `sortBag`, `AiGearDeal.pickBuys`, `AiEnchant*`, `AiLlm` / `AiLlmSlots` /
  `llm\run_4b.bat`. Влезает ли `-np 2` в видеокарту, заточка и запасная в мире, пачки ботов на живом сервере проверяются
  только в игре.
- Проверка правок по прогону 16.12 без игры (ADR-0074, ADR-0075; каждый `run.ps1` сам собирает модуль в свою `build`; `-DepsRoot
  <папка с tools\jdk-27* и server\>` — для git worktree, где их нет): `tools\money_order_test` (деньги, копилка, цель крафта,
  распределение целей 433 ботов на настоящей базе, 20 порч; ~6 минут), `tools\hunt_zone_test` (предел зон, перевыбор, «без опыта», ADR-0115 — боевая стойка 15 с охоту не держит),
  `tools\run_fixes_test` (убийца-саммон, легенды, сортировка кланов; 17.12, ADR-0078 — запрос главы хроники; 18.12, ADR-0081 — короткая
  глава из событий после трёх отказов). Числа — `docs\CHANGELOG.md`, 16.12 и 17.12. Гонять после правок
  `AiCraft*`, `AiGearDeal`, `AiSupply`, `AiBrain.planTrip / professionFund`, `AiBazaarBot.budget`; `AiHunt.workLevel / chooseZone`,
  `AiRoutes.chooseZone`; `AiLife.legend / chapter`, `AiChronicle`, `AiPersona`, `AiClanTalk`, `AiBotManager.onCreatureDeath`. Поведение в мире — только в игре.
- Проверка Luxury Shop без игры (16.12, ADR-0076): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\luxury_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — каталог на настоящем `kb\shops.json`, цена по своим кристаллам, выбор пути, одна вещь за
  поход, что не продаётся, порядок шагов, порчи. Числа — `docs\CHANGELOG.md`, 16.12. Гонять после правок `AiGearDeal`, `AiMultisell`, `AiTripGear`,
  `AiMarket.surplusOf`, порядка шагов `AiTrip.TripStep`, `kb\shops.json`. Обмен у NPC, покупка кристаллов на Рынке и отказы — только в игре.
- Проверка крючка H21 без игры (17.12, ADR-0078): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\splash_hook_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и L2J_Mobius\>]` — `Apply-Hook` H21 из шага 09 (разбор AST) на копиях `SplashScreen.java` закреплённого
  коммита, HEAD и рабочего дерева ядра (CRLF и LF), идемпотентность, порядок тела, `javac`, поведение (тело таймера в потоке событий AWT; порча
  на стоковом классе ловится), доставка в оба jar. 17.12: SPLASH HOOK TEST ALL OK (110). Гонять после правок H21 в шаге 09 и смены ядра.
  Окно сервера при запуске — только в игре.
- Проверка «рецепты — торговцу» без игры (17.12, ADR-0078): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\recipe_fate_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — классы всех 741 рецептов настоящего KB, спрос (своя цель, лот «куплю», цель другого бота,
  боты лабораторий, срок кэша), решение сумки и склада, излишек Рынка, лоты, «склад по пути» по тексту `AiTrip`, выдержка рецептов зарядов
  (отбор `stood`, потолок, круг JSON, `toMerchant` с владельцем), 51 порча. 17.12: RECIPE FATE TEST ALL OK (228). Гонять после правок `AiMarket`
  (рецепты, спрос, излишек), `AiBazaar` (`sweep`, `forget`, `stood`, `load` / `save`), `AiBrain.use / cheapGood`, `AiBag.unloadTo / npcWhenFull`,
  `AiSocial.sortBag / junk`, визитов к складу в `AiTrip`, `kb\trade.json`. Продажа торговцу и забор со склада в мире — только в игре.
- Проверка строки `ECONOMY` без игры (19.12, ADR-0085): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\economy_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — полосы грейдов, доли одетых, порядок нужд, строка по букве, счётчики на настоящей
  базе знаний, строка бота по правилам цели («сет — только слоты сета»), вещи «на вырост», врезки по тексту, 18 порч. 19.12:
  ECONOMY TEST ALL OK (81). Гонять после правок `AiEconomy`, `AiCraftGrade.armorGrade / setSlots / planGrade`, врезок `made` в
  `AiTrip` / `AiTripGear` / `AiBazaarBot`, тика `AiLife`. Строка в debug.log живого сервера и её числа — только в игре.
- Проверка правок первого вечера без игры (19.12, ADR-0086): `powershell -NoProfile -ExecutionPolicy Bypass -File
  tools\karma_buffs_test\run.ps1 [-DepsRoot <папка с tools\jdk-27* и server\>]` — смерти и рейт кармы на числах, убийства до
  отмыва по `kb\source\datapack.zip` (1–3 при 60), 16 предметов `pkCount` датапака против `AiBrain.pkLimited` по базе знаний,
  причины `AiBuffsWhy.reason`, врезки по тексту; последняя строка — `KARMA BUFFS TEST ALL OK (N)`. Дополнены
  `tools\quest_work_test` (нагрузка, деревня), `tools\console_test` (часть `signs`, ключи кармы на вкладке; тем же запуском —
  `settings_check.js`). 20.12: KARMA BUFFS TEST ALL OK (66), QUEST WORK TEST ALL OK (173), ConsoleTest ALL OK 522 +
  SETTINGS CHECK ALL OK (94). Гонять после правок `AiKarma`,
  `AiPkDrop` (карма), `AiSocial.pkSpare / sortBag`, `AiBuffs.offerBots / answerMarket`, `AiBuffsWhy`, `AiQuest.choose`,
  `AiQuestWork`, `AiSigns` (период), `AiConsole*`, `src\aibots\web\settings.*`. Кнопка и период, карма в мире, запасное
  оружие красного, расход ботов по деревням и ответ в личку — только в игре.
- Проверка групп и кланов без игры (19–20.12, ADR-0087): `powershell -NoProfile -ExecutionPolicy Bypass -File
  tools\group_clan_test\run.ps1 [-DepsRoot <папка с tools\jdk-27* и server\>]` — пати с 12 и молодая пати на числах, ищущие /
  места / кланы за тик, «пуст ли клан», предмет уровня клана и поход через Гиран, врезки по тексту; 20.12: GROUP CLAN TEST
  ALL OK (101). Гонять после правок `AiGroup` (`wish`, `young`, `fitFacts`, `wantMore`), `AiClan.foundTick / joinTick`,
  `AiClanCore.dissolveEmpty`, `AiClanRecruit.answerable`, `AiClanLife` (поручение главы), шагов `CLAN_*` в `AiTrip`; вместе с
  ним — `party_prof_test`, `clan_academy_test`, `recipe_fate_test` (список шагов похода). Пати в мире, роспуск кланов при
  старте и вайпе, покупка у торговца Luxury — только в игре.
- Проверка «клан одевает своих» без игры (20.12, ADR-0088): `powershell -NoProfile -ExecutionPolicy Bypass -File
  tools\clan_needs_test\run.ps1 [-DepsRoot <папка с tools\jdk-27* и server\>]` — очередь, книга нужд и сдача, делёж склада в
  два круга, готовые вещи по очереди, закупка из казны, доставка живому игроку (на числах), врезки по тексту, 35 порч; 20.12:
  CLAN NEEDS TEST ALL OK (171). Гонять после правок `AiClanNeeds`, `AiClanStock`, `AiClanFund`, `AiClanBring`, `AiClanLife.doWh /
  share`, `AiCraft.wish` (счёт цели), `AiSocial.sortBag / countsAsGear / equipBest`, шагов `CLAN_WH` / `CLAN_GEAR` в `AiTrip` и
  `AiTripGear.clanStep`, вкладки `mine` в `AiClanBoard`; вместе с ним — `gear_fix_test`, `gear_deal_test`, `clan_academy_test`,
  `recipe_fate_test`, `money_order_test`. Визит к складу клана, покупка у торговца на деньги казны, трейд игроку и вкладка
  My clan — только в игре.
- Проверка правок по прогону 20.12 без игры (ADR-0089): `powershell -NoProfile -ExecutionPolicy Bypass -File
  tools\run1220_test\run.ps1 [-DepsRoot <папка с tools\jdk-27* и server\>]` — слова ассиста и правило игрока в цели лидера,
  имена в чате на строках владельца, правило сбора рейда на числах, удержание ходьбы, ситуативные умения, комплект спутницы
  шести грейдов и всех ролей на настоящей базе знаний и таблице предметов датапака (`server\game\data\stats\items` — вещь
  не для рук игрока в комплект не идёт), запись спутницы (освобождение, старый файл, вайп), врезки по тексту с порчами;
  20.12: RUN 1220 TEST ALL OK (313). Гонять после правок `AiAssist`, `AiNameMatch`, `AiRaidGather`, фазы `GATHER` в `AiRaid`,
  `AiClanDuty.travel / keep`, `AiTacticsPlan` (спасения), `AiCompanionKit`, `AiCompanionState.release / park / wiped`,
  `AiBotManager.wipe / heard / onPartyInvite`, сторожей `AiCompanion.keeps` в `AiSocial` / `AiClanCore` / `AiPkDrop`,
  `kb\class_gear.json`; вместе с ним — `companion_test`, `walk_test`, `raid_orders_test`, `clan_academy_test`. Сбор и выход
  рейда, место живому игроку, ассист, вайп и новая Claude, выдача комплекта — только в игре.
- Проверка второго прогона 20.12 без игры (ADR-0090): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\fit_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — класс Claude по роли хозяина, «кем быть» и «когда перерождаться», слова хозяина
  и «не приказы», имя вслух, порог сбора от созыва, разбитый рейд, молодой босс, ожидание похода, эхо в заметках прогона и строка
  для чата (`AiEcho`), врезки по тексту; 20.12: FIT TEST ALL OK (103). Гонять после правок `AiCompanionFit`,
  `AiCompanionBody.reborn`, `AiCareer.roleOfClass`, `AiNameMatch`, `AiAssist.hearers / giver`, `AiHunt.assistPick`, `AiRaidGather`,
  фаз `GATHER` / `FIGHT` в `AiRaid`, `AiTrip.tick`, `AiEcho`, `AiPersona.adjust`, `AiLife.memory`, `AiLlm.requestReport`,
  `AiKb.sellersOf`; вместе с ним — `run1220_test`, `companion_test`, `raid_orders_test`, `wiring_test`. Перерождение, слова класса,
  ассист в пати бота, бой рейда со свитой и речь Claude после чистки памяти — только в игре.
- Проверка правок 21.12 без игры (ADR-0091): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\<имя>\run.ps1` —
  `tutor_test` (причины и план рейда, файл уроков, меры и действия наставника, его деньги; облако не зовёт), `closed_place_test` (запертые
  места на настоящей KB, запас на дорогу), `minion_hook_test` (H22 на копии `Creature.java`). 21.12: TUTOR TEST ALL OK, 80; CLOSED PLACE
  TEST ALL OK, 1381; MINION HOOK TEST ALL OK (20). С ADR-0092 — TUTOR 115. Гонять после правок `AiRaidReview`, `AiRaid` (бой, состав), `AiTutor*`, `AiModels`, `AiCloud*`,
  `AiClosedPlace`, `AiRoutes.travelReserve`, H22; вместе с ними — `raid_orders_test`, `cloud_test`, `signs_test`. Бой, обсуждение и настоящее
  облако — только в игре.
- Проверка рук облачного бота без игры (21.12, ADR-0093): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\hands_test\run.ps1` — стороны и шаги,
  слова движений, неудачи, возврат к занятию, навык, грамматика, слова владельца, врезки по тексту; облако не зовёт. 21.12: HANDS TEST ALL OK, 506 (с ADR-0094 — реплики владельца из лога, жесты, рычаги). Гонять
  после правок `AiHands*`, `AiGoals` (`BODY`), `AiLlm.schema / agent`, приёма плана в `AiBotManager.ask`; вместе с ним — `wiring_test`, `companion_test`,
  `tutor_test`, `cloud_test`. Ходьба, поворот и круг на экране, речь и расход — только в игре.
- Проверка облачного агента без игры (21.12, ADR-0095): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\agent_test\run.ps1` — разбор правок, движок поверх плана,
  состояния гайда и одобрение, тактика, правила боя, выбор квестов, чтение только своих папок, запреты ГМа, врезки по тексту; облако не зовёт. Гонять после правок `AiAgent*`,
  `AiQuest` (шаг, кнопка, конец), `AiRaid` (бой), `AiConsole`, `ai.html / ai.js`; вместе с ним — `hands_test`, `quest_lab_test`, `raid_orders_test`, `console_test`.
- Проверка охоты, ходьбы, спойла и долей классов без игры (24.12, ADR-0108; каждый `run.ps1` сам собирает модуль JDK 27 в свою
  `build`, запуск — `powershell -NoProfile -ExecutionPolicy Bypass -File tools\<имя>\run.ps1`): `tools\hunt_pick_test` (чей моб,
  доступ, вес, выбор среди лучших, заявки и удержание на своих часах, врезки по тексту `AiHunt`), `tools\walk_style_test`
  (линия, остановки, перебежки, привычки — чистые функции), `tools\class_mix_test` (`ClassMixTest`: группы, доли, план пачки,
  строки `mix`, врезки по тексту; `SpoilRuleTest`: решение о Spoil), `tools\party_pairs_test` (состав пар, условия раскола,
  план и доска на своих часах, врезки по тексту четырёх читателей), `tools\war_test` (выбор цели по вару на числах, врезки по
  тексту `AiClanWar` / `AiConflict` / `AiClanRecruit`), `tools\npc_view_test` (обработчики датапака «как сервер»: сток +
  оверлей `NpcViewMod`; страницы окна монстра по правилам 4б; хэш стока — при смене ядра упадёт; первый шаг собирает все
  обработчики — тяжёлый), дополненные `hunt_zone_test` (сила и зона пати), `press_test`, `walk_test`, `dynamic_test`,
  `farm_test`, `conflict_test`, `console_test` (+ `settings_check.js`). 24.12 — лёгкие запуски на изменённых классах при
  работающем сервере, не штатные `run.ps1`: числа — `docs\CHANGELOG.md`, 24.12; штатный прогон — задача в STATUS. Гонять
  после правок `AiHuntPick`, `AiPartyPairs`, `AiHunt` (`findTarget`, `autoPlayTarget`, `workLevel`, `capLevel`, `pairTick`,
  `pairMob`), `AiBot.findThreat`, `AiGoals.idleHunt`, `AiRival.upstart`, `AiCombat.peel`, `AiWalkStyle`, `AiMove`
  (`laneShift`, `cutAhead`, `go`), `AiClassMix`, `AiSpoilRule`, `AiMobInfo`, `AiClanWar.scan / choose`, `AiConflict.onKilled`,
  `AiClanRecruit.onMemberKilled`, команд `roster` / `dynamic` / `mix` в `AiBotManager`, `AiSigns` (период), `AiConsole*`,
  `settings.*`, оверлея `NpcViewMod` и его страниц (вместе с `python tools\html_layout_test\check_layout.py`). Порядок путей в
  `AiConsole.PATHS` сверяет по тексту и `agent_test`. Выбор моба и походка в мире, пары и удар по одиночке, уровни над
  именем и окно дропа, вар против живого игрока, хранитель после перезапуска, снятие Spoil у живого игрока — только в игре.
- Файл с именем `con`, `nul`, `aux`, `prn` (и с любым расширением) в Windows — устройство: `con.txt` вешает Python на чтении (21.12).
- Проверка купонов на оружие без игры (24.12, ADR-0107): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\coupon_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — нужен ли купон (роли, уровни, PK, постоянное оружие, все классы), когда идти за оружием,
  когда снять и надеть теневое, врезки по тексту с порчами; 24.12: COUPON TEST ALL OK (155). Гонять после правок `AiBrain.couponProduct /
  shadowStep`, `AiBag.refine`, `AiSocial` (`takeUseful`, `equipBest`, `fightWeapon`), шага `COUPON` и причин похода в `AiTrip`,
  `AiBot.shadowWatch`, `kb\class_gear.json`; вместе с ним — `gear_fix_test`, `gear_deal_test`, `hunt_fixes_test`. Обмен, перелёт и снятие в
  городе — только в игре.
- Проверка популярных мест без игры (24.12, ADR-0109): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\popular_places_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — файл мест, заполнение мест на настоящей базе, жирные зоны, состав групп, «только пешком», общий запрет зоны, горная
  дорога по геодате; 25.12: POPULAR PLACES TEST ALL OK (283). Гонять после правок `AiPopular`, `AiFatMobs`, `AiGroup` (состав, `wantMore`), `kb\fat_zones.json`, `AiRoutes.chooseZone / easierZone`,
  `AiHunt.blockedZone / chooseZone`, `AiMove.roadStep / passes`, `kb\popular_places.json`, `kb\hunting_zones.json`; вместе с ним — `hunt_zone_test`,
  `walk_test`, `move_stuck_test`, `goal_roads_plan_test`, `group_clan_test`, `signs_crew_test`. Сколько ботов в местах на живом сервере — только в игре;
  замер по логам (боты, опыт пришедших, смерти) — `python tools\spot_watch\watch.py collect / compare`, логи только читает.
- Проверка побега сидящего бота без игры (25.12, ADR-0119): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\escape_sit_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — правило вставания, «в городе ли бот» на местах из лога, врезки с порчами; 25.12: ESCAPE SIT
  TEST ALL OK (65). Гонять после правок побега в `AiBot`, `AiTrip.escapeStep / inTown`, `AiTripGear.merchantStep`, `AiErrand.toTown`; вместе с ним —
  `hunt_fixes_test`, `gear_deal_test`. Вставание и чтение в мире — только в игре.
- Проверка правок по прогону 25.12 без игры (ADR-0120): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\run1225_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — сторож групп, гид и пати фестиваля, вставание, пустые места охоты, план в Круму на настоящей
  базе, врезки с порчами; 25.12: RUN 1225 TEST ALL OK (63). Гонять после правок `AiBot.progressWatch`, `AiFestival.dissolve`, `AiMove.go`,
  `AiHunt.hunt / emptyZone`, `AiJourney`, `kb\teleports.json`; вместе с ним — `walk_test`, `route_links_test`, `closed_place_test`.
  Два прогона рядом (простой, опыт, известные беды на 100 бото-часов) — `python tools\run_watch\watch.py collect / compare`, логи только читает.
- Проверка «лекарь бьёт рукой» без игры (25.12, ADR-0124): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\healer_hand_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — умения «только по нежити» на настоящем датапаке, рука и каст по расе цели, врезки; 25.12:
  HEALER HAND TEST ALL OK (21). Гонять после правок `AiMana` (`cheapestCast`, `armed`, `hand`), `AiTactics.fitsRace / fitsWeapon`, `AiTacticsFight.pveTick`.
- Проверка состава пати без игры (25.12, ADR-0114): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\party_mix_test\run.ps1 [-DepsRoot <папка
  с tools\jdk-27* и server\>]` — таблица, терпение, расчёт на классах лога 24.12, файл данных, врезки; 25.12: PARTY MIX TEST ALL OK (66). Гонять после правок
  `AiPartyMix`, `AiPartyStats`, `AiGroup`, `AiBuffs.shopEmpower`, `AiHunt.waitForParty`; вместе с ним — `popular_places_test`, `group_clan_test`,
  `signs_crew_test`. После прогона — `python tools\party_mix_test\report.py [--log server\game\log\aibots\debug*.log]` (только читает; `--selftest`):
  какая пачка быстрее при равных вещах и цели прогона.
- Проверка спутников на квест без игры (25.12, ADR-0122): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\quest_mates_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — счёт смертей, очередь зова, роли, «чей моб», квесты настоящей базы, врезки с порчами; 25.12: QUEST
  MATES TEST ALL OK (401). Гонять после правок `AiQuestMates`, `AiCoach` (смерти), `AiQuest` (тик, `huntFor`), `AiGroup` (`tick`, `contract`), выбора цели в
  `AiHunt` / `AiBot`; вместе с ним — `party_mix_test`, `group_clan_test`, `quest_work_test`. Зов, дорога и бой отряда — только в игре.
- Проверка банки при побеге без игры (25.12, ADR-0121): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\flee_potion_test\run.ps1
  [-DepsRoot <папка с tools\jdk-27* и server\>]` — правило, настоящие `AiBot` и `Player` с обработчиком предметов ядра, врезки с порчами; 25.12:
  FLEE POTION TEST ALL OK (88). Гонять после правок `AiReflex` (банки), `AiBot.pump / refreshSupplies`, `AiLimits.potionPercent`, `AiAct.canUseItems`.
  После прогона — `python tools\flee_watch\watch.py collect --logs server\game\log\aibots --out <файл.json> --from "ГГГГ-ММ-ДД ЧЧ:ММ"`, затем `report
  <до.json> <после.json>` (логи только читает; `--selftest`): побеги, смерти одиночек по уровням, расход банок. Логи по умолчанию живут 3–4 часа
  (`debug.ini` `MaxFiles`); `watch.py clean --logs <папка> --hours 48` удаляет `debug.N.log` старше срока.
- Проверка разговоров ботов без игры (25.12, ADR-0123): `powershell -NoProfile -ExecutionPolicy Bypass -File tools\bot_talk_test\run.ps1` — минимум торга о
  лоте, шаг подхода, врезки с порчами; 25.12: BOT TALK TEST ALL OK (35). Гонять после правок `AiApproach`, `AiBuffs.drive`, `AiRival` (угрозы), `AiGroup.speak`, болтовни в `AiBotManager`.
- **Шаг 09 при работающем Java-харнессе падает на выкладке** (20.12): харнесс держит `server\libs\GameServer.jar` открытым
  (`server\libs\*` в его classpath) — `SETUP 09 FAILED: … GameServer.jar … is being used by another process`. Сборку запускать,
  когда ни один харнесс не идёт (и фоновый тоже).
- `tools\traders_test` (20.12): одна проверка из 229 — «оверлей 30098.htm = сток + одна ссылка» — берёт «сток» из
  `server\game\data\html\merchant\30098.htm`; после шага 10 там лежит оверлей, и проверка падает на любом дереве. Задача в STATUS.
- `python tools\class_gear_table_test\check.py` (14.12): база сравнения по умолчанию — HEAD, а проверка написана под коммит
  до появления таблицы — на любом дереве даёт `FAIL, 1 of 9102`; зелёный запуск — с ключом `--base 723b93a~1` (`ALL OK,
  9097`). Задача в STATUS.
- Замер нагрузки (12.12, ADR-0054) — до любого вывода «что грузит»: (1) по процессам — два снимка `Get-Process` (`CPU` в секундах)
  через N секунд, разность / (N × 12 потоков); (2) профиль игрового сервера —
  `tools\jdk-27+35\bin\jcmd.exe <pid GameServer> JFR.start duration=300s settings=profile filename=<файл>.jfr`, затем
  `jfr.exe print --events jdk.ExecutionSample --stack-depth 48 <файл>.jfr` и подсчёт выборок по верхнему кадру и по первому кадру
  модуля (`aibots.`). Запись не останавливает сервер. На живом сервере раз в 5 минут в debug.log идёт строка `PERF` (поля дорог:
  посчитано / из кэша; поиски NPC / перестройки индекса). 12.12 до правки: сервер 3,2 ядра (`AiRoutes` 50 %, `findNpc` 14–22 %,
  `AiPath` 14 %), 8B 2,8 ядра. Тяжёлые гейты (компиляция, Java-харнессы) при работающем сервере не запускать — предупредить владельца.
- Макетник панелей (09.12, ADR-0035, ARCHITECTURE 18zzg): владелец показывает, как переделать панели ГМа и Alt+B, в `tools\panel_editor`
  (`start.bat`, `http://127.0.0.1:8790/`, порт занят макетником). «Смотри макет» = прочитать `tools\panel_editor\work\summary.txt`, затем нужные
  страницы в `work\panels.json` и картинки `work\refs\`. Образцы страниц, которые строит код, — `samples\altb\**`: после правки страницы в
  Java образец обновлять.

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
   вливается (правило ветки «только через PR» включено 23.12 — п. 7).
7. **Правило ветки `dev`** (23.12, ADR-0102; квиз владельца «мерджить в dev — только если есть хоть один апрув»): PR вливается после
   одного одобрения человека с правом записи — не того, кто пушил в ветку последним; новый коммит одобрение снимает. Обход — у
   владельца репо и у ключа действия `version`: действие пушит свой коммит ключом развёртывания (секрет `VERSION_DEPLOY_KEY`
   окружения `version-bump`, открытого только ветке `dev`), `GITHUB_TOKEN` только читает. Push ключом действия запускает, поэтому
   push, меняющий один `VERSION`, действие не видит (`paths-ignore`), а на собственном коммите помощник отвечает «Nothing to do».
   `.github\`, `tools\version_bump.ps1`, окружение, ключ и правила веток меняет только владелец репо; ключ вне GitHub не хранится —
   потерян или сомнение — владелец выпускает новый (ADR-0102, «Как заменить ключ»).

## 9. Участники и роли (23.12, ADR-0102)

Роли. **Автор проекта** — владелец репозитория: «владелец», «слово владельца», «квиз владельца» в правилах — его решения.
**Владелец копии** — второй участник, ведёт слой правил (`setup\litany\`, ADR-0029). **Участник** — любой другой разработчик с правом
записи. Роль машины — ключ git этого клона: `git config --local --get l2sp.role` = `participant`; ключа нет — машина автора или
владельца копии.

1. **Первая сессия участника.** `git config --local l2sp.role participant`. Имя и почта git — только локально
   (`git config --local user.name / user.email`), почта — адрес GitHub вида `…@users.noreply.github.com`: репозиторий публичный,
   почта из коммита видна всем. Поставить слой правил (раздел 1 п. 0а), открыть новую сессию, прочитать `docs/dev/README.md`.
2. **Ветки и PR.** Работа — в своей ветке `feature/*` / `fix/*` от свежего `origin/dev`; ветка пушится в `origin` (форк не нужен),
   PR — в `dev`, описание — по `docs\pull_request_template.md`. Вливается PR после одобрения автора или владельца копии (правило
   ветки, раздел 8 п. 7); после одобрения «Merge» нажимает сам участник или одобривший. В `dev`, `stage`, `main` участник не пушит,
   чужие ветки не правит и не удаляет, `--force` — только в свою ветку и только до начала ревью. PR `dev` → `stage` / `main`
   открывает автор.
3. **Решения.** Квиз (раздел 5 п. 0) участник проходит со своим пользователем — в пределах действующих правил. То, что правила
   оставляют владельцу («по слову владельца», исключения из «никаких выдач», новый крючок ядра и смена ядра, `.gitattributes`,
   `.github\`, правила веток, шаг `setup\` с необратимым действием, отмена или смена действующего правила `CLAUDE.md`), участник и его
   агент не решают: вопрос идёт в описание PR отдельной строкой «Вопрос владельцу: …», в коде — только бесспорная часть. Ответ
   автора в PR — слово владельца; агент записывает его в `docs/STATUS.md` с датой. Строки `CLAUDE.md` о своей работе (новый файл
   модуля, харнесс) участник дописывает сам.
4. **Чтобы PR не сталкивались.** Задачу участник называет автору до начала: две сессии на одну задачу — потерянная работа. Перед
   PR — `git fetch origin`, влить `origin/dev` в свою ветку, заново прогнать свои проверки. Номер ADR и раздела архитектуры —
   следующий свободный по всем веткам `origin` и открытым PR (смотреть после `git fetch`); номер заняли раньше — перенумеровывает
   тот, чей PR вливается позже. В `docs/STATUS.md`, `docs/CHANGELOG.md` и `CLAUDE.md` участник только добавляет своё; конфликт в
   них — оставить обе стороны. `VERSION` — раздел 8.
5. **Слой правил у участника** ставится шагом 24, как у всех. Строка слоя «владелец этой машины — автор проекта» к участнику не
   относится: его роль — этот раздел. `setup\24_litany.ps1 -Propose` участник не запускает и папку `setup\litany\proposals\` не
   коммитит (она одна — для предложений автора), строка хука «you edited N» для него — не повод; предложение к правилам слоя —
   текстом в описании PR.
6. **Публичный репозиторий и секреты.** Раздел 4а — целиком. В коммит, PR, issue и комментарий не попадают личные данные (свои и
   чужие), пароли, ключи, `Database.ini`, `hexid.txt`, ключ облака, логи и память ботов с разговорами игрока. Доступ участнику —
   только приглашением на GitHub; токены, ключи, рабочая папка и настройки Claude между людьми не передаются.
7. **Приёмка PR участника** (автор, владелец копии и их агенты). Дифф читается целиком; `.github\`, `setup\*`, `tools\*.ps1`,
   крючки шага 09 и всё, что качает или запускает внешнее, — построчно. Проверки из описания PR ревьюер перезапускает у себя, а не
   верит строке «ALL OK». Правка из списка п. 3 без строки «Вопрос владельцу» и ответа автора не вливается.
