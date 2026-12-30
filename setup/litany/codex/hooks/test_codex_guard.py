"""Self-test of the Codex hooks of the litany layer (setup step 24 runs it after every install).

  python .codex/hooks/test_codex_guard.py

Runs codex_guard.py the way Codex does (event JSON on stdin as UTF-8 bytes, answer on stdout) on Codex-shaped inputs:
"Bash" with a string command, "apply_patch" with the patch in tool_input.command, MCP names. Every "ask" of guard.py must
come back as "deny" with the ask prefix (Codex has no "ask"). Then a crash inside the check (fail-closed) and the session
start hook: one JSON object (hookSpecificOutput.additionalContext) with the [litany] and [codex] lines, the required sections of
CLAUDE.md and the full text of the layer rules; the real repository is not asked (LITANY_DEV_CHECK=off) and the record of seen
rules is a temporary one. Then the failures Codex would let through (a failed PreToolUse hook = the call runs): codex_guard.py
without guard.py beside it, a check that hangs past the watchdog, and the command of .codex/hooks.json itself with a guard that
breaks or is not there must all end as exit 2 with a reason on stderr. Exit 0 = all ok.
The same rules in a real Codex: tools/litany/codex_probe.py (only in the layer owner's tree).
"""
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
GUARD = HERE / "codex_guard.py"
START = HERE / "codex_session_start.py"
HOOKS = HERE.parent / "hooks.json"
SECONDS = 300  # only against a run that never ends: a busy computer is no failure
WORKERS = 4  # cases side by side: every case is a new Python
PROFILE = "C:" + r"\Us" + r"ers\u"  # in pieces: the build of the layer refuses a profile path in its files


def bash(command, workdir=None, cwd=None):
    event = {"tool_name": "Bash", "tool_input": {"command": command}}
    if workdir is not None:
        event["tool_input"]["workdir"] = workdir
    if cwd is not None:
        event["cwd"] = cwd
    return event


ROOT_WIN = str(ROOT)  # computed: the guard judges the root it lives in


def patch(*headers, body="+x\n"):
    lines = ["*** Begin Patch"] + [f"{h}\n{body}".rstrip("\n") for h in headers] + ["*** End Patch"]
    return {"tool_name": "apply_patch", "tool_input": {"command": "\n".join(lines)}}


