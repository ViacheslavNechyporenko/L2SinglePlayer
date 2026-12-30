"""The project rules for the start hooks of both agents: one source, CLAUDE.md, read anew at every start.

Used by .codex/hooks/codex_session_start.py (the required text, what changed, the rules of dev) and by
.claude/hooks/session_start.py (the rules of dev only: Claude Code loads CLAUDE.md itself). By hand:
  python tools/litany/rules_text.py text      the required part of CLAUDE.md as Codex gets it
  python tools/litany/rules_text.py changes   the whole difference between the recorded rules and the files (writes nothing)
  python tools/litany/rules_text.py dev       are the rules in origin/dev newer than in this branch

1. The required text. CLAUDE.md is cut into its "## N." sections by number (4a / 4b: the Cyrillic and the Latin letter are the
   same). Everything is given but two big reference parts, each replaced by a line that says what is there and how to look it up:
   section 7 and point 3 of section 2. They are left out only when the number AND the words agree (REFERENCE_TITLE, SPLIT_TITLE,
   SPLIT_START): a new section put in at that number must not vanish. What cannot be told apart is given whole and named in a
   warning: a rule is never lost without a word.
2. What changed. .codex/local/rules_seen.json (the folder ignores itself in git) keeps the versions of the rule files the starts
   have seen, each with the time of the first start that saw it. A change is shown for SHOW_HOURS from that start, so two
   sessions, one after the other or side by side, both get it. A damaged record is the same as no record: a new snapshot.
3. The rules of dev. "git fetch" of the branch dev of origin (no questions, FETCH_SECONDS, then the process tree is killed; at
   most once in FETCH_PAUSE_SECONDS after a successful one), then merge-base(HEAD, origin/dev) against origin/dev on RULE_PATHS:
   own local edits are never taken for news of dev. Only the remote-tracking ref moves: no merge, no change of the work tree.
   LITANY_DEV_CHECK=off turns the check off (the self-tests: they never touch the real repository).
Nothing here raises into a hook: read_* return a reason, dev_lines and changes_lines return lines.
"""
import difflib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from typing import NamedTuple

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
MEMORY = ".claude/rules/memory.md"  # the memory of one copy of the project: other copies have no such file, and that is not a fault
RULE_FILES = ("CLAUDE.md", ".claude/rules/litany.md", MEMORY)  # what the record of seen versions follows

# --- sections of CLAUDE.md
EXPECTED = ("1", "2", "3", "4", "4а", "4б", "5", "6", "7", "8", "9")
REFERENCE = "7"  # the environment: given as a line, looked up by the name of a harness or a script
REFERENCE_TITLE = "Окружение"
SPLIT_SECTION, SPLIT_POINT = "2", 3  # which files call the core and the rules of every module file: looked up by the file name
SPLIT_TITLE = "Правила против галлюцинаций"
SPLIT_START = "Вызывать ядро Mobius разрешено"  # the first words of the point
NUMBERED = re.compile(r"^##(?!#)[ \t]*(\d+)([A-Za-zА-Яа-яЁё]?)\.(?!\d)[ \t]*(.*?)[ \t]*$")
HEADING = re.compile(r"^##(?!#)[ \t]+(.*?)[ \t]*$")
FENCE = re.compile(r"^ {0,3}(```|~~~)")
POINT = re.compile(r"^(\d+)\.[ \t]")
LETTERS = {"a": "а", "b": "б"}  # Latin -> Cyrillic

# --- the record of seen versions
SEEN_FORMAT = 1
SHOW_HOURS = 24  # hours a change is shown, from the first start that saw it
SHOW_LIMIT = 20 * 1024  # bytes of UTF-8 of the shown difference; the rest - as a list of sections and a command
MAX_VERSIONS = 6  # versions kept per file; over it the oldest change waits for the next one (it is shown longer, never lost)

