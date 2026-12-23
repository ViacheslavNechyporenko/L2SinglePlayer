## 18zzc. Core 06.12c: Разлом закрыт для ботов (временно), бижа по средствам, цепочка ресурсов до базовых, таблица шмота по классам (2026-12-06, квиз владельца, 2 раунда)

**Повод.** Боты бегали по Разлому между мирами; бижа не входила в цель крафта; оценка шмота по М.Атк дала «посох с Mana Up» вместо Хомы с Acumen; ресурсы не
крафтились из базовых. Решения — STATUS «Журнал решений» 06.12.

**Разлом — ВРЕМЕННО** (каждое место — `TEMPORARY (owner quiz 06.12)`; снять при реализации Разлома, STATUS «Следующая сессия»). Правила — `AiSignsRules` (логика, public):
короб `RIFT_MIN/MAX_X/Y/Z` и зал ожидания `RIFT_HALL_*` (`dimensional_rift.sql`, тип 0, комнаты 1 и 0), точка зала `RIFT_HALL_X/Y/Z`; `riftPost` (31488–31493),
`riftNpc` (31488–31507); `riftEntry(command)` — нижний регистр, без `bypass` / `-h`: `npc_<id>_EnterRift` (после id — как режет `AiAct.choose`, хвост уходит NPC),
`script oracleteleport` + `dimensional` / `5.htm` / `zigurratdimensional`, `script q00635_intothedimensionalrift teleport`. Вход закрыт в двух местах: `AiAct.choose`
(любая кнопка любого окна NPC, кроме `link`; отказ — текст для модели и debug `RIFT refused`) и `AiTools` TALK_NPC (NPC Разлома — отказ до похода). `AiQuest` зовёт
`onEvent` мимо окна только у скриптов плана квестов (`dialog`) и смены профессии (`changeClass`); квеста 635 в `quest_plan.json` нет — путь закрыт, пока его не добавят. Выход — `AiSignsDungeon.riftTick(bot, me)` (тело) из `AiBot.tick` до
`AiCursed.tick`, состояние `RIFTS` (бот → `RiftStay`: попытки, побеги, отметки): вне короба — снять состояние (debug `left the rift`); мёртв — нет; комната — Scroll of
Escape (тихо) или `/unstuck` (бьют), не чаще `RIFT_ESCAPE_GAP_MS`; зал — ближайший Rift Post в `RIFT_POST_RANGE`, подход `RIFT_TALK_DISTANCE`, клик и ожидание окна
`AiSigns.windowStep`, `AiAct.choose(RIFT_RETURN_LABEL)`; `RIFT_FAILS` неудач подряд — к точке зала и заново. `AiAct.lastChoice` (последняя кнопка: время, NPC, подпись,
команда) — в строке `RIFT FOUND`. Харнесс `tools\rift_test\RiftTest.java` (без игры, БД и KB): ALL OK, 99.

**Таблица шмота по классам** `kb\tools\class_gear_guide.txt` — правится руками; черновик 06.12 на сверку владельцу, код его пока не читает (логика одевания — следующая
задача). Формат: `[СЕМЬЯ] ENUM ... [< РОДИТЕЛЬ]`, строки `ГРЕЙД | слот | goal: ... | ok: ... | метки | пояснение`; `Предмет [СА1/СА2]`, `[*]` — любое СА;
слоты weapon / armor (сет по нагруднику) / shield / jewel / dream (эпик); метки g / d / m. Все имена и СА сверены скриптом с `gear.json`, `armor_sets.json`, `special_abilities.json`
(`bestow`), семьи покрывают все классы `class_guides.json`. Будущий генератор (задача 2) берёт эту проверку себе.

**Бижа по средствам** (`AiCraft`). Слоты `JEWELS` (neck, ear, finger) идут в `candidatesAt` после брони: худшее место слота (`AiBrain.worstSlot`) ниже грейда бижи —
кандидаты плана роли без эпиков (`jewelsOf`). Грейд — `jewelTarget(s, bot, income)`: от `gradeForLevel` вниз, пока выше B, — первый, где `jewelSetCost(s, g)` ≤ адена +
банк + `MEANS_HOURS` (10) × доход в час (`AiSupply.Rates.income`, ниже 0 — 0); иначе B; ниже B — 0. `jewelSetCost` — на одной копии запасов: каждое место ниже `g`
закрывает своя бижа плана из сумки или склада, иначе самый дешёвый рецепт (Sealed — через `sealedOf`) по `AiCraftChain.expand(…, −1)`: листья + комиссии Грента +
`AiSocial.botCraftFee`. Второе ухо / палец — тоже план (`places`, `planTargets`). Эпик (`AiGearGift.EPIC`, теперь package-private) — мечта: `AiBrain.rawScore` +
`EPIC_BONUS` (2 × 10⁸; ступень грейда 10⁹, `PLAN_SET_BONUS_2` 3 × 10⁸). S-бижа: Sealed Tateossian → Кузнец Маммоны, `AiSignsTrade.LIST_UNSEAL_JEWEL_S` (311262505).
Журнал целей (`AiCraft.journal`): грейд бижи — пятое поле `LAST`, `gradeWords(armor, weapon, jewels)`.