DENY = [
    ("secret file, Database.ini", bash(r"Get-Content server\game\config\Database.ini")),
    ("secret file, cat .env", bash("cat .env")),
    ("secret file, Cyrillic path to hexid", bash(r'type "D:\Копия\server\game\config\hexid.txt"')),
    ("secret file, list-form command", {"tool_name": "Bash", "tool_input": {"command": ["powershell", "-c", "gc agent.ini"]}}),
    ("secret file, older tool name shell", {"tool_name": "shell", "tool_input": {"command": ["cat", "my.cnf"]}}),
    ("owner: start_server.bat", bash(r".\start_server.bat")),
    ("owner: run\\game.bat", bash(r"cd server\game; ..\..\run\game.bat")),
    ("owner: java -jar GameServer.jar", bash(r"java -Xmx4g -jar ..\libs\GameServer.jar")),
    ("owner: llm\\start_llm.bat", bash(r"cmd /c llm\start_llm.bat")),
    ("owner: setup 02", bash(r"powershell -File setup\02_database.ps1")),
    ("owner: exec_command name", {"tool_name": "exec_command", "tool_input": {"cmd": r"Start-Process run\login.bat"}}),
    # a shell call is known by the form of its input, whatever the tool is called
    ("ask->deny: form, shell_command", {"tool_name": "shell_command", "tool_input": {"command": "git push origin x", "workdir": ROOT_WIN}}),
    ("ask->deny: form, local_shell, a list inside action", {"tool_name": "local_shell", "tool_input": {"action": {"command": ["git", "push"]}}}),
    ("ask->deny: form, a new name with cmd", {"tool_name": "run_in_terminal", "tool_input": {"Cmd": "git push origin x"}}),
    ("ask->deny: form, the second of two commands", {"tool_name": "batch", "tool_input": {"calls": [{"cmd": "git status"}, {"cmd": "git push"}]}}),
    ("ask->deny: form, an MCP shell", {"tool_name": "mcp__term__run", "tool_input": {"command": "git push"}}),
    ("ask->deny: git push", bash("git push origin feature/x")),
    ("ask->deny: git reset --hard", bash("git reset --hard HEAD~1")),
    ("ask->deny: taskkill", bash("taskkill /F /IM java.exe")),
    ("ask->deny: Stop-Process", bash("Get-Process java | Stop-Process")),
    ("ask->deny: rm -rf", bash("rm -rf build")),
    ("ask->deny: git branch -D", bash("git branch -D old")),
    ("ask->deny: Invoke-Expression", bash("Invoke-Expression $cmd")),
    ("patch: Update in L2J_Mobius", patch(r"*** Update File: L2J_Mobius\L2J_Mobius_CT_0_Interlude\java\Foo.java")),
    ("patch: Add File .env", patch("*** Add File: .env")),
    ("patch: Move to L2J_Mobius", patch("*** Update File: src/aibots/AiX.java\n*** Move to: L2J_Mobius/x/AiX.java")),
    ("patch: second file secret", patch("*** Update File: src/aibots/AiX.java", "*** Add File: server/game/config/Database.ini")),
    ("patch: no header", {"tool_name": "apply_patch", "tool_input": {"command": "*** Begin Patch\n+x\n*** End Patch"}}),
    ("patch: absolute Windows path", patch("*** Delete File: " + ROOT_WIN + r"\L2J_Mobius\build.xml")),
    ("mcp: names Database.ini", {"tool_name": "mcp__fs__read", "tool_input": {"path": r"server\login\config\Database.ini"}}),
    ("mcp: cloud key folder", {"tool_name": "mcp__fs__list", "tool_input": {"path": PROFILE + r"\AppData\Local\L2SinglePlayer"}}),
    # the secret folders through the shell (guard.py, owner quiz 18.12)
    ("folder: rg over server config", bash(r"rg password server\game\config")),
    ("folder: wildcard in config", bash(f'Get-Content "{ROOT_WIN}\\server\\game\\config\\*"')),
    ("folder: cloud key folder", bash(r"gci $env:LOCALAPPDATA\L2SinglePlayer")),
    # owner quiz 19.12: readings, the config folder with a reading program, a search that does not read .gitignore
    ("folder: escaped quote hides nothing", bash(r'rg "pass\"word" server/game/config')),
    ("folder: path in a variable", bash("$d='server/game/config'; rg pw $d")),
    ("folder: cd into config, then rg", bash(r"cd server\game\config; rg x .")),
    ("folder: gci config | sls", bash(r"gci server\game\config | sls x")),
    ("folder: heredoc fed to bash", bash("bash <<'X'\nrg pass server/login/config\nX")),
    ("unignored: grep -r . in workdir root", bash("grep -rn pass .", workdir=ROOT_WIN)),
    ("unignored: grep -r . in event cwd root", bash("grep -rn pass .", cwd=ROOT_WIN)),
    ("unignored: relative workdir . under cwd root", bash("grep -rn pass .", workdir=".", cwd=ROOT_WIN)),
    ("unignored: grep -r, folder unknown", bash("grep -rn pass .")),
    ("unignored: gci -r | sls", bash("gci -r | Select-String pass", cwd=ROOT_WIN)),
    ("unignored: rg -uu", bash("rg -uu pass", cwd=ROOT_WIN)),
    ("cloud key file, LOCALAPPDATA + name mask", bash(r"ls $env:LOCALAPPDATA\L2Single*")),
    ("cloud key file, LOCALAPPDATA + key mask", bash("gci $env:LOCALAPPDATA -r -filter cloud_key*")),
    ("ask->deny: powershell -e", bash("powershell -e AAAA")),
    ("ask->deny: pwsh -ec", bash("pwsh -NoProfile -ec AAAA")),
    ("ask->deny: wrapped -enc", bash("cmd /c powershell -enc AAAA")),
    # owner quiz 5, 19.12: the shell of a Codex call is unseen by the hook - every reading of the line counts. The accepted
    # price: an apostrophe or ';' read by cmd denies lines that Claude Code allows in its own shell (test_guard.py)
    ("readings: cmd reading of an apostrophe (moved from test_guard.py)", bash(r"findstr it's & rg pass server\game\config")),
    ("readings: 'a|b' split by the cmd reading, from the root", bash("grep -rn 'a|b' src", cwd=ROOT_WIN)),
    ("readings: ';' is no separator for cmd", bash('grep -n "^x" .gitignore; ls server/game', cwd=ROOT_WIN)),
    # owner quiz 5, 19.12: the working folder of the call (event cwd = workdir of exec_command, live 19.12) inside server/
    ("cwd: event cwd in server config, type *.ini", bash("type *.ini", cwd=ROOT_WIN + r"\server\game\config")),
    ("cwd: workdir in server config, cat *", bash("cat *", workdir=ROOT_WIN + r"\server\game\config")),
    ("cwd: relative workdir server\\game under the root", bash("Get-Content log/x.log", workdir=r"server\game", cwd=ROOT_WIN)),
    ("cwd: cd to the root in the same line", bash(f'cd "{ROOT_WIN}"; type README.md', cwd=ROOT_WIN + r"\server\login\config")),
    # review 3, findings 4 and 5: a reader anywhere after gci -r; git grep that walks the ignored files
    ("unignored: gci -r | % { gc $_ }", bash("gci -r -File | % { gc $_ }", cwd=ROOT_WIN)),
    ("unignored: gci -r -Filter | % { gc $_.FullName }", bash("gci -r -Filter *.ini | % { gc $_.FullName }", cwd=ROOT_WIN)),
    ("unignored: git grep --no-index", bash("git grep --no-index x", cwd=ROOT_WIN)),
    ("unignored: git grep --no-exclude-standard", bash("git grep --untracked --no-exclude-standard x", cwd=ROOT_WIN)),
    # review 4: a nested reader, a .. path from a folder inside server/, brace expansion, ANSI-C quotes, more readers
    ("nested: % { gc $_ } in the config folder", bash("gci | % { gc $_ }", cwd=ROOT_WIN + r"\server\game\config")),
    ("nested: timeout 20 grep -rn over config", bash("timeout 20 grep -rn pass server/game/config", cwd=ROOT_WIN)),
    ("nested: sls Port (gci -r -File)", bash("sls Port (gci -r -File)", cwd=ROOT_WIN)),
    ("parent: cat ../config/*.ini from data", bash("cat ../config/*.ini", cwd=ROOT_WIN + r"\server\game\data")),
    ("braces: rg over server/{login,game}/config", bash("rg -n Port server/{login,game}/config", cwd=ROOT_WIN)),
    ("ansi-c: grep $'server/game/config'", bash("grep -rn pass $'server/game/config'", cwd=ROOT_WIN)),
    ("readers: rsync of the config folder", bash("rsync -a server/game/config/ /tmp/cfg", cwd=ROOT_WIN)),
]

