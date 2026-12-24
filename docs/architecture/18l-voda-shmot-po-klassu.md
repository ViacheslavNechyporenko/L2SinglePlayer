## 18l. Core 07.11: вода, шмот по классу, профы вовремя, пати без тупиков, панель в Alt+B (2026-11-07, по ночи 07.11 и 8 пунктам пользователя)
**Почему.** Ночь 07.11 (50 ботов, 10 ч): 2 976 смертей, из них 349 — утопление на суше; GEAR — причина ~75% смертей (оружие NG на 30–48); 4.35 млн адены на телепорты; 1-я профа на 22–44,
2-я — ни у кого; Isus стоял 10 ч; пары ботов ассистили друг друга по часу; вещи петов надевались сотни раз. Пользователь: профы, шмот по классу, панель в Alt+B и инвентарь как Alt+V.

**Вода** (`AiBot.waterGuard`, тик до побега/SoE). Ядро топит игрока задачей `WaterTask` (1% max HP/с, убийца — он сам), пока `isInsideZone(WATER)` (счётчик зон) > 0. У ботов счётчик
оставался > 0 вдали от воды (бот ещё и двигался как «плавающий», без земли — `Creature` 4276/4534). Источник утечки в ядре не найден; лечение в теле: нет `WaterZone` в точке бота
(`ZoneManager#getZone(player, WaterZone.class)`) — `setInsideZone(WATER, false)` до нуля, `stopWaterTask`, `broadcastUserInfo`, лог `WATER`; в настоящей воде > 35 с — `useEscapeScroll`,
без SoE — `teleportToTown` (лог `WATER … escapes before drowning`).

**Шмот по классу** (`kb\class_gear.json` ← `kb\tools\kb_class_gear.py --kb kb --out kb [--npc-ids ids.json]`; читает items.json, gear.json, armor_sets.json; переписывает gear.json).
Роль (14): виды оружия (по порядку), стат оружия (`patk`/`matk`), тип брони, щит, 1-й и 2-й сет на каждый грейд. Классы: 31 вторая профа → роль; 3-я профа и классы до неё — роль своей
2-й (база/1-я — роль ветки по умолчанию). План (роль × грейд): 5 лучших видов роли по стату (оружие бойца не «маговское»: P.Atk ≥ M.Atk; щитовой роли — без двуручного), части сетов, бижа и щиты
по M.Def/P.Def. gear.json: без `for_npc`/«Only for wolves…»/«Monster Only» (105 шт.), со статами `patk, matk, pdef, mdef, spd`.
`AiData`: `gearStats(id)`, `roleOfClass(id)`, `roleSpec(role)`, `gearPlan(role, grade)` (записи `RoleSpec`, `GearPlan`). `AiBrain.Profile` + поле `role`; `profile(chain)` — сначала роль из плана,
иначе старые `PROFILES`. `AiSocial.gearChain`: до 2-й профы первой в цепочке идёт цель призвания (`AiCareer.targetClass`, если она потомок текущего класса).
Оценка (`AiBrain.score`): грейд (1e9) → оружие: база 600 млн − 50 млн × место вида в списке роли + стат × 1000 + цена/1000 (маговское у бойца −300 млн); броня/щит: P.Def × 1000, бижа:
M.Def × 1000; часть 1-го / 2-го сета роли этого грейда — +500 / +300 млн (`planSet`; без class_gear.json — старое «каст-сеты магам»). В `planTrip` «копит на часть сета» — для любого класса.