# --- the rules of dev
RULE_PATHS = ("CLAUDE.md", "AGENTS.md", "setup/litany")
DEV_REF = "refs/remotes/origin/dev"
FETCH_SECONDS = 6.0  # seconds for "git fetch"; then its process tree is killed
FETCH_PAUSE_SECONDS = 600  # seconds after a successful fetch without a new one
GIT_SECONDS = 3.0  # seconds for any other git command
DEV_SECONDS = 9.0  # seconds for the whole check (a kill at its very end comes on top, KILL_SECONDS at most)
KILL_SECONDS = 2.0
REPO_SCRIPT = "setup/23_update.ps1"  # names the main repository: $RepoUrl = '...'


class Section(NamedTuple):
    number: str  # "4а"; "" - the introduction or a heading without a number
    title: str
    start: int  # 0-based, the line of the heading (0 for the introduction)
    end: int  # one past the last line


class Hunk(NamedTuple):
    label: str
    line: int  # 1-based, in the new file
    removed: list[str]
    added: list[str]


class Outcome(NamedTuple):
    code: int | None  # None - did not start or ran out of time
    out: str
    err: str


# --- text ------------------------------------------------------------------------------------------------------------

def lf(text: str) -> str:
    return text.replace("\r\n", "\n").replace("\r", "\n")


def read_rules(path: Path) -> tuple[str | None, str]:
    """(text with LF, '') or (None, the reason)."""
    try:
        return lf(path.read_bytes().decode("utf-8-sig")), ""
    except Exception as error:
        return None, type(error).__name__


def open_lines(lines: list[str]) -> list[bool]:
    """For every line: is it outside a fenced block (only there a heading or a point counts)."""
    result, fence = [], ""
    for line in lines:
        match = FENCE.match(line)
        result.append(not fence and not match)
        if match and not fence:
            fence = match.group(1)
        elif match and match.group(1) == fence:
            fence = ""
    return result


def sections(text: str) -> list[Section]:
    """The introduction (when there is one) and every "## " section, in the order of the file; together they cover every line."""
    lines = text.split("\n")
    heads = []
    for index, (line, is_open) in enumerate(zip(lines, open_lines(lines))):
        if not is_open:
            continue
        match = NUMBERED.match(line)
        if match:
            letter = match.group(2).lower()
            heads.append((index, match.group(1) + LETTERS.get(letter, letter), match.group(3)))
        elif HEADING.match(line):
            heads.append((index, "", HEADING.match(line).group(1)))
    result = [Section("", "", 0, heads[0][0] if heads else len(lines))] if not heads or heads[0][0] > 0 else []
    ends = [head[0] for head in heads[1:]] + [len(lines)]
    return result + [Section(number, title, start, end) for (start, number, title), end in zip(heads, ends)]


def label(section: Section) -> str:
    if section.number:
        return f'section {section.number} "{section.title}"' if section.title else f"section {section.number}"
    return f'section "{section.title}"' if section.title else "the introduction"


def titled(section: Section, title: str) -> bool:
    """Is it the heading we know? A remark in brackets after it is allowed: "Окружение (12.12)"."""
    return section.title == title or section.title.startswith(title + " (")


def split_point(lines: list[str], section: Section) -> tuple[int, int] | None:
    """(start, end) of point SPLIT_POINT of the section; None when it does not stand alone between its neighbours or when the
    section or the point is not the one we know by its words."""
    if section.number != SPLIT_SECTION or not titled(section, SPLIT_TITLE):
        return None
    body = lines[section.start:section.end]
    points = [(int(match.group(1)), section.start + index) for index, (line, is_open) in enumerate(zip(body, open_lines(body)))
              if is_open and (match := POINT.match(line))]
    places = [position for position, (number, _) in enumerate(points) if number == SPLIT_POINT]
    if len(places) != 1:
        return None
    place = places[0]
    before = points[place - 1][0] if place else None
    after = points[place + 1][0] if place + 1 < len(points) else None
    if before != SPLIT_POINT - 1 or after != SPLIT_POINT + 1:
        return None
    if not POINT.sub("", lines[points[place][1]]).startswith(SPLIT_START):
        return None
    return points[place][1], points[place + 1][1]