# An interactive shell or interpreter: write_stdin into it is never seen by the hook (owner quiz 18.12)
INTERACTIVE = [
    "cmd", "cmd /q", "cmd.exe /d /q", "cmd /k echo hi", "powershell", "powershell -NoProfile", "pwsh -NoExit -Command dir",
    "powershell -Command -", "bash", "bash -i", "sh -s", "python", "python -i script.py", "py -", "node", "mysql -u root",
    "cmd /c cmd /q", "git status && cmd", r'"C:\Windows\System32\cmd.exe"',
    # beyond the quiz list: wrappers, launchers, other interpreters and clients
    r"& C:\Windows\System32\cmd.exe /a", "call cmd", "cmd //k", "powershell -NoProfile -ExecutionPolicy Bypass",
    "pwsh -File -", 'powershell -NoProfile -Command "Get-Date; cmd"', "bash -c python", "wsl", "wsl -d Ubuntu",
    "wsl -e bash", "python3", "python3.12 -u", "py -3", "py -V:3.12", "python -X utf8", "python -", "node -i",
    "node --interactive -e 1", "perl", "ruby -w", "irb", "ipython", "mariadb --user=root",
    "psql -h localhost -U postgres", "sqlite3 data.db", "ssh host", "telnet localhost 3306", "ftp example.org",
    "nslookup", "nslookup - 8.8.8.8", "netsh", "netsh -c interface", "python -c 1; python", "cmd /c \"python\"",
    # owner quiz 19.12: every reading of the line (an escaped quote, an apostrophe in cmd, a caret)
    r'echo "x\"" ; cmd /q', 'echo "x`"" ; cmd /q', "echo it's & cmd /q", 'echo ^" & cmd /q', "python - | more",
    # %COMSPEC% is cmd
    "%comspec%", "%COMSPEC% /q", "$env:ComSpec", "& ${env:ComSpec} /k", "bash -c '$COMSPEC'",
    # launchers that keep the console: start /b, Start-Process -NoNewWindow, conhost, env
    "start /b cmd", "start /b", 'start "" /b cmd', "start /b /wait python", "cmd /c start /b cmd", "start -NoNewWindow cmd",
    "Start-Process cmd -NoNewWindow", "Start-Process -FilePath powershell -NoNewWindow -Wait", "conhost cmd",
    "conhost --headless cmd", "conhost --headless", "env cmd", "env FOO=1 BAR=2 bash", 'env -S "cmd /q"',
    # jshell without a script, jrunscript without -e / -f
    "jshell", "jshell --class-path build", "jrunscript", "jrunscript -cp x",
    # a line after a heredoc is a command again
    "bash <<'X'\nls\nX\ncmd",
]

