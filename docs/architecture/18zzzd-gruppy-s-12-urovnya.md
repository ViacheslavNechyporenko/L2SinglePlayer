## 18zzzd. Группы с 12 уровня, клан с первой профессии, пустые кланы (19–20.12, ADR-0087, пакет П4)

Квиз владельца 19.12, пятый раунд. Причины и числа — ADR-0087. Новых файлов модуля, крючков ядра, шагов установки и файлов
состояния нет; новые шаги похода — `CLAN_LUXURY`, `CLAN_GIRAN`.

**1. Группы** (`AiGroup`, логика).

| Где | Что |
|---|---|
| `MIN_LEVEL` | 12 (было 20): с этого уровня бот ищет пати и зовёт живого игрока рядом |
| `wish(struggle, level)` | зачем пати: настоящая беда (`struggle` — как была) либо с 12 уровня «вместе быстрее» (`TOGETHER`); `null` — младше 12 |
| `young(level, members)` | молодая пати: входящий или любой участник ниже `YOUNG_BELOW` (20) |
| `capOf(young, max)` / `roomOf(members)` | мест в молодой пати — `YOUNG_MEMBERS` (5), иначе прежние 9 |
| `fitFacts` | в молодой пати повтор профессии разрешён; полоса уровней ±5 (с мистиком ±9) — как была |
| `wantMore` | лидер молодой пати ролей не просит и зовёт всегда, пока мест меньше пяти |

`struggle` читают контракт и ответы на объявления — в неё «вместе быстрее» не добавлено. Контракт 60–90 минут, выход из невыгодной
пати, квест на профессию раньше пати и «квесты ждут в пати» не менялись.

**2. Пустые кланы** (`AiClanCore.dissolveEmpty`, тело).

| Шаг | Вызов |
|---|---|
| кто пуст | `emptyOf(члены, удалённые)` — чистая: членов нет либо все они в списке только что удалённых; клан лаборатории крафта не трогается |
| альянс | `AiClanCore.leaveAlly` |
| замок | `Castle#removeOwner(clan)`, затем `AiSiege.quietOwner(castle)` |
| холл | как ядро за неуплату (`AuctionableHall.FeeTask`): `ClanHallAuctionManager#initNPC(id)`, затем `ClanHallTable#setFree(id)` |
| клан | `ClanTable#destroyClan(id)` — сам замок и холл не освобождает, поэтому последним |

Зовут: `AiBotManager.wipe` (в конце, со списком удалённых персонажей — строка итога «Clans left without a character, dissolved:
…») и `AiClan.init` (при каждом старте, до чтения `clans.json`). В java0 — `AiClanCore: N clan(s) without a single character
dissolved (ADR-0087): …`. Запись распущенного клана из `clans.json` убирает прежняя сверка `AiClan.sync`.
`AiClanRecruit.answerable(state, clan)`: в клане есть кому ответить на просьбу — глава-бот, офицер-бот или живой глава в сети;
`AiClan.joinTick` иначе клан пропускает.

**3. Кланы по числу ботов** (`AiClan`, логика; `MAX_CLANS` убран).

| Чистая функция | Правило |
|---|---|
| `seekers(grown, clanless, bots)` | ищущие: боты 20+ без клана, но не больше, чем «без клана − 10 % мира» (`ALONE_MIN` 0,10) |
| `foundNow(clans, seekers, seats)` | кланов за тик (3 минуты): 0, пока мест хватает; иначе 1 + (ищущие − места) / `FOUND_PER_SEEKERS` (20); меньше `MIN_CLANS` (4) — клан и при местах |
| `joinNeed(profession, loner, alone)` | порог «достаточно ли хорош клан»: с первой профессией порога нет, младше — прежний по характеру |
| `joinAsks(bots)` | просьб за тик: `JOIN_ASKS` (3) + боты / `JOIN_ASKS_PER_BOTS` (30) |

Места — свободные места основного состава кланов с главой-ботом (`AiClanCore.maxMembers` − члены). Основатель — по убыванию
лидерства; ниже `FOUNDER_LEADERSHIP` (0,55) — только когда мест нет вообще. Основатели и просители — не спутница на службе и не
боты лабораторий.

**4. Предмет на уровень клана у торговца Luxury** (только при закрытом ГМ-шопе).

| Где | Что |
|---|---|
| `AiClanCore.isLevelItem(id)` | Blood Mark 1419, Alliance Manifesto 3874, Seal of Aspiration 3870 |
| `AiClanLife.luxuryPart(bought, buy, shopOpen)` | чистая: ГМ-шоп закрыт, поручение не куплено, в нём есть предмет уровня |
| `AiClanLife.luxuryWork(bot)` | то же для главы; `masterWork` ложно, пока `luxuryPart` (магистр ждёт предмета) |
| `AiBrain.TripPlan.toGiran(why)` | тот же план похода через Гиран |
| `AiTrip` шаг `CLAN_LUXURY` | NPC 30098 (`AiTraders.LUXURY_NPC`): `AiClanLife.doLuxury` → `AiSocial.buyFromNpc` по цене поручения (`AiClan.ITEM_PRICE`); торговца нет — `luxuryMissed` закрывает поручение |
| `AiTrip` шаг `CLAN_GIRAN` | магистр в Гиране: `AiClanLife.doMaster` (тот же обработчик, что `CLAN_MASTER`) |

Порядок шагов похода: `… TRAVEL, LUXURY, CLAN_LUXURY, CLAN_GIRAN, MARKET_BUY …`. Предметы уровня — не товары `traders.json`:
живой игрок их в окне Luxury не видит. Яйца клан-скиллов и мана — по-прежнему только ГМ-шоп.

**Харнессы**: `tools\group_clan_test` (правила групп, числа кланов, «пуст ли клан», предмет уровня и план похода, врезки по
тексту в `AiGroup`, `AiClan`, `AiClanRecruit`, `AiClanCore`, `AiBotManager`, `AiClanLife`, `AiTrip`); `tools\recipe_fate_test`
(список шагов похода дополнен двумя новыми). Числа — CHANGELOG, 20.12. В игре не проверено — за владельцем.
