"""PreToolUse guard of the litany layer for Codex (docs/litany/ADR-0080-codex-entry.md): the rules of .claude/hooks/guard.py.

What Codex sends (live probe 18.12, Codex 0.179): the model works in "code mode" - it calls the custom tool "exec" (JavaScript)
and inside it "tools.exec_command({cmd, workdir})" and "tools.apply_patch(patch)". PreToolUse is not called for "exec" itself,
only for the calls inside it: shell commands as "Bash" with tool_input.command a string (only the command: no tty flag, no
session id), file edits as "apply_patch" with the patch text in tool_input.command (the paths are in its "*** Add/Update/Delete
File:" and "*** Move to:" headers); MCP tools come as "mcp__<server>__<tool>". The JavaScript of "exec" itself reaches no file and
no network (no require / process / fetch, import is refused - checked on 0.179): all its input and output goes through tools.*.
Names change between versions (Bash, shell, shell_command, local_shell, exec_command ...), so a shell call is known by the form of
its input, not by the name: anything with a "command" or "cmd" in it, at any depth - except apply_patch (shell_lines).
A JSON "deny" on stdout with exit 0 blocks the call ("Command blocked by PreToolUse hook: <reason>").
The working folder (live 19.12, Codex 0.179.0-alpha.5.1): exec_command({cmd, workdir: X}) gives a PreToolUse event with cwd = X
and tool_input = {"command": ...} - the workdir is not in tool_input, it comes as the event cwd. work_folder takes
tool_input.workdir when an input carries it (an absolute one as is, a relative one joined to the event cwd), else the event cwd
(the case of 0.179); guard.py judges by it: a reading program run from inside server/ is denied. The shell of the call is unseen:
Codex runs the line through powershell.exe -Command by default, but exec_command has a shell parameter that the hook event does
not carry - so a Codex line is read every way (guard.READINGS, shell=None; owner quiz 5, 19.12), unlike Claude Code, whose Bash
and PowerShell tools are read by their own shell only. The accepted price: an apostrophe or ';' read by cmd denies lines like
grep -rn 'a|b' src from the root (double quotes keep the pattern whole in every reading).
Codex has no "ask": such an answer marks the hook as failed and the call goes on - so every "ask" of guard.py is a "deny" here
(owner quiz 18.12): the owner runs such a command himself.

tools.write_stdin({session_id, chars}) is never seen by a hook (probe 18.12, Codex 0.179; unified_exec = false did not change it):
exec_command("cmd /q") passes the guard, and the commands typed into that session afterwards run unchecked. So (owner quiz
18.12) after the rules of guard.py the shell calls are denied every command that opens an interactive shell or an
interpreter reading its commands from stdin - cmd without /c, powershell / pwsh without -Command / -File or with -NoExit or
"-Command -", bash / sh / zsh / wsl without a command, python / node / perl / ruby / irb / ipython without a script, database
and network clients without a command, jshell / jrunscript without a script (interactive_command); each segment of the line
and each command a wrapper runs is checked, and a doubtful case is denied.
The model is an ACCIDENT, not a deliberate way around (owner quiz 19.12): a pager or editor with a shell escape (vim, less,
more) and a script written to a file are forbidden by the rules text, not here. So:
  - a command whose stdin is not the terminal is not interactive: not first in a pipeline (... | python -, echo x | cmd), < file,
    a heredoc or a here-string on its input; a shell that reads a pipe ends at EOF and write_stdin does not reach it. A wrapper
    of cmd / bash / sh / zsh / wsl / env passes its own redirected stdin to its inner commands (powershell, start do not);
  - %COMSPEC%, $env:ComSpec, ${env:ComSpec} are cmd (guard.program);
  - launchers are unwrapped and the program they run is checked: start /b X (start without /b and Start-Process without
    -NoNewWindow open a new window - its keyboard is the owner's, not write_stdin), conhost [--headless] X (no X - cmd),
    env [VAR=val ...] X, Start-Process [-FilePath] X ... -NoNewWindow; cmd /c start /b cmd by the usual recursion;
  - the line is read several ways (guard.READINGS: plain, cmd ^, POSIX \\, PowerShell `): one reading that finds an interactive
    command denies (echo "x\"" ; cmd /q).

A FAILED hook lets the call through in Codex: exit 1, output that is not JSON and a timeout all end as "failed" and the command
runs. Only a JSON deny or exit 2 (reason on stderr) blocks. So (owner quiz 18.12):
  - every failure this script can see ends as exit 2 with the reason on stderr: guard.py that does not load, a crash outside
    the check;
  - a check that hangs is ended by the watchdog of faulthandler (WATCHDOG_SECONDS, under the 15 s timeout of the hook): a thread
    of C that needs no GIL - a regular expression holds the GIL to its end, a Python timer would wait for it. It ends the process
    with exit 1;
  - exit 1 and what this script cannot see (no Python, a broken path, a silent exit) are covered by the command in .codex/hooks.json:
    cmd /d /s /c "cd /d <this folder> && python codex_guard.py || (echo <reason> 1>&2 & exit /b 2)" - Codex does not start hook
    commands through cmd, so the failure branch works only inside the explicit cmd wrapper, and it must echo a reason: exit 2
    with an empty stderr is "failed" too and the call runs. "cd /d" takes a path with spaces without quotes (quotes inside the
    wrapper would not survive every shell on the way); a folder that is not there fails into the same branch.
The rules live in guard.py (this file maps the input and the answer and reuses its command parser); the only rule of its own is
the interactive-shell denial above, which Claude Code does not need (its shell has no write_stdin). Self-test: .codex/hooks/test_codex_guard.py; the
same in a real Codex: python tools/litany/codex_probe.py.
"""
import faulthandler
import json
import os
import re
import sys
from pathlib import Path
from typing import NamedTuple

