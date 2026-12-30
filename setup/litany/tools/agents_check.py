"""Check of the Codex entry: AGENTS.md, the sections of CLAUDE.md the start hook gives, .codex/hooks.json.

  python tools/litany/agents_check.py [--root <project>]    exit 0 = all ok, 1 = a problem (printed), 2 = bad arguments
  python setup/litany/tools/agents_check.py                 the same in a copy where the rules layer is not installed (step 24)

The rules of the project have one source, CLAUDE.md. AGENTS.md is only the way in for Codex: it says how Codex gets the rules and
what is different for it, and repeats none of them - so there is nothing to keep in step and no stamp. What is checked:
  - AGENTS.md is at most BUDGET_BYTES: Codex cuts a longer set of project instructions without a word (32 KiB by default, shared
    with the user's own ~/.codex/AGENTS.md), and a file that grows is on its way to become a second copy of the rules;
  - AGENTS.md has no stamp line of the former digest ("agents-sync"): with it an old digest would pass for the new entry;
  - CLAUDE.md has every section number the start hook relies on, each once; the two parts the hook leaves out, section 7 and point 3
    of section 2, are the ones it knows by their words too (tools/litany/rules_text.py, uncut_reason) - else the hook gives more
    than it should and warns at every start;
  - every project path AGENTS.md names in backticks exists, or is put there by step 24 (setup/litany/MANIFEST.json), or belongs to
    a folder the setup steps make (server, run, ...) that is not there yet;
  - .codex/hooks.json, when it is there: it parses and has OUR two handlers, SessionStart and a PreToolUse that fires on Bash and
    apply_patch; our SessionStart has "additionalContextLimit": 0 - without it Codex cuts the start text at about 2 500 tokens and
    drops its middle (live probe 18.12, Codex 0.179); the commands have exactly one form, nothing added (an option before the
    script, an argument after it, another interpreter would pass a looser check and guard nothing). Handlers of the developer's own
    beside them are allowed and named in a NOTE;
      PreToolUse    cmd /d /s /c "cd /d <ROOT>/.codex/hooks && python codex_guard.py || (echo <reason> 1>&2 & exit /b 2)"
      SessionStart  python "<ROOT>/.codex/hooks/codex_session_start.py"
    (python, python.exe or py; the path absolute and the one of this project). The PreToolUse wrapper is needed because a hook that
    fails (no Python, exit 1, a timeout) lets the call through in Codex: only a JSON deny or exit 2 WITH a reason on stderr blocks,
    and Codex does not start hook commands through cmd itself. "cd /d" takes a path with spaces without quotes.
"""
import json
import re
import sys
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
import rules_text  # beside this file in both places

BUDGET_BYTES = 16 * 1024  # bytes of the file as Codex reads it (CRLF on disk)
OLD_STAMP = "agents-sync"
PATH_RE = re.compile(r"`((?:\.claude|\.codex|docs|tools|setup|src|kb|llm|run|server)[\\/][^`*<>|\s]+)`")
LAYER_LOCAL = (".codex/local", ".claude/litany-install.json", ".claude/litany-base", "docs/litany/module-map.md", "docs/litany/HANDOFF.md")
LOGS = ("setup/logs/", "setup/tmp/", "setup/litany/proposals")  # files that come and go
BUILT = ("server", "run", "llm/bin", "llm/models", "llm/logs")  # made by the setup steps and the first run: a fresh copy has none
INTERPRETER = r"(?:python|python\.exe|py)"
# The one allowed form of each command (fullmatch); group 1 - the path. The reason has no cmd metacharacters.
OUR_SCRIPTS = {"PreToolUse": "codex_guard.py", "SessionStart": "codex_session_start.py"}
HOOK_FORMS = {
    "PreToolUse": (re.compile(r'cmd /d /s /c "cd /d ([^"&|<>^%!\r\n]*[^"&|<>^%!\s]) && ' + INTERPRETER + r' codex_guard\.py \|\| '
                              r'\(echo ([^"&|<>()^%!\r\n]*[^"&|<>()^%!\s]) 1>&2 & exit /b 2\)"'), ".codex/hooks", "codex_guard.py",
                   'cmd /d /s /c "cd /d <ROOT>/.codex/hooks && python codex_guard.py || (echo <reason> 1>&2 & exit /b 2)"'),
    "SessionStart": (re.compile(INTERPRETER + r' "([^"]+)"'), ".codex/hooks/codex_session_start.py", "",
                     'python "<ROOT>/.codex/hooks/codex_session_start.py"')}


