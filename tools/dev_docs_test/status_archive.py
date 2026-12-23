"""STATUS archive: journal entries and work sections of docs/STATUS.md older than KEEP_DAYS days move into a monthly archive
docs/status/<YYYY-MM>.md; every open item "[ ]" of the archive is listed in docs/status/open.md for a decision.
Called by dev_docs.py:
  status [--today YYYY-MM-DD] [--dry-run]  run(): move what is old, rebuild the archive index in STATUS.md (section
                                           "## Архив" before the journal) and open.md; --dry-run prints the plan only
  check                                    check(): the files of docs/status, the month of every entry and block,
                                           open.md and the index up to date
  selftest                                 selftest(): fixtures, a second run, decisions, damages, a failed or
                                           interrupted write, a repeated move, a stale month header
Never moved: the permanent part of STATUS.md (everything above "## Журнал решений") and "## Следующая сессия" to the end.
Nothing is written unless the plan proves that every line of STATUS.md either stays in place or lands in its month file,
in order and unchanged, and no moved entry or block is already in its month file (a repeat of an interrupted move).
Every write of this tool and of dev_docs.py goes through write_batch(): a temporary file beside each file and os.replace;
any failure or Ctrl+C puts every file of the batch back as it was. A month file with an older header text of this tool
gets the current header (the body is not touched).
Files are read as UTF-8 with any line ends and written as UTF-8 without BOM, CRLF, one final line end.
"""
import datetime
import os
import re
import shutil
import signal
import threading
from collections import Counter
from pathlib import Path

STATUS = Path("docs") / "STATUS.md"
ARCHIVE = Path("docs") / "status"
OPEN_NAME = "open.md"
TOOL = "python tools/dev_docs_test/dev_docs.py status"

KEEP_DAYS = 14  # days: a journal entry or a block dated before today - KEEP_DAYS leaves STATUS.md
HORIZON_DAYS = 400  # days: a date in a heading older than today - HORIZON_DAYS is a stray number, not the date of the block
SPREAD_DAYS = 31  # days: dates of one heading further apart than this are reported by --dry-run as doubtful

JOURNAL_TITLE = "## Журнал решений"
NEXT_TITLE = "## Следующая сессия"
INDEX_TITLE = "## Архив"
BEGIN = "<!-- dev-docs:status begin -->"
END = "<!-- dev-docs:status end -->"
MARK = "<!-- dev-docs:status archive -->"
OPEN_MARK = "[ ]"
MONTHS = ("январь", "февраль", "март", "апрель", "май", "июнь", "июль", "август", "сентябрь", "октябрь", "ноябрь", "декабрь")

ISO_RE = re.compile(r"(?<!\d)(20\d\d)-(\d\d)-(\d\d)(?!\d)")
DAY_MONTH_RE = re.compile(r"(?<![\d.])(\d{1,2})\.(\d{1,2})(?![\d.])")
ENTRY_RE = re.compile(r"^- (\d{4}-\d{2}-\d{2})")
ITEM_RE = re.compile(r"^([ \t]*)[-*] \[ \]")
CODE_RE = re.compile(r"`[^`\n]*`")
MONTH_FILE_RE = re.compile(r"(\d{4})-(\d{2})\.md")

MONTH_PARA = [
    f"Это архив `docs/STATUS.md`: записи журнала решений и разделы старше {KEEP_DAYS} дней, датированные этим месяцем. Переносит их сюда",
    f"`{TOOL}`. Руками в архиве правят только отметки пунктов: `[ ]` → `[x]` сделано, `[-]` снято, `[>]` возвращено в работу",
    "(новая задача — в `STATUS.md`); `[~]` → `[x]` — после проверки в игре (`CLAUDE.md`, раздел 6 п. 1); с датой и словом решившего.",
    "Список открытых пунктов — `docs/status/open.md`.",
]
# Earlier texts of MONTH_PARA: a month file with one of them gets the current header from status; check calls it stale.
OLD_MONTH_PARAS = [
    [
        f"Это архив `docs/STATUS.md`: записи журнала решений и разделы старше {KEEP_DAYS} дней, датированные этим месяцем. Переносит их сюда",
        f"`{TOOL}`; руками здесь правят только решения по открытым пунктам (`[ ]` → `[x]` сделано, `[-]` снято, `[>]` возвращено",
        "в работу — с датой и словом решившего). Список открытых пунктов — `docs/status/open.md`.",
    ],
]
INDEX_PARA = [
    f"Записи журнала и разделы старше {KEEP_DAYS} дней лежат в архиве по месяцам — `docs/status/ГГГГ-ММ.md`. Переносит их",
    f"`{TOOL}` (он же пересобирает этот блок и `docs/status/open.md`; руками не править). Раздел, названный в правилах",
    "(`STATUS «…»`), ищется сначала в этом файле, потом в архиве.",
]
OPEN_TITLE = "# Незакрытое из архива — на решение"
OPEN_PARA = [
    f"Собирает `{TOOL}` из месячных файлов `docs/status/ГГГГ-ММ.md` — руками не править. Здесь каждый пункт `[ ]`, унесённый в архив.",
    "Как решать: в архивном файле у пункта `[ ]` поставить `[x]` — сделано, `[-]` — снято, `[>]` — возвращено в работу (новая задача",
    f"заводится в `docs/STATUS.md`), рядом — дату и слово решившего; затем `{TOOL}` — пункт уходит из этого списка.",
]


# ---------------------------------------------------------------- text files

def decode(data: bytes, strict: bool = True) -> list[str]:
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


def rel(root: Path, path: Path) -> str:
    try:
        return path.relative_to(root).as_posix()
    except ValueError:
        return path.as_posix()


def tmp_of(path: Path) -> Path:
    """The temporary file beside a file being written: <name>.tmp-<pid> in the same folder."""
    return path.with_name(f"{path.name}.tmp-{os.getpid()}")


def _replace_bytes(path: Path, data: bytes) -> None:
    """Writes the whole file into tmp_of(path), then puts it in place with os.replace: the file is the old one or the new one."""
    tmp = tmp_of(path)
    with open(tmp, "wb") as out:
        out.write(data)
        out.flush()
        os.fsync(out.fileno())
    os.replace(tmp, path)


def _write_bytes(path: Path, data: bytes) -> None:
    """The write of one file of a batch; the selftest replaces it to fail or to be interrupted on the N-th file."""
    _replace_bytes(path, data)


class _NoInterrupts:
    """Ctrl+C is held off while a batch is put back (main thread only; elsewhere a no-op); one that came meanwhile is raised after."""

    def __enter__(self):
        self.old = None
        self.hit = False
        if threading.current_thread() is threading.main_thread():
            def held(signum, frame):
                self.hit = True
            try:
                self.old = signal.signal(signal.SIGINT, held)
            except (ValueError, OSError):
                self.old = None
        return self

    def __exit__(self, *exc):
        if self.old is not None:
            signal.signal(signal.SIGINT, self.old)
        return False


def write_batch(root: Path, files: list, log, verify=None) -> bool:
    """Writes every (path, bytes) in order, each through a temporary file and os.replace. Before the first write the bytes of
    every file (or "there was none") are kept; after each write verify(path, data) (an error text or None) and a byte compare
    run. On any exception - an error, a failed check, Ctrl+C - every file of the batch is put back to its old bytes (also
    through a temporary file), files that were not there are removed, folders made here are removed when empty and no
    temporary file stays. KeyboardInterrupt and other non-errors are raised again after that; an error returns False."""
    saved = []
    made = []
    try:
        for path, _ in files:
            saved.append((path, path.read_bytes() if path.is_file() else None))
        for path, data in files:
            parents = []
            folder = path.parent
            while not folder.exists():
                parents.append(folder)
                folder = folder.parent
            for folder in reversed(parents):
                folder.mkdir()
                made.append(folder)
            _write_bytes(path, data)
            problem = verify(path, data) if verify is not None else None
            if problem is None and path.read_bytes() != data:
                problem = f"{rel(root, path)} после записи не совпал с задуманным"
            if problem is not None:
                raise OSError(problem)
    except BaseException as e:
        with _NoInterrupts() as held:
            whole = _put_back(root, saved, made, log)
        back = "всё записанное в этом прогоне возвращено как было" if whole else "вернуть не удалось всё — см. строки выше"
        if not isinstance(e, Exception):
            log(f"ПРЕРВАНО ({type(e).__name__}): {back}")
            raise
        log(f"ОШИБКА ЗАПИСИ: {e}; {back}")
        if held.hit:
            raise KeyboardInterrupt
        return False
    return True