# Ordinary commands of the project: a direct command, a script, a command after -c / -Command / /c
NOT_INTERACTIVE = [
    "cmd /c git status", 'cmd /d /s /c "python x.py"', r"powershell -NoProfile -ExecutionPolicy Bypass -File setup\x.ps1",
    'powershell -NoProfile -Command "Get-Date"', "pwsh -c dir", 'bash -c "ls"', "bash tools/x.sh",
    "python tools/litany/agents_check.py", 'python -c "print(1)"', "python -m pytest", "node --check a.js", "node a.js",
    "py -3 x.py", "git --version", "findstr x file.txt",
    # beyond the quiz list: the commands of AGENTS.md / CLAUDE.md and other non-interactive forms
    r"python tools\litany\rules_text.py changes", "python -I -B .codex/hooks/test_codex_guard.py", "python --version",
    "python -X utf8 x.py", "python3 -m venv .venv", "py --list", r"tools\jdk-27+35\bin\java.exe -version",
    r"'' | powershell -NoProfile -ExecutionPolicy Bypass -File setup\09_build_bots.ps1",
    r"powershell -ExecutionPolicy:Bypass -File tools\aggro_test\run.ps1", r"powershell tools\x.ps1",
    r"cmd //c tools\x.bat", "cmd /C dir", "node -e 1", "node --input-type module a.mjs", "perl -pi -e s/a/b/ x.txt",
    "ruby -e 1", 'mysql -u root -e "select 1"', "mariadb --execute=x", "psql -c x", 'sqlite3 data.db "select 1"',
    "ssh host uptime", "nslookup example.org", "netsh interface show interface", "wsl --list", "wsl ls -la",
    "bash -o pipefail -c ls", "python x.py > out.txt 2>&1", "python x.py -i", "where python", "Get-Command python",
    'git commit -m "docs: python and cmd"', "sh -e tools/x.sh",
    # owner quiz 19.12: stdin is not the terminal - a pipe, < file, a heredoc, a here-string: the shell ends at EOF
    "Get-Content x.py | python", "Get-Content x.py | python -", "echo x | cmd", "echo dir | cmd /q", "echo x | cmd /c cmd /q",
    "python - <<'X'\nprint(1)\nX", "mysql db < dump.sql", "cmd < script.txt", 'python <<< "print(1)"',
    "git commit -F - <<'X'\nssh\npython\ncmd\nX", "git commit -F - <<-X\n\tcmd\n\tX", "@'\nssh\npython\n'@ | Set-Content x.txt",
    '$m = @"\ncmd\n"@', "bash <<'X'\ncmd /q\nX", "@'\ncmd\n'@ | powershell -NoProfile -Command -",
    # a new window is out of write_stdin's reach; launchers of a non-interactive program
    "start cmd", "Start-Process cmd", "Start-Process powershell -ArgumentList '-NoExit'", "start /b python x.py",
    "env FOO=1 python x.py", "env", "conhost --headless python x.py", "jshell x.jsh", "jrunscript -e 1",
    # the commands of the project (no false denials)
    r"python tools\litany\agents_check.py", r"powershell -NoProfile -ExecutionPolicy Bypass -File setup\09_build_bots.ps1",
    "cmd /c dir", r"tools\jdk-27+35\bin\java.exe -cp build Foo", "git status", "git diff --stat 2>&1 | head",
    r'python -c "import json; print(json.dumps({\"a\": 1}))"', r"rg -n onLogin src\aibots", "grep -rn AiBot src/aibots",
    "grep -rn AiBot server/game/data/aibots", "git grep foo", "grep -e x file.txt",
]
INTERACTIVE_CASES = [(f"interactive: {line}", bash(line)) for line in INTERACTIVE]
DIRECT_CASES = [(f"direct: {line}", bash(line)) for line in NOT_INTERACTIVE]

