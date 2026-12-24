## 18zq. Core 27.11f: TP-старт тестовой осады фуловым, банки маны всем ботам (2026-11-27, просьба пользователя и квиз, раунд 7)

**TP-старт** (`AiSiege.placeDuty`, теперь возвращает строку для лога; зовут `AiSiegeDebug` при старте прогона без марша и кнопка `pos`): дежурные боты замка —
мёртвый `doRevive()` (его `AiBot.resWait` видит живым — «воскрешён союзниками»), телепорт на `AiSiegeWar.startPoint` / лагерь / артефакт, затем `fresh(p)`:
`setCurrentHpMp(max)`, `setCurrentCp(max)`, `resetTimeStamps()`, `resetDisabledSkills()`, `SkillCoolTime` (как `//reset_skill_reuse` и `//heal`). Живые
игроки сторон — онлайн-члены кланов `getAttackerClans` / `getDefenderClans` / владельца (`Clan#getOnlineMembers(0)`, не боты, не олимпиада / наблюдение /
тюрьма): мёртвый — `doRevive()`, атака — в `plan.hq` (план готов) или лагерь, защита — у артефакта (`point`), `fresh`, сообщение по-английски. Строка
лога: «телепорт на места: N bot(s) at their places, raised M, players ... - full HP / MP / CP, skills' reuse reset». Марш (March 30m / 1h / 2h) — как был.

**Банки маны** (Mana Potion 728: скилл 10001 ManaHeal 100, reuseDelay 500, вес 180 — вес на сервере выключен).
- Цены и запасы — `AiBrain`: `MANA_POTION`, `MANA_PRICE` 3 000 (ботам в ГМ-шопе; `AiClan.MANA_PRICE` и `AiClanCore.MANA_POTION` ссылаются сюда), `MANA_STOCK` 20,
  `MANA_SHARE_PCT` 10, `MANA_SIEGE_CASTER` 500 / `MANA_SIEGE_FIGHTER` 200 (`manaSiegeStock(profile)` по `Profile.mage()`), `MANA_DRINK_PCT` 20, `MANA_GIFT` 500.
  `gmBotPrice(id)`: бесплатное ГМ-шопа — 0, банка маны — 3 000, иначе −1; `isGmShopItem(id)`; `itemName(728)` = «Mana Potion»; 728 в `BAG_SUPPLIES` (KEEP —
  не продаётся, не на склад, не на Рынок).
- **Обычный поход** (`planTrip`): после обязательного (банки, заряды, SoE, свитки, штраф) из наличных этого похода (`budget` = cash − обязательное, банк не
  трогается) — до `MANA_STOCK`, не больше `MANA_SHARE_PCT` % этих денег; поход не начинают (`tripNeed` / `tripUrgent` не смотрят). `AiTrip.shopStep`:
  `isGmShopItem` → ГМ-шоп; платный — `min(нужно, spendable / цена)`, `buyFromNpc` по цене бота.
- **Перед настоящей осадой** (`AiSiege.botTick`, после `AiRevive.prep`, больше 10 мин до старта, `!AiSiegeDebug.holds` — не тест): `AiRevive.siegeMana` —
  до `manaSiegeStock`, только из сумки (адена − долги сделок − `MANA_KEEP_ADENA` 20 000), сколько хватает; поручение `AiErrand` BUY (для `isGmShopItem`
  продавец — ГМ-шоп 50100, цена `gmBotPrice`, имя без KB); раз на осаду (`MANA_DONE`, 30 мин).
- **Пьют** (`AiRaid.drinkMana` — любой класс; одна банка, не чаще 600 мс на игрока; `manaLow` — MP < 20 %): бой с игроком (`AiCombat`, ветка `enemy instanceof
  Player` рядом с CP-банкой), осада (`AiSiege.botTick` — идущая осада; `AiClanLife.inFight` — дежурство осады или РБ), РБ (`AiRaid.fight` — не Бишопы; у
  Бишопов как было: 30 % / 45 % против выжигателей маны в `heal`). На охоте не пьют — сидят (`AiHunt` без изменений).
- **Склад клана**: не-Бишоп свои банки больше не сдаёт (`AiClanLife.mana`); Бишоп берёт из склада до 15; `AiClan.manaOf` — склад + сумки Бишопов
  (цель клана MANA покупает для Бишопов по 3 000).
- **Подарок** (`AiRevive.manaGiftInit(getBots())` в конце `AiBotManager.init`; `manaGiftSpawned` в конце `AiBot.spawn`): нет `data\aibots\mana_gift.json` —
  все боты сервера в `pending`; каждый в мире получает 500 (`addItem REWARD`) → `given`, файл пишется; кто не вошёл — получит при входе; новые боты
  (созданные позже) не в списке.

**Файлы.** Изменены: AiBrain, AiTrip, AiErrand, AiRevive, AiRaid, AiCombat, AiSiege, AiSiegeDebug, AiClanLife, AiClan, AiClanCore, AiBot, AiBotManager. Крючков
и скриптов setup нет. Харнесс: `tools\mana_test\Core2711fTest.java` (план похода по реальному kb — цена, запас 20, 10 % наличных, банк не трогается, поход не начинается; 18 проверок).