sys.dont_write_bytecode = True  # no __pycache__ beside the Claude guard
GUARD_DIR = Path(__file__).resolve().parents[2] / ".claude" / "hooks"
WATCHDOG_SECONDS = 10.0  # seconds; the hook timeout in .codex/hooks.json is 15 s, and a timeout would let the call through

PATCH_PATH = re.compile(r"^\*\*\* (?:Add|Update|Delete) File: (.+?)\s*$|^\*\*\* Move to: (.+?)\s*$", re.M)
ASK_PREFIX = ("Codex cannot ask the owner (an 'ask' answer would let the call through), so this call is denied. Do not retry it"
              " and do not work around it: stop and give the owner the exact command - he runs it himself. Guard: ")
FAILURE_TAIL = " The call is blocked (exit 2). Do not work around it: tell the owner; self-test: python .codex/hooks/test_codex_guard.py"
INTERACTIVE_REASON = ("Codex can type into an open shell with write_stdin and the guard never sees it; run the command directly"
                      " (cmd /c ..., powershell -NoProfile -Command ..., python script.py).")
PY_VERSION = re.compile(r"^-(?:\d[\w.\-]*|V:\S+)$")  # py -3, py -3.12-64, py -V:3.12 - the launcher picks a Python, nothing more


class Spec(NamedTuple):
    """How an interpreter or a client gets its work; short flags are letters (case-sensitive), long ones whole words."""
    rule: str  # script: a run flag or a script word ('-' = stdin); two: a run flag or two words (host + command, db + SQL);
    #            flag: only a run flag; word: a run flag or any word; always: interactive whatever the arguments
    run: str = ""  # the work is given (-c code, -m module, -e expr) or the program only prints and ends (-V, -h)
    inter: str = ""  # interactive even with work (python -i)
    value: str = ""  # the value is attached or the next word
    attached: str = ""  # the value can only be attached (perl -i.bak, -Mstrict; mysql -pSECRET - a bare -p asks)
    long_run: frozenset = frozenset()
    long_inter: frozenset = frozenset()
    long_value: frozenset = frozenset()
    slash: bool = False  # /s is a flag too (diskpart, netsh)


PYTHON = Spec("script", run="cmVh?", inter="i", value="WX", long_value=frozenset({"--check-hash-based-pycs"}),
              long_run=frozenset({"--version", "--help", "--help-env", "--help-xoptions", "--help-all"}))