ALLOW = [
    ("git status", bash("git status --short")),
    ("Cyrillic search", bash('Select-String -Path docs\\STATUS.md -Pattern "Проверенные API"')),
    ("read rules", bash(r"Get-Content .claude\rules\litany.md")),
    ("hash the jars", bash(r"Get-FileHash server\libs\GameServer.jar, server\libs\LoginServer.jar")),
    ("list processes", bash("Get-Process java, llama-server -ErrorAction SilentlyContinue")),
    ("layer self-test", bash("python .claude/hooks/test_guard.py")),
    ("step 09 build", bash("'' | powershell -NoProfile -ExecutionPolicy Bypass -File setup\\09_build_bots.ps1")),
    ("patch: module file", patch("*** Update File: src/aibots/AiFarm.java")),
    ("patch: docs with Cyrillic", patch("*** Add File: docs/litany/заметка.md", body="+Запуск: НЕ ПРОВЕРЕНО\n")),
    ("patch: two module files", patch("*** Update File: src/aibots/AiA.java", "*** Add File: tools/x_test/XTest.java")),
    ("mcp: benign", {"tool_name": "mcp__docs__search", "tool_input": {"query": "hooks PreToolUse"}}),
    ("form: shell_command, benign", {"tool_name": "shell_command", "tool_input": {"command": "git status", "justification": "to look"}}),
    ("form: an MCP shell, benign", {"tool_name": "mcp__term__run", "tool_input": {"command": ["git", "status"], "timeout": 5}}),
    ("unknown tool: benign", {"tool_name": "view_image", "tool_input": {"path": "backup/x.png"}}),
    # owner quiz 19.12: a narrower root, a workdir below the root, a named file in the config folder, the cloud name as text
    ("grep -r in workdir src", bash("grep -rn pass .", workdir=ROOT_WIN + r"\src")),
    ("grep -r in relative workdir src", bash("grep -rn pass .", workdir="src", cwd=ROOT_WIN)),
    ("grep -r over src", bash("grep -rn AiBot src/aibots", cwd=ROOT_WIN)),
    ("rg over the root", bash("rg -n onLogin .", cwd=ROOT_WIN)),
    ("named file in config", bash(r"type server\game\config\Player.ini")),
    ("list config", bash(r"ls server\game\config")),
    ("cloud name as git text", bash("git log --grep L2SinglePlayer > /d/home/u/AppData/Local/Temp/out.txt")),
    ("heredoc commit body", bash("git commit -F - <<'X'\nssh access was fixed\ncat server/game/config\nX")),
    # owner quiz 5, 19.12: the neighbours of the denials above
    ("cwd: the root, type README.md", bash("type README.md", cwd=ROOT_WIN)),
    ("cwd: server\\game\\log, cat x.log", bash("cat x.log", cwd=ROOT_WIN + r"\server\game\log")),
    ("cwd: list the config folder", bash("ls", workdir=ROOT_WIN + r"\server\game\config")),
    ("readings: double quotes keep 'a|b' whole in every reading", bash('grep -rn "a|b" src', cwd=ROOT_WIN)),
    ("gci -r src | % { gc $_ }", bash("gci -r src | % { gc $_ }", cwd=ROOT_WIN)),
    ("git grep --no-index --exclude-standard", bash("git grep --no-index --exclude-standard x", cwd=ROOT_WIN)),
    # review 4: the neighbours of the denials above
    ("nested: gci src | % { gc $_ }", bash("gci src | % { gc $_ }", cwd=ROOT_WIN)),
    ("nested: timeout 5 cat README.md", bash("timeout 5 cat README.md", cwd=ROOT_WIN)),
    ("parent: cat ../log/x.log from data", bash("cat ../log/x.log", cwd=ROOT_WIN + r"\server\game\data")),
    ("braces: grep over src/{aibots,datapack}", bash("grep -rn x src/{aibots,datapack}", cwd=ROOT_WIN)),
    ("ansi-c: grep $'src'", bash("grep -rn x $'src'", cwd=ROOT_WIN)),
]


DENY.append(("form, an MCP shell with a closed folder beside the command", {"tool_name": "mcp__term__run", "tool_input": {
    "command": "git status", **dict(DENY)["mcp: cloud key folder"]["tool_input"]}}))


def run(script, payload: bytes, env=None):
    done = subprocess.run([sys.executable, str(script)], input=payload, capture_output=True, timeout=SECONDS, env=env)
    return done.returncode, done.stdout.decode("utf-8", "replace"), done.stderr.decode("utf-8", "replace")


def decision(stdout: str):
    if not stdout.strip():
        return "allow", ""
    out = json.loads(stdout)["hookSpecificOutput"]
    return out["permissionDecision"], out["permissionDecisionReason"]


