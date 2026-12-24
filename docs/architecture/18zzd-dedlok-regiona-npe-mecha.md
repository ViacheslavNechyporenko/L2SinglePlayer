## 18zzd. Core 07.12: дедлок региона (H18), NPE меча (H16a), банки HP одной линией, поездка к продавцу, обмен 10–30 %, «спорные» тупики

**Повод.** Прогон коллеги 06.12 19:41 → 07.12 08:22 (`dev` после PR #15, 200 ботов): дедлок двух регионов ядра в 01:03 (мир стоял 7 ч), мусор в выученных дорогах,
петля поездок за Healing Potion (362 за 5,4 ч), пинг-понг зарядов между ботами; NPE в `CursedWeapon` у владельца. Квиз 07.12 (3 захода) — STATUS «Журнал решений»; решение —
`docs\adr\ADR-0032-run-0712-fixes.md`.

**Крючки (раздел 7).** H18 — `WorldRegion#setActive` зовёт `switchAI` из пула, вне замка региона; переключения одного региона идут по очереди на мониторе `_visibleObjects`
и читают `_active` в момент выполнения (последнее всегда оставляет регион в нынешнем состоянии). H16a — вспышка подъёма меча на параметре `player`. Шаг 10 ставит
`RestartOnDeadlock = True` (`Server.ini`) и `MaxFiles = 40` в существующий `debug.ini`, если там прежние 10.

**Банки HP.** `AiSupply.HP_POTIONS` (Lesser / Healing / Greater из `AiBrain.potionFor`) — одна линия: `count` складывает все банки сумки (`have`, `Meter.mark / observe` — иначе
линия пропадала, когда бот пил не банку уровня). `hpStandIn(itemId, soldHere)` — сам предмет, если продаётся здесь, иначе лучшая банка слабее; `AiTrip.standIns` меняет id в
списке покупок (INFO «buys … instead of …: nobody here sells it»).

**Поездка к продавцу.** `AiTrip.shopStep`: Рынок (`marketSupplies` — при «в городе не продают» потолок цены `AiSupply.price`) → `standIns` → продавцы города. Остаток без
продавца: `travelForSupplies` — один раз за поездку, только ради предметов не на паузе (`flightItems`), города-кандидаты из KB (`AiKb.sellersOf` → `AiSocial.townsWith`; ГМ-шоп —
`townsWith(GM_SHOP_NPC)`), выбор `sellerTown(List<TownOffer>, money)`: дешевле дорога → больше предметов списка → меньше прыжков; условие — дорога + покупка ≤ свободные деньги
минус `AiRoutes.travelReserve`; прыжки — существующий `hopTowards`. Поездки в Гиран (`travelStep`) не менялись. Не куплено (нет города, денег, таймаут шага) —
`markUnsold` → `AiSupply.Meter.unsold(id, now + UNSOLD_PAUSE_MS)` (2 ч; для банки — вся линия, `pauseIds`): `AiSupply.needed` пропускает предмет (`Rates.unsold`) — ни своя
поездка, ни срочность, ни просьба в пати; попутная покупка остаётся.

**Обмен.** `AiSupplyShare.spareOf` = `share(have, sharePercent())` — случайные 10–30 % запаса донора. Пауза `SHARE_PAUSE_MS` (30 мин, в памяти): давший не даёт предмет снова
и не просит его у своих (`mayAsk`), получивший не отдаёт дальше (`mayGive`).

**Спорные ловушки и тупики.**

| Файл | Что делает | Ядро |
|---|---|---|
| `AiWorldHealth.java` | «Болен ли мир»: дедлок потоков JVM (`ThreadMXBean.findDeadlockedThreads`, раз в 30 с, свой поток-демон — пул ядра при дедлоке стоит; защёлка); застыли ≥ max(10, 20 % ботов в мире) разных ботов за 5 мин (`frozen(bot, now)` из `AiMove` FROZEN и `AiHunt.unfreeze`); выключение — shutdown hook JVM (защёлка) или поставщик `coreStopping`. `sick()`, `why()` (`deadlock` / `frozen N/M` / `shutdown`), `since()`, `shuttingDown()`, `exiting()`, `check(now)` | нет (JDK) |
| `AiDisputed.java` | Хранилище `data\aibots\route_disputed.json` (раздел 5): `trap` / `problem` с дедупликацией (радиусы `AiRoutes.TRAP_RADIUS`, `AiLearned.TRAP_DZ`, `END_NEAR`), потолки 300 / 200 (`dropped`), id из счётчика `next`; запись — по флагу раз в 30 с из потока детектора и при выключении, под отдельным замком записи; битый файл — копия `.bad`. Для редактора: `json()`, `confirm(body)`, `delete(body)`, `deleteTraps(body)` | нет |

`AiLearned.addTrap` (в больном мире — в спорные, возвращает `false`) и `reportProblem`; `confirmTrap` / `confirmProblem` — единственный путь спорной записи в настоящие;
`removeTrap` + `AiData.reloadRoutes()` — удаление настоящей ловушки. `AiBotManager.coreStopping()` (тело) читает рефлексией `Shutdown._shutdownMode` (GM_SHUTDOWN /
GM_RESTART — отсчёт ядра идёт: игроков выкидывают до `System.exit`); `AiBot` в это время не перелогинивает бота. Редактор карты (`AiMap`): `GET /api/disputed`,
`POST /api/disputed/confirm` и `/delete` `{"ids":[…]}`, `POST /api/traps/delete`; страница — слой и вкладка «Спорные» (состояние мира, флажки, подтвердить / удалить
выбранные и все), кнопка «Удалить ловушку» у настоящей.

**Харнессы.** `tools\supply_test\SupplyTest.java` (блоки P12b, P13, P14, P14b), `tools\trip_seller_test\TripSellerTest.java` (`sellerTown`, `flightItems`),
`tools\world_health_test\WorldHealthTest.java` (пороги, настоящий дедлок двух потоков, `coreStopping` на классе ядра, хранилище, гонка `trap` / `json`, битый файл).
