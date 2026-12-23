"""Generates docs/litany/module-map.md from the code: one row per file of the bot module.

The purpose column is the file's own header comment, not a retelling. Do not edit the map by hand.
  python tools/litany/module_map.py           write the map
  python tools/litany/module_map.py --check   exit 1 when the map on disk differs from the code
Any other argument: usage and exit 2, nothing is written.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MODULE = ROOT / "src" / "aibots"
TARGET = ROOT / "docs" / "litany" / "module-map.md"
BIG_FILE_LINES = 800  # the project's own limit: CLAUDE.md, section 3, rule 3
PURPOSE_CHARS = 170

LICENSE_MARKERS = ("GNU General Public License", "This file is part of the L2J Mobius project")
PROJECT_TAG = "L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude."
TYPE_RE = re.compile(r"^(?:public\s+|final\s+|abstract\s+)*(?:class|interface|enum|record)\s+\w+", re.M)
BLOCK_RE = re.compile(r"/\*.*?\*/", re.S)

AREAS = [
    ("src/aibots/*.java", "модуль AI-ботов (пакет `org.l2jmobius.gameserver.aibots`)"),
    ("src/aibots/web/*", "веб-редактор карты дорог (страница, Leaflet)"),
    ("src/datapack/**/*", "оверлей датапака: NPC, мультиселлы, телепорты, скрипты"),
    ("kb/*.json", "база знаний ботов (генерируется скриптами `kb/tools`)"),
    ("kb/tools/**/*", "генераторы базы знаний и метрика прогона"),
    ("setup/*.ps1", "шаги установки и сборки (логика)"),
    ("setup/*.bat", "запускатели шагов установки"),
    ("tools/*_test/*", "харнессы: проверка механик без запуска игры"),
    ("tools/litany/*", "чеки слоя литании"),
    ("llm/*", "запуск локальных моделей (llama.cpp)"),
    ("docs/*", "документация автора: ARCHITECTURE (оглавление), STATUS, спеки"),
    ("docs/architecture/*", "разделы архитектуры, один раздел — один файл (номер — адрес)"),
    ("docs/status/*", "архив STATUS по месяцам и список незакрытого на решение"),
    ("docs/dev/*", "документация для разработчиков, указатель модулей"),
    ("docs/litany/*", "слой литании: триаж, долги, эта карта"),
]


def read(path: Path) -> str:
    return path.read_bytes().decode("utf-8")


def clean(block: str) -> str:
    lines = [re.sub(r"^\s*\*+\s?", "", line) for line in block.strip()[2:-2].splitlines()]
    return re.sub(r"\s+", " ", " ".join(line.strip() for line in lines if line.strip()))


def purpose(text: str) -> str:
    declared = TYPE_RE.search(text)
    head = text[: declared.start()] if declared else text[:4000]
    blocks = [clean(block) for block in BLOCK_RE.findall(head)]
    blocks = [b.replace(PROJECT_TAG, "").strip() for b in blocks if not any(m in b for m in LICENSE_MARKERS)]
    joined = " ".join(b for b in blocks if b)
    if not joined:
        return "(нет заголовочного комментария)"
    if len(joined) > PURPOSE_CHARS:
        joined = joined[:PURPOSE_CHARS].rsplit(" ", 1)[0] + " …"
    return joined.replace("|", "\\|").replace("<", "&lt;")


def render() -> tuple[str, int]:
    files = sorted(MODULE.glob("*.java"), key=lambda p: p.name.lower())
    rows = [(p.name, len(read(p).splitlines()), purpose(read(p))) for p in files]
    big = [row for row in rows if row[1] > BIG_FILE_LINES]
    out = [
        "# Module Map — L2SinglePlayer",
        "",
        "> Сгенерировано из кода: `python tools/litany/module_map.py`. Руками не править.",
        "> Актуальность — это зелёный `python tools/litany/module_map.py --check` на текущем коммите.",
        "> Колонка «Назначение» — заголовочный комментарий самого файла (обрезан), а не пересказ.",
        "",
        "## Области репозитория",
        "",
        "| Путь | Файлов | Назначение |",
        "|---|---:|---|",
    ]
    for pattern, text in AREAS:
        count = sum(1 for p in ROOT.glob(pattern) if p.is_file() and p != TARGET)  # the map does not count itself
        out.append(f"| `{pattern}` | {count} | {text} |")
    total = sum(row[1] for row in rows)
    out += [
        "",
        "## Файлы модуля ботов",
        "",
        f"Файлов: {len(rows)}, строк: {total}. Порог крупного файла: {BIG_FILE_LINES} строк "
        f"(правило проекта); выше порога: {len(big)} — помечены `!`.",
        "",
        "| Файл | Строк | Назначение (из заголовка файла) |",
        "|---|---:|---|",
    ]
    for name, lines, text in rows:
        mark = " `!`" if lines > BIG_FILE_LINES else ""
        out.append(f"| `{name}` | {lines}{mark} | {text} |")
    out += [
        "",
        "## Где искать",
        "",
        "| Вопрос | Источник |",
        "|---|---|",
        "| Какие файлы вправе вызывать ядро Mobius («тело») | `CLAUDE.md`, раздел 2, правило 3 |",
        "| Крючки в ядре H1… | `setup/09_build_bots.ps1` (функция `Apply-Hook`), раздел 7 архитектуры (`docs/architecture/07-*.md`) |",
        "| Где описан файл модуля, чем он проверяется | `docs/dev/module-index.md` (собирает `tools/dev_docs_test/dev_docs.py`) |",
        "| Проверенные API ядра и ID | `docs/STATUS.md`, разделы «Проверенные API», «Проверенные ID» |",
        "| Что делать дальше | `docs/STATUS.md`, раздел «Следующая сессия» |",
        "| Правила HTML для клиента | `CLAUDE.md`, раздел 4б |",
        "| Решения и долги слоя литании | `docs/litany/README.md`, `docs/litany/ADR-0001-litany-triage.md` |",
        "",
    ]
    return "\n".join(out), len(rows)


def main() -> None:
    # 2026-12-01: any argument but --check used to fall through to the write (a run with --help rewrote the map).
    if sys.argv[1:] not in ([], ["--check"]):
        print("usage: module_map.py [--check]")
        sys.exit(2)
    text, count = render()
    if "--check" in sys.argv:
        on_disk = read(TARGET).replace("\r\n", "\n") if TARGET.exists() else ""
        fresh = on_disk == text
        print(f"module map: {count} module files checked - {'up to date' if fresh else 'STALE, regenerate'}")
        sys.exit(0 if fresh and count else 1)
    TARGET.write_bytes(text.encode("utf-8"))
    print(f"module map: {count} module files written to {TARGET.relative_to(ROOT).as_posix()}")


if __name__ == "__main__":
    main()