def _put_back(root: Path, saved: list, made: list, log) -> bool:
    """Every file of the batch back to its old bytes, new ones removed, temporary files removed, new empty folders removed."""
    whole = True
    for path, old in reversed(saved):
        try:
            if old is None:
                if path.is_file():
                    path.unlink()
            elif not path.is_file() or path.read_bytes() != old:
                _replace_bytes(path, old)
        except OSError as e:
            whole = False
            log(f"ОТКАТ НЕ УДАЛСЯ: {rel(root, path)} ({e}) — вернуть из git руками")
        tmp = tmp_of(path)
        try:
            if tmp.exists():
                tmp.unlink()
        except OSError as e:
            whole = False
            log(f"ОТКАТ НЕ УДАЛСЯ: не удалён {rel(root, tmp)} ({e}) — удалить руками")
    for folder in reversed(made):
        try:
            if folder.is_dir() and not any(folder.iterdir()):
                folder.rmdir()
        except OSError:
            pass
    return whole


# ---------------------------------------------------------------- lines, dates, open items

def fence_flags(lines: list[str]) -> list[bool]:
    """True for the lines of a ``` block, the fence lines included: a heading there is not a heading."""
    flags = []
    inside = False
    for line in lines:
        if line.lstrip().startswith("```"):
            flags.append(True)
            inside = not inside
        else:
            flags.append(inside)
    return flags


def open_count(line: str) -> int:
    """Open items "[ ]" of a line; "[ ]" inside backticks is a mention, not an item."""
    return CODE_RE.sub("", line).count(OPEN_MARK)


def opens_of(lines: list[str]) -> int:
    flags = fence_flags(lines)
    return sum(open_count(line) for line, fenced in zip(lines, flags) if not fenced)


def month_name(ym) -> str:
    return f"{MONTHS[ym[1] - 1]} {ym[0]}"


def month_file(ym) -> str:
    return f"{ym[0]:04d}-{ym[1]:02d}.md"


def month_end(ym) -> datetime.date:
    first_next = datetime.date(ym[0] + (ym[1] == 12), ym[1] % 12 + 1, 1)
    return first_next - datetime.timedelta(days=1)


def header_dates(title: list[str], ref: datetime.date) -> list:
    """(date, token, order) of every date written in the heading lines: ISO and DD.MM (the year of ref, a date later than ref
    belongs to the year before); a date older than ref - HORIZON_DAYS is dropped."""
    horizon = ref - datetime.timedelta(days=HORIZON_DAYS)
    found = []
    for number, line in enumerate(title):
        spots = []
        for m in ISO_RE.finditer(line):
            try:
                spots.append((m.start(), datetime.date(int(m.group(1)), int(m.group(2)), int(m.group(3))), m.group(0)))
            except ValueError:
                continue
        for m in DAY_MONTH_RE.finditer(line):
            day, month = int(m.group(1)), int(m.group(2))
            try:
                when = datetime.date(ref.year, month, day)
                if when > ref:
                    when = datetime.date(ref.year - 1, month, day)
            except ValueError:
                continue
            spots.append((m.start(), when, m.group(0)))
        for start, when, token in sorted(spots, key=lambda s: s[0]):
            if when >= horizon:
                found.append((when, token, (number, start)))
    return found


def block_date(title: list[str], ref: datetime.date):
    """The latest date of the heading (the first written of equal ones), its token and every date found."""
    found = header_dates(title, ref)
    if not found:
        return None, None, found
    best = max(found, key=lambda f: (f[0], tuple(-x for x in f[2])))
    return best[0], best[1], found


def goes(when: datetime.date, cutoff: datetime.date) -> bool:
    return when < cutoff


# ---------------------------------------------------------------- structure

class Item:
    """A journal entry or a block of a STATUS-like file: lines [start, end)."""

    def __init__(self, kind: str, start: int, end: int, title: list[str], head=None):
        self.kind = kind  # "entry", "section" (no subsections), "head" (lines before the first ###), "sub"
        self.start = start
        self.end = end
        self.title = title
        self.head = head
        self.subs = []
        self.date = None
        self.token = None
        self.inherited = False
        self.found = []
        self.decision = None  # archive / stay / undated-stay / parent-kept
        self.moved = range(0)

    def month(self):
        return (self.date.year, self.date.month)

    def text(self) -> str:
        return " ".join(re.sub(r"^#+ ", "", line).strip() for line in self.title)


def cut_blocks(lines: list[str], flags: list[bool], sections: list[int], end: int) -> list[Item]:
    """Blocks of the sections starting at the given "## " lines: a section without "### " is one block, otherwise its head and
    every subsection; adjacent "### " lines are one heading."""
    blocks = []
    for k, a in enumerate(sections):
        b = sections[k + 1] if k + 1 < len(sections) else end
        runs = []
        i = a + 1
        while i < b:
            if not flags[i] and lines[i].startswith("### "):
                j = i
                while j + 1 < b and not flags[j + 1] and lines[j + 1].startswith("### "):
                    j += 1
                runs.append((i, j + 1))
                i = j + 1
            else:
                i += 1
        if not runs:
            blocks.append(Item("section", a, b, [lines[a]]))
            continue
        head = Item("head", a, runs[0][0], [lines[a]])
        blocks.append(head)
        for n, (s, t) in enumerate(runs):
            e = runs[n + 1][0] if n + 1 < len(runs) else b
            sub = Item("sub", s, e, lines[s:t], head)
            head.subs.append(sub)
            blocks.append(sub)
    return blocks


def h2_lines(lines: list[str], flags: list[bool]) -> list[int]:
    return [i for i, line in enumerate(lines) if not flags[i] and line.startswith("## ")]


def last_h2(lines: list[str]):
    flags = fence_flags(lines)
    found = h2_lines(lines, flags)
    return lines[found[-1]] if found else None


class StatusDoc:
    """docs/STATUS.md cut into its parts: permanent part, archive index, journal entries, work blocks, next session."""

    def __init__(self, lines: list[str]):
        self.lines = lines
        self.error = None
        self.entries = []
        self.blocks = []
        self.index = None  # (first, last) line of the "## Архив" section, both included
        self.begin = self.end = None
        flags = fence_flags(lines)
        self.flags = flags
        h2 = h2_lines(lines, flags)
        journal = [i for i in h2 if lines[i].rstrip() == JOURNAL_TITLE]
        if len(journal) != 1:
            self.error = f"строк «{JOURNAL_TITLE}» {len(journal)} — нужна одна"
            return
        self.journal = journal[0]
        nxt = [i for i in h2 if i > self.journal and lines[i].startswith(NEXT_TITLE)]
        if not nxt:
            self.error = f"нет раздела «{NEXT_TITLE}» после журнала"
            return
        self.next = nxt[0]
        self.journal_end = next(i for i in h2 if i > self.journal)
        begins = [i for i, line in enumerate(lines) if not flags[i] and line.strip() == BEGIN]
        ends = [i for i, line in enumerate(lines) if not flags[i] and line.strip() == END]
        if begins or ends:
            if len(begins) != 1 or len(ends) != 1 or begins[0] > ends[0] or ends[0] > self.journal:
                self.error = (f"маркеры индекса архива: begin {len(begins)}, end {len(ends)} — нужно по одному, begin выше end, оба "
                              f"выше «{JOURNAL_TITLE}»; поправить руками")
                return
            above = [i for i in h2 if i < begins[0]]
            between = [i for i in h2 if begins[0] < i < self.journal]
            if not above or lines[above[-1]].rstrip() != INDEX_TITLE or between:
                self.error = f"маркеры индекса архива стоят не в разделе «{INDEX_TITLE}» прямо перед «{JOURNAL_TITLE}»; поправить руками"
                return
            last = ends[0]
            if last + 1 < self.journal and not lines[last + 1].strip():
                last += 1
            self.index = (above[-1], last)
            self.begin, self.end = begins[0], ends[0]
        starts = [i for i in range(self.journal + 1, self.journal_end) if not flags[i] and ENTRY_RE.match(lines[i])]
        for k, s in enumerate(starts):
            e = starts[k + 1] if k + 1 < len(starts) else self.journal_end
            if k + 1 == len(starts):
                while e - 1 > s and not lines[e - 1].strip():
                    e -= 1
            self.entries.append(Item("entry", s, e, [lines[s]]))
        work = [i for i in h2 if self.journal_end <= i < self.next]
        self.blocks = cut_blocks(lines, flags, work, self.next)

    def without_index(self) -> list[str]:
        if self.index is None:
            return list(self.lines)
        return self.lines[:self.index[0]] + self.lines[self.index[1] + 1:]


