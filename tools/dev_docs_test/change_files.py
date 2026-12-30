"""The change journal for people: one pull request - one file docs/changes/<YYYY-MM-DD>-<branch>.md, and one line with a link to
it in docs/CHANGELOG.md. The detailed entries written into docs/CHANGELOG.md before the rule stay there as an archive.
Called by dev_docs.py:
  check     check(): the names of docs/changes, the title and the eight sections of every file (HEADINGS: all of them, once, in
            this order, none empty, no other "## "), one link to every file in docs/CHANGELOG.md, no link to a missing file, no
            detailed entry there newer than ARCHIVE_LAST
  selftest  selftest(): damages of a small tree
Code blocks are not read as headings, code blocks and code spans are not read as links. Any line ends.
"""
import datetime
import re
from pathlib import Path

CHANGES = Path("docs") / "changes"
JOURNAL = Path("docs") / "CHANGELOG.md"
README = "README.md"
NAME_FORM = "ГГГГ-ММ-ДД-<ветка>.md"

# The date of the last detailed entry written into docs/CHANGELOG.md before the rule came into force. When the rule is merged into
# dev, compare it with the last old entry there: an entry that got into dev meanwhile by the old way is an old one too.
ARCHIVE_LAST = datetime.date(2026, 12, 28)

HEADINGS = (
    "Коротко",
    "Что было и почему мешало",
    "Что стало",
    "Где в коде",
    "Как проверить самому",
    "Чем проверено, что не проверено",
    "Риски и как откатить",
    "На что смотреть при ревью",
)

NAME_RE = re.compile(r"([0-9]{4}-[0-9]{2}-[0-9]{2})-[a-z0-9]+(?:-[a-z0-9]+)*\.md")
TITLE_RE = re.compile(r"# +\S.*")
HEAD_RE = re.compile(r" {0,3}##(?:[ \t]+(.*))?")
ENTRY_RE = re.compile(r"([0-9]{4}-[0-9]{2}-[0-9]{2})(?![0-9])")
LINK_RE = re.compile(r"\(changes/([^()\s]+\.md)\)")
FENCE_RE = re.compile(r"\s*(`{3,}(?=[^`]*$)|~{3,})")
CODE_SPAN_RE = re.compile(r"`[^`]+`")
COMMENT_RE = re.compile(r"<!--.*?-->")
COMMENT_OPEN_RE = re.compile(r" {0,3}<!--")


# ---------------------------------------------------------------- text

def read_lines(path: Path) -> list[str]:
    text = path.read_bytes().decode("utf-8", errors="replace").removeprefix("\ufeff")
    return text.replace("\r\n", "\n").replace("\r", "\n").split("\n")


def marked(lines: list[str]) -> list[tuple[str, bool]]:
    """(line without HTML comments, is it a part of a code block) for every line."""
    rows = []
    fence = ""  # the marks that opened the code block
    comment = False
    for line in lines:
        if fence:
            rows.append((line, True))
            shut = line.strip()
            if len(shut) >= len(fence) and not shut.strip(fence[0]):
                fence = ""
            continue
        if comment:
            _, end, line = line.partition("-->")
            comment = not end
        line = COMMENT_RE.sub("", line)
        if COMMENT_OPEN_RE.match(line):  # the comment goes on in the next lines
            comment = True
            line = ""
        m = FENCE_RE.match(line)
        fence = m.group(1) if m else ""
        rows.append((line, bool(m)))
    return rows


def heading(line: str, code: bool):
    """The text of a "## " heading, None for any other line."""
    m = None if code else HEAD_RE.fullmatch(line)
    return (m.group(1) or "").strip() if m else None


def sections(rows: list[tuple[str, bool]]) -> list[tuple[str, bool]]:
    """(heading, is there a text under it) of every "## " section in the order of the file."""
    found = []
    for line, code in rows:
        title = heading(line, code)
        if title is not None:
            found.append((title, False))
        elif found and line.strip():
            found[-1] = (found[-1][0], True)
    return found