def uncut_reason(lines: list[str], section: Section) -> str:
    """Why a reference part is given whole although its number says it is one; '' - it is left out, or it is no such part."""
    if section.number == REFERENCE and not titled(section, REFERENCE_TITLE):
        return (f'section {REFERENCE} (line {section.start + 1}) is headed "{section.title}", not "{REFERENCE_TITLE}" - the sections were'
                " renumbered or renamed")
    if section.number == SPLIT_SECTION and not titled(section, SPLIT_TITLE):
        return (f'section {SPLIT_SECTION} (line {section.start + 1}) is headed "{section.title}", not "{SPLIT_TITLE}" - the sections were'
                " renumbered or renamed")
    if section.number == SPLIT_SECTION and not split_point(lines, section):
        return (f'point {SPLIT_POINT} of section {SPLIT_SECTION} did not separate: it must stand once between points {SPLIT_POINT - 1} and'
                f' {SPLIT_POINT + 1} and begin with "{SPLIT_START}"')
    return ""


def line_labels(text: str) -> list[str]:
    """The place of every line: its section, and for the split section its big point apart."""
    lines = text.split("\n")
    result = [""] * len(lines)
    for section in sections(text):
        result[section.start:section.end] = [label(section)] * (section.end - section.start)
        point = split_point(lines, section)
        if point:
            result[point[0]:point[1]] = [f"section {SPLIT_SECTION} point {SPLIT_POINT}"] * (point[1] - point[0])
    return result


def size_of(lines: list[str]) -> str:
    return f"{len(chr(10).join(lines).encode('utf-8')) / 1024:.0f} KB"


def point_stub(lines: list[str], start: int, end: int) -> str:
    return (f"{lines[start].rstrip()} ...\n"
            f"   [not given here: point {SPLIT_POINT} of section {SPLIT_SECTION}, lines {start + 1}-{end}, {size_of(lines[start:end])}: which"
            " files may call the Mobius core and the rules of every module file. BEFORE you edit or review a module file, read what it"
            ' says about it: rg -n -F "AiHunt.java" CLAUDE.md, then the lines around each hit; the architecture sections of a file -'
            " docs/dev/module-index.md]")


def reference_stub(lines: list[str], section: Section) -> str:
    return (f"{lines[section.start].rstrip()}\n\n"
            f"[not given here: section {section.number}, lines {section.start + 1}-{section.end}, {size_of(lines[section.start:section.end])}:"
            " the machine, the ports, how to run every check without the game. BEFORE you run or change a harness, a setup step or a"
            ' generator, read its paragraph: rg -n -F "hunt_fixes_test" CLAUDE.md, then the lines around each hit]\n')


def missing_sections(text: str) -> list[str]:
    present = {section.number for section in sections(text)}
    return [number for number in EXPECTED if number not in present]


def required_text(text: str) -> tuple[str, list[str]]:
    """(the part of CLAUDE.md every start gets, the warnings). Whatever is not surely one of the two reference parts is given."""
    lines = text.split("\n")
    parts, warnings, seen = [], [], set()
    for number in missing_sections(text):
        warnings.append(f"there is no section {number} (a heading '## {number}.') - its rules may stand elsewhere: look through CLAUDE.md")
    for section in sections(text):
        body = lines[section.start:section.end]
        repeated = bool(section.number) and section.number in seen
        seen.add(section.number)
        if repeated:
            warnings.append(f"section {section.number} stands twice - the second one (line {section.start + 1}) is given in full")
        elif section.start and section.number not in EXPECTED:
            warnings.append(f"{label(section)} (line {section.start + 1}) is new for this hook - given in full")
        elif uncut_reason(lines, section):
            warnings.append(f"{uncut_reason(lines, section)}. It is given in full")
        elif section.number == REFERENCE:
            body = reference_stub(lines, section).split("\n")
        elif section.number == SPLIT_SECTION:
            point = split_point(lines, section)
            body = lines[section.start:point[0]] + [point_stub(lines, *point)] + lines[point[1]:section.end]
        parts += body
    return "\n".join(parts).strip("\n"), warnings