# ---------------------------------------------------------------- month files

def month_header(ym, para=None) -> list[str]:
    return [f"# STATUS — архив, {month_name(ym)}", MARK, ""] + (MONTH_PARA if para is None else para) + [
        "", f"{JOURNAL_TITLE} — {month_name(ym)}"]


def header_state(lines: list[str], ym):
    """("ok", lines), ("stale", lines with the current header in place of an older one of this tool) or ("changed", lines)."""
    head = month_header(ym)
    if lines[:len(head)] == head:
        return "ok", lines
    for para in OLD_MONTH_PARAS:
        old = month_header(ym, para)
        if lines[:len(old)] == old:
            return "stale", head + lines[len(old):]
    return "changed", lines


def month_parts(lines: list[str]):
    """(journal heading, first line after the journal, flags) of a month file; journal heading -1 when there is none."""
    flags = fence_flags(lines)
    h2 = h2_lines(lines, flags)
    journal = next((i for i in h2 if lines[i].startswith(JOURNAL_TITLE)), -1)
    after = next((i for i in h2 if i > journal), len(lines))
    return journal, after, flags


def month_blocks(lines: list[str]) -> list[Item]:
    journal, after, flags = month_parts(lines)
    return cut_blocks(lines, flags, [i for i in h2_lines(lines, flags) if i >= after], len(lines))


def is_copy(item: Item, lines: list[str]) -> bool:
    """A parent heading repeated above its subsections: a head with nothing but the heading line."""
    return item.kind == "head" and strip_trailing(lines[item.start:item.end]) == [lines[item.start]]


def month_summary(lines: list[str]):
    journal, after, flags = month_parts(lines)
    entries = sum(1 for i in range(journal + 1, after) if not flags[i] and ENTRY_RE.match(lines[i]))
    blocks = sum(1 for b in month_blocks(lines) if not is_copy(b, lines))
    return entries, blocks, opens_of(lines)


def month_dates(lines: list[str], ym):
    """(what, line number, date) of every journal entry and block of a month file, dates read as of the end of the month."""
    ref = month_end(ym)
    journal, after, flags = month_parts(lines)
    for i in range(journal + 1, after):
        m = ENTRY_RE.match(lines[i]) if not flags[i] else None
        if m:
            try:
                when = datetime.date.fromisoformat(m.group(1))
            except ValueError:
                when = None
            yield "запись журнала", i + 1, when
    for block in month_blocks(lines):
        block.date, block.token, block.found = block_date(block.title, ref)
        if block.kind == "sub" and block.date is None:
            block.date = block.head.date
        if is_copy(block, lines):
            continue
        yield f"раздел «{block.text()[:60]}»", block.start + 1, block.date


def load_months(root: Path):
    """{(year, month): lines} of docs/status/<YYYY-MM>.md (an older header of this tool already replaced by the current
    one), a list of problems and the set of months whose header was replaced."""
    months, errors, stale = {}, [], set()
    folder = root / ARCHIVE
    if not folder.is_dir():
        return months, errors, stale
    for path in sorted(folder.glob("*.md")):
        m = MONTH_FILE_RE.fullmatch(path.name)
        if not m:
            continue
        ym = (int(m.group(1)), int(m.group(2)))
        if not 1 <= ym[1] <= 12:
            errors.append(f"{rel(root, path)}: месяца {ym[1]} не бывает")
            continue
        try:
            lines = read_lines(path)
        except UnicodeDecodeError as e:
            errors.append(f"{rel(root, path)}: не UTF-8 ({e})")
            continue
        state, lines = header_state(lines, ym)
        if state == "changed":
            errors.append(f"{rel(root, path)}: шапка архива изменена — вернуть её как была (её пишет инструмент)")
            continue
        if state == "stale":
            stale.add(ym)
        months[ym] = lines
    return months, errors, stale


# ---------------------------------------------------------------- generated texts

def open_records(lines: list[str]):
    """(block heading, record lines) in file order: a list item "- [ ]" with its continuation, any other line with "[ ]" as
    "- <the line>"."""
    flags = fence_flags(lines)
    records = []
    title = None
    i = 0
    while i < len(lines):
        line = lines[i]
        if flags[i]:
            i += 1
            continue
        if line.startswith("## "):
            title = line[3:].strip()
            if line.startswith(JOURNAL_TITLE):
                title = JOURNAL_TITLE[3:]
        elif line.startswith("### "):
            j = i
            while j + 1 < len(lines) and not flags[j + 1] and lines[j + 1].startswith("### "):
                j += 1
            title = " ".join(x[4:].strip() for x in lines[i:j + 1])
            for x in lines[i:j + 1]:
                if open_count(x):
                    records.append((title, ["- " + x.strip()]))
            i = j + 1
            continue
        m = ITEM_RE.match(line)
        if m:
            indent = len(m.group(1))
            record = [line[indent:]]
            j = i + 1
            while j < len(lines) and not flags[j] and lines[j].strip() and len(lines[j]) - len(lines[j].lstrip()) > indent:
                record.append(lines[j][indent:])
                j += 1
            records.append((title, record))
            i = j
            continue
        if open_count(line):
            text = line.strip()
            records.append((title, [text if text.startswith(("- ", "* ")) else "- " + text]))
        i += 1
    return records


def open_content(months: dict) -> list[str]:
    total = sum(opens_of(lines) for lines in months.values())
    out = [OPEN_TITLE, ""] + OPEN_PARA + ["", f"Открытых пунктов: {total}." if total else "Открытых пунктов нет."]
    for ym in sorted(months):
        records = open_records(months[ym])
        if not records:
            continue
        out += ["", f"## {month_name(ym)} — `{ARCHIVE.as_posix()}/{month_file(ym)}`"]
        shown = object()
        for title, record in records:
            if title != shown:
                out += ["", f"### {title or '(без заголовка)'}", ""]
                shown = title
            out += record
    return out


def index_content(months: dict) -> list[str]:
    rows = []
    total = 0
    for ym in sorted(months):
        entries, blocks, opens = month_summary(months[ym])
        total += opens
        name = month_file(ym)
        rows.append(f"| {month_name(ym)} | [{name}](status/{name}) | {entries} | {blocks} | {opens} |")
    return INDEX_PARA + ["", "| Месяц | Файл | Записей журнала | Разделов | Открытых `[ ]` |", "|---|---|---|---|---|"] + rows + [
        "", f"Открытых пунктов на решение: {total} — `{ARCHIVE.as_posix()}/{OPEN_NAME}`."]


def index_section(content: list[str]) -> list[str]:
    return [INDEX_TITLE, "", BEGIN] + content + [END, ""]


# ---------------------------------------------------------------- plan

class Plan:
    def __init__(self, doc: StatusDoc, today: datetime.date):
        self.doc = doc
        self.today = today
        self.cutoff = today - datetime.timedelta(days=KEEP_DAYS)
        self.moved = {}  # line index of STATUS.md -> (year, month)
        self.months = {}  # (year, month) -> {"entries": [...], "blocks": [...]}
        self.errors = []


def decide(doc: StatusDoc, today: datetime.date) -> Plan:
    plan = Plan(doc, today)
    for entry in doc.entries:
        token = ENTRY_RE.match(doc.lines[entry.start]).group(1)
        entry.token = token
        try:
            entry.date = datetime.date.fromisoformat(token)
        except ValueError:
            entry.decision = "undated-stay"
            continue
        entry.decision = "archive" if goes(entry.date, plan.cutoff) else "stay"
    for block in doc.blocks:
        block.date, block.token, block.found = block_date(block.title, today)
        if block.kind == "sub" and block.date is None and block.head.date is not None:
            block.date, block.token, block.inherited = block.head.date, block.head.token, True
        if block.date is None:
            block.decision = "undated-stay"
        else:
            block.decision = "archive" if goes(block.date, plan.cutoff) else "stay"
    for block in doc.blocks:
        if block.kind == "head" and block.decision == "archive" and any(s.decision != "archive" for s in block.subs):
            # the heading stays as the parent of what stays; with nothing but blank lines under it nothing leaves at all
            rest = doc.lines[block.start + 1:block.end]
            block.decision = "parent-kept" if any(line.strip() for line in rest) else "stay"
    for item in doc.entries + doc.blocks:
        if item.decision == "archive":
            item.moved = range(item.start, item.end)
        elif item.decision == "parent-kept":
            item.moved = range(item.start + 1, item.end)
        else:
            continue
        group = plan.months.setdefault(item.month(), {"entries": [], "blocks": []})
        group["entries" if item.kind == "entry" else "blocks"].append(item)
        for i in item.moved:
            if i in plan.moved:
                plan.errors.append(f"строка {i + 1} STATUS.md попала в два блока — сообщить разработчику скрипта")
            plan.moved[i] = item.month()
    return plan