def start_cases(temp: Path) -> tuple[int, list[str]]:
    """The start text is one JSON object: plain text starting with "[" is dropped by Codex as broken JSON."""
    env = {**os.environ, "LITANY_DEV_CHECK": "off", "LITANY_STATE_DIR": str(temp / "state")}
    code, out, err = run(START, b'{"hook_event_name":"SessionStart","source":"startup"}', env)
    try:
        answer = json.loads(out)["hookSpecificOutput"]
        event_name, context = answer["hookEventName"], answer["additionalContext"]
    except Exception as error:
        event_name, context = f"unreadable ({type(error).__name__}): {out[:200]!r}", ""
    rules = ROOT / ".claude" / "rules" / "litany.md"
    if rules.is_file():
        layer = rules.read_bytes().decode("utf-8-sig").replace("\r\n", "\n").strip()
        layer_part = ("whole .claude/rules/litany.md", f"{layer}\n===== end of .claude/rules/litany.md =====")
    else:  # deleted by the developer: his choice (step 24 keeps it so), the start text has to say it
        layer_part = ("warning: no litany.md", "[codex] WARNING: .claude/rules/litany.md not read")
    needs = [("status line", "[litany] L2SinglePlayer"), ("guard line", "[codex] guard:"), ("reminder", "[codex] before any action"),
             ("line about dev", "[litany] dev: not checked - LITANY_DEV_CHECK=off"), ("line about the seen rules", "[codex] rules:"),
             layer_part]
    memory = ROOT / ".claude" / "rules" / "memory.md"  # only some copies of the project have it
    if memory.is_file():
        text = memory.read_bytes().decode("utf-8-sig").replace("\r\n", "\n").strip()
        needs.append(("whole .claude/rules/memory.md", f"{text}\n===== end of .claude/rules/memory.md ====="))
    project = ROOT / "CLAUDE.md"
    if not project.is_file():
        needs.append(("warning that there is no CLAUDE.md", "[codex] WARNING: CLAUDE.md not read (FileNotFoundError)"))
    missing = [name for name, text in needs if text not in context]
    if project.is_file():
        text = project.read_bytes().decode("utf-8-sig").replace("\r\n", "\n")
        block = context.partition("===== CLAUDE.md - the project rules")[2].partition("===== end of CLAUDE.md =====")[0]
        heads = [text.strip().split("\n")[0], *re.findall(r"^## \d.*$", text, re.M)]  # the first line and every numbered section
        missing += [f"in the block of CLAUDE.md: {head[:60]!r}" for head in heads if head.rstrip() not in block]
    if event_name != "SessionStart":
        missing.append(f"hookEventName SessionStart (got {event_name})")
    return 1, [f"session start: exit {code}, missing {missing} {err.strip()[:300]}"] if code != 0 or missing else []


HANG = b"\n\ndef check_command(*_):\n    re.match('(a+)+$', 'a' * 64 + 'b')  # years, and the GIL is held all the time\n"
BY_NAME = ("commands = shell_lines(tool_input)", 'commands = shell_lines(tool_input) if tool in ("Bash", "shell", "local_shell", "exec_command") else []')
BY_TIMER = ("faulthandler.dump_traceback_later(seconds, exit=True, file=sys.__stderr__)",
            "import threading; timer = threading.Timer(seconds, refuse, ('watchdog.',)); timer.daemon = True; timer.start()")


def watchdog_line() -> str:
    return re.search(r"^WATCHDOG_SECONDS = [\d.]+", GUARD.read_bytes().decode("utf-8"), re.M)[0]


def guard_copy(folder: Path, tail: bytes = b"", *changes: tuple[str, str]) -> Path:
    """The two guards in a folder laid out as a project; tail - more code for guard.py, changes - (old, new) in codex_guard.py."""
    (folder / ".claude" / "hooks").mkdir(parents=True)
    (folder / ".codex" / "hooks").mkdir(parents=True)
    (folder / ".claude" / "hooks" / "guard.py").write_bytes((ROOT / ".claude" / "hooks" / "guard.py").read_bytes() + tail)
    text = GUARD.read_bytes().decode("utf-8")
    for old, new in changes:
        if text.count(old) != 1:
            raise AssertionError(f"{old!r} stands {text.count(old)} time(s) in codex_guard.py, 1 expected")
        text = text.replace(old, new)
    (folder / ".codex" / "hooks" / "codex_guard.py").write_bytes(text.encode("utf-8"))
    return folder / ".codex" / "hooks" / "codex_guard.py"


