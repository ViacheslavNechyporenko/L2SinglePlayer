## 18zzm. Русский чат в клиенте: шаг 26 — 4 байта nwindow.dll, русский шрифт, раздача игрокам (2026-12-10 вечер, квизы, ADR-0043)

Два замка клиента NA Interlude и их фиксы (дифф рабочего русификатора против стока — ровно одна инструкция; разбор — pefile + capstone):

- **Ввод**: `NCEditBox::OnChar` (`nwindow.dll`, RVA 0x18F40) принимает коды `0x20..0x81`, выше — только при «языке клавиатуры» 9 либо 13
  (функция RVA 0x141550: `GetKeyboardLayout(0)` → внутренний номер по таблице, русского в ней нет). Символы в UI — UTF-16 (`п` = 0x43F).
  Фикс: `cmp ebx,0x81` → `cmp ebx,0xFFFFFFFF` (файловое смещение 0x18FCB, `81 00 00 00` → `FF FF FF FF`). Поле имени аккаунта фильтрует
  дополнительно (латиница/цифры) — так и остаётся. `Localization.ini` `Language=7` не ставить: таблица языков жёсткая (0–6), GPF на старте.
- **Отрисовка**: глиф ищется по коду UTF-16 в блоках `.gly`; английские шрифты кириллицы не имеют. Фикс — `[English]` в `system\Localization.ini`:
  `Font/Glyph/Font2/Glyph2` → `L2Font-r.SmallFont-r` / `SmallFont-r.gly` (крупный шрифт тоже SmallFont-r — как в рабочем патче), таблицы
  `system\SmallFont-r.gly` / `LargeFont-r.gly` (источник в репо — `tools\client_ru_font\files\`), текстура `systextures\l2font-r.utx`
  (32 МБ, вне git; запасная копия — `client_ru_patch\systextures\`).

**Шаг `setup\26_client_ru.bat`** (`.ps1`: патч DLL по байтам с проверкой стока, правка ini через XOR 0xAC + CRC32-хвост Lineage2Ver111,
копия глифов; бэкапы в `client\backups\ru_font\`; `-Undo` — сток побайтово, `-Check` — состояние, `-ClientDir`/`-LogFile` — для харнесса).
Старый подход (кириллица, впечённая в `L2Font-e.utx` + блоки в `-e.gly`; `tools\client_ru_font\gen_ru_font.py`, `check.py`) в игре не
заработал — файлы оставлены для справки, шаг их не зовёт. **Раздача игрокам** — `client_ru_patch\` в корне (вне git): `system\nwindow.dll`
(патченый), `Localization.ini`, оба `.gly`, `systextures\l2font-r.utx`, `ПРОЧТИ.txt`; человеку достаточно скопировать с заменой.

**Транслит ботов**: ключ `life.ini` `ChatTranslitToLatin` (True/False, default True) — читает `AiLife`, применяет `AiSocial.setTranslit`;
`//aibot translit on|off` — до перезапуска. Озвучка (`AiVoice.said`) всегда получает текст до транслита — не менялась. У владельца False
(клиент пропатчен); вступает после пересборки `setup\09`. Отложено квизом: перевод текстов игры (.dat).

**Кнопка в мастере** (16.12, квиз владельца копии, ADR-0043, дополнение): шаг 7 «Клиент» показывает состояние и кнопку «Включить русский чат»
(или откат). `setup\26_client_ru_state.ps1` клиент только читает и отличает: `need`, `partial`, `patched`, `notex` (нет `l2font-r.utx` ни в
клиенте, ни в `client_ru_patch\systextures`), `unknown` (чужая сборка `nwindow.dll` или не стоковая секция `[English]` — шаг 26
откажет), `nofile` / `bad`. «Включить» — в `need` и `partial`, если файлам, которые шаг ещё изменит, не мешают битая копия в
`client\backups\ru_font` (шаг её не переснимает) и отметка «только чтение» (шаг упал бы на полпути). «Выключить» — в `patched`, `partial` и
`notex`, если клиент изменён и обе копии годные: dll — стоковые 6 байт и длина как в клиенте, ini — читается и стоковый. Нет кнопки —
строка с причиной. «Игра запущена» — любой процесс `l2`, как у шага 26. По желанию: статус шага от русского чата не меняется. Харнесс —
`tools\client_ru_test\ClientRuTest.ps1`.
