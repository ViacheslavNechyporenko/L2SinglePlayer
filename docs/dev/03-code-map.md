# Карта кода

Происхождение: восстановлено из кода на коммите `e22c37f` (`dev`, номер 2026.12.21), дополнено 22.12 по `7d117f3` (`dev`, номер
2026.12.22: файлы ADR-0091 – ADR-0097) — заголовочные комментарии `src/aibots`, точки входа найдены поиском, правило вызова ядра — `CLAUDE.md`, раздел 2 п. 3, и раздел архитектуры 4. Расходятся страница и код —
прав код; расходятся страница и `CLAUDE.md` — прав `CLAUDE.md`. План главы — ADR-0070 (`docs/adr/ADR-0070-developer-docs.md`).

Страница отвечает на два вопроса: где искать и что можно трогать. По одному файлу — [указатель модулей](module-index.md): все
разделы архитектуры, ADR и харнессы, где файл назван.

## Как читать паспорт

Паспорт подсистемы: что она делает; главные файлы и точка входа — метод, с которого начинается её работа; где описана — главные
разделы архитектуры от новых к старым и ADR; какой харнесс гонять после правки; какие данные читает и пишет; цвет.

| Цвет | Значит | Признак |
|---|---|---|
| Зелёный — правь свободно | ошибка видна сразу и легко откатывается | слова, имена, таблицы `kb` через генератор, страницы |
| Жёлтый — правь с проверкой | есть харнесс или лаборатория; без прогона не вливать | бой, дороги, квесты, закупки, клановая жизнь |
| Красный — сначала обсудить | ошибка портит мир, чужие данные или открывает дыру | крючки ядра, движение вещей и адены, форматы файлов мира, шаги базы и обновления, силы рассказчика, настоящие боссы |

Цвет ставится по признаку; у файла с несколькими делами — цвет самого строгого. В паспорте цвет назван по группам файлов: красная
часть подсистемы перечислена отдельно, остальное — жёлтое, если не сказано иное.

**Тело и логика.** Вызывать ядро сервера Mobius может только файл-«тело». Остальные файлы — «логика»: читают состояние геттерами и
действуют через методы тел. Кто есть кто — строка файла в `CLAUDE.md`, раздел 2 п. 3 (поиск по имени файла), и его заголовочный
комментарий. Новый вызов ядра — только после записи в «Проверенные API» `docs/STATUS.md`; правка самого ядра — только крючком (ниже).

## Папки

| Папка | Что в ней | Кто пишет |
|---|---|---|
| `src/aibots/` | модуль ботов: 211 файлов Java одного пакета; шаг `setup/09_build_bots.ps1` кладёт их в дерево ядра и собирает | разработчики |
| `src/aibots/web/` | страницы редактора карты и настроек сервера (`http://127.0.0.1:8787/`) | разработчики |
| `src/datapack/` | оверлей датапака: скрипты NPC, HTML, мультиселлы, статы, телепортисты; ставит шаг 10 | разработчики, часть — генераторы |
| `src/voice/` | голосовой помощник — отдельная программа, не часть модуля (`start_voice.bat`) | разработчики |
| `kb/` | база знаний `*.json`, которую читает модуль | генераторы `kb/tools/`; рукописные — ниже, в паспорте базы знаний |
| `kb/tools/` | генераторы базы знаний (Python) и их исходные таблицы `.txt` | разработчики |
| `setup/` | шаги установки и сборки `NN_имя.bat` / `.ps1`, мастер `00_wizard`; журналы — `setup\logs\<шаг>.log` | разработчики; запускает владелец ПК |
| `tools/` | харнессы `tools/<имя>_test` — проверки без игры; переносные JDK, Ant, Git | разработчики |
| `llm/` | запуск моделей: `llm/start_llm.bat`, `llm/run_4b.bat`, `llm/run_8b.bat` | разработчики |
| `docs/` | `docs/STATUS.md`, оглавление `docs/ARCHITECTURE.md` и разделы `docs/architecture/`, решения `docs/adr/`, эта папка | разработчики |
| `server\`, `L2J_Mobius\`, `client\` | собранный сервер, клон ядра, клиент игры — вне git | шаги установки |

## Кто может вызывать ядро

- **Тела модуля** (по `CLAUDE.md` 2.3 и заголовкам файлов): каркас — `AiBot`, `AiAct`, `AiBotManager` (вход модуля); ходьба —
  `AiMove`, `AiPath`, `AiClosedPlace`; охота и бой — `AiHunt`, `AiReflex`, `AiCombat`, `AiTactics*`, `AiRevive`, `AiPet`, `AiPetBuffs`; квесты —
  `AiQuest`, `AiQuestLab`; вещи и Рынок — `AiSocial`, `AiBazaar`, `AiBazaarBoard`, `AiEnchant`, `AiEnchantSpare`, `AiMultisell`,
  `AiGmShopBody`, `AiCraftLab`; PvP — `AiCursed`, `AiPkDrop`; кланы — `AiClanCore`, `AiClanBoard`, `AiClanHall`, `AiRaid`; осады —
  `AiSiege`, `AiSiegePlan`, `AiSiegeWar`, `AiSiegeSmith`, `AiSiegeDebug`; Семь Печатей и манор — `AiSigns`, `AiSignsDungeon`,
  `AiSignsTrade`, `AiFestival`, `AiManor`, `AiManorTown`; спутники и силы — `AiCompanionBody`, `AiCompanionKit`, `AiPowersBody`,
  `AiPowersWorld`, `AiPuppet*` (кроме `AiPuppetTalk` и `AiPuppetActs`); облачный бот — `AiHandsBody`, `AiAgentRun`, `AiAgentEyes`,
  `AiAgentGm`, `AiAgentRaid`; панели и карта — `AiPanel`, `AiMap`, `AiMapTiles`,
  `AiMapZones`, `AiRouteDebug`.
- **Логика** — все остальные файлы. `AiCloud*`, `AiTranslit`, `AiNameMatch`, `AiLlmSlots`, `AiEcho`, `AiClanTrialWords` — только JDK.
- **Наследует классы ядра** один файл — `AiPuppetBrain` (свой ИИ «оживлённого» NPC); крючка ради него нет.
- **Ядро меняется только крючком** в 1–3 строки с меткой `// AIBOTS-HOOK Hn`: его ставит `Apply-Hook` в `setup/09_build_bots.ps1`,
  таблица крючков — [раздел 7](../architecture/07-kryuchki-v-yadre.md). Новый крючок — «розетка»: поле в классе ядра, модуль заполняет
  его рефлексией при старте и в тексте крючка не называется (`CLAUDE.md`, раздел 4 п. 5).