# --- what changed ----------------------------------------------------------------------------------------------------

def hunks(old: str, new: str) -> list[Hunk]:
    """The changed places line by line; a place that spans sections is cut at their borders."""
    if old == new:
        return []
    old_lines, new_lines = old.split("\n"), new.split("\n")
    old_labels, new_labels = line_labels(old), line_labels(new)
    result = []
    for tag, i1, i2, j1, j2 in difflib.SequenceMatcher(None, old_lines, new_lines, autojunk=False).get_opcodes():
        if tag == "equal":
            continue
        places: dict[str, Hunk] = {}
        for index in range(i1, i2):
            places.setdefault(old_labels[index], Hunk(old_labels[index], j1 + 1, [], [])).removed.append(old_lines[index])
        for index in range(j1, j2):
            name = new_labels[index]
            if name in places and not places[name].added:
                places[name] = places[name]._replace(line=index + 1)
            places.setdefault(name, Hunk(name, index + 1, [], [])).added.append(new_lines[index])
        result += places.values()
    return result


def summary(found: list[Hunk]) -> str:
    """'section 8 "..." +4 -1, section 7 "..." +20 -0' - the sections of the hunks with their numbers of lines."""
    totals: dict[str, list[int]] = {}
    for hunk in found:
        pair = totals.setdefault(hunk.label, [0, 0])
        pair[0] += len(hunk.added)
        pair[1] += len(hunk.removed)
    return ", ".join(f"{name} +{added} -{removed}" for name, (added, removed) in totals.items())


def shown_hunks(name: str, found: list[Hunk], room: int) -> tuple[list[str], list[Hunk], int]:
    """(the lines that fit into room bytes, what did not fit, the room left)."""
    lines, rest = [], []
    for hunk in found:
        marked = [(f"- {line}", 0) for line in hunk.removed] + [(f"+ {line}", 1) for line in hunk.added]
        head = f"@@ {name}, {hunk.label}, line {hunk.line} @@"
        cost = len(head.encode("utf-8")) + 1
        taken = []
        for line, _ in marked:
            size = len(line.encode("utf-8")) + 1
            if rest or cost + size > room:
                break
            cost += size
            taken.append(line)
        if taken:
            lines += [head, *taken]
            room -= cost
        if len(taken) < len(marked):  # the first line that does not fit ends the showing: the order of the file is kept
            left = marked[len(taken):]
            rest.append(Hunk(hunk.label, hunk.line, [x for x, side in left if side == 0], [x for x, side in left if side == 1]))
    return lines, rest, room


def state_folder(root: Path) -> Path | None:
    """The folder of the local records; None when the layer has no .codex here (then nothing is written)."""
    override = os.environ.get("LITANY_STATE_DIR")
    if override:
        return Path(override)
    return root / ".codex" / "local" if (root / ".codex").is_dir() else None


def write_record(folder: Path, name: str, data: dict) -> str:
    """'' or the reason; the file is replaced whole, a reader never sees half of it."""
    temp = folder / f"{name}.{os.getpid()}.tmp"
    try:
        folder.mkdir(parents=True, exist_ok=True)
        ignore = folder / ".gitignore"
        if not ignore.exists():
            ignore.write_bytes(b"# local records of the start hooks, never in git\n*\n")
        temp.write_bytes(json.dumps(data, ensure_ascii=False).encode("utf-8"))
        for attempt in range(5):
            try:
                os.replace(temp, folder / name)
                return ""
            except PermissionError:  # another session reads the file at this moment
                if attempt == 4:
                    raise
                time.sleep(0.05)
    except Exception as error:
        try:
            temp.unlink(missing_ok=True)
        except OSError:
            pass
        return type(error).__name__
    return ""


