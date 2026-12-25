## 18zzq. Core 12.12c: охота не кучей, руки держателя проклятого оружия, побег «куда вернёт», согласие = в клане (2026-12-12, квиз, ADR-0055)

Повод — пять наблюдений владельца по прогону 12.12 (ADR-0055: причины и журнал). Новых файлов модуля, настроек и крючков нет.

**Охота не кучей** (`AiTacticsPos.huntSpread`, тело; зовёт `AiBot.pump` после свипа и сделки бафа, до `AiMove.pump`; раз в 1,2 с,
после шага — 2,5 с). Только охотящийся бот (`isAutoPlaying`) вне пати, не в касте, не сидя, не в осаде.

- «Старший» (`heapRank`): живой игрок всегда, из ботов — с меньшим id объекта. Ранг бота = число старших рядом; ранг 0 стоит.
- Стоит, старший ближе 30 (`HEAP`): у моба (намерение ATTACK / CAST или идёт удар) — место по дуге вокруг моба на том же
  расстоянии: `arcSpot` (шаг дуги `arcStep` — хорда 70, `HEAP_CHORD`; порядок мест `arcSlot`: +1, −1, +2, −2; правая сторона не
  доходит полшага до дальней точки круга — два места не ближе хорды), свободно — `roomAt` (55), прямой проход `canMoveToTarget`, свой
  этаж; до шести мест начиная со своего. Не у моба — `AiMove.sideStep`.
- Бежит к мобу дальше 250 (`APPROACH_FROM`), старший ближе 45: раз на моба — к своему месту на круге `approachRadius` (60 ближний
  бой, 400 дальний, не дальше «расстояние − 60»).
- Приказ — `setIntentionMoveTo`; цель не трогается, атаку после остановки переиздаёт автоплей ядра (движущемуся он атаку не шлёт).

**Проклятое оружие.** Держатель любого класса бьёт с руки: `AiMana.hand(mystic, olympiad, lastResort, cursed)`,
`AiMana.manaMatters / mysticOnMana` (лестница маны мистика не для держателя), `AiTacticsFight.pveTick` и ветка в бою `AiCombat` —
ядро отказывает ему в умениях (`Player#useMagic`). **Руки заперты**: `AiSocial.handsLocked(player)` (флаг ядра), `handPiece(item)`
(`R_HAND`, `L_HAND`, `LR_HAND`), `mayChange(...)` — правило стоит в каждом пути модуля, который меняет надетое: `AiSocial.equipBest /
dressSet`, `AiAct.equip / unequip`, `AiEnchant.target / wantsStone / augment`, `AiGearGift` (подарок ждёт), `AiSignsTrade.buyAll`,
`AiPkDrop.unequip`. Причина: запрет ядра стоит только в пакете клиента `UseItem`. Список файлов, которые переодевают, сторожит
харнесс: новый файл с `useEquippableItem / equipItem / unEquipItem…` обязан спросить `AiSocial.mayChange`.

**Пустое место охоты (25.12, ADR-0120).** Бот «на месте» по `AiHunt.atSpot`: точка из `_failedSpots` не считается, иначе бот под обрывом
каждый тик снова был «на месте» (Breka's Stronghold). `nearestSpot` берёт такую точку, только когда других нет. Моба нет и побродить
негде — `walkToSpot` ведёт к середине места по геодате (`SPOT_CENTER` 300); нет пути — `emptyZone` на следующем тике.

**Побег в город.**

- Сидящий бот (25.12, ADR-0119): ядро держит его «парализованным» до конца вставания, поэтому `AiBot.startEscape` сначала ставит
  состояние `_rising` (`isEscaping()` — `true`), `riseTick` ждёт по правилу `riseStep` до 10 с и просит побег снова — уже с проверкой
  мобов и стана. Попытку `AiTrip.escapeStep` и `AiErrand` считают, только когда чтение началось. Харнесс — `tools\escape_sit_test`.
- `AiHunt.mayStart(hunting, readingEscape)` в `setHunting`: автоплей не стартует, пока бот читает SoE / `/unstuck`
  (`AiBot.isReadingEscape`); бой перед чтением (`_clearing`) — как раньше. Причина: `AiCombat.endFight` через 1,5 с заново применяет режим.
- `AiTrip.readAgain(tried, lastBroken, reads)`: шаг ESCAPE похода читает снова после чтения, сорванного боем
  (`AiBot.escapeBroken`: ставит `breakEscape`, снимает `beginReading`), до `ESCAPE_READS` = 3.
- `AiBot.escapeLandsInTown()`: точка побега от ядра (`MapRegionData#getTeleToLocation(TOWN)` — её же берёт сам побег) не дальше
  `LANDING_TOWN` = 6 400 от точки города модуля. Ложь — побег вернёт на эту же землю (стартовые поляны со своими `RespawnZone`,
  Колизей, оракулы): кто хочет в город, сначала идёт к нему пешком и читает там, где побег сработает — `AiTrip.escapeStep` (нет пути
  пешком — читает как раньше), `AiHunt.townReplan`, повторный заход к месту квеста, `AiErrand.toTown`. Красное имя не оценивается.
  Дорожный планировщик (`AiBot.escapeArrival`) судил по настоящей точке и раньше. Аварийные побеги не оцениваются.

**Споры за место** (`AiRival`): `dividesPlace(my, other)` — обе стороны от `PLACE_MIN_LEVEL` = 12 (`onSteal`; `AiFeud.onBotKilled`);
`quarrelHere(mePeace, otherPeace)` — предупреждение, ответ, угроза и бой только вне мирных зон у обеих сторон (`onWarned`, `refused`,
`attack` через `quarrel`). `AiCombat.peaceBars(enemyPlayable, mePeace)` — бой с игроком (не дуэль) кончается, когда в мирной зоне
сам бот.

**Согласие = в клане** (`AiClanRecruit.onWord(heardBy, sender, text)`; из `AiBotManager.heard`: шёпот боту и общий чат).
`reaches(offerClan, whisperClan, recruiterDistance)`: шёпот боту клана-предлагателя (любому, расстояние не важно) либо вслух при
вербовщике в 1 250 (`ALOUD_RANGE`). `consent(text, whisperToClan)`: шёпотом — список `AGREE`, вслух — `AGREE_ALOUD` (однозначные
слова); строка с отрицанием (`NOT_NOW`) или с «?» — не согласие. Дальше `AiClanCore.invite(bot, target, true)` → `join` сразу — окно
`AskJoinPledge` живому игроку шлётся только без согласия словом (запрос ядра живёт 15 с). Предложение живёт 2 ч; взятку и
`AiClanLife.onJoined` доводит прежний `AiClanRecruit.tick`. `AiClanTrial` («прими в клан» после испытания) — тот же вызов.

Харнесс — `tools\hunt_fixes_test` (правила, точки возврата настоящего датапака против городов KB, врезки по тексту; 14 «порч»).