| Профа (id) | Роль | <20 (NG) | 20+ (D) | 40+ (C) | 52+ (B) | 61+ (A) | 76+ (S) |
|---|---|---|---|---|---|---|---|
| Gladiator (2) | DUELIST | Great Sword / Wooden Breastplate | Bastard Sword*Crimson Sword / Brigandine Tunic | Shamshir*Shamshir / Full Plate Armor | Samurai Long Sword*Samurai Long Sword / Blue Wolf Breastplate | Damascus * Tallum Blade / Majestic Plate Armor | Tallum Blade*Dark Legion's Edge / Imperial Crusader Breastplate |
| Warlord (3) | POLEARM | Lance / Wooden Breastplate | Glaive / Brigandine Tunic | Orcish Poleaxe / Full Plate Armor | Lance / Blue Wolf Breastplate | Tiphon's Spear / Majestic Plate Armor | Saint Spear / Imperial Crusader Breastplate |
| Paladin (5) | TANK | Dream Sword / Wooden Breastplate | Elven Long Sword / Brigandine Tunic | Samurai Longsword / Full Plate Armor | Sword of Damascus / Doom Plate Armor | Sirra's Blade / Dark Crystal Breastplate | Forgotten Blade / Imperial Crusader Breastplate |
| Dark Avenger (6) | TANK | Dream Sword / Wooden Breastplate | Elven Long Sword / Brigandine Tunic | Samurai Longsword / Full Plate Armor | Sword of Damascus / Doom Plate Armor | Sirra's Blade / Dark Crystal Breastplate | Forgotten Blade / Imperial Crusader Breastplate |
| Treasure Hunter (8) | DAGGER | Knife / - | Mithril Dagger / Reinforced Leather Shirt | Crystal Dagger / Plated Leather | Demon's Dagger / Leather Armor of Doom | Naga Storm / Dark Crystal Leather Armor | Angel Slayer / Draconic Leather Armor |
| Hawkeye (9) | ARCHER | Bow / - | Light Crossbow / Manticore Skin Shirt | Eminence Bow / Plated Leather | Bow of Peril / Zubei's Leather Shirt | Shyeed's Bow / Majestic Leather Armor | Draconic Bow / Draconic Leather Armor |
| Sorcerer (12) | NUKER | Mage Staff / Tunic of Devotion | Atuba Hammer / Tunic of Knowledge | Deadman's Staff / Karmian Tunic | Staff of Evil Spirits / Avadon Robe | Branch of the Mother Tree / Dark Crystal Robe | Imperial Staff / Major Arcana Robe |
| Necromancer (13) | NUKER | Mage Staff / Tunic of Devotion | Atuba Hammer / Tunic of Knowledge | Deadman's Staff / Karmian Tunic | Staff of Evil Spirits / Avadon Robe | Branch of the Mother Tree / Dark Crystal Robe | Imperial Staff / Major Arcana Robe |
| Warlock (14) | SUMMONER | Mage Staff / Tunic of Devotion | Atuba Hammer / Mithril Tunic | Deadman's Staff / Karmian Tunic | Staff of Evil Spirits / Blue Wolf Tunic | Branch of the Mother Tree / Majestic Robe | Imperial Staff / Major Arcana Robe |
| Bishop (16) | HEALER | Mage Staff / Tunic of Devotion | Atuba Hammer / Mithril Tunic | Deadman's Staff / Divine Tunic | Staff of Evil Spirits / Blue Wolf Tunic | Branch of the Mother Tree / Majestic Robe | Imperial Staff / Major Arcana Robe |
| Prophet (17) | BUFFER | Mage Staff / Tunic of Devotion | Atuba Hammer / Mithril Tunic | Deadman's Staff / Divine Tunic | Staff of Evil Spirits / Blue Wolf Tunic | Branch of the Mother Tree / Majestic Robe | Imperial Staff / Major Arcana Robe |
| Temple Knight (20) | TANK | Dream Sword / Wooden Breastplate | Elven Long Sword / Brigandine Tunic | Samurai Longsword / Full Plate Armor | Sword of Damascus / Doom Plate Armor | Sirra's Blade / Dark Crystal Breastplate | Forgotten Blade / Imperial Crusader Breastplate |
| Swordsinger (21) | TANK | Dream Sword / Wooden Breastplate | Elven Long Sword / Brigandine Tunic | Samurai Longsword / Full Plate Armor | Sword of Damascus / Doom Plate Armor | Sirra's Blade / Dark Crystal Breastplate | Forgotten Blade / Imperial Crusader Breastplate |
| Plains Walker (23) | DAGGER | Knife / - | Mithril Dagger / Reinforced Leather Shirt | Crystal Dagger / Plated Leather | Demon's Dagger / Leather Armor of Doom | Naga Storm / Dark Crystal Leather Armor | Angel Slayer / Draconic Leather Armor |
| Silver Ranger (24) | ARCHER | Bow / - | Light Crossbow / Manticore Skin Shirt | Eminence Bow / Plated Leather | Bow of Peril / Zubei's Leather Shirt | Shyeed's Bow / Majestic Leather Armor | Draconic Bow / Draconic Leather Armor |
| Spellsinger (27) | NUKER | Mage Staff / Tunic of Devotion | Atuba Hammer / Tunic of Knowledge | Deadman's Staff / Karmian Tunic | Staff of Evil Spirits / Avadon Robe | Branch of the Mother Tree / Dark Crystal Robe | Imperial Staff / Major Arcana Robe |
| Elemental Summoner (28) | SUMMONER | Mage Staff / Tunic of Devotion | Atuba Hammer / Mithril Tunic | Deadman's Staff / Karmian Tunic | Staff of Evil Spirits / Blue Wolf Tunic | Branch of the Mother Tree / Majestic Robe | Imperial Staff / Major Arcana Robe |
| Elven Elder (30) | HEALER | Mage Staff / Tunic of Devotion | Atuba Hammer / Mithril Tunic | Deadman's Staff / Divine Tunic | Staff of Evil Spirits / Blue Wolf Tunic | Branch of the Mother Tree / Majestic Robe | Imperial Staff / Major Arcana Robe |
| Shillien Knight (33) | TANK | Dream Sword / Wooden Breastplate | Elven Long Sword / Brigandine Tunic | Samurai Longsword / Full Plate Armor | Sword of Damascus / Doom Plate Armor | Sirra's Blade / Dark Crystal Breastplate | Forgotten Blade / Imperial Crusader Breastplate |
| Bladedancer (34) | DUELIST | Great Sword / Wooden Breastplate | Bastard Sword*Crimson Sword / Brigandine Tunic | Shamshir*Shamshir / Full Plate Armor | Samurai Long Sword*Samurai Long Sword / Blue Wolf Breastplate | Damascus * Tallum Blade / Majestic Plate Armor | Tallum Blade*Dark Legion's Edge / Imperial Crusader Breastplate |
| Abyss Walker (36) | DAGGER | Knife / - | Mithril Dagger / Reinforced Leather Shirt | Crystal Dagger / Plated Leather | Demon's Dagger / Leather Armor of Doom | Naga Storm / Dark Crystal Leather Armor | Angel Slayer / Draconic Leather Armor |
| Phantom Ranger (37) | ARCHER | Bow / - | Light Crossbow / Manticore Skin Shirt | Eminence Bow / Plated Leather | Bow of Peril / Zubei's Leather Shirt | Shyeed's Bow / Majestic Leather Armor | Draconic Bow / Draconic Leather Armor |
| Spellhowler (40) | NUKER | Mage Staff / Tunic of Devotion | Atuba Hammer / Tunic of Knowledge | Deadman's Staff / Karmian Tunic | Staff of Evil Spirits / Avadon Robe | Branch of the Mother Tree / Dark Crystal Robe | Imperial Staff / Major Arcana Robe |
| Phantom Summoner (41) | SUMMONER | Mage Staff / Tunic of Devotion | Atuba Hammer / Mithril Tunic | Deadman's Staff / Karmian Tunic | Staff of Evil Spirits / Blue Wolf Tunic | Branch of the Mother Tree / Majestic Robe | Imperial Staff / Major Arcana Robe |
| Shillien Elder (43) | HEALER | Mage Staff / Tunic of Devotion | Atuba Hammer / Mithril Tunic | Deadman's Staff / Divine Tunic | Staff of Evil Spirits / Blue Wolf Tunic | Branch of the Mother Tree / Majestic Robe | Imperial Staff / Major Arcana Robe |
| Destroyer (46) | DESTROYER | Frintezza's Sword / Wooden Breastplate | Titan Hammer / Brigandine Tunic | Dwarven Hammer / Full Plate Armor | Star Buster / Blue Wolf Breastplate | Behemoth's Tuning Fork / Majestic Plate Armor | Dragon Hunter Axe / Imperial Crusader Breastplate |
| Tyrant (48) | FIST | Viper Fang / - | Scallop Jamadhr / Reinforced Leather Shirt | Great Pata / Plated Leather | Bellion Cestus / Leather Armor of Doom | Sobekk's Hurricane / Dark Crystal Leather Armor | Demon Splinter / Draconic Leather Armor |
| Overlord (51) | BUFFER | Mage Staff / Tunic of Devotion | Atuba Hammer / Mithril Tunic | Deadman's Staff / Divine Tunic | Staff of Evil Spirits / Blue Wolf Tunic | Branch of the Mother Tree / Majestic Robe | Imperial Staff / Major Arcana Robe |
| Warcryer (52) | BUFFER | Mage Staff / Tunic of Devotion | Atuba Hammer / Mithril Tunic | Deadman's Staff / Divine Tunic | Staff of Evil Spirits / Blue Wolf Tunic | Branch of the Mother Tree / Majestic Robe | Imperial Staff / Major Arcana Robe |
| Bounty Hunter (55) | DWARF_LIGHT | Flanged Mace / - | Bonebreaker / Reinforced Leather Shirt | Yaksa Mace / Plated Leather | Deadman's Glory / Leather Armor of Doom | Barakiel's Axe / Dark Crystal Leather Armor | Basalt Battlehammer / Draconic Leather Armor |
| Warsmith (57) | DWARF_HEAVY | Flanged Mace / Wooden Breastplate | Bonebreaker / Brigandine Tunic | Yaksa Mace / Full Plate Armor | Deadman's Glory / Doom Plate Armor | Barakiel's Axe / Dark Crystal Breastplate | Basalt Battlehammer / Imperial Crusader Breastplate |