def _payload(item: Item, lines: list[str]) -> list[str]:
    return [lines[i] for i in item.moved]


def compose_month(ym, old: list[str] | None, entries: list[Item], blocks: list[Item], lines: list[str]):
    """New lines of a month file and the positions of the lines the archive adds itself (separators, parent heading copies).
    New journal entries go above the old ones, new blocks below the old ones."""
    head = month_header(ym)
    old_journal, old_blocks = [], []
    if old is not None:
        journal, after, _ = month_parts(old)
        old_journal, old_blocks = old[journal + 1:after], strip_trailing(old[after:])
    out = list(head)
    added = set()
    for entry in entries:
        out += _payload(entry, lines)
    out += old_journal
    if (old_blocks or blocks) and (len(out) == len(head) or out[-1].strip()):
        added.add(len(out))
        out.append("")
    out += old_blocks
    last = last_h2(old_blocks)
    if old_blocks and blocks:
        added.add(len(out))
        out.append("")
    for block in blocks:
        top = block.head if block.kind == "sub" else block
        parent = lines[top.start]
        if (block.kind == "sub" or block.decision == "parent-kept") and last != parent:
            added.add(len(out))
            out.append(parent)
        last = parent
        out += _payload(block, lines)
    return out, added


def _inside(part: tuple, whole: tuple) -> bool:
    n = len(part)
    return any(whole[k:k + n] == part for k in range(len(whole) - n + 1))


def repeats(plan: Plan, old_months: dict) -> list[str]:
    """Journal entries and blocks the plan moves that already stand in their month file with the same heading and the same
    body: a move cut off between files left them in both places, a second move would copy them twice. A block whose lines
    are headings only is not compared - a copy of a parent heading looks the same."""
    out = []
    lines = plan.doc.lines
    for ym, group in sorted(plan.months.items()):
        old = old_months.get(ym)
        if old is None:
            continue
        name = f"{ARCHIVE.as_posix()}/{month_file(ym)}"
        journal, after, flags = month_parts(old)
        starts = [i for i in range(journal + 1, after) if not flags[i] and ENTRY_RE.match(old[i])]
        entries = set()
        for k, s in enumerate(starts):
            e = starts[k + 1] if k + 1 < len(starts) else after
            entries.add(tuple(strip_trailing(old[s:e])))
        whole, heads = set(), []
        for block in month_blocks(old):
            if is_copy(block, old):
                continue
            whole.add(tuple(strip_trailing(old[block.start:block.end])))
            if block.kind == "head":
                heads.append((old[block.start], tuple(strip_trailing(old[block.start + 1:block.end]))))
        for item in group["entries"]:
            if tuple(strip_trailing(_payload(item, lines))) in entries:
                out.append(f"запись журнала «{item.text()[:70]}» (строка {item.start + 1} STATUS.md) уже есть в {name}")
        for item in group["blocks"]:
            text = tuple(strip_trailing(_payload(item, lines)))
            if not any(line.strip() and not line.startswith("#") for line in text):
                continue
            if item.decision == "parent-kept":
                hit = any(head == lines[item.start] and _inside(text, body) for head, body in heads)
            else:
                hit = text in whole
            if hit:
                out.append(f"раздел «{item.text()[:70]}» (строка {item.start + 1} STATUS.md) уже есть в {name}")
    if out:
        out.append(f"похоже на прерванный прошлый перенос — сверить `git diff` {STATUS.as_posix()} и {ARCHIVE.as_posix()}/, убрать "
                   "дубль руками (из STATUS.md или из месячного файла), затем запустить снова")
    return out


def compose_status(doc: StatusDoc, moved: dict, index) -> list[str]:
    out = []
    for i, line in enumerate(doc.lines):
        if doc.index is not None and doc.index[0] <= i <= doc.index[1]:
            if i == doc.index[0]:
                out += index_section(index)
            continue
        if i == doc.journal and doc.index is None and index is not None:
            out += index_section(index)
        if i in moved:
            continue
        out.append(line)
    return out


def prove(plan: Plan, new_status: list[str], new_months: dict, old_months: dict) -> list[str]:
    """Lossless: (a) the new STATUS.md without the index is the old one without the moved lines; (b) every month file is
    its old text with this month's moved lines of STATUS.md added in their order, plus only blank lines and heading copies."""
    errors = []
    lines = plan.doc.lines
    old_index = range(plan.doc.index[0], plan.doc.index[1] + 1) if plan.doc.index else range(0)
    keep = [line for i, line in enumerate(lines) if i not in plan.moved and i not in old_index]
    after = StatusDoc(decode(render(new_status)))
    if after.error:
        errors.append(f"(а) новый STATUS.md не разбирается: {after.error}")
    elif strip_trailing(after.without_index()) != strip_trailing(keep):
        errors.append("(а) новый STATUS.md без индекса не равен старому без унесённых строк")
    headings = {line for line in lines if line.startswith("## ")}
    for ym, (new, added) in sorted(new_months.items()):
        name = month_file(ym)
        moved = sorted(i for i, m in plan.moved.items() if m == ym)
        want_journal = [lines[i] for i in moved if i < plan.doc.journal_end]
        want_blocks = [lines[i] for i in moved if i >= plan.doc.journal_end]
        old_journal, old_blocks = [], []
        if old_months.get(ym) is not None:
            old = old_months[ym]
            journal, past, _ = month_parts(old)
            old_journal, old_blocks = old[journal + 1:past], strip_trailing(old[past:])
        got = decode(render(new))
        head = month_header(ym)
        if got[:len(head)] != head:
            errors.append(f"(б) {name}: шапка не та")
            continue
        rest = [line for k, line in enumerate(got) if k >= len(head) and k not in added]
        if strip_trailing(rest) != strip_trailing(want_journal + old_journal + old_blocks + want_blocks):
            errors.append(f"(б) {name}: унесённые строки не совпали со строками STATUS.md этого месяца (или старый текст файла изменился)")
        for k in sorted(added):
            if k < len(got) and got[k].strip() and got[k] not in headings:
                errors.append(f"(б) {name}:{k + 1}: добавленная строка — не пустая и не заголовок раздела STATUS.md")
    return errors


# ---------------------------------------------------------------- status

def parse_args(args: list[str]):
    """(today or None, dry run) or None for a wrong command line."""
    today, dry = None, False
    seen = set()
    i = 0
    while i < len(args):
        arg = args[i]
        value = None
        if arg.startswith("--today="):
            arg, value = "--today", arg[len("--today="):]
        if arg in seen:
            return None
        seen.add(arg)
        if arg == "--dry-run":
            dry = True
        elif arg == "--today":
            if value is None:
                if i + 1 >= len(args):
                    return None
                i += 1
                value = args[i]
            if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", value):
                return None
            try:
                today = datetime.date.fromisoformat(value)
            except ValueError:
                return None
        else:
            return None
        i += 1
    return today, dry


def describe(item: Item) -> str:
    when = item.date.isoformat() if item.date else "-" * 10
    month = f"{item.date.year:04d}-{item.date.month:02d}" if item.date and item.decision in ("archive", "parent-kept") else "-------"
    if item.token is None:
        source = "—"
    elif item.inherited:
        source = f"«{item.token}» головы"
    else:
        source = f"«{item.token}»"
    text = item.text()
    if len(text) > 110:
        text = text[:109] + "…"
    return f"{when}  {item.decision:<12} {month}  {source:<18} L{item.start + 1}  {text}"


def suspects(plan: Plan) -> list[str]:
    out = []
    for block in plan.doc.blocks:
        where = f"L{block.start + 1}  {block.text()[:110]}"
        if block.decision == "undated-stay":
            out.append(f"SUSPECT undated  {where}")
            continue
        if block.inherited or not block.found:
            continue
        first = block.found[0]
        if first[1] != block.token or first[0] != block.date:
            out.append(f"SUSPECT not-first  взята «{block.token}» ({block.date}), первая «{first[1]}» ({first[0]})  {where}")
        dates = [f[0] for f in block.found]
        if (max(dates) - min(dates)).days > SPREAD_DAYS:
            out.append(f"SUSPECT spread  {min(dates)}..{max(dates)}  {where}")
    return out


