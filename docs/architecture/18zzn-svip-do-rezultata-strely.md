## 18zzn. Core 11.12c: свип до результата, стрелы, предметы в стане, цена ниже ГМ-шопа, `//aibot add` (2026-12-11 ночь, квиз, ADR-0052)

**Свип — очередь трупов у споившего.** Раньше `AiReflex.onKill` один раз приказывал Sweeper убийце; теперь `AiBotManager` (смерть существа)
по `Attackable#getSpoilerObjectId()` находит бота-споившего — убийцей может быть он сам, сопартиец, пет, саммон — и зовёт
`AiBot.onSpoiledCorpse` → `AiHunt.onSpoiledCorpse` → `AiReflex.onSpoiledCorpse`. Очередь `_corpses` ведёт свой таймер `sweepTick` (300 мс),
который живёт, только пока очередь не пуста, и не зависит от автоплея. Рабочий труп — ближайший. Решение шага — чистая
`AiReflex.sweepStep(SweepFacts) → SweepVerdict`:

| Шаг | Когда |
|---|---|
| DROP | бот мёртв; труп исчез; спойл пуст и приказов не было (после 0,7 с — награды ядро считает после события смерти); старше 20 с; `isOldCorpse` (до исчезновения < 2 с); дальше 1 500; мало места в сумке; нет MP; 4 приказа без результата; нет пути (10 с ходьбы или 2,5 с без сближения на 20) |
| DONE | спойл пропал после наших приказов (`!isSweepActive()`) |
| LATER | бой или бегство `AiCombat` / `AiHunt`; HP < 40 % (`SWEEP_FIGHT_HP`, квиз) и на боте моб — свип ждёт, бота не держит |
| WAIT | стан / сон / паралич (`AiAct.canUseItems`); идёт каст, скилл в очереди, откат Sweeper; пауза между приказами 1,2 с |
| WALK | вне дальности (castRange 20 + оба радиуса): цель = труп, `setIntentionMoveTo` к трупу, приказ ходьбы обновляется раз в 1 с |
| ORDER | в дальности: цель = труп, `useMagic(Sweeper)` |

Ходьбу ведёт модуль, а не CAST-интенция ядра: автоплей сбрасывает мёртвую цель раз в 0,7 с, и каст «по дороге» терял цель. Пока шаг WAIT /
WALK / ORDER, `AiReflex.sweeping()` истинно ещё 1 с и держит бота в пяти местах: `AiBot.tick` и `AiBot.pump` (следование, спот, квесты,
сделки, подкачка ходьбы), `AiHunt.autoPlayTarget` (H17 — ядро не берёт новую цель), `AiHunt.focusPress` (PRESS), `AiReflex.spoilReflex`
(кайт, посев, Spoil). Лог (категория KILL): `SWEEP queued`, `SWEEP walks to`, `Sweeper on … order n/4`, `SWEEP later: …`,
`SWEPT … after N order(s), T ms`, `SWEEP dropped: причина`. Харнесс — `tools\sweep_test`.

**Стрелы.** `AiSocial.bagCounts` считает надетый стакаемый предмет: ядро кладёт пачку стрел надетого лука в левую руку, и запас
(`AiSupply.have`) читался как 0 — поход за стрелами каждые 2–3 минуты на все деньги. Излишки не продаются (квиз).

**Предметы в стане.** `AiAct.canUseItems(Player)` — условие пакета `UseItem` ядра (не оглушён, не парализован, не спит, контроль не отнят,
жив). Правило: **каждый прямой вызов `IItemHandler#onItemUse` модуля и старт своего каста (SoE, `/unstuck`) спрашивает его первым** —
обработчики предметов сами состояние не проверяют. Точки: `AiAct.useItem`, `AiCombat.drinkCp`, `AiRaid.drinkMana` и свиток воскрешения,
`AiRevive`, `AiSiegeWar`, `AiManor.use`, `AiBot.useRecoveryScrolls`, `AiBot.startEscape`.

**Цена ниже ГМ-шопа.** `AiMultisell.gmPrice(itemId)` — цена штуки в живом ГМ-шопе (NPC `AiBrain.GM_SHOP_NPC`) или -1: загруженные
мультиселлы ядра (приватная карта `MultisellData._entries`, рефлексией; без поля — предупреждение и работа без потолка), списки, где NPC
назван в `<npcs>`, строки «адена → один предмет без заточки» (налоговые ингредиенты отброшены), адена / количество вверх, минимум по
предмету; кэш 5 минут, сброс `AiMultisell.dropGmPrices()` из `//aibot reload`. Чистая сборка индекса — `gmPriceIndex`. Потолок — в
`AiBazaar`: `gmCap(gm, greed, enchant)`, `underGm`, `worthUnderGm`, обёртки `gmCapped(itemId, enchant, price, greed)` и
`gmWorth(itemId, enchant, value)`: продавец — `gm × (0,75 + 0,2 × жадность)`, не выше `gm − 1`; покупатель — как продавец с жадностью 1
(95 %); оценка в бартере — не дороже `gm`; заточка — +12 % за уровень поверх. Потолок только срезает сверху. Точки: `AiBazaarBot` (лоты
пачек, свитков, товаров, вещей; что отдаёт в обмен; покупка лота и вещи; заявки WTB; оценки `worth`), `AiBrain.askPrice / maxBuyPrice`,
`AiMarket.haggle`, `AiSocial.openSellStore`. `AiBazaar.fair` не срезан (им же пользуется доска игрока) — срезка в местах вызова бота. Цены
покупки у NPC (`AiData.Gear#gmPrice`, `AiBrain.gmBotPrice`) остались ценами KB. Пометка лога `(GM cap N)`. Харнесс — `tools\gm_price_test`.

**Команда.** `//aibot add <профа> [N]` → `AiCareer.rosterClass` (id, имя, сокращение, начало имени от трёх букв) →
`AiBotManager.addOfClass` (как `roster`: 1 уровень, призвание, стартовая деревня, один раз в 2 с). Справка `//aibot` — все команды
четырьмя строками по темам. Харнесс — `tools\add_cmd_test`.