def real_date(text: str) -> bool:
    try:
        datetime.date.fromisoformat(text)
    except ValueError:
        return False
    return True


# ---------------------------------------------------------------- check

def check_file(path: Path, where: str, verdict) -> None:
    rows = marked(read_lines(path))
    verdict(bool(TITLE_RE.fullmatch(rows[0][0])), f"{where}: первая строка — не «# <заголовок>» — поправить")
    found = sections(rows)
    titles = [title for title, _ in found]
    for title in HEADINGS:
        count = titles.count(title)
        verdict(count == 1, f"{where}: раздел «## {title}» — " + ("его нет — добавить" if count == 0 else f"{count} раза — оставить один"))
    present = [title for title in dict.fromkeys(titles) if title in HEADINGS]
    expected = [title for title in HEADINGS if title in titles]
    misplaced = next((title for title, right in zip(present, expected) if title != right), "")
    verdict(not misplaced, f"{where}: разделы не в том порядке: «## {misplaced}» не на своём месте — порядок: {', '.join(HEADINGS)}")
    extra = [title for title in titles if title not in HEADINGS]
    verdict(not extra, f"{where}: лишний раздел «## {'», «## '.join(extra)}» — в файле только восемь разделов, свой подзаголовок — «### »")
    empty = [title for title, filled in found if title in HEADINGS and not filled]
    verdict(not empty, f"{where}: пустой раздел «## {'», «## '.join(empty)}» — написать, хотя бы «нет»")


def check(root: Path, verdict, log=print) -> None:
    """Adds the checks of the change journal to dev_docs.py check; silent when there is no docs/changes."""
    folder = root / CHANGES
    if not folder.is_dir():
        return
    on_disk = set()
    names = []
    for path in sorted(folder.iterdir()):
        where = path.relative_to(root).as_posix()
        if path.is_dir():
            verdict(False, f"{where}/: подпапка — файлы лежат прямо в {CHANGES.as_posix()}, один PR — один файл")
            continue
        on_disk.add(path.name)
        if path.name == README:
            continue
        m = NAME_RE.fullmatch(path.name)
        dated = bool(m) and real_date(m.group(1))
        verdict(dated, f"{where}: " + (f"даты {m.group(1)} не бывает" if m else
                f"имя файла — не «{NAME_FORM}» (латиница строчными, цифры, дефисы)") + " — переименовать")
        if dated:
            names.append(path.name)
            check_file(path, where, verdict)
    journal = root / JOURNAL
    where = JOURNAL.as_posix()
    links = []
    if journal.is_file():
        rows = marked(read_lines(journal))
        links = [name for line, code in rows if not code for name in LINK_RE.findall(CODE_SPAN_RE.sub("", line))]
        for name in names:
            count = links.count(name)
            verdict(count == 1, f"{where}: ссылок (changes/{name}) — {count}, а нужна одна — " + ("добавить строку" if count == 0 else "убрать лишние"))
        for name in dict.fromkeys(links):
            verdict(name in on_disk, f"{where}: ссылка (changes/{name}) — файла нет")
        for number, (line, code) in enumerate(rows, 1):
            m = ENTRY_RE.match(heading(line, code) or "")
            if m:
                verdict(m.group(1) <= ARCHIVE_LAST.isoformat(), f"{where}:{number}: подробная запись {m.group(1)} новее архива "
                        f"({ARCHIVE_LAST.isoformat()}) — подробная запись теперь пишется файлом {CHANGES.as_posix()}/<дата>-<ветка>.md, "
                        "а в CHANGELOG — одна строка со ссылкой")
    elif names:
        verdict(False, f"нет {where}, а файлов в {CHANGES.as_posix()} — {len(names)} — вернуть файл из git")
    log(f"check: журнал PR — файлов {len(names)}, ссылок {sum(name != README for name in links)}")