def print_plan(plan: Plan, old_size: int, new_size: int, log) -> None:
    doc = plan.doc
    i = 0
    while i < len(doc.entries):
        j = i
        key = (doc.entries[i].decision, doc.entries[i].date and (doc.entries[i].date.year, doc.entries[i].date.month))
        while j + 1 < len(doc.entries) and (doc.entries[j + 1].decision,
                doc.entries[j + 1].date and (doc.entries[j + 1].date.year, doc.entries[j + 1].date.month)) == key:
            j += 1
        first, last = doc.entries[i], doc.entries[j]
        month = f"{first.date.year:04d}-{first.date.month:02d}" if first.decision == "archive" else "-------"
        log(f"journal  {first.token}..{last.token}  {first.decision:<12} {month}  записей {j - i + 1}  L{first.start + 1}-L{last.end}")
        i = j + 1
    for block in doc.blocks:
        log(describe(block))
    for line in suspects(plan):
        log(line)
    opens_total = 0
    for ym in sorted(plan.months):
        group = plan.months[ym]
        moved = sorted(i for i, m in plan.moved.items() if m == ym)
        opens = sum(open_count(doc.lines[i]) for i in moved if not doc.flags[i])
        opens_total += opens
        log(f"month {ym[0]:04d}-{ym[1]:02d}: разделов {len(group['blocks'])}, записей журнала {len(group['entries'])}, открытых [ ] {opens}")
    archive = sum(1 for b in doc.blocks if b.decision in ("archive", "parent-kept"))
    stay = len(doc.blocks) - archive
    undated = sum(1 for b in doc.blocks if b.decision == "undated-stay")
    journal = sum(1 for e in doc.entries if e.decision == "archive")
    log(f"остаётся: разделов {stay} (без даты {undated}), записей журнала {len(doc.entries) - journal}")
    log(f"STATUS.md: байт до {old_size}, после {new_size}")
    log(f"DEV DOCS STATUS PLAN archive={archive} stay={stay} journal={journal} open={opens_total}")


def run(root: Path, today=None, dry_run: bool = False, log=print) -> int:
    today = today or datetime.date.today()

    def refuse(errors: list[str]) -> int:
        for error in errors:
            log(f"ОТКАЗ: {error}")
        log("status: ничего не записано")
        log("DEV DOCS STATUS FAILED")
        return 1

    path = root / STATUS
    if not path.is_file():
        return refuse([f"нет {STATUS.as_posix()}"])
    try:
        old_bytes = path.read_bytes()
        lines = decode(old_bytes)
    except UnicodeDecodeError as e:
        return refuse([f"{STATUS.as_posix()}: не UTF-8 ({e})"])
    doc = StatusDoc(lines)
    if doc.error:
        return refuse([f"{STATUS.as_posix()}: {doc.error}"])
    plan = decide(doc, today)
    old_months, errors, stale = load_months(root)
    if plan.errors or errors:
        return refuse(plan.errors + errors)
    again = repeats(plan, old_months)
    if again and not dry_run:
        return refuse(again)
    new_months = {}
    for ym, group in sorted(plan.months.items()):
        new_months[ym] = compose_month(ym, old_months.get(ym), group["entries"], group["blocks"], lines)
    after = dict(old_months)
    for ym, (new, _) in new_months.items():
        after[ym] = decode(render(new))
    index = index_content(after) if after or doc.index else None
    new_status = compose_status(doc, plan.moved, index)
    errors = prove(plan, new_status, new_months, old_months)
    if dry_run:
        print_plan(plan, len(old_bytes), len(render(new_status)), log)
        for ym in sorted(stale):
            log(f"month {ym[0]:04d}-{ym[1]:02d}: шапка устарела — будет заменена (тело не меняется)")
        for error in again:
            log(f"ПОВТОР: {error}")
        for error in errors:
            log(f"ДОКАЗАТЕЛЬСТВО НЕ СОШЛОСЬ: {error}")
        return 1 if errors or again else 0
    if errors:
        return refuse(["запись была бы с потерями — " + e for e in errors])
    files = [(root / ARCHIVE / month_file(ym), render(new_months[ym][0] if ym in new_months else old_months[ym]))
             for ym in sorted(set(new_months) | stale)]
    if after:
        fresh = open_content(after)
        open_path = root / ARCHIVE / OPEN_NAME
        if not open_path.is_file() or read_lines(open_path, strict=False) != strip_trailing(fresh):
            files.append((open_path, render(fresh)))
    if strip_trailing(new_status) != strip_trailing(lines):
        files.append((path, render(new_status)))
    if files and not write_batch(root, files, log):
        log("DEV DOCS STATUS FAILED")
        return 1
    if not plan.moved:
        if files:
            log("status: пересобраны " + ", ".join(rel(root, p) for p, _ in files))
        log("DEV DOCS STATUS nothing to archive")
        return 0
    archived = sum(len(g["blocks"]) for g in plan.months.values())
    journal = sum(len(g["entries"]) for g in plan.months.values())
    opens = sum(open_count(lines[i]) for i in plan.moved if not doc.flags[i])
    for ym, group in sorted(plan.months.items()):
        log(f"status: {ARCHIVE.as_posix()}/{month_file(ym)} — разделов {len(group['blocks'])}, записей журнала {len(group['entries'])}")
    log(f"status: STATUS.md байт {len(old_bytes)} -> {len(render(new_status))}")
    log(f"DEV DOCS STATUS archived={archived} journal={journal} open={opens}")
    return 0


# ---------------------------------------------------------------- check

def check(root: Path, verdict, log=print) -> None:
    """Adds the archive checks to dev_docs.py check; silent when there is neither docs/status nor an index in STATUS.md."""
    folder = root / ARCHIVE
    path = root / STATUS
    lines = read_lines(path, strict=False) if path.is_file() else None
    marked = lines is not None and any(line.strip() in (BEGIN, END) for line in lines)
    if not folder.exists() and not marked:
        return
    run_it = f"запусти `{TOOL}`"
    months = {}
    dated = 0
    if folder.is_dir():
        for item in sorted(folder.iterdir()):
            where = rel(root, item)
            if item.name == OPEN_NAME and item.is_file():
                continue
            m = MONTH_FILE_RE.fullmatch(item.name)
            ym = (int(m.group(1)), int(m.group(2))) if m else None
            ok = item.is_file() and ym is not None and 1 <= ym[1] <= 12
            verdict(ok, f"{where}: лишнее в {ARCHIVE.as_posix()} — там только месячные файлы ГГГГ-ММ.md и {OPEN_NAME}; убрать руками")
            if not ok:
                continue
            mlines = read_lines(item, strict=False)
            state, _ = header_state(mlines, ym)
            verdict(state != "stale", f"{where}: шапка архива устарела (прежний текст инструмента) — {run_it}")
            verdict(state != "changed", f"{where}: шапка архива (заголовок месяца, маркер {MARK}, абзац, "
                    f"«{JOURNAL_TITLE} — …») изменена — вернуть как была")
            months[ym] = mlines
            for what, number, when in month_dates(mlines, ym):
                dated += 1
                verdict(when is not None and (when.year, when.month) == ym, f"{where}:{number}: {what} — дата "
                        f"{when.isoformat() if when else 'не найдена'}, а файл — {month_name(ym)}; перенести в свой месяц руками")
    verdict((folder / OPEN_NAME).is_file() and read_lines(folder / OPEN_NAME, strict=False) == strip_trailing(open_content(months)),
            f"{ARCHIVE.as_posix()}/{OPEN_NAME} устарел или его нет — {run_it}")
    if lines is None:
        verdict(False, f"нет {STATUS.as_posix()} — индексу архива негде быть")
    else:
        doc = StatusDoc(lines)
        if doc.error:
            verdict(False, f"{STATUS.as_posix()}: {doc.error}")
        elif doc.index is None:
            verdict(False, f"в {STATUS.as_posix()} нет индекса архива («{INDEX_TITLE}» с маркерами {BEGIN} / {END}) — {run_it}")
        else:
            verdict(lines[doc.begin + 1:doc.end] == index_content(months), f"индекс архива в {STATUS.as_posix()} устарел — {run_it}")
    log(f"check: архив STATUS — месячных файлов {len(months)}, датированных записей и разделов проверено {dated}")