## Паспорта подсистем

### Жизнь бота: старт, тик, цели

- **Что.** Запуск модуля, персонажи ботов, тик бота, одна текущая цель (`AiIntent`), план действий (`AiGoals`), руки игрока (`AiAct`).
- **Файлы и вход.** `AiBotManager.init` — старт модуля (крючок H1), он же ставит розетки H17, H19, H20 и слушает чат, дуэли, смерти;
  тик каждого бота — `AiBot`, цели — `AiGoals.tick`. Рядом: `AiBehavior`, `AiSkills`, `AiErrand`, `AiData` и `AiKb` (база знаний),
  `AiDebugLog`, `AiLegacy`, `AiDynamic` (`//aibot dynamic`), `AiWorldHealth` («болен ли мир»).
- **Описана.** 18zzw (`AiDynamic`), 18zzd (здоровье мира), 18g (одна цель), 18e (руки и навыки), 7, 5, 4.
- **Харнессы.** `goals_lock_test` (чтение целей чужого бота без замка), `dynamic_test`, `world_health_test`, `wiring_test`.
- **Данные.** Читает базу знаний (`AiData`, `AiKb`); пишет `data\aibots\active.txt`, `retired.txt`, `dynamic.json`, `legacy.json`,
  `learned_skills.json`, `debug.ini`, журнал `log\aibots\debug.log`.
- **Цвет.** Красный: `AiBotManager`, `AiBot` — вход модуля, слушатели ядра, розетки крючков, создание и удаление персонажей. Жёлтый —
  остальное.

### Ходьба и дороги

- **Что.** Дойти до точки по геодате, выбрать дорогу по графу мира, телепорты и NPC-входы, выученные дороги, стены и дороги до целей.
- **Файлы и вход.** `AiMove.go` — шаг ходьбы; `AiPath.request` — путь A* по геодате; `AiRoutes.plan` и `AiRoutes.bestWay` — дорога по
  графу; `AiJourney` — граф мира с телепортами; `AiLearned*`, `AiDisputed`, `AiHotspots`, `AiWalls`, `AiRouteEdits`, `AiGoalRoads*`; выход из запертого места (зал Оракула, подземелье
  Семи Печатей) — `AiClosedPlace.leaveFor` внутри `AiMove.go`.
- **Описана.** 18zzzh (запертое место), 18zzu (дороги целей), 18zzt (стены, горячие точки), 18zzr, 18zzq, 18zzp (кэш полей ходьбы), 17c (граф мира), 17a.
  ADR-0091, ADR-0062, ADR-0059, ADR-0054, ADR-0046, ADR-0045.