def read_seen(folder: Path) -> tuple[dict[str, list[dict]], str]:
    """(the versions per file, '') - or ({}, the reason) when the record is damaged; ({}, '') when there is none."""
    path = folder / "rules_seen.json"
    if not path.is_file():
        return {}, ""
    try:
        data = json.loads(path.read_bytes().decode("utf-8"))
        if type(data["format"]) is not int or data["format"] != SEEN_FORMAT:
            return {}, f"format {data['format']!r}"
        files = {}
        for name, versions in data["files"].items():
            files[str(name)] = [{"first": float(version["first"]), "text": version["text"]} for version in versions]
            if not versions or not all(isinstance(version["text"], str) for version in versions):
                return {}, f"no version of {name}"
        return files, ""
    except Exception as error:
        return {}, type(error).__name__


def next_versions(versions: list[dict], text: str, now: float) -> list[dict]:
    """The versions after a start that sees text: versions[0] is what the difference is shown against."""
    kept = [{"first": min(version["first"], now), "text": version["text"]} for version in versions]
    while len(kept) > 1 and now - kept[1]["first"] >= SHOW_HOURS * 3600:
        kept.pop(0)
    if text != kept[-1]["text"]:
        kept.append({"first": now, "text": text})
    if text == kept[0]["text"]:
        return kept[:1]
    while len(kept) > MAX_VERSIONS:
        kept.pop(1)
    return kept


def changes_lines(root: Path, now: float | None = None) -> list[str]:
    """What changed in RULE_FILES since the starts before; writes the record. Never raises."""
    try:
        return _changes_lines(root, time.time() if now is None else now)
    except Exception as error:
        return [f"[codex] WARNING: what changed in the rules is unknown ({type(error).__name__}: {error})"]


def _changes_lines(root: Path, now: float) -> list[str]:
    folder = state_folder(root)
    if folder is None:
        return ["[codex] rules: what changed is not tracked here (no folder .codex)"]
    seen, broken = read_seen(folder)
    lines, after = [], dict(seen)
    if broken:
        lines.append(f"[codex] rules: the record of the last start was damaged ({broken}) - a new one is made, earlier changes are"
                     " not shown")
    fresh, changed = [], []
    for name in RULE_FILES:
        if name == MEMORY and not (root / name).exists():
            continue
        text, reason = read_rules(root / name)
        if text is None:
            lines.append(f"[codex] WARNING: {name} not read ({reason}) - what changed in it is unknown")
            continue
        if name not in seen:
            fresh.append(name)
            after[name] = [{"first": now, "text": text}]
            continue
        after[name] = next_versions(seen[name], text, now)
        found = hunks(after[name][0]["text"], text)
        if found:
            changed.append((name, found, after[name][1]["first"]))
    if fresh:
        lines.append(f"[codex] rules: first start here - a snapshot of {', '.join(fresh)} is made; the next starts show what changed")
    if after != seen:
        failure = write_record(folder, "rules_seen.json", {"format": SEEN_FORMAT, "files": after})
        if failure:
            lines.append(f"[codex] rules: the record was not written ({failure}) - the next start shows the same again")
    if not changed:
        return lines + ([] if fresh or broken else ["[codex] rules: no change since the last starts"])
    room, shown, rest = SHOW_LIMIT, [], []
    for name, found, first in changed:
        when = time.strftime("%Y-%m-%d %H:%M", time.localtime(first))
        lines.append(f"[codex] RULES CHANGED: {name}, first seen {when} - {summary(found)}. Tell the user in one line what changed;"
                     f" shown for {SHOW_HOURS} h")
        got, left, room = shown_hunks(name, found, 0 if rest else room)
        shown += got
        rest += [(name, left)] if left else []
    lines += ["===== what changed in the rules (- was, + now) =====", *shown]
    for name, left in rest:
        lines.append(f"[codex] not shown, over {SHOW_LIMIT // 1024} KB: {name} - {summary(left)}. All of it:"
                     " python tools/litany/rules_text.py changes")
    return lines + ["===== end of what changed ====="]