**Цепочка ресурсов** (`AiCraftChain`, логика, только `java.util`; KB, `AiMarket.offered`, `AiSocial.botCraftFee`). `expand(need, holdings, level)` → `Bom(leaves, make,
used, value, fees)`: запасы сначала, остальное — рецепт Грента (`RESOURCE_CRAFTER` 50110, `resourceRecipe`) до листьев (нет рецепта / продаёт магазин), `MAX_DEPTH` 4,
защита от цикла — стек; лишнее от крафта (рецепт даёт больше нужного) — обратно в запасы. Полупродукт со своим источником пробуется на копиях: если его дерево
добавляет лист без источника (`source` на уровне бота; `level` < 0 — без проверки), он остаётся листом. `make` — дети раньше родителей (`height`). `make(want, counts,
budget)` → `Made(crafts, left)`: крафты похода (`MAX_CRAFTS` 80 — проверка перед каждой верхней единицей, перебор не больше её цепочки; комиссия в бюджете
`tripBudget(adena, bank)` = ¼ сумки + банка), недостающий полупродукт — рекурсивно; `crafts(bom)` — число крафтов Грента в составе; `afterCrafts(recipes, counts)` —
запасы после крафтов по порядку (рецепт без ингредиентов пропускается, шанс не бросается). Цены: `unitValue` (справочная), `unitCost` (единица через цепочку).
`readyCost(s, wish)` — цель готова к походу: все листья продаёт торговец, хватает адены сверх `travelReserve`, и вся цепочка делается за один поход (`crafts` ≤
`MAX_CRAFTS`, комиссии ≤ `tripBudget`) — иначе на каждой проверке похода (90 с) бот шёл бы в Гиран снова; длинную цепочку Грент доделывает в обычных походах
(с нуля у вещи B в среднем 631 крафт, A — 2 048, S — 2 987). `surplus(held, keepWhole, plan)` — излишек по счёту. `source(item, level)` — магазин / ГМ-шоп,
квест на ресурсы в окне уровня, зона уровня (−10…+3, счёт ≥ 1), Рынок ботов.
`AiBrain.Wish` + `make`, `plan` (старые конструкторы — пустые). `AiCraft.wish(s, bot, income)`: цель — `expand` лучшего кандидата; затем `planTargets` (лучший кандидат
каждого слота, второе ухо / палец) на той же копии запасов → `make` и `plan` всего плана. Потребители: `AiMarket.surplusOf` (излишек = запасы − `plan`),
`AiBazaarBot` (`needs` + `make`, `worth` — полупродукт не дороже цепочки, `canPay` — бартер без сырья плана), `AiTrip` (`warehouseOutStep` — `make` в `tripBudget` +
чистая нехватка; `craftBuyStep` — нехватка цели после крафтов похода `afterCrafts`, поле `_goalMade`, деньги — с комиссиями крафтов `_toCraft`, `readyOnTrip`;
`wtb` — ≤ 5 листьев), `AiBrain.planTrip` (5+ крафтов — текст причины), `AiQuest` (`unitValue`, `names`).

**Файлы.** Новый `AiCraftChain` (логика; из `AiCraft` / `AiBrain` — `source`, `unitValue`, `names`, `readyCost`, `resourceRecipe`; удалены `AiBrain.resourceCrafts` /
`makeOnce`). Изменены: AiCraft (бижа, `wish` с планом, `Target.make`), AiBrain (`Wish`, `wishlist(s, bot, income)`, `EPIC_BONUS`), AiTrip, AiMarket, AiBazaarBot,
AiQuest, AiSignsTrade (311262505), AiGearGift (`EPIC`). Харнессы: новый `tools\craft_chain_test\CraftChainTest.java` (KB из `data\aibots\kb`, мультиселлы Маммоны —
`data\multisell`), `CraftLabTest` (бижа вне `grades()` / `armorFrom()`).
