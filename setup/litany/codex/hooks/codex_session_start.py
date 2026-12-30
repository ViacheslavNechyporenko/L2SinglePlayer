"""SessionStart hook of the litany layer for Codex: the rules of the project come to the model with the start text.

Codex reads AGENTS.md only (32 KiB at most) and never opens the files it names, so the rules themselves are given here, read
from the files at every start - no digest that can fall behind:
  - the lines of .claude/hooks/session_start.py ("[litany] ..."), the "[codex]" lines and the "[litany] dev:" line: are the rules
    in origin/dev newer than in this branch;
  - what changed in the rules since the starts before (24 h, tools/litany/rules_text.py);
  - the required sections of CLAUDE.md (all but section 7 and point 3 of section 2, which are looked up by a file name);
  - the full text of .claude/rules/litany.md and, where there is one, of .claude/rules/memory.md (the memory of this copy; Claude
    Code loads both files itself).

The text goes out as ONE JSON object {"hookSpecificOutput": {"hookEventName": "SessionStart", "additionalContext": <text>}},
UTF-8 bytes. Plain text is not safe (live probe 18.12, Codex 0.179): stdout that starts with "[" - and ours starts with
"[litany] ..." - is taken for JSON, fails to parse ("hook returned invalid session start JSON output") and the whole output is
dropped. The handler in .codex/hooks.json has "additionalContextLimit": 0: without it Codex cuts hook context at about 2 500
tokens and drops the middle of this text; check: python tools/litany/codex_probe.py (the layer owner's tree).

The hook command names this file by its full path, so a copied or moved project folder still runs the hooks of the old one: when
the session is opened in another copy than this file belongs to, a "[codex] WARNING" says so (place_lines). A git worktree of the
same repository is no such case.

Time: the hook has 20 s in .codex/hooks.json; the status lines (LITANY_SECONDS) and the check of dev (DEV_WAIT_SECONDS) go side
by side, the rest is reading files.
No "[litany]" / "[codex]" line at the start of a Codex session = the project hooks are not trusted or not loaded (AGENTS.md).
Never fails: a broken part prints its state into the text, and the JSON is written in any case.
"""
import json
import os
import subprocess
import sys
import threading
from pathlib import Path

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[2]
LAYER_RULES = ".claude/rules/litany.md"
MEMORY = ".claude/rules/memory.md"
LITANY_SECONDS = 10  # for .claude/hooks/session_start.py --no-dev
DEV_WAIT_SECONDS = 11.5  # rules_text.DEV_SECONDS + KILL_SECONDS with a little over
sys.path.insert(0, str(ROOT / "tools" / "litany"))
try:
    import rules_text
    MISSING = ""
except Exception as problem:  # the text below says so
    rules_text = None
    MISSING = type(problem).__name__


def litany_lines() -> list[str]:
    script = ROOT / ".claude" / "hooks" / "session_start.py"
    env = dict(os.environ, CLAUDE_PROJECT_DIR=str(ROOT), PYTHONDONTWRITEBYTECODE="1")
    try:
        done = subprocess.run([sys.executable, str(script), "--no-dev"], stdin=subprocess.DEVNULL, capture_output=True,
                              timeout=LITANY_SECONDS, env=env)
        text = done.stdout.decode("utf-8", "replace").strip()
        return text.splitlines() if text else [f"[litany] status unknown (session_start.py exit {done.returncode})"]
    except Exception as error:
        return [f"[litany] status unknown ({type(error).__name__})"]


def start_dev_check() -> tuple[threading.Thread, list[str]]:
    found: list[str] = []
    thread = threading.Thread(target=lambda: found.extend(rules_text.dev_lines(ROOT)), daemon=True)
    thread.start()
    return thread, found


def required_rules() -> tuple[list[str], list[str]]:
    """(the [codex] lines about CLAUDE.md, the block with its required sections)."""
    text, reason = rules_text.read_rules(ROOT / "CLAUDE.md")
    if text is None:
        return [f"[codex] WARNING: CLAUDE.md not read ({reason}) - it holds the rules of the project: open it yourself"], []
    body, warnings = rules_text.required_text(text)
    return ([f"[codex] WARNING: CLAUDE.md: {line}" for line in warnings],
            ["", "===== CLAUDE.md - the project rules, the required sections, read from the file now =====", body,
             "===== end of CLAUDE.md ====="])


def git_place(folder: Path) -> tuple[Path, Path, Path] | None:
    """(the top folder, its git folder, the common store of all worktrees) of the git copy the folder is in; None - in none."""
    for top in (folder, *folder.parents):
        mark = top / ".git"
        if mark.is_dir():
            return top, mark.resolve(), mark.resolve()
        if mark.is_file():
            own = (top / mark.read_text(encoding="utf-8").partition("gitdir:")[2].strip()).resolve()
            common = own / "commondir"
            return top, own, (own / common.read_text(encoding="utf-8").strip()).resolve() if common.is_file() else own
    return None