# ---------------------------------------------------------------- selftest

FIXTURE_FILES = ("2026-12-28-first.md", "2027-01-09-fix-2-roads.md")


def selftest(ck, tmp: Path) -> None:
    """Adds the change journal cases to dev_docs.py selftest through its ck(name, ok)."""
    first, second = FIXTURE_FILES
    old = ARCHIVE_LAST.isoformat()
    new = (ARCHIVE_LAST + datetime.timedelta(days=1)).isoformat()
    summary, before, after, code_place = HEADINGS[:4]

    def block(title: str, text: str = "Text.") -> str:
        return f"## {title}\n\n{text}\n\n"

    def body(titles=HEADINGS) -> str:
        return "# Title\n\nIntro.\n\n" + "".join(block(title) for title in titles)

    def write(root: Path, name: str, text: str, ends: str = "\r\n") -> None:
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(text.replace("\n", ends).encode("utf-8"))

    def journal(*links: str, entry: str = old) -> str:
        return ("# Journal\n\nHow to: `[name](changes/<date>-<branch>.md)`, [rules](changes/README.md).\n\n"
                + "".join(f"- [{link}](changes/{link}) - text\n" for link in links) + f"\n## {entry} — an old entry\n\nText.\n")

    def tree(name: str, ends: str = "\r\n") -> Path:
        root = tmp / name
        for file in FIXTURE_FILES:
            write(root, f"docs/changes/{file}", body(), ends)
        write(root, "docs/changes/README.md", "# How to write\n\n## Any heading\n", ends)
        write(root, "docs/CHANGELOG.md", journal(*FIXTURE_FILES), ends)
        return root

    def checked(root: Path):
        fails, total, out = [], [0], []

        def verdict(ok, message):
            total[0] += 1
            if not ok:
                fails.append(message)

        check(root, verdict, out.append)
        return fails, total[0], out

    def one(root: Path, *expect: str) -> bool:
        fails, _, _ = checked(root)
        return len(fails) == 1 and all(text in fails[0] for text in expect)

    green = ([], 2 * (1 + 1 + len(HEADINGS) + 3) + 2 + 3 + 1, ["check: журнал PR — файлов 2, ссылок 2"])
    ck("changes: check ok, CRLF", checked(tree("crlf")) == green)
    ck("changes: check ok, LF", checked(tree("lf", "\n")) == green)

    # names
    for mark, name, expect in (("name1", "notes.md", NAME_FORM), ("name2", "2026-02-30-x.md", "даты 2026-02-30 не бывает"),
            ("name3", "2026-12-28-Fix.md", NAME_FORM), ("name4", "2026-12-28.md", NAME_FORM), ("name5", "2026-12-28-a--b.md", NAME_FORM),
            ("name6", "2026-12-28-a_b.md", NAME_FORM), ("name7", "2026-12-28-x.txt", NAME_FORM), ("name8", "26-12-28-x.md", NAME_FORM)):
        root = tree(mark)
        write(root, f"docs/changes/{name}", body())
        ck(f"changes: file name {name} caught", one(root, f"docs/changes/{name}:", expect))
    root = tree("folder")
    write(root, "docs/changes/2026-12-28-sub.md/x.md", body())
    ck("changes: a folder inside caught", one(root, "docs/changes/2026-12-28-sub.md/", "подпапка"))

    # one file
    swapped = (summary, after, before) + HEADINGS[3:]
    for mark, text, expect in (
            ("title1", body().replace("# Title\n\n", "", 1), "первая строка"),
            ("title2", body().replace("# Title", "#  ", 1), "первая строка"),
            ("title3", body().replace("# Title", "## Title", 1), None),
            ("gone", body([title for title in HEADINGS if title != code_place]), f"«## {code_place}» — его нет"),
            ("last_gone", body(HEADINGS[:-1]), f"«## {HEADINGS[-1]}» — его нет"),
            ("order", body(swapped), f"не в том порядке: «## {after}»"),
            ("twice", body(HEADINGS + (summary,)), f"«## {summary}» — 2 раза"),
            ("empty", body().replace(block(before), f"## {before}\n\n  \n\n"), f"пустой раздел «## {before}»"),
            ("empty_last", body(HEADINGS[:-1]) + f"## {HEADINGS[-1]}\n", f"пустой раздел «## {HEADINGS[-1]}»"),
            ("comment", body().replace(block(after), block(after, "<!-- write here -->")), f"пустой раздел «## {after}»"),
            ("comment_long", body().replace(block(after), block(after, "<!-- write\n\nhere -->")), f"пустой раздел «## {after}»"),
            ("extra", body() + block("Ещё"), "лишний раздел «## Ещё»"),
            ("after_code", body().replace(block(after), block(after, "```\n## in code\n```\n\n## Ещё\n\nText.")), "лишний раздел «## Ещё»")):
        root = tree("file_" + mark)
        write(root, f"docs/changes/{second}", text)
        if expect is None:
            fails, _, _ = checked(root)
            ck("changes: a first line of level 2 is no title and an extra section", len(fails) == 2 and "первая строка" in fails[0]
                and "лишний раздел «## Title»" in fails[1])
            continue
        ck(f"changes: file damage {mark} caught", one(root, f"docs/changes/{second}:", expect))
    for mark, text in (("code", "```\n## in code\n```"), ("code_marks", "````md\n```\n## in code\n```\n## in code\n````"), ("tilde", "~~~\n```\n## in code\n~~~"),
            ("code_in_list", "- item:\n\n    ```\n## in code\n    ```"), ("level3", "### Part\n\nText.\n\n#### Part"),
            ("comment_and_text", "<!-- hint\n## in a comment\n-->\nText."), ("comment_mark_in_text", "The mark `<!--` opens a comment.")):
        root = tree("ok_" + mark)
        write(root, f"docs/changes/{second}", body().replace(block(after), block(after, text)))
        ck(f"changes: {mark} inside a section is allowed", checked(root) == green)

    # docs/CHANGELOG.md
    for mark, text, expect in (
            ("no_link", journal(first), f"(changes/{second}) — 0"),
            ("link_in_code", journal(first) + f"\n```\n(changes/{second})\n```\n", f"(changes/{second}) — 0"),
            ("link_twice", journal(first, second, second), f"(changes/{second}) — 2"),
            ("link_nowhere", journal(first, second, "2027-01-10-none.md"), "(changes/2027-01-10-none.md) — файла нет"),
            ("new_entry", journal(first, second, entry=new), f"подробная запись {new} новее архива")):
        root = tree(mark)
        write(root, "docs/CHANGELOG.md", text)
        ck(f"changes: journal damage {mark} caught", one(root, "docs/CHANGELOG.md", expect))
    root = tree("new_entry_line")
    write(root, "docs/CHANGELOG.md", journal(first, second, entry=new))
    line = journal(first, second, entry=new).split("\n").index(f"## {new} — an old entry") + 1
    ck("changes: a new entry in the journal - the line and the way out", one(root, f"docs/CHANGELOG.md:{line}:", "docs/changes/<дата>-<ветка>.md", "одна строка со ссылкой"))
    root = tree("no_journal")
    (root / "docs/CHANGELOG.md").unlink()
    ck("changes: no journal with files - one failure", one(root, "нет docs/CHANGELOG.md", "— 2 "))

    # nothing to check
    root = tmp / "no_folder"
    write(root, "docs/CHANGELOG.md", journal("2027-01-10-none.md", entry=new))
    ck("changes: check silent without docs/changes", checked(root) == ([], 0, []))
    root = tmp / "only_readme"
    write(root, "docs/changes/README.md", "# How to write\n")
    ck("changes: only README.md and no journal is fine", checked(root) == ([], 0, ["check: журнал PR — файлов 0, ссылок 0"]))