Бижутерия (все роли, лучшая M.Def грейда): NONE: Blue Diamond Necklace, Coral Earring, Blue Coral Ring; D: Necklace of Darkness, Omen Beast's Eye Earring, Mithril Ring; C: Blessed Necklace, Nassen's Earring, Ring of Seal; B: Sage's Necklace, Sage's Earring, Ring of Queen Ant; A: Necklace of Frintezza, Earring of Orfen, Ring of Core; S: Tateossian Necklace, Tateossian Earring, Tateossian Ring


**Профы.** `AiQuest.prefersQuest`: профа положена и взнос (+ дорога) в сумке — покупка (кэш решения пересматривается); первое решение: «квестом» только если денег на взнос нет
(квест и копилка — что раньше). `AiBrain.professionFund(tier, level, weaponGrade)`: 2-я профа копится только при оружии грейда уровня (C на 40–51). Цены: `life.ini`
`ProfessionFee1/2/3` — игрокам, `BotProfessionFee1/2/3` — ботам (Core 07.11b: 50 000 / 500 000 / 1 000 000 000 и 50 000 / 100 000 / 5 000 000; `AiLife.professionFee(tier, bot)`), NPC 50101 (`LiveServer`) продаёт и 3-ю с 76.

**Зона по силе.** `AiHunt.gearLag(player)` = 5 × (грейд уровня − грейд оружия) + 2 × (грейд уровня − грейд нагрудника), ≤ 12; грейд уровня берётся на 3 уровня назад (отсрочка на покупку); `chooseZone` вычитает его из уровня; лидер пати — максимум по
членам (с поправкой на их уровень). `AiCoach.onFailure`: не-квестовое место бросается на час на 2-й смерти (квестовое — на 3-й). `AiHunt.onDeath` / `flee`: смерть и мирная зона гасят бег паники.
Свитки восстановления — со штрафа 2+, не дороже 1/6 свободной адены.

