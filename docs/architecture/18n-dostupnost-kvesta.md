## 18n. Core 07.11d: доступность квеста — у NPC, купоны на оружие (2026-11-07, по ответам пользователя)
**Доступность квеста** (`AiQuest.offered`, зовёт `choose` для обычных квестов и квестов на профу, после дешёвых фильтров уровня / класса / дороги). Условия старта в скриптах Interlude не
декларативные (`addCond*` нет ни в одном из 344 скриптов) — они внутри `onTalk` (State.CREATED): уровень, раса, класс, предмет, пройденный квест, академия клана. Бот делает то же, что клик игрока, без похода:
`SpawnTable#getAnySpawn(npc)#getLastSpawn()` → `Quest#getStartConditionHtml` или `Quest#onTalk` → страница (`html`) → есть ссылка этого квеста (`pickLink`, не «отказаться») = даст. Состояние CREATED,
которое создаёт `getQuestState(player, true)`, удаляется (`Player#delQuestState`; CREATED в БД не пишется — `QuestState` конструктор только кладёт в карту игрока). Кэш `_offers`: [уровень, ответ, время], 10 мин.
Только для `Plan.probe` (`kb_quest_plan.py probe_safe`: в onTalk до State.CREATED и в нём нет вызовов, меняющих игрока или мир — startQuest, setCond, give/takeItems, exitQuest, giveAdena, addExpAndSp,
teleToLocation, setState, addSpawn, таймеров, `.set(`); иначе — как раньше: план + `noteRefused` + `NOT_FOR_BOTS`.

**Купоны на оружие.** Данные — `kb_class_gear.py --datapack`: купоны = EtcItem «… Exchange Coupon» из items.json; мультиселлы, где единственный ингредиент — купон (Miss Queen 317606001 / 317606003,
торговцы оружием 306893001–3); их товары добавляются в gear.json (`price` 0, `coupon`, `temp` = `duration` предмета, вид оружия как в gen_economy); class_gear.json: `coupons` {id: name, npcs, lists,
products}, `class_change_coupons` {"1": [8869, 15], "2": [8870, 15]} (из `giveItems(player, CONST, N)` в `village_master/*Change1|2`), `coupon_givers` (скрипты custom: событие → `giveItems` купона,
`getPlayerClass().level() == T`, `getLevel() >= / <=`, `getInt("var")`). `AiData`: `Gear.coupon/temp`, `Coupon`, `CouponGiver`, `getCoupon`, `getCoupons`, `getCouponGivers`, `classChangeCoupons(tier)`.
Получение: смена класса — `AiReflex.buyProfession` и `LiveServer.changeClass` дают купоны (REWARD); Miss Queen — `AiSocial.takeCoupon` (событие её скрипта через `ScriptManager#getScript` + `onEvent`,
скрипт сам проверяет ступень, уровень, PK и отметку). Обмен — `AiSocial.exchangeCoupon` (NPC и товар — из данных купона; купон `destroyItemByItemId(FEE)`, товар `addItem(BUY)`, проверка места и веса).
Шаг похода `AiTrip.COUPON` (перед EQUIP): `couponTask` — сначала купон дающего NPC этого города, потом обмен купона из сумки у ближайшего торговца его мультиселла; `couponProduct` — лучшая вещь роли
(`AiBrain.score`) лучше постоянной вещи слота, Shadow не больше 2 на руках и в сумке, прочих — 1. `_couponTried` — один раз за поход.
Своё оружие под Shadow: `AiSocial.lastingScores` (Shadow в слоте = лучшая постоянная вещь слота из сумки) — в `sortBag` (продажа: эта вещь — запасная, KEEP) и `snapshot` (планы покупок: бот копит и покупает
настоящее оружие грейда); `AiBrain.use`: купонные вещи — KEEP. Надевание `equipBest` — по настоящим очкам (Shadow D сильнее NG; настоящее D той же силы — дороже, оно и надевается).
