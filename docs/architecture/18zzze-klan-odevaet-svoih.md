## 18zzze. Клан одевает своих: книга нужд, общий склад, очередь одевания, закупка из казны (20.12, ADR-0088, пакет П2)

Квиз владельца 20.12, шестой раунд. Причины, альтернативы и допущения — ADR-0088. Новые файлы модуля — `AiClanNeeds.java`,
`AiClanStock.java`, `AiClanFund.java`, `AiClanBring.java` (все — логика, ядро не вызывают). Новый шаг похода — `CLAN_GEAR`.
Крючков ядра, новых вызовов ядра, шагов установки и новых файлов состояния нет; в `clans.json` — два новых ключа карты `data`
записи клана (`dressUntil`, `bring:<бот>`), формат файла не менялся.

**1. Очередь и книга нужд** (`AiClanNeeds`, чистые функции).

| Функция | Правило |
|---|---|
| `rank(front, support)` / `rankOf(Player)` | группа: `RANK_FRONT` — танк (`AiGroup.isTank`) или класс из `DESTROYERS` (45, 46, 113); `RANK_SUPPORT` — `AiGroup.isSupport`; `RANK_REST` |
| `queue(seats)` | порядок: группа, затем уровень по убыванию, затем имя |
| `items` / `less` / `over` | нужда без адены и пустых строк; минус уже взятое; взятое сверх цели уходит с плана |
| `book(goals, plans, skip)` | книга клана: цели «сейчас» и планы всех, кроме сдающего |
| `above(queue, goals, name)` | цели «сейчас» тех, кто в очереди раньше `name` |
| `free(held, goalUsed, missing, hoard, kept, recipeItem)` | что бот держит вне своей цели «сейчас»: всё сверх «пойдёт в цель + не хватает цели», без запаса S, без кристаллов Luxury, один рецепт цели остаётся |
| `toGive(spare, help, book, above, stock)` | сдать: из излишка — что просит книга; из «вне цели» — что просят цели стоящих раньше; большее из двух, за вычетом уже лежащего на складе |
| `allot(queue, goals, plans, stock)` | делёж склада: круг 1 — цели «сейчас» по очереди, круг 2 — планы по очереди |
| `upgrade(score, worn)` | вещь лучше надетой больше чем на 1 / `UPGRADE_PART` (5 %) |
| `assign(queue, worn, views)` | готовые вещи: первый в очереди берёт лучшую вещь каждого слота, следующий — из оставшихся |
| `passed(since, now, limit)` | не пришёл за своим дольше срока — очередь идёт дальше |

Счёт цели — `AiCraft.bill(бот)` (`Bill(goalUsed, planLacks)`): пишется в `AiCraft.wish`, уходит вместе с целью (`forget`); выбор
цели (`better`, `rival`, `PASSED`) не менялся.

**2. Визит к складу клана** (`AiClanStock.visit`, из `AiClanLife.doWh` на шаге похода `CLAN_WH`).

| Шаг | Что |
|---|---|
| `roll(clan)` | очередь и счета: `AiClan.everyBot` (с учениками) без ботов лабораторий + живые игроки в игре (`AiClanCore.online`); профиль — `AiSocial.profile`, надетое — `AiSocial.lastingScores` |
| `parts` | сдаёт только `AiClanCore.may(me, ClanPart.SHARE)`: `AiClanNeeds.toGive(AiMarket.surplusOf, help, book, above, stock)`, до `GIVE_KINDS` (30) видов; берёт долю `allot` — до `TAKE_KINDS` (30) видов, в сумку по `AiBag.roomToTake` |
| `pooled(id)` | что бывает общим: `AiMarket.tradable` и не расходник (`AiBrain.isBagSupply`) |
| `gear` — вернуть | вещь из `State.lent`, которую бот больше не носит, идёт назад (и вещь клана тоже) |
| `gear` — сдать | выросшая вещь D–C (`grade ≥ 1`, `< AiCraft.GRADE_B`; не запечатанная, не временная, не запасная под заточку, не `pkSpare`, не своя «вечная» под Shadow, не апгрейд себе, не следующий грейд «на вырост»), если `wearers(...)` больше, чем таких вещей на складе; до `GEAR_GIVE` (6) за визит; жадный (> 0,55) остаётся владельцем |
| `gear` — взять | только вещь, которую `assign(...)` назначил этому боту; до `GEAR_TAKE` (4) за визит |
| `view(roll, member, g)` | оценка вещи для члена: `AiBrain.score` при открытом слоте (`slotOpen`) и без «D после 45» (`AiCraft.dStopped`) |
| `assign(s, clan, roll, now)` | `AiClanNeeds.assign` по вещам склада + метки ожидания `WAITS` (в памяти, по клану): `PASS_HOURS` (6) — и вещь назначается следующему |

