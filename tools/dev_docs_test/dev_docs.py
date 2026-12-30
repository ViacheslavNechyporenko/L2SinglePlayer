"""Keeps the architecture one file per section and builds the module index.

docs/ARCHITECTURE.md keeps its intro text and a table of contents; every section lives in its own file
docs/architecture/<number>-<topic>.md. The section number stays the address used by CLAUDE.md and the code
("ARCHITECTURE 18zzh", "ARCHITECTURE.md section 7"). Section text is moved as is, never rewritten.
Run from the root of the tree:
  python tools/dev_docs_test/dev_docs.py split     move every section still written in docs/ARCHITECTURE.md into its
                                                   own file (a section already in a file with the same text is just
                                                   removed; a conflict refuses and writes nothing), rebuild the table
                                                   of contents between the dev-docs:toc markers, then run index
  python tools/dev_docs_test/dev_docs.py index     rebuild docs/dev/module-index.md: per file of src/aibots - its header
                                                   comment, the sections, ADRs and harnesses that name it
  python tools/dev_docs_test/dev_docs.py check     read only: no section left in ARCHITECTURE.md, table of contents and
                                                   index up to date, one section per file, every section reference in
                                                   CLAUDE.md / README.md / docs / src/aibots / kb/tools / setup exists,
                                                   links and paths of docs/dev exist; with an archive of STATUS.md -
                                                   its files, months, docs/status/open.md and the index up to date;
                                                   numbers of ADRs and sections: no repeats, inside the ranges of the
                                                   three roles (doc_numbers.py); with docs/changes - one file
                                                   per pull request, its eight sections, one link to it in
                                                   docs/CHANGELOG.md (change_files.py)
  python tools/dev_docs_test/dev_docs.py next     read only: the next free ADR and section number of every role, by the
                                                   working tree, the other working folders and every branch of the
                                                   clone; no network - run `git fetch origin` first; the line of this
                                                   machine (git key l2sp.role) is marked; branches not read, a range
                                                   used up or an unknown role - code 1
  python tools/dev_docs_test/dev_docs.py status [--today YYYY-MM-DD] [--dry-run]
                                                   move journal entries and sections of docs/STATUS.md older than 14
                                                   days into docs/status/<YYYY-MM>.md, list their open items "[ ]" in
                                                   docs/status/open.md, rebuild the archive index in STATUS.md
                                                   (status_archive.py; --dry-run prints the plan, writes nothing)
  python tools/dev_docs_test/dev_docs.py selftest  every command on a small tree in a temporary folder, with damages
Exit code: 0 ok, 1 a problem (printed), 2 wrong arguments (this text, nothing is written).
Files are read as UTF-8 with any line ends and written as UTF-8 without BOM, CRLF, one final line end. Every command writes
its files as one batch (status_archive.write_batch: a temporary file beside each file and os.replace); a failed write or
Ctrl+C puts every file of the batch back as it was.
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from urllib.parse import unquote

import change_files
import doc_numbers
import status_archive

ROOT = Path(__file__).resolve().parents[2]
SELF_DIR = Path(__file__).resolve().parent.name

ARCH = Path("docs") / "ARCHITECTURE.md"
SECTIONS = Path("docs") / "architecture"
INDEX = Path("docs") / "dev" / "module-index.md"
DEV = Path("docs") / "dev"
MODULE = Path("src") / "aibots"
ADRS = Path("docs") / "adr"

HEAD_RE = re.compile(r"^(#{2,3}) (\d+[a-z]*)\. (.*)$")
FILE_HEAD_RE = re.compile(r"^## (\d+[a-z]*)\. (.*)$")
TOC_ROW_RE = re.compile(r"^\| \d+[a-z]* \| \[")
TOC_ENTRY_RE = re.compile(r"^\| (\d+[a-z]*) \| \[[^\]]*\]\(architecture/([^)]*)\) \|")
REF_RE = re.compile(r"ARCHITECTURE(?:\.md)?(?:[,:]? ?(?:—|раздел[а-я]*|section|§)?)? ?(\d{1,2}[a-z]*)\b")
TOPIC_PREFIX_RE = re.compile(r"(?:Core|R\d|U\d|N\d|I\d|G\d|E\d|Фаза|Итерация|Фиксы|Правки)")
SAFE_NAME_RE = re.compile(r"[A-Za-z0-9._-]+\.md")
LINK_RE = re.compile(r"\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)")
CODE_SPAN_RE = re.compile(r"`([^`\n]+)`")
JAVA_NAME_RE = re.compile(r"(?<!\w)(Ai\w+\.java)(?!\w)")
WORD_RE = re.compile(r"\w+")

TOC_BEGIN = "<!-- dev-docs:toc begin -->"
TOC_END = "<!-- dev-docs:toc end -->"
TOC_TITLE = "## Оглавление"
TOC_HEAD = [
    "Разделы архитектуры лежат по одному в `docs/architecture/<номер>-<тема>.md`; номер — тот же, что в ссылках «ARCHITECTURE 18zzh»",
    "из `CLAUDE.md` и кода. Новый раздел — новым файлом, строку сюда добавит `split`. Раздел, дописанный сюда по-старому, выносит в файл",
    "`python tools/dev_docs_test/dev_docs.py split` — он же пересобирает это оглавление и указатель модулей `docs/dev/module-index.md`.",
    "Проверка — `python tools/dev_docs_test/dev_docs.py check`. Таблицу руками не править.",
    "",
    "| Раздел | Файл | Заголовок |",
    "|---|---|---|",
]
INDEX_HEAD = [
    "# Указатель модулей",
    "",
    "Собирает `python tools/dev_docs_test/dev_docs.py index` (и `split`) — руками не править; актуальность проверяет `dev_docs.py check`.",
    "Строка — файл модуля `src/aibots`: о чём он (из его заголовочного комментария), в каких разделах архитектуры назван (от новых к старым;",
    "раздел `18zzh` — файл `docs/architecture/18zzh-*.md`, оглавление — `docs/ARCHITECTURE.md`), в каких ADR (`docs/adr`) и харнессах",
    "(`tools/<имя>_test`). Правила файла — `CLAUDE.md`, раздел 2 п. 3 (поиск по имени файла).",
]
SLUG_WORDS = 4
SLUG_CHARS = 40
PURPOSE_CHARS = 160
HARNESS_EXTS = (".java", ".ps1", ".py", ".js")
WALK_SKIP = {"build", "build_check", "out", "work", "log", "logs", "__pycache__", "node_modules"}
PATH_PREFIXES = ("docs/", "src/", "tools/", "setup/", "kb/", "llm/")

# Same header-comment rules as tools/litany/module_map.py (clean / purpose).
LICENSE_MARKERS = ("GNU General Public License", "This file is part of the L2J Mobius project")
PROJECT_TAG = "L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude."
TYPE_RE = re.compile(r"^(?:public\s+|final\s+|abstract\s+)*(?:class|interface|enum|record)\s+\w+", re.M)
BLOCK_RE = re.compile(r"/\*.*?\*/", re.S)

TRANSLIT = {
    "а": "a", "б": "b", "в": "v", "г": "g", "д": "d", "е": "e", "ё": "e", "ж": "zh", "з": "z", "и": "i", "й": "j",
    "к": "k", "л": "l", "м": "m", "н": "n", "о": "o", "п": "p", "р": "r", "с": "s", "т": "t", "у": "u", "ф": "f",
    "х": "h", "ц": "c", "ч": "ch", "ш": "sh", "щ": "sch", "ъ": "", "ы": "y", "ь": "", "э": "e", "ю": "yu", "я": "ya",
}


# ---------------------------------------------------------------- text files

def decode(data: bytes, strict: bool) -> list[str]:
    text = data.decode("utf-8", errors="strict" if strict else "replace")
    if text.startswith("\ufeff"):
        text = text[1:]
    lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    if lines and lines[-1] == "":
        lines.pop()
    return lines


def read_lines(path: Path, strict: bool = True) -> list[str]:
    return decode(path.read_bytes(), strict)


def strip_trailing(lines: list[str]) -> list[str]:
    lines = list(lines)
    while lines and not lines[-1].strip():
        lines.pop()
    return lines


def render(lines: list[str]) -> bytes:
    return ("\r\n".join(strip_trailing(lines)) + "\r\n").encode("utf-8")


def write_lines(path: Path, lines: list[str]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(render(lines))


def rel(root: Path, path: Path) -> str:
    try:
        return path.relative_to(root).as_posix()
    except ValueError:
        return path.as_posix()


# ---------------------------------------------------------------- sections

def section_head(line: str):
    """A section heading: level 2 always, level 3 only with a lettered number (18zzw inside 18zzv)."""
    m = HEAD_RE.match(line)
    if not m:
        return None
    if len(m.group(1)) == 3 and not re.search(r"[a-z]", m.group(2)):
        return None
    return m


def is_stop(line: str) -> bool:
    return line.strip() in (TOC_BEGIN, TOC_END) or line.rstrip() == TOC_TITLE


def pad(num: str) -> str:
    m = re.match(r"(\d+)(.*)", num)
    return m.group(1).zfill(2) + m.group(2)


def slug(title: str) -> str:
    text = re.sub(r"`[^`]*`", "", title)
    previous = None
    while previous != text:
        previous, text = text, re.sub(r"\([^()]*\)", "", text)
    if ":" in text:
        before, after = text.split(":", 1)
        if TOPIC_PREFIX_RE.match(before.strip()):
            text = after
        elif len(re.findall(r"[^\W_]+", before)) < 2:  # "Спутники: силы по слову" - one word says too little
            text = before + " " + after
        else:
            text = before
    text = text.replace("«", " ").replace("»", " ")  # quotes are dropped, not cut at: «Живой сервер» — ... keeps its words
    head = re.split(r"[—–]", text, maxsplit=1)[0]
    if re.search(r"[^\W_]", head):
        text = head
    words = []
    for word in re.findall(r"[^\W_]+", text):
        word = re.sub(r"[^a-z0-9]", "", "".join(TRANSLIT.get(ch, ch) for ch in word.lower()))
        if word:
            words.append(word)
        if len(words) == SLUG_WORDS:
            break
    out = ""
    for word in words:
        candidate = word if not out else out + "-" + word
        if len(candidate) > SLUG_CHARS:
            break
        out = candidate
    if not out and words:
        out = words[0][:SLUG_CHARS]
    return out or "section"


def heading_text(line: str) -> str:
    return re.sub(r"^#+ ", "", line)


def file_lines_of(block: list[str]) -> list[str]:
    m = section_head(block[0])
    return [f"## {m.group(2)}. {m.group(3)}"] + strip_trailing(block[1:])


def lossless(block: list[str], file_lines: list[str]) -> bool:
    """The section file keeps every line of the block: same heading (any level), same body, trailing blanks aside."""
    if not block or not file_lines:
        return False
    if heading_text(block[0]) != heading_text(file_lines[0]):
        return False
    return strip_trailing(block[1:]) == strip_trailing(file_lines[1:])


class Block:
    def __init__(self, start: int, lines: list[str]):
        m = section_head(lines[0])
        self.start = start
        self.lines = lines
        self.num = m.group(2)
        self.title = m.group(3)


def parse_arch(lines: list[str]):
    """Blocks from a section heading to the next one, a toc marker or the toc title; the rest stays in the file."""
    blocks = []
    rest = []
    i = 0
    while i < len(lines):
        if not section_head(lines[i]):
            rest.append(i)
            i += 1
            continue
        j = i + 1
        while j < len(lines) and not section_head(lines[j]) and not is_stop(lines[j]):
            j += 1
        blocks.append(Block(i, lines[i:j]))
        i = j
    return blocks, rest


class SectionFile:
    def __init__(self, path: Path, lines: list[str], num: str, title: str):
        self.path = path
        self.name = path.name
        self.lines = lines
        self.num = num
        self.title = title


def load_sections(root: Path, strict: bool = True):
    files = {}
    errors = []
    folder = root / SECTIONS
    if not folder.is_dir():
        return files, errors
    for path in sorted(folder.glob("*.md")):
        try:
            lines = read_lines(path, strict)
        except UnicodeDecodeError as e:
            errors.append(f"{rel(root, path)}: не UTF-8 ({e})")
            continue
        m = FILE_HEAD_RE.match(lines[0]) if lines else None
        if not m:
            errors.append(f"{rel(root, path)}: первая строка — не заголовок раздела «## <номер>. <заголовок>»")
            continue
        if m.group(1) in files:
            errors.append(f"раздел {m.group(1)} в двух файлах: {files[m.group(1)].name} и {path.name} — свести руками")
            continue
        files[m.group(1)] = SectionFile(path, lines, m.group(1), m.group(2))
    return files, errors


def find_markers(lines: list[str]):
    """(begin, end) of the toc markers, None when there are none, or an error text."""
    begins = [i for i, line in enumerate(lines) if line.strip() == TOC_BEGIN]
    ends = [i for i, line in enumerate(lines) if line.strip() == TOC_END]
    if not begins and not ends:
        return None
    if len(begins) != 1 or len(ends) != 1 or begins[0] > ends[0]:
        return f"маркеры оглавления: begin {len(begins)}, end {len(ends)} — нужно по одному, begin выше end; поправить руками"
    return begins[0], ends[0]


def toc_rows(lines: list[str], markers) -> list[tuple[str, str]]:
    if not isinstance(markers, tuple):
        return []
    rows = []
    for line in lines[markers[0] + 1:markers[1]]:
        m = TOC_ENTRY_RE.match(line)
        if m:
            rows.append((m.group(1), m.group(2)))
    return rows


def toc_line(num: str, name: str, title: str) -> str:
    escaped = title.replace("|", "\\|")
    return f"| {num} | [{name}](architecture/{name}) | {escaped} |"


class Plan:
    def __init__(self):
        self.errors = []
        self.notes = []
        self.blocks = []
        self.new_files = []  # (name, block, file lines)
        self.dups = []
        self.before = 0
        self.final = {}  # num -> (name, title)
        self.order = []
        self.toc = []
        self.arch_old = None
        self.arch_new = []


def plan_split(root: Path) -> Plan:
    plan = Plan()
    arch = root / ARCH
    if not arch.is_file():
        plan.errors.append(f"нет {ARCH.as_posix()}")
        return plan
    try:
        plan.arch_old = arch.read_bytes()
        lines = decode(plan.arch_old, True)
    except UnicodeDecodeError as e:
        plan.errors.append(f"{ARCH.as_posix()}: не UTF-8 ({e})")
        return plan
    blocks, rest = parse_arch(lines)
    plan.blocks = blocks
    if sum(len(b.lines) for b in blocks) + len(rest) != len(lines):
        plan.errors.append("разбиение ARCHITECTURE.md на разделы теряет строки — сообщить разработчику скрипта")
        return plan
    files, errors = load_sections(root)
    plan.errors += errors
    plan.before = len(files)
    rest_lines = [lines[i] for i in rest]
    markers = find_markers(rest_lines)
    if isinstance(markers, str):
        plan.errors.append(markers)
    rows = toc_rows(rest_lines, markers)

    seen = {}
    for block in blocks:
        where = f"строка {block.start + 1} {ARCH.as_posix()}"
        if block.num in seen:
            plan.errors.append(f"раздел {block.num} дважды в ARCHITECTURE.md (строки {seen[block.num] + 1} и {block.start + 1}) — свести руками")
            continue
        seen[block.num] = block.start
        if any(TOC_ROW_RE.match(line) for line in block.lines):
            plan.errors.append(f"раздел {block.num} ({where}) вписан посреди таблицы оглавления — перенести его ниже маркера `{TOC_END}`")
            continue
        future = file_lines_of(block.lines)
        if not lossless(block.lines, future):
            plan.errors.append(f"раздел {block.num} ({where}): текст файла не совпал бы с текстом раздела — сообщить разработчику скрипта")
            continue
        if block.num in files:
            existing = files[block.num]
            if lossless(block.lines, existing.lines):
                plan.dups.append(block.num)
            else:
                path = rel(root, existing.path)
                plan.errors.append(
                    f"раздел {block.num} есть и в ARCHITECTURE.md ({where}), и в {path}, тексты разные — свести руками "
                    f"(сравнить: вынести раздел во временный файл и `git diff --no-index <файл> {path}`)")
            continue
        plan.new_files.append([None, block, future])
    if plan.errors:
        return plan

    taken = {f.name: num for num, f in files.items()}
    row_name = {num: name for num, name in rows if SAFE_NAME_RE.fullmatch(name)}
    for item in plan.new_files:
        block = item[1]
        base = row_name.get(block.num) or f"{pad(block.num)}-{slug(block.title)}.md"
        name = base
        k = 2
        while name in taken and taken[name] != block.num:
            name = f"{base[:-3]}-{k}.md"
            k += 1
        taken[name] = block.num
        item[0] = name

    final = {num: (f.name, f.title) for num, f in files.items()}
    for name, block, _ in plan.new_files:
        final[block.num] = (name, block.title)
    plan.final = final
    order = []
    for num, name in rows:
        if num not in final:
            plan.notes.append(f"строка оглавления {num} выброшена: файла architecture/{name} нет")
            continue
        if num in order:
            continue
        if final[num][0] != name:
            plan.notes.append(f"строка оглавления {num}: файл теперь architecture/{final[num][0]}")
        order.append(num)
    for block in blocks:
        if block.num not in order:
            order.append(block.num)
    for num in sorted((n for n in final if n not in order), key=lambda n: final[n][0]):
        order.append(num)
    plan.order = order
    plan.toc = TOC_HEAD + [toc_line(num, *final[num]) for num in order]

    if markers is None:
        plan.arch_new = strip_trailing(rest_lines) + ["", TOC_TITLE, "", TOC_BEGIN] + plan.toc + [TOC_END]
    else:
        plan.arch_new = rest_lines[:markers[0] + 1] + plan.toc + rest_lines[markers[1]:]
    return plan


def split(root: Path, log=print) -> int:
    plan = plan_split(root)
    for note in plan.notes:
        log(note)
    if plan.errors:
        for error in plan.errors:
            log(f"ОТКАЗ: {error}")
        log("split: ничего не записано")
        return 1
    arch = root / ARCH
    files = [(root / SECTIONS / name, render(future)) for name, _, future in plan.new_files]
    blocks = {root / SECTIONS / name: block for name, block, _ in plan.new_files}
    if render(plan.arch_new) != plan.arch_old:
        files.append((arch, render(plan.arch_new)))

    def verify(path: Path, data: bytes):
        # the old check after the write: a section file holds its section, ARCHITECTURE.md the planned lines
        if path in blocks and not lossless(blocks[path].lines, read_lines(path)):
            return f"{rel(root, path)} после записи не совпал с разделом {blocks[path].num}"
        if path == arch and read_lines(arch) != strip_trailing(plan.arch_new):
            return f"{ARCH.as_posix()} после записи не совпал с задуманным"
        return None

    if files and not status_archive.write_batch(root, files, log, verify):
        log("split: всё возвращено как было")
        return 1
    log(f"split: вынесено разделов {len(plan.new_files)}, убрано дублей уже вынесенных {len(plan.dups)}, "
        f"файлов разделов было {plan.before}, стало {len(plan.final)}; оглавление — {ARCH.as_posix()}")
    return index(root, log)


# ---------------------------------------------------------------- module index

def clean(block: str) -> str:
    lines = [re.sub(r"^\s*\*+\s?", "", line) for line in block.strip()[2:-2].splitlines()]
    return re.sub(r"\s+", " ", " ".join(line.strip() for line in lines if line.strip()))


def purpose(text: str) -> str:
    declared = TYPE_RE.search(text)
    head = text[: declared.start()] if declared else text[:4000]
    blocks = [clean(block) for block in BLOCK_RE.findall(head)]
    blocks = [b.replace(PROJECT_TAG, "").strip() for b in blocks if not any(m in b for m in LICENSE_MARKERS)]
    joined = re.sub(r"\s+", " ", " ".join(b for b in blocks if b)).strip()
    if not joined:
        return "—"
    if len(joined) > PURPOSE_CHARS:
        cut = joined[:PURPOSE_CHARS - 1]
        if joined[PURPOSE_CHARS - 1] != " " and " " in cut:
            cut = cut.rsplit(" ", 1)[0]
        joined = cut.rstrip() + "…"
    return joined.replace("|", "\\|").replace("<", "&lt;")


def words_of(path: Path) -> set[str]:
    return set(WORD_RE.findall(path.read_bytes().decode("utf-8", errors="replace")))


def harness_files(root: Path) -> list[tuple[str, Path]]:
    names = []
    try:
        # Tracked and new (not ignored) files alike: a harness written this session counts before its first commit.
        done = subprocess.run(["git", "-C", str(root), "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", "tools"],
                              capture_output=True, timeout=120)
        if done.returncode == 0:
            names = [n for n in done.stdout.decode("utf-8", errors="replace").split("\0") if n]
    except (OSError, subprocess.SubprocessError):
        names = []
    if not names:
        tools = root / "tools"
        if tools.is_dir():
            for top in sorted(tools.iterdir()):
                if not top.is_dir():
                    continue
                for here, dirs, found in os.walk(top):
                    dirs[:] = sorted(d for d in dirs if d not in WALK_SKIP)
                    for name in sorted(found):
                        names.append(rel(root, Path(here) / name))
    result = []
    for name in names:
        parts = name.replace("\\", "/").split("/")
        if len(parts) < 3 or parts[0] != "tools" or not parts[1].endswith("_test") or parts[1] == SELF_DIR:
            continue
        if not name.endswith(HARNESS_EXTS):
            continue
        path = root / name
        if path.is_file():
            result.append((parts[1], path))
    return result


def toc_order_now(root: Path, files: dict) -> list[str]:
    """Section numbers in the order of the current table of contents, files missing from it by name."""
    order = []
    arch = root / ARCH
    if arch.is_file():
        lines = read_lines(arch, strict=False)
        for num, _ in toc_rows(lines, find_markers(lines)):
            if num in files and num not in order:
                order.append(num)
    order += sorted((n for n in files if n not in order), key=lambda n: files[n].name)
    return order


def render_index(root: Path):
    module = root / MODULE
    if not module.is_dir():
        return None
    mods = sorted(module.glob("*.java"), key=lambda p: p.name.lower())
    files, _ = load_sections(root, strict=False)
    newest_first = list(reversed(toc_order_now(root, files)))
    section_words = {num: set(WORD_RE.findall("\n".join(files[num].lines))) for num in newest_first}
    adrs = []
    if (root / ADRS).is_dir():
        for path in (root / ADRS).glob("ADR-*.md"):
            m = re.match(r"ADR-(\d{4})-", path.name)
            if m:
                adrs.append((m.group(1), words_of(path)))
    adrs.sort(key=lambda a: a[0], reverse=True)
    harness_words = {}
    for harness, path in harness_files(root):
        harness_words.setdefault(harness, set()).update(words_of(path))
    out = INDEX_HEAD + ["", f"Файлов модуля: {len(mods)}.", "",
        "| Файл | О чём | Разделы архитектуры | ADR | Харнессы |", "|---|---|---|---|---|"]
    for path in mods:
        name = path.stem
        about = purpose(path.read_bytes().decode("utf-8", errors="replace"))
        secs = ", ".join(num for num in newest_first if name in section_words[num]) or "—"
        adr = ", ".join(num for num, words in adrs if name in words) or "—"
        harn = ", ".join(h for h in sorted(harness_words) if name in harness_words[h]) or "—"
        out.append(f"| [{path.name}](../../src/aibots/{path.name}) | {about} | {secs} | {adr} | {harn} |")
    return out


def index(root: Path, log=print) -> int:
    lines = render_index(root)
    if lines is None:
        log(f"index: нет папки {MODULE.as_posix()}")
        return 1
    target = root / INDEX
    count = sum(1 for line in lines if line.startswith("| ["))
    if target.is_file() and read_lines(target, strict=False) == lines:
        log(f"index: {INDEX.as_posix()} актуален ({count} файлов модуля)")
        return 0
    if not status_archive.write_batch(root, [(target, render(lines))], log):
        return 1
    log(f"index: записан {INDEX.as_posix()} ({count} файлов модуля)")
    return 0


# ---------------------------------------------------------------- check

def reference_files(root: Path) -> list[Path]:
    paths = [root / "CLAUDE.md", root / "README.md"]
    docs = root / "docs"
    if docs.is_dir():
        for path in sorted(docs.rglob("*.md")):
            inside = rel(root, path)
            if inside.startswith(SECTIONS.as_posix() + "/") or inside == INDEX.as_posix():
                continue
            paths.append(path)
    for folder, pattern in ((MODULE, "*.java"), (Path("kb") / "tools", "*.py"), (Path("setup"), "*.ps1")):
        if (root / folder).is_dir():
            paths += sorted((root / folder).glob(pattern))
    return [p for p in paths if p.is_file()]


def check(root: Path, log=print) -> int:
    fails = []
    total = [0]

    def verdict(ok: bool, message: str) -> None:
        total[0] += 1
        if not ok:
            fails.append(message)
            log(f"FAIL: {message}")

    arch = root / ARCH
    arch_lines = read_lines(arch, strict=False) if arch.is_file() else None
    blocks = []
    # 1. No section left in ARCHITECTURE.md.
    if arch_lines is None:
        verdict(False, f"нет {ARCH.as_posix()} — вернуть файл (оглавление) из git")
    else:
        blocks, _ = parse_arch(arch_lines)
        nums = [b.num for b in blocks]
        shown = ", ".join(nums[:12]) + (", …" if len(nums) > 12 else "")
        verdict(not blocks, f"в {ARCH.as_posix()} не вынесено разделов: {len(nums)} ({shown}) — run split")
    # 2. Toc markers and toc content.
    if arch_lines is not None:
        markers = find_markers(arch_lines)
        verdict(isinstance(markers, tuple), (markers if isinstance(markers, str) else
            f"в {ARCH.as_posix()} нет маркеров оглавления {TOC_BEGIN} / {TOC_END}") + " — run split")
        plan = plan_split(root)
        if plan.errors:
            verdict(False, f"оглавление: split откажет — {plan.errors[0]}")
        elif isinstance(markers, tuple):
            verdict(arch_lines[markers[0] + 1:markers[1]] == plan.toc, "оглавление устарело (stale) — run split")
        else:
            verdict(False, "оглавления нет — run split")
    # 3. One section per file.
    folder = root / SECTIONS
    file_nums = set()
    if not folder.is_dir():
        verdict(False, f"нет папки {SECTIONS.as_posix()} — run split")
    else:
        owner = {}
        for path in sorted(folder.glob("*.md")):
            where = rel(root, path)
            lines = read_lines(path, strict=False)
            m = FILE_HEAD_RE.match(lines[0]) if lines else None
            verdict(bool(m), f"{where}: первая строка — не заголовок раздела «## <номер>. <заголовок>» — поправить руками")
            if not m:
                continue
            num = m.group(1)
            file_nums.add(num)
            verdict(num not in owner, f"{where}: раздел {num} уже в {owner.get(num)} — свести руками")
            owner.setdefault(num, path.name)
            verdict(path.name.startswith(pad(num) + "-"), f"{where}: имя файла не начинается с «{pad(num)}-» — переименовать и run split")
            second = [i + 2 for i, line in enumerate(lines[1:]) if section_head(line)]
            verdict(not second, f"{where}: два раздела в одном файле (второй заголовок раздела — строка {second[0] if second else 0}) "
                "— вынести второй в свой файл руками")
    # 4. Module index.
    fresh = render_index(root)
    target = root / INDEX
    if fresh is None:
        verdict(False, f"нет папки {MODULE.as_posix()} — указатель не из чего строить")
    else:
        verdict(target.is_file() and read_lines(target, strict=False) == fresh, f"{INDEX.as_posix()} устарел или его нет (stale) — run index")
    # 5. Section references.
    known = file_nums | {b.num for b in blocks}
    refs = 0
    for path in reference_files(root):
        lines = read_lines(path, strict=False)
        if path == arch:
            markers = find_markers(lines)
            if isinstance(markers, tuple):
                lines = lines[:markers[0]] + [""] * (markers[1] - markers[0]) + lines[markers[1]:]
        for number, line in enumerate(lines, 1):
            for m in REF_RE.finditer(line):
                refs += 1
                num = m.group(1)
                verdict(num in known, f"{rel(root, path)}:{number}: ссылка на раздел {num} — такого раздела нет "
                    f"(docs/architecture/{pad(num)}-*.md); поправить ссылку или добавить раздел")
    log(f"check: ссылок на разделы проверено {refs}")
    # 6. Links and paths of docs/dev.
    dev = root / DEV
    if dev.is_dir():
        for path in sorted(dev.glob("*.md")):
            if path.name == INDEX.name:
                continue
            where = rel(root, path)
            text = "\n".join(read_lines(path, strict=False))
            for m in LINK_RE.finditer(text):
                target_ref = m.group(1)
                if target_ref.startswith("#") or re.match(r"[A-Za-z][A-Za-z0-9+.-]*:", target_ref):
                    continue
                target_ref = target_ref.split("#", 1)[0]
                if not target_ref:
                    continue
                verdict((path.parent / unquote(target_ref)).exists(), f"{where}: ссылка ({m.group(1)}) — файла нет")
            for m in CODE_SPAN_RE.finditer(text):
                token = m.group(1).strip().split()
                token = token[0].replace("\\", "/") if token else ""
                if not token.startswith(PATH_PREFIXES) or any(c in token for c in "*<>"):
                    continue
                found = root / token.rstrip("/")
                verdict(found.is_dir() if token.endswith("/") else found.exists(), f"{where}: путь `{m.group(1)}` — его нет")
            for m in JAVA_NAME_RE.finditer(text):
                verdict((root / MODULE / m.group(1)).is_file(), f"{where}: {m.group(1)} — нет в {MODULE.as_posix()}")
    # 7. Archive of STATUS.md (docs/status), when there is one.
    status_archive.check(root, verdict, log)
    # 8. Numbers of ADRs and sections, when there is docs/adr.
    doc_numbers.check(root, verdict, log)
    # 9. Change journal: one pull request - one file, when there is docs/changes.
    change_files.check(root, verdict, log)
    if fails:
        log(f"DEV DOCS CHECK FAILED ({len(fails)} of {total[0]})")
        return 1
    log(f"DEV DOCS CHECK ALL OK ({total[0]})")
    return 0


# ---------------------------------------------------------------- selftest

FIXTURE_ARCH = [
    "# ARCHITECTURE — test tree",
    "",
    "Intro text of the file.",
    "",
    "---",
    "",
    "## 1. Принципы",
    "",
    "Bot = Player.",
    "",
    "## 2. Структура папок",
    "",
    "AiFoo lives here (`src/aibots/AiFoo.java`).",
    "",
    "## 18a. R4-fix: две модели, приоритет игрока (2026-10-30)",
    "",
    "AiFooBar talks | pipes.",
    "",
    "### 18f-b. Новое поколение (N1b, 2026-11-06)",
    "",
    "Still inside 18a.",
    "",
    "### Core 04.12b: вспышка вместо эффекта меча",
    "",
    "Still inside 18a too.",
    "",
    "## 10b. Внешняя база l2db.ru (R5-K, 2026-10-30)",
    "",
    "External base.",
    "",
    "### 18zzw. Итерация А по шести пунктам 14.12: `//aibot dynamic`, баг No Grade, заточка",
    "",
    "Iteration A uses AiFoo.",
    "",
    "",
]
FIXTURE_NAMES = {
    "1": "01-principy.md",
    "2": "02-struktura-papok.md",
    "18a": "18a-dve-modeli-prioritet-igroka.md",
    "10b": "10b-vneshnyaya-baza-l2db-ru.md",
    "18zzw": "18zzw-bag-no-grade-zatochka.md",
}
FIXTURE_FILES = {
    "src/aibots/AiFoo.java": "/*\n * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.\n * Foo logic: does foo | and <bar>.\n * Logic file.\n */\npackage x;\n\npublic class AiFoo\n{\n}\n",
    "src/aibots/AiFooBar.java": "/*\n * This file is part of the L2J Mobius project.\n */\n/*\n * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.\n"
        + " * " + " ".join(["word"] * 30) + " tail-end-of-a-long-line\n */\npackage x;\n\npublic class AiFooBar\n{\n}\n",
    "docs/adr/ADR-0001-x.md": "# ADR-0001\n\nAiFooBar decided.\n",
    "docs/adr/ADR-0002-y.md": "# ADR-0002\n\nAiFoo and AiFooBar.\n",
    "tools/foo_test/FooTest.java": "class FooTest { /* AiFoo */ }\n",
    "tools/foo_test/notes.txt": "AiFooBar\n",
    "tools/foo_test/build/Gen.java": "class Gen { /* AiFooBar */ }\n",
    "tools/bar_test/run.ps1": "# AiFooBar\n",
    f"tools/{SELF_DIR}/x.py": "# AiFoo\n",
    "CLAUDE.md": "# CLAUDE\n\nSee ARCHITECTURE 18a, ARCHITECTURE.md раздел 2 and ARCHITECTURE 18zzw.\n",
    "docs/dev/README.md": "# Dev\n\n[Architecture](../ARCHITECTURE.md), [index](module-index.md#top), [web](https://example.com), [here](#here).\n\n"
        "Paths: `src/aibots/AiFoo.java`, `tools/foo_test/`, `docs/architecture/`, `tools\\foo_test\\FooTest.java`, `tools/*_test`, "
        "`tools/foo_test/run.ps1 -Mode build` is not checked twice.\nModule AiFooBar.java.\n",
}


def write_raw(root: Path, name: str, text: str) -> None:
    path = root / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(text.replace("\n", "\r\n").encode("utf-8"))


def make_fixture(root: Path) -> None:
    write_raw(root, ARCH.as_posix(), "\n".join(FIXTURE_ARCH) + "\n")
    for name, text in FIXTURE_FILES.items():
        write_raw(root, name, text)
    # run.ps1 above is mentioned in a code span with arguments: only its first word is a path
    write_raw(root, "tools/foo_test/run.ps1", "# runner\n")


def snapshot(root: Path) -> dict:
    return {rel(root, p): p.read_bytes() for p in sorted(root.rglob("*")) if p.is_file()}


def append(root: Path, name: str, text: str) -> None:
    path = root / name
    path.write_bytes(path.read_bytes() + text.replace("\n", "\r\n").encode("utf-8"))


def selftest() -> int:
    results = []

    def ck(name: str, ok: bool) -> None:
        results.append((name, bool(ok)))
        if not ok:
            print(f"FAIL: {name}")

    def run(fn, root):
        out = []
        code = fn(root, out.append)
        return code, out

    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        pristine = tmp / "pristine"
        make_fixture(pristine)
        base = tmp / "base"
        shutil.copytree(pristine, base)

        code, out = run(check, base)
        ck("check before split fails", code == 1 and any("не вынесено разделов: 5" in line for line in out))
        code, out = run(split, base)
        ck("split ok", code == 0)
        ck("split reports 5 moved", any("вынесено разделов 5" in line for line in out))
        folder = base / SECTIONS
        ck("section file names", sorted(p.name for p in folder.glob("*.md")) == sorted(FIXTURE_NAMES.values()))
        first = {num: read_lines(folder / name)[0] for num, name in FIXTURE_NAMES.items() if (folder / name).is_file()}
        ck("18zzw heading level 2", first.get("18zzw", "").startswith("## 18zzw. Итерация А"))
        body18a = read_lines(folder / FIXTURE_NAMES["18a"]) if (folder / FIXTURE_NAMES["18a"]).is_file() else []
        ck("18f-b and Core stay inside 18a", "### 18f-b. Новое поколение (N1b, 2026-11-06)" in body18a
            and "### Core 04.12b: вспышка вместо эффекта меча" in body18a and body18a[-1] == "Still inside 18a too.")
        arch_now = read_lines(base / ARCH)
        ck("intro kept", arch_now[:5] == FIXTURE_ARCH[:5] and arch_now[5:9] == ["", TOC_TITLE, "", TOC_BEGIN])
        toc = arch_now[arch_now.index(TOC_BEGIN) + 1:arch_now.index(TOC_END)] if TOC_END in arch_now else []
        ck("toc head text", toc[:7] == TOC_HEAD)
        ck("toc order as in file", [r[0] for r in toc_rows(arch_now, find_markers(arch_now))] == ["1", "2", "18a", "10b", "18zzw"])
        ck("toc row escapes pipe-free title", toc_line("1", "01-principy.md", "a|b") == "| 1 | [01-principy.md](architecture/01-principy.md) | a\\|b |")
        ck("toc row 1", "| 1 | [01-principy.md](architecture/01-principy.md) | Принципы |" in toc)
        crlf = True
        for path in [base / ARCH, base / INDEX] + sorted(folder.glob("*.md")):
            data = path.read_bytes()
            crlf &= data.count(b"\n") == data.count(b"\r\n") and data.endswith(b"\r\n") and not data.endswith(b"\r\n\r\n")
            crlf &= not data.startswith(b"\xef\xbb\xbf")
        ck("CRLF, no BOM, one final line end", crlf)
        fixture_blocks, fixture_rest = parse_arch(FIXTURE_ARCH)
        moved = sum(len(read_lines(p)) for p in folder.glob("*.md"))
        ck("blocks are a partition of the file", sum(len(b.lines) for b in fixture_blocks) + len(fixture_rest) == len(FIXTURE_ARCH))
        ck("no line lost", moved == sum(len(strip_trailing(b.lines)) for b in fixture_blocks)
            and all(lossless(b.lines, read_lines(folder / FIXTURE_NAMES[b.num])) for b in fixture_blocks))
        idx = read_lines(base / INDEX) if (base / INDEX).is_file() else []
        row_foo = next((line for line in idx if line.startswith("| [AiFoo.java]")), "")
        row_bar = next((line for line in idx if line.startswith("| [AiFooBar.java]")), "")
        ck("index count line", "Файлов модуля: 2." in idx)
        ck("index AiFoo row", row_foo == "| [AiFoo.java](../../src/aibots/AiFoo.java) | Foo logic: does foo \\| and &lt;bar>. Logic file. | 18zzw, 2 | 0002 | foo_test |")
        ck("AiFoo not found inside AiFooBar", row_bar.endswith("| 18a | 0002, 0001 | bar_test |"))
        about = row_bar.split(" | ")[1] if row_bar else ""
        ck("purpose cut to 160 with ellipsis", about.endswith("…") and len(about) <= PURPOSE_CHARS and "Mobius" not in about)
        code, out = run(check, base)
        ck("check after split ok", code == 0 and out[-1].startswith("DEV DOCS CHECK ALL OK"))
        ck("check counted 3 references", any("ссылок на разделы проверено 3" in line for line in out))
        before = snapshot(base)
        code, _ = run(split, base)
        ck("second split no change", code == 0 and snapshot(base) == before)
        code, _ = run(index, base)
        ck("second index no change", code == 0 and snapshot(base) == before)

        def case(name: str) -> Path:
            path = tmp / name
            shutil.copytree(base, path)
            return path

        # (a) a section appended to ARCHITECTURE.md the old way
        root = case("a")
        append(root, ARCH.as_posix(), "\n## 20. Новая тема «важное»\n\nNew text with AiFoo.\n")
        code, out = run(check, root)
        ck("(a) check catches a section in ARCHITECTURE.md", code == 1 and any("не вынесено разделов: 1 (20)" in line for line in out))
        code, _ = run(split, root)
        ck("(a) split moves it", code == 0 and (root / SECTIONS / "20-novaya-tema-vazhnoe.md").is_file())
        arch_a = read_lines(root / ARCH)
        ck("(a) new row last", toc_rows(arch_a, find_markers(arch_a))[-1] == ("20", "20-novaya-tema-vazhnoe.md"))
        ck("(a) index updated", any(line.startswith("| [AiFoo.java]") and "| 20, 18zzw, 2 |" in line for line in read_lines(root / INDEX)))
        ck("(a) check ok", run(check, root)[0] == 0)

        # (b) same number, different text
        root = case("b")
        append(root, ARCH.as_posix(), "\n## 18a. R4-fix: другой текст\n\nother\n")
        before = snapshot(root)
        code, out = run(split, root)
        ck("(b) split refuses", code == 1 and any("свести руками" in line and "git diff --no-index" in line for line in out))
        ck("(b) nothing written", snapshot(root) == before)

        # (c) same number, same text (heading level 3 here) - just removed
        root = case("c")
        same = read_lines(root / SECTIONS / FIXTURE_NAMES["18a"])
        append(root, ARCH.as_posix(), "\n" + "\n".join(["#" + same[0]] + same[1:]) + "\n\n")
        code, _ = run(split, root)
        ck("(c) duplicate removed, tree as before", code == 0 and snapshot(root) == snapshot(base))

        # (d) a toc row deleted by hand
        root = case("d")
        lines = read_lines(root / ARCH)
        lines = [line for line in lines if not line.startswith("| 2 | ")]
        write_lines(root / ARCH, lines)
        code, out = run(check, root)
        ck("(d) check catches a lost row", code == 1 and any("оглавление устарело" in line for line in out))
        code, _ = run(split, root)
        arch_d = read_lines(root / ARCH)
        ck("(d) split restores the row", code == 0 and ("2", FIXTURE_NAMES["2"]) in toc_rows(arch_d, find_markers(arch_d)))
        ck("(d) check ok", run(check, root)[0] == 0)

        # (e) a reference to an unknown section
        root = case("e")
        append(root, "CLAUDE.md", "Also ARCHITECTURE 99z.\n")
        code, out = run(check, root)
        ck("(e) unknown reference caught", code == 1 and any("раздел 99z" in line and "CLAUDE.md:4" in line for line in out))

        # (f) a new module file
        root = case("f")
        write_raw(root, "src/aibots/AiNew.java", "/*\n * New file.\n */\npublic class AiNew\n{\n}\n")
        code, out = run(check, root)
        ck("(f) stale index caught", code == 1 and any("run index" in line for line in out))
        ck("(f) index fixes", run(index, root)[0] == 0 and run(check, root)[0] == 0)

        # (g) a section written into the middle of the toc table
        root = case("g")
        lines = read_lines(root / ARCH)
        at = next(i for i, line in enumerate(lines) if line.startswith("| 1 | "))
        write_lines(root / ARCH, lines[:at + 1] + ["## 20. Посреди таблицы"] + lines[at + 1:])
        before = snapshot(root)
        code, out = run(split, root)
        ck("(g) split refuses", code == 1 and any("посреди таблицы" in line for line in out) and snapshot(root) == before)

        # (h) two sections with one number in ARCHITECTURE.md
        root = tmp / "h"
        shutil.copytree(pristine, root)
        append(root, ARCH.as_posix(), "## 2. Структура папок ещё раз\n\ntext\n")
        before = snapshot(root)
        code, out = run(split, root)
        ck("(h) split refuses a duplicate", code == 1 and any("дважды" in line for line in out))
        ck("(h) nothing written", snapshot(root) == before and not (root / SECTIONS).exists())

        # (i) broken links and paths in docs/dev
        for mark, text, expect in (("i1", "[bad](missing.md)", "(missing.md)"), ("i2", "`docs/nope.md`", "docs/nope.md"),
                ("i3", "AiNope.java", "AiNope.java"), ("i4", "`tools/foo_test/FooTest.java/`", "FooTest.java/")):
            root = case(mark)
            append(root, "docs/dev/README.md", text + "\n")
            code, out = run(check, root)
            ck(f"({mark}) docs/dev broken {expect} caught", code == 1 and any(expect in line for line in out if line.startswith("FAIL")))

        # (l) the file name is taken by another number
        root = case("l")
        append(root, ARCH.as_posix(), "\n## 01. Принципы\n\ncopy\n")
        code, _ = run(split, root)
        taken = root / SECTIONS / "01-principy-2.md"
        ck("(l) suffix -2", code == 0 and taken.is_file() and read_lines(taken)[0] == "## 01. Принципы")
        ck("(l) check ok", run(check, root)[0] == 0)

        # (m) a lost line cannot pass: the comparison and the post-write check
        block = ["### 18zzw. Title", "", "line one", "line two", ""]
        ck("(m) lossless accepts the real file", lossless(block, ["## 18zzw. Title", "", "line one", "line two"]))
        ck("(m) lossless catches a lost line", not lossless(block, ["## 18zzw. Title", "", "line one"]))
        ck("(m) lossless catches a changed line", not lossless(block, ["## 18zzw. Title", "", "line one", "line 2"]))
        ck("(m) lossless catches a changed heading", not lossless(block, ["## 18zzw. Titl", "", "line one", "line two"]))
        root = case("m")
        append(root, ARCH.as_posix(), "\n## 20. Новая тема\n\nfirst\nsecond\n")
        before = snapshot(root)

        def lossy_write(path: Path, data: bytes) -> None:
            if path.parent.name == SECTIONS.name:
                data = data.rstrip(b"\r\n").rsplit(b"\r\n", 1)[0] + b"\r\n"
            status_archive._replace_bytes(path, data)

        result, raised = status_archive.with_writer(lossy_write, lambda: run(split, root))
        code, out = result if result is not None else (None, [])
        ck("(m) post-write check refuses", raised is None and code == 1
            and any("ОШИБКА ЗАПИСИ" in line and "20-novaya-tema.md" in line for line in out))
        ck("(m) tree rolled back", snapshot(root) == before and not status_archive.leftovers(root))

        # (p) a failed or interrupted write of split (6 files: five sections, ARCHITECTURE.md last) puts every file back
        clean = snapshot(pristine)
        for error, modes in ((OSError, status_archive.WRITE_MODES), (KeyboardInterrupt, ("mid", "after"))):
            for mode in modes:
                for n in range(1, 7):
                    root = tmp / f"p_{error.__name__}_{mode}{n}"
                    shutil.copytree(pristine, root)
                    out = []
                    code, raised = status_archive.with_writer(status_archive.broken_writer(n, error, mode), lambda: split(root, out.append))
                    if error is KeyboardInterrupt:
                        came = isinstance(raised, KeyboardInterrupt) and any(line.startswith("ПРЕРВАНО") for line in out)
                    else:
                        came = raised is None and code == 1 and any("ОШИБКА ЗАПИСИ" in line for line in out)
                    ck(f"(p) split {error.__name__} ({mode}) on file {n} - tree as before, no temporary file", came
                        and snapshot(root) == clean and not (root / SECTIONS).exists() and not status_archive.leftovers(root))
        root = case("p_index")
        write_raw(root, "src/aibots/AiNew.java", "/*\n * New file.\n */\npublic class AiNew\n{\n}\n")
        before = snapshot(root)
        code, raised = status_archive.with_writer(status_archive.broken_writer(1, KeyboardInterrupt, "mid"), lambda: run(index, root))
        ck("(p) index Ctrl+C - raised, index as before", isinstance(raised, KeyboardInterrupt) and snapshot(root) == before
            and not status_archive.leftovers(root))

        # (q) harnesses: tracked and new files count, ignored ones do not (git); without git - a skip, not a failure
        git = shutil.which("git")
        if git is None:
            print("SKIP: (q) harness_files with git - no git in PATH")
        else:
            root = tmp / "q"
            for name, text in (("tools/x_test/T.java", "class T {}\n"), ("tools/x_test/build/U.java", "class U {}\n"),
                    ("tools/x_test/gen/V.java", "class V {}\n"), (".gitignore", "build/\ngen/\n")):
                write_raw(root, name, text)
            made = subprocess.run([git, "-C", str(root), "init", "-q"], capture_output=True, timeout=120)
            found = sorted(rel(root, path) for _, path in harness_files(root)) if made.returncode == 0 else None
            ck("(q) an untracked harness file is listed, ignored build/ and gen/ are not", found == ["tools/x_test/T.java"])

        # no ARCHITECTURE.md: a failed check, not an exception
        root = case("n")
        (root / ARCH).unlink()
        code, out = run(check, root)
        ck("(n) check without ARCHITECTURE.md fails cleanly", code == 1 and any("нет docs/ARCHITECTURE.md" in line for line in out))
        ck("(n) split without ARCHITECTURE.md refuses", run(split, root)[0] == 1)

        # (o) a second section written into a section file
        root = case("o")
        append(root, (SECTIONS / FIXTURE_NAMES["2"]).as_posix(), "\n## 19. Another section\n\ntext\n")
        code, out = run(check, root)
        ck("(o) two sections in one file caught", code == 1 and any("два раздела в одном файле" in line for line in out))

        # (r) numbers of ADRs and sections are a part of check
        after = f"{doc_numbers.ADR_LEGACY_LAST + 1:04d}"  # the first number out of the ranges
        for mark, name, text, expect in (("r1", f"docs/adr/ADR-{after}-z.md", f"# ADR-{after}\n", f"номер {after}"),
                ("r2", "docs/adr/ADR-0002-z.md", "# ADR-0002\n", "ADR-0002-y.md и ADR-0002-z.md"),
                ("r3", (SECTIONS / "21-novyj.md").as_posix(), "## 21. Новый\n\ntext\n", "раздел 21 ")):
            root = case(mark)
            write_raw(root, name, text)
            run(split, root)
            code, out = run(check, root)
            fails = [line for line in out if line.startswith("FAIL")]
            ck(f"({mark}) check catches {expect}", code == 1 and len(fails) == 1 and expect in fails[0])

        # (s) the change journal is a part of check
        root = case("s")
        write_raw(root, "docs/changes/notes.md", "# Notes\n")
        code, out = run(check, root)
        fails = [line for line in out if line.startswith("FAIL")]
        ck("(s) check catches a bad name in docs/changes", code == 1 and len(fails) == 1 and "docs/changes/notes.md" in fails[0])

        # slugs
        ck("slug: prefix before colon", slug("Core 04.12b: вспышка вместо эффекта меча (H16)") == "vspyshka-vmesto-effekta-mecha")
        ck("slug: plain colon keeps the head", slug("Крючки в ядре: таблица") == "kryuchki-v-yadre")
        ck("slug: quotes dropped, cut at dash", slug("«Живой сервер» — целевое") == "zhivoj-server")
        ck("slug: one word before colon goes on", slug("Спутники: силы по слову хозяина") == "sputniki-sily-po-slovu")
        ck("slug: nothing before dash keeps the rest", slug("— только тире") == "tolko-tire")
        ck("slug: 40 chars by word", len(slug("Оченьдлинноеслово ещёоднодлинноеслово третье четвёртое")) <= SLUG_CHARS)
        ck("pad", pad("1") == "01" and pad("10a") == "10a" and pad("18zzh") == "18zzh")
        usage = []
        ck("usage exit 2", main(["nonsense"], usage.append) == 2 and main([], usage.append) == 2
            and main(["split", "extra"], usage.append) == 2 and len(usage) == 3 and usage[0].startswith("Keeps"))
        status_archive.selftest(ck, tmp / "status", main)
        doc_numbers.selftest(ck, tmp / "numbers", main)
        change_files.selftest(ck, tmp / "changes")

    failed = [name for name, ok in results if not ok]
    if failed:
        print(f"DEV DOCS SELFTEST FAILED ({len(failed)} of {len(results)})")
        return 1
    print(f"DEV DOCS SELFTEST ALL OK ({len(results)})")
    return 0


# ---------------------------------------------------------------- main

COMMANDS = ("split", "index", "check", "next", "selftest")


def main(argv: list[str], log=print) -> int:
    if argv and argv[0] == "status":
        options = status_archive.parse_args(argv[1:])
        if options is None:
            log(__doc__)
            return 2
        return status_archive.run(ROOT, options[0], options[1])
    if len(argv) != 1 or argv[0] not in COMMANDS:
        log(__doc__)
        return 2
    command = argv[0]
    if command == "selftest":
        return selftest()
    return {"split": split, "index": index, "check": check, "next": doc_numbers.run}[command](ROOT)


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        # A console gets UTF-16 from Python anyway; a pipe (an agent reading the output) gets UTF-8, not the ANSI code page.
        sys.stdout.reconfigure(encoding="utf-8" if not sys.stdout.isatty() else None, errors="replace")
    sys.exit(main(sys.argv[1:]))