SPECS = {
    "python": PYTHON,
    "py": PYTHON._replace(long_run=PYTHON.long_run | {"--list", "--list-paths", "-0", "-0p"}),
    "ipython": Spec("script", run="cmh", inter="i", long_run=frozenset({"--version", "--help", "--help-all"})),
    "node": Spec("script", run="epcvh", inter="i", value="rC", long_inter=frozenset({"--interactive"}),
                 long_run=frozenset({"--eval", "--print", "--check", "--version", "--help", "--test", "--run", "--v8-options"}),
                 long_value=frozenset({"--require", "--import", "--loader", "--experimental-loader", "--conditions",
                                       "--input-type", "--env-file", "--title", "--inspect-port"})),
    "perl": Spec("script", run="eEvVh", attached="IMmiCDlx0F"),
    "ruby": Spec("script", run="evh", value="IrCE", attached="ixKWT0Fl", long_run=frozenset({"--version", "--help"})),
    "irb": Spec("script", run="vh", value="rI", long_run=frozenset({"--version", "--help"})),
    "mysql": Spec("flag", run="eV?", value="uhPDS", attached="p", long_run=frozenset({"--execute", "--version", "--help"})),
    "psql": Spec("flag", run="cflV?", value="dhpUvTPFRLo",
                 long_run=frozenset({"--command", "--file", "--list", "--version", "--help"})),
    "sqlite3": Spec("two", long_run=frozenset({"-version", "--version", "-help", "--help"}),
                    long_value=frozenset({"-cmd", "-init", "-separator", "-nullvalue", "-newline", "-vfs", "-maxsize", "-mmap"})),
    "ssh": Spec("two", run="VG", value="bcDEeFIiJLlmOopQRSWwB"),
    "telnet": Spec("always"),
    "ftp": Spec("flag", run="s?"),
    "nslookup": Spec("script"),
    "diskpart": Spec("flag", run="s?", slash=True),
    "netsh": Spec("word", run="f?", value="crup", slash=True),
    # jshell stays a REPL without a script file (quiz 19.12); jrunscript without -e / -f is a REPL whatever the arguments
    "jshell": Spec("script", run="h?", attached="RJC",
                   long_run=frozenset({"--version", "--help", "--help-extra", "-version", "-help"}),
                   long_value=frozenset({"--class-path", "-cp", "-classpath", "--module-path", "--add-modules", "--add-exports",
                                         "--startup", "--feedback", "--execution", "--enable-native-access"})),
    "jrunscript": Spec("flag", run="ef?", value="l", attached="DJ", long_run=frozenset({"-help"}),
                       long_value=frozenset({"-classpath", "-cp", "-encoding"})),
}
SPECS["mariadb"] = SPECS["mysql"]

guard = None  # .claude/hooks/guard.py, loaded by load_guard()


class Decision(Exception):
    """An answer of a guard.py check (it calls answer(), which here ends the check instead of the process)."""


def capture(decision: str, reason: str) -> None:
    raise Decision(decision, reason)


def refuse(reason: str) -> None:
    """The emergency block: the reason on stderr, exit 2 at once."""
    try:
        sys.stderr.buffer.write(("codex_guard.py: " + reason + FAILURE_TAIL + "\n").encode("utf-8", "replace"))
        sys.stderr.buffer.flush()
    finally:
        os._exit(2)


def start_watchdog(seconds: float) -> None:
    """After the seconds: "Timeout" and the place of the hang on stderr, exit 1 (the wrapper of .codex/hooks.json makes it 2)."""
    faulthandler.dump_traceback_later(seconds, exit=True, file=sys.__stderr__)


def load_guard() -> None:
    global guard
    try:
        sys.path.insert(0, str(GUARD_DIR))
        import guard as module
        module.answer = capture
        (module.check_command, module.check_path_tool, module.norm, module.program, module.parsed_commands,  # the checks this
         module.powershell_parts, module.posix_shell_parts, module.wsl_parts)  # file calls must exist
    except BaseException as error:
        refuse(f"could not load {GUARD_DIR / 'guard.py'} ({type(error).__name__}: {error}).")
    guard = module


