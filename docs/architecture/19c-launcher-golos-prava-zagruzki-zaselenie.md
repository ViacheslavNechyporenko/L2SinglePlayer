## 19c. Лаунчер: голос, права администратора, остановка загрузок и заселение мира (29.12, ADR-2015, ADR-2016)

Дополняет разделы 19 и 19b. Ядро Mobius не менялось, крючков нет. Модуль ботов меняется только ради заселения (ADR-2015).

### Заселение мира (ADR-2015)

| Файл | Вид | Что делает |
|---|---|---|
| `src\aibots\AiPopulation.java` | логика, ядро не вызывает | читает заказ, в мире без ботов ждёт первого входа живого игрока, начинает, заменяет и останавливает план, пишет состояние; шов `SOURCE` для харнесса |
| `src\aibots\AiDynamic.java` | логика | `within` — план с окном в минутах; `build` с часами зовёт его |
| `src\aibots\AiBotManager.java` | тело | врезки `AiPopulation.load / ready / tick / onLogin`; `dynamicStart`, `dynamicStop`, `dynamicProgress`; `population` — боты мира и те, кто в пути (30.12) |
| `setup\39_population.ps1` (`.bat`, `_undo.bat`) | шаг без вопросов | пишет заказ; `-Cancel` — отмена или остановка |
| `launcher\app\src-tauri\src\population.rs` | ядро лаунчера | состояние по двум файлам, границы чисел, запуск шага 39, стадия `population` установки |
| `launcher\app\src\population.ts`, `ui\Population.tsx`, `ui\PopulationChoice.tsx` | страницы | темпы, «примерно за сколько», галочка «Установки», блок и окно «Главной» |

Данные в `server\game\data\aibots` (часть мира «учёт»: уходят со своим миром):

- `population_order.json` — заказ; пишет только шаг 39: `{"format":1,"id":"…","bots":60,"first":15,"wave":4,"pause":7}`; `bots` — сколько ботов должно
  быть в мире всего, вместе с теми, что уже есть; `bots: 0` — «новых не надо».
- `population.json` — состояние; пишет только `AiPopulation`: `started`, `adds` (30.12: модуль принимает заказ и в мир с ботами; без ключа лаунчер
  «Прибавить ботов» не показывает), `seen`, `waiting`, `refused` (`format`, `numbers`, `bots` — столько уже есть, `gm`; `late` говорили сборки до
  30.12), `bots` (вместе с теми, кто в пути), `plan` (`by`, `created`, `all`, `end` — только боты самого плана), `ours`.

Порядок: шаг пишет заказ → модуль читает его при старте, на тике раз в 5 с и при входе игрока → заказ принят (`waiting`) → живой игрок в мире (нужен,
только пока ботов нет), плана нет → план недостающих в `dynamic.json`, затем `waiting` снимается → дальше работает `AiDynamic`. Идёт план прежнего
заказа — он останавливается, и новый начинается на недостающих (ADR-2015, «Дополнение 30.12»). Один `id` второй раз не берётся. Остановка — `AiPopulation.stopPlan` под
`_dynamicLock`: только план с ожидаемым `startMs`, идущий или лежащий в файле; план ГМа не трогается (`gm`); правила — ADR-2015, «Остановка».
`ours` — `id`, `startMs`, `there` (сколько ботов было до плана; только больше нуля, есть и в `waiting`) и `unwritten: true`, пока план не записан в
`dynamic.json` (этот ключ лаунчер не читает). «Мир заселяется» лаунчер считает вместе с `there`. Числа плана: недостающих `missing = bots − there`,
`now = min(first, missing − 1)`, `rest = missing − now`, `waves = ceil(2·rest / (wave + 1))`, окно `(waves − 1)·pause` минут. Ту же формулу считает страница
лаунчера; обе сверяет `tools\population_test\waves_table.txt`.

**Память и числа ботов** (30.12, ADR-2015, «Дополнение 30.12: память»). Сколько ботов тянет сервер — `population.rs` `most`: стоящий сервер — по `-Xmx` его
`java.cfg`, ещё не поставленный — по `server_memory::of_a_new_server` (6 ГБ на компьютере с 16 ГБ и больше, иначе 4). Эту память новому серверу ставит
`setup_job.rs` `give_memory` шагом 21 после стадий «база» или «боты»; что сервер новый, решает `server_memory::for_a_new_server`. Числа больше `most`
страница показывает закрытыми с нужной памятью (`population.ts` `offers`); дорога к настройке — `App.tsx` `showMemory`. Кнопки памяти мастера —
`Get-L2MemorySizes` (`setup\00_wizard_steps.ps1`), та же граница, что в шаге 21: меняется одна — сверить все три.

### Голос, права, остановка загрузок (ADR-2016)

| Файл (`launcher\app\`) | Вид | Что делает |
|---|---|---|
| `src-tauri\src\voice_plan.rs` | правила | файлы движков, размер, недокачанное `.part1` / `.part2`, `VoiceView` |
| `src-tauri\src\voice_helper.rs` | свой поток и Windows | `start_voice`: открыть `start_voice.bat`, узнать исход по замку `voice\tmp\helper.lock`; `open_companion_guide` |
| `src-tauri\src\step_tree.rs` | Windows | останов дерева процессов своего шага по номеру и времени создания |
| `src-tauri\src\admin_rights.rs` | правила и свой поток | `AdminView`, шаг 38: список, дать, забрать |
| `src-tauri\src\project_setup.rs`, `at_work.rs`, `setup_view.rs` | ядро | вынесено из `project.rs` и `setup_job.rs` по пределу строк; `setup_view.rs` — снимок своей работы: состояние читается один раз за проверку |
| `src-tauri\src\setup_plan.rs`, `setup_phases.rs`, `setup_job.rs`, `setup_record.rs` | ядро | стадия `voice` — последняя из сторонних; `stop_loading`; отметка «остановлено игроком» в записи |
| `src\voice.ts`, `admins.ts`, `stopping.ts`, `asideEnd.ts` | правила страниц | что показать и что закрыто |
| `src\ui\VoiceCard.tsx`, `AdminCard.tsx`, `StopLoading.tsx` | страницы | галочка и блок голоса, карточка прав, кнопка остановки |

Шаги: `setup\25_voice.ps1` — замок `setup\logs\25_voice.lock`, распаковка через `voice\<архив>.unpack`, обрыв зависшей загрузки; новый
`setup\38_admin_rights.ps1` — `-List`, `-Give`, `-Take`, ответ в `setup\logs\38_admin_rights.json` (персонажи людей; имён счетов нет).

### Проверка без игры

`tools\population_test\run.ps1 [-Threads 3]` (приём заказа, заказ поверх ботов и поверх плана, сбои, остановка, настоящий `AiDynamic.within` на всех сочетаниях, таблица волн),
`tools\setup_test\PopulationStepTest.ps1`, `AdminRightsStepTest.ps1`, `VoiceStepTest.ps1` (поддельные программы, сеть не трогается); с ними —
`dynamic_test`, `class_mix_test`, `console_test`, `WorldTest.ps1`, `WorldResetTest.ps1`. Лаунчер — `cargo test --offline` и `npm test` из `launcher\app`.
Вход игрока и приход ботов, вопрос Windows при включении голоса, настоящие загрузки и их остановка, права в игре — только глазами владельца.