def project_root() -> Path:
    """The project this file stands in: tools/litany/ or setup/litany/tools/."""
    parents = Path(__file__).resolve().parents
    return parents[3] if parents[1].name == "litany" and parents[2].name == "setup" else parents[2]


def form_problem(root: Path, event: str, command: str) -> str:
    """'' when the command of the event has its one allowed form (HOOK_FORMS) and runs the project's own script."""
    form, place, script, shape = HOOK_FORMS[event]
    match = form.fullmatch(command)
    own = (root / place).resolve()
    if match and Path(match.group(1)).is_absolute() and Path(match.group(1)).resolve() == own and (own / script).is_file():
        return ""
    return (f".codex/hooks.json: {event} command is not exactly {shape} with the files there ({own / script}): {command!r}"
            + (" - a guard that fails or is bypassed would let the call through" if event == "PreToolUse" else ""))


def limit_problem(hook: dict) -> str:
    limit = hook.get("additionalContextLimit")
    if type(limit) is int and limit == 0:  # type check: JSON false would pass "== 0"
        return ""
    return (f".codex/hooks.json: SessionStart handler without \"additionalContextLimit\": 0 (got {limit!r}) - Codex would cut the"
            " middle of the start text")


def matcher_problem(matcher: str) -> str:
    for tool, names in (("Bash", ("Bash",)), ("apply_patch", ("apply_patch", "Edit", "Write"))):  # Edit / Write alias apply_patch
        if matcher not in ("", "*") and not any(re.search(matcher, name) for name in names):
            return f".codex/hooks.json: PreToolUse matcher {matcher!r} does not fire on {tool}"
    return ""


def event_problems(root: Path, event: str, groups: list[tuple[str, list[dict]]], notes: list[str]) -> list[str]:
    """The problems of OUR handler of the event: one good handler is enough, others beside it are the developer's own."""
    problems, good = [], 0
    for matcher, handlers in groups:
        for hook in handlers:
            command = str(hook.get("command", ""))
            if OUR_SCRIPTS[event] not in command.replace("\\", "/"):
                notes.append(f".codex/hooks.json: a handler of your own on {event}, not checked here: {command!r}")
                continue
            found = [form_problem(root, event, command), limit_problem(hook) if event == "SessionStart" else matcher_problem(matcher)]
            problems += [problem for problem in found if problem]
            good += not any(found)
    if good:
        notes += [f"beside the good handler - {problem}" for problem in problems]
        return []
    return problems or [f".codex/hooks.json has no {event} handler of the rules layer ({OUR_SCRIPTS[event]})"]


def check_hooks(root: Path, problems: list[str], notes: list[str]) -> int:
    try:
        hooks = json.loads((root / ".codex" / "hooks.json").read_bytes().decode("utf-8-sig"))["hooks"]
        groups_of = {event: [(group.get("matcher") or "", list(group.get("hooks", []))) for group in groups]
                     for event, groups in hooks.items()}
        for event in HOOK_FORMS:
            problems += event_problems(root, event, groups_of.get(event, []), notes)
    except Exception as error:
        problems.append(f".codex/hooks.json does not parse ({type(error).__name__})")
        return 1
    notes += [f".codex/hooks.json: a handler of your own on {event}, not checked here" for event in groups_of if event not in HOOK_FORMS]
    return 1 + 3 * len(HOOK_FORMS)  # it parses; for every event - the handler is there, its form, its limit or matcher


