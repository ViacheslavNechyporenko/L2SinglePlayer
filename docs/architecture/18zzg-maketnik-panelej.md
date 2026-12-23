## 18zzg. Макетник панелей `tools\panel_editor` (2026-12-09, квиз, ADR-0035)

Инструмент владельца, не часть модуля: страница в браузере, где он перерисовывает панели ГМа и Alt+B и пишет, что должна делать каждая
кнопка; агент читает результат файлами. Запуск — `tools\panel_editor\start.bat` (Python 3, `http://127.0.0.1:8790/`, только локальный адрес).

| Что | Где |
|---|---|
| Сервер (библиотека страниц, сохранение, картинки) | `tools\panel_editor\server.py` |
| Страница редактора | `tools\panel_editor\web\index.html`, `editor.js`, `editor.css` |
| Образцы страниц, которые строит код (80) | `tools\panel_editor\samples\altb\<область>\NN_имя.htm`, формат — `samples\FORMAT.txt` |
| Работа владельца | `tools\panel_editor\work\summary.txt`, `panels.json`, `refs\` |

Библиотека читается при каждой загрузке: образцы, `server\game\data\html\admin` (или дерево Mobius), `CommunityBoard`, `src\datapack\html`.
Области образцов: `panel` (AiPanel), `market` (AiBazaarBoard), `clans` (AiClanBoard), `siege` (AiSiegeDebug), `craftlab` (AiCraftLab),
`routes` (AiRouteDebug), `other` (окна NPC скриптов датапака). Пожелания владельца — атрибуты элементов `mark`, `note`, `act`, `goto`, `does`.
Как агенту читать макет: `summary.txt` целиком, затем страницы из `panels.json` по id; картинки из `refs\` — инструментом чтения.
Образец — снимок кода: после правки страницы в Java образец обновляется вручную.