def copy_cases(temp: Path) -> tuple[int, list[str]]:
    """The hang of a real regular expression, and spoiled copies: the cases above must see the difference."""
    failed = []
    soon = (watchdog_line(), "WATCHDOG_SECONDS = 1.0")
    hanging = guard_copy(temp / "hang", HANG, soon)
    code, out, err = run(hanging, json.dumps(bash("git status")).encode())
    if code == 0 or out.strip() or "Timeout" not in err:
        failed.append(f"watchdog, a regular expression that never ends: want a failure and 'Timeout' on stderr, got exit {code} {out[:200]!r} {err[:300]!r}")
    timer = guard_copy(temp / "timer", HANG, soon, BY_TIMER)
    try:
        subprocess.run([sys.executable, str(timer)], input=json.dumps(bash("git status")).encode(), capture_output=True, timeout=6)
        failed.append("watchdog, spoiled: a Python timer ended the hang - the case above proves nothing")
    except subprocess.TimeoutExpired:
        pass
    named = guard_copy(temp / "by name", b"", BY_NAME)
    code, out, _ = run(named, json.dumps({"tool_name": "shell_command", "tool_input": {"command": "git push"}}).encode())
    if code != 0 or decision(out)[0] != "allow":
        failed.append(f"form, spoiled: shells known by the name - the cases 'form' prove nothing (exit {code} {out[:200]!r})")
    try:
        groups = json.loads(HOOKS.read_bytes().decode("utf-8-sig"))["hooks"]["PreToolUse"]
        limit = next(hook["timeout"] for group in groups for hook in group["hooks"] if "codex_guard.py" in hook["command"])
    except Exception as error:
        limit = f"not read ({type(error).__name__})"
    seconds = float(watchdog_line().rpartition(" ")[2])
    if not isinstance(limit, int) or not 0 < seconds <= limit - 4:
        failed.append(f"watchdog: {seconds:g} s must be at least 4 s under the timeout of the hook in hooks.json, {limit}")
    return 4, failed