def project_top(folder: Path) -> Path:
    """The project a folder belongs to: the nearest one with CLAUDE.md (the core and other repositories inside it have none)."""
    place = git_place(folder)
    return next((top for top in (folder, *folder.parents) if (top / "CLAUDE.md").is_file()), place[0] if place else folder)


def place_lines(event: dict) -> list[str]:
    """The warning when the session is opened in another copy of the project than the rules and the guard come from."""
    folder = Path(str(event.get("cwd") or ROOT))
    if not folder.is_dir():
        return []
    top = project_top(folder.resolve())
    if os.path.samefile(top, ROOT):
        return []
    here, own = git_place(top), git_place(ROOT)
    if here and own and here[2] == own[2] and here[1] != own[1]:  # worktrees of one repository; a copied one has the same git folder
        return []
    return [f"[codex] WARNING: the rules below and the guard are taken from {ROOT}, but this session is opened in {top} (the project"
            f" folder was copied or moved). Tell the user: run setup\\24_litany.bat again in {top}, confirm the hooks, open a new chat"]


def guarded(title: str, work) -> list[str]:
    """The lines of one part, or the line that it failed: one broken part never takes the others with it."""
    try:
        return work()
    except Exception as error:
        return [f"[codex] WARNING: {title} failed ({type(error).__name__}: {error})"]


def whole_file(name: str, title: str) -> list[str]:
    text = (ROOT / name).read_bytes().decode("utf-8-sig").replace("\r\n", "\n").strip()
    return ["", f"===== {name} - {title}, full text (it applies to Codex too) =====", text, f"===== end of {name} ====="]


def context_text(event: dict) -> str:
    dev = start_dev_check() if rules_text else None
    lines = litany_lines()
    lines += guarded("where this session is opened", lambda: place_lines(event))
    lines.append("[codex] guard: .codex/hooks/codex_guard.py = rules of .claude/hooks/guard.py, 'ask' = deny | entry: AGENTS.md")
    lines.append("[codex] before any action: the rules below are read from the files now and are in force - CLAUDE.md (its section 7"
                 " and point 3 of section 2 are looked up when needed), .claude/rules/litany.md"
                 + (" and .claude/rules/memory.md" if (ROOT / MEMORY).is_file() else "") + "; then AGENTS.md"
                 + (" and docs/litany/HANDOFF.md (the hand-over of the last session)"
                    if (ROOT / "docs" / "litany" / "HANDOFF.md").is_file() else ""))
    block: list[str] = []
    if rules_text is None:
        lines.append(f"[codex] WARNING: tools/litany/rules_text.py is not loaded ({MISSING}) - CLAUDE.md is NOT in this text: read its"
                     " sections 1-6, 8 and 9 in full yourself before any action")
    else:
        dev[0].join(DEV_WAIT_SECONDS)
        lines += list(dev[1]) or ["[litany] dev: not checked - no answer in time"]
        lines += guarded("what changed in the rules", lambda: rules_text.changes_lines(ROOT))
        try:
            warnings, block = required_rules()
            lines += warnings
        except Exception as error:
            lines.append(f"[codex] WARNING: CLAUDE.md is NOT in this text ({type(error).__name__}: {error}) - read its sections 1-6, 8"
                         " and 9 in full yourself before any action")
    for name, title in ((LAYER_RULES, "the layer rules"), (MEMORY, "the memory of this copy of the project")):
        if name == MEMORY and not (ROOT / name).exists():
            continue
        try:
            block += whole_file(name, title)
        except Exception as error:
            lines.append(f"[codex] WARNING: {name} not read ({type(error).__name__}) - open it yourself")
    return "\n".join(lines + block) + "\n"


def main() -> None:
    try:
        event = json.loads(sys.stdin.buffer.read().decode("utf-8-sig"))
        event = event if isinstance(event, dict) else {}
    except Exception:  # only the folder of the session is taken from it
        event = {}
    try:
        text = context_text(event)
    except Exception as error:
        text = (f"[codex] WARNING: codex_session_start.py failed while building the start text ({type(error).__name__}) - read"
                " AGENTS.md, CLAUDE.md sections 1-6, 8 and 9 and .claude/rules/litany.md yourself\n")
    payload = {"hookSpecificOutput": {"hookEventName": "SessionStart", "additionalContext": text}}
    sys.stdout.buffer.write(json.dumps(payload, ensure_ascii=False).encode("utf-8", "replace"))
    sys.stdout.buffer.flush()


if __name__ == "__main__":
    main()
