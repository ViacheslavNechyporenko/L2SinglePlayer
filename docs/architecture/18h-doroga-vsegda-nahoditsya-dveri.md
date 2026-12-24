## 18h. Core 06.11b: дорога всегда находится, двери, SoE 10 с, хил, окно ГМа, навыки ИИ (2026-11-06, по прогону 06.11)
**Почему.** Прогон 06.11 (50 ботов, 2.8 ч): 7 ботов 20–85 мин стояли в **закрытых дверях клан-холлов** (склад искался среди всех NPC — Black 35384 и Horner 35400 —
менеджеры клан-холлов; путь ядра `PathFinding` дверей не знает, `Creature#updatePosition` останавливает бота на линии двери, и с неё не принимается ни одно движение);
1 266 «NO WAY» и 1 492 «cannot get onto the road» (хопы и обходы ±165° угадывают, путь ядра ≤ ~3 500); 27 ложных «качелей» между мобами; Self Heal в авто-бафах.

**`AiPath` (36-й файл, тело).** Запрос `request(откуда, куда, arrive, instance, avoid)` → билет; 2 потока «AiPath-1/2» решают A* из `RouteGen` (раздел 17a): состояние — клетка
с слоем, N/E/S/W по NSWE, диагональ — если можно по обеим сторонам, подъём на клетку ≤ 40 (шов слоёв — как в `canMoveToTarget`), спуск ≤ 400 (дороже), клетка у стены +2;
закрытые двери с collision (`DoorData#getDoors`, Z-диапазон) — стены в 30 от линии; `avoid` (место, где бот упёрся) — стены в 40. Цель: в (arrive−20)/16 клетках (≤ 10) и |dz| < 128;
NPC, у которого геодата на 64+ выше спавна (под крышей), — ищется на высоте спавна. Бюджет 600 000 клеток (~0.5 с), дальше 14 000 по прямой — отказ (дороги, ГК). Путь режется на хопы
≤ 1 200, каждый принимает `GeoEngine#canMoveToTarget` (двери, заборы) — ядро идёт хоп прямой, без своего поиска. Кэш: 600 путей по корзинам 128, 10 мин (если первый хоп достижим).

**`AiMove`**: (1) новая цель ≤ 9 000 не по прямой → путь AiPath — идёт как дорога «GEO PATH» (тот же ход по точкам, `entryPoint`); нет пути → старые дороги/хопы (`_geoGoalFailed`);
(2) вход на дорогу (точка 1 не по прямой или дальше хопа) и «cannot get onto the road» → путь до точки дороги, остаток дороги приклеивается; (3) каждая неудача → `geoRecover`:
точка в 64 перед ботом — в `avoid`, путь к цели (≤ 14 000) или к точке дороги в ~5 000 впереди; до 4 поисков на цель, потом старая лестница неудач; (4) `reach` не считает проходом путь ядра
через закрытую дверь; (5) **замёрз** (`frozen`): идёт go(), бот не сидит/не кастует/не в бою, 10 с не сдвинулся на 25 → в 80 от закрытой двери или второй раз за 90 с — `AiBot.unstuck`,
иначе `stopMove` + шаг 150–250 в сторону, где `canMoveToTarget`, и план заново. Пока ждёт ответ AiPath (≤ 6 с) — стоит (это не «замёрз»).

**Прочее.** `AiSocial.isPrivateNpc` — ClanHallManager, ClanHallDoorman, всё в ClanHallZone — исключены из `findNpc/findNpcs`. `AiBot.progressWatch`: в городе без сдвига на 600 за 14 мин —
/unstuck. `AiIntent.ownerOf`: «идёт к мобу/бродит по месту охоты/идёт на охоту» = `hunt`, «…квест «Q»…» = `quest Q`; `AiBot.onOscillation`: если сильная цель — квест/город,
переплана нет. `AiQuest.talkTo`: зона «подхожу сам» 1 800 держится до 2 700; `AiLearned.lastLeg/entryTo/taughtBy` — выученная дорога после последнего телепорта (прыжок > 1 500), где она
начинается, кто научил; квест едет к началу выученной дороги (зона −600 000−npcId), рядом — идёт ею; `helpNeed`/`AiRescue.tick` закрывают нужду «проведи», если дорогу уже знают.
`AiRescue`: SCOUT только ближе 15 000; фраза модели — если рядом настоящий игрок (`AiSocial.realPlayerNear` 1 500) и не чаще 10 мин.

**SoE и /unstuck** (`AiBot.startEscape`): `useEscapeScroll` → 10 с, `teleportToTown`/`unstuck` → 20 с; бот стоит (`stopMove`, тик и насос только ждут), игроки видят `MagicSkillUse`
2013 / 1050; в конце свиток списывается и `teleportToTownNow`; смерть — отмена. `AiTrip.escapeStep`, `AiHunt.townReplan`, `AiErrand` «в город»: дальше 2 500 — SoE, без него /unstuck.
`AiHunt.flee`: читает, когда мобы отстали (бег до 3 × 15 с). Сервер: `10_server_rules` шаг 6 — `hitTime` скилла 2013 = 10 000 (и для игроков).

**Хил.** `AiReflex.refreshAutoBuffs` (и при старте автоплея): только эффекты с длительностью (`getAbnormalTime() > 0`), без HEAL/CPHEAL/MANAHEAL/DISPEL и крафта 1320–1322.
`AiCombat.selfHealDue`: HP < 65%, пауза 6 с между самохилами (ниже 30% — без паузы), лучший доступный HEAL на себя (SELF/ONE/PARTY); и в рефлексе поддержки (охота), и в PvP.

**Окно ГМа** (`AiPanel`, `//aibot panel`, ссылки `bypass -h admin_aibot panel <вкладка> <бот> [арг]`): Боты (14 на страницу) → Бот → Инвентарь (16 на страницу; надеть
`useEquippableItem`, снять `unEquipItemInSlot`, исп. `AiAct.useItem`, удалить `destroyItem`, добавить `addItem` по id или имени KB; после — 30 мин без автосмены шмота) → Квесты
(`getAllActiveQuests` + cond, шаг AiQuest, нужда, спасение) → Эффекты (`getEffectList().getEffects()`, `stopSkillEffects`) → Навыки ИИ. Страница ≤ 7 600 знаков.

**Навыки ИИ** (`AiBehavior`, 38-й файл). Словарь 16 действий (`OPS`, текст для модели) + 3 примера (собрать пачку, бить по ассисту, обматерить игрока); ответ по json_schema
{name, keys, loop, max_loops, steps[{op,…}], explain}; `parse` выбрасывает незнакомые op, ≤ 12 шагов, ≤ 200 повторов. `AiLlm.requestPlayerJson` — приоритет игрока на чат-модели.
`AiSkills.learnProgram` — в `learned_skills.json` (program/keys/explain), `findLearned` ищет и по ключам, `learnedLine` показывает ключи модели чата. Исполнение — `AiGoals` режим BEHAVIOR:
`Run.tick` каждые 3 с и в насосе 0.6 с; find_mob (`AiAct.findMonster`: free/any/aggressive/attacking_leader/attacking_me, не выше +6 ур.), go (AiMove), hit (до агра на бота, 8 с),
attack, wait (mob_dead / mob_on_leader / mob_on_me / near_leader), assist/follow (режим лидера; sec 0 — до команды), say (варианты, {leader}/{target}/{mob}), emote, use_skill, use_item, rest,
pickup, stop_if, go_town. Конец: команда игрока (`setMode`), лидер > 4 000 или вышел, HP < 20%, 45 мин; итог — шёпотом лидеру. Чат: «новый навык: …» = кнопка окна.