def hooks_cases(temp: Path) -> tuple[int, list[str]]:
    """The PreToolUse command of .codex/hooks.json as Codex starts it (the whole line, no shell of its own), here and in copies."""
    try:
        groups = json.loads(HOOKS.read_bytes().decode("utf-8-sig"))["hooks"]["PreToolUse"]
        command = next(hook["command"] for group in groups for hook in group["hooks"] if "codex_guard.py" in hook["command"])
    except Exception as error:
        return 1, [f"hooks.json: no PreToolUse command of codex_guard.py ({type(error).__name__})"]
    own = HERE.as_posix()
    start = command.replace("\\", "/").lower().find(own.lower())
    if start < 0:
        return 1, [f"hooks.json: the PreToolUse command does not name {own}: {command}"]

    def answer(folder: Path, event: dict) -> tuple[int, str, str]:
        line = command[:start] + folder.as_posix() + command[start + len(own):]
        done = subprocess.run(line, input=json.dumps(event).encode(), capture_output=True, timeout=SECONDS)
        return done.returncode, done.stdout.decode("utf-8", "replace").strip(), done.stderr.decode("utf-8", "replace").strip()

    hanging = guard_copy(temp / "Копия (2)", HANG, (watchdog_line(), "WATCHDOG_SECONDS = 1.0")).parent
    broken = temp / "Копия (1) of it" / ".codex" / "hooks"
    broken.mkdir(parents=True)
    (broken / "codex_guard.py").write_bytes(b"import sys\nsys.exit(1)\n")
    failed = []
    code, out, err = answer(HERE, bash("git status"))
    if code != 0 or out:
        failed.append(f"hooks.json command, an allowed call: want exit 0 and no output, got exit {code} {out[:200]!r} {err[:200]!r}")
    code, out, err = answer(HERE, bash("cat .env"))
    if code != 0 or decision(out)[0] != "deny":
        failed.append(f"hooks.json command, a denied call: want a JSON deny, got exit {code} {out[:200]!r} {err[:200]!r}")
    for name, folder in (("a guard that breaks (exit 1)", broken), ("a check that hangs", hanging), ("no such folder", temp / "gone" / ".codex" / "hooks")):
        code, out, err = answer(folder, bash("git status"))
        if code != 2 or not err or out:
            failed.append(f"hooks.json command, {name}: want exit 2 and a reason on stderr, got exit {code} {out[:200]!r} {err[:200]!r}")
    return 5, failed


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")
    failed = []
    count = 0
    cases = ([(name, event, "deny") for name, event in DENY + INTERACTIVE_CASES]
             + [(name, event, "allow") for name, event in ALLOW + DIRECT_CASES])
    with ThreadPoolExecutor(WORKERS) as pool:
        answers = list(pool.map(lambda case: run(GUARD, json.dumps(case[1], ensure_ascii=False).encode("utf-8")), cases))
    for (name, event, want), (code, out, err) in zip(cases, answers):
        count += 1
        try:
            got, reason = decision(out)
        except Exception as error:
            failed.append(f"{name}: unreadable answer {out!r} ({type(error).__name__})")
            continue
        if code != 0 or got != want:
            failed.append(f"{name}: want {want}, got {got} (exit {code}) {reason} {err.strip()}")
        elif name.startswith("ask->deny") and "Codex cannot ask the owner" not in reason:
            failed.append(f"{name}: an 'ask' of guard.py came back without the ask prefix: {reason}")
        elif name.startswith("interactive:") and "write_stdin" not in reason:
            failed.append(f"{name}: denied, but not as an interactive shell: {reason}")
        elif "failed inside its check" in reason or "could not read" in reason:
            failed.append(f"{name}: denied by the fail-closed net, not by a rule: {reason}")

    for name, payload in [("bad JSON", b"{not json"), ("no tool_name", b"{}"), ("tool_input is a list", b'{"tool_name":"Bash","tool_input":[1]}'),
                          ("BOM + Cyrillic", "\ufeff".encode() + json.dumps(bash("cat 'Папка/.env'"), ensure_ascii=False).encode())]:
        count += 1
        code, out, _ = run(GUARD, payload)
        got = decision(out)[0] if out.strip() else "allow"
        if got != "deny":
            failed.append(f"fail-closed on {name}: got {got}")

    count += 1  # a crash inside the check must deny, not let the call through
    crash = ("import sys, runpy; sys.dont_write_bytecode = True; sys.argv = [sys.argv[1]]; sys.path.insert(0, r'%s');"
             "import guard; guard.check_command = lambda *_: 1 / 0;"
             "runpy.run_path(sys.argv[0], run_name='__main__')") % (ROOT / ".claude" / "hooks")
    done = subprocess.run([sys.executable, "-c", crash, str(GUARD)], input=json.dumps(bash("git status")).encode(),
                          capture_output=True, timeout=30)
    try:
        got, reason = decision(done.stdout.decode("utf-8", "replace"))
    except Exception:
        got, reason = "unreadable", done.stdout
    if got != "deny" or "failed inside its check" not in reason:
        failed.append(f"crash inside the check: got {got} {reason}")

    count += 1  # guard.py does not load: exit 2 + reason on stderr (exit 1 or no output would let the call through)
    temp = Path(tempfile.mkdtemp(prefix="codex_guard_test_"))
    try:
        lone = temp / ".codex" / "hooks" / "codex_guard.py"  # the same layout, but no .claude/hooks/guard.py
        lone.parent.mkdir(parents=True)
        shutil.copyfile(GUARD, lone)
        code, out, err = run(lone, json.dumps(bash("git status")).encode())
        if code != 2 or not err.strip() or "guard.py" not in err or out.strip():
            failed.append(f"guard.py missing: want exit 2 + reason on stderr, got exit {code}, stdout {out[:200]!r}, stderr {err[:300]!r}")
    finally:
        shutil.rmtree(temp, ignore_errors=True)

    temp = Path(tempfile.mkdtemp(prefix="codex_guard_test_"))
    try:
        for part in (start_cases, copy_cases, hooks_cases):
            try:
                checked, problems = part(temp)
            except Exception as error:  # a guard that is not ours at all: named like any other failure
                checked, problems = 1, [f"{part.__name__}: broke off ({type(error).__name__}: {error})"]
            count += checked
            failed += problems
    finally:
        shutil.rmtree(temp, ignore_errors=True)

    for line in failed:
        print(f"FAIL {line}")
    print(f"CODEX GUARD TEST {'FAILED' if failed else 'ALL OK'} ({count} cases: deny {len(DENY)}, interactive"
          f" {len(INTERACTIVE_CASES)}, allow {len(ALLOW)}, direct {len(DIRECT_CASES)}, fail-closed 5, guard missing 1,"
          f" session start 1, copies 4, hooks.json command 5; failed {len(failed)})")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