def check_sections(root: Path, problems: list[str]) -> int:
    text, reason = rules_text.read_rules(root / "CLAUDE.md")
    if text is None:
        problems.append(f"CLAUDE.md not read ({reason})")
        return 1
    found = rules_text.sections(text)
    numbers = [section.number for section in found]
    for number in rules_text.EXPECTED:
        if numbers.count(number) != 1:
            problems.append(f"CLAUDE.md has {numbers.count(number)} headings '## {number}.', 1 expected - the start hook of Codex finds the"
                            " sections by their numbers (tools/litany/rules_text.py, EXPECTED)")
    for section in found:
        uncut = rules_text.uncut_reason(text.split("\n"), section)
        if uncut:
            problems.append(f"CLAUDE.md: {uncut}. The start hook of Codex gives the section in full; put the new words into"
                            " tools/litany/rules_text.py")
    return len(rules_text.EXPECTED) + 2


def layer_targets(root: Path) -> set[str]:
    """Files step 24 installs and the folders above them."""
    try:
        manifest = json.loads((root / "setup" / "litany" / "MANIFEST.json").read_bytes().decode("utf-8-sig"))
        files = [str(item["target"]) for item in manifest["files"] if item.get("target")]
    except Exception:  # no build in this tree: then only what is on the disk counts
        return set()
    return set(files) | {parent.as_posix() for name in files for parent in Path(name).parents}


def path_known(root: Path, rel: str, targets: set[str]) -> bool:
    if (root / rel).exists() or rel in targets:
        return True
    if any(rel == name.rstrip("/") or rel.startswith(name.rstrip("/") + "/") for name in LAYER_LOCAL + LOGS):
        return True
    return any((rel == name or rel.startswith(name + "/")) and not (root / name).exists() for name in BUILT)


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")
    args = sys.argv[1:]
    if args and (len(args) != 2 or args[0] != "--root" or not Path(args[1]).is_dir()):
        print(__doc__)
        sys.exit(2)
    root = Path(args[1]).resolve() if args else project_root()
    problems: list[str] = []
    notes: list[str] = []
    entry = root / "AGENTS.md"
    raw = entry.read_bytes() if entry.is_file() else b""
    if not raw:
        problems.append("there is no AGENTS.md - Codex starts in this folder without any rules")
    if len(raw) > BUDGET_BYTES:
        problems.append(f"AGENTS.md is {len(raw)} bytes, over the budget {BUDGET_BYTES} - it is the way in for Codex, the rules stay in"
                        " CLAUDE.md")
    text = raw.decode("utf-8-sig", "replace")
    if OLD_STAMP in text:
        problems.append(f"AGENTS.md has the line '{OLD_STAMP}' of the former digest of the rules - take the line out together with the"
                        " digest: the start hook gives Codex CLAUDE.md itself")
    checked = 3 + check_sections(root, problems)
    paths = sorted(set(PATH_RE.findall(text)))
    targets = layer_targets(root)
    for rel in paths:
        if not path_known(root, rel.replace("\\", "/").rstrip("/.,"), targets):
            problems.append(f"AGENTS.md names a path that does not exist: {rel}")
    checked += len(paths)
    hooks = (root / ".codex" / "hooks.json").is_file()
    checked += check_hooks(root, problems, notes) if hooks else 0
    if not hooks and (root / ".claude" / "litany-install.json").is_file():
        notes.append("the rules layer is installed, but .codex/hooks.json is not there - Codex gets neither the rules nor the guard here;"
                     " to put it back: setup\\24_litany_undo.bat, then setup\\24_litany.bat")
    for note in notes:
        print(f"NOTE {note}")
    for problem in problems:
        print(f"FAIL {problem}")
    size = f"AGENTS.md {len(raw)} of {BUDGET_BYTES} bytes, paths {len(paths)}, hooks " + (
        "checked" if hooks else "not installed (setup\\24_litany)")
    if problems:
        print(f"AGENTS CHECK FAILED ({len(problems)} problem(s), {checked} checks; {size})")
        sys.exit(1)
    print(f"AGENTS CHECK OK ({checked} checks; {size})")


if __name__ == "__main__":
    main()