- **Харнессы.** `walk_test`, `move_stuck_test`, `closed_place_test`, `walls_test`, `hotspot_test`, `goal_roads_load_test`, `goal_roads_plan_test`,
  `goal_roads_pierce_test`, `perf_test`, `route_links_test`; оффлайн — `reach_test`, `coverage_test`, `goal_roads_test`.
- **Данные.** Читает `kb/routes.json`, `kb/teleports.json`, `kb/route_links.json`, `kb/goal_roads.json`, геодату; пишет
  `data\aibots\route_edits.json` (редактор карты), `learned_routes.json`, `route_problems.json`, `route_disputed.json`, `hotspots.json`,
  `goal_roads_found.json`.
- **Цвет.** Красный: форматы этих файлов и `kb/goal_roads.json` (его пишет только оффлайн-расчёт `goal_roads_test -Mode build`).
  Жёлтый — сам код ходьбы.

### Охота и бой

- **Что.** Зона по уровню, выбор моба и автоплей; бой по профилю класса, ротация умений, кайт, хилы и бафы в пати; спойл и свип; пет
  суммонера; мана мистиков; рес; разбор смертей.
- **Файлы и вход.** `AiBot.huntTick` → `AiHunt.tick`; бой — `AiCombat` → `AiTacticsFight.fight`; рядом `AiTactics`, `AiTacticsPlan`,
  `AiTacticsOdds`, `AiTacticsKite`, `AiTacticsSupport`, `AiTacticsPos`, `AiReflex`, `AiRevive`, `AiPet`, `AiPetBuffs`, `AiMana`, `AiCoach`,
  `AiPull`, `AiLimits`.
- **Описана.** 18zzq (охота не кучей, руки держателя меча), 18zzn (свип), 18zze (мана, бафы саммона), 18zh (бой по гайдам), 18zf (бой
  v2). ADR-0055, ADR-0052.
- **Харнессы.** `hunt_fixes_test`, `hunt_zone_test`, `press_test`, `mana_rest_test`, `pet_buffs_test`, `sweep_test`,
  `coach_wait_test`, `farm_test`.
- **Данные.** Читает `kb/class_combat.json` (генератор `gen_class_combat.py`) и `kb/class_tactics.json` (`gen_class_tactics.py`);
  правки этих двух руками подхватываются без сборки (`//aibot reload`).
- **Цвет.** Жёлтый.

### Квесты и профессии

- **Что.** Бот берёт квесты как игрок, проходит диалоги NPC, добывает предметы, меняет профессию; лестница помощи застрявшему; журнал
  квестов; лаборатория квестов для тестов.
- **Файлы и вход.** `AiGoals` → `AiQuest.tick`; правила работы над квестом — `AiQuestWork`; план — `AiQuestPlan`; помощь — `AiRescue`;
  журнал — `AiQuestLog`; лаборатория — `AiQuestLab` (тело), `AiQuestLabRun`, `AiQuestLabFile`, `AiQuestLabCast`.
- **Описана.** 18zzzc (нагрузка квеста, своя деревня), 18zzt (лаборатория и журнал), 18zzr, 18n, 17b. ADR-0082, ADR-0058, ADR-0056.
- **Харнессы.** `quest_work_test`, `quest_lab_test`, `quest_log_test`, `party_prof_test`, `add_cmd_test`; оффлайн — `quest_audit_test`.
- **Данные.** Читает `kb/quest_plan.json` (генератор `kb_quest_plan.py`); пишет `data\aibots\quest_log.json`, `questlab.json`.
- **Цвет.** Красный: `AiQuestLab` — выдаёт уровень и вещи тестовым персонажам и удаляет их. Жёлтый — остальное. Общий запрет квеста для
  всех ботов не вводится (ADR-0058).

### Экономика бота: поход в город, шмот, крафт, заточка

- **Что.** Поход в город (лавки, склад, кристаллизация, крафт, Рынок), расходники, план шмота по классу, «купить или скрафтить», цели
  крафта, заточка и запасная вещь, ГМ-шоп и торговцы Luxury, целевой фарм.
- **Файлы и вход.** `AiGoals` → `AiTrip.tick` (план похода — `AiBrain.planTrip`); рядом `AiTripGear`, `AiSupply`, `AiSupplyShare`,
  `AiBag`, `AiOutfit*`, `AiGearDeal`, `AiCraft`, `AiCraftGrade`, `AiCraftChain`, `AiEnchant*`, `AiShotKit`, `AiFarm`, `AiFarmAsk`, `AiFarmPack`, `AiFarmShare`, `AiClanWork`, `AiDwarfWork`, `AiRecipeQuest`, `AiSwap`, `AiCrystalWork`, `AiThrift`, `AiFarmSafe`,
  `AiGmShop`, `AiGmShopBody`, `AiTraders`, `AiMultisell`, `AiGearGift`, `AiEconomy`, `AiCraftLab`.
