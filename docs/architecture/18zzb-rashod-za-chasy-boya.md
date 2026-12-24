## 18zzb. Core 06.12: расход за часы боя, реагенты (500 / дорогое 3–20), бронь на воскрешение, без Blessed на осаду (2026-12-06, квиз владельца)

**Повод.** Вопросы владельца по 18zza: расход других классов (вода дорогая), реагент впервые и при падении расхода, Blessed на осаду, рес толпой. Решения — STATUS
«Журнал решений» 06.12.

**Счётчик — часы боя.** `AiSupply.Meter.tick(now, fighting)` — из `AiBot.tick` (3 с): `fighting` = `Player#isInCombat` или `AiCombat.isFighting`; время боя копится в
`_fightMs`; тики без боя — в паузу `_pauseMs`, она добавляется, только если следующий бой пришёл в пределах `FIGHT_GAP_MS` (2 мин), иначе выбрасывается; разрыв между
тиками — не больше `TICK_GAP_MS` (15 с). `due()` — нет отметки или 30 мин боя; `observe` делит на `fightHours()`; `mark` обнуляет часы боя. Окно читает
`AiBot.supplyWindow` (медленный тик, раз в минуту) — `AiTrip` больше не вызывает `observe` (проверка похода не идёт в пати и в бою — у ботов в пати счётчик стоял).
Предмет с 0 на отметке — окно о нём молчит; кончился за окно — `max(старое, замер)`.

**Оценка и запас.** `skillUse`: баф — `min(BUFF_CASTS_PER_HOUR, 3 600 000 / откат)`; `summonUse(count)` = 2 призыва в час (`AiSocial.summons`: эффект SUMMON / SUMMON_NPC /
SUMMON_PET или класс эффекта `Summon*` — `SummonCubic` типа не имеет). `stock(item, perHour, hours, measured)`: `FLOOR_REAGENTS` (Spirit Ore, Soul Ore, Energy Stone 5589,
Cursed Bone 2508) — `nice(500 × max(1, hours / base))` (500…1 500), с замером — большее из этого и `nice(perHour × hours)`, без — только оно; цена ≥ `EXPENSIVE_PRICE`
(5 000) — по замеру `ceil(perHour × hours)` в пределах 3–20, без замера — 3, `tripBelow` = 0 (только заодно). Остальное — `nice(perHour × hours)`, как в 18zza.

**Воскрешение** (`AiRevive.resTick`, тело — ядро разрешено): `BOOKED` (id тела → кто, до какого времени), `SEEN` (первый взгляд на тело). Тело пропускается, если
забронировано другим (`bookedByOther`, просроченная бронь снимается) или его кто-то поднимает (`beingRaised`: игрок в 1 500 кастует умение с RESURRECTION — по
`getLastSkillCast`, ставится в начале каста — на это тело или CORPSE_CLAN над ним). Первые `PRIORITY_MS` (4 с) с первого взгляда бот уступает лучшему свободному
боту-союзнику (`betterNear`, `rank`: умение < свиток, хил < остальные, ближе < дальше; занятый боем не-хил не в счёт). Mass Resurrection (CORPSE_CLAN, `affectRange`) —
при 2+ свободных телах клана, бронирует все. Бронь: умение — `hitTime` + 3 с, свиток — 6 с, путь со свитком — 8 с (продлевается каждым тиком). `release` — бот вышел
в бой / его бьют: брони сразу свободны. `siegeScrolls` (Blessed на осаду) удалён, вызов в `AiSiege` — тоже.

**Файлы.** Новый `AiSupplyShare` (логика; из `AiSupply` по лимиту строк — `spareOf`, `askShare`, `partyInDanger`, `buyOnMarket`; вызовы в `AiGroup`, `AiTrip`).
Изменены: AiSupply (`Meter.tick / due / fightHours`, `stock`, `summonUse`, `baseHours`, константы), AiBot (`supplyWindow`, тик счётчика), AiTrip (без `observe`),
AiSocial (`summons`, `reagents`), AiRevive (бронь, без `siegeScrolls`), AiSiege, AiGroup; `tools\supply_test\SupplyTest.java` (P6, P9–P11 — ALL OK, 93).

**Core 06.12b (фиксы ревью, ADR-0030).** Покупка с долей казны клана — только `AiSocial.buyFromNpc(player, itemId, count, unitPrice, npc, clan, fromClan)` («тело»):
все проверки (ячейка `AiBag.roomFor`, вес, адена сумки и казны) до движения денег, сначала сумка, потом `AiClanCore.transferOut`; отказ казны — доля сумки возвращается
(REFUND); `AiSiegeWar.buyForSiege` ядро для денег и предметов больше не зовёт. Донор расходников — `AiSupplyShare.donorOrder` (чистая функция над `Offer(spare, distance)`):
только в пределах `HAND_OVER_RANGE` (150 = дальность `AiSocial.giveItem / giveAdena`), излишек по убыванию, равный — ближний; `askShare` пробует по порядку, никто — фраза
в чат. Меню ГМ-шопа (`gen_gmshop.py` `page`): нечётная последняя кнопка — своя таблица из одной ячейки, пустых ячеек нет. `SupplyTest` — P12 (ALL OK, 103).