def deny(reason: str) -> None:
    payload = {"hookSpecificOutput": {"hookEventName": "PreToolUse", "permissionDecision": "deny", "permissionDecisionReason": reason}}
    sys.stdout.buffer.write(json.dumps(payload, ensure_ascii=False).encode("utf-8"))
    sys.stdout.buffer.flush()
    sys.exit(0)


def shell_lines(value) -> list[str]:
    """The commands of a shell call: every "command" / "cmd" of the input, at any depth; a list (argv) is checked as one line."""
    if isinstance(value, list):
        return [line for item in value for line in shell_lines(item)]
    if not isinstance(value, dict):
        return []
    lines = []
    for key, item in value.items():
        argv = isinstance(item, list) and not any(isinstance(part, (dict, list)) for part in item)
        if str(key).lower() in ("command", "cmd") and (argv or isinstance(item, str)):
            lines.append(" ".join(str(part) for part in item) if argv else item)
        else:
            lines += shell_lines(item)
    return lines


def without_commands(value):
    """The rest of the input of an MCP tool, for check_other."""
    if isinstance(value, dict):
        return {key: without_commands(item) for key, item in value.items() if str(key).lower() not in ("command", "cmd")
                or not isinstance(item, (str, list))}
    return [without_commands(item) for item in value] if isinstance(value, list) else value


def check_patch(tool_input: dict) -> None:
    text = str(tool_input.get("command") or tool_input.get("patch") or tool_input.get("input") or "")
    paths = [first or second for first, second in PATCH_PATH.findall(text)]
    if not paths:
        deny("codex_guard.py found no file header in the patch (*** Add/Update/Delete File:) - a patch it cannot read is not allowed.")
    for path in paths:
        guard.check_path_tool("Edit", {"file_path": path})


def short_flags(spec: Spec, arg: str) -> tuple[bool, bool, bool]:
    """One cluster of short flags: (work given, interactive flag seen, the next word is a flag value)."""
    inter = False
    for position, char in enumerate(arg[1:], 1):
        if char in spec.run:
            return True, inter, False
        if char in spec.inter:
            inter = True
        elif char in spec.attached:
            break
        elif char in spec.value:
            return False, inter, position == len(arg) - 1
    return False, inter, False


def scan(spec: Spec, args: list[str]) -> tuple[bool, bool, list[str]]:
    """(work given by a flag, an interactive flag seen, the positional words) of an interpreter or client command line."""
    ran, inter, words, index = False, False, [], 0
    stop = spec.rule in ("script", "two")  # the first word ends the options: the rest belongs to the script / remote command
    while index < len(args) and not ran:
        arg = args[index]
        index += 1
        is_flag = len(arg) > 1 and (arg[0] == "-" or (spec.slash and arg[0] == "/"))
        if (words and stop) or not is_flag:
            words.append(arg)
        elif arg == "--":
            words.extend(args[index:])
            break
        else:
            name, equals, _ = arg.partition("=")
            if name in spec.long_run:
                ran = True
            elif name in spec.long_inter:
                inter = True
            elif name in spec.long_value:
                index += 0 if equals else 1
            elif not arg.startswith("--"):
                ran, seen, skip = short_flags(spec, arg)
                inter, index = inter or seen, index + (1 if skip else 0)
    return ran, inter, words


def spec_interactive(spec: Spec, args: list[str]) -> bool:
    if spec.rule == "always":
        return True
    ran, inter, words = scan(spec, args)
    if spec.rule == "script":
        return inter or not (ran or (words and words[0] != "-"))
    if spec.rule == "two":
        return inter or not (ran or len(words) >= 2)
    if spec.rule == "word":
        return not (ran or words)
    return not ran


def cmd_interactive(args: list[str]) -> bool:
    """cmd stays open unless /c comes first: cmd, cmd /q /d, cmd /k x are interactive; cmd /c x is not (x is checked apart)."""
    for arg in args:
        flag = re.sub(r"^//", "/", arg).lower()  # Git Bash spelling: cmd //c
        if flag.startswith("/c"):
            return False
        if flag.startswith("/k"):
            return True
    return True