# --- the rules of dev ------------------------------------------------------------------------------------------------

def find_git(root: Path) -> str | None:
    found = shutil.which("git")
    portable = root / "tools" / "git" / "cmd" / "git.exe"  # step 28 puts it there and never into PATH
    return found or (str(portable) if portable.is_file() else None)


def kill_tree(process: subprocess.Popen) -> None:
    """The process and its children (git fetch works through git-remote-https and ssh)."""
    try:
        if os.name == "nt":
            subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                           stderr=subprocess.DEVNULL, timeout=KILL_SECONDS, creationflags=subprocess.CREATE_NO_WINDOW)
        else:
            import signal
            os.killpg(process.pid, signal.SIGKILL)
    except Exception:
        pass
    try:
        process.kill()
        process.wait(timeout=0.5)
    except Exception:
        pass


def run(command: list[str], seconds: float, extra_env: dict[str, str] | None = None) -> Outcome:
    """A command with a closed input; its output goes to files, so a child left behind cannot hold this process."""
    env = {**os.environ, "GIT_TERMINAL_PROMPT": "0", "GCM_INTERACTIVE": "never", "GIT_ASKPASS": "", "SSH_ASKPASS": "", "LC_ALL": "C",
           **(extra_env or {})}
    options = {"creationflags": subprocess.CREATE_NO_WINDOW} if os.name == "nt" else {"start_new_session": True}
    with tempfile.TemporaryFile() as out, tempfile.TemporaryFile() as err:
        try:
            process = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=out, stderr=err, env=env, **options)
        except OSError as error:
            return Outcome(None, "", f"did not start ({type(error).__name__})")
        try:
            code = process.wait(timeout=max(seconds, 0.05))
        except subprocess.TimeoutExpired:
            kill_tree(process)
            return Outcome(None, "", f"no answer in {seconds:.0f} s")
        out.seek(0)
        err.seek(0)
        return Outcome(code, out.read().decode("utf-8", "replace"), err.read().decode("utf-8", "replace"))


def clean_url(text: str) -> str:
    """URLs without a login or a token in them."""
    return re.sub(r"(?<=://)[^/\s'\"]*@", "", text)


def repo_name(url: str) -> str:
    """host/owner/name in lower case, the same for the https and the ssh form of a URL."""
    text = clean_url(url.strip())
    short = re.match(r"^[^/@\s:]+@([^:/\s]+):(?!//)(.+)$", text)
    text = f"{short.group(1)}/{short.group(2)}" if short else re.sub(r"^[a-z+]+://", "", text, flags=re.I)
    return re.sub(r"\.git$", "", text.replace("\\", "/").rstrip("/"), flags=re.I).lower()


def main_repository(root: Path) -> str:
    """The address of the main repository as the update step has it; '' when it is not found."""
    text, _ = read_rules(root / REPO_SCRIPT)
    match = re.search(r"\$RepoUrl\s*=\s*'([^']+)'", text or "")
    return match.group(1) if match else ""


def short_reason(outcome: Outcome) -> str:
    lines = [line.strip() for line in clean_url(outcome.err).splitlines() if line.strip()]
    text = next((line for line in lines if line.startswith(("fatal:", "error:"))), lines[0] if lines else f"exit {outcome.code}")
    return text if len(text) <= 160 else text[:157] + "..."