- **Описана.** 18zzzb (цель на грейд вперёд, строка `ECONOMY`), 18zzz, 18zzy (Luxury), 18zzx, 18zzw, 18zzv (крафт D / C, ГМ-шоп),
  18zzf (шмот по классам), 18zza (расходники). ADR-0085, ADR-0084, ADR-0076, ADR-0063.
- **Харнессы.** `gear_deal_test`, `gear_fix_test`, `money_order_test`, `luxury_test`, `economy_test`, `outfit_test`,
  `recipe_fate_test`, `supply_test`, `craft_chain_test`, `shot_kit_test`, `gm_shop_test`, `traders_test`, `farm_test`, `enchant_test`.
- **Данные.** Читает `kb/gear.json`, `kb/class_gear.json`, `kb/crafting.json`, `kb/trade.json`, `kb/supplies.json`, `kb/shops.json`;
  пишет `data\aibots\traders.json` (вкладка «Торговцы»), `gear_gift.json`.
- **Цвет.** Красный: `AiGearGift` (разовый подарок ботам), `AiTraders` (товары и цены для живого игрока), `AiGmShopBody` (убирает NPC
  из мира), `AiCraftLab` (выдачи тестовым персонажам). Жёлтый — остальное. Траты бота — через правила `AiGearDeal.weaponBehind` и
  `AiCraftGrade` (`CLAUDE.md` 2.3).

### Сделки и Рынок

- **Что.** Все движения адены и вещей между персонажами: трейд, пати, покупка у NPC, Рынок на доске Alt+B, сделки бафов с живым
  игроком и долги.
- **Файлы и вход.** `AiSocial` — примитивы сделок, снимок сумки `AiSocial.snapshot`; `AiBazaar` — Рынок (`init` при старте,
  `loginGate` — крючок H8 при входе игрока); `AiBazaarBoard` — страницы Рынка; `AiBazaarBot` — бот на Рынке; `AiMarket` — что продавать и кому; `AiBuffs` — рынок бафов
  и сделки с игроком; `AiShots` — заряды игроку.
- **Описана.** 18zzza (рецепты торговцу), 18zzn (потолок цены ГМ-шопа), 18w (Рынок), 18y (сначала бафы, потом оплата). ADR-0078,
  ADR-0058, ADR-0052, ADR-0014.
- **Харнессы.** `lot_merge_test`, `gm_price_test`, `recipe_fate_test`, `karma_buffs_test`, `farm_ask_test`.
- **Данные.** Пишет `data\aibots\market.json`, `debts.json`; лоты оффлайн-игроков — строки базы.
- **Цвет.** Красный: адена и предметы движутся только здесь (и силами рассказчика — ниже).

### Группы, PvP, карма, проклятое оружие

- **Что.** Пати и доска LFG, контракт и торг; дуэли и PvP по флагу; вражда за место и «стоит ли продолжать»; жизнь красного и отмыв
  кармы; дроп со смерти игрока; проклятое оружие; ассист по слову лидера.
- **Файлы и вход.** `AiGroup.tick` (из тика бота), `AiPvp`, `AiConflict`, `AiRival`, `AiFeud`, `AiFeudMuster`, `AiMeet`, `AiKarma`,
  `AiPkDrop.scan`, `AiCursed`, `AiAssist`; вызов на дуэль — `AiBotManager.onDuelRequest` (крючок H6).
- **Описана.** 18zzzf (ассист), 18zzzd (группы с 12), 18zzzc (карма), 18zzq, 18zzl, 18zz (проклятое оружие), 18zx (красные),
  18zw (конфликт). ADR-0089, ADR-0087, ADR-0086, ADR-0055.
- **Харнессы.** `feud_test`, `pvp_karma_test`, `conflict_test`, `karma_buffs_test`, `group_clan_test`, `cursed_aura_test`,
  `run1220_test`, `party_prof_test`.
- **Данные.** Ключи `life.ini` `KarmaWashRate`, `KarmaDeathLossPercent`, `CursedAura`.
- **Цвет.** Красный: `AiPkDrop` (поднимает и возвращает чужие вещи, пишет поле ядра `RATE_KARMA_LOST`), `AiCursed` (подбор меча,
  розетка ауры H20). Жёлтый — остальное.

### Кланы и рейды

- **Что.** Кланы ботов: рост, главы, офицеры, казна, вары и альянсы, вербовка, академия, клан-испытание живого игрока, склад клана и
  одевание своих; рейды на РБ пачками; клан-холлы.
