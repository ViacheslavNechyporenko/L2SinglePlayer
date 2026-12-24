## 18q. Core 08.11: деньги из склада на расходники, броня раньше оружия при Shadow, пати держатся, бафы игроку кодом, без петель (2026-11-14, по прогону 07.11–08.11)

**Расходники.** `AiBrain.planTrip`: бюджет «первой необходимости» (первые банки, заряды на `SUPPLY_HOURS`, стрелы, SoE x4) = наличные сверх дороги + адена склада; что сумка не покрывает —
`TripPlan.supplyFromBank`, шаг `AiTrip.SUPPLY_BANK` (перед `SHOP`, у кладовщика). Копилка (`SAVE_SHARE`) — после расходников, не в походе, где брали из склада, и не из кошелька
на бафы `AiBuffs.walletFor(level)` = Lv × 1000 (с 20 ур.). Фонд шмота = остаток склада (`bank0 − supplyFromBank`).

**Shadow.** `AiBrain.shadowHours(bag, grade)` — часы носки Shadow-оружия в сумке (запасные + купоны по `class_gear.json` coupons/products, поле `temp` в gear.json) грейда ≥ того, что продаёт
ГМ-шоп для уровня (≤ C). ≥ 3 ч — оружие берёт ≤ 1/3 фонда и на него не копится; броня покупается по обычным долям.

**Сумка.** `AiSocial.sortBag`: SELL, которое NPC не купит (`!Item#isSellable`, квестовое), → STORE, если `Item#isDepositable(true)`, иначе KEEP; вещи Miss Queen (coupon > 0, temp = 0), которые
бот не носит, → STORE. `AiTrip`: после похода `snapshot.full()` → 30 мин `Snapshot.withoutFull()`, в лог `AiSocial.heaviest(6)`.

**Пати.** `AiBot.progressWatch`: окно сторожа сбрасывается при смене пати (id лидера × 8 + число членов) и пока `AiGroup.isGathering()` (`_chase` / `_waitSince`); `WATCH_GROUP_MS` 10 мин.
`AiGroup`: `JOIN_ETA_MAX_S` 300, `CHASE_MAX_MS` 420 000, квест −0,15 к желанию вступить.

**Застревание.** `AiMove.pump` запоминает BLOCKED (`_pumpBlocked`) — следующий `go()` того же места (`SAME_GOAL`) отвечает BLOCKED вызывающему (раньше терялся: Torra 2 ч на одной точке).
`repeatedStuck`: второй REPEATED за `TRAPPED_REPEAT_MS` (2 мин) в 300 от первого вне города — `AiLearned.addTrap` (рёбра графа через точку дороже) и `AiBot.escapeTrap` (SoE, иначе /unstuck).

**Бафы игроку.** `AiBuffs.buffRequest(text)` — о бафах ли строка: «баф/buff/baf», сленг (хаст, майт, шилд, ветер, акумен…), имена каталога — только с ценой или словом сделки
(«I might…» — нет); кто продаёт (`PLAYER_SELLS`: «продам», «бафну», «WTS») и названная цена (`money`: «10000», «5к», «2kk»). `playerBuffLine(player, text)` — запрос или продолжение
торга (`Talk` < 10 мин: «ок» = цена бота, число = торг, город = место встречи) → `AiGoals.Step(SELL_BUFFS / BUY_BUFFS, …, reporter = AiBuffs.DIRECT)`; `AiBotManager.ask` выполняет его до
модели и не зовёт модель. `startPlayerDeal` при `DIRECT` сам пишет игроку: список и цену («…бафну прямо тут» в 1500, иначе город у ГК), торг, «последняя цена», «занят», «не баффер / нечем —
но X может» (`offerBots`, до 2 ботов). Крик / торговый / общий чат без имени бота с запросом бафов → `AiBuffs.answerMarket(player, buys)` — до 2 свободных ботов, которые успевают в ближайший к игроку
город за `MEET_MAX_S` (или стоят в 1500 — «прямо тут»), пишут ему список и цену; их `Talk` ловит ответ игрока.