# ---------------------------------------------------------------- selftest

FIXTURE_STATUS = """# STATUS — test tree

Отметки: `[x]` — проверено, `[~]` — сделано, `[ ]` — не начато.

---

## Как начинать новый диалог

Прочитать файл.

## Проверенные API

- `Player#getLevel()` — Player.java (проверено 2026-10-01; 05.11)

## Журнал решений
Шапка журнала: новые записи сверху.
- 2026-12-20 — Decision of 20.12.
  Its continuation.
- 2026-12-07 — Decision on the cutoff day.
- 2026-12-06 — Decision of 06.12, archived.
  Continuation with [ ] an open point in the journal.
- 2026-11-19/20 — Decision of two days.
- 2026-11-05 (вечер) — Decision of 05.11.
- 2026-10-30 — Decision of 30.10.

## Итерации по отзыву пользователя (2026-10-29)

Simple old section.

- [ ] **I1.** old open item
  continuation of I1
    deeper continuation
- [x] closed item

## Контейнер без даты

Head text without a date.

### Подраздел без даты

Stays: no date here or above.

### Core 01.12 — подраздел с датой

Archived under a copy of its parent.

## Разбор ночного прогона 30.10 (разбор Claude 2026-11-05)

Container head text.

### Core 06.11b — дорога всегда находится

Text with `[ ]` in code and [ ] **N8.** inline; [ ] **N9.** second.

### Core 18.11b — живые разговоры (квизы 18.11: «я пишу основу»,
### вспоминает, о себе — 5 %»,
### «приветствие по характеру»)

Body of the three-line heading.

### Без даты в заголовке

Inherits the date of its head.

### Core 06.12c — Разлом закрыт

- [ ] open item of 06.12c

### Core 07.12 — фиксы по прогону

Stays: the cutoff day itself.

### Разбор 30.11 → 08.12

Stays: the latest date is 08.12.

## Прогон 28.12 (прошлый год)

The year before: 2025-12-28.

## Код в блоке (2026-11-20)

```text
## not a heading
### not a heading either
```

After the fence.

## Недатированный раздел

No date in the heading; [ ] stays here.

## Следующая сессия

- [ ] next session item 01.11 — never touched.
"""
PARENT = "## Разбор ночного прогона 30.10 (разбор Claude 2026-11-05)"
BOX = "## Контейнер без даты"
WRITE_MODES = ("direct", "mid", "after", "lie")


