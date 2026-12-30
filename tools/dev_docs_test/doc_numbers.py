"""Numbers of ADRs and architecture sections: every role takes new numbers from its own range, so two people working at the
same time never take one number.
Called by dev_docs.py:
  check     check(): the names of docs/adr, one file per number, the number is an old one or lies in a range of ROLES, the first
            line of an ADR names the same number; the leading number of an architecture section is not above SECTION_LAST
  next      run(): the next free ADR and section number of every role, by the working tree, the other working folders of
            the clone (git worktree) and every branch (refs/heads, refs/remotes); read only, the network is not touched
  selftest  selftest(): damages of a small tree, a temporary git repository with two branches, roles, no clone
Gaps between numbers are normal and never filled: a skipped number may live in a closed pull request.
The role of a machine is the git key ROLE_KEY of the clone; no key means the author.
"""
import os
import re
import shutil
import subprocess
from pathlib import Path

ADRS = Path("docs") / "adr"
SECTIONS = Path("docs") / "architecture"
TOOL = "python tools/dev_docs_test/dev_docs.py next"
ROLE_KEY = "l2sp.role"

# The last ADR number taken before the ranges came into force; 0001..ADR_LEGACY_LAST stay as they are. When the rule is merged
# into dev, compare it with the last number there: an ADR that got into dev meanwhile by the old numbering is an old one too.
ADR_LEGACY_LAST = 147
# (value of ROLE_KEY, who, first ADR, last ADR, leading number of the sections). 0000, 1000, 2000, 3000 and 4000+ are not used.
ROLES = (
    ("author", "автор", 1001, 1999, 18),
    ("copy-owner", "владелец копии", 2001, 2999, 19),
    ("participant", "третий участник", 3001, 3999, 20),
)
SECTION_LAST = max(role[4] for role in ROLES)

GIT = "git"
GIT_SECONDS = 60  # seconds: one git call
# Set by git itself for its hooks: with them "git -C <root>" would answer about another repository.
GIT_ENV_DROP = ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_COMMON_DIR", "GIT_OBJECT_DIRECTORY", "GIT_PREFIX")

ADR_FILE_RE = re.compile(r"ADR-(\d{4})-.+\.md")
ADR_HEAD_RE = re.compile(r"# ADR-(\d{4})(?!\d)")
ADR_TAKEN_RE = re.compile(r"ADR-(\d{4})(?!\d)")
SECTION_FILE_RE = re.compile(r"(\d+)([a-z]*)-.+\.md")


# ---------------------------------------------------------------- numbers

def ranges_text() -> str:
    return ", ".join(f"{who} {first}–{last}" for _, who, first, last, _ in ROLES)


def adr_allowed(number: int) -> bool:
    return 1 <= number <= ADR_LEGACY_LAST or any(first <= number <= last for _, _, first, last, _ in ROLES)


def next_adr(names, first: int, last: int):
    """The largest number of the range + 1, the first one of an empty range, None when the range is used up."""
    taken = [int(m.group(1)) for m in map(ADR_TAKEN_RE.match, names) if m]
    top = max((n for n in taken if first <= n <= last), default=first - 1)
    return top + 1 if top < last else None


def next_suffix(suffix: str) -> str:
    """'' -> a -> ... -> z -> za -> ... -> zz -> zza."""
    if not suffix or suffix.endswith("z"):
        return suffix + "a"
    return suffix[:-1] + chr(ord(suffix[-1]) + 1)


def next_section(names, lead: int) -> str:
    taken = [m.group(2) for m in map(SECTION_FILE_RE.fullmatch, names) if m and int(m.group(1)) == lead]
    if not taken:
        return str(lead)
    return str(lead) + next_suffix(max(taken, key=lambda s: (len(s), s)))


# ---------------------------------------------------------------- check

def first_line(path: Path) -> str:
    lines = path.read_bytes().decode("utf-8", errors="replace").removeprefix("\ufeff").splitlines()
    return lines[0] if lines else ""