- **Файлы и вход.** `AiClan.init` и `AiClan.tick` — состояние кланов; `AiClanLife.tick` — дела клана в тике бота; все вызовы клановой
  системы ядра — `AiClanCore`; рейды — `AiRaid` (сбор — `AiRaidGather`; запись боя, причины и план клана против босса — `AiRaidReview`, правило боя без
  модели — `AiAgentRaid`); рядом `AiClanTalk`, `AiClanRecruit`, `AiClanWar`, `AiClanDuty`,
  `AiClanTrial`, `AiClanNeeds`, `AiClanStock`, `AiClanFund`, `AiClanBring`, `AiClanHall`, `AiClanBoard`, `AiClanNames`, `AiCrest`.
- **Описана.** 18zzzl (тактика рейда), 18zzzh (разбор рейда), 18zzzg, 18zzzf (сбор рейда), 18zzze (клан одевает своих), 18zzzd,
  18zzs (академия, отмена рейда), 18zzl (испытание), 18zd, 18zc (кланы). ADR-0095, ADR-0091, ADR-0090, ADR-0089, ADR-0088,
  ADR-0087, ADR-0058. Спека — `docs/clans_spec_2026-11-18.md`.
- **Харнессы.** `clan_academy_test`, `clan_needs_test`, `clan_trial_test`, `raid_orders_test`, `group_clan_test`, `fit_test`,
  `run1220_test`, `crest_test`, `tutor_test` (разбор рейда), `agent_test` (тактика).
- **Данные.** Пишет `data\aibots\clans.json`, `crest_format.json`, `raid_lessons.json` (уроки рейдов); страницы доски `_bbsclans`.
- **Цвет.** Красный: `AiClanCore` (склад клана, роспуск пустых кланов), `AiClanStock`, `AiClanFund`, `AiClanBring` (вещи и казна
  клана), `AiRaid` (настоящие боссы, эпики), формат `clans.json`. Жёлтый — остальное.

### Осады

- **Что.** Осада замка раз в день по кругу: регистрация, пачки с ролями, оборона слоями, ворота, печать, осадные машины, Варсмиты.
- **Файлы и вход.** `AiClan.tick` → `AiSiege.tick`; план замка — `AiSiegePlan`; бой пачек — `AiSiegeWar`; логика — `AiSiegeDefence`,
  `AiSiegeDoors`, `AiSiegePosts`, `AiSiegeClimb`, `AiSiegeSeal`, `AiDoorPacket`; Варсмит 76 в клане — `AiSiegeSmith`; отладка ГМа —
  `AiSiegeDebug`.
- **Описана.** 18zp, 18zo, 18zn, 18zm, 18zj (осады). Крючки H10, H11, H13, H14.
- **Харнессы.** `siege_plan_test`, `siege_hinge_test`.
- **Данные.** Пишет `data\aibots\siege_posts.json`, `siege_smiths.json`, журнал `log\aibots\siege_<замок>.log`; ключ `life.ini`
  `SiegeHour`.
- **Цвет.** Красный: четыре крючка ядра, двери замка, удаление персонажей Варсмитов. `AiSiegeWar` — больше 4 400 строк при лимите ~800.

### Семь Печатей и манор

- **Что.** Запись к жрецу, печати и подземелья, AA у Маммона, Фестиваль Тьмы, катакомбы пачкой; манор замков: посев, сбор, сдача урожая.
- **Файлы и вход.** `AiGoals` → `AiSigns.tick`; `AiSignsDungeon` (выходы в подземелья), `AiSignsTrade`, `AiSignsParty`, `AiFestival`;
  правила доступа — `AiSignsRules` (им пользуется скрипт датапака `SevenSignsGuides`); запись — `AiSigns.openRegistration`; манор —
  `AiManor.init`, `AiManor.onKill`, `AiManorTown`.
- **Описана.** 18zzzc (запись), 18zzs (манор), 18zzc (Разлом закрыт временно), 18zg. ADR-0086, ADR-0058, ADR-0049.
- **Харнессы.** `signs_test`, `manor_seed_test`, `route_links_test`, `rift_test`, `console_test`.
- **Данные.** Оверлей `src/datapack/scripts/custom/SevenSignsGuides/SevenSignsGuides.java` (гиды 50130 / 50131), спавны Маммона.
- **Цвет.** Красный: `AiSigns` (период Семи Печатей для всего мира, крючок H9), `AiSignsRules` (общий контракт со скриптом
  датапака). Жёлтый — остальное.

### Речь, память, характер

- **Что.** Ответ бота живому игроку и другим ботам через локальную модель; личность, биография, отношения и память; хроника мира;
  фоновые истории; имена ботов; веб-поиск агента.