def interactive_command(words: list[str]) -> bool:
    """Does this simple command open a shell or an interpreter that reads its commands from stdin (reachable by write_stdin)?"""
    name, args = guard.program(words[0]), words[1:]
    if name == "cmd":
        return cmd_interactive(args)
    if name in ("powershell", "pwsh"):
        mode, rest, noexit = guard.powershell_parts(args)
        return noexit or mode == "" or (mode in ("command", "file") and rest[:1] in ([], ["-"]))
    if name in ("bash", "sh", "zsh"):
        mode, rest, letters = guard.posix_shell_parts(args)
        return "i" in letters or "s" in letters or mode == "" or (mode == "script" and rest[0] == "-")
    if name == "wsl":
        return guard.wsl_parts(args)[0] == ""
    if name == "py":
        args = [arg for arg in args if not PY_VERSION.match(arg)]
    if name.startswith(("python", "ipython")):
        name = re.sub(r"[\d.]+$", "", name)  # python3, python3.12
    spec = SPECS.get(name)
    return spec is not None and spec_interactive(spec, args)


def check_interactive(command: str) -> None:
    """Deny a line any of whose commands (wrapped ones included, in any reading) opens an interactive shell or interpreter
    on the terminal: a command with redirected stdin or in a new window is out of write_stdin's reach."""
    terminal = dict.fromkeys(tuple(each.words) for each in guard.parsed_commands(command) if not (each.stdin or each.detached))
    for words in terminal:
        if interactive_command(list(words)):
            deny(INTERACTIVE_REASON)


def work_folder(event: dict, tool_input: dict) -> str:
    """The folder the command runs in: tool_input.workdir (relative - to the event cwd), else the event cwd; '' - unknown."""
    base = str(event.get("cwd") or "")
    workdir = str(tool_input.get("workdir") or "")
    if workdir and base and guard.canonical(workdir) is None:
        return base.rstrip("/\\") + "/" + workdir
    return workdir or base


def strings(value) -> list[str]:
    if isinstance(value, str):
        return [value]
    if isinstance(value, dict):
        value = list(value.values())
    if isinstance(value, list):
        return [text for item in value for text in strings(item)]
    return []


def check_other(tool_input: dict) -> None:
    """MCP and unknown tools: only the secret names, value by value (their text is free, the dangerous-command patterns would misfire)."""
    for text in strings(tool_input):
        value = re.sub(r"/+", "/", guard.norm(text).strip())
        if guard.SECRET_IN_COMMAND.search(value) or guard.SECRET_PATH.search(value) or guard.CLOUD_KEY_DIR.search(value):
            deny("The tool input names a secret file or the cloud key folder (CLAUDE.md 4a.1) - never opened.")


def main() -> None:
    start_watchdog(WATCHDOG_SECONDS)
    load_guard()
    try:
        event = json.loads(sys.stdin.buffer.read().decode("utf-8-sig"))  # bytes, UTF-8 (gotcha-hook-stdin-locale)
        tool = str(event["tool_name"])
        tool_input = event.get("tool_input") or {}
        if not isinstance(tool_input, dict):
            raise ValueError("tool_input is not an object")
    except Exception as error:
        deny(f"codex_guard.py could not read the hook input ({type(error).__name__}); run python .codex/hooks/test_codex_guard.py.")
    try:
        if tool == "apply_patch":
            check_patch(tool_input)
            return
        commands = shell_lines(tool_input)
        for command in commands:
            guard.check_command({"command": command}, work_folder(event, tool_input), None)  # None: every reading (unseen shell)
            check_interactive(command)
        if not commands:
            check_other(tool_input)
        elif tool.startswith("mcp__"):
            check_other(without_commands(tool_input))
    except Decision as decision:
        kind, reason = decision.args
        deny(ASK_PREFIX + reason if kind == "ask" else reason)
    except Exception as error:
        deny(f"codex_guard.py failed inside its check ({type(error).__name__}); run python .codex/hooks/test_codex_guard.py.")


if __name__ == "__main__":
    try:
        main()
    except SystemExit:
        raise
    except BaseException as error:  # anything that escaped main() - never let it end as exit 1 (= the call goes through)
        refuse(f"crashed outside the check ({type(error).__name__}: {error}).")
