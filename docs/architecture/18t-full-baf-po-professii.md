## 18t. Core 15.11c: фулл баф по профессии — сильнейший скилл на каждый эффект, бафы обновляются, недостающее добавит второй баффер (2026-11-15, покупка пользователя и его шпаргалка)

**Почему.** 15.11 15:17–15:21: игрок (воин со щитом) купил «фулл баф» у Overlord Kaleth 52 — 5 бафов + Rage of Pa'agrio: без скорости атаки (у Оверлорда её нет), без бега (Pa'agrian Haste — с 58),
без щита (Soul Shield / Chant of Shielding отсеялись: на игроке был эффект PD_UP, вероятно своя Defense Aura ур. 2), со слабыми скиллами (Chant of Battle 2 при Pa'agrian Gift 3, Chant of Fire 1
при Glory 2). Warcryer Kalis 53 был в 64 000 — не спросили. Пользователь: набор — по профессии покупателя (шпаргалка «24 бафа по классам»), аналогичные чанты — все; обновлять по длительности.

**Слот = эффект.** `AiBuffs.Slot` (52 слота: P_ATK — Might / Chant of Battle / Pa'agrian Gift; HASTE — Haste / Chant of Fury; WIND_WALK — Wind Walk / Pa'agrian Haste; SHIELD — Shield / Soul Shield /
Chant of Shielding / Blessings of Pa'agrio; MAGIC_BARRIER — Magic Barrier / Chant of Fire / Glory; GREATER_MIGHT и GREATER_SHIELD — PA_PD_UP (Greater Might + War Chant, Greater Shield + Earth
Chant); … по одному на каждый сонг и денс). В слоте — скиллы одного AbnormalType: ядро держит на цели один, заменяет только при abnormal level ≥ (`EffectList#add`). `bestOf(seller, slot,
partyOk, buyer)` — сильнейший известный продавцу (abnormal level, затем длительность, затем порядок: обычный баф раньше чанта), цель ONE или пати-скилл с пати, руда есть, щитовой — только на щит.

**Профиль.** `Profile(role, mage, wants, banned)`: `wants` — слоты по порядку (порядок каста и урезания по бюджету; Berserker / пророчества / Victory / Magnus — с согласием, как в Core 15.11), затем
денсы и сонги; `banned` — никогда. Остальное своего рода (воин / маг по `Buff.who`, щитовые — со щитом) — «доп.». Профили: DD (воин), POLEARM, DANCER (SWS/BD — Mental Shield вместо Berserker),
TANK (GS, Mental Shield, без Berserker и GM), DAGGER (уклонение, Prophecy of Wind), ARCHER (Guidance первым, Blessed Soul, без вампиризма и Dance of the Vampire), MAGE, SUMMONER, HEALER (Clarity),
SUPPORT; класс → профиль — все 89 классов (`PROFILES`), неизвестный — по `isMystic`.

**План** `plan(seller, buyer, partyOk, consent, songs, fresh)` → `SetPlan(profile, skills, missing, has, blocked, room)`: проход 0 — `wants`, 1 — доп. только в свободные слоты (`getMaxBuffCount`
− бафы − денсы; сонги/денсы ещё ≤ `DANCES_MAX_AMOUNT`), 2 — согласие. Баф покупателя закрывает слот (`coverOf`), если он сильнее нашего или не слабее и времени ≥ порога: продажа (`fresh`) —
`FRESH_SHARE` 85 % длительности (2 ч → 102 мин: обновляется всё, кинутое 18+ мин назад), пати-баф — `refreshLeft` (¼, ≤ 600 с). `missing` — слоты профы, которых продавец не знает и которых нет
у покупателя (у денсера пусто); `blocked` — знает, но сейчас нельзя (руда, пати). `wanted(bot)` — слоты профы без бафа «от кого-то» (своя аура / Sprint — цель SELF — не в счёт).
«Лёг ли» каст в сделке — `covered(p, k, true)`; пати-баф `AiCombat.partyBuff` — `covered(p, k)`.

**Рынок.** `offerBots`: кандидат — `Offer(bot, eta, spot, gives, score)`; score = Σ приоритета каталога по слотам профы (+0,25 за доп.); первым — лучший набор (потом ближе), следующим — кто
добавляет больше всего недостающего выбранным. Продавцы до `SPOT_SELLER_RANGE` 120 000 от города — со спотом, едут сами — ≤ 60 000 и ≤ 10 мин. Первый пишет второй строкой «нет у меня:
<до 4 слотов> - добавит <Имя> (<Класс>), он тоже написал», иначе «- есть у <классы ботов-продавцов, знающих эти слоты>» (`whoHas`). Те же строки — в прямой сделке (`startPlayerDeal`).
Цена — как в 18s (`listPrice` по выбранным скиллам). Харнесс — `Core1511cTest` (CLAUDE.md, раздел 7).

**Core 15.11d — выбор игрока, цены ×10** (пользователь 15.11: «GM и GS, как Victory / Magnus и пророчества, — всегда спрашивать, что именно»; «цены в 10 раз дороже»). `Choice` GREATER (часть набора) /
SPIRIT (согласие); `Option` — варианты (скиллы одного варианта, для воина / мага, подсказка, слова: строгие — считаются в запросе, свободные — только в ответе; Berserker — тоже `Option`, без
`Choice`). `plan(..., choose)`: для игрока (`choose`) слоты выбора не кастуются, а уходят в `SetPlan.asks` — `Ask(choice, options, usual)` (варианты продавца своего рода, не закрытые бафом
покупателя; `usual` — тот, что берёт профа, первым). Цена — `priceSkills` (набор + один вариант GREATER), слова — `setWords(plan)` «…; на выбор A / B». Сделка (`PlayerDeal`): после оплаты
GREATER — из запроса (`named(wish, options, false)`, `Talk.wish` копит строки игрока) или вопрос `greaterQuestion` (молчание = `usual`); в конце SPIRIT + Berserker — из запроса или
`finalQuestion` (молчание = ничего). Вопрос — `Question(options, onYes, onSilence, text)` в `PlayerDeal.q`; ответ — `consentAnswer` → `parseAnswer` (номера, слова — самое длинное совпадение,
одно на выбор; «да» = `onYes`, «нет» = ничего, иное — не ответ); `CAST` ждёт ответа в `ASK` до `ASK_WAIT_MS` от вопроса. `CONSENT_WORD` — только Berserker. Боты (`choose = false`) — по профилю.
Цены: `BASE_PRICE` 1 500 / 2 500 / 4 000, `MIN_PRICE` 1 000; `walletFor` = ур. × 10 000, порог бюджета 5 × `MIN_PRICE`.