- **Файлы и вход.** `AiBotManager.heard` — строка чата → `AiLlm.requestDecision` / `AiLlm.requestReport`; фон — `AiLife.init` и
  `AiLife.tick`; рядом `AiPersona`, `AiMemory`, `AiCareer`, `AiChronicle`, `AiDossier`, `AiLore`, `AiSpeech`, `AiTools`, `AiWeb`,
  `AiNames`, `AiNameMatch`, `AiTranslit`, `AiEcho`, `AiLlmSlots`, `AiBrain`. Бот на облачной модели — отдельный паспорт ниже.
- **Описана.** 18zzzm (один ответ на просьбу, характер Claude), 18zzzg (эхо в памяти), 18zu (разборы и воспоминания на чат-модели), 18zi (нагрузка), 18a (две модели), 16 (агент с
  инструментами), 15, 6 (контракт LLM).
  ADR-0096, ADR-0090, ADR-0066.
- **Харнессы.** `llm_lane_test`, `wiring_test`, `fit_test`, `run_fixes_test`, `names_test`, `translit_test`.
- **Данные.** Читает `kb/world_lore.json`, `kb/bio_library.json`; пишет `data\aibots\life.ini`, `memory\<бот>.json`,
  `chronicle.json`, `agent.ini`, `web_cache.txt`. Модели — порты 8080 (чат) и 8081 (фон), `llm/run_4b.bat`, `llm/run_8b.bat`.
- **Цвет.** Красный: контракт с моделью (`AiLlm` и [раздел 6](../architecture/06-kontrakt-llm.md) меняются вместе), формат памяти
  ботов и хроники. Зелёный: `AiNames` и библиотека биографий через `gen_bio_library.py`. Жёлтый — остальное.

### Спутники и силы рассказчика

- **Что.** Спутница Claude и другие спутники живого игрока: служба, зов, уровень и комплект вслед за хозяином, перерождение; силы
  рассказчика по слову хозяина; «оживлённые» NPC и воплощения эпиков; болтовня спутников; облачная модель; голос.
- **Файлы и вход.** `AiCompanion` — фасад семьи (`AiCompanion.tick` из тика бота, `AiCompanion.onChat`); тела — `AiCompanionBody`,
  `AiCompanionKit`; логика — `AiCompanionState`, `AiCompanionService`, `AiCompanionCall`, `AiCompanionOrders`, `AiCompanionFit`,
  `AiCompanionWords`, `AiTemper`; силы — `AiPowers`, `AiPowersCheck`, `AiPowersQuick`, `AiPowersBody.run`, `AiPowersWorld`;
  «оживлённые» — `AiPuppet*`; болтовня — `AiBanter.tick`, `AiBanterTalk`; облако — `AiCloud*` и паспорт ниже (там же режиссёр сцен);
  голос — `AiVoice`, `AiWitness`.
- **Описана.** 18zzzn (режиссёр сцен), 18zzzg (Claude под каждого хозяина), 18zzzf (комплект), 18zzk, 18zzj, 18zzi, 18zzh. ADR-0097, ADR-0090, ADR-0089, ADR-0039,
  ADR-0038, ADR-0037, ADR-0036. Гайд игроку — `docs/companion_guide.html`.
- **Харнессы.** `companion_test` (белый список врезок), `powers_test`, `puppet_test`, `cloud_test`, `voice_test`, `banter_test`,
  `quick_test`, `temper_test`, `witness_test`, `fit_test`, `run1220_test`, `epic_double_test`, `director_test`.
- **Данные.** Читает `kb/powers.json`, `kb/tempers.json`, `kb/epic_doubles.json`, `kb/npc_aliases.json`; пишет
  `data\aibots\companion.json`, `cloud_usage.json`, журнал `log\aibots\powers.log`. Ключ облака лежит вне проекта, модуль его не
  отдаёт.
- **Цвет.** Красный: силы рассказчика и их каталог, выдачи спутнице (три исключения из «никаких выдач» — `CLAUDE.md` 2.3),
  перерождение (удаляет персонажа), «оживлённые» и воплощения эпиков (настоящий эпик не цель и не спавнится), облако и его ключ,
  формат `companion.json`. Зелёный: `AiCompanionWords` (строки). Жёлтый — остальное.

### Бот на облачной модели: наставник, руки, агент, режиссёр

- **Что.** Облачная модель у выбранных ботов (страница, не слово в игре): разговор и решения, наставник для смертей, квестов,
  подземелий и рейдов, полное управление по слову игрока, «руки и глаза» (просьба собирается из простых движений), облачный агент со
  свободными командами и гайдами квестов и рейдов, режиссёр сцен в режиме сил.