class DevCheck:
    """One check of the rules in origin/dev against the branch of root."""

    def __init__(self, root: Path, now: float) -> None:
        self.root, self.now = root, now
        self.git_exe = find_git(root)
        self.deadline = time.monotonic() + DEV_SECONDS

    def git(self, *args: str, seconds: float = GIT_SECONDS, env: dict[str, str] | None = None) -> Outcome:
        left = self.deadline - time.monotonic()
        if left <= 0:
            return Outcome(None, "", f"the check ran out of its {DEV_SECONDS:.0f} s")
        return run([self.git_exe, "-C", str(self.root), *args], min(seconds, left), env)

    def last_fetch(self, origin: str) -> float | None:
        """Seconds since the last successful fetch of dev from this origin; None - unknown."""
        folder = state_folder(self.root)
        try:
            data = json.loads((folder / "dev_fetch.json").read_bytes().decode("utf-8"))
            age = self.now - float(data["fetched"])
            return age if data["format"] == 1 and data["origin"] == repo_name(origin) and age >= 0 else None
        except Exception:
            return None

    def fetch(self, origin: str) -> str:
        """Fetches dev when it is time; what to say about the freshness."""
        have = self.git("rev-parse", "--verify", "--quiet", DEV_REF).code == 0
        age = self.last_fetch(origin)
        if have and age is not None and age < FETCH_PAUSE_SECONDS:
            return f"fetched {age / 60:.0f} min ago"
        env = {}
        if "://" not in origin or origin.lower().startswith("ssh:"):
            ssh = os.environ.get("GIT_SSH_COMMAND") or self.git("config", "--get", "core.sshCommand").out.strip() or "ssh"
            env["GIT_SSH_COMMAND"] = ssh if "plink" in ssh.lower() else f"{ssh} -o BatchMode=yes"
        done = self.git("-c", "gc.auto=0", "-c", "maintenance.auto=false", "-c", "core.askPass=", "fetch", "--quiet", "--no-tags",
                        "--no-recurse-submodules", "--no-write-fetch-head", "origin", f"+refs/heads/dev:{DEV_REF}",
                        seconds=FETCH_SECONDS, env=env)
        if done.code != 0:
            return f"NOT fetched now: {short_reason(done)}"
        folder = state_folder(self.root)
        if folder is not None:
            write_record(folder, "dev_fetch.json", {"format": 1, "origin": repo_name(origin), "fetched": self.now})
        return "fetched now"

    def files(self, spec: str) -> list[str] | None:
        done = self.git("-c", "core.quotepath=false", "diff", "--name-only", "--no-renames", spec, "--", *RULE_PATHS)
        return done.out.splitlines() if done.code == 0 else None

    def news(self, base: str) -> list[str] | None:
        """What is newer in dev, one item per rule file or folder; [] - nothing, None - git did not answer."""
        ahead, differ = self.files(f"{base}..{DEV_REF}"), self.files(f"HEAD..{DEV_REF}")
        if ahead is None or differ is None:
            return None
        newer = [name for name in ahead if name in differ]  # the same text got into the branch another way - nothing new
        items = []
        if "CLAUDE.md" in newer:
            old, new = self.git("show", f"{base}:CLAUDE.md"), self.git("show", f"{DEV_REF}:CLAUDE.md")
            items.append("CLAUDE.md is removed there" if new.code != 0 else
                         f"CLAUDE.md - {summary(hunks(lf(old.out), lf(new.out)))}" if old.code == 0 else "CLAUDE.md is new there")
        if "AGENTS.md" in newer:
            items.append("AGENTS.md")
        layer = [name for name in newer if name.startswith("setup/litany/")]
        if layer:
            items.append(f"setup/litany - {len(layer)} file(s) of the rules layer")
        return items

    def lines(self) -> list[str]:
        head = "[litany] dev:"
        if self.git_exe is None:
            return [f"{head} not checked - git not found; the rules in dev may be newer"]
        top = self.git("rev-parse", "--show-toplevel")
        if top.code != 0:
            why = "this folder is not a git copy (a ZIP?)" if "not a git repository" in top.err else short_reason(top)
            return [f"{head} not checked - {why}; new rules come with an update of the project (setup\\23_update.bat)"]
        if not same_folder(top.out.strip(), self.root):
            return [f"{head} not checked - this folder is not the top of its git copy (a ZIP inside another repository?)"]
        remote = self.git("remote", "get-url", "origin")
        if remote.code != 0:
            return [f"{head} not checked - this git copy has no remote 'origin'"]
        origin, main = remote.out.strip(), main_repository(self.root)
        other = (f" | origin is {clean_url(origin)}, not the main repository {main}: its dev may be behind"
                 if main and repo_name(origin) != repo_name(main) else "")
        state = self.fetch(origin)
        last = self.git("log", "-1", "--format=%cd", "--date=format:%Y-%m-%d %H:%M", DEV_REF)
        if last.code != 0:
            return [f"{head} not checked - no branch dev of origin here ({state}){other}"]
        if state.startswith("NOT"):
            state += f" - compared with the old copy of dev, last commit {last.out.strip()}"
        base = self.git("merge-base", "HEAD", DEV_REF)
        if base.code != 0:
            return [f"{head} not compared - no common commit of HEAD and origin/dev (a shallow copy or another history?); {state}{other}"]
        base_id = base.out.strip()
        items = self.news(base_id)
        if items is None:
            return [f"{head} not compared - git did not answer; {state}{other}"]
        if not items:
            return [f"{head} your branch has the rules of origin/dev ({state}){other}"]
        count = self.git("rev-list", "--count", f"{base_id}..{DEV_REF}", "--", *RULE_PATHS).out.strip() or "?"
        return [f"{head} NEWER RULES in origin/dev than in your branch ({count} commit(s); {state}): {'; '.join(items)}{other}",
                f"{head} look: git diff HEAD...origin/dev -- {' '.join(RULE_PATHS)} | tell the user what changed and offer to merge"
                " origin/dev into his branch; this hook merged nothing"]