def check(root: Path, verdict, log=print) -> None:
    """Adds the number checks to dev_docs.py check; silent when there is no docs/adr."""
    folder = root / ADRS
    if not folder.is_dir():
        return
    owner = {}
    adrs = 0
    for path in sorted(folder.glob("*.md")):
        where = path.relative_to(root).as_posix()
        adrs += 1
        m = ADR_FILE_RE.fullmatch(path.name)
        verdict(bool(m), f"{where}: имя файла — не «ADR-NNNN-<тема>.md» (четыре цифры) — переименовать")
        if not m:
            continue
        num = m.group(1)
        verdict(num not in owner, f"номер ADR-{num} у двух файлов: {owner.get(num)} и {path.name} — новому дать свободный номер "
                f"(`{TOOL}`), поправить ссылки на него")
        owner.setdefault(num, path.name)
        verdict(adr_allowed(int(num)), f"{where}: номер {num} — не старый (0001–{ADR_LEGACY_LAST:04d}) и не из диапазонов "
                f"({ranges_text()}) — взять свой номер: `{TOOL}`")
        head = ADR_HEAD_RE.match(first_line(path))
        verdict(bool(head) and head.group(1) == num, f"{where}: первая строка — "
                + (f"ADR-{head.group(1)}" if head else "не «# ADR-NNNN…»") + f", а в имени файла {num} — свести номера руками")
    sections = 0
    for path in sorted((root / SECTIONS).glob("*.md")):
        m = SECTION_FILE_RE.fullmatch(path.name)
        if not m:
            continue  # the name of a section file is checked by dev_docs.check
        sections += 1
        verdict(int(m.group(1)) <= SECTION_LAST, f"{path.relative_to(root).as_posix()}: раздел {m.group(1)}{m.group(2)} — ведущее число больше "
                f"{SECTION_LAST} ({', '.join(f'{who} — {lead}' for _, who, _, _, lead in ROLES)}) — взять свой номер: `{TOOL}`")
    log(f"check: номера — ADR проверено {adrs}, разделов {sections}")


# ---------------------------------------------------------------- branches

class NoBranches(Exception):
    """The branches of the clone were not read; the text says why."""


def git_env() -> dict:
    env = {name: value for name, value in os.environ.items() if name.upper() not in GIT_ENV_DROP}
    env["LC_ALL"] = "C"
    env["GIT_NO_LAZY_FETCH"] = "1"  # a partial clone must not go to the network for a missing tree
    return env


def git(root: Path, *args: str, data: bytes = b""):
    try:
        return subprocess.run([GIT, "-C", str(root), *args], input=data, capture_output=True, timeout=GIT_SECONDS, env=git_env())
    except FileNotFoundError:
        raise NoBranches("git не найден") from None
    except (OSError, subprocess.SubprocessError) as e:
        raise NoBranches(f"git не ответил ({e})") from None


def git_ok(root: Path, *args: str, data: bytes = b"") -> bytes:
    done = git(root, *args, data=data)
    if done.returncode != 0:
        text = done.stderr.decode("utf-8", errors="replace").strip()
        if "not a git repository" in text:
            raise NoBranches("это не git-клон")
        raise NoBranches(f"git {args[0]}: " + (text.splitlines()[0] if text else f"код {done.returncode}"))
    return done.stdout


def read_role(root: Path) -> str:
    """The value of ROLE_KEY of this clone, "" when there is no key."""
    done = git(root, "config", "--local", "--get", ROLE_KEY)
    return done.stdout.decode("utf-8", errors="replace").strip() if done.returncode == 0 else ""


def tree_names(data: bytes, hash_bytes: int) -> list[str]:
    """Names of a raw git tree object: "<mode> <name>\\0<hash>" one after another."""
    names = []
    at = 0
    while at < len(data):
        space = data.index(b" ", at)
        end = data.index(b"\0", space)
        names.append(data[space + 1:end].decode("utf-8", errors="replace"))
        at = end + 1 + hash_bytes
    return names


