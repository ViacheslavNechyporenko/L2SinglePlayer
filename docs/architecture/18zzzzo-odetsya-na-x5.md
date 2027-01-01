## 18zzzzo. Одеться на x5 (01.01.2027, ADR-1011)

Новые файлы логики: `AiThrift` (экономия), `AiBuffAsk` (баф по названию), `AiFarmSafe` (безопасный поход).

**Экономия**

| Что | Где | Правило |
|---|---|---|
| Одет ли | `AiThrift.dressed`, `on` | оружие грейда уровня; до C — верх и низ, с C — `AiCraftGrade.armorGrade` |
| Счёт | `AiSupply.Meter.rates`, `paid`, `lavish` | `allowance`: доход × доля × часы боя (старт 2 ч, не больше 4 ч) минус оплаченное |
| План | `AiSupply.plan`, `catalogue` | группы кроме HP и BUFF — в пределах счёта; в причине — `thrift N` |
| Ожидание | `AiSupply.paused` | строка без часа в счёте не начинает поход (`needed`) и не держит вне группы (`shortOf`) |
| Заряды мага | `AiThrift.shot`, `AiShotKit.shotIn`, `AiBot.savesBlessed` | обычные заряды духа; благословлённые — в бою без счёта |
| Поход | `AiBrain.planTrip`, `AiTrip` | 2 свитка воскрешения, без банок скорости; список похода списывается со счёта |

Счёта нет (`lavish`): флаг PvP, `AiRaid.busy`, `AiSiege.busy`, `AiSignsDungeon.busy`. Настройка — `ThriftSharePercent` в
`life.ini`, 0 выключает.

**Кристаллы на продажу** (`AiTrip` SHOP, после покупок): `AiCrystalWork.plansSale` — раз в час, гном без своей нехватки;
`forSale` выбирает вещь с самым дешёвым кристаллом, не дороже `AiDwarfWork.BREAK_SHARE` от цены продажи; `sells` идёт к
торговцу, покупает и ломает; `asking` держит цену кристаллов на Рынке не выше `sale` (0,75 от Luxury). Нехватка соклановца —
сначала на склад клана (`AiClanWork.brings`). Цена Luxury без рейта — `AiTraders.plain`.

**Баф по названию**: `AiBotManager` до торга о бафе зовёт `AiBuffs.mateAsk` — `AiBuffAsk.named` находит слоты в строке,
`ask` хранит их 2 часа; `AiBuffs.plan` ставит названное участником группы или соклановцем первым, мимо списка профессии.
Торг: `FLOOR_BASE`, `FLOOR_GREED`; время продавца — `SELL_SHARE`.

**Одежда D**: `AiGearDeal.deal` для грейда D зовёт `decideD`; «случай» — `occasion` (рецепт и ключевой кусок в сумке).
Тело первым — в `pickBuys`: `bodySaving` (цена вещи D на тело, на которую не хватает) и `waitsForBody` (остальные места — до
1/`BODY_PART` этой цены); вещь «на пока» — `AiCraftGrade.armorMeanwhile` для верха и низа.

**Безопасный поход**: `AiFarm.verdict` проходит через `AiFarmSafe.judged` — `mayFarm` (до 40 только спойлер, иначе `ASK`),
`open` убирает места с опасными агрессивными монстрами (`AiData.zoneAggro`, `safeAlone`) и занятые (`farmersIn`, `room`);
ничего не осталось — `WAIT`, место берёт группа (`AiFarmPack`). `DEATHS_MAX` = 1, после смерти вещь отдыхает 2 часа.

**Квесты**: `AiQuest.choose` пропускает квест, для которого `AiQuestWork.moneyOnly` — с 16 уровня без пользы для вещей.

**Рейды**: `AiRaidGather.gearFits`, `memberFits`, `bossFits` — допуск; `AiRaid.plan` добавляет отряды, пока `moreSquads`
(`killMinutes` по `AiAgentRaid`), и отказывается от босса при `!strongEnough`; `AiRaidReview.postponed` откладывает босса,
оставшегося выше 80 %; клич без отряда — без строки в чат, повтор через `RECHECK_MS`.

**В логе**: `SUPPLY … thrift N`; `CRAFT CRYSTALS for sale`; `RAID … too weak for`. **Проверка:** `tools\dress_test\run.ps1`.