**Пати и сторож.** `AiGroup`: вступление — только при дороге ≤ 3 мин (`JOIN_ETA_MAX_S` 180), догонять ≤ 4 мин, ждать лидера ≤ 5 мин. `AiBot.assistLoop` (тик, перед группами): режим ASSIST/FOLLOW
на бота, у которого ASSIST/FOLLOW на этого — охотиться остаётся лидер пати, иначе лучший по `AiGroup.leadScore` (лог `ASSIST LOOP`). `AiBot.progressWatch` смотрит и пати ботов, и ассист бота
(`botsOnly`: в пати нет живых игроков, ассист — на бота): 5 мин без опыта и движения 4 000 — `AiGroup.leave` + HUNT (лог `WATCHDOG GROUP`); тик группы, державший бота, тоже проходит через
сторожа. Сторож-1 ставит квест на паузу 30 мин (`AiQuest.pause`). `AiBuffs`: сделка не начинается, если покупатель не потянет 55% цены даже одного бафа (раньше ~566 из 683 сделок —
«не сторговались» с бюджетом 0).

**Квесты.** `AiHunt.chooseZone`: место квеста заблокировано (нет денег на ГК / нет дороги) — не стоим, обычная охота; при адене ≥ цене телепортов + 1 000 — снова к квесту. `AiQuest`:
начало выученной дороги заблокировано — та же лестница помощи (раньше бот стоял: ветка выученной дороги возвращалась раньше проверки); NPC нет на месте 5 раз подряд — квест бросается,
`AiLearned.ban("npc:…")` для всех.

