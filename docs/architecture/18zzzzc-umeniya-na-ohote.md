## 18zzzzc. Умения на охоте и оверхит (26.12, ADR-0132)

`AiHuntSkills.java` — тело, ядро разрешено (умения, статы, `Formulas`). Только охота (автоплей); PvP — прежний `AiTacticsFight.fight`.

| Что | Где |
|---|---|
| Что остаётся в круге ядра | `AiHuntSkills.rotation` ← `AiTactics.autoSkills` (`null` — старое правило: лекари, бафферы, без профиля) |
| Судьба умения: круг / удар / только добить / пауза / при низком HP / никогда | `fate` (чистая), `Kind` — по эффектам умения |
| Тик: удар и добивание → шаг (кайт, спина) → нюк в паузе | `AiTacticsFight.pveTick`: `strike` → `pveStep` → `fill` |
| Бить / держать / добивать | `decide` (чистая), запас `MARGIN` 0,70 |
| Кто добивает в пати | `Track.bid / best`, заявка живёт `BID_MS` 1,5 с; остальным — `leavesEnd` |
| Оверхит-нюк следом за текущим кастом | `whileCasting` ← `AiReflex.spoilReflex` (очередь ядра `useMagic`) |
| Hex, замедление | `hexPays`, `worthSlow` |
| Журнал | слушатель `ON_CREATURE_SKILL_USE` (`AiCombat.start`), `killed` — хвост строки `KILL`: `casts {…}, overhit N% by …`; строки `SKILL blow / finish / hex / drain / filler` |

Урон магии считается своей строкой, а не `Formulas.calcMagicDam`: та бросает резист и пишет сообщения. Круг обновляется раз в
15 с (кончились кости, сменилось оружие). Записи о мобе живут до его смерти от бота, иначе 60 с.

Проверка: `tools\hunt_skills_test\run.ps1 [-DepsRoot <папка с tools\jdk-27* и server\>]`.
