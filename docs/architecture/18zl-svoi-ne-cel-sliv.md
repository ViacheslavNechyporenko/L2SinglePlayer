## 18zl. Core 26.11c: свои не цель, слив Дестра под лимиты, закрытый клан лаборатории, отставшие боты, бесплатное не продаётся (2026-11-26/27, разбор первой лаборатории и квиз пользователя)

**Свои** (`AiCombat.own(a, b)`): одна пати, один клан или один альянс — и не дуэль / олимпиада / ивент друг с другом. Своего не бьют никогда: `engage` отказывает
(любой вызов — долг клана, свалка рейда, фокус), `fightTick` заканчивает бой, если враг стал своим, шаг тактики SWITCH на своего игнорируется, `requestFight` —
«это свой», `helpFriend` / `protectFriend` / `AiClanRecruit.callClan` — не против своих. Фокус пати (`AiTacticsFight.focus / peel / better`, ближайший, не спящий)
пропускает своих относительно **себя** (`mine`), а не только «сторону врага»: в лаборатории Shillien Elder взял соклановцев (враг стоял с ними в пати) — Tyrant
его убил. Свой ударил (`onDamage`): без драки и зова, реплика один раз, ниже 50 % HP — уйти (`ownHit` → `flee`). Память удара остаётся (`AiPersona.onAttackedBy`).
**Пати после удара** (`AiSocial.hitBy`, `PARTY_GRUDGE_MS` 30 мин): бот не зовёт в пати того, кто его бил (`invite`, `AiGroup.inviteHuman`), и не идёт в его пати
(`acceptPartyInvite`; приглашение живого — отказ и шёпот в `AiBotManager`).

**Под лимиты** (`AiLimits`, тело: скиллы ядра, атака члена пати Ctrl+кликом, авто-банки и авто-соски). Frenzy 176, Guts 139, Zealot 420 — условие HP ≤ 30 %;
Frenzy и Guts — один слот эффекта (PINCH): Guts только пока Frenzy в откате и не висит (`limitSkill`, `gutsAllowed`; `AiTacticsPlan.emergency`, `AiRaid.destroyer`).
Guts и Zealot убраны из авто-бафов ядра (`AiReflex.lastingSelfBuff`), Frenzy — оставлен. Кто просит: Дестр / Титан с готовым Frenzy или Zealot (`whyNot`) — живой
в пати-чате, шёпотом боту или в общем чате с именем бота («слей меня под лимиты», слова `ASK`; «стоп» — конец); бот-Дестр в пати с хилом рядом (1200) —
в паузе перед пуллом РБ (`AiRaid.limitsTime`: фаза BUFF, босс без отражения) или в охоте пати, не чаще раза в 10 мин (`ASK_GAP_MS`), HP ≥ 80 %, не в бою.
Кто сливает (`pickDrainer`): бот пати в 900 — танк, воин, лучник, бафер, маг, саммонер, хил, даггер последним (криты); нет бота — Дестр ждёт ударов живого члена
пати (`drainer` 0). Как: `setHunting(false)` обоим, у сливающего сняты авто-соски (`AiBot.refreshSupplies` их не вернёт, пока сливает), тик 300 мс — простая
атака (`AiAct.attackCreature`), стоп на 27 %; удар, который может увести ниже 10 % (самый большой виденный × 1,3), не берётся; 45 с максимум. Бот-Дестр на
≤ 27 % жмёт Frenzy (Guts) и Zealot (`press`), благодарит, охота дальше (`setMode`). Пока идёт слив и 8 с после (если скиллы ещё не висят) — хил ждёт
(`holdHeal` в `AiTacticsSupport.priorityAlly`, `AiCombat.allyBelow`). Под лимитами: авто-банка ядра на 15 % (во время слива 8 %, `potionPercent`), не садится
отдыхать (`AiHunt.rest`), лидер пати его не ждёт (`tiredMember`); Frenzy / Guts на 30 % в охоте — `AiLimits.tick` (из `AiBot.tick` перед боем; пока бот в сливе
с любой стороны — остаток тика ждёт). Удары слива — не атака (`expected`): ни ответа, ни обиды, ни зова; сливающий — ничья цель ещё 40 с (`isDrainer`: флаг PvP;
`engage`, `AiPvp` «флагнутый», фокус, `AiTacticsSupport.foes`). Лог — категория LIMITS у Дестра.

**Клан лаборатории — закрытый и мирный** (`AiCraftLab.isLabClan`, по id или имени CraftLab). `AiClanCore.clans()` его не отдаёт → нет `AiClan.State` (`sync`,
`ensure` = null): ни варов, ни альянсов, ни набора, ни долгов, ни РБ / осад клана. `AiClanCore.join`: чужой в CraftLab и лаб-бот в чужой клан — отказ.
`declareWar`, `joinAlly`, `AiClanWar.declare` — не с ним. `AiClanDuty.give` — лаб-боту ничего (ни помощь, ни месть), `callClan` / `onMemberKilled` — не зовёт
и не мстит, мести ему нет. Вербовщики пропускают лаб-ботов. На месте отбиваются (`decide`, местный `callForHelp`).

**Отставшие** (`AiCraft`, логика; квиз 26.11). Грейды отдельно: `armorGrade` (грудь, ноги, шлем, перчатки, сапоги, щит у роли со щитом), `weaponGrade`.
`armorTarget`: на грейд выше надетой брони (с B, не выше уровня); ниже B при грейде уровня A+ — если есть B-часть (`holdsB`: надета B-броня или лежит вещь
B-плана / её Sealed) — доделать B, нет ни одной — сразу A (ступень A не пропускается). `weaponTarget`: ниже A — A, как только уровень позволяет A (до 61 —
B); с A — S только вместе с бронёй (`armorTarget` = S). Путь через B (`throughB`: хэш имени, 10 % ботов, `THROUGH_B_PERCENT`) — прежнее `craftGrade`
(всё B, включая топ-оружие B, — на Рынке будет B). `candidates(s, bot)`, `stock(s, bot, keep)` — по слотам: копилка S без того, что уже крафтится в S.
Журнал: грейд «броня/оружие», причина (`gradeReason`). Лаборатория: GOAL / STEP по правилу слота цели.

**Бесплатное не продаётся** (квиз 26.11: TK выставил 9 999 Soulshot B по 66, Darar — соски D / C). `AiMarket.surplusOf` без `AiBrain.isGmFree` (соски,
спиритшоты, заряды пета, стрелы, GHP, CP-банки, Gemstone C) → не в лоты, не в бартер, не ботам; `AiBazaar.post` — бот не выставит их и через другие пути;
старые такие лоты бот снимает сам (`AiBazaarBot.withdrawFree` в тике Рынка). Ответ на «куплю соски» (`AiShots`) — как был.

**Лаборатория.** Набор смешанного 75: штаны B-сета, если A-грудь не цельная (SE и Tyrant получили Tallum / кожаный верх без штанов → C-штаны → цель B);
`kitItems` — для харнесса. Отчёт показывает копилку S и без целей, метка «B path».

**Файлы.** Новый: `AiLimits` (тело). Изменены: AiCombat, AiTacticsFight, AiTacticsSupport, AiTacticsPlan, AiReflex, AiRaid, AiHunt, AiBot (`AUTO_POTION_PCT`,
крючок тика, соски), AiSocial, AiGroup, AiBotManager (чат, отказ в пати), AiPvp, AiCraft, AiCraftLab, AiClanCore, AiClan, AiClanWar, AiClanDuty, AiClanRecruit,
AiMarket, AiBazaar, AiBazaarBot. Харнесс `CraftLabTest` — ALL OK, 65 проверок.