- **Файлы и вход.** Кому дана модель — `AiModels` (`cloud`, `tutored`, слова игрока — `word` / `mind`); дверь к деньгам одна —
  `AiCloud.ask`; наставник — `AiTutor.ask` / `consider`, ведение — `AiTutorDrive.lead`; руки — `AiHands.start` и цикл `look`, тело
  движений — `AiHandsBody`; агент — `AiAgent` (дела), `AiAgentRun.order` (команды, права `Right`), `AiAgentEyes`, `AiAgentGm`,
  `AiAgentFiles` (чтение исходников), `AiAgentQuests`, `AiAgentGuides`, `AiAgentRaid`; режиссёр — `AiDirector.door` в
  `AiBotManager.ask`, актёры — `AiPuppetScene` через `AiPuppet.actor`.
- **Описана.** 18zzzn, 18zzzm, 18zzzl (агент), 18zzzk (один разум), 18zzzj (руки), 18zzzi (модель у каждого бота), 18zzzh
  (наставник). ADR-0097, ADR-0096, ADR-0095, ADR-0094, ADR-0093, ADR-0092, ADR-0091.
- **Харнессы.** `tutor_test`, `hands_test`, `agent_test`, `director_test`, `cloud_test`, `console_test`; облако харнессы не зовут.
- **Данные.** Пишет `data\aibots\cloud_bots.json`, `agent_guides.json` (`"format": 1`), `cloud_usage.json` (расход по ботам), журналы
  `log\aibots\tutor.log`, `wishes.log`; ключи `life.ini` `CloudTutor*`, `CloudAgent`, `CloudAgentSteps`; страница «ИИ и спутники»
  (`ai.html`, `/api/ai/bots`, `/api/ai/agent`).
- **Цвет.** Красный: дверь к деньгам `AiCloud.ask` (второго пути к облаку и второго выключателя нет), права команд агента
  (`AiAgentRun.Right`: `gm` обычному боту — никогда), корни чтения `AiAgentFiles.ROOTS` (без настроек сервера), цель сцены — единственное
  исключение из «оживлённый не бьёт игроков» (`AiDirector.needYes`), одобрение гайда владельцем. Жёлтый — остальное.

### Панели ГМа, карта, страницы настроек

- **Что.** Окно ГМа `//aibot panel` и домашняя страница Alt+B; редактор карты дорог и страницы настроек в браузере на этом же ПК;
  отладчик маршрутов.
- **Файлы и вход.** `AiPanel.command` (страница доски ставится при старте модуля); `AiMap.start` — веб-сервер только на 127.0.0.1;
  ручки — `AiConsole.handle`, `AiConsoleSigns`, `AiConsoleTraders`, `AiMapApi`; тайлы и слои — `AiMapTiles`, `AiMapZones`;
  `AiRouteDebug`.
- **Описана.** 18zzt (разделы редактора), 18zzv (страница настроек), 18zzg (макетник панелей), 18p (окно Alt+B), 18o (редактор
  карты). ADR-0063, ADR-0059, ADR-0048.
- **Харнессы.** `console_test`, `map_api_test`, `map_page_test` (под Node), `html_layout_test`, `map_zones_test`.
- **Данные.** Читает `kb/zone_names.json`; пишет `data\aibots\route_edits.json`; страницы — `src/aibots/web/`.
- **Цвет.** Красный: `AiMap`, `AiConsole*`, `AiMapApi` — HTTP-ручки (только 127.0.0.1, GET — только состояние, остальное POST, ключ
  облака не возвращается). Жёлтый: `AiPanel`, страницы доски (кнопки действуют, HTML клиента — правила `CLAUDE.md` 4б, иначе вылет
  клиента). Зелёный: страницы `src/aibots/web/`.

### Крючки в ядре

- **Что.** Правки ядра Mobius H1–H23 по 1–3 строки: старт модуля, кнопки окна NPC, дуэль, вход игрока, бот в сети, мана Shadow,
  квестовые предметы лаборатории, двери, рес на осаде, розетки автоплея, дистанции трейда и ауры меча, окно сервера, свита
  рейд-босса в покое (H22), цена продажи вещи NPC (H23).
- **Файлы и вход.** `Apply-Hook` в `setup/09_build_bots.ps1`; закреплённый коммит ядра — `setup/01_core_pin.ps1`.
- **Описана.** [Раздел 7](../architecture/07-kryuchki-v-yadre.md) — таблица крючков; `CLAUDE.md`, раздел 4.
- **Харнессы.** `minion_hook_test` (H22), `splash_hook_test` (H21), `cursed_aura_test` (H20), `clan_trial_test` (H19); `tools/setup_test/` — `CorePinTest.ps1`.
- **Цвет.** Красный: крючок меняет сервер для всех, а шаг 09 крючки только добавляет.