**Вещи петов.** `AiSocial.wearable(player, item)`: `!isForNpc()` и `checkCondition(player, player, false)`; `equipBest` снимает надетые «чужие» вещи и не берёт их из сумки. `AiData` пропускает
`pet: true` и имена петов/мобов из старого gear.json. ГМ-шоп: `gen_gmshop.py` и `gen_economy.py` пропускают `for_npc`; мультиселлы 9100101 (−22 Canine/Fang), 9100111 (−23 Wolf's/Hatchling's/Panzer).

**Панель в Alt+B** (`AiPanel.installBoard`, из `AiBotManager.init`; без правки ядра). Обработчик Home доски ядра (`getHandler("_bbshome")`) снимается (`removeHandler`) и регистрируется
обёртка `Board` с теми же командами + `_bbsaibot`: ГМ — `_bbshome` (Alt+B, вкладка Home) и `_bbsaibot <вкладка> [бот]` (только просмотр: bots, groups, bot, inv, quests, fx, skills) открывают
панель; остальное и все не-ГМ — исходный HomeBoard. В шапке панели «Server home» (`bypass _bbstop`) — обычная главная. Нет обработчиков (скрипты ещё грузятся) — повтор через 30 с.
**Инвентарь как Alt+V**: кукла 3×5 (серьги, шея, кольца, шлем, оружие, грудь, щит/левая рука, перчатки, ноги, сапоги, волосы, лицо, бельё) и сумка 8×3 на страницу (без адены) —
кнопки 32×32 с иконкой предмета (`ItemTemplate#getIcon`, нет иконки — smallbutton2), под ней +заточка или количество. Режим клика (на ГМа): Wear/use (по умолчанию: надетое — снять, сумка — надеть
или использовать), Info (имя, id, грейд, слот/вид/тип, P.Atk/M.Atk/P.Def/M.Def, цена, «вещь пета»), Delete. Команды `admin_aibot panel imode|iclick|iclickw`. Страница ≤ 12 000 знаков
(доска режет на 3 пакета, жёсткий предел ядра 12 270). Core 07.11f — ширина, правила HTML, сетка сумки 8 × 3 / 10 × 3 и короткие команды иконок: раздел 18p.