def branch_names(root: Path):
    """(ADR names, section names, number of branches, number of different folder trees) of every local and remote branch.
    Four git calls whatever the number of branches; a folder that is the same on many branches is read once."""
    if git_ok(root, "rev-parse", "--show-prefix").strip():
        raise NoBranches("это не корень git-клона, а папка внутри другого репозитория")
    refs = git_ok(root, "for-each-ref", "--format=%(objectname) %(symref)", "refs/heads", "refs/remotes").decode("ascii", errors="replace")
    rows = [line.split(" ", 1) for line in refs.splitlines()]
    branches = sum(1 for row in rows if not row[1])  # origin/HEAD is another name of a branch
    commits = sorted({row[0] for row in rows})
    if not commits:
        raise NoBranches("в клоне нет ни одной ветки")
    asked = [(commit, what) for commit in commits for what in ("^{tree}", f":{ADRS.as_posix()}", f":{SECTIONS.as_posix()}")]
    answer = git_ok(root, "cat-file", "--batch-check=%(objectname) %(objecttype)",
                    data="".join(f"{commit}{what}\n" for commit, what in asked).encode("ascii")).decode("utf-8", errors="replace").splitlines()
    if len(answer) != len(asked):
        raise NoBranches("git cat-file ответил не на все запросы")
    trees = {}  # tree of a folder -> which folder
    for (commit, what), line in zip(asked, answer):
        found = line.endswith(" tree")
        if what == "^{tree}":
            if not found:
                raise NoBranches(f"в клоне нет дерева коммита {commit[:10]} (неполный клон)")
        elif found:
            trees.setdefault(line.split(" ")[0], what[1:])
    data = git_ok(root, "cat-file", "--batch", data="".join(tree + "\n" for tree in trees).encode("ascii")) if trees else b""
    names = {ADRS.as_posix(): set(), SECTIONS.as_posix(): set()}
    at = 0
    for tree, folder in trees.items():
        end = data.find(b"\n", at)
        head = data[at:end].split(b" ")
        if end < 0 or len(head) != 3 or head[1] != b"tree":
            raise NoBranches(f"в клоне нет дерева {tree[:10]} папки {folder} (неполный клон)")
        size = int(head[2])
        names[folder].update(tree_names(data[end + 1:end + 1 + size], len(tree) // 2))
        at = end + 1 + size + 1
    return names[ADRS.as_posix()], names[SECTIONS.as_posix()], branches, len(trees)


def other_folders(root: Path) -> list[Path]:
    """The other working folders of this clone (git worktree): a number taken there and not committed yet is on no branch."""
    lines = git_ok(root, "worktree", "list", "--porcelain").decode("utf-8", errors="replace").splitlines()
    paths = [Path(line[len("worktree "):]) for line in lines if line.startswith("worktree ")]
    here = root.resolve()
    return [path for path in paths if path.is_dir() and path.resolve() != here]


# ---------------------------------------------------------------- next

def folder_names(folder: Path) -> set[str]:
    return {path.name for path in folder.iterdir()} if folder.is_dir() else set()


def run(root: Path, log=print) -> int:
    adrs = folder_names(root / ADRS)
    sections = folder_names(root / SECTIONS)
    problems = []
    role = None  # not known without a clone
    try:
        branch_adrs, branch_sections, branches, trees = branch_names(root)
        beside = other_folders(root)
        adrs |= branch_adrs.union(*(folder_names(folder / ADRS) for folder in beside))
        sections |= branch_sections.union(*(folder_names(folder / SECTIONS) for folder in beside))
        source = f"рабочее дерево, соседних рабочих папок {len(beside)}, веток {branches} (разных папок {trees})"
        role = read_role(root)
    except NoBranches as e:
        source = "только рабочее дерево"
        problems.append(f"ВЕТКИ НЕ ПРОЧИТАНЫ: {e}; номера — только по рабочему дереву, номер может быть занят на другой ветке")
    mine = "author" if role == "" else role
    if role and role not in [r[0] for r in ROLES]:
        problems.append(f"роль этой машины не понята: {ROLE_KEY} = «{role}», а бывает {', '.join(r[0] for r in ROLES)}")
    width = max(len(r[1]) for r in ROLES)
    for key, who, first, last, lead in ROLES:
        number = next_adr(adrs, first, last)
        if number is None:
            problems.append(f"диапазон ADR исчерпан: {who} {first}–{last} — номер {last} занят; новый диапазон — решение владельца")
        mark = ""
        if key == mine:
            mark = f"  <- эта машина ({ROLE_KEY} = {role})" if role else f"  <- эта машина (ключа {ROLE_KEY} нет — автор)"
        shown = f"ADR-{number:04d}" if number is not None else "нет номера"
        log(f"{who:<{width}}  {shown:<10}  раздел {next_section(sections, lead)}{mark}")
    log(f"next: прочитано {source}")
    for problem in problems:
        log(problem)
    log("Сначала выполнить `git fetch origin`, затем эту команду: сама она в сеть не ходит и видит только рабочие папки этого клона и уже скачанные ветки.")
    return 1 if problems else 0


# ---------------------------------------------------------------- selftest

FIXTURE_ADRS = ("ADR-0001-old.md", f"ADR-{ADR_LEGACY_LAST:04d}-last-old.md", "ADR-1001-author.md", "ADR-2001-copy-owner.md", "ADR-3001-participant.md")
FIXTURE_SECTIONS = ("01-first.md", "18-life.md", "18z-late.md", "18zb-later.md", "19-launcher.md")


def selftest(ck, tmp: Path, main=None) -> None:
    """Adds the number cases to dev_docs.py selftest through its ck(name, ok)."""
    def write(root: Path, name: str, text=None) -> None:
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(((f"# {path.name[:8]}. Title" if text is None else text) + "\r\n").encode("utf-8"))

    def tree(name: str) -> Path:
        root = tmp / name
        for adr in FIXTURE_ADRS:
            write(root, f"docs/adr/{adr}")
        for section in FIXTURE_SECTIONS:
            write(root, f"docs/architecture/{section}", "## section")
        return root

    def checked(root: Path):
        fails, total, out = [], [0], []

        def verdict(ok, message):
            total[0] += 1
            if not ok:
                fails.append(message)

        check(root, verdict, out.append)
        return fails, total[0], out

    def go(root: Path):
        out = []
        return run(root, out.append), out

    def row(out: list[str], who: str) -> str:
        return next((line for line in out if line.startswith(who + " ")), "")

    def gives(out: list[str], who: str, adr: str, section: str) -> bool:
        return row(out, who).split("  <- ")[0].split() == who.split() + [adr, "раздел", section]

    # numbers
    ck("numbers: suffixes", [next_suffix(s) for s in ("", "a", "y", "z", "za", "zy", "zz", "zzzzg")]
        == ["a", "b", "z", "za", "zb", "zz", "zza", "zzzzh"])
    ck("numbers: the largest suffix is by length, then letters", next_section(["18z-a.md", "18b-b.md", "18za-c.md", "19-d.md"], 18) == "18zb"
        and next_section(["18z-a.md", "18ab-b.md"], 18) == "18ac"
        and next_section(["18zz-a.md"], 18) == "18zza" and next_section(["18zz-a.md"], 20) == "20")
    ck("numbers: gaps are not filled", next_adr(["ADR-1001-a.md", "ADR-1007-b.md", "ADR-2005-c.md"], 1001, 1999) == 1008)
    ck("numbers: an empty range gives its first number", next_adr([f"ADR-{ADR_LEGACY_LAST:04d}-a.md", "ADR-1000-b.md"], 1001, 1999) == 1001)
    ck("numbers: a used up range gives none", next_adr(["ADR-1999-a.md"], 1001, 1999) is None and next_adr(["ADR-1998-a.md"], 1001, 1999) == 1999)
    ck("numbers: allowed", [n for n in (0, 1, ADR_LEGACY_LAST, ADR_LEGACY_LAST + 1, 1000, 1001, 1999, 2000, 2001, 2999, 3000, 3001, 3999, 4000, 4001)
        if adr_allowed(n)] == [1, ADR_LEGACY_LAST, 1001, 1999, 2001, 2999, 3001, 3999])

    # check
    fails, total, out = checked(tree("green"))
    ck(f"numbers: check ok on 0001, {ADR_LEGACY_LAST:04d}, 1001, 2001, 3001", not fails and total == 4 * len(FIXTURE_ADRS) + len(FIXTURE_SECTIONS)
        and out == ["check: номера — ADR проверено 5, разделов 5"])
    root = tree("twice")
    write(root, "docs/adr/ADR-1001-other.md")
    fails, _, _ = checked(root)
    ck("numbers: a repeated number names both files", len(fails) == 1 and "ADR-1001-author.md" in fails[0] and "ADR-1001-other.md" in fails[0])
    for number in (f"{ADR_LEGACY_LAST + 1:04d}", "0000", "1000", "2000", "3000", "4001"):
        root = tree("range" + number)
        write(root, f"docs/adr/ADR-{number}-x.md")
        fails, _, _ = checked(root)
        ck(f"numbers: {number} is out of the ranges", len(fails) == 1 and f"номер {number} " in fails[0] and TOOL in fails[0])
    for mark, name in (("name1", "ADR-145-x.md"), ("name2", "ADR-1002.md"), ("name3", "notes.md"), ("name4", "ADR-10020-x.md")):
        root = tree(mark)
        write(root, f"docs/adr/{name}")
        fails, _, _ = checked(root)
        ck(f"numbers: file name {name} caught", len(fails) == 1 and name in fails[0] and "ADR-NNNN" in fails[0])
    for mark, text, expect in (("head1", "# ADR-1003. Title", "ADR-1003"), ("head2", "Title", "не «# ADR-NNNN…»"), ("head3", "# ADR-10020. T", "не «# ADR-NNNN…»")):
        root = tree(mark)
        write(root, "docs/adr/ADR-1002-x.md", text)
        fails, _, _ = checked(root)
        ck(f"numbers: first line «{text}» of ADR-1002 caught", len(fails) == 1 and expect in fails[0] and "1002" in fails[0])
    root = tree("section")
    write(root, "docs/architecture/20-ok.md", "## 20. ok")
    ck("numbers: section 20 is allowed", not checked(root)[0])
    write(root, "docs/architecture/21a-bad.md", "## 21a. bad")
    fails, _, _ = checked(root)
    ck("numbers: section 21a caught", len(fails) == 1 and "раздел 21a" in fails[0] and TOOL in fails[0])
    root = tmp / "no_adr"
    write(root, "docs/architecture/21-x.md", "## 21. x")
    ck("numbers: check silent without docs/adr", checked(root) == ([], 0, []))
    if main is not None:
        usage = []
        ck("numbers: next takes no arguments", main(["next", "extra"], usage.append) == 2)

    # next without git
    real = globals()["GIT"]
    globals()["GIT"] = "no-such-git-here"
    try:
        code, out = go(tree("no_git"))
    finally:
        globals()["GIT"] = real
    ck("numbers: next without git - by the tree, code 1", code == 1 and gives(out, "автор", "ADR-1002", "18zc")
        and gives(out, "владелец копии", "ADR-2002", "19a") and gives(out, "третий участник", "ADR-3002", "20")
        and any("ВЕТКИ НЕ ПРОЧИТАНЫ: git не найден" in line and "может быть занят" in line for line in out)
        and not any("эта машина" in line for line in out))

    if shutil.which(GIT) is None:
        print("SKIP: numbers: next with branches - no git in PATH")
        return

    def in_repo(root: Path, *args: str) -> None:
        # name and mail only for this call; hooks, signing and line ends of the user's own git settings do not take part
        done = git(root, "-c", "user.name=selftest", "-c", "user.email=selftest@example.invalid", "-c", "commit.gpgsign=false",
                   "-c", "core.hooksPath=no-hooks", "-c", "core.autocrlf=false", *args)
        if done.returncode != 0:
            raise RuntimeError(f"git {' '.join(args)}: {done.stderr.decode('utf-8', errors='replace')}")

    code, out = go(tree("no_clone"))
    ck("numbers: next outside a clone - by the tree, code 1", code == 1 and gives(out, "автор", "ADR-1002", "18zc")
        and any("ВЕТКИ НЕ ПРОЧИТАНЫ" in line for line in out) and "git fetch origin" in out[-1])

    root = tree("repo")
    in_repo(root, "init", "-q", "-b", "one")
    code, out = go(root)
    ck("numbers: next in a clone without branches - code 1", code == 1 and any("нет ни одной ветки" in line for line in out))
    in_repo(root, "add", "-A")
    in_repo(root, "commit", "-q", "-m", "one")
    code, out = go(root)
    ck("numbers: next with one branch", code == 0 and gives(out, "автор", "ADR-1002", "18zc") and gives(out, "третий участник", "ADR-3002", "20")
        and "git fetch origin" in out[-1])
    ck("numbers: no key - the author's line is marked", "эта машина" in row(out, "автор") and sum("эта машина" in line for line in out) == 1)
    in_repo(root, "checkout", "-q", "-b", "two")
    write(root, "docs/adr/ADR-1005-two.md")
    write(root, "docs/architecture/18zz-two.md", "## 18zz. two")
    write(root, "docs/architecture/20-two.md", "## 20. two")
    in_repo(root, "add", "-A")
    in_repo(root, "commit", "-q", "-m", "two")
    in_repo(root, "checkout", "-q", "one")
    ck("numbers: the other branch is not in the tree", not (root / "docs/adr/ADR-1005-two.md").exists())
    code, out = go(root)
    ck("numbers: a number taken only on another branch is skipped", code == 0 and gives(out, "автор", "ADR-1006", "18zza")
        and gives(out, "третий участник", "ADR-3002", "20a") and any("веток 2 (разных папок 4)" in line for line in out))
    in_repo(root, "update-ref", "refs/remotes/origin/two", "two")
    in_repo(root, "symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/two")
    in_repo(root, "branch", "-q", "-D", "two")
    code, out = go(root)
    ck("numbers: a remote branch counts, HEAD and the same trees do not count twice", code == 0 and gives(out, "автор", "ADR-1006", "18zza")
        and any("веток 2 (разных папок 4)" in line for line in out))
    write(root, "docs/adr/ADR-2004-draft.md")
    code, out = go(root)
    ck("numbers: a file not committed yet counts", code == 0 and gives(out, "владелец копии", "ADR-2005", "19a"))
    beside = tmp / "beside"
    in_repo(root, "worktree", "add", "-q", "-b", "three", str(beside))
    write(beside, "docs/adr/ADR-3007-beside.md")
    write(beside, "docs/architecture/20c-beside.md", "## 20c. beside")
    code, out = go(root)
    ck("numbers: a file not committed yet in another working folder counts", code == 0 and gives(out, "третий участник", "ADR-3008", "20d")
        and any("соседних рабочих папок 1," in line for line in out))
    code, out = go(beside)
    ck("numbers: and the other way round", code == 0 and gives(out, "владелец копии", "ADR-2005", "19a")
        and gives(out, "третий участник", "ADR-3008", "20d"))
    beside.rename(tmp / "beside_gone")
    code, out = go(root)
    ck("numbers: a working folder that is gone is skipped", code == 0 and gives(out, "третий участник", "ADR-3002", "20a")
        and any("соседних рабочих папок 0," in line for line in out))
    for value, who in (("participant", "третий участник"), ("copy-owner", "владелец копии"), ("author", "автор")):
        in_repo(root, "config", "--local", ROLE_KEY, value)
        code, out = go(root)
        ck(f"numbers: role {value} is marked", code == 0 and f"{ROLE_KEY} = {value}" in row(out, who)
            and sum("эта машина" in line for line in out) == 1)
    in_repo(root, "config", "--local", ROLE_KEY, "guest")
    code, out = go(root)
    ck("numbers: an unknown role - said, nobody marked, code 1", code == 1 and any("«guest»" in line for line in out)
        and not any("эта машина" in line for line in out))
    in_repo(root, "config", "--local", ROLE_KEY, "author")
    write(root, "docs/adr/ADR-1999-last.md")
    code, out = go(root)
    ck("numbers: a used up range - said, others given, code 1", code == 1 and "нет номера" in row(out, "автор")
        and any("диапазон ADR исчерпан: автор 1001–1999" in line for line in out) and gives(out, "владелец копии", "ADR-2005", "19a"))
    inner = root / "inner"
    write(inner, "docs/adr/ADR-0001-x.md")
    code, out = go(inner)
    ck("numbers: a folder inside another repository is not a clone", code == 1 and gives(out, "автор", "ADR-1001", "18")
        and any("внутри другого репозитория" in line for line in out))