### Установка, сборка, обновление

- **Что.** Шаги `setup\NN_*` и мастер: ядро, база, клиент, сборка модуля, правила сервера, модели, обновление из git и мир ботов.
- **Файлы и вход.** Мастер `setup/00_wizard.ps1`; сборка модуля — `setup/09_build_bots.ps1`; правила сервера — `setup/10_server_rules.ps1`
  с защитой настроек `setup/10_rules_keep.ps1`; обновление — `setup/23_update.ps1`, мир ботов — `setup/23_world.ps1`.
- **Описана.** Раздел 2 архитектуры; `README.md` в корне; ADR по номеру шага (поиск по имени шага в `docs/adr/`).
- **Харнессы.** `tools/setup_test/` — наборы на каждый шаг, `client_fire_test`, `client_ru_test`.
- **Цвет.** Красный: шаги базы, обновления и мира, ядра, правки `hosts` и клиента; откаты — шаги `*_undo`. Шаги запускает
  пользователь на своём ПК (`CLAUDE.md`, раздел 5).

### База знаний и генераторы

- **Что.** Справочник мира для ботов: предметы, NPC, квесты, дороги, телепорты, цены, профили классов — из датапака и клиента.
- **Файлы и вход.** Генераторы `kb/tools/*.py` (порядок — `CLAUDE.md` раздел 7, «База знаний»); загрузчики — `AiData.loadKb`, `AiKb`.
- **Описана.** 10, 10a, 10b, 17a, 17c.
- **Харнессы.** `class_gear_table_test`, `craft_kb_test`, `map_zones_test`, `epic_double_test`, `route_links_test`.
- **Цвет.** Зелёный: таблицы через генератор и правка исходных `.txt` в `kb/tools/`. Жёлтый: рукописные `kb/actions.json`,
  `kb/route_links.json`, `kb/npc_aliases.json`, `kb/world_lore.json`. Красный: `kb/powers.json` (силы) и `kb/goal_roads.json` (только
  оффлайн-расчёт).

### Оверлей датапака

- **Что.** Свои и изменённые файлы датапака поверх стока: гиды Семи Печатей, торговцы, ГМ-шоп, ремесленники Гирана, телепортисты,
  правило агра по игрокам, воплощения эпиков.
- **Файлы и вход.** `src/datapack/`: скрипты `SevenSignsGuides`, `LuxuryGoods`, `LiveServer`, `GiranCrafters`, эффект
  `src/datapack/scripts/handlers/skill/effects/AggroRule.java`, NPC `src/datapack/stats/npcs/custom/EpicDoubles.xml`; ставит шаг 10.
- **Харнессы.** `aggro_test`, `epic_double_test`, `traders_test`, `html_layout_test`.
- **Цвет.** Жёлтый. Красный: `EpicDoubles.xml` (шаблон настоящего эпика не спавнится никогда) и копии стоковых эффектов агра — при
  обновлении Mobius сливаются руками.

### Голосовой помощник

- **Что.** Отдельная программа: распознаёт речь игрока и пишет её в чат игры, озвучивает реплики ботов.
- **Файлы и вход.** `src/voice/`, запуск — `start_voice.bat`; движки ставит шаг 25, запущенные `piper.exe` держит `VoiceEngine` (движок на
  каждую реплику заново не запускается); на стороне модуля — `AiVoice` (`/api/voice/*`).
- **Описана.** 18zzzm (быстрый голос), 18zzi, 18zzk. ADR-0096, ADR-0037, ADR-0039.
- **Харнессы.** `voice_test`.
- **Цвет.** Жёлтый. Голос игрока на диск не пишется, журнал помощника — без текста речи.

## Расхождения, найденные при сборке страницы

Не ошибки поведения — расхождения описаний; правятся отдельной задачей:

- `AiLimits`: заголовок файла — «Body file», в `CLAUDE.md` 2.3 — «логика».
- `AiSignsRules`: заголовок — «read-only core calls (SevenSigns getters)», в `CLAUDE.md` 2.3 — «только логика».
- `AiBotManager` вызывает ядро (вход модуля, слушатели, команды), но в `CLAUDE.md` 2.3 телом не назван. Без пометки «тело / логика» в
  заголовке ещё семь файлов: `AiBuffs`, `AiCareer`, `AiGoals`, `AiGroup`, `AiLegacy`, `AiMemory`, `AiTools`.
- 55 файлов модуля из 211 длиннее лимита ~800 строк (`CLAUDE.md` 3.3); самые большие — `AiBuffs` (6 100), `AiSiegeWar` (4 400), `AiHunt`
  (4 100). Такие файлы читать поиском, затем диапазоном.