def same_folder(left: str, right: Path) -> bool:
    try:
        return os.path.samefile(left, right)
    except OSError:
        return os.path.normcase(os.path.abspath(left)) == os.path.normcase(os.path.abspath(right))


def dev_lines(root: Path, now: float | None = None) -> list[str]:
    """The [litany] dev: line(s) of a start. Never raises, takes DEV_SECONDS + KILL_SECONDS at most."""
    if os.environ.get("LITANY_DEV_CHECK", "").lower() == "off":
        return ["[litany] dev: not checked - LITANY_DEV_CHECK=off"]
    try:
        return DevCheck(root, time.time() if now is None else now).lines()
    except Exception as error:
        return [f"[litany] dev: not checked - {type(error).__name__}"]


# --- by hand ---------------------------------------------------------------------------------------------------------

def print_changes(root: Path) -> int:
    folder = state_folder(root)
    seen, broken = read_seen(folder) if folder else ({}, "")
    if not seen:
        print(f"no record of seen rules{f' (damaged: {broken})' if broken else ''} - it is made at the start of a Codex session")
        return 1
    for name in RULE_FILES:
        if name == MEMORY and not (root / name).exists():
            continue
        text, reason = read_rules(root / name)
        if text is None or name not in seen:
            print(f"{name}: {f'not read ({reason})' if text is None else 'not in the record'}")
            continue
        found = hunks(seen[name][0]["text"], text)
        print(f"{name}: {summary(found) or 'no change'}")
        print("\n".join(shown_hunks(name, found, sys.maxsize)[0]))
    return 0


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    command = sys.argv[1] if len(sys.argv) == 2 else ""
    if command == "text":
        text, reason = read_rules(ROOT / "CLAUDE.md")
        if text is None:
            print(f"CLAUDE.md not read ({reason})")
            return 1
        body, warnings = required_text(text)
        print("\n".join([f"WARNING: {line}" for line in warnings] + [body]))
        return 0
    if command == "changes":
        return print_changes(ROOT)
    if command == "dev":
        print("\n".join(dev_lines(ROOT)))
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main())