def broken_writer(n: int, error, mode: str):
    """A stand-in for _write_bytes (selftests of status and split): files before the n-th are written for real; the n-th
    "direct" - half of it straight into the file, then error; "mid" - half into its temporary file, then error; "after" -
    written for real, then error; "lie" - written short without an error (the check after the write must catch it)."""
    calls = [0]

    def write(path: Path, data: bytes) -> None:
        calls[0] += 1
        if calls[0] != n:
            _replace_bytes(path, data)
            return
        if mode == "direct":
            path.write_bytes(data[:len(data) // 2])
        elif mode == "mid":
            tmp_of(path).write_bytes(data[:len(data) // 2])
        elif mode == "after":
            _replace_bytes(path, data)
        else:
            _replace_bytes(path, data[:-2])
            return
        raise error(f"test {error.__name__} on file {n} ({mode})")

    return write


def leftovers(root: Path) -> list[str]:
    """Temporary files of write_batch left anywhere under root."""
    return [rel(root, p) for p in root.rglob("*.tmp-*")]


def with_writer(writer, action):
    """Runs action() with _write_bytes replaced; returns (result, the exception it raised or None)."""
    real = globals()["_write_bytes"]
    globals()["_write_bytes"] = writer
    try:
        return action(), None
    except BaseException as e:  # the selftest wants to see a KeyboardInterrupt come out, not to stop on it
        return None, e
    finally:
        globals()["_write_bytes"] = real


def selftest(ck, tmp: Path, main=None) -> None:
    """Adds the archive cases to dev_docs.py selftest through its ck(name, ok)."""
    d1 = datetime.date(2026, 12, 21)
    d2 = datetime.date(2026, 12, 30)

    def write_raw(root: Path, name: str, text: str) -> None:
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(text.replace("\n", "\r\n").encode("utf-8"))

    def snap(root: Path) -> dict:
        return {rel(root, p): p.read_bytes() for p in sorted(root.rglob("*")) if p.is_file()}

    def go(root: Path, today, dry=False):
        out = []
        code = run(root, today, dry, out.append)
        return code, out

    def checked(root: Path):
        fails, total, out = [], [0], []

        def verdict(ok, message):
            total[0] += 1
            if not ok:
                fails.append(message)

        check(root, verdict, out.append)
        return fails, total[0]

    def lines_of(root: Path, name: str) -> list[str]:
        path = root / name
        return read_lines(path) if path.is_file() else []

    def copy(src: Path, name: str) -> Path:
        dst = tmp / name
        shutil.copytree(src, dst)
        return dst

    def edit(root: Path, name: str, old: str, new: str) -> None:
        path = root / name
        text = path.read_bytes().decode("utf-8")
        path.write_bytes(text.replace(old, new, 1).encode("utf-8"))

    # dates and words
    ck("status: DD.MM with a letter after it", [t for _, t, _ in header_dates(["### Core 06.11b, 12.12e"], d1)] == ["06.11", "12.12"])
    ck("status: 5.5.3, 1.10.15 and 31.02 are not dates", header_dates(["x 5.5.3 y 1.10.15 z 31.02"], d1) == [])
    ck("status: a DD.MM later than today is last year", header_dates(["28.12"], d1)[0][0] == datetime.date(2025, 12, 28))
    ck("status: a date older than 400 days is dropped", header_dates(["2025-10-01"], d1) == [] and len(header_dates(["2025-11-20"], d1)) == 1)
    ck("status: the latest date of a heading, not the first", block_date(["### A 30.11 → 08.12"], d1)[0] == datetime.date(2026, 12, 8))
    ck("status: [ ] in backticks is not an item", open_count("a `[ ]` b [ ] c [ ]") == 2 and open_count("`[ ]` only") == 0)
    ck("status: arguments", parse_args([]) == (None, False) and parse_args(["--dry-run", "--today", "2026-12-21"]) == (d1, True)
        and parse_args(["--today=2026-12-21"]) == (d1, False) and parse_args(["--today"]) is None
        and parse_args(["--today", "2026-13-01"]) is None and parse_args(["--dry-run", "--dry-run"]) is None and parse_args(["x"]) is None)
    if main is not None:
        usage = []
        ck("status: wrong arguments exit 2", main(["status", "--bogus"], usage.append) == 2 and main(["status", "--today", "21.12"], usage.append) == 2)

    pristine = tmp / "pristine"
    write_raw(pristine, STATUS.as_posix(), FIXTURE_STATUS)
    old = read_lines(pristine / STATUS)
    tail = old[old.index(NEXT_TITLE):]
    clean = snap(pristine)

    # dry run
    base = copy(pristine, "base")
    code, out = go(base, d1, dry=True)
    ck("status: dry-run writes nothing", code == 0 and snap(base) == clean)
    ck("status: dry-run plan line", out[-1:] == ["DEV DOCS STATUS PLAN archive=9 stay=5 journal=4 open=5"])

    def plan_line(text: str) -> str:
        return next((line for line in out if text in line and not line.startswith(("SUSPECT", "journal"))), "")

    ck("status: plan - container head parent-kept", " parent-kept  2026-11 " in plan_line("разбор Claude 2026-11-05)"))
    ck("status: plan - cutoff day stays", " stay " in plan_line("Core 07.12 — фиксы по прогону"))
    ck("status: plan - latest date stays", " stay " in plan_line("Разбор 30.11 → 08.12"))
    ck("status: plan - 06.12c goes to December", " archive      2026-12 " in plan_line("Core 06.12c — Разлом закрыт"))
    ck("status: plan - 28.12 goes to last year", " archive      2025-12 " in plan_line("Прогон 28.12 (прошлый год)"))
    ck("status: plan - undated stays", " undated-stay " in plan_line("Недатированный раздел")
        and " undated-stay " in plan_line("Подраздел без даты"))
    ck("status: plan - inherited date", "«01.12»" in plan_line("Core 01.12 — подраздел с датой")
        and "головы" not in plan_line("Core 01.12 — подраздел с датой"))
    ck("status: plan - three-line heading is one block", " archive      2026-11 " in plan_line("Core 18.11b — живые разговоры"))
    ck("status: plan - date of the head", "«2026-11-05» головы" in plan_line("Без даты в заголовке")
        and " archive      2026-11 " in plan_line("Без даты в заголовке"))
    ck("status: plan - journal groups", any(line.startswith("journal  2026-11-19..2026-11-05  archive      2026-11  записей 2") for line in out))
    ck("status: suspects named", any(line.startswith("SUSPECT undated") and "Недатированный" in line for line in out)
        and any(line.startswith("SUSPECT not-first") and "30.11 → 08.12" in line for line in out))

    # first run
    code, out = go(base, d1)
    ck("status: first run", code == 0 and out[-1:] == ["DEV DOCS STATUS archived=9 journal=4 open=5"])
    names = sorted(p.name for p in (base / ARCHIVE).glob("*")) if (base / ARCHIVE).is_dir() else []
    ck("status: month files and open.md", names == ["2025-12.md", "2026-10.md", "2026-11.md", "2026-12.md", OPEN_NAME])
    crlf = True
    for path in [base / STATUS] + sorted((base / ARCHIVE).glob("*")):
        data = path.read_bytes()
        crlf &= data.count(b"\n") == data.count(b"\r\n") and data.endswith(b"\r\n") and not data.endswith(b"\r\n\r\n")
        crlf &= not data.startswith(b"\xef\xbb\xbf")
    ck("status: CRLF, no BOM, one final line end", crlf)
    st = lines_of(base, STATUS.as_posix())
    ck("status: next session untouched", st[st.index(NEXT_TITLE):] == tail if NEXT_TITLE in st else False)
    ck("status: parent kept above its staying subsections", PARENT in st and "### Core 07.12 — фиксы по прогону" in st
        and st.index(PARENT) < st.index("### Core 07.12 — фиксы по прогону") and "Container head text." not in st)
    ck("status: archived blocks left STATUS.md", "### Core 06.12c — Разлом закрыт" not in st and "## Код в блоке (2026-11-20)" not in st
        and "## not a heading" not in st)
    ck("status: undated stays", "## Недатированный раздел" in st and "### Подраздел без даты" in st and BOX in st)
    ck("status: index before the journal", INDEX_TITLE in st and BEGIN in st and JOURNAL_TITLE in st
        and st.index(INDEX_TITLE) < st.index(BEGIN) < st.index(END) < st.index(JOURNAL_TITLE))
    ck("status: journal head and new entries stay", "Шапка журнала: новые записи сверху." in st and "- 2026-12-07 — Decision on the cutoff day." in st
        and not any(line.startswith("- 2026-12-06") for line in st))
    ck("status: the blank line closing the journal stays", "- 2026-12-07 — Decision on the cutoff day." in st
        and st[st.index("- 2026-12-07 — Decision on the cutoff day.") + 1:st.index("- 2026-12-07 — Decision on the cutoff day.") + 3] == ["", BOX])
    ck("status: index row and total", "| ноябрь 2026 | [2026-11.md](status/2026-11.md) | 2 | 5 | 2 |" in st
        and "Открытых пунктов на решение: 5 — `docs/status/open.md`." in st)
    nov = lines_of(base, "docs/status/2026-11.md")
    dec = lines_of(base, "docs/status/2026-12.md")
    head_nov = month_header((2026, 11))
    ck("status: month header", nov[:len(head_nov)] == head_nov and nov[0] == "# STATUS — архив, ноябрь 2026" and nov[1] == MARK)
    ck("status: journal of a month in order", nov[len(head_nov):len(head_nov) + 2] == ["- 2026-11-19/20 — Decision of two days.",
        "- 2026-11-05 (вечер) — Decision of 05.11."])
    ck("status: one copy of the parent per file", nov.count(PARENT) == 1 and dec.count(PARENT) == 1 and dec.count(BOX) == 1)
    ck("status: three-line heading moved whole", "### вспоминает, о себе — 5 %»," in nov
        and nov.index("### вспоминает, о себе — 5 %»,") == nov.index("### Core 18.11b — живые разговоры (квизы 18.11: «я пишу основу»,") + 1)
    ck("status: fenced ## stays inside its block", "## not a heading" in nov and nov.index("## Код в блоке (2026-11-20)") < nov.index("## not a heading"))
    ck("status: last year file", "## Прогон 28.12 (прошлый год)" in lines_of(base, "docs/status/2025-12.md"))
    new_all = Counter(line for line in StatusDoc(st).without_index() if line.strip())
    for path in sorted((base / ARCHIVE).glob("2*.md")):
        ym = tuple(int(x) for x in path.stem.split("-"))
        new_all.update(line for line in read_lines(path)[len(month_header(ym)):] if line.strip())
    old_all = Counter(line for line in old if line.strip())
    ck("status: no line lost", not (old_all - new_all))
    ck("status: only parent copies added", new_all - old_all == Counter({PARENT: 2, BOX: 1}))
    opened = lines_of(base, f"docs/status/{OPEN_NAME}")
    ck("status: open.md head", opened[:1] == [OPEN_TITLE] and "Открытых пунктов: 5." in opened)
    ck("status: open item with its continuation", "- [ ] **I1.** old open item" in opened
        and opened[opened.index("- [ ] **I1.** old open item") + 1:opened.index("- [ ] **I1.** old open item") + 3]
        == ["  continuation of I1", "    deeper continuation"])
    ck("status: two [ ] in a line - one record", opened.count("- Text with `[ ]` in code and [ ] **N8.** inline; [ ] **N9.** second.") == 1)
    ck("status: journal open point", "- Continuation with [ ] an open point in the journal." in opened and "### Журнал решений" in opened)
    ck("status: months and blocks in open.md", "## ноябрь 2026 — `docs/status/2026-11.md`" in opened
        and "### Core 06.11b — дорога всегда находится" in opened and "- [ ] open item of 06.12c" in opened)
    ck("status: next session and undated not listed", not any("next session item" in line or "stays here" in line for line in opened))
    fails, total = checked(base)
    ck("status: check ok after the run", not fails and total >= 10)
    after_one = snap(base)
    code, out = go(base, d1)
    ck("status: same day again - nothing to archive", code == 0 and out[-1:] == ["DEV DOCS STATUS nothing to archive"] and snap(base) == after_one)

    # check finds damages
    root = copy(base, "stale_open")
    edit(root, f"docs/status/{OPEN_NAME}", "Открытых пунктов: 5.", "Открытых пунктов: 4.")
    fails, _ = checked(root)
    ck("status: check catches a stale open.md", any("open.md устарел" in f for f in fails))
    code, out = go(root, d1)
    ck("status: status rebuilds open.md", code == 0 and out[-1:] == ["DEV DOCS STATUS nothing to archive"] and snap(root) == after_one)
    root = copy(base, "stale_index")
    edit(root, STATUS.as_posix(), "| 2 | 5 | 2 |", "| 2 | 5 | 3 |")
    fails, _ = checked(root)
    ck("status: check catches a stale index", any("индекс архива" in f and "устарел" in f for f in fails))
    code, _ = go(root, d1)
    ck("status: status rebuilds the index", code == 0 and snap(root) == after_one)
    root = copy(base, "wrong_month")
    edit(root, "docs/status/2026-11.md", "- 2026-11-05 (вечер) — Decision of 05.11.\r\n", "")
    edit(root, "docs/status/2026-12.md", "- 2026-12-06", "- 2026-11-05 (вечер) — Decision of 05.11.\r\n- 2026-12-06")
    fails, _ = checked(root)
    ck("status: check catches an entry of another month", any("2026-12.md" in f and "запись журнала" in f and "2026-11-05" in f for f in fails))
    root = copy(base, "wrong_block")
    edit(root, "docs/status/2026-12.md", "### Core 06.12c — Разлом закрыт", "### Core 06.11c — Разлом закрыт")
    fails, _ = checked(root)
    ck("status: check catches a block of another month", any("2026-12.md" in f and "Core 06.11c" in f for f in fails))
    root = copy(base, "extra_file")
    write_raw(root, "docs/status/notes.txt", "x\n")
    fails, _ = checked(root)
    ck("status: check catches an extra file", any("notes.txt" in f and "лишнее" in f for f in fails))
    root = copy(base, "bad_header")
    edit(root, "docs/status/2026-10.md", MARK, "<!-- other -->")
    fails, _ = checked(root)
    ck("status: check catches a changed header", any("2026-10.md" in f and "шапка" in f for f in fails))
    before = snap(root)
    code, out = go(root, d2)
    ck("status: status refuses a changed header", code == 1 and snap(root) == before and any("шапка" in line for line in out))
    fails, _ = checked(pristine)
    ck("status: check silent without an archive", fails == [])

    # a later run: journal entries on top, blocks at the end, no second copy of the parent
    later = copy(base, "later")
    dec_before = lines_of(later, "docs/status/2026-12.md")
    code, out = go(later, d2)
    ck("status: later run", code == 0 and out[-1:] == ["DEV DOCS STATUS archived=3 journal=1 open=0"])
    dec2 = lines_of(later, "docs/status/2026-12.md")
    head_dec = month_header((2026, 12))
    ck("status: later journal entry inserted on top", dec2[len(head_dec)] == "- 2026-12-07 — Decision on the cutoff day."
        and dec2[len(head_dec) + 1] == "- 2026-12-06 — Decision of 06.12, archived.")
    old_tail = dec_before[dec_before.index(BOX):]
    ck("status: old blocks kept, new ones appended", dec2[dec2.index(BOX):dec2.index(BOX) + len(old_tail)] == old_tail
        and dec2[-1] == "Stays: the latest date is 08.12." and "### Core 07.12 — фиксы по прогону" in dec2[dec2.index(BOX) + len(old_tail):])
    ck("status: parent copy not repeated", dec2.count(PARENT) == 1)
    st2 = lines_of(later, STATUS.as_posix())
    nov2 = lines_of(later, "docs/status/2026-11.md")
    ck("status: lone parent heading archived to its month", PARENT not in st2 and nov2[-1] == PARENT and nov2.count(PARENT) == 2)
    ck("status: later next session untouched", st2[st2.index(NEXT_TITLE):] == tail)
    fails, _ = checked(later)
    ck("status: check ok after the later run", not fails)

    # decisions in the archive leave open.md
    decided = copy(later, "decided")
    edit(decided, "docs/status/2026-10.md", "- [ ] **I1.**", "- [x] **I1.** (2026-12-30, owner: done)")
    edit(decided, "docs/status/2026-11.md", "[ ] **N8.**", "[-] **N8.** (2026-12-30, owner: dropped)")
    edit(decided, "docs/status/2026-12.md", "- [ ] open item of 06.12c", "- [>] open item of 06.12c (2026-12-30, owner: back to work)")
    fails, _ = checked(decided)
    ck("status: check catches open.md after decisions", any("open.md устарел" in f for f in fails))
    code, out = go(decided, d2)
    opened = lines_of(decided, f"docs/status/{OPEN_NAME}")
    st3 = lines_of(decided, STATUS.as_posix())
    ck("status: decisions leave the list", code == 0 and out[-1:] == ["DEV DOCS STATUS nothing to archive"]
        and not any("**I1.**" in line or "06.12c" in line for line in opened) and "Открытых пунктов: 2." in opened)
    ck("status: a line with one more [ ] stays listed", any("[-] **N8.**" in line and "**N9.**" in line for line in opened))
    ck("status: index total after decisions", "Открытых пунктов на решение: 2 — `docs/status/open.md`." in st3)
    fails, _ = checked(decided)
    ck("status: check ok after decisions", not fails)

    # a failed or interrupted write puts every file back (6 files: four months, open.md, STATUS.md last); a lossy plan is refused
    for mode in WRITE_MODES:
        for n in range(1, 7):
            root = copy(pristine, f"fail_{mode}{n}")
            out = []
            result, raised = with_writer(broken_writer(n, OSError, mode), lambda: run(root, d1, False, out.append))
            ck(f"status: write failure ({mode}) on file {n} - tree as before, no temporary file", result == 1 and raised is None
                and snap(root) == clean and not (root / ARCHIVE).exists() and not leftovers(root)
                and any("ОШИБКА ЗАПИСИ" in line for line in out))
    for mode in ("mid", "after"):
        for n in range(1, 7):
            root = copy(pristine, f"ctrlc_{mode}{n}")
            out = []
            result, raised = with_writer(broken_writer(n, KeyboardInterrupt, mode), lambda: run(root, d1, False, out.append))
            ck(f"status: Ctrl+C ({mode}) on file {n} - raised, tree as before, no temporary file", isinstance(raised, KeyboardInterrupt)
                and snap(root) == clean and not (root / ARCHIVE).exists() and not leftovers(root)
                and any(line.startswith("ПРЕРВАНО") for line in out))
    root = copy(base, "ctrlc_later")
    before = snap(root)
    out = []
    result, raised = with_writer(broken_writer(3, KeyboardInterrupt, "after"), lambda: run(root, d2, False, out.append))
    ck("status: Ctrl+C over an existing archive - old bytes back", isinstance(raised, KeyboardInterrupt) and snap(root) == before
        and not leftovers(root))

    # a move cut off between files: what is already in its month file is not moved twice
    for months in (("2025-12.md", "2026-10.md", "2026-11.md"), ("2026-11.md",), ("2026-12.md",)):
        root = copy(pristine, "repeat_" + "_".join(m[:7] for m in months))
        (root / ARCHIVE).mkdir(parents=True)
        for name in months:
            shutil.copyfile(base / ARCHIVE / name, root / ARCHIVE / name)
        before = snap(root)
        code, out = go(root, d1)
        refused = [line for line in out if line.startswith("ОТКАЗ")]
        named = [line for line in refused if "уже есть в docs/status/" in line]
        ck(f"status: repeat with {', '.join(months)} - refused, nothing written", code == 1 and snap(root) == before and named
            and all(any(m in line for m in months) for line in named) and any("прерванный прошлый перенос" in line for line in refused))
        if months == ("2026-11.md",):
            ck("status: repeat - a journal entry and a body kept under its parent are found", any("2026-11-19/20" in line for line in refused)
                and any("Разбор ночного прогона 30.10" in line and "2026-11.md" in line for line in refused))
        code, out = go(root, d1, dry=True)
        ck(f"status: repeat with {', '.join(months)} - dry-run names it", code == 1 and snap(root) == before
            and any(line.startswith("ПОВТОР:") for line in out))

    # a month file with an older header of the tool: check calls it stale, status puts the current one, body untouched
    def age(root: Path) -> None:
        for path in sorted((root / ARCHIVE).glob("2*.md")):
            ym = tuple(int(x) for x in path.stem.split("-"))
            mlines = read_lines(path)
            path.write_bytes(render(month_header(ym, OLD_MONTH_PARAS[0]) + mlines[len(month_header(ym)):]))

    root = copy(base, "stale_header")
    age(root)
    fails, _ = checked(root)
    ck("status: check catches a stale header in every month file", len([f for f in fails if "шапка архива устарела" in f]) == 4
        and not any("изменена" in f for f in fails))
    code, out = go(root, d1)
    ck("status: status replaces a stale header, nothing else", code == 0 and out[-1:] == ["DEV DOCS STATUS nothing to archive"]
        and snap(root) == after_one and any(line.startswith("status: пересобраны") and "2026-10.md" in line for line in out))
    fails, _ = checked(root)
    ck("status: check ok after the header fix", not fails)
    root = copy(base, "stale_later")
    age(root)
    code, _ = go(root, d2)
    ck("status: a later run over stale headers = the later run", code == 0 and snap(root) == snap(later))
    root = copy(pristine, "lossy")
    real_payload = globals()["_payload"]
    globals()["_payload"] = lambda item, lines: real_payload(item, lines)[:-1] if item.kind == "sub" else real_payload(item, lines)
    try:
        code, out = go(root, d1)
    finally:
        globals()["_payload"] = real_payload
    ck("status: a lossy plan is refused, nothing written", code == 1 and snap(root) == clean and any("с потерями" in line for line in out))
    root = tmp / "no_next"
    write_raw(root, STATUS.as_posix(), FIXTURE_STATUS.replace(NEXT_TITLE, "## Другое"))
    before = snap(root)
    code, out = go(root, d1)
    ck("status: no next session - refused", code == 1 and snap(root) == before and any(NEXT_TITLE in line for line in out))
    root = tmp / "two_journals"
    write_raw(root, STATUS.as_posix(), FIXTURE_STATUS.replace("## Недатированный раздел", JOURNAL_TITLE))
    code, _ = go(root, d1)
    ck("status: two journals - refused", code == 1)