Владелец вещи в `State.lent`: имя бота («поносить»), пусто (подарок клана) или `CLAN_OWNER` (`#clan` — вещь клана, куплена
казной). `AiClanStock.heldForClan(Player)` — вещи клана у бота (взятые поносить и несомые игроку): `AiSocial.sortBag` их держит.

**3. Закупка из казны** (`AiClanFund`; шаг похода `CLAN_GEAR` сразу после `CLAN_WH`).

| Где | Что |
|---|---|
| `inBand(level)` | уровни `FROM_LEVEL` (20) – `BELOW_LEVEL` (40, не включая) |
| `offers(roll, member, price)` | вещи D слотов `SLOTS` (оружие, грудь, ноги, голова, перчатки, сапоги), которые продаёт торговец в досягаемости, апгрейд для члена, которых у него нет |
| `budget(treasury, reserved)` | половина казны (`TREASURY_PART` 2) без адены поручения главы, ещё не снятой |
| `choose(offers, budget)` | лучшая по деньгам вещь первого слота, где такая есть |
| `without(offers, ownSlots)` | слот, который бот в этом походе покупает сам (`TripPlan.gmGear`), клан не оплачивает |
| `plan(...)` | очередь строгая: первый член полосы, которому есть что купить; не по деньгам — все ждут; его визит — заказ `Order` (в памяти, `ORDER_MS` 1 ч); живой игрок — заказ носильщику; чужая очередь — `PASS_HOURS`, затем следующий |
| `AiTrip` шаг `CLAN_GEAR` | `AiTripGear.clanStep`: самый дешёвый торговец города, `AiSocial.buyFromNpc(me, item, 1, price, merchant, clan, price)` — казна платит всю цену; `AiEconomy.made(MERCHANT, …)`; `AiClanFund.bought` |
| `bought` | вещь клана: `State.lent[objectId] = {CLAN_OWNER, носитель}`; для живого игрока — `AiClanBring.carry` |
| `share(usual, dressing)` | взнос в казну: × `DRESS_SHARE` (2), не выше `SHARE_MAX` (0,40), пока ключ `dressUntil` в будущем (`DRESS_MS` 2 ч от последнего визита, нашедшего ждущего) |

Цена торговца в городе — `AiTripGear.priceHere` (ГМ-шоп не считается). Порядок шагов похода: `ESCAPE, CLAN_WH, CLAN_GEAR,
CLAN_SHOP, CLAN_MASTER, …`.

**4. Доставка живому игроку** (`AiClanBring`).

| Где | Что |
|---|---|
| `mayCarry(chief, fullMember, botChiefs)` | несёт глава / офицер; в клане без таких ботов — любой полноправный член; ученик — никогда |
| `pick(...)` (визит к складу) | сначала возвращает несданное (`givesUp`: 6 ч либо 5 сорванных трейдов → `AiClanStock.pass`); затем берёт одну вещь, назначенную живому игроку |
| `carry(...)` | запись в памяти и в `State.data["bring:<бот>"] = "objectId:itemId:игрок:с"` (`record` / `parse`); после перезапуска восстанавливается один раз на бота |
| `tick(bot, me)` (из `AiBot`, после `AiPkDrop.tick`) | не в походе, не в бою, не на осаде / рейде: игрок в мирной зоне — `AiClanDuty.travel` к нему и `AiSocial.giveItem`; после трейда `State.lent.remove` — вещь игрока; шёпот раз в `TELL_EVERY_MS` (30 мин) |
| `carried(objectId)` | несомая вещь — не шмот носильщика: `AiSocial.countsAsGear`, `equipBest`, `sortBag` |

**5. Доска и мерка.** `AiClanBoard`: вкладка игроков `_bbsclans mine` («My clan»: место в очереди, ждущая вещь, очередь —
`QUEUE_ROWS` 20, книга нужд — `NEED_ROWS` 15); ячейки вкладок 100 px, заполнитель `w − 600`; страница ГМа клана — строка `Dress
queue`. `AiClanStock.line()` — в debug.log раз в 10 минут после `ECONOMY`: `CLAN STOCK parts in N out N; gear in N out N back
N; fund bought N for M adena; brought to live players N, taken back N` (счётчики с запуска сервера; решений по ней код не
принимает).

**Харнессы**: `tools\clan_needs_test` (очередь, книга, делёж, готовые вещи, закупка, доставка — на числах; врезки по тексту
в `AiClanLife`, `AiClanStock`, `AiClanFund`, `AiClanBring`, `AiClanNeeds`, `AiSocial`, `AiTrip`, `AiTripGear`, `AiCraft`, `AiBot`,
`AiClanBoard`, `AiLife`; 35 порч); обновлены якоря в `tools\gear_fix_test`, `gear_deal_test`, `clan_academy_test`,
`recipe_fate_test`. Образцы страниц — `tools\panel_editor\samples\altb\clans\15_players_mine.htm` и вкладки в `10`–`14`, строка
в `01_clan.htm`. Числа — CHANGELOG, 20.12. В игре не проверено — за владельцем.
