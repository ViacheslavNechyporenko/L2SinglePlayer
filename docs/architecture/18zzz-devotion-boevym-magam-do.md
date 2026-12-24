## 18zzz. Devotion боевым магам до C-грейда (16.12, ADR-0077)

Дополняет 18zzf. В таблице шмота строка D у Necromancer, Sorcerer, Spellsinger и Spellhowler называет сет No grade — Devotion (каст +15 %);
сеты D там «нежелательно». В строках первой профессии маги отделены от суммонеров пометками «нюкер» и «саммонер»
(`CALLING` в `kb_class_gear_table.py`). Новых файлов, крючков, ключей настроек и файлов состояния нет.

| Где | Что делает |
|---|---|
| `AiBrain.planGrade(p, g, level)` | грейд вещи в оценке: вещь No grade из плана D (`set1` / `set2`) считается D, когда уровень открыл D; остальные — свой грейд |
| `AiBrain.score / planSet` | считают по этому грейду: Devotion — первый сет строки D, тип брони — выбранного варианта D |
| `AiOutfitFit.Choice` → `target` | полный сет No grade, чьи части названы в плане D, стоит в одном ряду с сетами D |
| `AiHunt.gearLag` | такой нагрудник не считается отставшим |

Правило только для No grade в строке D. Сеты младшего грейда в других строках (Dark Crystal в S, Plated Leather в B, Composite в D) оно не
трогает. Запомненный выбор бота, которого в строке больше нет, пересчитывает `AiOutfit.pick` — вайп не нужен.

**Харнесс**: `tools\outfit_test`, `python tools\class_gear_table_test\check.py --base 723b93a~1`. Числа — CHANGELOG, 16.12. В игре не проверено —
за владельцем.
